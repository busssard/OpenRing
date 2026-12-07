package app.openring.ui;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

import app.openring.ble.RingManager;
import app.openring.core.Speed;

/**
 * Writes {@link Speed} lines into the Log tab (owner's wish of 28 November). Costs only a clock read per step and, for a slow
 * one, the memory the runtime already knows; nothing is counted in the database and nothing runs on its own.
 */
final class SpeedLog {
    private SpeedLog() {}

    /** The start line is written once per app start. */
    private static boolean started;

    static long now() {
        return SystemClock.elapsedRealtime();
    }

    /** Writes the step when it took {@link Speed#SLOW_MS} or longer since {@code since} ({@link #now}). */
    static void slow(Context c, String what, long since, String detail) {
        long ms = now() - since;
        if (ms < Speed.SLOW_MS) return;
        Runtime r = Runtime.getRuntime();
        String line = Speed.slow(what, ms, detail, r.totalMemory() - r.freeMemory(), r.maxMemory());
        if (line != null) RingManager.get(c).log(line);
    }

    /** Once per app start: the app's version, the phone, its memory and the size of the history file. */
    static void start(Context c) {
        if (started) return;
        started = true;
        try {
            String version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) am.getMemoryInfo(mi);
            long history = c.getDatabasePath(app.openring.data.Db.REAL).length();
            RingManager.get(c).log(Speed.start(version, Build.MANUFACTURER + " " + Build.MODEL, Build.VERSION.SDK_INT,
                    Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory(), mi.availMem, mi.lowMemory, history));
        } catch (Exception e) {
            // only a log line; it must never stop the app
            RingManager.get(c).log("start: " + e);
        }
    }

    /** The phone asked apps to free memory: written with the memory used then. */
    static void trim(Context c, int level) {
        Runtime r = Runtime.getRuntime();
        RingManager.get(c).log(Speed.trim(level, r.totalMemory() - r.freeMemory(), r.maxMemory()));
    }
}
