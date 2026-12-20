import android.content.Context;

import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import app.openring.core.LifeTags;
import app.openring.core.analysis.CycleFactors;
import app.openring.core.analysis.Cycles;
import app.openring.core.analysis.FactorEffect;
import app.openring.core.analysis.cycleforecast.Methods;
import app.openring.data.Db;
import app.openring.data.Demo;
import app.openring.data.LifeEffects;
import app.openring.data.LifeLog;
import app.openring.data.Periods;

/**
 * Life factors phase 2 (issue #292) on the JVM: how the nights went after each factor, read from a database by
 * {@code data/LifeEffects}. The demo shows a clear factor, a number that is not clear yet, too few days and the period tracker's
 * factors; reading changes no stored row; the same history gives the same texts; three years under a time limit; a tag or a left
 * out time works it out again. Made up data only. Run by tests/run_pipeline.sh after ExportPipelineTest.
 */
public class EffectPipelineTest {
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
        System.out.println("Life factors and your nights (issue #292, phase 2)");
        demo();
        threeYears();
        cacheKey();
        ownTagZone();
        snoring();
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static List<FactorEffect.Result> read(Db db, LocalDate today, ZoneId z, boolean withCycles) {
        Cycles cy = null;
        if (withCycles) cy = Periods.measured(db, Periods.cycles(db, today), z);
        return LifeEffects.read(db, today, z, LifeLog.known(db), LifeLog.all(db), cy);
    }

    static FactorEffect.Result find(List<FactorEffect.Result> l, String key) {
        for (FactorEffect.Result r : l) if (r.factor.key.equals(key)) return r;
        return null;
    }

    /** Every stored night, day and life row, to show reading changes none. */
    static String stored(Db db) {
        StringBuilder b = new StringBuilder();
        for (String s : db.nightsJson("1900-01-01", "2999-01-01", false)) b.append(s.hashCode()).append(',');
        for (String[] r : db.daysJson("1900-01-01", "2999-01-01")) b.append(r[0]).append(r[1].hashCode()).append(',');
        b.append(db.count("SELECT COUNT(*) FROM life_days")).append(',').append(db.count("SELECT COUNT(*) FROM events"));
        return b.toString();
    }

    static void demo() throws Exception {
        Context c = freshDb("effect-demo");
        ZoneId z = ZoneId.systemDefault();
        LocalDate today = LocalDate.parse("2026-10-25");
        long now = today.atTime(9, 41).atZone(z).toEpochSecond();
        Demo.enter(c, null, today, now);
        Db db = Db.get(c);
        LocalDate last = Demo.yearLast(today);
        check("#292 demo: made up tags over the made up year, in the demo file", Db.DEMO.equals(db.fileName)
                && db.count("SELECT COUNT(*) FROM life_days WHERE day <= '" + last + "'") > 200
                && db.count("SELECT COUNT(*) FROM life_days WHERE tag = 'intimacy'") == 0, db.count("SELECT COUNT(*) FROM life_days"));
        String before = stored(db);
        LifeEffects.forget();
        long t0 = System.nanoTime();
        List<FactorEffect.Result> l = read(db, today, z, true);
        double ms = (System.nanoTime() - t0) / 1e6;
        System.out.println("    demo read and worked out in " + Math.round(ms) + " ms");
        for (FactorEffect.Result r : l) System.out.println("    " + r.factor.name + ": " + FactorEffect.status(r, Locale.US) + " | " + FactorEffect.headline(r, Locale.US)
                + (FactorEffect.overlapLine(r) == null ? "" : " | " + FactorEffect.overlapLine(r)));
        check("#292 demo: reading changes no stored night, day, tag or event", stored(db).equals(before), null);
        FactorEffect.Result alc = find(l, LifeTags.ALCOHOL), med = find(l, LifeTags.MEDITATION);
        check("#292 demo: Alcohol has a clear effect, HRV lower", alc != null && alc.clear() && alc.headline == FactorEffect.HRV && alc.m[FactorEffect.HRV].diff < 0,
                alc == null ? null : FactorEffect.status(alc, Locale.US));
        check("#292 demo: Meditation has a number that is not clear yet", med != null && med.state == FactorEffect.NUMBER && !med.clear(),
                med == null ? null : FactorEffect.status(med, Locale.US));
        // phase 3 (option A): the lines beside readiness and the night, from the same results; nothing stored, no score changed
        LifeTags.Known known = LifeLog.known(db);
        java.util.Map<LocalDate, List<String>> days = LifeLog.all(db);
        LocalDate y = today.minusDays(1);
        List<String> keys = known.keys(days.get(y));
        List<String> lines = FactorEffect.beside(l, keys, y, true, Locale.US);
        for (String s : lines) System.out.println("    beside: " + s);
        check("#292 phase 3 demo: yesterday's tags in the order of the logged line", keys.contains(LifeTags.ALCOHOL)
                && known.names(days.get(y)).size() == keys.size() && known.names(days.get(y)).indexOf("Alcohol") == keys.indexOf(LifeTags.ALCOHOL), keys);
        check("#292 phase 3 demo: Alcohol's line beside today's readiness, with last night", lines.size() >= 1 && lines.get(0).startsWith("After a day with Alcohol, your HRV is on average ")
                && lines.get(0).contains(" lower that night (clear, from " + alc.m[FactorEffect.HRV].nWith + " nights after it). Last night: "), lines);
        check("#292 phase 3 demo: no line for Meditation (not clear yet)", keys.contains(LifeTags.MEDITATION) && lines.size() == FactorEffect.beside(l,
                java.util.Arrays.asList(LifeTags.ALCOHOL), y, true, Locale.US).size() + FactorEffect.beside(l, java.util.Arrays.asList(LifeTags.SAUNA), y, true, Locale.US).size(), lines);
        LocalDate bare = null;
        for (int back = 2; back < 30 && bare == null; back++) {
            List<String> t = days.get(today.minusDays(back + 1));
            if (t == null || t.isEmpty()) bare = today.minusDays(back);
        }
        check("#292 phase 3 demo: a day after a day without tags gets no line", bare != null
                && FactorEffect.beside(l, known.keys(days.get(bare.minusDays(1))), bare.minusDays(1), false, Locale.US).isEmpty(), bare);
        LocalDate earlier = null;
        for (int back = 2; back < 60 && earlier == null; back++) {
            List<String> t = days.get(today.minusDays(back + 1));
            if (t != null && t.contains(LifeTags.ALCOHOL)) earlier = today.minusDays(back);
        }
        List<String> that = earlier == null ? null : FactorEffect.beside(l, known.keys(days.get(earlier.minusDays(1))), earlier.minusDays(1), false, Locale.US);
        check("#292 phase 3 demo: an earlier day after Alcohol says That night", that != null && that.size() >= 1 && that.get(0).startsWith("After a day with Alcohol, ")
                && that.get(0).contains(" That night: "), earlier + " " + that);
        check("#292 phase 3 demo: the lines change nothing stored (readiness and every score as before)", stored(db).equals(before), null);
        // screens.sh scrolls to these words to find each open row (issue #473): change both together
        check("#292 demo: the open rows' sentences start as screens.sh looks for them, After a day with Alcohol and After a day with Meditation",
                alc != null && med != null && FactorEffect.headline(alc, Locale.US).startsWith("After a day with Alcohol")
                        && FactorEffect.headline(med, Locale.US).startsWith("After a day with Meditation"),
                alc == null || med == null ? null : FactorEffect.headline(alc, Locale.US) + " | " + FactorEffect.headline(med, Locale.US));
        // the demo's nights listened (tutorial run, #533's Demo line): Alcohol's snoring line shows, with more snoring after it
        FactorEffect.Measure snore = alc.m[FactorEffect.SNORE];
        System.out.println("    demo snoring: " + FactorEffect.detail(alc, FactorEffect.SNORE, Locale.US) + " | " + FactorEffect.detail(med, FactorEffect.SNORE, Locale.US));
        check("#533 demo: Alcohol's row shows a snoring line from the demo's nights listened", FactorEffect.shown(alc, FactorEffect.SNORE)
                && snore.nWith >= 3 && snore.nWithout >= 20, snore.nWith + " " + snore.nWithout);
        check("#533 demo: more snoring after Alcohol", snore.diff > 4, snore.diff);
        int few = 0;
        for (FactorEffect.Result r : l) if (r.state == FactorEffect.FEW_WITH) few++;
        check("#292 demo: some factors have too few days yet (the count shows)", few >= 1, few);
        check("#292 demo: the period tracker's two factors", find(l, FactorEffect.KEY_PERIOD) != null && find(l, FactorEffect.KEY_OVULATION) != null, null);
        check("#292 demo: clear ones first", l.get(0).clear(), l.get(0).factor.name);
        check("#292 demo: no Intimacy", find(l, LifeTags.INTIMACY) == null, null);
        check("#292 demo: worked out in under a second", ms < 1000, ms);
        // kept while nothing changed; the same history gives the same texts when worked out again
        long t1 = System.nanoTime();
        List<FactorEffect.Result> again = read(db, today, z, true);
        double kept = (System.nanoTime() - t1) / 1e6;
        check("#292 demo: a second read while nothing changed is the kept result", again == l, kept);
        LifeEffects.forget();
        List<FactorEffect.Result> fresh = read(db, today, z, true);
        boolean same = fresh.size() == l.size();
        for (int i = 0; same && i < l.size(); i++) same = FactorEffect.headline(l.get(i), Locale.US).equals(FactorEffect.headline(fresh.get(i), Locale.US));
        check("#292 demo: the same history gives the same texts", same, null);
        // a tag changed: worked out again
        LifeLog.set(db, today.minusDays(2).toString(), LifeTags.MEDITATION, !LifeLog.on(db, today.minusDays(2).toString()).contains(LifeTags.MEDITATION), now);
        List<FactorEffect.Result> changed = read(db, today, z, true);
        check("#292 demo: a tag tapped works it out again", changed != fresh && find(changed, LifeTags.MEDITATION).nWith != find(fresh, LifeTags.MEDITATION).nWith,
                find(changed, LifeTags.MEDITATION).nWith + " " + find(fresh, LifeTags.MEDITATION).nWith);
        // a left out time over one of Alcohol's nights: that night is skipped
        FactorEffect.Result a0 = find(changed, LifeTags.ALCOHOL);
        LocalDate tagDay = null;
        for (int i = a0.points.size() - 1; i >= 0 && tagDay == null; i--) if (a0.with.get(i)) tagDay = a0.points.get(i).tagDay;
        double s = tagDay.atTime(23, 0).atZone(z).toEpochSecond();
        db.addExcluded(s, s + 3600, 1234567);
        FactorEffect.Result a1 = find(read(db, today, z, true), LifeTags.ALCOHOL);
        check("#292 demo: a night in a left out time is skipped", a1.nWith == a0.nWith - 1, a0.nWith + " " + a1.nWith);
        periodFactors(db, today, z);
        Demo.leave(c);
    }

    /** Three years of day summaries and five tags: read and worked out well under a second, the second read from memory. */
    static void threeYears() throws Exception {
        Context c = freshDb("effect-3y");
        Db db = Db.get(c);
        ZoneId z = ZoneId.systemDefault();
        LocalDate today = LocalDate.parse("2026-11-20");
        Random r = new Random(292);
        StringBuilder profile = new StringBuilder("[");
        for (int i = 0; i < 96; i++) profile.append(i == 0 ? "" : ",").append(Math.round(r.nextDouble() * 400) / 100.0);
        profile.append(']');
        db.getWritableDatabase().beginTransaction();
        try {
            for (int i = 3 * 365; i >= 0; i--) {
                LocalDate d = today.minusDays(i);
                String js = "{\"date\":\"" + d + "\",\"steps\":" + (6000 + r.nextInt(6000)) + ",\"met_profile\":" + profile
                        + ",\"readiness\":{\"value\":" + (60 + r.nextInt(30)) + ",\"contributors\":[{\"label\":\"Resting heart rate\",\"value\":80}]},\"rhr\":"
                        + (50 + r.nextInt(6)) + ",\"hrv\":" + (40 + r.nextInt(20)) + ",\"temp\":" + (35.6 + r.nextInt(40) / 100.0) + ",\"sleep_score\":"
                        + (70 + r.nextInt(20)) + ",\"asleep_min\":" + (380 + r.nextInt(80)) + "}";
                db.putDay(d.toString(), js);
            }
            db.getWritableDatabase().setTransactionSuccessful();
        } finally {
            db.getWritableDatabase().endTransaction();
        }
        String[] tags = {LifeTags.MEDITATION, LifeTags.ALCOHOL, LifeTags.STRESS, LifeTags.WORKOUT, LifeTags.SAUNA};
        for (int i = 3 * 365; i >= 1; i--) {
            for (int k = 0; k < tags.length; k++) if (r.nextInt(5 + k) == 0) LifeLog.set(db, today.minusDays(i).toString(), tags[k], true, 1000);
        }
        String before = stored(db);
        LifeEffects.forget();
        long t0 = System.nanoTime();
        List<FactorEffect.Result> l = read(db, today, z, false);
        double ms = (System.nanoTime() - t0) / 1e6;
        long t1 = System.nanoTime();
        read(db, today, z, false);
        double kept = (System.nanoTime() - t1) / 1e6;
        System.out.println("    3 years, 5 factors: " + Math.round(ms) + " ms, kept " + Math.round(kept) + " ms");
        check("#292 3 years: every factor worked out", l.size() == 5, l.size());
        check("#292 3 years: well under a second", ms < 1000, ms);
        check("#292 3 years: the kept result in under 50 ms", kept < 50, kept);
        check("#292 3 years: only the 365 days are compared", l.get(0).nWith + l.get(0).nWithout <= FactorEffect.DAYS, l.get(0).nWith + l.get(0).nWithout);
        check("#292 3 years: reading changes nothing stored", stored(db).equals(before), null);
        int clear = 0;
        for (FactorEffect.Result x : l) if (x.clear()) clear++;
        // random values and 5 factors at 99 %: one clear by chance can happen (about 1 time in 20), two hardly (1 in 1000)
        check("#292 3 years: random values, at most one factor clear by chance", clear <= 1, clear);
    }

    /** Code review of 418df41: the kept result's key tells sets of days apart whose hash is the same (3 and 6 against 4 and 5). */
    static void cacheKey() {
        java.util.Set<LocalDate> a = new java.util.HashSet<LocalDate>(java.util.Arrays.asList(LocalDate.parse("2026-11-03"), LocalDate.parse("2026-11-06"))),
                b = new java.util.HashSet<LocalDate>(java.util.Arrays.asList(LocalDate.parse("2026-11-04"), LocalDate.parse("2026-11-05")));
        check("#292 cache key: two sets with the same hash give different keys", a.hashCode() == b.hashCode() && !LifeEffects.days(a).equals(LifeEffects.days(b)),
                LifeEffects.days(a) + " " + LifeEffects.days(b));
        check("#292 cache key: the same days give the same key", LifeEffects.days(a).equals(LifeEffects.days(new java.util.TreeSet<LocalDate>(a))), null);
    }

    /**
     * Issue #383, phase 2: the demo's made up tags beside each period of "How close the estimates were", as {@code DayData} works
     * them out: Illness only on the cycle with the made up ill week, Holiday and Travel on the newest period, the cycles before the
     * made up year unknown, no Intimacy; reading changes nothing stored.
     */
    static void periodFactors(Db db, LocalDate today, ZoneId z) {
        String before = stored(db);
        Cycles cy = Periods.measured(db, Periods.cycles(db, today).withMethod(Methods.BEST), z);
        app.openring.core.analysis.cycleforecast.Backtest.Score use = cy.backtest().of(cy.methodId);
        long t0 = System.nanoTime();
        CycleFactors cf = CycleFactors.of(cy, use, LifeEffects.tagFactors(LifeLog.known(db), LifeLog.all(db), z));
        double ms = (System.nanoTime() - t0) / 1e6;
        StringBuilder chips = new StringBuilder();
        for (FactorEffect.Factor f : cf.chips) {
            chips.append(f.key).append(' ');
            System.out.println("    #383 demo, " + f.name + ": " + cf.line(f.key, Locale.US));
        }
        int last = cf.periods.size() - 1;
        System.out.println("    #383 demo, the newest period's readout: " + cf.tip(last, null, Locale.US).replace("\n", " / ") + " (" + Math.round(ms) + " ms)");
        check("#383 demo: one dot for each scored period", cf.periods.size() == use.n && use.n > 20, use.n);
        int ill = 0;
        boolean illRight = true;
        LocalDate illFrom = Demo.illFrom(today);
        for (int i = 0; i < cf.periods.size(); i++) {
            if (cf.state(i, LifeTags.ILLNESS) != CycleFactors.WITH) continue;
            ill++;
            Cycles.Cycle k = cf.periods.get(i).cycle;
            illRight &= !illFrom.isBefore(k.start) && illFrom.isBefore(k.next);
        }
        check("#383 demo: Illness on exactly the cycle with the made up ill week", ill == 1 && illRight, ill);
        check("#383 demo: Holiday and Travel on the newest period", cf.state(last, LifeTags.HOLIDAY) == CycleFactors.WITH
                && cf.state(last, LifeTags.TRAVEL) == CycleFactors.WITH && cf.newest(LifeTags.TRAVEL) == last, cf.periods.get(last).logged.keySet());
        check("#383 demo: the cycles before the made up year are unknown, their readout says so", cf.state(0, LifeTags.ILLNESS) == CycleFactors.UNKNOWN
                && cf.tip(0, null, Locale.US).startsWith("Before you started logging life factors"), cf.tip(0, null, Locale.US));
        check("#383 demo: the chips hold Illness, Travel and Meditation, never Intimacy", cf.offered(LifeTags.ILLNESS) && cf.offered(LifeTags.TRAVEL)
                && cf.offered(LifeTags.MEDITATION) && !cf.offered(LifeTags.INTIMACY), chips);
        check("#383 demo: Illness reads as the decisions' sentence", cf.line(LifeTags.ILLNESS, Locale.US).startsWith("The period on ")
                && cf.line(LifeTags.ILLNESS, Locale.US).endsWith("; you logged Illness that cycle (" + Demo.ILL_DAYS + " days)."), cf.line(LifeTags.ILLNESS, Locale.US));
        check("#383 demo: reading changes nothing stored", stored(db).equals(before), null);
        check("#383 demo: worked out in under 100 ms", ms < 100, ms);
    }

    /**
     * Review of #488: the date line test in ForecastTest worked out the made day itself, so it could not fail on a zone bug. Here
     * the real conversion, {@link LifeEffects#tagFactors}, turns an own tag's key (the moment it was made, in millis) into its
     * made day: made at 23:50 in Honolulu on the first day of a cycle (09:50 the next day in UTC, the next evening in Auckland),
     * logged only in the cycle after. In Honolulu that cycle counts as without it and the cycle before is unknown; a conversion in
     * any other zone would make the day after, and the cycle unknown. The phone's own zone (the JVM default) must not matter.
     */
    static void ownTagZone() {
        int[] h = {29, 28, 30, 29, 28, 29, 30};
        java.util.TreeMap<LocalDate, Integer> log = new java.util.TreeMap<LocalDate, Integer>();
        LocalDate s = LocalDate.of(2023, 1, 9);
        for (int i = 0; i <= h.length; i++) {
            for (int k = 0; k < 5; k++) log.put(s.plusDays(k), k < 2 ? Cycles.HEAVY : Cycles.MEDIUM);
            if (i < h.length) s = s.plusDays(h[i]);
        }
        Cycles cy = Cycles.of(log, null, s.plusDays(6));
        app.openring.core.analysis.cycleforecast.Backtest.Score use = cy.backtest().of(cy.methodId);
        CycleFactors none = CycleFactors.of(cy, use, new java.util.ArrayList<FactorEffect.Factor>());
        int j = none.periods.size() - 2;
        boolean shape = j >= 1 && none.periods.get(j - 1).cycle.next.equals(none.periods.get(j).cycle.start);
        check("#383 review: two scored cycles in a row before the newest", shape, none.periods.size());
        if (!shape) return;
        LocalDate start = none.periods.get(j).cycle.start;
        ZoneId hnl = ZoneId.of("Pacific/Honolulu");
        long millis = start.atTime(23, 50).atZone(hnl).toInstant().toEpochMilli();
        String own = LifeTags.ownKey(millis);
        LifeTags.Known known = new LifeTags.Known(java.util.Arrays.asList(new LifeTags.Choice(own, "Market visit", null, null, false)));
        java.util.Map<LocalDate, List<String>> days = new java.util.TreeMap<LocalDate, List<String>>();
        days.put(none.periods.get(j + 1).cycle.start.plusDays(2), java.util.Arrays.asList(own));
        // logging started long before (a factor counts from the first day anything was logged, an own tag from its made day)
        days.put(none.periods.get(0).cycle.start, java.util.Arrays.asList(LifeTags.ILLNESS));
        java.util.TimeZone was = java.util.TimeZone.getDefault();
        boolean same = true;
        String first = null;
        try {
            for (String phone : new String[] {"UTC", "Pacific/Auckland", "Pacific/Honolulu", "Europe/Zurich"}) {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(phone));
                CycleFactors cf = CycleFactors.of(cy, use, LifeEffects.tagFactors(known, days, hnl));
                String got = cf.state(j - 1, own) + " " + cf.state(j, own) + " " + cf.state(j + 1, own);
                if (first == null) first = got;
                same &= got.equals(first);
            }
        } finally {
            java.util.TimeZone.setDefault(was);
        }
        String want = CycleFactors.UNKNOWN + " " + CycleFactors.WITHOUT + " " + CycleFactors.WITH;
        check("#383 review: made in Honolulu on a cycle's first day: the cycle before unknown, that cycle without, the next with", want.equals(first), first);
        check("#383 review: the phone's zone does not change it", same, null);
        CycleFactors auckland = CycleFactors.of(cy, use, LifeEffects.tagFactors(known, days, ZoneId.of("Pacific/Auckland")));
        check("#383 review: the zone given is the one used (in Auckland it was made the next day, so that cycle is unknown)",
                auckland.state(j, own) == CycleFactors.UNKNOWN && auckland.state(j + 1, own) == CycleFactors.WITH, auckland.state(j, own));
        LifeTags.Known gone = new LifeTags.Known(java.util.Arrays.asList(new LifeTags.Choice(own, "Market visit", null, null, true)));
        boolean left = true;
        for (FactorEffect.Factor f : LifeEffects.tagFactors(gone, days, hnl)) left &= !f.key.equals(own);
        check("#383 review: a removed own tag gives no factor", left, null);
    }

    /**
     * Sleep sounds, phase 2 (issue #380): snoring minutes of the nights listened as a fifth measure, read by LifeEffects. A made up
     * year and a half of day summaries, Alcohol on about one day in four and a night listened every other night with 10 more minutes
     * of snoring after Alcohol: snoring clear for Alcohol; every ring measure and row text the same as before any night was listened;
     * a night listened works it out again (the stamp); reading changes no row; 455 days with 20 marks a night well under a second.
     */
    static void snoring() throws Exception {
        Context c = freshDb("effect-snoring");
        final Db db = Db.get(c);
        final ZoneId z = ZoneId.systemDefault();
        final LocalDate today = LocalDate.parse("2026-11-20");
        final Random r = new Random(380);
        db.getWritableDatabase().beginTransaction();
        try {
            for (int i = 540; i >= 0; i--) {
                LocalDate d = today.minusDays(i);
                db.putDay(d.toString(), "{\"date\":\"" + d + "\",\"rhr\":" + (50 + r.nextInt(6)) + ",\"hrv\":" + (40 + r.nextInt(20)) + ",\"temp\":"
                        + (35.6 + r.nextInt(40) / 100.0) + ",\"sleep_score\":" + (70 + r.nextInt(20)) + ",\"asleep_min\":" + (380 + r.nextInt(80)) + "}");
            }
            db.getWritableDatabase().setTransactionSuccessful();
        } finally {
            db.getWritableDatabase().endTransaction();
        }
        final java.util.Set<LocalDate> alcohol = new java.util.HashSet<LocalDate>();
        for (int i = 540; i >= 1; i--) {
            if (r.nextInt(4) != 0) continue;
            alcohol.add(today.minusDays(i));
            LifeLog.set(db, today.minusDays(i).toString(), LifeTags.ALCOHOL, true, 1000);
        }
        for (int i = 540; i >= 1; i--) if (r.nextInt(3) == 0) LifeLog.set(db, today.minusDays(i).toString(), LifeTags.MEDITATION, true, 1000);
        LifeEffects.forget();
        List<FactorEffect.Result> plain = read(db, today, z, false);
        String plainText = ringText(plain);
        // a night listened every other night (23:00 to 07:00), a snoring stretch of about 12 minutes, 10 more after Alcohol, and 19 other marks
        db.inTransaction(new Runnable() {
            @Override
            public void run() {
                for (int i = 540; i >= 0; i -= 2) {
                    LocalDate morning = today.minusDays(i);
                    double st = morning.minusDays(1).atTime(23, 0).atZone(z).toEpochSecond();
                    db.getWritableDatabase().execSQL("INSERT INTO sound_nights(start, stop, floor, clips, ended) VALUES (?, ?, -60, 20, 'time')", new Object[] {st, st + 8 * 3600});
                    double snore = Math.max(1, 12 + r.nextGaussian() * 4 + (alcohol.contains(morning.minusDays(1)) ? 10 : 0));
                    for (int j = 0; j < 20; j++) {
                        double a = st + 1800 + j * 1300;
                        db.getWritableDatabase().execSQL("INSERT INTO sound_clips(start, stop, kind, peak, file, kept, gone) VALUES (?, ?, ?, -30, ?, 0, 1)",
                                new Object[] {a, a + (j == 0 ? snore * 60 : 4), j == 0 ? "snore" : "talk", ""});
                    }
                }
            }
        });
        String rows = soundRows(db) + stored(db);
        long t0 = System.nanoTime();
        List<FactorEffect.Result> with = read(db, today, z, false);
        double ms = (System.nanoTime() - t0) / 1e6;
        System.out.println("    #380 455 days, 20 marks a night listened every other night: " + Math.round(ms) + " ms");
        FactorEffect.Result alc = find(with, LifeTags.ALCOHOL), med = find(with, LifeTags.MEDITATION);
        check("#380 phase 2: a night listened works the kept result out again", with != plain, null);
        FactorEffect.Measure s = alc.m[FactorEffect.SNORE];
        System.out.println("    " + FactorEffect.detail(alc, FactorEffect.SNORE, Locale.US) + " | " + FactorEffect.detail(med, FactorEffect.SNORE, Locale.US));
        check("#380 phase 2: snoring clear for Alcohol, about 10 min more, only listened nights", s.clear() && s.diff > 6 && s.diff < 14
                && s.nWith + s.nWithout <= 183 && s.nWith + s.nWithout > 150, s.diff + " " + s.nWith + " " + s.nWithout);
        check("#380 phase 2: snoring not clear for Meditation (no effect made up)", !med.m[FactorEffect.SNORE].clear() && med.m[FactorEffect.SNORE].enough(), med.m[FactorEffect.SNORE].diff);
        check("#380 phase 2: every ring measure, count and text as before any night was listened", ringText(with).equals(plainText), null);
        check("#380 phase 2: the detail line shows for a listener", FactorEffect.shown(alc, FactorEffect.SNORE) && !FactorEffect.shown(plain.get(0), FactorEffect.SNORE), null);
        check("#380 phase 2: reading changes no row", (soundRows(db) + stored(db)).equals(rows), null);
        check("#380 phase 2: well under a second", ms < 1000, ms);
        // a listened night whose morning has no ring night (the ring charged overnight, worn only in the daytime) gives no snoring
        LocalDate dayOnly = today.minusDays(10); // listened (every other night from today)
        db.putDay(dayOnly.toString(), "{\"date\":\"" + dayOnly + "\",\"steps\":5000,\"asleep_min\":null,\"rhr\":null,\"hrv\":null,\"temp\":null}");
        LifeEffects.forget();
        FactorEffect.Measure s2 = find(read(db, today, z, false), LifeTags.ALCOHOL).m[FactorEffect.SNORE];
        check("#380 phase 2: a listened night without a ring night that morning is not counted for snoring", s2.nWith + s2.nWithout == s.nWith + s.nWithout - 1,
                s2.nWith + s2.nWithout + " " + (s.nWith + s.nWithout));
        // a night that is still running does not count; once closed it does (and the stamp works it out again)
        // the night before yesterday's morning was not listened (every other night); one still running there
        double st = today.minusDays(2).atTime(23, 0).atZone(z).toEpochSecond();
        app.openring.data.Sounds.addNight(db, st, st + 3 * 3600, -60.0, 0, null);
        List<FactorEffect.Result> running = read(db, today, z, false);
        check("#380 phase 2: a running night changes no count", find(running, LifeTags.ALCOHOL).m[FactorEffect.SNORE].nWith + find(running, LifeTags.ALCOHOL).m[FactorEffect.SNORE].nWithout
                == s2.nWith + s2.nWithout, null);
    }

    /** Every row of the three sound tables as one text. */
    static String soundRows(Db db) {
        return db.count("SELECT COUNT(*) FROM sound_nights") + "," + db.count("SELECT COUNT(*) FROM sound_clips") + "," + db.count("SELECT COUNT(*) FROM sound_gaps")
                + "," + db.count("SELECT COALESCE(SUM(stop), 0) FROM sound_clips") + "," + db.count("SELECT COUNT(*) FROM sound_clips WHERE gone = 1") + ";";
    }

    /** What every row shows of the four ring measures (status, headline, details, counts), to compare. */
    static String ringText(List<FactorEffect.Result> l) {
        StringBuilder b = new StringBuilder();
        for (FactorEffect.Result x : l) {
            b.append(x.factor.key).append(x.state).append(x.nWith).append('/').append(x.nWithout).append('|').append(FactorEffect.status(x, Locale.US)).append('|')
                    .append(FactorEffect.headline(x, Locale.US));
            for (int k = 0; k < FactorEffect.RING; k++) {
                b.append('|').append(FactorEffect.detail(x, k, Locale.US)).append(Double.doubleToLongBits(x.m[k].diff)).append(',').append(Double.doubleToLongBits(x.m[k].lo));
            }
            b.append('\n');
        }
        return b.toString();
    }
}
