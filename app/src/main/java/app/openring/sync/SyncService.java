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
import app.openring.ble.RingManager;
import app.openring.ui.MainActivity;

/** Foreground service that keeps a user started sync alive while the app is in the background. */
public final class SyncService extends Service implements RingManager.Listener {
    static final String CHANNEL = "sync";
    static final int ID = 7;
    /** The notice after a failed sync; stays after the sync notification is gone (issue #91). */
    static final int FAILED_ID = 8;
    private volatile boolean running;
    /** The text the sync notification shows now; an unchanged text is not sent again (review of dbc5c9d). */
    private String shownText;

    public static void start(Context c) {
        Intent i = new Intent(c, SyncService.class);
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

    Notification build(String text) {
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ring)
                .setContentTitle(app.openring.core.SyncProgress.NOTIFICATION_TITLE)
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
        Notification n = build("Starting");
        synchronized (this) {
            shownText = null; // the notice shows "Starting" now, so the next status is sent whatever it says
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(ID, n);
            }
        } catch (RuntimeException e) {
            // e.g. Bluetooth permission revoked: a connected device service may not start
            RingManager.get(this).log("could not start the sync service: " + e.getMessage());
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            RingManager.get(this).addListener(this);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                    android.os.PowerManager.WakeLock wl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "openring:sync");
                    wl.acquire(3 * 60 * 60 * 1000L);
                    RingManager.SyncResult res = null;
                    try {
                        res = RingManager.get(SyncService.this).syncBlocking();
                        AfterSync.run(SyncService.this);
                    } catch (Throwable e) {
                        // the app goes on and the failure notice says it (issue #334); the class and place only, as syncBlocking stores it
                        res = new RingManager.SyncResult();
                        res.message = app.openring.core.SyncError.startFailed(e);
                        try {
                            RingManager.get(SyncService.this).log("sync failed: " + android.util.Log.getStackTraceString(e));
                        } catch (Throwable ignored) {
                            android.util.Log.e("OpenRing", "sync failed", e);
                        }
                    } finally {
                        if (wl.isHeld()) wl.release();
                        running = false;
                        RingManager.get(SyncService.this).removeListener(SyncService.this);
                        stopForeground(true);
                        try {
                            showResult(res);
                        } catch (RuntimeException e) {
                            RingManager.get(SyncService.this).log("sync result notice not shown: " + e);
                        }
                        stopSelf();
                    }
                }
            }, "ring-sync").start();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onRingStatus() {
        if (!running) return;
        // the ring's line without the words of the title ("About 40 % (1234 events so far)", review of 2fc3d99)
        String text = app.openring.core.SyncProgress.notificationText(RingManager.get(this).status());
        synchronized (this) {
            // a watch update comes up to 4 times a second and leaves the ring's line as it was: nothing new to show
            if (text == null ? shownText == null : text.equals(shownText)) return;
            shownText = text;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(ID, build(text));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
