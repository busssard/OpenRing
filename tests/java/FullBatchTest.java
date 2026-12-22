import app.openring.core.HistoryBatch;
import app.openring.core.Hex;
import app.openring.core.Protocol;
import app.openring.core.RingClient;
import app.openring.core.RingEvent;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Issue #577: the history download asks for 255 events per legacy request and went on from "newest time plus one". When a
 * full batch ended inside a group of events with the same ring time, the rest of the group was never asked for again. A
 * made up legacy ring (as Ring 4 fw 2.6.7) with groups of events at one time; every event must arrive exactly once.
 */
public class FullBatchTest {
    static int pass, fail;

    static void check(String name, boolean ok, Object detail) {
        if (ok) pass++;
        else fail++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + (detail == null ? "" : "  (" + detail + ")"));
    }

    /** Serves every stored event at or above the asked counter in storage order, {@code per} at most, then the bytes left. */
    static final class GroupRing implements RingClient.Link {
        final List<long[]> stored = new ArrayList<long[]>(); // {ds, body}
        final int per;
        final Deque<byte[]> inbox = new ArrayDeque<byte[]>();
        int requests;

        GroupRing(int per) {
            this.per = per;
        }

        void add(long ds, long body) {
            stored.add(new long[] {ds, body});
        }

        public void write(byte[] data) {
            String h = Hex.encode(data);
            if (h.equals("280100")) {
                inbox.add(Hex.decode("290100"));
            } else if (h.startsWith("2f")) {
                inbox.add(Hex.decode("2f020041")); // extended history unsupported
            } else if (h.startsWith("1009")) {
                requests++;
                long start = Protocol.Le.u32(data, 2);
                List<long[]> match = new ArrayList<long[]>();
                for (long[] e : stored) if (e[0] >= start) match.add(e);
                int n = Math.min(per, match.size());
                for (int i = 0; i < n; i++) {
                    byte[] e = new byte[10];
                    e[0] = 0x43;
                    e[1] = 0x08;
                    Protocol.Le.putU32(e, 2, match.get(i)[0]);
                    Protocol.Le.putU32(e, 6, match.get(i)[1]);
                    inbox.add(e);
                }
                byte[] sum = Hex.decode("1106000000000000");
                Protocol.Le.putU32(sum, 4, (match.size() - n) * 10L);
                inbox.add(sum);
            }
        }

        public byte[] poll(long timeoutMs) {
            return inbox.poll();
        }

        public void clearInbox() {
            inbox.clear();
        }
    }

    /** What a sync stores: the events table's unique key (tag, ds, body) ignores repeats. */
    static final class Store implements RingClient.BatchSink {
        final Set<String> rows = new HashSet<String>();
        int offered;
        long cursor;
        int stopAfter = -1, batches;

        public boolean onBatch(List<RingEvent> batch, long next, long left, int total) {
            if (stopAfter >= 0 && batches >= stopAfter) return false; // the app stopped: this batch is not stored
            batches++;
            for (RingEvent e : batch) {
                rows.add(e.tag + ":" + e.ds + ":" + Hex.encode(e.body));
                offered++;
            }
            cursor = next;
            return true;
        }
    }

    static Set<String> all(GroupRing r) {
        Set<String> s = new HashSet<String>();
        for (long[] e : r.stored) {
            byte[] b = new byte[4];
            Protocol.Le.putU32(b, 0, e[1]);
            s.add("67:" + e[0] + ":" + Hex.encode(b));
        }
        return s;
    }

    static RingClient.DrainResult drain(GroupRing r, Store st, long from) throws Exception {
        return new RingClient(r).quiet(5).drain(from, st);
    }

    public static void main(String[] args) throws Exception {
        // the issue's ring: 4,000 time steps, about every tenth with four events at once
        GroupRing r = new GroupRing(255);
        Random rnd = new Random(577);
        long body = 0;
        for (int t = 0; t < 4000; t++) {
            int n = rnd.nextInt(10) == 0 ? 4 : 1;
            for (int i = 0; i < n; i++) r.add(1000 + t * 600L, body++);
        }
        Store st = new Store();
        RingClient.DrainResult res = drain(r, st, 0);
        Set<String> want = all(r);
        check("#577 every event of the ring arrives", st.rows.equals(want), st.rows.size() + " of " + want.size());
        check("#577 none is offered twice within one download", st.offered == want.size(), st.offered + " offered");
        check("#577 the download counts each event once", res.eventsSynced == want.size(), res.eventsSynced);
        long newest = 1000 + 3999 * 600L;
        check("#577 the download ends one past the newest time", res.nextCursor == newest + 1 && st.cursor == newest + 1, res.nextCursor);

        // a next sync with nothing new: nothing offered, the cursor stays (the reboot probe still sees 0 events)
        Store again = new Store();
        RingClient.DrainResult res2 = drain(r, again, res.nextCursor);
        check("#577 a sync with nothing new offers nothing", res2.eventsSynced == 0 && again.rows.isEmpty(), res2.eventsSynced);

        // a group cut at the batch end, small rings to see it: 3 events per batch, a group of 2 at the boundary
        // the rule on the batch level
        HistoryBatch hb = batch(new long[][] {{10, 1}, {20, 2}, {30, 3}}, 50);
        HistoryBatch v = HistoryBatch.validate(hb, 0, true, null);
        check("#577 a full batch keeps the cursor at its newest time", v.held && v.nextCursor == 30 && v.atNewest.size() == 1, v.nextCursor);
        HistoryBatch next = HistoryBatch.validate(batch(new long[][] {{30, 3}, {30, 4}, {40, 5}}, 0), 30, false, v.atNewest);
        check("#577 the next batch skips the event it already had and keeps the rest of the group",
                next.events.size() == 2 && next.replayed == 1 && next.nextCursor == 41 && !next.held, next.events.size() + " " + next.nextCursor);
        HistoryBatch notFull = HistoryBatch.validate(batch(new long[][] {{10, 1}, {20, 2}, {30, 3}}, 0), 0, false, null);
        check("#577 a batch that is not full goes one past its newest time, as before", !notFull.held && notFull.nextCursor == 31, notFull.nextCursor);
        HistoryBatch oneTime = HistoryBatch.validate(batch(new long[][] {{30, 1}, {30, 2}, {30, 3}}, 10), 30, true, null);
        check("#577 a full batch of one single time goes one further (else it would never move on)", !oneTime.held && oneTime.nextCursor == 31, oneTime.nextCursor);
        HistoryBatch two = HistoryBatch.validate(batch(new long[][] {{10, 1}, {20, 2}, {30, 3}}, 50), 0, true, null);
        check("#577 the old validate is unchanged", HistoryBatch.validate(batch(new long[][] {{10, 1}, {20, 2}, {30, 3}}, 50), 0).nextCursor == 31 && two.nextCursor == 30, null);

        // a group larger than a batch: the old behaviour (one further) is kept, the download still ends
        GroupRing big = new GroupRing(255);
        for (int i = 0; i < 300; i++) big.add(5000, i);
        for (int i = 0; i < 10; i++) big.add(6000 + i, 1000 + i);
        Store sb = new Store();
        RingClient.DrainResult rb = drain(big, sb, 0);
        check("#577 a group larger than one batch: the download moves on and ends", rb.nextCursor == 6010 && big.requests < 20, rb.nextCursor + " in " + big.requests);
        check("#577 ... the later events still arrive (the 45 beyond a batch at one time cannot be asked for)", sb.rows.size() == 255 + 10, sb.rows.size());

        // a download that ends exactly on a full batch: the held cursor is resolved, the saved one is past the newest time
        GroupRing exact = new GroupRing(255);
        for (int i = 0; i < 255; i++) exact.add(100 + i / 2, i);
        Store se = new Store();
        RingClient.DrainResult re = drain(exact, se, 0);
        check("#577 ending on a full batch: every event, cursor saved one past the newest time",
                se.rows.equals(all(exact)) && re.nextCursor == 100 + 254 / 2 + 1 && se.cursor == re.nextCursor, re.nextCursor + " saved " + se.cursor);

        // stopped after a held batch: the next sync starts at the saved (held) cursor and still gets everything
        Store first = new Store();
        first.stopAfter = 3;
        try {
            drain(r, first, 0);
        } catch (IOException expected) {
            // storage failed; batch not acknowledged
        }
        Store rest = new Store();
        RingClient.DrainResult rr = drain(r, rest, first.cursor);
        Set<String> both = new HashSet<String>(first.rows);
        both.addAll(rest.rows);
        check("#577 a download stopped after a held batch is completed by the next one", both.equals(want) && rr.nextCursor == newest + 1, both.size() + " of " + want.size());

        // a reboot probe (drain from cursor minus one) still answers as before
        RingClient probe = new RingClient(r).quiet(5);
        check("#577 the reboot probe still finds the newest event", probe.cursorMarkerPresent(newest + 1), null);

        System.out.println("full batch: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }

    static HistoryBatch batch(long[][] events, long bytesLeft) throws Exception {
        List<app.openring.core.Packet> ps = new ArrayList<app.openring.core.Packet>();
        for (long[] e : events) {
            byte[] p = new byte[8];
            Protocol.Le.putU32(p, 0, e[0]);
            Protocol.Le.putU32(p, 4, e[1]);
            ps.add(new app.openring.core.Packet(0x43, p));
        }
        byte[] sum = new byte[6];
        Protocol.Le.putU32(sum, 2, bytesLeft);
        ps.add(new app.openring.core.Packet(0x11, sum));
        return HistoryBatch.decode(ps);
    }
}
