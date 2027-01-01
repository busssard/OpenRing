import android.content.Context;

import java.io.File;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import app.openring.core.Backups;
import app.openring.core.RingEvent;
import app.openring.core.analysis.LastWorn;
import app.openring.data.Analyzer;
import app.openring.data.DataCheck;
import app.openring.data.Db;
import app.openring.data.Demo;
import app.openring.data.RightNow;
import app.openring.data.SafeRead;
import app.openring.data.ScreenDays;
import app.openring.data.SleepHistory;
import app.openring.data.WatchHistory;

/**
 * Issue #537: Data check (the page the main screen points to when the history cannot be read) and Find my ring read the
 * history through {@code data/SafeRead}. A readable history gives exactly what the plain calls give; one that cannot be
 * read (a table missing, a damaged file) gives the error, which the screens turn into the main screen's sentence instead
 * of closing the app. Nothing stored changes. Issues #561, #555 and #554: Sleep's Further analysis (ring and watch nights)
 * and the list of Apps not to count read the same way, and the Badges page no longer writes inside its read. Synthetic demo
 * histories only, no health data. Run by tests/run_pipeline.sh after RestorePipelineTest.
 */
public class UnreadablePipelineTest {
    static int passed, failed;

    static void check(String name, boolean ok, Object info) {
        if (ok) passed++;
        else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + (info == null ? "" : "  (" + info + ")"));
    }

    static final ZoneId ZONE = ZoneId.of("Europe/Zurich");
    static final LocalDate DAY0 = LocalDate.of(2026, 10, 7);

    public static void main(String[] args) throws Exception {
        System.out.println("A history that cannot be read (issue #537)");
        readable();
        noNightsTable();
        noEventsTable();
        damagedFile();
        furtherAnalysis561();
        watchAndApps561555();
        damagedFile561555();
        screens561555554();
        System.out.println("unreadable: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static Context freshDb(String name) throws Exception {
        java.lang.reflect.Field f = Db.class.getDeclaredField("instance");
        f.setAccessible(true);
        Db open = (Db) f.get(null);
        if (open != null) open.close();
        f.set(null, null);
        return new Context(Files.createTempDirectory(name).toFile());
    }

    /** A new history with a week of the demo's made up events, dated and analysed. */
    static Context history(String name) throws Exception {
        Context c = freshDb(name);
        Db db = Db.get(c);
        long t0 = DAY0.atStartOfDay(ZONE).toEpochSecond();
        long end = t0 + 8 * 86400L + 12 * 3600;
        List<RingEvent> ev = Demo.history(t0, 7, end, ZONE, new Random(537));
        for (int i = 0; i < ev.size(); i += 4000) db.insertBatch(ev.subList(i, Math.min(ev.size(), i + 4000)), 1, end);
        long lastDs = ev.get(ev.size() - 1).ds;
        db.insertPhoneAnchor(1, lastDs, t0 + (lastDs - Demo.DS0) / 10);
        Analyzer.run(c, null);
        return c;
    }

    static double end() {
        return DAY0.atStartOfDay(ZONE).toEpochSecond() + 8 * 86400.0 + 12 * 3600;
    }

    static String lastWornText(LastWorn.Result r) {
        return r.state + " " + r.at + " " + r.skinC + " " + r.roomC + " " + r.newest + " " + r.lastHr + " " + r.confirmed;
    }

    /** While the history can be read nothing changes: the same report, the same raw lines, the same last worn. */
    static void readable() throws Exception {
        Context c = history("openring537-ok");
        LocalDate today = DAY0.plusDays(8);
        DataCheck.Report plain = DataCheck.run(c, today);
        SafeRead.Read<DataCheck.Report> r = SafeRead.check(c, today);
        check("readable: Data check's report is the plain one", r.ok() && r.value != null && r.value.text.equals(plain.text)
                && r.value.steps.size() == plain.steps.size(), r.error);
        check("readable: the report has its steps", plain.steps.size() >= 4 && plain.text.startsWith("Open Ring data check"), plain.steps.size());
        SafeRead.Read<String> raw = SafeRead.rawEvents(c, 400, ZONE);
        check("readable: 400 raw lines, newest first", raw.ok() && raw.value.split("\n").length == 400, raw.ok() ? raw.value.split("\n").length : raw.error);
        check("readable: a raw line has a date, a name and a description", raw.ok() && raw.value.matches("(?s)\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d  \\S.*"),
                raw.ok() ? raw.value.substring(0, Math.min(80, raw.value.length())) : null);
        LastWorn.Result lw = RightNow.lastWorn(Db.get(c), end());
        SafeRead.Read<LastWorn.Result> safe = SafeRead.lastWorn(c, end());
        check("readable: last worn is the plain one", safe.ok() && lastWornText(safe.value).equals(lastWornText(lw)) && lw.state != LastWorn.NO_DATA,
                lastWornText(lw));
        Context empty = freshDb("openring537-empty");
        SafeRead.Read<String> none = SafeRead.rawEvents(empty, 400, ZONE);
        check("readable: an empty history has no raw events, as before", none.ok() && "No events stored yet.".equals(none.value), none.value);
        check("readable: an empty history has a report", SafeRead.check(empty, today).ok(), null);
    }

    /** The issue's case: no nights table. DataCheck.run throws; the safe read returns the error and the page's text. */
    static void noNightsTable() throws Exception {
        Context c = history("openring537-nights");
        Db db = Db.get(c);
        db.getWritableDatabase().execSQL("DROP TABLE nights");
        long events = db.eventCount(), days = db.count("SELECT COUNT(*) FROM days");
        RuntimeException thrown = null;
        try {
            DataCheck.run(c, DAY0.plusDays(8));
        } catch (RuntimeException e) {
            thrown = e;
        }
        check("no nights table: DataCheck.run throws (what closed the app)", thrown != null && thrown.toString().contains("no such table: nights"), thrown);
        SafeRead.Read<DataCheck.Report> r = SafeRead.check(c, DAY0.plusDays(8));
        check("no nights table: the safe read returns the error, no report", !r.ok() && r.value == null && r.error.toString().contains("no such table: nights"), r.error);
        String text = r.ok() ? "" : Backups.checkProblem(r.error.toString());
        check("no nights table: the page shows the main screen's sentence, what to do and the kind of error",
                text.startsWith(Backups.NOT_READ + " " + Backups.TRY_AGAIN + "\n\nWhat went wrong: ") && text.contains("no such table: nights")
                        && text.endsWith(Backups.FULL_IN_LOG), text);
        check("no nights table: the page's text never names a package", !text.contains("java.lang.") && !text.contains("android.database."), text);
        // the other reads of the page still work: Raw events, and Find my ring's last worn reads only events
        SafeRead.Read<String> raw = SafeRead.rawEvents(c, 400, ZONE);
        check("no nights table: Raw events still read", raw.ok() && raw.value.split("\n").length == 400, raw.error);
        check("no nights table: last worn still reads", SafeRead.lastWorn(c, end()).ok(), null);
        check("no nights table: nothing stored changed", db.eventCount() == events && db.count("SELECT COUNT(*) FROM days") == days, events);
    }

    /** No events table: Raw events and Find my ring's last worn fail too; both return the error, Find my ring's line is set. */
    static void noEventsTable() throws Exception {
        Context c = history("openring537-events");
        Db db = Db.get(c);
        db.getWritableDatabase().execSQL("DROP TABLE events");
        long nights = db.count("SELECT COUNT(*) FROM nights");
        RuntimeException thrown = null;
        try {
            RightNow.lastWorn(db, end());
        } catch (RuntimeException e) {
            thrown = e;
        }
        check("no events table: RightNow.lastWorn throws (what closed Find my ring)", thrown != null, null);
        SafeRead.Read<LastWorn.Result> lw = SafeRead.lastWorn(c, end());
        check("no events table: last worn returns the error", !lw.ok() && lw.value == null && lw.error.toString().contains("no such table: events"), lw.error);
        check("no events table: Find my ring's opened strip gets the main screen's sentence",
                Backups.unreadable(lw.error.toString()).equals(Backups.UNREADABLE), null);
        SafeRead.Read<String> raw = SafeRead.rawEvents(c, 400, ZONE);
        check("no events table: Raw events return the error and the page's text", !raw.ok()
                && Backups.checkProblem(raw.error.toString()).contains("no such table: events"), raw.error);
        check("no events table: Data check returns the error", !SafeRead.check(c, DAY0.plusDays(8)).ok(), null);
        check("no events table: nothing stored changed", db.count("SELECT COUNT(*) FROM nights") == nights && nights > 0, nights);
    }

    /** A damaged file (kept since #255): the page shows the damaged sentence, which points to the copies; the file stays. */
    static void damagedFile() throws Exception {
        Context c = history("openring537-damaged");
        File f = c.getDatabasePath(Db.REAL);
        freshDb("openring537-close");
        byte[] bytes = Files.readAllBytes(f.toPath());
        int page = 4096, from = page, to = (bytes.length / page) * page;
        check("damaged: the scratch history has pages to damage", to > from, bytes.length + " bytes");
        for (int i = from; i < to; i++) bytes[i] = 0x5A;
        Files.write(f.toPath(), bytes);
        SafeRead.Read<DataCheck.Report> r = SafeRead.check(c, DAY0.plusDays(8));
        String text = r.ok() ? "" : Backups.checkProblem(r.error.toString());
        check("damaged: Data check returns the error", !r.ok(), null);
        check("damaged: the page shows the damaged sentence and the kind of error", text.startsWith(Backups.DAMAGED + "\n\nWhat went wrong: "), text);
        SafeRead.Read<LastWorn.Result> lw = SafeRead.lastWorn(c, end());
        check("damaged: last worn returns the error, Find my ring's strip says the file is damaged",
                !lw.ok() && Backups.unreadable(lw.error.toString()).equals(Backups.DAMAGED), lw.error);
        byte[] after = Files.readAllBytes(f.toPath());
        // the first page is left out: the shim's open writes the version into the header each time (as in #255's test)
        check("damaged: the file is kept, every page after the header unchanged", f.isFile()
                && Arrays.equals(Arrays.copyOfRange(after, page, after.length), Arrays.copyOfRange(bytes, page, bytes.length)), after.length);
        freshDb("openring537-close2");
    }
    /** Further analysis' averages in one line, to compare a safe read with the plain one. */
    static String historyText(SleepHistory h) {
        return h.nights + " " + h.firstDay + " " + h.lastDay + " " + h.asleepMin + " " + h.inBedMin + " " + h.deepMin + " " + h.remMin
                + " " + h.bedtimeMin + " " + h.wakeMin + " " + h.bedtimeSdMin + " " + h.lightRem;
    }

    /** Issue #561: Further analysis of the ring's nights reads through SafeRead.sleepHistory. */
    static void furtherAnalysis561() throws Exception {
        Context c = history("openring561-ring");
        Db db = Db.get(c);
        String today = DAY0.plusDays(8).toString(), week = DAY0.plusDays(2).toString();
        for (String from : new String[] {week, "2000-01-01"}) {
            SleepHistory plain = SleepHistory.load(db, from, today, ZONE);
            SafeRead.Read<SleepHistory> r = SafeRead.sleepHistory(c, from, today, ZONE);
            check("#561 readable: Further analysis from " + from + " is the plain one", r.ok() && historyText(r.value).equals(historyText(plain))
                    && plain.nights >= 5, historyText(plain));
        }
        db.getWritableDatabase().execSQL("DROP TABLE nights");
        long events = db.eventCount(), days = db.count("SELECT COUNT(*) FROM days");
        RuntimeException thrown = null;
        try {
            SleepHistory.load(db, "2000-01-01", today, ZONE);
        } catch (RuntimeException e) {
            thrown = e;
        }
        check("#561 no nights table: the plain read of All time throws (what closed the app)", thrown != null
                && thrown.toString().contains("no such table: nights"), thrown);
        SafeRead.Read<SleepHistory> r = SafeRead.sleepHistory(c, "2000-01-01", today, ZONE);
        check("#561 no nights table: the safe read returns the error, no averages", !r.ok() && r.value == null
                && r.error.toString().contains("no such table: nights"), r.error);
        check("#561 no nights table: the card shows the main screen's sentence word for word",
                !r.ok() && Backups.unreadable(r.error.toString()).equals("Your history could not be read just now. Details are in Data check."), null);
        check("#561 no nights table: nothing stored changed", db.eventCount() == events && db.count("SELECT COUNT(*) FROM days") == days, events);
    }

    /**
     * Issue #561 without a ring (the watch's nights) and issue #555 (the apps of the last 10 days), on the demo's made up
     * history built for today, as the screens read them.
     */
    static void watchAndApps561555() throws Exception {
        Context c = freshDb("openring561-demo");
        LocalDate today = LocalDate.now();
        ZoneId z = ZoneId.systemDefault();
        check("#561 the demo history is built", Demo.enter(c, null, today, System.currentTimeMillis() / 1000), null);
        Db db = Db.get(c);
        app.openring.core.withings.WatchDays.Rem rem = app.openring.data.WatchStore.rem(db);
        app.openring.core.DeviceHistory.DayZones zones = WatchHistory.dayZones(db, z);
        String from = today.minusDays(29).toString();
        SleepHistory plain = WatchHistory.load(db, from, today.toString(), zones, z, 40, rem);
        SafeRead.Read<SleepHistory> r = SafeRead.watchHistory(c, from, today.toString(), today, zones.of(today), z, 40, rem);
        check("#561 readable: the watch's Further analysis is the plain one", r.ok() && historyText(r.value).equals(historyText(plain))
                && plain.nights >= 25 && plain.lightRem, historyText(plain));
        SafeRead.Read<SleepHistory> other = SafeRead.watchHistory(c, from, today.toString(), today, ZoneId.of("Asia/Tokyo"), z, 40, rem);
        check("#561 readable: the shown day is in the dial's zone, as before", other.ok() && other.value.nights >= 25, other.error);

        List<java.util.Map.Entry<String, Double>> apps = ScreenDays.recentApps(db, 10);
        double since = db.appsStart();
        double days = since < 0 ? 10 : Math.max(1, Math.min(10, (System.currentTimeMillis() / 1000.0 - since) / 86400));
        SafeRead.Read<SafeRead.RecentApps> a = SafeRead.recentApps(c, 10);
        boolean same = a.ok() && a.value.apps.size() == apps.size() && Math.abs(a.value.days - days) < 1e-3;
        for (int i = 0; same && i < apps.size(); i++) same = apps.get(i).getKey().equals(a.value.apps.get(i).getKey())
                && Math.abs(apps.get(i).getValue() - a.value.apps.get(i).getValue()) < 1;
        check("#555 readable: the apps and their days are the plain ones", same && apps.size() >= 5 && days > 0, apps.size() + " apps over " + days);

        long hr = db.count("SELECT COUNT(*) FROM watch_hr"), screen = db.count("SELECT COUNT(*) FROM screen");
        db.getWritableDatabase().execSQL("DROP TABLE apps");
        RuntimeException thrown = null;
        try {
            db.appsStart();
        } catch (RuntimeException e) {
            thrown = e;
        }
        check("#555 no apps table: the plain read throws (what closed the app)", thrown != null && thrown.toString().contains("no such table: apps"), thrown);
        a = SafeRead.recentApps(c, 10);
        check("#555 no apps table: the safe read returns the error, the toast the main screen's sentence", !a.ok() && a.value == null
                && a.error.toString().contains("no such table: apps") && Backups.unreadable(a.error.toString()).equals(Backups.UNREADABLE), a.error);

        db.getWritableDatabase().execSQL("DROP TABLE watch_sleep");
        thrown = null;
        try {
            WatchHistory.load(db, from, today.toString(), zones, z, 40, rem);
        } catch (RuntimeException e) {
            thrown = e;
        }
        check("#561 no watch_sleep table: the plain watch read throws", thrown != null, null);
        r = SafeRead.watchHistory(c, from, today.toString(), today, z, z, 40, rem);
        check("#561 no watch_sleep table: the safe read returns the error", !r.ok() && r.value == null && r.error.toString().contains("watch_sleep"), r.error);
        db.getWritableDatabase().execSQL("DROP TABLE zones");
        r = SafeRead.watchHistory(c, from, today.toString(), today, z, z, 40, rem);
        check("#561 no zones table: the safe read returns the error", !r.ok() && r.error.toString().contains("no such table: zones"), r.error);
        check("#561 #555 nothing stored changed", db.count("SELECT COUNT(*) FROM watch_hr") == hr && db.count("SELECT COUNT(*) FROM screen") == screen
                && hr > 0, hr);
        freshDb("openring561-close");
    }

    /** A damaged file: Further analysis and the apps return the error, the damaged sentence; the file stays. */
    static void damagedFile561555() throws Exception {
        Context c = history("openring561-damaged");
        File f = c.getDatabasePath(Db.REAL);
        freshDb("openring561-close2");
        byte[] bytes = Files.readAllBytes(f.toPath());
        int page = 4096, to = (bytes.length / page) * page;
        for (int i = page; i < to; i++) bytes[i] = 0x5A;
        Files.write(f.toPath(), bytes);
        SafeRead.Read<SleepHistory> r = SafeRead.sleepHistory(c, "2000-01-01", DAY0.plusDays(8).toString(), ZONE);
        check("#561 damaged: Further analysis returns the error, the card says the file is damaged",
                !r.ok() && Backups.unreadable(r.error.toString()).equals(Backups.DAMAGED), r.error);
        SafeRead.Read<SafeRead.RecentApps> a = SafeRead.recentApps(c, 10);
        check("#555 damaged: the apps return the error, the toast says the file is damaged",
                !a.ok() && Backups.unreadable(a.error.toString()).equals(Backups.DAMAGED), a.error);
        byte[] after = Files.readAllBytes(f.toPath());
        check("#561 #555 damaged: the file is kept, every page after the header unchanged", f.isFile()
                && Arrays.equals(Arrays.copyOfRange(after, page, after.length), Arrays.copyOfRange(bytes, page, bytes.length)), after.length);
        freshDb("openring561-close3");
    }

    static String src(String path) throws Exception {
        return new String(Files.readAllBytes(new File("app/src/main/java/app/openring/" + path).toPath()), "UTF-8");
    }

    static String between(String s, String from, String to) {
        int a = s.indexOf(from), b = a < 0 ? -1 : s.indexOf(to, a + from.length());
        return a < 0 || b < 0 ? "" : s.substring(a, b);
    }

    /** The screens' side (Android code, so source checks as in #541): they read only through SafeRead and stay usable. */
    static void screens561555554() throws Exception {
        String sleep = between(src("ui/SleepPage.java"), "static void loadAnalysis(", "static String clockOf(");
        check("#561 Further analysis reads only through SafeRead", sleep.contains("SafeRead.watchHistory(") && sleep.contains("SafeRead.sleepHistory(")
                && !sleep.contains("WatchHistory.load(") && !sleep.contains("SleepHistory.load(") && !sleep.contains("Db.get("), null);
        String post = between(sleep, "protected void onPostExecute(", "}.executeOnExecutor(");
        int err = post.indexOf("} else {");
        check("#561 on an error the card shows the main screen's sentence in the warning colour", err > 0
                && post.indexOf("Backups.unreadable(r.error.toString()), 13, Ui.WARN", err) > err, null);
        check("#561 either way the card is full again and answers touch (the chips try again)", post.indexOf("result.setAlpha(1f);") > err
                && post.indexOf("setTouchable(result, true);") > err && post.lastIndexOf('}') > post.indexOf("setTouchable(result, true);"), null);
        check("#561 the error goes to the Log tab", sleep.contains("log(\"further analysis: history could not be read: \" + r.error)"), null);

        String pick = between(src("ui/ScreenPage.java"), "static void pickExcluded(", "private static boolean picking;");
        check("#555 Apps not to count reads only through SafeRead", pick.contains("SafeRead.recentApps(c, 10)") && !pick.contains("Db.get(")
                && !pick.contains("appsStart()") && !pick.contains("ScreenDays.recentApps("), null);
        String pickPost = between(pick, "protected void onPostExecute(", "}.executeOnExecutor(");
        check("#555 the button works again whatever came back: picking is reset before any return", pickPost.indexOf("picking = false;") > 0
                && (pickPost.indexOf("return") < 0 || pickPost.indexOf("picking = false;") < pickPost.indexOf("return")), null);
        check("#555 on an error a long toast with the main screen's sentence, the error in the Log tab", pick.contains("return app.openring.core.Backups.unreadable(error.toString());")
                && pickPost.contains("Toast.makeText(c, (String) r, android.widget.Toast.LENGTH_LONG).show();")
                && pick.contains("log(\"apps not to count: history could not be read: \" + error)"), null);
        String back = between(pick, "protected Object doInBackground(", "protected void onPostExecute(");
        check("#555 the app names are read inside a catch too", back.indexOf("try {") >= 0 && back.indexOf("try {") < back.indexOf("ScreenUse.label(")
                && back.contains("} catch (RuntimeException e) {"), null);

        String badges = src("ui/BadgesActivity.java");
        String read = between(badges, "protected Loaded doInBackground(", "protected void onPostExecute(");
        check("#554 the badges' read writes nothing", read.length() > 0 && !read.contains("writeSeen") && !read.contains("db.put"), null);
        String shown = between(badges, "protected void onPostExecute(Loaded l) {", "}.executeOnExecutor(");
        check("#554 the seen date is noted once the page is shown, only after a good read", shown.indexOf("fill(l);") >= 0
                && shown.indexOf("fill(l);") < shown.indexOf("if (!l.failed && l.history != null) noteSeen(ctx, Badges.newest(l.history.badges));"), null);
        String note = between(badges, "static void noteSeen(", "\n    }\n");
        check("#554 its own background step with its own catch, skipped while an analysis runs", note.contains("THREAD_POOL_EXECUTOR.execute(")
                && note.contains("if (!app.openring.data.Analyzer.running()) BadgeViews.writeSeen(Db.get(ctx), newest);")
                && note.indexOf("try {") < note.indexOf("writeSeen") && note.contains("catch (Throwable ignored)"), null);
        check("#554 writeSeen is written in one place on the page", badges.split("writeSeen\\(", -1).length == 2, null);
    }
}
