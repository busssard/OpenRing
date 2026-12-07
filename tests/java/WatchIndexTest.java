import app.openring.core.withings.Records;
import app.openring.core.withings.WatchDays;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;

/**
 * The Watch page's per day lookups ({@code WatchDays.Index}: the night, the steps per hour, the battery drop) against the code
 * they had before they were worked out once on the loading thread (a copy of it is below, {@link Before}): on every day of three
 * made up years with trips, clock change days, naps, evenings, unsorted rows and rows at midnight, the answers are the same,
 * minute for minute. Made up rows only. Run with tests/run_tests.sh.
 */
public class WatchIndexTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    public static void main(String[] args) {
        sameAsBefore(1, 3 * 365);
        sameAsBefore(2, 400);
        sameAsBefore(3, 40);
        empty();
        edges();
        speed();
        System.out.println("watch index: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------- made up history

    static final ZoneId HOME = ZoneId.of("Europe/Zurich"), WEST = ZoneId.of("America/New_York"), EAST = ZoneId.of("Asia/Tokyo");
    static final LocalDate FIRST = LocalDate.of(2024, 1, 3);

    /** Home, with a trip west in the first spring and one east in the second autumn (rows of the zones table). */
    static WatchDays.Zones zones() {
        List<Object[]> rows = new ArrayList<Object[]>();
        long a = FIRST.plusDays(70).atStartOfDay(HOME).toEpochSecond(), b = FIRST.plusDays(84).atStartOfDay(WEST).toEpochSecond();
        long c = FIRST.plusDays(640).atStartOfDay(HOME).toEpochSecond(), d = FIRST.plusDays(651).atStartOfDay(EAST).toEpochSecond();
        rows.add(new Object[] {0L, a, HOME.getId()});
        rows.add(new Object[] {a, b, WEST.getId()});
        rows.add(new Object[] {b, c, HOME.getId()});
        rows.add(new Object[] {c, d, EAST.getId()});
        rows.add(new Object[] {d, Long.MAX_VALUE / 2, HOME.getId()});
        return WatchDays.zones(rows, HOME);
    }

    static final int[] STAGES = {Records.AWAKE, Records.LIGHT, Records.DEEP, Records.REM, 9};

    static final class History {
        final List<Records.Sleep> sleep = new ArrayList<Records.Sleep>();
        final List<Records.Steps> steps = new ArrayList<Records.Steps>();
        final List<Records.Battery> battery = new ArrayList<Records.Battery>();
    }

    static History history(long seed, int days, WatchDays.Zones z) {
        Random r = new Random(seed);
        History h = new History();
        int pct = 100;
        for (int i = 0; i < days; i++) {
            LocalDate day = FIRST.plusDays(i);
            ZoneId zone = z.at(day.atTime(12, 0).atZone(HOME).toEpochSecond());
            long mid = day.atStartOfDay(zone).toEpochSecond();
            if (r.nextInt(12) != 0) {
                // a night from about 22:00 to 07:00 in pieces, sometimes with a gap of more or less than two hours
                long t = mid - 2 * 3600 - r.nextInt(3 * 3600);
                long end = mid + 6 * 3600 + r.nextInt(3 * 3600);
                while (t < end) {
                    int dur = 60 * (5 + r.nextInt(55));
                    if (r.nextInt(40) == 0) dur = 0;
                    if (r.nextInt(60) == 0) dur = -60;
                    h.sleep.add(new Records.Sleep(t, dur, STAGES[r.nextInt(STAGES.length)]));
                    t += Math.max(60, dur) + (r.nextInt(15) == 0 ? (r.nextBoolean() ? 3 * 3600 : 7200) : r.nextInt(4) * 60);
                    if (r.nextInt(200) == 0) h.sleep.add(new Records.Sleep(t - 120, 600, Records.LIGHT)); // an overlap
                }
            }
            if (r.nextInt(5) == 0) h.sleep.add(new Records.Sleep(mid + 14 * 3600 + r.nextInt(3600), 60 * (10 + r.nextInt(60)), Records.LIGHT)); // a nap
            if (r.nextInt(9) == 0) h.sleep.add(new Records.Sleep(mid + 18 * 3600 + r.nextInt(4 * 3600), 60 * (20 + r.nextInt(90)), Records.LIGHT)); // an evening
            // steps in records of 1 to 30 minutes, some on the midnights themselves
            for (long t = mid + r.nextInt(600); t < mid + 86400; t += 60 * (1 + r.nextInt(30))) {
                if (r.nextInt(3) == 0) continue;
                h.steps.add(new Records.Steps(t, 60, r.nextInt(400), r.nextInt(300), r.nextInt(20)));
            }
            h.steps.add(new Records.Steps(mid, 60, 7, 5, 1));
            // battery four times a day, a charge now and then, two readings at the same second
            for (int k = 0; k < 4; k++) {
                long t = mid + k * 6 * 3600 + r.nextInt(3600);
                pct = pct < 20 || r.nextInt(25) == 0 ? 100 : pct - r.nextInt(6);
                h.battery.add(new Records.Battery(t, pct, 0, 3800));
                if (r.nextInt(50) == 0) h.battery.add(new Records.Battery(t, pct - 1, 0, 3790));
            }
        }
        Collections.shuffle(h.sleep, r);
        Collections.shuffle(h.steps, r);
        Collections.shuffle(h.battery, r);
        return h;
    }

    static WatchDays.Index index(History h, WatchDays.Zones z) {
        return new WatchDays.Index(h.steps, new ArrayList<Records.Moves>(), new ArrayList<Records.Heart>(), new ArrayList<Records.Workout>(),
                h.sleep, h.battery, z);
    }

    // ------------------------------------------------------------------- the checks

    static void sameAsBefore(long seed, int days) {
        WatchDays.Zones z = zones();
        History h = history(seed, days, z);
        List<Records.Sleep> sleepBefore = new ArrayList<Records.Sleep>(h.sleep);
        WatchDays.Index ix = index(h, z);
        int nights = 0, night = 0, hours = 0, drops = 0, staticNight = 0, rangeNight = 0;
        TreeMap<LocalDate, WatchDays.Night> range = WatchDays.nights(h.sleep, FIRST.minusDays(2), FIRST.plusDays(days + 2), z);
        TreeMap<LocalDate, WatchDays.Night> rangeBefore = Before.nights(h.sleep, FIRST.minusDays(2), FIRST.plusDays(days + 2), z);
        for (int i = -2; i <= days + 2; i++) {
            LocalDate d = FIRST.plusDays(i);
            WatchDays.Night want = Before.nights(h.sleep, d, d, z).get(d);
            if (want != null) nights++;
            if (same(ix.nightFor(d), want)) night++;
            if (same(WatchDays.nightFor(h.sleep, d, z), want)) staticNight++;
            if (same(range.get(d), rangeBefore.get(d)) && same(range.get(d), want)) rangeNight++;
            long from = WatchDays.dayStart(d, z), to = WatchDays.dayStart(d.plusDays(1), z);
            if (Arrays.equals(ix.stepsPerHour(d), Before.stepsPerHour(h.steps, from, to))) hours++;
            double a = ix.dropPerDay(to - 7 * 86400L), b = Before.dropPerDay(h.battery, to - 7 * 86400L);
            if (Double.doubleToLongBits(a) == Double.doubleToLongBits(b)) drops++;
        }
        int all = days + 5;
        String s = "seed " + seed + ", " + days + " days: ";
        check(s + "the made up history has nights on most days (" + nights + ")", nights > days * 3 / 4);
        check(s + "Index.nightFor is the night of before on every day (" + night + " of " + all + ")", night == all);
        check(s + "WatchDays.nightFor too (" + staticNight + " of " + all + ")", staticNight == all);
        check(s + "WatchDays.nights over the whole range too (" + rangeNight + " of " + all + ")", rangeNight == all);
        check(s + "Index.stepsPerHour, every hour of every day (" + hours + " of " + all + ")", hours == all);
        check(s + "Index.dropPerDay, the 7 days before each day's end (" + drops + " of " + all + ")", drops == all);
        check(s + "the rows given to the Index are left as they were", sleepBefore.equals(h.sleep));
        // a night is a new object on each call, as before, so a caller changing one never changes the next
        LocalDate some = range.isEmpty() ? FIRST : range.lastKey();
        WatchDays.Night n1 = ix.nightFor(some), n2 = ix.nightFor(some);
        check(s + "each call gives a night of its own", n1 != null && n1 != n2 && n1.stages != n2.stages && same(n1, n2));
        // the hours of a clock change day: 23 in spring, 25 in autumn
        check(s + "23 hours on the spring clock change day", ix.stepsPerHour(LocalDate.of(2024, 3, 31)).length == 23);
        check(s + "25 hours on the autumn clock change day", ix.stepsPerHour(LocalDate.of(2024, 10, 27)).length == 25);
    }

    static void empty() {
        WatchDays.Zones z = zones();
        WatchDays.Index ix = index(new History(), z);
        LocalDate d = FIRST.plusDays(5);
        check("no rows: no night", ix.nightFor(d) == null);
        check("no rows: 24 empty hours", Arrays.equals(ix.stepsPerHour(d), new double[24]));
        check("no rows: no battery drop", Double.isNaN(ix.dropPerDay(0)));
    }

    static void edges() {
        WatchDays.Zones z = zones();
        LocalDate d = FIRST.plusDays(10);
        long mid = d.atStartOfDay(HOME).toEpochSecond(), next = d.plusDays(1).atStartOfDay(HOME).toEpochSecond();
        History h = new History();
        // two stretches ending on the day, the same length: the first one found stays
        h.sleep.add(new Records.Sleep(mid + 3600, 3600, Records.DEEP));
        h.sleep.add(new Records.Sleep(mid + 6 * 3600, 3600, Records.REM));
        // one ending at 18:00 exactly does not count
        h.sleep.add(new Records.Sleep(mid + 17 * 3600, 3600 * 2 - 3600, Records.LIGHT));
        // steps at the day's first and last second, and at the next midnight (the next day)
        h.steps.add(new Records.Steps(mid, 60, 11, 0, 0));
        h.steps.add(new Records.Steps(next - 1, 60, 13, 0, 0));
        h.steps.add(new Records.Steps(next, 60, 17, 0, 0));
        h.steps.add(new Records.Steps(mid - 1, 60, 19, 0, 0));
        h.battery.add(new Records.Battery(mid, 80, 0, 0));
        h.battery.add(new Records.Battery(mid + 43200, 70, 0, 0));
        WatchDays.Index ix = index(h, z);
        WatchDays.Night n = ix.nightFor(d);
        check("two equal stretches: the first", n != null && n.start == mid + 3600 && n.deepMin == 60 && same(n, Before.nights(h.sleep, d, d, z).get(d)));
        double[] hrs = ix.stepsPerHour(d);
        check("steps at the first and last second count, the next midnight and the second before do not",
                hrs[0] == 11 && hrs[23] == 13 && sum(hrs) == 24);
        check("the next day has the midnight's steps", ix.stepsPerHour(d.plusDays(1))[0] == 17);
        check("a reading exactly at from counts", ix.dropPerDay(mid) == 20.0 && Double.isNaN(ix.dropPerDay(mid + 1)));
    }

    /** What a tap on Day before or Next day costs, three made up years: the lookups only, no new walk through the history. */
    static void speed() {
        WatchDays.Zones z = zones();
        History h = history(7, 3 * 365, z);
        WatchDays.Index ix = index(h, z);
        long t0 = System.nanoTime();
        for (int i = 0; i < 3 * 365; i++) {
            LocalDate d = FIRST.plusDays(i);
            ix.nightFor(d);
            ix.stepsPerHour(d);
            ix.dropPerDay(WatchDays.dayStart(d, z));
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("  every day of 3 years looked up in " + ms + " ms (" + h.sleep.size() + " sleep pieces, " + h.steps.size() + " step rows)");
        check("every day of 3 years looked up in under 3 s (" + ms + " ms)", ms < 3000);
    }

    static double sum(double[] v) {
        double s = 0;
        for (double x : v) s += x;
        return s;
    }

    static boolean same(WatchDays.Night a, WatchDays.Night b) {
        if (a == null || b == null) return a == b;
        return a.start == b.start && a.end == b.end && Arrays.equals(a.stages, b.stages) && a.deepMin == b.deepMin
                && a.lightMin == b.lightMin && a.remMin == b.remMin && a.awakeMin == b.awakeMin && a.otherMin == b.otherMin;
    }

    // ------------------------------------------------------------------- the code before, copied unchanged

    /** {@code WatchDays.nights}, {@code stepsPerHour} and {@code dropPerDay} as they were before the Index looked days up. */
    static final class Before {
        static TreeMap<LocalDate, WatchDays.Night> nights(List<Records.Sleep> rows, LocalDate first, LocalDate last, WatchDays.Zones z) {
            List<Records.Sleep> s = new ArrayList<Records.Sleep>(rows);
            Collections.sort(s, new Comparator<Records.Sleep>() {
                @Override
                public int compare(Records.Sleep a, Records.Sleep b) {
                    return Long.compare(a.start, b.start);
                }
            });
            TreeMap<LocalDate, int[]> best = new TreeMap<LocalDate, int[]>();
            TreeMap<LocalDate, long[]> span = new TreeMap<LocalDate, long[]>();
            int i = 0;
            while (i < s.size()) {
                int j = i;
                long end = s.get(i).start + Math.max(0, s.get(i).dur);
                while (j + 1 < s.size() && s.get(j + 1).start - end <= WatchDays.JOIN_S) {
                    j++;
                    end = Math.max(end, s.get(j).start + Math.max(0, s.get(j).dur));
                }
                long start = s.get(i).start;
                ZonedDateTime e = Instant.ofEpochSecond(end).atZone(z.at(end));
                LocalDate day = e.toLocalDate();
                long[] b = span.get(day);
                if (!day.isBefore(first) && !day.isAfter(last) && e.getHour() < 18 && end > start && (b == null || end - start > b[1] - b[0])) {
                    span.put(day, new long[] {start, end});
                    best.put(day, new int[] {i, j});
                }
                i = j + 1;
            }
            TreeMap<LocalDate, WatchDays.Night> out = new TreeMap<LocalDate, WatchDays.Night>();
            for (java.util.Map.Entry<LocalDate, int[]> e : best.entrySet()) {
                long[] b = span.get(e.getKey());
                out.put(e.getKey(), night(s.subList(e.getValue()[0], e.getValue()[1] + 1), b[0], b[1]));
            }
            return out;
        }

        static WatchDays.Night night(List<Records.Sleep> pieces, long start, long end) {
            WatchDays.Night n = new WatchDays.Night();
            n.start = start;
            n.end = end;
            int mins = (int) Math.max(1, (end - start + 59) / 60);
            n.stages = new int[mins];
            for (Records.Sleep p : pieces) {
                int a = (int) ((p.start - start) / 60), b = (int) Math.min(mins, (p.start + Math.max(0, p.dur) - start + 59) / 60);
                for (int k = Math.max(0, a); k < b; k++) n.stages[k] = WatchDays.stage(p.stage);
            }
            for (int st : n.stages) {
                if (st == 1) n.deepMin++;
                else if (st == 2) n.lightMin++;
                else if (st == 3) n.remMin++;
                else if (st == 4) n.awakeMin++;
                else n.otherMin++;
            }
            return n;
        }

        static double[] stepsPerHour(List<Records.Steps> rows, long from, long to) {
            int hours = (int) Math.max(1, (to - from + 3599) / 3600);
            double[] out = new double[hours];
            for (Records.Steps s : rows) {
                if (s.start < from || s.start >= to) continue;
                out[(int) Math.min(hours - 1, (s.start - from) / 3600)] += s.steps;
            }
            return out;
        }

        static double dropPerDay(List<Records.Battery> rows, long from) {
            List<Records.Battery> all = new ArrayList<Records.Battery>(rows);
            Collections.sort(all, new Comparator<Records.Battery>() {
                @Override
                public int compare(Records.Battery a, Records.Battery b) {
                    return Long.compare(a.t, b.t);
                }
            });
            List<Records.Battery> s = new ArrayList<Records.Battery>();
            for (Records.Battery b : all) if (b.t >= from) s.add(b);
            if (s.size() < 2) return Double.NaN;
            double days = (s.get(s.size() - 1).t - s.get(0).t) / 86400.0;
            if (days < 0.5) return Double.NaN;
            int fall = 0;
            for (int i = 1; i < s.size(); i++) fall += Math.max(0, s.get(i - 1).pct - s.get(i).pct);
            return fall / days;
        }
    }
}
