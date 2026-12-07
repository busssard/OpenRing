package app.openring.core;

import java.util.Locale;

/**
 * Lines for the Log tab that say where the app spends its time (owner's wish of 28 November: one copied Log tab should explain a
 * slow phone). Only slow steps are written, so a fast app keeps a short log, and everything measured costs next to nothing:
 * a clock read before and after, and the memory the Java runtime already knows. Plain Java, so the JVM tests run it.
 */
public final class Speed {
    private Speed() {}

    /** A step that takes longer than this is written down (half a second is when people notice a wait). */
    public static final long SLOW_MS = 500;

    /** "slow: sleep tab built in 2.4 s (14 cards), memory 84 of 256 MB", or null when the step was fast. */
    public static String slow(String what, long ms, String detail, long usedBytes, long maxBytes) {
        if (ms < SLOW_MS) return null;
        return "slow: " + what + " in " + seconds(ms) + (detail == null || detail.isEmpty() ? "" : " (" + detail + ")")
                + ", " + memory(usedBytes, maxBytes);
    }

    /** A step written down however long it took (a sync, an analysis: rare, and their length is the question). */
    public static String took(String what, long ms, String detail, long usedBytes, long maxBytes) {
        return "took: " + what + " " + seconds(ms) + (detail == null || detail.isEmpty() ? "" : " (" + detail + ")")
                + ", " + memory(usedBytes, maxBytes);
    }

    /** The first line of a session: what runs where, so a slow line can be read against the phone it came from. */
    public static String start(String app, String phone, int android, int cores, long maxBytes, long freeOfPhoneBytes,
            boolean phoneLow, long historyBytes) {
        return "start: app " + app + ", " + phone + ", Android " + android + ", " + cores + " cores, app memory limit "
                + mb(maxBytes) + " MB, phone memory free " + mb(freeOfPhoneBytes) + " MB" + (phoneLow ? " (low)" : "")
                + ", history file " + mb(historyBytes) + " MB";
    }

    /**
     * The phone asked the open app to give memory back. Only Android's levels running low (10) and running critical (15) are
     * written; Android 14 and newer no longer send them, so there this line never appears (the memory in each slow and took
     * line is the guide there).
     */
    public static String trim(int level, long usedBytes, long maxBytes) {
        String name = level >= 15 ? "running critical" : "running low";
        return "memory: the phone asked to free memory (" + name + ", level " + level + "), " + memory(usedBytes, maxBytes);
    }

    static String memory(long used, long max) {
        return "memory " + mb(used) + " of " + mb(max) + " MB";
    }

    static String seconds(long ms) {
        if (ms < 10000) return String.format(Locale.US, "%.1f s", ms / 1000.0);
        return Math.round(ms / 1000.0) + " s";
    }

    static long mb(long bytes) {
        return Math.round(bytes / (1024.0 * 1024.0));
    }
}
