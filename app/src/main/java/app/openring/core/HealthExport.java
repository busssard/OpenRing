package app.openring.core;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * What Open Ring writes to Health Connect, Android's own store on the phone where health apps share readings. Plain Java: the
 * records as plain numbers ({@link Rec}), the days one run writes, and the sentences of Settings. {@code data/HealthPlan}
 * fills the records from the stored nights and days, {@code sync/HealthConnect} hands them to Android.
 *
 * <p>One run writes everything that starts from {@code from} on: it first removes what Open Ring itself wrote there and then
 * writes it again, so a night that was worked out again never stays next to its old version. {@code from} is a noon, since
 * hardly a night starts then, and heart rate records are cut at every noon, so none reaches over it.
 */
public final class HealthExport {
    private HealthExport() {}

    public static final int SLEEP = 0, HEART = 1, HRV = 2, RESTING = 3, OXYGEN = 4, BREATH = 5, STEPS = 6, CALORIES = 7;
    /** The kinds of records, in the order of the constants above. */
    public static final int TYPES = 8;

    /** Health Connect's own codes of the sleep stages (SleepSessionRecord.StageType). */
    public static final int HC_AWAKE = 1, HC_LIGHT = 4, HC_DEEP = 5, HC_REM = 6;

    /** Days the first run and "Write the last 30 days again" go back. */
    public static final int BACK_DAYS = 30;
    /** Days before the newest written one that a run after a sync writes again: a late sync still changes them. */
    public static final int AGAIN_DAYS = 2;
    /** Heart rate readings further apart than this are two records: nothing was measured between them. */
    public static final double HEART_GAP_S = 30 * 60;

    /** One record: times in unix seconds; {@code to} equals {@code from} for a reading at one moment. */
    public static final class Rec {
        public final int type;
        /** The record's own name, the same in every run, so Health Connect replaces it instead of keeping two. */
        public final String id;
        public final double from, to, value;
        /** Sleep: {from, to, Health Connect stage}. Heart rate: {time, beats per minute}. Null for the others. */
        public final List<double[]> parts;
        /** Seconds from UTC to the clock where the person was at the start and the end; {@code data/HealthPlan} sets them. */
        public int fromOffset, toOffset;

        public Rec(int type, String id, double from, double to, double value, List<double[]> parts) {
            this.type = type;
            this.id = id;
            this.from = from;
            this.to = to;
            this.value = value;
            this.parts = parts;
        }
    }

    /** Whether Health Connect takes {@code v} for {@code type} (its own limits); a value outside is left out, not bent. */
    public static boolean fits(int type, double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return false;
        switch (type) {
            case HEART:
            case RESTING: return Math.round(v) >= 1 && Math.round(v) <= 300;
            case HRV: return v >= 1 && v <= 200;
            case OXYGEN: return v > 0 && v <= 100;
            case BREATH: return v > 0 && v <= 1000;
            case STEPS: return Math.round(v) >= 1 && Math.round(v) <= 1000000;
            case CALORIES: return v > 0 && v <= 1000000;
            default: return true;
        }
    }

    /**
     * The 30 second stage codes of a night (1 deep, 2 light, 3 REM, 4 awake, 0 unknown) from {@code start} as stretches
     * {from, to, Health Connect stage}, inside the night. An unknown stretch is left empty.
     */
    public static List<double[]> stages(int[] codes, double start, double end) {
        List<double[]> out = new ArrayList<double[]>();
        int i = 0;
        while (i < codes.length) {
            int j = i;
            while (j < codes.length && codes[j] == codes[i]) j++;
            int hc = codes[i] == 1 ? HC_DEEP : codes[i] == 2 ? HC_LIGHT : codes[i] == 3 ? HC_REM : codes[i] == 4 ? HC_AWAKE : 0;
            double a = start + i * 30.0, b = Math.min(end, start + j * 30.0);
            if (hc != 0 && b > a) out.add(new double[] {a, b, hc});
            i = j;
        }
        return out;
    }

    /**
     * Heart rate readings {time, bpm} from {@code from} on, not after {@code now}, as records: cut where nothing was measured
     * for {@link #HEART_GAP_S} and at each of {@code noons}. A record's name holds its first reading's time.
     */
    public static List<Rec> heart(List<double[]> readings, List<Double> noons, double from, double now) {
        List<double[]> r = new ArrayList<double[]>();
        for (double[] v : readings) if (v[0] >= from && v[0] <= now && fits(HEART, v[1])) r.add(v);
        Collections.sort(r, new Comparator<double[]>() {
            @Override
            public int compare(double[] a, double[] b) {
                return Double.compare(a[0], b[0]);
            }
        });
        List<Rec> out = new ArrayList<Rec>();
        List<double[]> part = new ArrayList<double[]>();
        for (double[] v : r) {
            if (!part.isEmpty()) {
                double last = part.get(part.size() - 1)[0];
                if (v[0] == last) continue; // two readings of one second: the first counts
                boolean noon = false;
                for (double n : noons) if (last < n && v[0] >= n) noon = true;
                if (noon || v[0] - last > HEART_GAP_S) {
                    out.add(heartRec(part));
                    part = new ArrayList<double[]>();
                }
            }
            part.add(v);
        }
        if (!part.isEmpty()) out.add(heartRec(part));
        return out;
    }

    private static Rec heartRec(List<double[]> part) {
        double a = part.get(0)[0], b = part.get(part.size() - 1)[0];
        // Health Connect wants an end after the start; one reading alone counts for its second
        return new Rec(HEART, "heart-" + (long) a, a, b + 1, Double.NaN, part);
    }

    /**
     * The first day a run writes: {@link #BACK_DAYS} back from {@code latest} (the newest day with data) for a full run or when
     * nothing was written yet, else {@link #AGAIN_DAYS} before the newest written day, never further back than a full run.
     */
    public static LocalDate firstDay(LocalDate latest, LocalDate written, boolean full) {
        LocalDate back = latest.minusDays(BACK_DAYS - 1);
        if (full || written == null) return back;
        LocalDate d = (written.isAfter(latest) ? latest : written).minusDays(AGAIN_DAYS);
        return d.isBefore(back) ? back : d;
    }

    // ------------------------------------------------------------------------------------------------ the sentences

    public static final String TITLE = "Health Connect";
    public static final String WHAT = "Health Connect is Android's own place on this phone where health apps share readings. Open Ring can write your "
            + "sleep and its stages, heart rate, HRV, resting heart rate, blood oxygen, breathing rate, steps and active calories there after each sync. "
            + "Android asks you which of them.";
    public static final String PRIVACY = "Open Ring still has no internet access. But an app you allow to read Health Connect can send what it reads "
            + "anywhere, so look at which apps may read it. Open Ring only writes, it never reads.";
    public static final String STEPS_NOTE = "Steps and calories are estimated from the ring's movement. Leave Steps off if your phone or watch already "
            + "writes steps there, some apps would count both.";
    public static final String NOT_WRITTEN = "Not written: the scores and the skin temperature, nights entered by hand, and a watch's or this phone's own readings.";
    public static final String OLD_ANDROID = "Needs Android 14 or newer";
    public static final String DENIED = "Android did not allow anything. You can allow it under Choose what is written.";

    /** The header's line in Settings. {@code ago} is the time since the last good run as Android words it, null for none. */
    public static String status(boolean supported, boolean on, boolean allowed, boolean failed, String ago) {
        if (!supported) return OLD_ANDROID;
        if (!on) return "Off";
        if (!allowed) return "On, but Android allows nothing yet";
        if (failed) return "On, the last time did not work";
        return ago == null ? "On, nothing written yet" : "On, last written " + ago;
    }

    /** The line under the buttons after a run. */
    public static String result(boolean ok, int records, String problem) {
        if (!ok) return "Could not write to Health Connect: " + problem + ". It is tried again after the next sync.";
        return records == 0 ? "Nothing to write yet" : "Written to Health Connect";
    }
}
