import android.content.Context;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

import app.openring.data.Backup;
import app.openring.data.Exporter;

/**
 * The temp copies of the history in the app's cache: the restore's ({@code Backup}, files restore-*.db) and the export's and
 * backup's ({@code Exporter}, files export-*.db). Each keeps the names it made in this process; {@code release} deletes a copy
 * with its side files and forgets it; {@code cleanStale} deletes every file of its kind that no copy in this process owns, and
 * nothing else. Pins the exact file names each one deletes and keeps, so the two stay what they were when they share one
 * class. Synthetic files only, no health data. Run by tests/run_pipeline.sh after EffectPipelineTest.
 */
public class TempPipelineTest {
    static int passed, failed;

    static void check(String name, boolean ok, Object info) {
        if (ok) passed++;
        else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + (info == null ? "" : "  (" + info + ")"));
    }

    public static void main(String[] args) throws Exception {
        System.out.println("Temp copies of the history in the cache");
        // Backup's restore files: made as restore-*.db, every restore*.db not owned is stale (the old single restore.db too)
        kind("restore", Backup.class, "restore-",
                new String[] {"restore.db", "restore-123.db", "restore-123.db-wal", "restore-123.db-shm", "restore-123.db-journal",
                        "restore-9.dbx", "restoreX.db"},
                new String[] {"restore-123.txt", "restore", "Restore-1.db", "export-9.db", "notes.db", "openring.db", "x-restore-1.db"});
        // Exporter's copies: made as export-*.db, only export-*.db not owned is stale (export.db without the dash stays)
        kind("export", Exporter.class, "export-",
                new String[] {"export-123.db", "export-123.db-wal", "export-123.db-shm", "export-123.db-journal", "export-9.dbx"},
                new String[] {"export.db", "export-7.tmp", "export", "Export-1.db", "restore-5.db", "restore.db", "openring.db"});
        apart();
        threads(Backup.class, "restore-");
        threads(Exporter.class, "export-");
        System.out.println("temp: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static Context fresh(String name) throws Exception {
        return new Context(Files.createTempDirectory(name).toFile());
    }

    static Method method(Class<?> k, String name, Class<?>... params) throws Exception {
        Method m = k.getDeclaredMethod(name, params);
        m.setAccessible(true);
        return m;
    }

    static Object call(Method m, Object... args) throws Exception {
        try {
            return m.invoke(null, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception) throw (Exception) e.getCause();
            throw e;
        }
    }

    static File newTemp(Class<?> k, Context c) throws Exception {
        return (File) call(method(k, "newTemp", Context.class), c);
    }

    static void release(Class<?> k, File f) throws Exception {
        call(method(k, "release", File.class), f);
    }

    static void cleanStale(Class<?> k, Context c) throws Exception {
        call(method(k, "cleanStale", Context.class), c);
    }

    static void touch(File dir, String name) throws Exception {
        Files.write(new File(dir, name).toPath(), new byte[] {1});
    }

    static TreeSet<String> names(Context c) {
        String[] l = c.getCacheDir().list();
        return new TreeSet<String>(l == null ? Collections.<String>emptyList() : Arrays.asList(l));
    }

    /** One kind of copy: its names, its side files, what its clean up deletes and keeps, release and forget. */
    static void kind(String label, Class<?> k, String prefix, String[] stale, String[] other) throws Exception {
        Context c = fresh("openring-temp-" + label);
        File dir = c.getCacheDir();
        File a = newTemp(k, c), b = newTemp(k, c);
        check(label + ": a new copy is an empty file in the cache named " + prefix + "...db",
                a.exists() && a.length() == 0 && dir.equals(a.getParentFile()) && a.getName().startsWith(prefix) && a.getName().endsWith(".db"),
                a.getPath());
        check(label + ": two copies get two names", !a.getName().equals(b.getName()), a.getName() + ", " + b.getName());

        // an owned copy with its side files (SQLite writes them next to it)
        for (String s : new String[] {"-wal", "-shm", "-journal"}) touch(dir, a.getName() + s);
        for (String n : stale) touch(dir, n);
        for (String n : other) touch(dir, n);
        cleanStale(k, c);
        TreeSet<String> want = new TreeSet<String>(Arrays.asList(other));
        want.add(a.getName());
        want.add(b.getName());
        for (String s : new String[] {"-wal", "-shm", "-journal"}) want.add(a.getName() + s);
        check(label + ": clean up deletes exactly the stale files of its kind, keeps owned copies, their side files and every other file",
                names(c).equals(want), "left " + names(c) + ", wanted " + want);

        // release deletes the copy and its side files and forgets the name
        release(k, a);
        TreeSet<String> after = new TreeSet<String>(want);
        after.remove(a.getName());
        for (String s : new String[] {"-wal", "-shm", "-journal"}) after.remove(a.getName() + s);
        check(label + ": release deletes the copy and its three side files, nothing else", names(c).equals(after), names(c));
        touch(dir, a.getName());
        touch(dir, a.getName() + "-wal");
        cleanStale(k, c);
        check(label + ": a released name is no longer owned, clean up deletes it", names(c).equals(after), names(c));
        File gone = new File(dir, prefix + "never-made.db");
        release(k, gone);
        check(label + ": releasing a file that is not there changes nothing", names(c).equals(after), names(c));
        release(k, null);
        check(label + ": releasing nothing changes nothing", names(c).equals(after), names(c));
        release(k, b);
        cleanStale(k, c);
        check(label + ": after every copy is released only the other files stay", names(c).equals(new TreeSet<String>(Arrays.asList(other))), names(c));
    }

    /** The restore and the export keep their own lists: one's clean up never deletes the other's copy in use. */
    static void apart() throws Exception {
        Context c = fresh("openring-temp-apart");
        File r = newTemp(Backup.class, c), e = newTemp(Exporter.class, c);
        cleanStale(Backup.class, c);
        cleanStale(Exporter.class, c);
        check("restore and export copies in use both survive both clean ups", r.exists() && e.exists(), names(c));
        // a restore file named like an export copy is the export's business, and the other way round
        release(Backup.class, e);
        check("the restore's release deletes the file it is given, whoever made it", !e.exists(), names(c));
        touch(c.getCacheDir(), e.getName());
        cleanStale(Exporter.class, c);
        check("the export's list was not changed by the restore's release (its copy is kept)", e.exists(), names(c));
        release(Exporter.class, e);
        release(Backup.class, r);
        check("nothing left", names(c).isEmpty(), names(c));
    }

    /** Copies made and released from several threads at once: every name is kept until released, none is lost. */
    static void threads(final Class<?> k, String prefix) throws Exception {
        final Context c = fresh("openring-temp-threads");
        final List<File> made = Collections.synchronizedList(new ArrayList<File>());
        final List<Exception> errors = Collections.synchronizedList(new ArrayList<Exception>());
        Thread[] ts = new Thread[8];
        for (int t = 0; t < ts.length; t++) {
            ts[t] = new Thread(new Runnable() {
                public void run() {
                    try {
                        for (int i = 0; i < 50; i++) {
                            made.add(newTemp(k, c));
                            if (i % 10 == 0) cleanStale(k, c);
                        }
                    } catch (Exception e) {
                        errors.add(e);
                    }
                }
            });
            ts[t].start();
        }
        for (Thread t : ts) t.join();
        cleanStale(k, c);
        int left = 0;
        for (File f : made) if (f.exists()) left++;
        check(prefix + " copies made on 8 threads at once while clean up runs: all 400 kept", errors.isEmpty() && made.size() == 400 && left == 400,
                errors.isEmpty() ? left + " of " + made.size() : errors.get(0).toString());
        for (File f : made) release(k, f);
        cleanStale(k, c);
        check(prefix + " every copy released: none left", names(c).isEmpty(), names(c).size() + " left");
    }
}
