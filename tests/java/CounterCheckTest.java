import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import app.openring.core.CounterCheck;
import app.openring.core.Hex;
import app.openring.core.Protocol;
import app.openring.core.RingClient;
import app.openring.core.RingEvent;
import app.openring.core.SyncError;

/**
 * "Look first" for the ring's counter (issues #66, #106 and #134, option 3): the arithmetic and texts of
 * {@code core/CounterCheck} (the reply against the cursor, counter against clock since the sync before, the stored note),
 * the plain sentence for a download whose every event was held back ({@code core/SyncError}, #106), and that the download
 * stores the same events and the same cursor as before: a made up legacy GetEvent ring (as Ring 4 fw 2.6.7) gives the
 * fingerprints {@code RingClient.drain} gave on dev 7cdb15d before this change. Run by tests/run_tests.sh.
 */
public class CounterCheckTest {
    static int pass, fail;

    static void check(String name, boolean ok) {
        if (ok) pass++;
        else {
            fail++;
            System.out.println("FAIL  " + name);
        }
    }

    static void eq(String name, Object a, Object b) {
        boolean ok = a == null ? b == null : a.equals(b);
        if (!ok) System.out.println("  expected " + b + " got " + a);
        check(name, ok);
    }

    public static void main(String[] args) throws Exception {
        minutes();
        gap();
        moved();
        stored();
        texts();
        syncError();
        drains();
        source();
        System.out.println("CounterCheckTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }

    static final long MIN = CounterCheck.DS_PER_MINUTE, DAY = 1440 * MIN;

    static void minutes() {
        eq("10 counter steps are one second", CounterCheck.DS_PER_SECOND, 10L);
        eq("600 counter steps are one minute", CounterCheck.DS_PER_MINUTE, 600L);
        // the gap text through a cursor of 1, so the newest event's counter is 0
        eq("under a minute", CounterCheck.gap(599, 1), "the reply is less than 1 minute past the newest event's counter");
        eq("one minute, singular", CounterCheck.gap(600, 1), "the reply is 1 minute past the newest event's counter");
        eq("whole minutes, cut down", CounterCheck.gap(2 * MIN + 599, 1), "the reply is 2 minutes past the newest event's counter");
        eq("a day and more gets days too", CounterCheck.gap(1442 * MIN, 1), "the reply is 1,442 minutes (1.0 days) past the newest event's counter");
    }

    static void gap() {
        eq("no reply", CounterCheck.gap(-1, 5000), "the ring gave no time reply, nothing to compare");
        eq("cursor 0", CounterCheck.gap(123456, 0), "no event of this boot epoch stored yet (cursor 0), nothing to compare");
        eq("negative cursor counts as none", CounterCheck.gap(123456, -3), "no event of this boot epoch stored yet (cursor 0), nothing to compare");
        eq("reply on the newest event", CounterCheck.gap(5000, 5001), "the reply equals the newest event's counter");
        // the cursor is the newest event's counter plus one: reply 3 minutes after the newest event
        long newest = 40 * DAY;
        eq("reply a little past the cursor", CounterCheck.gap(newest + 3 * MIN, newest + 1), "the reply is 3 minutes past the newest event's counter");
        // #134: a restarted ring answers far below the old cursor
        eq("reply below the cursor", CounterCheck.gap(2 * DAY, newest + 1), "the reply is 54,720 minutes (38.0 days) below the newest event's counter");
        // #106: the reply of a ring that ran 200 days, the cursor still 0 after the failed first download
        eq("200 days of counter at cursor 0", CounterCheck.gap(200 * DAY, 0), "no event of this boot epoch stored yet (cursor 0), nothing to compare");
        // #66: one wrong event 30 days ahead moved the cursor; the reply is 30 days below it
        eq("cursor moved ahead by a wrong event", CounterCheck.gap(newest, newest + 30 * DAY + 1),
                "the reply is 43,200 minutes (30.0 days) below the newest event's counter");
        // the largest reply (u32) and the largest cursor stay exact in long
        eq("largest u32 reply", CounterCheck.gap(0xffffffffL, 1), "the reply is 7,158,278 minutes (4971.0 days) past the newest event's counter");
        eq("huge cursor", CounterCheck.gap(0, Long.MAX_VALUE / 2), "the reply is " + String.format(java.util.Locale.US, "%,d", (Long.MAX_VALUE / 2 - 1) / 10 / 60)
                + " minutes (" + String.format(java.util.Locale.US, "%.1f", (Long.MAX_VALUE / 2 - 1) / 10 / 60 / 1440.0) + " days) below the newest event's counter");
    }

    static CounterCheck.Sync pair(long prevReply, long prevAt, long reply, long at, long prevEpoch, long epoch) {
        CounterCheck.Sync before = CounterCheck.next(null, prevReply, prevAt, prevEpoch, 100, 0);
        return CounterCheck.next(before, reply, at, epoch, 200, 0);
    }

    static void moved() {
        long t0 = 1_780_000_000L;
        eq("no sync before", CounterCheck.moved(CounterCheck.next(null, 5000, t0, 1, 4000, 0)), "no earlier sync noted yet, the next sync compares");
        eq("nothing noted", CounterCheck.moved(null), "no earlier sync noted yet, the next sync compares");
        // the same counter: 8 hours on both
        eq("counter and clock agree", CounterCheck.moved(pair(10 * DAY, t0, 10 * DAY + 480 * MIN, t0 + 480 * 60, 1, 1)),
                "counter moved 480 minutes, clock moved 480 minutes since the last sync (within a minute of each other)");
        // a slow or fast counter, 3 minutes apart
        eq("3 minutes apart", CounterCheck.moved(pair(10 * DAY, t0, 10 * DAY + 483 * MIN, t0 + 480 * 60, 1, 1)),
                "counter moved 483 minutes, clock moved 480 minutes since the last sync (3 minutes apart)");
        // #134: the ring restarted (charged flat) between the syncs
        eq("counter went back", CounterCheck.moved(pair(10 * DAY, t0, 60 * MIN, t0 + 3 * 1440 * 60, 1, 1)),
                "counter went back 14,340 minutes (10.0 days), clock moved 4,320 minutes (3.0 days) since the last sync (18,660 minutes (13.0 days) apart)");
        // the phone's clock set back
        eq("clock went back", CounterCheck.moved(pair(10 * DAY, t0, 10 * DAY + 5 * MIN, t0 - 120 * 60, 1, 1)),
                "counter moved 5 minutes, clock went back 120 minutes since the last sync (125 minutes apart)");
        // the app rebased between the two syncs (a reboot noticed, a factory reset)
        eq("new epoch named", CounterCheck.moved(pair(10 * DAY, t0, 10 * DAY + 60 * MIN, t0 + 3600, 2, 3)),
                "counter moved 60 minutes, clock moved 60 minutes since the last sync (within a minute of each other), the app started a new boot epoch since then");
        eq("no reply now", CounterCheck.moved(pair(10 * DAY, t0, -1, t0 + 3600, 1, 1)), "no time reply this time, nothing to compare");
        eq("no reply before", CounterCheck.moved(pair(-1, t0, 10 * DAY, t0 + 3600, 1, 1)), "no time reply at the sync before, nothing to compare");
        eq("same moment", CounterCheck.moved(pair(10 * DAY, t0, 10 * DAY, t0, 1, 1)),
                "counter moved less than 1 minute, clock moved less than 1 minute since the last sync (within a minute of each other)");
        // the whole u32 range of the reply, and back
        eq("largest jump up", CounterCheck.moved(pair(0, t0, 0xffffffffL, t0, 1, 1)).startsWith("counter moved 7,158,278 minutes (4971.0 days), clock moved less than 1 minute"), true);
        eq("largest jump down", CounterCheck.moved(pair(0xffffffffL, t0, 0, t0, 1, 1)).startsWith("counter went back 7,158,278 minutes (4971.0 days)"), true);
    }

    static void stored() {
        long t0 = 1_780_000_000L;
        CounterCheck.Sync first = CounterCheck.next(null, 864_000, t0, 1, 863_000, 0);
        eq("first note", first.encode(), "v2 864000 1780000000 1 863000 0 0 -1 0 0 -1");
        CounterCheck.Sync back = CounterCheck.parse(first.encode());
        eq("first note read back", back == null ? null : back.encode(), first.encode());
        CounterCheck.Sync second = CounterCheck.next(back, 1_152_000, t0 + 28_800, 2, 6, 3);
        eq("second note keeps the first's reply, time and epoch", second.encode(), "v2 1152000 1780028800 2 6 3 1 864000 1780000000 1 -1");
        CounterCheck.Sync again = CounterCheck.parse(second.encode());
        eq("second note read back", again == null ? null : again.encode(), second.encode());
        eq("the third compares with the second only", CounterCheck.next(again, 7, t0 + 30_000, 2, 6, 0).encode(), "v2 7 1780030000 2 6 0 1 1152000 1780028800 2 -1");
        eq("no reply kept as -1", CounterCheck.next(null, -1, t0, 1, 0, 0).encode(), "v2 -1 1780000000 1 0 0 0 -1 0 0 -1");
        eq("lowest held back kept", CounterCheck.next(null, 5, t0, 1, 0, 3, 1_728_000_000L).encode(), "v2 5 1780000000 1 0 3 0 -1 0 0 1728000000");
        CounterCheck.Sync huge = CounterCheck.next(null, 0xffffffffL, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE);
        eq("huge values read back", CounterCheck.parse(huge.encode()).encode(), huge.encode());
        // anything else reads as nothing noted, never as wrong numbers
        eq("nothing", CounterCheck.parse(null), null);
        eq("empty", CounterCheck.parse(""), null);
        // a note of the first form (v1, before the lowest held back counter) still reads, with none held back noted
        CounterCheck.Sync old = CounterCheck.parse("v1 864000 1780000000 1 863000 0 0 -1 0 0");
        eq("v1 note reads", old == null ? null : old.encode(), "v2 864000 1780000000 1 863000 0 0 -1 0 0 -1");
        eq("another format", CounterCheck.parse("v3 864000 1780000000 1 863000 0 0 -1 0 0 -1"), null);
        eq("v2 with v1's length", CounterCheck.parse("v2 864000 1780000000 1 863000 0 0 -1 0 0"), null);
        eq("v1 with v2's length", CounterCheck.parse("v1 864000 1780000000 1 863000 0 0 -1 0 0 -1"), null);
        eq("too few numbers", CounterCheck.parse("v1 864000 1780000000 1 863000 0 0 -1 0"), null);
        eq("too many numbers", CounterCheck.parse("v1 864000 1780000000 1 863000 0 0 -1 0 0 9"), null);
        eq("not a number", CounterCheck.parse("v1 864000 x 1 863000 0 0 -1 0 0"), null);
        eq("a flag other than 0 or 1", CounterCheck.parse("v1 864000 1780000000 1 863000 0 2 -1 0 0"), null);
        eq("too large", CounterCheck.parse("v1 99999999999999999999 1780000000 1 863000 0 0 -1 0 0"), null);
        perSync();
        check("spaces around are fine", CounterCheck.parse("  " + first.encode() + " ") != null);
    }

    /**
     * Review of #540: a sync whose first attempt failed (the #106 stop) and whose second attempt runs seconds later compares
     * both with the sync before, never the second with the first.
     */
    static void perSync() {
        long t0 = 1_780_000_000L;
        String stored = CounterCheck.next(null, 10 * DAY, t0, 1, 10 * DAY - MIN, 0).encode();
        CounterCheck.PerSync sync = new CounterCheck.PerSync(stored);
        CounterCheck.Sync first = sync.note(10 * DAY + 480 * MIN, t0 + 480 * 60, 1, 10 * DAY - MIN, 3, 200 * DAY);
        stored = first.encode(); // what the first attempt writes
        CounterCheck.Sync second = sync.note(10 * DAY + 480 * MIN + 50, t0 + 480 * 60 + 5, 1, 10 * DAY - MIN, 3, 200 * DAY);
        eq("attempt 1 compares with the sync before", CounterCheck.moved(first),
                "counter moved 480 minutes, clock moved 480 minutes since the last sync (within a minute of each other)");
        eq("attempt 2, 5 seconds later, still with the sync before", CounterCheck.moved(second),
                "counter moved 480 minutes, clock moved 480 minutes since the last sync (within a minute of each other)");
        eq("attempt 2 keeps the sync before's reply and time", second.prevReply + " " + second.prevAt, (10 * DAY) + " " + t0);
        // what it was before the fix: the stored note of attempt 1 as the comparison
        eq("reading the stored note again would compare with attempt 1", CounterCheck.moved(CounterCheck.next(CounterCheck.parse(stored),
                10 * DAY + 480 * MIN + 50, t0 + 480 * 60 + 5, 1, 10 * DAY - MIN, 3)),
                "counter moved less than 1 minute, clock moved less than 1 minute since the last sync (within a minute of each other)");
        eq("no note before the sync", CounterCheck.moved(new CounterCheck.PerSync(null).note(5, t0, 1, 0, 0, -1)), "no earlier sync noted yet, the next sync compares");
        eq("a damaged note before the sync", CounterCheck.moved(new CounterCheck.PerSync("v2 x").note(5, t0, 1, 0, 0, -1)), "no earlier sync noted yet, the next sync compares");
    }

    static void texts() {
        long t0 = 1_780_000_000L;
        CounterCheck.Sync before = CounterCheck.next(null, 10 * DAY, t0, 1, 10 * DAY - 2 * MIN, 0);
        CounterCheck.Sync s = CounterCheck.next(before, 10 * DAY + 481 * MIN, t0 + 480 * 60, 1, 10 * DAY + 478 * MIN + 1, 2);
        eq("log line", CounterCheck.logLine(s), "counter check: time reply 8928600, cursor 8926801, epoch 1; the reply is 3 minutes past the newest event's counter; "
                + "2 events held back as impossible; counter moved 481 minutes, clock moved 480 minutes since the last sync (1 minute apart)");
        eq("log line, one held back", CounterCheck.held(1), "1 event held back as impossible");
        eq("log line, none held back", CounterCheck.held(0), "0 events held back as impossible");
        eq("data check lines", CounterCheck.checkLines(s), "\nRing counter at the last sync (counters only)\n"
                + "  Time reply 8928600, cursor 8926801, sync epoch 1: the reply is 3 minutes past the newest event's counter\n"
                + "  2 events held back as impossible in that sync\n"
                + "  Counter moved 481 minutes, clock moved 480 minutes since the last sync (1 minute apart)\n"
                + "  (The ring answers the time sync with a number. If it is the same counter as the events, counted in tenths of a second,"
                + " it is a little past the newest event and moves as fast as the clock.)\n");
        // issue #106: cursor 0, the reply next to the lowest held back event's counter
        eq("held gap: none held back", CounterCheck.heldGap(5000, -1), null);
        eq("held gap: no reply", CounterCheck.heldGap(-1, 200 * DAY), "the lowest held back event's counter is 172800000");
        eq("held gap: reply past it", CounterCheck.heldGap(200 * DAY + 90 * MIN, 200 * DAY), "the lowest held back event's counter is 172800000, the reply is 90 minutes past it");
        eq("held gap: reply below it", CounterCheck.heldGap(2 * DAY, 200 * DAY), "the lowest held back event's counter is 172800000, the reply is 285,120 minutes (198.0 days) below it");
        eq("held gap: equal", CounterCheck.heldGap(7, 7), "the lowest held back event's counter is 7, the reply equals it");
        CounterCheck.Sync f106 = CounterCheck.next(null, 200 * DAY + 90 * MIN, t0, 1, 0, 3, 200 * DAY);
        eq("#106 log line", CounterCheck.logLine(f106), "counter check: time reply 172854000, cursor 0, epoch 1; no event of this boot epoch stored yet (cursor 0), nothing to compare; "
                + "3 events held back as impossible (the lowest held back event's counter is 172800000, the reply is 90 minutes past it); no earlier sync noted yet, the next sync compares");
        eq("#106 data check lines", CounterCheck.checkLines(f106), "\nRing counter at the last sync (counters only)\n"
                + "  Time reply 172854000, cursor 0, sync epoch 1: no event of this boot epoch stored yet (cursor 0), nothing to compare\n"
                + "  3 events held back as impossible in that sync\n"
                + "  The lowest held back event's counter is 172800000, the reply is 90 minutes past it\n"
                + "  No earlier sync noted yet, the next sync compares\n"
                + "  (The ring answers the time sync with a number. If it is the same counter as the events, counted in tenths of a second,"
                + " it is a little past the newest event and moves as fast as the clock.)\n");
        eq("data check before any sync noted", CounterCheck.checkLines(null), "\nRing counter at the last sync (counters only)\n  not noted yet, the next sync notes it\n");
        // plain texts: no dashes as punctuation, no clock times (the data check stays safe to share)
        String[] all = {CounterCheck.logLine(s), CounterCheck.checkLines(s), CounterCheck.checkLines(null), CounterCheck.moved(pair(10 * DAY, t0, 60 * MIN, t0 + 3 * 86400, 1, 2)),
            SyncError.COUNTER_AHEAD_TEXT, SyncError.plain(RingClient.allHeldBack(1000, 0, 3, 0), SyncError.Task.LIVE), CounterCheck.checkLines(f106)};
        for (String t : all) {
            check("no dash as punctuation: " + t, !t.contains(" - ") && !t.contains(" -- ") && !t.contains("\u2013") && !t.contains("\u2014"));
            check("no clock time: " + t, !java.util.regex.Pattern.compile("\\d{1,2}:\\d{2}").matcher(t).find());
        }
    }

    static void syncError() {
        String raw = RingClient.allHeldBack(1000, 0, 3, 0);
        eq("#106 raw text", raw, "ring reports 1000 bytes left but no event of the batch could be kept: 3 events held back as too far ahead (cursor 0)");
        eq("#106 raw text, one event", RingClient.allHeldBack(16, 12, 1, 0), "ring reports 16 bytes left but no event of the batch could be kept: 1 event held back as too far ahead (cursor 12)");
        // review of #540: a batch with older events too names them, so the text is exact
        String mixed = RingClient.allHeldBack(16, 12, 1, 2);
        eq("#106 raw text with older events", mixed, "ring reports 16 bytes left but no event of the batch could be kept: 1 event held back as too far ahead, 2 older than the cursor (cursor 12)");
        eq("#106 kind with older events", SyncError.kind(mixed), SyncError.Kind.COUNTER_AHEAD);
        eq("#106 kind", SyncError.kind(raw), SyncError.Kind.COUNTER_AHEAD);
        eq("#106 plain sentence for a sync", SyncError.plain(raw), "Your ring's newest data could not be stored, because the ring's internal clock is further along "
                + "than this app can handle yet. Syncing again will not help until an app update fixes this. Details are in Settings, Help and diagnostics, Data check and log.");
        eq("#106 notification", SyncError.failureNotice(false, raw), SyncError.COUNTER_AHEAD_TEXT);
        eq("#106 live and the finder", SyncError.plain(raw, SyncError.Task.LIVE), "Your ring's newest data could not be read, because the ring's internal clock is "
                + "further along than this app can handle yet. Details are in Settings, Help and diagnostics, Data check and log.");
        // review of #540: another attempt fails the same way, so the sync ends at once (the old text, a broken link, is retried)
        eq("#106 not tried again within the sync", SyncError.retryable(raw, true), false);
        eq("the old text is still tried again", SyncError.retryable("ring reports 16 bytes left but the batch was empty (cursor 12)", true), true);
        eq("the old text stays a broken link", SyncError.kind("ring reports 16 bytes left but the batch was empty (cursor 12)"), SyncError.Kind.BROKE_OFF);
        eq("Bluetooth off still wins", SyncError.attemptError(raw, false), SyncError.BLUETOOTH_OFF_TEXT);
    }

    /**
     * RingManager needs Android, so its two places are pinned in the source: the sync's download is the same call, with
     * the note after it (also after a failure), and the note writes only {@link CounterCheck#KEY} and never throws.
     */
    static void source() throws IOException {
        String rm = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ble/RingManager.java")), "UTF-8");
        check("source: the sync's download, then the note in finally", rm.contains("        long heldBefore = c.heldBack();\n        try {\n"
                + "            return drainNew(c, false, null);\n        } finally {\n            noteCounters(c, ringNow, now, heldBefore, counters);\n        }\n"));
        check("source: the note before the sync is read once, before the attempts", rm.indexOf("app.openring.core.CounterCheck.PerSync counters = counterNotes();") >= 0
                && rm.indexOf("app.openring.core.CounterCheck.PerSync counters = counterNotes();") < rm.indexOf("for (int attempt = 1; attempt <= plan.maxRounds(); attempt++) {")
                && rm.contains("res.events += syncSession(s, login, prefs, counters);"));
        int a = rm.indexOf("private void noteCounters("), b = a < 0 ? -1 : rm.indexOf("\n    }\n", a);
        String note = a < 0 || b < 0 ? "" : rm.substring(a, b);
        int puts = 0;
        for (int i = note.indexOf("db.put("); i >= 0; i = note.indexOf("db.put(", i + 1)) puts++;
        eq("source: the note writes one kv key", puts, 1);
        check("source: that key is the counter note", note.contains("db.put(app.openring.core.CounterCheck.KEY, s.encode());"));
        check("source: no other write in the note", !note.contains("newEpoch") && !note.contains("insert") && !note.contains("execSQL") && !note.contains("delete"));
        check("source: a failure of the note is logged, not thrown", note.contains("} catch (IOException | RuntimeException e) {"));
    }

    // ------------------------------------------------------------------ a made up legacy GetEvent ring (Ring 4 fw 2.6.7)

    /**
     * Refuses the extended request and serves legacy GetEvent from {@code stored} in storage order: every event with a
     * counter at or above the asked one, {@code per} per batch, then the summary with the bytes still left (10 per event).
     */
    static final class LegacyRing implements RingClient.Link {
        final List<Long> stored = new ArrayList<Long>();
        final int per;
        final Deque<byte[]> inbox = new ArrayDeque<byte[]>();
        final List<String> asked = new ArrayList<String>();

        LegacyRing(int per) {
            this.per = per;
        }

        public void write(byte[] data) {
            String h = Hex.encode(data);
            asked.add(h);
            if (h.equals("280100")) {
                inbox.add(Hex.decode("290100"));
            } else if (h.startsWith("2f")) {
                inbox.add(Hex.decode("2f020041")); // extended history unsupported
            } else if (h.startsWith("1009")) {
                long start = Protocol.Le.u32(data, 2);
                List<Long> match = new ArrayList<Long>();
                for (long ds : stored) if (ds >= start) match.add(ds);
                int n = Math.min(per, match.size());
                for (int i = 0; i < n; i++) {
                    byte[] e = Hex.decode("4308000000000a0b0c0d");
                    Protocol.Le.putU32(e, 2, match.get(i));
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

    /** Keeps what a sync's sink would store and the cursor it saves. */
    static final class Sink implements RingClient.BatchSink {
        final List<Long> events = new ArrayList<Long>();
        final List<String> seen = new ArrayList<String>();
        long cursor;

        Sink(long cursor) {
            this.cursor = cursor;
        }

        public boolean onBatch(List<RingEvent> batch, long next, long left, int total) {
            for (RingEvent e : batch) events.add(e.ds);
            seen.add(batch.size() + "/" + next + "/" + left);
            cursor = next;
            return true;
        }
    }

    /** One drain from {@code from}: what it stored, the cursor, the batches the sink saw, the error if any, and how many were held back. */
    static String drain(LegacyRing ring, long from, long[] held) throws InterruptedException {
        RingClient c = new RingClient(ring).quiet(5);
        Sink s = new Sink(from);
        String err = "none";
        try {
            c.drain(from, s);
        } catch (IOException e) {
            err = e.getClass().getSimpleName() + ": " + e.getMessage();
        } catch (app.openring.core.HistoryBatch.BatchException e) {
            err = "BatchException: " + e.getMessage();
        }
        if (held != null) held[0] = c.heldBack();
        return "events " + s.events + " cursor " + s.cursor + " batches " + s.seen + " error " + err;
    }

    static void drains() throws Exception {
        // The fingerprints below are what RingClient.drain gave on dev 7cdb15d, before this change, for the same made up
        // rings (a copy of this ring and these drains compiled against dev's core); only the text of the #106 stop differs,
        // the old one is named next to it. Same events, same cursor, same batches seen by the sink.
        long[] held = {0};

        // a) a clean ring: 12 events a minute apart, 5 per batch
        LegacyRing a = new LegacyRing(5);
        for (int i = 0; i < 12; i++) a.stored.add(1000 + i * MIN);
        eq("drain a: clean ring as on dev", drain(a, 0, held),
                "events [1000, 1600, 2200, 2800, 3400, 4000, 4600, 5200, 5800, 6400, 7000, 7600] cursor 7601 batches [5/3401/70, 5/6401/20, 2/7601/0, 0/7601/0] error none");
        eq("drain a: nothing held back", held[0], 0L);

        // b) #66: one copy of event 4 that is 30 days ahead (inside the 180 days): kept, and it moves the cursor, as before
        LegacyRing b = new LegacyRing(5);
        for (int i = 0; i < 12; i++) {
            b.stored.add(1000 + i * MIN);
            if (i == 4) b.stored.add(1000 + i * MIN + 30 * DAY);
        }
        eq("drain b: #66 outlier kept and cursor moved, as on dev", drain(b, 0, held),
                "events [1000, 1600, 2200, 2800, 3400, 25923400, 4000, 4600, 5200, 5800] cursor 25923401 batches [5/3401/80, 5/25923401/30, 0/25923401/0] error none");
        eq("drain b: nothing held back (30 days is inside the limit)", held[0], 0L);

        // c) one event 200 days ahead in the middle of a batch: held back, the rest stored, as before
        LegacyRing cr = new LegacyRing(5);
        for (int i = 0; i < 8; i++) {
            cr.stored.add(1000 + i * MIN);
            if (i == 5) cr.stored.add(1000 + i * MIN + 200 * DAY);
        }
        eq("drain c: an event past 180 days dropped, as on dev", drain(cr, 0, held),
                "events [1000, 1600, 2200, 2800, 3400, 4000, 4600, 5200] cursor 5201 batches [5/3401/40, 3/5201/0, 0/5201/0] error none");
        // the ring sends it again with the tail pass after the last batch; it counts once
        eq("drain c: one held back", held[0], 1L);

        // d) #106: the first download (cursor 0) of a ring whose counter is past 180 days, bytes left: the same stop, new words
        LegacyRing d = new LegacyRing(3);
        for (int i = 0; i < 6; i++) d.stored.add(200 * DAY + i * 10 * MIN);
        String got = drain(d, 0, held);
        eq("drain d: #106 nothing stored, same batch seen, as on dev", got.substring(0, got.indexOf(" error ")),
                "events [] cursor 0 batches [0/0/30]");
        eq("drain d: #106 the stop says why", got.substring(got.indexOf(" error ") + 7),
                "RingException: ring reports 30 bytes left but no event of the batch could be kept: 3 events held back as too far ahead (cursor 0)");
        // on dev the same stop read: RingException: ring reports 30 bytes left but the batch was empty (cursor 0)
        eq("drain d: three held back", held[0], 3L);
        RingClient dc = new RingClient(d).quiet(5);
        try {
            dc.drain(0, new Sink(0));
        } catch (IOException ignored) {
            // the #106 stop, as above
        }
        eq("drain d: the lowest held back counter, for the Data check next to the reply", dc.lowestHeldBack(), 200 * DAY);
        eq("drain d: the screen's sentence", SyncError.plain(got.substring(got.indexOf(": ") + 2)), SyncError.COUNTER_AHEAD_TEXT);

        // e) #106 with nothing left after the batch: ends quietly with nothing stored and cursor 0, as before
        LegacyRing e = new LegacyRing(10);
        for (int i = 0; i < 3; i++) e.stored.add(200 * DAY + i * MIN);
        eq("drain e: quiet end, as on dev", drain(e, 0, held), "events [] cursor 0 batches [0/0/0] error none");
        eq("drain e: three held back, now seen in the log and Data check", held[0], 3L);

        // f) a drain from a saved cursor with nothing far ahead: nothing held back
        LegacyRing f = new LegacyRing(3);
        f.stored.add(5000L);
        f.stored.add(5600L);
        f.stored.add(6200L);
        f.stored.add(9000L);
        String fr = drain(f, 9000, held);
        eq("drain f: nothing held back", held[0], 0L);
        eq("drain f: a batch from the cursor, as on dev", fr, "events [9000] cursor 9001 batches [1/9001/0, 0/9001/0] error none");

        // g) the reboot probe does not count toward what a sync held back: the far ahead event appears only before the probe
        LegacyRing g = new LegacyRing(5);
        g.stored.add(1000L);
        RingClient c = new RingClient(g).quiet(5);
        c.drain(0, new Sink(0));
        eq("drain g: nothing held back yet", c.heldBack() + " " + c.lowestHeldBack(), "0 -1");
        g.stored.add(1000L + 200 * DAY);
        check("probe g: marker present", c.cursorMarkerPresent(1001));
        eq("probe g: the probe's held back event is not counted", c.heldBack() + " " + c.lowestHeldBack(), "0 -1");
        // the next drain holds it back and counts it; again on the same client (a rebase drains twice) it counts once
        c.drain(1001, new Sink(1001));
        eq("drain g: the drain counts it", c.heldBack() + " " + c.lowestHeldBack(), "1 " + (1000L + 200 * DAY));
        c.drain(1001, new Sink(1001));
        eq("drain g: the same event again counts once", c.heldBack(), 1L);
        g.stored.add(1000L + 250 * DAY);
        c.drain(1001, new Sink(1001));
        eq("drain g: another one adds, the lowest stays", c.heldBack() + " " + c.lowestHeldBack(), "2 " + (1000L + 200 * DAY));
    }
}
