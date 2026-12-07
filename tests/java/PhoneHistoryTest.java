import app.openring.core.DeviceHistory;
import app.openring.core.DeviceScores;
import app.openring.core.MainDevice;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * The phone's days in {@code core/DeviceHistory} (issue #329, phase 1b; code health): each day takes only the phone's counted
 * intervals that reach into it, and comes out bit for bit as when it went through every interval of the history. Three years
 * of made up intervals with odd rows (out of order, overlapping, of no or negative length, one over several days, across
 * midnight and the clock changes, gaps of days); the days against a fingerprint taken on dev before the change and against
 * {@link DeviceScores#of} with every interval, the lookup against the old test on many windows, and the time of three years.
 * Made up data only. Run with tests/run_tests.sh.
 */
public class PhoneHistoryTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    static void check(String name, boolean ok, Object detail) {
        if (!ok) System.out.println("  " + detail);
        check(name, ok);
    }

    static final ZoneId Z = ZoneId.of("Europe/Zurich");
    static final LocalDate LAST = LocalDate.of(2026, 11, 30);
    static final int YEARS_DAYS = 3 * 365;

    /** About an interval an hour for three years, with every odd row the phone's log can have; seeded. */
    static List<double[]> intervals(long seed, LocalDate last, int days) {
        Random r = new Random(seed);
        List<double[]> out = new ArrayList<double[]>();
        LocalDate first = last.minusDays(days + DeviceScores.DAYS + DeviceHistory.DEBT_BACK);
        double t = first.atStartOfDay(Z).toEpochSecond();
        double end = last.plusDays(2).atStartOfDay(Z).toEpochSecond();
        while (t < end) {
            int kind = r.nextInt(100);
            double len = 3600 + r.nextGaussian() * 300;
            double steps = Math.max(0, 400 + r.nextGaussian() * 350);
            if (r.nextInt(400) == 0) {
                t += 86400.0 * (1 + r.nextInt(3)); // the phone was off for days
                continue;
            }
            if (kind < 5) out.add(new double[] {t, t, 50 + r.nextInt(50)}); // no length: counts where it starts
            else if (kind < 6) out.add(new double[] {t, t - 600, 30}); // stop before start
            else if (kind < 8) out.add(new double[] {t - 1800, t + len, steps}); // overlaps the one before
            else if (kind < 9) {
                out.add(new double[] {t, t + 3 * 86400 + 1234.5, 9000}); // after a restart: one reading over three days
            } else out.add(new double[] {t, t + len, steps});
            t += len + (r.nextInt(10) == 0 ? r.nextInt(7200) : 0);
        }
        // not in time order: some rows swapped far apart, as rows read back from two sources
        for (int i = 0; i < out.size() / 50; i++) {
            int a = r.nextInt(out.size()), b = r.nextInt(out.size());
            double[] x = out.get(a);
            out.set(a, out.get(b));
            out.set(b, x);
        }
        // fractions of a second and an interval right on a midnight
        double mid = last.minusDays(10).atStartOfDay(Z).toEpochSecond();
        out.add(new double[] {mid - 0.25, mid + 0.25, 77});
        out.add(new double[] {mid, mid + 900, 55});
        out.add(new double[] {mid - 900, mid, 44});
        return out;
    }

    /** Every number of each day of a phone history. */
    static String text(DeviceHistory h) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < h.size(); k++) {
            LocalDate d = h.first.plusDays(k);
            b.append(d).append(':').append(WatchTest.dsText(h.result(d))).append('|').append(Double.doubleToLongBits(h.steps[k])).append('|')
                    .append(Double.doubleToLongBits(h.activity[k])).append('|').append(Double.doubleToLongBits(h.wornMin[k])).append('|')
                    .append(Double.doubleToLongBits(h.sleep[k])).append('|').append(Double.doubleToLongBits(h.readiness[k])).append('\n');
        }
        return b.toString();
    }

    /** Taken on dev before the change (9f923fe), with every interval for every day. */
    static final String FINGERPRINT = "16a1d51b6e6fa403a726a653ec5554ce573c0c8999177c5260e8f0cd6150425b";

    public static void main(String[] args) throws Exception {
        List<double[]> rows = intervals(329, LAST, YEARS_DAYS);
        MainDevice.Phone all = new MainDevice.Phone();
        all.intervals.addAll(rows);
        LocalDate first = LAST.minusDays(YEARS_DAYS - 1);

        long t0 = System.nanoTime();
        DeviceHistory h = DeviceHistory.of(MainDevice.PHONE, first, LAST, Z, null, all, 9000, 41);
        double ms = (System.nanoTime() - t0) / 1e6;
        String text = text(h);
        String sha = WatchTest.sha(text);
        System.out.println("  phone history of " + h.size() + " days, " + rows.size() + " intervals: " + Math.round(ms) + " ms, " + sha);
        check("phone history: three years of days are bit for bit as before (fingerprint from dev)", sha.equals(FINGERPRINT), sha);
        int withSteps = 0, notCounted = 0;
        for (int k = 0; k < h.size(); k++) {
            if (h.steps[k] > 0) withSteps++;
            if (h.wornMin[k] == 0) notCounted++;
        }
        check("phone history: the made up history has days with steps and days the phone counted nothing", withSteps > 500 && notCounted > 5,
                withSteps + " and " + notCounted);

        // against the dial's own path with every interval: every 20th day, the clock change days and the days around them
        List<LocalDate> some = new ArrayList<LocalDate>();
        for (int k = 0; k < h.size(); k += 20) some.add(first.plusDays(k));
        for (LocalDate d = first; !d.isAfter(LAST); d = d.plusDays(1)) {
            boolean change = Z.getRules().getOffset(d.atStartOfDay(Z).toInstant()) != Z.getRules().getOffset(d.plusDays(1).atStartOfDay(Z).toInstant());
            if (change) for (int x = -1; x <= 1; x++) some.add(d.plusDays(x));
        }
        some.add(LAST);
        some.add(LAST.minusDays(10));
        some.add(LAST.minusDays(9));
        int diff = 0;
        String firstDiff = null;
        for (LocalDate d : some) {
            if (d.isBefore(first) || d.isAfter(LAST)) continue;
            String a = WatchTest.dsText(DeviceScores.of(MainDevice.PHONE, d, Z, null, all, 9000, 41)), b = WatchTest.dsText(h.result(d));
            if (!a.equals(b)) {
                diff++;
                if (firstDiff == null) firstDiff = d + ": " + a + " / " + b;
            }
        }
        check("phone history: " + some.size() + " days (the clock changes among them) are exactly the dial's scores with every interval", diff == 0, firstDiff);

        // the lookup: on many windows every interval MainDevice.phone counts, the same ones in the same order as the old test on all
        List<double[]> odd = new ArrayList<double[]>(rows.subList(0, 4000));
        double base = rows.get(2000)[0];
        odd.add(1000, new double[] {Double.NaN, base + 7200, 10}); // no start: the old test keeps it for every day before its stop
        odd.add(2000, new double[] {base, Double.NaN, 10}); // no stop: kept for every day after its start
        odd.add(3000, new double[] {Double.NEGATIVE_INFINITY, base, 10});
        odd.add(3001, new double[] {base, base, 10});
        odd.add(3002, new double[] {base, base, 11}); // the same start twice: list order kept
        MainDevice.Phone some2 = new MainDevice.Phone();
        some2.intervals.addAll(odd);
        Random r = new Random(7);
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (double[] x : odd) if (!Double.isNaN(x[0]) && !Double.isInfinite(x[0])) {
            lo = Math.min(lo, x[0]);
            hi = Math.max(hi, x[0]);
        }
        double[][] looks = new double[600][];
        for (int i = 0; i < looks.length; i++) {
            double from = lo - 86400 + r.nextDouble() * (hi - lo + 2 * 86400);
            if (i % 10 == 0) from = Math.floor(from / 900) * 900; // on a quarter hour, where starts and stops lie
            if (i == 1) from = base; // right on the shared start
            double len = i % 7 == 0 ? 82800 + r.nextInt(2) * 7200 : 86400; // the clock change days too
            looks[i] = new double[] {from, from + len};
        }
        List<List<double[]>> got = DeviceHistory.phoneNear(some2, looks);
        int wrong = 0, extra = 0;
        String firstWrong = null;
        for (int i = 0; i < looks.length; i++) {
            List<double[]> want = new ArrayList<double[]>(), kept = new ArrayList<double[]>();
            for (double[] x : odd) if (!(x[1] <= looks[i][0] || x[0] >= looks[i][1])) want.add(x); // MainDevice.phone's own test
            for (double[] x : got.get(i)) if (!(x[1] <= looks[i][0] || x[0] >= looks[i][1])) kept.add(x);
            extra += got.get(i).size() - kept.size();
            boolean inOrder = true;
            for (int k = 1; k < got.get(i).size(); k++) if (odd.indexOf(got.get(i).get(k - 1)) >= odd.indexOf(got.get(i).get(k))) inOrder = false;
            if (!kept.equals(want) || !inOrder) {
                wrong++;
                if (firstWrong == null) firstWrong = "window " + i + ": " + kept.size() + " of " + want.size() + (inOrder ? "" : ", out of order");
            }
        }
        check("phone lookup: 600 windows get every interval the old test counts, in list order (no start, no stop, ties, no length)", wrong == 0, firstWrong);
        check("phone lookup: few intervals given that the old test then skips (the longest one reaches back three days)", extra < looks.length * 200, extra);
        List<List<double[]>> none = DeviceHistory.phoneNear(new MainDevice.Phone(), new double[][] {{0, 86400}});
        check("phone lookup: no intervals, none given", none.get(0).isEmpty());

        // the time: three years for a phone only person (Badges, Trends, the daily CSV), was about 0.5 s on a desktop
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            long s = System.nanoTime();
            DeviceHistory.of(MainDevice.PHONE, first, LAST, Z, null, all, 9000, 41);
            best = Math.min(best, System.nanoTime() - s);
        }
        System.out.println("  three years of phone days, best of 3: " + Math.round(best / 1e6) + " ms");
        check("phone history: three years of days in under 1 s", best < 1_000_000_000L, best / 1e6 + " ms");

        System.out.println("PhoneHistoryTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
