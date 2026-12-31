import app.openring.core.HealthExport;
import app.openring.core.HealthExport.Rec;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Health Connect ({@code core/HealthExport}): the stages, the heart rate records, the limits, the days a run writes and the
 * sentences. Made up numbers only. Run with tests/run_tests.sh.
 */
public class HealthTest {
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

    static String text(List<double[]> l) {
        StringBuilder s = new StringBuilder();
        for (double[] d : l) s.append(Arrays.toString(d));
        return s.toString();
    }

    public static void main(String[] args) {
        eq("stages: runs with Health Connect's codes, unknown left empty",
                text(HealthExport.stages(new int[] {4, 2, 2, 1, 0, 3}, 1000, 1180)), "[1000.0, 1030.0, 1.0][1030.0, 1090.0, 4.0][1090.0, 1120.0, 5.0][1150.0, 1180.0, 6.0]");
        eq("stages: never past the night's end", text(HealthExport.stages(new int[] {2, 2, 1}, 1000, 1045)), "[1000.0, 1045.0, 4.0]");
        eq("stages: none", HealthExport.stages(new int[0], 0, 100).size(), 0);

        List<double[]> r = new ArrayList<double[]>();
        r.add(new double[] {5000, 62});
        for (int t = 1000; t <= 2800; t += 900) r.add(new double[] {t, 60});
        r.add(new double[] {1900, 99}); // the same second again
        r.add(new double[] {900, 55});  // before the run
        r.add(new double[] {9000, 55}); // after now
        r.add(new double[] {2000, 0});  // impossible
        List<Rec> h = HealthExport.heart(r, Collections.<Double>emptyList(), 1000, 8000);
        eq("heart: cut at the gap", h.size(), 2);
        eq("heart: the first record's readings", h.get(0).parts.size(), 3);
        check("heart: starts at its first and ends after its last reading", h.get(0).from == 1000 && h.get(0).to == 2801);
        check("heart: one reading alone still has a length", h.get(1).from == 5000 && h.get(1).to == 5001);
        List<Rec> n = HealthExport.heart(r, Arrays.asList(1900.0), 1000, 8000);
        eq("heart: cut at noon, the reading at noon in the new record", n.size() + " " + n.get(1).from, "3 1900.0");
        check("heart: a later run from that noon gives the same names", n.get(1).id.equals(HealthExport.heart(r, Arrays.asList(1900.0), 1900, 8000).get(0).id));

        check("limits: heart rate", HealthExport.fits(HealthExport.HEART, 300) && !HealthExport.fits(HealthExport.HEART, 301) && !HealthExport.fits(HealthExport.HEART, 0.4));
        check("limits: HRV", HealthExport.fits(HealthExport.HRV, 1) && !HealthExport.fits(HealthExport.HRV, 0.9) && !HealthExport.fits(HealthExport.HRV, 200.1));
        check("limits: missing values", !HealthExport.fits(HealthExport.OXYGEN, Double.NaN) && !HealthExport.fits(HealthExport.STEPS, 0));

        LocalDate d = LocalDate.parse("2026-12-20");
        eq("days: the first run goes 30 days back", HealthExport.firstDay(d, null, false), d.minusDays(29));
        eq("days: a full run too", HealthExport.firstDay(d, d, true), d.minusDays(29));
        eq("days: after a sync the last two written days again", HealthExport.firstDay(d, d.minusDays(1), false), d.minusDays(3));
        eq("days: weeks without a sync are caught up", HealthExport.firstDay(d, d.minusDays(12), false), d.minusDays(14));
        eq("days: never more than 30", HealthExport.firstDay(d, d.minusDays(90), false), d.minusDays(29));
        eq("days: a history deleted since", HealthExport.firstDay(d, d.plusDays(40), false), d.minusDays(2));

        eq("status: old Android", HealthExport.status(false, true, true, false, null), "Needs Android 14 or newer");
        eq("status: off", HealthExport.status(true, false, true, false, null), "Off");
        eq("status: allowed nothing", HealthExport.status(true, true, false, false, "x"), "On, but Android allows nothing yet");
        eq("status: failed", HealthExport.status(true, true, true, true, "x"), "On, the last time did not work");
        eq("status: written", HealthExport.status(true, true, true, false, "2 hours ago"), "On, last written 2 hours ago");
        for (String s : new String[] {HealthExport.WHAT, HealthExport.PRIVACY, HealthExport.STEPS_NOTE, HealthExport.NOT_WRITTEN, HealthExport.DENIED})
            check("texts: no dashes as punctuation: " + s, !s.contains(" - ") && !s.contains("\u2013") && !s.contains("\u2014"));
        System.out.println("health connect: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
