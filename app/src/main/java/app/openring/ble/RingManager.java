package app.openring.ble;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantLock;

import app.openring.core.ConnectPlan;
import app.openring.core.EventCodec;
import app.openring.core.Hex;
import app.openring.core.LiveTimers;
import app.openring.core.ModeRestore;
import app.openring.core.HistoryBatch;
import app.openring.core.Protocol;
import app.openring.core.RingClient;
import app.openring.core.RingConnect;
import app.openring.core.RingEvent;
import app.openring.core.RingTasks;
import app.openring.core.SyncError;
import app.openring.core.Texts;
import app.openring.data.Analyzer;
import app.openring.data.Db;
import app.openring.data.Prefs;

/**
 * Everything that talks to the ring: sync, pairing, live heart rate, feature switches and the
 * factory reset. Operations are serialised (the ring has a single BLE link). The flow follows
 * open_health's RingSession: authenticate, Ring 5 stream setup, time sync, sleep analysis
 * trigger, then the checkpointed history drain with cursor rebase on reboot.
 */
@SuppressLint("MissingPermission")
public final class RingManager {
    public interface Listener {
        void onRingStatus();
    }

    public interface Callback {
        void done(boolean ok, String message);
    }

    public interface LiveListener {
        void onBeat(int bpm, int ibiMs);

        void onLiveState(String state);

        /** Other live values: "spo2" (%), "spo2_hr" (bpm), "temp" (sensor C). */
        void onValue(String kind, double value);

        /**
         * Measurements the ring stored in the last seconds, oldest first: "ibi" (clean beat to beat
         * intervals in ms, the only source of live HRV), "hr" (always on heart rate in bpm, about
         * 1.92 s apart; an average, so heart rate only, issue #152) or "spo2" (one percent per second).
         */
        void onSeries(String kind, int[] values);
    }

    /** Live accelerometer samples for game mode. */
    public interface MotionListener {
        void onSamples(List<int[]> xyz);

        void onMotionState(String state, boolean streaming);
    }

    /** Sees every batch a download stores (used by live mode to read fresh samples). */
    public interface EventObserver {
        void onEvents(List<RingEvent> events);
    }

    private static RingManager instance;

    public static synchronized RingManager get(Context c) {
        if (instance == null) instance = new RingManager(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /**
     * The ring lock, shared with the code that swaps the database file (restore, entering demo mode), which runs only
     * while it holds it and no sync is counted (core/RingGate, issue #219).
     */
    private final ReentrantLock op = app.openring.core.RingGate.RING.op;
    private final List<Listener> listeners = new ArrayList<Listener>();
    private final LinkedList<String> logLines = new LinkedList<String>();
    private volatile String status = "";
    private volatile boolean busy;
    /** Syncs running, download or analysis (issue #21); a swap of the database waits for them (issue #219). */
    private final java.util.concurrent.atomic.AtomicInteger syncs = app.openring.core.RingGate.RING.syncs;
    /** Syncs past their download, analysing; they no longer hold the ring (issue #21). */
    private final java.util.concurrent.atomic.AtomicInteger analysing = new java.util.concurrent.atomic.AtomicInteger();
    private volatile double progress = -1;
    /** The sync under way is the background job's: its line says so (issue #478, display only). */
    private volatile boolean shownBackground;
    /** Live session tokens and the blood oxygen choice (issue #153). */
    private final app.openring.core.LiveSessions live = new app.openring.core.LiveSessions();
    private volatile RingClient current;
    /** The sync whose download holds the ring now; a stop for a sync reaches only that one (issue #43). */
    private final app.openring.core.RingTasks.Owner downloader = new app.openring.core.RingTasks.Owner();
    /** Guards {@link #syncs} when a sync ends and {@link #endLeft}, so the last sync shows the final line (issue #43). */
    private final Object syncEnd = new Object();
    /** The final line of a sync that ended while another one still ran; the last one shows it if it has none. */
    private String endLeft;
    private volatile boolean cancelRequested;

    private RingManager(Context c) {
        ctx = c;
    }

    // ------------------------------------------------------------------- status bus

    public void addListener(Listener l) {
        synchronized (listeners) {
            listeners.add(l);
        }
    }

    public void removeListener(Listener l) {
        synchronized (listeners) {
            listeners.remove(l);
        }
    }

    public String status() {
        return status;
    }

    /** A ring task runs, or a sync is still analysing what it downloaded (the ring is free then). */
    public boolean busy() {
        return busy || syncs.get() > 0;
    }

    /** This app holds a Bluetooth connection to the ring right now (the ring then stops advertising). */
    public boolean linked() {
        return current != null;
    }

    /** Sync progress 0..1, or -1 when unknown. */
    public double progress() {
        return progress;
    }

    /**
     * Tells the screens that a line they show changed, on the main thread (the watch sync's line, issue #478). Display
     * only: it posts to the listeners and touches nothing else.
     */
    public void showChanged() {
        notifyListeners();
    }

    public List<String> logLines() {
        synchronized (logLines) {
            return new ArrayList<String>(logLines);
        }
    }

    private void notifyListeners() {
        main.post(new Runnable() {
            @Override
            public void run() {
                List<Listener> copy;
                synchronized (listeners) {
                    copy = new ArrayList<Listener>(listeners);
                }
                for (Listener l : copy) l.onRingStatus();
            }
        });
    }

    /** A "took:" line for the Log tab with the time since {@code start} and the memory in use (owner's wish of 28 November). */
    void logTook(String what, long start, String detail) {
        Runtime r = Runtime.getRuntime();
        log(app.openring.core.Speed.took(what, android.os.SystemClock.elapsedRealtime() - start, detail, r.totalMemory() - r.freeMemory(), r.maxMemory()));
    }

    public void log(String msg) {
        SimpleDateFormat f = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);
        f.setTimeZone(TimeZone.getDefault());
        synchronized (logLines) {
            logLines.add(f.format(new Date()) + "  " + msg);
            while (logLines.size() > 600) logLines.removeFirst();
        }
        android.util.Log.i("OpenRing", msg);
        notifyListeners();
    }

    /** Prefs as the store of the measurement modes still to be put back on the ring (issue #221). */
    private ModeRestore.Store modeStore() {
        final Prefs prefs = Prefs.of(ctx);
        return new ModeRestore.Store() {
            @Override
            public int pending(int feature) {
                return prefs.pendingMode(feature);
            }

            @Override
            public void setPending(int feature, int mode) {
                prefs.setPendingMode(feature, mode);
            }
        };
    }

    /**
     * Sends the measurement modes Live or the finder left to be put back (issue #221), each on its own; a refusal or a
     * dropped link only goes to the log and stays pending for the next connection. Sends nothing when none is pending.
     */
    private void restoreModes(final RingClient c, final String who) throws InterruptedException {
        ModeRestore.restorePending(new ModeRestore.Ring() {
            @Override
            public boolean setMode(int feature, int mode) throws IOException, InterruptedException {
                return c.setFeatureMode(feature, mode);
            }
        }, modeStore(), new ModeRestore.Log() {
            @Override
            public void log(String line) {
                RingManager.this.log(who + ": " + line);
            }
        });
    }

    /**
     * Status line of a ring task. While a sync analyses (the ring is free then, issue #21) the
     * line keeps saying "Analysing" and other tasks only write to the log.
     */
    private void setStatus(String s) {
        if (analysing.get() > 0) {
            log(s);
            return;
        }
        forceStatus(s);
    }

    /**
     * The demo rule of {@code core/RingTasks.demoRefusal} for now: null when a ring task may connect and store, otherwise
     * the raw text {@link SyncError#DEMO_RING} (issue #185). Demo mode never uses the ring and its file never gets ring data.
     */
    private String demoRefusal() {
        return demoRefusal(Db.get(ctx));
    }

    private String demoRefusal(Db db) {
        return RingTasks.demoRefusal(Prefs.of(ctx).demo(), Db.DEMO.equals(db.fileName));
    }

    /** The database a ring task stores into: always the real one, never the demo file (issue #185). */
    private Db ringDb() throws IOException {
        Db db = Db.get(ctx);
        String demo = demoRefusal(db);
        if (demo != null) throw new IOException(demo);
        return db;
    }

    /** Status line of the sync itself, also while it analyses. */
    private void forceStatus(String s) {
        status = s;
        log(s);
    }

    private final GattLink.Log glog = new GattLink.Log() {
        @Override
        public void log(String msg) {
            RingManager.this.log(msg);
        }
    };

    // --------------------------------------------------------------------- linking

    private static final class Session {
        GattLink link;
        RingClient client;
        boolean scanned;
    }

    private Session open(boolean anyRing, Set<String> exclude) throws IOException, InterruptedException {
        return open(anyRing, exclude, ConnectPlan.PERSON);
    }

    /** Connects as {@code plan} says: the background job scans briefly, everything else as a sync the person starts (issue #195). */
    private Session open(boolean anyRing, Set<String> exclude, ConnectPlan plan) throws IOException, InterruptedException {
        // every connection starts here: none in demo mode, whichever path asks (issue #185)
        String demo = demoRefusal();
        if (demo != null) throw new IOException(demo);
        BluetoothAdapter a = RingScanner.adapter(ctx);
        if (a == null) throw new IOException("This phone has no Bluetooth");
        if (!a.isEnabled()) throw new IOException(SyncError.BLUETOOTH_OFF_TEXT);
        Prefs p = Prefs.of(ctx);
        String addr = p.address();
        Session s = new Session();
        // the background job never asks Android to pair (issue #232); everything else may, as before
        boolean allowBond = RingConnect.allowBond(plan.background);
        if (!anyRing && addr != null && (exclude == null || !exclude.contains(addr))) {
            BluetoothDevice d = a.getRemoteDevice(addr);
            setStatus("Connecting to your ring");
            for (int attempt = 1; attempt <= plan.directTries && s.link == null; attempt++) {
                try {
                    s.link = GattLink.open(ctx, d, glog, plan.directMs, allowBond, true);
                } catch (IOException e) {
                    log("direct connect attempt " + attempt + " failed (" + e.getMessage() + ")");
                    // a lost bond stays lost: no second connect and no scan for the same ring (issue #232)
                    if (SyncError.kind(e.getMessage()) == SyncError.Kind.BOND_LOST) throw e;
                    if (attempt < plan.directTries) Thread.sleep(plan.directGapMs);
                }
            }
            if (s.link == null) log("scanning instead");
        }
        if (s.link == null) {
            setStatus("Looking for your ring");
            BluetoothDevice d = RingScanner.find(ctx, anyRing ? null : addr, exclude, plan.scanMs, plan.lowLatency, plan.widen, glog);
            if (d == null) {
                throw new IOException("No ring found. Put it on its charger next to the phone, and close the Oura app if it is installed.");
            }
            setStatus("Connecting to your ring");
            try {
                s.link = GattLink.open(ctx, d, glog, plan.connectMs, allowBond, RingConnect.same(addr, d.getAddress()));
            } catch (IOException e) {
                // carries the address, so openLoggedIn can leave this ring out and scan again (issue #232)
                if (SyncError.NOT_PAIRED_RING.equals(e.getMessage())) throw new NotPaired(d.getAddress(), e);
                throw e;
            }
            s.scanned = true;
        }
        heard(s); // for the ring finder (issue #74)
        s.client = new RingClient(s.link);
        s.client.setLog(new RingClient.Log() {
            @Override
            public void log(String msg) {
                RingManager.this.log(msg);
            }
        });
        current = s.client;
        return s;
    }

    private void close(Session s) {
        current = null;
        if (s != null && s.link != null) {
            heard(s);
            s.link.close();
        }
    }

    /**
     * Notes "last heard" for Find my ring (issue #74) when the link is the saved ring, never for another ring that answered
     * or before an address is saved (issue #241, {@code core/RingConnect.noteHeard}).
     */
    private void heard(Session s) {
        Prefs p = Prefs.of(ctx);
        if (RingConnect.noteHeard(p.address(), s.link.device().getAddress())) p.setLastHeard(System.currentTimeMillis() / 1000);
    }

    /** How a ring task logs in on a link {@link #openLoggedIn} just connected (issue #241). */
    private abstract static class Login {
        /** Set once a link connected, also when the log in failed after that (the sync's rounds, issue #195). */
        boolean connected;

        /** The steps up to and with the key check; an {@link RingClient.AuthException} is a refused key. */
        abstract void run(Session s) throws IOException, InterruptedException;

        /** Checked before a new scan after a refused key: true ends the task with {@link #stopError()}. */
        boolean stopped() {
            return false;
        }

        /** The error of a task stopped between two scans. */
        IOException stopError() {
            return new IOException("cancelled");
        }
    }

    /** Whether a task on the ring was left or stopped meanwhile (Live, Find my ring, the games: their tokens). */
    private interface Gone {
        boolean gone();
    }

    /** Logs in with the saved key only, for Settings, Live, the games and Find my ring; {@code gone} (or null) ends it between scans. */
    private static Login key(final byte[] key, final Gone gone) {
        return new Login() {
            @Override
            void run(Session s) throws IOException, InterruptedException {
                s.client.authenticate(key);
            }

            @Override
            boolean stopped() {
                return gone != null && gone.gone();
            }
        };
    }

    /** Live was left or a newer session took over (issue #187): no new scan for it. */
    private Gone liveLeft(final int token) {
        return new Gone() {
            @Override
            public boolean gone() {
                return !live.isCurrent(token);
            }
        };
    }

    /** Find my ring was closed or started again. */
    private Gone fingerLeft(final int token) {
        return new Gone() {
            @Override
            public boolean gone() {
                return token != fingerToken.get();
            }
        };
    }

    /** The game stopped its motion or started it again. */
    private Gone motionLeft(final int token) {
        return new Gone() {
            @Override
            public boolean gone() {
                return token != motionToken.get();
            }
        };
    }

    /** The scan's ring is not paired with this phone and the background job does not ask (issue #232); {@code address} for the rule. */
    private static final class NotPaired extends IOException {
        final String address;

        NotPaired(String address, IOException cause) {
            super(cause.getMessage(), cause);
            this.address = address;
        }
    }

    /** A sync stopped while it connected (issue #193): no request is made, the sync ends as "Sync stopped". */
    private static final class SyncStopped extends IOException {
        SyncStopped() {
            super("Sync stopped");
        }
    }

    /**
     * Connects to the person's ring and logs in with {@code login}, for the sync and every other task on the ring but
     * pairing and the factory reset (issue #241): a ring the scan found that refuses the key is closed, left out
     * ({@code exclude}) and the scan runs again, at most {@link RingConnect#MAX_OTHERS} times, the rule the sync always had.
     * A refusal after that ends with {@link SyncError#OTHER_RINGS} when only other rings refused ({@code RingConnect.refused}),
     * otherwise with the key error as before. Any failure closes the link it opened; the session is returned logged in.
     */
    private Session openLoggedIn(ConnectPlan plan, Set<String> exclude, Login login) throws IOException, InterruptedException {
        for (int round = 0; ; round++) {
            // a stop or a left screen after a refused key, before the new scan, as the sync's loop checked it (issue #193)
            if (round > 0 && login.stopped()) throw login.stopError();
            // only this round's link counts: a new scan that finds nothing is a round that did not connect, as before
            login.connected = false;
            Session s;
            try {
                s = open(false, exclude, plan);
            } catch (NotPaired e) {
                // the background job's scan found a ring never paired with this phone: left out like a refused key (#232)
                if (!RingConnect.afterUnpaired(e.address, Prefs.of(ctx).address(), exclude)) throw e;
                log("a ring not paired with this phone answered first; scanning again");
                continue;
            }
            login.connected = true;
            boolean in = false;
            try {
                login.run(s);
                in = true;
                return s;
            } catch (RingClient.AuthException e) {
                // the saved ring's refusal ends at once with the key error (review of #544); another ring is left out
                String raw = RingConnect.afterRefusal(s.scanned, e.state, s.link.device().getAddress(), Prefs.of(ctx).address(), exclude, SyncError.raw(e));
                if (raw == null) {
                    log("a different ring answered first; scanning again");
                    continue;
                }
                if (raw.equals(SyncError.raw(e))) throw e;
                log("only other rings answered and refused the key");
                throw new RingClient.AuthException(e.state, raw);
            } finally {
                if (!in) close(s);
            }
        }
    }

    /** One sync, so a stop can name it (issue #43). */
    public static final class SyncTicket {
        volatile boolean stop;
        /** The background job's sync: it connects with {@link ConnectPlan#BACKGROUND} (issue #195). */
        final boolean background;

        /** A sync the person started (the sync service, also when the app opens). */
        public SyncTicket() {
            this(false);
        }

        private SyncTicket(boolean background) {
            this.background = background;
        }

        /** A sync of the background job, which nobody watches: a short scan and one round fewer (issue #195). */
        public static SyncTicket background() {
            return new SyncTicket(true);
        }

        /** Android stopped the job this ticket belongs to (the watch sync after the ring's then does not start, issue #251). */
        public boolean stopped() {
            return stop;
        }
    }

    /**
     * Stop the sync of {@code t} (the background job when Android ends it). It reaches the ring only
     * while that sync's download holds it; once the download is over (the ring is then free for Live,
     * games and other syncs, issue #21) nothing else is touched (issue #43).
     */
    public void cancelSync(SyncTicket t) {
        if (t == null) return;
        t.stop = true;
        if (downloader.stopIf(t, new Runnable() {
            @Override
            public void run() {
                cancelRequested = true;
                RingClient c = current;
                if (c != null) c.cancel();
            }
        })) log("sync stopped by the system");
    }

    /**
     * Runs {@code r} with the ring lock held, so no sync or ring task can start meanwhile, and only when
     * no sync is under way (download, screen log or analysis). False, and {@code r} does not run, when
     * the ring is busy. Used by Delete all local data (issue #43). Restore and entering demo mode use the same lock and
     * count through {@code core/RingGate.whenFree}, which waits instead of refusing (issue #219).
     */
    public boolean whileRingFree(Runnable r) {
        return whileRingFree(r, null);
    }

    /**
     * As {@link #whileRingFree(Runnable)}, with {@code line} as the status line meanwhile (null keeps it), so a sync by
     * hand meanwhile shows why it waits (the Watch check, review of #270). The lock rule is
     * {@code core/RingGate.takeIfFree}: no wait, never while a sync is counted.
     */
    public boolean whileRingFree(Runnable r, String line) {
        return whileRingFree(r, line, true);
    }

    /**
     * As {@link #whileRingFree(Runnable, String)}; with {@code markBusy} false {@link #busy()} stays false meanwhile, so a sync
     * by hand, Live or a game is not refused but waits for the lock as usual, and the holder gives the ring back as soon as
     * {@code RingGate.ringWanted()} says so (the watch sync, issue #251: the ring always wins).
     */
    public boolean whileRingFree(Runnable r, String line, boolean markBusy) {
        if (!app.openring.core.RingGate.RING.takeIfFree()) return false;
        String before = status;
        try {
            busy = markBusy;
            if (line != null) status = line;
            notifyListeners();
            r.run();
            return true;
        } finally {
            busy = false;
            if (line != null && line.equals(status)) status = before;
            op.unlock();
            notifyListeners();
        }
    }

    // ------------------------------------------------------------------------- sync

    public static final class SyncResult {
        public boolean ok;
        public String message;
        public int events;
    }

    /**
     * The saved key for a ring task; without one it fails with the raw text of {@code core/KeyState} (no key, or a key
     * this phone cannot read, issue #199) instead of passing null to the ring.
     */
    private byte[] savedKey() throws IOException {
        Prefs prefs = Prefs.of(ctx);
        byte[] key = prefs.loadKey();
        if (key != null) return key;
        if (prefs.hasKey()) log("the saved ring key cannot be read on this phone: " + Prefs.keyError());
        throw new IOException(app.openring.core.KeyState.missing(prefs.hasKey()));
    }

    /** Full sync plus analysis. Blocks; call from a background thread. */
    public SyncResult syncBlocking() {
        return syncBlocking(new SyncTicket());
    }

    /** As {@link #syncBlocking()}; {@link #cancelSync} with the same ticket stops this sync only. */
    public SyncResult syncBlocking(SyncTicket ticket) {
        SyncResult res = new SyncResult();
        Prefs prefs = Prefs.of(ctx);
        if (prefs.demo()) {
            res.message = "Demo mode: syncing is off";
            return res;
        }
        byte[] key = prefs.loadKey();
        if (key == null) {
            // a key this phone cannot read is not "no key" (issue #199); it stays as it is
            res.message = app.openring.core.KeyState.missing(prefs.hasKey());
            if (prefs.hasKey()) log("the saved ring key cannot be read on this phone: " + Prefs.keyError());
            return res;
        }
        // a key kept without encryption because the Keystore failed when it was saved: encrypted now if it works (issue #550)
        String sealed = prefs.sealPlainKey();
        if (sealed != null) log(sealed);
        // counted from here, also while it waits for the ring, so busy() sees it (issue #43). busy()
        // stays true until the analysis has ended, also when the download fails with an Error, so
        // screens reload only once the new nights are there (issue #21)
        syncs.incrementAndGet();
        boolean analysingRaised = false;
        String own = null;
        try {
            final Db[] start = new Db[1];
            final SyncTicket tk = ticket;
            // any error before the download (a database that cannot be opened, full storage, out of memory) gives back what
            // it took and ends this sync with a text, instead of ending the app with the ring lock held (issue #334)
            app.openring.core.SyncStart.Result begun = app.openring.core.SyncStart.run(op, new app.openring.core.SyncStart.Steps() {
                @Override
                public String run(app.openring.core.SyncStart.Held h) {
                    while (true) {
                        // a long analysis replaces the results (issue #230): wait for it without the ring, every write of the
                        // download would wait for it with the ring held
                        if (!waitForLongRun(tk)) {
                            log("sync stopped while it waited for the analysis");
                            return "Sync stopped";
                        }
                        // a game or live session that just ended may still be closing its link
                        boolean locked;
                        try {
                            locked = op.tryLock(15, java.util.concurrent.TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            locked = false;
                        }
                        if (!locked) {
                            log("sync skipped: the ring is busy with another task");
                            return "The ring is busy with another task";
                        }
                        Db db = Db.get(ctx);
                        // demo mode turned on between the check above and this sync's count (issue #219): end before connecting,
                        // so neither the download nor the screen log and analysis after it reach the demo file
                        if (demoRefusal(db) != null) {
                            op.unlock();
                            log("sync not started: demo mode was turned on");
                            return "Demo mode: syncing is off";
                        }
                        if (db.holdForRing()) {
                            start[0] = db;
                            h.ring = true;
                            return null;
                        }
                        // a long analysis began meanwhile: give the ring back and wait for it
                        op.unlock();
                    }
                }
            }, new Runnable() {
                @Override
                public void run() {
                    Db db = start[0];
                    if (db != null) db.releaseForRing();
                }
            });
            if (begun.error != null) {
                // the class and place only are stored and shown (issue #289), the whole stack trace goes to the log
                res.message = begun.message;
                // the outer finally shows it and lowers the count, so busy() drops back
                own = SyncError.plain(res.message);
                // stored first, so a failing log (out of memory) never skips it (issue #91)
                try {
                    prefs.setLastSyncError(SyncError.stored(false, res.message));
                } catch (Throwable e) {
                    try {
                        log("sync error not stored: " + app.openring.core.LoadNote.error(e));
                    } catch (Throwable ignored) {
                        // nothing more can be done
                    }
                }
                try {
                    log("sync could not start: " + android.util.Log.getStackTraceString(begun.error));
                } catch (Throwable e) {
                    android.util.Log.e("OpenRing", "sync could not start", begun.error);
                }
                return res;
            }
            if (begun.message != null) {
                res.message = begun.message;
                return res;
            }
            final Db held = start[0];
            boolean stopped = false;
            try {
                downloader.take(ticket);
                cancelRequested = ticket.stop;
                busy = true;
                progress = -1;
                shownBackground = ticket.background;
                prefs.setLastAttempt(System.currentTimeMillis() / 1000);
                notifyListeners();
                long downloadStart = android.os.SystemClock.elapsedRealtime();
                download(res, key, prefs, ConnectPlan.of(ticket.background));
                // how long the ring took, every sync (owner's wish of 28 November)
                logTook("sync download", downloadStart, res.ok ? "ok" : "failed");
            } finally {
                try {
                    prefs.setLastSyncError(SyncError.stored(res.ok, res.message));
                    if (res.ok) prefs.setLastSync(System.currentTimeMillis() / 1000);
                } finally {
                    // the download is over and the link closed: free the ring for Live, games and
                    // Settings while the screen log is read and the nights are analysed (issue #21).
                    // From now on a stop for this sync reaches nothing (issue #43)
                    downloader.release(ticket);
                    stopped = cancelRequested || ticket.stop;
                    // the screens get a plain sentence, the raw text stays in the log and the data check (issue #47)
                    own = res.ok ? "Up to date" : app.openring.core.SyncError.plain(res.message);
                    analysing.incrementAndGet();
                    analysingRaised = true;
                    progress = -1;
                    busy = false;
                    held.releaseForRing();
                    op.unlock();
                }
            }
            try {
                // screen time (issue #13): copy the phone's screen log before the nights are analysed
                app.openring.data.ScreenUse.collect(ctx, true);
            } catch (RuntimeException e) {
                log("screen time not read: " + e);
            }
            try {
                if (!stopped && Db.get(ctx).hasEvents()) {
                    Analyzer.Log alog = new Analyzer.Log() {
                        @Override
                        public void log(String m) {
                            RingManager.this.log(m);
                        }
                    };
                    if (Analyzer.skipAfterSync(ctx, alog)) {
                        // nothing stored since the last analysis (a failed attempt, nothing new on the ring): its
                        // nights and days are what a new run would give, so only the day so far is summarised (issue #194)
                        log("nothing new since the last analysis, not analysed again");
                    } else {
                        forceStatus("Analysing");
                        long analysisStart = android.os.SystemClock.elapsedRealtime();
                        Analyzer.run(ctx, alog);
                        logTook("analysis after sync", analysisStart, null);
                    }
                }
            } catch (Throwable e) {
                // also out of memory: the analysis rolled back and stored its error (issue #230), the sync goes on
                log("analysis failed: " + android.util.Log.getStackTraceString(e));
            }
        } finally {
            if (analysingRaised) analysing.decrementAndGet();
            if (own != null && !res.ok) log("sync failed: " + res.message);
            String show;
            synchronized (syncEnd) {
                int left = syncs.decrementAndGet();
                // a second sync still under way shows its own line when it ends, not this one's "Up to date" (issue #43)
                show = app.openring.core.RingTasks.syncEndStatus(left, own, endLeft);
                endLeft = left > 0 ? (own != null ? own : endLeft) : null;
            }
            if (show != null) forceStatus(show);
            else if (own != null) log("sync ended (" + own + "), another sync is still under way");
        }
        return res;
    }

    /**
     * Waits while a long analysis replaces the stored results (issue #230), with the status line saying why; false
     * when the sync was stopped meanwhile. Holds nothing, so Settings and the screens stay usable.
     */
    private boolean waitForLongRun(SyncTicket ticket) {
        boolean said = false;
        while (Db.get(ctx).longRun()) {
            if (ticket.stop) return false;
            if (!said) {
                setStatus(SyncError.SYNC_WAITS);
                notifyListeners();
                said = true;
            }
            try {
                Db.get(ctx).awaitLongRun(1000);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return !ticket.stop;
    }

    /** The connect and download attempts of a sync; fills {@code res}. Runs with the ring lock held. */
    private void download(SyncResult res, byte[] key, Prefs prefs, ConnectPlan plan) {
        Set<String> exclude = new HashSet<String>();
        if (plan.background) log("background sync: " + plan);
        // the counter note of the sync before, read once: every attempt of this sync compares with it (review of #540)
        app.openring.core.CounterCheck.PerSync counters = counterNotes();
        try {
            for (int attempt = 1; attempt <= plan.maxRounds(); attempt++) {
                if (cancelRequested) {
                    res.message = "Sync stopped";
                    break;
                }
                Session s = null;
                SyncLogin login = new SyncLogin(key, prefs);
                try {
                    // connect and log in as every ring task does (issue #241): a scanned ring that refuses the key is left out
                    // and the scan runs again within this round, at most twice, as before
                    s = openLoggedIn(plan, exclude, login);
                    res.events += syncSession(s, login, prefs, counters);
                    res.ok = true;
                    res.message = "Sync complete";
                    break;
                } catch (SyncStopped e) {
                    res.message = "Sync stopped";
                    break;
                } catch (RingClient.AuthException e) {
                    res.message = SyncError.raw(e);
                    break;
                } catch (IOException e) {
                    String raw = SyncError.raw(e);
                    log("attempt " + attempt + " failed: " + raw);
                    boolean on = bluetoothOn();
                    // Bluetooth turned off during the sync: say so, not the disconnect it caused
                    res.message = SyncError.attemptError(raw, on);
                    // only Bluetooth really off, no ring found, a key problem or a stop end the sync at once;
                    // passing Bluetooth errors (a refused write, a failed scan) get the other attempts (issue #157)
                    if (!SyncError.retryable(res.message, on)) break;
                    // a ring away gets fewer rounds in the background, a link that broke off after connecting
                    // keeps all of them (the login notes once open() connected, issue #195)
                    if (!plan.another(attempt, login.connected)) break;
                    Thread.sleep(plan.roundGapMs);
                } catch (HistoryBatch.BatchException e) {
                    String raw = SyncError.raw(e);
                    log("attempt " + attempt + " failed: " + raw);
                    boolean on = bluetoothOn();
                    res.message = SyncError.attemptError(raw, on);
                    if (!on) break;
                    if (!plan.another(attempt, login.connected)) break;
                    Thread.sleep(plan.roundGapMs);
                } finally {
                    close(s);
                }
            }
        } catch (InterruptedException e) {
            res.message = "Interrupted";
        } catch (RuntimeException e) {
            // the class and place only: the stored text is in the data check, which is safe to share, and a message
            // can carry a value (issue #289); the full stack trace goes to the Log tab below
            res.message = SyncError.UNEXPECTED + app.openring.core.LoadNote.error(e);
            log(android.util.Log.getStackTraceString(e));
        }
    }

    /** The phone's Bluetooth is on right now (an unreadable state counts as on, so the sync keeps its attempts). */
    private boolean bluetoothOn() {
        try {
            BluetoothAdapter a = RingScanner.adapter(ctx);
            return a != null && a.isEnabled();
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** The sync's log in (issue #241): its steps before the key, in the order they always had, and what they read. */
    private final class SyncLogin extends Login {
        final byte[] key;
        final Prefs prefs;
        RingClient.DeviceInfo info;
        String serial, hw;

        SyncLogin(byte[] key, Prefs prefs) {
            this.key = key;
            this.prefs = prefs;
        }

        @Override
        void run(Session s) throws IOException, InterruptedException {
            RingClient c = s.client;
            // a stop that came while open() connected found no client to cancel (current was still null);
            // open() set current before this check and both are volatile, so one of the two sees the other
            // and this sync ends as stopped before any request (issue #193); openLoggedIn closes the session
            if (cancelRequested) {
                c.cancel();
                throw new SyncStopped();
            }
            info = null;
            try {
                info = c.firmware();
            } catch (IOException e) {
                log("firmware read failed: " + e.getMessage());
            }
            serial = c.serial();
            hw = c.hardwareId();
            if (prefs.serial() != null && !prefs.serial().equals(serial)) log("note: this ring's serial differs from the saved one");
            setStatus("Checking your key");
            c.authenticate(key);
        }

        @Override
        boolean stopped() {
            return cancelRequested;
        }

        @Override
        IOException stopError() {
            return new SyncStopped();
        }
    }

    private int syncSession(Session s, SyncLogin in, final Prefs prefs, app.openring.core.CounterCheck.PerSync counters) throws IOException, InterruptedException, HistoryBatch.BatchException {
        RingClient c = s.client;
        final Db db = Db.get(ctx);
        RingClient.DeviceInfo info = in.info;
        String serial = in.serial, hw = in.hw;
        prefs.setAddress(s.link.device().getAddress());
        prefs.setSerial(serial);
        if (hw != null) prefs.setHardware(hw);
        if (info != null) prefs.setFirmware(info.firmware);
        c.setupAppStream(hw);
        // modes an earlier Live or finder session could not put back (the link dropped, issue #221)
        restoreModes(c, "sync");

        // async notification flags, as the official app, Gadgetbridge and OpenStrap send them
        try {
            c.requestTag(Protocol.setNotification(0x3f), 0x1d);
        } catch (IOException e) {
            log("notification flags not accepted: " + e.getMessage());
        }
        long now = System.currentTimeMillis() / 1000;
        int tzHalf = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1800000;
        long ringNow = c.syncTime(now, tzHalf);
        if (db.count("SELECT COUNT(*) FROM events WHERE tag = " + EventCodec.TIME_SYNC) == 0) {
            // no time anchor yet: the forced form, which a measuring ring may not skip (OpenStrap)
            try {
                c.requestTag(Protocol.syncTimeForced(now, tzHalf), 0x13);
            } catch (IOException e) {
                log("forced time sync not accepted: " + e.getMessage());
            }
        }
        log("ring time reply " + ringNow);
        c.checkSleepAnalysis(false);
        try {
            int[] b = c.battery();
            prefs.setBattery(b[0], now);
            db.addBattery(now, b[0]);
        } catch (IOException e) {
            log("battery read failed: " + e.getMessage());
        }

        long heldBefore = c.heldBack();
        try {
            return drainNew(c, false, null);
        } finally {
            noteCounters(c, ringNow, now, heldBefore, counters);
        }
    }

    /**
     * Look first (issues #66, #106 and #134, option 3): after the download, also a failed one, the log gets one line with
     * the ring's time reply, the saved cursor and how far apart they are, the events held back as impossible and how far
     * counter and clock moved since the sync before ({@code core/CounterCheck}), and the one kv key
     * {@link app.openring.core.CounterCheck#KEY} keeps it for the Data check. It only reads the cursor and the epoch;
     * the events, their dates and the cursor stay as the download left them. A failure here is logged, never thrown.
     */
    /** The counter note stored before this sync (null inside when there is none or it cannot be read). */
    private app.openring.core.CounterCheck.PerSync counterNotes() {
        try {
            return new app.openring.core.CounterCheck.PerSync(ringDb().kv(app.openring.core.CounterCheck.KEY, null));
        } catch (IOException | RuntimeException e) {
            log("counter check: the earlier note could not be read: " + e);
            return new app.openring.core.CounterCheck.PerSync(null);
        }
    }

    private void noteCounters(RingClient c, long ringNow, long at, long heldBefore, app.openring.core.CounterCheck.PerSync counters) {
        try {
            Db db = ringDb();
            app.openring.core.CounterCheck.Sync s = counters.note(ringNow, at, db.kvLong("epoch", 1), db.kvLong("cursor", 0),
                    c.heldBack() - heldBefore, c.lowestHeldBack());
            log(app.openring.core.CounterCheck.logLine(s));
            db.put(app.openring.core.CounterCheck.KEY, s.encode());
        } catch (IOException | RuntimeException e) {
            log("counter check not noted: " + e);
        }
    }

    /**
     * Download everything the ring recorded since the saved cursor and store it. Rebases the
     * cursor when the ring rebooted. {@code quiet} keeps the sync status line untouched (used
     * before a live measurement).
     */
    private int drainNew(RingClient c, final boolean quiet, final EventObserver observer) throws IOException, InterruptedException, HistoryBatch.BatchException {
        return drainNew(c, quiet, observer, null);
    }

    /** Bytes a quiet download still has to fetch, as the ring reports them (Find my ring shows them, issue #192). */
    interface Left {
        void left(long bytes);
    }

    private int drainNew(RingClient c, final boolean quiet, final EventObserver observer, final Left leftCb) throws IOException, InterruptedException, HistoryBatch.BatchException {
        // also a session opened before demo mode was turned on stores nothing into the demo file (issue #185)
        final Db db = ringDb();
        long now = System.currentTimeMillis() / 1000;
        long epoch = db.kvLong("epoch", 1);
        long cursor = db.kvLong("cursor", 0);
        final long[] minDs = {Long.MAX_VALUE};
        final long[] inserted = {0};
        final long epochF[] = {epoch};
        final long captured = now;
        RingClient.BatchSink sink = new RingClient.BatchSink() {
            long firstLeft = -1;
            boolean anchored;

            @Override
            public boolean onBatch(List<RingEvent> events, long next, long left, int total) {
                try {
                    inserted[0] += db.insertBatch(events, epochF[0], captured);
                    if (observer != null) observer.onEvents(events);
                    for (RingEvent e : events) minDs[0] = Math.min(minDs[0], e.ds);
                    db.put("cursor", next);
                    if (left == 0 && !anchored && next > 0 && total > 0) {
                        // drained up to the present: the newest event happened about now. This is
                        // the time anchor of last resort, and it is saved even if a later step fails.
                        db.insertPhoneAnchor(epochF[0], HistoryBatch.anchorDs(events, next), System.currentTimeMillis() / 1000);
                        anchored = true;
                    }
                } catch (RuntimeException e) {
                    log("storage error: " + e);
                    return false;
                }
                if (leftCb != null) leftCb.left(left);
                if (quiet) return true;
                if (firstLeft < 0 && left > 0) firstLeft = left;
                // display only (issue #478): the line and the bar, from what the ring reported with this batch
                progress = app.openring.core.SyncProgress.ringFraction(left, firstLeft, progress);
                status = app.openring.core.SyncProgress.ringLine(total, progress, shownBackground);
                notifyListeners();
                return true;
            }
        };
        if (!quiet) setStatus(app.openring.core.SyncProgress.ringLine(0, -1, shownBackground));
        RingClient.DrainResult r;
        try {
            r = c.drain(cursor, sink);
        } catch (HistoryBatch.BatchException e) {
            if (cursor > 0 && e.resultCode == 0xff) {
                log("ring rejected the saved cursor; starting a new boot epoch");
                epochF[0] = epoch = db.newEpoch(); // the new epoch and cursor 0 in one write, epoch first (issue #448)
                cursor = 0;
                r = c.drain(0, sink);
            } else {
                throw e;
            }
        }
        if (r.eventsSynced == 0 && cursor > 0 && !c.cursorMarkerPresent(cursor)) {
            log("saved cursor is not on the ring any more (reboot or reset); rebasing");
            epochF[0] = epoch = db.newEpoch(); // the new epoch and cursor 0 in one write, epoch first (issue #448)
            r = c.drain(0, sink);
        }
        log(String.format(Locale.US, "synced %d events (%d new), cursor %d", r.eventsSynced, inserted[0], r.nextCursor));
        return r.eventsSynced;
    }

    // ---------------------------------------------------------------------- pairing

    /**
     * Adopt a ring. With {@code existingKey} the key is verified against the ring (the official
     * app's key, or a key you backed up). Without it, a fresh key is generated and installed, which
     * only works on a factory reset ring. The steps and their order are {@code core/Pairing} (issue #218):
     * a key is stored on the phone before it goes to the ring, and key, serial and "set up" are saved
     * together once the ring accepted it, whatever happened to the screen that asked.
     */
    public void pair(final byte[] existingKey, final boolean install, final Callback cb) {
        runOp(SyncError.Task.PAIR, cb, new Op() {
            @Override
            public String run() throws Exception {
                final Prefs prefs = Prefs.of(ctx);
                // a sync may still analyse (it released the ring, issue #21). Wait for it before the
                // link opens, so the link cannot go stale meanwhile, and hold the analysis lock for
                // the few seconds of pairing: no analysis runs between the wipe of a different ring's
                // history and the new serial, in the same order as before
                synchronized (Analyzer.class) {
                    final Session s = open(true, null);
                    try {
                        return app.openring.core.Pairing.pair(existingKey, install, new app.openring.core.Pairing.Ring() {
                            @Override
                            public String serial() throws IOException, InterruptedException {
                                return s.client.serial();
                            }

                            @Override
                            public int setAuthKey(byte[] key) throws IOException, InterruptedException {
                                return s.client.setAuthKey(key);
                            }

                            @Override
                            public void authenticate(byte[] key) throws IOException, InterruptedException {
                                s.client.authenticate(key);
                            }

                            @Override
                            public void status(String line) {
                                setStatus(line);
                            }

                            @Override
                            public boolean afterPairing(boolean installed) throws InterruptedException {
                                try {
                                    RingClient.DeviceInfo info = s.client.firmware();
                                    prefs.setFirmware(info.firmware);
                                } catch (IOException ignored) {
                                }
                                if (!installed) return true;
                                boolean on = true;
                                try {
                                    // a ring keyed outside the official app starts with daytime HR and SpO2 off; the
                                    // answers do not fail the pairing, as before: only a lost link counts as not switched
                                    // on. An accepted automatic mode replaces a mode kept from before (issue #221).
                                    ModeRestore.Store modes = modeStore();
                                    if (s.client.setFeatureMode(Protocol.FEATURE_DAYTIME_HR, Protocol.MODE_AUTOMATIC)) {
                                        ModeRestore.replaced(modes, Protocol.FEATURE_DAYTIME_HR);
                                    }
                                    if (s.client.setFeatureMode(Protocol.FEATURE_SPO2, Protocol.MODE_AUTOMATIC)) {
                                        ModeRestore.replaced(modes, Protocol.FEATURE_SPO2);
                                    }
                                } catch (IOException e) {
                                    log("paired, but the measurements were not switched on: " + e.getMessage());
                                    on = false;
                                }
                                try {
                                    long now = System.currentTimeMillis() / 1000;
                                    s.client.syncTime(now, TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1800000);
                                } catch (IOException e) {
                                    // the next sync sets the clock
                                    log("paired, but the ring clock was not set: " + e.getMessage());
                                }
                                return on;
                            }
                        }, new app.openring.core.Pairing.Store() {
                            @Override
                            public byte[] kept() {
                                return prefs.pendingKey();
                            }

                            @Override
                            public String keptSerial() {
                                return prefs.pendingKeySerial();
                            }

                            @Override
                            public boolean keptFromReset() {
                                return prefs.pendingKeyFromReset();
                            }

                            @Override
                            public boolean keep(byte[] key, String serial) {
                                return prefs.keepPendingKey(key, serial);
                            }

                            @Override
                            public void forgetKept() {
                                prefs.forgetPendingKey();
                                log("the ring does not hold the kept key; the kept key was dropped");
                            }

                            @Override
                            public void ringIs(String serial) {
                                if (prefs.serial() != null && !prefs.serial().equals(serial)) {
                                    // a different ring: start a fresh history; the period log the person typed stays (issue #252)
                                    Db.get(ctx).resetRingData();
                                }
                            }

                            @Override
                            public boolean done(byte[] key, String serial, String message, boolean dropKept) {
                                return prefs.pairDone(key, s.link.device().getAddress(), serial, message, dropKept);
                            }
                        });
                    } finally {
                        close(s);
                    }
                }
            }
        });
    }

    // --------------------------------------------------------------------- features

    public static final int[] FEATURES = {Protocol.FEATURE_DAYTIME_HR, Protocol.FEATURE_SPO2, Protocol.FEATURE_RESTING_HR};

    /** Reads feature modes; message is "id:mode,id:mode". */
    public void readFeatures(final Callback cb) {
        runOp(SyncError.Task.ACTION, cb, new Op() {
            @Override
            public String run() throws Exception {
                byte[] ringKey = savedKey(); // before the scan and connection, so it fails fast (review of #281)
                Session s = openLoggedIn(ConnectPlan.PERSON, new HashSet<String>(), key(ringKey, null));
                try {
                    // first, so Settings shows the modes the person chose, not one Live left behind (issue #221)
                    restoreModes(s.client, "settings");
                    StringBuilder sb = new StringBuilder();
                    for (int f : FEATURES) {
                        int[] st = s.client.featureStatus(f);
                        if (sb.length() > 0) sb.append(',');
                        sb.append(f).append(':').append(st == null ? -1 : st[0]);
                    }
                    try {
                        int[] b = s.client.battery();
                        Prefs.of(ctx).setBattery(b[0], System.currentTimeMillis() / 1000);
                    } catch (IOException ignored) {
                    }
                    return sb.toString();
                } finally {
                    close(s);
                }
            }
        });
    }

    public void setFeature(final int feature, final int mode, final Callback cb) {
        runOp(SyncError.Task.ACTION, cb, new Op() {
            @Override
            public String run() throws Exception {
                byte[] ringKey = savedKey(); // before the scan and connection, so it fails fast (review of #281)
                Session s = openLoggedIn(ConnectPlan.PERSON, new HashSet<String>(), key(ringKey, null));
                try {
                    restoreModes(s.client, "settings");
                    if (!s.client.setFeatureMode(feature, mode)) throw new IOException("the ring did not accept the change");
                    // the person's choice wins over a mode still to be put back (issue #221)
                    ModeRestore.replaced(modeStore(), feature);
                    return "Saved on the ring";
                } finally {
                    close(s);
                }
            }
        });
    }

    // ------------------------------------------------------------------ factory reset

    public void factoryReset(final String confirmSerial, final Callback cb) {
        runOp(SyncError.Task.ACTION, cb, new Op() {
            @Override
            public String run() throws Exception {
                Prefs prefs = Prefs.of(ctx);
                // it stores the new cursor after the reset: not while a long analysis replaces the results (issue #230)
                final Db db = Db.get(ctx);
                if (!db.holdForRing()) throw new IOException(SyncError.REANALYSING);
                Session s = null;
                try {
                    byte[] ringKey = savedKey(); // before the scan and connection, so it fails fast (review of #281)
                    s = open(false, null);
                    String serial = s.client.serial();
                    if (!serial.equalsIgnoreCase(confirmSerial.trim())) {
                        // the saved serial typed correctly means another ring answered, not a typo (issue #60)
                        if (prefs.serial() != null && prefs.serial().equalsIgnoreCase(confirmSerial.trim())) {
                            throw new IOException(SyncError.OTHER_RING_PREFIX + " (" + serial + "), not the saved " + prefs.serial());
                        }
                        throw new IOException("Refusing: the ring that answered is " + serial + ", not " + confirmSerial);
                    }
                    s.client.authenticate(ringKey);
                    setStatus("Erasing the ring");
                    // a request that never left the phone, or one whose write was not confirmed, throws here: the key,
                    // the epoch and set up stay (issue #574, review of #622)
                    s.client.factoryReset();
                    // a stop during the wait after an acknowledged write returns here with the interrupt flag set: the
                    // writes below must not fail on it, and the worker is not left interrupted for the next task
                    if (Thread.interrupted()) log("stopped while waiting after the reset request, handled as a reset");
                    ModeRestore.forget(modeStore()); // the erased ring has no modes of the person's left (issue #221)
                    // the old key goes to the kept key, not away: if the ring did not reset after all, it still holds that
                    // key, and Pair (create a new key) checks the ring with it first, so that ring is not locked out. Not
                    // when a kept key of another ring is there (that one stays): then the key goes as before
                    int kept = prefs.keepAfterReset(ringKey, serial);
                    if (kept == Prefs.RESET_NOT_WRITTEN) {
                        // the kept key could not be written (storage full): the saved key is its only copy, so it stays,
                        // and the next sync says the ring was reset when it was (review of #622)
                        log("the old key could not be kept, it stays saved");
                    } else {
                        if (kept == Prefs.RESET_KEY_KEPT) log("the old key is kept until the ring is paired again");
                        else log("the old key was not kept, a key for another ring is kept");
                        prefs.clearKey();
                        prefs.setSetupDone(false);
                    }
                    // the erased ring starts its counter again: a new epoch and cursor 0 in one write, epoch first (issue #448)
                    db.newEpoch();
                    log("the ring was reset"); // no serial in the log (issue #534)
                    // a toast, Settings closes right after; set up and the saved key stayed when the kept key was not written
                    return kept == Prefs.RESET_NOT_WRITTEN ? Texts.RING_RESET_KEY_STAYS : Texts.RING_RESET_DONE;
                } finally {
                    close(s);
                    db.releaseForRing();
                }
            }
        });
    }

    // ---------------------------------------------------------------------- live HR

    private volatile LiveListener liveListener;

    public boolean liveSpo2() {
        return live.spo2();
    }

    /**
     * Start (or rejoin) a live heart rate session. A second call while one runs only swaps the
     * screen that receives the values, so repeated taps do not reconnect again and again.
     */
    public void startLive(LiveListener l) {
        startLive(l, false);
    }

    /**
     * @param spo2 also run the ring's blood oxygen measurement (experimental, uses more battery).
     *             Changing it while a session runs restarts the session.
     */
    public synchronized void startLive(final LiveListener l, final boolean spo2) {
        liveListener = l;
        // demo mode never uses the ring (issue #185): no session, no worker task; the Live screen shows demo readings
        String demo = demoRefusal();
        if (demo != null) {
            post(SyncError.plain(demo, SyncError.Task.LIVE));
            return;
        }
        // rejoin only a session that is still the current one: a stopped one may still be cleaning up
        // (a turned phone, Done and back within seconds), and would end without values (issue #153).
        // LiveSessions.start applies RingTasks.rejoinLive and gives 0 for a rejoin.
        final int token = live.start(spo2);
        if (token == 0) {
            post("Measuring, keep your hand still");
            return;
        }
        // a new session: the new token ends an older one at its next check; this task runs on the same
        // worker after it, once it has cleaned up and given the ring back. A blood oxygen switch too.
        worker.execute(new Runnable() {
            @Override
            public void run() {
                if (live.stale(token)) return;
                boolean locked;
                try {
                    locked = op.tryLock(10, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    locked = false;
                }
                if (!locked) {
                    post(token, Texts.LIVE_BUSY);
                    live.ended(token);
                    return;
                }
                // left (Live paused, issue #187) while it waited for the ring, for example behind a sync: give it back
                // untouched, no connection, no download, no mode change
                if (live.stale(token)) {
                    op.unlock();
                    log("live: left before it got the ring, not started");
                    return;
                }
                // Live stores what it drains: not while a long analysis replaces the results (issue #230)
                final Db held = Db.get(ctx);
                if (!held.holdForRing()) {
                    op.unlock();
                    log("live: not started, a long analysis runs");
                    post(token, SyncError.plain(SyncError.REANALYSING, SyncError.Task.LIVE));
                    live.ended(token);
                    return;
                }
                busy = true;
                cancelRequested = false;
                Session s = null;
                boolean realtimeOn = false;
                boolean modesTouched = false;
                boolean authed = false;
                try {
                    post(token, "Connecting to your ring");
                    byte[] ringKey = savedKey(); // before the scan and connection, so it fails fast (review of #281)
                    s = openLoggedIn(ConnectPlan.PERSON, new HashSet<String>(), key(ringKey, liveLeft(token)));
                    // left while it connected: given back as before, nothing sent but the key check (it now comes with the connection, #241)
                    leftCheck(token, "while connecting");
                    authed = true;
                    // modes an earlier session could not put back go back first, so they are not taken for the
                    // person's (issue #221)
                    restoreModes(s.client, "live");
                    leftCheck(token, "while checking the key");
                    // fresh data first: it tells whether the ring is on a finger right now
                    post(token, "Checking the ring");
                    try {
                        drainNew(s.client, true, null);
                    } catch (Exception e) {
                        log("live: quick download failed: " + e.getMessage());
                    }
                    leftCheck(token, "during the first download");
                    try {
                        Db.get(ctx).rebuildTime(System.currentTimeMillis() / 1000);
                    } catch (RuntimeException e) {
                        log("live: dating failed: " + e);
                    }
                    app.openring.data.RightNow now = app.openring.data.RightNow.load(ctx);
                    log("live: ring sensor " + now.skinTemp + " C, worn " + now.worn);
                    if (now.worn == 0) {
                        post(token, String.format(Locale.US, "The ring reads %.0f \u00b0C, room temperature, so it is probably not on a finger. "
                                + "Put it on (not on the charger) and keep your hand still.", now.skinTemp));
                    }
                    leftCheck(token, "before the live mode");
                    modesTouched = true;
                    ModeRestore.Store modes = modeStore();
                    int[] fs = s.client.featureStatus(Protocol.FEATURE_DAYTIME_HR);
                    log("live: daytime HR feature " + (fs == null ? "status unknown" : "mode " + fs[0] + " status " + fs[1] + " state " + fs[2]));
                    // kept on the phone before anything changes: a session that loses the link puts it back at the
                    // next connection; an Off mode comes back Off (issue #221)
                    int hrPrevMode = ModeRestore.remember(modes, Protocol.FEATURE_DAYTIME_HR, fs);
                    if (fs != null && fs[0] == Protocol.MODE_OFF) {
                        s.client.setFeatureMode(Protocol.FEATURE_DAYTIME_HR, Protocol.MODE_AUTOMATIC);
                        log("live: daytime HR was off on the ring, switched it on for this session");
                    }
                    boolean modeOk = s.client.setFeatureMode(Protocol.FEATURE_DAYTIME_HR, Protocol.MODE_CONNECTED_LIVE);
                    log("live: switch to live mode " + (modeOk ? "accepted" : "NOT accepted") + ", goes back to mode " + hrPrevMode);
                    if (spo2) {
                        int[] ss = s.client.featureStatus(Protocol.FEATURE_SPO2);
                        int spo2PrevMode = ModeRestore.remember(modes, Protocol.FEATURE_SPO2, ss);
                        boolean ok = s.client.setFeatureMode(Protocol.FEATURE_SPO2, Protocol.MODE_CONNECTED_LIVE);
                        log("live: SpO2 was mode " + (ss == null ? "unknown" : String.valueOf(ss[0])) + ", goes back to mode "
                                + spo2PrevMode + ", live mode " + (ok ? "accepted" : "NOT accepted"));
                        if (!ok) {
                            ok = s.client.setFeatureMode(Protocol.FEATURE_SPO2, Protocol.MODE_REQUESTED);
                            log("live: SpO2 requested mode " + (ok ? "accepted" : "NOT accepted"));
                        }
                    }
                    if (now.worn != 0) post(token, spo2 ? "Measuring, keep your hand completely still. Blood oxygen needs 30 to 60 seconds of calm."
                            : "Measuring, keep your hand still. The first beats take 10 to 30 seconds.");
                    // the session's timers, each decision tested on the JVM (issue #233)
                    final LiveTimers timers = new LiveTimers(System.currentTimeMillis());
                    int spo2Counter = -1;
                    // real beats and always on heart rate stay apart: only real beats give HRV (issue #152)
                    final app.openring.core.analysis.LiveFeed feed = new app.openring.core.analysis.LiveFeed();
                    EventObserver watch = new EventObserver() {
                        @Override
                        public void onEvents(List<RingEvent> events) {
                            feed.addAll(events);
                        }
                    };
                    int rawLogged = 0, beats = 0, frames = 0, stored = 0;
                    int lastStatus = -1;
                    RingClient.Terminal latestDone = new RingClient.Terminal() {
                        @Override
                        public boolean done(app.openring.core.Packet p) {
                            return p.extTag() == 0x25;
                        }
                    };
                    while (live.isCurrent(token) && timers.running(System.currentTimeMillis())) {
                        timers.pass(System.currentTimeMillis());
                        List<app.openring.core.Packet> packets = new ArrayList<app.openring.core.Packet>();
                        byte[] f = s.link.poll(500);
                        if (f != null) {
                            frames++;
                            if (rawLogged < 60) {
                                log("live raw " + Hex.encode(f));
                                rawLogged++;
                            }
                            packets.addAll(app.openring.core.Packet.parseMany(f));
                        }
                        for (byte[] sf; (sf = s.link.pollSide()) != null; ) {
                            frames++;
                            packets.addAll(app.openring.core.Packet.parseMany(sf));
                        }
                        // the ring drops back to normal mode after about 48 s (DHR_mode:3 -> 1): re-arm
                        if (timers.arm()) {
                            s.client.request(Protocol.setFeatureMode(Protocol.FEATURE_DAYTIME_HR, Protocol.MODE_CONNECTED_LIVE), null, 600, false);
                            if (spo2) s.client.request(Protocol.setFeatureMode(Protocol.FEATURE_SPO2, Protocol.MODE_REQUESTED), null, 600, false);
                        }
                        // no beats after 10 s: ask for the feature's data too (official app style)
                        if (timers.subscribe(beats)) {
                            List<app.openring.core.Packet> r = s.client.request(
                                    Protocol.setFeatureSubscription(Protocol.FEATURE_DAYTIME_HR, 0x07), new RingClient.Terminal() {
                                        @Override
                                        public boolean done(app.openring.core.Packet p) {
                                            return p.extTag() == 0x27;
                                        }
                                    }, 1500, false);
                            log("live: subscription reply " + r);
                            packets.addAll(r);
                        }
                        // still nothing after 20 s: the ring's on demand measurement (real time 0x06)
                        if (timers.realtime(beats)) {
                            realtimeOn = true;
                            List<app.openring.core.Packet> r = s.client.request(Protocol.realtime(Protocol.REALTIME_ON_DEMAND, 2), null, 1500, false);
                            log("live: on demand measurement reply " + r);
                            packets.addAll(r);
                        }
                        // blood oxygen: the ring's latest SpO2 reading, every 10 s (open_oura: data[3] SpO2, data[4] HR)
                        if (spo2 && timers.spo2()) {
                            List<app.openring.core.Packet> r = s.client.request(Protocol.featureLatest(Protocol.FEATURE_SPO2), latestDone, 1500, false);
                            for (app.openring.core.Packet p : r) {
                                if (p.extTag() != 0x25 || p.u8(1) != Protocol.FEATURE_SPO2) {
                                    packets.add(p);
                                    continue;
                                }
                                if (rawLogged < 60) {
                                    log("live spo2 latest " + Hex.encode(p.payload));
                                    rawLogged++;
                                }
                                if (p.payload.length >= 12) {
                                    int counter = p.u8(5) | (p.u8(6) << 8);
                                    int sp = p.u8(10), hr = p.u8(11);
                                    if (sp >= 70 && sp <= 100 && counter != spo2Counter) value("spo2", sp);
                                    if (app.openring.core.EventCodec.plausibleHr(hr) && counter != spo2Counter) value("spo2_hr", hr);
                                    spo2Counter = counter;
                                }
                            }
                        }
                        // every 4 s: what the ring just stored. On rings that keep live readings in their
                        // history instead of streaming them (Ring 4, fw 2.6), this is the live view.
                        if (timers.refresh()) {
                            try {
                                feed.clear();
                                drainNew(s.client, true, watch);
                                if (!Double.isNaN(feed.temp)) value("temp", feed.temp);
                                if (!feed.beats.isEmpty()) series("ibi", feed.beats);
                                if (!feed.heartRates.isEmpty()) series("hr", feed.heartRates);
                                int got = feed.beats.size() + feed.heartRates.size();
                                if (got > 0) {
                                    beats += got;
                                    timers.beat();
                                    if (stored++ == 0) post(token, "Measuring. Readings arrive in small batches every few seconds.");
                                }
                                if (!feed.spo2.isEmpty()) series("spo2", feed.spo2);
                            } catch (Exception e) {
                                log("live: refresh failed: " + e.getMessage());
                            }
                        }
                        // keep showing the ring's stored latest value while waiting
                        if (timers.latest()) {
                            List<app.openring.core.Packet> r = s.client.request(Protocol.featureLatest(Protocol.FEATURE_DAYTIME_HR), latestDone, 1500, false);
                            for (app.openring.core.Packet p : r) {
                                if (p.extTag() != 0x25) {
                                    packets.add(p);
                                    continue;
                                }
                                if (rawLogged < 60) {
                                    log("live latest " + Hex.encode(p.payload));
                                    rawLogged++;
                                }
                                if (p.payload.length >= 9) {
                                    int ibi = (p.u8(7) | (p.u8(8) << 8)) & 0x0fff;
                                    if (app.openring.core.EventCodec.plausibleIbi(ibi)) beat((int) Math.round(60000.0 / ibi), 0);
                                }
                            }
                        }
                        for (app.openring.core.Packet p : packets) {
                            RingClient.LiveIndication li = RingClient.parseLive(p);
                            if (li == null) continue;
                            if (li.feature != Protocol.FEATURE_DAYTIME_HR) {
                                if (rawLogged < 60) {
                                    log("live indication feature " + li.feature + ": " + Hex.encode(p.payload));
                                    rawLogged++;
                                }
                                continue;
                            }
                            if (li.status != lastStatus) {
                                lastStatus = li.status;
                                post(token, "Ring: " + RingClient.statusText(li.status));
                            }
                            if (li.bpm > 0 && live.isCurrent(token)) {
                                beats++;
                                timers.beat();
                                beat(li.bpm, li.ibi);
                            }
                        }
                        // once, at the first pass after 45 s: a long pass can no longer step over it (issue #233)
                        if (timers.hint(beats, frames)) {
                            post(token, now.worn == 0 ? "No pulse: the ring does not seem to be on a finger."
                                    : "The ring has not sent a pulse yet. Wear it snugly on a warm finger, rest your hand on a table and wait.");
                        }
                    }
                    log("live: " + beats + " beats, " + frames + " live frames, " + s.link.sideSummary());
                    post(token, beats > 0 ? "Stopped" : "Stopped without a pulse. Diagnostics, Log tab, shows what the ring sent.");
                } catch (LiveLeft e) {
                    // Live left the front (issue #187): the ring goes back without the live mode it never got
                    log("live: left " + e.getMessage() + ", the ring is given back");
                } catch (Exception e) {
                    String raw = e.getMessage() == null ? e.toString() : e.getMessage();
                    log("live: stopped by " + raw);
                    post(token, "Live heart rate stopped. " + SyncError.plain(raw, SyncError.Task.LIVE));
                } finally {
                    // each step on its own (issue #221): a failed stop of the measurement still puts the modes back.
                    // Only modes kept before a change are sent (a session that left early changed none, so nothing
                    // is sent); without a link they stay pending, and the next sync, Live, Find my ring or Settings
                    // read sends them. Only after the key check: an unchecked link refuses every request.
                    if (authed && s != null && s.link.isConnected()) {
                        if (realtimeOn) {
                            try {
                                s.client.request(Protocol.realtimeOff(), null, 500);
                            } catch (Exception e) {
                                log("live: measurement not switched off: " + e.getMessage());
                            }
                        }
                        try {
                            restoreModes(s.client, "live");
                        } catch (InterruptedException e) {
                            // as before, the worker thread is not left interrupted for the next task; the modes stay pending
                            log("live: modes not put back, interrupted; the next connection tries again");
                        } catch (RuntimeException e) {
                            log("live: modes not put back: " + e);
                        }
                    } else if (modesTouched) {
                        log("live: the link is down, the measurement modes go back at the next connection");
                    }
                    close(s);
                    // only this session's own mark: a newer one may be queued already (issue #153)
                    live.ended(token);
                    busy = false;
                    held.releaseForRing();
                    op.unlock();
                    notifyListeners();
                }
            }
        });
    }

    /** A live session that was stopped (Live left the front, issue #187) before it measured: it ends at once. */
    private static final class LiveLeft extends Exception {
        LiveLeft(String when) {
            super(when);
        }
    }

    /** Ends the session {@code token} at this step when it is no longer the current one (issue #187). */
    private void leftCheck(int token, String when) throws LiveLeft {
        if (!live.isCurrent(token)) throw new LiveLeft(when);
    }

    /** Stop the live session, but only if {@code l} is the screen that owns it. */
    public synchronized void stopLive(LiveListener l) {
        if (l != null && l != liveListener) return;
        liveListener = null;
        live.stop();
    }

    private void beat(final int bpm, final int ibi) {
        main.post(new Runnable() {
            @Override
            public void run() {
                LiveListener l = liveListener;
                if (l != null) l.onBeat(bpm, ibi);
            }
        });
    }

    // ------------------------------------------------------------------ on a finger now (Find my ring)

    /** Find my ring asks the ring whether it is on a finger and makes it blink (issue #192). Calls arrive on the main thread. */
    public interface FingerListener {
        /** Bytes the quick download still has to fetch. */
        void onFingerLeft(long bytes);

        /** A new answer: once after the quick download, then after every download while blinking. */
        void onFingerAnswer(app.openring.core.analysis.FingerNow answer);

        /** The ring measures now, so on a finger its light flashes, for {@link app.openring.core.FingerCheck#BLINK_MS}. */
        void onBlinkStarted();

        /** The task ended and let go of the ring; {@code raw} is its raw error text, null when it worked. */
        void onFingerDone(String raw);
    }

    private volatile FingerListener fingerListener;
    private final java.util.concurrent.atomic.AtomicInteger fingerToken = new java.util.concurrent.atomic.AtomicInteger();
    /** The finder's client while its download runs, so a stop can end the download (the cursor is kept per batch). */
    private volatile RingClient fingerDrain;
    /** The finder's readings with their ring time, kept across asks for one boot epoch of one ring (worker thread only). */
    private app.openring.core.analysis.FingerNow.Reader fingerReader;
    private String fingerReaderKey;

    /** Another task holds the ring right now (a sync download, Live, a game, a Settings action, the finder). */
    public boolean ringHeld() {
        return op.isLocked();
    }

    /**
     * Asks the ring whether it is on a finger (issue #192): connects, downloads what is new with the same quick download
     * as Live ({@link #drainNew}: raw events, cursor and phone anchor stored as by a sync, never into the demo file), reads
     * the newest skin temperature and heart rate from what came ({@code core/analysis/FingerNow.Reader}) and lets go.
     * It does not date the history (issue #121): the next analysis does that first, so its time does not grow with the
     * history. With {@code blink} it then measures heart rate for {@link app.openring.core.FingerCheck#BLINK_MS}, so the
     * ring's light flashes on a finger, downloading again every 5 seconds, and puts the ring's heart rate mode back.
     * Waits up to 10 s for the ring like Live; refuses in demo mode and during a long re analysis (issue #230).
     */
    public void askFinger(final FingerListener l, final boolean blink) {
        fingerListener = l;
        final int token = fingerToken.incrementAndGet();
        String demo = demoRefusal();
        if (demo != null) {
            fingerDone(token, demo);
            return;
        }
        worker.execute(new Runnable() {
            @Override
            public void run() {
                if (token != fingerToken.get()) return;
                boolean locked;
                try {
                    locked = op.tryLock(10, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    locked = false;
                }
                if (!locked) {
                    log("finder: the ring is busy with another task");
                    fingerDone(token, "The ring is busy with another task");
                    return;
                }
                final Db held = Db.get(ctx);
                if (!held.holdForRing()) {
                    op.unlock();
                    log("finder: not asked, a long analysis runs");
                    fingerDone(token, SyncError.REANALYSING);
                    return;
                }
                busy = true;
                notifyListeners();
                Session s = null;
                boolean measuring = false;
                boolean authed = false;
                String raw = null;
                try {
                    if (token != fingerToken.get()) throw new IOException("cancelled");
                    Prefs prefs = Prefs.of(ctx);
                    byte[] ringKey = savedKey(); // before the scan and connection, so it fails fast (review of #281)
                    s = openLoggedIn(ConnectPlan.PERSON, new HashSet<String>(), key(ringKey, fingerLeft(token)));
                    authed = true;
                    restoreModes(s.client, "finder"); // what an earlier session could not put back (issue #221)
                    int charging = -1;
                    try {
                        int[] b = s.client.battery();
                        long now = System.currentTimeMillis() / 1000;
                        prefs.setBattery(b[0], now);
                        held.addBattery(now, b[0]);
                        // rising since the read before (at least 10 minutes older, Prefs): charging, which decides a warm
                        // ring without a heart rate near it
                        charging = app.openring.core.analysis.LastWorn.charging(prefs.batteryBefore(), b[0]);
                    } catch (IOException e) {
                        log("finder: battery read failed: " + e.getMessage());
                    }
                    // the readings of earlier asks stay with their ring time: their events are stored undated until the next
                    // analysis, so the stored readings do not have them yet (review of #245). A new boot epoch or another
                    // ring starts afresh, the ring's counter no longer matches.
                    String key = held.kvLong("epoch", 1) + ":" + prefs.serial();
                    if (fingerReader == null || !key.equals(fingerReaderKey)) fingerReader = new app.openring.core.analysis.FingerNow.Reader();
                    fingerReaderKey = key;
                    final app.openring.core.analysis.FingerNow.Reader reader = fingerReader;
                    final int chargingNow = charging;
                    EventObserver watch = new EventObserver() {
                        @Override
                        public void onEvents(List<RingEvent> events) {
                            reader.add(events);
                        }
                    };
                    fingerDrain = s.client;
                    if (token != fingerToken.get()) throw new IOException("cancelled");
                    int got;
                    boolean drained = false;
                    try {
                        got = drainNew(s.client, true, watch, new Left() {
                            @Override
                            public void left(final long bytes) {
                                fingerPost(token, new Runnable() {
                                    @Override
                                    public void run() {
                                        FingerListener fl = fingerListener;
                                        if (fl != null) fl.onFingerLeft(bytes);
                                    }
                                });
                            }
                        });
                        reader.mark(System.currentTimeMillis() / 1000.0);
                        drained = true;
                    } finally {
                        fingerDrain = null;
                        // a download cut off has no "now" for its newest event: keep nothing for the next ask
                        if (!drained) fingerReader = null;
                    }
                    log("finder: " + got + " new events read");
                    fingerAnswer(token, reader, chargingNow);
                    if (blink && token == fingerToken.get()) {
                        int[] fs = s.client.featureStatus(Protocol.FEATURE_DAYTIME_HR);
                        // kept on the phone before the change, put back at the end or at the next connection (issue #221)
                        int prevMode = ModeRestore.remember(modeStore(), Protocol.FEATURE_DAYTIME_HR, fs);
                        // like Live: a ring with daytime heart rate off may refuse live mode, so automatic first
                        if (fs != null && fs[0] == Protocol.MODE_OFF) s.client.setFeatureMode(Protocol.FEATURE_DAYTIME_HR, Protocol.MODE_AUTOMATIC);
                        boolean modeOk = s.client.setFeatureMode(Protocol.FEATURE_DAYTIME_HR, Protocol.MODE_CONNECTED_LIVE);
                        measuring = true;
                        List<app.openring.core.Packet> r = s.client.request(Protocol.realtime(Protocol.REALTIME_ON_DEMAND, 1), null, 1500, false);
                        log("finder: blink, heart rate goes back to mode " + prevMode + ", live mode " + (modeOk ? "accepted" : "NOT accepted") + ", on demand reply " + r);
                        fingerPost(token, new Runnable() {
                            @Override
                            public void run() {
                                FingerListener fl = fingerListener;
                                if (fl != null) fl.onBlinkStarted();
                            }
                        });
                        long started = System.currentTimeMillis(), lastDrain = started;
                        while (token == fingerToken.get() && System.currentTimeMillis() - started < app.openring.core.FingerCheck.BLINK_MS) {
                            s.link.poll(500);
                            while (s.link.pollSide() != null) {
                                // live frames are not needed here: the downloads below read what the ring measured
                            }
                            if (!s.link.isConnected()) throw new IOException("the ring disconnected");
                            if (System.currentTimeMillis() - lastDrain >= 5000) {
                                lastDrain = System.currentTimeMillis();
                                try {
                                    drainNew(s.client, true, watch);
                                    reader.mark(System.currentTimeMillis() / 1000.0);
                                    fingerAnswer(token, reader, chargingNow);
                                } catch (Exception e) {
                                    log("finder: refresh failed: " + e.getMessage());
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    raw = e.getMessage() == null ? e.toString() : e.getMessage();
                    log("finder: stopped by " + raw);
                } finally {
                    // each step on its own, so a failed stop of the measurement still gives the person's mode back (review
                    // of #245). After a lost link the ring falls back to automatic by itself after about 48 s, not to off; the kept
                    // mode goes back at the next connection (issue #221).
                    if (authed && s != null && s.link.isConnected()) {
                        if (measuring) {
                            try {
                                s.client.request(Protocol.realtimeOff(), null, 500);
                            } catch (Exception e) {
                                log("finder: measurement not switched off: " + e.getMessage());
                            }
                        }
                        try {
                            // back to the person's mode, kept before the change; a refusal stays pending (issue #221)
                            restoreModes(s.client, "finder");
                        } catch (InterruptedException e) {
                            // as before, the worker thread is not left interrupted for the next task; the modes stay pending
                            log("finder: modes not put back, interrupted; the next connection tries again");
                        } catch (RuntimeException e) {
                            log("finder: heart rate mode not put back: " + e);
                        }
                    }
                    close(s);
                    busy = false;
                    held.releaseForRing();
                    op.unlock();
                    notifyListeners();
                    fingerDone(token, raw);
                }
            }
        });
    }

    /** Ends the finder's ring task of {@code l} (Stop, or the screen left the front): the ring is free within seconds. */
    public void stopFinger(FingerListener l) {
        if (l != null && fingerListener != null && l != fingerListener) return;
        fingerListener = null;
        fingerToken.incrementAndGet();
        // a download stops at its next batch (what came is stored); a blink leaves its loop and cleans up
        RingClient c = fingerDrain;
        if (c != null) c.cancel();
    }

    private void fingerAnswer(int token, app.openring.core.analysis.FingerNow.Reader reader, int charging) {
        app.openring.data.RightNow stored = app.openring.data.RightNow.load(ctx);
        final app.openring.core.analysis.FingerNow a = reader.result(System.currentTimeMillis() / 1000.0,
                stored.skinTemp, stored.skinTempAt, stored.hr, stored.hrAt);
        a.charging = charging;
        log("finder: " + a.brief());
        fingerPost(token, new Runnable() {
            @Override
            public void run() {
                FingerListener fl = fingerListener;
                if (fl != null) fl.onFingerAnswer(a);
            }
        });
    }

    private void fingerDone(int token, final String raw) {
        fingerPost(token, new Runnable() {
            @Override
            public void run() {
                FingerListener fl = fingerListener;
                // the task is over: keep no reference to the screen, which may be left meanwhile (issue #258). Cleared
                // before the call, so an ask the screen starts from it keeps its own listener.
                fingerListener = null;
                if (fl != null) fl.onFingerDone(raw);
            }
        });
    }

    /** Runs {@code r} on the main thread while {@code token} is still the finder's current task. */
    private void fingerPost(final int token, final Runnable r) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (token == fingerToken.get()) r.run();
            }
        });
    }

    // ------------------------------------------------------------------ motion (games)

    private volatile MotionListener motionListener;
    private final java.util.concurrent.atomic.AtomicInteger motionToken = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * Stream the ring's accelerometer (about 50 samples a second) until {@link #stopMotion}.
     * Each call starts a fresh session; an older one ends first (the worker runs one task at a
     * time). If the ring sends no motion within {@link #MOTION_GIVE_UP_MS} the session ends by
     * itself so the ring is free again for syncs and live measurements.
     */
    public void startMotion(MotionListener l) {
        motionListener = l;
        final int token = motionToken.incrementAndGet();
        // demo mode never uses the ring (issue #185): touch steering only
        String demo = demoRefusal();
        if (demo != null) {
            motionState(SyncError.game(demo), false);
            return;
        }
        worker.execute(new Runnable() {
            @Override
            public void run() {
                if (token != motionToken.get()) return;
                // a sync may be running: wait for it instead of giving up straight away
                boolean locked = false;
                try {
                    long waitUntil = System.currentTimeMillis() + 3 * 60 * 1000;
                    boolean told = false;
                    while (token == motionToken.get() && System.currentTimeMillis() < waitUntil) {
                        if (op.tryLock(500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                            locked = true;
                            break;
                        }
                        if (!told) {
                            told = true;
                            motionState("Waiting for the sync to finish", false);
                        }
                    }
                } catch (InterruptedException e) {
                    return;
                }
                if (!locked) {
                    if (token == motionToken.get()) motionState("The ring is busy, touch steering works meanwhile", false);
                    return;
                }
                if (token != motionToken.get()) {
                    op.unlock();
                    return;
                }
                busy = true;
                notifyListeners();
                Session s = null;
                try {
                    motionState("Connecting to your ring", false);
                    byte[] ringKey = savedKey(); // before the scan and connection, so it fails fast (review of #281)
                    s = openLoggedIn(ConnectPlan.PERSON, new HashSet<String>(), key(ringKey, motionLeft(token)));
                    long lastStart = 0;
                    int frames = 0, logged = 0;
                    long started = System.currentTimeMillis();
                    while (token == motionToken.get()) {
                        long now = System.currentTimeMillis();
                        // the stream is time boxed in minutes on the ring; renew it before it runs out
                        if (now - lastStart > 4 * 60 * 1000) {
                            lastStart = now;
                            List<app.openring.core.Packet> r = s.client.request(Protocol.realtime(Protocol.REALTIME_ACM, 5), null, 800, false);
                            log("motion: stream request reply " + r);
                        }
                        byte[] f = s.link.pollSide();
                        if (f == null) f = s.link.poll(100);
                        if (f == null) {
                            if (frames == 0 && now - started > MOTION_GIVE_UP_MS) {
                                log("motion: " + s.link.sideSummary());
                                motionState(SyncError.GAME_NO_MOTION, false);
                                break;
                            }
                            if (!s.link.isConnected()) throw new IOException("the ring disconnected");
                            continue;
                        }
                        final List<int[]> xyz = app.openring.core.Tilt.parseFrame(f);
                        if (xyz.isEmpty()) {
                            if (logged++ < 20) log("motion: other frame " + Hex.encode(f));
                            continue;
                        }
                        if (frames++ == 0) motionState("Streaming", true);
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                MotionListener ml = motionListener;
                                if (ml != null) ml.onSamples(xyz);
                            }
                        });
                    }
                    log("motion: " + frames + " frames in " + (System.currentTimeMillis() - started) / 1000 + " s");
                } catch (Exception e) {
                    String raw = e.getMessage() == null ? e.toString() : e.getMessage();
                    log("motion: stopped by " + raw);
                    motionState(SyncError.game(raw), false);
                } finally {
                    try {
                        if (s != null && s.link.isConnected()) s.client.request(Protocol.realtimeOff(), null, 500);
                    } catch (Exception ignored) {
                    }
                    close(s);
                    busy = false;
                    op.unlock();
                    notifyListeners();
                }
            }
        });
    }

    static final long MOTION_GIVE_UP_MS = 15000;

    /** End the motion session of {@code l} (or any session when {@code l} is null). */
    public void stopMotion(MotionListener l) {
        if (l != null && motionListener != null && l != motionListener) return;
        motionListener = null;
        motionToken.incrementAndGet();
    }

    private void motionState(final String state, final boolean streaming) {
        log("motion: " + state);
        main.post(new Runnable() {
            @Override
            public void run() {
                MotionListener ml = motionListener;
                if (ml != null) ml.onMotionState(state, streaming);
            }
        });
    }

    private void series(final String kind, List<Integer> list) {
        final int[] v = new int[list.size()];
        for (int i = 0; i < v.length; i++) v[i] = list.get(i);
        main.post(new Runnable() {
            @Override
            public void run() {
                LiveListener l = liveListener;
                if (l != null) l.onSeries(kind, v);
            }
        });
    }

    private void value(final String kind, final double v) {
        main.post(new Runnable() {
            @Override
            public void run() {
                LiveListener l = liveListener;
                if (l != null) l.onValue(kind, v);
            }
        });
    }

    /**
     * A message of the live session {@code token}. One that is no longer current (stopped, and a newer
     * one may be starting for the same screen) only writes to the log, so its "Stopped" cannot cover
     * the new session (issue #153).
     */
    private void post(int token, String state) {
        if (!live.isCurrent(token)) {
            log("live (ended session): " + state);
            return;
        }
        post(state);
    }

    private void post(final String state) {
        log("live: " + state);
        main.post(new Runnable() {
            @Override
            public void run() {
                LiveListener l = liveListener;
                if (l != null) l.onLiveState(state);
            }
        });
    }


    // ------------------------------------------------------------------------ plumbing

    private interface Op {
        String run() throws Exception;
    }

    /**
     * Runs a ring task of Setup or Settings. A failure reaches the callback and the status line as a plain
     * sentence; the raw text goes to the Bluetooth log (issue #60).
     */
    private void runOp(final SyncError.Task task, final Callback cb, final Op o) {
        worker.execute(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                String msg;
                if (!op.tryLock()) {
                    log("not started: the ring is busy with another task");
                    reply(cb, false, SyncError.plain("The ring is busy with another task", task));
                    return;
                }
                cancelRequested = false;
                busy = true;
                notifyListeners();
                try {
                    msg = o.run();
                    ok = true;
                } catch (Exception e) {
                    String raw = e.getMessage() == null ? e.toString() : e.getMessage();
                    // the factory reset's refusals carry serials for the screen, not for the log (issue #534)
                    log("failed: " + SyncError.forLog(raw));
                    msg = SyncError.plain(raw, task);
                } finally {
                    busy = false;
                    op.unlock();
                }
                // a sync analysing meanwhile keeps its "Analysing" (issue #21)
                if (analysing.get() == 0) status = ok ? "" : msg;
                reply(cb, ok, msg);
                notifyListeners();
            }
        });
    }

    private void reply(final Callback cb, final boolean ok, final String msg) {
        if (cb == null) return;
        main.post(new Runnable() {
            @Override
            public void run() {
                cb.done(ok, msg);
            }
        });
    }

    public static String keyHex(byte[] key) {
        return key == null ? "" : Hex.encode(key);
    }
}
