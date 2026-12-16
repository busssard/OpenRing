package app.openring.core;

import java.util.Locale;

import app.openring.core.analysis.LeftOut;
import app.openring.core.analysis.TS;
import app.openring.core.withings.WatchDays;

/**
 * Ring and watch worn together (issue #505, design round, phase 1a): what each device measured on its own, next to the main
 * device's number. Display only: it reads the sources {@link MainDevice#of} already builds ({@code Day.sources}) and the nights
 * the caller has, and never changes a shown total, score or stored row. No averages: each device keeps its own value.
 *
 * <p>Pairs are made only when both devices really measured the same thing: two nights when they overlap by at least
 * {@link #NIGHT_OVERLAP} of the shorter one (never by date alone, so a clock change night, a night in another zone or a watch
 * night the watch gives to another day still pair or not by their real times), two step totals when each device was worn at
 * least {@link #MIN_WORN_QUARTERS} quarter hours of the day. Every function here works on any two devices or series, so a later
 * comparison (the official app, phase 1b's charts) reuses them.
 */
public final class BothDevices {
    private BothDevices() {}

    /** Two nights pair when they overlap by at least this share of the shorter one (Design review of #505). */
    public static final double NIGHT_OVERLAP = 0.5;
    /** A device's step total is compared only when it was worn at least this many quarter hours of the day (an hour). */
    public static final int MIN_WORN_QUARTERS = 4;
    /** Below this share of the day (so far) the steps line says how long a device was worn: "(watch worn 6 of 24 hours)". */
    public static final double WORN_HINT_SHARE = 0.5;
    /** The value of a series at a time: the nearest point at most this far away (the watch measures about every 30 minutes). */
    public static final double REACH_S = MainDevice.WATCH_REACH_S;

    /** Two values of one measure, each from its own device, and the line that shows them. */
    public static final class Pair {
        /** The devices ({@link MainDevice#RING}, {@link MainDevice#WATCH}, {@link MainDevice#PHONE}), {@code a} named first. */
        public final int a, b;
        /** Each device's own value (minutes asleep, steps). */
        public final double va, vb;
        /** "Ring 7h 12m, watch 7h 31m". */
        public final String line;

        Pair(int a, double va, int b, double vb, String line) {
            this.a = a;
            this.va = va;
            this.b = b;
            this.vb = vb;
            this.line = line;
        }
    }

    /** "Ring", "Watch", "Phone" at the start of the line, lower case after a comma. */
    static String head(int device, boolean first) {
        String s = MainDevice.label(device);
        return first ? s : s.toLowerCase(Locale.ROOT);
    }

    /**
     * Whether two nights (unix seconds) are the same night: they overlap by at least {@link #NIGHT_OVERLAP} of the shorter one.
     * False for an unknown time or a night without length.
     */
    public static boolean sameNight(double aStart, double aEnd, double bStart, double bEnd) {
        if (Double.isNaN(aStart) || Double.isNaN(aEnd) || Double.isNaN(bStart) || Double.isNaN(bEnd)) return false;
        double shorter = Math.min(aEnd - aStart, bEnd - bStart);
        if (!(shorter > 0)) return false;
        double overlap = Math.min(aEnd, bEnd) - Math.max(aStart, bStart);
        return overlap >= NIGHT_OVERLAP * shorter;
    }

    /**
     * The time asleep of two nights, {@code a} named first ("Ring 7h 12m, watch 7h 31m"), or null when either is missing, its
     * time asleep unknown, or the two are not the same night ({@link #sameNight}).
     */
    public static Pair sleep(int a, double aStart, double aEnd, double aAsleepMin, int b, double bStart, double bEnd, double bAsleepMin) {
        if (!ok(aAsleepMin) || !ok(bAsleepMin) || !sameNight(aStart, aEnd, bStart, bEnd)) return null;
        return new Pair(a, aAsleepMin, b, bAsleepMin, head(a, true) + " " + Texts.hm(aAsleepMin) + ", " + head(b, false) + " " + Texts.hm(bAsleepMin));
    }

    /**
     * As above for the ring's night ({@code start}, {@code end}, {@code asleep_min} and {@code stages} of its night JSON) and the
     * watch's night. Null also when one of them has no time asleep to show by the big line's own rule ({@link SleepHero#asleep}:
     * no sleep and no stage data), so the line never says "Ring 0h 0m" for a night that was not measured.
     */
    public static Pair sleep(double ringStart, double ringEnd, double ringAsleepMin, int[] ringStages, WatchDays.Night watch) {
        if (watch == null || SleepHero.asleep(ringAsleepMin, ringStages) == null || SleepHero.asleep(watch.asleepMin(), watch.stages) == null) return null;
        return sleep(MainDevice.RING, ringStart, ringEnd, ringAsleepMin, MainDevice.WATCH, watch.start, watch.end, watch.asleepMin());
    }

    /** The watch's night of the day, shown or not: the shown one, else the one the ring's night was shown instead of. */
    public static WatchDays.Night watchNight(MainDevice.Day d) {
        if (d == null) return null;
        return d.watchNight != null ? d.watchNight : d.otherNight;
    }

    private static boolean ok(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v) && v >= 0;
    }

    /**
     * The quarter hours of the day that count for "worn so far": all of them for a past day, up to {@code now} for today (a
     * started quarter hour counts), none before the day.
     */
    static int upTo(int slots, double from, double now) {
        if (Double.isNaN(now)) return slots;
        int k = (int) Math.ceil((now - from) / MainDevice.SLOT_S - 1e-9);
        return Math.max(0, Math.min(slots, k));
    }

    /** The quarter hours a source was worn in, of its first {@code upto}. */
    public static int wornQuarters(MainDevice.Source s, int upto) {
        if (s == null) return 0;
        int n = 0;
        for (int k = 0; k < Math.min(upto, s.worn.length); k++) if (s.worn[k]) n++;
        return n;
    }

    /** The day's source of one device, null when the day has none. */
    public static MainDevice.Source source(MainDevice.Day d, int kind) {
        if (d == null) return null;
        for (MainDevice.Source s : d.sources) if (s.kind == kind) return s;
        return null;
    }

    /** Both devices were worn at least {@link #MIN_WORN_QUARTERS} quarter hours of the day (the Data check counts these days). */
    public static boolean bothWorn(MainDevice.Day d, int a, int b) {
        MainDevice.Source sa = source(d, a), sb = source(d, b);
        if (sa == null || sb == null) return false;
        int n = sa.worn.length;
        return wornQuarters(sa, n) >= MIN_WORN_QUARTERS && wornQuarters(sb, n) >= MIN_WORN_QUARTERS;
    }

    /**
     * The step totals of two devices on the day that starts at {@code from}, {@code a} named first ("Ring 8,410, watch 9,120"),
     * each its own total as it would show as the main device ({@code Source.steps}), in the app's {@code %,d}. Null unless both
     * have a total and were worn at least {@link #MIN_WORN_QUARTERS} quarter hours. When one of them was worn less than
     * {@link #WORN_HINT_SHARE} of the day so far ({@code now}, NaN for a whole day), the line says so: "(watch worn 6 of 24
     * hours)", "of 9 hours so far" on today.
     */
    public static Pair steps(MainDevice.Day d, int a, int b, double from, double now, Locale l) {
        MainDevice.Source sa = source(d, a), sb = source(d, b);
        if (sa == null || sb == null || !ok(sa.steps) || !ok(sb.steps)) return null;
        int n = sa.worn.length, upto = upTo(n, from, now);
        int qa = wornQuarters(sa, upto), qb = wornQuarters(sb, upto);
        if (qa < MIN_WORN_QUARTERS || qb < MIN_WORN_QUARTERS) return null;
        StringBuilder line = new StringBuilder();
        line.append(head(a, true)).append(' ').append(String.format(l, "%,d", Math.round(sa.steps)))
                .append(", ").append(head(b, false)).append(' ').append(String.format(l, "%,d", Math.round(sb.steps)));
        String hint = wornHint(a, qa, b, qb, upto, upto < n ? (int) ((now - from) / 3600) : n / 4, upto < n);
        if (hint != null) line.append(" (").append(hint).append(')');
        return new Pair(a, sa.steps, b, sb.steps, line.toString());
    }

    /** As above for the ring and the watch, the pair Activity shows (the phone has its own card with its steps, issue #329). */
    public static Pair steps(MainDevice.Day d, double from, double now, Locale l) {
        return steps(d, MainDevice.RING, MainDevice.WATCH, from, now, l);
    }

    /**
     * "watch worn 6 of 24 hours" for each device worn less than {@link #WORN_HINT_SHARE} of {@code upto} quarter hours, joined
     * with a comma; "so far" for a day not over yet. Null when both covered at least that share. All hours are rounded
     * down, {@code hours} too (the whole hours of the day so far, "of 9 hours so far" until 10:00), so 11 hours 45 minutes of 24 never reads like half the day ("11 of 24 hours"). Public for the tests.
     */
    public static String wornHint(int a, int qa, int b, int qb, int upto, int hours, boolean soFar) {
        String of = " of " + hours + (hours == 1 ? " hour" : " hours") + (soFar ? " so far" : "");
        StringBuilder s = new StringBuilder();
        if (qa < WORN_HINT_SHARE * upto) s.append(head(a, false)).append(" worn ").append(qa / 4).append(of);
        if (qb < WORN_HINT_SHARE * upto) {
            if (s.length() > 0) s.append(", ");
            s.append(head(b, false)).append(" worn ").append(qb / 4).append(of);
        }
        return s.length() == 0 ? null : s.toString();
    }

    /**
     * The value of a series at time {@code t}: the point nearest to it within {@code reach} seconds, NaN when there is none, its
     * value is unknown, or {@code t} or the point lies in a time left out ({@code left}, issue #254: someone else wore the
     * ring, so that device gives no value there; null for none). Works on any series, sorted or not.
     */
    public static double at(TS s, double t, double reach, LeftOut left) {
        if (s == null || Double.isNaN(t)) return Double.NaN;
        if (left != null && left.contains(t)) return Double.NaN;
        int best = -1;
        double dist = Double.MAX_VALUE;
        for (int i = 0; i < s.size(); i++) {
            if (Double.isNaN(s.v(i))) continue;
            if (left != null && left.contains(s.t(i))) continue;
            double x = Math.abs(s.t(i) - t);
            // the earlier point wins a tie, so the answer does not depend on the order of the points
            if (x < dist || x == dist && best >= 0 && s.t(i) < s.t(best)) {
                dist = x;
                best = i;
            }
        }
        return best >= 0 && dist <= reach ? s.v(best) : Double.NaN;
    }

    /** The values of two series at the same time ({@link #at} each, with its own time left out), {a, b}. */
    public static double[] at(TS a, LeftOut leftA, TS b, LeftOut leftB, double t, double reach) {
        return new double[] {at(a, t, reach, leftA), at(b, t, reach, leftB)};
    }

    /** The Data check's line (counts only): "Days with ring and watch: 5, nights paired: 4". */
    public static String checkLine(int days, int nights) {
        return "Days with ring and watch: " + days + ", nights paired: " + nights;
    }
}
