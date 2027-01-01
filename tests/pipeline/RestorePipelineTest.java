import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import app.openring.data.Backup;
import app.openring.data.Db;

/**
 * The restore's safety (issues #359, #501, #407), synthetic data only:
 * <ul>
 * <li>#359: one copy helper ({@code data/FileCopy}) for the restore's swap, the copy before an update, the automatic backup's
 * copies and the export's copy on older phones: byte for byte the source, synced, and the swap syncs the folder and folds in
 * the restored file's log before {@code .old} goes.</li>
 * <li>#501: one reader and writer of the logs a restore keeps ({@code data/TableRows}): its values exactly as the three copies
 * read them before (NULL, text, integer, real, also odd ones), and every row of every log table (period log, life factors,
 * sleep sounds, nights by hand) after a restore of this version and of schema 14 and 11 is the phone's where it had one and
 * the backup's otherwise; the same restore twice gives the same; a stop at each step of the merge keeps every old row.</li>
 * <li>#407: Delete all, a restore and going back to a copy forget the period card's Undo, and Undo writes only into the file
 * it changed.</li>
 * </ul>
 * Uses PipelineTest's helpers for a phone with a ring history and its backups. Run by tests/run_pipeline.sh after
 * TempPipelineTest.
 */
public class RestorePipelineTest {
    static int passed, failed;

    static void check(String name, boolean ok, Object info) {
        if (ok) passed++;
        else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + (info == null || ok ? "" : "  (" + info + ")"));
    }

    /** The tables whose rows a restore keeps through {@code TableRows}, with the classes that read them. */
    static final String[] LOG_TABLES = {"period_days", "period_ends", "period_temps", "period_imports", "life_days", "life_tags",
        "sound_nights", "sound_clips", "sound_gaps", "sleep_manual"};

    public static void main(String[] args) throws Exception {
        System.out.println("Restore safety (#359, #501, #407)");
        fileCopy();
        valuesPinned();
        writeBack();
        restoreKeepsEveryRow();
        interrupted();
        restoredIsTheBackup();
        historyNumber();
        sources();
        charts505();
        values505();
        demoMain505();
        bestMain505();
        PipelineTest.clean254();
        System.out.println("restore: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------------------------------- reflection

    static Class<?> data(String name) throws Exception {
        return Class.forName("app.openring.data." + name);
    }

    static Object call(Class<?> k, String name, Class<?>[] types, Object... args) throws Exception {
        Method m = k.getDeclaredMethod(name, types);
        m.setAccessible(true);
        try {
            return m.invoke(null, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception) throw (Exception) e.getCause();
            throw e;
        }
    }

    static Object field(Class<?> k, String name) throws Exception {
        java.lang.reflect.Field f = k.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }

    @SuppressWarnings("unchecked")
    static List<List<Object[]>> tablesOf(Object rows) throws Exception {
        java.lang.reflect.Field f = rows.getClass().getDeclaredField("tables");
        f.setAccessible(true);
        return (List<List<Object[]>>) f.get(rows);
    }

    static String src(String path) throws Exception {
        return new String(Files.readAllBytes(new File(path).toPath()), "UTF-8");
    }

    // ------------------------------------------------------------------------------------------- #359

    /** The copy helper: every size byte for byte, a longer file it replaces fully; the folder sync. */
    static void fileCopy() throws Exception {
        File dir = Files.createTempDirectory("filecopy359").toFile();
        Class<?> fc = data("FileCopy");
        Class<?>[] two = {File.class, File.class};
        Random rnd = new Random(359);
        int[] sizes = {0, 1, 64 * 1024 - 1, 64 * 1024, 256 * 1024, 256 * 1024 + 1, 3 * 1024 * 1024 + 17};
        StringBuilder bad = new StringBuilder();
        for (int n : sizes) {
            byte[] b = new byte[n];
            rnd.nextBytes(b);
            File s = new File(dir, "src" + n), d = new File(dir, "dst" + n);
            Files.write(s.toPath(), b);
            call(fc, "copy", two, s, d);
            if (!Arrays.equals(Files.readAllBytes(d.toPath()), b)) bad.append(n).append(' ');
        }
        check("#359 the copy helper: byte for byte the source at " + sizes.length + " sizes (0 to 3 MB, around both buffer sizes)", bad.length() == 0, bad);
        File big = new File(dir, "big"), small = new File(dir, "small");
        byte[] longer = new byte[500000];
        Arrays.fill(longer, (byte) 7);
        Files.write(big.toPath(), longer);
        Files.write(small.toPath(), new byte[] {1, 2, 3});
        call(fc, "copy", two, small, big);
        check("#359 the copy helper: a longer file there is replaced whole, no old bytes left at its end", Arrays.equals(Files.readAllBytes(big.toPath()), new byte[] {1, 2, 3}), big.length());
        Throwable got = null;
        try {
            call(fc, "copy", two, new File(dir, "missing"), new File(dir, "never"));
        } catch (java.io.IOException e) {
            got = e;
        }
        check("#359 the copy helper: a missing source fails with an IOException and makes no file", got != null && !new File(dir, "never").exists(), got);
        check("#359 the folder sync works on a folder", (Boolean) call(fc, "syncFolder", new Class<?>[] {File.class}, dir), null);
        check("#359 the folder sync of a folder that is gone returns false, never throws",
                !(Boolean) call(fc, "syncFolder", new Class<?>[] {File.class}, new File(dir, "gone")), null);
        PipelineTest.rmTree(dir);
    }

    // ------------------------------------------------------------------------------------------- #501

    /** The value line the three copies had before (Periods, LifeLog and Sounds; issue #501), kept here to compare with. */
    static List<List<Object[]>> oldRead(SQLiteDatabase d, String[] tables, String[][] columns) {
        List<List<Object[]>> out = new ArrayList<List<Object[]>>();
        for (int t = 0; t < tables.length; t++) {
            List<Object[]> rows = new ArrayList<Object[]>();
            String types = columns[t][1];
            Cursor c = d.rawQuery("SELECT " + columns[t][0] + " FROM " + tables[t], null);
            try {
                while (c.moveToNext()) {
                    Object[] row = new Object[types.length()];
                    for (int i = 0; i < row.length; i++) {
                        if (c.isNull(i)) continue;
                        char k = types.charAt(i);
                        row[i] = k == 'T' ? c.getString(i) : k == 'I' ? (Object) c.getLong(i) : (Object) c.getDouble(i);
                    }
                    rows.add(row);
                }
            } finally {
                c.close();
            }
            out.add(rows);
        }
        return out;
    }

    /** HandNights' own reader before (issue #427), kept here to compare with. */
    static List<Object[]> oldHandRead(SQLiteDatabase d) {
        List<Object[]> out = new ArrayList<Object[]>();
        Cursor c = d.rawQuery("SELECT made, start, stop, wakes, gone FROM sleep_manual", null);
        try {
            while (c.moveToNext()) {
                Object[] row = new Object[5];
                for (int i = 0; i < 5; i++) {
                    if (c.isNull(i)) continue;
                    row[i] = i == 3 ? c.getString(i) : i == 4 ? (Object) c.getLong(i) : (Object) c.getDouble(i);
                }
                if (row[0] != null) out.add(row);
            }
        } finally {
            c.close();
        }
        return out;
    }

    /** Each value with its Java class, reals by their bits, so two reads compare exactly. */
    static String show(List<List<Object[]>> tables) {
        StringBuilder sb = new StringBuilder();
        for (List<Object[]> rows : tables) {
            for (Object[] row : rows) {
                for (Object v : row) {
                    if (v == null) sb.append("null");
                    else if (v instanceof Double) sb.append("D").append(Double.doubleToRawLongBits((Double) v));
                    else sb.append(v.getClass().getSimpleName().charAt(0)).append(v);
                    sb.append(' ');
                }
                sb.append('\n');
            }
            sb.append("--\n");
        }
        return sb.toString();
    }

    /**
     * The reader's values against the old line, column by column: NULL, text, integers, reals, and odd values (an integer
     * in a real column, a real in an integer one, text that looks like a number, an integer too large for a double, an empty
     * text) under each type letter, also a letter that is neither T nor I (read as real, as before; reported on #501).
     */
    static void valuesPinned() throws Exception {
        Context c = PipelineTest.freshDb("openring501-values");
        SQLiteDatabase d = Db.get(c).getWritableDatabase();
        // no declared types: every value keeps the type it was written with
        d.execSQL("CREATE TABLE pin501 (a, b, c, e, f)");
        // texts in this table look like integers, so each column can be read under every letter (the stand in cursor, unlike
        // Android's, refuses to turn other text into a number); texts of every kind under T are in the log tables below
        Object[][] values = {
            {null, null, null, null, null},
            {"12", 42L, 36.45, "7", -1L},
            {"0", -7L, -0.5, "-3", 0L},
            {"2019", 9007199254740993L, 1.7e9 + 0.125, 12L, 3.75},
            {12L, 2.9, "36", 2.5, "7"},
            {"5", Long.MAX_VALUE, 0.0, null, Long.MIN_VALUE},
        };
        for (Object[] v : values) d.execSQL("INSERT INTO pin501 (a, b, c, e, f) VALUES (?, ?, ?, ?, ?)", v);
        String[] tables = {"pin501"};
        StringBuilder bad = new StringBuilder();
        int checked = 0;
        for (String types : new String[] {"TIRXI", "IRTTR", "RTIRT", "TTTTT", "IIIII", "RRRRR", "XYZRR"}) {
            String[][] cols = {{"a, b, c, e, f", types}};
            Object got = call(data("TableRows"), "read", new Class<?>[] {SQLiteDatabase.class, String[].class, String[][].class}, d, tables, cols);
            String want = show(oldRead(d, tables, cols));
            if (!show(tablesOf(got)).equals(want)) bad.append(types).append(": ").append(show(tablesOf(got))).append(" want ").append(want);
            checked++;
        }
        check("#501 the shared reader gives every value as the old line did (NULL, text, integer, real and odd ones), " + checked + " type orders",
                bad.length() == 0, bad);
        // the pins themselves, so a change to the rule is seen here
        Object got = call(data("TableRows"), "read", new Class<?>[] {SQLiteDatabase.class, String[].class, String[][].class}, d, tables,
                new String[][] {{"a, b, c, e, f", "TIRXI"}});
        List<Object[]> rows = tablesOf(got).get(0);
        check("#501 pinned: NULL stays null under every letter", Arrays.equals(rows.get(0), new Object[5]), Arrays.toString(rows.get(0)));
        check("#501 pinned: T gives the text, I a Long, R a Double", "12".equals(rows.get(1)[0]) && Long.valueOf(42).equals(rows.get(1)[1])
                && Double.valueOf(36.45).equals(rows.get(1)[2]), Arrays.toString(rows.get(1)));
        check("#501 pinned: a letter other than T or I is read as a real (a text there becomes its number, as before)",
                Double.valueOf(7.0).equals(rows.get(1)[3]) && Double.valueOf(12.0).equals(rows.get(3)[3]), Arrays.toString(rows.get(1)));
        check("#501 pinned: a real in an I column is cut to its integer part, an integer in an R column becomes a real (as before)",
                tablesOf(call(data("TableRows"), "read", new Class<?>[] {SQLiteDatabase.class, String[].class, String[][].class}, d, tables,
                        new String[][] {{"b, a", "IR"}})).get(0).get(4)[0].equals(2L)
                && tablesOf(call(data("TableRows"), "read", new Class<?>[] {SQLiteDatabase.class, String[].class, String[][].class}, d, tables,
                        new String[][] {{"b, a", "IR"}})).get(0).get(4)[1].equals(12.0), null);
        check("#501 pinned: a large integer read as a real is rounded (as before; reported on #501, not changed)",
                ((Double) rows.get(3)[2]) == 1.7e9 + 0.125 && tablesOf(call(data("TableRows"), "read", new Class<?>[] {SQLiteDatabase.class, String[].class, String[][].class},
                        d, tables, new String[][] {{"b", "R"}})).get(0).get(3)[0].equals(9007199254740992.0), null);
        // each log class reads its own tables exactly as the old line did (filled tables, see fill below)
        Context p = PipelineTest.phone254("openring501-classes");
        Db db = Db.get(p);
        fill(db, 0, 12, 1);
        SQLiteDatabase pd = db.getReadableDatabase();
        bad.setLength(0);
        for (String k : new String[] {"Periods", "LifeLog", "Sounds"}) {
            Object r = call(data(k), "read", new Class<?>[] {SQLiteDatabase.class}, pd);
            String want = show(oldRead(pd, (String[]) field(data(k), "TABLES"), (String[][]) field(data(k), "COLUMNS")));
            if (!show(tablesOf(r)).equals(want)) bad.append(k).append(' ');
            if (tablesOf(r).get(0).isEmpty()) bad.append(k).append(" empty ");
        }
        @SuppressWarnings("unchecked")
        List<Object[]> hand = (List<Object[]>) call(data("HandNights"), "read", new Class<?>[] {SQLiteDatabase.class}, pd);
        if (!show(Arrays.asList(hand)).equals(show(Arrays.asList(oldHandRead(pd)))) || hand.isEmpty()) bad.append("HandNights ");
        check("#501 Periods, LifeLog, Sounds and HandNights read every row as their own copies did", bad.length() == 0, bad);
    }

    /** The writer: rows read and written into empty tables come back with the same type and value in every column. */
    static void writeBack() throws Exception {
        Context p = PipelineTest.phone254("openring501-write");
        Db db = Db.get(p);
        fill(db, 0, 12, 2);
        String before = dump(db);
        SQLiteDatabase d = db.getWritableDatabase();
        Object pr = call(data("Periods"), "read", new Class<?>[] {SQLiteDatabase.class}, d);
        Object lr = call(data("LifeLog"), "read", new Class<?>[] {SQLiteDatabase.class}, d);
        Object sr = call(data("Sounds"), "read", new Class<?>[] {SQLiteDatabase.class}, d);
        Object hr = call(data("HandNights"), "read", new Class<?>[] {SQLiteDatabase.class}, d);
        for (String t : LOG_TABLES) d.execSQL("DELETE FROM " + t);
        Class<?> rowsClass = data("TableRows");
        call(data("Periods"), "merge", new Class<?>[] {SQLiteDatabase.class, rowsClass}, d, pr);
        call(data("LifeLog"), "merge", new Class<?>[] {SQLiteDatabase.class, rowsClass}, d, lr);
        call(data("HandNights"), "merge", new Class<?>[] {SQLiteDatabase.class, List.class}, d, hr);
        // the clip marks all have gone 1 here, so the merge's check of the files changes none of them
        call(data("Sounds"), "merge", new Class<?>[] {SQLiteDatabase.class, rowsClass, File.class}, d, sr, new File(p.dir, "no-sounds"));
        check("#501 read and written back: every row of every log table with the same type and value in each column", dump(db).equals(before),
                firstDiff(dump(db), before));
        call(data("Periods"), "merge", new Class<?>[] {SQLiteDatabase.class, rowsClass}, d, pr);
        call(data("LifeLog"), "merge", new Class<?>[] {SQLiteDatabase.class, rowsClass}, d, lr);
        call(data("HandNights"), "merge", new Class<?>[] {SQLiteDatabase.class, List.class}, d, hr);
        call(data("Sounds"), "merge", new Class<?>[] {SQLiteDatabase.class, rowsClass, File.class}, d, sr, new File(p.dir, "no-sounds"));
        check("#501 written twice: the same rows", dump(db).equals(before), firstDiff(dump(db), before));
    }

    // ------------------------------------------------------------------------------------------- the log tables' rows

    /**
     * Rows {@code from} to {@code to - 1} in every log table, made from each table's own columns ({@code PRAGMA table_info}):
     * keys from the row number, so two fills share the keys they have in common; the other values from the row and
     * {@code seed} (text, integer and real as each column is declared, NULL in every third row where a column allows it).
     * Clip marks have {@code gone} 1, so a restore's check of the clip files changes none of them.
     */
    static void fill(Db db, int from, int to, int seed) {
        SQLiteDatabase d = db.getWritableDatabase();
        for (String t : LOG_TABLES) {
            List<String[]> cols = columns(d, t);
            StringBuilder names = new StringBuilder(), marks = new StringBuilder();
            for (String[] col : cols) {
                names.append(names.length() == 0 ? "" : ", ").append(col[0]);
                marks.append(marks.length() == 0 ? "?" : ", ?");
            }
            for (int r = from; r < to; r++) {
                Object[] v = new Object[cols.size()];
                for (int i = 0; i < v.length; i++) {
                    String[] col = cols.get(i);
                    boolean key = !"0".equals(col[3]);
                    int n = key ? r : r * 31 + seed * 7 + i;
                    if (!key && "0".equals(col[2]) && (r + seed + i) % 3 == 0) v[i] = null;
                    else if (t.equals("sound_clips") && col[0].equals("gone")) v[i] = 1L;
                    else if (col[1].startsWith("TEXT")) v[i] = key && col[0].equals("day") ? String.format("2019-%02d-%02d", 1 + r / 28, 1 + r % 28)
                            : col[0] + "-" + n + (n % 5 == 0 ? " ünï ☾" : "");
                    else if (col[1].startsWith("INT")) v[i] = key ? 1550000000000L + r : (long) (n % 7 - 2);
                    else v[i] = key ? 1.55e9 + r * 3600.25 : n * 1.125 + 0.1;
                }
                d.execSQL("INSERT OR REPLACE INTO " + t + "(" + names + ") VALUES (" + marks + ")", v);
            }
        }
    }

    /** name, declared type, notnull, pk of each column of {@code t}. */
    static List<String[]> columns(SQLiteDatabase d, String t) {
        List<String[]> out = new ArrayList<String[]>();
        Cursor c = d.rawQuery("PRAGMA table_info(" + t + ")", null);
        try {
            while (c.moveToNext()) out.add(new String[] {c.getString(1), c.getString(2).toUpperCase(java.util.Locale.ROOT), c.getString(3), c.getString(5)});
        } finally {
            c.close();
        }
        return out;
    }

    /** Every row of every log table, keyed by table and primary key: each column's stored type and exact value. */
    static Map<String, String> rows(Db db) {
        SQLiteDatabase d = db.getReadableDatabase();
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (String t : LOG_TABLES) {
            List<String[]> cols = columns(d, t);
            StringBuilder q = new StringBuilder("SELECT ");
            for (int i = 0; i < cols.size(); i++) q.append(i == 0 ? "" : ", ").append("typeof(").append(cols.get(i)[0]).append("), ").append(cols.get(i)[0]);
            Cursor c = d.rawQuery(q + " FROM " + t, null);
            try {
                while (c.moveToNext()) {
                    StringBuilder key = new StringBuilder(t), row = new StringBuilder();
                    for (int i = 0; i < cols.size(); i++) {
                        String type = c.getString(2 * i);
                        String v = "null".equals(type) ? "NULL" : "real".equals(type) ? "r" + Double.doubleToRawLongBits(c.getDouble(2 * i + 1))
                                : "integer".equals(type) ? "i" + c.getLong(2 * i + 1) : type.charAt(0) + c.getString(2 * i + 1);
                        row.append(cols.get(i)[0]).append('=').append(v).append(' ');
                        if (!"0".equals(cols.get(i)[3])) key.append('|').append(v);
                    }
                    out.put(key.toString(), row.toString());
                }
            } finally {
                c.close();
            }
        }
        return out;
    }

    static String dump(Db db) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : new java.util.TreeMap<String, String>(rows(db)).entrySet()) sb.append(e.getKey()).append(" : ").append(e.getValue()).append('\n');
        return sb.toString();
    }

    static String firstDiff(String a, String b) {
        String[] x = a.split("\n"), y = b.split("\n");
        for (int i = 0; i < Math.min(x.length, y.length); i++) if (!x[i].equals(y[i])) return x[i] + "  <>  " + y[i];
        return x.length + " lines against " + y.length;
    }

    static String text(Map<String, String> m) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : new java.util.TreeMap<String, String>(m).entrySet()) sb.append(e.getKey()).append(" : ").append(e.getValue()).append('\n');
        return sb.toString();
    }

    /** What the backup's file holds after a restore onto a phone without any log rows (its own upgrade included). */
    static Map<String, String> backupAlone(byte[] backup, String name) throws Exception {
        Context e = PipelineTest.freshDb(name);
        Backup.Result r = Backup.read(e, new java.io.ByteArrayInputStream(backup));
        Map<String, String> out = rows(Db.get(e));
        check("#501 the backup " + name + " restores onto an empty phone", r.ok && r.history, r.message);
        PipelineTest.freshDb(name + "-done");
        PipelineTest.rmTree(e.dir);
        return out;
    }

    /**
     * Every row of every log table after a restore: the phone's row where it had one with that key, the backup's otherwise,
     * each column with its type and value; backups of this version and of schema 14 and 11 (whose tables the upgrade makes
     * first); the same restore twice gives the same; the ring history is the backup's.
     */
    static void restoreKeepsEveryRow() throws Exception {
        Context c = PipelineTest.phone254("openring501-restore");
        Db db = Db.get(c);
        fill(db, 0, 10, 1);
        byte[] full = PipelineTest.backup252(c);
        // after the backup: rows 5 to 9 changed (other values), 10 to 14 new; rows 0 to 4 only the backup has as they are
        fill(db, 5, 15, 2);
        for (String t : LOG_TABLES) db.getWritableDatabase().execSQL("DELETE FROM " + t + " WHERE rowid IN (SELECT rowid FROM " + t + " LIMIT 2)");
        Map<String, String> phone = rows(db);
        long events = db.eventCount();
        List<String> ev = PipelineTest.events58(db);
        byte[] dbBytes = PipelineTest.zipEntry(full, "openring.db");
        Object[][] versions = {
            {"this version", full},
            {"schema 14", PipelineTest.withDb(full, PipelineTest.alter(dbBytes, 14, "ALTER TABLE life_days DROP COLUMN minutes"))},
            {"schema 11", PipelineTest.withDb(full, PipelineTest.alter(dbBytes, 11, "DROP TABLE life_days", "DROP TABLE life_tags",
                    "DROP TABLE sound_nights", "DROP TABLE sound_clips", "DROP TABLE sound_gaps", "DROP TABLE sleep_manual"))},
        };
        int n = 0;
        for (Object[] v : versions) {
            String label = (String) v[0];
            byte[] backup = (byte[]) v[1];
            Map<String, String> want = backupAlone(backup, "openring501-alone" + (n++));
            want.putAll(phone);
            Backup.Result r = Backup.read(c, new java.io.ByteArrayInputStream(backup));
            db = Db.get(c);
            Map<String, String> got = rows(db);
            check("#501 restore of a backup of " + label + ": every row of every log table is the phone's where it had one, the backup's otherwise ("
                    + want.size() + " rows, NULL, text, integer and real)", r.ok && r.history && text(got).equals(text(want)), r.message + " " + firstDiff(text(got), text(want)));
            check("#501 restore of " + label + ": the ring history is the backup's, at this version, no .old left", db.eventCount() == events
                    && PipelineTest.events58(db).equals(ev) && db.getReadableDatabase().getVersion() == PipelineTest.CUR
                    && !new File(c.getDatabasePath(Db.REAL).getPath() + ".old").exists(), db.eventCount());
            Backup.Result again = Backup.read(c, new java.io.ByteArrayInputStream(backup));
            db = Db.get(c);
            check("#501 the same restore of " + label + " twice: the same rows", again.ok && text(rows(db)).equals(text(want)), firstDiff(text(rows(db)), text(want)));
            // the next round starts from the phone as it was
            for (String t : LOG_TABLES) db.getWritableDatabase().execSQL("DELETE FROM " + t);
            putBack(db, phone);
            check("#501 the phone's rows put back for the next round", text(rows(db)).equals(text(phone)), firstDiff(text(rows(db)), text(phone)));
        }
        // no write ahead log file is left over after a restore (that the log is folded in before .old goes is the source
        // order check in sources(); the test's SQLite has no write ahead log, so this cannot prove the fold itself)
        File wal = new File(c.getDatabasePath(Db.REAL).getPath() + "-wal");
        Backup.read(c, new java.io.ByteArrayInputStream(full));
        check("#359 after a restore no left over write ahead log (empty or none)", !wal.exists() || wal.length() == 0, wal.length());
    }

    /** Writes the rows of {@link #rows} back (each column with its type), for the next round of a test. */
    static void putBack(Db db, Map<String, String> m) {
        SQLiteDatabase d = db.getWritableDatabase();
        for (Map.Entry<String, String> e : m.entrySet()) {
            String t = e.getKey().split("\\|")[0];
            List<String> names = new ArrayList<String>();
            List<Object> vals = new ArrayList<Object>();
            for (String part : e.getValue().trim().split(" (?=[a-z_]+=)")) {
                int eq = part.indexOf('=');
                names.add(part.substring(0, eq));
                String v = part.substring(eq + 1);
                vals.add(v.equals("NULL") ? null : v.charAt(0) == 'r' ? (Object) Double.longBitsToDouble(Long.parseLong(v.substring(1)))
                        : v.charAt(0) == 'i' ? (Object) Long.parseLong(v.substring(1)) : v.substring(1));
            }
            StringBuilder marks = new StringBuilder();
            for (int i = 0; i < names.size(); i++) marks.append(i == 0 ? "?" : ", ?");
            d.execSQL("INSERT OR REPLACE INTO " + t + "(" + String.join(", ", names) + ") VALUES (" + marks + ")", vals.toArray());
        }
    }

    static void failAt(String step) throws Exception {
        java.lang.reflect.Field f = Db.class.getDeclaredField("failMergeAt");
        f.setAccessible(true);
        f.set(null, step);
    }

    /**
     * Db.history, which an Undo compares (review of #526): the same after demo mode on and off (a new Db on the same file) and after
     * a restore that failed and was rolled back, another one after a restore that worked.
     */
    static void historyNumber() throws Exception {
        Context c = PipelineTest.phone254("openring526-history");
        Db db = Db.get(c);
        fill(db, 0, 3, 5);
        byte[] full = PipelineTest.backup252(c);
        long tapped = db.history;
        app.openring.data.Prefs.of(c).setDemo(true);
        Db demo = Db.get(c);
        app.openring.data.Prefs.of(c).setDemo(false);
        Db back = Db.get(c);
        check("#407 demo mode on and off opens the same history in a new Db, so Undo still works", Db.DEMO.equals(demo.fileName) && back != db
                && Db.REAL.equals(back.fileName) && back.history == tapped, back.history + " and " + tapped);
        Backup.Result r;
        failAt("phone");
        try {
            r = Backup.read(c, new java.io.ByteArrayInputStream(full));
        } finally {
            failAt(null);
        }
        check("#407 a restore that failed and went back keeps the number, so Undo still works", !r.ok && Db.get(c).history == tapped, Db.get(c).history + " " + r.message);
        r = Backup.read(c, new java.io.ByteArrayInputStream(full));
        long first = Db.get(c).history;
        check("#407 a restore gives another number, so Undo refuses", r.ok && first != tapped, first + " " + r.message);
        r = Backup.read(c, new java.io.ByteArrayInputStream(full));
        check("#407 a second restore another one again", r.ok && Db.get(c).history != first && Db.get(c).history != tapped, Db.get(c).history);
    }

    /** A stop at each step of the merge, for a backup of this version and of schema 11: every old row and event stays, no .old. */
    static void interrupted() throws Exception {
        Context c = PipelineTest.phone254("openring501-stop");
        Db db = Db.get(c);
        fill(db, 0, 8, 3);
        byte[] full = PipelineTest.backup252(c);
        fill(db, 4, 12, 4);
        String before = text(rows(db));
        long events = db.eventCount();
        byte[] old = PipelineTest.withDb(full, PipelineTest.alter(PipelineTest.zipEntry(full, "openring.db"), 11, "DROP TABLE life_days",
                "DROP TABLE life_tags", "DROP TABLE sound_nights", "DROP TABLE sound_clips", "DROP TABLE sound_gaps", "DROP TABLE sleep_manual"));
        StringBuilder bad = new StringBuilder();
        String[] steps = {"read", "write", "life", "sounds", "hand", "phone", "done"};
        for (Object[] v : new Object[][] {{"this version", full}, {"schema 11", old}}) {
            for (String step : steps) {
                failAt(step);
                Backup.Result r;
                try {
                    r = Backup.read(c, new java.io.ByteArrayInputStream((byte[]) v[1]));
                } finally {
                    failAt(null);
                }
                db = Db.get(c);
                if (r.ok || !text(rows(db)).equals(before) || db.eventCount() != events
                        || new File(c.getDatabasePath(Db.REAL).getPath() + ".old").exists()) bad.append(v[0]).append(' ').append(step).append(", ");
            }
        }
        check("#501 a restore stopped at each of " + steps.length + " merge steps (this version and schema 11): refused, every old row and event as it was, no .old",
                bad.length() == 0, bad);
        Backup.Result r = Backup.read(c, new java.io.ByteArrayInputStream(full));
        check("#501 after the stops a restore works", r.ok && r.history, r.message);
    }

    /**
     * A phone without log rows restores a backup: every table of the restored file holds what the backup's file holds, row for
     * row (the copy is byte for byte, the open and its checks change no row), apart from the analysis bookkeeping in kv.
     */
    static void restoredIsTheBackup() throws Exception {
        Context c = PipelineTest.phone254("openring359-same");
        Db db = Db.get(c);
        fill(db, 0, 6, 5);
        byte[] full = PipelineTest.backup252(c);
        Context e = PipelineTest.freshDb("openring359-empty");
        Backup.Result r = Backup.read(e, new java.io.ByteArrayInputStream(full));
        PipelineTest.restart242();
        File restored = e.getDatabasePath(Db.REAL);
        File source = Files.createTempFile("backup359", ".db").toFile();
        Files.write(source.toPath(), PipelineTest.zipEntry(full, "openring.db"));
        List<String> diff = new ArrayList<String>();
        int tables = 0;
        try (java.sql.Connection a = java.sql.DriverManager.getConnection("jdbc:sqlite:" + source.getPath());
             java.sql.Connection b = java.sql.DriverManager.getConnection("jdbc:sqlite:" + restored.getPath())) {
            for (String t : tableNames(a)) {
                if (t.equals("kv")) continue;
                tables++;
                if (!tableText(a, t).equals(tableText(b, t))) diff.add(t);
            }
        }
        check("#359 restored onto an empty phone: every table but kv row for row the backup's (" + tables + " tables)", r.ok && r.history && diff.isEmpty() && tables > 20,
                r.message + " " + diff);
        source.delete();
        PipelineTest.freshDb("openring359-done");
        PipelineTest.rmTree(e.dir);
    }

    static List<String> tableNames(java.sql.Connection cn) throws Exception {
        List<String> out = new ArrayList<String>();
        try (java.sql.Statement st = cn.createStatement(); java.sql.ResultSet r = st.executeQuery(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name")) {
            while (r.next()) out.add(r.getString(1));
        }
        return out;
    }

    static String tableText(java.sql.Connection cn, String t) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (java.sql.Statement st = cn.createStatement(); java.sql.ResultSet r = st.executeQuery("SELECT * FROM " + t)) {
            int n = r.getMetaData().getColumnCount();
            List<String> lines = new ArrayList<String>();
            while (r.next()) {
                StringBuilder l = new StringBuilder();
                for (int i = 1; i <= n; i++) {
                    Object v = r.getObject(i);
                    l.append(v instanceof byte[] ? Arrays.toString((byte[]) v) : v instanceof Double ? "d" + Double.doubleToRawLongBits((Double) v) : String.valueOf(v)).append('|');
                }
                lines.add(l.toString());
            }
            java.util.Collections.sort(lines);
            for (String l : lines) sb.append(l).append('\n');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------------------------------- source checks

    static void sources() throws Exception {
        String data = "app/src/main/java/app/openring/data/";
        String ui = "app/src/main/java/app/openring/ui/";
        // #359: every whole file copy of the history goes through FileCopy, which syncs
        String fc = src(data + "FileCopy.java");
        check("#359 FileCopy.copy flushes and syncs before it closes", fc.indexOf("out.flush();") > 0 && fc.indexOf("out.getFD().sync();") > fc.indexOf("out.flush();")
                && fc.indexOf("out.close();") > fc.indexOf("out.getFD().sync();"), null);
        StringBuilder own = new StringBuilder();
        for (String f : new String[] {"Db.java", "BeforeUpdate.java", "Exporter.java", "AutoBackup.java"}) {
            String s = src(data + f);
            if (s.contains("FileOutputStream") || s.matches("(?s).*static void copy\\(.*")) own.append(f).append(' ');
        }
        check("#359 Db, BeforeUpdate, Exporter and AutoBackup have no file copy of their own (no FileOutputStream, no copy method)", own.length() == 0, own);
        String db = src(data + "Db.java"), bu = src(data + "BeforeUpdate.java"), ex = src(data + "Exporter.java"), ab = src(data + "AutoBackup.java");
        check("#359 the restore's swap, the copy before an update, the automatic backup and the export copy with FileCopy.copy",
                db.contains("FileCopy.copy(src, dst);") && bu.contains("FileCopy.copy(db, partial);") && bu.contains("FileCopy.copy(side, new File(partial.getPath() + s));")
                && ex.contains("FileCopy.copy(live, tmp);") && ex.contains("FileCopy.copy(wal, new File(tmp.getPath() + \"-wal\"));")
                && ab.contains("FileCopy.copy(src, tmp);") && ab.contains("FileCopy.copy(snap, partial);"), null);
        int sw = db.indexOf("private static boolean replaceLocked");
        String swap = db.substring(sw, db.indexOf("static boolean damaged(", sw));
        int copy = swap.indexOf("FileCopy.copy(src, dst);"), ck = swap.indexOf("PRAGMA wal_checkpoint(TRUNCATE)", copy), done = swap.indexOf("mergeStep(MERGE_DONE);"),
                folder = swap.indexOf("FileCopy.syncFolder(dst.getParentFile());"), del = swap.indexOf("new java.io.File(old + SIDE[i]).delete();", folder),
                delOld = swap.indexOf("new java.io.File(old).delete();"),
                folder2 = swap.indexOf("FileCopy.syncFolder(dst.getParentFile());", delOld), ret = swap.indexOf("return logDamaged;", delOld);
        check("#359 the swap: copy, merges, the restored file's log folded in, the last step, then the folder synced, then .old deleted, then the folder synced again",
                copy > 0 && ck > copy && done > ck && folder > done && del > folder && delOld > del && folder2 > delOld && ret > folder2,
                copy + " " + ck + " " + done + " " + folder + " " + del + " " + delOld + " " + folder2 + " " + ret);
        // #501: the value line once, in TableRows; the four logs use it
        String line = "k == 'T' ? c.getString(i) : k == 'I' ? (Object) c.getLong(i) : (Object) c.getDouble(i)";
        int count = 0;
        StringBuilder where = new StringBuilder();
        for (File f : new File(data).listFiles()) {
            String s = src(f.getPath());
            if (s.contains(line)) {
                count++;
                where.append(f.getName()).append(' ');
            }
        }
        check("#501 the value line exists once, in TableRows", count == 1 && where.toString().equals("TableRows.java "), where);
        StringBuilder missing = new StringBuilder();
        for (String f : new String[] {"Periods.java", "LifeLog.java", "Sounds.java", "HandNights.java"}) {
            String s = src(data + f);
            if (!s.contains("TableRows.read(d, TABLES, ")) missing.append(f).append(' ');
        }
        String lf = src(data + "LifeLog.java"), pe = src(data + "Periods.java"), so = src(data + "Sounds.java"), hn = src(data + "HandNights.java");
        check("#501 Periods, LifeLog, Sounds and HandNights read with TableRows and write with it, each with its own merge step", missing.length() == 0
                && pe.contains("TableRows.merge(d, r, TABLES, COLUMNS, Db.MERGE_WRITE);") && lf.contains("TableRows.merge(d, r, TABLES, COLUMNS, Db.MERGE_LIFE);")
                && so.contains("TableRows.write(d, phone, TABLES, COLUMNS, Db.MERGE_SOUNDS);") && hn.contains("TableRows.merge(d, r, TABLES, ROWS, Db.MERGE_HAND);"), missing);
        // #407: the period card's Undo is forgotten wherever the life factors' is, and checks its file
        String settings = src(ui + "SettingsActivity.java"), setup = src(ui + "SetupActivity.java"), card = src(ui + "PeriodCard.java");
        int life = count(settings, "LifeCard.forget();"), period = count(settings, "PeriodCard.forget();");
        check("#407 Delete all and going back to a copy forget the period card's Undo next to the life factors' (" + period + " of " + life + ")",
                life == 2 && period == 2 && settings.indexOf("PeriodCard.forget();", settings.indexOf("DeleteAll.run(app);")) > 0
                && settings.indexOf("PeriodCard.forget();", settings.indexOf("AutoBackup.goBack(app, file, progress);")) > 0, null);
        check("#407 a restore in Setup forgets the period card's Undo", setup.indexOf("PeriodCard.forget();") > setup.indexOf("Backup.finish(appCtx, p, replaceHistory"), null);
        int u = card.indexOf("static void undo(Context c");
        String undo = card.substring(u, card.indexOf("// ----", u));
        check("#407 the period card's Undo writes only into the file it changed (the history it wrote into, as the life factors')",
                undo.indexOf("if (db.history != u.history) return LifeTags.UNDO_REPLACED;") > 0
                && undo.indexOf("if (db.history != u.history) return LifeTags.UNDO_REPLACED;") < undo.indexOf("Periods.setFlow(db")
                && card.contains("static void forget() {\n        undo = null;") && count(card, "return new Undo(db, demo, day, ") == 3, null);
    }

    static int count(String s, String part) {
        int n = 0;
        for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + 1)) n++;
        return n;
    }

    /**
     * Issue #505, phase 2a: which device counts for each value ({@code device_values}) through a backup: a round trip, an older
     * backup without it (its main device counts, the phone's rows stay), unknown keys and words left out.
     */
    static void values505() throws Exception {
        Context c = PipelineTest.freshDb("openring505-values");
        app.openring.data.Prefs p = app.openring.data.Prefs.of(c);
        p.saveKey(app.openring.core.Hex.parseKey("4431967d8bacc2659743142b68391d9a"));
        long events = app.openring.data.Db.get(c).count("SELECT COUNT(*) FROM events");
        check("#505 values: nothing saved at first", p.deviceValues() == null && p.mainDeviceStored() == -1, p.deviceValues());
        // never picked is Best for each: the backup says so, so a restore does not turn main_device's ring into a picked one
        java.io.ByteArrayOutputStream never = new java.io.ByteArrayOutputStream();
        Backup.write(c, never, false);
        String neverJson = new String(PipelineTest.zipEntry(never.toByteArray(), "openring-backup.json"), "UTF-8");
        Context nb = PipelineTest.freshDb("openring505-values-never");
        app.openring.data.Prefs pnb = app.openring.data.Prefs.of(nb);
        Backup.Result r0 = Backup.read(nb, new java.io.ByteArrayInputStream(never.toByteArray()));
        check("#505 values: never picked: the backup holds Best for each, and a restore keeps it", r0.ok
                && "best".equals(new org.json.JSONObject(neverJson).getJSONObject("device_values").optString("main"))
                && app.openring.core.DeviceValues.top(pnb.deviceValues(), pnb.mainDeviceStored()) == app.openring.core.DeviceValues.BEST, pnb.deviceValues());
        p.setDeviceValues(app.openring.core.DeviceValues.withBest(p.deviceValues(), true));
        p.setDeviceValues(app.openring.core.DeviceValues.set(p.deviceValues(), app.openring.core.DeviceValues.HEART, app.openring.core.MainDevice.WATCH,
                app.openring.core.MainDevice.RING, true, true));
        check("#505 values: Best for each and a row are saved", "main=best|heart=watch".equals(p.deviceValues()), p.deviceValues());
        // demo mode keeps its own choices (review of #664): a demo tap never changes the person's, and the backup holds the person's
        p.setDemo(true);
        check("#505 values: demo mode starts without choices", p.deviceValues() == null && "main=best|heart=watch".equals(p.deviceValuesReal()), p.deviceValues());
        p.setDeviceValues(app.openring.core.DeviceValues.set(p.deviceValues(), app.openring.core.DeviceValues.SLEEP, app.openring.core.MainDevice.WATCH,
                app.openring.core.MainDevice.RING, true, true));
        java.io.ByteArrayOutputStream inDemo = new java.io.ByteArrayOutputStream();
        Backup.write(c, inDemo, false);
        org.json.JSONObject dv = new org.json.JSONObject(new String(PipelineTest.zipEntry(inDemo.toByteArray(), "openring-backup.json"), "UTF-8")).getJSONObject("device_values");
        check("#505 values: a backup in demo mode holds the person's choices, not the demo's", "sleep=watch".equals(p.deviceValues())
                && "best".equals(dv.optString("main")) && "watch".equals(dv.optString("heart")) && !dv.has("sleep"), dv);
        p.setDemo(false);
        check("#505 values: the person's choices are back after the demo", "main=best|heart=watch".equals(p.deviceValues()), p.deviceValues());
        java.io.ByteArrayOutputStream ko = new java.io.ByteArrayOutputStream();
        Backup.write(c, ko, false);
        String json = new String(PipelineTest.zipEntry(ko.toByteArray(), "openring-backup.json"), "UTF-8");
        org.json.JSONObject v = new org.json.JSONObject(json).optJSONObject("device_values");
        check("#505 values: the backup holds them key by key, and main_device as before", v != null && "best".equals(v.optString("main"))
                && "watch".equals(v.optString("heart")) && v.length() == 2 && new org.json.JSONObject(json).has("main_device"), v);
        // a picked device: no Best for each in the backup
        p.setMainDevice(app.openring.core.MainDevice.RING);
        p.setDeviceValues(app.openring.core.DeviceValues.withBest(p.deviceValues(), false));
        java.io.ByteArrayOutputStream picked = new java.io.ByteArrayOutputStream();
        Backup.write(c, picked, false);
        org.json.JSONObject pv = new org.json.JSONObject(new String(PipelineTest.zipEntry(picked.toByteArray(), "openring-backup.json"), "UTF-8")).getJSONObject("device_values");
        check("#505 values: a picked device: the backup has the rows only", !pv.has("main") && "watch".equals(pv.optString("heart")), pv);
        p.setDeviceValues(app.openring.core.DeviceValues.withBest(p.deviceValues(), true));
        // a new phone: the same choices
        Context b = PipelineTest.freshDb("openring505-values-restore");
        app.openring.data.Prefs pb = app.openring.data.Prefs.of(b);
        Backup.Result r = Backup.read(b, new java.io.ByteArrayInputStream(ko.toByteArray()));
        java.util.Map<String, String> got = app.openring.core.DeviceValues.parse(pb.deviceValues());
        check("#505 values: a restore on a new phone brings them", r.ok && "best".equals(got.get("main")) && "watch".equals(got.get("heart")) && got.size() == 2
                && app.openring.core.DeviceValues.top(pb.deviceValues(), pb.mainDeviceStored()) == app.openring.core.DeviceValues.BEST, pb.deviceValues());
        // an older backup (no device_values, main_device Watch) on a phone with Best and a row: its main device counts, the row stays
        org.json.JSONObject older = new org.json.JSONObject(PipelineTest.removeKey(json, "device_values"));
        older.put("main_device", app.openring.core.MainDevice.WATCH);
        Backup.Result r2 = Backup.read(b, new java.io.ByteArrayInputStream(PipelineTest.zipJson(older.toString())));
        check("#505 values: an older backup: its main device counts, Best for each is dropped, the phone's rows stay", r2.ok
                && "heart=watch".equals(pb.deviceValues()) && pb.mainDeviceStored() == app.openring.core.MainDevice.WATCH
                && app.openring.core.DeviceValues.top(pb.deviceValues(), pb.mainDeviceStored()) == app.openring.core.MainDevice.WATCH, pb.deviceValues());
        // an older backup on a new phone: nothing of this phase, the main device of the backup
        Context n = PipelineTest.freshDb("openring505-values-old");
        app.openring.data.Prefs pn = app.openring.data.Prefs.of(n);
        Backup.Result r3 = Backup.read(n, new java.io.ByteArrayInputStream(PipelineTest.zipJson(older.toString())));
        check("#505 values: an older backup on a new phone restores as before", r3.ok && pn.deviceValues() == null && pn.mainDeviceStored() == app.openring.core.MainDevice.WATCH,
                pn.deviceValues());
        // a broken value: only the real keys and words come back
        org.json.JSONObject broken = new org.json.JSONObject(json);
        broken.put("device_values", new org.json.JSONObject().put("sleep", "watch").put("heart", "phone").put("steps", "watch").put("main", "ring").put("x", 3));
        Backup.Result r4 = Backup.read(n, new java.io.ByteArrayInputStream(PipelineTest.zipJson(broken.toString())));
        check("#505 values: a broken value keeps only real keys and words", r4.ok && "sleep=watch".equals(pn.deviceValues()), pn.deviceValues());
        // an empty object: no choice left (a backup made with every value on the main device)
        org.json.JSONObject empty = new org.json.JSONObject(json);
        empty.put("device_values", new org.json.JSONObject());
        Backup.Result r5 = Backup.read(n, new java.io.ByteArrayInputStream(PipelineTest.zipJson(empty.toString())));
        check("#505 values: an empty object leaves no choice", r5.ok && pn.deviceValues() == null, pn.deviceValues());
        check("#505 values: no event written", app.openring.data.Db.get(c).count("SELECT COUNT(*) FROM events") == events, null);
    }

    /**
     * Review of #664 (the older #591): a device chip in demo mode never writes the person's main device or their Best for each.
     * Someone who never picked opens the demo and taps Watch: back on their own data nothing was picked (Best for each, the ring
     * first), and the demo still shows its own Watch. The backup, in demo mode too, holds and restores the person's own.
     */
    static void demoMain505() throws Exception {
        final int R = app.openring.core.MainDevice.RING, W = app.openring.core.MainDevice.WATCH;
        Context c = PipelineTest.freshDb("openring505-demo-main");
        app.openring.data.Prefs p = app.openring.data.Prefs.of(c);
        p.saveKey(app.openring.core.Hex.parseKey("4431967d8bacc2659743142b68391d9a"));
        check("#664 demo main: never picked is Best for each", p.mainDeviceStored() == -1
                && app.openring.core.DeviceValues.top(p.deviceValues(), p.mainDeviceStored()) == app.openring.core.DeviceValues.BEST, p.mainDeviceStored());
        // in demo mode: the Watch chip as Settings taps it (main device, then the rows through pick)
        p.setDemo(true);
        p.setMainDevice(W);
        p.setDeviceValues(app.openring.core.DeviceValues.pick(p.deviceValues(), false, app.openring.core.MainDevice.shown(W, true, true, false), true, true));
        check("#664 demo main: the demo reads its own pick", p.mainDeviceStored() == W && p.mainDevice() == W
                && app.openring.core.DeviceValues.top(p.deviceValues(), p.mainDeviceStored()) == W, p.mainDeviceStored());
        check("#664 demo main: the person's main device and Best for each are untouched", p.mainDeviceStoredReal() == -1 && p.deviceValuesReal() == null
                && app.openring.core.DeviceValues.top(p.deviceValuesReal(), p.mainDeviceStoredReal()) == app.openring.core.DeviceValues.BEST, p.mainDeviceStoredReal());
        // a backup made in demo mode holds the person's own: Best for each, not the demo's Watch
        java.io.ByteArrayOutputStream inDemo = new java.io.ByteArrayOutputStream();
        Backup.write(c, inDemo, false);
        org.json.JSONObject bj = new org.json.JSONObject(new String(PipelineTest.zipEntry(inDemo.toByteArray(), "openring-backup.json"), "UTF-8"));
        check("#664 demo main: a backup in demo mode holds the person's main device", bj.optInt("main_device", -1) == R
                && "best".equals(bj.getJSONObject("device_values").optString("main")), bj.opt("main_device"));
        p.setDemo(false);
        check("#664 demo main: back on their own data nothing was picked", p.mainDeviceStored() == -1 && p.deviceValues() == null
                && app.openring.core.DeviceValues.top(p.deviceValues(), p.mainDeviceStored()) == app.openring.core.DeviceValues.BEST, p.mainDeviceStored());
        // a pick of their own stays theirs through the demo, both ways
        p.setMainDevice(R);
        p.setDeviceValues(app.openring.core.DeviceValues.pick(p.deviceValues(), false, R, true, true));
        p.setDemo(true);
        check("#664 demo main: the demo keeps its Watch over the person's Ring", p.mainDeviceStored() == W
                && app.openring.core.DeviceValues.top(p.deviceValues(), p.mainDeviceStored()) == W, p.mainDeviceStored());
        // Best for each tapped in the demo, as Settings does it
        int best = app.openring.core.MainDevice.shown(-1, true, true, false);
        p.setMainDevice(best);
        p.setDeviceValues(app.openring.core.DeviceValues.pick(p.deviceValues(), true, best, true, true));
        check("#664 demo main: Best for each in the demo leaves the person's Ring", p.mainDeviceStoredReal() == R && p.deviceValuesReal() == null
                && app.openring.core.DeviceValues.top(p.deviceValues(), p.mainDeviceStored()) == app.openring.core.DeviceValues.BEST, p.deviceValuesReal());
        // a restore started in demo mode (it ends demo mode) writes the person's own, not the demo's
        org.json.JSONObject w = new org.json.JSONObject(bj.toString());
        w.put("main_device", W);
        w.remove("device_values");
        Backup.Result r = Backup.read(c, new java.io.ByteArrayInputStream(PipelineTest.zipJson(w.toString())));
        check("#664 demo main: a restore in demo mode sets the person's main device", r.ok && !p.demo() && p.mainDeviceStored() == W
                && app.openring.core.DeviceValues.top(p.deviceValues(), p.mainDeviceStored()) == W, r.message);
        p.setDemo(true);
        check("#664 demo main: the restore leaves the demo's own choice", p.mainDeviceStored() == best && "main=best".equals(p.deviceValues()), p.deviceValues());
        p.setDemo(false);
        // the places that must use the person's own key (source pins)
        String backup = src("app/src/main/java/app/openring/data/Backup.java");
        check("#664 demo main: the backup writes and restores the person's main device", backup.contains("\"main_device\", p.mainDeviceReal()")
                && backup.contains("p.setMainDeviceReal(main)") && backup.contains("top(p.deviceValuesReal(), p.mainDeviceStoredReal())")
                && !backup.contains("p.mainDevice()") && !backup.contains("p.setMainDevice(main)"), null);
    }

    /**
     * Review of #664: a tap on Best for each also stores the device shown now in {@code main_device} (not the one picked before), so
     * a backup and an older version name the device the person sees; the "best" word keeps the top choice Best for each, and a
     * restore into this version stays Best for each.
     */
    static void bestMain505() throws Exception {
        final int R = app.openring.core.MainDevice.RING, W = app.openring.core.MainDevice.WATCH;
        Context c = PipelineTest.freshDb("openring505-best-main");
        app.openring.data.Prefs p = app.openring.data.Prefs.of(c);
        p.saveKey(app.openring.core.Hex.parseKey("4431967d8bacc2659743142b68391d9a"));
        // Watch picked first, then Best for each, as the chips in Settings do it (ring and watch, no phone)
        p.setMainDevice(W);
        p.setDeviceValues(app.openring.core.DeviceValues.pick(p.deviceValues(), false, app.openring.core.MainDevice.shown(W, true, true, false), true, true));
        int best = app.openring.core.MainDevice.shown(-1, true, true, false);
        p.setMainDevice(best);
        p.setDeviceValues(app.openring.core.DeviceValues.pick(p.deviceValues(), true, best, true, true));
        check("#664 best main: Best for each stores the ring shown, the top choice stays Best", best == R && p.mainDeviceStored() == R
                && app.openring.core.DeviceValues.top(p.deviceValues(), p.mainDeviceStored()) == app.openring.core.DeviceValues.BEST, p.mainDeviceStored());
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        Backup.write(c, out, false);
        org.json.JSONObject bj = new org.json.JSONObject(new String(PipelineTest.zipEntry(out.toByteArray(), "openring-backup.json"), "UTF-8"));
        check("#664 best main: the backup names the device shown next to Best for each", bj.optInt("main_device", -1) == R
                && "best".equals(bj.getJSONObject("device_values").optString("main")), bj.opt("main_device"));
        // an older version reads only main_device: the ring the person sees, not the Watch of before
        org.json.JSONObject older = new org.json.JSONObject(bj.toString());
        older.remove("device_values");
        Context o = PipelineTest.freshDb("openring505-best-main-old");
        app.openring.data.Prefs po = app.openring.data.Prefs.of(o);
        Backup.Result ro = Backup.read(o, new java.io.ByteArrayInputStream(PipelineTest.zipJson(older.toString())));
        check("#664 best main: read as an older version reads it, the backup gives the ring", ro.ok && po.mainDeviceStored() == R
                && app.openring.core.DeviceValues.top(po.deviceValues(), po.mainDeviceStored()) == R, po.mainDeviceStored());
        // a restore into this version stays Best for each
        Context n = PipelineTest.freshDb("openring505-best-main-new");
        app.openring.data.Prefs pn = app.openring.data.Prefs.of(n);
        Backup.Result rn = Backup.read(n, new java.io.ByteArrayInputStream(out.toByteArray()));
        check("#664 best main: a restore into this version stays Best for each", rn.ok && pn.mainDeviceStored() == R && "main=best".equals(pn.deviceValues())
                && app.openring.core.DeviceValues.top(pn.deviceValues(), pn.mainDeviceStored()) == app.openring.core.DeviceValues.BEST, pn.deviceValues());
        String settings = src("app/src/main/java/app/openring/ui/SettingsActivity.java");
        int chip = settings.indexOf("DeviceValues.BEST_CHIP, top ==");
        int end = chip < 0 ? -1 : settings.indexOf("});", chip);
        String tap = chip < 0 || end < 0 ? "" : settings.substring(chip, end);
        check("#664 best main: the Best for each chip stores the device shown", tap.contains("int best = app.openring.core.MainDevice.shown(-1, ring, watch, phone);")
                && tap.contains("p.setMainDevice(best);") && tap.contains("DeviceValues.pick(saved, true, best, ring, watch)"), tap);
    }

    /**
     * Which device each chart shows (issue #505, phase 1b): the person's choices travel with a backup key by key, never the demo's;
     * an older backup without them keeps the phone's choices (Main device on a new phone); a tab the backup does not name is Main
     * device; a broken value keeps only real keys and words; Reset layout puts them back; demo mode keeps its own. Display only:
     * the history is not touched.
     */
    static void charts505() throws Exception {
        Context c = PipelineTest.freshDb("openring505-charts");
        app.openring.data.Prefs p = app.openring.data.Prefs.of(c);
        p.saveKey(app.openring.core.Hex.parseKey("4431967d8bacc2659743142b68391d9a"));
        long events = app.openring.data.Db.get(c).count("SELECT COUNT(*) FROM events");
        check("#505 charts: Main device everywhere at first", p.charts("body") == null && p.charts("sleep") == null, null);
        p.setCharts("body", app.openring.core.ChartDevices.set(p.charts("body"), "heart rate today", app.openring.core.ChartDevices.BOTH));
        p.setCharts("sleep", app.openring.core.ChartDevices.set(p.charts("sleep"), "heart rate", app.openring.core.ChartDevices.WATCH));
        // demo mode keeps its own choices, the person's stay
        p.setDemo(true);
        check("#505 charts: demo mode starts on Main device", p.charts("body") == null, p.charts("body"));
        p.setCharts("body", app.openring.core.ChartDevices.set(null, "heart rate today", app.openring.core.ChartDevices.RING));
        p.setDemo(false);
        check("#505 charts: the person's choices are back after the demo", "heart rate today=both".equals(p.charts("body")) && "heart rate=watch".equals(p.charts("sleep")), p.charts("body"));
        java.io.ByteArrayOutputStream ko = new java.io.ByteArrayOutputStream();
        Backup.write(c, ko, false);
        String json = new String(PipelineTest.zipEntry(ko.toByteArray(), "openring-backup.json"), "UTF-8");
        org.json.JSONObject charts = new org.json.JSONObject(json).optJSONObject("charts");
        check("#505 charts: the backup holds them key by key, not the demo's", charts != null && "both".equals(charts.getJSONObject("body").optString("heart rate today"))
                && "watch".equals(charts.getJSONObject("sleep").optString("heart rate")) && !charts.toString().contains("\"ring\"") && !charts.has("today"), json.length());
        // a new phone
        Context b = PipelineTest.freshDb("openring505-charts-restore");
        app.openring.data.Prefs pb = app.openring.data.Prefs.of(b);
        Backup.Result r = Backup.read(b, new java.io.ByteArrayInputStream(ko.toByteArray()));
        check("#505 charts: a restore on a new phone brings the choices", r.ok && "heart rate today=both".equals(pb.charts("body")) && "heart rate=watch".equals(pb.charts("sleep"))
                && pb.charts("today") == null, r.message);
        // an older backup without them on a new phone: Main device everywhere
        String old = PipelineTest.removeKey(json, "charts");
        Context n = PipelineTest.freshDb("openring505-charts-old");
        app.openring.data.Prefs pn = app.openring.data.Prefs.of(n);
        Backup.Result r2 = Backup.read(n, new java.io.ByteArrayInputStream(PipelineTest.zipJson(old)));
        boolean allMain = true;
        for (String tab : app.openring.core.Layout.TABS) allMain &= pn.charts(tab) == null && pn.chartsReal(tab) == null;
        check("#505 charts: an older backup without them restores as Main device on a new phone", r2.ok && !old.contains("\"charts\"") && allMain, r2.message);
        // an older backup on a phone with choices: the phone keeps its own (as main_device and the layout do)
        pb.setCharts("body", app.openring.core.ChartDevices.set(null, "heart rate today", app.openring.core.ChartDevices.RING));
        Backup.Result r3 = Backup.read(b, new java.io.ByteArrayInputStream(PipelineTest.zipJson(old)));
        check("#505 charts: an older backup keeps the phone's choices", r3.ok && "heart rate today=ring".equals(pb.charts("body")) && "heart rate=watch".equals(pb.charts("sleep")), r3.message);
        // a backup with Main device everywhere puts the phone back to Main device (an empty object)
        p.resetTiles(null);
        check("#505 charts: Reset layout puts every chart on Main device", p.charts("body") == null && p.charts("sleep") == null, p.charts("body"));
        p.setDemo(true);
        check("#505 charts: Reset layout outside the demo leaves the demo's own", "heart rate today=ring".equals(p.charts("body")), p.charts("body"));
        p.resetTiles(null);
        check("#505 charts: Reset layout in demo mode clears only the demo's", p.charts("body") == null, null);
        p.setDemo(false);
        java.io.ByteArrayOutputStream std = new java.io.ByteArrayOutputStream();
        Backup.write(c, std, false);
        String stdJson = new String(PipelineTest.zipEntry(std.toByteArray(), "openring-backup.json"), "UTF-8");
        Backup.read(b, new java.io.ByteArrayInputStream(std.toByteArray()));
        check("#505 charts: a backup with every chart on Main device restores Main device", stdJson.contains("\"charts\":{}") && pb.charts("body") == null && pb.charts("sleep") == null, stdJson.length());
        // a broken value: only real keys with known words, nothing fails
        org.json.JSONObject o = new org.json.JSONObject(json);
        org.json.JSONObject bad = new org.json.JSONObject();
        bad.put("body", new org.json.JSONObject().put("Heart Rate", "both").put("heart rate today", "sideways").put("x", "ring").put("y", 5).put("z", "main"));
        bad.put("sleep", "watch");
        bad.put("nonsense", new org.json.JSONObject().put("a", "both"));
        o.put("charts", bad);
        Backup.Result r4 = Backup.read(b, new java.io.ByteArrayInputStream(PipelineTest.zipJson(o.toString())));
        check("#505 charts: a broken value keeps only real keys with known words", r4.ok && "x=ring".equals(pb.charts("body")) && pb.charts("sleep") == null, r4.message + " " + pb.charts("body"));
        check("#505 charts: the choices change nothing of the history", app.openring.data.Db.get(c).count("SELECT COUNT(*) FROM events") == events, events);
        // phase 1b2: the night's stages next to the night's heart rate on the Sleep tab, both in the backup and back on a new phone
        p.setCharts("sleep", app.openring.core.ChartDevices.set(app.openring.core.ChartDevices.set(null, "heart rate", app.openring.core.ChartDevices.BOTH),
                "sleep depth through the night", app.openring.core.ChartDevices.WATCH));
        java.io.ByteArrayOutputStream two = new java.io.ByteArrayOutputStream();
        Backup.write(c, two, false);
        org.json.JSONObject sleepJson = new org.json.JSONObject(new String(PipelineTest.zipEntry(two.toByteArray(), "openring-backup.json"), "UTF-8"))
                .getJSONObject("charts").optJSONObject("sleep");
        check("#505 1b2 charts: the backup holds both Sleep charts key by key", sleepJson != null && "both".equals(sleepJson.optString("heart rate"))
                && "watch".equals(sleepJson.optString("sleep depth through the night")) && sleepJson.length() == 2, sleepJson);
        Context b2 = PipelineTest.freshDb("openring505-charts-1b2");
        app.openring.data.Prefs pb2 = app.openring.data.Prefs.of(b2);
        Backup.Result r5 = Backup.read(b2, new java.io.ByteArrayInputStream(two.toByteArray()));
        check("#505 1b2 charts: both Sleep charts come back on a new phone", r5.ok && app.openring.core.ChartDevices.get(pb2.charts("sleep"), "heart rate") == app.openring.core.ChartDevices.BOTH
                && app.openring.core.ChartDevices.get(pb2.charts("sleep"), "sleep depth through the night") == app.openring.core.ChartDevices.WATCH, pb2.charts("sleep"));
        p.setDemo(true);
        check("#505 1b2 charts: demo mode does not see them", p.charts("sleep") == null, p.charts("sleep"));
        p.setDemo(false);
        p.resetTiles(null);
        check("#505 1b2 charts: Reset layout puts the night chart back to Main device too", p.charts("sleep") == null, p.charts("sleep"));
    }
}
