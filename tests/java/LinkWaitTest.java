import app.openring.core.LinkWait;
import app.openring.core.SyncError;

import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The Bluetooth answer wait that ends when the link drops (issue #231, {@code core/LinkWait}), with real queues, threads
 * and clocks as GattLink uses them: an answer in time, a drop while waiting, a link already gone, an answer before the
 * drop, the full timeout without a drop, an answer near the end, zero and negative timeouts, an interrupt, and how the
 * two texts are sorted and retried. Run with tests/run_tests.sh.
 */
public class LinkWaitTest {
    static int passed, failed;

    static void check(String name, boolean ok, Object detail) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name + "  (" + detail + ")");
        }
    }

    /** A link whose state another thread can change, as GattLink's Bluetooth callback changes {@code connected}. */
    static final class Flag implements LinkWait.Link {
        final AtomicBoolean on = new AtomicBoolean(true);

        @Override
        public boolean up() {
            return on.get();
        }
    }

    /** Runs {@code r} after {@code ms} on another thread. */
    static void later(final long ms, final Runnable r) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(ms);
                } catch (InterruptedException e) {
                    return;
                }
                r.run();
            }
        });
        t.setDaemon(true);
        t.start();
    }

    static long ms(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** What a wait gave: the answer, or the error text, and how long it took. */
    static final class Out {
        Integer answer;
        String error;
        long took;
    }

    static Out run(LinkedBlockingQueue<Integer> q, long timeoutMs, Flag link, String text) throws InterruptedException {
        Out o = new Out();
        long t0 = System.nanoTime();
        try {
            o.answer = LinkWait.poll(q, timeoutMs, link, text);
        } catch (IOException e) {
            o.error = e.getMessage();
        }
        o.took = ms(t0);
        return o;
    }

    public static void main(String[] args) throws Exception {
        // upper time limits leave about 1 s for a busy CI machine, the lower limits stay strict (no wait got shorter); the
        // "at once" checks stay below one slice, so a first look that waited a slice would still fail
        final long slice = LinkWait.SLICE_MS;
        check("a drop is seen within a quarter second", slice == 250, slice);

        // an answer in time is returned at its time, the link up all along (the old poll's answer)
        final LinkedBlockingQueue<Integer> q1 = new LinkedBlockingQueue<Integer>();
        Flag f1 = new Flag();
        later(120, new Runnable() {
            public void run() {
                q1.offer(0);
            }
        });
        Out o1 = run(q1, 6000, f1, LinkWait.SETUP_DROPPED);
        check("an answer in time is returned", o1.answer != null && o1.answer == 0 && o1.error == null, o1.answer + " " + o1.error);
        check("an answer in time is returned when it comes, without waiting out the 6 s timeout", o1.took >= 100 && o1.took < 120 + 1000, o1.took);

        // a drop while waiting ends a 5 s wait within one slice, with the text given
        final Flag f2 = new Flag();
        later(300, new Runnable() {
            public void run() {
                f2.on.set(false);
            }
        });
        Out o2 = run(new LinkedBlockingQueue<Integer>(), 5000, f2, LinkWait.SETUP_DROPPED);
        check("a drop while waiting ends the wait with the setup text", LinkWait.SETUP_DROPPED.equals(o2.error) && o2.answer == null, o2.error);
        check("a drop while waiting ends it soon after the drop (one slice; the upper limit leaves 1 s for a busy machine)", o2.took >= 280 && o2.took < 300 + slice + 1000, o2.took);

        // the 45 s wait of the subscription ends as fast
        final Flag f2b = new Flag();
        later(100, new Runnable() {
            public void run() {
                f2b.on.set(false);
            }
        });
        Out o2b = run(new LinkedBlockingQueue<Integer>(), 45000, f2b, LinkWait.SETUP_DROPPED);
        check("a drop ends the 45 s subscription wait soon after the drop, not after 45 s", o2b.error != null && o2b.took < 100 + slice + 1000, o2b.took);

        // a link already gone ends at once, without waiting a slice
        Flag f3 = new Flag();
        f3.on.set(false);
        Out o3 = run(new LinkedBlockingQueue<Integer>(), 20000, f3, LinkWait.DROPPED);
        check("a link already gone ends at once with the text given", LinkWait.DROPPED.equals(o3.error) && o3.took < slice, o3.error + " " + o3.took);

        // an answer that came before the drop still wins (a reply just before the link went is used)
        LinkedBlockingQueue<Integer> q4 = new LinkedBlockingQueue<Integer>();
        q4.offer(5);
        Flag f4 = new Flag();
        f4.on.set(false);
        Out o4 = run(q4, 6000, f4, LinkWait.SETUP_DROPPED);
        check("an answer queued before the drop wins over the drop", o4.answer != null && o4.answer == 5 && o4.error == null, o4.answer + " " + o4.error);
        // and the next wait on the same gone link fails at once
        Out o4b = run(q4, 6000, f4, LinkWait.SETUP_DROPPED);
        check("the next wait on the gone link fails at once", LinkWait.SETUP_DROPPED.equals(o4b.error) && o4b.took < slice, o4b.took);

        // an answer and the drop in the same moment: the answer offered first is used
        final LinkedBlockingQueue<Integer> q4c = new LinkedBlockingQueue<Integer>();
        final Flag f4c = new Flag();
        later(150, new Runnable() {
            public void run() {
                q4c.offer(7);
                f4c.on.set(false);
            }
        });
        Out o4c = run(q4c, 6000, f4c, LinkWait.SETUP_DROPPED);
        check("an answer offered just before the drop is used", o4c.answer != null && o4c.answer == 7, o4c.answer + " " + o4c.error);

        // the race without threads: the answer arrives after the first look at the queue and the link reports down in
        // the same moment (up() offers the answer, then says no); the answer still wins, the drop text does not come
        final LinkedBlockingQueue<Integer> q4d = new LinkedBlockingQueue<Integer>();
        LinkWait.Link racing = new LinkWait.Link() {
            @Override
            public boolean up() {
                q4d.offer(9);
                return false;
            }
        };
        Integer a4d = null;
        String e4d = null;
        try {
            a4d = LinkWait.poll(q4d, 6000, racing, LinkWait.SETUP_DROPPED);
        } catch (IOException e) {
            e4d = e.getMessage();
        }
        check("an answer offered while the link reports the drop still wins", a4d != null && a4d == 9 && e4d == null, a4d + " " + e4d);

        // no answer and no drop: the whole timeout, not shorter, at most a little longer (the old poll's null)
        Out o5 = run(new LinkedBlockingQueue<Integer>(), 1100, new Flag(), LinkWait.SETUP_DROPPED);
        check("no answer and no drop gives null, not an error", o5.answer == null && o5.error == null, o5.error);
        check("no answer and no drop waits the whole timeout", o5.took >= 1100, o5.took);
        check("no answer and no drop does not wait much longer than the timeout", o5.took < 1100 + 1000, o5.took);

        // a timeout that is not a multiple of the slice keeps its exact length
        Out o5b = run(new LinkedBlockingQueue<Integer>(), 380, new Flag(), LinkWait.SETUP_DROPPED);
        check("a timeout between slices waits at least its length, and not much longer", o5b.answer == null && o5b.error == null && o5b.took >= 380 && o5b.took < 380 + 1000, o5b.took);

        // an answer close to the end of the time still counts
        final LinkedBlockingQueue<Integer> q6 = new LinkedBlockingQueue<Integer>();
        later(2000, new Runnable() {
            public void run() {
                q6.offer(1);
            }
        });
        Out o6 = run(q6, 3000, new Flag(), LinkWait.SETUP_DROPPED);
        check("an answer near the end of the time still counts", o6.answer != null && o6.answer == 1, o6.answer + " " + o6.took);

        // zero and negative timeouts: what is there, else null at once
        LinkedBlockingQueue<Integer> q7 = new LinkedBlockingQueue<Integer>();
        Out o7 = run(q7, 0, new Flag(), LinkWait.SETUP_DROPPED);
        check("a zero timeout with nothing there gives null at once", o7.answer == null && o7.error == null && o7.took < slice, o7.took);
        q7.offer(3);
        Out o7b = run(q7, -5, new Flag(), LinkWait.SETUP_DROPPED);
        check("a negative timeout still gives what is there", o7b.answer != null && o7b.answer == 3, o7b.answer);

        // a link that drops and comes back before the wait looks (the reconnect after bonding) is up again: it waits on
        Flag f8 = new Flag();
        f8.on.set(false);
        f8.on.set(true);
        Out o8 = run(new LinkedBlockingQueue<Integer>(), 300, f8, LinkWait.SETUP_DROPPED);
        check("a link up again waits as before", o8.error == null && o8.took >= 300, o8.error + " " + o8.took);

        // an interrupt still ends the wait with InterruptedException, as the old poll did
        final Thread me = Thread.currentThread();
        later(100, new Runnable() {
            public void run() {
                me.interrupt();
            }
        });
        boolean interrupted = false;
        long t9 = System.nanoTime();
        try {
            LinkWait.poll(new LinkedBlockingQueue<Integer>(), 5000, new Flag(), LinkWait.SETUP_DROPPED);
        } catch (InterruptedException e) {
            interrupted = true;
        }
        check("an interrupt still throws InterruptedException at once", interrupted && ms(t9) < 100 + 1000, ms(t9));
        Thread.interrupted();

        // the texts: a drop during setup is "not reached" (keep the ring close), a drop during a request "broke off";
        // both are retried as before (issue #157), neither sends the person to Bluetooth off and on or to pairing
        check("the setup text sorts as not reached", SyncError.kind(LinkWait.SETUP_DROPPED) == SyncError.Kind.NOT_REACHED, SyncError.kind(LinkWait.SETUP_DROPPED));
        check("the request text sorts as broke off", SyncError.kind(LinkWait.DROPPED) == SyncError.Kind.BROKE_OFF, SyncError.kind(LinkWait.DROPPED));
        check("a drop during setup is retried", SyncError.retryable(LinkWait.SETUP_DROPPED, true), "");
        check("a drop during a request is retried", SyncError.retryable(LinkWait.DROPPED, true), "");
        check("with Bluetooth off neither is retried", !SyncError.retryable(LinkWait.SETUP_DROPPED, false) && !SyncError.retryable(LinkWait.DROPPED, false), "");
        String plain = SyncError.plain(LinkWait.SETUP_DROPPED);
        check("the screen says to keep the ring close", plain.startsWith("The ring could not be reached. Keep it close to the phone"), plain);
        check("the screen text has no dash as punctuation", !plain.contains(" - ") && !plain.contains("–") && !plain.contains("—"), plain);

        System.out.println("LinkWait: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
