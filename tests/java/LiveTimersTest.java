import app.openring.core.LiveTimers;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The timers of a Live session, {@code core/LiveTimers} (issue #233): every timer pinned by its numbers (re arm every 30 s,
 * the data ask after 10 s and the on demand measurement after 20 s without a beat, blood oxygen every 10 s, the refresh every
 * 4 s, the latest value after 12 s quiet and 15 s since the last ask, the "No pulse" hint after 45 s, the stop after 30
 * minutes); a copy of the inline code {@code ble/RingManager.startLive} had before runs beside it on 2000 made up sessions
 * with passes of 0.5 to 3 s and gives the same answer for every timer but the hint; the hint comes exactly once, at the
 * first pass after 45 s, where the old window missed it or posted it twice. Run with tests/run_tests.sh.
 */
public class LiveTimersTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    static void eq(String name, Object got, Object want) {
        boolean ok = got == null ? want == null : got.equals(want);
        if (!ok) System.out.println("  got <" + got + "> want <" + want + ">");
        check(name, ok);
    }

    public static void main(String[] args) {
        pinned();
        quiet();
        edges();
        once();
        hintFixed();
        sameAsBefore();
        System.out.println("live timers: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    /** The loop as {@code startLive} has it before this change (dev at 9d7b777), the timing part only. */
    static final class Old {
        final long started;
        long lastBeat = 0, lastLatest, lastSpo2Poll, lastRefresh, lastArm;
        boolean subscribed, realtimeOn;
        long nowMs, quietFor;

        Old(long started) {
            this.started = started;
            lastLatest = started;
            lastSpo2Poll = started;
            lastRefresh = started;
            lastArm = started;
        }

        boolean running(long now) {
            return now - started < 30 * 60 * 1000;
        }

        void pass(long now) {
            nowMs = now;
        }

        boolean arm() {
            if (nowMs - lastArm > 30000) {
                lastArm = nowMs;
                return true;
            }
            return false;
        }

        // read after the re arm, before anything else of the pass, as before
        void quiet() {
            quietFor = nowMs - Math.max(started, lastBeat);
        }

        boolean subscribe(int beats) {
            if (beats == 0 && !subscribed && nowMs - started > 10000) {
                subscribed = true;
                return true;
            }
            return false;
        }

        boolean realtime(int beats) {
            if (beats == 0 && !realtimeOn && nowMs - started > 20000) {
                realtimeOn = true;
                return true;
            }
            return false;
        }

        boolean spo2() {
            if (nowMs - lastSpo2Poll > 10000) {
                lastSpo2Poll = nowMs;
                return true;
            }
            return false;
        }

        boolean refresh() {
            if (nowMs - lastRefresh > 4000) {
                lastRefresh = nowMs;
                return true;
            }
            return false;
        }

        void beat() {
            lastBeat = nowMs;
        }

        boolean latest() {
            if (quietFor > 12000 && nowMs - lastLatest > 15000) {
                lastLatest = nowMs;
                return true;
            }
            return false;
        }

        boolean hint(int beats, int frames) {
            return beats == 0 && frames == 0 && nowMs - started > 45000 && nowMs - started < 46100;
        }
    }

    /** One step that was due, with the session time of its pass. */
    static final class Due {
        final String what;
        final long at;

        Due(String what, long at) {
            this.what = what;
            this.at = at;
        }

        @Override
        public String toString() {
            return what + "@" + at;
        }
    }

    /**
     * A made up session through the loop of {@code startLive}, in its order: frames from the poll, re arm, data ask, on
     * demand, blood oxygen, refresh (readings from {@code readingsFrom}), latest, live indications (from {@code
     * indicationsFrom}), the hint. {@code passMs} gives each pass's length. Returns the steps that were due.
     */
    static List<Due> run(long started, long[] passMs, boolean spo2, long readingsFrom, long indicationsFrom, long framesFrom,
                         boolean old) {
        LiveTimers t = new LiveTimers(started);
        Old o = new Old(started);
        List<Due> out = new ArrayList<Due>();
        int beats = 0, frames = 0;
        long now = started;
        for (int i = 0; ; i++) {
            if (old ? !o.running(now) : !t.running(now)) break;
            long at = now - started;
            if (old) o.pass(now);
            else t.pass(now);
            if (at >= framesFrom) frames++;
            if (old ? o.arm() : t.arm()) out.add(new Due("arm", at));
            if (old) o.quiet();
            if (old ? o.subscribe(beats) : t.subscribe(beats)) out.add(new Due("subscribe", at));
            if (old ? o.realtime(beats) : t.realtime(beats)) out.add(new Due("realtime", at));
            if (spo2 && (old ? o.spo2() : t.spo2())) out.add(new Due("spo2", at));
            if (old ? o.refresh() : t.refresh()) {
                out.add(new Due("refresh", at));
                if (at >= readingsFrom) {
                    beats += 3;
                    if (old) o.beat();
                    else t.beat();
                }
            }
            if (old ? o.latest() : t.latest()) out.add(new Due("latest", at));
            if (at >= indicationsFrom) {
                beats++;
                if (old) o.beat();
                else t.beat();
            }
            if (old ? o.hint(beats, frames) : t.hint(beats, frames)) out.add(new Due("hint", at));
            now += passMs[i % passMs.length];
        }
        out.add(new Due("stop", now - started));
        return out;
    }

    static final long NEVER = Long.MAX_VALUE;

    static List<Long> times(List<Due> d, String what) {
        List<Long> r = new ArrayList<Long>();
        for (Due x : d) if (x.what.equals(what)) r.add(x.at);
        return r;
    }

    static List<Long> first(List<Long> l, int n) {
        return new ArrayList<Long>(l.subList(0, Math.min(n, l.size())));
    }

    static List<Long> list(long... v) {
        List<Long> r = new ArrayList<Long>();
        for (long x : v) r.add(x);
        return r;
    }

    /** Each timer by its numbers, on passes of exactly 1 s and of 0.5 s, a ring that never sends anything. */
    static void pinned() {
        long s = 1_700_000_000_000L;
        List<Due> d = run(s, new long[] {1000}, true, NEVER, NEVER, NEVER, false);
        eq("refresh, first three, 1 s passes", first(times(d, "refresh"), 3), list(5000, 10000, 15000));
        eq("arm, first three", first(times(d, "arm"), 3), list(31000, 62000, 93000));
        eq("blood oxygen, first three", first(times(d, "spo2"), 3), list(11000, 22000, 33000));
        eq("data ask once after 10 s", times(d, "subscribe"), list(11000));
        eq("on demand once after 20 s", times(d, "realtime"), list(21000));
        eq("latest, first three", first(times(d, "latest"), 3), list(16000, 32000, 48000));
        eq("hint once after 45 s", times(d, "hint"), list(46000));
        eq("stop at 30 minutes", times(d, "stop"), list(30 * 60 * 1000L));
        List<Due> half = run(s, new long[] {500}, false, NEVER, NEVER, NEVER, false);
        eq("refresh, 0.5 s passes", first(times(half, "refresh"), 3), list(4500, 9000, 13500));
        eq("no blood oxygen asks with it off", times(half, "spo2").size(), 0);
        eq("hint, 0.5 s passes", times(half, "hint"), list(45500));
        LiveTimers t = new LiveTimers(s);
        check("running just before 30 minutes", t.running(s + LiveTimers.MAX_MS - 1));
        check("stopped at 30 minutes", !t.running(s + LiveTimers.MAX_MS));
        eq("numbers", LiveTimers.ARM_MS + "," + LiveTimers.SUBSCRIBE_AFTER_MS + "," + LiveTimers.REALTIME_AFTER_MS + "," + LiveTimers.SPO2_MS
                + "," + LiveTimers.REFRESH_MS + "," + LiveTimers.QUIET_MS + "," + LiveTimers.LATEST_MS + "," + LiveTimers.HINT_AFTER_MS + ","
                + LiveTimers.MAX_MS, "30000,10000,20000,10000,4000,12000,15000,45000,1800000");
    }

    /** The quiet time is read at the start of a pass: a beat later in that pass does not stop that pass's ask. */
    static void quiet() {
        LiveTimers t = new LiveTimers(0);
        t.pass(16000);
        t.beat();
        check("quiet read at the start of the pass", t.latest());
        t.pass(32000);
        check("quiet for 16 s since the beat at 16 s, 16 s since the ask", t.latest());
        t.pass(40000);
        t.beat();
        t.pass(51000);
        check("11 s quiet: no ask", !t.latest());
        t.pass(52500);
        check("12.5 s quiet, 20.5 s since the ask: ask", t.latest());
        // readings with each refresh: never quiet for 12 s, no latest ask
        List<Due> d = run(0, new long[] {1000}, false, 0, NEVER, NEVER, false);
        eq("readings every 5 s: no latest ask", times(d, "latest").size(), 0);
        eq("readings: no data ask", times(d, "subscribe").size(), 0);
        eq("readings: no on demand", times(d, "realtime").size(), 0);
        eq("readings: no hint", times(d, "hint").size(), 0);
        // readings from 15 s on: the data ask came at 11 s, the on demand measurement never
        List<Due> late = run(0, new long[] {1000}, false, 15000, NEVER, NEVER, false);
        eq("late readings: data ask at 11 s", times(late, "subscribe"), list(11000));
        eq("late readings: no on demand", times(late, "realtime").size(), 0);
    }

    /** Each timer at its edge: due only after its time, never at it (the old code's {@code >}). */
    static void edges() {
        long s = 5000;
        LiveTimers t = new LiveTimers(s);
        t.pass(s + 4000);
        check("refresh not at 4 s", !t.refresh());
        t.pass(s + 4001);
        check("refresh just after 4 s", t.refresh());
        t.pass(s + 10000);
        check("data ask not at 10 s", !t.subscribe(0));
        check("blood oxygen not at 10 s", !t.spo2());
        t.pass(s + 10001);
        check("no data ask after a beat", !t.subscribe(1));
        check("data ask just after 10 s", t.subscribe(0));
        check("data ask only once", !t.subscribe(0));
        check("blood oxygen just after 10 s", t.spo2());
        t.pass(s + 15000);
        check("latest not at 15 s", !t.latest());
        t.pass(s + 15001);
        check("latest just after 15 s", t.latest());
        t.pass(s + 20000);
        check("on demand not at 20 s", !t.realtime(0));
        t.pass(s + 20001);
        check("no on demand after a beat", !t.realtime(2));
        check("on demand just after 20 s", t.realtime(0));
        check("on demand only once", !t.realtime(0));
        t.pass(s + 30000);
        check("arm not at 30 s", !t.arm());
        t.pass(s + 30001);
        check("arm just after 30 s", t.arm());
        t.pass(s + 60001);
        check("arm not 30 s after the last", !t.arm());
        t.pass(s + 60002);
        check("arm just after 30 s after the last", t.arm());
        LiveTimers q = new LiveTimers(0);
        q.pass(10000);
        q.beat();
        q.pass(22000);
        check("latest not at 12 s quiet", !q.latest());
        q.pass(22001);
        check("latest just after 12 s quiet", q.latest());
    }

    /** Steps that come once, and the hint, on 2000 made up sessions with passes of 0.5 to 3 s. */
    static void once() {
        Random r = new Random(233);
        int sessions = 2000, hintOk = 0, quietRings = 0, oldMissed = 0, oldTwice = 0, gapsOk = 0, gaps = 0;
        for (int k = 0; k < sessions; k++) {
            long[] p = passes(r);
            boolean off = r.nextInt(3) > 0; // most of them a ring that sends nothing
            long readings = off ? NEVER : 1000 * r.nextInt(80);
            long frames = off || r.nextBoolean() ? NEVER : 1000 * r.nextInt(80);
            List<Due> d = run(0, p, true, readings, NEVER, frames, false);
            List<Long> hint = times(d, "hint");
            // the first pass after 45 s: the hint is due there and only there, when nothing came before it
            long firstAfter = -1, before = 0;
            long now = 0;
            for (int i = 0; ; i++) {
                if (now > LiveTimers.HINT_AFTER_MS) {
                    firstAfter = now;
                    break;
                }
                before = now;
                now += p[i % p.length];
            }
            // the refresh that gives readings comes at a pass at or after `readings`; nothing came if none of them was before
            List<Long> refreshes = times(d, "refresh");
            boolean gotBefore = false;
            for (long t : refreshes) if (t >= readings && t <= firstAfter) gotBefore = true;
            boolean noneBefore = !gotBefore && frames > firstAfter;
            if (noneBefore) {
                quietRings++;
                if (hint.size() == 1 && hint.get(0) == firstAfter && firstAfter - before <= 3000) hintOk++;
                List<Due> o = run(0, p, true, readings, NEVER, frames, true);
                int n = times(o, "hint").size();
                if (n == 0) oldMissed++;
                if (n > 1) oldTwice++;
            } else {
                if (hint.isEmpty()) hintOk++;
            }
            check("hint at most once", hint.size() <= 1);
            for (String w : new String[] {"subscribe", "realtime"}) check(w + " at most once", times(d, w).size() <= 1);
            // repeating steps: each comes at the first pass after it is due, never earlier
            long[][] every = {{LiveTimers.REFRESH_MS}, {LiveTimers.ARM_MS}, {LiveTimers.SPO2_MS}};
            String[] names = {"refresh", "arm", "spo2"};
            for (int w = 0; w < names.length; w++) {
                long last = 0;
                for (long t : times(d, names[w])) {
                    gaps++;
                    if (t - last > every[w][0] && t - last <= every[w][0] + 3000) gapsOk++;
                    last = t;
                }
            }
        }
        eq("hint right in every session", hintOk, sessions);
        check("some sessions without a pulse (" + quietRings + ")", quietRings > 500);
        eq("refresh, arm and blood oxygen on time", gapsOk, gaps);
        // the bug of #233, reproduced: the old window missed the hint in a share of the sessions without a pulse
        check("old window missed the hint in some sessions (" + oldMissed + " of " + quietRings + ")", oldMissed > 0);
        System.out.println("  old window: missed " + oldMissed + ", twice " + oldTwice + " of " + quietRings + " sessions without a pulse");
    }

    /** Fixed pass lengths: where the old window missed or doubled the hint, the new one is there once. */
    static void hintFixed() {
        // 1.5 s passes: 45.0 s is not after 45 s, the next pass is at 46.5 s, after the old window
        eq("old, 1.5 s passes: missed", times(run(0, new long[] {1500}, false, NEVER, NEVER, NEVER, true), "hint").size(), 0);
        eq("new, 1.5 s passes: at 46.5 s", times(run(0, new long[] {1500}, false, NEVER, NEVER, NEVER, false), "hint"), list(46500));
        // a long pass with a refresh and the latest value: 44 s to 47 s
        long[] p = {2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 2000, 3000, 1000};
        eq("old, a 3 s pass over the window: missed", times(run(0, p, false, NEVER, NEVER, NEVER, true), "hint").size(), 0);
        eq("new, a 3 s pass over the window: at 47 s", times(run(0, p, false, NEVER, NEVER, NEVER, false), "hint"), list(47000));
        // 0.5 s passes: the old window posted it twice (45.5 and 46.0 s)
        eq("old, 0.5 s passes: twice", times(run(0, new long[] {500}, false, NEVER, NEVER, NEVER, true), "hint"), list(45500, 46000));
        eq("new, 0.5 s passes: once", times(run(0, new long[] {500}, false, NEVER, NEVER, NEVER, false), "hint"), list(45500));
        // a frame or a beat before 45 s: no hint, as before
        eq("a frame: no hint", times(run(0, new long[] {1000}, false, NEVER, NEVER, 3000, false), "hint").size(), 0);
        eq("a live beat: no hint", times(run(0, new long[] {1000}, false, NEVER, 30000, NEVER, false), "hint").size(), 0);
        eq("a frame after 45 s, too late for the first pass after 45 s: hint", times(run(0, new long[] {1000}, false, NEVER, NEVER, 47000, false), "hint"), list(46000));
        // the hint is decided at the first pass after 45 s: a beat in that pass's indications (after the refresh) counts
        eq("a beat at 46 s itself: no hint", times(run(0, new long[] {1000}, false, NEVER, 46000, NEVER, false), "hint").size(), 0);
        LiveTimers t = new LiveTimers(0);
        t.pass(45000);
        check("at 45.0 s not yet", !t.hint(0, 0));
        t.pass(45001);
        check("just after 45 s", t.hint(0, 0));
        t.pass(45600);
        check("never twice", !t.hint(0, 0));
        LiveTimers u = new LiveTimers(0);
        u.pass(46000);
        check("a beat at the first pass after 45 s", !u.hint(1, 0));
        u.pass(50000);
        check("and not later either", !u.hint(0, 0));
    }

    /** Every timer but the hint gives the same steps at the same passes as the old inline code. */
    static void sameAsBefore() {
        Random r = new Random(1185);
        int same = 0, n = 1000;
        for (int k = 0; k < n; k++) {
            long[] p = passes(r);
            boolean spo2 = r.nextBoolean();
            long readings = r.nextInt(4) == 0 ? NEVER : 1000 * r.nextInt(120);
            long ind = r.nextInt(3) == 0 ? 1000 * r.nextInt(120) : NEVER;
            long frames = r.nextBoolean() ? NEVER : 1000 * r.nextInt(120);
            long start = 1_700_000_000_000L + r.nextInt(1_000_000);
            String a = withoutHint(run(start, p, spo2, readings, ind, frames, false));
            String b = withoutHint(run(start, p, spo2, readings, ind, frames, true));
            if (a.equals(b)) same++;
            else if (n - same <= 1) System.out.println("  differs:\n  new " + a + "\n  old " + b);
        }
        eq("same steps as the old code in every session", same, n);
    }

    static String withoutHint(List<Due> d) {
        StringBuilder sb = new StringBuilder();
        for (Due x : d) if (!x.what.equals("hint")) sb.append(x).append(' ');
        return sb.toString();
    }

    /** Pass lengths between 0.5 and 3 s, as a loop with a 0.5 s poll and a refresh or a request now and then gives. */
    static long[] passes(Random r) {
        long[] p = new long[97];
        for (int i = 0; i < p.length; i++) p[i] = 500 + r.nextInt(2501);
        return p;
    }
}
