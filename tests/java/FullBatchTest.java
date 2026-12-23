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
        /** Answers the extended request (Ring 4 and 5 style envelopes) instead of refusing it. */
        final boolean ext;
        final Deque<byte[]> inbox = new ArrayDeque<byte[]>();
        int requests;

        GroupRing(int per) {
            this(per, false);
        }

        GroupRing(int per, boolean ext) {
            this.per = per;
            this.ext = ext;
        }

        List<long[]> from(long start) {
            List<long[]> match = new ArrayList<long[]>();
            for (long[] e : stored) if (e[0] >= start) match.add(e);
            return match;
        }

        void add(long ds, long body) {
            stored.add(new long[] {ds, body});
        }

        public void write(byte[] data) {
            String h = Hex.encode(data);
            if (h.equals("280100")) {
                inbox.add(Hex.decode("290100"));
            } else if (h.startsWith("2f0c41") && ext) {
                requests++;
                long startMs = 0;
                for (int k = 7; k >= 0; k--) startMs = (startMs << 8) | (data[4 + k] & 0xff);
                int max = (data[12] & 0xff) | ((data[13] & 0xff) << 8);
                List<long[]> match = from(startMs / 100);
                int n = Math.min(Math.min(per, max), match.size());
                for (int i = 0; i < n; i++) inbox.add(envelope(match.get(i)[0], match.get(i)[1]));
                byte[] sum = Hex.decode("2f0a42000000000000000000");
                Protocol.Le.putU32(sum, 6, (match.size() - n) * 10L);
                inbox.add(sum);
            } else if (h.startsWith("2f")) {
                inbox.add(Hex.decode("2f020041")); // extended history unsupported
            } else if (h.startsWith("1009")) {
                requests++;
                long start = Protocol.Le.u32(data, 2);
                List<long[]> match = from(start);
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

        /** One event in its own extended envelope: control, tag 0x43, length, the time as an absolute ms varint, the body. */
        static byte[] envelope(long ds, long body) {
            java.io.ByteArrayOutputStream vb = new java.io.ByteArrayOutputStream();
            long v = ds * 100;
            do {
                int x = (int) (v & 0x7f);
                v >>>= 7;
                vb.write(v != 0 ? x | 0x80 : x);
            } while (v != 0);
            byte[] b = new byte[4];
            Protocol.Le.putU32(b, 0, body);
            int bundle = 3 + vb.size() + 4;
            byte[] f = new byte[5 + bundle];
            f[0] = 0x2f;
            f[1] = (byte) (3 + bundle);
            f[2] = 0x43;
            f[3] = (byte) bundle;
            f[4] = 0;
            f[5] = 0x00;
            f[6] = 0x43;
            f[7] = (byte) (vb.size() + 4);
            System.arraycopy(vb.toByteArray(), 0, f, 8, vb.size());
            System.arraycopy(b, 0, f, 8 + vb.size(), 4);
            return f;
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
        return drain(r, st, from, null);
    }

    static RingClient.DrainResult drain(GroupRing r, Store st, long from, final List<String> log) throws Exception {
        RingClient c = new RingClient(r).quiet(5);
        if (log != null) {
            c.setLog(new RingClient.Log() {
                public void log(String msg) {
                    log.add(msg);
                }
            });
        }
        return c.drain(from, st);
    }

    /** The newest time among a store's rows. */
    static long newestDs(Store st) {
        long m = -1;
        for (String k : st.rows) m = Math.max(m, Long.parseLong(k.split(":")[1]));
        return m;
    }

    /** The log lines of the full batch count (issue #577). */
    static List<String> fullLines(List<String> log) {
        List<String> out = new ArrayList<String>();
        for (String l : log) if (l.contains("full batch")) out.add(l);
        return out;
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
        List<String> log = new ArrayList<String>();
        RingClient.DrainResult res = drain(r, st, 0, log);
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

        // the log (review of a07c01b): one line with counts only, so the phone's log shows whether the ring cuts groups
        List<String> lines = fullLines(log);
        check("#577 log: one line for the download", lines.size() == 1, lines);
        check("#577 log: counts only, with cut groups found", lines.size() == 1
                && lines.get(0).matches("history: [0-9]+ full batches, [1-9][0-9]* more events? at their last time"), lines);
        check("#577 log: no time and no value in it", lines.size() == 1 && !lines.get(0).contains(String.valueOf(newest)), lines);
        eq("#577 log text", RingClient.fullBatchText(3, 2), "history: 3 full batches, 2 more events at their last time");
        eq("#577 log text, one of each", RingClient.fullBatchText(1, 1), "history: 1 full batch, 1 more event at their last time");
        // exactly counted: 254 events at their own time, then a group of 3 at one time cut after the first
        GroupRing cut = new GroupRing(255);
        for (int i = 0; i < 254; i++) cut.add(10 + i, i);
        for (int i = 0; i < 3; i++) cut.add(1000, 500 + i);
        List<String> cutLog = new ArrayList<String>();
        Store sc = new Store();
        drain(cut, sc, 0, cutLog);
        eq("#577 log: one full batch, the 2 cut events counted", fullLines(cutLog), java.util.Arrays.asList("history: 1 full batch, 2 more events at their last time"));
        check("#577 ... and all 257 arrive", sc.rows.equals(all(cut)), sc.rows.size());
        // a download without a full batch logs no such line
        List<String> noLog = new ArrayList<String>();
        drain(r, new Store(), res.nextCursor, noLog);
        check("#577 log: nothing when no batch was full", fullLines(noLog).isEmpty(), noLog);

        // the extended request (Ring 4 and 5) asks for 4096 at once: a group cut there is fetched whole too
        GroupRing ext = new GroupRing(4096, true);
        long eb = 0;
        for (int t = 0; t < 5000; t++) {
            int n = t % 7 == 0 ? 3 : 1;
            for (int i = 0; i < n; i++) ext.add(2000 + t * 300L, eb++);
        }
        Store sx = new Store();
        List<String> extLog = new ArrayList<String>();
        RingClient.DrainResult rx = drain(ext, sx, 0, extLog);
        check("#577 extended: every event arrives once", sx.rows.equals(all(ext)) && sx.offered == ext.stored.size(), sx.rows.size() + " of " + ext.stored.size());
        check("#577 extended: ends one past the newest time", rx.nextCursor == 2000 + 4999 * 300L + 1, rx.nextCursor);
        check("#577 extended: at least one full batch of 4096 counted", fullLines(extLog).size() == 1 && ext.requests >= 2, extLog);

        // the phone anchor's time (review of a07c01b): the newest event's own time, also when the cursor was held
        HistoryBatch heldLast = HistoryBatch.validate(batch(new long[][] {{10, 1}, {20, 2}, {30, 3}}, 0), 0, true, null);
        eq("#577 anchor after a held last batch: its newest time, not one before", HistoryBatch.anchorDs(heldLast.events, heldLast.nextCursor), 30L);
        eq("#577 anchor after a normal batch: next minus one, as before", HistoryBatch.anchorDs(notHeld().events, 31), 30L);
        eq("#577 anchor of a batch without events: next minus one", HistoryBatch.anchorDs(new ArrayList<RingEvent>(), 31), 30L);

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
        check("#577 the saved cursor of the stopped download is the held one (its newest time, not one past it)",
                first.cursor == newestDs(first), first.cursor + " newest " + newestDs(first));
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

    static void eq(String name, Object got, Object want) {
        check(name, got == null ? want == null : got.equals(want), "got " + got + ", want " + want);
    }

    static HistoryBatch notHeld() throws Exception {
        return HistoryBatch.validate(batch(new long[][] {{10, 1}, {20, 2}, {30, 3}}, 0), 0, false, null);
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
