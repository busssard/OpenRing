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

/**
 * Issue #537: Data check (the page the main screen points to when the history cannot be read) and Find my ring read the
 * history through {@code data/SafeRead}. A readable history gives exactly what the plain calls give; one that cannot be
 * read (a table missing, a damaged file) gives the error, which the screens turn into the main screen's sentence instead
 * of closing the app. Nothing stored changes. Synthetic demo histories only, no health data. Run by tests/run_pipeline.sh
 * after RestorePipelineTest.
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
}
