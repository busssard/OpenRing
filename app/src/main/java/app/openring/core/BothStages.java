package app.openring.core;

import java.util.ArrayList;
import java.util.List;

import app.openring.core.analysis.LeftOut;
import app.openring.core.analysis.TS;

/**
 * "Sleep depth through the night" with Main device, Ring, Watch or Both (issue #505, design round, phase 1b2): which stage rows
 * the night chart draws for a choice, when the chips show, and the touch readout of two rows ("01:40 ring deep, watch light").
 * Display only: it reads the two nights as stored (each device's own stages, one digit per step: 4 awake, 3 REM, 2 light, 1
 * deep, 0 no data) and never changes them, so every number on the card stays the shown night's. No smoothing, no stitching: a
 * wake of one device is never removed or confirmed by the other.
 */
public final class BothStages {
    private BothStages() {}

    /** One device's night of stages: its digits from {@code start} to {@code end} (unix seconds), each step the same length. */
    public static final class Row {
        /** {@link MainDevice#RING} or {@link MainDevice#WATCH}. */
        public final int device;
        /** The stages as stored, never changed here. */
        public final int[] stages;
        public final double start, end;
        /** A watch that does not tell REM from light sleep (a Steel HR, {@code WatchDays.Rem}): its light and REM read as one. */
        public final boolean lightRem;

        public Row(int device, int[] stages, double start, double end, boolean lightRem) {
            this.device = device;
            this.stages = stages == null ? new int[0] : stages;
            this.start = start;
            this.end = end;
            this.lightRem = lightRem;
        }

        /**
         * The stage digit at {@code t}: 0 (no data) to 4 (awake) inside the night, -1 before its start, from its end on, for an
         * unknown time or a night without stages.
         */
        public int at(double t) {
            int n = stages.length;
            if (n == 0 || Double.isNaN(t) || Double.isNaN(start) || Double.isNaN(end) || !(end > start) || t < start || t >= end) return -1;
            int k = (int) Math.floor((t - start) / ((end - start) / n));
            return stages[Math.max(0, Math.min(n - 1, k))];
        }

        /**
         * The stage the readout names for the minute shown as {@code tm} (a time rounded to the minute, {@code WakeUps.roundMin}):
         * the stage at {@code tm}, but awake when any step of the night that overlaps that minute ({@code tm} 30 s either side)
         * is awake, so a wake shorter than a minute (the ring steps every 30 s) is never hidden by rounding to the minute. A row
         * whose steps are about a minute or longer (over 45 s: the watch) has no such short wake: it gives the stage at {@code tm}, as drawn, so a
         * one minute wake reads as awake at one minute, not two (#660). Its steps are often a little under 60 s (a night of
         * {@code ceil(length / 60)} steps, {@code WatchDays.night}) and it starts at the second of its first sleep record, so one
         * step can hold no whole minute at all: such a step reads at the one minute its middle rounds to (the nearest minute
         * inside the night at its edges), so every step drawn awake reads awake at exactly one minute (review of a718e06). -1
         * when that minute is outside the night.
         */
        public int minute(double tm) {
            int s = at(tm);
            int n = stages.length;
            if (s == 4 || n == 0 || Double.isNaN(tm) || !(end > start)) return s;
            double ep = (end - start) / n;
            if (ep > 1.5 * HALF_MINUTE) {
                // about a minute (the watch): as drawn, and an awake neighbour without a whole minute of its own reads here
                if (s < 0) return s;
                int k = step(tm);
                for (int j = k - 1; j <= k + 1; j += 2) if (j >= 0 && j < n && stages[j] == 4 && !holdsMinute(j) && minuteOf(j) == tm) return 4;
                return s;
            }
            double a = tm - HALF_MINUTE, b = tm + HALF_MINUTE;
            if (b <= start || a >= end) return s;
            int k0 = Math.max(0, (int) Math.floor((a - start) / ep)), k1 = Math.min(n - 1, (int) Math.ceil((b - start) / ep) - 1);
            for (int k = k0; k <= k1; k++) if (stages[k] == 4) return 4;
            return s;
        }

        /** The step at {@code t} as {@link #at} finds it (inside the night). */
        private int step(double t) {
            int n = stages.length;
            return Math.max(0, Math.min(n - 1, (int) Math.floor((t - start) / ((end - start) / n))));
        }

        /** A whole minute inside the night is in step {@code j}, as {@link #at} reads it. */
        private boolean holdsMinute(int j) {
            double a = start + j * ((end - start) / stages.length);
            double m0 = Math.ceil(a / 60) * 60;
            for (double m = m0 - 60; m <= m0 + 60; m += 60) if (m >= start && m < end && step(m) == j) return true;
            return false;
        }

        /** The minute a step without a whole minute reads at: its middle rounded, or the nearest whole minute inside the night. */
        private double minuteOf(int j) {
            double ep = (end - start) / stages.length, mid = start + (j + 0.5) * ep;
            double m = app.openring.core.analysis.WakeUps.roundMin(mid);
            if (m >= start && m < end) return m;
            double other = m < mid ? m + 60 : m - 60;
            return other >= start && other < end ? other : m;
        }

        /** At least one step of awake, REM, light or deep (not only "no data"). */
        public boolean measured() {
            return SleepHero.hasStages(stages);
        }
    }

    /**
     * The chips show on the night chart: the ring's and the watch's night both have measured stages ({@link Row#measured}) and
     * they are the same night ({@link BothDevices#sameNight}, half the shorter one). Both sides must have data, as for the heart
     * rate charts (review of #547).
     */
    public static boolean both(Row ring, Row watch) {
        return ring != null && watch != null && ring.measured() && watch.measured() && BothDevices.sameNight(ring.start, ring.end, watch.start, watch.end);
    }

    /** What the night chart draws for a choice. */
    public static final class Plan {
        /** The choice drawn ({@link ChartDevices#shown}); {@link ChartDevices#MAIN} is today's chart, unchanged. */
        public final int shown;
        /** The row drawn (Both: the ring's, above), never null for a choice other than Main device. */
        public final Row top;
        /** Both: the watch's row, below; else null. */
        public final Row bottom;
        /**
         * The devices whose heart rate the band inside the chart draws, in order (empty for no band). Only on the watch's page,
         * where the band is part of today's chart; the ring's page has its own heart rate card.
         */
        public final int[] hearts;
        /** The time axis {from, to}: the row's own night, for Both from the earlier start to the later end. */
        public final double from, to;

        Plan(int shown, Row top, Row bottom, int[] hearts) {
            this.shown = shown;
            this.top = top;
            this.bottom = bottom;
            this.hearts = hearts;
            if (top == null) {
                from = Double.NaN;
                to = Double.NaN;
            } else if (bottom == null) {
                from = top.start;
                to = top.end;
            } else {
                double[] s = BothDevices.span(top.start, top.end, bottom.start, bottom.end);
                from = s[0];
                to = s[1];
            }
        }

        /** Two rows. */
        public boolean both() {
            return bottom != null;
        }
    }

    private static final int[] NONE = new int[0];
    /** Half a minute: the readout's minute reaches this far either side of the rounded time. */
    static final double HALF_MINUTE = 30;

    /**
     * The rows of the night chart for the saved {@code choice}: Main device the shown night (today's chart), Ring and Watch each
     * device's own night alone, Both the ring's row above the watch's. Without both ({@link #both} false) always Main device.
     * {@code watchPage}: the watch's night is the one shown (its chart has the heart rate band inside, today's chart), so each
     * choice keeps a band there with the heart rate of the devices it draws.
     */
    public static Plan plan(int choice, boolean both, boolean watchPage, Row ring, Row watch) {
        int shown = ChartDevices.shown(choice, both);
        switch (shown) {
            case ChartDevices.RING: return new Plan(shown, ring, null, watchPage ? new int[] {MainDevice.RING} : NONE);
            case ChartDevices.WATCH: return new Plan(shown, watch, null, watchPage ? new int[] {MainDevice.WATCH} : NONE);
            case ChartDevices.BOTH: return new Plan(shown, ring, watch, watchPage ? new int[] {MainDevice.RING, MainDevice.WATCH} : NONE);
            default:
                Row shownRow = watchPage ? watch : ring;
                return new Plan(ChartDevices.MAIN, shownRow, null, watchPage ? new int[] {MainDevice.WATCH} : NONE);
        }
    }

    /**
     * A stage in the readout, lower case: "awake", "REM", "light", "deep", "no data"; "light and REM" for light or REM on a watch
     * that does not tell them apart, as its row is named.
     */
    public static String name(int stage, boolean lightRem) {
        if (lightRem && (stage == 2 || stage == 3)) return "light and REM";
        switch (stage) {
            case 4: return "awake";
            case 3: return "REM";
            case 2: return "light";
            case 1: return "deep";
            default: return "no data";
        }
    }

    /** One device's part of the readout at the minute {@code tm}: "ring deep", "watch outside its night", "ring left out". */
    static String part(Row r, double tm, LeftOut left) {
        String head = MainDevice.label(r.device).toLowerCase(java.util.Locale.ROOT);
        if (left != null && left.contains(tm)) return head + " left out";
        int s = r.minute(tm);
        return head + " " + (s < 0 ? "outside its night" : name(s, r.lightRem));
    }

    /**
     * The touch readout of two rows touched at {@code t}, {@code a} named first. The time is rounded to the minute once ({@code
     * WakeUps.roundMin}, as the night timeline shows its times, issue #138) and the clock and both stages read that same minute
     * ({@link Row#minute}: awake when a wake overlaps it). "01:40 ring deep, watch light", "01:40 ring REM, watch light and
     * REM", "06:55 ring awake, watch outside its night", "01:40 ring left out, watch light" (a time left out of {@code a}, issue
     * #254; null for none) and "06:55 outside both nights"; in the hour that happens twice "02:10 (first time) ...".
     */
    public static String tip(java.time.ZoneId zone, Row a, LeftOut leftA, Row b, double t) {
        double tm = app.openring.core.analysis.WakeUps.roundMin(t);
        String clock = app.openring.core.analysis.WakeUps.clock(tm, zone) + app.openring.core.analysis.ClockChange.repeatNote(zone, tm);
        boolean leftOut = leftA != null && leftA.contains(tm);
        if (!leftOut && a.minute(tm) < 0 && b.minute(tm) < 0) return clock + " outside both nights";
        return clock + " " + part(a, tm, leftA) + ", " + part(b, tm, null);
    }

    /**
     * The heart rate line of the readout on the watch's page with Both, at the same rounded minute as {@link #tip}: each
     * device's nearest reading within {@link BothDevices#REACH_S} (1b1's rule and text), "Heart rate: ring 54, watch 58 bpm",
     * "Heart rate: ring 54 bpm, watch no reading", "Heart rate: ring left out, watch 58 bpm", "Heart rate: no reading from either".
     */
    public static String heartTip(TS ring, LeftOut leftRing, TS watch, double t) {
        double tm = app.openring.core.analysis.WakeUps.roundMin(t);
        int ia = BothDevices.nearest(ring, tm, BothDevices.REACH_S, leftRing), ib = BothDevices.nearest(watch, tm, BothDevices.REACH_S, null);
        boolean left = leftRing != null && leftRing.contains(tm);
        return BothDevices.tip("Heart rate:", MainDevice.RING, ia >= 0 ? ring.v(ia) : Double.NaN, left, MainDevice.WATCH, ib >= 0 ? watch.v(ib) : Double.NaN, false, " bpm");
    }

    /** A heart rate series as the night chart's band takes it: {time, bpm} rounded, oldest first, unknown values left out. */
    public static List<long[]> points(TS s) {
        List<long[]> out = new ArrayList<long[]>();
        if (s == null) return out;
        for (int i = 0; i < s.size(); i++) {
            double v = s.v(i);
            if (Double.isNaN(v) || Double.isNaN(s.t(i))) continue;
            out.add(new long[] {Math.round(s.t(i)), Math.round(v)});
        }
        // oldest first, the series itself left as it is (a stable sort keeps readings of one moment in their order)
        java.util.Collections.sort(out, new java.util.Comparator<long[]>() {
            @Override
            public int compare(long[] x, long[] y) {
                return Long.compare(x[0], y[0]);
            }
        });
        return out;
    }

    /** Every fixed text of the readout, for the tests. */
    public static String[] texts() {
        return new String[] {"outside its night", "outside both nights", "left out", "light and REM", "no data", "Heart rate:"};
    }
}
