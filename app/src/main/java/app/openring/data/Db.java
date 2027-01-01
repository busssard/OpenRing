package app.openring.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.openring.core.Dating;
import app.openring.core.EventCodec;
import app.openring.core.RingEvent;
import app.openring.core.TimeLine;

/**
 * Local SQLite store. Raw ring events are kept losslessly (so better decoders can re process old
 * data) and dated against wall clock anchors per boot epoch; computed nights and days are cached
 * as JSON. Nothing leaves the phone unless you export it.
 */
public final class Db extends SQLiteOpenHelper {
    static final int VERSION = 15;
    private static Db instance;
    public static final String REAL = "openring.db", DEMO = "openring-demo.db";
    /** The database file in use: the real history, or the demo history in demo mode. */
    public final String fileName;

    /** How often the real file was replaced since the app started ({@link #replaceWith}: a restore, going back to a copy). Guarded by Db.class. */
    private static long replaced;
    /**
     * Which history this object opened: the same number as long as the real file was not replaced, also after demo mode was
     * turned on and off (which closes this object and opens a new one on the same file). An Undo compares it, not the object
     * (review of #526).
     */
    public final long history;

    public static synchronized Db get(Context c) {
        String name = Prefs.of(c).demo() ? DEMO : REAL;
        if (instance != null && !instance.fileName.equals(name)) {
            // into demo mode while a phone reading is written through the real file's helper (PhoneStore.record writes
            // without this lock, code review of the device choice): it is kept aside for the readings, never closed under it
            if (writers > 0 && REAL.equals(instance.fileName) && realAside == null) realAside = instance;
            else instance.close();
            instance = null;
        }
        // back from demo mode: the real file's helper the phone's readings used meanwhile (issue #329) is taken over, so
        // there is never a second one on the same file
        if (instance == null && REAL.equals(name) && realAside != null) {
            instance = realAside;
            realAside = null;
        }
        if (instance == null) {
            if (REAL.equals(name)) recoverSwap(c);
            // the first open after an update copies the history first, before the helper upgrades it (issue #242)
            BeforeUpdate.ensure(c);
            instance = new Db(c.getApplicationContext(), name);
        }
        return instance;
    }

    /** The real history's helper while demo mode shows the demo file, for the phone's step readings only (issue #329). */
    private static Db realAside;

    /**
     * The real history, also while demo mode is shown (issue #329, phase 1b): the phone's step readings are the person's,
     * never the demo's. Outside demo mode it is {@link #get}'s own helper; in demo mode a second helper on the real file
     * (the demo has its own file, so the two never meet), taken over by {@link #get} when demo mode ends and closed before a
     * restore swaps the file. Writers take it through {@link #beginWrite} ({@code PhoneStore.record}), which
     * {@link #replaceWith} waits for, so a reading never lands in a file half swapped.
     */
    static synchronized Db real(Context c) {
        if (instance != null && REAL.equals(instance.fileName)) return instance;
        if (!Prefs.of(c).demo()) return get(c);
        if (realAside == null) {
            recoverSwap(c);
            // the first open after an update copies the history first, as get() does (issue #242)
            BeforeUpdate.ensure(c);
            realAside = new Db(c.getApplicationContext(), REAL);
        }
        return realAside;
    }

    /** Writes under way through {@link #beginWrite}; swaps under way or waiting ({@link #replaceWith}). Guarded by Db.class. */
    private static int writers, swapping;

    /**
     * The real history for a short write from a background thread (the phone's step readings), or null while a restore swaps
     * the file or waits to. Code review of the device choice: the write itself runs without Db's class lock, since waiting
     * for SQLite's write (an automatic backup's copy of the whole history, a sync) while holding it would stop every
     * {@link #get} on the main thread. {@link #replaceWith} waits until each write ended with {@link #endWrite}.
     */
    static synchronized Db beginWrite(Context c) {
        if (swapping > 0) return null;
        Db d = real(c);
        writers++;
        return d;
    }

    /** The end of a write begun with {@link #beginWrite} (always, in a finally). */
    static synchronized void endWrite() {
        writers--;
        Db.class.notifyAll();
    }

    /** Closes the real file's second helper of demo mode, if any (a restore swaps the file next). */
    private static void closeAside() {
        if (realAside == null) return;
        try {
            realAside.close();
        } catch (RuntimeException ignored) {
            // it is not used any more either way
        }
        realAside = null;
    }

    /**
     * A left over {@code openring.db.old} means the last {@link #replaceWith} never finished (the
     * app was stopped in the middle): the file next to it may be missing or half copied, so the
     * kept history comes back. Runs before the real file is opened; never throws.
     */
    static synchronized void recoverSwap(Context c) {
        java.io.File dst = c.getDatabasePath(REAL);
        String old = dst.getPath() + ".old";
        if (!new java.io.File(old).exists()) return;
        try {
            for (String s : SIDE) new java.io.File(dst.getPath() + s).delete();
            for (String s : SIDE) move(old + s, dst.getPath() + s);
        } catch (java.io.IOException e) {
            // tried again before the next open or swap; the kept file is never deleted here
        }
    }

    /**
     * {@link #KEEP_FILE} instead of Android's default handler, which deletes the history with its side files when
     * SQLite reports one damaged page, so the next open starts empty (issue #255). Here the file stays as it is and
     * the error reaches the caller like any other failure (analysis stores it in {@code analysis_error}).
     */
    private Db(Context c, String name) {
        super(c, name, null, VERSION, KEEP_FILE);
        fileName = name;
        history = replaced;
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY, epoch INTEGER NOT NULL, tag INTEGER NOT NULL, ds INTEGER NOT NULL,"
                + " body BLOB NOT NULL, captured INTEGER NOT NULL, unix REAL, UNIQUE(tag, ds, body) ON CONFLICT IGNORE)");
        db.execSQL("CREATE INDEX ev_tag_unix ON events(tag, unix)");
        // no index on (epoch, ds) any more: nothing read by it (issue #257), onOpen drops it from older files
        db.execSQL("CREATE TABLE anchors (epoch INTEGER NOT NULL, ds INTEGER NOT NULL, unix INTEGER NOT NULL, source TEXT NOT NULL,"
                + " PRIMARY KEY(epoch, ds, source))");
        db.execSQL("CREATE TABLE nights (start REAL PRIMARY KEY, stop REAL NOT NULL, day TEXT NOT NULL, main INTEGER NOT NULL,"
                + " score INTEGER, json TEXT NOT NULL)");
        db.execSQL("CREATE INDEX nights_day ON nights(day)");
        db.execSQL("CREATE TABLE days (day TEXT PRIMARY KEY, json TEXT NOT NULL)");
        db.execSQL("CREATE TABLE battery (unix INTEGER PRIMARY KEY, pct INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE kv (k TEXT PRIMARY KEY, v TEXT)");
        upgradeTo2(db);
        upgradeTo3(db);
        upgradeTo4(db);
        upgradeTo5(db);
        upgradeTo6(db);
        upgradeTo7(db);
        upgradeTo8(db);
        upgradeTo9(db);
        upgradeTo10(db);
        upgradeTo11(db);
        upgradeTo12(db);
        upgradeTo13(db);
        upgradeTo14(db);
        upgradeTo15(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        if (oldV < 2) upgradeTo2(db);
        if (oldV < 3) upgradeTo3(db);
        if (oldV < 4) upgradeTo4(db);
        if (oldV < 5) upgradeTo5(db);
        if (oldV < 6) upgradeTo6(db);
        if (oldV < 7) upgradeTo7(db);
        if (oldV < 8) upgradeTo8(db);
        if (oldV < 9) upgradeTo9(db);
        if (oldV < 10) upgradeTo10(db);
        if (oldV < 11) upgradeTo11(db);
        if (oldV < 12) upgradeTo12(db);
        if (oldV < 13) upgradeTo13(db);
        if (oldV < 14) upgradeTo14(db);
        if (oldV < 15) upgradeTo15(db);
    }

    /**
     * v15: the length of a logged time (issue #435), {@code life_days.minutes}, see {@link LifeLog#add15}. Only adds the
     * column when it is missing: safe to run twice and to resume. No row changes; older files (and restored older backups)
     * get it empty, so their logged days and times stay as they were.
     */
    private static void upgradeTo15(SQLiteDatabase db) {
        LifeLog.add15(db);
    }

    /**
     * v14: nights entered by hand (issue #427), see {@link HandNights}: {@code sleep_manual}, one row per night (removal marks
     * kept, never deleted). Only adds the table ({@code IF NOT EXISTS}): safe to run twice. No existing table or row changes;
     * older files (and restored older backups) get it empty.
     */
    private static void upgradeTo14(SQLiteDatabase db) {
        HandNights.create14(db);
    }

    /**
     * v13: sleep sounds (issue #380, phase 1a), see {@link Sounds}: {@code sound_nights}, {@code sound_clips} (the marks, each
     * with its clip file's name; the sound itself is a file in {@code no_backup}, never in the database) and
     * {@code sound_gaps}. Only adds tables, each on its own ({@code IF NOT EXISTS}): safe to run twice, and an upgrade stopped
     * after the first goes on with the others. No existing table or row changes; older files (and restored older backups)
     * get them empty.
     */
    private static void upgradeTo13(SQLiteDatabase db) {
        Sounds.create13(db);
    }

    /**
     * v12: life factors (issue #292, phase 1), see {@link LifeLog}: {@code life_days}, the tags of each calendar day (removal
     * marks kept, never deleted), and {@code life_tags}, the person's own tags and chips. Only adds tables, each on its own
     * ({@code IF NOT EXISTS}): safe to run twice, and an upgrade stopped after the first goes on with the second. No existing
     * table or row changes; older files (and restored older backups) get them empty.
     */
    private static void upgradeTo12(SQLiteDatabase db) {
        LifeLog.create12(db);
    }

    /**
     * v11: the phone's own steps (issue #329, phase 1b), see {@link PhoneStore}: {@code phone_readings}, every reading of the
     * phone's step counter as it came (only ever added to), and {@code phone_steps}, the intervals worked out from them.
     * Only adds tables and an index ({@code IF NOT EXISTS}): safe to run twice and to resume. No existing table or row
     * changes; older files (and restored older backups) get them empty.
     */
    private static void upgradeTo11(SQLiteDatabase db) {
        PhoneStore.create11(db);
        // an upgrade stopped half way may have left readings without their intervals: the next day load works them out again
        // from the readings (PhoneStore.forDay); with no reading stored there is nothing to do
        PhoneStore.ruleUnknown(db);
    }

    /**
     * v10: the watch setup (issue #251): {@code watch_moves}, per watch record its intensity and metres climbed and
     * descended, see {@link WatchStore#create10}. Only adds one table ({@code IF NOT EXISTS}): safe to run twice. Older
     * files get it empty; the new decoder version works it out from their raw messages before the next sync.
     */
    private static void upgradeTo10(SQLiteDatabase db) {
        WatchStore.create10(db);
    }

    /**
     * v9: the watch (issue #251, phase 1b), see {@link WatchStore}: its raw messages as they came, its devices and the
     * rows worked out from the messages. Only adds tables, each on its own ({@code IF NOT EXISTS}): safe to run twice, and an
     * upgrade stopped after some of them goes on with the rest. Older databases (and restored older backups) get them empty.
     */
    private static void upgradeTo9(SQLiteDatabase db) {
        WatchStore.create(db);
    }

    /**
     * v8: the period log (issue #252), see {@link Periods}. Calendar dates as text (yyyy-mm-dd), never unix times, so travel
     * never moves a logged day. Only adds tables, each on its own ({@code IF NOT EXISTS}): safe to run twice, and an upgrade
     * stopped after some of them goes on with the rest. Older databases (and restored older backups) get them empty.
     * <ul>
     * <li>{@code period_days}: one row per day; {@code flow} -1 removed by the person ("Nothing", a mark kept so a restore
     * cannot bring the day back), 0 spotting, 1 light, 2 medium, 3 heavy; {@code src} 0 typed on this phone, else the
     * import's id; {@code prev} the flow an import replaced (null: none); {@code made} unix seconds of the entry.</li>
     * <li>{@code period_ends}: days the person marked as the end of a period; {@code gone} 1 when the person took the mark off
     * again (kept like a day's removal mark, so a restore cannot bring it back).</li>
     * <li>{@code period_temps}: imported basal temperatures (drip, phase 1b), one per day: {@code time} "HH:MM" or null,
     * {@code c} degrees Celsius, {@code excluded} 1 when the source did not count it, {@code src} the import's id,
     * {@code gone} 1 when the import was undone (a removal mark like a day's -1, so a restore cannot bring it back).</li>
     * <li>{@code period_imports}: one row per import; {@code id} the import's time in milliseconds (an import made on
     * another phone never shares it), {@code made} unix seconds, {@code days} and {@code temps} the rows it added,
     * {@code gone} 1 once it was undone (kept as a mark, never deleted).</li>
     * </ul>
     */
    private static void upgradeTo8(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS period_days (day TEXT PRIMARY KEY, flow INTEGER NOT NULL, src INTEGER NOT NULL DEFAULT 0,"
                + " prev INTEGER, made REAL NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS period_ends (day TEXT PRIMARY KEY, made REAL NOT NULL, gone INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE IF NOT EXISTS period_temps (day TEXT PRIMARY KEY, time TEXT, c REAL NOT NULL, excluded INTEGER NOT NULL DEFAULT 0,"
                + " src INTEGER NOT NULL DEFAULT 0, gone INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE IF NOT EXISTS period_imports (id INTEGER PRIMARY KEY, made REAL NOT NULL, days INTEGER NOT NULL DEFAULT 0,"
                + " temps INTEGER NOT NULL DEFAULT 0, gone INTEGER NOT NULL DEFAULT 0)");
    }

    /**
     * v7: the times the person left out because someone else wore the ring (issue #254). Only adds a table, safe to run
     * twice; an older database (and a restored older backup) gets it empty, so nothing is left out.
     */
    private static void upgradeTo7(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS excluded (start REAL NOT NULL, stop REAL NOT NULL, made REAL PRIMARY KEY, note TEXT)");
    }

    /**
     * v6: the time ranges of Android's usage log that were really read (issue #131), so days the log
     * no longer had when it was read count as unknown, not as 0. Older databases (and restored older
     * backups) get one range from their oldest to their newest stored screen session: what was shown
     * before stays, a gap after it shows at the next read.
     */
    private static void upgradeTo6(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS screen_reads (start REAL PRIMARY KEY, stop REAL NOT NULL)");
        // no HAVING without GROUP BY: Android's SQLite accepts that only from 3.39 (Android 14); an
        // aggregate over an empty table gives one row of NULLs, which the WHERE leaves out
        db.execSQL("INSERT OR REPLACE INTO screen_reads(start, stop) SELECT a, b FROM (SELECT MIN(start) AS a, MAX(stop) AS b FROM screen)"
                + " WHERE a IS NOT NULL AND b IS NOT NULL");
    }

    /** v5: the phone's time zone over time (issue #22), so each night keeps the zone it was slept in. */
    private static void upgradeTo5(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS zones (start REAL PRIMARY KEY, stop REAL NOT NULL, id TEXT NOT NULL)");
    }

    /** v4: when each app was in front (package name, unix seconds), to leave chosen apps out of screen time. */
    private static void upgradeTo4(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS apps (pkg TEXT NOT NULL, start REAL NOT NULL, stop REAL NOT NULL, PRIMARY KEY (pkg, start))");
        db.execSQL("CREATE INDEX IF NOT EXISTS apps_stop ON apps(stop)");
    }

    /** v3: the phone's screen sessions (issue #13), unix seconds; a session still running is updated later. */
    private static void upgradeTo3(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS screen (start REAL PRIMARY KEY, stop REAL NOT NULL)");
    }

    /** v2: boot segments, so each reboot of the ring is dated on its own. */
    private static void upgradeTo2(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE events ADD COLUMN seg INTEGER");
        db.execSQL("CREATE INDEX ev_seg_ds ON events(seg, ds)");
        db.execSQL("INSERT OR REPLACE INTO kv(k, v) VALUES ('analyzed_until', '0')");
    }

    /**
     * Every open: the indexes that keep reading phone use bounded by the time asked for, not by the history since install
     * (issue #223), see {@link #screen} and {@link #appRows}, and stored nights by their end (issue #271). Only adds indexes
     * ({@code IF NOT EXISTS}), no table and no row changes: safe to run twice, a no op once they exist. Being here and not in an
     * upgrade step, a file of any version gets them at its next open, also a restored backup and a file made by an older
     * version, and {@link #VERSION} stays, so a backup of this version still restores in the one before. SQLite keeps them up
     * to date with every write, whichever code path writes, so nothing about them can go stale. If they cannot be made (a file
     * opened read only because the disk is full) the reads stay exactly right, only slower; the next open tries again.
     * Then the unused index goes ({@link #dropUnusedIndexes}, issue #257), on its own: a failure there never keeps the others.
     */
    @Override
    public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        try {
            createReadIndexes(db);
        } catch (RuntimeException e) {
            // read only: the queries below do not need the indexes to be right (no INDEXED BY), only to be fast
        }
        try {
            dropUnusedIndexes(db);
        } catch (RuntimeException e) {
            // read only: the index only takes space, the next open tries again
        }
    }

    /** The indexes of {@link #onOpen}; partial indexes came with SQLite 3.8, older than any Android version the app runs on. */
    static void createReadIndexes(SQLiteDatabase db) {
        // sessions longer than a day (rare), the second part of each read
        db.execSQL("CREATE INDEX IF NOT EXISTS screen_long ON screen(start, stop) WHERE " + LONG);
        // app ranges by start: the first part of each read, and MIN(start) in appsStart without reading every row
        db.execSQL("CREATE INDEX IF NOT EXISTS apps_start ON apps(start, pkg)");
        db.execSQL("CREATE INDEX IF NOT EXISTS apps_long ON apps(start, pkg, stop) WHERE " + LONG);
        // stored nights by their end: the reads after every sync (nightAcross, nightDaysFrom, nightSpans, firstNightDay and the
        // delete of replaceNights) take the nights ending after the boundary, not every night since install (issue #271)
        db.execSQL("CREATE INDEX IF NOT EXISTS nights_stop ON nights(stop)");
    }

    /**
     * Issue #257: {@code ev_epoch_ds ON events(epoch, ds)}, made by {@link #onCreate} up to this change, was never used by a
     * query (the dating reads by {@code seg} and id) and took about 12 % of the file and of every backup. Only the index goes,
     * never a row; {@code IF EXISTS}: safe to run twice, a no op (no write) once it is gone, and a restored older backup loses
     * it at its open. Android builds SQLite with auto vacuum on ({@code SQLITE_DEFAULT_AUTOVACUUM=1}), so the freed pages
     * leave the live file when the drop commits and every backup is smaller, the file copy of Android 8 to 10 too (no
     * {@code VACUUM}, which would rewrite the whole file; checked in PipelineTest with auto vacuum FULL).
     */
    static void dropUnusedIndexes(SQLiteDatabase db) {
        db.execSQL("DROP INDEX IF EXISTS ev_epoch_ds");
    }

    // ------------------------------------------------------------------------------- kv

    public String kv(String k, String def) {
        Cursor c = getReadableDatabase().rawQuery("SELECT v FROM kv WHERE k=?", new String[] {k});
        try {
            return c.moveToFirst() && !c.isNull(0) ? c.getString(0) : def;
        } finally {
            c.close();
        }
    }

    public long kvLong(String k, long def) {
        try {
            return Long.parseLong(kv(k, String.valueOf(def)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public void put(String k, Object v) {
        ContentValues cv = new ContentValues();
        cv.put("k", k);
        cv.put("v", v == null ? null : String.valueOf(v));
        getWritableDatabase().insertWithOnConflict("kv", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Tests only: {@link #newEpoch} throws after writing the epoch, as a stop or a failed write there would (issue #448). */
    static volatile boolean stopInNewEpoch;

    /**
     * Starts a new boot epoch and sets the download cursor to 0 in one transaction, epoch first, and returns the new epoch
     * (issue #448). A stop or a failed write anywhere inside leaves both as they were, so there is never a cursor of 0 with
     * the old epoch (the erased or restarted ring's events would join the old history). Used by the factory reset and
     * both rebases of the sync.
     */
    public long newEpoch() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long epoch = kvLong("epoch", 1) + 1;
            db.execSQL("INSERT OR REPLACE INTO kv(k, v) VALUES (?, ?)", new Object[] {"epoch", String.valueOf(epoch)});
            if (stopInNewEpoch) throw new IllegalStateException("test stop between the epoch and the cursor");
            db.execSQL("INSERT OR REPLACE INTO kv(k, v) VALUES (?, ?)", new Object[] {"cursor", "0"});
            db.setTransactionSuccessful();
            return epoch;
        } finally {
            db.endTransaction();
        }
    }

    // --------------------------------------------------------------------------- events

    /** Insert one drained batch and the anchors it carries. Returns rows actually inserted. */
    public int insertBatch(List<RingEvent> events, long epoch, long captured) {
        SQLiteDatabase db = getWritableDatabase();
        int inserted = 0;
        db.beginTransaction();
        try {
            SQLiteStatement st = db.compileStatement("INSERT INTO events(epoch, tag, ds, body, captured) VALUES (?,?,?,?,?)");
            try {
                for (RingEvent e : events) {
                    st.bindLong(1, epoch);
                    st.bindLong(2, e.tag);
                    st.bindLong(3, e.ds);
                    st.bindBlob(4, e.body);
                    st.bindLong(5, captured);
                    if (st.executeInsert() != -1) inserted++;
                }
            } finally {
                st.close();
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return inserted;
    }

    /**
     * Phone anchor: the newest drained event happened "now". Stored as a time_sync row (open_health
     * does the same) so the whole time mapping can be rebuilt from the events table alone.
     */
    public void insertPhoneAnchor(long epoch, long ds, long unix) {
        List<RingEvent> one = new ArrayList<RingEvent>();
        one.add(new RingEvent(EventCodec.TIME_SYNC, ds, TimeLine.phoneAnchorBody(unix)));
        insertBatch(one, epoch, unix);
    }

    /** Result of {@link #rebuildTime}. */
    public static final class TimeReport {
        public int segments, anchoredSegments;
        public long datedBefore, datedAfter, total;
        /** Rows whose segment or date was written (all other rows already held the result). */
        public long changed;
        /** Rows of the events table this run read (issue #220). */
        public long rowsRead;
        /** Null when only the new part was dated (issue #220), else why every row was dated again. */
        public String full;
        /** {earliest, latest, count} of the dated rows after this run, null when none is dated (issue #220: no scan for it). */
        public double[] range;
        /** The newest event id this run dated (0 for none). */
        public long lastId;
        /**
         * The earliest date, before or after, of a row whose date this run wrote (issue #188), NaN when none changed. A night
         * can move away from one day and into another, so the old date counts as much as the new one.
         */
        public double changedFrom = Double.NaN;
        /** The segments; after a run that dated only the new part they carry no time records or strays. */
        public List<TimeLine.Segment> segs;
    }

    /** Rows read per query by {@link #rebuildTime}; small pages keep Android's cursor window cheap. */
    static final int PAGE = 20000;
    /** kv: what the last dating left ({@link Dating.State}), written with the dates (issue #220). */
    static final String TIME_STATE = "time_state";
    /** Tests only: false dates every row each time, as before issue #220. */
    static volatile boolean incremental = true;
    /** Tests only: runs after each row the dating writes (a test throws from it to stop a run part way). */
    static volatile Runnable afterTimeRow;

    /** Work out the boot segment and date of the events, see {@link #rebuildTime(long, boolean)}. */
    public synchronized TimeReport rebuildTime(long nowUnix) {
        return rebuildTime(nowUnix, false);
    }

    /**
     * Work out the boot segment and wall clock time of the events and write only the rows whose stored values
     * differ (issue #21). Runs after every sync and repairs history that an interrupted sync left undated. With
     * the state of the last run (issue #220) only the new rows and the part of the newest boot they can change are
     * read ({@link Dating#step}); without it, with {@code all} (Re analyse all, Repair) or whenever a case is not
     * plainly such a one, every row is dated from scratch ({@link Dating#all}). Either way the result is the same,
     * row for row and bit for bit, as the earlier full rewrite (all rows undated, then each segment dated in turn
     * with {@code unix = anchorUnix + (ds - anchorDs) / 10.0}); the pipeline test checks that. Dates and the new
     * state are written in one transaction, so a stop keeps both as they were.
     */
    public synchronized TimeReport rebuildTime(long nowUnix, boolean all) {
        SQLiteDatabase db = getWritableDatabase();
        // read and write in one transaction, so an insert from another thread waits instead of
        // landing between the reading and the writes
        db.beginTransaction();
        try {
            String why = all ? "asked for all" : !incremental ? "the test asked for all" : null;
            TimeReport rep = null;
            if (why == null) {
                Dating.State st = Dating.State.decode(kv(TIME_STATE, null));
                if (st == null) why = "no saved state";
                else {
                    Object r = stepTime(db, st, nowUnix);
                    if (r instanceof TimeReport) rep = (TimeReport) r;
                    else why = (String) r;
                }
            }
            if (rep == null) {
                rep = allTime(db, nowUnix);
                rep.full = why;
            }
            // dates changed: those days are analysed again (issue #188). Stored in this commit with the dates, so a stop
            // between the dating and the analysis cannot lose it; it only ever lowers analyzed_until
            if (!Double.isNaN(rep.changedFrom)) reanalyseFrom(rep.changedFrom);
            db.setTransactionSuccessful();
            return rep;
        } finally {
            db.endTransaction();
        }
    }

    /** The full run: every row read and dated (issue #21's way). */
    private TimeReport allTime(SQLiteDatabase db, long nowUnix) {
        TimeReport rep = new TimeReport();
        int n = (int) countOf(db, "SELECT COUNT(*) FROM events");
        Dating.Rows rows = new Dating.Rows(n);
        int[] oldSeg = new int[n];
        double[] oldUnix = new double[n];
        long anchorRows = 0;
        long last = -1;
        while (rows.n < n) {
            // pages by id: one cursor over the whole table makes Android step over all rows
            // before it again each time it refills its window
            Cursor c = db.rawQuery("SELECT id, epoch, tag, ds, CASE WHEN tag IN (" + EventCodec.ANCHOR_TAGS_SQL + ") THEN body END, seg, unix FROM events"
                    + " WHERE id > ? ORDER BY id LIMIT " + PAGE, new String[] {String.valueOf(last)});
            int got = 0;
            try {
                while (rows.n < n && c.moveToNext()) {
                    int i = rows.n;
                    long anchor = -1;
                    boolean phone = false;
                    if (!c.isNull(4)) {
                        int tag = c.getInt(2);
                        byte[] body = c.getBlob(4);
                        anchor = EventCodec.anchorUnix(tag, body);
                        phone = tag == EventCodec.TIME_SYNC && EventCodec.isPhoneAnchor(body);
                        anchorRows++;
                    }
                    rows.add(c.getLong(0), c.getLong(1), c.getLong(3), anchor, phone);
                    oldSeg[i] = c.isNull(5) ? -1 : c.getInt(5);
                    oldUnix[i] = c.isNull(6) ? Double.NaN : c.getDouble(6);
                    if (!c.isNull(6)) rep.datedBefore++;
                    last = rows.id[i];
                    got++;
                }
            } finally {
                c.close();
            }
            if (got == 0) break;
        }
        n = rows.n;
        rep.total = n;
        rep.rowsRead = n;
        Dating.Dated d = Dating.all(rows, nowUnix);
        d.state.anchorRows = anchorRows;
        long[] id = rows.id;
        rep.segs = d.segs;
        rep.segments = d.segs.size();
        for (TimeLine.Segment sg : d.segs) if (!sg.anchors.isEmpty()) rep.anchoredSegments++;
        SQLiteStatement up = db.compileStatement("UPDATE events SET seg = ?, unix = ? WHERE id = ?");
        try {
            for (int k = 0; k < n; k++) {
                if (write(up, id[k], oldSeg[k], oldUnix[k], d.seg[k], d.unix[k])) changed(rep, oldUnix[k], d.unix[k]);
            }
        } finally {
            up.close();
        }
        report(rep, d.state);
        put(TIME_STATE, d.state.encode());
        return rep;
    }

    /**
     * Writes one row when its stored segment or date differs from the result; true when it did. Exact: SQLite and
     * Java do the same double steps, and a stored REAL reads back unchanged; a value off by a bit is only written
     * again, never kept wrong.
     */
    private static boolean write(SQLiteStatement up, long id, int oldSeg, double oldUnix, int seg, double unix) {
        if (seg == oldSeg && Double.doubleToLongBits(unix) == Double.doubleToLongBits(oldUnix)) return false;
        if (seg < 0) up.bindNull(1);
        else up.bindLong(1, seg);
        if (Double.isNaN(unix)) up.bindNull(2);
        else up.bindDouble(2, unix);
        up.bindLong(3, id);
        up.executeUpdateDelete();
        Runnable hook = afterTimeRow;
        if (hook != null) hook.run();
        return true;
    }

    /**
     * Counts a written row and, when its date changed (not only its segment), keeps the earliest of its old and new date
     * (issue #188; undated, NaN, counts for neither).
     */
    private static void changed(TimeReport rep, double was, double now) {
        rep.changed++;
        if (Double.doubleToLongBits(was) == Double.doubleToLongBits(now)) return;
        if (!Double.isNaN(was) && !(was >= rep.changedFrom)) rep.changedFrom = was;
        if (!Double.isNaN(now) && !(now >= rep.changedFrom)) rep.changedFrom = now;
    }

    private static void report(TimeReport rep, Dating.State st) {
        rep.datedAfter = st.dated;
        rep.lastId = st.lastId;
        rep.range = st.dated > 0 ? new double[] {st.dmin, st.dmax, st.dated} : null;
    }

    /**
     * The step after a sync (issue #220): a report, or the reason (a String) for the full run. Works everything out
     * before it writes the first row, so a reason never comes after a write.
     */
    private Object stepTime(SQLiteDatabase db, Dating.State st, long nowUnix) {
        long maxId = countOf(db, "SELECT COALESCE(MAX(id), 0) FROM events");
        if (maxId < st.lastId) return "fewer rows than the saved state knows";
        String moved = st.changesAt(nowUnix);
        if (moved != null) return moved;
        long rowsRead = 0;
        // the rows added since
        Dating.Rows fresh = new Dating.Rows(16);
        List<Integer> freshOldSeg = new ArrayList<Integer>();
        List<Double> freshOldUnix = new ArrayList<Double>();
        long freshAnchors = 0;
        long last = st.lastId;
        while (true) {
            Cursor c = db.rawQuery("SELECT id, epoch, tag, ds, CASE WHEN tag IN (" + EventCodec.ANCHOR_TAGS_SQL + ") THEN body END, seg, unix FROM events"
                    + " WHERE id > ? ORDER BY id LIMIT " + PAGE, new String[] {String.valueOf(last)});
            int got = 0;
            try {
                while (c.moveToNext()) {
                    long anchor = -1;
                    boolean phone = false;
                    if (!c.isNull(4)) {
                        int tag = c.getInt(2);
                        byte[] body = c.getBlob(4);
                        anchor = EventCodec.anchorUnix(tag, body);
                        phone = tag == EventCodec.TIME_SYNC && EventCodec.isPhoneAnchor(body);
                        freshAnchors++;
                    }
                    last = c.getLong(0);
                    fresh.add(last, c.getLong(1), c.getLong(3), anchor, phone);
                    freshOldSeg.add(c.isNull(5) ? -1 : c.getInt(5));
                    freshOldUnix.add(c.isNull(6) ? Double.NaN : c.getDouble(6));
                    got++;
                }
            } finally {
                c.close();
            }
            rowsRead += got;
            if (got < PAGE) break;
        }
        // a time record row gone (the app never deletes one): the stored dates may lean on it
        long anchorRows = countOf(db, "SELECT COUNT(*) FROM events WHERE tag IN (" + EventCodec.ANCHOR_TAGS_SQL + ")");
        if (anchorRows != st.anchorRows + freshAnchors) return "time records differ from the saved state";
        // the stored time_sync rows of the newest boot (about two per sync): a phone anchor may change its boot
        Dating.Rows phones = new Dating.Rows(16);
        long firstLast = st.segs.isEmpty() ? 0 : st.segs.get(st.segs.size() - 1).firstId;
        Cursor pc = db.rawQuery("SELECT id, epoch, ds, body FROM events WHERE tag = " + EventCodec.TIME_SYNC + " AND id >= ? AND id <= ? ORDER BY id",
                new String[] {String.valueOf(firstLast), String.valueOf(st.lastId)});
        try {
            while (pc.moveToNext()) {
                byte[] body = pc.getBlob(3);
                phones.add(pc.getLong(0), pc.getLong(1), pc.getLong(2), EventCodec.anchorUnix(EventCodec.TIME_SYNC, body), EventCodec.isPhoneAnchor(body));
            }
            rowsRead += phones.n;
        } finally {
            pc.close();
        }
        Dating.Step step;
        try {
            step = Dating.step(st, nowUnix, fresh, phones);
        } catch (RuntimeException e) {
            // nothing is written yet: the full run dates everything as before
            return "the step failed: " + e;
        }
        if (step.full != null) return step.full;
        // the old rows of the newest boot whose date can change, by the index on (seg, ds)
        List<long[]> oldIds = new ArrayList<long[]>();
        List<Double> oldUnix = new ArrayList<Double>();
        if (step.fromDs != Long.MAX_VALUE) {
            long fromDs = step.fromDs, afterId = -1;
            while (true) {
                Cursor c = db.rawQuery("SELECT id, ds, seg, unix FROM events WHERE seg = ? AND ds >= ? AND id <= ? AND NOT (ds = ? AND id <= ?)"
                        + " ORDER BY ds, id LIMIT " + PAGE, new String[] {String.valueOf(step.lastNo), String.valueOf(fromDs),
                        String.valueOf(st.lastId), String.valueOf(fromDs), String.valueOf(afterId)});
                int got = 0;
                try {
                    while (c.moveToNext()) {
                        long id = c.getLong(0), ds = c.getLong(1);
                        oldIds.add(new long[] {id, ds, c.getInt(2)});
                        oldUnix.add(c.isNull(3) ? Double.NaN : c.getDouble(3));
                        fromDs = ds;
                        afterId = id;
                        got++;
                    }
                } finally {
                    c.close();
                }
                rowsRead += got;
                if (got < PAGE) break;
            }
        }
        // everything is known: write
        TimeReport rep = new TimeReport();
        SQLiteStatement up = db.compileStatement("UPDATE events SET seg = ?, unix = ? WHERE id = ?");
        try {
            for (int k = 0; k < oldIds.size(); k++) {
                long[] r = oldIds.get(k);
                double was = oldUnix.get(k);
                double u = step.count(was, false, step.dateOld(r[1]));
                if (write(up, r[0], (int) r[2], was, step.lastNo, u)) changed(rep, was, u);
            }
            for (int i = 0; i < fresh.n; i++) {
                double was = freshOldUnix.get(i);
                double u = step.count(was, true, step.newUnix[i]);
                if (write(up, fresh.id[i], freshOldSeg.get(i), was, step.newSeg[i], u)) changed(rep, was, u);
            }
        } finally {
            up.close();
        }
        double[] range = null;
        if (step.needsRange()) {
            Cursor c = db.rawQuery("SELECT MIN(unix), MAX(unix) FROM events WHERE unix IS NOT NULL", null);
            try {
                if (c.moveToFirst() && !c.isNull(0)) range = new double[] {c.getDouble(0), c.getDouble(1)};
            } finally {
                c.close();
            }
        }
        Dating.State next = step.next(maxId, anchorRows, range);
        rep.total = next.total;
        rep.datedBefore = step.datedBefore();
        rep.rowsRead = rowsRead;
        rep.segments = step.segments();
        rep.anchoredSegments = step.anchoredSegments();
        rep.segs = new ArrayList<TimeLine.Segment>();
        for (Dating.Summary g : next.segs) {
            TimeLine.Segment sg = new TimeLine.Segment();
            sg.no = g.no;
            sg.firstId = g.firstId;
            sg.lastId = g.lastId;
            sg.minDs = g.minDs;
            sg.maxDs = g.maxDs;
            sg.events = g.events;
            rep.segs.add(sg);
        }
        report(rep, next);
        put(TIME_STATE, next.encode());
        return rep;
    }

    /** The first column of the first row of {@code sql} as a number, 0 when there is no row. */
    private static long countOf(SQLiteDatabase db, String sql, String... args) {
        Cursor c = db.rawQuery(sql, args.length == 0 ? null : args);
        try {
            return c.moveToFirst() ? c.getLong(0) : 0;
        } finally {
            c.close();
        }
    }

    /** The first column of the first row of {@code sql} as a number, 0 when there is no row. */
    public long count(String sql, String... args) {
        return countOf(getReadableDatabase(), sql, args);
    }

    /** "1,2,3": the event types for a {@code tag IN (...)} clause (numbers only, so nothing to escape). */
    private static String tagList(int[] tags) {
        StringBuilder in = new StringBuilder();
        for (int t : tags) {
            if (in.length() > 0) in.append(',');
            in.append(t);
        }
        return in.toString();
    }

    /** Reads every row of a {@code SELECT tag, ds, unix, body} query and closes the cursor; an undated row's unix is NaN. */
    private static List<Row> rows(Cursor c) {
        List<Row> out = new ArrayList<Row>();
        try {
            while (c.moveToNext()) {
                Row r = new Row();
                r.tag = c.getInt(0);
                r.ds = c.getLong(1);
                r.unix = c.isNull(2) ? Double.NaN : c.getDouble(2);
                r.body = c.getBlob(3);
                out.add(r);
            }
        } finally {
            c.close();
        }
        return out;
    }

    /** Newest dated events of the given types since {@code sinceUnix}, newest first. */
    public List<Row> latest(int[] tags, double sinceUnix, int limit) {
        return rows(getReadableDatabase().rawQuery("SELECT tag, ds, unix, body FROM events WHERE tag IN (" + tagList(tags)
                + ") AND unix >= ? ORDER BY unix DESC LIMIT " + limit, new String[] {String.valueOf(sinceUnix)}));
    }

    /** The time of the newest dated event of the given types before {@code beforeUnix}, NaN when there is none. */
    public double newestBefore(int[] tags, double beforeUnix) {
        Cursor c = getReadableDatabase().rawQuery("SELECT unix FROM events WHERE tag IN (" + tagList(tags)
                + ") AND unix < ? ORDER BY unix DESC LIMIT 1", new String[] {String.valueOf(beforeUnix)});
        try {
            return c.moveToFirst() && !c.isNull(0) ? c.getDouble(0) : Double.NaN;
        } finally {
            c.close();
        }
    }

    /** {tag, total, dated, first unix, last unix} per event type, most frequent first. */
    public List<double[]> tagStats() {
        List<double[]> out = new ArrayList<double[]>();
        Cursor c = getReadableDatabase().rawQuery("SELECT tag, COUNT(*), COUNT(unix), MIN(unix), MAX(unix) FROM events GROUP BY tag ORDER BY COUNT(*) DESC", null);
        try {
            while (c.moveToNext()) {
                out.add(new double[] {c.getInt(0), c.getLong(1), c.getLong(2), c.isNull(3) ? Double.NaN : c.getDouble(3), c.isNull(4) ? Double.NaN : c.getDouble(4)});
            }
        } finally {
            c.close();
        }
        return out;
    }

    /** One stored event row. */
    public static final class Row {
        public int tag;
        public long ds;
        public double unix;
        public byte[] body;
    }

    /** Dated events of the given types in [{@code fromUnix}, {@code toUnix}), oldest first. */
    public List<Row> events(int[] tags, double fromUnix, double toUnix) {
        return rows(getReadableDatabase().rawQuery("SELECT tag, ds, unix, body FROM events WHERE tag IN (" + tagList(tags)
                + ") AND unix >= ? AND unix < ? ORDER BY unix", new String[] {String.valueOf(fromUnix), String.valueOf(toUnix)}));
    }

    /** Most recent events for the raw event viewer, undated ones too (unix NaN). */
    public List<Row> recentEvents(int limit) {
        return rows(getReadableDatabase().rawQuery("SELECT tag, ds, unix, body FROM events ORDER BY id DESC LIMIT " + limit, null));
    }

    public double[] datedRange() {
        Cursor c = getReadableDatabase().rawQuery("SELECT MIN(unix), MAX(unix), COUNT(*) FROM events WHERE unix IS NOT NULL", null);
        try {
            if (c.moveToFirst() && !c.isNull(0)) return new double[] {c.getDouble(0), c.getDouble(1), c.getLong(2)};
            return null;
        } finally {
            c.close();
        }
    }

    /**
     * The state of the last dating when the stored dates are still the ones {@code nowUnix} gives and no event came
     * since (issue #194); null otherwise (also when no dating ran yet).
     */
    public Dating.State timeState(long nowUnix) {
        Dating.State st = Dating.State.decode(kv(TIME_STATE, null));
        if (st == null || st.changesAt(nowUnix) != null) return null;
        return count("SELECT COALESCE(MAX(id), 0) FROM events") == st.lastId ? st : null;
    }

    /** At least one event is stored (no count over the table). */
    public boolean hasEvents() {
        return count("SELECT EXISTS (SELECT 1 FROM events)") > 0;
    }

    public long eventCount() {
        return count("SELECT COUNT(*) FROM events");
    }

    /**
     * Every undated event arrived after the last dating (Find my ring stores its quick download undated, issue #192): the
     * next analysis dates them, so nothing waits for a missing time record. False when an event the last dating saw is
     * still undated, or no analysis ran yet.
     */
    public boolean undatedAllNew() {
        long seen = kvLong("event_count", -1);
        if (seen < 0) return false;
        long undated = undatedCount();
        return allNew(undated, eventCount(), seen);
    }

    /** The rule of {@link #undatedAllNew}: {@code seen} is the event count of the last dating, -1 when none ran. */
    public static boolean allNew(long undated, long events, long seen) {
        return seen >= 0 && undated > 0 && undated == events - seen;
    }

    /** What the Ring card in Settings shows: stored events, undated events and whether all of those are new. */
    public static final class Counts {
        public final long events, undated;
        public final boolean allNew;

        Counts(long events, long undated, boolean allNew) {
            this.events = events;
            this.undated = undated;
            this.allNew = allNew;
        }
    }

    /**
     * The Ring card's numbers with each count read once (issue #198: Settings read the events table up to four times on
     * the screen thread). The same numbers as {@link #eventCount}, {@link #undatedCount} and {@link #undatedAllNew}; slow
     * with years of history (the undated count reads every event), so callers run it in the background.
     */
    public Counts counts() {
        long events = eventCount(), undated = undatedCount();
        return new Counts(events, undated, allNew(undated, events, kvLong("event_count", -1)));
    }

    public long undatedCount() {
        return count("SELECT COUNT(*) FROM events WHERE unix IS NULL");
    }

    // ---------------------------------------------------------------------- nights, days

    /*
     * The reads after every sync that look at the nights ending at or after a boundary (issue #271). Each is bounded only by
     * stop, so the index nights_stop (createReadIndexes) is the one that fits; the unary + on start and day keeps SQLite from
     * the key on start and from nights_day, which it would otherwise walk from the first night ever stored. Without statistics
     * and on the SQLite versions tested the plan is then nights_stop, and no INDEXED BY is needed, which would
     * fail where the index is missing (a file opened read only). +start and +day are the same values: the rows are those of
     * the queries before. The app binds text (as Android does): where +start, which has no affinity, is compared with a bound,
     * CAST keeps the comparison numeric; a bound that is no number (NaN, Infinity) matches no stop >= ?, as before.
     */
    static final String NIGHT_ACROSS = "SELECT MIN(+start) FROM nights WHERE stop >= ? AND +start < CAST(? AS REAL)";
    static final String NIGHT_DAYS_FROM = "SELECT DISTINCT +day FROM nights WHERE stop >= ? ORDER BY 1";
    static final String NIGHT_SPANS = "SELECT start, stop FROM nights WHERE stop >= ? AND stop < ? ORDER BY +start";
    static final String FIRST_NIGHT_DAY = "SELECT MIN(+day) FROM nights WHERE stop >= ?";
    /** Bound as numbers ({@code Object[]} of doubles), so {@code +start} compares numerically without a CAST. */
    static final String NIGHTS_DELETE = "DELETE FROM nights WHERE stop >= ? AND +start < ?";

    /** Deletes the stored nights that end at or after {@code from} and start before {@code to}, then stores {@code rows}. */
    public void replaceNights(double from, double to, List<Object[]> rows) {
        replaceNights(from, to, rows, null);
    }

    /**
     * As {@link #replaceNights(double, double, List)}, and in the same transaction sets the main flag
     * (column and JSON) of stored nights that stay, by start ({@code keptMain} may be null; issue #132).
     */
    public void replaceNights(double from, double to, List<Object[]> rows, Map<Double, Boolean> keptMain) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (keptMain != null) {
                for (Map.Entry<Double, Boolean> e : keptMain.entrySet()) {
                    Cursor c = db.rawQuery("SELECT json FROM nights WHERE start = ?", new String[] {String.valueOf(e.getKey())});
                    String js;
                    try {
                        js = c.moveToFirst() ? c.getString(0) : null;
                    } finally {
                        c.close();
                    }
                    JSONObject o = js == null ? null : Json.parse(js);
                    if (o == null) continue;
                    Json.put(o, "main", e.getValue().booleanValue());
                    db.execSQL("UPDATE nights SET main = ?, json = ? WHERE start = ?", new Object[] {e.getValue() ? 1 : 0, o.toString(), e.getKey()});
                }
            }
            db.execSQL(NIGHTS_DELETE, new Object[] {from, to});
            for (Object[] r : rows) {
                ContentValues cv = new ContentValues();
                cv.put("start", (Double) r[0]);
                cv.put("stop", (Double) r[1]);
                cv.put("day", (String) r[2]);
                cv.put("main", (Integer) r[3]);
                cv.put("score", (Integer) r[4]);
                cv.put("json", (String) r[5]);
                db.insertWithOnConflict("nights", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /**
     * The earliest start of a stored night that begins before {@code unix} and ends at or after it
     * (so {@link #replaceNights} from {@code unix} would delete it), NaN when none does (issue #132).
     */
    public double nightAcross(double unix) {
        String u = String.valueOf(unix);
        Cursor c = getReadableDatabase().rawQuery(NIGHT_ACROSS, new String[] {u, u});
        try {
            return c.moveToFirst() && !c.isNull(0) ? c.getDouble(0) : Double.NaN;
        } finally {
            c.close();
        }
    }

    /** Stored nights of {@code day} that end before {@code unix}: {start, asleep minutes, main 1 or 0} (issue #132). */
    public List<double[]> nightsOfDayBefore(String day, double unix) {
        List<double[]> out = new ArrayList<double[]>();
        Cursor c = getReadableDatabase().rawQuery("SELECT start, main, json FROM nights WHERE day = ? AND stop < ? ORDER BY start",
                new String[] {day, String.valueOf(unix)});
        try {
            while (c.moveToNext()) {
                JSONObject o = Json.parse(c.getString(2));
                out.add(new double[] {c.getDouble(0), o == null ? 0 : o.optDouble("asleep_min", 0), c.getInt(1)});
            }
        } finally {
            c.close();
        }
        return out;
    }

    /** The days of stored nights ending at or after {@code unix}, in order (issue #132). */
    public List<String> nightDaysFrom(double unix) {
        List<String> out = new ArrayList<String>();
        Cursor c = getReadableDatabase().rawQuery(NIGHT_DAYS_FROM, new String[] {String.valueOf(unix)});
        try {
            while (c.moveToNext()) out.add(c.getString(0));
        } finally {
            c.close();
        }
        return out;
    }

    /** {start, stop} of stored nights ending in [from, to), by start (issue #132). */
    public List<double[]> nightSpans(double from, double to) {
        List<double[]> out = new ArrayList<double[]>();
        Cursor c = getReadableDatabase().rawQuery(NIGHT_SPANS, new String[] {String.valueOf(from), String.valueOf(to)});
        try {
            while (c.moveToNext()) out.add(new double[] {c.getDouble(0), c.getDouble(1)});
        } finally {
            c.close();
        }
        return out;
    }

    /** The earliest day of a stored night ending at or after {@code unix}, null when there is none. */
    public String firstNightDay(double unix) {
        Cursor c = getReadableDatabase().rawQuery(FIRST_NIGHT_DAY, new String[] {String.valueOf(unix)});
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    /** Nights as JSON strings ordered by start, for days in [fromDay, toDay]. */
    public List<String> nightsJson(String fromDay, String toDay, boolean mainOnly) {
        final List<String> out = new ArrayList<String>();
        eachNightJson(fromDay, toDay, mainOnly, new java.util.function.Consumer<String>() {
            @Override
            public void accept(String json) {
                out.add(json);
            }
        });
        return out;
    }

    /**
     * {@link #nightsJson} one night at a time, in the same order: {@code each} gets every JSON string as it is read, so
     * a reader of years of nights never holds them all at once (issue #196).
     */
    public void eachNightJson(String fromDay, String toDay, boolean mainOnly, java.util.function.Consumer<String> each) {
        Cursor c = getReadableDatabase().rawQuery("SELECT json FROM nights WHERE day >= ? AND day <= ?" + (mainOnly ? " AND main=1" : "")
                + " ORDER BY start", new String[] {fromDay, toDay});
        try {
            while (c.moveToNext()) each.accept(c.getString(0));
        } finally {
            c.close();
        }
    }

    /**
     * Every main night of the history ordered by start, one at a time: {@code each} gets its day and its JSON string as they
     * are read, so a day's newest main night comes last (the daily CSV's zones, {@code Exporter.DayZones}, issue #460).
     */
    public void eachMainNight(java.util.function.BiConsumer<String, String> each) {
        Cursor c = getReadableDatabase().rawQuery("SELECT day, json FROM nights WHERE main=1 ORDER BY start", null);
        try {
            while (c.moveToNext()) each.accept(c.getString(0), c.getString(1));
        } finally {
            c.close();
        }
    }

    /** Days before and after a date that the "Recent nights" strip shows (issue #98). */
    public static final int RECENT_DAYS = 30;

    /**
     * Main nights for the "Recent nights" strip of {@code date}, ordered by start: from {@link #RECENT_DAYS}
     * days before it to as many after it, never past the day after {@code today} (a night in a zone ahead can
     * end there). An old date loads no more nights than one in the middle of the history (issue #98).
     */
    public List<String> recentNights(java.time.LocalDate date, java.time.LocalDate today) {
        java.time.LocalDate to = date.plusDays(RECENT_DAYS), cap = today.plusDays(1);
        if (to.isAfter(cap)) to = cap.isBefore(date) ? date : cap;
        return nightsJson(date.minusDays(RECENT_DAYS).toString(), to.toString(), true);
    }

    /** True when any main night is stored (the Sleep tab offers Further analysis then, issue #98). */
    public boolean anyMainNight() {
        return count("SELECT EXISTS (SELECT 1 FROM nights WHERE main = 1)") > 0;
    }

    /** The nights of one day ordered by start, each as {start, main (Boolean), json} (issue #139). */
    public List<Object[]> nightsOfDay(String day) {
        List<Object[]> out = new ArrayList<Object[]>();
        Cursor c = getReadableDatabase().rawQuery("SELECT start, main, json FROM nights WHERE day = ? ORDER BY start", new String[] {day});
        try {
            while (c.moveToNext()) out.add(new Object[] {c.getDouble(0), c.getInt(1) == 1, c.getString(2)});
        } finally {
            c.close();
        }
        return out;
    }

    public void putDay(String day, String json) {
        ContentValues cv = new ContentValues();
        cv.put("day", day);
        cv.put("json", json);
        getWritableDatabase().insertWithOnConflict("days", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Removes the stored summary of {@code day}; true when there was one (issue #58). */
    public boolean deleteDay(String day) {
        return getWritableDatabase().delete("days", "day = ?", new String[] {day}) > 0;
    }

    /** The stored days after {@code day}, oldest first (issue #58). */
    public List<String> daysAfter(String day) {
        List<String> out = new ArrayList<String>();
        Cursor c = getReadableDatabase().rawQuery("SELECT day FROM days WHERE day > ? ORDER BY day", new String[] {day});
        try {
            while (c.moveToNext()) out.add(c.getString(0));
        } finally {
            c.close();
        }
        return out;
    }

    /**
     * True when an undated event follows the newest dated one in the ring's order (row id): its boot has no
     * usable time record yet (for example a sync cut off before its phone anchor), so it may belong to any
     * time after the newest dated event (issue #58). Older undated boots (ring restarts without a time
     * record) do not count, and neither do time records themselves (time_sync 66, rtc_beacon 133): they
     * hold no data for a day, and a phone anchor that fits no boot stays undated for good. Walks back from
     * the newest row only.
     */
    public boolean undatedAfterNewest() {
        Cursor c = getReadableDatabase().rawQuery("SELECT EXISTS (SELECT 1 FROM events WHERE unix IS NULL AND tag NOT IN (" + EventCodec.ANCHOR_TAGS_SQL + ") AND id >"
                + " (SELECT id FROM events WHERE unix IS NOT NULL ORDER BY id DESC LIMIT 1))", null);
        try {
            return c.moveToFirst() && c.getInt(0) == 1;
        } finally {
            c.close();
        }
    }

    public String dayJson(String day) {
        Cursor c = getReadableDatabase().rawQuery("SELECT json FROM days WHERE day=?", new String[] {day});
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    public List<String[]> daysJson(String fromDay, String toDay) {
        List<String[]> out = new ArrayList<String[]>();
        Cursor c = getReadableDatabase().rawQuery("SELECT day, json FROM days WHERE day >= ? AND day <= ? ORDER BY day", new String[] {fromDay, toDay});
        try {
            while (c.moveToNext()) out.add(new String[] {c.getString(0), c.getString(1)});
        } finally {
            c.close();
        }
        return out;
    }

    /** The first day with a summary, or null (issue #265: where the Badges page starts reading). */
    public String firstDay() {
        Cursor c = getReadableDatabase().rawQuery("SELECT MIN(day) FROM days", null);
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    /** The newest day with a day summary (the ring's analysis), or null: the Settings preview's night and the Data check. */
    public String latestDay() {
        Cursor c = getReadableDatabase().rawQuery("SELECT MAX(day) FROM days", null);
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    /**
     * The newest day the main screen follows (issue #329): {@link #latestDay}, or the day of the phone's newest step interval
     * when that is later, so a person without a ring follows today too. The phone's day is the phone's zone now. Only for the
     * main screen; whatever needs the ring's newest day reads {@link #latestDay}.
     */
    public String latestDayWithPhone() {
        String ring = latestDay();
        double stop = PhoneStore.newestStop(getReadableDatabase());
        // the watch's newest step, sleep or heart rate record too (owner's report of 14 November), so a person with only the
        // watch follows the day its sync brought; without any watch row nothing changes
        stop = Math.max(Double.isNaN(stop) ? -1 : stop, count("SELECT COALESCE(MAX(m), -1) FROM (SELECT MAX(start + dur) AS m FROM watch_steps"
                + " UNION ALL SELECT MAX(start + dur) FROM watch_sleep UNION ALL SELECT MAX(t) + 1 FROM watch_hr)"));
        if (!(stop > 0)) return ring;
        // an interval ends at its reading; one that ends exactly at midnight belongs to the day before
        String phone = java.time.Instant.ofEpochSecond((long) Math.ceil(stop) - 1).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString();
        return ring == null || phone.compareTo(ring) > 0 ? phone : ring;
    }

    // --------------------------------------------------------------------------- screen

    /** Store screen sessions {start, end}; a session with a known start replaces the stored one. */
    public int putScreen(List<double[]> sessions) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (double[] s : sessions) {
                ContentValues cv = new ContentValues();
                cv.put("start", s[0]);
                cv.put("stop", s[1]);
                db.insertWithOnConflict("screen", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return sessions.size();
    }

    /**
     * Rows longer than this (one day, in seconds) are read on their own (issue #223). Every other row that overlaps a time from
     * {@code from} on starts after {@code from - LONG_S}, so the read can look at the index on start from there, not from the
     * first row ever stored. The second part finds the long rows through their own small index ({@link #createReadIndexes}).
     */
    static final int LONG_S = 86400;
    /** The long rows; the same text in the indexes and the queries, so SQLite can use the partial indexes. */
    private static final String LONG = "stop - start > " + LONG_S;
    /**
     * Tests only: false reads screen and app rows with the single query from before issue #223 (every row from the first
     * one, ordered as now), to compare.
     */
    static volatile boolean boundedReads = true;

    /**
     * The rows of {@code cols} from {@code table} that overlap [from, to) ({@code stop > from AND start < to}), ordered by
     * {@code order}, read in two parts that never share a row (issue #223): rows up to a day long, which all start at or after
     * {@code from - LONG_S - 1} (one second more than needed, so no rounding of {@code stop - start} can leave one out), and rows
     * longer than a day. Together exactly the rows of the single query before, without walking the whole history.
     */
    private Cursor overlapping(String table, String cols, String order, double from, double to) {
        double low = from - LONG_S - 1;
        if (!boundedReads || Double.isNaN(low) || Double.isInfinite(low)) {
            return getReadableDatabase().rawQuery("SELECT " + cols + " FROM " + table + " WHERE stop > ? AND start < ? ORDER BY " + order,
                    new String[] {String.valueOf(from), String.valueOf(to)});
        }
        return getReadableDatabase().rawQuery(boundedSql(table, cols, order),
                new String[] {String.valueOf(low), String.valueOf(to), String.valueOf(from), String.valueOf(from), String.valueOf(to)});
    }

    /** The SQL of {@link #overlapping}'s two parts (the tests read its query plan). */
    static String boundedSql(String table, String cols, String order) {
        return "SELECT " + cols + " FROM " + table + " WHERE start >= ? AND start < ? AND stop > ? AND NOT (" + LONG + ")"
                + " UNION ALL SELECT " + cols + " FROM " + table + " WHERE " + LONG + " AND stop > ? AND start < ? ORDER BY " + order;
    }

    /** Screen sessions that overlap [from, to), oldest first. */
    public List<double[]> screen(double from, double to) {
        List<double[]> out = new ArrayList<double[]>();
        Cursor c = overlapping("screen", "start, stop", "start", from, to);
        try {
            while (c.moveToNext()) out.add(new double[] {c.getDouble(0), c.getDouble(1)});
        } finally {
            c.close();
        }
        return out;
    }

    /**
     * Store the ranges each app was in front. A range joins every stored range of the same app it
     * overlaps or touches into one row, so reading the same time twice stores the same rows as reading
     * it once (issue #71, as {@code ScreenTime.store}).
     */
    public void putApps(java.util.Map<String, List<double[]>> apps) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (java.util.Map.Entry<String, List<double[]>> e : apps.entrySet()) {
                for (double[] s : e.getValue()) {
                    if (!(s[1] > s[0])) continue;
                    double a = s[0], b = s[1];
                    // grow the range over every row it reaches (old rows may overlap each other too); the
                    // index on stop keeps this to the rows since the range starts, not the app's whole history
                    boolean grew = true;
                    while (grew) {
                        grew = false;
                        Cursor c = db.rawQuery("SELECT start, stop FROM apps INDEXED BY apps_stop WHERE stop >= ? AND pkg = ? AND start <= ?",
                                new String[] {String.valueOf(a), e.getKey(), String.valueOf(b)});
                        try {
                            while (c.moveToNext()) {
                                if (c.getDouble(0) < a) {
                                    a = c.getDouble(0);
                                    grew = true;
                                }
                                if (c.getDouble(1) > b) {
                                    b = c.getDouble(1);
                                    grew = true;
                                }
                            }
                        } finally {
                            c.close();
                        }
                    }
                    db.execSQL("DELETE FROM apps INDEXED BY apps_stop WHERE stop >= ? AND pkg = ? AND start <= ?", new Object[] {a, e.getKey(), b});
                    ContentValues cv = new ContentValues();
                    cv.put("pkg", e.getKey());
                    cv.put("start", a);
                    cv.put("stop", b);
                    db.insertWithOnConflict("apps", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /**
     * Ranges of apps in front that overlap [from, to), per package name, oldest first. Rows of one app
     * stored overlapping by older versions are merged here (issue #71), so no moment counts twice;
     * the stored rows stay as they are.
     */
    public java.util.Map<String, List<double[]>> apps(double from, double to) {
        return app.openring.core.analysis.ScreenTime.merge(appRows(from, to));
    }

    /** The stored rows as they are, for {@link #apps} and the tests. */
    java.util.Map<String, List<double[]>> appRows(double from, double to) {
        java.util.Map<String, List<double[]>> out = new java.util.LinkedHashMap<String, List<double[]>>();
        // by start, then by app for rows of two apps that start at the same moment (before #223 their order was left to SQLite)
        Cursor c = overlapping("apps", "pkg, start, stop", "start, pkg", from, to);
        try {
            while (c.moveToNext()) {
                List<double[]> l = out.get(c.getString(0));
                if (l == null) out.put(c.getString(0), l = new ArrayList<double[]>());
                l.add(new double[] {c.getDouble(1), c.getDouble(2)});
            }
        } finally {
            c.close();
        }
        return out;
    }

    /** Forget screen sessions and app ranges that end after {@code unix}, to read them again with new rules. */
    public void deleteScreenSince(double unix) {
        getWritableDatabase().execSQL("DELETE FROM screen WHERE stop > ?", new Object[] {unix});
        getWritableDatabase().execSQL("DELETE FROM apps WHERE stop > ?", new Object[] {unix});
    }

    /** Start of the oldest stored app range, or -1 (days before it have screen time but no app split); one step in the index on start. */
    public double appsStart() {
        Cursor c = getReadableDatabase().rawQuery("SELECT MIN(start) FROM apps", null);
        try {
            return c.moveToFirst() && !c.isNull(0) ? c.getDouble(0) : -1;
        } finally {
            c.close();
        }
    }

    /** Start of the newest stored app range, or -1: the next read of the app log starts there (issue #71). */
    public double appsNewest() {
        Cursor c = getReadableDatabase().rawQuery("SELECT MAX(start) FROM apps", null);
        try {
            return c.moveToFirst() && !c.isNull(0) ? c.getDouble(0) : -1;
        } finally {
            c.close();
        }
    }

    /**
     * Note that Android's usage log was read from {@code from} to {@code to} (issue #131); ranges that
     * overlap or touch become one row, so the table only grows by one row per real gap.
     */
    public void putScreenRead(double from, double to) {
        if (!(to > from)) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            List<double[]> all = screenReads();
            all.add(new double[] {from, to});
            db.execSQL("DELETE FROM screen_reads");
            for (double[] r : app.openring.core.analysis.ScreenTime.mergeRanges(all)) {
                db.execSQL("INSERT INTO screen_reads(start, stop) VALUES (?, ?)", new Object[] {r[0], r[1]});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** The ranges of Android's usage log that were read, oldest first (merged; empty before any read). */
    public List<double[]> screenReads() {
        List<double[]> out = new ArrayList<double[]>();
        Cursor c = getReadableDatabase().rawQuery("SELECT start, stop FROM screen_reads ORDER BY start", null);
        try {
            while (c.moveToNext()) out.add(new double[] {c.getDouble(0), c.getDouble(1)});
        } finally {
            c.close();
        }
        return out;
    }

    /** kv: the starts of the screen sessions a clock that was ahead dated after now ({@link #screenGoOnFrom}). */
    static final String SCREEN_AHEAD = "screen_ahead";
    /** kv: the starts of the app ranges a clock that was ahead dated after now ({@link #appsGoOnFrom}). */
    static final String APPS_AHEAD = "apps_ahead";

    /**
     * Start of the newest stored screen session the next read goes on from (unix seconds), or -1: the newest one, but
     * sessions that started after {@code now} (a clock that was ahead, issue #607) are noted in {@link #SCREEN_AHEAD} and
     * left aside for good, also once their date has come, so the read neither asks for the future nor skips the real use
     * from before that date (review of b838568). Only that key is written: the sessions stay stored as they are.
     */
    public double screenGoOnFrom(double now) {
        return goOnFrom("screen", SCREEN_AHEAD, now);
    }

    /**
     * Start of the newest stored app range the next read of the apps goes on from (unix seconds), or -1, the same way as
     * {@link #screenGoOnFrom}: ranges that started after {@code now} (a clock that was ahead, issue #607) are noted in
     * {@link #APPS_AHEAD} and left aside for good, so the apps between the last read and that date are read too (Android
     * keeps its log only about a week). Only that key is written: the ranges stay stored as they are.
     */
    public double appsGoOnFrom(double now) {
        return goOnFrom("apps", APPS_AHEAD, now);
    }

    /**
     * The newest start in {@code table} (screen or apps) up to {@code now} that is not noted in kv {@code key}; starts after
     * now are added to that note first. Without a note and without a start after now this is the newest start, as before.
     */
    private double goOnFrom(String table, String key, double now) {
        Cursor m = getReadableDatabase().rawQuery("SELECT MAX(start) FROM " + table, null);
        double last;
        try {
            last = m.moveToFirst() && !m.isNull(0) ? m.getDouble(0) : -1;
        } finally {
            m.close();
        }
        String have = kv(key, null);
        if (have == null && !(last > now)) return last;
        java.util.TreeSet<Double> aside = app.openring.core.ClockAhead.starts(have);
        if (last > now) {
            Cursor c = getReadableDatabase().rawQuery("SELECT start FROM " + table + " WHERE start > ?", new String[] {String.valueOf(now)});
            try {
                while (c.moveToNext()) aside.add(c.getDouble(0));
            } finally {
                c.close();
            }
            String v = app.openring.core.ClockAhead.starts(aside);
            if (!v.equals(have)) put(key, v);
        }
        Cursor c = getReadableDatabase().rawQuery("SELECT start FROM " + table + " WHERE start <= ? ORDER BY start DESC", new String[] {String.valueOf(now)});
        try {
            while (c.moveToNext()) {
                double s = c.getDouble(0);
                if (!aside.contains(s)) return s;
            }
            return -1;
        } finally {
            c.close();
        }
    }

    /** Start of the newest (first = false) or oldest (first = true) stored screen session, or -1. */
    public double screenStart(boolean first) {
        Cursor c = getReadableDatabase().rawQuery("SELECT " + (first ? "MIN" : "MAX") + "(start) FROM screen", null);
        try {
            return c.moveToFirst() && !c.isNull(0) ? c.getDouble(0) : -1;
        } finally {
            c.close();
        }
    }

    /**
     * New input for time already analysed (screen use, issue #13): the next analysis starts again two
     * days before {@code unix} instead of only redoing the last two days.
     */
    public void reanalyseFrom(double unix) {
        long until = kvLong("analyzed_until", 0);
        if (until > 0 && unix < until) put("analyzed_until", Math.max(1, (long) unix));
    }

    // ------------------------------------------------------------- left out times (issue #254)

    /** The left out times as stored, {start, stop, made}, oldest start first (the analysis merges them, {@code LeftOut}). */
    public List<double[]> excluded() {
        List<double[]> out = new ArrayList<double[]>();
        Cursor c = getReadableDatabase().rawQuery("SELECT start, stop, made FROM excluded ORDER BY start, made", null);
        try {
            while (c.moveToNext()) out.add(new double[] {c.getDouble(0), c.getDouble(1), c.getDouble(2)});
        } finally {
            c.close();
        }
        return out;
    }

    /** The merged left out times; nothing left out when there are none (no table yet counts as none). */
    public app.openring.core.analysis.LeftOut leftOut() {
        return app.openring.core.analysis.LeftOut.of(excluded());
    }

    /**
     * Leaves out [start, stop) (issue #254): the row and the lowered analysis mark ({@link #reanalyseFrom}, two days before
     * {@code start} are analysed again) in one commit, so a stop before the analysis still redoes those days. The raw
     * events are not touched. {@code made} (unix seconds, unique) names the row; a row with the same {@code made} stays.
     */
    public void addExcluded(double start, double stop, double made) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("INSERT OR IGNORE INTO excluded(start, stop, made) VALUES (?, ?, ?)", new Object[] {start, stop, made});
            reanalyseFrom(start);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Brings the left out time {@code made} back: the row goes and its days are marked to analyse, in one commit. False when there was none. */
    public boolean removeExcluded(double made) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Cursor c = db.rawQuery("SELECT start FROM excluded WHERE made = ?", new String[] {String.valueOf(made)});
            double start;
            try {
                if (!c.moveToFirst()) return false;
                start = c.getDouble(0);
            } finally {
                c.close();
            }
            db.execSQL("DELETE FROM excluded WHERE made = ?", new Object[] {made});
            reanalyseFrom(start);
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    /** Stored nights that overlap [from, to), for the preview in Settings. */
    public long nightsOverlapping(double from, double to) {
        return count("SELECT COUNT(*) FROM nights WHERE start < ? AND stop > ?", String.valueOf(to), String.valueOf(from));
    }

    /** Stored nights wholly inside [from, to) (left out, not cut), for the preview in Settings. */
    public long nightsInside(double from, double to) {
        return count("SELECT COUNT(*) FROM nights WHERE start >= ? AND stop <= ?", String.valueOf(from), String.valueOf(to));
    }

    /** Distinct hours in [from, to) with a heart rate or skin temperature event, for the preview in Settings. */
    public long hoursWithReadings(double from, double to) {
        return count("SELECT COUNT(DISTINCT CAST(unix / 3600 AS INTEGER)) FROM events WHERE tag IN ("
                + EventCodec.GREEN_IBI_QUALITY + "," + EventCodec.AOHR_EVENT + "," + EventCodec.HRV_EVENT + "," + EventCodec.TEMP_EVENT + ","
                + EventCodec.SLEEP_TEMP_EVENT + ") AND unix >= ? AND unix < ?", String.valueOf(from), String.valueOf(to));
    }

    // ---------------------------------------------------------------------------- zones

    /**
     * Note the phone's time zone {@code id} at {@code unix} (issue #22): the same zone as the newest
     * row extends it, another zone opens a new row (never before the newest row ends, so a phone
     * clock set back cannot make rows overlap). The very first row starts at 0, so everything before
     * belongs to it. Returns the end of the row before when a new row was opened, NaN otherwise.
     */
    public synchronized double noteZone(double unix, String id) {
        if (id == null || id.isEmpty()) return Double.NaN;
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.rawQuery("SELECT start, stop, id FROM zones ORDER BY start DESC LIMIT 1", null);
        double start = Double.NaN, stop = Double.NaN;
        String last = null;
        try {
            if (c.moveToFirst()) {
                start = c.getDouble(0);
                stop = c.getDouble(1);
                last = c.getString(2);
            }
        } finally {
            c.close();
        }
        if (last == null) {
            db.execSQL("INSERT OR REPLACE INTO zones(start, stop, id) VALUES (0, ?, ?)", new Object[] {unix, id});
            return Double.NaN;
        }
        if (last.equals(id)) {
            if (unix > stop) db.execSQL("UPDATE zones SET stop = ? WHERE start = ?", new Object[] {unix, start});
            return Double.NaN;
        }
        double from = Math.max(unix, stop);
        if (from <= start) from = start + 1;
        db.execSQL("INSERT OR REPLACE INTO zones(start, stop, id) VALUES (?, ?, ?)", new Object[] {from, from, id});
        return stop;
    }

    /**
     * {@link #zoneAt} from rows of {@link #zones} already read (ordered by start), for a reader that needs the zone of
     * many days without a query each (issue #265): the first row that has not stopped before {@code unix}, else the newest.
     */
    public static String zoneIn(List<Object[]> zones, double unix) {
        for (Object[] r : zones) if ((Double) r[1] >= unix) return (String) r[2];
        return zones.isEmpty() ? null : (String) zones.get(zones.size() - 1)[2];
    }

    /**
     * The zone id valid at {@code unix}: the row that holds it; between two rows the later one (the
     * first note after it, "the last time zone counts for the whole night"); after the newest row the
     * newest. Null when no zone was ever noted (demo mode, or before the first run of 1.26).
     */
    public String zoneAt(double unix) {
        Cursor c = getReadableDatabase().rawQuery("SELECT id FROM zones WHERE stop >= ? ORDER BY start LIMIT 1", new String[] {String.valueOf(unix)});
        try {
            if (c.moveToFirst()) return c.getString(0);
        } finally {
            c.close();
        }
        c = getReadableDatabase().rawQuery("SELECT id FROM zones ORDER BY start DESC LIMIT 1", null);
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    /**
     * When {@code unix} lies in a gap between two rows: the id of the row before the gap (the zone
     * you were in when last seen before it), else null.
     */
    public String zoneBeforeGap(double unix) {
        String u = String.valueOf(unix);
        if (count("SELECT COUNT(*) FROM zones WHERE start <= " + u + " AND stop >= " + u) > 0) return null;
        if (count("SELECT COUNT(*) FROM zones WHERE start > " + u) == 0) return null;
        Cursor c = getReadableDatabase().rawQuery("SELECT id FROM zones WHERE stop < ? ORDER BY start DESC LIMIT 1", new String[] {u});
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    /** All rows {start, stop} with their ids, oldest first (tests and the zone count). */
    public List<Object[]> zones() {
        List<Object[]> out = new ArrayList<Object[]>();
        Cursor c = getReadableDatabase().rawQuery("SELECT start, stop, id FROM zones ORDER BY start", null);
        try {
            while (c.moveToNext()) out.add(new Object[] {c.getDouble(0), c.getDouble(1), c.getString(2)});
        } finally {
            c.close();
        }
        return out;
    }

    public void addBattery(long unix, int pct) {
        ContentValues cv = new ContentValues();
        cv.put("unix", unix);
        cv.put("pct", pct);
        getWritableDatabase().insertWithOnConflict("battery", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /**
     * The ring's battery readings of the last {@code span} seconds before its newest one, oldest first (Today's battery row,
     * {@code core/DeviceBattery}); empty without any. Reads only.
     */
    public List<app.openring.core.DeviceBattery.Reading> batteryRows(long span) {
        List<app.openring.core.DeviceBattery.Reading> out = new ArrayList<app.openring.core.DeviceBattery.Reading>();
        Cursor c = getReadableDatabase().rawQuery("SELECT unix, pct FROM battery WHERE unix >= (SELECT MAX(unix) FROM battery) - ? ORDER BY unix",
                new String[] {String.valueOf(span)});
        try {
            while (c.moveToNext()) out.add(new app.openring.core.DeviceBattery.Reading(c.getLong(0), c.getInt(1), -1));
        } finally {
            c.close();
        }
        return out;
    }

    /** What a database file holds, read without the app's helper (no upgrade, nothing written). */
    public static final class Info {
        /** The file exists and could be read. */
        public boolean exists, ok;
        /** Why it cannot be restored: {@link #DAMAGED} or {@link #NEWER}, null when fine. */
        public String problem;
        /** What the schema check found missing (issue #156), for the log; null when the schema is complete. */
        public String schema;
        public int version;
        public long events;
        /** Stored nights, -1 when they cannot be read. */
        public long nights;
        /** Newest dated event (unix seconds), NaN when nothing is dated. */
        public double newest = Double.NaN;
    }

    public static final String DAMAGED = "damaged", NEWER = "newer";

    /**
     * The schema every Open Ring history has (issue #156): each table, the version that added it and
     * the columns the app reads and writes. {@code events.seg} came with version 2. The first public
     * release already was version 2 with the six base tables, and no version ever dropped one.
     */
    private static final Object[][] SCHEMA = {
        {"events", 1, new String[] {"id", "epoch", "tag", "ds", "body", "captured", "unix"}},
        {"anchors", 1, new String[] {"epoch", "ds", "unix", "source"}},
        {"nights", 1, new String[] {"start", "stop", "day", "main", "score", "json"}},
        {"days", 1, new String[] {"day", "json"}},
        {"battery", 1, new String[] {"unix", "pct"}},
        {"kv", 1, new String[] {"k", "v"}},
        {"screen", 3, new String[] {"start", "stop"}},
        {"apps", 4, new String[] {"pkg", "start", "stop"}},
        {"zones", 5, new String[] {"start", "stop", "id"}},
        {"screen_reads", 6, new String[] {"start", "stop"}},
        {"excluded", 7, new String[] {"start", "stop", "made", "note"}},
        {"period_days", 8, new String[] {"day", "flow", "src", "prev", "made"}},
        {"period_ends", 8, new String[] {"day", "made", "gone"}},
        {"period_temps", 8, new String[] {"day", "time", "c", "excluded", "src", "gone"}},
        {"period_imports", 8, new String[] {"id", "made", "days", "temps", "gone"}},
        {"watch_raw", 9, new String[] {"session", "seq", "device", "type", "body", "captured"}},
        {"watch_devices", 9, new String[] {"address", "name", "firmware", "added", "removed"}},
        {"watch_steps", 9, new String[] {"device", "start", "dur", "steps", "metres", "kcal"}},
        {"watch_hr", 9, new String[] {"device", "t", "bpm"}},
        {"watch_sleep", 9, new String[] {"device", "start", "dur", "stage"}},
        {"watch_workouts", 9, new String[] {"device", "start", "dur", "kind", "steps", "metres", "kcal"}},
        {"watch_battery", 9, new String[] {"device", "t", "pct", "state", "mv"}},
        {"watch_moves", 10, new String[] {"device", "start", "met", "up", "down"}},
        {"phone_readings", 11, new String[] {"device", "boot", "elapsed", "counter", "wall"}},
        {"phone_steps", 11, new String[] {"device", "boot", "elapsed", "start", "stop", "steps"}},
        {"life_days", 12, new String[] {"day", "tag", "time", "span", "made", "gone"}},  // and minutes from 15, LATER_COLUMNS
        {"life_tags", 12, new String[] {"key", "name", "shown", "ord", "made", "gone"}},
        {"sound_nights", 13, new String[] {"start", "stop", "floor", "clips", "ended"}},
        {"sound_clips", 13, new String[] {"start", "stop", "kind", "peak", "file", "kept", "gone"}},
        {"sound_gaps", 13, new String[] {"start", "stop", "why"}},
        {"sleep_manual", 14, new String[] {"made", "start", "stop", "wakes", "gone"}},
    };

    /**
     * Columns added to a table after the version that made it: the table, the column and the version that added it
     * ({@code events.seg} with 2, {@code life_days.minutes} with 15, issue #435). Known for every version, needed from that one.
     */
    private static final Object[][] LATER_COLUMNS = {
        {"events", "seg", 2},
        {"life_days", "minutes", 15},
    };

    /**
     * What is wrong with the schema of {@code d} for a history at {@code version}, or null when it
     * matches. Every table up to that version must be a table (not a view) with its columns; a table
     * of a later version that is already there must have them too, since the upgrade's
     * {@code CREATE TABLE IF NOT EXISTS} keeps it as it is. A column the app does not know that is
     * NOT NULL without a default would make every insert fail, so it is refused as well.
     * Uses only {@code sqlite_master} and {@code PRAGMA table_info}, which SQLite 3.18 has.
     */
    static String schemaProblem(SQLiteDatabase d, int version) {
        for (Object[] t : SCHEMA) {
            String name = (String) t[0];
            int since = (Integer) t[1];
            java.util.List<String> need = new java.util.ArrayList<String>(java.util.Arrays.asList((String[]) t[2]));
            // events.seg, life_days.minutes: needed from the version that added them, known (and added by the upgrade) before
            java.util.List<String> known = new java.util.ArrayList<String>(need);
            for (Object[] later : LATER_COLUMNS) {
                if (!name.equals(later[0])) continue;
                known.add((String) later[1]);
                if (version >= (Integer) later[2]) need.add((String) later[1]);
            }
            String type = first(d, "SELECT type FROM sqlite_master WHERE name = '" + name + "'");
            if (type == null) {
                if (version >= since) return "no table " + name;
                continue;
            }
            if (!"table".equals(type)) return name + " is a " + type;
            java.util.Set<String> have = new java.util.HashSet<String>();
            Cursor c = d.rawQuery("PRAGMA table_info(" + name + ")", null);
            try {
                while (c.moveToNext()) {
                    String col = c.getString(1);
                    have.add(col);
                    // a column the app never fills: NOT NULL (3), no default (4), not part of the key (5)
                    if (!known.contains(col) && c.getInt(3) != 0 && c.isNull(4) && c.getInt(5) == 0) return name + "." + col + " is NOT NULL without a default";
                }
            } finally {
                c.close();
            }
            for (String col : need) if (!have.contains(col)) return "no column " + name + "." + col;
        }
        return null;
    }

    /**
     * Does nothing, so Android's default handler cannot delete a file: the live history (real and demo, issue #255)
     * and the files we only look at. No log line: the error itself reaches the caller.
     */
    private static final android.database.DatabaseErrorHandler KEEP_FILE = new android.database.DatabaseErrorHandler() {
        @Override
        public void onCorruption(SQLiteDatabase db) {}
    };

    /**
     * Look at a database file on its own, read only and without localized collators, so the file
     * stays byte for byte as it was (a read write open on Android can switch the journal mode or
     * write android_metadata). With {@code check} (a backup's copy) it must pass
     * {@code PRAGMA quick_check}, have a version this app can open and hold every Open Ring table
     * and column of that version ({@link #schemaProblem}, issue #156). Without it (the phone's own
     * history) only the event and night counts and the newest date are read.
     */
    static Info inspect(java.io.File f, boolean check) {
        Info i = new Info();
        if (!f.isFile()) return i;
        i.exists = true;
        SQLiteDatabase d = null;
        try {
            d = SQLiteDatabase.openDatabase(f.getPath(), null, SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS, KEEP_FILE);
            i.version = d.getVersion();
            if (check) {
                if (!"ok".equals(first(d, "PRAGMA quick_check"))) {
                    i.problem = DAMAGED;
                    return i;
                }
                if (i.version > VERSION) {
                    i.problem = NEWER;
                    return i;
                }
                if (i.version < 1) {
                    i.problem = DAMAGED;
                    return i;
                }
                i.schema = schemaProblem(d, i.version);
                if (i.schema != null) {
                    i.problem = DAMAGED;
                    return i;
                }
            }
            Cursor c = d.rawQuery("SELECT COUNT(*), MAX(unix) FROM events", null);
            try {
                if (c.moveToFirst()) {
                    i.events = c.getLong(0);
                    if (!c.isNull(1)) i.newest = c.getDouble(1);
                }
            } finally {
                c.close();
            }
            try {
                String n = first(d, "SELECT COUNT(*) FROM nights");
                i.nights = n == null ? 0 : Long.parseLong(n);
            } catch (RuntimeException e) {
                i.nights = -1; // only the phone's own file can get here without a nights table
            }
            i.ok = true;
        } catch (RuntimeException e) {
            i.ok = false;
            i.problem = DAMAGED;
        } finally {
            if (d != null) {
                try {
                    d.close();
                } catch (RuntimeException ignored) {
                    // nothing left to do with a file we only looked at
                }
            }
        }
        return i;
    }

    private static String first(SQLiteDatabase d, String sql) {
        Cursor c = d.rawQuery(sql, null);
        try {
            return c.moveToFirst() && !c.isNull(0) ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    private static final String[] SIDE = {"", "-wal", "-shm", "-journal"};

    /**
     * Swap the real database for a restored copy (a backup) that {@link #inspect} accepted and
     * found {@code expectedEvents} events in. The old file is kept as {@code openring.db.old} until
     * the new one opens through the helper (which also upgrades an older copy), holds exactly
     * that many events (Android's default error handler can replace a broken file with an empty
     * one that "opens") and has every table and column of this version. Otherwise the old file comes back and an IOException tells the caller
     * nothing changed. If the app is stopped in the middle, {@link #recoverSwap} puts the old file
     * back before the next open.
     *
     * Nobody else writes meanwhile: {@link Backup#finish} calls this only through
     * {@code core/RingGate.whenFree} (issue #219), with the ring lock held, no sync under way (a
     * download keeps its own Db object, which would reopen this file by name) and the analysis
     * lock held, so no ring task or analysis stores into either file during the swap.
     *
     * Before the rename the real file is checkpointed ({@code wal_checkpoint(TRUNCATE)}), so all
     * of the old history sits in {@code openring.db} itself and its side files hold nothing that
     * {@link #recoverSwap} could lose.
     *
     * The one thing carried over (issue #252): the period log typed on this phone cannot be downloaded again, so its rows
     * (days with their removal marks, ends, imported temperatures and imports) are read before the swap and written into
     * the restored file, the phone's row winning on the same day, before {@code .old} goes. The life factors (issue #292,
     * {@link LifeLog}) go the same way: every day and tag row of the phone, removal marks included, wins over the backup's.
     * So do the sleep sound marks (issue #380, {@link Sounds#merge}); a mark whose clip file is not on this phone keeps its mark
     * without sound ({@code gone} 1), since backups never hold the clips. And the nights entered by hand (issue #427,
     * {@link HandNights#merge}): the phone's row wins on the same key, removal marks included.
     * Ring data is never merged. A
     * damaged phone file (Android's {@code SQLiteDatabaseCorruptException}, at the open or in a period table) is what a
     * restore is for (#255, #266): it is replaced without its period log, which cannot be read reliably, and the result
     * says so. Any other error on the way to the phone's log refuses the restore before anything moves
     * ({@link PeriodLogUnreadable}); any failure later puts the old file back with its log, like every other failure here.
     *
     * A phone reading written meanwhile ({@link #beginWrite}, without the class lock) is waited for first, before anything
     * is read or moved, and no new one starts until the swap is over; the reading is then in the phone's file and carried
     * into the restored one like every other reading.
     *
     * @return true when the phone's file was damaged, so its period log was left behind (review of #275)
     */
    public static synchronized boolean replaceWith(Context c, java.io.File src, long expectedEvents) throws java.io.IOException {
        swapping++;
        try {
            while (writers > 0) {
                try {
                    Db.class.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new java.io.InterruptedIOException("stopped while waiting for a phone reading to be written, nothing changed");
                }
            }
            return replaceLocked(c, src, expectedEvents);
        } finally {
            swapping--;
        }
    }

    private static boolean replaceLocked(Context c, java.io.File src, long expectedEvents) throws java.io.IOException {
        java.io.File dst = c.getDatabasePath(REAL);
        dst.getParentFile().mkdirs();
        String old = dst.getPath() + ".old";
        // an unfinished earlier swap: its kept history comes back first, it is never deleted
        recoverSwap(c);
        // a restore as the first thing after an update: the history from before it is copied first (issue #242)
        BeforeUpdate.ensure(c);
        if (new java.io.File(old).exists()) throw new java.io.IOException("an earlier restore could not be undone");
        // demo mode's second helper on the real file (the phone's readings, issue #329) must not hold it during the swap
        closeAside();
        // side files of a .old that is gone (a cleanup cut off half way) belong to nothing
        for (int i = 1; i < SIDE.length; i++) new java.io.File(old + SIDE[i]).delete();
        if (instance != null && !REAL.equals(instance.fileName)) {
            instance.close();
            instance = null;
        }
        if (instance == null && dst.exists()) instance = new Db(c.getApplicationContext(), REAL);
        // the period log typed on this phone (issue #252), read before anything moves; it goes into the restored file
        TableRows phoneLog = null;
        WatchStore.Rows phoneWatch = null;
        List<Object[]> phoneSteps = null;
        TableRows phoneLife = null;
        TableRows phoneSounds = null;
        List<Object[]> phoneHand = null;
        PhoneOnly.Rows phoneOnly = null;
        boolean logDamaged = false;
        if (instance != null) {
            try {
                Cursor cp = instance.getWritableDatabase().rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null);
                try {
                    cp.moveToFirst();
                } finally {
                    cp.close();
                }
                phoneLog = Periods.read(instance.getReadableDatabase());
                // the watch's messages (issue #251): the watch may have dropped them after the sync, so they are kept too
                phoneWatch = WatchStore.read(instance.getReadableDatabase());
                // the phone's step readings (issue #329): no ring or backup can bring them back
                phoneSteps = PhoneStore.read(instance.getReadableDatabase());
                // the life factors typed on this phone (issue #292): like the period log, nothing can bring them back
                phoneLife = LifeLog.read(instance.getReadableDatabase());
                // the sleep sound marks of this phone (issue #380): their clips are only on this phone
                phoneSounds = Sounds.read(instance.getReadableDatabase());
                // the nights entered by hand on this phone (issue #427): nothing else can bring them back
                phoneHand = HandNights.read(instance.getReadableDatabase());
                // screen time, apps, time zones and left out times of this phone (issue #606): Android keeps its usage log
                // about a week, and a left out time is the person's own choice, so nothing can bring them back
                phoneOnly = PhoneOnly.read(instance.getReadableDatabase());
                mergeStep(MERGE_READ);
            } catch (RuntimeException e) {
                // a damaged file (at the open or in a period table) has no log that can be read: it is replaced without it,
                // the way out of a damaged file (#255); any other error refuses, nothing moved yet
                if (!damaged(e)) throw closed(new PeriodLogUnreadable(e));
                phoneLog = null;
                phoneWatch = null;
                phoneSteps = null;
                phoneLife = null;
                phoneSounds = null;
                phoneHand = null;
                phoneOnly = null;
                logDamaged = true;
            } catch (java.io.IOException e) {
                // nothing moved yet: the phone keeps everything as it is; the person is told it was the phone's log, not the backup
                throw closed(new PeriodLogUnreadable(e));
            }
            closeInstance();
        }
        try {
            for (String s : SIDE) move(dst.getPath() + s, old + s);
        } catch (java.io.IOException e) {
            recoverSwap(c);
            throw e;
        }
        // the restored file is another history (an Undo of a change to the old one refuses); taken back if the swap fails
        replaced++;
        try {
            // on storage before anything else happens (issue #359): .old is deleted only after this copy is surely written
            FileCopy.copy(src, dst);
            instance = new Db(c.getApplicationContext(), REAL);
            long n = instance.eventCount();
            if (n != expectedEvents) throw new java.io.IOException("the restored history holds " + n + " events, expected " + expectedEvents);
            // opened and upgraded: it must now have every table and column of this version (issue #156)
            String missing = schemaProblem(instance.getReadableDatabase(), VERSION);
            if (missing != null) throw new java.io.IOException("the restored history is incomplete: " + missing);
            // the phone's period rows win over the backup's on the same day, in one transaction (issue #252)
            if (phoneLog != null) Periods.merge(instance.getWritableDatabase(), phoneLog);
            // the phone's watch messages and devices too, then every watch row worked out again from all of them (issue #251)
            if (phoneWatch != null) WatchStore.merge(instance.getWritableDatabase(), phoneWatch);
            // the phone's step readings the backup lacks (insert, never replace), then its intervals worked out again (issue #329)
            if (phoneSteps != null) PhoneStore.merge(instance.getWritableDatabase(), phoneSteps);
            // the phone's life factors win over the backup's on the same day and tag, removal marks included (issue #292)
            if (phoneLife != null) LifeLog.merge(instance.getWritableDatabase(), phoneLife);
            // the phone's sleep sound marks win; a mark whose clip is not on this phone keeps its mark without sound (issue #380).
            // Also without phone rows: the backup's marks never point at a sound this phone does not have
            Sounds.merge(instance.getWritableDatabase(), phoneSounds, Sounds.folder(c, false));
            // the phone's nights by hand win over the backup's on the same key, removal marks included; an older backup without
            // the table got it empty from the upgrade, so it keeps the phone's (issue #427)
            if (phoneHand != null) HandNights.merge(instance.getWritableDatabase(), phoneHand);
            // the phone's screen time, apps, time zones and left out times win over the backup's on the same key (issue #606),
            // with the notes on its screen and app rows from a clock that was ahead (#607); a left out time the backup lacks:
            // its nights are analysed again without it, so nobody else's night counts
            if (phoneOnly != null) {
                PhoneOnly.Merged m = PhoneOnly.merge(instance.getWritableDatabase(), phoneOnly);
                if (!Double.isNaN(m.leftOut)) instance.reanalyseFrom(m.leftOut);
                // phone use the backup lacked, in time it already analysed with phone use as awake (as ScreenUse does after a
                // read; review of e2c1b7c): those nights are analysed again with it
                if (!Double.isNaN(m.screen) && instance.kvLong("screen_awake", 1) == 1) instance.reanalyseFrom(m.screen);
                // a carried zone row in another zone than the backup's newest (review of e0e69d4): the time from its start on is
                // dated in another zone now, so it is analysed again, as Analyzer.noteZone does when it opens a row
                if (!Double.isNaN(m.zone)) instance.reanalyseFrom(m.zone);
            }
            mergeStep(MERGE_PHONE);
            // a failed shrink noted in the backup's file (issue #299) is not true here: the restored file is compact
            instance.getWritableDatabase().delete("kv", "k = ?", new String[] {DataCheck.SHRINK_ERROR});
            // the phone's rows merged above go from the write ahead log into the file itself, which SQLite syncs (issue #359)
            Cursor ck = instance.getWritableDatabase().rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null);
            try {
                ck.moveToFirst();
            } finally {
                ck.close();
            }
            mergeStep(MERGE_DONE);
        } catch (java.io.IOException | RuntimeException e) {
            if (instance != null) {
                try {
                    instance.close();
                } catch (RuntimeException ignored) {
                    // the new file is deleted next anyway
                }
                instance = null;
            }
            replaced--;
            recoverSwap(c);
            throw new java.io.IOException("the restored history did not open", e);
        }
        // the new file's name and the rename to .old on storage before .old goes (issue #359; best effort, the file itself is synced)
        FileCopy.syncFolder(dst.getParentFile());
        // side files first, the main .old last: while it exists, recoverSwap treats the swap as unfinished
        for (int i = 1; i < SIDE.length; i++) new java.io.File(old + SIDE[i]).delete();
        new java.io.File(old).delete();
        // the delete on storage too: a power loss soon after must not bring .old back, or recoverSwap would undo the
        // restore and lose what was written since (review of #526; best effort)
        FileCopy.syncFolder(dst.getParentFile());
        return logDamaged;
    }

    /** Android's sign of a damaged file ({@code SQLiteDatabaseCorruptException}, also as the cause of another error). */
    static boolean damaged(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof android.database.sqlite.SQLiteDatabaseCorruptException) return true;
        return false;
    }

    /** Closes the open history (a failure to close does not hide the reason we stop). */
    private static void closeInstance() {
        if (instance == null) return;
        try {
            instance.close();
        } catch (RuntimeException ignored) {
            // the file is not used any more either way
        }
        instance = null;
    }

    /** {@code e} once the open history is closed, to be thrown. */
    private static java.io.IOException closed(java.io.IOException e) {
        closeInstance();
        return e;
    }

    /**
     * The period log on this phone could not be read before a restore (issue #252): nothing moved. Its own kind, so the
     * restore says it was the phone's log and does not blame the backup (review of #275).
     */
    public static final class PeriodLogUnreadable extends java.io.IOException {
        PeriodLogUnreadable(Throwable cause) {
            super("the period log on this phone could not be read", cause);
        }
    }

    /** The steps of the period merge in {@link #replaceWith} (issue #252), where a test can stop it. */
    static final String MERGE_READ = "read", MERGE_WRITE = "write", MERGE_LIFE = "life", MERGE_SOUNDS = "sounds", MERGE_HAND = "hand", MERGE_SCREEN = "screen", MERGE_PHONE = "phone", MERGE_DONE = "done";
    /** Tests only: the merge throws at this step, as a failure there would. */
    static volatile String failMergeAt;

    static void mergeStep(String step) throws java.io.IOException {
        if (step.equals(failMergeAt)) throw new java.io.IOException("test stop at " + step);
    }

    /** Rename when the file exists; nothing to do when it does not. */
    private static void move(String from, String to) throws java.io.IOException {
        java.io.File f = new java.io.File(from);
        if (f.exists() && !f.renameTo(new java.io.File(to))) throw new java.io.IOException("could not rename " + f.getName());
    }

    /** Every table of {@link #SCHEMA}: what Delete all local data empties (issue #272). */
    static final String[] ALL_TABLES = tables(null);

    /**
     * The tables that do not belong to one ring and stay when a different ring is paired: the period log
     * ({@link Periods#TABLES}, issue #252), the watch's data ({@link WatchStore#TABLES}, issue #251) and the phone's own
     * steps ({@link PhoneStore#TABLES}, issue #329), the life factors ({@link LifeLog#TABLES}, issue #292) and the sleep sounds
     * ({@link Sounds#TABLES}, issue #380) and the nights entered by hand ({@link HandNights#TABLES}, issue #427). Each needs its merge in {@link #replaceWith} too (a pipeline test restores a backup
     * and checks every table here keeps the phone's rows).
     */
    static final String[] KEPT_TABLES = join(join(join(join(join(Periods.TABLES, WatchStore.TABLES), PhoneStore.TABLES), LifeLog.TABLES), Sounds.TABLES), HandNights.TABLES);
    /**
     * Every table a restore carries from the phone into the restored history (issue #606): the kept tables and the phone's
     * own records ({@link PhoneOnly#TABLES}). Every other table of {@link #SCHEMA} comes from the backup (ring events and what
     * is worked out from them, settings), see {@link #RESTORE_REPLACED}; a pipeline test fails for a new table on neither
     * list. After {@link #KEPT_TABLES}, which it needs.
     */
    static final String[] RESTORE_CARRIED = join(KEPT_TABLES, PhoneOnly.TABLES);
    /** The tables a restore takes from the backup as they are: the ring's history, results and settings (issue #606). */
    static final String[] RESTORE_REPLACED = {"events", "anchors", "nights", "days", "battery", "kv"};

    /**
     * The tables of one ring's history and what was worked out from it, emptied when a different ring is paired
     * ({@link #resetRingData}): every table of {@link #SCHEMA} except {@link #KEPT_TABLES}. A new table is wiped by default;
     * keeping one takes an entry in that keep list (issue #272).
     */
    static final String[] RING_TABLES = tables(KEPT_TABLES);

    private static String[] join(String[] a, String[] b) {
        String[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /** The tables of {@link #SCHEMA} in its order, without those in {@code keep} (null: none). */
    private static String[] tables(String[] keep) {
        List<String> kept = keep == null ? new ArrayList<String>() : Arrays.asList(keep);
        List<String> out = new ArrayList<String>();
        for (Object[] t : SCHEMA) if (!kept.contains(t[0])) out.add((String) t[0]);
        return out.toArray(new String[0]);
    }

    /**
     * Wipe everything (keeps nothing, the period log too), in one transaction: a failure part way leaves everything as it
     * was. Then the file shrinks ({@link #shrink}).
     */
    public void resetAll() {
        resetAll(DELETE_ALL);
    }

    /** As {@link #resetAll}, with the step a failed shrink's note names ({@link #DEMO_BUILD} for the demo, issue #299). */
    void resetAll(String step) {
        delete(ALL_TABLES, step);
    }

    /**
     * A different ring was paired: its history starts fresh, but the period log the person typed (issue #252) and the
     * watch's data (issue #251) stay. One
     * transaction, like {@link #resetAll}, and the file shrinks too: the old ring's history is gone, what is left is small.
     */
    public void resetRingData() {
        delete(RING_TABLES, NEW_RING);
    }

    /** The steps a {@link DataCheck#SHRINK_ERROR} note names (issue #299), as the Data check line says them. */
    static final String DELETE_ALL = "Delete all", NEW_RING = "pairing another ring", DEMO_BUILD = "building the demo";

    /**
     * Empties {@code tables} in one transaction, then shrinks the file. When shrinking fails, one note
     * ({@link DataCheck#SHRINK_ERROR}: {@code step}, the local time and the error's class and place, never its message)
     * is written after the delete committed, as its own write (issue #299). The delete emptied the kv table (both lists
     * hold it), so a note of an earlier failure is gone after any delete, and a shrink that works leaves none.
     */
    private void delete(String[] tables, String step) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (String t : tables) db.execSQL("DELETE FROM " + t);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        RuntimeException e = shrink();
        if (e == null) return;
        try {
            put(DataCheck.SHRINK_ERROR, DataCheck.shrinkNote(step,
                    java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)), e));
        } catch (RuntimeException noted) {
            // a full disk is likely here: the delete is done, the note is only for the Data check, nothing for the person
        }
    }

    /** Tests only: {@link #shrink} fails, as an error there would (issue #272). */
    static volatile boolean failShrink;

    /**
     * After a delete, outside its transaction: give the freed space back to the phone (issue #272). SQLite keeps freed
     * pages inside the file, so without this the file stays as large as the deleted history was. In WAL mode the order
     * matters: {@code VACUUM} writes the new small file into the WAL, and only the checkpoint after it shrinks the main
     * file and empties the WAL (a checkpoint before VACUUM leaves the file at full size). When another connection is in
     * the middle of a read, the checkpoint reports busy without an error and the file shrinks at the next checkpoint.
     * An error here never reaches the person: the delete is already committed and complete, the file only stays larger
     * for now. Returns the error (null when it ran without one), so the caller notes it for the Data check (issue #299).
     */
    RuntimeException shrink() {
        try {
            if (failShrink) throw new IllegalStateException("test stop at shrink");
            SQLiteDatabase db = getWritableDatabase();
            db.execSQL("VACUUM");
            Cursor c = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null);
            try {
                c.moveToFirst();
            } finally {
                c.close();
            }
            return null;
        } catch (RuntimeException e) {
            // the delete is done; a larger file is no failure for the person, the caller notes it for the Data check
            return e;
        }
    }

    /**
     * Deletes every stored night and day summary, for Re analyse all. Only called inside the analysis's own
     * {@link #inTransaction}, so the old results stay until the new ones are stored with them (issue #230).
     */
    public void clearResults() {
        clearResults(null);
    }

    /**
     * As {@link #clearResults()}, keeping the nights and days filed up to {@code keepUntil} (an ISO date) when it is not null:
     * only the analysis of the demo file passes one, for its made up year before the five weeks, which has no raw events to be worked out from
     * again (issue #374, {@code Demo.YEAR_UNTIL}).
     */
    public void clearResults(String keepUntil) {
        SQLiteDatabase db = getWritableDatabase();
        if (keepUntil == null) {
            db.execSQL("DELETE FROM nights");
            db.execSQL("DELETE FROM days");
            return;
        }
        db.execSQL("DELETE FROM nights WHERE day > ?", new Object[] {keepUntil});
        db.execSQL("DELETE FROM days WHERE day > ?", new Object[] {keepUntil});
    }

    /**
     * Runs {@code r} as one transaction (issue #230): everything it writes is stored together when it returns, and
     * nothing of it when it throws anything (also an Error) or the app is ended meanwhile. Reads of this thread see
     * its own writes; other connections (the screens) see the state before until it is committed. Writes from other
     * threads wait until it ends, so {@code r} must not wait for them (nor call a method synchronized on this Db).
     */
    public void inTransaction(Runnable r) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            r.run();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ------------------------------------------------- a long analysis and the ring tasks (issue #230)

    private final Object ringGate = new Object();
    /** Ring tasks storing what they read right now (sync download, Live, factory reset). */
    private int ringWriters;
    /** A long analysis has the results open in its transaction; ring tasks do not start storing meanwhile. */
    private boolean longRun;

    /**
     * A ring task that will store what it reads (a sync download, Live, factory reset) starts: true, and it calls
     * {@link #releaseForRing} when it is done. False while a long analysis replaces the results: every write would
     * wait minutes for it, with the ring held, so the task waits before it takes the ring or does not start.
     */
    public boolean holdForRing() {
        synchronized (ringGate) {
            if (longRun) return false;
            ringWriters++;
            return true;
        }
    }

    /** The ring task of {@link #holdForRing} stores nothing more. */
    public void releaseForRing() {
        synchronized (ringGate) {
            if (ringWriters > 0) ringWriters--;
            ringGate.notifyAll();
        }
    }

    /** A long analysis replaces the results now (a sync waits for it, Live does not start). */
    public boolean longRun() {
        synchronized (ringGate) {
            return longRun;
        }
    }

    /** Waits at most {@code ms} for a long analysis to end; true when none runs (any more). */
    public boolean awaitLongRun(long ms) throws InterruptedException {
        long until = System.currentTimeMillis() + ms;
        synchronized (ringGate) {
            while (longRun) {
                long left = until - System.currentTimeMillis();
                if (left <= 0) return false;
                ringGate.wait(left);
            }
            return true;
        }
    }

    /**
     * A long analysis starts: from now on no ring task starts storing, and this waits for those storing right now to
     * end, so none of them can hang on the analysis's transaction with the ring held. Returns how many it waited for.
     * Called before the transaction opens, never inside it; {@link #endLongRun} follows in a finally. An interrupt does
     * not end the wait (ring tasks end on their own, issue #260); it is kept for the caller once the wait is over.
     */
    int beginLongRun() {
        synchronized (ringGate) {
            longRun = true;
            int waited = ringWriters;
            boolean interrupted = false;
            while (ringWriters > 0) {
                try {
                    ringGate.wait(1000);
                } catch (InterruptedException e) {
                    // keep waiting: opening the transaction now would make the ring task's next write wait for the
                    // whole run with the ring held, the case this gate is for (issue #260)
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
            return waited;
        }
    }

    /** The long analysis has ended (stored or rolled back): ring tasks may store again. */
    void endLongRun() {
        synchronized (ringGate) {
            longRun = false;
            ringGate.notifyAll();
        }
    }
}
