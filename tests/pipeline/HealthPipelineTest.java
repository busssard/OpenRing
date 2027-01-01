package app.openring.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import app.openring.core.HealthExport;
import app.openring.core.HealthExport.Rec;

/**
 * Health Connect, from a stored history to the records ({@link HealthPlan}): a stand in for Health Connect that removes by
 * start time and replaces by name as Android does. Whatever the order of runs (every day, late, a night worked out again), it
 * must end with what one full run writes. Synthetic data only. Run by tests/run_pipeline.sh.
 */
public class HealthPipelineTest {
    static int passed, failed;

    static void check(String name, boolean ok, Object info) {
        if (ok) passed++;
        else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + (info == null ? "" : "  (" + info + ")"));
    }

    static final ZoneId ZH = ZoneId.of("Europe/Zurich"), NY = ZoneId.of("America/New_York");
    static final LocalDate FIRST = LocalDate.parse("2026-10-10"); // the clock change of 25 October is inside

    static JSONArray series(double from, double to, double step, double v) {
        JSONArray a = new JSONArray();
        for (double t = from; t < to; t += step) a.put(new JSONArray().put((long) t).put(v));
        return a;
    }

    static ZoneId zone(int i) {
        return i >= 18 && i < 24 ? NY : ZH;
    }

    /** The main night of day {@code i}, {@code later} minutes later than usual. */
    static Object[] night(int i, int later) throws Exception {
        LocalDate d = FIRST.plusDays(i);
        double a = d.minusDays(1).atTime(23, 0).atZone(zone(i)).toEpochSecond() + later * 60, b = a + 7.5 * 3600;
        StringBuilder st = new StringBuilder();
        for (int k = 0; k < 900; k++) st.append("4221133222".charAt(k / 10 % 10));
        JSONObject o = new JSONObject().put("day", d.toString()).put("main", true).put("zone", zone(i).getId()).put("start", a).put("end", b)
                .put("stages", "2222").put("stages_raw", st.toString()).put("lowest_hr", 50 + i % 5).put("lowest_hr_time", a + 9000).put("spo2", 96.5)
                .put("breath", 14.2).put("hr_series", series(a, b, 180, 55)).put("hrv_series", series(a, b, 300, 48));
        return new Object[] {a, b, d.toString(), 1, 80, o.toString()};
    }

    static void day(Db db, int i, double until) throws Exception {
        LocalDate d = FIRST.plusDays(i);
        double a = d.atStartOfDay(zone(i)).toEpochSecond(), b = Math.min(until, d.plusDays(1).atStartOfDay(zone(i)).toEpochSecond());
        db.putDay(d.toString(), new JSONObject().put("date", d.toString()).put("steps", Math.round((b - a) / 10)).put("active_kcal", 312.5)
                .put("hr_day", series(a + 450, b, 900, 70)).toString());
    }

    /** Health Connect as far as it matters here: names to records. */
    static final class Store {
        final Map<String, Rec> byName = new TreeMap<String, Rec>();

        void run(HealthPlan p) {
            java.util.Iterator<Rec> it = byName.values().iterator();
            while (it.hasNext()) if (it.next().from >= p.from) it.remove();
            for (Rec r : p.records) byName.put(r.type + " " + r.id, r);
        }

        String offsets(String id) {
            for (Rec r : byName.values()) if (r.id.equals(id)) return r.fromOffset + " " + r.toOffset;
            return "none";
        }

        /** Everything from {@code from} on as text. */
        String text(double from) {
            StringBuilder s = new StringBuilder();
            for (Map.Entry<String, Rec> e : byName.entrySet()) {
                Rec r = e.getValue();
                if (r.from >= from) s.append(e.getKey()).append(' ').append(r.from).append(' ').append(r.to).append(' ').append(r.value).append(' ')
                        .append(r.parts == null ? 0 : r.parts.size()).append('\n');
            }
            return s.toString();
        }

        /** Seconds two records of one type share: nothing may count twice. */
        double shared(int type) {
            List<Rec> l = new ArrayList<Rec>();
            for (Rec r : byName.values()) if (r.type == type) l.add(r);
            double sum = 0;
            for (Rec a : l) for (Rec b : l) if (a != b) sum += Math.max(0, Math.min(a.to, b.to) - Math.max(a.from, b.from));
            return sum;
        }
    }

    static Context fresh(String name) throws Exception {
        java.lang.reflect.Field f = Db.class.getDeclaredField("instance");
        f.setAccessible(true);
        Db open = (Db) f.get(null);
        if (open != null) open.close();
        f.set(null, null);
        return new Context(Files.createTempDirectory(name).toFile());
    }

    public static void main(String[] args) throws Exception {
        System.out.println("Health Connect: the records of a history");
        Context c = fresh("openring-health");
        Db db = Db.get(c);
        check("no history, no plan", HealthPlan.of(c, null, false, 2e9) == null, null);

        // one run a day at 10:00, the ring left at home for days 10 to 14 (one run catches them up)
        Store daily = new Store();
        List<Object[]> nights = new ArrayList<Object[]>();
        LocalDate written = null;
        double now = 0;
        for (int i = 0; i < 28; i++) {
            now = FIRST.plusDays(i).atTime(10, 0).atZone(zone(i)).toEpochSecond();
            nights.add(night(i, 0));
            if (i > 0) day(db, i - 1, 1e12);
            day(db, i, now);
            if (i == 20) nights.set(19, night(19, 25)); // yesterday's night worked out again, 25 minutes later
            if (i >= 10 && i < 14) continue;
            db.replaceNights(0, 1e12, nights);
            HealthPlan p = HealthPlan.of(c, written, false, now);
            daily.run(p);
            written = p.latest;
        }
        Store full = new Store();
        HealthPlan all = HealthPlan.of(c, null, true, now);
        full.run(all);
        Map<Integer, Integer> count = new HashMap<Integer, Integer>();
        for (Rec r : all.records) count.merge(r.type, 1, Integer::sum);
        check("every kind is there", count.size() == HealthExport.TYPES, count);
        check("one sleep, resting heart rate, oxygen and breath per night, one steps and calories per day", count.get(HealthExport.SLEEP) == 28
                && count.get(HealthExport.RESTING) == 28 && count.get(HealthExport.OXYGEN) == 28 && count.get(HealthExport.BREATH) == 28
                && count.get(HealthExport.STEPS) == 28 && count.get(HealthExport.CALORIES) == 28, null);
        String a = daily.text(0), b = full.text(0);
        check("runs day by day end with exactly what one full run writes", a.equals(b), a.length() + " and " + b.length() + " characters");
        check("no sleep overlaps, also the night worked out again", full.shared(HealthExport.SLEEP) == 0 && daily.shared(HealthExport.SLEEP) == 0, null);
        check("no heart rate overlaps", daily.shared(HealthExport.HEART) == 0, daily.shared(HealthExport.HEART));
        check("a second full run changes nothing", twice(full, HealthPlan.of(c, written, true, now), b), null);

        boolean inside = true, past = true;
        double minutes = 0;
        for (Rec r : all.records) {
            past &= r.to <= now + 1 && r.from >= all.from;
            if (r.type == HealthExport.SLEEP) for (double[] s : r.parts) {
                inside &= s[0] >= r.from && s[1] <= r.to && s[1] > s[0];
                if (r.id.endsWith("2026-10-12")) minutes += (s[1] - s[0]) / 60;
            }
        }
        check("the stages are inside their night and are the full ones, not the chart's", inside && minutes == 450, minutes + " minutes");
        check("nothing in the future or before the run's start", past, null);

        // the day still running: its steps end now, and are replaced once it is over
        Rec today = full.byName.get(HealthExport.STEPS + " steps-" + FIRST.plusDays(27));
        check("today's steps end now", today != null && today.to == now, null);

        // two time zones and a clock change: each record has the clock of its own day
        check("the clock of the day and the place", full.offsets("steps-2026-10-15").equals("7200 7200") && full.offsets("steps-2026-10-25").equals("7200 3600")
                && full.offsets("steps-2026-10-29").equals("-14400 -14400") && full.offsets("sleep-2026-10-28").equals("3600 -14400"),
                full.offsets("steps-2026-10-25") + ", " + full.offsets("steps-2026-10-29") + ", " + full.offsets("sleep-2026-10-28"));

        // demo mode
        Prefs.of(c).setDemo(true);
        Db.get(c).putDay("2026-12-01", "{\"date\":\"2026-12-01\",\"steps\":5000}");
        check("made up data never leaves the app", HealthPlan.of(c, null, true, 2e9) == null, null);
        Prefs.of(c).setDemo(false);

        System.out.println("health: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static boolean twice(Store s, HealthPlan p, String before) {
        s.run(p);
        return s.text(0).equals(before);
    }
}
