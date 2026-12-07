package app.openring.data;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * Temp copies of the history in the app's cache, of one kind: the restore's ({@link Backup}, restore-*.db) or the copy an
 * export or a backup is made from ({@link Exporter}, export-*.db). Each kind keeps the names it made in this process; any
 * other file of its kind in the cache was left by an app that was stopped, and {@link #cleanStale} deletes it. One class, so
 * the two kinds cannot drift apart: they hold a full copy of the person's history, and a fix to their clean up was needed
 * twice before.
 */
final class TempCopies {
    /** The side files SQLite may write next to a copy; {@link #release} deletes them with it. */
    private static final String[] SIDE = {"", "-wal", "-shm", "-journal"};

    private final String newPrefix, stalePrefix;
    /** Names of the copies this process made and has not released yet. */
    private final Set<String> live = new HashSet<String>();

    /**
     * @param newPrefix   the start of each new copy's name ("restore-", "export-")
     * @param stalePrefix the start of the names {@link #cleanStale} looks at: "restore" without the dash, so the single
     *                    {@code restore.db} older versions used goes too; "export-" for the export
     */
    TempCopies(String newPrefix, String stalePrefix) {
        this.newPrefix = newPrefix;
        this.stalePrefix = stalePrefix;
    }

    /**
     * A new empty file in the cache, owned until {@link #release}. Made and noted under one lock, so a {@link #cleanStale} at
     * the same moment cannot take it for a left over one.
     */
    File newTemp(Context c) throws IOException {
        synchronized (live) {
            File f = File.createTempFile(newPrefix, ".db", c.getCacheDir());
            live.add(f.getName());
            return f;
        }
    }

    /** Delete a copy and its side files, and forget it; nothing for null. */
    void release(File f) {
        if (f == null) return;
        for (String s : SIDE) new File(f.getPath() + s).delete();
        synchronized (live) {
            live.remove(f.getName());
        }
    }

    /** Delete the files of this kind in the cache that no copy in this process owns, with their side files. */
    void cleanStale(Context c) {
        File[] fs = c.getCacheDir().listFiles();
        if (fs == null) return;
        synchronized (live) {
            for (File f : fs) {
                String n = f.getName();
                if (!n.startsWith(stalePrefix)) continue;
                int end = n.indexOf(".db");
                if (end < 0) continue;
                if (!live.contains(n.substring(0, end + 3))) f.delete();
            }
        }
    }
}
