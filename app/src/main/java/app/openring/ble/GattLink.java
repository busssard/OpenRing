package app.openring.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.SystemClock;

import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import app.openring.core.LinkWait;
import app.openring.core.Protocol;
import app.openring.core.RingClient;
import app.openring.core.RingConnect;
import app.openring.core.SyncError;

/**
 * Blocking GATT link to the ring. Android's callback API is turned into a simple pipe: every
 * notification lands in one queue, and writes are strictly sequential (Android refuses overlapping
 * GATT operations). Handles the two things that bite on Android: the MTU must be raised (the ring
 * uses ~203 byte frames) and a freshly reset ring refuses notifications until the link is bonded.
 */
@SuppressLint("MissingPermission")
public final class GattLink implements RingClient.Link {
    public interface Log {
        void log(String msg);
    }

    private final Context ctx;
    private final BluetoothDevice device;
    private final Log log;
    /** A person started this connection (or pairs), so it may ask Android to pair; false for the background job (issue #232). */
    private final boolean allowBond;
    /** The device is the saved ring (a direct connect, or the scan heard the saved address). */
    private final boolean saved;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar, notifyChar;

    private final LinkedBlockingQueue<byte[]> inbox = new LinkedBlockingQueue<byte[]>();
    /** Frames from the ring's other notify channels (98ed0004 and up), kept apart from replies. */
    private final LinkedBlockingQueue<byte[]> side = new LinkedBlockingQueue<byte[]>();
    private final java.util.Map<java.util.UUID, Integer> sideCounts = new java.util.HashMap<java.util.UUID, Integer>();
    private final LinkedBlockingQueue<Integer> writeAcks = new LinkedBlockingQueue<Integer>();
    private final LinkedBlockingQueue<Integer> descAcks = new LinkedBlockingQueue<Integer>();
    private final LinkedBlockingQueue<Integer> connState = new LinkedBlockingQueue<Integer>();
    private final LinkedBlockingQueue<Integer> mtuAcks = new LinkedBlockingQueue<Integer>();
    private final LinkedBlockingQueue<Integer> discovered = new LinkedBlockingQueue<Integer>();
    private volatile boolean connected;
    private volatile int mtu = 23;
    /** The link as the waits see it: once it dropped no answer comes any more (issue #231). */
    private final LinkWait.Link up = new LinkWait.Link() {
        @Override
        public boolean up() {
            return connected;
        }
    };

    private GattLink(Context ctx, BluetoothDevice device, Log log, boolean allowBond, boolean saved) {
        this.ctx = ctx.getApplicationContext();
        this.device = device;
        this.log = log;
        this.allowBond = allowBond;
        this.saved = saved;
    }

    public BluetoothDevice device() {
        return device;
    }

    public boolean isConnected() {
        return connected;
    }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            connected = newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS;
            connState.offer(connected ? 1 : -Math.max(1, status));
            if (!connected) inbox.offer(new byte[0]); // wake any waiting reader
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int newMtu, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu;
            mtuAcks.offer(status);
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            discovered.offer(status);
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            writeAcks.offer(status);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            descAcks.offer(status);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            route(c, value);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT >= 33) return; // handled by the value overload
            route(c, c.getValue());
        }
    };

    private void route(BluetoothGattCharacteristic c, byte[] v) {
        if (v == null) return;
        if (Protocol.NOTIFY.equals(c.getUuid())) {
            inbox.offer(v.clone());
            return;
        }
        synchronized (sideCounts) {
            Integer n = sideCounts.get(c.getUuid());
            sideCounts.put(c.getUuid(), n == null ? 1 : n + 1);
            if (n == null || n < 10) log.log("frame on " + c.getUuid().toString().substring(0, 8) + ": " + app.openring.core.Hex.encode(v));
        }
        side.offer(v.clone());
    }

    /** Next frame from the extra channels, or null. */
    public byte[] pollSide() {
        return side.poll();
    }

    public String sideSummary() {
        synchronized (sideCounts) {
            return sideCounts.isEmpty() ? "no frames on other channels" : sideCounts.toString();
        }
    }

    /**
     * Connect, raise the MTU, discover services and subscribe (bonding if the ring asks). Without {@code allowBond} (the
     * background job, issue #232) a device this phone holds no bond with fails at once, before any connection, instead of
     * showing a pairing request nobody answers; {@code saved} says whether it is the saved ring ({@code core/RingConnect.bond}).
     */
    public static GattLink open(Context ctx, BluetoothDevice device, Log log, long timeoutMs, boolean allowBond, boolean saved)
            throws IOException, InterruptedException {
        GattLink l = new GattLink(ctx, device, log, allowBond, saved);
        boolean opened = false;
        try {
            l.connect(timeoutMs);
            opened = true;
            return l;
        } finally {
            // any way out but the return (an IOException, an interrupt, or a RuntimeException from the
            // Bluetooth stack) closes the link: nobody else holds it, so it would stay connected
            if (!opened) l.close();
        }
    }

    private void connect(long timeoutMs) throws IOException, InterruptedException {
        // no pairing request in the background (issue #232): a missing bond ends here, before any connection
        RingConnect.Bond bond = RingConnect.bond(device.getBondState() == BluetoothDevice.BOND_BONDED, allowBond, saved);
        if (bond == RingConnect.Bond.LOST) {
            log.log("not bonded, and a background sync does not ask to pair");
            throw new IOException(SyncError.BOND_LOST);
        }
        if (bond == RingConnect.Bond.NOT_OURS) {
            log.log("the ring the scan found is not paired with this phone, and a background sync does not ask to pair");
            throw new IOException(SyncError.NOT_PAIRED_RING);
        }
        // the log is pasted into public issues: no address (issue #534)
        log.log("connecting to the ring");
        gatt = device.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);
        if (gatt == null) throw new IOException("Bluetooth refused to open a GATT connection");
        waitConnected(timeoutMs);
        // The official app bonds the ring, and a provisioned ring drops unencrypted links after a
        // few connection events, so bond first when this phone is not bonded yet.
        if (device.getBondState() != BluetoothDevice.BOND_BONDED) {
            log.log("not bonded yet; requesting a bond (accept the pairing prompt if it appears)");
            try {
                ensureBond();
                log.log("bonded");
            } catch (IOException e) {
                log.log("bonding did not complete: " + e.getMessage());
            }
            if (!connected) {
                log.log("link dropped while bonding; reconnecting");
                gatt.close();
                connState.clear();
                gatt = device.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE);
                if (gatt == null) throw new IOException("Bluetooth refused to open a GATT connection");
                waitConnected(timeoutMs);
            }
        }
        log.log("connected, requesting MTU");
        SystemClock.sleep(300);
        gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
        for (int attempt = 0; attempt < 2 && mtu < 100; attempt++) {
            if (gatt.requestMtu(247)) {
                Integer m = await(mtuAcks, TimeUnit.SECONDS.toMillis(6));
                log.log("MTU " + mtu + (m == null ? " (no reply)" : ""));
            } else {
                SystemClock.sleep(500);
            }
        }
        // history frames use the ring's ~203 byte MTU and are not reassembled across notifications;
        // a link that dropped is not the phone's MTU problem (issue #231)
        if (mtu < 100 && !connected) throw new IOException(LinkWait.SETUP_DROPPED);
        if (mtu < 100) throw new IOException("the phone could not raise the Bluetooth MTU (" + mtu + "), data would be cut off");
        if (!gatt.discoverServices()) throw new IOException("service discovery could not start");
        Integer d = await(discovered, TimeUnit.SECONDS.toMillis(20));
        if (d == null || d != BluetoothGatt.GATT_SUCCESS) throw new IOException("service discovery failed");
        BluetoothGattService svc = gatt.getService(Protocol.SERVICE);
        if (svc == null) throw new IOException("this device has no Oura ring service");
        writeChar = svc.getCharacteristic(Protocol.WRITE);
        notifyChar = svc.getCharacteristic(Protocol.NOTIFY);
        if (writeChar == null || notifyChar == null) throw new IOException("ring characteristics missing");
        if (!subscribe()) {
            // the descriptor's answer, so a lost bond (#232) can be told apart from distance in the Data check
            log.log("subscription refused (" + subscribeResult + (connected ? ")" : ", link gone)"));
            // refused because the link is gone: bonding and a second try cannot help (issue #231)
            if (!connected) throw new IOException(LinkWait.SETUP_DROPPED);
            log.log("ring wants an encrypted link; bonding");
            ensureBond();
            if (!subscribe()) throw new IOException("could not subscribe to ring notifications even after bonding (" + subscribeResult + ")");
        }
        log.log("subscribed");
        subscribeOthers(svc);
    }

    /**
     * Also listen on every other notify or indicate channel the ring exposes. A Ring 4 has
     * 98ed0004..6 (BrightOura's GATT dump); live streams may arrive there instead of on 0003.
     */
    private void subscribeOthers(BluetoothGattService svc) throws IOException, InterruptedException {
        StringBuilder found = new StringBuilder();
        for (BluetoothGattService s : gatt.getServices()) {
            for (BluetoothGattCharacteristic ch : s.getCharacteristics()) {
                if (Protocol.NOTIFY.equals(ch.getUuid())) continue;
                int props = ch.getProperties();
                boolean notify = (props & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0;
                boolean indicate = (props & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0;
                if (!notify && !indicate) continue;
                // standard services (battery, device info, service changed) are not the ring's data
                String u = ch.getUuid().toString();
                if (u.startsWith("00002a")) continue;
                gatt.setCharacteristicNotification(ch, true);
                BluetoothGattDescriptor d = ch.getDescriptor(Protocol.CCCD);
                boolean ok = false;
                if (d != null) {
                    byte[] val = notify ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
                    descAcks.clear();
                    boolean started = Gatt.startDescriptorWrite(gatt, d, val);
                    Integer st = started ? await(descAcks, TimeUnit.SECONDS.toMillis(5)) : null;
                    ok = st != null && st == BluetoothGatt.GATT_SUCCESS;
                }
                if (found.length() > 0) found.append(", ");
                found.append(u.substring(0, 8)).append(notify ? " notify" : " indicate").append(ok ? " on" : " refused");
            }
        }
        log.log("other channels: " + (found.length() == 0 ? "none" : found));
    }

    private void waitConnected(long timeoutMs) throws IOException, InterruptedException {
        Integer st = connState.poll(timeoutMs, TimeUnit.MILLISECONDS);
        if (st == null) throw new IOException("ring did not accept the connection in time");
        if (st < 0) throw new IOException("connection failed (GATT status " + (-st) + ")");
    }

    /**
     * The next answer in {@code q} within {@code ms} while the connection is set up, or null; ends at once with "the link
     * dropped during setup" when the link is gone (issue #231). With a link that stays up it is {@code q.poll(ms)}.
     */
    private <T> T await(LinkedBlockingQueue<T> q, long ms) throws IOException, InterruptedException {
        return LinkWait.poll(q, ms, up, LinkWait.SETUP_DROPPED);
    }

    /** What the last {@link #subscribe()} got back, only for the log line when it was refused. */
    private String subscribeResult = "";

    private boolean subscribe() throws IOException, InterruptedException {
        gatt.setCharacteristicNotification(notifyChar, true);
        BluetoothGattDescriptor cccd = notifyChar.getDescriptor(Protocol.CCCD);
        if (cccd == null) return true;
        descAcks.clear();
        boolean started = Gatt.startDescriptorWrite(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
        if (!started) {
            subscribeResult = "write not started";
            return false;
        }
        // the system pairing consent can appear here, so give the user time to accept it
        Integer st = await(descAcks, TimeUnit.SECONDS.toMillis(45));
        subscribeResult = st == null ? "no answer" : "status " + st;
        return st != null && st == BluetoothGatt.GATT_SUCCESS;
    }

    private void ensureBond() throws IOException, InterruptedException {
        if (device.getBondState() == BluetoothDevice.BOND_BONDED) return;
        // never a pairing request in the background, also when the bond went away after the check in connect (issue #232)
        if (!allowBond) throw new IOException(saved ? SyncError.BOND_LOST : SyncError.NOT_PAIRED_RING);
        final LinkedBlockingQueue<Integer> bond = new LinkedBlockingQueue<Integer>();
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (d != null && d.getAddress().equals(device.getAddress())) {
                    bond.offer(i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1));
                }
            }
        };
        IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, f, Context.RECEIVER_EXPORTED);
        else ctx.registerReceiver(r, f);
        try {
            if (device.getBondState() == BluetoothDevice.BOND_NONE && !device.createBond()) {
                throw new IOException("Android refused to start bonding");
            }
            long deadline = SystemClock.elapsedRealtime() + 90_000;
            while (SystemClock.elapsedRealtime() < deadline) {
                Integer s = bond.poll(1, TimeUnit.SECONDS);
                if (device.getBondState() == BluetoothDevice.BOND_BONDED) return;
                if (s != null && s == BluetoothDevice.BOND_NONE) throw new IOException("bonding was declined or failed");
            }
            throw new IOException("bonding timed out (accept the pairing request when it appears)");
        } finally {
            try {
                ctx.unregisterReceiver(r);
            } catch (RuntimeException ignored) {
            }
        }
    }

    @Override
    public synchronized void write(byte[] data) throws IOException {
        // its own text: nothing went out, unlike a drop while the acknowledgement is awaited (review of #622)
        if (!connected) throw new IOException(LinkWait.NOT_CONNECTED);
        writeAcks.clear();
        boolean started = false;
        for (int attempt = 0; attempt < 5 && !started; attempt++) {
            started = Gatt.startWrite(gatt, writeChar, data);
            if (!started) SystemClock.sleep(60);
        }
        if (!started) throw new IOException(LinkWait.REFUSED_WRITE);
        try {
            // a link that drops while the answer is awaited ends the write at once (issue #231)
            Integer st = LinkWait.poll(writeAcks, TimeUnit.SECONDS.toMillis(6), up, LinkWait.DROPPED);
            if (st == null) throw new IOException("write was never acknowledged");
            if (st != BluetoothGatt.GATT_SUCCESS) throw new IOException("write failed (GATT status " + st + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }

    @Override
    public byte[] poll(long timeoutMs) throws InterruptedException, IOException {
        byte[] f = inbox.poll(timeoutMs, TimeUnit.MILLISECONDS);
        if (f != null && f.length == 0) {
            if (!connected) throw new IOException("ring disconnected");
            return null;
        }
        if (f == null && !connected) throw new IOException("ring disconnected");
        return f;
    }

    @Override
    public void clearInbox() {
        inbox.clear();
    }

    public void close() {
        Gatt.close(gatt);
        connected = false;
        gatt = null;
    }
}
