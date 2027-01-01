import android.content.Context;
import app.openring.data.Analyzer;
import app.openring.data.Db;

/**
 * Find my ring asks whether a long analysis runs without the database's class lock (issue #563): {@link Db#anyLongRun}
 * follows the long analyses exactly (true inside one, false after it, also after one that failed), answers while another
 * thread holds {@code Db.class} (as a restore does for its whole swap), and the Finder's tick has no {@code Db.get}. The
 * #230 and #260 gate checks in PipelineTest stay as they were. Uses PipelineTest's helpers; run by tests/run_pipeline.sh.
 */
public class LongRunPipelineTest {
    static int passed, failed;

    static void check(String name, boolean ok, Object info) {
        if (ok) passed++;
        else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + (info == null || ok ? "" : "  (" + info + ")"));
    }

    public static void main(String[] args) throws Exception {
        System.out.println("Long analysis seen without the class lock (#563)");
        follows();
        noClassLock();
        finderTick();
        PipelineTest.clean254();
        System.out.println("long run: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static void follows() throws Exception {
        final Context c = PipelineTest.history230("openring563-long", PipelineTest.T230, 21);
        final Db db = Db.get(c);
        check("#563 nothing runs: no long analysis", !Db.anyLongRun() && !db.longRun(), "");
        final boolean[] inside = {false, false};
        Analyzer.runAll(c, new Analyzer.Log() {
            @Override
            public void log(String m) {
                if (!m.endsWith(" sleep periods") || inside[0]) return;
                inside[0] = true;
                inside[1] = Db.anyLongRun() && db.longRun();
            }
        });
        check("#563 during Re analyse all: seen without the lock, as the database's own flag", inside[0] && inside[1], inside[0] + " " + inside[1]);
        check("#563 after it: no long analysis", !Db.anyLongRun() && !db.longRun(), "");
        try {
            Analyzer.runAll(c, PipelineTest.stopAt("sleep periods"));
        } catch (PipelineTest.Stop expected) {
            // the failed run of the test
        }
        check("#563 after a failed long analysis: no long analysis, never stuck", !Db.anyLongRun() && !db.longRun(), "");
        Analyzer.run(c, null); // the pending whole run of the stop above
        check("#563 and after the run that follows it", !Db.anyLongRun(), "");
    }

    /** A restore holds Db.class for its whole swap: the answer must not wait for it. */
    static void noClassLock() throws Exception {
        final Object held = new Object();
        final boolean[] holding = {false};
        Thread swap = new Thread(new Runnable() {
            @Override
            public void run() {
                synchronized (Db.class) {
                    synchronized (held) {
                        holding[0] = true;
                        held.notifyAll();
                    }
                    try {
                        Thread.sleep(3000);
                    } catch (InterruptedException e) {
                        // ends the hold
                    }
                }
            }
        });
        swap.start();
        synchronized (held) {
            while (!holding[0]) held.wait(1000);
        }
        long t0 = System.nanoTime();
        boolean any = Db.anyLongRun();
        long ms = (System.nanoTime() - t0) / 1000000;
        swap.interrupt();
        swap.join(5000);
        check("#563 the answer comes while another thread holds Db.class (a restore's swap)", !any && ms < 1000, ms + " ms");
    }

    /** The Finder's tick reads the flag without Db.get (issue #563). */
    static void finderTick() throws Exception {
        String src = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ui/FinderActivity.java")),
                java.nio.charset.StandardCharsets.UTF_8);
        int from = src.indexOf("void fingerTick(");
        int to = src.indexOf("void showFinger()", from);
        String tick = from < 0 || to < 0 ? "" : src.substring(from, to);
        check("#563 the Finder's tick has no Db.get and reads Db.anyLongRun", tick.contains("Db.anyLongRun()") && !tick.contains("Db.get("), tick.length());
    }
}
