package app.openring.core;

import java.util.Set;
import java.util.TreeSet;

/**
 * A stored time after now, from a phone clock that was ahead for a while (issue #607). Reads that go on from the newest
 * stored record leave the records from that time aside for good, so they neither stop the reads until their date comes
 * nor, once it has come, make the reads skip the real data from before it (review of b838568). The records themselves stay
 * stored at their (wrong) dates.
 */
public final class ClockAhead {
    private ClockAhead() {}

    /**
     * How far after now a watch record may lie before it counts as from a clock that was ahead (seconds): the watch's own
     * clock may run a little ahead of the phone's.
     */
    public static final long SLACK_S = 3600;

    /** Whether {@code newest} (unix seconds) lies further after {@code now} than {@link #SLACK_S}. */
    public static boolean beyond(double newest, double now) {
        return newest > now + SLACK_S;
    }

    /** The latest watch record time a read may go on from: {@code now} plus {@link #SLACK_S}. */
    public static double limit(double now) {
        return now + SLACK_S;
    }

    /**
     * Where the screen read starts (milliseconds): at the start of the newest session it goes on from ({@code last}, unix
     * seconds, -1 for none), else {@code back}; never after {@code now}, since a session cannot start after the read's now.
     */
    public static long screenFrom(double last, long now, long back) {
        if (!(last > 0)) return back;
        return Math.min(now, (long) Math.floor(last * 1000));
    }

    /**
     * What a watch request left aside: the sessions whose whole answer had a record beyond the limit when it was looked at,
     * the newest record of the other sessions and the newest session looked at (so the next look only reads newer ones).
     * Stored as one text ({@link #toString()}), read back with {@link #parse(String)}.
     */
    public static final class Aside {
        /** Newest record time of the whole answers of the sessions not set aside (unix seconds, 0 for none). */
        public long newest;
        /** Newest session looked at; {@code Long.MIN_VALUE} before the first look. */
        public long scanned = Long.MIN_VALUE;
        /** The sessions set aside, for good. */
        public final TreeSet<Long> sessions = new TreeSet<Long>();

        /** The stored text read back; null or a damaged text gives an empty one (everything is then looked at again). */
        public static Aside parse(String v) {
            Aside a = new Aside();
            if (v == null) return a;
            String[] p = v.split(";", -1);
            if (p.length != 3) return a;
            try {
                long n = Long.parseLong(p[0]), s = Long.parseLong(p[1]);
                TreeSet<Long> set = new TreeSet<Long>();
                for (String x : p[2].split(",")) if (x.length() > 0) set.add(Long.parseLong(x));
                a.newest = n;
                a.scanned = s;
                a.sessions.addAll(set);
            } catch (NumberFormatException e) {
                return new Aside();
            }
            return a;
        }

        /** Starts over: every session is looked at again, the ones set aside stay aside. */
        public void rescan() {
            newest = 0;
            scanned = Long.MIN_VALUE;
        }

        @Override
        public String toString() {
            StringBuilder b = new StringBuilder().append(newest).append(';').append(scanned).append(';');
            boolean first = true;
            for (long s : sessions) {
                if (!first) b.append(',');
                b.append(s);
                first = false;
            }
            return b.toString();
        }
    }

    /** The screen session starts set aside, read back from {@link #starts(Set)}; null or damaged parts are skipped. */
    public static TreeSet<Double> starts(String v) {
        TreeSet<Double> out = new TreeSet<Double>();
        if (v == null) return out;
        for (String x : v.split(",")) {
            if (x.length() == 0) continue;
            try {
                double d = Double.parseDouble(x);
                if (!Double.isNaN(d) && !Double.isInfinite(d)) out.add(d);
            } catch (NumberFormatException e) {
                // a damaged part is skipped (the kv text is only ever written by starts(Set))
            }
        }
        return out;
    }

    /** The screen session starts set aside as one text (exact: each double written so it reads back the same). */
    public static String starts(Set<Double> s) {
        StringBuilder b = new StringBuilder();
        for (double d : s) {
            if (b.length() > 0) b.append(',');
            b.append(Double.toString(d));
        }
        return b.toString();
    }
}
