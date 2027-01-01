package app.openring.core;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import app.openring.core.analysis.SoundDetector;

/**
 * Sleep sounds, phase 2 (issue #380): what each day's nights listened add up to, for Trends (#374) and the life factors' effect
 * (#292). Plain Java, so the JVM tests run it; {@code data/Sounds.perDay} reads the stored rows and hands them here. Nothing
 * is stored.
 * <p>
 * The honesty rule: a day has values only when a night that {@link #counts} belongs to it. A day without listening is a gap,
 * never zero; a night that listened and heard nothing is zero. Marks whose sound was deleted ({@code gone} 1) still count, as
 * their marks stay for exactly this (Design review of #380).
 */
public final class SoundNights {
    private SoundNights() {}

    /**
     * A night counts once the phone listened this long (seconds), as a day counts as worn from an hour
     * ({@code Scores.WORN_DAY_MIN}): a night stopped after ten minutes would otherwise show as a quiet night.
     */
    public static final double MIN_LISTEN_S = 3600;

    /** One night listened, with its marks and the times it was not listening, and the zone noted at its start. */
    public static final class Night {
        public final double start;
        /** The last time it was known to listen, NaN when never written. */
        public final double stop;
        /** Why it stopped, null while it runs (or until the next start closes a night the phone ended). */
        public final String ended;
        public final ZoneId zone;
        public final List<SleepSounds.Mark> marks = new ArrayList<SleepSounds.Mark>();
        public final List<SoundMarks.Gap> gaps = new ArrayList<SoundMarks.Gap>();

        public Night(double start, double stop, String ended, ZoneId zone) {
            this.start = start;
            this.stop = stop;
            this.ended = ended;
            this.zone = zone;
        }
    }

    /** What the counted nights of one day add up to. */
    public static final class Total {
        /** Nights counted, every mark (a snoring stretch once), the snoring stretches, cough like sounds, talking or other sounds. */
        public int nights, sounds, snores, coughs, talks;
        /** Minutes of snoring (each stretch from its first to its last snore, exact) and minutes listened. */
        public double snoreMin, listenedMin;
    }

    /** Seconds the phone listened: from start to stop without the times not listening; 0 when the stop is unknown. */
    public static double listened(Night n) {
        if (Double.isNaN(n.stop) || !(n.stop > n.start)) return 0;
        double s = 0;
        for (double[] x : SoundMarks.listening(n.start, n.stop, n.gaps, n.start, n.stop)) s += x[1] - x[0];
        return s;
    }

    /** Whether a night counts: it has stopped ({@code ended} set) and listened for {@link #MIN_LISTEN_S} or more. */
    public static boolean counts(Night n) {
        return n.ended != null && listened(n) >= MIN_LISTEN_S;
    }

    /**
     * Each day's total of the nights that count, by the day whose Sleep tab shows the night (its start plus 12 hours in its own
     * zone, {@link SleepSounds#nightDay}); two nights of one day add up. Days without a counting night are not in the map.
     */
    public static TreeMap<LocalDate, Total> perDay(List<Night> nights) {
        TreeMap<LocalDate, Total> out = new TreeMap<LocalDate, Total>();
        if (nights == null) return out;
        for (Night n : nights) {
            double heard = listened(n);
            if (n.ended == null || heard < MIN_LISTEN_S) continue;
            LocalDate day = SleepSounds.nightDay(n.start, n.zone);
            Total t = out.get(day);
            if (t == null) out.put(day, t = new Total());
            t.nights++;
            t.listenedMin += heard / 60.0;
            for (SleepSounds.Mark m : n.marks) {
                t.sounds++;
                if (SoundDetector.SNORE.equals(m.kind)) {
                    t.snores++;
                    t.snoreMin += Math.max(0, m.stop - m.start) / 60.0;
                } else if (SoundDetector.COUGH.equals(m.kind)) {
                    t.coughs++;
                } else {
                    t.talks++;
                }
            }
        }
        return out;
    }

    /** The snoring minutes of each day in {@code totals} (for the life factors' effect). */
    public static Map<LocalDate, Double> snoring(Map<LocalDate, Total> totals) {
        Map<LocalDate, Double> out = new TreeMap<LocalDate, Double>();
        if (totals != null) for (Map.Entry<LocalDate, Total> e : totals.entrySet()) out.put(e.getKey(), e.getValue().snoreMin);
        return out;
    }

    /**
     * Assigns {@code marks} and {@code gaps} (each sorted by start) to {@code nights} (sorted by start) by the rule the screens
     * read a night with ({@code data/Sounds.night}): from its start to a minute after its stop (13 hours when the stop is
     * unknown), never into the next night. One pass over each list.
     */
    public static void assign(List<Night> nights, List<SleepSounds.Mark> marks, List<SoundMarks.Gap> gaps) {
        int mi = 0, gi = 0;
        for (int i = 0; i < nights.size(); i++) {
            Night n = nights.get(i);
            double end = end(n, i + 1 < nights.size() ? nights.get(i + 1).start : Double.POSITIVE_INFINITY);
            while (mi < marks.size() && marks.get(mi).start < n.start) mi++;
            while (mi < marks.size() && marks.get(mi).start < end) n.marks.add(marks.get(mi++));
            while (gi < gaps.size() && gaps.get(gi).start < n.start) gi++;
            while (gi < gaps.size() && gaps.get(gi).start < end) n.gaps.add(gaps.get(gi++));
        }
    }

    /** How long after its stop a night still takes marks and gaps (a minute). */
    public static final int AFTER_STOP_S = 60;
    /** How long a night without a known stop takes marks and gaps (13 hours). */
    public static final int NO_STOP_S = 13 * 3600;

    /** Where a night's marks and gaps end: a minute after its last known time (13 hours when unknown), before {@code next}. */
    public static double end(Night n, double next) {
        return end(n.start, n.stop, next);
    }

    /**
     * The same for a night given by its {@code start} and {@code stop} (NaN when unknown), before {@code next} (the next night's
     * start, positive infinity for none). The one rule {@code data/Sounds} reads and deletes a night with.
     */
    public static double end(double start, double stop, double next) {
        double e = Double.isNaN(stop) ? start + NO_STOP_S : stop + AFTER_STOP_S;
        return Math.min(e, next);
    }
}
