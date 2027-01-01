package app.openring.core;

import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A wait for one Bluetooth answer (an MTU, a service discovery, a descriptor or characteristic write) that ends as
 * soon as the link is gone (issue #231). Android does not bring back a link opened without autoConnect by itself, so
 * once it dropped no answer comes any more and waiting out the timeout only costs radio time and wake lock.
 *
 * With a link that stays up it behaves as {@code queue.poll(timeout)}: the same answer, the same timeout. An answer
 * already in the queue wins over a drop, so a reply that came just before the link went is still used.
 */
public final class LinkWait {
    /** Whether the link is still up; GattLink answers with its {@code connected}, set by the Bluetooth callback. */
    public interface Link {
        boolean up();
    }

    /** How often a wait looks at the link: a drop ends it within this time. */
    public static final long SLICE_MS = 250;
    /** The error when the link dropped while the connection was being set up; SyncError sorts it as "not reached". */
    public static final String SETUP_DROPPED = "connection failed (the link dropped during setup)";
    /** The error when the link dropped while a request waited for its answer; the same text a write to a gone link gives. */
    public static final String DROPPED = "ring disconnected";
    /**
     * The error of a write to a link that was already down before it started (review of #622): nothing went out, unlike
     * {@link #DROPPED} during the wait for the write's acknowledgement. SyncError sorts it as "broke off" like that one.
     */
    public static final String NOT_CONNECTED = "ring disconnected before the write";
    /** The error when the Bluetooth stack would not start a write: nothing went out. */
    public static final String REFUSED_WRITE = "Bluetooth stack refused the write";

    private LinkWait() {
    }

    /**
     * The next answer in {@code answers} within {@code timeoutMs}, or null when none came in that time. Throws
     * {@code IOException(dropped)} as soon as {@code link} is down and no answer is waiting.
     */
    public static <T> T poll(BlockingQueue<T> answers, long timeoutMs, Link link, String dropped) throws IOException, InterruptedException {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, timeoutMs));
        long slice = TimeUnit.MILLISECONDS.toNanos(SLICE_MS);
        while (true) {
            T v = answers.poll();
            if (v != null) return v;
            if (!link.up()) {
                // an answer offered just before the drop (after the poll above, before up() said no) still wins
                v = answers.poll();
                if (v != null) return v;
                throw new IOException(dropped);
            }
            long left = end - System.nanoTime();
            if (left <= 0) return null;
            v = answers.poll(Math.min(slice, left), TimeUnit.NANOSECONDS);
            if (v != null) return v;
        }
    }
}
