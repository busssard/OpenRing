import android.content.Context;
import android.database.sqlite.SQLiteStatement;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import app.openring.core.EventCodec;
import app.openring.core.RingEvent;
import app.openring.data.Db;
import app.openring.data.Demo;

/**
 * Code health (refactor/db-event-anchors): how {@code Db} stores the ring's events and which rows it reads as time
 * records. Pins today's behaviour: a batch inserts its new rows once and a second copy inserts none, the time record
 * tags are 66 and 133 (the SQL text is the same as before, from one constant), every other tag with a body is no time
 * record, and storing a batch leaves no compiled statement open. Synthetic demo events only, no health data. Run by
 * tests/run_pipeline.sh after UnreadablePipelineTest.
 */
public class EventsPipelineTest {
    static int passed, failed;

    static void check(String name, boolean ok, Object info) {
        if (ok) passed++;
        else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + (info == null ? "" : "  (" + info + ")"));
    }

    static final ZoneId ZONE = ZoneId.of("Europe/Zurich");
    static final LocalDate DAY0 = LocalDate.of(2026, 10, 7);

    public static void main(String[] args) throws Exception {
        System.out.println("Storing the ring's events and their time records");
        anchorTags();
        batches();
        source();
        System.out.println("events: " + passed + " passed, " + failed + " failed");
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

    /** The one list of time record tags is the SQL text the queries had typed in, and matches the Java decoder. */
    static void anchorTags() {
        check("anchor tags: the SQL list is \"66, 133\" as typed before", "66, 133".equals(EventCodec.ANCHOR_TAGS_SQL), EventCodec.ANCHOR_TAGS_SQL);
        check("anchor tags: time_sync is 66, rtc beacon 133", EventCodec.TIME_SYNC == 66 && EventCodec.RTC_BEACON == 133, null);
        byte[] body = new byte[16];
        body[0] = 0x10;
        body[3] = 0x60; // a unix time far above 0
        int others = 0;
        for (int tag = 0; tag < 256; tag++) {
            long u = EventCodec.anchorUnix(tag, body);
            boolean anchor = tag == 66 || tag == 133;
            if (anchor ? u <= 0 : u != -1) others++;
        }
        check("anchor tags: only 66 and 133 decode a time, every other tag gives -1", others == 0, others + " wrong");
    }

    /** Insert counts, duplicates, the time record count from the shared list, and no statement left open. */
    static void batches() throws Exception {
        Context c = freshDb("openring-events");
        Db db = Db.get(c);
        long t0 = DAY0.atStartOfDay(ZONE).toEpochSecond();
        long end = t0 + 8 * 86400L + 12 * 3600;
        List<RingEvent> ev = Demo.history(t0, 7, end, ZONE, new Random(20261221));
        Set<String> unique = new HashSet<String>();
        long anchorsIn = 0;
        for (RingEvent e : ev) {
            if (unique.add(e.tag + "/" + e.ds + "/" + new String(e.body, StandardCharsets.ISO_8859_1))
                    && (e.tag == EventCodec.TIME_SYNC || e.tag == EventCodec.RTC_BEACON)) anchorsIn++;
        }
        int open0 = SQLiteStatement.OPEN.get();
        int first = 0;
        for (int i = 0; i < ev.size(); i += 4000) first += db.insertBatch(ev.subList(i, Math.min(ev.size(), i + 4000)), 1, end);
        int open1 = SQLiteStatement.OPEN.get();
        check("batches: every distinct event inserted once", first == unique.size() && db.count("SELECT COUNT(*) FROM events") == unique.size(),
                first + " of " + unique.size());
        check("batches: storing a batch leaves no statement open", open1 == open0, (open1 - open0) + " left open");
        int again = 0;
        for (int i = 0; i < ev.size(); i += 4000) again += db.insertBatch(ev.subList(i, Math.min(ev.size(), i + 4000)), 1, end);
        check("batches: the same events again insert nothing", again == 0 && db.count("SELECT COUNT(*) FROM events") == unique.size(), again);
        check("batches: duplicates leave no statement open either", SQLiteStatement.OPEN.get() == open0, SQLiteStatement.OPEN.get() - open0);
        int none = db.insertBatch(new ArrayList<RingEvent>(), 1, end);
        check("batches: an empty batch inserts nothing and leaves nothing open", none == 0 && SQLiteStatement.OPEN.get() == open0, none);

        // a time_sync and an rtc beacon in the middle, at the times the phone anchor below implies
        long midDs = ev.get(ev.size() / 2).ds + 1, beaconDs = midDs + 1;
        List<RingEvent> marks = new ArrayList<RingEvent>();
        marks.add(new RingEvent(EventCodec.TIME_SYNC, midDs, le(t0 + (midDs - Demo.DS0) / 10, 4)));
        marks.add(new RingEvent(EventCodec.RTC_BEACON, beaconDs, le(t0 + (beaconDs - Demo.DS0) / 10, 10)));
        check("time records: two inserted", db.insertBatch(marks, 1, end) == 2, null);
        long lastDs = ev.get(ev.size() - 1).ds;
        db.insertPhoneAnchor(1, lastDs, t0 + (lastDs - Demo.DS0) / 10);
        check("phone anchor: one more time record, no statement open",
                db.count("SELECT COUNT(*) FROM events") == unique.size() + 3 && SQLiteStatement.OPEN.get() == open0, null);
        long anchors = db.count("SELECT COUNT(*) FROM events WHERE tag IN (" + EventCodec.ANCHOR_TAGS_SQL + ")");
        long typed = db.count("SELECT COUNT(*) FROM events WHERE tag IN (66, 133)");
        check("time records: the shared list counts the same rows as the typed one", anchors == typed && anchors == anchorsIn + 3,
                anchors + " / " + typed + " / " + (anchorsIn + 3));

        Db.TimeReport full = db.rebuildTime(end);
        check("time records: the history is dated through them", full.datedAfter > 0 && !db.undatedAfterNewest(), full.datedAfter);
        db.close();
    }

    /** A unix time little endian in the first 4 bytes of a body of n bytes. */
    static byte[] le(long unix, int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < 4; i++) b[i] = (byte) (unix >>> (8 * i));
        return b;
    }

    /** The queries of Db, the Data check and the sync take the tags from the constants, so they cannot drift from the decoder. */
    static void source() throws Exception {
        String base = "app/src/main/java/app/openring/data/";
        String dbSrc = new String(Files.readAllBytes(Paths.get(base + "Db.java")), StandardCharsets.UTF_8);
        String check = new String(Files.readAllBytes(Paths.get(base + "DataCheck.java")), StandardCharsets.UTF_8);
        check("source: Db types no time record tag numbers", !dbSrc.contains("66, 133") && !dbSrc.contains("tag = 66"), null);
        check("source: the Data check types none either", !check.contains("66, 133"), null);
        String ring = new String(Files.readAllBytes(Paths.get("app/src/main/java/app/openring/ble/RingManager.java")), StandardCharsets.UTF_8);
        check("source: the sync types no time record tag number", !ring.contains("66, 133") && !ring.contains("tag = 66"), null);
    }
}
