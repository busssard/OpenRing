import android.content.Context;

import org.json.JSONObject;

import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import app.openring.core.MainDevice;
import app.openring.core.RingEvent;
import app.openring.core.analysis.ClockAverage;
import app.openring.core.analysis.Stats;
import app.openring.core.analysis.TS;
import app.openring.core.analysis.TrendChange;
import app.openring.core.analysis.Trends;
import app.openring.data.Analyzer;
import app.openring.data.DaySeries;
import app.openring.data.Db;
import app.openring.data.Demo;
import app.openring.data.Json;
import app.openring.data.Periods;
import app.openring.data.Prefs;
import app.openring.data.ScreenDays;
import app.openring.data.ShownNights;
import app.openring.data.SleepHistory;
import app.openring.data.TrendDays;

/**
 * Trends (issue #374) on the JVM: the shared day series, screen time per day, the per day values Trends reads from a
 * database for the ring, the watch and the phone, the demo year. Run by tests/run_pipeline.sh after PipelineTest.
 */
public class TrendsPipelineTest {
    static int passed, failed;

    static void check(String name, boolean ok, Object info) {
        if (ok) passed++;
        else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + (info == null ? "" : "  (" + info + ")"));
    }

    static Context freshDb(String name) throws Exception {
        java.lang.reflect.Field f = Db.class.getDeclaredField("instance");
        f.setAccessible(true);
        Db open = (Db) f.get(null);
        if (open != null) open.close();
        f.set(null, null);
        return new Context(Files.createTempDirectory(name).toFile());
    }

    public static void main(String[] args) throws Exception {
        System.out.println("Trends (issue #374)");
        daySeries();
        fields();
        demoChange();
        demoPhase3();
        demoHistoryPinned();
        screenPerDay();
        demoYear();
        clockChangeAndTrip();
        realReanalyse();
        stamp();
        handNights();
        threeYears();
        periodRingNights();
        sounds();
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    /** The two helpers before #374 (Pages.daysSeries, HistoryViews.series), the same loop each: the reference. */
    static TS oldSeries(LocalDate date, double[] v) {
        TS ts = new TS();
        int n = v.length;
        for (int i = 0; i < n; i++) {
            if (Double.isNaN(v[i])) continue;
            double t = date.minusDays(n - 1 - i).atStartOfDay(ZoneId.systemDefault()).toEpochSecond() + 43200;
            ts.add(t, v[i]);
        }
        return ts;
    }

    /** DaySeries gives exactly the series of the two helpers it replaces, also across both clock changes and with gaps. */
    static void daySeries() {
        Random r = new Random(374);
        int same = 0, cases = 0;
        String[] ends = {"2026-03-30", "2026-10-26", "2026-11-18", "2024-02-29"};
        for (String e : ends) {
            for (int n : new int[] {1, 7, 30, 31}) {
                double[] v = new double[n];
                for (int i = 0; i < n; i++) v[i] = r.nextInt(4) == 0 ? Double.NaN : r.nextDouble() * 100 - 20;
                TS a = oldSeries(LocalDate.parse(e), v), b = DaySeries.of(LocalDate.parse(e), v);
                boolean eq = a.size() == b.size();
                for (int i = 0; eq && i < a.size(); i++) eq = Double.doubleToLongBits(a.t(i)) == Double.doubleToLongBits(b.t(i))
                        && Double.doubleToLongBits(a.v(i)) == Double.doubleToLongBits(b.v(i));
                if (eq) same++;
                cases++;
            }
        }
        check("#374 DaySeries: the same times and values as Pages.daysSeries and HistoryViews.series", same == cases, same + " of " + cases);
        TS z = DaySeries.of(LocalDate.parse("2026-03-29"), new double[] {1}, ZoneId.of("Europe/Zurich"));
        check("#374 DaySeries: a day's value at local midnight plus 12 hours (the clock change day too)",
                z.t(0) == LocalDate.parse("2026-03-29").atStartOfDay(ZoneId.of("Europe/Zurich")).toEpochSecond() + 43200, z.t(0));
        check("#374 DaySeries: only NaN gives an empty series", DaySeries.of(LocalDate.parse("2026-03-29"), new double[] {Double.NaN, Double.NaN}).isEmpty(), null);
    }

    /** The top level fields of a stored night or day, read without parsing its series, as org.json reads them. */
    static void fields() {
        String js = "{\"a\": 1.5, \"s\":\"x,}\\\"y\", \"o\":{\"value\":80,\"c\":[{\"d\":\"7h }] 31m\"}]},\"arr\":[[1,2],[3,4]],\"n\":null,\"z\":\"Europe/Zurich\" }";
        Map<String, String> f = TrendDays.fields(js);
        JSONObject o = Json.parse(js);
        check("#374 fields: numbers, strings with commas, quotes and braces, nested objects and arrays", f != null && f.size() == 6
                && TrendDays.num(f.get("a")) == 1.5 && f.get("s").equals("\"x,}\\\"y\"") && TrendDays.num(TrendDays.fields(f.get("o")).get("value")) == 80
                && f.get("arr").equals("[[1,2],[3,4]]") && Double.isNaN(TrendDays.num(f.get("n"))) && "Europe/Zurich".equals(TrendDays.text(f.get("z")))
                && o != null && o.optJSONObject("o").optInt("value") == 80, f);
        check("#374 fields: an empty object", TrendDays.fields(" { } ").isEmpty(), null);
        String[] bad = {null, "", "[1]", "{\"a\" 1}", "{\"a\":1", "{\"a\":\"x}", "{a:1}", "{\"a\":[1,2}", "{\"a\":1;\"b\":2}", "{\"a\":{\"b\":\"x}}"};
        int refused = 0;
        for (String b : bad) if (TrendDays.fields(b) == null) refused++;
        check("#374 fields: anything that is not a whole object gives null (the night is skipped)", refused == bad.length, refused + " of " + bad.length);
        // Android's org.json writes "/" as "\/" (code review of #413): a stored zone reads as the zone, every escape as its character
        check("#374 text: escaped slashes in zones", "Europe/Zurich".equals(TrendDays.text("\"Europe\\/Zurich\""))
                && "America/New_York".equals(TrendDays.text("\"America\\/New_York\"")), TrendDays.text("\"Europe\\/Zurich\""));
        check("#374 text: the zone it gives is known", app.openring.core.analysis.ClockChange.zone(TrendDays.text("\"Europe\\/Zurich\"")) != null, null);
        String esc = TrendDays.text("\"a\\\"b\\\\c\\nd\\te\\rf\\bg\\fh\\u00e9i\\u12\"");
        check("#374 text: quote, backslash, line breaks, tabs and \\u escapes read as org.json reads them; a broken \\u kept",
                esc.equals("a\"b\\c\nd\te\rf\bg\fh\u00e9i\\u12") && esc.equals(Json.parse("{\"x\":\"a\\\"b\\\\c\\nd\\te\\rf\\bg\\fh\\u00e9i\\\\u12\"}").optString("x")), esc.length());
        check("#374 fields: a text or object is not a number", Double.isNaN(TrendDays.num("\"5\"")) && Double.isNaN(TrendDays.num("{}")) && Double.isNaN(TrendDays.num("[1]"))
                && Double.isNaN(TrendDays.num("")) && Double.isNaN(TrendDays.num(null)) && Double.isNaN(TrendDays.num("x1")) && TrendDays.text("5").equals("5"), null);
    }

    /**
     * Phase 2 (issue #374) on the demo year: the 25 minutes more sleep from four months ago are found within two weeks of their
     * date, the same answer on a second read, the events of the demo (its logged periods, the watch's workouts, a time left out)
     * read where they apply, and a trip from the zones of the nights.
     */
    static void demoChange() throws Exception {
        Context c = freshDb("trends-change");
        ZoneId z = ZoneId.systemDefault();
        LocalDate today = LocalDate.parse("2026-10-25");
        long now = today.atTime(9, 41).atZone(z).toEpochSecond();
        Demo.enter(c, null, today, now);
        Db db = Db.get(c);
        List<Trends.Day> days = TrendDays.read(db, today, now, Prefs.of(c).screenExcluded(), ShownNights.Devices.RING, z);
        LocalDate longer = today.minusMonths(Demo.LONGER_FROM_MONTHS);
        long t0 = System.nanoTime();
        TrendChange.Result r = TrendChange.of(days, Trends.ASLEEP, today, Locale.US);
        double ms = (System.nanoTime() - t0) / 1e6;
        List<Double> asleep = new ArrayList<Double>();
        for (Trends.Day d : days) if (!Double.isNaN(d.v[Trends.ASLEEP])) asleep.add(d.v[Trends.ASLEEP]);
        System.out.printf(Locale.US, "    #374 phase 2, demo time asleep (%.0f ms, night to night spread %.0f min): %s%n", ms, Stats.sd(Stats.toArray(asleep)), r.text);
        // the demo's step (about 29 min) is smaller than its night to night spread (about 37 min), so its date is rougher than a clear step's
        // (TrendChangeTest: within a week for 1.5 spreads): within two weeks
        TrendChange.Step st = r.in(longer.minusDays(14), longer.plusDays(14));
        check("#374 phase 2: the demo's longer nights from four months ago found within two weeks of " + longer, st != null && st.after > st.before,
                r.steps.isEmpty() ? "none" : r.steps.get(0).date);
        check("#374 phase 2: about 25 min more (15 to 40)", st != null && st.after - st.before > 15 && st.after - st.before < 40, st == null ? null : st.after - st.before);
        TrendChange.Result again = TrendChange.of(TrendDays.read(db, today, now, Prefs.of(c).screenExcluded(), ShownNights.Devices.RING, z), Trends.ASLEEP, today, Locale.US);
        check("#374 phase 2: the same sentence on the next opening", again.text.equals(r.text), null);
        // every measure answers (a step, none, or why not), never an error
        int answered = 0;
        for (int m = 0; m < Trends.COUNT; m++) {
            TrendChange.Result x = TrendChange.of(days, m, today, Locale.US);
            if (x.text != null && !x.text.isEmpty()) answered++;
        }
        check("#374 phase 2: every measure of the demo answers", answered == Trends.COUNT, answered);
        // the stored events: the demo's logged periods; the watch's workouts only when its rows are read
        Db.get(c).put("screen_awake", 1);
        int[] skipped = new int[1];
        ShownNights.Devices withWatch = new ShownNights.Devices(MainDevice.RING, true, true, -1, 8000, 35);
        List<TrendChange.Event> ev = TrendDays.events(db, today, z, withWatch, skipped);
        int periods = 0, workouts = 0, awake = 0;
        for (TrendChange.Event e : ev) {
            if (e.kind == TrendChange.PERIOD) periods++;
            if (e.kind == TrendChange.WORKOUT) workouts++;
            if (e.kind == TrendChange.PHONE_AWAKE) awake++;
        }
        check("#374 phase 2 events: the demo's periods, the watch's workouts, phone use as awake from the first screen day, nothing unreadable",
                periods >= 1 && workouts >= 1 && awake == 1 && skipped[0] == 0, periods + " " + workouts + " " + awake + " " + skipped[0]);
        int ringWorkouts = 0;
        for (TrendChange.Event e : TrendDays.events(db, today, z, ShownNights.Devices.RING, skipped)) if (e.kind == TrendChange.WORKOUT) ringWorkouts++;
        check("#374 phase 2 events: no workouts when the watch's rows are not read", ringWorkouts == 0, ringWorkouts);
        Db.get(c).put("screen_awake", 0);
        for (TrendChange.Event e : TrendDays.events(db, today, z, withWatch, skipped)) if (e.kind == TrendChange.PHONE_AWAKE) awake = -1;
        check("#374 phase 2 events: no phone use mark when the nights were worked out without it", awake == 1, awake);
        // a time left out: marked on the days it touches
        double from = today.minusDays(20).atTime(14, 0).atZone(z).toEpochSecond();
        String stampBefore = TrendDays.stamp(db);
        db.getWritableDatabase().execSQL("INSERT INTO excluded (start, stop, made, note) VALUES (" + from + ", " + (from + 30 * 3600) + ", " + now + ", NULL)");
        TrendChange.Event left = null;
        for (TrendChange.Event e : TrendDays.events(db, today, z, ShownNights.Devices.RING, skipped)) if (e.kind == TrendChange.LEFT_OUT) left = e;
        check("#374 phase 2 events: a time left out from 14:00 to 20:00 the next day", left != null && left.from.equals(today.minusDays(20)) && left.to.equals(today.minusDays(19)),
                left);
        check("#374 phase 2: Trends reads again after a time left out (its stamp moves)", !stampBefore.equals(TrendDays.stamp(db)), null);
        // every day has its zone; the demo has no trip
        int zoned = 0;
        for (Trends.Day d : days) if (d.zone != null) zoned++;
        check("#374 phase 2: every day has a zone, the demo no trip", zoned == days.size() && noZoneEvent(TrendChange.events(days, Trends.ASLEEP, today, null)),
                zoned + " of " + days.size());
        Demo.leave(c);
    }

    /** Every row of {@code table} as one text, to show a read changed nothing stored. */
    static String rows(Db db, String table, String cols) {
        android.database.Cursor c = db.getReadableDatabase().rawQuery("SELECT COUNT(*) || ':' || COALESCE(group_concat(r, ';'), '') FROM (SELECT "
                + cols + " AS r FROM " + table + " ORDER BY r)", null);
        try {
            return c.moveToFirst() ? c.getString(0) : "";
        } finally {
            c.close();
        }
    }

    static String stored(Db db) {
        return rows(db, "life_days", "day || '|' || tag || '|' || COALESCE(span, '') || '|' || made || '|' || gone") + " / "
                + rows(db, "life_tags", "key || '|' || COALESCE(name, '') || '|' || COALESCE(shown, '') || '|' || made || '|' || gone") + " / "
                + rows(db, "period_days", "day || '|' || flow || '|' || made") + " / " + rows(db, "period_ends", "day || '|' || made") + " / "
                + rows(db, "days", "day || '|' || length(json)") + " / " + rows(db, "nights", "start || '|' || length(json)");
    }

    /**
     * Phase 3 (issue #374) on the demo: its periods give cycle and period length, its year of tags the Life group (alcohol on
     * the weekend evenings, meditation every third day), reading changes nothing stored, a tag set or removed moves the stamp,
     * the tracker switched off gives no cycles.
     */
    static void demoPhase3() throws Exception {
        Context c = freshDb("trends-phase3");
        ZoneId z = ZoneId.systemDefault();
        LocalDate today = LocalDate.parse("2026-10-25");
        long now = today.atTime(9, 41).atZone(z).toEpochSecond();
        Demo.enter(c, null, today, now);
        Db db = Db.get(c);
        String before = stored(db), stampBefore = TrendDays.stamp(db);
        List<Trends.Day> days = TrendDays.read(db, today, now, Prefs.of(c).screenExcluded(), ShownNights.Devices.RING, z);
        int[] skipped = new int[1];
        long t0 = System.nanoTime();
        TrendDays.Logs logs = TrendDays.logs(db, today, true, skipped);
        double ms = (System.nanoTime() - t0) / 1e6;
        check("#374 phase 3: the demo's logs read without a failure", skipped[0] == 0, skipped[0]);
        check("#374 phase 3: the demo's period log gives cycles", logs.cycles != null && logs.cycles.cycles.size() >= 10, logs.cycles == null ? null : logs.cycles.cycles.size());
        Trends.View cy = Trends.cycles(logs.cycles.cycles, Trends.MONTHS, today);
        int withCycle = 0;
        for (Trends.Bucket b : cy.buckets) if (!Double.isNaN(b.value)) withCycle++;
        check("#374 phase 3: cycle length by month has a dot for most months", withCycle >= 10 && cy.dayDates.size() == logs.cycles.cycles.size(),
                withCycle + " of " + cy.buckets.size());
        Trends.View pv = Trends.periods(logs.cycles.finished(), Trends.MONTHS, today);
        double meanDays = 0;
        int np = 0;
        for (Trends.Bucket b : pv.buckets) for (Trends.Item it : b.items) {
            meanDays += it.days;
            np++;
        }
        check("#374 phase 3: period length of every period but a running one, 2 to 10 days on average", np >= logs.cycles.periods.size() - 1 && meanDays / np >= 2 && meanDays / np <= 10,
                np + " " + (np == 0 ? 0 : meanDays / np));
        System.out.println("    #374 phase 3, demo: " + Trends.cycleLine(logs.cycles, today) + " " + Trends.periodLine(logs.cycles.finished(), today)
                + " (logs read in " + Math.round(ms) + " ms)");
        check("#374 phase 3: the demo's cycle line", Trends.cycleLine(logs.cycles, today).startsWith("Your last 6 cycles: "), Trends.cycleLine(logs.cycles, today));
        check("#374 phase 3: the demo's factors, alcohol and meditation among them", logs.factors.contains("alcohol") && logs.factors.contains("meditation")
                && "Alcohol".equals(logs.names.get("alcohol")), logs.factors);
        check("#374 phase 3: never Intimacy in the demo", !logs.factors.contains("intimacy"), null);
        Trends.View al = Trends.counts(logs.life, "alcohol", "alcohol", Trends.MONTHS, today, days.get(0).date);
        int logged = 0, withAlcohol = 0;
        for (Trends.Bucket b : al.buckets) {
            if (b.logged) logged++;
            if (b.n > 0) withAlcohol++;
        }
        check("#374 phase 3: alcohol by month over the demo's year", logged >= 11 && withAlcohol >= 10, logged + " " + withAlcohol + " of " + al.buckets.size());
        System.out.println("    #374 phase 3, demo: " + Trends.lifeCompare(logs.life, "alcohol", "alcohol", today, days.get(0).date));
        List<TrendChange.Event> marks = TrendChange.events(days, Trends.ASLEEP, today, TrendChange.life(logs.life, "alcohol", "Alcohol"));
        int lifeMarks = 0;
        for (TrendChange.Event e : marks) if (e.kind == TrendChange.LIFE) lifeMarks++;
        check("#374 phase 3: alcohol's days as marks on time asleep", lifeMarks >= 20 && lifeMarks == TrendChange.life(logs.life, "alcohol", "Alcohol").size(), lifeMarks);
        TrendChange.Result r1 = TrendChange.of(days, Trends.ASLEEP, today, Locale.US);
        check("#374 phase 3: the marks change no sentence", TrendChange.around(r1, marks).equals(TrendChange.around(r1, TrendChange.events(days, Trends.ASLEEP, today, null))), null);
        check("#374 phase 3: reading changes nothing stored", before.equals(stored(db)) && stampBefore.equals(TrendDays.stamp(db)), null);
        check("#374 phase 3: the tracker switched off gives no cycles", TrendDays.logs(db, today, false, skipped).cycles == null && skipped[0] == 0, null);
        // a tag set and taken off again: the stamp moves each time, so the page reads again
        app.openring.data.LifeLog.set(db, today.toString(), "stress", true, now + 1);
        String s1 = TrendDays.stamp(db);
        app.openring.data.LifeLog.set(db, today.toString(), "stress", false, now + 2);
        String s2 = TrendDays.stamp(db);
        check("#374 phase 3: a tag set and removed moves the stamp each time", !stampBefore.equals(s1) && !s1.equals(s2), null);
        Demo.leave(c);
        // a history without a period log or tags: no cycles, no factors
        Context e = freshDb("trends-phase3-empty");
        TrendDays.Logs none = TrendDays.logs(Db.get(e), today, true, skipped);
        check("#374 phase 3: no log, no cycles and no Life group", none.cycles == null && none.factors.isEmpty() && none.life.isEmpty(), null);
        // one period only: no cycles yet (the rule of Body's cycle cards)
        Periods.setFlow(Db.get(e), today.minusDays(10).toString(), app.openring.core.analysis.Cycles.MEDIUM, now);
        check("#374 phase 3: one period, no cycle measures", TrendDays.logs(Db.get(e), today, true, skipped).cycles == null && skipped[0] == 0, null);
        // logs that cannot be read (a damaged file, here the tables taken away): nothing of their kind, counted for the log
        Db.get(e).getWritableDatabase().execSQL("DROP TABLE period_days");
        Db.get(e).getWritableDatabase().execSQL("DROP TABLE life_days");
        int[] broken = new int[1];
        TrendDays.Logs bad = TrendDays.logs(Db.get(e), today, true, broken);
        check("#374 phase 3: unreadable logs give no cycles and no factors, both counted", bad.cycles == null && bad.factors.isEmpty() && bad.life.isEmpty()
                && bad.names.isEmpty() && broken[0] == 2, broken[0]);
    }

    static boolean noZoneEvent(List<TrendChange.Event> ev) {
        for (TrendChange.Event e : ev) if (e.kind == TrendChange.ZONE) return false;
        return true;
    }

    /**
     * The tests' own histories and the demo's raw history stay byte for byte as before #374 (the demo year adds results only):
     * a digest of every event of {@code Demo.history} for fixed dates and seeds, as on dev before the change.
     */
    static void demoHistoryPinned() throws Exception {
        ZoneId z = ZoneId.of("Europe/Zurich");
        long t0 = LocalDate.parse("2026-10-14").atStartOfDay(z).toEpochSecond();
        String a = digest(Demo.history(t0, 35, t0 + 35 * 86400L + 9 * 3600, z, new Random(7))),
                b = digest(Demo.history(t0, 10, t0 + 11 * 86400L, z, new Random(21)));
        System.out.println("    #374 Demo.history digests " + a + " " + b);
        check("#374 Demo.history of the demo (35 days, seed 7) is unchanged", PIN_DEMO.equals(a), a);
        check("#374 Demo.history of a test history (10 days, seed 21) is unchanged", PIN_TEST.equals(b), b);
    }

    /** SHA-256 of the events (tag, ds, body), computed on dev before #374. */
    static final String PIN_DEMO = "3c63f885b0fa2f9c", PIN_TEST = "729f0df8a95e2fb9";

    static String digest(List<RingEvent> ev) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        for (RingEvent e : ev) {
            md.update((byte) e.tag);
            for (int i = 0; i < 8; i++) md.update((byte) (e.ds >>> (8 * i)));
            md.update(e.body);
        }
        StringBuilder sb = new StringBuilder();
        for (byte x : md.digest()) sb.append(String.format("%02x", x));
        return sb.substring(0, 16);
    }

    /** A day's zone as the day load gives the Screen tab (its ring night's, else the noted one at noon, else the phone's). */
    static ZoneId screenZone(Db db, LocalDate d, ZoneId phone) {
        JSONObject night = null;
        for (String js : db.nightsJson(d.toString(), d.toString(), true)) night = Json.parse(js);
        return Json.dayZone(night, db.zoneAt(Json.noon(d, phone)), phone);
    }

    /**
     * Screen time per day (ScreenDays.perDay, Trends) counts like the Screen tab ({@code info(...).day.totalMin}) on 60 days
     * with an app left out, a trip to New York and back, a gap in reading the usage log and both clock changes.
     */
    static void screenPerDay() throws Exception {
        Context c = freshDb("trends-screen");
        Db db = Db.get(c);
        ZoneId zh = ZoneId.of("Europe/Zurich"), ny = ZoneId.of("America/New_York");
        LocalDate first = LocalDate.parse("2026-03-01");
        Random r = new Random(374);
        List<double[]> s = new ArrayList<double[]>();
        Map<String, List<double[]>> apps = new HashMap<String, List<double[]>>();
        apps.put("demo.maps", new ArrayList<double[]>());
        apps.put("demo.chat", new ArrayList<double[]>());
        for (int d = 0; d < 62; d++) {
            LocalDate day = first.plusDays(d);
            boolean away = d >= 20 && d < 30;
            ZoneId z = away ? ny : zh;
            db.noteZone(day.atTime(8, 0).atZone(z).toEpochSecond(), z.getId());
            for (int k = 0; k < 25; k++) {
                double a = day.atStartOfDay(z).toEpochSecond() + r.nextInt(86400) - (k == 0 ? 600 : 0), b = a + 30 + r.nextInt(1800);
                s.add(new double[] {a, b});
                apps.get(r.nextBoolean() ? "demo.maps" : "demo.chat").add(new double[] {a, b - 5});
            }
            if (d == 40) s.add(new double[] {day.atTime(23, 50).atZone(z).toEpochSecond(), day.plusDays(1).atTime(0, 40).atZone(z).toEpochSecond()});
        }
        db.putScreen(s);
        db.putApps(apps);
        double start = first.atStartOfDay(zh).toEpochSecond(), now = first.plusDays(61).atTime(9, 0).atZone(zh).toEpochSecond();
        // the usage log was not read for two days in the middle
        db.putScreenRead(start + 86400, first.plusDays(44).atStartOfDay(zh).toEpochSecond());
        db.putScreenRead(first.plusDays(46).atStartOfDay(zh).toEpochSecond(), now);
        Set<String> out = new TreeSet<String>();
        out.add("demo.maps");
        ZoneId phone = ZoneId.systemDefault();
        LocalDate from = first, to = first.plusDays(59);
        Map<LocalDate, ZoneId> zones = new HashMap<LocalDate, ZoneId>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) zones.put(d, screenZone(db, d, phone));
        final Map<LocalDate, ZoneId> zz = zones;
        double[] per = ScreenDays.perDay(db, from, to, out, now, new app.openring.core.DeviceHistory.DayZones() {
            @Override
            public ZoneId of(LocalDate day) {
                return zz.get(day);
            }
        });
        List<Trends.Day> td = TrendDays.read(db, to, now, out, ShownNights.Devices.RING, phone);
        int same = 0, unknown = 0, sameTrends = 0, n = 0;
        String bad = "";
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1), n++) {
            ScreenDays.Info in = ScreenDays.info(db, d, zones.get(d), 120, out, 0, now);
            double want = in.day == null ? Double.NaN : in.day.totalMin;
            if (Double.isNaN(want)) unknown++;
            if (Double.isNaN(want) ? Double.isNaN(per[n]) : Math.abs(want - per[n]) < 1e-9) same++;
            else bad += d + " " + want + " " + per[n] + "; ";
            Trends.Day t = null;
            for (Trends.Day x : td) if (x.date.equals(d)) t = x;
            double got = t == null ? Double.NaN : t.v[Trends.SCREEN];
            if (d.equals(to)) sameTrends++; // today: Trends reads it, the chart leaves it out
            else if (Double.isNaN(want) ? Double.isNaN(got) : Math.abs(want - got) < 1e-9) sameTrends++;
        }
        check("#374 screen time per day equals the Screen tab's count, 60 days with an app left out, a trip and a gap", same == 60, same + " of 60 " + bad);
        check("#374 the days the log was not read are unknown, not zero (the first day and the gap)", unknown == 3, unknown);
        check("#374 Trends' screen time per day is the Screen tab's", sameTrends == 60, sameTrends);
        check("#374 the trip moved the days in New York (each day in its own zone)", !zones.get(first.plusDays(25)).equals(zh), zones.get(first.plusDays(25)));
        double[] all = ScreenDays.perDay(db, to.plusDays(1), to, out, now, app.openring.core.DeviceHistory.fixed(zh));
        check("#374 an empty range gives no days", all.length == 0, all.length);
        Context e = freshDb("trends-screen-none");
        double[] none = ScreenDays.perDay(Db.get(e), from, from.plusDays(2), out, now, app.openring.core.DeviceHistory.fixed(zh));
        check("#374 without any usage log every day is unknown", none.length == 3 && Double.isNaN(none[0]) && Double.isNaN(none[2]), none.length);
    }

    /** The demo's made up year before its five weeks (issue #374). */
    static void demoYear() throws Exception {
        Context c = freshDb("trends-demo");
        ZoneId z = ZoneId.systemDefault();
        LocalDate today = LocalDate.parse("2026-10-25");
        long now = today.atTime(9, 41).atZone(z).toEpochSecond();
        long t0 = System.currentTimeMillis();
        Demo.enter(c, null, today, now);
        System.out.println("    #374 demo with its year built in " + (System.currentTimeMillis() - t0) + " ms");
        Db db = Db.get(c);
        LocalDate last = Demo.yearLast(today), first = last.minusDays(Demo.YEAR_DAYS - 1);
        List<String> yearNights = db.nightsJson(first.toString(), last.toString(), false);
        List<String[]> yearDays = db.daysJson(first.toString(), last.toString());
        check("#374 demo year: a main night and a day for each of the made up days", yearNights.size() == Demo.YEAR_DAYS && yearDays.size() == Demo.YEAR_DAYS,
                yearNights.size() + " " + yearDays.size());
        check("#374 demo year: nothing before it, and the gap of a day before the five weeks", db.nightsJson("2000-01-01", first.minusDays(1).toString(), false).isEmpty()
                && db.nightsJson(last.plusDays(1).toString(), last.plusDays(1).toString(), false).isEmpty(), null);
        check("#374 demo year: its last day noted for Re analyse all", last.toString().equals(db.kv(Demo.YEAR_UNTIL, null)), db.kv(Demo.YEAR_UNTIL, null));
        // an older night opens as a full night: stages, the series of the Sleep tab, its score, at its own date and clock times
        int full = 0, onDate = 0, clock = 0;
        for (String js : yearNights) {
            JSONObject o = Json.parse(js);
            LocalDate d = LocalDate.parse(o.optString("day"));
            if (Json.stages(o).length > 100 && o.optJSONArray("hr_series") != null && o.optJSONArray("hrv_series") != null
                    && o.optJSONArray("temp_series") != null && o.optJSONObject("score") != null && o.optBoolean("main")) full++;
            java.time.ZonedDateTime end = java.time.Instant.ofEpochSecond((long) Json.d(o, "sleep_end")).atZone(z);
            if (end.toLocalDate().equals(d)) onDate++;
            double bed = SleepClock.of(Json.d(o, "sleep_start"), z);
            if (bed >= 21 * 60 || bed <= 2 * 60) clock++;
            double t = o.optJSONArray("hr_series").optJSONArray(0).optDouble(0);
            if (Math.abs(t - Json.d(o, "start")) > 3600) clock -= 1000;
        }
        check("#374 demo year: every night with stages, the Sleep tab's series and its score", full == Demo.YEAR_DAYS, full);
        check("#374 demo year: every night ends on its own day", onDate == Demo.YEAR_DAYS, onDate);
        check("#374 demo year: bedtimes at the demo's clock times, across both clock changes, series moved with the night", clock == Demo.YEAR_DAYS, clock);
        // the story: about 25 minutes more sleep from four months ago, more steps in summer, one week of illness
        List<Trends.Day> days = TrendDays.read(db, today, now, Prefs.of(c).screenExcluded(), ShownNights.Devices.RING, z);
        LocalDate longer = today.minusMonths(Demo.LONGER_FROM_MONTHS);
        List<Double> before = new ArrayList<Double>(), after = new ArrayList<Double>(), summer = new ArrayList<Double>(), winter = new ArrayList<Double>();
        List<Double> illTemp = new ArrayList<Double>(), otherTemp = new ArrayList<Double>(), illRhr = new ArrayList<Double>(), otherRhr = new ArrayList<Double>();
        LocalDate ill = Demo.illFrom(today);
        for (Trends.Day d : days) {
            if (d.date.isAfter(last)) continue;
            (d.date.isBefore(longer) ? before : after).add(d.v[Trends.ASLEEP]);
            if (d.date.getMonthValue() >= 6 && d.date.getMonthValue() <= 8) summer.add(d.v[Trends.STEPS]);
            if (d.date.getMonthValue() == 12 || d.date.getMonthValue() <= 2) winter.add(d.v[Trends.STEPS]);
            boolean sick = !d.date.isBefore(ill) && d.date.isBefore(ill.plusDays(Demo.ILL_DAYS));
            (sick ? illTemp : otherTemp).add(d.v[Trends.TEMP]);
            (sick ? illRhr : otherRhr).add(d.v[Trends.RHR]);
        }
        double longerBy = Stats.mean(Stats.toArray(after)) - Stats.mean(Stats.toArray(before));
        double moreSteps = Stats.mean(Stats.toArray(summer)) / Stats.mean(Stats.toArray(winter));
        double warmer = Stats.mean(Stats.toArray(illTemp)) - Stats.mean(Stats.toArray(otherTemp));
        double faster = Stats.mean(Stats.toArray(illRhr)) - Stats.mean(Stats.toArray(otherRhr));
        System.out.printf(Locale.US, "    #374 demo year: %.0f min more sleep from %s, summer steps x%.2f, ill week %.2f degrees warmer, %.1f bpm%n",
                longerBy, longer, moreSteps, warmer, faster);
        check("#374 demo year: about 25 minutes more sleep from four months ago", longerBy > 15 && longerBy < 35, longerBy);
        check("#374 demo year: more steps in summer", moreSteps > 1.12, moreSteps);
        check("#374 demo year: the week of illness is warmer with a higher resting heart rate", warmer > 0.4 && faster >= 2, warmer + " " + faster);
        check("#374 demo: Trends has more than two months", Trends.enough(days, today), Trends.daysSoFar(days, today));
        Trends.View weeks = Trends.of(days, Trends.TEMP, Trends.WEEKS, today);
        int iw = weeks.indexOf(ill.plusDays(3));
        List<Double> weekly = new ArrayList<Double>();
        for (Trends.Bucket b : weeks.buckets) weekly.add(b.value);
        double usual = Stats.median(Stats.toArray(weekly));
        check("#374 demo: the week of illness stands out on the weekly temperature", iw >= 0 && weeks.buckets.get(iw).value > usual + 0.25,
                iw < 0 ? null : weeks.buckets.get(iw).value + " against " + usual);
        Trends.Compare cmp = Trends.compare(days, Trends.ASLEEP, today, Locale.US);
        System.out.println("    #374 demo: " + cmp.text);
        check("#374 demo: this month against the last has three weeks to compare on the 25th", cmp.enough, cmp.text);

        // the five weeks' own results are worked out from raw events; the year is not: Re analyse all keeps it byte for byte
        Map<String, String> keep = new HashMap<String, String>();
        for (String js : yearNights) keep.put("n" + Json.parse(js).optString("day"), js);
        for (String[] r : yearDays) keep.put("d" + r[0], r[1]);
        int fiveWeeks = db.nightsJson(last.plusDays(1).toString(), today.toString(), true).size();
        Analyzer.runAll(c, null);
        int kept = 0;
        for (String js : db.nightsJson(first.toString(), last.toString(), false)) if (js.equals(keep.get("n" + Json.parse(js).optString("day")))) kept++;
        for (String[] r : db.daysJson(first.toString(), last.toString())) if (r[1].equals(keep.get("d" + r[0]))) kept++;
        check("#374 demo: Re analyse all keeps the made up year byte for byte", kept == 2 * Demo.YEAR_DAYS, kept);
        check("#374 demo: Re analyse all still analyses the five weeks", db.nightsJson(last.plusDays(1).toString(), today.toString(), true).size() == fiveWeeks, fiveWeeks);

        // the all time fold: the months add up to Further analysis of all time (same nights, asleep, bedtime, wake ups)
        days = TrendDays.read(db, today, now, Prefs.of(c).screenExcluded(), ShownNights.Devices.RING, z);
        SleepHistory h = SleepHistory.load(db, "0000-01-01", today.toString(), z);
        Trends.View asleep = Trends.of(days, Trends.ASLEEP, Trends.MONTHS, today);
        int n = 0;
        double sum = 0;
        for (Trends.Bucket b : asleep.buckets) {
            n += b.n;
            if (b.n > 0) sum += b.value * b.n;
        }
        List<Double> bed = new ArrayList<Double>(), wakes = new ArrayList<Double>();
        for (Trends.Day d : days) {
            bed.add(d.v[Trends.BEDTIME]);
            wakes.add(d.v[Trends.WAKE_UPS]);
        }
        check("#374 demo: the months add up to all time (" + n + " nights)", n == h.nights, n + " " + h.nights);
        check("#374 demo: time asleep of the months equals Further analysis of all time", Math.abs(sum / n - h.asleepMin) < 0.01, sum / n + " " + h.asleepMin);
        check("#374 demo: bedtime equals Further analysis of all time", Math.abs(ClockAverage.of(Stats.toArray(bed))[0] - h.bedtimeMin) < 0.01,
                ClockAverage.of(Stats.toArray(bed))[0] + " " + h.bedtimeMin);
        check("#374 demo: wake ups equal Further analysis of all time", Math.abs(Stats.mean(Stats.toArray(wakes)) - h.wakeUps) < 1e-9, h.wakeUps);

        // screen time as the Screen tab counts it, every demo day (the made up maps app left out)
        int sameScreen = 0, screenDays = 0;
        for (Trends.Day d : days) {
            if (d.date.isAfter(today.minusDays(1)) || d.date.isBefore(today.minusDays(34))) continue;
            ScreenDays.Info in = ScreenDays.info(db, d.date, screenZone(db, d.date, z), 120, Prefs.of(c).screenExcluded(), 0, now);
            double want = in.day == null ? Double.NaN : in.day.totalMin;
            screenDays++;
            if (Double.isNaN(want) ? Double.isNaN(d.v[Trends.SCREEN]) : Math.abs(want - d.v[Trends.SCREEN]) < 1e-9) sameScreen++;
        }
        check("#374 demo: screen time per day equals the Screen tab on every demo day", sameScreen == screenDays && screenDays == 34, sameScreen + " of " + screenDays);

        // steps and active calories only on worn days: a day of the demo's with under an hour of ring data counts as unknown
        String wornDay = today.minusDays(3).toString();
        JSONObject dj = Json.parse(db.dayJson(wornDay));
        Json.put(dj, "covered_min", 30.0);
        db.putDay(wornDay, dj.toString());
        days = TrendDays.read(db, today, now, Prefs.of(c).screenExcluded(), ShownNights.Devices.RING, z);
        Trends.Day unworn = null;
        for (Trends.Day d : days) if (d.date.toString().equals(wornDay)) unworn = d;
        check("#374 a day without the ring for an hour has no steps or active calories, not zero", unworn != null && Double.isNaN(unworn.v[Trends.STEPS])
                && Double.isNaN(unworn.v[Trends.KCAL]) && !Double.isNaN(unworn.v[Trends.ASLEEP]), null);

        // only the watch (the demo shown as without a ring): its nights and days, no HRV or temperature, 5 weeks
        ShownNights.Devices watchOnly = new ShownNights.Devices(MainDevice.WATCH, false, true, MainDevice.WATCH, 8000, 40);
        List<Trends.Day> w = TrendDays.read(db, today, now, Prefs.of(c).screenExcluded(), watchOnly, z);
        int[] count = counts(w, Trends.WATCH);
        System.out.println("    #374 watch only: " + java.util.Arrays.toString(count));
        check("#374 watch only: sleep, bedtime, wake ups, sleep score, readiness, resting heart rate, steps, active calories from the watch",
                count[Trends.ASLEEP] > 25 && count[Trends.BEDTIME] > 25 && count[Trends.WAKE_UPS] > 25 && count[Trends.SLEEP_SCORE] > 25
                && count[Trends.READINESS] > 20 && count[Trends.RHR] > 20 && count[Trends.STEPS] > 25 && count[Trends.KCAL] > 25, java.util.Arrays.toString(count));
        check("#374 watch only: no HRV or temperature (a watch has none), nothing from the ring", count[Trends.HRV] == 0 && count[Trends.TEMP] == 0
                && counts(w, Trends.RING)[Trends.ASLEEP] == 0, null);
        // the demo's nights listened (8 weeks, the phone's) are days of its history too, so up to 57 days, still under two months
        check("#374 watch only: under two months, so Trends says how many days there are", !Trends.enough(w, today) && Trends.daysSoFar(w, today) >= 35
                && Trends.daysSoFar(w, today) <= app.openring.core.SleepSounds.DEMO_LISTEN_DAYS + 1, Trends.daysSoFar(w, today));
        // only the phone: its steps and the screen time
        ShownNights.Devices phoneOnly = new ShownNights.Devices(MainDevice.PHONE, false, false, MainDevice.PHONE, 8000, 40);
        List<Trends.Day> p = TrendDays.read(db, today, now, Prefs.of(c).screenExcluded(), phoneOnly, z);
        int[] pc = counts(p, Trends.PHONE);
        System.out.println("    #374 phone only: " + java.util.Arrays.toString(pc));
        check("#374 phone only: steps and screen time from the phone", pc[Trends.STEPS] > 25 && pc[Trends.SCREEN] > 25, java.util.Arrays.toString(pc));
        int[] pr = counts(p, Trends.RING), pw = counts(p, Trends.WATCH);
        check("#374 phone only: no sleep, heart or ring values", pr[Trends.ASLEEP] + pw[Trends.ASLEEP] + pr[Trends.HRV] + pr[Trends.RHR] + pw[Trends.RHR] + pc[Trends.ASLEEP] == 0, null);
        // ring and watch, the watch as the main device: its nights where it has one, the ring's otherwise (ShownNights' rule)
        ShownNights.Devices both = new ShownNights.Devices(MainDevice.WATCH, true, true, -1, 8000, 40);
        List<Trends.Day> bw = TrendDays.read(db, today, now, Prefs.of(c).screenExcluded(), both, z);
        int[] bwW = counts(bw, Trends.WATCH), bwR = counts(bw, Trends.RING);
        check("#374 ring and watch, the watch main: the watch's nights in the five weeks, the ring's in the year", bwW[Trends.ASLEEP] > 25
                && bwR[Trends.ASLEEP] >= Demo.YEAR_DAYS, bwW[Trends.ASLEEP] + " " + bwR[Trends.ASLEEP]);
        Trends.View mixed = Trends.of(bw, Trends.ASLEEP, Trends.MONTHS, today);
        String ro = Trends.readout(mixed, mixed.indexOf(last), Locale.US);
        System.out.println("    #374 " + ro);
        check("#374 the readout of a month with ring and watch nights names both", ro.contains(" ring, ") && ro.endsWith(" watch"), ro);
        Demo.leave(c);
    }

    /** The events of one ring boot, as PipelineTest stores them. */
    static void putBoot(Db db, List<RingEvent> ev, int epoch, long t0, long end) {
        for (int i = 0; i < ev.size(); i += 4000) db.insertBatch(ev.subList(i, Math.min(ev.size(), i + 4000)), epoch, end);
        long lastDs = ev.get(ev.size() - 1).ds;
        db.insertPhoneAnchor(epoch, lastDs, t0 + (lastDs - Demo.DS0) / 10);
    }

    /** How many days have each measure from {@code src}. */
    static int[] counts(List<Trends.Day> days, int src) {
        int[] out = new int[Trends.COUNT];
        for (Trends.Day d : days) for (int m = 0; m < Trends.COUNT; m++) if (!Double.isNaN(d.v[m]) && d.src[m] == src) out[m]++;
        return out;
    }

    /** Clock minutes of a moment, as Further analysis reads a night's times. */
    static final class SleepClock {
        static double of(double unix, ZoneId z) {
            java.time.ZonedDateTime t = java.time.Instant.ofEpochSecond((long) unix).atZone(z);
            return t.getHour() * 60 + t.getMinute() + t.getSecond() / 60.0;
        }
    }

    /**
     * Nights count in the period of their stored day: across the clock change (the demo of 12 April 2026) bedtimes stay at their
     * clock times and each night is in the week and month of its day; on a trip (10 nights in Zurich, 5 in New York) each night
     * keeps its own clock.
     */
    static void clockChangeAndTrip() throws Exception {
        Context c = freshDb("trends-spring");
        ZoneId z = ZoneId.systemDefault();
        LocalDate today = LocalDate.parse("2026-04-12");
        long now = today.atTime(12, 0).atZone(z).toEpochSecond();
        Demo.enter(c, null, today, now);
        Db db = Db.get(c);
        List<Trends.Day> days = TrendDays.read(db, today, now, Prefs.of(c).screenExcluded(), ShownNights.Devices.RING, z);
        int filed = 0, nights = 0;
        for (String js : db.nightsJson("2000-01-01", today.toString(), true)) {
            JSONObject o = Json.parse(js);
            LocalDate d = LocalDate.parse(o.optString("day"));
            nights++;
            for (Trends.Day x : days) {
                if (!x.date.equals(d)) continue;
                double want = SleepClock.of(Json.d(o, "sleep_start"), Json.zone(o, z));
                if (Math.abs(x.v[Trends.BEDTIME] - want) < 1e-6) filed++;
            }
        }
        check("#374 every night is filed by its stored day with its own clock time (demo over the spring clock change)", filed == nights, filed + " of " + nights);
        Trends.View w = Trends.of(days, Trends.BEDTIME, Trends.WEEKS, today);
        int before = w.indexOf(LocalDate.parse("2026-03-22")), after = w.indexOf(LocalDate.parse("2026-04-05"));
        double jump = Math.abs(Trends.around(w.buckets.get(after).value, w.buckets.get(before).value));
        check("#374 bedtime keeps its clock time across the clock change (weeks before and after within 40 min)", jump < 40, jump);
        check("#374 Sunday 29 March (the clock change) is in the week of Monday 23 March", w.buckets.get(w.indexOf(LocalDate.parse("2026-03-29"))).start
                .equals(LocalDate.parse("2026-03-23")), null);
        Demo.leave(c);

        // a trip: the nights in New York are filed by their own day with New York clock times
        ZoneId zh = ZoneId.of("Europe/Zurich"), ny = ZoneId.of("America/New_York");
        long t0 = LocalDate.parse("2026-09-01").atStartOfDay(zh).toEpochSecond(), end0 = t0 + 11 * 86400L + 12 * 3600;
        long t1 = LocalDate.parse("2026-09-13").atStartOfDay(ny).toEpochSecond(), end1 = t1 + 6 * 86400L + 12 * 3600;
        Context tc = freshDb("trends-trip");
        Db tdb = Db.get(tc);
        for (int d = 2; d <= 12; d++) tdb.noteZone(LocalDate.parse("2026-09-01").plusDays(d - 1).atTime(8, 0).atZone(zh).toEpochSecond(), "Europe/Zurich");
        for (int d = 14; d <= 19; d++) tdb.noteZone(LocalDate.parse("2026-09-01").plusDays(d - 1).atTime(8, 0).atZone(ny).toEpochSecond(), "America/New_York");
        putBoot(tdb, Demo.history(t0, 10, end0, zh, new Random(21)), 1, t0, end0);
        putBoot(tdb, Demo.history(t1, 5, end1, ny, new Random(22)), 2, t1, end1);
        Analyzer.runAll(tc, null);
        LocalDate tday = LocalDate.parse("2026-09-19");
        List<Trends.Day> trip = TrendDays.read(tdb, tday, end1, new TreeSet<String>(), ShownNights.Devices.RING, zh);
        int ok = 0, all = 0, inNy = 0;
        for (String js : tdb.nightsJson("2000-01-01", tday.toString(), true)) {
            JSONObject o = Json.parse(js);
            LocalDate d = LocalDate.parse(o.optString("day"));
            all++;
            if (ny.getId().equals(o.optString("zone"))) inNy++;
            for (Trends.Day x : trip) {
                if (x.date.equals(d) && Math.abs(x.v[Trends.BEDTIME] - SleepClock.of(Json.d(o, "sleep_start"), Json.zone(o, zh))) < 1e-6) ok++;
            }
        }
        check("#374 trip: every night in its own day with the clock of the zone it was slept in", ok == all && inNy >= 4, ok + " of " + all + ", " + inNy + " in New York");
        // as Android stores them: org.json there writes the zones' slashes as \/ (code review of #413); the same bedtimes
        tdb.getWritableDatabase().execSQL("UPDATE nights SET json = replace(replace(json, 'America/New_York', 'America\\/New_York'), 'Europe/Zurich', 'Europe\\/Zurich')");
        long escaped = tdb.count("SELECT COUNT(*) FROM nights WHERE json LIKE '%America\\/New_York%'");
        List<Trends.Day> again = TrendDays.read(tdb, tday, end1, new TreeSet<String>(), ShownNights.Devices.RING, zh);
        int sameBed = 0, cmp = 0;
        for (int i = 0; i < trip.size(); i++) {
            double a = trip.get(i).v[Trends.BEDTIME], b = again.get(i).v[Trends.BEDTIME];
            if (Double.isNaN(a)) continue;
            cmp++;
            if (a == b) sameBed++;
        }
        check("#374 trip with zones stored as \"America\\/New_York\": the same bedtimes in New York clock time", escaped >= 4 && sameBed == cmp && cmp == all,
                escaped + " escaped, " + sameBed + " of " + cmp);
        Trends.View tw = Trends.of(trip, Trends.BEDTIME, Trends.MONTHS, tday);
        double[] r = tw.range();
        check("#374 trip: bedtimes in New York stay evening times, the band no wider than a few hours", r[1] - r[0] < 4 * 60, r[0] + " " + r[1]);
    }

    /**
     * Data safety (code review of #413): Re analyse all of the person's own database deletes and rebuilds every night and day,
     * also with a kv row demo_year_until in it (only the demo file keeps its made up year).
     */
    static void realReanalyse() throws Exception {
        ZoneId z = ZoneId.of("Europe/Zurich");
        long t0 = LocalDate.parse("2026-09-01").atStartOfDay(z).toEpochSecond(), end = t0 + 11 * 86400L + 12 * 3600;
        Context c = freshDb("trends-real");
        Db db = Db.get(c);
        check("#374 the person's own file", Db.REAL.equals(db.fileName), db.fileName);
        putBoot(db, Demo.history(t0, 10, end, z, new Random(21)), 1, t0, end);
        Analyzer.runAll(c, null);
        List<String> nights = db.nightsJson("2000-01-01", "2100-01-01", false);
        List<String[]> days = db.daysJson("2000-01-01", "2100-01-01");
        // a stray night and day before the events, and the demo's key in the kv table
        List<Object[]> stray = new ArrayList<Object[]>();
        double s = LocalDate.parse("2026-07-01").atTime(23, 0).atZone(z).toEpochSecond();
        stray.add(new Object[] {s, s + 7 * 3600, "2026-07-02", 1, 80, "{\"day\":\"2026-07-02\",\"main\":true,\"start\":" + s + "}"});
        db.replaceNights(s - 1, s + 1, stray);
        db.putDay("2026-07-02", "{\"date\":\"2026-07-02\",\"steps\":1000}");
        db.put(Demo.YEAR_UNTIL, "2026-08-30");
        Analyzer.runAll(c, null);
        List<String> nights2 = db.nightsJson("2000-01-01", "2100-01-01", false);
        List<String[]> days2 = db.daysJson("2000-01-01", "2100-01-01");
        boolean sameDays = days.size() == days2.size();
        for (int i = 0; sameDays && i < days.size(); i++) sameDays = days.get(i)[0].equals(days2.get(i)[0]) && days.get(i)[1].equals(days2.get(i)[1]);
        check("#374 data safety: Re analyse all of the own file deletes everything stored, also with demo_year_until in its kv",
                db.nightsJson("2026-07-02", "2026-07-02", false).isEmpty() && db.dayJson("2026-07-02") == null, null);
        check("#374 data safety: and rebuilds the same nights and days as before", nights.equals(nights2) && sameDays, nights.size() + " " + nights2.size());
    }

    /** Trends reads the history again only when its stamp changed: the same database gives the same stamp, a new row another. */
    static void stamp() throws Exception {
        Context c = freshDb("trends-stamp");
        Db db = Db.get(c);
        String a = TrendDays.stamp(db), b = TrendDays.stamp(db);
        db.putDay("2026-07-02", "{\"date\":\"2026-07-02\",\"steps\":1000}");
        String d = TrendDays.stamp(db);
        List<double[]> s = new ArrayList<double[]>();
        s.add(new double[] {1.8e9, 1.8e9 + 60});
        db.putScreen(s);
        String e = TrendDays.stamp(db);
        db.put("last_analysis", 12345);
        String f = TrendDays.stamp(db);
        System.out.println("    #374 stamp " + f);
        check("#374 stamp: unchanged without a change, new after a day, a screen session and an analysis", a.equals(b) && !a.equals(d) && !d.equals(e) && !e.equals(f), a + " / " + f);
    }

    /** {@code date} at {@code h}:{@code m} in {@code z}, unix seconds. */
    static double at(LocalDate date, int h, int m, ZoneId z) {
        return date.atTime(h, m).atZone(z).toEpochSecond();
    }

    /** The day {@code d} of a Trends read, null when it is not there. */
    static Trends.Day day(List<Trends.Day> days, LocalDate d) {
        for (Trends.Day x : days) if (x.date.equals(d)) return x;
        return null;
    }

    /** How many values (all measures of all days) come from {@code src}. */
    static int from(List<Trends.Day> days, int src) {
        int n = 0;
        for (int k : counts(days, src)) n += k;
        return n;
    }

    /**
     * Code review of #429: Trends counts a night by hand on a day without a device night, by the rule of Sleep
     * ({@code ShownNights.withHand}): a ring or watch night of the day, or one it overlaps, wins; with only the phone none. A save,
     * delete or Undo changes the stamp, so the page reads again.
     */
    static void handNights() throws Exception {
        ZoneId z = ZoneId.of("Europe/Zurich");
        long t0 = LocalDate.parse("2026-09-01").atStartOfDay(z).toEpochSecond(), end = t0 + 11 * 86400L + 12 * 3600;
        Context c = freshDb("trends-hand");
        Db db = Db.get(c);
        putBoot(db, Demo.history(t0, 10, end, z, new Random(21)), 1, t0, end);
        Analyzer.runAll(c, null);
        List<String> ringJs = db.nightsJson("2000-01-01", "2100-01-01", true);
        JSONObject firstNight = Json.parse(ringJs.get(0));
        LocalDate firstDay = LocalDate.parse(firstNight.optString("day")), lastDay = LocalDate.parse(Json.parse(ringJs.get(ringJs.size() - 1)).optString("day"));
        LocalDate free = lastDay.plusDays(2), today = free.plusDays(1);
        double now = at(today, 12, 0, z);
        Set<String> none = new TreeSet<String>();
        List<Trends.Day> before = TrendDays.read(db, today, now, none, ShownNights.Devices.RING, z);
        String s0 = TrendDays.stamp(db);
        // one under the ring's first night (stored, never counted), one on a day without any device night (one wake up of 20 min)
        app.openring.data.HandNights.save(db, app.openring.core.HandNight.snap(Json.d(firstNight, "start") + 900),
                app.openring.core.HandNight.snap(Json.d(firstNight, "end") - 900), new ArrayList<double[]>(), 1000);
        List<double[]> marks = new ArrayList<double[]>();
        marks.add(new double[] {at(free, 3, 0, z), at(free, 3, 20, z)});
        app.openring.data.HandNights.save(db, at(free.minusDays(1), 23, 0, z), at(free, 6, 45, z), marks, 1001);
        String s1 = TrendDays.stamp(db);
        List<Trends.Day> after = TrendDays.read(db, today, now, none, ShownNights.Devices.RING, z);
        Trends.Day h = day(after, free);
        JSONObject shown = null;
        for (JSONObject o : ShownNights.main(db, free, free, ShownNights.Devices.RING, app.openring.data.WatchHistory.dayZones(db, z))) shown = o;
        check("#427 Trends: a night by hand counts on a day without a device night (7 h 25 min asleep, 23:00 to 06:45, 1 wake up)", h != null
                && h.v[Trends.ASLEEP] == 445 && h.src[Trends.ASLEEP] == Trends.HAND && h.v[Trends.BEDTIME] == 23 * 60 && h.v[Trends.WAKE] == 6 * 60 + 45
                && h.v[Trends.WAKE_UPS] == 1 && h.src[Trends.BEDTIME] == Trends.HAND && h.src[Trends.WAKE_UPS] == Trends.HAND,
                h == null ? null : java.util.Arrays.toString(h.v));
        check("#427 Trends: its sleep score is the one Sleep shows for that night", shown != null && app.openring.data.HandNights.isHand(shown)
                && h.v[Trends.SLEEP_SCORE] == shown.optJSONObject("score").optInt("value") && h.src[Trends.SLEEP_SCORE] == Trends.HAND, shown);
        check("#427 Trends: no readiness, heart rate, HRV or temperature made up for it", h != null && Double.isNaN(h.v[Trends.READINESS]) && Double.isNaN(h.v[Trends.RHR])
                && Double.isNaN(h.v[Trends.HRV]) && Double.isNaN(h.v[Trends.TEMP]), null);
        boolean same = before.size() == after.size();
        for (int i = 0; same && i < before.size(); i++) {
            if (before.get(i).date.equals(free)) continue;
            same = java.util.Arrays.equals(before.get(i).v, after.get(i).v) && java.util.Arrays.equals(before.get(i).src, after.get(i).src);
        }
        check("#427 Trends: a ring night on the same day wins over the night by hand under it, every other day exactly as without them",
                same && day(after, firstDay).src[Trends.ASLEEP] == Trends.RING && from(after, Trends.HAND) == 5, from(after, Trends.HAND));
        app.openring.data.SleepHistory fa = app.openring.data.SleepHistory.load(db, "0000-01-01", today.toString(), z);
        int nights = counts(after, Trends.RING)[Trends.BEDTIME] + counts(after, Trends.HAND)[Trends.BEDTIME];
        check("#427 Trends counts the same nights as Further analysis", nights == fa.nights, nights + " " + fa.nights);
        Trends.View month = Trends.of(after, Trends.ASLEEP, Trends.MONTHS, today);
        String ro = Trends.readout(month, month.indexOf(free), Locale.US);
        System.out.println("    #427 " + ro);
        check("#427 Trends: the readout names the night by hand", ro.endsWith(", 1 by hand"), ro);
        // issue #459: the ring's nights at Calm detail with the night by hand in the same month: no "mixed" wake ups note
        List<Trends.Day> calm = TrendDays.read(db, today, now, none, ShownNights.Devices.RING, z);
        for (Trends.Day x : calm) if (x.src[Trends.WAKE_UPS] == Trends.RING) x.detail = app.openring.core.analysis.StageFilter.CALM;
        Trends.Day hb = day(calm, free);
        check("#459 Trends: Calm ring nights and a night by hand in one month, no mixed wake ups note", hb != null && hb.src[Trends.WAKE_UPS] == Trends.HAND
                && Trends.of(calm, Trends.WAKE_UPS, Trends.MONTHS, today).detail == app.openring.core.analysis.StageFilter.CALM,
                Trends.of(calm, Trends.WAKE_UPS, Trends.MONTHS, today).detail);
        // issue #459: the page's stamp follows every field of the devices, the age (a night by hand's score) and the goal too
        ShownNights.Devices a40 = new ShownNights.Devices(MainDevice.RING, true, false, -1, 8000, 40);
        check("#459 Trends stamp: the devices' key changes with the age and the goal, not without a change",
                a40.key().equals(new ShownNights.Devices(MainDevice.RING, true, false, -1, 8000, 40).key())
                && !a40.key().equals(new ShownNights.Devices(MainDevice.RING, true, false, -1, 8000, 41).key())
                && !a40.key().equals(new ShownNights.Devices(MainDevice.RING, true, false, -1, 9000, 40).key())
                && !a40.key().equals(new ShownNights.Devices(MainDevice.WATCH, true, false, -1, 8000, 40).key()), a40.key());
        double s40 = day(TrendDays.read(db, today, now, none, a40, z), free).v[Trends.SLEEP_SCORE];
        double s80 = day(TrendDays.read(db, today, now, none, new ShownNights.Devices(MainDevice.RING, true, false, -1, 8000, 80), z), free).v[Trends.SLEEP_SCORE];
        check("#459 Trends: the age changes a night by hand's sleep score (so the stamp needs it)", !Double.isNaN(s40) && !Double.isNaN(s80) && s40 != s80,
                s40 + " " + s80);
        // only the phone: no night at all, as on Sleep
        ShownNights.Devices phoneOnly = new ShownNights.Devices(MainDevice.PHONE, false, false, MainDevice.PHONE, 8000, 40);
        check("#427 Trends with only the phone: no night by hand", from(TrendDays.read(db, today, now, none, phoneOnly, z), Trends.HAND) == 0, null);
        // only the watch (no ring shown, no watch night): both nights by hand, as Sleep shows them then
        ShownNights.Devices watchOnly = new ShownNights.Devices(MainDevice.WATCH, false, true, MainDevice.WATCH, 8000, 40);
        List<Trends.Day> wo = TrendDays.read(db, today, now, none, watchOnly, z);
        check("#427 Trends with only the watch and no watch night: both nights by hand", counts(wo, Trends.HAND)[Trends.ASLEEP] == 2
                && day(wo, firstDay).src[Trends.ASLEEP] == Trends.HAND, counts(wo, Trends.HAND)[Trends.ASLEEP]);
        // a watch night over it wins (ring and watch)
        double wEnd = at(free, 7, 0, z);
        // a watch is there (a raw message, as WatchStore.any reads it) with one night of sleep pieces
        db.getWritableDatabase().execSQL("INSERT INTO watch_raw(session, seq, device, type, body, captured) VALUES (1, 1, 'w', 0, X'00', ?)", new Object[] {wEnd});
        int[][] pieces = {{app.openring.core.withings.Records.LIGHT, 3}, {app.openring.core.withings.Records.DEEP, 2}, {app.openring.core.withings.Records.REM, 2}};
        long pt = (long) wEnd - 7 * 3600;
        for (int[] x : pieces) {
            db.getWritableDatabase().execSQL("INSERT INTO watch_sleep(device, start, dur, stage) VALUES (?, ?, ?, ?)", new Object[] {"w", pt, x[1] * 3600, x[0]});
            pt += x[1] * 3600L;
        }
        ShownNights.Devices both = new ShownNights.Devices(MainDevice.RING, true, true, -1, 8000, 40);
        Trends.Day bw = day(TrendDays.read(db, today, now, none, both, z), free);
        check("#427 Trends: a watch night of the same night wins over the night by hand", bw != null && bw.src[Trends.ASLEEP] == Trends.WATCH
                && bw.src[Trends.BEDTIME] == Trends.WATCH, bw == null ? null : bw.src[Trends.ASLEEP]);
        db.getWritableDatabase().execSQL("DELETE FROM watch_sleep");
        db.getWritableDatabase().execSQL("DELETE FROM watch_raw");
        // delete and Undo: the stamp changes each time, the night goes and comes back
        String s1b = TrendDays.stamp(db);
        app.openring.data.HandNights.remove(db, 1001);
        String s2 = TrendDays.stamp(db);
        Trends.Day gone = day(TrendDays.read(db, today, now, none, ShownNights.Devices.RING, z), free);
        app.openring.data.HandNights.undoRemove(db, 1001);
        String s3 = TrendDays.stamp(db);
        Trends.Day back = day(TrendDays.read(db, today, now, none, ShownNights.Devices.RING, z), free);
        check("#427 Trends stamp: changes after a save, a delete and an Undo", !s0.equals(s1) && !s1b.equals(s2) && !s2.equals(s3), s0 + " / " + s1 + " / " + s2 + " / " + s3);
        check("#427 Trends: a deleted night by hand is not counted, after Undo it is again", gone != null && Double.isNaN(gone.v[Trends.ASLEEP])
                && back != null && back.v[Trends.ASLEEP] == 445 && back.src[Trends.ASLEEP] == Trends.HAND, null);
        // a change (a new row, the old one marked gone) and its Undo change the stamp too
        app.openring.data.HandNights.Saved ch = app.openring.data.HandNights.save(db, at(free.minusDays(1), 23, 30, z), at(free, 6, 45, z), marks, 1002, 1001);
        String s4 = TrendDays.stamp(db);
        double changed = day(TrendDays.read(db, today, now, none, ShownNights.Devices.RING, z), free).v[Trends.ASLEEP];
        app.openring.data.HandNights.undo(db, ch);
        String s5 = TrendDays.stamp(db);
        check("#427 Trends: a change counts the new times, its Undo the old ones, the stamp changes each time", changed == 415 && !s3.equals(s4) && !s4.equals(s5)
                && day(TrendDays.read(db, today, now, none, ShownNights.Devices.RING, z), free).v[Trends.ASLEEP] == 445, changed);
        // a night by hand before any device's data: Trends starts with it
        LocalDate early = firstDay.minusDays(20);
        app.openring.data.HandNights.save(db, at(early.minusDays(1), 22, 0, z), at(early, 6, 0, z), new ArrayList<double[]>(), 1003);
        List<Trends.Day> longer = TrendDays.read(db, today, now, none, ShownNights.Devices.RING, z);
        check("#427 Trends starts with a night by hand older than the ring's data", longer.get(0).date.equals(early) && longer.get(0).v[Trends.ASLEEP] == 480
                && longer.get(0).src[Trends.ASLEEP] == Trends.HAND, longer.get(0).date);
        // issue #459 (code review of 9295aa0): the ring's nights at Calm, nights by hand before, between none and after them:
        // Sleep's Further analysis has one level (Calm), no "each night at its own detail level" line, as Trends
        db.getWritableDatabase().execSQL("UPDATE nights SET json = replace(replace(json, '\"stage_detail\":0', '\"stage_detail\":2'), '\"stage_detail\":1', '\"stage_detail\":2')");
        long calmNights = db.count("SELECT COUNT(*) FROM nights WHERE main = 1 AND json LIKE '%\"stage_detail\":2%'");
        SleepHistory all = SleepHistory.load(db, "0000-01-01", today.toString(), z);
        boolean handFirst = app.openring.data.HandNights.withoutRingNight(db, "0000-01-01", today.toString(), z).size() == 2;
        check("#459 Sleep: Calm ring nights with nights by hand (the first night by hand), Further analysis at Calm, not mixed",
                calmNights == ringJs.size() && handFirst && all.nights == ringJs.size() + 2 && all.stageDetail == app.openring.core.analysis.StageFilter.CALM,
                calmNights + " " + all.nights + " " + all.stageDetail);
        SleepHistory onlyHand = SleepHistory.load(db, early.toString(), early.toString(), z);
        check("#459 Sleep: a period with only a night by hand counts as Detailed, as before", onlyHand.nights == 1
                && onlyHand.stageDetail == app.openring.core.analysis.StageFilter.DETAILED, onlyHand.nights + " " + onlyHand.stageDetail);
    }

    /** Three years of nights and days (copies of the demo's) and of screen sessions: read and grouped under 1.5 s. */
    static void threeYears() throws Exception {
        Context src = freshDb("trends-3y-src");
        ZoneId z = ZoneId.systemDefault();
        LocalDate today = LocalDate.parse("2026-11-18");
        long now = today.atTime(9, 41).atZone(z).toEpochSecond();
        Demo.enter(src, null, today, now);
        Db sdb = Db.get(src);
        List<String[]> pairs = new ArrayList<String[]>();
        for (String[] r : sdb.daysJson(today.minusDays(30).toString(), today.minusDays(2).toString())) {
            List<String> n = sdb.nightsJson(r[0], r[0], true);
            if (n.size() == 1) pairs.add(new String[] {r[0], n.get(0), r[1]});
        }
        Demo.leave(src);
        Context c = freshDb("trends-3y");
        final Db db = Db.get(c);
        final List<Object[]> nights = new ArrayList<Object[]>();
        final List<String[]> days = new ArrayList<String[]>();
        List<double[]> screen = new ArrayList<double[]>();
        Random r = new Random(3);
        LocalDate first = today.minusDays(3 * 365);
        for (LocalDate d = first; d.isBefore(today); d = d.plusDays(1)) {
            String[] p = pairs.get(r.nextInt(pairs.size()));
            LocalDate from = LocalDate.parse(p[0]);
            JSONObject n = Demo.moved(Json.parse(p[1]), from, d, z), dj = Demo.moved(Json.parse(p[2]), from, d, z);
            nights.add(new Object[] {Json.d(n, "start"), Json.d(n, "end"), d.toString(), 1, 80, n.toString()});
            days.add(new String[] {d.toString(), dj.toString()});
            for (int k = 0; k < 30; k++) {
                double a = d.atStartOfDay(z).toEpochSecond() + 7 * 3600 + r.nextInt(15 * 3600);
                screen.add(new double[] {a, a + 20 + r.nextInt(600)});
            }
        }
        db.inTransaction(new Runnable() {
            @Override
            public void run() {
                db.replaceNights(0, Double.MAX_VALUE, nights);
                for (String[] x : days) db.putDay(x[0], x[1]);
            }
        });
        db.putScreen(screen);
        db.putScreenRead(first.atStartOfDay(z).toEpochSecond(), now);
        // phase 3: a tag or two on every day of the three years (alcohol, meditation, stress in turn)
        final String[] tags = {"alcohol", "meditation", "stress"};
        final LocalDate tagFrom = first;
        final LocalDate tagTo = today;
        db.inTransaction(new Runnable() {
            @Override
            public void run() {
                int k = 0;
                for (LocalDate d = tagFrom; !d.isAfter(tagTo); d = d.plusDays(1), k++) {
                    db.getWritableDatabase().execSQL("INSERT OR REPLACE INTO life_days(day, tag, time, minutes, span, made, gone) VALUES (?, ?, NULL, NULL, NULL, ?, 0)",
                            new Object[] {d.toString(), tags[k % 3], 1.0e9 + k});
                    if (k % 2 == 0) db.getWritableDatabase().execSQL("INSERT OR REPLACE INTO life_days(day, tag, time, minutes, span, made, gone) VALUES (?, ?, NULL, NULL, NULL, ?, 0)",
                            new Object[] {d.toString(), tags[(k + 1) % 3], 1.0e9 + k});
                }
                // and a period of 5 days about every 30 days (code review of 1534c56: the cycle measures inside the timing)
                int n = 0;
                for (LocalDate d = tagFrom.plusDays(3); !d.plusDays(5).isAfter(tagTo); d = d.plusDays(28 + (n % 5)), n++) {
                    for (int j = 0; j < 5; j++) app.openring.data.Periods.setFlow(db, d.plusDays(j).toString(), j < 2 ? app.openring.data.Periods.HEAVY : app.openring.data.Periods.LIGHT, 1.0e9 + n * 10 + j);
                }
            }
        });
        // sleep sounds (issue #380, phase 2): a night listened every other night, 20 marks each (a snoring stretch, talking, coughs)
        final LocalDate soundFrom = first;
        final LocalDate soundTo = today;
        final ZoneId sz = z;
        db.inTransaction(new Runnable() {
            @Override
            public void run() {
                int k = 0;
                for (LocalDate d = soundFrom; d.isBefore(soundTo); d = d.plusDays(2), k++) {
                    double st = d.minusDays(1).atTime(23, 0).atZone(sz).toEpochSecond();
                    db.getWritableDatabase().execSQL("INSERT INTO sound_nights(start, stop, floor, clips, ended) VALUES (?, ?, -60, 20, 'time')",
                            new Object[] {st, st + 8 * 3600});
                    for (int j = 0; j < 20; j++) {
                        String kind = j == 0 ? "snore" : j % 3 == 0 ? "cough" : "talk";
                        double a = st + 1800 + j * 1200;
                        db.getWritableDatabase().execSQL("INSERT INTO sound_clips(start, stop, kind, peak, file, kept, gone) VALUES (?, ?, ?, -30, ?, 0, ?)",
                                new Object[] {a, a + (j == 0 ? 600 + (k % 7) * 60 : 4), kind, "s" + (long) (a * 1000) + ".m4a", j % 2});
                    }
                }
            }
        });
        // a first read warms the code up as a phone that opened the app has it; the second is timed
        TrendDays.read(db, today, now, new TreeSet<String>(), ShownNights.Devices.RING, z);
        TrendDays.logs(db, today, true, new int[1]);
        long t0 = System.nanoTime();
        List<Trends.Day> td = TrendDays.read(db, today, now, new TreeSet<String>(), ShownNights.Devices.RING, z);
        TrendDays.Logs logs = TrendDays.logs(db, today, true, new int[1]);
        long t1 = System.nanoTime();
        int periods = 0;
        for (int m = 0; m < Trends.COUNT; m++) {
            for (int p = 0; p < 3; p++) periods += Trends.of(td, m, p, today).buckets.size();
            Trends.compare(td, m, today, Locale.US);
        }
        // sleep sounds (issue #380, phase 2): both measures in every period, and this month against the last
        int soundPeriods = 0;
        for (int m : new int[] {Trends.SOUNDS, Trends.SNORE}) {
            for (int p = 0; p < 3; p++) soundPeriods += Trends.of(td, m, p, today).buckets.size();
            Trends.compare(td, m, today, Locale.US);
        }
        // phase 3: every factor in every period, its comparison, and its marks on time asleep
        int lifePeriods = 0;
        for (String k : logs.factors) {
            for (int p = 0; p < 3; p++) lifePeriods += Trends.counts(logs.life, k, k, p, today, td.get(0).date).buckets.size();
            Trends.lifeCompare(logs.life, k, k, today, td.get(0).date);
            Trends.View v = Trends.of(td, Trends.ASLEEP, Trends.WEEKS, today);
            TrendChange.drawn(v, null, TrendChange.events(td, Trends.ASLEEP, today, TrendChange.life(logs.life, k, k)));
        }
        // phase 3: cycle and period length in every period, with their lines
        int cyclePeriods = 0;
        for (int p = 0; p < 3; p++) {
            cyclePeriods += Trends.cycles(logs.cycles.cycles, p, today).buckets.size() + Trends.periods(logs.cycles.finished(), p, today).buckets.size();
        }
        String cycleLine = Trends.cycleLine(logs.cycles, today), periodLine = Trends.periodLine(logs.cycles.finished(), today);
        check("#374 phase 3, three years: about 36 periods logged, their cycles in every period", logs.cycles.periods.size() >= 36
                && logs.cycles.cycles.size() >= 35 && cyclePeriods > 0 && cycleLine.startsWith("Your last 6 cycles: ") && periodLine.startsWith("Your last 6 periods: "),
                logs.cycles.periods.size() + " periods, " + cyclePeriods + " buckets, " + cycleLine + " " + periodLine);
        check("#374 phase 3, three years: every day's tags read, three factors", logs.factors.size() == 3 && logs.life.size() == 3 * 365 + 1,
                logs.factors.size() + " " + logs.life.size());
        check("#374 phase 3, three years: " + lifePeriods + " periods of the factors", lifePeriods == 3 * (Trends.counts(logs.life, "alcohol", Trends.WEEKS, today, td.get(0).date).buckets.size()
                + Trends.counts(logs.life, "alcohol", Trends.MONTHS, today, td.get(0).date).buckets.size() + Trends.counts(logs.life, "alcohol", Trends.YEARS, today, td.get(0).date).buckets.size()), lifePeriods);
        double readMs = (t1 - t0) / 1e6, allMs = (System.nanoTime() - t0) / 1e6;
        // phase 2: "Did something change?" and the events of every measure, as the page works them out once per measure
        long t2 = System.nanoTime();
        int[] none = new int[1];
        List<TrendChange.Event> known = TrendDays.events(db, today, z, ShownNights.Devices.RING, none);
        for (int m = 0; m < Trends.MEASURES; m++) {
            if (!Trends.daily(m)) continue;
            TrendChange.of(td, m, today, Locale.US);
            TrendChange.events(td, m, today, known);
        }
        double changeMs = (System.nanoTime() - t2) / 1e6;
        System.out.printf(Locale.US, "    #374 phase 2, three years: did something change and the events of every measure in %.0f ms%n", changeMs);
        check("#374 phase 2: three years, every measure's change and events under 1 s (the sleep sounds' too)", changeMs < 1000, Math.round(changeMs) + " ms");
        System.out.printf(Locale.US, "    #374 three years (%d days, %d screen sessions): read in %.0f ms, every measure and period grouped in %.0f ms in all%n",
                td.size(), screen.size(), readMs, allMs);
        int asleep = 0, scr = 0;
        for (Trends.Day d : td) {
            if (!Double.isNaN(d.v[Trends.ASLEEP])) asleep++;
            if (!Double.isNaN(d.v[Trends.SCREEN])) scr++;
        }
        check("#374 three years: every night and every day of screen time read", asleep == 3 * 365 && scr >= 3 * 365, asleep + " " + scr);
        int listened = 0;
        boolean twenty = true;
        for (Trends.Day d : td) {
            if (Double.isNaN(d.v[Trends.SOUNDS])) continue;
            listened++;
            twenty &= d.v[Trends.SOUNDS] == 20 && d.v[Trends.SNORE] >= 10 && d.v[Trends.SNORE] <= 16 && d.listened == 480;
        }
        check("#380 phase 2, three years: every night listened read, 20 sounds each (half of them deleted), the others gaps", listened == (3 * 365 + 1) / 2
                && twenty && soundPeriods > 0, listened + " " + soundPeriods);
        check("#374 three years of nights, daily tags and nights listened read and grouped under 1.5 s", allMs < 1500, Math.round(allMs) + " ms");
        check("#374 three years: " + periods + " periods", periods > 13 * (156 + 36 + 3), periods);
    }

    /** Periods.ringNights before the day summaries were read field by field (code health): the reference, kept word for word. */
    static java.util.TreeMap<LocalDate, Double> oldRingNights(Db db, LocalDate from, LocalDate to, ZoneId zone) {
        android.database.sqlite.SQLiteDatabase d = db.getReadableDatabase();
        List<double[]> rows = new ArrayList<double[]>();
        android.database.Cursor c = d.rawQuery("SELECT start, stop FROM excluded", null);
        try {
            while (c.moveToNext()) rows.add(new double[] {c.getDouble(0), c.getDouble(1)});
        } finally {
            c.close();
        }
        app.openring.core.analysis.LeftOut left = app.openring.core.analysis.LeftOut.of(rows);
        java.util.TreeMap<LocalDate, Double> out = new java.util.TreeMap<LocalDate, Double>();
        c = d.rawQuery("SELECT day, json FROM days WHERE day >= ? AND day <= ? ORDER BY day", new String[] {from.toString(), to.toString()});
        try {
            while (c.moveToNext()) {
                JSONObject o = Json.parse(c.getString(1));
                double t = app.openring.core.analysis.TempRise.ringNight(Json.d(o, "temp"), Json.d(o, "asleep_min"));
                if (Double.isNaN(t)) continue;
                LocalDate day = LocalDate.parse(c.getString(0));
                if (!left.isEmpty() && left.overlaps(day.minusDays(1).atTime(18, 0).atZone(zone).toEpochSecond(), day.atTime(12, 0).atZone(zone).toEpochSecond())) continue;
                out.put(day, t);
            }
        } finally {
            c.close();
        }
        return out;
    }

    /**
     * Code health: the period tracker's ring nights read only temp and asleep_min from each day summary instead of parsing all
     * of it. The same nights and values as the old loop, on rows of every odd shape and on three years of the demo's day
     * summaries (heart rate of the day and burn profile included), with a night someone else wore the ring.
     */
    static void periodRingNights() throws Exception {
        ZoneId z = ZoneId.systemDefault();
        LocalDate today = LocalDate.parse("2026-11-18");
        Context src = freshDb("rings-src");
        Demo.enter(src, null, today, today.atTime(9, 41).atZone(z).toEpochSecond());
        Db sdb = Db.get(src);
        List<String[]> demoDays = new ArrayList<String[]>();
        for (String[] r : sdb.daysJson(today.minusDays(30).toString(), today.minusDays(2).toString())) {
            if (!Double.isNaN(Json.d(Json.parse(r[1]), "temp"))) demoDays.add(r);
        }
        Demo.leave(src);

        // rows of every shape, one per day
        Context c1 = freshDb("rings-odd");
        Db db = Db.get(c1);
        String[] odd = {
            "{\"temp\":35.21,\"asleep_min\":430}",
            "{\"asleep_min\":430}",
            "{\"temp\":null,\"asleep_min\":430}",
            "{\"temp\":35.3,\"asleep_min\":95}",
            "{\"temp\":35.31}",
            "{\"temp\":35.32,\"asleep_min\":null}",
            "{\"temp\":35.2,\"asleep_min\":4",
            "not json",
            "",
            "{\"temp\":\"35.4\",\"asleep_min\":430}",
            "{\"temp\":35.33,\"asleep_min\":\"100\"}",
            "{\"temp\":3.534e1,\"asleep_min\":4.3E2}",
            "{\"temp\":-0.5,\"asleep_min\":0}",
            "{\"temp\":35,\"asleep_min\":180}",
            "{\"temp\":35.35,\"asleep_min\":179.99}",
            "{\"temp\":{\"a\":1},\"asleep_min\":430}",
            "{\"temp\":[35.2],\"asleep_min\":430}",
            "{\"temp\":true,\"asleep_min\":430}",
            " { \"temp\" : 35.36 , \"asleep_min\" : 430 } ",
            "{\"radar\":{\"temp\":99},\"asleep_min\":430}",
            "{\"notes\":\"a \\\"temp\\\":1, b\",\"temp\":35.37}",
            "{\"hr_day\":[[1,60],[2,61]],\"temp\":35.38,\"met_profile\":[1.1,1.2],\"asleep_min\":400}",
            "{\"temp\":35.39,\"asleep_min\":400,}",
            "{}",
            "[35.2]",
            // numbers JSON does not write this way take the old way too (sign alone, plus, leading zero, hex, cut short)
            "{\"temp\":-,\"asleep_min\":430}",
            "{\"temp\":+35.2,\"asleep_min\":430}",
            "{\"temp\":035.2,\"asleep_min\":430}",
            "{\"temp\":0x23,\"asleep_min\":430}",
            "{\"temp\":35.,\"asleep_min\":430}",
            "{\"temp\":3.5e,\"asleep_min\":430}",
            "{\"temp\":3.5e+,\"asleep_min\":430}",
            "{\"temp\":35.2.1,\"asleep_min\":430}",
            "{\"temp\":NaN,\"asleep_min\":430}",
            "{\"temp\":35.41,\"asleep_min\":-0}",
            "{\"temp\":0.5,\"asleep_min\":1e+3}",
            "{\"temp\":0,\"asleep_min\":4.3e-0}",
            "{\"temp\":-35.42,\"asleep_min\":43E1}",
        };
        LocalDate first = today.minusDays(odd.length - 1);
        for (int i = 0; i < odd.length; i++) db.putDay(first.plusDays(i).toString(), odd[i]);
        java.util.TreeMap<LocalDate, Double> was = oldRingNights(db, first, today, z), now = Periods.ringNights(db, first, today, z);
        check("ring nights: every odd day summary gives what it gave before", was.equals(now), was.size() + " nights before, " + now.size() + " now");
        check("ring nights: the odd rows still give some nights and leave others out", was.size() >= 8 && was.size() < odd.length, was.keySet());

        // three years of the demo's real sized day summaries, 1 in 10 nights missing, a short night, a night left out
        Context c2 = freshDb("rings-3y");
        final Db big = Db.get(c2);
        final List<String[]> rows = new ArrayList<String[]>();
        Random r = new Random(11);
        final LocalDate from = today.minusDays(3 * 365);
        long bytes = 0;
        for (LocalDate d = from; !d.isAfter(today); d = d.plusDays(1)) {
            if (r.nextDouble() < 0.1) continue;
            String[] p = demoDays.get(r.nextInt(demoDays.size()));
            JSONObject o = Demo.moved(Json.parse(p[1]), LocalDate.parse(p[0]), d, z);
            if (r.nextDouble() < 0.03) o.put("asleep_min", 95);
            rows.add(new String[] {d.toString(), o.toString()});
            bytes += o.toString().length();
        }
        big.inTransaction(new Runnable() {
            @Override
            public void run() {
                for (String[] x : rows) big.putDay(x[0], x[1]);
            }
        });
        LocalDate left = today.minusDays(200);
        big.addExcluded(left.minusDays(1).atTime(23, 0).atZone(z).toEpochSecond(), left.atTime(3, 0).atZone(z).toEpochSecond(), 9100);
        java.util.TreeMap<LocalDate, Double> a = null, b = null;
        double oldMs = Double.MAX_VALUE, newMs = Double.MAX_VALUE;
        for (int k = 0; k < 4; k++) { // the first round warms the code up; the best of the other three counts
            long t0 = System.nanoTime();
            a = oldRingNights(big, from, today, z);
            long t1 = System.nanoTime();
            b = Periods.ringNights(big, from, today, z);
            long t2 = System.nanoTime();
            if (k > 0) {
                oldMs = Math.min(oldMs, (t1 - t0) / 1e6);
                newMs = Math.min(newMs, (t2 - t1) / 1e6);
            }
        }
        System.out.printf(Locale.US, "    ring nights, three years (%d day summaries, %d KB on average each): %.0f ms before, %.0f ms now%n",
                rows.size(), bytes / rows.size() / 1024, oldMs, newMs);
        check("ring nights: three years of day summaries give the same nights and temperatures as before", a.equals(b) && a.size() > 900, a.size() + " and " + b.size());
        check("ring nights: the night someone else wore the ring stays out", !b.containsKey(left), left);
        check("ring nights: every temperature bit for bit as before", sameBits(a, b), null);
    }

    static boolean sameBits(java.util.TreeMap<LocalDate, Double> a, java.util.TreeMap<LocalDate, Double> b) {
        if (a.size() != b.size()) return false;
        for (Map.Entry<LocalDate, Double> e : a.entrySet()) {
            if (Double.doubleToLongBits(e.getValue()) != Double.doubleToLongBits(b.get(e.getKey()))) return false;
        }
        return true;
    }

    /** Every row of the three sound tables and the clip files of {@code folder} (name and size), to show reading changes none. */
    static String soundRows(Db db, java.io.File folder) {
        StringBuilder b = new StringBuilder();
        String[][] tables = {{"sound_nights", "start, stop, floor, clips, ended"}, {"sound_clips", "start, stop, kind, peak, file, kept, gone"},
            {"sound_gaps", "start, stop, why"}};
        for (String[] t : tables) {
            int cols = t[1].split(",").length;
            android.database.Cursor c = db.getReadableDatabase().rawQuery("SELECT " + t[1] + " FROM " + t[0] + " ORDER BY start", null);
            try {
                while (c.moveToNext()) {
                    for (int i = 0; i < cols; i++) b.append(c.isNull(i) ? "null" : c.getString(i)).append(',');
                    b.append(';');
                }
            } finally {
                c.close();
            }
        }
        java.io.File[] fs = folder.listFiles();
        if (fs != null) {
            java.util.Arrays.sort(fs);
            for (java.io.File f : fs) b.append(f.getName()).append(':').append(f.length()).append(';');
        }
        return b.toString();
    }

    /**
     * Sleep sounds, phase 2 (issue #380): Trends reads the nights listened. The demo's night on its day (4 sounds with the deleted
     * one, snoring 14 min, 7 h 38 min listened) and its earlier nights of the 8 weeks before, each day as stored; on a made up file a night of 30 minutes and a running one are gaps, a quiet night
     * is 0, a night noted in Tokyo is that Tokyo morning's; "Delete all clips of this night" makes its day a gap; the stamp moves
     * with a night, a mark, a gap and a closed night; reading changes no row and no clip file.
     */
    static void sounds() throws Exception {
        ZoneId z = ZoneId.systemDefault();
        LocalDate today = LocalDate.parse("2026-11-18");
        long now = today.atTime(9, 41).atZone(z).toEpochSecond();
        Context c = freshDb("trends-sounds-demo");
        Demo.enter(c, null, today, now);
        Db db = Db.get(c);
        java.io.File demoFolder = app.openring.data.Sounds.folder(c, db);
        String before = soundRows(db, demoFolder);
        List<Trends.Day> td = TrendDays.read(db, today, now, new TreeSet<String>(), ShownNights.Devices.RING, z);
        Trends.Day t = day(td, today);
        System.out.println("    #380 demo night: " + (t == null ? null : t.v[Trends.SOUNDS] + " sounds, " + t.v[Trends.SNORE] + " min snoring, " + t.listened + " min listened"));
        check("#380 phase 2 demo: last night on today, 4 sounds (the deleted one too), snoring 14 min, 7 h 38 min listened", t != null
                && t.v[Trends.SOUNDS] == 4 && t.v[Trends.SNORE] == 14 && t.listened == 458 && t.src[Trends.SNORE] == Trends.PHONE, null);
        // the demo's earlier nights listened (tutorial run, shown since #533): about five in six of the 8 weeks before last night,
        // each day's Trends values exactly the stored nights' (Sounds.perDay), every day before them a gap, never a 0 for a day
        // not listened
        java.util.TreeMap<LocalDate, app.openring.core.SoundNights.Total> per = app.openring.data.Sounds.perDay(db, z, Double.NEGATIVE_INFINITY);
        LocalDate firstListened = today.minusDays(app.openring.core.SleepSounds.DEMO_LISTEN_DAYS);
        int listened = 0, same = 0, before8 = 0;
        for (Trends.Day x : td) {
            if (Double.isNaN(x.v[Trends.SOUNDS])) continue;
            listened++;
            if (x.date.isBefore(firstListened)) before8++;
            app.openring.core.SoundNights.Total pt = per.get(x.date);
            if (pt != null && x.v[Trends.SOUNDS] == pt.sounds && x.v[Trends.SNORE] == pt.snoreMin) same++;
        }
        System.out.println("    #380 demo: " + listened + " nights listened, " + per.size() + " stored days");
        check("#380 phase 2 demo: about five in six of the 8 weeks listened, last night too", listened >= app.openring.core.SleepSounds.DEMO_LISTEN_DAYS * 0.7
                && listened <= app.openring.core.SleepSounds.DEMO_LISTEN_DAYS + 1 && Trends.listened(td), listened);
        check("#380 phase 2 demo: each day's sounds and snoring are the stored nights' exactly", same == listened && per.size() == listened, same + " of " + listened);
        check("#380 phase 2 demo: no night listened before the 8 weeks (a gap, never 0)", before8 == 0, before8);
        check("#380 phase 2 demo: Sleep gets Sounds and Snoring", Trends.measures(Trends.G_SLEEP, false, Trends.listened(td)).length == 8, null);
        Trends.View v = Trends.of(td, Trends.SNORE, Trends.MONTHS, today);
        String ro = Trends.readout(v, v.indexOf(today), Locale.US);
        System.out.println("    #380 " + ro);
        int nov = 0;
        for (Trends.Day x : td) if (!Double.isNaN(x.v[Trends.SOUNDS]) && x.date.getMonthValue() == 11 && x.date.getYear() == 2026) nov++;
        check("#380 phase 2 demo: the readout counts November's nights listened", ro.startsWith("November 2026: snoring ") && ro.contains(", " + nov + " nights, listened "), ro);
        check("#380 phase 2 demo: reading changes no row and no clip file", soundRows(db, demoFolder).equals(before) && before.contains(".wav:"), null);
        Demo.leave(c);

        // a real file without a ring: a whole night, a short one, a running one, a quiet one, and the next night's marks kept apart
        Context r = freshDb("trends-sounds");
        Db rdb = Db.get(r);
        rdb.noteZone(at(today.minusDays(20), 12, 0, z), z.getId());
        double n1 = at(today.minusDays(6), 23, 0, z), n2 = at(today.minusDays(4), 23, 0, z), n3 = at(today.minusDays(1), 23, 30, z),
                n4 = at(today.minusDays(3), 22, 0, z);
        app.openring.data.Sounds.addNight(rdb, n1, n1 + 8 * 3600, -60.0, 3, "time");
        app.openring.data.Sounds.addClip(rdb, n1 + 3600, n1 + 3600 + 20 * 60, "snore", -30.0, "s1.m4a");
        app.openring.data.Sounds.addClip(rdb, n1 + 7200, n1 + 7204, "talk", -32.0, "s2.m4a");
        app.openring.data.Sounds.addMark(rdb, n1 + 9000, n1 + 9001, "cough", -28.0);
        app.openring.data.Sounds.addGap(rdb, n1 + 4 * 3600, n1 + 4 * 3600 + 600, "silence");
        // stopped by hand after 30 minutes, with a mark: no quiet night and no night of 1 sound
        app.openring.data.Sounds.addNight(rdb, n2, n2 + 1800, -60.0, 0, "hand");
        app.openring.data.Sounds.addMark(rdb, n2 + 60, n2 + 64, "talk", -30.0);
        app.openring.data.Sounds.addNight(rdb, n4, n4 + 7 * 3600, -60.0, 0, "time");
        app.openring.data.Sounds.addNight(rdb, n3, n3 + 3 * 3600, -60.0, 0, null);
        app.openring.data.Sounds.addMark(rdb, n3 + 600, n3 + 604, "talk", -30.0);
        String s0 = TrendDays.stamp(rdb);
        List<Trends.Day> rd = TrendDays.read(rdb, today, now, new TreeSet<String>(), ShownNights.Devices.RING, z);
        Trends.Day d1 = day(rd, today.minusDays(5)), d2 = day(rd, today.minusDays(3)), d3 = day(rd, today), d4 = day(rd, today.minusDays(2));
        check("#380 phase 2: Trends starts with the first night listened (no ring)", rd.size() > 0 && rd.get(0).date.equals(today.minusDays(5)), rd.isEmpty() ? null : rd.get(0).date);
        check("#380 phase 2: a whole night, 3 sounds with the deleted cough, snoring 20 min, 7 h 50 min listened", d1 != null && d1.v[Trends.SOUNDS] == 3
                && d1.v[Trends.SNORE] == 20 && d1.listened == 470, d1 == null ? null : d1.v[Trends.SOUNDS] + " " + d1.v[Trends.SNORE] + " " + d1.listened);
        check("#380 phase 2: 30 minutes listened is a gap, not a quiet night", d2 != null && Double.isNaN(d2.v[Trends.SOUNDS]) && Double.isNaN(d2.v[Trends.SNORE]), null);
        check("#380 phase 2: a night still running is a gap until it stops", d3 != null && Double.isNaN(d3.v[Trends.SOUNDS]), null);
        check("#380 phase 2: a quiet night listened is 0 and 0", d4 != null && d4.v[Trends.SOUNDS] == 0 && d4.v[Trends.SNORE] == 0 && d4.listened == 420, null);
        int days = 0;
        for (Trends.Day x : rd) if (!Double.isNaN(x.v[Trends.SOUNDS])) days++;
        check("#380 phase 2: only those two days have values", days == 2, days);
        // a mark stored again with the same times but another name (a cough that was a short snore): snoring minutes read again
        app.openring.data.Sounds.addMark(rdb, n1 + 9000, n1 + 9001, "snore", -28.0);
        String named = TrendDays.stamp(rdb);
        app.openring.data.Sounds.addMark(rdb, n1 + 9000, n1 + 9001, "cough", -28.0);
        check("#380 phase 2: a mark named anew with the same times moves the stamp, named back gives the old one", !named.equals(s0)
                && TrendDays.stamp(rdb).equals(s0), s0 + " " + named);
        // the stamp moves with a closed night, a mark, a gap, a removed night
        app.openring.data.Sounds.addNight(rdb, n3, n3 + 3 * 3600, -60.0, 0, "hand");
        String s1 = TrendDays.stamp(rdb);
        check("#380 phase 2: the running night closed by hand counts now (1 sound) and the stamp moved", !s0.equals(s1)
                && day(TrendDays.read(rdb, today, now, new TreeSet<String>(), ShownNights.Devices.RING, z), today).v[Trends.SOUNDS] == 1, s0 + " / " + s1);
        app.openring.data.Sounds.addMark(rdb, n4 + 3600, n4 + 3604, "talk", -30.0);
        String s2 = TrendDays.stamp(rdb);
        app.openring.data.Sounds.addGap(rdb, n4 + 7200, n4 + 7230, "system");
        String s3 = TrendDays.stamp(rdb);
        String before2 = soundRows(rdb, app.openring.data.Sounds.folder(r, rdb));
        TrendDays.read(rdb, today, now, new TreeSet<String>(), ShownNights.Devices.RING, z);
        check("#380 phase 2: reading a real file changes no row", soundRows(rdb, app.openring.data.Sounds.folder(r, rdb)).equals(before2), null);
        app.openring.data.Sounds.deleteNight(rdb, app.openring.data.Sounds.folder(r, rdb), n1);
        String s4 = TrendDays.stamp(rdb);
        Trends.Day gone = day(TrendDays.read(rdb, today, now, new TreeSet<String>(), ShownNights.Devices.RING, z), today.minusDays(5));
        check("#380 phase 2: the stamp moves with a mark, a gap and a deleted night", !s1.equals(s2) && !s2.equals(s3) && !s3.equals(s4), s2 + " / " + s3 + " / " + s4);
        check("#380 phase 2: Delete all clips of this night makes its day a gap", gone == null || Double.isNaN(gone.v[Trends.SOUNDS]), null);
        // a night started in Tokyo (noted there) belongs to the Tokyo morning: 11:00 Zurich time is 19:00 in Tokyo, the next day's
        Context k = freshDb("trends-sounds-tokyo");
        Db kdb = Db.get(k);
        double tk = at(today.minusDays(3), 11, 0, ZoneId.of("Europe/Zurich"));
        kdb.noteZone(tk - 86400, "Asia/Tokyo");
        app.openring.data.Sounds.addNight(kdb, tk, tk + 8 * 3600, -60.0, 0, "time");
        java.util.TreeMap<LocalDate, app.openring.core.SoundNights.Total> byDay = app.openring.data.Sounds.perDay(kdb, ZoneId.of("Europe/Zurich"), Double.NEGATIVE_INFINITY);
        check("#380 phase 2: a night noted in Tokyo is that Tokyo morning's (not the Zurich day's)", byDay.size() == 1 && byDay.firstKey().equals(today.minusDays(2))
                && app.openring.core.SleepSounds.nightDay(tk, ZoneId.of("Europe/Zurich")).equals(today.minusDays(3)), byDay.keySet());
    }
}
