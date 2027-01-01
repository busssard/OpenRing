package app.openring.ui;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.openring.ble.RingManager;
import app.openring.ble.RingScanner;
import app.openring.ble.WatchLink;
import app.openring.core.PermissionAsk;
import app.openring.core.RingGate;
import app.openring.core.WatchCheck;
import app.openring.core.rings.RingFamily;
import app.openring.data.Prefs;

/**
 * The Device check (issue #251, phase 1a, once the Watch check; issue #418, phase 1): scan, pick a ring or watch, one short
 * look at its Bluetooth layout, a report to copy. A Withings watch is listened to as before; any other device is only
 * looked at and gets the one line of its family ({@link RingFamily}), which only names it and never picks it.
 * No pairing, nothing stored; the report lives in this screen only. The ring always wins: the check runs only when it
 * can take the ring lock at once ({@link RingGate#takeIfFree} through {@link RingManager#whileRingFree(Runnable, String)}) and holds it for the session (at most 30 s), so the
 * phone never keeps two links. The scan stops in {@link #onPause}, the session in {@link #onStop} (a pairing dialog pauses the screen). Demo mode never touches Bluetooth: it shows
 * {@link WatchCheck#demoFound} and {@link WatchCheck#demoReport} through the same screen code.
 */
public final class WatchActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean demo, resumed, askedPermission, permissionBlocked, quietDenial;
    private LinearLayout listBox, reportCard, issueBox;
    private TextView scanStatus, issueText, issueButton, scanButton, reportStatus, reportText;
    /** What the report holds, the copy with bytes and its warning (a Withings watch only), what to do with it (issue #418). */
    private TextView reportNote, copyButton, copyBytes, privateNote, sendBack;
    private RingScanner.Watch scan;
    private long scanUntil;
    /** What the scan heard, by address; written on a Bluetooth thread. */
    private final Map<String, WatchCheck.Found> found = new HashMap<String, WatchCheck.Found>();
    private volatile boolean stopped;
    private Thread session;
    /** The addresses in the order their rows are shown now, each row's two texts, and the newest of each device (review of #270). */
    private final List<String> shownOrder = new ArrayList<String>();
    private final Map<String, TextView[]> rowTexts = new HashMap<String, TextView[]>();
    private final Map<String, WatchCheck.Found> latest = new HashMap<String, WatchCheck.Found>();
    /** The last report: in memory only, gone with the screen. */
    private WatchCheck.Report report;
    /** The device of the last check, for Use this watch for syncing (issue #251, phase 1b). */
    private String checkedAddress, checkedName;
    private TextView useButton;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        demo = Prefs.of(this).demo();
        scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.vbox(this);
        int p = Ui.dp(this, 16);
        root.setPadding(p, Ui.dp(this, 12), p, p);
        scroll.addView(root);

        LinearLayout top = Ui.hbox(this);
        android.widget.ImageView back = new android.widget.ImageView(this);
        back.setImageResource(app.openring.R.drawable.ic_chevron_left);
        back.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT_2));
        int bp = Ui.dp(this, 8);
        back.setPadding(bp, bp, bp, bp);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        top.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        top.addView(Ui.h1(this, WatchCheck.TITLE));
        root.addView(top);
        root.addView(Ui.gap(this, 8));

        LinearLayout intro = Ui.card(this);
        intro.addView(Ui.body(this, WatchCheck.INTRO));
        if (demo) {
            intro.addView(Ui.gap(this, 8));
            intro.addView(Ui.text(this, WatchCheck.DEMO, 13, Ui.WARN, Ui.REGULAR));
        }
        root.addView(intro);

        // ---- the scan ----
        LinearLayout scanCard = Ui.card(this);
        scanCard.addView(Ui.caption(this, "Nearby"));
        scanCard.addView(Ui.gap(this, 6));
        scanStatus = Ui.text(this, "", 14, Ui.TEXT, Ui.REGULAR);
        scanCard.addView(scanStatus);
        scanCard.addView(Ui.text(this, WatchCheck.SIGNAL, 12, Ui.TEXT_3, Ui.REGULAR));
        issueBox = Ui.vbox(this);
        issueText = Ui.text(this, "", 13, Ui.WARN, Ui.REGULAR);
        issueBox.addView(issueText);
        issueButton = Ui.button(this, "Allow", Ui.OXY, true);
        LinearLayout.LayoutParams il = Ui.matchWrap();
        il.setMargins(0, Ui.dp(this, 8), 0, 0);
        issueBox.addView(issueButton, il);
        issueBox.setVisibility(View.GONE);
        scanCard.addView(issueBox, Ui.matchWrap());
        listBox = Ui.vbox(this);
        scanCard.addView(listBox, Ui.matchWrap());
        scanButton = Ui.smallButton(this, "Scan again", Ui.OXY);
        scanButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startScan();
            }
        });
        LinearLayout.LayoutParams sl = Ui.matchWrap();
        sl.setMargins(0, Ui.dp(this, 10), 0, 0);
        scanCard.addView(scanButton, sl);
        root.addView(scanCard);

        // ---- the report ----
        reportCard = Ui.card(this);
        reportCard.addView(Ui.caption(this, "Report"));
        reportCard.addView(Ui.gap(this, 6));
        reportStatus = Ui.text(this, "", 14, Ui.TEXT, Ui.REGULAR);
        reportCard.addView(reportStatus);
        reportCard.addView(Ui.gap(this, 8));
        reportText = Ui.text(this, "", 11, Ui.TEXT_2, android.graphics.Typeface.MONOSPACE);
        reportText.setTextIsSelectable(true);
        reportCard.addView(reportText);
        reportCard.addView(Ui.gap(this, 8));
        reportNote = Ui.text(this, WatchCheck.REPORT_NOTE, 12, Ui.TEXT_3, Ui.REGULAR);
        reportCard.addView(reportNote);
        TextView copy = copyButton = Ui.button(this, "Copy the report", Ui.SLEEP, true);
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copy(false);
            }
        });
        LinearLayout.LayoutParams cl = Ui.matchWrap();
        cl.setMargins(0, Ui.dp(this, 10), 0, 0);
        reportCard.addView(copy, cl);
        copyBytes = Ui.smallButton(this, "Copy with message bytes", Ui.WARN);
        copyBytes.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copy(true);
            }
        });
        LinearLayout.LayoutParams bl = Ui.matchWrap();
        bl.setMargins(0, Ui.dp(this, 8), 0, 0);
        reportCard.addView(copyBytes, bl);
        privateNote = Ui.text(this, WatchCheck.PRIVATE, 12, Ui.WARN, Ui.REGULAR);
        reportCard.addView(privateNote);
        reportCard.addView(Ui.gap(this, 10));
        // the watch's lines of #251, or for a ring the one line of its family (issue #418)
        sendBack = Ui.text(this, WatchCheck.SEND_BACK, 13, Ui.TEXT_2, Ui.REGULAR);
        reportCard.addView(sendBack);
        // phase 1b: a checked Withings watch can be the one this app syncs
        useButton = Ui.button(this, "Use this watch for syncing", Ui.OXY, true);
        useButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                useWatch();
            }
        });
        LinearLayout.LayoutParams ul = Ui.matchWrap();
        ul.setMargins(0, Ui.dp(this, 12), 0, 0);
        reportCard.addView(useButton, ul);
        useButton.setVisibility(View.GONE);
        reportCard.setVisibility(View.GONE);
        root.addView(reportCard);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (demo) {
            showDemo();
            return;
        }
        // granted in the app's settings meanwhile: forget the refusal, Android asks afresh if it takes it back (#140)
        if (Permissions.granted(this)) permissionBlocked = quietDenial = false;
        Permissions.remember(this);
        if (session == null) startScan();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        h.removeCallbacks(refresh);
        h.removeCallbacks(retry);
        stopScan();
    }

    /**
     * The session stops here, not in onPause (review of #270): Android's pairing dialog over this screen pauses it, and
     * the check must go on while the person taps Cancel there. Leaving the screen or the app stops it.
     */
    @Override
    protected void onStop() {
        super.onStop();
        // the link is closed and the ring lock given back within a moment; the report so far stays
        stopped = true;
        if (session != null) session.interrupt();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        // the same rule as Find my ring: after a second refusal only the app's settings can switch it on (issue #140)
        PermissionAsk.Answer a = Permissions.answer(this, perms, results, quietDenial);
        if (askedPermission) {
            permissionBlocked = a.blocked;
            quietDenial = a.quiet;
        }
        if (resumed && !demo) startScan();
    }

    // ------------------------------------------------------------------ scan

    private final Runnable retry = new Runnable() {
        @Override
        public void run() {
            if (resumed) startScan();
        }
    };

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            showList();
            if (scan == null) return;
            if (SystemClock.elapsedRealtime() >= scanUntil) {
                stopScan();
                showList();
                return;
            }
            h.postDelayed(this, 500);
        }
    };

    void startScan() {
        if (demo || !resumed || scan != null || session != null) return;
        issueBox.setVisibility(View.GONE);
        if (!Permissions.granted(this)) {
            // the texts Watch setup shows too (issue #401)
            String what = PermissionAsk.findText("the device", Build.VERSION.SDK_INT, permissionBlocked);
            if (permissionBlocked) {
                issue(what, PermissionAsk.SETTINGS_BUTTON,
                        new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", getPackageName(), null)));
            } else {
                issue(what, PermissionAsk.ALLOW_BUTTON, null);
            }
            return;
        }
        if (Build.VERSION.SDK_INT < 31 && !Permissions.locationOn(this)) {
            issue(PermissionAsk.LOCATION_OFF, PermissionAsk.LOCATION_BUTTON, new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            return;
        }
        BluetoothAdapter a = RingScanner.adapter(this);
        if (a == null || !a.isEnabled()) {
            issue("Bluetooth is off. Switch it on to find the device.", "Open Bluetooth settings", new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
            return;
        }
        long wait = RingScanner.startWaitMs();
        if (wait > 0) {
            // Android blocks the sixth scan start in 30 seconds; the ring's scans count too
            scanStatus.setText("Android allows only a few scans in a row. Scanning again in " + ((wait + 999) / 1000) + " s.");
            h.postDelayed(retry, wait);
            return;
        }
        synchronized (found) {
            found.clear();
        }
        scan = RingScanner.scanAll(this, new RingScanner.Any() {
            @Override
            public void onFound(ScanResult r) {
                heard(r);
            }

            @Override
            public void onScanFailed(final int code) {
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        stopScan();
                        scanStatus.setText("Android stopped the scan (error " + code + "). Tap Scan again in a minute.");
                    }
                });
            }
        });
        if (scan == null) {
            scanStatus.setText("The scan could not start. Tap Scan again in a minute.");
            return;
        }
        scanUntil = SystemClock.elapsedRealtime() + WatchCheck.SCAN_MS;
        h.post(refresh);
    }

    void stopScan() {
        if (scan != null) scan.stop();
        scan = null;
    }

    /** One advertisement (Bluetooth thread): kept by address with its newest signal. */
    void heard(ScanResult r) {
        String addr = r.getDevice().getAddress();
        ScanRecord rec = r.getScanRecord();
        String name = advertisedName(r);
        synchronized (found) {
            WatchCheck.Found f = found.get(addr);
            if (f == null) found.put(addr, f = new WatchCheck.Found(addr, name, r.getRssi()));
            f.rssi = r.getRssi();
            if (name != null) f.name = name;
            List<ParcelUuid> uuids = rec == null ? null : rec.getServiceUuids();
            if (uuids != null) for (ParcelUuid u : uuids) f.service(u.getUuid().toString());
            // Oura's maker data, as RingScanner.isOura reads it: the person's own ring is named, never connected to
            if (rec != null && rec.getManufacturerSpecificData(app.openring.core.Protocol.COMPANY_ID) != null) f.ouraMaker = true;
            // Garmin's maker data: the second sign for a Garmin model name that is also an ordinary word (issue #570)
            if (rec != null && rec.getManufacturerSpecificData(app.openring.core.rings.RingFamily.GARMIN_COMPANY_ID) != null) f.garminMaker = true;
        }
    }

    /**
     * The name a device advertises, else the name Android knows for it (null when Android refuses it without the
     * Bluetooth permission). Shared with Watch setup.
     */
    static String advertisedName(ScanResult r) {
        ScanRecord rec = r.getScanRecord();
        String name = rec == null ? null : rec.getDeviceName();
        if (name != null) return name;
        try {
            return r.getDevice().getName();
        } catch (SecurityException e) {
            return null;
        }
    }

    void issue(String text, String button, final Intent open) {
        issueText.setText(text);
        issueButton.setText(button);
        issueButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (open == null) {
                    askedPermission = true;
                    Permissions.request(WatchActivity.this);
                    return;
                }
                try {
                    startActivity(open);
                } catch (RuntimeException e) {
                    startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
                }
            }
        });
        issueBox.setVisibility(View.VISIBLE);
        scanStatus.setText("Not scanning");
        clearRows();
    }

    void clearRows() {
        listBox.removeAllViews();
        shownOrder.clear();
        rowTexts.clear();
    }

    /**
     * The scan list; tap a row to check that device. While the scan runs a row keeps its place and its view (only its
     * texts change, new devices are added below), so a row never moves or is replaced under the finger and a tap checks
     * the device it shows (review of #270). Once the scan ends the list is sorted strongest first.
     */
    void showList() {
        List<WatchCheck.Found> all;
        synchronized (found) {
            all = new ArrayList<WatchCheck.Found>();
            for (WatchCheck.Found f : found.values()) {
                WatchCheck.Found c = new WatchCheck.Found(f.address, f.name, f.rssi);
                for (String s : f.services) c.service(s);
                c.ouraMaker = f.ouraMaker;
                c.garminMaker = f.garminMaker;
                all.add(c);
            }
        }
        boolean running = scan != null;
        all = WatchCheck.shown(all); // devices without a name are left out unless of a known family (a Withings watch, a ring)
        all = running ? WatchCheck.stableOrder(shownOrder, all) : WatchCheck.strongestFirst(all);
        if (all.isEmpty()) scanStatus.setText(running ? "Scanning. Keep the ring or watch next to the phone." : WatchCheck.NOTHING_FOUND);
        else scanStatus.setText(running ? "Scanning, tap your ring or watch to check it." : demo ? "Made up devices nearby. Tap one to see an example report." : "Tap your ring or watch to check it.");
        scanButton.setVisibility(running || demo || session != null ? View.GONE : View.VISIBLE);
        latest.clear();
        for (WatchCheck.Found f : all) latest.put(f.address, f);
        // the rows shown stay when the new order starts with them; otherwise (a new scan, the sort at its end) all are built again
        boolean keep = all.size() >= shownOrder.size();
        for (int i = 0; keep && i < shownOrder.size(); i++) keep = shownOrder.get(i).equals(all.get(i).address);
        if (!keep) clearRows();
        for (int i = 0; i < all.size(); i++) {
            WatchCheck.Found f = all.get(i);
            // a Withings watch or a ring of a known family stands out (issue #418)
            int color = WatchCheck.family(f) != RingFamily.UNKNOWN ? Ui.OXY : Ui.TEXT;
            if (i < shownOrder.size()) {
                TextView[] t = rowTexts.get(f.address);
                t[0].setText(WatchCheck.title(f));
                t[0].setTextColor(color);
                t[1].setText(WatchCheck.detail(f));
                continue;
            }
            final String address = f.address;
            LinearLayout row = Ui.vbox(this);
            int pv = Ui.dp(this, 8);
            row.setPadding(0, pv, 0, pv);
            TextView title = Ui.text(this, WatchCheck.title(f), 16, color, Ui.MEDIUM);
            TextView detail = Ui.text(this, WatchCheck.detail(f), 12, Ui.TEXT_3, Ui.REGULAR);
            row.addView(title);
            row.addView(detail);
            row.setClickable(true);
            // a visible press, so a tap shows it was taken
            android.util.TypedValue tv = new android.util.TypedValue();
            if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) row.setBackgroundResource(tv.resourceId);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // the device this row shows, with its newest signal
                    WatchCheck.Found now = latest.get(address);
                    if (now != null) pick(now);
                }
            });
            listBox.addView(Ui.divider(this));
            listBox.addView(row, Ui.matchWrap());
            shownOrder.add(address);
            rowTexts.put(address, new TextView[] {title, detail});
        }
    }

    // ------------------------------------------------------------------ check

    void showDemo() {
        synchronized (found) {
            found.clear();
            for (WatchCheck.Found f : WatchCheck.demoFound()) found.put(f.address, f);
        }
        showList();
        if (report != null) showReport(report);
        else if (getIntent().getBooleanExtra("demo_ring", false)) pick(WatchCheck.demoDevice(WatchCheck.DEMO_RING)); // the made up QRing ring (issue #418)
        else if (getIntent().getBooleanExtra("demo_oura", false)) pick(WatchCheck.demoDevice(WatchCheck.DEMO_OURA)); // the made up Oura ring (issue #458)
        else if (getIntent().getBooleanExtra("demo_report", false)) pick(WatchCheck.demoFound().get(1));
    }

    /** Checks the device in {@code f}: in demo mode the made up report, otherwise one short session holding the ring lock. */
    void pick(final WatchCheck.Found f) {
        if (session != null) return;
        checkedAddress = f.address;
        checkedName = WatchCheck.title(f);
        if (WatchCheck.family(f) == RingFamily.OURA) {
            // the person's own Oura ring (review of #430): named from the scan alone, never connected to, so the ring
            // lock is not taken and a sync is never kept waiting or disturbed
            showReport(report = WatchCheck.ouraReport(f));
            return;
        }
        if (demo) {
            showReport(report = WatchCheck.demoReport(f));
            return;
        }
        stopScan();
        h.removeCallbacks(refresh);
        BluetoothAdapter a = RingScanner.adapter(this);
        if (a == null || !a.isEnabled()) {
            startScan(); // says Bluetooth is off
            return;
        }
        final BluetoothDevice device = a.getRemoteDevice(f.address);
        final Context app = getApplicationContext();
        final RingManager ring = RingManager.get(this);
        reportCard.setVisibility(View.VISIBLE);
        showReportCard();
        reportStatus.setText("Checking " + WatchCheck.title(f) + ", this takes up to 30 seconds. " + WatchCheck.PAIR_NOTE);
        reportText.setText("");
        stopped = false;
        session = new Thread(new Runnable() {
            @Override
            public void run() {
                final WatchCheck.Report[] r = new WatchCheck.Report[1];
                // the ring always wins: no wait for it, and while the check holds the lock a ring task waits as for Live;
                // the ring's status line says "Watch check running" meanwhile and busy() is true (review of #270)
                ring.whileRingFree(new Runnable() {
                    @Override
                    public void run() {
                        r[0] = WatchLink.check(app, device, WatchCheck.title(f), f.rssi, WatchCheck.family(f), new app.openring.ble.GattLink.Log() {
                            @Override
                            public void log(String msg) {
                                ring.log(msg);
                            }
                        }, new WatchLink.Stop() {
                            @Override
                            public boolean stopped() {
                                return stopped;
                            }
                        });
                    }
                }, WatchCheck.RUNNING);
                final WatchCheck.Report done = r[0];
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        session = null;
                        if (isFinishing() || isDestroyed()) return;
                        if (done == null) {
                            reportStatus.setText(WatchCheck.BUSY);
                            reportText.setText("");
                        } else {
                            WatchCheck.settle(f, done); // names its family from the scan, the layout and the maker
                            showReport(report = done);
                        }
                        showList();
                    }
                });
            }
        }, "watch check");
        session.start();
        showList();
    }

    /** The page; scrolled to the report when a check starts or ends, which sits below a long list of nearby devices. */
    private ScrollView scroll;

    /** Brings the report card into view after layout (it is below the list, so a tap seemed to do nothing). */
    void showReportCard() {
        if (scroll == null || reportCard == null) return;
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.smoothScrollTo(0, Math.max(0, reportCard.getTop() - Ui.dp(WatchActivity.this, 8)));
            }
        });
    }

    void showReport(WatchCheck.Report r) {
        reportCard.setVisibility(View.VISIBLE);
        showReportCard();
        reportStatus.setText(WatchCheck.outcome(r));
        if (WatchCheck.pairedDuring(r)) reportStatus.append("\n" + WatchCheck.pairedNow(r));
        // the person's own Oura ring was never connected to: no report, note or Copy, only the outcome and its line
        boolean shows = WatchCheck.showsReport(r);
        reportText.setText(shows ? WatchCheck.text(r, false) : "");
        reportText.setVisibility(shows ? View.VISIBLE : View.GONE);
        reportNote.setText(WatchCheck.reportNote(r));
        reportNote.setVisibility(shows ? View.VISIBLE : View.GONE);
        copyButton.setVisibility(shows ? View.VISIBLE : View.GONE);
        sendBack.setText(WatchCheck.sendBack(r));
        // nothing was listened to on a ring: no message bytes to copy, nothing private to warn about
        copyBytes.setVisibility(shows && r.listen ? View.VISIBLE : View.GONE);
        privateNote.setVisibility(shows && r.listen ? View.VISIBLE : View.GONE);
        boolean withings = false;
        for (WatchCheck.Service s : r.services) withings |= WatchCheck.withings(s.uuid);
        useButton.setVisibility(withings && checkedAddress != null ? View.VISIBLE : View.GONE);
    }

    /** Saves the checked watch as the one to sync (issue #251, phase 1b); demo mode never does. */
    void useWatch() {
        if (demo) {
            Toast.makeText(this, app.openring.ble.WatchSync.DEMO, Toast.LENGTH_SHORT).show();
            return;
        }
        if (checkedAddress == null) return;
        Prefs.of(this).setWatch(checkedAddress, checkedName);
        app.openring.sync.SyncJob.schedule(this);
        RingManager.get(this).log("watch: added for syncing");
        Toast.makeText(this, "Added. Sync it in Settings, Watch.", Toast.LENGTH_SHORT).show();
        finish();
    }

    void copy(boolean bytes) {
        if (!WatchCheck.showsReport(report)) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        ClipData clip = ClipData.newPlainText(bytes ? "Open Ring device check, private" : "Open Ring device check", WatchCheck.text(report, bytes));
        if (bytes && Build.VERSION.SDK_INT >= 33) {
            // Android 13 and newer then hide the copied text in their clipboard preview
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true);
            clip.getDescription().setExtras(extras);
        }
        cm.setPrimaryClip(clip);
        Toast.makeText(this, bytes ? "Copied, with the private message bytes" : "Copied", Toast.LENGTH_SHORT).show();
    }
}
