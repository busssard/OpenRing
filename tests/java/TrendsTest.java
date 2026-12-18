import app.openring.core.analysis.ClockAverage;
import app.openring.core.analysis.Cycles;
import app.openring.core.analysis.StageFilter;
import app.openring.core.analysis.Stats;
import app.openring.core.analysis.Trends;
import app.openring.core.analysis.WakeUps;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * Trends (issue #374, phase 1): calendar weeks, months and years, the dot and the middle half, hollow periods, the touch
 * readout, bedtimes across midnight, and "this month against the last" with its resampled range. Run by tests/run_tests.sh.
 */
public class TrendsTest {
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
        if (!ok) System.out.println("  got: " + got + " want: " + want);
        check(name, ok);
    }

    static void near(String name, double got, double want, double tol) {
        boolean ok = Math.abs(got - want) <= tol;
        if (!ok) System.out.println("  got: " + got + " want: " + want);
        check(name, ok);
    }

    static final Locale L = Locale.US;
    static final List<String> TEXTS = new ArrayList<String>();

    static String t(String s) {
        TEXTS.add(s);
        return s;
    }

    public static void main(String[] args) {
        edges();
        gapsAndOne();
        percentiles();
        addUp();
        midnight();
        spread();
        readouts();
        today();
        wakeUps();
        compare();
        compareKinds();
        compareMore();
        demoNote();
        stampDevices();
        enough();
        speed();
        cycleLength();
        periodLength();
        cycleLines();
        lifeCounts();
        lifeTexts();
        measuresShown();
        sounds();
        plain();
        System.out.println("trends: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static Trends.Day day(String date, int m, double v) {
        return new Trends.Day(LocalDate.parse(date)).set(m, v, Trends.RING);
    }

    /** Weeks run Monday to Sunday, months and years are calendar ones, also around a clock change and the turn of the year. */
    static void edges() {
        eq("week of a Sunday (the spring clock change day) starts the Monday before", Trends.start(LocalDate.parse("2026-03-29"), Trends.WEEKS), LocalDate.parse("2026-03-23"));
        eq("a Monday starts its own week", Trends.start(LocalDate.parse("2026-03-30"), Trends.WEEKS), LocalDate.parse("2026-03-30"));
        eq("month", Trends.start(LocalDate.parse("2026-03-31"), Trends.MONTHS), LocalDate.parse("2026-03-01"));
        eq("year", Trends.start(LocalDate.parse("2026-12-31"), Trends.YEARS), LocalDate.parse("2026-01-01"));
        eq("week across the turn of the year", Trends.start(LocalDate.parse("2027-01-01"), Trends.WEEKS), LocalDate.parse("2026-12-28"));
        eq("next week", Trends.next(LocalDate.parse("2026-12-28"), Trends.WEEKS), LocalDate.parse("2027-01-04"));
        eq("next year", Trends.next(LocalDate.parse("2026-01-01"), Trends.YEARS), LocalDate.parse("2027-01-01"));
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        // nights filed by their stored day: the night that ends on 1 April after a flight counts in April, the one of 31 March in March
        d.add(day("2026-03-29", Trends.ASLEEP, 400));
        d.add(day("2026-03-30", Trends.ASLEEP, 420));
        d.add(day("2026-03-31", Trends.ASLEEP, 440));
        d.add(day("2026-04-01", Trends.ASLEEP, 460));
        Trends.View w = Trends.of(d, Trends.ASLEEP, Trends.WEEKS, LocalDate.parse("2026-05-01"));
        eq("weeks: two", w.buckets.size(), 2);
        eq("weeks: Sunday 29 March in the week of 23 March", w.buckets.get(0).n, 1);
        eq("weeks: Monday to Wednesday in the next", w.buckets.get(1).n, 3);
        eq("week ends on Sunday", w.buckets.get(0).end, LocalDate.parse("2026-03-29"));
        Trends.View m = Trends.of(d, Trends.ASLEEP, Trends.MONTHS, LocalDate.parse("2026-05-01"));
        eq("months: March has 3, April 1", m.buckets.get(0).n * 10 + m.buckets.get(1).n, 31);
        eq("month ends on its last day", m.buckets.get(0).end, LocalDate.parse("2026-03-31"));
        Trends.View y = Trends.of(d, Trends.ASLEEP, Trends.YEARS, LocalDate.parse("2026-05-01"));
        eq("years: one", y.buckets.size(), 1);
        check("a year of 4 days is hollow (under 60)", y.buckets.get(0).hollow);
        // a year with only its last days: they spread over its whole column around its dot, not where they fall in the year
        near("first day of a period at the left of its column", y.dayOffset.get(0), -0.4, 1e-12);
        near("last day of a period at the right of its column", y.dayOffset.get(3), 0.4, 1e-12);
        eq("one day alone sits under its period's dot", Trends.of(d.subList(3, 4), Trends.ASLEEP, Trends.YEARS, LocalDate.parse("2026-05-01")).dayOffset.get(0), 0.0);
        eq("indexOf", m.indexOf(LocalDate.parse("2026-04-15")), 1);
        eq("indexOf outside", m.indexOf(LocalDate.parse("2025-04-15")), -1);
        eq("axis labels", Trends.axisLabel(LocalDate.parse("2026-03-23"), Trends.WEEKS) + "|" + Trends.axisLabel(LocalDate.parse("2026-03-01"), Trends.MONTHS)
                + "|" + Trends.axisLabel(LocalDate.parse("2026-01-01"), Trends.YEARS), "23 Mar|Mar 2026|2026");
        eq("labels", Trends.label(LocalDate.parse("2026-03-23"), Trends.WEEKS) + "|" + Trends.label(LocalDate.parse("2026-03-01"), Trends.MONTHS)
                + "|" + Trends.label(LocalDate.parse("2026-01-01"), Trends.YEARS), "Week of 23 Mar 2026|March 2026|2026");
    }

    /** A month without any night stays as a gap, a month with one night is a hollow dot without a band. */
    static void gapsAndOne() {
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        for (int i = 1; i <= 20; i++) d.add(day(String.format("2026-01-%02d", i), Trends.ASLEEP, 420));
        d.add(day("2026-03-15", Trends.ASLEEP, 400));
        Trends.View m = Trends.of(d, Trends.MONTHS == 1 ? Trends.ASLEEP : 0, Trends.MONTHS, LocalDate.parse("2026-06-01"));
        eq("gap: three months", m.buckets.size(), 3);
        eq("gap: February empty", m.buckets.get(1).n, 0);
        check("gap: no dot", Double.isNaN(m.buckets.get(1).value));
        eq("gap: readout", t(Trends.readout(m, 1, L)), "February 2026: no nights");
        eq("gap: tip", Trends.tip(m, 1, L), "February 2026\nno data");
        Trends.Bucket one = m.buckets.get(2);
        check("one night: hollow", one.hollow && one.n == 1);
        check("one night: band is the night itself", one.lo == 400 && one.hi == 400 && one.value == 400);
        eq("one night: readout without a middle half", t(Trends.readout(m, 2, L)), "March 2026: 6h 40m asleep on average, only 1 night");
        check("twenty nights: not hollow", !m.buckets.get(0).hollow);
        check("empty view", Trends.of(new ArrayList<Trends.Day>(), Trends.ASLEEP, Trends.MONTHS, LocalDate.parse("2026-06-01")).empty());
        double[] r = Trends.of(new ArrayList<Trends.Day>(), Trends.ASLEEP, Trends.MONTHS, LocalDate.parse("2026-06-01")).range();
        check("empty range", Double.isNaN(r[0]) && Double.isNaN(r[1]));
        double[] r2 = m.range();
        check("range spans days and dots", r2[0] == 400 && r2[1] == 420);
    }

    /** The middle half with 1, 2 and 30 values. */
    static void percentiles() {
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        d.add(day("2026-01-05", Trends.STEPS, 1000));
        d.add(day("2026-02-05", Trends.STEPS, 1000));
        d.add(day("2026-02-06", Trends.STEPS, 3000));
        for (int i = 1; i <= 30; i++) d.add(day(String.format("2026-04-%02d", i), Trends.STEPS, i));
        Trends.View m = Trends.of(d, Trends.STEPS, Trends.MONTHS, LocalDate.parse("2026-06-01"));
        Trends.Bucket a = m.buckets.get(0), b = m.buckets.get(1), c = m.buckets.get(3);
        check("1 value: band is the value", a.lo == 1000 && a.hi == 1000 && a.value == 1000);
        check("2 values: a quarter and three quarters of the way", b.lo == 1500 && b.hi == 2500 && b.value == 2000);
        check("30 values: 8.25 to 22.75 around 15.5", c.lo == 8.25 && c.hi == 22.75 && c.value == 15.5);
        eq("2 values hollow", b.hollow, true);
    }

    /** The months added together give the whole history: every day counted once, the weighted means give the mean of all days. */
    static void addUp() {
        Random r = new Random(5);
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        double sum = 0;
        int n = 0;
        LocalDate s = LocalDate.parse("2024-02-10");
        for (int i = 0; i < 800; i++) {
            if (r.nextInt(5) == 0) continue;
            double v = 300 + r.nextInt(200);
            d.add(day(s.plusDays(i).toString(), Trends.ASLEEP, v));
            sum += v;
            n++;
        }
        for (int p = 0; p < 3; p++) {
            Trends.View v = Trends.of(d, Trends.ASLEEP, p, LocalDate.parse("2027-01-01"));
            int cnt = 0;
            double ws = 0;
            for (Trends.Bucket b : v.buckets) {
                cnt += b.n;
                if (b.n > 0) ws += b.value * b.n;
            }
            eq("periods add up to every day (" + Trends.PERIOD_NAMES[p] + ")", cnt, n);
            near("weighted means give the all time mean (" + Trends.PERIOD_NAMES[p] + ")", ws / cnt, sum / n, 1e-9);
            eq("one faint dot per day (" + Trends.PERIOD_NAMES[p] + ")", v.dayValues.size(), n);
            // each day's small dot in its own period's column, in date order, from -0.4 to 0.4 of the column
            boolean inside = v.dayBucket.size() == n && v.dayOffset.size() == n;
            for (int i = 0; inside && i < n; i++) {
                Trends.Bucket bk = v.buckets.get(v.dayBucket.get(i));
                LocalDate dd = v.dayDates.get(i);
                double off = v.dayOffset.get(i);
                inside = !dd.isBefore(bk.start) && !dd.isAfter(bk.end) && off >= -0.4 - 1e-12 && off <= 0.4 + 1e-12
                        && (i == 0 || !v.dayBucket.get(i).equals(v.dayBucket.get(i - 1)) || off > v.dayOffset.get(i - 1));
            }
            check("each day's dot in its own period's column, in date order (" + Trends.PERIOD_NAMES[p] + ")", inside);
        }
    }

    /** Bedtimes from 23:30 to 00:30 give a one hour wide spread, a band of about half an hour around midnight, not the whole day. */
    static void midnight() {
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        for (int i = 0; i < 30; i++) {
            double clock = (1410 + i * 2) % 1440; // 23:30, 23:32, ... 00:28
            d.add(new Trends.Day(LocalDate.parse("2026-03-01").plusDays(i)).set(Trends.BEDTIME, clock, Trends.RING).set(Trends.WAKE, 420 + i, Trends.RING));
        }
        Trends.View v = Trends.of(d, Trends.BEDTIME, Trends.MONTHS, LocalDate.parse("2026-06-01"));
        Trends.Bucket b = v.buckets.get(0);
        check("across midnight: band under an hour (" + b.lo + " to " + b.hi + ")", b.hi - b.lo > 20 && b.hi - b.lo < 40);
        check("across midnight: the average is about midnight", Math.abs(Trends.around(b.value, 0)) < 2);
        check("across midnight: band holds the average", b.lo < b.value && b.value < b.hi);
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (double x : v.dayValues) {
            lo = Math.min(lo, x);
            hi = Math.max(hi, x);
        }
        check("across midnight: the small dots lie within an hour of each other", hi - lo < 61);
        String ro = t(Trends.readout(v, 0, L));
        check("across midnight: readout in clock times (" + ro + ")", ro.startsWith("March 2026: asleep at 23:") || ro.startsWith("March 2026: asleep at 00:"));
        check("across midnight: middle half in clock times", ro.contains("middle half 23:4") && ro.contains(" to 00:1"));
        Trends.View w = Trends.of(d, Trends.WAKE, Trends.MONTHS, LocalDate.parse("2026-06-01"));
        eq("wake time", Trends.value(Trends.WAKE, w.buckets.get(0).value, L), "07:15");
        eq("clock beyond a day", Trends.clock(1440 + 75) + Trends.clock(-30), "01:1523:30");
    }

    /** Regularity is the spread of the bedtimes of a period (ClockAverage), with small dots for each night's distance. */
    static void spread() {
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        double[] bed = new double[10];
        for (int i = 0; i < 10; i++) {
            bed[i] = (1380 + i * 13) % 1440;
            d.add(day("2026-05-" + String.format("%02d", i + 1), Trends.BEDTIME, bed[i]));
        }
        d.add(day("2026-06-03", Trends.BEDTIME, 1400));
        Trends.View v = Trends.of(d, Trends.REGULARITY, Trends.MONTHS, LocalDate.parse("2026-07-01"));
        near("regularity is the clock spread", v.buckets.get(0).value, ClockAverage.of(bed)[1], 1e-9);
        check("regularity has no band", Double.isNaN(v.buckets.get(0).lo) && Double.isNaN(v.buckets.get(0).hi));
        eq("regularity: small dots only where there is an average", v.dayValues.size(), 10);
        eq("regularity readout", t(Trends.readout(v, 0, L)), "May 2026: bedtimes vary by " + Math.round(ClockAverage.of(bed)[1]) + " min, 10 nights");
        eq("regularity of one night", t(Trends.readout(v, 1, L)), "June 2026: too few nights for a spread, only 1 night");
    }

    /** The touch readout names the devices when more than one counted, and every value its unit. */
    static void readouts() {
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        for (int i = 1; i <= 29; i++) d.add(new Trends.Day(LocalDate.parse("2026-03-01").plusDays(i - 1)).set(Trends.ASLEEP, 400 + i, i <= 20 ? Trends.RING : Trends.WATCH));
        Trends.View v = Trends.of(d, Trends.ASLEEP, Trends.MONTHS, LocalDate.parse("2026-06-01"));
        eq("readout with devices", t(Trends.readout(v, 0, L)), "March 2026: 6h 55m asleep on average, middle half 6h 48m to 7h 2m, 29 nights: 20 ring, 9 watch");
        eq("tip", Trends.tip(v, 0, L), "March 2026\n6h 55m");
        // a night entered by hand (issue #427) is named as such
        List<Trends.Day> h = new ArrayList<Trends.Day>();
        for (int i = 1; i <= 10; i++) h.add(new Trends.Day(LocalDate.parse("2026-03-01").plusDays(i - 1)).set(Trends.ASLEEP, 420, i <= 8 ? Trends.RING : Trends.HAND));
        eq("readout with nights by hand", t(Trends.readout(Trends.of(h, Trends.ASLEEP, Trends.MONTHS, LocalDate.parse("2026-06-01")), 0, L)),
                "March 2026: 7h 0m asleep on average, middle half 7h 0m to 7h 0m, 10 nights: 8 ring, 2 by hand");
        String[] want = {"6h 55m", "23:20", "07:00", "34 min", "2.3", "78", "74", "54 bpm", "42 ms", "+0.15 °C", "8,412", "420 kcal", "2h 10m"};
        double[] vals = {415, 1400, 420, 34.2, 2.33, 78.2, 74, 54.4, 41.6, 0.149, 8412.3, 420.4, 130};
        for (int m = 0; m < Trends.COUNT; m++) eq("value " + Trends.NAMES[m], Trends.value(m, vals[m], L), want[m]);
        eq("temperature below the usual", Trends.value(Trends.TEMP, -0.2, L), "-0.20 °C");
        eq("temperature at the usual", Trends.value(Trends.TEMP, -0.001, L), "0.00 °C");
        eq("no value", Trends.value(Trends.STEPS, Double.NaN, L), "--");
        for (int m = 0; m < Trends.COUNT; m++) {
            List<Trends.Day> one = new ArrayList<Trends.Day>();
            for (int i = 0; i < 9; i++) one.add(new Trends.Day(LocalDate.parse("2026-02-01").plusDays(i)).set(m == Trends.REGULARITY ? Trends.BEDTIME : m, vals[m] + i, m == Trends.STEPS ? Trends.PHONE : Trends.RING));
            Trends.View mv = Trends.of(one, m, Trends.MONTHS, LocalDate.parse("2026-06-01"));
            String ro = t(Trends.readout(mv, 0, L));
            check("readout of " + Trends.NAMES[m] + " counts " + (Trends.night(m) ? "nights" : "days") + ": " + ro, ro.startsWith("February 2026: ")
                    && ro.endsWith(Trends.night(m) ? "9 nights" : "9 days"));
            for (int p = 0; p < 3; p++) t(Trends.note(m, p));
            t(Trends.explain(m, StageFilter.BALANCED));
        }
        eq("note of a month", Trends.note(Trends.ASLEEP, Trends.MONTHS), "Dot: the average of each month. Band: the middle half of its nights. Small dots: each night. Hollow: fewer than 7 nights. Touch to read.");
        eq("note of screen weeks", Trends.note(Trends.SCREEN, Trends.WEEKS), "Dot: the typical day (median) of each week. Band: the middle half of its days. Small dots: each day. Hollow: fewer than 2 days. Touch to read.");
        check("note of a year", Trends.note(Trends.STEPS, Trends.YEARS).contains("fewer than 60 days"));
        eq("group of each tab", "" + Trends.groupOfTab(0) + Trends.groupOfTab(1) + Trends.groupOfTab(2) + Trends.groupOfTab(3) + Trends.groupOfTab(4) + Trends.groupOfTab(5), "001234");
    }

    /** Today's steps and screen time are left out (the day is not over), the night that ended this morning counts. */
    static void today() {
        LocalDate today = LocalDate.parse("2026-05-20");
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        d.add(new Trends.Day(today.minusDays(1)).set(Trends.STEPS, 9000, Trends.RING).set(Trends.ASLEEP, 400, Trends.RING).set(Trends.SCREEN, 100, Trends.PHONE));
        d.add(new Trends.Day(today).set(Trends.STEPS, 1000, Trends.RING).set(Trends.ASLEEP, 420, Trends.RING).set(Trends.SCREEN, 20, Trends.PHONE));
        eq("today's steps left out", Trends.of(d, Trends.STEPS, Trends.MONTHS, today).buckets.get(0).n, 1);
        eq("today's screen time left out", Trends.of(d, Trends.SCREEN, Trends.MONTHS, today).buckets.get(0).n, 1);
        eq("this morning's night counts", Trends.of(d, Trends.ASLEEP, Trends.MONTHS, today).buckets.get(0).n, 2);
        check("a day after today's not finished", !Trends.of(d, Trends.STEPS, Trends.MONTHS, today.minusDays(1)).buckets.isEmpty() == false);
    }

    /** Wake ups say which detail level counted them; a mix of rules says so. */
    static void wakeUps() {
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        for (int i = 0; i < 4; i++) {
            Trends.Day x = day("2026-05-0" + (i + 1), Trends.WAKE_UPS, i);
            x.detail = StageFilter.BALANCED;
            d.add(x);
        }
        eq("one level", Trends.of(d, Trends.WAKE_UPS, Trends.MONTHS, LocalDate.parse("2026-06-01")).detail, StageFilter.BALANCED);
        Trends.Day calm = day("2026-05-09", Trends.WAKE_UPS, 1);
        calm.detail = StageFilter.CALM;
        d.add(calm);
        eq("a mix of rules", Trends.of(d, Trends.WAKE_UPS, Trends.MONTHS, LocalDate.parse("2026-06-01")).detail, -1);
        Trends.Day unknown = day("2026-05-10", Trends.WAKE_UPS, 1);
        List<Trends.Day> u = new ArrayList<Trends.Day>();
        u.add(unknown);
        eq("a night without a level counts as Detailed", Trends.of(u, Trends.WAKE_UPS, Trends.MONTHS, LocalDate.parse("2026-06-01")).detail, StageFilter.DETAILED);
        check("wake ups line in the explanation", Trends.explain(Trends.WAKE_UPS, -1).contains(WakeUps.averageLine(-1)));
        // issue #459: a night by hand has no stages, so no detail level; Calm ring nights (2 min, Detailed keeps 1 min) with
        // one are not "mixed"
        List<Trends.Day> withHand = new ArrayList<Trends.Day>();
        for (int i = 0; i < 4; i++) {
            Trends.Day x = day("2026-05-0" + (i + 1), Trends.WAKE_UPS, i);
            x.detail = StageFilter.CALM;
            withHand.add(x);
        }
        withHand.add(1, new Trends.Day(LocalDate.parse("2026-05-07")).set(Trends.WAKE_UPS, 2, Trends.HAND));
        Trends.View wh = Trends.of(withHand, Trends.WAKE_UPS, Trends.MONTHS, LocalDate.parse("2026-06-01"));
        eq("#459 Calm ring nights and a night by hand: Calm, not mixed", wh.detail, StageFilter.CALM);
        eq("#459 the night by hand's wake ups still count", wh.buckets.get(0).n, 5);
        List<Trends.Day> firstHand = new ArrayList<Trends.Day>(withHand);
        firstHand.add(0, new Trends.Day(LocalDate.parse("2026-04-30")).set(Trends.WAKE_UPS, 1, Trends.HAND));
        eq("#459 a night by hand first: still the ring nights' level", Trends.of(firstHand, Trends.WAKE_UPS, Trends.MONTHS, LocalDate.parse("2026-06-01")).detail,
                StageFilter.CALM);
        for (Trends.Day x : withHand) if (x.src[Trends.WAKE_UPS] == Trends.RING) x.detail = StageFilter.BALANCED;
        firstHand.add(0, new Trends.Day(LocalDate.parse("2026-04-29")).set(Trends.WAKE_UPS, 1, Trends.HAND));
        eq("#459 Balanced ring nights after nights by hand: named Balanced, not Detailed", Trends.of(firstHand, Trends.WAKE_UPS, Trends.MONTHS,
                LocalDate.parse("2026-06-01")).detail, StageFilter.BALANCED);
        List<Trends.Day> onlyHand = new ArrayList<Trends.Day>();
        onlyHand.add(new Trends.Day(LocalDate.parse("2026-05-07")).set(Trends.WAKE_UPS, 2, Trends.HAND));
        eq("#459 only nights by hand: the standard Detailed", Trends.of(onlyHand, Trends.WAKE_UPS, Trends.MONTHS, LocalDate.parse("2026-06-01")).detail,
                StageFilter.DETAILED);
    }

    /** Days of a month with {@code base} plus noise (each day of [from, to]). */
    static void month(List<Trends.Day> d, LocalDate from, LocalDate to, int m, double base, double noise, Random r) {
        for (LocalDate x = from; !x.isAfter(to); x = x.plusDays(1)) d.add(new Trends.Day(x).set(m, base + (r.nextDouble() * 2 - 1) * noise, Trends.RING));
    }

    /** This month against the last: a known difference is found with a range on one side, none gives "about the same". */
    static void compare() {
        LocalDate today = LocalDate.parse("2026-11-29");
        Random r = new Random(1);
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        month(d, LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31"), Trends.ASLEEP, 420, 20, r);
        month(d, LocalDate.parse("2026-11-01"), today, Trends.ASLEEP, 445, 20, r);
        Trends.Compare c = Trends.compare(d, Trends.ASLEEP, today, L);
        t(c.text);
        check("known difference found: " + c.text, c.enough && c.diff > 18 && c.diff < 32 && c.lo > 0 && c.hi > c.lo);
        check("known difference: range on one side, no 'about the same': " + c.text, c.text.startsWith("This month you sleep 2") && c.text.contains("min longer on average than in October (")
                && !c.text.contains("could be") && c.text.endsWith("min longer)."));
        check("today left out of this month", Math.abs(c.diff - Trends.compare(d.subList(0, d.size() - 1), Trends.ASLEEP, today, L).diff) < 1e-12);
        eq("the same history gives the same sentence (seeded)", Trends.compare(d, Trends.ASLEEP, today, L).text, c.text);
        List<Trends.Day> same = new ArrayList<Trends.Day>();
        Random r2 = new Random(2);
        month(same, LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31"), Trends.ASLEEP, 420, 60, r2);
        month(same, LocalDate.parse("2026-11-01"), today, Trends.ASLEEP, 420, 60, r2);
        Trends.Compare s = Trends.compare(same, Trends.ASLEEP, today, L);
        t(s.text);
        check("no difference: the range crosses zero: " + s.text, s.enough && s.lo < 0 && s.hi > 0 && s.text.contains("(could be ") && s.text.endsWith("), so about the same."));
        // an honest 90 % range: over 300 made up histories without a change, at most about one in ten shows one
        int alarms = 0, found = 0;
        for (int k = 0; k < 300; k++) {
            Random rk = new Random(1000 + k);
            List<Trends.Day> x = new ArrayList<Trends.Day>(), y = new ArrayList<Trends.Day>();
            month(x, LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31"), Trends.ASLEEP, 420, 60, rk);
            month(x, LocalDate.parse("2026-11-01"), today, Trends.ASLEEP, 420, 60, rk);
            month(y, LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31"), Trends.ASLEEP, 420, 60, rk);
            month(y, LocalDate.parse("2026-11-01"), today, Trends.ASLEEP, 450, 60, rk);
            Trends.Compare cx = Trends.compare(x, Trends.ASLEEP, today, L), cy = Trends.compare(y, Trends.ASLEEP, today, L);
            if (cx.lo > 0 || cx.hi < 0) alarms++;
            if (cy.lo > 0) found++;
        }
        System.out.println("  trends: no change shown as one in " + alarms + " of 300, a 30 min change found in " + found + " of 300");
        check("no change: at most 1 in 10 says there is one (" + alarms + " of 300)", alarms <= 30);
        check("a 30 min change in noisy nights: found in most months (" + found + " of 300)", found >= 150);
        // 7, 10 and 21 days this month
        for (int days : new int[] {7, 10, 21}) {
            LocalDate tday = LocalDate.parse("2026-11-01").plusDays(days);
            List<Trends.Day> part = new ArrayList<Trends.Day>();
            for (Trends.Day x : d) if (x.date.isBefore(tday)) part.add(x);
            Trends.Compare p = Trends.compare(part, Trends.ASLEEP, tday, L);
            if (days < 21) eq(days + " days this month: too few", p.text, Trends.TOO_FEW_NOW);
            else check("21 days this month: three whole weeks compare: " + p.text, p.enough && p.diff > 10);
        }
        eq("the first of the month: nothing this month yet", Trends.compare(d, Trends.ASLEEP, LocalDate.parse("2026-11-01"), L).text, Trends.TOO_FEW_NOW);
        // last month with too few days
        List<Trends.Day> few = new ArrayList<Trends.Day>();
        for (Trends.Day x : d) if (!x.date.isBefore(LocalDate.parse("2026-10-20"))) few.add(x);
        eq("last month too few", t(Trends.compare(few, Trends.ASLEEP, today, L).text), "Too few days in October to compare.");
        // three whole weeks but each with a single night: under 7 days
        List<Trends.Day> sparse = new ArrayList<Trends.Day>();
        for (Trends.Day x : d) if (x.date.getMonthValue() == 10 || x.date.getDayOfMonth() % 7 == 1) sparse.add(x);
        eq("whole weeks but under 7 days", Trends.compare(sparse, Trends.ASLEEP, today, L).text, Trends.TOO_FEW_NOW);
    }

    /** The other kinds: clock times, the spread, the median, a lower value and a difference that rounds to nothing. */
    static void compareKinds() {
        LocalDate today = LocalDate.parse("2026-11-25");
        Random r = new Random(3);
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        // bedtimes around midnight, this month 40 minutes later; wake times the same
        for (LocalDate x = LocalDate.parse("2026-10-01"); x.isBefore(today); x = x.plusDays(1)) {
            boolean now = x.getMonthValue() == 11;
            double bed = ((now ? 20 : 1420) + r.nextGaussian() * (now ? 40 : 10) + 1440) % 1440;
            Trends.Day y = new Trends.Day(x).set(Trends.BEDTIME, bed, Trends.RING).set(Trends.WAKE, 420 + r.nextGaussian() * 5, Trends.RING)
                    .set(Trends.SCREEN, (now ? 90 : 150) + r.nextInt(30), Trends.PHONE).set(Trends.RHR, 55, Trends.RING)
                    .set(Trends.WAKE_UPS, now ? 2 : 1, Trends.RING);
            for (int m : new int[] {Trends.SLEEP_SCORE, Trends.READINESS, Trends.HRV, Trends.TEMP, Trends.STEPS, Trends.KCAL}) {
                y.set(m, (now ? 1.1 : 1.0) * (m == Trends.TEMP ? 0.2 : 50) + r.nextGaussian() * (m == Trends.TEMP ? 0.01 : 1), Trends.RING);
            }
            d.add(y);
        }
        Trends.Compare bed = Trends.compare(d, Trends.BEDTIME, today, L);
        check("bedtime across midnight: about 40 min later, not hours: " + t(bed.text), bed.diff > 25 && bed.diff < 55 && bed.text.contains("later on average"));
        Trends.Compare reg = Trends.compare(d, Trends.REGULARITY, today, L);
        check("regularity: bedtimes vary more: " + t(reg.text), reg.diff > 15 && reg.text.startsWith("This month your bedtimes vary ") && reg.text.contains(" more than in October"));
        Trends.Compare scr = Trends.compare(d, Trends.SCREEN, today, L);
        check("screen time: shorter on a typical day: " + t(scr.text), scr.diff < -40 && scr.text.contains("shorter on a typical day than in October") && !scr.text.contains("could be"));
        Trends.Compare rhr = Trends.compare(d, Trends.RHR, today, L);
        eq("no difference at all", t(rhr.text), "This month your resting heart rate is about the same on average as in October (could be the same to the same), so about the same.");
        Trends.Compare wu = Trends.compare(d, Trends.WAKE_UPS, today, L);
        check("wake ups: " + t(wu.text), wu.text.startsWith("This month you have 1.0 wake ups a night more on average"));
        for (int m : new int[] {Trends.SLEEP_SCORE, Trends.READINESS, Trends.HRV, Trends.TEMP, Trends.STEPS, Trends.KCAL, Trends.WAKE}) {
            Trends.Compare c = Trends.compare(d, m, today, L);
            check(Trends.NAMES[m] + ": " + t(c.text), c.enough && c.text.startsWith("This month "));
        }
        eq("an hour or more in hours", Trends.amount(Trends.ASLEEP, -75, L), "1h 15m");
        eq("one point", Trends.amount(Trends.SLEEP_SCORE, 1.2, L), "1 point");
        eq("negative range on one side", t(Trends.sentence(Trends.ASLEEP, -30, -45, -12, "October", L)),
                "This month you sleep 30 min shorter on average than in October (12 min to 45 min shorter).");
        eq("range from the same", t(Trends.sentence(Trends.STEPS, 500, 0.2, 900, "October", L)),
                "This month you walk 500 steps a day more on average than in October (could be the same to 900 steps a day more), so about the same.");
    }

    /**
     * Review of #413: one full sentence pinned as the person reads it (with its range), the degrees of freedom from whole
     * weeks with a value only, and wake ups not compared across two stage detail levels.
     */
    static void compareMore() {
        LocalDate today = LocalDate.parse("2026-11-29");
        Random r = new Random(1);
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        month(d, LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31"), Trends.ASLEEP, 420, 20, r);
        month(d, LocalDate.parse("2026-11-01"), today, Trends.ASLEEP, 445, 20, r);
        eq("the sentence as the card shows it", t(Trends.compare(d, Trends.ASLEEP, today, L).text), PINNED);
        // October with an empty second week and nothing from the 29th: three whole weeks with values, not five blocks
        List<Trends.Day> gap = new ArrayList<Trends.Day>();
        for (Trends.Day x : d) {
            int dom = x.date.getDayOfMonth();
            if (x.date.getMonthValue() == 10 && (dom >= 8 && dom <= 14 || dom >= 29)) continue;
            gap.add(x);
        }
        Trends.Compare g = Trends.compare(gap, Trends.ASLEEP, today, L);
        eq("an empty week and a month's last days are no week of their own", g.weeks, 3);
        eq("a full month: four whole weeks", Trends.compare(d, Trends.ASLEEP, today, L).weeks, 4);
        eq("not compared: no weeks", Trends.compare(d, Trends.ASLEEP, LocalDate.parse("2026-11-01"), L).weeks, 0);
        // wake ups: last month Detailed, this month Calm (keeps fewer short wake ups): a setting, not sleep, changed
        List<Trends.Day> w = new ArrayList<Trends.Day>();
        for (LocalDate x = LocalDate.parse("2026-10-01"); x.isBefore(today); x = x.plusDays(1)) {
            Trends.Day y = new Trends.Day(x).set(Trends.WAKE_UPS, x.getMonthValue() == 11 ? 1 : 3, Trends.RING);
            y.detail = x.getMonthValue() == 11 ? StageFilter.CALM : StageFilter.DETAILED;
            w.add(y);
        }
        Trends.Compare mixed = Trends.compare(w, Trends.WAKE_UPS, today, L);
        eq("wake ups at two detail levels: not compared", t(mixed.text), Trends.MIXED_DETAIL);
        check("wake ups at two detail levels: no numbers", !mixed.enough && Double.isNaN(mixed.diff));
        for (Trends.Day y : w) y.detail = StageFilter.CALM;
        check("wake ups at one level: compared", Trends.compare(w, Trends.WAKE_UPS, today, L).enough);
        // issue #459: a few nights by hand (no detail level) among the Calm ring nights do not stop the comparison (a copy, w
        // stays as it is for the checks below)
        List<Trends.Day> wHand = new ArrayList<Trends.Day>();
        for (Trends.Day y : w) {
            boolean hand = y.date.getDayOfMonth() % 9 == 0;
            Trends.Day c = new Trends.Day(y.date).set(Trends.WAKE_UPS, hand ? 2 : y.v[Trends.WAKE_UPS], hand ? Trends.HAND : Trends.RING);
            c.detail = hand ? -1 : y.detail;
            wHand.add(c);
        }
        check("#459 wake ups at one level with nights by hand: compared", Trends.compare(wHand, Trends.WAKE_UPS, today, L).enough);
        for (Trends.Day y : w) y.detail = -1;
        check("wake ups without a level (as Detailed): compared", Trends.compare(w, Trends.WAKE_UPS, today, L).enough);
    }

    /** Review of #413: the demo's made up year note shows only with enough history, never above "Trends need at least two months". */
    static void demoNote() {
        String src;
        try {
            src = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ui/TrendsActivity.java")), "UTF-8");
        } catch (java.io.IOException e) {
            check("TrendsActivity.java readable: " + e, false);
            return;
        }
        int tooShort = src.indexOf("Trends.tooShort("), note = src.indexOf("Explain.TRENDS_DEMO");
        int show = src.indexOf("void show(");
        check("the demo note is built only in show(), after the too short page", tooShort > 0 && show > tooShort && note > show
                && src.indexOf("Explain.TRENDS_DEMO", note + 1) < 0);
    }

    /** Issue #459: the page's stamp holds every field of the devices (the age goes into a night by hand's score). */
    static void stampDevices() {
        String src;
        try {
            src = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ui/TrendsActivity.java")), "UTF-8");
        } catch (java.io.IOException e) {
            check("TrendsActivity.java readable: " + e, false);
            return;
        }
        int at = src.indexOf("l.stamp = TrendDays.stamp(db)"), end = at < 0 ? -1 : src.indexOf(';', at);
        String stamp = end < 0 ? "" : src.substring(at, end);
        check("#459 the Trends stamp holds every field of the devices (dev.key(), the age too): " + stamp, stamp.contains("dev.key()") && !stamp.contains("dev.main"));
    }

    /** The comparison sentence of {@link #compareMore}'s history, word for word. */
    static final String PINNED = "This month you sleep 23 min longer on average than in October (16 min to 30 min longer).";

    static void enough() {
        LocalDate today = LocalDate.parse("2026-11-18");
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        for (int i = 0; i < 23; i++) d.add(day(today.minusDays(22 - i).toString(), Trends.STEPS, 1000));
        check("23 days: not enough", !Trends.enough(d, today));
        eq("23 days so far", Trends.daysSoFar(d, today), 23);
        eq("too short text", t(Trends.tooShort(23)), "Trends need at least two months. You have 23 days so far.");
        eq("one day", t(Trends.tooShort(1)), "Trends need at least two months. You have 1 day so far.");
        eq("no days", t(Trends.tooShort(0)), "Trends need at least two months. You have no days with data yet.");
        eq("nothing: 0 days", Trends.daysSoFar(new ArrayList<Trends.Day>(), today), 0);
        d.add(new Trends.Day(today.minusMonths(3)));
        check("a day without any value does not count", !Trends.enough(d, today));
        d.add(day(today.minusMonths(2).toString(), Trends.SLEEP_SCORE, 80));
        check("two calendar months: enough", Trends.enough(d, today));
        eq("days so far from the first value", Trends.daysSoFar(d, today), 62);
    }

    /** Three years of days, every measure and period grouped again, well under a second (a chip change). */
    static void speed() {
        Random r = new Random(9);
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        LocalDate s = LocalDate.parse("2023-11-18");
        for (int i = 0; i < 3 * 365; i++) {
            Trends.Day x = new Trends.Day(s.plusDays(i));
            for (int m = 0; m < Trends.COUNT; m++) x.set(m, 100 + r.nextInt(300), Trends.RING);
            d.add(x);
        }
        long t0 = System.nanoTime();
        int buckets = 0;
        for (int m = 0; m < Trends.COUNT; m++) for (int p = 0; p < 3; p++) buckets += Trends.of(d, m, p, LocalDate.parse("2026-11-18")).buckets.size();
        for (int m = 0; m < Trends.COUNT; m++) Trends.compare(d, m, LocalDate.parse("2026-11-18"), L);
        double ms = (System.nanoTime() - t0) / 1e6;
        System.out.printf("  trends: every measure and period of 3 years grouped and compared in %.0f ms (%d periods)%n", ms, buckets);
        check("3 years regrouped quickly (" + Math.round(ms) + " ms)", ms < 3000);
    }

    // ------------------------------------------------------------------ phase 3: cycle, period length and life factors

    /** The period tracker's estimate from periods of 5 days starting on {@code starts}, on {@code today}. */
    static Cycles cyclesOf(LocalDate today, String... starts) {
        Map<LocalDate, Integer> f = new TreeMap<LocalDate, Integer>();
        for (String s : starts) for (int k = 0; k < 5; k++) f.put(LocalDate.parse(s).plusDays(k), Cycles.MEDIUM);
        return Cycles.of(f, new ArrayList<LocalDate>(), today);
    }

    /** Ten periods: cycles of 29 days, one across New Year, two in one March, one of 64 days the tracker leaves out. */
    static final String[] STARTS = {"2025-10-01", "2025-10-30", "2025-11-28", "2025-12-27", "2026-01-25", "2026-03-01", "2026-03-28",
        "2026-04-28", "2026-07-01", "2026-07-30"};
    static final LocalDate CYCLE_TODAY = LocalDate.parse("2026-08-10");

    /** Cycle length: one value per cycle, filed by the period it started in; a left out one hollow and not in the mean. */
    static void cycleLength() {
        Cycles c = cyclesOf(CYCLE_TODAY, STARTS);
        eq("ten periods, nine cycles", c.cycles.size(), 9);
        int out = 0;
        for (Cycles.Cycle x : c.cycles) if (x.leftOut) out++;
        eq("the tracker leaves one cycle out (64 days)", out, 1);
        Trends.View m = Trends.cycles(c.cycles, Trends.MONTHS, CYCLE_TODAY);
        eq("cycle months: October 2025 to today's August 2026 (the axis runs to today, as the other measures')", m.buckets.size(), 11);
        check("August 2026, no cycle started yet: a gap at the end", m.buckets.get(10).n == 0 && Double.isNaN(m.buckets.get(10).value)
                && m.buckets.get(10).start.equals(LocalDate.parse("2026-08-01")));
        eq("every cycle a small dot", m.dayDates.size(), 9);
        int dec = m.indexOf(LocalDate.parse("2025-12-01")), jan = m.indexOf(LocalDate.parse("2026-01-01"));
        near("a cycle across New Year is filed under December, the month it started", m.buckets.get(dec).value, 29, 1e-9);
        eq("its readout", t(Trends.readout(m, dec, L)), "December 2025: cycle of 29 days, started 27 December");
        near("January's own cycle", m.buckets.get(jan).value, 35, 1e-9);
        int feb = m.indexOf(LocalDate.parse("2026-02-01"));
        check("a month without a cycle start is a gap", Double.isNaN(m.buckets.get(feb).value) && m.buckets.get(feb).n == 0);
        eq("a gap's readout", t(Trends.readout(m, feb, L)), "February 2026: no cycle started");
        int mar = m.indexOf(LocalDate.parse("2026-03-01"));
        near("two cycles in one month: their mean", m.buckets.get(mar).value, 29, 1e-9);
        eq("two cycles' readout", t(Trends.readout(m, mar, L)), "March 2026: 2 cycles, 27 and 31 days, 29 on average");
        check("two cycles: no band (under 4)", Double.isNaN(m.buckets.get(mar).lo) && Double.isNaN(m.buckets.get(mar).hi));
        int apr = m.indexOf(LocalDate.parse("2026-04-01"));
        Trends.Bucket a = m.buckets.get(apr);
        check("a left out cycle alone: a hollow dot at its length", a.hollow && Math.abs(a.value - 64) < 1e-9);
        eq("its readout says so", t(Trends.readout(m, apr, L)), "April 2026: cycle of 64 days, started 28 April, left out of your averages");
        int hollowDots = 0;
        for (int i = 0; i < m.dayDates.size(); i++) if (m.dayHollow.get(i)) {
            hollowDots++;
            check("the hollow small dot is the left out cycle", m.dayDates.get(i).equals(LocalDate.parse("2026-04-28")) && m.dayValues.get(i) == 64);
        }
        eq("one hollow small dot, one flag per small dot", hollowDots + "/" + m.dayHollow.size(), "1/9");
        eq("the chart's bubble", Trends.tip(m, mar, L), "March 2026\n29 days");
        eq("the bubble of a gap", Trends.tip(m, feb, L), "February 2026\nnone");
        Trends.View y = Trends.cycles(c.cycles, Trends.YEARS, CYCLE_TODAY);
        eq("cycle years: 2025 and 2026", y.buckets.size(), 2);
        Trends.Bucket y5 = y.buckets.get(0), y6 = y.buckets.get(1);
        check("2025: four cycles of 29 days, a band with 4 or more", y5.n == 4 && Math.abs(y5.value - 29) < 1e-9 && y5.lo == 29 && y5.hi == 29);
        eq("2025's readout", t(Trends.readout(y, 0, L)), "2025: 4 cycles, 29 days on average, middle half about 29 days");
        near("2026: the left out cycle not in the mean", y6.value, (35 + 27 + 31 + 29) / 4.0, 1e-9);
        check("2026: not hollow, as it has cycles kept", !y6.hollow && y6.n == 5);
        int yh = 0;
        for (int i = 0; i < y.dayDates.size(); i++) if (y.dayHollow.get(i)) yh++;
        eq("years: the left out cycle's small dot is still hollow among the kept ones", yh, 1);
        check("2026's readout counts the one left out: " + t(Trends.readout(y, 1, L)), Trends.readout(y, 1, L).startsWith("2026: 5 cycles, 31 days on average, middle half ")
                && Trends.readout(y, 1, L).endsWith(", 1 left out of your averages"));
        Trends.View w = Trends.cycles(c.cycles, Trends.WEEKS, CYCLE_TODAY);
        int wk = w.indexOf(LocalDate.parse("2025-12-27"));
        eq("weeks: the cycle of 27 December in the week of 22 December", w.buckets.get(wk).start, LocalDate.parse("2025-12-22"));
        eq("weeks: one value", w.buckets.get(wk).n, 1);
        int n = 0;
        for (Trends.Bucket b : w.buckets) n += b.n;
        eq("weeks: every cycle once", n, 9);
        check("no cycles: an empty view", Trends.cycles(new ArrayList<Cycles.Cycle>(), Trends.MONTHS, CYCLE_TODAY).buckets.isEmpty()
                && Trends.cycles(null, Trends.MONTHS, CYCLE_TODAY).empty());
        // a period logged ahead (a day after today): the cycle ending in it does not count, nor in the line
        Cycles ahead = cyclesOf(LocalDate.parse("2026-07-20"), STARTS);
        Trends.View av = Trends.cycles(ahead.cycles, Trends.MONTHS, LocalDate.parse("2026-07-20"));
        int an = 0;
        for (Trends.Bucket b : av.buckets) an += b.n;
        eq("a cycle ending in a period logged for a later day is not counted", an, 8);
        eq("the axis still runs to today's month", av.buckets.get(av.buckets.size() - 1).start, LocalDate.parse("2026-07-01"));
        int pa = 0;
        for (Trends.Bucket b : Trends.periods(ahead.finished(), Trends.MONTHS, LocalDate.parse("2026-07-20")).buckets) pa += b.n;
        eq("nor the period logged ahead", pa, 9);
        // three left out in a year with none kept, and three cycles in a month
        List<Cycles.Cycle> few = cyclesOf(LocalDate.parse("2026-12-01"), "2026-01-01", "2026-01-11", "2026-01-21", "2026-01-31").cycles;
        Trends.View fm = Trends.cycles(few, Trends.MONTHS, LocalDate.parse("2026-02-15"));
        eq("three cycles in a month", t(Trends.readout(fm, 0, L)), "January 2026: 3 cycles, 10, 10 and 10 days, 10 on average");
        eq("the chart's text", t(Trends.note(Trends.CYCLE, Trends.MONTHS)), "Dot: the average of the cycles that started in each month. "
                + "Band: their middle half, with 4 cycles or more. Hollow: left out of your averages. Small dots: each cycle. Touch to read.");
        t(Trends.explain(Trends.CYCLE, -1));
        eq("value of a cycle", Trends.value(Trends.CYCLE, 29, L), "29 days");
        eq("value of one day", Trends.value(Trends.PERIOD_DAYS, 1, L), "1 day");
        check("no comparison of months for a cycle", !Trends.compare(new ArrayList<Trends.Day>(), Trends.CYCLE, CYCLE_TODAY, L).enough);
    }

    /** Period length: days from a period's first to its last day, filed by its start; the one still running left out. */
    static void periodLength() {
        Cycles c = cyclesOf(CYCLE_TODAY, STARTS);
        Trends.View m = Trends.periods(c.finished(), Trends.MONTHS, CYCLE_TODAY);
        eq("periods of 5 days, filed by their start", m.buckets.get(0).value, 5.0);
        eq("one period's readout", t(Trends.readout(m, m.indexOf(LocalDate.parse("2026-01-25")), L)), "January 2026: period of 5 days, started 25 January");
        eq("two periods' readout", t(Trends.readout(m, 0, L)), "October 2025: 2 periods, 5 and 5 days, 5 on average");
        int n = 0;
        for (Trends.Bucket b : m.buckets) n += b.n;
        eq("every period once (none running)", n, 10);
        // a period still running (its last day 2 days ago) counts once it ends
        Cycles run = cyclesOf(LocalDate.parse("2026-08-05"), STARTS);
        check("the newest period is running", run.running != null);
        Trends.View r = Trends.periods(run.finished(), Trends.MONTHS, LocalDate.parse("2026-08-05"));
        int k = 0;
        for (Trends.Bucket b : r.buckets) k += b.n;
        eq("the running period is not counted", k, 9);
        t(Trends.note(Trends.PERIOD_DAYS, Trends.YEARS));
        t(Trends.explain(Trends.PERIOD_DAYS, -1));
    }

    /** The line instead of this month against the last: the last 6 cycles kept, fewer, too few. */
    static void cycleLines() {
        Cycles c = cyclesOf(CYCLE_TODAY, STARTS);
        // kept: 29 29 29 29 35 27 31 29; the last six: 29 29 35 27 31 29
        double[] last = {29, 29, 35, 27, 31, 29};
        String want = "Your last 6 cycles: " + Math.round(Stats.mean(last)) + " days on average, middle half " + Math.round(Stats.percentile(last, 0.25))
                + " to " + Math.round(Stats.percentile(last, 0.75)) + " days.";
        eq("the last 6 cycles", t(Trends.cycleLine(c, CYCLE_TODAY)), want);
        eq("the last 6 periods", t(Trends.periodLine(c.finished(), CYCLE_TODAY)), "Your last 6 periods: 5 days on average, middle half about 5 days.");
        Cycles three = cyclesOf(CYCLE_TODAY, "2026-01-01", "2026-01-28", "2026-02-27", "2026-03-28");
        eq("fewer than 6: all of them, from the shortest to the longest", t(Trends.cycleLine(three, CYCLE_TODAY)), "Your 3 cycles: 29 days on average, from 27 to 30 days.");
        Cycles one = cyclesOf(CYCLE_TODAY, "2026-01-01", "2026-01-28");
        eq("one cycle: too few", t(Trends.cycleLine(one, CYCLE_TODAY)), "Too few cycles yet.");
        eq("no cycles: too few", Trends.cycleLine(null, CYCLE_TODAY), Trends.FEW_CYCLES);
        eq("one period ended: too few", t(Trends.periodLine(cyclesOf(CYCLE_TODAY, "2026-01-01").finished(), CYCLE_TODAY)), "Too few periods yet.");
        // both ends the same (code review of 1534c56): never "5 to 5 days"
        Cycles same = cyclesOf(CYCLE_TODAY, "2026-01-01", "2026-01-29", "2026-02-26", "2026-03-26");
        eq("fewer than 4, all the same length", t(Trends.cycleLine(same, CYCLE_TODAY)), "Your 3 cycles: 28 days on average, all 28 days.");
        eq("two periods of 5 days", t(Trends.periodLine(same.finished().subList(0, 2), CYCLE_TODAY)), "Your 2 periods: 5 days on average, all 5 days.");
        eq("the middle half's ends apart", Trends.half(27, 30), "27 to 30 days");
        eq("the middle half's ends the same", Trends.half(5, 5), "about 5 days");
        eq("one day", Trends.half(1, 1), "about 1 day");
        for (String s : new String[] {Trends.cycleLine(c, CYCLE_TODAY), Trends.periodLine(c.finished(), CYCLE_TODAY), Trends.cycleLine(same, CYCLE_TODAY)}) {
            check("no line says \"N to N days\": " + s, !s.matches(".* (\\d+) to \\1 days?.*"));
        }
    }

    /** Made up life log: two factors on one day, an own tag, a month without any factor, a factor before the first day, one after today. */
    static TreeMap<LocalDate, List<String>> lifeLog() {
        TreeMap<LocalDate, List<String>> d = new TreeMap<LocalDate, List<String>>();
        d.put(LocalDate.parse("2025-12-30"), Arrays.asList("alcohol"));
        d.put(LocalDate.parse("2026-01-05"), Arrays.asList("alcohol", "meditation"));
        d.put(LocalDate.parse("2026-01-10"), Arrays.asList("alcohol"));
        d.put(LocalDate.parse("2026-01-20"), Arrays.asList("own:1700000000000"));
        d.put(LocalDate.parse("2026-03-03"), Arrays.asList("meditation"));
        d.put(LocalDate.parse("2026-04-02"), Arrays.asList("alcohol"));
        d.put(LocalDate.parse("2026-04-03"), Arrays.asList("meditation"));
        d.put(LocalDate.parse("2026-04-09"), Arrays.asList("alcohol", "meditation"));
        d.put(LocalDate.parse("2026-04-20"), Arrays.asList("alcohol"));
        return d;
    }

    static final LocalDate LIFE_TODAY = LocalDate.parse("2026-04-15"), LIFE_FIRST = LocalDate.parse("2026-01-01");

    /** Days with a factor per week, month and year: days so far, a gap month, own tags, two factors a day, before the first day. */
    static void lifeCounts() {
        TreeMap<LocalDate, List<String>> d = lifeLog();
        Trends.View m = Trends.counts(d, "alcohol", "alcohol", Trends.MONTHS, LIFE_TODAY, LIFE_FIRST);
        eq("a factor before the first day starts the chart: December 2025 to April 2026", m.buckets.size(), 5);
        eq("December counts from the first logged day: 1 of 2 days", t(Trends.readout(m, 0, L)), "December 2025: alcohol on 1 of 2 days");
        eq("January: 2 of 31 days (a day with two factors counts once for each)", t(Trends.readout(m, 1, L)), "January 2026: alcohol on 2 of 31 days");
        near("January's dot", m.buckets.get(1).value, 2, 0);
        check("February without any factor logged: a gap, not 0", Double.isNaN(m.buckets.get(2).value) && !m.buckets.get(2).logged);
        eq("its readout", t(Trends.readout(m, 2, L)), "February 2026: nothing logged");
        near("March with another factor only: 0", m.buckets.get(3).value, 0, 0);
        eq("March's readout", t(Trends.readout(m, 3, L)), "March 2026: alcohol on 0 of 31 days");
        eq("this month: the days so far, today counted, a day after today not", t(Trends.readout(m, 4, L)), "April 2026: alcohol on 2 of 15 days so far");
        check("no band and no small dots for a count", Double.isNaN(m.buckets.get(1).lo) && m.dayDates.isEmpty());
        eq("the bubble", Trends.tip(m, 1, L), "January 2026\n2 of 31 days");
        eq("the bubble of a gap", Trends.tip(m, 2, L), "February 2026\nnothing logged");
        TreeMap<LocalDate, List<String>> many = new TreeMap<LocalDate, List<String>>();
        for (int k = 0; k < 2; k++) many.put(LocalDate.parse("2026-01-05").plusDays(k), Arrays.asList("alcohol"));
        for (int k = 0; k < 5; k++) many.put(LocalDate.parse("2026-02-05").plusDays(k), Arrays.asList("alcohol"));
        Trends.View mv = Trends.counts(many, "alcohol", "alcohol", Trends.MONTHS, LocalDate.parse("2026-02-20"), LIFE_FIRST);
        check("the lowest count is 2", mv.buckets.get(0).value == 2 && mv.buckets.get(1).value == 5);
        near("the chart starts at none all the same", mv.range()[0], 0, 0);
        near("its top is the highest count", mv.range()[1], 5, 0);
        Trends.View y = Trends.counts(d, "alcohol", "alcohol", Trends.YEARS, LIFE_TODAY, LIFE_FIRST);
        eq("years: 2025 from its first logged day", t(Trends.readout(y, 0, L)), "2025: alcohol on 1 of 2 days");
        eq("years: 2026 so far", t(Trends.readout(y, 1, L)), "2026: alcohol on 4 of 105 days so far");
        Trends.View w = Trends.counts(d, "alcohol", "alcohol", Trends.WEEKS, LIFE_TODAY, LIFE_FIRST);
        int n = 0;
        for (Trends.Bucket b : w.buckets) n += b.n;
        eq("weeks: every day with alcohol up to today once", n, 5);
        eq("weeks: the first week (29 Dec to 4 Jan) from 30 December", w.buckets.get(0).of, 6);
        eq("weeks: this week so far (Monday 13 to Wednesday 15 April)", w.buckets.get(w.buckets.size() - 1).of, 3);
        // hollow (code review of 1534c56): a period not counted whole, so it does not look like a drop; the numbers stay
        StringBuilder hm = new StringBuilder();
        for (Trends.Bucket b : m.buckets) hm.append(b.hollow ? 'o' : '.');
        eq("months: December from 30 December and April so far hollow, the whole ones (a gap too) not", hm.toString(), "o...o");
        check("hollow changes no number", m.buckets.get(0).n == 1 && m.buckets.get(4).n == 2 && m.buckets.get(4).value == 2);
        check("years: 2025 from 30 December and 2026 so far both hollow", y.buckets.get(0).hollow && y.buckets.get(1).hollow);
        int wh = 0;
        for (Trends.Bucket b : w.buckets) if (b.hollow) wh++;
        check("weeks: only the first and this week hollow", wh == 2 && w.buckets.get(0).hollow && w.buckets.get(w.buckets.size() - 1).hollow);
        Trends.View whole = Trends.counts(d, "alcohol", "alcohol", Trends.MONTHS, LocalDate.parse("2026-03-31"), LocalDate.parse("2025-12-01"));
        check("a first month from its first day is whole; today on the last day of a month still hollow (not over)",
                !whole.buckets.get(0).hollow && whole.buckets.get(whole.buckets.size() - 1).hollow && whole.buckets.get(whole.buckets.size() - 1).of == 31);
        Trends.View own = Trends.counts(d, "own:1700000000000", "Late dinner", Trends.MONTHS, LIFE_TODAY, LIFE_FIRST);
        eq("an own tag, its name as typed", t(Trends.readout(own, 1, L)), "January 2026: Late dinner on 1 of 31 days");
        Trends.View later = Trends.counts(d, "alcohol", "alcohol", Trends.MONTHS, LIFE_TODAY, LocalDate.parse("2025-11-20"));
        eq("an earlier first day starts the chart there", later.buckets.get(0).start, LocalDate.parse("2025-11-01"));
        eq("from the first day, 20 November", later.buckets.get(0).of, 11);
        check("a month before any log, after the first day: a gap", Double.isNaN(later.buckets.get(0).value));
        check("nothing logged and no first day: empty", Trends.counts(new TreeMap<LocalDate, List<String>>(), "alcohol", Trends.MONTHS, LIFE_TODAY, null).empty());
        eq("the factors, most days first, then the list order, own tags too",
                Trends.factors(d, Arrays.asList("meditation", "alcohol")), Arrays.asList("alcohol", "meditation", "own:1700000000000"));
        eq("a tie goes by the list order", Trends.factors(lifeLogTie(), Arrays.asList("stress", "alcohol")), Arrays.asList("stress", "alcohol"));
        eq("no log: no factors", Trends.factors(null, null), new ArrayList<String>());
        eq("a tie of keys the list does not know: by key, after the known ones", Trends.factors(lifeLogTie(), Arrays.asList("own:2")),
                Arrays.asList("alcohol", "stress"));
        TreeMap<LocalDate, List<String>> three = lifeLogTie();
        three.put(LocalDate.parse("2026-01-06"), Arrays.asList("own:2"));
        eq("a known key before unknown ones of as many days", Trends.factors(three, Arrays.asList("stress")), Arrays.asList("stress", "alcohol", "own:2"));
    }

    static TreeMap<LocalDate, List<String>> lifeLogTie() {
        TreeMap<LocalDate, List<String>> d = new TreeMap<LocalDate, List<String>>();
        d.put(LocalDate.parse("2026-01-05"), Arrays.asList("alcohol", "stress"));
        return d;
    }

    /** This month against the last for a factor, its names in a sentence, the chart's texts. */
    static void lifeTexts() {
        TreeMap<LocalDate, List<String>> d = new TreeMap<LocalDate, List<String>>();
        LocalDate oct = LocalDate.parse("2026-10-01");
        for (int k : new int[] {2, 3, 9, 16, 23, 30}) d.put(oct.plusDays(k), Arrays.asList("alcohol"));
        for (int k : new int[] {6, 13, 20}) d.put(LocalDate.parse("2026-11-01").plusDays(k), Arrays.asList("alcohol"));
        LocalDate today = LocalDate.parse("2026-11-27");
        eq("the design's sentence", t(Trends.lifeCompare(d, "alcohol", "alcohol", today, oct)),
                "This month: alcohol on 3 of 27 days so far (11 %), last month on 6 of 31 days (19 %).");
        Trends.View dm = Trends.counts(d, "alcohol", "alcohol", Trends.MONTHS, today, oct);
        check("the touch text and the line count the same days so far (today included)",
                Trends.lifeCompare(d, "alcohol", "alcohol", today, oct).contains(Trends.readout(dm, dm.buckets.size() - 1, L).replace("November 2026: alcohol ", "")));
        TreeMap<LocalDate, List<String>> l = lifeLog();
        eq("this month against a month with another factor only", t(Trends.lifeCompare(l, "alcohol", "alcohol", LIFE_TODAY, LIFE_FIRST)),
                "This month: alcohol on 2 of 15 days so far (13 %), last month on 0 of 31 days (0 %).");
        eq("last month nothing logged", t(Trends.lifeCompare(l, "alcohol", "alcohol", LocalDate.parse("2026-03-10"), LIFE_FIRST)),
                "This month: alcohol on 0 of 10 days so far (0 %), last month nothing logged.");
        eq("this month nothing logged yet", t(Trends.lifeCompare(l, "alcohol", "alcohol", LocalDate.parse("2026-02-15"), LIFE_FIRST)),
                "This month: nothing logged yet, last month alcohol on 2 of 31 days (6 %).");
        TreeMap<LocalDate, List<String>> old = new TreeMap<LocalDate, List<String>>();
        old.put(LocalDate.parse("2026-01-05"), Arrays.asList("alcohol"));
        eq("neither month", t(Trends.lifeCompare(old, "alcohol", "alcohol", LocalDate.parse("2026-03-15"), LIFE_FIRST)), "Nothing logged this month or last month.");
        // as phase 1 (code review of 1534c56): under 7 days of this month too few to compare; a tag counts once logged, today too
        eq("the 1st of a month: too few", Trends.lifeCompare(l, "alcohol", "alcohol", LocalDate.parse("2026-04-01"), LIFE_FIRST), Trends.TOO_FEW_NOW);
        eq("the 6th: too few", Trends.lifeCompare(l, "alcohol", "alcohol", LocalDate.parse("2026-04-06"), LIFE_FIRST), Trends.TOO_FEW_NOW);
        eq("the 7th (7 days so far): compared", t(Trends.lifeCompare(l, "alcohol", "alcohol", LocalDate.parse("2026-04-07"), LIFE_FIRST)),
                "This month: alcohol on 1 of 7 days so far (14 %), last month on 0 of 31 days (0 %).");
        eq("the 9th: the day logged today (9 April) counted, as in the chart", t(Trends.lifeCompare(l, "alcohol", "alcohol", LocalDate.parse("2026-04-09"), LIFE_FIRST)),
                "This month: alcohol on 2 of 9 days so far (22 %), last month on 0 of 31 days (0 %).");
        TreeMap<LocalDate, List<String>> fresh = new TreeMap<LocalDate, List<String>>();
        fresh.put(LocalDate.parse("2026-04-12"), Arrays.asList("alcohol"));
        eq("a history that starts this month: too few days of it", Trends.lifeCompare(fresh, "alcohol", "alcohol", LIFE_TODAY, LocalDate.parse("2026-04-10")),
                Trends.TOO_FEW_NOW);
        // independent review of 2268219: a history that starts today, a factor logged today, on the 15th
        TreeMap<LocalDate, List<String>> justNow = new TreeMap<LocalDate, List<String>>();
        justNow.put(LIFE_TODAY, Arrays.asList("alcohol"));
        eq("a history starting today: too few, not \"nothing logged\"", Trends.lifeCompare(justNow, "alcohol", "alcohol", LIFE_TODAY, LIFE_TODAY), Trends.TOO_FEW_NOW);
        Trends.View jm = Trends.counts(justNow, "alcohol", "alcohol", Trends.MONTHS, LIFE_TODAY, LIFE_TODAY);
        eq("its month in the chart: today's tag counted", t(Trends.readout(jm, 0, L)), "April 2026: alcohol on 1 of 1 day so far");
        check("its dot hollow, at 1", jm.buckets.get(0).hollow && jm.buckets.get(0).value == 1);
        eq("no history at all: too few", Trends.lifeCompare(new TreeMap<LocalDate, List<String>>(), "alcohol", "alcohol", LIFE_TODAY, null), Trends.TOO_FEW_NOW);
        // issue #523: as phase 1, last month needs MIN_DAYS days of history too, else it says which month has too few
        TreeMap<LocalDate, List<String>> late = new TreeMap<LocalDate, List<String>>();
        late.put(LocalDate.parse("2026-03-30"), Arrays.asList("alcohol"));
        late.put(LocalDate.parse("2026-04-05"), Arrays.asList("alcohol"));
        eq("a history from 29 March: 3 days of March, too few in March", Trends.lifeCompare(late, "alcohol", "alcohol", LocalDate.parse("2026-04-10"),
                LocalDate.parse("2026-03-29")), "Too few days in March to compare.");
        eq("a history from 25 March: exactly 7 days of March, compared", t(Trends.lifeCompare(late, "alcohol", "alcohol", LocalDate.parse("2026-04-10"),
                LocalDate.parse("2026-03-25"))), "This month: alcohol on 1 of 10 days so far (10 %), last month on 1 of 7 days (14 %).");
        eq("a fixed tag in small letters", Trends.inSentence("caffeine_late", "Caffeine late"), "caffeine late");
        eq("an own tag as typed", Trends.inSentence("own:1", "Late Dinner"), "Late Dinner");
        eq("no name", Trends.inSentence(null, null), "it");
        eq("the line under Mark days with", t(Trends.markNote("alcohol", Trends.MONTHS)),
                "Dots under the chart: each month with alcohol. Touch a month to see on how many days you logged it. They do not change any number.");
        eq("by week", t(Trends.markNote("alcohol", Trends.WEEKS)),
                "Dots under the chart: each week with alcohol. Touch a week to see on how many days you logged it. They do not change any number.");
        check("explain lines name every period, not only months", Trends.explain(Trends.CYCLE, -1).contains("week, month or year")
                && Trends.explain(Trends.PERIOD_DAYS, -1).contains("week, month or year") && Trends.explain(Trends.LIFE, -1).contains("week, month or year"));
        eq("the chart's text", t(Trends.note(Trends.LIFE, Trends.MONTHS)), "Dot: the days you logged it in each month. Hollow: only part of the month counted (this one so far, or your first). No dot: nothing logged that month. Touch to read.");
        t(Trends.explain(Trends.LIFE, -1));
        eq("a count of days", Trends.value(Trends.LIFE, 6, L), "6 days");
    }

    /** Body's cycle measures only with the tracker's cycles; the Life group is the sixth, after Screen. */
    static void measuresShown() {
        eq("Body with cycles", Arrays.toString(Trends.measures(Trends.G_BODY, true)),
                Arrays.toString(new int[] {Trends.RHR, Trends.HRV, Trends.TEMP, Trends.CYCLE, Trends.PERIOD_DAYS}));
        eq("Body without", Arrays.toString(Trends.measures(Trends.G_BODY, false)), Arrays.toString(new int[] {Trends.RHR, Trends.HRV, Trends.TEMP}));
        eq("Sleep unchanged", Trends.measures(Trends.G_SLEEP, false).length, 6);
        eq("Life after Screen", Trends.GROUP_NAMES[Trends.G_LIFE], "Life");
        eq("the Life group's measure", Trends.measures(Trends.G_LIFE, false)[0], Trends.LIFE);
        check("daily measures only below COUNT", Trends.daily(Trends.SCREEN) && !Trends.daily(Trends.CYCLE) && !Trends.daily(Trends.LIFE));
        eq("every measure named", Trends.NAMES.length, Trends.MEASURES);
    }

    /**
     * Sleep sounds, phase 2 (issue #380): Sounds and Snoring per night listened. A day without listening is a gap, never 0; a
     * quiet night listened is 0; the readout names the time listened; the chips only with a night; the measure numbers before
     * them unchanged; the axis from 0; this month against the last and a step in their own words.
     */
    static void sounds() {
        eq("phase 2: the measure numbers before stay (screens.sh's extras 13 and 14)", Trends.CYCLE * 100 + Trends.PERIOD_DAYS * 10 + Trends.LIFE - 1300 - 140, 15);
        check("phase 2: after them, daily, from 0", Trends.SOUNDS == 16 && Trends.SNORE == 17 && Trends.MEASURES == 18 && Trends.daily(Trends.SOUNDS)
                && Trends.daily(Trends.SNORE) && Trends.sound(Trends.SNORE) && !Trends.sound(Trends.LIFE) && Trends.fromZero(Trends.SNORE) && Trends.fromZero(Trends.LIFE)
                && !Trends.fromZero(Trends.ASLEEP) && Trends.night(Trends.SNORE) && Trends.night(Trends.SOUNDS));
        eq("phase 2: the chips", Trends.NAMES[Trends.SOUNDS] + ", " + Trends.NAMES[Trends.SNORE], "Sounds, Snoring");
        // March: listened every other night (odd days), snoring 0 on the 1st (quiet), else the day number; nothing in April; 4 nights in May
        List<Trends.Day> d = new ArrayList<Trends.Day>();
        LocalDate today = LocalDate.parse("2026-05-20");
        for (LocalDate x = LocalDate.parse("2026-03-01"); !x.isAfter(today); x = x.plusDays(1)) {
            Trends.Day y = new Trends.Day(x);
            y.set(Trends.ASLEEP, 420, Trends.RING);
            boolean march = x.getMonthValue() == 3 && x.getDayOfMonth() % 2 == 1, may = x.getMonthValue() == 5 && x.getDayOfMonth() <= 4;
            if (march || may) {
                y.set(Trends.SNORE, x.getDayOfMonth() == 1 ? 0 : x.getDayOfMonth(), Trends.PHONE);
                y.set(Trends.SOUNDS, x.getDayOfMonth() == 1 ? 0 : 3, Trends.PHONE);
                y.listened = x.getDayOfMonth() == 1 ? 60 : 420;
            }
            d.add(y);
        }
        check("phase 2: a night listened counts (listened)", Trends.listened(d) && !Trends.listened(new ArrayList<Trends.Day>()));
        eq("phase 2: Sleep with sounds gets Sounds and Snoring after its six", Arrays.toString(Trends.measures(Trends.G_SLEEP, false, true)),
                Arrays.toString(new int[] {Trends.ASLEEP, Trends.BEDTIME, Trends.WAKE, Trends.REGULARITY, Trends.WAKE_UPS, Trends.SLEEP_SCORE, Trends.SOUNDS, Trends.SNORE}));
        eq("phase 2: Sleep without a night listened unchanged", Arrays.toString(Trends.measures(Trends.G_SLEEP, false, false)),
                Arrays.toString(Trends.measures(Trends.G_SLEEP, false)));
        eq("phase 2: other groups never get them", Arrays.toString(Trends.measures(Trends.G_BODY, true, true)), Arrays.toString(Trends.measures(Trends.G_BODY, true)));
        Trends.View v = Trends.of(d, Trends.SNORE, Trends.MONTHS, today);
        eq("phase 2: March, April (a gap) and May", v.buckets.size(), 3);
        Trends.Bucket mar = v.buckets.get(0), apr = v.buckets.get(1), may = v.buckets.get(2);
        // March: 16 nights (1, 3, ..., 31), snoring 0 + 3 + 5 + ... + 31 = 255 minutes
        check("phase 2: only the nights listened count, a quiet one as 0", mar.n == 16 && Math.abs(mar.value - 255.0 / 16) < 1e-9);
        check("phase 2: a month without listening is a gap, never 0", apr.n == 0 && Double.isNaN(apr.value));
        check("phase 2: May's 4 nights hollow (under 7)", may.n == 4 && may.hollow);
        eq("phase 2: the readout names the time listened", t(Trends.readout(v, 0, L)),
                "March 2026: snoring 16 min a night on average, middle half 9 min to 24 min, 16 nights, listened 6h 38m a night on average");
        eq("phase 2: a gap's readout", t(Trends.readout(v, 1, L)), "April 2026: no nights");
        eq("phase 2: Sounds' readout", t(Trends.readout(Trends.of(d, Trends.SOUNDS, Trends.MONTHS, today), 2, L)),
                "May 2026: 2.3 sounds a night on average, middle half 2.3 to 3.0, only 4 nights, listened 5h 30m a night on average");
        check("phase 2: the axis starts at 0 (display only, the values stay)", v.range()[0] == 0 && mar.value > 0);
        int small = 0;
        for (double x : v.dayValues) small++;
        eq("phase 2: a small dot for each night listened, none for the others", small, 20);
        eq("phase 2: values with their units", Trends.value(Trends.SNORE, 12.4, L) + " / " + Trends.value(Trends.SNORE, 75, L) + " / "
                + Trends.value(Trends.SOUNDS, 4.2, L), "12 min / 1h 15m / 4.2");
        eq("phase 2: a night's dot reads the minutes", t(Trends.tip(v, 0, L)), "March 2026\n16 min");
        // this month against the last, and a step, in their own words
        eq("phase 2: the snoring sentence, on one side", t(Trends.sentence(Trends.SNORE, 6, 2, 10, "October", L)),
                "This month you snore 6 min more on average than in October (2 min to 10 min more).");
        eq("phase 2: the snoring sentence, across zero", t(Trends.sentence(Trends.SNORE, -3, -9, 3, "October", L)),
                "This month you snore 3 min less on average than in October (could be 9 min less to 3 min more), so about the same.");
        eq("phase 2: the sounds sentence", t(Trends.sentence(Trends.SOUNDS, 1.2, -0.4, 2.8, "October", L)),
                "This month you have 1.2 sounds a night more on average than in October (could be 0.4 sounds a night fewer to 2.8 sounds a night more), so about the same.");
        // compared on made up months: listened every night but Sundays, 10 more minutes in the second
        List<Trends.Day> two = new ArrayList<Trends.Day>();
        Random r = new Random(380);
        LocalDate cmpToday = LocalDate.parse("2026-11-29");
        for (LocalDate x = LocalDate.parse("2026-10-01"); x.isBefore(cmpToday); x = x.plusDays(1)) {
            Trends.Day y = new Trends.Day(x);
            if (x.getDayOfWeek() != java.time.DayOfWeek.SUNDAY) {
                y.set(Trends.SNORE, Math.max(0, 15 + (x.getMonthValue() == 11 ? 10 : 0) + r.nextGaussian() * 3), Trends.PHONE);
                y.listened = 420;
            }
            two.add(y);
        }
        Trends.Compare c = Trends.compare(two, Trends.SNORE, cmpToday, L);
        check("phase 2: this month against the last finds 10 more minutes: " + t(c.text), c.enough && c.diff > 8 && c.diff < 12 && c.lo > 0
                && c.text.startsWith("This month you snore 1") && c.text.contains(" min more on average than in October ("));
        check("phase 2: Sundays (not listened) are not zero: the mean of 15 minutes holds", Math.abs(Trends.of(two, Trends.SNORE, Trends.MONTHS, cmpToday).buckets.get(0).value - 15) < 1.5);
        TEXTS.add(Trends.explain(Trends.SOUNDS, 0));
        TEXTS.add(Trends.explain(Trends.SNORE, 0));
        check("phase 2: the lines say a night without listening is no zero", Trends.explain(Trends.SOUNDS, 0).contains("left out, not zero")
                && Trends.explain(Trends.SNORE, 0).contains("left out, not zero") && Trends.explain(Trends.SNORE, 0).endsWith("Not a test for sleep apnea."));
        TEXTS.add(Trends.note(Trends.SNORE, Trends.MONTHS));
        eq("phase 2: the note under the chart counts nights", Trends.note(Trends.SNORE, Trends.MONTHS),
                "Dot: the average of each month. Band: the middle half of its nights. Small dots: each night. Hollow: fewer than 7 nights. Touch to read.");
    }

    /** Every text: plain, no dashes as punctuation. */
    static void plain() {
        for (String n : Trends.NAMES) TEXTS.add(n);
        for (String n : Trends.GROUP_NAMES) TEXTS.add(n);
        for (String n : Trends.PERIOD_NAMES) TEXTS.add(n);
        TEXTS.add(Trends.TOO_FEW_NOW);
        for (String x : new String[] {app.openring.ui.Explain.TRENDS, app.openring.ui.Explain.TRENDS_CARD, app.openring.ui.Explain.TRENDS_CARD_TITLE,
            app.openring.ui.Explain.TRENDS_LINK, app.openring.ui.Explain.TRENDS_COMPARE, app.openring.ui.Explain.TRENDS_COMPARE_CAPTION,
            app.openring.ui.Explain.TRENDS_DEMO, app.openring.ui.Explain.TRENDS_FAILED, app.openring.ui.Explain.TRENDS_CYCLES_CAPTION,
            app.openring.ui.Explain.TRENDS_PERIODS_CAPTION, app.openring.ui.Explain.TRENDS_CYCLES_NOTE, app.openring.ui.Explain.TRENDS_LIFE_COMPARE,
            app.openring.ui.Explain.TRENDS_PERIODS_NOTE,
            app.openring.ui.Explain.TRENDS_MARK, app.openring.ui.Explain.TRENDS_MARK_NONE}) TEXTS.add(x);
        boolean ok = true;
        for (String x : TEXTS) {
            if (x.contains(" - ") || x.contains("–") || x.contains("—") || x.contains(" -") && !x.contains(" -0")) {
                ok = false;
                System.out.println("  dash in: " + x);
            }
        }
        check("trends texts use no dashes as punctuation (" + TEXTS.size() + " texts)", ok);
    }
}
