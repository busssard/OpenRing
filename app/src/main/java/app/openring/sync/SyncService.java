package app.openring.sync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import app.openring.R;
import app.openring.core.SyncRuns;
import app.openring.ble.RingManager;
import app.openring.ui.MainActivity;

/** Foreground service that keeps a user started sync alive while the app is in the background. */
public final class SyncService extends Service implements RingManager.Listener {
    static final String CHANNEL = "sync";
    static final int ID = 7;
    /** The notice after a failed sync; stays after the sync notification is gone (issue #91). */
    static final int FAILED_ID = 8;
    /** The notice with a watch result too long for a toast; its own, so the ring's result never removes it. */
    static final int WATCH_FAILED_ID = 9;
    /** What waits and runs, shared by every start of this service and read by the screens (issues #535, #592, #609). */
    public static final SyncRuns RUNS = new SyncRuns();
    static final String EXTRA_WATCH = "watch", EXTRA_RING = "ring", EXTRA_NOTE = "note";
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    /** The text the sync notification shows now; an unchanged text is not sent again (review of dbc5c9d). */
    private String shownText;

    /** The ring's sync, as before. */
    public static void start(Context c) {
        start(c, new Intent(c, SyncService.class));
    }

    /**
     * The watch's sync in this service (issue #609), so it goes on when the app is left and its end does not depend on the
     * screen that started it (#535). {@code thenRing}: the ring syncs right after; {@code note}: shown after a good watch
     * sync instead of "Watch synced".
     */
    public static void startWatch(Context c, boolean thenRing, String note) {
        Intent i = new Intent(c, SyncService.class).putExtra(EXTRA_WATCH, true).putExtra(EXTRA_RING, thenRing);
        if (note != null) i.putExtra(EXTRA_NOTE, note);
        start(c, i);
    }

    private static void start(Context c, Intent i) {
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    public static void ensureChannel(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Ring sync", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Shown while data is copied from your ring");
            nm.createNotificationChannel(ch);
        }
    }

    Notification build(String title, String text) {
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ring)
                .setContentTitle(title)
                .setContentText(text)
                // the plain sentences after a failed sync are longer than one line (issue #91)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    /**
     * The sync notification goes away when the sync ends, so a failure gets a notice of its own with the whole plain
     * sentence; a sync that worked removes an old one (issue #91).
     */
    void showResult(RingManager.SyncResult res) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        String text = res == null ? null : app.openring.core.SyncError.failureNotice(res.ok, res.message);
        if (text == null) {
            if (res != null && res.ok) nm.cancel(FAILED_ID);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return; // the main screen shows it anyway
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        nm.notify(FAILED_ID, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ring)
                .setContentTitle("Sync did not finish")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureChannel(this);
        boolean watch = intent != null && intent.getBooleanExtra(EXTRA_WATCH, false);
        boolean ring = intent == null || intent.getBooleanExtra(EXTRA_RING, true);
        // the watch's title when its part runs or is about to start (issue #609)
        boolean watchNow = RUNS.current() == SyncRuns.WATCH || (watch && !RUNS.running());
        Notification n = build(watchNow ? SyncRuns.WATCH_TITLE : app.openring.core.SyncProgress.NOTIFICATION_TITLE, "Starting");
        synchronized (this) {
            shownText = null; // the notice shows "Starting" now, so the next status is sent whatever it says
        }
        // every delivered start counts for the end's stopSelf, also one whose startForeground fails below (review of 86b5c5a)
        RUNS.started(startId);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(ID, n);
            }
        } catch (RuntimeException e) {
            // e.g. Bluetooth permission revoked: a connected device service may not start
            RingManager.get(this).log("could not start the sync service: " + e.getMessage());
            if (watch) {
                android.widget.Toast.makeText(getApplicationContext(), SyncRuns.WATCH_NOT_STARTED, android.widget.Toast.LENGTH_LONG).show();
                // a watch card that already shows the syncing line fills again with how things are
                RingManager.get(this).showChanged();
            }
            // a sync that runs keeps its service; only an idle one stops, and only up to this start (issue #592)
            if (!RUNS.running()) stopSelf(startId);
            return START_NOT_STICKY;
        }
        // asked and ended on the main thread only, so a start in the moment the last part ended is never lost (issue #592)
        if (RUNS.ask(watch, ring, intent == null ? null : intent.getStringExtra(EXTRA_NOTE), startId)) {
            RingManager.get(this).addListener(this);
            work();
        } else if (!RUNS.running()) {
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    /** The worker: the parts in order (the watch, then the ring) under one wake lock, then the end on the main thread. */
    private void work() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                RingManager.SyncResult res = null;
                android.os.PowerManager.WakeLock wl = null;
                try {
                    android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                    wl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "openring:sync");
                    wl.acquire(3 * 60 * 60 * 1000L);
                    int part, before = SyncRuns.NONE;
                    while ((part = RUNS.next()) != SyncRuns.NONE) {
                        // a watch part ended (counted by next()): the main screen loads its data now, before the ring part (#535)
                        if (before == SyncRuns.WATCH) RingManager.get(SyncService.this).showChanged();
                        if (part == SyncRuns.WATCH) watchPart(RUNS.note());
                        else res = ringPart();
                        before = part;
                    }
                } catch (Throwable e) {
                    android.util.Log.e("OpenRing", "sync service", e);
                } finally {
                    try {
                        if (wl != null && wl.isHeld()) wl.release();
                    } catch (RuntimeException ignored) {
                        // the lock times out by itself
                    }
                    final RingManager.SyncResult shown = res;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            end(shown);
                        }
                    });
                }
            }
        }, "ring-sync").start();
    }

    /** The watch part (issue #609): as Sync the watch now did on its own thread, now kept alive by this service. */
    private void watchPart(final String note) {
        String r;
        try {
            r = app.openring.ble.WatchSync.run(getApplicationContext());
        } catch (Throwable e) {
            r = app.openring.ble.WatchSync.FAILED;
            try {
                RingManager.get(this).log("watch sync failed: " + e.getClass().getSimpleName());
            } catch (Throwable ignored) {
                android.util.Log.e("OpenRing", "watch sync failed", e);
            }
        }
        final String text = SyncRuns.watchToast(r, note);
        final String notice = SyncRuns.watchNotice(r);
        final boolean good = r == null;
        main.post(new Runnable() {
            @Override
            public void run() {
                // a sentence longer than a toast gets a notice with all of it, as the ring's failure (#91); the toast points
                // there. Before, Settings showed it in a dialog (#60, #89); without the notice permission the toast is all
                // only a good watch sync removes an older notice, as the ring's (#91): a short result such as "A watch sync
                // is already running." keeps the reason of the last try
                boolean shown = false;
                try {
                    if (good) cancelWatchNotice();
                    shown = showWatchNotice(notice);
                } catch (RuntimeException e) {
                    RingManager.get(SyncService.this).log("watch result notice not shown: " + e);
                }
                android.widget.Toast.makeText(getApplicationContext(), shown ? SyncRuns.WATCH_SEE_NOTICE : text,
                        android.widget.Toast.LENGTH_LONG).show();
            }
        });
    }

    /** A good watch sync removes the notice of an older try. */
    void cancelWatchNotice() {
        ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).cancel(WATCH_FAILED_ID);
    }

    /**
     * The watch part's notice: {@code text} in full under "Watch sync did not run", true when it was posted (a newer one
     * replaces it); null posts nothing. Its own id, so a ring sync that worked right after does not remove it. False when
     * Android would drop it without a word (no permission, notifications turned off for the app, the channel blocked), so
     * the toast shows the whole sentence instead of pointing to a notice that never shows.
     */
    boolean showWatchNotice(String text) {
        if (text == null) return false;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        if (!nm.areNotificationsEnabled()) return false;
        NotificationChannel ch = nm.getNotificationChannel(CHANNEL);
        if (ch == null || ch.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        nm.notify(WATCH_FAILED_ID, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ring)
                .setContentTitle(SyncRuns.WATCH_NOTICE_TITLE)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build());
        return true;
    }

    private RingManager.SyncResult ringPart() {
        RingManager.SyncResult res;
        try {
            res = RingManager.get(SyncService.this).syncBlocking();
        } catch (Throwable e) {
            // the app goes on and the failure notice says it (issue #334); the class and place only, as syncBlocking stores it
            res = new RingManager.SyncResult();
            res.message = app.openring.core.SyncError.startFailed(e);
            try {
                RingManager.get(SyncService.this).log("sync failed: " + android.util.Log.getStackTraceString(e));
            } catch (Throwable ignored) {
                android.util.Log.e("OpenRing", "sync failed", e);
            }
        }
        return res;
    }

    /**
     * The end, on the main thread like {@link #onStartCommand} and {@link #onRingStatus} (issue #592): a start that came
     * meanwhile gets a new worker instead of being stopped; else the listener and the notice go, then the service, up to the
     * newest start only.
     */
    private void end(RingManager.SyncResult res) {
        // the screens hear that the parts ended: a watch part's new data loads on whichever main screen is in front (#535)
        RingManager.get(this).showChanged();
        if (!RUNS.end()) {
            work();
            return;
        }
        RingManager.get(this).removeListener(this);
        stopForeground(true);
        try {
            showResult(res);
        } catch (RuntimeException e) {
            RingManager.get(this).log("sync result notice not shown: " + e);
        }
        stopSelf(RUNS.lastStart());
    }

    @Override
    public void onRingStatus() {
        // the main thread, as the end: once ended, no notice comes back (issue #592)
        if (!RUNS.running()) return;
        boolean watch = RUNS.current() == SyncRuns.WATCH;
        // the ring's line without the words of the title ("About 40 % (1234 events so far)", review of 2fc3d99); the watch's
        // step line the same way during the watch part (issue #609)
        String title = watch ? SyncRuns.WATCH_TITLE : app.openring.core.SyncProgress.NOTIFICATION_TITLE;
        String text = watch ? SyncRuns.watchNotificationText(app.openring.ble.WatchSync.SHOWN.line())
                : app.openring.core.SyncProgress.notificationText(RingManager.get(this).status());
        String both = title + "\n" + text;
        synchronized (this) {
            // a watch update comes up to 4 times a second and leaves the line as it was: nothing new to show
            if (both.equals(shownText)) return;
            shownText = both;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(ID, build(title, text));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
