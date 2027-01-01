import app.openring.core.Hex;
import app.openring.core.MainDevice;
import app.openring.core.PhoneSteps;
import app.openring.core.RingGate;
import app.openring.core.withings.*;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;

/**
 * JVM tests for the Withings watch sync (issue #251, phase 1b): the frame, the requests, the decoder, the session
 * against a made up watch, the sign in, the day sums and when a sync is due. Every message here is made up; none comes from a real
 * watch. Run with tests/run_tests.sh, after CoreTest.
 */
public class WatchTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    static void check(String name, boolean ok, Object detail) {
        if (!ok) System.out.println("  got " + detail);
        check(name, ok);
    }

    public static void main(String[] args) throws Exception {
        frame();
        assembler();
        requests();
        records();
        scanWatch469();
        session();
        signIn();
        signInSession();
        setupMessages();
        setupSession();
        days();
        dayIndex();
        due();
        demo();
        gate();
        mainDevice();
        mainDeviceEdges();
        mainDeviceSources();
        mainDevicePhone329();
        deviceScores379();
        lostPiece();
        stopAndDecodeOutsideTheRingLock();
        deviceHistory();
        sleepNear();
        review389();
        routes251();
        codeHealthWatchDays();
        phonePhase2_329();
        scanWatchSetup469();
        System.out.println("watch: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------- a ScanWatch can pair and finish the setup (owner, 6 December)

    static void scanWatchSetup469() throws Exception {
        // the Steel HR's display screens only for a Steel HR, or a watch whose name is not known (as before)
        check("scanwatch setup: a Steel HR gets the screens", app.openring.core.withings.WatchUuid.sendSteelScreens("Steel HR"));
        check("scanwatch setup: no name gets the screens (as before)", app.openring.core.withings.WatchUuid.sendSteelScreens(null)
                && app.openring.core.withings.WatchUuid.sendSteelScreens(" "));
        check("scanwatch setup: a ScanWatch 2 keeps its own", !app.openring.core.withings.WatchUuid.sendSteelScreens("ScanWatch 2"));
        check("scanwatch setup: every ScanWatch name keeps its own", !app.openring.core.withings.WatchUuid.sendSteelScreens("Scanwatch Light")
                && !app.openring.core.withings.WatchUuid.sendSteelScreens("SCANWATCH")
                && !app.openring.core.withings.WatchUuid.sendSteelScreens("HWA10 AB12")
                && !app.openring.core.withings.WatchUuid.sendSteelScreens("ScanWatch Nova"));
        check("scanwatch setup: another Withings name keeps the old behaviour", app.openring.core.withings.WatchUuid.sendSteelScreens("Withings Activite"));
        // the notification switch: three tries, two seconds apart; the Steel HR never waits (it takes the first)
        check("scanwatch setup: tries again after the first and second refusal", app.openring.core.withings.WatchUuid.retryNotifications(1)
                && app.openring.core.withings.WatchUuid.retryNotifications(2));
        check("scanwatch setup: stops after the third", !app.openring.core.withings.WatchUuid.retryNotifications(3));
        check("scanwatch setup: waits two seconds", app.openring.core.withings.WatchUuid.NOTIFY_WAIT_MS == 2000);
        // the whole setup against the made up watch without the screens: the same order, only the screens left out
        Session.Plan plan = plan();
        plan.steps = WatchSetup.setup(plan, profile(), null, 77, false);
        FakeWatch w = new FakeWatch();
        Session.Result r = Session.run(w, plan, new Gate(), new Store(), new Lines());
        List<Integer> order = Arrays.asList(Proto.HELLO, Proto.CONNECT, Proto.SET_LOCALE, Proto.SET_TIME, Proto.SET_USER, Proto.SET_GOAL, Proto.SET_UNIT, Proto.SET_UNIT,
                Proto.BATTERY, Proto.SETUP_FINISHED, Proto.ACTIVITY, Proto.MOVEMENT, Proto.HEART_RATE, Proto.SYNC_DONE);
        check("scanwatch setup: without the screens, every other step in the same order, setup finished", r.ended == null && w.types().equals(order), w.types());
        Session.Plan steel = plan();
        steel.steps = WatchSetup.setup(steel, profile(), null, 77);
        FakeWatch sw = new FakeWatch();
        Session.run(sw, steel, new Gate(), new Store(), new Lines());
        check("scanwatch setup: the Steel HR still gets its screens", sw.types().contains(Proto.SET_SCREENS));
        // the sync source: the retry only on a refusal, the screens rule read from the saved name
        String sync = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ble/WatchSync.java")), "UTF-8");
        check("scanwatch setup: the sync retries the switch only when it was refused", sync.contains("if (ok || !app.openring.core.withings.WatchUuid.retryNotifications(attempt) || !connected) break;"));
        check("scanwatch setup: the sync reads the screens rule from the saved watch name", sync.contains("WatchUuid.sendSteelScreens(prefs.watchName())")
                && sync.contains("WatchSetup.setup(plan, who, alarm, movementSince, steelScreens)"));
        // issue #521: the log names kinds and counts, never the watch's name (it can hold part of a serial, and log lines are
        // pasted into public issues); pinned from the source, every ring.log call of the sync whole, also over several lines
        List<String> calls = logCalls(sync, "ring.log(");
        boolean named = false;
        for (String call : calls) named |= call.contains("watchName()") || call.contains("getName()");
        check("521: no log line of the watch sync holds the watch's name", calls.size() >= 10 && !named, calls.size() + " calls");
        check("521: the setup says without the name that it leaves the screens alone",
                sync.contains("ring.log(\"watch: setup leaves the display screens as they are (not a Steel HR)\");"));
    }

    /** Each call of {@code head} in {@code src}, from its name to its closing bracket (brackets inside texts not counted). */
    static List<String> logCalls(String src, String head) {
        List<String> out = new ArrayList<String>();
        for (int i = src.indexOf(head); i >= 0; i = src.indexOf(head, i + 1)) {
            int depth = 0, k = i + head.length() - 1;
            boolean text = false;
            for (; k < src.length(); k++) {
                char ch = src.charAt(k);
                if (text) {
                    if (ch == '\\') k++;
                    else if (ch == '"') text = false;
                } else if (ch == '"') {
                    text = true;
                } else if (ch == '(') {
                    depth++;
                } else if (ch == ')' && --depth == 0) {
                    break;
                }
            }
            out.add(src.substring(i, Math.min(src.length(), k + 1)));
        }
        return out;
    }

    // ------------------------------------------------------------------- the ScanWatch family, phase 1 (issue #469)

    static void scanWatch469() {
        // the service and channel by their part
        check("469: the Steel HR's part", "0037".equals(WatchUuid.STEEL_HR) && "0037".equals(WatchUuid.servicePart("00000020-5749-5448-0037-000000000000"))
                && "0037".equals(WatchUuid.channelPart("00000024-5749-5448-0037-000000000000")));
        check("469: another part, upper case read as lower", "005f".equals(WatchUuid.servicePart("00000020-5749-5448-005F-000000000000"))
                && "00ab".equals(WatchUuid.channelPart("00000024-5749-5448-00AB-000000000000")));
        check("469: a channel is no service and a service no channel", WatchUuid.servicePart("00000024-5749-5448-0037-000000000000") == null
                && WatchUuid.channelPart("00000020-5749-5448-0037-000000000000") == null);
        check("469: other Withings characteristics and other UUIDs have no part", WatchUuid.channelPart("00000021-5749-5448-0037-000000000000") == null
                && WatchUuid.servicePart("0000180a-0000-1000-8000-00805f9b34fb") == null && WatchUuid.servicePart(null) == null
                && WatchUuid.servicePart("00000020-5749-5448-0037-000000000001") == null && WatchUuid.servicePart("00000020-5749-5448-00g7-000000000000") == null
                && WatchUuid.servicePart("00000020-5749-5448-0037-0000000000000") == null);
        check("469: service and channel of a part", WatchUuid.service("0037").toString().equals("00000020-5749-5448-0037-000000000000")
                && WatchUuid.channel("005f").toString().equals("00000024-5749-5448-005f-000000000000"));
        check("469: the sync's constants are the Steel HR's part", WatchUuid.service(WatchUuid.STEEL_HR).toString().equals(app.openring.core.WatchCheck.WITHINGS_SERVICE));

        // the hello's model text
        byte[] old = WatchDemo.helloReply("Steel HR test", 1971);
        Proto.Hello h = Proto.hello(old);
        check("469: a hello with an empty model text, name and firmware as before", "Steel HR test".equals(h.name) && "".equals(h.model) && h.firmware == 1971);
        check("469: the old builder is the new one with an empty model, byte for byte", Arrays.equals(old, WatchDemo.helloReply("Steel HR test", "", 1971)));
        h = Proto.hello(WatchDemo.helloReply("ScanWatch test", "HWA09 test", 2345));
        check("469: a hello with a model text", "ScanWatch test".equals(h.name) && "HWA09 test".equals(h.model) && h.firmware == 2345, h.model);
        byte[] cut = Frame.message(Proto.HELLO, Frame.part(Proto.HELLO_REPLY, new byte[] {0, 0, 0, 1, 2, 'S', 'H', 0, 0}));
        h = Proto.hello(cut);
        check("469: a hello cut before the model: no model, no firmware", "SH".equals(h.name) && h.model == null && h.firmware == -1);
        check("469: Settings' Model line", Proto.modelLine(null).equals(Proto.MODEL_UNKNOWN) && Proto.modelLine(Proto.hello(old)).equals(Proto.MODEL_NONE)
                && Proto.modelLine(Proto.hello(cut)).equals(Proto.MODEL_NONE) && "HWA09 test".equals(Proto.modelLine(Proto.hello(WatchDemo.helloReply("x", " HWA09 test ", 1)))));
        check("469: the Model texts are plain", plain(Proto.MODEL_UNKNOWN) && plain(Proto.MODEL_NONE));
        Records.Decoded d = new Records.Decoded();
        Records.decode(WatchDemo.helloReply("ScanWatch test", "HWA09 test", 2345), 1, d);
        check("469: the decoder still takes the name and firmware from it", "ScanWatch test".equals(d.name) && d.firmware == 2345);
        List<WatchDemo.Msg> demo = WatchDemo.history(LocalDate.of(2026, 3, 10), 3, ZonedDateTime.of(2026, 3, 10, 12, 0, 0, 0, ZoneId.of("UTC")).toEpochSecond(),
                ZoneId.of("UTC"), new Random(1));
        check("469: the made up watch names its made up model", WatchDemo.MODEL.equals(Proto.hello(demo.get(0).body).model));

        // record parts the decoder does not read: types and counts only
        for (int t : Records.READ_PARTS) check("469: the decoder reads part " + Frame.hexType(t), Records.reads(t));
        readPartsMatchTheDecoder();
        check("469: walking level and the version part are not read", !Records.reads(Proto.REC_WALK) && !Records.reads(Proto.REC_VERSION));
        Map<Integer, Long> skipped = new TreeMap<Integer, Long>();
        List<byte[][]> recs = new ArrayList<byte[][]>();
        recs.add(new byte[][] {WatchDemo.time(1000), WatchDemo.duration(900), WatchDemo.steps(100, 7200), WatchDemo.calories(4, 12), WatchDemo.heart(60)});
        recs.add(new byte[][] {WatchDemo.time(2000), WatchDemo.duration(900), WatchDemo.sleep(1)});
        recs.add(new byte[][] {WatchDemo.time(3000), WatchDemo.workout(2), Frame.part(Proto.REC_RUN, new byte[0]), Frame.part(Proto.REC_SWIM, new byte[0]),
            Frame.part(Proto.REC_CALORIES_2, new byte[] {0, 1, 0, 2})});
        for (byte[] m : WatchDemo.answer(Proto.ACTIVITY, recs, 2)) Records.skippedParts(m, skipped);
        check("469: an answer of known parts skips none", skipped.isEmpty(), skipped);
        recs.add(new byte[][] {WatchDemo.time(4000), Frame.part(0x0962, new byte[] {9, 9}), Frame.part(Proto.REC_WALK, new byte[] {1})});
        recs.add(new byte[][] {WatchDemo.time(5000), Frame.part(0x0962, new byte[] {8})});
        for (byte[] m : WatchDemo.answer(Proto.MOVEMENT, recs, 2)) Records.skippedParts(m, skipped);
        check("469: unknown parts counted by type", skipped.size() == 2 && skipped.get(0x0962) == 2L && skipped.get(Proto.REC_WALK) == 1L, skipped);
        Map<Integer, Long> none = new TreeMap<Integer, Long>();
        Records.skippedParts(WatchDemo.batteryReply(80, 2, 3900), none);
        Records.skippedParts(WatchDemo.helloReply("x", "y", 1), none);
        byte[] damaged = Arrays.copyOf(WatchDemo.answer(Proto.HEART_RATE, recs, 9).get(0), 9);
        Records.skippedParts(damaged, none);
        check("469: other messages and damaged bytes count nothing", none.isEmpty(), none);
        Map<Integer, Long> hr = new TreeMap<Integer, Long>();
        for (byte[] m : WatchDemo.answer(Proto.HEART_RATE, recs, 9)) Records.skippedParts(m, hr);
        check("469: heart rate answers are counted too", hr.equals(skipped), hr);

        // the Device check names the channel a sync would use, by the sync's rule
        app.openring.core.WatchCheck.Report steel = app.openring.core.WatchCheck.demoReport();
        check("469: the demo Steel HR report: part 0037", "0037".equals(app.openring.core.WatchCheck.syncPart(steel)));
        check("469: its report says so", app.openring.core.WatchCheck.text(steel, false).contains("\nWithings sync channel: found in service part 0037\n"));
        app.openring.core.WatchCheck.Report sw = new app.openring.core.WatchCheck.Report();
        sw.connected = true;
        sw.add("00000020-5749-5448-0062-000000000000").add("00000021-5749-5448-0062-000000000000", 0x10);
        sw.add("00000020-5749-5448-005f-000000000000").add("00000024-5749-5448-005f-000000000000", 0x1c);
        sw.add(app.openring.core.WatchCheck.WITHINGS_SERVICE).add("00000021-5749-5448-0037-000000000000", 0x10);
        check("469: another part when 0037 and the first part lack the channel", "005f".equals(app.openring.core.WatchCheck.syncPart(sw)));
        sw.add("00000020-5749-5448-0037-000000000000").add("00000024-5749-5448-0037-000000000000", 0x1c);
        check("469: 0037 with its channel wins wherever it is listed", "0037".equals(app.openring.core.WatchCheck.syncPart(sw)));
        app.openring.core.WatchCheck.Report mixed = new app.openring.core.WatchCheck.Report();
        mixed.connected = true;
        mixed.add("00000020-5749-5448-005f-000000000000").add("00000024-5749-5448-0062-000000000000", 0x1c);
        check("469: a channel of another part is not taken", app.openring.core.WatchCheck.syncPart(mixed) == null);
        check("469: the report says a sync would not start", app.openring.core.WatchCheck.text(mixed, false).contains("\nWithings sync channel: not found, a sync would not start\n"));
        app.openring.core.WatchCheck.Report ring = app.openring.core.WatchCheck.demoRingReport();
        check("469: a ring's report has no channel line", !app.openring.core.WatchCheck.text(ring, false).contains("sync channel"));
        app.openring.core.WatchCheck.Report gone = new app.openring.core.WatchCheck.Report();
        check("469: no line without a connection", !app.openring.core.WatchCheck.text(gone, false).contains("sync channel"));
    }

    // ------------------------------------------------------------------------------------ frame

    static void frame() {
        byte[] m = Frame.message(0x0504, Frame.part(0x0504, new byte[] {80, 2, 0, 0, 0x0b, (byte) 0xb8}));
        check("frame: start byte, type and length are big endian", Hex.encode(m).equals("01050400" + "0a" + "05040006" + "500200000bb8"), Hex.encode(m));
        check("frame: the type reads back", Frame.type(m) == 0x0504);
        check("frame: an answer is not the watch's own message", !Frame.fromWatch(m));
        List<Frame.Part> ps = Frame.parts(m);
        check("frame: one part with its value", ps.size() == 1 && ps.get(0).type == 0x0504 && ps.get(0).value.length == 6 && ps.get(0).value[0] == 80);
        byte[] own = Hex.decode("0141410000");
        check("frame: a top bit marks the watch's own message, the type without it", Frame.fromWatch(own) && Frame.type(own) == 0x0141, Frame.type(own));
        byte[] own2 = Hex.decode("0181150000");
        check("frame: the other top bit too", Frame.fromWatch(own2) && Frame.type(own2) == 0x0115);
        check("frame: too short has no type", Frame.type(new byte[] {1, 2}) == -1 && Frame.parts(new byte[] {1}).isEmpty() && !Frame.fromWatch(null));
        // a part that claims more than is there: the parts before it are kept, nothing throws
        byte[] cut = Frame.message(0x0978, Frame.part(0x0601, Frame.be32(1000)), Frame.part(0x0602, new byte[] {0, 60}));
        cut[HEADER_LEN_AT() + 4 + 4 + 3] = 9; // the second part says 9 bytes
        List<Frame.Part> cp = Frame.parts(cut);
        check("frame: a damaged part ends the list, the parts before it stay", cp.size() == 1 && cp.get(0).type == 0x0601, cp.size());
        check("frame: has and first", Frame.has(m, 0x0504) && !Frame.has(m, 0x0100) && Frame.first(m, 0x0100) == null);
        check("frame: an empty message", Frame.parts(Frame.message(0x0111)).isEmpty() && Frame.message(0x0111).length == 5);
        check("frame: the log's type text", Frame.hexType(0x0504).equals("0x0504") && Frame.hexType(0x41).equals("0x0041"));
        check("frame: numbers", Frame.u32(Frame.be32(4000000000L), 0) == 4000000000L && Frame.s32(Frame.be32(-3600), 0) == -3600);
        List<byte[]> pcs = Frame.pieces(new byte[45], 20);
        check("frame: pieces of at most the size, in order", pcs.size() == 3 && pcs.get(0).length == 20 && pcs.get(2).length == 5);
        boolean threw = false;
        try {
            Frame.pieces(new byte[3], 0);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("frame: a piece size of 0 is refused", threw);
        threw = false;
        try {
            Frame.message(1, new byte[70000]);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("frame: a message longer than its length field is refused", threw);
    }

    static int HEADER_LEN_AT() {
        return Frame.HEADER;
    }

    static void assembler() {
        Random r = new Random(251);
        byte[] a = WatchDemo.helloReply("Steel HR test", 1234);
        byte[] b = Frame.message(Proto.ACTIVITY, WatchDemo.time(1000), WatchDemo.duration(60), WatchDemo.steps(42, 30), WatchDemo.end());
        boolean all = true;
        for (int round = 0; round < 200; round++) {
            byte[] joined = new byte[a.length + b.length];
            System.arraycopy(a, 0, joined, 0, a.length);
            System.arraycopy(b, 0, joined, a.length, b.length);
            // pieces never span two messages (the watch sends each message on its own), any split inside
            List<byte[]> got = new ArrayList<byte[]>();
            Frame.Assembler as = new Frame.Assembler();
            for (byte[] msg : new byte[][] {a, b}) {
                int i = 0;
                while (i < msg.length) {
                    int n = 1 + r.nextInt(Math.min(20, msg.length - i));
                    byte[] p = Arrays.copyOfRange(msg, i, i + n);
                    byte[] done = as.feed(p);
                    if (done != null) got.add(done);
                    i += n;
                }
            }
            all &= got.size() == 2 && Arrays.equals(got.get(0), a) && Arrays.equals(got.get(1), b) && !as.pending();
        }
        check("assembler: two messages in any split come out whole and in order", all);
        Frame.Assembler as = new Frame.Assembler();
        check("assembler: a piece without a start byte while nothing is open is dropped", as.feed(new byte[] {5, 6}) == null && as.dropped == 1);
        check("assembler: an empty piece does nothing", as.feed(new byte[0]) == null && as.feed(null) == null && as.dropped == 1);
        byte[] first = Arrays.copyOfRange(a, 0, 3);
        check("assembler: a message waits for its length", as.feed(first) == null && as.pending());
        byte[] rest = Arrays.copyOfRange(a, 3, a.length);
        byte[] over = Arrays.copyOf(rest, rest.length + 2);
        check("assembler: a message longer than its length is dropped, not shifted into the next", as.feed(over) == null && as.dropped == 2 && !as.pending());
        check("assembler: the next message comes out whole after that", Arrays.equals(as.feed(b), b));
        // review of dadbb71: what is dropped is handed on, never whole, so the session knows a piece was lost
        check("whole: a made message is whole, a cut or longer one and stray bytes are not", Frame.whole(a) && Frame.whole(Frame.message(0x0111))
                && !Frame.whole(Arrays.copyOf(a, a.length - 1)) && !Frame.whole(Arrays.copyOf(a, a.length + 1)) && !Frame.whole(new byte[] {5, 6})
                && !Frame.whole(null) && !Frame.whole(new byte[] {1, 1}));
        Frame.Assembler tk = new Frame.Assembler();
        byte[] stray = {5, 6};
        List<byte[]> t1 = tk.take(stray);
        check("take: a stray piece is handed on as it came, not whole", t1.size() == 1 && Arrays.equals(t1.get(0), stray) && !Frame.whole(t1.get(0)) && tk.dropped == 1);
        check("take: half a message hands on nothing", tk.take(Arrays.copyOfRange(a, 0, 3)).isEmpty() && tk.pending());
        List<byte[]> t2 = tk.take(over);
        byte[] both = new byte[a.length + 2];
        System.arraycopy(a, 0, both, 0, a.length);
        check("take: a message that runs past its end is handed on with the extra bytes, not whole", t2.size() == 1 && Arrays.equals(t2.get(0), both)
                && !Frame.whole(t2.get(0)) && tk.dropped == 2 && !tk.pending());
        List<byte[]> t3 = tk.take(b);
        check("take: a whole message comes out alone", t3.size() == 1 && Arrays.equals(t3.get(0), b) && tk.take(new byte[0]).isEmpty() && tk.take(null).isEmpty());
        check("records: bytes that are no whole message give no rows and no start", Records.newestComplete(Arrays.asList(Arrays.copyOf(b, b.length + 2), b)) == -1
                && Records.newestComplete(Collections.singletonList(b)) == 1000, Records.newestComplete(Collections.singletonList(b)));
        Records.Decoded dd = new Records.Decoded();
        Records.decode(Arrays.copyOf(b, b.length + 2), 1, dd);
        Records.decode(Arrays.copyOfRange(b, 1, b.length), 1, dd);
        check("records: damaged bytes decode to nothing", dd.steps.isEmpty() && dd.heart.isEmpty() && dd.unknown == 0);
    }

    // --------------------------------------------------------------------------------- requests

    static void requests() {
        byte[] h = Proto.hello(28);
        // the same bytes as the public recording of a pairing (Gadgetbridge issue 854), which had Android 9 (28)
        check("hello: the bytes of the public recording", Hex.encode(h).equals("0101010010012a00060101003d7e9609280002001c"), Hex.encode(h));
        check("connect, battery and sync done are empty messages", Hex.encode(Proto.connect()).equals("0101110000") && Hex.encode(Proto.battery()).equals("0105040000")
                && Hex.encode(Proto.syncDone()).equals("0101150000"));
        byte[] t = Proto.setTime(1700000000L, 3600, 1711846800L, 7200);
        Frame.Part tp = Frame.first(t, Proto.TIME);
        check("set time: now, offset, next change, offset after", Frame.type(t) == Proto.SET_TIME && tp != null && tp.value.length == 16
                && Frame.u32(tp.value, 0) == 1700000000L && Frame.s32(tp.value, 4) == 3600 && Frame.u32(tp.value, 8) == 1711846800L && Frame.s32(tp.value, 12) == 7200);
        byte[] west = Proto.setTime(1700000000L, -18000, 0, 0);
        check("set time: an offset west of UTC is negative", Frame.s32(Frame.first(west, Proto.TIME).value, 4) == -18000);
        byte[] act = Proto.activity(1700000000L);
        Frame.Part sp = Frame.first(act, Proto.SINCE);
        check("activity: since and a count of 0 (all)", Frame.type(act) == Proto.ACTIVITY && sp.value.length == 6 && Frame.u32(sp.value, 0) == 1700000000L
                && Frame.u16(sp.value, 4) == 0);
        check("activity: a negative since asks from 0", Frame.u32(Frame.first(Proto.activity(-5), Proto.SINCE).value, 0) == 0);
        byte[] hr = Proto.heartRate(5);
        check("heart rate: since and version 1", Frame.type(hr) == Proto.HEART_RATE && Frame.first(hr, Proto.REC_VERSION).value[0] == 1
                && Frame.u32(Frame.first(hr, Proto.SINCE).value, 0) == 5);
        Proto.Hello hi = Proto.hello(WatchDemo.helloReply("Steel HR 99", 2345));
        check("hello answer: name and firmware", "Steel HR 99".equals(hi.name) && hi.firmware == 2345, hi.name + " " + hi.firmware);
        Proto.Hello none = Proto.hello(Frame.message(Proto.HELLO));
        check("hello answer without its part: nothing", none.name == null && none.firmware == -1);
        byte[] shortReply = Frame.message(Proto.HELLO, Frame.part(Proto.HELLO_REPLY, new byte[] {0, 0, 0, 1, 20, 'a'}));
        check("hello answer cut short: no name, no throw", Proto.hello(shortReply).name == null);
        int[] bat = Proto.battery(WatchDemo.batteryReply(77, 2, 3850));
        check("battery: percent, state, voltage", bat != null && bat[0] == 77 && bat[1] == 2 && bat[2] == 3850);
        check("battery: missing part gives null", Proto.battery(Frame.message(Proto.BATTERY)) == null
                && Proto.battery(Frame.message(Proto.BATTERY, Frame.part(Proto.BATTERY_PART, new byte[] {1}))) == null);
        check("workout names", Proto.workoutName(2).equals("Running") && Proto.workoutName(6).equals("Cycling") && Proto.workoutName(999).equals("Workout"));
        int[] codes = {1, 2, 3, 6, 7, 8, 9, 10, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 26, 28, 29, 30, 34, 35, 36, 188, 191, 192, 193, 194, 195, 196, 227};
        Set<String> names = new HashSet<String>();
        boolean named = true;
        for (int k : codes) {
            String n = Proto.workoutName(k);
            named &= !n.equals("Workout") && !n.contains("-") && names.add(n);
        }
        check("workout names: every code of the public list has its own plain name", named && names.size() == codes.length, names.size());
    }

    // ---------------------------------------------------------------------------------- records

    static void records() {
        byte[] act = Frame.message(Proto.ACTIVITY,
                WatchDemo.time(1000), WatchDemo.duration(900), WatchDemo.steps(420, 30000), WatchDemo.calories(17),
                WatchDemo.time(2000), WatchDemo.duration(1500), WatchDemo.sleep(Records.DEEP),
                WatchDemo.time(3000), WatchDemo.duration(2100), WatchDemo.workout(2), WatchDemo.steps(5000, 550000), WatchDemo.calories(380),
                WatchDemo.time(4000), WatchDemo.heart(55),
                WatchDemo.time(5000), Frame.part(Proto.REC_RUN, new byte[0]), WatchDemo.duration(60),
                WatchDemo.time(6000), Frame.part(Proto.REC_SWIM, new byte[0]),
                WatchDemo.time(7000), Frame.part(0x0777, new byte[] {1, 2}),
                WatchDemo.time(8000), WatchDemo.heart(250),
                WatchDemo.end());
        Records.Decoded d = new Records.Decoded();
        Records.decode(act, 9000, d);
        check("records: a steps record", d.steps.size() == 1 && d.steps.get(0).start == 1000 && d.steps.get(0).dur == 900 && d.steps.get(0).steps == 420
                && d.steps.get(0).metres == 300 && d.steps.get(0).kcal == 17, d.steps.size());
        check("records: a sleep piece", d.sleep.size() == 1 && d.sleep.get(0).start == 2000 && d.sleep.get(0).dur == 1500 && d.sleep.get(0).stage == Records.DEEP);
        check("records: a workout with its own steps, not in the steps list", d.workouts.size() == 3 && d.workouts.get(0).kind == 2 && d.workouts.get(0).steps == 5000
                && d.workouts.get(0).kcal == 380 && d.workouts.get(0).dur == 2100 && d.workouts.get(0).metres == 5500, d.workouts.size());
        check("records: the watch's running and swimming marks are workouts", d.workouts.get(1).kind == Records.RUN && d.workouts.get(2).kind == Records.SWIM);
        check("records: a heart rate in an otherwise empty record (how the watch sends sleep heart rate)", d.heart.size() == 1 && d.heart.get(0).t == 4000
                && d.heart.get(0).bpm == 55, d.heart.size());
        check("records: a heart rate out of range and a record of unknown parts are counted, not stored", d.unknown == 2, d.unknown);
        byte[] hr = Frame.message(Proto.HEART_RATE, WatchDemo.time(100), WatchDemo.heart(61), WatchDemo.time(200), WatchDemo.heart(29), WatchDemo.end());
        Records.decode(hr, 300, d);
        check("records: heart rate answers, 30 to 220 bpm only", d.heart.size() == 2 && d.heart.get(1).bpm == 61, d.heart.size());
        Records.decode(WatchDemo.batteryReply(64, 2, 3700), 12345, d);
        Records.decode(WatchDemo.batteryReply(101, 2, 3700), 12346, d);
        check("records: a battery reading at the time it came, over 100 % dropped", d.battery.size() == 1 && d.battery.get(0).t == 12345 && d.battery.get(0).pct == 64);
        Records.decode(WatchDemo.helloReply("Steel HR 5", 7), 1, d);
        check("records: the hello's name and firmware", "Steel HR 5".equals(d.name) && d.firmware == 7);
        Records.Decoded e = new Records.Decoded();
        Records.decode(Frame.message(Proto.ACTIVITY, WatchDemo.duration(5), WatchDemo.steps(3, 3)), 1, e);
        check("records: parts before any time part belong to no record", e.steps.isEmpty() && e.unknown == 0);
        Records.decode(Frame.message(Proto.ACTIVITY, Frame.part(Proto.REC_TIME, new byte[] {1}), WatchDemo.steps(3, 3)), 1, e);
        check("records: a time part cut short starts no record", e.steps.isEmpty());
        Records.decode(Frame.message(0x0999, WatchDemo.time(5), WatchDemo.steps(3, 3)), 1, e);
        check("records: other message types give no rows", e.steps.isEmpty());
        // the same messages give the same rows (decoding again after a better decoder starts from the raw messages)
        List<byte[]> msgs = Arrays.asList(act, hr);
        List<Long> caps = Arrays.asList(9000L, 300L);
        Records.Decoded x = Records.decode(msgs, caps), y = Records.decode(msgs, caps);
        check("records: decoding is the same every time", x.steps.size() == y.steps.size() && x.heart.size() == y.heart.size() && x.sleep.size() == y.sleep.size()
                && x.workouts.size() == y.workouts.size());
    }

    // ---------------------------------------------------------------------------------- session

    /** A made up watch: answers each request with scripted messages, records every write, can stay silent or drop the link. */
    static class FakeWatch implements Session.Link {
        final List<byte[]> sent = new ArrayList<byte[]>();
        final Deque<byte[]> inbox = new ArrayDeque<byte[]>();
        final Map<Integer, List<byte[]>> answers = new HashMap<Integer, List<byte[]>>();
        final Set<Integer> silent = new HashSet<Integer>();
        /** Requests the watch ignores this many times before it answers (a watch not ready right after connecting). */
        final java.util.Map<Integer, Integer> silentFor = new java.util.HashMap<Integer, Integer>();
        Integer dropAt;
        /** The watch takes a message of this type, then closes the link. */
        Integer closeAfter;
        boolean down;
        int pending; // messages a request queued that were not read yet when the next request came

        FakeWatch() {
            answer(Proto.HELLO, WatchDemo.helloReply("Steel HR test", 1971));
            answer(Proto.CONNECT, WatchDemo.empty(Proto.CONNECT));
            answer(Proto.BATTERY, WatchDemo.batteryReply(80, 2, 3900));
            answer(Proto.SET_TIME, WatchDemo.empty(Proto.SET_TIME));
            List<byte[][]> recs = new ArrayList<byte[][]>();
            for (int i = 0; i < 30; i++) recs.add(new byte[][] {WatchDemo.time(1000 + i * 900), WatchDemo.duration(900), WatchDemo.steps(100 + i, 70)});
            answers.put(Proto.ACTIVITY, WatchDemo.answer(Proto.ACTIVITY, recs, 7));
            List<byte[][]> hrs = new ArrayList<byte[][]>();
            for (int i = 0; i < 10; i++) hrs.add(new byte[][] {WatchDemo.time(1000 + i * 1800), WatchDemo.heart(60 + i)});
            answers.put(Proto.HEART_RATE, WatchDemo.answer(Proto.HEART_RATE, hrs, 4));
            List<byte[][]> mov = new ArrayList<byte[][]>();
            for (int i = 0; i < 5; i++) mov.add(new byte[][] {WatchDemo.time(1000 + i * 900), WatchDemo.duration(900), WatchDemo.steps(100 + i, 70, 3, 2)});
            answers.put(Proto.MOVEMENT, WatchDemo.answer(Proto.MOVEMENT, mov, 3));
            answer(Proto.SYNC_DONE, WatchDemo.empty(Proto.SYNC_DONE));
            // the setup's messages, the alarm and the hands: an empty answer of the same type
            for (int t : new int[] {Proto.SET_UNIT, Proto.SETUP_FINISHED, Proto.SET_LOCALE, Proto.SET_USER, Proto.SET_GOAL, Proto.SET_SCREENS, Proto.HANDS_START,
                Proto.HANDS_STOP, Proto.MOVE_HAND, Proto.SET_ALARM, Proto.ALARM_ON}) answer(t, WatchDemo.empty(t));
        }

        void answer(int type, byte[]... msgs) {
            answers.put(type, new ArrayList<byte[]>(Arrays.asList(msgs)));
        }

        @Override
        public void send(byte[] msg) throws IOException {
            if (down) throw new IOException("link gone");
            pending += inbox.size();
            sent.add(msg);
            int t = Frame.type(msg);
            if (dropAt != null && dropAt == t) {
                down = true;
                throw new IOException("link gone");
            }
            if (closeAfter != null && closeAfter == t) {
                down = true;
                return;
            }
            if (silent.contains(t)) return;
            Integer quiet = silentFor.get(t);
            if (quiet != null && quiet > 0) {
                silentFor.put(t, quiet - 1);
                return;
            }
            List<byte[]> a = answers.get(t);
            if (a != null) inbox.addAll(a);
        }

        @Override
        public byte[] next(long ms) throws IOException {
            if (down) throw new IOException("link gone");
            return inbox.poll();
        }

        List<Integer> types() {
            List<Integer> out = new ArrayList<Integer>();
            for (byte[] m : sent) out.add(Frame.type(m));
            return out;
        }
    }

    static final class Gate implements Session.Gate {
        boolean ring, stop;
        int askedUntilRing = -1, asked;

        @Override
        public boolean ringWanted() {
            asked++;
            return ring || askedUntilRing >= 0 && asked > askedUntilRing;
        }

        @Override
        public boolean stopped() {
            return stop;
        }
    }

    static final class Store implements Session.Sink {
        final List<byte[]> got = new ArrayList<byte[]>();
        /** The type each stored row gets (the message's own, or for damaged bytes the request they came in). */
        final List<Integer> types = new ArrayList<Integer>();
        int failAt = -1;

        @Override
        public void received(byte[] msg) throws IOException {
            if (failAt >= 0 && got.size() == failAt) throw new IOException("disk full");
            got.add(msg);
            types.add(Frame.type(msg));
        }

        @Override
        public void damaged(byte[] bytes, int type) throws IOException {
            if (failAt >= 0 && got.size() == failAt) throw new IOException("disk full");
            got.add(bytes);
            types.add(type);
        }

        /** The stored rows of {@code type}, in order (what {@code WatchStore} reads as one answer). */
        List<byte[]> of(int type) {
            List<byte[]> out = new ArrayList<byte[]>();
            for (int i = 0; i < got.size(); i++) if (types.get(i) == type) out.add(got.get(i));
            return out;
        }
    }

    static final class Lines implements Session.Log {
        final List<String> lines = new ArrayList<String>();

        @Override
        public void log(String line) {
            lines.add(line);
        }
    }

    /** How often the made up watch got a request of {@code type}. */
    static int count(FakeWatch w, int type) {
        int n = 0;
        for (int t : w.types()) if (t == type) n++;
        return n;
    }

    static Session.Plan plan() {
        Session.Plan p = new Session.Plan();
        p.androidSdk = 33;
        p.now = 1700000000L;
        p.offset = 3600;
        p.activitySince = 0;
        p.heartSince = 0;
        // short waits: the made up watch answers at once or never
        p.answerMs = 300;
        p.silenceMs = 600;
        return p;
    }

    static void session() throws Exception {
        FakeWatch w = new FakeWatch();
        Store s = new Store();
        Lines log = new Lines();
        Session.Result r = Session.run(w, plan(), new Gate(), s, log);
        List<Integer> order = Arrays.asList(Proto.HELLO, Proto.CONNECT, Proto.BATTERY, Proto.SET_TIME, Proto.ACTIVITY, Proto.MOVEMENT, Proto.HEART_RATE, Proto.SYNC_DONE);
        check("session: the requests in order, sync done last", w.types().equals(order), w.types());
        check("session: complete, both data requests reached their end", r.ended == null && r.activityDone && r.heartDone && r.doneSent, r.ended);
        check("session: one request at a time (each answer read before the next request)", w.pending == 0, w.pending);
        int expected = 5 + w.answers.get(Proto.ACTIVITY).size() + w.answers.get(Proto.MOVEMENT).size() + w.answers.get(Proto.HEART_RATE).size();
        check("session: every message from the watch stored as it came", s.got.size() == expected && r.received == expected, s.got.size() + " of " + expected);
        Records.Decoded d = new Records.Decoded();
        for (byte[] m : s.got) Records.decode(m, 1, d);
        Set<Long> starts = new HashSet<Long>();
        for (Records.Steps x : d.steps) starts.add(x.start);
        // the movement answer repeats 5 of the activity records' times: stored by device and start, they count once
        check("session: what was stored decodes to every record", d.steps.size() == 35 && starts.size() == 30 && d.heart.size() == 10 && d.battery.size() == 1
                && d.moves.size() == 5 && d.moves.get(0).up == 3 && d.moves.get(0).down == 2, d.steps.size());
        check("session: the log names types and lengths only, never a value", noValues(log.lines), log.lines);
        check("session: the log says the end was reached", joined(log.lines).contains("activity: 5 messages") && joined(log.lines).contains("end reached"), log.lines);

        // a sign in of an unknown layout: the session ends, says so, and still sends sync done (more in signInSession)
        w = new FakeWatch();
        w.answer(Proto.HELLO, Frame.message(Proto.CHALLENGE, Frame.part(Proto.CHALLENGE_PART, new byte[] {3, 'a', 'b'})));
        r = Session.run(w, plan(), new Gate(), new Store(), new Lines());
        check("session: a challenge of an unknown layout ends it with its sentence, sync done still sent", Session.CHALLENGE.equals(r.ended)
                && last(w) == Proto.SYNC_DONE && w.types().size() == 2, w.types());
        // a challenge part inside the hello answer counts too
        w = new FakeWatch();
        w.answer(Proto.HELLO, Frame.message(Proto.HELLO, Frame.part(Proto.CHALLENGE_PART, new byte[] {0})));
        r = Session.run(w, plan(), new Gate(), new Store(), new Lines());
        check("session: a challenge part in an answer is a sign in too", Session.CHALLENGE.equals(r.ended));

        // silent watch
        w = new FakeWatch();
        w.silent.add(Proto.HELLO);
        Lines sl = new Lines();
        long t0 = System.currentTimeMillis();
        r = Session.run(w, plan(), new Gate(), new Store(), sl);
        check("session: no answer to the hello: its sentence, sync done sent", Session.NO_ANSWER.equals(r.ended) && last(w) == Proto.SYNC_DONE, r.ended);
        check("session: the log says which request had no answer", joined(sl.lines).contains("no answer to hello"), sl.lines);
        check("session: the fake answers at once (the test does not wait for timeouts)", System.currentTimeMillis() - t0 < 20000);
        check("session: a silent watch is greeted 3 times before giving up", count(w, Proto.HELLO) == Session.HELLO_TRIES, count(w, Proto.HELLO));
        check("session: each new greeting is logged", joined(sl.lines).contains("greeting again, try 2 of 3") && joined(sl.lines).contains("try 3 of 3"), sl.lines);

        // owner, 21 December: the watch is there but not ready for the first hello; the second one on the same link works
        w = new FakeWatch();
        w.silentFor.put(Proto.HELLO, 1);
        Lines once = new Lines();
        r = Session.run(w, plan(), new Gate(), new Store(), once);
        check("session: the first hello unanswered, the second answered: the sync goes on to the end", r.ended == null && r.activityDone, r.ended);
        check("session: greeted twice on one link", count(w, Proto.HELLO) == 2, count(w, Proto.HELLO));
        w = new FakeWatch();
        w.silentFor.put(Proto.HELLO, 2);
        r = Session.run(w, plan(), new Gate(), new Store(), new Lines());
        check("session: answered on the third hello: still a full sync", r.ended == null && r.activityDone, r.ended);
        // a ring task or a stop while the first hello waits: the session ends at once, the hello is not sent again
        for (final boolean ringAsks : new boolean[] {true, false}) {
            final FakeWatch quietWatch = new FakeWatch();
            quietWatch.silent.add(Proto.HELLO);
            Session.Gate during = new Session.Gate() {
                @Override
                public boolean ringWanted() {
                    return ringAsks && count(quietWatch, Proto.HELLO) > 0;
                }

                @Override
                public boolean stopped() {
                    return !ringAsks && count(quietWatch, Proto.HELLO) > 0;
                }
            };
            Lines dl = new Lines();
            r = Session.run(quietWatch, plan(), during, new Store(), dl);
            String what = ringAsks ? "a ring task" : "a stop";
            check("session: " + what + " during the first hello wait ends the session: its sentence",
                    (ringAsks ? Session.FOR_RING : Session.STOPPED).equals(r.ended), r.ended);
            check("session: " + what + " during the first hello wait: greeted once, not again", count(quietWatch, Proto.HELLO) == 1
                    && !joined(dl.lines).contains("greeting again"), quietWatch.types());
        }

        // a data answer that never ends
        w = new FakeWatch();
        List<byte[]> act = w.answers.get(Proto.ACTIVITY);
        act.remove(act.size() - 1);
        r = Session.run(w, plan(), new Gate(), new Store(), new Lines());
        check("session: activity without its end: not done, no heart rate asked, sync done sent", Session.NO_ANSWER.equals(r.ended) && !r.activityDone
                && !w.types().contains(Proto.HEART_RATE) && last(w) == Proto.SYNC_DONE, w.types());

        // the ring wants Bluetooth half way through the activity answer
        w = new FakeWatch();
        Gate g = new Gate();
        g.askedUntilRing = 7;
        Store st = new Store();
        r = Session.run(w, plan(), g, st, new Lines());
        check("session: the ring wants Bluetooth: the session ends at once, sync done sent", Session.FOR_RING.equals(r.ended) && last(w) == Proto.SYNC_DONE
                && !r.activityDone, w.types());
        check("session: what came before the ring is stored", st.got.size() >= 5, st.got.size());
        g = new Gate();
        g.ring = true;
        w = new FakeWatch();
        r = Session.run(w, plan(), g, new Store(), new Lines());
        check("session: a ring task waiting at the start: nothing asked but sync done", Session.FOR_RING.equals(r.ended) && w.types().equals(Arrays.asList(Proto.SYNC_DONE)));
        g = new Gate();
        g.stop = true;
        w = new FakeWatch();
        r = Session.run(w, plan(), g, new Store(), new Lines());
        check("session: stopped: its sentence", Session.STOPPED.equals(r.ended));

        // the link drops: no sync done can be sent, the result says so
        w = new FakeWatch();
        w.dropAt = Proto.HEART_RATE;
        st = new Store();
        r = Session.run(w, plan(), new Gate(), st, new Lines());
        check("session: a lost link: its sentence, activity kept", Session.LINK_LOST.equals(r.ended) && r.activityDone && !r.doneSent && st.got.size() > 5, r.ended);

        // storing fails: the session ends, sync done still sent
        w = new FakeWatch();
        st = new Store();
        st.failAt = 3;
        r = Session.run(w, plan(), new Gate(), st, new Lines());
        check("session: a message that cannot be stored ends the session, sync done sent", Session.NOT_STORED.equals(r.ended) && last(w) == Proto.SYNC_DONE, r.ended);

        // the ring asks while the session waits for a silent watch: it ends within a slice, not after the whole wait
        final long[] since = {0};
        Session.Gate later = new Session.Gate() {
            @Override
            public boolean ringWanted() {
                return since[0] > 0 && System.currentTimeMillis() - since[0] > 100;
            }

            @Override
            public boolean stopped() {
                return false;
            }
        };
        Session.Plan slow = plan();
        slow.silenceMs = 20000;
        Session.Link waiting = new Session.Link() {
            final FakeWatch inner = new FakeWatch();
            {
                List<byte[]> a = inner.answers.get(Proto.ACTIVITY);
                a.remove(a.size() - 1);
            }

            @Override
            public void send(byte[] msg) throws IOException {
                inner.send(msg);
            }

            @Override
            public byte[] next(long ms) throws IOException, InterruptedException {
                byte[] m = inner.next(ms);
                if (m == null) {
                    if (since[0] == 0) since[0] = System.currentTimeMillis();
                    Thread.sleep(Math.min(ms, 50));
                }
                return m;
            }
        };
        long w0 = System.currentTimeMillis();
        r = Session.run(waiting, slow, later, new Store(), new Lines());
        check("session: the ring asks during a long wait: the session ends within a slice", Session.FOR_RING.equals(r.ended)
                && System.currentTimeMillis() - w0 < 3000, (System.currentTimeMillis() - w0) + " ms");

        // the link drops just when sync done is sent, or right after it: the session's result stays as it was
        w = new FakeWatch();
        w.dropAt = Proto.SYNC_DONE;
        r = Session.run(w, plan(), new Gate(), new Store(), new Lines());
        check("session: the link drops at sync done: still complete, sync done not sent", r.ended == null && !r.doneSent && r.heartDone, r.ended);
        w = new FakeWatch();
        w.silent.add(Proto.SYNC_DONE);
        Lines dl = new Lines();
        r = Session.run(w, plan(), new Gate(), new Store(), dl);
        check("session: no answer to sync done: complete all the same, the log says so", r.ended == null && r.doneSent && joined(dl.lines).contains("no answer to sync done"));
        w = new FakeWatch();
        st = new Store();
        st.failAt = 5 + w.answers.get(Proto.ACTIVITY).size() + w.answers.get(Proto.MOVEMENT).size() + w.answers.get(Proto.HEART_RATE).size() - 1;
        r = Session.run(w, plan(), new Gate(), st, new Lines());
        check("session: the answer to sync done cannot be stored: its sentence", Session.NOT_STORED.equals(r.ended) && r.doneSent, r.ended);
        // a challenge of an unknown layout in the middle of a data answer
        w = new FakeWatch();
        w.answers.get(Proto.HEART_RATE).add(1, Frame.message(Proto.CHALLENGE, Frame.part(Proto.CHALLENGE_PART, new byte[] {0})));
        r = Session.run(w, plan(), new Gate(), new Store(), new Lines());
        check("session: an unknown challenge during a data answer ends it", Session.CHALLENGE.equals(r.ended) && r.activityDone && !r.heartDone && last(w) == Proto.SYNC_DONE);

        // the watch's own messages on the way are stored and do not count as the answer
        w = new FakeWatch();
        byte[] own = Hex.decode("0141410000");
        w.answer(Proto.CONNECT, own, WatchDemo.empty(Proto.CONNECT));
        List<byte[]> a2 = w.answers.get(Proto.ACTIVITY);
        a2.add(0, own);
        st = new Store();
        r = Session.run(w, plan(), new Gate(), st, new Lines());
        check("session: the watch's own messages are stored and skipped", r.ended == null && r.activityDone && st.got.contains(own), r.ended);

        // a session over its time limit ends between messages
        w = new FakeWatch();
        Session.Plan p = plan();
        p.limitMs = -1;
        r = Session.run(w, p, new Gate(), new Store(), new Lines());
        check("session: over its time: its sentence, sync done sent", Session.TOO_LONG.equals(r.ended) && last(w) == Proto.SYNC_DONE);

        // the since times go into the requests
        w = new FakeWatch();
        p = plan();
        p.activitySince = 1234;
        p.heartSince = 5678;
        Session.run(w, p, new Gate(), new Store(), new Lines());
        long as = -1, hs = -1;
        for (byte[] m : w.sent) {
            if (Frame.type(m) == Proto.ACTIVITY) as = Frame.u32(Frame.first(m, Proto.SINCE).value, 0);
            if (Frame.type(m) == Proto.HEART_RATE) hs = Frame.u32(Frame.first(m, Proto.SINCE).value, 0);
        }
        check("session: activity and heart rate ask from their own times", as == 1234 && hs == 5678, as + " " + hs);
    }


    // ---------------------------------------------------------------------------- watch setup

    /** Every new message byte for byte, from the layouts in docs/ARCHITECTURE.md (made up values). */
    static void setupMessages() {
        check("setup: distance in km", Hex.encode(Proto.unit(Proto.UNIT_DISTANCE, Proto.KM)).equals("010112000a01190006000000020018"),
                Hex.encode(Proto.unit(Proto.UNIT_DISTANCE, Proto.KM)));
        check("setup: a 12 hour clock", Hex.encode(Proto.unit(Proto.UNIT_CLOCK, Proto.H12)).equals("010112000a01190006000000040" + "01b"), Hex.encode(Proto.unit(Proto.UNIT_CLOCK, Proto.H12)));
        check("setup: the language with its length byte", Hex.encode(Proto.locale("de")).equals("01011a000701210003026465"), Hex.encode(Proto.locale("de")));
        byte[] u = Proto.user(64, 168, 1, 576806400L);
        check("setup: the user: number, kg, cm, sex, birth date, no name", Hex.encode(u).equals("010502" + "0016" + "05030012" + "0001e240" + "00000040" + "000000a8" + "01"
                + "22615e00" + "00"), Hex.encode(u));
        check("setup: male is 0, a sex not given is never sent as female", Frame.first(Proto.user(70, 180, 0, 0), Proto.USER).value[12] == 0
                && Frame.first(Proto.user(70, 180, 2, 0), Proto.USER).value[12] == 0);
        check("setup: the step goal in 8 bytes", Hex.encode(Proto.goal(10000)).equals("01050a000c051100080000000000002710"), Hex.encode(Proto.goal(10000)));
        byte[] sc = Proto.screens();
        List<Frame.Part> sp = Frame.parts(sc);
        boolean layout = sp.size() == 8 && sp.get(7).type == Proto.END && sp.get(7).value.length == 0;
        for (int i = 0; i < 7 && layout; i++) {
            byte[] v = sp.get(i).value;
            layout = sp.get(i).type == Proto.SCREEN && v.length == 18 && Frame.u32(v, 4) == 123456 && Frame.u32(v, 8) == 0 && Frame.u32(v, 12) == 0 && v[17] == 1;
        }
        check("setup: the screens: 7 parts of id, user, zeros, place and 1, then the end part", Frame.type(sc) == Proto.SET_SCREENS && layout
                && Frame.u32(sp.get(0).value, 0) == 0xff && sp.get(0).value[16] == 6 && Frame.u32(sp.get(1).value, 0) == 0x3d && sp.get(1).value[16] == 1, sp.size());
        check("setup: setup finished, hands start and stop are empty", Hex.encode(Proto.setupFinished()).equals("0101130000") && Hex.encode(Proto.handsStart()).equals("01011e0000")
                && Hex.encode(Proto.handsStop()).equals("01011f0000"));
        check("hands: hour hand 10 steps back", Hex.encode(Proto.moveHand(Proto.HAND_HOURS, -10)).equals("01011c0007050c000301fff6"), Hex.encode(Proto.moveHand(Proto.HAND_HOURS, -10)));
        check("hands: a move beyond 2 bytes is held at the limit", Frame.u16(Frame.first(Proto.moveHand(0, 99999), Proto.HAND).value, 1) == 32767);
        byte[] al = Proto.alarm(6, 45, 0x1f, 15);
        check("alarm: hour, minute, days Mon to Fri, zeros, smart window", Hex.encode(al).equals("010145000b05120007062dbe0000000f"), Hex.encode(al));
        check("alarm: the watch's day bits", Proto.watchDays(0) == 0x80 && Proto.watchDays(1 << 6) == 0x81 && Proto.watchDays(0x7f) == 0xff && Proto.watchDays(1) == 0x82
                && Proto.watchDays(1 << 5) == 0xc0);
        check("alarm: on and off", Hex.encode(Proto.alarmOn(true)).equals("01091b0005091900" + "0101") && Frame.first(Proto.alarmOn(false), Proto.ALARM_STATE).value[0] == 0,
                Hex.encode(Proto.alarmOn(true)));
        byte[] mv = Proto.movement(1700000000L);
        check("movement: since, count 0 and version 1", Frame.type(mv) == Proto.MOVEMENT && Frame.u32(Frame.first(mv, Proto.SINCE).value, 0) == 1700000000L
                && Frame.first(mv, Proto.REC_VERSION).value[0] == 1);
        check("activity: no version part (as Gadgetbridge asks it)", !Frame.has(Proto.activity(5), Proto.REC_VERSION));
        byte[] reply = Proto.syncAskReply();
        check("the answer to the watch's own sync ask: type 0x4141, empty", Hex.encode(reply).equals("0141410000"), Hex.encode(reply));

        // the profile
        WatchSetup.Profile p = profile();
        check("profile: born on 1 July of the year the age points to", p.birth() == java.time.LocalDate.of(1988, 7, 1).atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond());
        p.language = "pt";
        check("profile: a language the watch does not know is English", p.watchLanguage().equals("en"));
        p.language = "FR";
        check("profile: a known language", p.watchLanguage().equals("fr"));
        p.sex = 2;
        check("profile: no sex given is not complete", !p.complete());

        // the texts the setup screen shows
        WatchSetup.Alarm a = new WatchSetup.Alarm();
        a.on = true;
        a.hour = 6;
        a.minute = 5;
        a.smart = 15;
        List<String> lines = WatchSetup.shown(profile(), "Europe/Zurich", a);
        String all = String.join("\n", lines);
        check("setup screen: what is sent, every value named", all.contains("female, 168 cm, 64 kg, born about 1988") && all.contains("10,000 steps")
                && all.contains("Distance in km, 24 hour clock") && all.contains("Alarm: 06:05, Mon to Fri, smart wake 15 min") && all.contains("Europe/Zurich"), all);
        p = profile();
        p.sex = 2;
        check("setup screen: without a sex the user is said not to be sent", String.join("\n", WatchSetup.shown(p, "UTC", null)).contains("not sent until"));
        WatchSetup.Profile mp = profile();
        mp.sex = 0;
        mp.metric = false;
        mp.h24 = false;
        mp.language = null;
        WatchSetup.Alarm noSmart = new WatchSetup.Alarm();
        noSmart.on = true;
        noSmart.days = 0x7f;
        String ms = String.join("\n", WatchSetup.shown(mp, "UTC", noSmart));
        WatchSetup.Alarm offA = new WatchSetup.Alarm();
        check("setup screen: male, miles, 12 hour clock, English, an alarm without smart wake, an alarm off", mp.complete() && ms.contains("You: male")
                && ms.contains("Distance in miles, 12 hour clock") && ms.contains("Language: English") && ms.contains("Alarm: 07:00, every day\n")
                && String.join("\n", WatchSetup.shown(mp, "UTC", offA)).contains("Alarm: off"), ms);
        check("setup: the person's steps for miles and 12 hours", Frame.u16(Frame.first(WatchSetup.person(mp).get(2).msg, Proto.UNIT).value, 4) == Proto.MILES
                && Frame.u16(Frame.first(WatchSetup.person(mp).get(3).msg, Proto.UNIT).value, 4) == Proto.H12);
        boolean dashes = false;
        for (String t : lines) dashes |= t.contains(" - ") || t.contains("–") || t.contains("—");
        for (String t : WatchSetup.HAND_TEXT) dashes |= t.contains(" - ") || t.contains("–") || t.contains("—");
        check("setup screen: plain texts without dashes", !dashes);
        check("alarm days in words", WatchSetup.days(0x7f).equals("every day") && WatchSetup.days(0x1f).equals("Mon to Fri") && WatchSetup.days(0x60).equals("Sat, Sun")
                && WatchSetup.days(0).equals("no day") && WatchSetup.days(0x05).equals("Mon, Wed"));

        // the decoder: intensity, climb, movement answers
        byte[] m = Frame.message(Proto.MOVEMENT, WatchDemo.time(100), WatchDemo.duration(900), WatchDemo.steps(500, 380, 12, 9), WatchDemo.calories(20, 33),
                WatchDemo.time(1000), WatchDemo.duration(900), WatchDemo.steps(50, 30), WatchDemo.end());
        Records.Decoded d = new Records.Decoded();
        Records.decode(m, 2000, d);
        check("records: movement answers decode, with intensity and climb", d.steps.size() == 2 && d.steps.get(0).kcal == 20 && d.moves.size() == 1
                && d.moves.get(0).start == 100 && d.moves.get(0).met == 33 && d.moves.get(0).up == 12 && d.moves.get(0).down == 9, d.moves.size());
        check("records: decoder version 3 (distance in centimetres)", Records.VERSION == 3);
        WatchDays.Zones utc = WatchDays.zones(new ArrayList<Object[]>(), ZoneId.of("UTC"));
        List<Records.Steps> rows = Arrays.asList(new Records.Steps(100, 900, 500, 380, 20), new Records.Steps(1000, 900, 50, 30, 3), new Records.Steps(90000, 900, 5, 3, 7));
        List<Records.Moves> mv2 = Arrays.asList(new Records.Moves(100, 33, 12, 9), new Records.Moves(1000, 10, 0, 4), new Records.Moves(90000, 5, 6, 0));
        LocalDate d0 = LocalDate.of(1970, 1, 1), d1 = LocalDate.of(1970, 1, 2);
        check("days: calories per day", WatchDays.kcalPerDay(rows, utc).get(d0) == 23 && WatchDays.kcalPerDay(rows, utc).get(d1) == 7);
        check("days: metres climbed per day, descents left out", WatchDays.climbPerDay(mv2, utc).get(d0) == 12 && WatchDays.climbPerDay(mv2, utc).get(d1) == 6
                && WatchDays.climbPerDay(new ArrayList<Records.Moves>(), utc).isEmpty());
    }

    static WatchSetup.Profile profile() {
        WatchSetup.Profile p = new WatchSetup.Profile();
        p.age = 38;
        p.sex = 1;
        p.weightKg = 64;
        p.heightCm = 168;
        p.year = 2026;
        return p;
    }

    static final class Heard implements Session.Progress {
        final List<String> events = new ArrayList<String>();

        @Override
        public void step(String key, int state) {
            events.add(key + " " + state);
        }
    }

    /** The setup, each sync, the alarm and the hands against the made up watch, in order. */
    static void setupSession() throws Exception {
        WatchSetup.Alarm a = new WatchSetup.Alarm();
        a.on = true;
        Session.Plan plan = plan();
        plan.steps = WatchSetup.setup(plan, profile(), a, 77);
        FakeWatch w = new FakeWatch();
        Heard heard = new Heard();
        plan.progress = heard;
        Lines log = new Lines();
        Session.Result r = Session.run(w, plan, new Gate(), new Store(), log);
        List<Integer> order = Arrays.asList(Proto.HELLO, Proto.CONNECT, Proto.SET_LOCALE, Proto.SET_TIME, Proto.SET_USER, Proto.SET_GOAL, Proto.SET_UNIT, Proto.SET_UNIT,
                Proto.SET_SCREENS, Proto.BATTERY, Proto.SETUP_FINISHED, Proto.ACTIVITY, Proto.MOVEMENT, Proto.HEART_RATE, Proto.SET_ALARM, Proto.ALARM_ON, Proto.SYNC_DONE);
        check("setup session: every step in order, the first sync after setup finished, the alarm after the data, sync done last", r.ended == null && w.types().equals(order), w.types());
        check("setup session: each step started and done, setup finished among them", heard.events.contains(WatchSetup.FINISHED + " " + Session.DONE)
                && heard.events.contains(Session.HEART + " " + Session.DONE) && heard.events.indexOf(Session.HELLO + " " + Session.STARTED) == 0
                && r.done.contains(WatchSetup.ALARM_ON) && r.movementDone, heard.events);
        long ms = -1;
        for (byte[] m : w.sent) if (Frame.type(m) == Proto.MOVEMENT) ms = Frame.u32(Frame.first(m, Proto.SINCE).value, 0);
        check("setup session: the movement request asks from its own time", ms == 77, ms);
        check("setup session: the log names types, lengths and part counts, never a value", noValues(log.lines) && joined(log.lines).contains("activity part types: 0x0100 1, 0x0601 30"),
                log.lines);

        // no sex given: everything but the user
        Session.Plan np = plan();
        WatchSetup.Profile ns = profile();
        ns.sex = 2;
        np.steps = WatchSetup.setup(np, ns, null, 0);
        w = new FakeWatch();
        r = Session.run(w, np, new Gate(), new Store(), new Lines());
        check("setup session: without a sex the user is not sent, the rest is", r.ended == null && !w.types().contains(Proto.SET_USER) && w.types().contains(Proto.SETUP_FINISHED)
                && !w.types().contains(Proto.SET_ALARM), w.types());

        // each sync: the person every time, the alarm only when it is pending
        Session.Plan sp = plan();
        sp.steps = WatchSetup.sync(sp, profile(), null, 5);
        w = new FakeWatch();
        r = Session.run(w, sp, new Gate(), new Store(), new Lines());
        check("sync: the person and units every time, no alarm when none is pending, no setup finished", r.ended == null && w.types().equals(Arrays.asList(Proto.HELLO,
                Proto.CONNECT, Proto.BATTERY, Proto.SET_TIME, Proto.SET_USER, Proto.SET_GOAL, Proto.SET_UNIT, Proto.SET_UNIT, Proto.ACTIVITY, Proto.MOVEMENT, Proto.HEART_RATE,
                Proto.SYNC_DONE)), w.types());
        WatchSetup.Alarm off = new WatchSetup.Alarm();
        sp.steps = WatchSetup.sync(sp, profile(), off, 5);
        w = new FakeWatch();
        Session.run(w, sp, new Gate(), new Store(), new Lines());
        check("sync: a pending alarm that was switched off sends only off", w.types().contains(Proto.ALARM_ON) && !w.types().contains(Proto.SET_ALARM));

        // the owner's Steel HR (log of 11 November) sets the alarm but never answers 0x0145: the sync goes on, the data came first
        WatchSetup.Alarm on = new WatchSetup.Alarm();
        on.on = true;
        sp.steps = WatchSetup.sync(sp, profile(), on, 5);
        w = new FakeWatch();
        w.silent.add(Proto.SET_ALARM);
        w.silent.add(Proto.ALARM_ON);
        Lines quiet = new Lines();
        r = Session.run(w, sp, new Gate(), new Store(), quiet);
        check("sync: a watch silent to the alarm still syncs, the data requests come before the alarm", r.ended == null && w.types().equals(Arrays.asList(Proto.HELLO,
                Proto.CONNECT, Proto.BATTERY, Proto.SET_TIME, Proto.SET_USER, Proto.SET_GOAL, Proto.SET_UNIT, Proto.SET_UNIT, Proto.ACTIVITY, Proto.MOVEMENT, Proto.HEART_RATE,
                Proto.SET_ALARM, Proto.ALARM_ON, Proto.SYNC_DONE)), w.types() + " " + r.ended);
        check("sync: the alarm counts as sent without an answer, the log says it went on", r.done.contains(WatchSetup.ALARM_ON)
                && joined(quiet.lines).contains("no answer to alarm, going on"), quiet.lines);
        Session.Plan silentAlarm = plan();
        silentAlarm.steps = WatchSetup.alarmOnly(on);
        w = new FakeWatch();
        w.silent.add(Proto.SET_ALARM);
        r = Session.run(w, silentAlarm, new Gate(), new Store(), new Lines());
        check("alarm: a watch silent to the alarm does not end the session", r.ended == null && r.done.contains(WatchSetup.ALARM), r.ended);

        // a watch that does not know a setup message: the session ends at it and says which
        w = new FakeWatch();
        w.silent.add(Proto.SET_SCREENS);
        Session.Plan bp = plan();
        bp.steps = WatchSetup.setup(bp, profile(), null, 0);
        heard = new Heard();
        bp.progress = heard;
        r = Session.run(w, bp, new Gate(), new Store(), new Lines());
        check("setup session: no answer to a setup step: ends there, the step failed, sync done sent", Session.NO_ANSWER.equals(r.ended)
                && WatchSetup.SCREENS.equals(r.failedStep) && heard.events.contains(WatchSetup.SCREENS + " " + Session.FAILED) && last(w) == Proto.SYNC_DONE
                && !w.types().contains(Proto.SETUP_FINISHED), r.failedStep);

        // the alarm alone
        Session.Plan ap = plan();
        ap.steps = WatchSetup.alarmOnly(a);
        w = new FakeWatch();
        r = Session.run(w, ap, new Gate(), new Store(), new Lines());
        check("alarm: hello, connect, the alarm, on, sync done", r.ended == null && w.types().equals(Arrays.asList(Proto.HELLO, Proto.CONNECT, Proto.SET_ALARM, Proto.ALARM_ON,
                Proto.SYNC_DONE)), w.types());

        // the hands: moves while the screen is open, then calibration off and the time
        final java.util.concurrent.LinkedBlockingQueue<Session.Step> q = new java.util.concurrent.LinkedBlockingQueue<Session.Step>();
        q.add(WatchSetup.move(Proto.HAND_HOURS, 1));
        q.add(WatchSetup.move(Proto.HAND_MINUTES, -10));
        q.add(Session.FINISH);
        Session.Plan hp = plan();
        hp.steps = WatchSetup.handsStart();
        hp.last = WatchSetup.handsEnd(hp);
        hp.more = new Session.More() {
            @Override
            public Session.Step next(long ms) throws InterruptedException {
                return q.poll(ms, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        };
        w = new FakeWatch();
        r = Session.run(w, hp, new Gate(), new Store(), new Lines());
        check("hands: start, the moves, stop, the phone's time, sync done", r.ended == null && w.types().equals(Arrays.asList(Proto.HELLO, Proto.CONNECT, Proto.HANDS_START,
                Proto.MOVE_HAND, Proto.MOVE_HAND, Proto.HANDS_STOP, Proto.SET_TIME, Proto.SYNC_DONE)), w.types());
        // the ring wants Bluetooth while calibrating: calibration mode is still switched off before sync done
        final java.util.concurrent.LinkedBlockingQueue<Session.Step> q2 = new java.util.concurrent.LinkedBlockingQueue<Session.Step>();
        Session.Plan hp2 = plan();
        hp2.steps = WatchSetup.handsStart();
        hp2.last = WatchSetup.handsEnd(hp2);
        hp2.more = new Session.More() {
            @Override
            public Session.Step next(long ms) throws InterruptedException {
                return q2.poll(Math.min(ms, 20), java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        };
        Gate g = new Gate();
        g.askedUntilRing = 6;
        w = new FakeWatch();
        w.silent.add(Proto.MOVE_HAND);
        r = Session.run(w, hp2, g, new Store(), new Lines());
        List<Integer> t = w.types();
        check("hands: an early end still switches calibration off and sends the time, then sync done", Session.FOR_RING.equals(r.ended)
                && t.indexOf(Proto.HANDS_STOP) > 0 && t.indexOf(Proto.HANDS_STOP) < t.indexOf(Proto.SYNC_DONE) && last(w) == Proto.SYNC_DONE, t);
        // a silent hand move does not end the session
        q.clear();
        q.add(WatchSetup.move(Proto.HAND_ACTIVITY, 1));
        q.add(Session.FINISH);
        w = new FakeWatch();
        w.silent.add(Proto.MOVE_HAND);
        Session.Plan hp3 = plan();
        hp3.steps = WatchSetup.handsStart();
        hp3.last = WatchSetup.handsEnd(hp3);
        hp3.more = hp.more;
        r = Session.run(w, hp3, new Gate(), new Store(), new Lines());
        check("hands: a move without an answer goes on", r.ended == null && w.types().contains(Proto.HANDS_STOP), r.ended);

        // while the calibration waits for a tap, the watch's own messages are read, stored and answered
        final int[] polls = {0};
        Session.Plan hp4 = plan();
        hp4.steps = WatchSetup.handsStart();
        hp4.last = WatchSetup.handsEnd(hp4);
        hp4.more = new Session.More() {
            @Override
            public Session.Step next(long ms) {
                return ++polls[0] < 4 ? null : Session.FINISH;
            }
        };
        w = new FakeWatch();
        byte[] own2 = Hex.decode("0141410000");
        w.answer(Proto.HANDS_START, WatchDemo.empty(Proto.HANDS_START), own2);
        Store st4 = new Store();
        r = Session.run(w, hp4, new Gate(), st4, new Lines());
        check("hands: the watch's own message while waiting for a tap is stored and answered", r.ended == null && st4.got.contains(own2)
                && w.types().contains(Proto.SYNC_ASK), w.types());
        // an early end, and the link drops at the calibration's end: no sync done, the result says why it ended
        Gate g5 = new Gate();
        g5.ring = true;
        Session.Plan hp5 = plan();
        hp5.steps = WatchSetup.handsStart();
        hp5.last = WatchSetup.handsEnd(hp5);
        w = new FakeWatch();
        w.dropAt = Proto.HANDS_STOP;
        Lines l5 = new Lines();
        r = Session.run(w, hp5, g5, new Store(), l5);
        check("hands: the link drops at the calibration's end after an early end: no sync done", Session.FOR_RING.equals(r.ended) && !r.doneSent
                && joined(l5.lines).contains("link lost at hands stop"), l5.lines);
        // an early end, and the answer to the calibration's end cannot be stored: the rest is left, sync done still sent
        Session.Plan hp6 = plan();
        hp6.steps = WatchSetup.handsStart();
        hp6.last = WatchSetup.handsEnd(hp6);
        w = new FakeWatch();
        Store st6 = new Store();
        st6.failAt = 0;
        Lines l6 = new Lines();
        r = Session.run(w, hp6, g5, st6, l6);
        check("hands: the end's answer cannot be stored: noted, sync done sent", Session.FOR_RING.equals(r.ended) && r.doneSent && joined(l6.lines).contains("hands stop not sent"),
                l6.lines);
        check("setup: the language names", WatchSetup.languageName("de").equals("German") && WatchSetup.languageName("es").equals("Spanish")
                && WatchSetup.languageName("fr").equals("French") && WatchSetup.languageName("it").equals("Italian") && WatchSetup.languageName("en").equals("English"));

        // the watch asks for a sync itself: answered once, as Gadgetbridge does
        w = new FakeWatch();
        byte[] ask = Hex.decode("0141410000");
        w.answer(Proto.CONNECT, ask, ask, WatchDemo.empty(Proto.CONNECT));
        r = Session.run(w, plan(), new Gate(), new Store(), new Lines());
        int replies = 0;
        for (byte[] m : w.sent) if (Hex.encode(m).equals("0141410000")) replies++;
        check("the watch's own sync ask: answered once with the empty answer, the sync goes on", r.ended == null && replies == 1, replies);

        // the first sync asks a month back, later ones from the newest record
        check("first sync asks 30 days back", WatchSetup.FIRST_SINCE_S == 30L * 86400);

        // review of #332: the time that ends the hands is made when it is sent, with a clock that moved 5 minutes meanwhile
        final long[] clock = {1700000000L};
        final java.time.ZoneId zurich = java.time.ZoneId.of("Europe/Zurich");
        Session.Plan cp = plan();
        cp.zone = zurich;
        cp.at(clock[0], zurich);
        cp.clock = new Session.Clock() {
            @Override
            public long now() {
                return clock[0];
            }
        };
        cp.steps = WatchSetup.handsStart();
        cp.last = WatchSetup.handsEnd(cp);
        final int[] taps = {0};
        cp.more = new Session.More() {
            @Override
            public Session.Step next(long ms) {
                clock[0] += 60; // a minute per tap
                return ++taps[0] <= 5 ? null : Session.FINISH;
            }
        };
        w = new FakeWatch();
        r = Session.run(w, cp, new Gate(), new Store(), new Lines());
        byte[] sentTime = null;
        for (byte[] m : w.sent) if (Frame.type(m) == Proto.SET_TIME) sentTime = m;
        Session.Plan want = new Session.Plan();
        want.at(clock[0], zurich);
        check("hands: the closing time is the phone's time when it is sent, not when the session began", r.ended == null && clock[0] == 1700000000L + 360
                && Arrays.equals(sentTime, Proto.setTime(want.now, want.offset, want.nextChange, want.offsetAfter))
                && !Arrays.equals(sentTime, cp.last.get(1).msg), sentTime == null ? null : Hex.encode(sentTime));
        check("plan: the zone's offset and next clock change (Zurich in November: +1 h, to +2 h on 31 March 2024)", want.offset == 3600 && want.offsetAfter == 7200
                && want.nextChange == 1711846800L, want.nextChange);
        Session.Plan fixed = plan();
        check("plan without a clock: the time step holds the plan's time", Arrays.equals(WatchSetup.handsEnd(fixed).get(1).bytes(), Proto.setTime(fixed.now, fixed.offset, 0, 0)));

        // review of #332: a calibration whose link was lost is ended first at the next session
        Session.Plan lp = plan();
        lp.steps = WatchSetup.closeCalibrationFirst(WatchSetup.sync(lp, profile(), null, 5), lp);
        w = new FakeWatch();
        r = Session.run(w, lp, new Gate(), new Store(), new Lines());
        check("calibration left open: the next sync switches it off right after connect, then goes on as always", r.ended == null && r.done.contains(WatchSetup.HANDS_STOP)
                && w.types().subList(0, 5).equals(Arrays.asList(Proto.HELLO, Proto.CONNECT, Proto.HANDS_STOP, Proto.BATTERY, Proto.SET_TIME))
                && Collections.frequency(w.types(), Proto.SET_TIME) == 1, w.types());
        Session.Plan la = plan();
        la.steps = WatchSetup.closeCalibrationFirst(WatchSetup.alarmOnly(a), la);
        w = new FakeWatch();
        r = Session.run(w, la, new Gate(), new Store(), new Lines());
        check("calibration left open: the alarm alone also switches it off and sends the time first", r.ended == null && w.types().equals(Arrays.asList(Proto.HELLO,
                Proto.CONNECT, Proto.HANDS_STOP, Proto.SET_TIME, Proto.SET_ALARM, Proto.ALARM_ON, Proto.SYNC_DONE)), w.types());
        // the link drops while the hands are set: calibration mode was never switched off
        Session.Plan hl = plan();
        hl.steps = WatchSetup.handsStart();
        hl.last = WatchSetup.handsEnd(hl);
        final java.util.concurrent.LinkedBlockingQueue<Session.Step> q7 = new java.util.concurrent.LinkedBlockingQueue<Session.Step>();
        q7.add(WatchSetup.move(Proto.HAND_HOURS, 1));
        q7.add(Session.FINISH);
        hl.more = new Session.More() {
            @Override
            public Session.Step next(long ms) throws InterruptedException {
                return q7.poll(ms, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        };
        w = new FakeWatch();
        w.dropAt = Proto.MOVE_HAND;
        r = Session.run(w, hl, new Gate(), new Store(), new Lines());
        check("hands: the link lost while moving a hand: hands stop not done, so it stays open for the next session", Session.LINK_LOST.equals(r.ended)
                && !r.done.contains(WatchSetup.HANDS_STOP) && r.done.contains(WatchSetup.HANDS_START), r.done);
        check("hands texts: all well, nothing", WatchSetup.handsResult(null, true, true) == null);
        check("hands texts: ended before the hands started: the session's own sentence", Session.NO_ANSWER.equals(WatchSetup.handsResult(Session.NO_ANSWER, false, false)));
        check("hands texts: link lost while setting: says the next connection ends it", WatchSetup.HANDS_OPEN.equals(WatchSetup.handsResult(Session.LINK_LOST, true, false)));
        check("hands texts: an early end that still switched calibration off", WatchSetup.HANDS_EARLY.equals(WatchSetup.handsResult(Session.FOR_RING, true, true)));
        for (String tx : new String[] {WatchSetup.HANDS_OPEN, WatchSetup.HANDS_EARLY})
            check("hands texts: no dash as punctuation, no next sync promise: " + tx, !tx.contains(" - ") && !tx.contains("\u2013") && !tx.contains("\u2014") && !tx.contains("next sync"));

        // could improve of the review of #332: on without a day is sent as off
        WatchSetup.Alarm noDay = new WatchSetup.Alarm();
        noDay.on = true;
        noDay.days = 0;
        List<Session.Step> nd = WatchSetup.alarm(noDay);
        check("alarm on without a day: only off is sent", !noDay.active() && nd.size() == 1 && Arrays.equals(nd.get(0).msg, Proto.alarmOn(false)));
        check("alarm on without a day: the screen says off", String.join("\n", WatchSetup.shown(profile(), "UTC", noDay)).contains("Alarm: off (no day picked)"));
        check("alarm on with a day is active", a.active());
    }

    // ---------------------------------------------------------------------------------- sign in

    /** A made up watch address and challenge; nothing here comes from a real watch. */
    static final String MAC = "00:24:E4:12:34:56";
    static final byte[] THEIRS = Hex.decode("0102030405060708090a0b0c0d0e0f10");
    static final byte[] OURS = Hex.decode("a0a1a2a3a4a5a6a7a8a9aaabacadaeaf");
    /** SHA-1 of THEIRS, then MAC, then the secret, worked out outside this repository (Python hashlib). */
    static final String PROOF_THEIRS = "6c86e76407725e16b23bc9e296dac9b7ac136a4e";
    /** SHA-1 of OURS, then MAC, then the secret, worked out the same way. */
    static final String PROOF_OURS = "08ab04c4ad23a9da37a840bb8b6232aa707e5f66";

    /** The watch's challenge message: its address text and 16 bytes, each with a length byte, in one part. */
    static byte[] challenge(String mac, byte[] bytes) {
        byte[] a = mac.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] v = new byte[2 + a.length + bytes.length];
        v[0] = (byte) a.length;
        System.arraycopy(a, 0, v, 1, a.length);
        v[1 + a.length] = (byte) bytes.length;
        System.arraycopy(bytes, 0, v, 2 + a.length, bytes.length);
        return Frame.message(Proto.CHALLENGE, Frame.part(Proto.CHALLENGE_PART, v));
    }

    /** {@code msg} with one more part at its end. */
    static byte[] withPart(byte[] msg, int type, byte[] value) {
        List<byte[]> parts = new ArrayList<byte[]>();
        for (Frame.Part p : Frame.parts(msg)) parts.add(Frame.part(p.type, p.value));
        parts.add(Frame.part(type, value));
        return Frame.message(Frame.type(msg), parts.toArray(new byte[0][]));
    }

    /** A proof part's value: a length byte, then the 20 bytes. */
    static byte[] proofPart(String hex) {
        byte[] p = Hex.decode(hex);
        byte[] v = new byte[1 + p.length];
        v[0] = (byte) p.length;
        System.arraycopy(p, 0, v, 1, p.length);
        return v;
    }

    static void signIn() {
        byte[] c = challenge(MAC, THEIRS);
        check("sign in: a made up challenge has the 44 bytes and 1 part the real watch sent", c.length == 44 && Frame.parts(c).size() == 1, c.length);
        SignIn.Challenge read = SignIn.read(c, null);
        check("sign in: the address and the 16 bytes are read", read != null && MAC.equals(read.address) && Arrays.equals(THEIRS, read.bytes));
        check("sign in: the proof is SHA-1 of challenge, address and secret", PROOF_THEIRS.equals(Hex.encode(SignIn.proof(THEIRS, MAC)).toLowerCase()),
                Hex.encode(SignIn.proof(THEIRS, MAC)));

        byte[] a = SignIn.answer(c, null, OURS);
        // put together by hand: start, type 0128, length 0x40; part 0123 (21 bytes: 20, proof); part 0122 (35 bytes: 17, address, 16, ours)
        String want = "01" + "0128" + "0040" + "0123" + "0015" + "14" + PROOF_THEIRS + "0122" + "0023" + "11"
                + Hex.encode(MAC.getBytes(java.nio.charset.StandardCharsets.US_ASCII)) + "10" + Hex.encode(OURS);
        check("sign in: the answer byte for byte", a != null && want.equalsIgnoreCase(Hex.encode(a)), a == null ? "null" : Hex.encode(a));
        check("sign in: the answer is 69 bytes, type 0x0128, proof part first", a != null && a.length == 69 && Frame.type(a) == Proto.CHALLENGE
                && Frame.parts(a).size() == 2 && Frame.parts(a).get(0).type == Proto.CHALLENGE_ANSWER && Frame.parts(a).get(1).type == Proto.CHALLENGE_PART);
        check("sign in: the answer's pieces join again (MTU 115)", a != null && joinsAgain(a, 112));
        check("sign in: our own challenge goes back with the watch's address", a != null && SignIn.read(a, null) != null
                && Arrays.equals(OURS, SignIn.read(a, null).bytes) && MAC.equals(SignIn.read(a, null).address));
        check("sign in: a different challenge gives a different answer", !Arrays.equals(a, SignIn.answer(challenge(MAC, OURS), null, OURS)));

        // layouts not known: no answer
        check("sign in: no challenge part, no answer", SignIn.answer(Frame.message(Proto.CHALLENGE), MAC, OURS) == null);
        check("sign in: a cut challenge, no answer", SignIn.answer(Frame.message(Proto.CHALLENGE, Frame.part(Proto.CHALLENGE_PART, new byte[] {17, '0', '0'})), MAC, OURS) == null);
        check("sign in: a challenge without bytes, no answer", SignIn.answer(challenge(MAC, new byte[0]), MAC, OURS) == null);
        check("sign in: no address in the challenge and none connected, no answer", SignIn.answer(challenge("", THEIRS), null, OURS) == null);
        SignIn.Challenge fb = SignIn.read(challenge("", THEIRS), "00:24:e4:12:34:56");
        check("sign in: no address in the challenge: the connected one, in capitals", fb != null && MAC.equals(fb.address));
        check("sign in: no own challenge, no answer", SignIn.answer(c, null, new byte[0]) == null);

        // the watch's own proof in its hello answer
        byte[] hello = WatchDemo.helloReply("Steel HR test", 1971);
        check("sign in: the watch's proof for our challenge is right", Boolean.TRUE.equals(SignIn.watchProof(withPart(hello, Proto.CHALLENGE_ANSWER, proofPart(PROOF_OURS)), OURS, MAC)));
        check("sign in: a wrong proof is found", Boolean.FALSE.equals(SignIn.watchProof(withPart(hello, Proto.CHALLENGE_ANSWER, proofPart(PROOF_THEIRS)), OURS, MAC)));
        check("sign in: a cut proof is wrong", Boolean.FALSE.equals(SignIn.watchProof(withPart(hello, Proto.CHALLENGE_ANSWER, new byte[] {20, 1}), OURS, MAC)));
        check("sign in: no proof part: nothing to check", SignIn.watchProof(hello, OURS, MAC) == null);
    }

    static boolean joinsAgain(byte[] msg, int size) {
        Frame.Assembler as = new Frame.Assembler();
        byte[] got = null;
        for (byte[] p : Frame.pieces(msg, size)) got = as.feed(p);
        return Arrays.equals(msg, got);
    }

    /** A made up watch that asks for a sign in after the hello, and answers the hello once the right proof came. */
    static FakeWatch signingWatch(String expectProof, byte[] helloAfter) {
        final String want = expectProof;
        final byte[] after = helloAfter;
        FakeWatch w = new FakeWatch() {
            @Override
            public void send(byte[] msg) throws IOException {
                if (Frame.type(msg) == Proto.CHALLENGE) {
                    Frame.Part p = Frame.first(msg, Proto.CHALLENGE_ANSWER);
                    boolean right = p != null && p.value.length == 21 && want.equalsIgnoreCase(Hex.encode(Arrays.copyOfRange(p.value, 1, 21)));
                    // a wrong proof: the watch asks again (one way a refusal could look)
                    answer(Proto.CHALLENGE, right ? after : challenge(MAC, THEIRS));
                }
                super.send(msg);
            }
        };
        w.answer(Proto.HELLO, challenge(MAC, THEIRS));
        return w;
    }

    static Session.Plan signPlan() {
        Session.Plan p = plan();
        p.address = MAC;
        p.ours = OURS;
        return p;
    }

    static void signInSession() throws Exception {
        byte[] helloOk = withPart(WatchDemo.helloReply("Steel HR test", 1971), Proto.CHALLENGE_ANSWER, proofPart(PROOF_OURS));
        FakeWatch w = signingWatch(PROOF_THEIRS, helloOk);
        Store st = new Store();
        Lines log = new Lines();
        Session.Result r = Session.run(w, signPlan(), new Gate(), st, log);
        List<Integer> order = Arrays.asList(Proto.HELLO, Proto.CHALLENGE, Proto.CONNECT, Proto.BATTERY, Proto.SET_TIME, Proto.ACTIVITY, Proto.MOVEMENT, Proto.HEART_RATE, Proto.SYNC_DONE);
        check("sign in session: answered, then the sync goes on to the end", r.ended == null && w.types().equals(order) && r.activityDone && r.heartDone, r.ended + " " + w.types());
        check("sign in session: accepted", r.signIn == Session.SIGN_IN_ACCEPTED, r.signIn);
        check("sign in session: the challenge and the hello answer are stored like every message", st.got.size() > 1
                && Frame.type(st.got.get(0)) == Proto.CHALLENGE && Frame.type(st.got.get(1)) == Proto.HELLO, st.got.size());
        check("sign in session: the log names types and lengths only", noValues(log.lines) && !joined(log.lines).contains(MAC)
                && !joined(log.lines).contains("2EM5"), log.lines);
        check("sign in session: the log says the answer went and was accepted", joined(log.lines).contains("sent 0x0128 sign in answer, 69 bytes")
                && joined(log.lines).contains("proof: right") && joined(log.lines).contains("sign in accepted"), log.lines);
        Records.Decoded d = new Records.Decoded();
        for (byte[] m : st.got) Records.decode(m, 1, d);
        check("sign in session: the name and firmware still come from the hello answer", "Steel HR test".equals(d.name) && d.firmware == 1971, d.name);

        // no proof from the watch: accepted all the same (the watch need not prove itself)
        w = signingWatch(PROOF_THEIRS, WatchDemo.helloReply("Steel HR test", 1971));
        log = new Lines();
        r = Session.run(w, signPlan(), new Gate(), new Store(), log);
        check("sign in session: no proof from the watch: the sync goes on", r.ended == null && r.heartDone && joined(log.lines).contains("proof: none sent"), r.ended);

        // a random own challenge when none is given
        w = signingWatch(PROOF_THEIRS, WatchDemo.helloReply("Steel HR test", 1971));
        Session.Plan rp = signPlan();
        rp.ours = null;
        r = Session.run(w, rp, new Gate(), new Store(), new Lines());
        byte[] sentAnswer = w.sent.get(1);
        SignIn.Challenge back = SignIn.read(sentAnswer, null);
        check("sign in session: a random own challenge of 16 bytes", r.ended == null && back != null && back.bytes.length == 16 && !Arrays.equals(OURS, back.bytes));

        // the watch's proof is wrong: nothing more is asked
        w = signingWatch(PROOF_THEIRS, withPart(WatchDemo.helloReply("Steel HR test", 1971), Proto.CHALLENGE_ANSWER, proofPart(PROOF_THEIRS)));
        r = Session.run(w, signPlan(), new Gate(), new Store(), new Lines());
        check("sign in session: a wrong proof from the watch ends it, sync done sent", Session.WATCH_PROOF.equals(r.ended)
                && w.types().equals(Arrays.asList(Proto.HELLO, Proto.CHALLENGE, Proto.SYNC_DONE)), r.ended + " " + w.types());

        // the watch refuses: it asks again
        w = signingWatch("00", helloOk);
        log = new Lines();
        r = Session.run(w, signPlan(), new Gate(), new Store(), log);
        check("sign in session: asked again after our answer: refused, sync done sent, nothing else asked", Session.SIGN_IN_REFUSED.equals(r.ended)
                && w.types().equals(Arrays.asList(Proto.HELLO, Proto.CHALLENGE, Proto.SYNC_DONE)) && r.signIn == Session.SIGN_IN_SENT, r.ended + " " + w.types());
        check("sign in session: the log says it was asked again", joined(log.lines).contains("asked for a sign in again") && noValues(log.lines), log.lines);

        // the watch refuses: it stays silent
        w = signingWatch(PROOF_THEIRS, helloOk);
        w.silent.add(Proto.CHALLENGE);
        log = new Lines();
        r = Session.run(w, signPlan(), new Gate(), new Store(), log);
        check("sign in session: silent after our answer: refused", Session.SIGN_IN_REFUSED.equals(r.ended) && last(w) == Proto.SYNC_DONE
                && joined(log.lines).contains("after the sign in answer"), r.ended);

        // the watch refuses: it closes the link
        w = signingWatch(PROOF_THEIRS, helloOk);
        w.closeAfter = Proto.CHALLENGE;
        r = Session.run(w, signPlan(), new Gate(), new Store(), new Lines());
        check("sign in session: link closed after our answer: refused, no sync done on a closed link", Session.SIGN_IN_REFUSED.equals(r.ended) && !r.doneSent, r.ended);

        // the link is lost while the answer is sent: lost, not refused
        w = signingWatch(PROOF_THEIRS, helloOk);
        w.dropAt = Proto.CHALLENGE;
        r = Session.run(w, signPlan(), new Gate(), new Store(), new Lines());
        check("sign in session: link lost while sending the answer: its own sentence", Session.LINK_LOST.equals(r.ended), r.ended);

        // a sign in in the middle of a data answer is answered and the data goes on
        w = new FakeWatch();
        w.answers.get(Proto.HEART_RATE).add(1, challenge(MAC, THEIRS));
        log = new Lines();
        r = Session.run(w, signPlan(), new Gate(), new Store(), log);
        check("sign in session: a sign in during a data answer is answered, the data goes on", r.ended == null && r.heartDone
                && r.signIn == Session.SIGN_IN_ACCEPTED && w.types().contains(Proto.CHALLENGE) && last(w) == Proto.SYNC_DONE, r.ended + " " + w.types());

        // the ring asks right after our answer: the ring still wins
        w = signingWatch(PROOF_THEIRS, helloOk);
        Gate g = new Gate();
        g.askedUntilRing = 1;
        r = Session.run(w, signPlan(), g, new Store(), new Lines());
        check("sign in session: the ring wants Bluetooth right after our answer: ends for the ring", Session.FOR_RING.equals(r.ended)
                && w.types().equals(Arrays.asList(Proto.HELLO, Proto.CHALLENGE, Proto.SYNC_DONE)), r.ended + " " + w.types());

        // review of #317: a sign in during a data answer, then silence: a refusal, with the text for a watch already told something
        w = new FakeWatch();
        List<byte[]> hra = w.answers.get(Proto.HEART_RATE);
        while (hra.size() > 1) hra.remove(hra.size() - 1);
        hra.add(challenge(MAC, THEIRS));
        log = new Lines();
        r = Session.run(w, signPlan(), new Gate(), new Store(), log);
        check("sign in session: silence after a sign in answered during a data answer is a refusal, and says what arrived is stored",
                Session.SIGN_IN_REFUSED_LATE.equals(r.ended) && !r.heartDone && last(w) == Proto.SYNC_DONE && joined(log.lines).contains("after the sign in answer"), r.ended);
        // and the same refusal before anything was sent keeps the first text
        w = signingWatch(PROOF_THEIRS, helloOk);
        w.silent.add(Proto.CHALLENGE);
        r = Session.run(w, signPlan(), new Gate(), new Store(), new Lines());
        check("sign in session: refused right after the hello: nothing was changed on the watch", Session.SIGN_IN_REFUSED.equals(r.ended) && !r.wrote, r.ended);

        // the plain sentences have no dashes
        for (String t : new String[] {Session.CHALLENGE, Session.SIGN_IN_REFUSED, Session.SIGN_IN_REFUSED_LATE, Session.WATCH_PROOF})
            check("sign in: plain sentence without dashes: " + t, !t.contains(" - ") && !t.contains("\u2013") && !t.contains("\u2014"));
    }

    static int last(FakeWatch w) {
        return Frame.type(w.sent.get(w.sent.size() - 1));
    }

    static String joined(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(s).append('\n');
        return b.toString();
    }

    /** Every log line names only types (0x....), counts, lengths and seconds: no bpm, steps, percent or hex beyond a type. */
    static boolean noValues(List<String> lines) {
        for (String l : lines) {
            String rest = l.replaceAll("0x[0-9a-f]{4}", "");
            if (rest.matches(".*[0-9a-f]{6,}.*") || rest.contains("bpm") || rest.contains("%") || rest.contains("Steel")) return false;
            if (!l.startsWith("watch: ")) return false;
        }
        return !lines.isEmpty();
    }

    // ------------------------------------------------------------------------------------- days

    static void days() {
        final ZoneId zurich = ZoneId.of("Europe/Zurich");
        WatchDays.Zones z = new WatchDays.Zones() {
            @Override
            public ZoneId at(double unix) {
                return zurich;
            }
        };
        LocalDate d = LocalDate.of(2026, 3, 29); // the clocks go forward in Zurich
        long midnight = d.atStartOfDay(zurich).toEpochSecond();
        List<Records.Steps> steps = Arrays.asList(new Records.Steps(midnight - 60, 60, 100, 70, 4), new Records.Steps(midnight + 60, 60, 200, 140, 8),
                new Records.Steps(midnight + 23 * 3600 - 60, 60, 300, 210, 12), new Records.Steps(midnight + 23 * 3600 + 60, 60, 400, 280, 16));
        TreeMap<LocalDate, Integer> per = WatchDays.stepsPerDay(steps, z);
        // the day has 23 hours: midnight + 23 h is the next day
        check("days: steps by the calendar day of their start, a clock change day of 23 hours", per.get(d) == 500 && per.get(d.minusDays(1)) == 100
                && per.get(d.plusDays(1)) == 400, per);
        check("days: distance per day", WatchDays.metresPerDay(steps, z).get(d) == 350);
        check("days: a missing day is NaN, a day with data its value", Double.isNaN(WatchDays.of(per, d.minusDays(5))) && WatchDays.of(per, d) == 500);
        // a trip: the same moment belongs to another day in another zone
        WatchDays.Zones trip = new WatchDays.Zones() {
            @Override
            public ZoneId at(double unix) {
                return unix < 2000000000L ? ZoneId.of("America/New_York") : zurich;
            }
        };
        check("days: the zone of the time decides the day (a trip)", WatchDays.day(midnight + 60, trip).equals(d.minusDays(1)));
        List<Object[]> rows = Arrays.asList(new Object[] {0.0, 100.0, "Europe/Zurich"}, new Object[] {200.0, 300.0, "America/New_York"});
        check("days: zones from the table, the later row between two, the newest after the last", "Europe/Zurich".equals(WatchDays.zoneIn(rows, 50))
                && "America/New_York".equals(WatchDays.zoneIn(rows, 150)) && "America/New_York".equals(WatchDays.zoneIn(rows, 999))
                && WatchDays.zoneIn(new ArrayList<Object[]>(), 1) == null && WatchDays.zoneIn(null, 1) == null);
        WatchDays.Zones fromRows = WatchDays.zones(Collections.singletonList(new Object[] {0.0, 1.0, "Not/AZone"}), zurich);
        check("days: zones without a table or with a bad id fall back to the phone's zone", WatchDays.zones(null, zurich).at(5).equals(zurich)
                && fromRows.at(0).equals(zurich) && WatchDays.zones(rows, zurich).at(150).equals(ZoneId.of("America/New_York")));
        check("days: the day starts at its midnight", WatchDays.dayStart(d, z) == midnight);
        List<Records.Workout> ws = Arrays.asList(new Records.Workout(d.atTime(18, 0).atZone(zurich).toEpochSecond(), 2100, 2, 5000, 5500, 380), new Records.Workout(midnight + 7 * 3600, 600, 6, 0, 3000, 90),
                new Records.Workout(midnight - 3600, 600, 1, 900, 600, 30));
        List<Records.Workout> on = WatchDays.workoutsOn(ws, d, z);
        check("days: the day's workouts, oldest first", on.size() == 2 && on.get(0).kind == 6 && on.get(1).kind == 2, on.size());
        String line = WatchDays.workoutLine(on.get(1), z);
        check("days: a workout's line", line.equals("Running at 18:00, 35 min, 5.5 km, 5000 steps, 380 kcal"), line);
        check("days: lengths and distances", WatchDays.duration(3900).equals("1 h 05 min") && WatchDays.distance(850).equals("850 m") && WatchDays.duration(59).equals("1 min"));
        List<Records.Heart> hr = Arrays.asList(new Records.Heart(midnight + 3600, 60), new Records.Heart(midnight - 1, 55), new Records.Heart(midnight + 600, 58));
        List<long[]> ho = WatchDays.heartOn(hr, d, z);
        check("days: the day's heart rates in time order", ho.size() == 2 && ho.get(0)[1] == 58 && ho.get(1)[1] == 60);

        // a night of three pieces with a gap, ending on the morning of d
        long bed = midnight - 3600;
        List<Records.Sleep> sl = new ArrayList<Records.Sleep>(Arrays.asList(new Records.Sleep(bed, 1800, Records.LIGHT), new Records.Sleep(bed + 1800, 1200, Records.DEEP),
                new Records.Sleep(bed + 3600, 900, Records.REM), new Records.Sleep(bed + 5400, 600, 9)));
        // a nap in the afternoon of d: its end is after 18:00? no, at 15:30; shorter than the night, so the night wins
        sl.add(new Records.Sleep(midnight + 14 * 3600, 1800, Records.LIGHT));
        WatchDays.Night n = WatchDays.nightFor(sl, d, z);
        check("days: the night joins pieces across a short gap", n != null && n.start == bed && n.end == bed + 6000, n == null ? null : n.end - n.start);
        check("days: minutes per stage", n.deepMin == 20 && n.lightMin == 30 && n.remMin == 15 && n.awakeMin == 0 && n.otherMin == 35 && n.asleepMin() == 65
                && n.inBedMin() == n.stages.length, n.deepMin + " " + n.lightMin);
        check("days: per minute stages in the app's digits, the gap and the unknown code as 0", n.stages.length == 100 && n.stages[0] == 2 && n.stages[30] == 1
                && n.stages[52] == 0 && n.stages[60] == 3 && n.stages[95] == 0, n.stages.length);
        check("days: no night on a day without sleep", WatchDays.nightFor(sl, d.plusDays(3), z) == null);
        check("days: stage codes", WatchDays.stage(Records.DEEP) == 1 && WatchDays.stage(Records.LIGHT) == 2 && WatchDays.stage(Records.REM) == 3 && WatchDays.stage(9) == 0);
        sleep251();
        // battery: the last reading of each day and the drop per day without the charge
        List<Records.Battery> bat = Arrays.asList(new Records.Battery(midnight + 7 * 3600, 90, 2, 0), new Records.Battery(midnight + 86400 + 7 * 3600, 86, 2, 0),
                new Records.Battery(midnight + 86400 + 19 * 3600, 100, 0, 0), new Records.Battery(midnight + 2 * 86400 + 7 * 3600, 98, 2, 0));
        TreeMap<LocalDate, Integer> bd = WatchDays.batteryPerDay(bat, z);
        check("days: the last battery reading of each day", bd.get(d) == 90 && bd.get(d.plusDays(1)) == 100 && bd.get(d.plusDays(2)) == 98, bd);
        double drop = WatchDays.dropPerDay(bat, 0);
        check("days: the drop per day leaves the charge out", Math.abs(drop - 3.0) < 1e-9, drop);
        check("days: too few readings for a drop", Double.isNaN(WatchDays.dropPerDay(bat.subList(0, 1), 0))
                && Double.isNaN(WatchDays.dropPerDay(Arrays.asList(bat.get(0), new Records.Battery(bat.get(0).t + 3600, 89, 2, 0)), 0)));
        check("days: the newest battery reading", WatchDays.newestBattery(bat).pct == 98 && WatchDays.newestBattery(new ArrayList<Records.Battery>()) == null);
    }

    // -------------------------------------------------------------------------------- day index

    /** One night's sleep, written out so two can be compared field by field. */
    static String nightText(WatchDays.Night n) {
        return n == null ? "none" : n.start + "-" + n.end + " " + Arrays.toString(n.stages) + " " + n.deepMin + "/" + n.lightMin + "/" + n.remMin + "/" + n.otherMin;
    }

    static String heartText(List<long[]> l) {
        StringBuilder b = new StringBuilder();
        for (long[] x : l) b.append(x[0]).append(':').append(x[1]).append(' ');
        return b.toString();
    }

    static String workoutText(List<Records.Workout> l) {
        StringBuilder b = new StringBuilder();
        for (Records.Workout w : l) b.append(System.identityHashCode(w)).append(' ');
        return b.toString();
    }

    /**
     * Synthetic watch rows (no real data): {@code days} days with a heart rate every 10 minutes, a steps and a moves row
     * every 15 minutes, a night of sleep pieces, two workouts and a few battery readings a day, in the order a merge of
     * syncs could leave them (some rows out of order, some times twice), and a trip: Zurich, then New York, then Tokyo.
     */
    static Object[] watchHistory(int days, long seed) {
        Random r = new Random(seed);
        long t0 = ZonedDateTime.of(2025, 3, 20, 0, 0, 0, 0, ZoneId.of("Europe/Zurich")).toEpochSecond();
        List<Records.Steps> st = new ArrayList<Records.Steps>();
        List<Records.Moves> mv = new ArrayList<Records.Moves>();
        List<Records.Heart> hr = new ArrayList<Records.Heart>();
        List<Records.Workout> wo = new ArrayList<Records.Workout>();
        List<Records.Sleep> sl = new ArrayList<Records.Sleep>();
        List<Records.Battery> bt = new ArrayList<Records.Battery>();
        for (int d = 0; d < days; d++) {
            long day = t0 + d * 86400L;
            for (long t = day; t < day + 86400; t += 600) hr.add(new Records.Heart(t + r.nextInt(60), 45 + r.nextInt(90)));
            if (d % 7 == 3) Collections.swap(hr, hr.size() - 1, hr.size() - 30);
            hr.add(new Records.Heart(day + 12 * 3600, 70 + r.nextInt(5)));
            for (long t = day; t < day + 86400; t += 900) {
                st.add(new Records.Steps(t, 900, r.nextInt(300), r.nextInt(250), r.nextInt(20)));
                mv.add(new Records.Moves(t, r.nextInt(40), r.nextInt(4), r.nextInt(3)));
            }
            wo.add(new Records.Workout(day + 18 * 3600 + r.nextInt(3600), 1800 + r.nextInt(3000), 2, r.nextInt(6000), r.nextInt(5000), r.nextInt(400)));
            wo.add(new Records.Workout(day + 7 * 3600 + r.nextInt(3600), 600, 6, 0, 0, 50));
            long bed = day + 22 * 3600 + r.nextInt(5400);
            int[] codes = {Records.LIGHT, Records.DEEP, Records.REM, 1};
            for (long t = bed; t < bed + 7 * 3600; t += 1200) sl.add(new Records.Sleep(t, 1200, codes[r.nextInt(4)]));
            for (int k = 0; k < 4; k++) bt.add(new Records.Battery(day + k * 6 * 3600 + r.nextInt(600), 100 - (d * 3 + k) % 90, 2, 0));
        }
        Collections.reverse(bt);
        Collections.swap(wo, 0, wo.size() - 1);
        double mid = t0 + days / 2 * 86400.0, late = t0 + (days - 10) * 86400.0;
        List<Object[]> zoneRows = Arrays.asList(new Object[] {(double) t0, mid, "Europe/Zurich"}, new Object[] {mid + 3600, late, "America/New_York"},
                new Object[] {late + 3600, late + 86400.0 * 30, "Asia/Tokyo"});
        return new Object[] {st, mv, hr, wo, sl, bt, WatchDays.zones(zoneRows, ZoneId.of("Europe/Zurich")), LocalDate.of(2025, 3, 19)};
    }

    /**
     * The Watch page's per day answers worked out once ({@code WatchDays.Index}) are exactly the ones the functions gave on
     * each tap before: every day of a synthetic history with a trip, every card's numbers, the same rows in the same order.
     */
    @SuppressWarnings("unchecked")
    static void dayIndex() {
        int days = 120;
        Object[] h = watchHistory(days, 7);
        List<Records.Steps> st = (List<Records.Steps>) h[0];
        List<Records.Moves> mv = (List<Records.Moves>) h[1];
        List<Records.Heart> hr = (List<Records.Heart>) h[2];
        List<Records.Workout> wo = (List<Records.Workout>) h[3];
        List<Records.Sleep> sl = (List<Records.Sleep>) h[4];
        List<Records.Battery> bt = (List<Records.Battery>) h[5];
        WatchDays.Zones z = (WatchDays.Zones) h[6];
        LocalDate first = (LocalDate) h[7];
        WatchDays.Index ix = new WatchDays.Index(st, mv, hr, wo, sl, bt, z);
        check("index: steps, distance, calories, climb and battery per day are the functions' maps", ix.steps.equals(WatchDays.stepsPerDay(st, z))
                && ix.metres.equals(WatchDays.metresPerDay(st, z)) && ix.kcal.equals(WatchDays.kcalPerDay(st, z))
                && ix.climb.equals(WatchDays.climbPerDay(mv, z)) && ix.battery.equals(WatchDays.batteryPerDay(bt, z)));
        check("index: the newest battery reading is the same row", ix.newestBattery == WatchDays.newestBattery(bt));
        int same = 0, withHeart = 0, withNight = 0, withWorkout = 0;
        for (int i = 0; i < days + 4; i++) {
            LocalDate d = first.plusDays(i);
            long upTo = WatchDays.dayStart(d.plusDays(1), z);
            boolean ok = heartText(ix.heartOn(d)).equals(heartText(WatchDays.heartOn(hr, d, z)))
                    && workoutText(ix.workoutsOn(d)).equals(workoutText(WatchDays.workoutsOn(wo, d, z)))
                    && nightText(ix.nightFor(d)).equals(nightText(WatchDays.nightFor(sl, d, z)))
                    && Double.compare(ix.dropPerDay(upTo - 7 * 86400L), WatchDays.dropPerDay(bt, upTo - 7 * 86400L)) == 0;
            if (ok) same++;
            else System.out.println("  index differs on " + d);
            if (!ix.heartOn(d).isEmpty()) withHeart++;
            if (ix.nightFor(d) != null) withNight++;
            if (!ix.workoutsOn(d).isEmpty()) withWorkout++;
        }
        check("index: heart rates, workouts, the night and the battery drop of every day are the same, in the same order", same == days + 4, same);
        check("index: the history really has heart rates, nights and workouts on most days (a test with data)", withHeart >= days && withNight >= days - 2 && withWorkout >= days, withHeart + " " + withNight + " " + withWorkout);
        // the lists handed out are copies: the page cannot change the index by accident
        LocalDate busy = first.plusDays(10);
        ix.heartOn(busy).clear();
        ix.workoutsOn(busy).clear();
        check("index: a day's lists are copies", !ix.heartOn(busy).isEmpty() && !ix.workoutsOn(busy).isEmpty());
        int refused = 0;
        for (java.util.SortedMap<LocalDate, Integer> m : java.util.Arrays.asList(ix.steps, ix.metres, ix.kcal, ix.climb, ix.battery)) {
            try { m.put(busy, 1); } catch (UnsupportedOperationException ex) { refused++; }
        }
        check("index: the per day maps are read only (shared while the page is open)", refused == 5, refused + " of 5");
        WatchDays.Index none = new WatchDays.Index(new ArrayList<Records.Steps>(), new ArrayList<Records.Moves>(), new ArrayList<Records.Heart>(),
                new ArrayList<Records.Workout>(), new ArrayList<Records.Sleep>(), new ArrayList<Records.Battery>(), z);
        check("index: no rows, empty answers as the functions give", none.steps.isEmpty() && none.newestBattery == null && none.heartOn(busy).isEmpty()
                && none.workoutsOn(busy).isEmpty() && none.nightFor(busy) == null && Double.isNaN(none.dropPerDay(0)));

        // the cost of a tap on another day: before, the functions over the whole history; now, a look up (one year of rows)
        Object[] y = watchHistory(365, 11);
        List<Records.Steps> yst = (List<Records.Steps>) y[0];
        List<Records.Moves> ymv = (List<Records.Moves>) y[1];
        List<Records.Heart> yhr = (List<Records.Heart>) y[2];
        List<Records.Workout> ywo = (List<Records.Workout>) y[3];
        List<Records.Sleep> ysl = (List<Records.Sleep>) y[4];
        List<Records.Battery> ybt = (List<Records.Battery>) y[5];
        WatchDays.Zones yz = (WatchDays.Zones) y[6];
        LocalDate yd = ((LocalDate) y[7]).plusDays(200);
        int taps = 5;
        long a = System.nanoTime();
        int sink = 0;
        for (int k = 0; k < taps; k++) {
            LocalDate d = yd.plusDays(k);
            sink += WatchDays.stepsPerDay(yst, yz).size() + WatchDays.metresPerDay(yst, yz).size() + WatchDays.kcalPerDay(yst, yz).size() + WatchDays.climbPerDay(ymv, yz).size()
                    + WatchDays.workoutsOn(ywo, d, yz).size() + WatchDays.heartOn(yhr, d, yz).size() + (WatchDays.nightFor(ysl, d, yz) == null ? 0 : 1)
                    + WatchDays.batteryPerDay(ybt, yz).size() + (WatchDays.newestBattery(ybt) == null ? 0 : 1) + (int) WatchDays.dropPerDay(ybt, 0);
        }
        long b = System.nanoTime();
        WatchDays.Index yix = new WatchDays.Index(yst, ymv, yhr, ywo, ysl, ybt, yz);
        long c = System.nanoTime();
        for (int k = 0; k < taps; k++) {
            LocalDate d = yd.plusDays(k);
            sink += yix.steps.size() + yix.metres.size() + yix.kcal.size() + yix.climb.size() + yix.workoutsOn(d).size() + yix.heartOn(d).size()
                    + (yix.nightFor(d) == null ? 0 : 1) + yix.battery.size() + (yix.newestBattery == null ? 0 : 1) + (int) yix.dropPerDay(0);
        }
        long e = System.nanoTime();
        System.out.println(String.format(Locale.US, "    index: one year (%d heart, %d steps rows): a tap took %.1f ms before, %.2f ms now; built once in %.1f ms on the loading thread (%d)",
                yhr.size(), yst.size(), (b - a) / 1e6 / taps, (e - c) / 1e6 / taps, (c - b) / 1e6, sink % 10));
        // only printed: a wall clock check can fail on a busy runner, the equality checks above prove the change
    }

    // -------------------------------------------------------------------------------------- due

    static long at(LocalDate d, int h, int m, ZoneId z) {
        return ZonedDateTime.of(d.atTime(h, m), z).toEpochSecond();
    }

    static void due() {
        ZoneId z = ZoneId.of("Europe/Zurich");
        LocalDate d = LocalDate.of(2026, 11, 3);
        check("due: by hand never", !WatchDue.due(at(d, 12, 0, z), 0, 0, 0, z) && WatchDue.lastSlot(at(d, 12, 0, z), 0, z) == 0);
        check("due: once a day, before 07:00 the slot of yesterday", WatchDue.lastSlot(at(d, 6, 0, z), 1, z) == at(d.minusDays(1), 7, 0, z));
        check("due: once a day at 07:00", WatchDue.lastSlot(at(d, 7, 0, z), 1, z) == at(d, 7, 0, z));
        long seven = at(d, 7, 0, z);
        check("due: the first run after 07:00 syncs", WatchDue.due(at(d, 8, 10, z), 1, at(d.minusDays(1), 8, 0, z), 0, z));
        check("due: synced after 07:00, nothing more today", !WatchDue.due(at(d, 11, 10, z), 1, at(d, 8, 10, z), at(d, 8, 10, z), z));
        check("due: a failed attempt after 07:00 waits 2.5 hours", !WatchDue.due(at(d, 9, 0, z), 1, 0, at(d, 8, 10, z), z)
                && WatchDue.due(at(d, 10, 45, z), 1, 0, at(d, 8, 10, z), z));
        check("due: an attempt before the slot does not hold it off", WatchDue.due(at(d, 7, 10, z), 1, 0, at(d, 6, 50, z), z));
        check("due: twice a day, the evening slot", WatchDue.lastSlot(at(d, 20, 0, z), 2, z) == at(d, 19, 0, z)
                && WatchDue.due(at(d, 20, 0, z), 2, at(d, 8, 0, z), at(d, 8, 0, z), z));
        check("due: 4 times a day across midnight", WatchDue.lastSlot(at(d, 0, 30, z), 4, z) == at(d.minusDays(1), 19, 0, z)
                && WatchDue.lastSlot(at(d, 1, 30, z), 4, z) == at(d, 1, 0, z));
        check("due: a last sync in the future (clock set back) does not hold it off", WatchDue.due(at(d, 8, 0, z), 1, seven + 86400 * 10, 0, z));
        // the clocks go forward at 02:00 on 29 March 2026: 01:00 exists, 07:00 is 07:00 local, one hour less after midnight
        LocalDate dst = LocalDate.of(2026, 3, 29);
        check("due: on a clock change day the slot is the clock time", WatchDue.lastSlot(at(dst, 8, 0, z), 1, z) == at(dst, 7, 0, z)
                && at(dst, 7, 0, z) - dst.atStartOfDay(z).toEpochSecond() == 6 * 3600);
        // a zone where 01:00 does not exist on its change day: moves on by the change
        ZoneId havana = ZoneId.of("America/Havana"); // changes at 00:00 to 01:00
        LocalDate hd = LocalDate.of(2026, 3, 8);
        long slot = WatchDue.lastSlot(at(hd, 12, 0, havana), 4, havana);
        check("due: every choice has a slot on any day", slot > 0, slot);
        check("due: choices", WatchDue.valid(0) && WatchDue.valid(4) && !WatchDue.valid(3) && WatchDue.hours(3).length == 0 && WatchDue.LABELS.length == WatchDue.PER_DAY.length);
        for (int k : WatchDue.PER_DAY) check("due: every choice has a plain line without dashes " + k, !WatchDue.explain(k).contains(" - ") && !WatchDue.explain(k).isEmpty());
    }

    // ------------------------------------------------------------------------------------- demo

    static void demo() {
        ZoneId z = ZoneId.of("Europe/Zurich");
        LocalDate today = LocalDate.of(2026, 11, 3);
        long now = at(today, 10, 0, z);
        List<WatchDemo.Msg> msgs = WatchDemo.history(today, 35, now, z, new Random(251));
        List<byte[]> bodies = new ArrayList<byte[]>();
        List<Long> caps = new ArrayList<Long>();
        Set<String> keys = new HashSet<String>();
        long newest = 0;
        for (WatchDemo.Msg m : msgs) {
            bodies.add(m.body);
            caps.add(m.captured);
            keys.add(m.session + "/" + m.seq);
            newest = Math.max(newest, m.captured);
        }
        check("demo: every message has its own key", keys.size() == msgs.size(), keys.size() + " of " + msgs.size());
        check("demo: nothing after now", newest <= now, newest - now);
        Records.Decoded d = Records.decode(bodies, caps);
        final ZoneId zz = z;
        WatchDays.Zones zones = new WatchDays.Zones() {
            @Override
            public ZoneId at(double unix) {
                return zz;
            }
        };
        TreeMap<LocalDate, Integer> steps = WatchDays.stepsPerDay(d.steps, zones);
        check("demo: steps on every day of five weeks, today so far too", steps.size() >= 35 && steps.containsKey(today) && steps.get(today.minusDays(1)) > 5000, steps.size());
        check("demo: workouts every third day", d.workouts.size() >= 10, d.workouts.size());
        check("demo: a night every morning", WatchDays.nightFor(d.sleep, today, zones) != null && WatchDays.nightFor(d.sleep, today.minusDays(10), zones) != null);
        check("demo: heart rate about every 30 minutes", d.heart.size() > 35 * 40, d.heart.size());
        double drop = WatchDays.dropPerDay(d.battery, now - 7 * 86400);
        check("demo: the battery drops about 3 % a day", drop > 2 && drop < 5, drop);
        check("demo: the made up watch's name", WatchDemo.NAME.equals(d.name));
        // the same seed gives the same demo
        List<WatchDemo.Msg> again = WatchDemo.history(today, 35, now, z, new Random(251));
        boolean same = again.size() == msgs.size();
        for (int i = 0; same && i < msgs.size(); i++) same = Arrays.equals(again.get(i).body, msgs.get(i).body);
        check("demo: the same every time", same);
    }

    // ------------------------------------------------------------------------- lost piece (review of dadbb71)

    /**
     * A made up watch whose activity answer comes in Bluetooth pieces through the {@link Frame.Assembler}, as the phone's
     * link puts them together: the last 3 bytes of the answer's first message and the first 2 of its second come in one
     * piece. The Assembler cannot use that piece, so both messages are lost on the way.
     */
    static final class PieceWatch extends FakeWatch {
        final Frame.Assembler as = new Frame.Assembler();
        final Deque<byte[]> handed = new ArrayDeque<byte[]>();
        boolean cut;

        @Override
        public byte[] next(long ms) throws IOException {
            if (handed.isEmpty()) {
                byte[] m = super.next(ms);
                if (m == null) return null;
                if (!cut && Frame.type(m) == Proto.ACTIVITY && inbox.peek() != null && Frame.type(inbox.peek()) == Proto.ACTIVITY) {
                    cut = true;
                    byte[] m2 = inbox.poll();
                    byte[] joined = new byte[5];
                    System.arraycopy(m, m.length - 3, joined, 0, 3);
                    System.arraycopy(m2, 0, joined, 3, 2);
                    hand(Arrays.copyOfRange(m, 0, m.length - 3));
                    hand(joined);
                    hand(Arrays.copyOfRange(m2, 2, m2.length));
                } else {
                    hand(m);
                }
            }
            return handed.poll();
        }

        void hand(byte[] piece) {
            handed.addAll(as.take(piece));
        }
    }

    /**
     * Review of dadbb71 (Should fix): an answer that lost a middle message on the way but still got its end part counted as
     * whole, so its start moved past records that were never stored. Records at 1000, 2000 and 3000 in three messages; the
     * first two are lost: the answer must count as cut off (its start stays), what came is stored, the session goes on.
     */
    static void lostPiece() throws Exception {
        PieceWatch w = new PieceWatch();
        List<byte[][]> recs = new ArrayList<byte[][]>();
        for (int i = 1; i <= 3; i++) recs.add(new byte[][] {WatchDemo.time(i * 1000), WatchDemo.duration(900), WatchDemo.steps(10 * i, 7)});
        List<byte[]> answer = WatchDemo.answer(Proto.ACTIVITY, recs, 1);
        w.answers.put(Proto.ACTIVITY, answer);
        check("lost piece: the made up answer is three messages, the second's rest starts without a start byte", answer.size() == 3 && (answer.get(1)[2] & 0xff) != Frame.START);
        Store st = new Store();
        Lines log = new Lines();
        Session.Result r = Session.run(w, plan(), new Gate(), st, log);
        check("lost piece: the activity answer counts as cut off", !r.done.contains(Session.ACTIVITY) && !r.activityDone, r.done);
        check("lost piece: the stored activity answer moves no start", Records.newestComplete(st.of(Proto.ACTIVITY)) == -1, Records.newestComplete(st.of(Proto.ACTIVITY)));
        java.io.ByteArrayOutputStream sent = new java.io.ByteArrayOutputStream(), kept = new java.io.ByteArrayOutputStream();
        for (byte[] m : answer) sent.write(m, 0, m.length);
        for (byte[] m : st.of(Proto.ACTIVITY)) kept.write(m, 0, m.length);
        check("lost piece: every byte of the answer is stored as it came, the damaged bytes too", Arrays.equals(sent.toByteArray(), kept.toByteArray()), st.of(Proto.ACTIVITY).size());
        check("lost piece: the session goes on, the movement and heart rate answers whole, sync done sent",
                r.ended == null && r.done.contains(Session.MOVEMENT) && r.done.contains(Session.HEART) && r.doneSent, r.ended);
        Records.Decoded d = new Records.Decoded();
        for (byte[] m : st.of(Proto.ACTIVITY)) Records.decode(m, 1, d);
        check("lost piece: the whole third message is decoded, the damaged bytes give no rows", d.steps.size() == 1 && d.steps.get(0).start == 3000, d.steps.size());
        boolean named = false, value = false;
        for (String l : log.lines) {
            named |= l.contains("lost on the way") && l.contains(Session.ACTIVITY);
            value |= l.contains("3000") || l.contains("2000");
        }
        check("lost piece: the log names it, never a value", named && !value, log.lines);
        check("lost piece: counted as damaged", r.damaged == 2 && r.cut.contains(Session.ACTIVITY) && r.cut.size() == 1, r.damaged);
        // stray bytes outside a data answer: stored without a request, every step done as before
        FakeWatch w2 = new FakeWatch();
        byte[] stray = {9, 9, 9};
        w2.answer(Proto.BATTERY, stray, WatchDemo.batteryReply(80, 2, 3900));
        Store st2 = new Store();
        r = Session.run(w2, plan(), new Gate(), st2, new Lines());
        check("lost piece: stray bytes during a simple step are stored under no request, the session is complete",
                r.ended == null && r.activityDone && r.heartDone && r.cut.isEmpty() && st2.of(-1).size() == 1 && Arrays.equals(st2.of(-1).get(0), stray), r.ended);
        // storing the damaged bytes fails: the session ends as with any message that could not be stored
        PieceWatch w3 = new PieceWatch();
        w3.answers.put(Proto.ACTIVITY, answer);
        Store st3 = new Store();
        st3.failAt = 5;
        r = Session.run(w3, plan(), new Gate(), st3, new Lines());
        check("lost piece: damaged bytes that cannot be stored end the session", Session.NOT_STORED.equals(r.ended) && !r.activityDone, r.ended);
    }

    /**
     * Review of 1e2e83a (Should fix): READ_PARTS is kept by hand next to the {@code case} labels of {@code Rec.part}, so the
     * source is read here and every {@code case Proto.X:} there must be in the list (the time and the end part, read in
     * {@code decode}, too). A new case without the list fails here instead of showing as "not decoded" in the Data check.
     */
    static void readPartsMatchTheDecoder() {
        String src;
        try {
            src = new String(java.nio.file.Files.readAllBytes(new java.io.File("app/src/main/java/app/openring/core/withings/Records.java").toPath()), "UTF-8");
        } catch (IOException e) {
            check("469: Records.java read for the READ_PARTS check", false, e);
            return;
        }
        List<String> cases = decoderCases(src);
        check("469: Rec.part's cases found in Records.java (the check reads them)", cases.size() >= 9, cases);
        check("469: every case Proto.X of Rec.part is in READ_PARTS", notListed(cases).isEmpty(), notListed(cases));
        Set<String> all = new HashSet<String>(cases);
        all.add("REC_TIME");
        all.add("END");
        check("469: READ_PARTS is those cases plus the time and the end part, nothing else", Records.READ_PARTS.length == all.size()
                && notListed(new ArrayList<String>(all)).isEmpty(), Records.READ_PARTS.length + " listed, " + all);
        check("469: the time and the end part are read in decode",
                src.contains("p.type == Proto.END") && src.contains("p.type == Proto.REC_TIME"));
        // the check itself: a new case that is not in the list is named
        String added = src.replace("                case Proto.REC_HEART_RATE:", "                case Proto.REC_WALK:\n                case Proto.REC_HEART_RATE:");
        check("469: a new case missing from READ_PARTS is caught", notListed(decoderCases(added)).equals(Collections.singletonList("REC_WALK")),
                notListed(decoderCases(added)));
    }

    /** The names X of every {@code case Proto.X:} in Rec.part of the source of Records.java. */
    static List<String> decoderCases(String src) {
        List<String> names = new ArrayList<String>();
        int from = src.indexOf("void part(Frame.Part p)");
        int to = from < 0 ? -1 : src.indexOf("default:", from);
        if (from < 0 || to < from) return names;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("case\\s+Proto\\.(\\w+)\\s*:").matcher(src.substring(from, to));
        while (m.find()) names.add(m.group(1));
        return names;
    }

    /** Those of {@code names} that are no Proto constant in READ_PARTS. */
    static List<String> notListed(List<String> names) {
        List<String> out = new ArrayList<String>();
        for (String n : names) {
            Integer v = protoConstant(n);
            if (v == null || !Records.reads(v)) out.add(n);
        }
        return out;
    }

    /** The value of a constant of Proto by its name, or null. */
    static Integer protoConstant(String name) {
        try {
            return Proto.class.getField(name).getInt(null);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /**
     * Review of dadbb71 (Could improve, Android code, so read from the source): a job's stop belongs to that job's call
     * (a static flag cleared at the start of each run lost a stop, and a job's stop ended a setup the person started), and
     * the full re decode after a new decoder runs before the ring lock is taken (a ring sync waits at most 15 s for it).
     */
    static void stopAndDecodeOutsideTheRingLock() throws Exception {
        String root = "app/src/main/java/app/openring/";
        String ws = new String(java.nio.file.Files.readAllBytes(new java.io.File(root + "ble/WatchSync.java").toPath()), "UTF-8");
        String job = new String(java.nio.file.Files.readAllBytes(new java.io.File(root + "sync/SyncJob.java").toPath()), "UTF-8");
        check("stop: no stop flag shared by every watch session", !ws.contains("static volatile boolean stopAsked") && !ws.contains("public static void stop()"));
        check("stop: the job hands its own ticket to the watch sync, which reads it", job.contains("WatchSync.run(SyncJob.this, t)") && !job.contains("WatchSync.stop()")
                && ws.contains("stop != null && stop.stopped()"));
        int run = ws.indexOf("static String run(final Context ctx, final int mode"), lock = ws.indexOf("ring.whileRingFree(", run), locked = ws.indexOf("private static String locked(");
        int decode = ws.indexOf("decodeStored(", run);
        check("decode: the stored messages are decoded before the ring lock is taken", run > 0 && decode > run && decode < lock, decode + " " + lock);
        int lockedEnd = ws.indexOf("static Session.Plan plan(", locked);
        check("decode: no full re decode while the ring lock is held", locked > 0 && lockedEnd > locked && !ws.substring(locked, lockedEnd).contains("ensureDecoded"));
    }

    // ------------------------------------------------------------------------------------- gate

    static void gate() throws Exception {
        final RingGate g = new RingGate();
        check("gate: nothing waits, no sync: the ring is not wanted", !g.ringWanted());
        g.syncs.incrementAndGet();
        check("gate: a ring sync counted: wanted", g.ringWanted());
        g.syncs.decrementAndGet();
        check("gate: the watch takes the ring lock without waiting", g.takeIfFree());
        final java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        Thread ring = new Thread(new Runnable() {
            @Override
            public void run() {
                started.countDown();
                try {
                    if (g.op.tryLock(5, java.util.concurrent.TimeUnit.SECONDS)) g.op.unlock();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        ring.start();
        started.await();
        long until = System.currentTimeMillis() + 3000;
        while (!g.ringWanted() && System.currentTimeMillis() < until) Thread.sleep(10);
        check("gate: a ring task waiting for the lock is seen at once", g.ringWanted());
        g.op.unlock();
        ring.join(5000);
        check("gate: once the watch gave the lock back the ring task got it", !ring.isAlive() && !g.ringWanted());
        check("gate: one watch sync at a time", g.watch.tryLock() && !otherThreadGets(g.watch));
        g.watch.unlock();
    }

    static boolean otherThreadGets(final java.util.concurrent.locks.ReentrantLock l) throws InterruptedException {
        final boolean[] got = {false};
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                got[0] = l.tryLock();
                if (got[0]) l.unlock();
            }
        });
        t.start();
        t.join();
        return got[0];
    }

    // ------------------------------------------------------------------- main device (one set of numbers)

    static final ZoneId MD_ZONE = ZoneId.of("Europe/Zurich");
    static final LocalDate MD_DAY = LocalDate.of(2026, 6, 10);

    static double mdFrom(LocalDate d, ZoneId z) {
        return d.atStartOfDay(z).toEpochSecond();
    }

    static double mdAt(LocalDate d, double hours, ZoneId z) {
        return d.atStartOfDay(z).toEpochSecond() + hours * 3600;
    }

    /** A ring worn the whole day (movement 1.3 every quarter hour, a heart rate point in each) except from {@code offFrom} to {@code offTo} hours. */
    static MainDevice.Ring mdRing(LocalDate d, ZoneId z, double offFrom, double offTo, double steps) {
        MainDevice.Ring r = new MainDevice.Ring();
        r.steps = steps;
        r.metres = app.openring.core.analysis.Wellness.stepsToMeters(steps);
        double from = mdFrom(d, z), to = mdFrom(d.plusDays(1), z);
        for (double t = from; t < to; t += 900) {
            double h = (t - from) / 3600;
            if (h >= offFrom && h < offTo) continue;
            int q = MainDevice.clockQuarter(t, z);
            r.met[q] = h >= 12 && h < 13 ? 3.0 : 1.3;
            r.hr.add(t + 450, 60 + (int) h);
        }
        return r;
    }

    /** A watch worn the whole day except from {@code offFrom} to {@code offTo} hours: 100 steps (72 m) a quarter hour, heart rate every 30 minutes. */
    static MainDevice.Watch mdWatch(LocalDate d, ZoneId z, double offFrom, double offTo) {
        MainDevice.Watch w = new MainDevice.Watch();
        double from = mdFrom(d, z), to = mdFrom(d.plusDays(1), z);
        for (double t = from; t < to; t += 900) {
            double h = (t - from) / 3600;
            if (h >= offFrom && h < offTo) continue;
            w.steps.add(new Records.Steps((long) t, 900, 100, 72, 4));
            if (((long) (t - from)) % 1800 == 0) w.heart.add(new Records.Heart((long) t, 70));
        }
        return w;
    }

    static boolean sameTs(app.openring.core.analysis.TS a, app.openring.core.analysis.TS b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (Double.doubleToLongBits(a.t(i)) != Double.doubleToLongBits(b.t(i)) || Double.doubleToLongBits(a.v(i)) != Double.doubleToLongBits(b.v(i))) return false;
        }
        return true;
    }

    static boolean bits(double a, double b) {
        return Double.doubleToLongBits(a) == Double.doubleToLongBits(b);
    }

    static boolean plain(String t) {
        return t == null || !t.contains(" - ") && !t.contains("–") && !t.contains("—") && !t.contains("--");
    }

    // ------------------------------------------------------------------- phone steps, phase 2 (issue #329)

    /** A day counted by this phone for the badges: worn 15 hours, ended, with {@code steps} and the step goal {@code goal}. */
    static app.openring.core.analysis.Badges.Day phoneDay(LocalDate d, double steps, double goal) {
        app.openring.core.analysis.Badges.Day b = new app.openring.core.analysis.Badges.Day(d);
        b.steps = steps;
        b.coveredMin = 900;
        b.restMin = 0;
        b.stepGoal = goal;
        b.with = "this phone";
        return b;
    }

    static List<app.openring.core.analysis.Badges.Badge> goals(List<app.openring.core.analysis.Badges.Day> days, LocalDate today) {
        List<app.openring.core.analysis.Badges.Badge> out = new ArrayList<app.openring.core.analysis.Badges.Badge>();
        for (app.openring.core.analysis.Badges.Badge b : app.openring.core.analysis.Badges.of(days, today)) {
            if (b.kind == app.openring.core.analysis.Badges.GOAL) out.add(b);
        }
        return out;
    }

    static void phonePhase2_329() {
        Locale was = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            phonePhase2Checks329();
            review467();
            review467second();
        } finally {
            Locale.setDefault(was);
        }
    }

    /** The independent review of #467: full days in the average, one kind of goal per count, the phone's grouping, texts. */
    static void review467() {
        LocalDate today = LocalDate.of(2026, 11, 24);
        check("#467 review: the calorie average ends yesterday while today runs, at the shown day once it has ended",
                app.openring.core.StepCalories.weekEnd(today, today).equals(today.minusDays(1))
                && app.openring.core.StepCalories.weekEnd(today.minusDays(3), today).equals(today.minusDays(3))
                && app.openring.core.StepCalories.weekEnd(today.plusDays(1), today).equals(today.minusDays(1)));
        // 8 days of steps, the last one today and still running: the average of the 7 full days never sees today's part day
        double[] byDay = {6000, 7000, 8000, 9000, 10000, 11000, 12000, 500};
        LocalDate first = today.minusDays(7);
        LocalDate end = app.openring.core.StepCalories.weekEnd(today, today);
        double[] seven = new double[7];
        for (int i = 0; i < 7; i++) seven[i] = byDay[(int) (end.minusDays(6 - i).toEpochDay() - first.toEpochDay())];
        double full = app.openring.core.StepCalories.dailyMean(seven, 72);
        byDay[7] = 4000; // later in the day
        for (int i = 0; i < 7; i++) seven[i] = byDay[(int) (end.minusDays(6 - i).toEpochDay() - first.toEpochDay())];
        check("#467 review: a part day leaves the 7 day average alone (9,000 steps a day, 247 kcal at 72 kg)", Math.abs(full
                - app.openring.core.StepCalories.kcal(9000, 72)) < 1e-9 && app.openring.core.StepCalories.dailyMean(seven, 72) == full
                && "Last 7 full days (days with steps): about 250 kcal a day from walking.".equals(app.openring.core.StepCalories.week(full, today, today)),
                full + " " + app.openring.core.StepCalories.week(full, today, today));
        String usual = app.openring.core.StepCalories.about(72, false);
        check("#467 review: without an entered weight the line says it is the usual one and where to set yours",
                usual.contains("the usual weight of 72 kg (set yours in Settings, Profile and goals)") && !usual.contains("your weight of")
                && app.openring.core.StepCalories.about(64, true).equals(app.openring.core.StepCalories.about(64)) && plain(usual), usual);

        // ring days with the ring's target, then the phone's days with the step goal (the ring was removed): never one count
        LocalDate d0 = LocalDate.of(2026, 9, 1);
        List<app.openring.core.analysis.Badges.Day> mixed = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 3; i++) {
            app.openring.core.analysis.Badges.Day b = phoneDay(d0.plusDays(i), 5000, Double.NaN);
            b.activeKcal = 500;
            b.targetKcal = 400;
            b.with = "the ring";
            mixed.add(b);
        }
        for (int i = 3; i < 5; i++) mixed.add(phoneDay(d0.plusDays(i), 9000, 8000));
        check("#467 review: 3 ring goal days and 2 step goal days are no 4 of 7", goals(mixed, d0.plusDays(30)).isEmpty(), goals(mixed, d0.plusDays(30)));
        mixed.add(phoneDay(d0.plusDays(5), 9000, 8000));
        mixed.add(phoneDay(d0.plusDays(6), 9000, 8000));
        List<app.openring.core.analysis.Badges.Badge> g = goals(mixed, d0.plusDays(30));
        check("#467 review: the 4th step goal day earns it, counting only step goal days", g.size() == 1 && g.get(0).date.equals(d0.plusDays(6))
                && g.get(0).count == 4 && g.get(0).text.startsWith("Step goal reached on 4 of the last 7 days"), g);
        List<app.openring.core.analysis.Badges.Day> after = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 7; i++) {
            app.openring.core.analysis.Badges.Day b = phoneDay(d0.plusDays(i), 5000, Double.NaN);
            b.activeKcal = 300;
            b.targetKcal = 400;
            b.with = "the ring";
            after.add(b);
        }
        after.add(phoneDay(d0.plusDays(7), 9000, 8000));
        check("#467 review: 7 ring days without the ring's goal do not make the first step goal day an \"after 7 days without\"",
                goals(after, d0.plusDays(30)).isEmpty(), goals(after, d0.plusDays(30)));
        // the phone's grouping in the badge's text
        List<app.openring.core.analysis.Badges.Day> four = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 4; i++) four.add(phoneDay(d0.plusDays(i), 9000, 8000));
        Locale was = Locale.getDefault();
        String de;
        try {
            Locale.setDefault(Locale.GERMANY);
            de = goals(four, d0.plusDays(30)).get(0).text;
        } finally {
            Locale.setDefault(was);
        }
        check("#467 review: the badge's steps with the phone's grouping", de.contains("9.000 of 8.000 steps with this phone"), de);
        String goalPhone = app.openring.ui.Explain.badge(app.openring.core.analysis.Badges.GOAL, MainDevice.PHONE);
        check("#467 review: Goal reached says plainly when a day counts, and that a new goal counts for earlier days",
                goalPhone.contains("Your step goal is set in Settings, Phone.") && goalPhone.endsWith("A new step goal also counts for earlier days.")
                && !goalPhone.contains("stands in"), goalPhone);
        String w = app.openring.ui.Explain.badgesWait(0, MainDevice.PHONE, 3);
        check("#467 review: the waiting line names Above your usual", w.startsWith("Above your usual compares your steps with your own last 4 weeks")
                && w.contains("You have 3 days so far"), w);
    }

    /** The nightly code review of #467 (a09bbd7): the goal line's place, the left out volume, Goal reached once, a past day's week. */
    static void review467second() {
        String phone = app.openring.core.DeviceHistory.goalLine(8000, MainDevice.PHONE, Locale.US);
        String watch = app.openring.core.DeviceHistory.goalLine(10000, MainDevice.WATCH, Locale.US);
        check("#467 code review: the 7 day steps chart names where the goal is set, Settings, Phone with only the phone",
                "The line is your goal of 8,000 steps (Settings, Phone). ".equals(phone)
                && "The line is your goal of 10,000 steps (Settings, Watch). ".equals(watch) && plain(phone) && plain(watch), phone + " | " + watch);
        check("#467 code review: the goal line groups as the phone does",
                app.openring.core.DeviceHistory.goalLine(8000, MainDevice.PHONE, Locale.GERMANY).contains("8.000 steps"),
                app.openring.core.DeviceHistory.goalLine(8000, MainDevice.PHONE, Locale.GERMANY));
        String left = app.openring.core.DeviceScores.STEP_KCAL_LEFT_OUT;
        check("#467 code review: Training volume's reason no longer says the phone counts no calories",
                left.equals("Calories from walking are only a rough estimate, so the score leaves them out.") && !left.contains("no calories")
                && plain(left), left);
        for (int dev : new int[] {MainDevice.PHONE, MainDevice.WATCH}) {
            String g = app.openring.ui.Explain.badge(app.openring.core.analysis.Badges.GOAL, dev);
            check("#467 code review: Goal reached says the step goal rule once (device " + dev + ")", !g.contains("Days count when")
                    && g.indexOf("daily step goal") == g.lastIndexOf("daily step goal") && plain(g), g);
        }
        check("#467 code review: the watch's Goal reached says where its goal is set",
                app.openring.ui.Explain.badge(app.openring.core.analysis.Badges.GOAL, MainDevice.WATCH).contains("Your step goal is set in the watch setup."));
        LocalDate today = LocalDate.of(2026, 11, 24);
        String now = app.openring.core.StepCalories.week(187, today, today);
        String past = app.openring.core.StepCalories.week(187, today.minusDays(4), today);
        String ahead = app.openring.core.StepCalories.week(187, today.plusDays(1), today);
        check("#467 code review: a past day's line says its 7 days end at that day and count only days with steps",
                "7 days up to this day (days with steps): about 190 kcal a day from walking.".equals(past)
                && "Last 7 full days (days with steps): about 190 kcal a day from walking.".equals(now) && now.equals(ahead)
                && app.openring.core.StepCalories.week(Double.NaN, today.minusDays(4), today) == null && plain(past), past + " | " + now);
    }

    static void phonePhase2Checks329() {
        // ---- calories from steps: 0.5 kcal per kg and km, the distance the Activity tab shows (0.762 m a step)
        double k = app.openring.core.StepCalories.kcal(8000, 72);
        check("#329 phase 2 calories: 8,000 steps at 72 kg are 0.5 x 72 x 6.096 km = 219.5 kcal", Math.abs(k - 219.456) < 1e-9, k);
        check("#329 phase 2 calories: they grow with the steps and the weight, in proportion", Math.abs(app.openring.core.StepCalories.kcal(16000, 72) - 2 * k) < 1e-9
                && Math.abs(app.openring.core.StepCalories.kcal(8000, 144) - 2 * k) < 1e-9 && app.openring.core.StepCalories.kcal(0, 72) == 0);
        check("#329 phase 2 calories: none without steps or with a weight outside the profile's range (30 to 250 kg)",
                Double.isNaN(app.openring.core.StepCalories.kcal(Double.NaN, 72)) && Double.isNaN(app.openring.core.StepCalories.kcal(-1, 72))
                && Double.isNaN(app.openring.core.StepCalories.kcal(8000, 29)) && Double.isNaN(app.openring.core.StepCalories.kcal(8000, 251))
                && Double.isNaN(app.openring.core.StepCalories.kcal(8000, Double.NaN)) && !Double.isNaN(app.openring.core.StepCalories.kcal(8000, 30))
                && !Double.isNaN(app.openring.core.StepCalories.kcal(8000, 250)));
        check("#329 phase 2 calories: shown to the nearest 10 kcal, so they do not look exact", app.openring.core.StepCalories.shown(k) == 220
                && app.openring.core.StepCalories.shown(214.9) == 210 && app.openring.core.StepCalories.shown(0) == 0
                && Double.isNaN(app.openring.core.StepCalories.shown(Double.NaN)));
        double mean = app.openring.core.StepCalories.dailyMean(new double[] {Double.NaN, 8000, 4000}, 72);
        check("#329 phase 2 calories: the 7 day average leaves days without steps out", Math.abs(mean - (k + k / 2) / 2) < 1e-9
                && Double.isNaN(app.openring.core.StepCalories.dailyMean(new double[] {Double.NaN, Double.NaN}, 72))
                && Double.isNaN(app.openring.core.StepCalories.dailyMean(new double[0], 72)), mean);
        LocalDate wk = LocalDate.of(2026, 11, 24);
        check("#329 phase 2 calories: the week's line", "Last 7 full days (days with steps): about 190 kcal a day from walking.".equals(app.openring.core.StepCalories.week(187, wk, wk))
                && app.openring.core.StepCalories.week(Double.NaN, wk, wk) == null, app.openring.core.StepCalories.week(187, wk, wk));
        String about = app.openring.core.StepCalories.about(64);
        check("#329 phase 2 calories: the line names the rule, its source, the weight and the error", about.contains("0.5 kcal for each kg")
                && about.contains("American College of Sports Medicine") && about.contains("your weight of 64 kg") && about.contains("within about a quarter")
                && about.contains("Running") && about.contains("at rest"), about);
        check("#329 phase 2 calories: the error in the text is the constant", app.openring.core.StepCalories.ERROR == 0.25
                && app.openring.core.StepCalories.KCAL_PER_KG_KM == 0.5 && app.openring.core.StepCalories.ROUND_TO == 10);

        // ---- the lines to compare with the phone's own health app
        LocalDate tue = LocalDate.of(2026, 11, 17);
        double[] week = {5000, Double.NaN, 1, 8412, 10050, 7000, 3120};
        String[] lines = app.openring.core.StepCalories.compareLines(week, tue, tue, Locale.US);
        check("#329 phase 2 compare: newest first, today so far, then each day with its date", lines.length == 7 && "Today so far: 3,120 steps".equals(lines[0])
                && "Mon 16 Nov: 7,000 steps".equals(lines[1]) && "Sat 14 Nov: 8,412 steps".equals(lines[3]) && "Fri 13 Nov: 1 step".equals(lines[4])
                && "Thu 12 Nov: no steps counted".equals(lines[5]) && "Wed 11 Nov: 5,000 steps".equals(lines[6]), Arrays.toString(lines));
        String[] past = app.openring.core.StepCalories.compareLines(week, tue, tue.plusDays(3), Locale.US);
        check("#329 phase 2 compare: a past week has no today", "Tue 17 Nov: 3,120 steps".equals(past[0]), past[0]);
        String de = app.openring.core.StepCalories.compareLines(new double[] {12345}, tue, tue, Locale.GERMANY)[0];
        check("#329 phase 2 compare: the phone's grouping", "Today so far: 12.345 steps".equals(de), de);
        boolean plainTexts = true;
        for (String t : app.openring.core.StepCalories.texts()) plainTexts &= plain(t) && t.length() > 0;
        check("#329 phase 2 texts are plain (no dashes as punctuation)", plainTexts);
        check("#329 phase 2 step goal chip read out", "10,000 steps, picked".equals(app.openring.core.StepCalories.goalChip(10000, true))
                && "6,000 steps, tap to pick".equals(app.openring.core.StepCalories.goalChip(6000, false)));

        // ---- Goal reached without a ring: the step goal stands in for the calorie target
        LocalDate d0 = LocalDate.of(2026, 10, 1), today = d0.plusDays(40);
        List<app.openring.core.analysis.Badges.Day> four = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 4; i++) four.add(phoneDay(d0.plusDays(i), 9000, 8000));
        List<app.openring.core.analysis.Badges.Badge> g = goals(four, today);
        check("#329 phase 2 badges: 4 of 7 days at the step goal earn Goal reached, with the steps in its text", g.size() == 1 && g.get(0).date.equals(d0.plusDays(3))
                && g.get(0).value == 4 && g.get(0).usual == 8000 && g.get(0).count == 4
                && "Step goal reached on 4 of the last 7 days (this day 9,000 of 8,000 steps with this phone)".equals(g.get(0).text), g);
        List<app.openring.core.analysis.Badges.Day> after = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 7; i++) after.add(phoneDay(d0.plusDays(i), 5000, 8000));
        after.add(phoneDay(d0.plusDays(7), 8000, 8000));
        g = goals(after, today);
        check("#329 phase 2 badges: the first goal day after 7 without (the goal itself counts)", g.size() == 1 && g.get(0).date.equals(d0.plusDays(7))
                && g.get(0).count == 1 && "Step goal reached after 7 days without it: 8,000 of 8,000 steps with this phone".equals(g.get(0).text), g);
        List<app.openring.core.analysis.Badges.Day> noGoal = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 4; i++) noGoal.add(phoneDay(d0.plusDays(i), 9000, Double.NaN));
        check("#329 phase 2 badges: no step goal, no Goal reached (as before)", goals(noGoal, today).isEmpty());
        List<app.openring.core.analysis.Badges.Day> unworn = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 4; i++) unworn.add(phoneDay(d0.plusDays(i), 9000, 8000));
        unworn.get(1).coveredMin = 300;
        List<app.openring.core.analysis.Badges.Day> running = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 4; i++) running.add(phoneDay(d0.plusDays(i), 9000, 8000));
        running.get(3).running = true;
        List<app.openring.core.analysis.Badges.Day> left = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 4; i++) left.add(phoneDay(d0.plusDays(i), 9000, 8000));
        left.get(2).leftOut = true;
        check("#329 phase 2 badges: a day counted under 12 hours, a running day or a left out day does not count",
                goals(unworn, today).isEmpty() && goals(running, today).isEmpty() && goals(left, today).isEmpty());
        List<app.openring.core.analysis.Badges.Day> below = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 4; i++) below.add(phoneDay(d0.plusDays(i), 7999, 8000));
        check("#329 phase 2 badges: one step under the goal is no goal day", goals(below, today).isEmpty());
        // a day with the ring's target goes by the ring's burn, whatever its steps and a step goal say
        List<app.openring.core.analysis.Badges.Day> ring = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 4; i++) {
            app.openring.core.analysis.Badges.Day b = phoneDay(d0.plusDays(i), 20000, 8000);
            b.activeKcal = 300;
            b.targetKcal = 400;
            b.with = "the ring";
            ring.add(b);
        }
        check("#329 phase 2 badges: the ring's target wins over the step goal (burn under it: no badge)", goals(ring, today).isEmpty());
        for (app.openring.core.analysis.Badges.Day b : ring) b.activeKcal = 450;
        g = goals(ring, today);
        check("#329 phase 2 badges: ... and the ring's text as before", g.size() == 1 && "Activity goal reached on 4 of the last 7 days (this day 450 of 400 kcal)"
                .equals(g.get(0).text) && g.get(0).usual == 400, g);
        check("#329 phase 2 badges: the days that count for the step badges", app.openring.core.analysis.Badges.stepDays(unworn) == 3
                && app.openring.core.analysis.Badges.stepDays(running) == 3 && app.openring.core.analysis.Badges.stepDays(four) == 4
                && app.openring.core.analysis.Badges.stepDays(new ArrayList<app.openring.core.analysis.Badges.Day>()) == 0);
        // a year: the chain (at most once in 7 days) holds with the step goal too
        List<app.openring.core.analysis.Badges.Day> year = new ArrayList<app.openring.core.analysis.Badges.Day>();
        for (int i = 0; i < 365; i++) year.add(phoneDay(d0.plusDays(i), i % 3 == 0 ? 6000 : 11000, 10000));
        g = goals(year, d0.plusDays(400));
        boolean apart = true;
        for (int i = 1; i < g.size(); i++) apart &= g.get(i).date.toEpochDay() - g.get(i - 1).date.toEpochDay() >= 7;
        check("#329 phase 2 badges: a year of step goal days, at most one Goal reached in 7 days", apart && g.size() >= 45 && g.size() <= 53, g.size());

        // ---- the Badges page's texts follow the device; the ring's stay exactly as they are
        boolean ringSame = true, watchSleep = true, phoneSleep = true, rules = true;
        for (int kind = 0; kind < app.openring.core.analysis.Badges.KINDS; kind++) {
            ringSame &= app.openring.ui.Explain.badge(kind).equals(app.openring.ui.Explain.badge(kind, -1))
                    && app.openring.ui.Explain.badgeRule(kind).equals(app.openring.ui.Explain.badgeRule(kind, -1));
            if (app.openring.core.analysis.Badges.fromNight(kind)) {
                watchSleep &= app.openring.ui.Explain.badge(kind, MainDevice.WATCH).equals(app.openring.ui.Explain.badge(kind));
                phoneSleep &= app.openring.ui.Explain.badge(kind, MainDevice.PHONE).equals(app.openring.ui.Explain.badge(kind) + " "
                        + app.openring.ui.Explain.BADGE_NEEDS_NIGHT);
            }
            for (int dev : new int[] {MainDevice.WATCH, MainDevice.PHONE}) {
                String r = app.openring.ui.Explain.badgeRule(kind, dev);
                rules &= plain(app.openring.ui.Explain.badge(kind, dev)) && r != null && Character.isUpperCase(r.charAt(0))
                        && !r.startsWith(app.openring.core.analysis.Badges.NAMES[kind]);
            }
        }
        check("#329 phase 2 badge texts: with a ring exactly as before", ringSame);
        check("#329 phase 2 badge texts: the watch has nights, its sleep badges read as the ring's", watchSleep);
        check("#329 phase 2 badge texts: with only the phone each sleep badge says it needs a ring or a watch", phoneSleep);
        check("#329 phase 2 badge texts: plain, each rule without its name in front", rules);
        String above = app.openring.ui.Explain.badge(app.openring.core.analysis.Badges.ABOVE_USUAL, MainDevice.PHONE);
        String goalPhone = app.openring.ui.Explain.badge(app.openring.core.analysis.Badges.GOAL, MainDevice.PHONE);
        String goalWatch = app.openring.ui.Explain.badge(app.openring.core.analysis.Badges.GOAL, MainDevice.WATCH);
        check("#329 phase 2 badge texts: steps and the goal as the phone and the watch count them", above.contains("days with this phone")
                && !above.contains("ring") && goalPhone.contains("daily step goal") && goalPhone.contains("Settings, Phone") && goalWatch.contains("watch setup")
                && app.openring.ui.Explain.badge(app.openring.core.analysis.Badges.ABOVE_USUAL, MainDevice.WATCH).contains("with the watch on"),
                above + " | " + goalPhone);
        check("#329 phase 2 badges wait: the ring's text as before, the watch counts its nights",
                app.openring.ui.Explain.badgesWait(5).equals(app.openring.ui.Explain.badgesWait(5, -1, 0))
                && app.openring.ui.Explain.badgesWait(5, MainDevice.WATCH, 0).contains("nights with your watch")
                && app.openring.ui.Explain.badgesWait(20, MainDevice.WATCH, 0) == null && app.openring.ui.Explain.badgesWait(20, -1, 0) == null);
        String w3 = app.openring.ui.Explain.badgesWait(0, MainDevice.PHONE, 3), w1 = app.openring.ui.Explain.badgesWait(40, MainDevice.PHONE, 1);
        check("#329 phase 2 badges wait: only the phone counts days with steps, never nights with the ring", w3.contains("You have 3 days so far")
                && w3.endsWith("Sleep badges need a ring or a watch.") && w1.contains("You have 1 day so far")
                && "Sleep badges need a ring or a watch.".equals(app.openring.ui.Explain.badgesWait(0, MainDevice.PHONE, 14)) && plain(w3), w3);
    }

    static void mainDevice() {
        ZoneId z = MD_ZONE;
        LocalDate day = MD_DAY;
        double from = mdFrom(day, z), to = mdFrom(day.plusDays(1), z);
        check("main device: a stored value that is no choice is the ring", MainDevice.valid(7) == MainDevice.RING && MainDevice.valid(-1) == MainDevice.RING
                && MainDevice.valid(MainDevice.WATCH) == MainDevice.WATCH);

        // ---- only a ring: its numbers exactly as stored, nothing named
        MainDevice.Ring ring = mdRing(day, z, 14, 16, 6543.0);
        ring.night = true;
        for (MainDevice.Watch none : new MainDevice.Watch[] {null, new MainDevice.Watch()}) {
            for (int main : new int[] {MainDevice.RING, MainDevice.WATCH}) {
                MainDevice.Day d = MainDevice.of(main, day, from, to, z, ring, none);
                check("main device: ring only gives the ring's steps, distance and line byte for byte (main " + main + ", watch " + (none == null ? "null" : "empty") + ")",
                        bits(d.steps, 6543.0) && bits(d.metres, ring.metres) && d.hr == ring.hr && d.fillSteps == 0 && d.stepFill.isEmpty() && d.hrFill.isEmpty()
                                && d.watchNight == null && d.workouts.isEmpty(), d.steps);
                check("main device: ring only names nothing", MainDevice.stepsLine(d, z, Locale.US) == null && MainDevice.heartLine(d, z) == null
                        && MainDevice.nightLine(d) == null && MainDevice.ringTooLine(d, 80) == null && (main == MainDevice.WATCH || MainDevice.stepsNote(d) == null)
                        && !d.filled(), MainDevice.nightLine(d));
            }
        }
        MainDevice.Ring nothing = new MainDevice.Ring();
        MainDevice.Day empty = MainDevice.of(MainDevice.RING, day, from, to, z, nothing, null);
        check("main device: a day without the ring's summary and without a watch has nothing to show", !empty.any() && Double.isNaN(empty.steps) && Double.isNaN(empty.metres));

        // ---- both, the ring worn all day: the ring's numbers, the watch only lists its workout
        MainDevice.Ring full = mdRing(day, z, 99, 99, 7000);
        MainDevice.Watch watch = mdWatch(day, z, 99, 99);
        watch.workouts.add(new Records.Workout((long) mdAt(day, 18, z), 1800, Records.RUN, 4000, 5000, 300));
        watch.workouts.add(new Records.Workout((long) mdAt(day, 7, z), 1200, 6, 0, 8000, 200));
        watch.workouts.add(new Records.Workout((long) mdAt(day, -2, z), 1200, 6, 0, 8000, 200));
        MainDevice.Day both = MainDevice.of(MainDevice.RING, day, from, to, z, full, watch);
        check("main device: ring main and worn all day: the ring's numbers byte for byte", bits(both.steps, 7000) && both.hr == full.hr && both.stepFill.isEmpty()
                && both.hrFill.isEmpty() && !both.whole, both.steps);
        check("main device: the watch's workouts of the day are listed, oldest first, the day before's not", both.workouts.size() == 2
                && both.workouts.get(0).start < both.workouts.get(1).start, both.workouts.size());

        // ---- ring main with a gap (charging 14:00 to 16:00): the watch fills it
        MainDevice.Day gap = MainDevice.of(MainDevice.RING, day, from, to, z, ring, watch);
        check("main device: the watch's steps in the ring's gap are added (8 quarter hours of 100)", bits(gap.fillSteps, 800) && bits(gap.steps, 6543 + 800)
                && bits(gap.metres, ring.metres + 8 * 72), gap.steps + " " + gap.fillSteps);
        check("main device: the steps' gap is one stretch, 14:00 to 16:00", gap.stepFill.size() == 1 && gap.stepFill.get(0)[0] == mdAt(day, 14, z)
                && gap.stepFill.get(0)[1] == mdAt(day, 16, z), gap.stepFill.size());
        int ringPts = ring.hr.size();
        check("main device: the watch's heart rate fills the gap, 4 readings every 30 minutes, the ring's points kept", gap.hr.size() == ringPts + 4
                && gap.hrFill.size() == 1 && gap.hrFill.get(0)[0] == mdAt(day, 14, z) && gap.hrFill.get(0)[1] == mdAt(day, 16, z), gap.hr.size());
        boolean ordered = true;
        for (int i = 1; i < gap.hr.size(); i++) ordered &= gap.hr.t(i) >= gap.hr.t(i - 1);
        check("main device: the joined line is in time order", ordered);
        String sl = MainDevice.stepsLine(gap, z, Locale.US);
        check("main device: the steps line names the watch, the count and the time", "Includes 800 steps from your watch, 14:00 to 16:00, when your ring was not worn.".equals(sl), sl);
        String hl = MainDevice.heartLine(gap, z);
        check("main device: the heart rate line names the watch and the time", "From your watch 14:00 to 16:00, when your ring was not worn.".equals(hl), hl);
        check("main device: the Steps tile says some came from the watch", "Estimated from your movement, some counted by your watch".equals(MainDevice.stepsNote(gap)));

        // ---- watch main, worn all day: the watch's numbers, nothing from the ring
        MainDevice.Day wm = MainDevice.of(MainDevice.WATCH, day, from, to, z, ring, watch);
        check("main device: watch main: its steps, distance and its own quarter hour line", bits(wm.steps, 96 * 100) && bits(wm.metres, 96 * 72)
                && wm.hr.size() == 48 && wm.fillSteps == 0 && wm.stepFill.isEmpty() && wm.hrFill.isEmpty(), wm.steps + " " + wm.hr.size());
        check("main device: watch main: the tile says counted by the watch", "Counted by your watch".equals(MainDevice.stepsNote(wm)) && MainDevice.stepsLine(wm, z, Locale.US) == null);

        // ---- watch main with a gap 11:00 to 15:00: the ring fills where the watch has no record within 30 minutes
        MainDevice.Watch wgap = mdWatch(day, z, 11, 15);
        MainDevice.Day wf = MainDevice.of(MainDevice.WATCH, day, from, to, z, full, wgap);
        // records up to the 10:45 one, which lasts to 11:00: worn up to 11:30 with its reach of 30 minutes; from 15:00 on, so worn from 14:30
        // ring estimate 11:45 to 14:30: 12:00 to 13:00 at movement 3.0 gives 105 steps a minute, the rest 1.3 gives none
        check("main device: watch main: the ring's estimate fills its gap, only quarter hours with enough movement count", bits(wf.fillSteps, 4 * 105 * 15)
                && bits(wf.steps, (96 - 16) * 100 + 4 * 105 * 15), wf.fillSteps + " " + wf.steps);
        check("main device: watch main: the gap is the stretch without the watch", wf.stepFill.size() == 1 && wf.stepFill.get(0)[0] == mdAt(day, 11.75, z)
                && wf.stepFill.get(0)[1] == mdAt(day, 14.5, z), wf.stepFill.isEmpty() ? null : MainDevice.clockRanges(wf.stepFill, z));
        check("main device: watch main: the ring's heart rate fills that stretch", wf.hrFill.size() == 1 && wf.hrFill.get(0)[0] == mdAt(day, 11.75, z), wf.hrFill.size());
        String wl = MainDevice.stepsLine(wf, z, Locale.US);
        check("main device: watch main: the line says about, from the ring", "Includes about 6,300 steps from your ring, 11:45 to 14:30, when your watch was not worn.".equals(wl), wl);
        check("main device: watch main: the tile says some are the ring's estimate", "Counted by your watch, some estimated by your ring".equals(MainDevice.stepsNote(wf)));
        check("main device: the ring's quarter hour steps follow its per minute rule", MainDevice.ringSlotSteps(7.5) == 150 * 15 && MainDevice.ringSlotSteps(2.5) == 105 * 15
                && MainDevice.ringSlotSteps(1.8) == 25 * 15 && MainDevice.ringSlotSteps(1.7) == 0 && MainDevice.ringSlotSteps(Double.NaN) == 0);
        // asleep in the ring's night: no estimate there
        MainDevice.Ring sleepy = mdRing(day, z, 99, 99, 7000);
        sleepy.sleeps.add(new double[] {mdAt(day, 11, z), mdAt(day, 15, z)});
        check("main device: watch main: no ring steps while the ring says asleep", MainDevice.of(MainDevice.WATCH, day, from, to, z, sleepy, wgap).fillSteps == 0);

        // ---- the whole day from the other device
        MainDevice.Day wo = MainDevice.of(MainDevice.RING, day, from, to, z, nothing, watch);
        check("main device: watch only: every step and heart rate is the watch's", wo.whole && bits(wo.steps, 96 * 100) && wo.hr.size() == 48 && wo.any(), wo.steps);
        String wol = MainDevice.stepsLine(wo, z, Locale.US);
        check("main device: watch only: the line says the ring has nothing", "From your watch: your ring has no data for this day.".equals(wol)
                && "From your watch: your ring has no data for this day.".equals(MainDevice.heartLine(wo, z)) && "Counted by your watch".equals(MainDevice.stepsNote(wo)), wol);
        MainDevice.Day ro = MainDevice.of(MainDevice.WATCH, day, from, to, z, full, mdWatch(day.minusDays(3), z, 99, 99));
        check("main device: watch main, the watch has nothing on this day: the ring's day as stored", ro.whole && bits(ro.steps, 7000) && ro.hr == full.hr
                && "From your ring: your watch has no data for this day.".equals(MainDevice.stepsLine(ro, z, Locale.US)), ro.steps);

        // ---- day borders: by the record's start, in the day's zone
        MainDevice.Watch edge = new MainDevice.Watch();
        edge.steps.add(new Records.Steps((long) (from - 600), 900, 50, 30, 1));   // 23:50 the day before
        edge.steps.add(new Records.Steps((long) (from + 300), 600, 40, 30, 1));   // 00:05
        edge.steps.add(new Records.Steps((long) (to - 300), 900, 30, 20, 1));     // 23:55
        edge.heart.add(new Records.Heart((long) to, 99));                         // the next midnight
        MainDevice.Day ed = MainDevice.of(MainDevice.RING, day, from, to, z, nothing, edge);
        check("main device: a record before midnight belongs to the day before, one at 23:55 to this day", bits(ed.steps, 70) && ed.hr.size() == 0, ed.steps);
        // the same instants in another zone fall on other days
        ZoneId ny = ZoneId.of("America/New_York");
        double nf = mdFrom(day, ny), nt = mdFrom(day.plusDays(1), ny);
        MainDevice.Day other = MainDevice.of(MainDevice.RING, day, nf, nt, ny, nothing, mdWatch(day, z, 99, 99));
        check("main device: in New York the Zurich day's records from 06:00 on fall on this day", bits(other.steps, (96 - 24) * 100), other.steps);

        // ---- clock change days: 100 and 92 quarter hours
        LocalDate back = LocalDate.of(2026, 10, 25), fwd = LocalDate.of(2026, 3, 29);
        for (LocalDate cd : new LocalDate[] {back, fwd}) {
            double cf = mdFrom(cd, z), ct = mdFrom(cd.plusDays(1), z);
            int n = MainDevice.slots(cf, ct);
            MainDevice.Watch cw = new MainDevice.Watch();
            for (double t = cf; t < ct; t += 900) cw.steps.add(new Records.Steps((long) t, 900, 10, 7, 0));
            MainDevice.Day cday = MainDevice.of(MainDevice.RING, cd, cf, ct, z, nothing, cw);
            check("main device: clock change " + cd + ": " + n + " quarter hours, every one filled once", n == (cd.equals(back) ? 100 : 92) && bits(cday.steps, n * 10)
                    && cday.whole, n + " " + cday.steps);
            MainDevice.Ring cr = mdRing(cd, z, 99, 99, 5000);
            check("main device: clock change " + cd + ": a ring worn all day leaves no gap", MainDevice.of(MainDevice.RING, cd, cf, ct, z, cr, cw).stepFill.isEmpty());
        }

        // ---- nights and switching the main device on the same data
        MainDevice.Watch nw = mdWatch(day, z, 99, 99);
        for (long t = (long) mdAt(day, -1, z); t < mdAt(day, 7, z); t += 1800) nw.sleep.add(new Records.Sleep(t, 1800, Records.LIGHT));
        MainDevice.Ring rn = mdRing(day, z, 99, 99, 7000);
        rn.night = true;
        MainDevice.Day r1 = MainDevice.of(MainDevice.RING, day, from, to, z, rn, nw), w1 = MainDevice.of(MainDevice.WATCH, day, from, to, z, rn, nw);
        check("main device: ring main with its own night: the ring's night is shown", r1.watchNight == null && !r1.nightFromOther() && MainDevice.nightLine(r1) == null);
        check("main device: watch main: the watch's night, and a line naming the ring's", w1.watchNight != null && w1.watchNight.lightMin == 8 * 60 && !w1.nightFromOther()
                && MainDevice.ringTooLine(w1, 81).contains("sleep score of 81") && MainDevice.ringTooLine(w1, Double.NaN).startsWith("Your ring also recorded this night."),
                MainDevice.ringTooLine(w1, 81));
        check("main device: switching changes only what is shown, the inputs stay", bits(rn.steps, 7000) && r1.steps != w1.steps && rn.hr.size() == 96);
        rn.night = false;
        MainDevice.Day r2 = MainDevice.of(MainDevice.RING, day, from, to, z, rn, nw);
        check("main device: ring main without a night: the watch's, with its line", r2.watchNight != null && r2.nightFromOther()
                && "From your watch: your ring has no night for this day.".equals(MainDevice.nightLine(r2)), MainDevice.nightLine(r2));
        rn.night = true;
        MainDevice.Watch nonight = mdWatch(day, z, 99, 99);
        MainDevice.Day w2 = MainDevice.of(MainDevice.WATCH, day, from, to, z, rn, nonight);
        check("main device: watch main without a watch night: the ring's night, with its line", w2.watchNight == null && w2.nightFromOther()
                && "From your ring: your watch has no night for this day.".equals(MainDevice.nightLine(w2)));

        // ---- texts
        List<double[]> two = new ArrayList<double[]>();
        two.add(new double[] {mdAt(day, 14, z), mdAt(day, 16, z)});
        two.add(new double[] {mdAt(day, 22.5, z), mdAt(day, 23, z)});
        check("main device: two stretches read 'and'", "14:00 to 16:00 and 22:30 to 23:00".equals(MainDevice.clockRanges(two, z)), MainDevice.clockRanges(two, z));
        two.add(0, new double[] {mdAt(day, 7, z), mdAt(day, 7.25, z)});
        check("main device: three read with a comma and 'and'", "07:00 to 07:15, 14:00 to 16:00 and 22:30 to 23:00".equals(MainDevice.clockRanges(two, z)));
        check("main device: the last stretch ends at midnight", "23:45 to 00:00".equals(MainDevice.clockRanges(MainDevice.ranges(new boolean[] {false, true}, to - 1800, to), z)));
        MainDevice.Day one = MainDevice.of(MainDevice.RING, day, from, to, z, mdRing(day, z, 14, 14.25, 100), mdWatch(day, z, 99, 99));
        check("main device: one step reads 'step'", MainDevice.stepsLine(one, z, Locale.US).startsWith("Includes 100 steps"));
        boolean ok = true;
        for (String t : new String[] {sl, hl, wl, wol, MainDevice.nightLine(r2), MainDevice.nightLine(w2), MainDevice.ringTooLine(w1, 81), MainDevice.stepsNote(wf),
            MainDevice.stepsNote(gap), app.openring.ui.Explain.MAIN_DEVICE, app.openring.ui.Explain.MAIN_FILLED, app.openring.ui.Explain.MAIN_WATCH_NIGHT}) ok &= plain(t);
        check("main device: every text is plain, no dash as punctuation", ok);
    }

    /** The main device rule's edges: a watch with only one kind of record, records outside the day, gaps without the other device. */
    static void mainDeviceEdges() {
        ZoneId z = MD_ZONE;
        LocalDate day = MD_DAY;
        double from = mdFrom(day, z), to = mdFrom(day.plusDays(1), z);
        MainDevice.Ring nothing = new MainDevice.Ring();
        // a watch with only heart rate, only sleep, only a workout: each counts as rows, each fills a day without the ring
        MainDevice.Watch hrOnly = new MainDevice.Watch();
        hrOnly.heart.add(new Records.Heart((long) mdAt(day, 10, z), 66));
        hrOnly.heart.add(new Records.Heart((long) mdAt(day, -1, z), 55));   // the day before
        hrOnly.heart.add(new Records.Heart((long) mdAt(day, 25, z), 55));   // the day after
        MainDevice.Day h = MainDevice.of(MainDevice.RING, day, from, to, z, nothing, hrOnly);
        check("edges: a watch with only heart rate fills only the line, steps stay empty", !hrOnly.isEmpty() && h.whole && Double.isNaN(h.steps) && h.hr.size() == 1
                && h.any() && h.filled() && MainDevice.stepsLine(h, z, Locale.US) == null && MainDevice.heartLine(h, z).startsWith("From your watch: "), h.hr.size());
        MainDevice.Day hw = MainDevice.of(MainDevice.WATCH, day, from, to, z, nothing, hrOnly);
        check("edges: watch main with only heart rate: no steps, its line", Double.isNaN(hw.steps) && hw.hr.size() == 1 && hw.fillSteps == 0 && !hw.whole
                && "Counted by your watch".equals(MainDevice.stepsNote(hw)), hw.steps);
        MainDevice.Watch sleepOnly = new MainDevice.Watch();
        sleepOnly.sleep.add(new Records.Sleep((long) mdAt(day, -1, z), 7 * 3600, Records.DEEP));
        MainDevice.Day so = MainDevice.of(MainDevice.RING, day, from, to, z, nothing, sleepOnly);
        check("edges: a watch with only a night: the night, nothing else", so.watchNight != null && so.whole && so.any() && Double.isNaN(so.steps) && so.hr.size() == 0
                && MainDevice.heartLine(so, z) == null && MainDevice.stepsLine(so, z, Locale.US) == null, so.watchNight);
        MainDevice.Watch wkOnly = new MainDevice.Watch();
        wkOnly.workouts.add(new Records.Workout((long) mdAt(day, 9, z), 600, Records.SWIM, 0, 500, 80));
        MainDevice.Day wk = MainDevice.of(MainDevice.WATCH, day, from, to, z, nothing, wkOnly);
        check("edges: a watch with only a workout: listed, no numbers", wk.workouts.size() == 1 && wk.any() && Double.isNaN(wk.steps) && !wk.filled(), wk.steps);
        MainDevice.Watch elsewhere = new MainDevice.Watch();
        elsewhere.workouts.add(new Records.Workout((long) mdAt(day, 30, z), 600, Records.SWIM, 0, 500, 80));
        elsewhere.sleep.add(new Records.Sleep((long) mdAt(day, 30, z), 600, Records.LIGHT));
        elsewhere.heart.add(new Records.Heart((long) mdAt(day, 30, z), 60));
        elsewhere.steps.add(new Records.Steps((long) mdAt(day, 30, z), 900, 10, 7, 0));
        MainDevice.Day el = MainDevice.of(MainDevice.RING, day, from, to, z, nothing, elsewhere);
        check("edges: watch rows only on another day: nothing shown, nothing named", !el.whole && !el.any() && !el.filled() && el.workouts.isEmpty(), el.steps);
        MainDevice.Ring ringFull = mdRing(day, z, 99, 99, 4000);
        MainDevice.Day elw = MainDevice.of(MainDevice.WATCH, day, from, to, z, ringFull, elsewhere);
        check("edges: watch main, its rows only on another day: the ring's day, named", elw.whole && bits(elw.steps, 4000) && elw.hr == ringFull.hr
                && MainDevice.stepsNote(elw) == null && "From your ring: your watch has no data for this day.".equals(MainDevice.heartLine(elw, z)), elw.steps);
        MainDevice.Day noRing = MainDevice.of(MainDevice.WATCH, day, from, to, z, nothing, elsewhere);
        check("edges: watch main, neither device on this day: nothing named", !noRing.whole && !noRing.any() && MainDevice.stepsLine(noRing, z, Locale.US) == null
                && MainDevice.heartLine(noRing, z) == null, noRing.steps);

        // the ring's line with a point outside the day and one without a value: neither marks a quarter hour worn
        MainDevice.Ring odd = new MainDevice.Ring();
        odd.steps = 0;
        odd.hr.add(from - 450, 70);
        odd.hr.add(from + 450, Double.NaN);
        odd.hr.add(to + 450, 70);
        MainDevice.Day od = MainDevice.of(MainDevice.RING, day, from, to, z, odd, mdWatch(day, z, 99, 99));
        check("edges: a ring point outside the day or without a value leaves the quarter hour to the watch", od.whole && bits(od.steps, 96 * 100), od.steps);
        MainDevice.Day odw = MainDevice.of(MainDevice.WATCH, day, from, to, z, odd, mdWatch(day, z, 0, 2));
        check("edges: watch main: those ring points fill nothing", odw.hrFill.isEmpty(), odw.hrFill.size());

        // a ring gap where the watch is off too: not named; the other gap is
        MainDevice.Ring twoGaps = mdRing(day, z, 14, 16, 5000);
        for (int q = 80; q < 84; q++) twoGaps.met[q] = Double.NaN;  // 20:00 to 21:00
        app.openring.core.analysis.TS keep = new app.openring.core.analysis.TS();
        for (int i = 0; i < twoGaps.hr.size(); i++) {
            double t = twoGaps.hr.t(i);
            if (t < mdAt(day, 20, z) || t >= mdAt(day, 21, z)) keep.add(t, twoGaps.hr.v(i));
        }
        twoGaps.hr = keep;
        MainDevice.Watch offEvening = mdWatch(day, z, 19.5, 21.5);
        MainDevice.Day tg = MainDevice.of(MainDevice.RING, day, from, to, z, twoGaps, offEvening);
        check("edges: a ring gap the watch did not cover either is not named", tg.stepFill.size() == 1 && tg.hrFill.size() == 1
                && "14:00 to 16:00".equals(MainDevice.clockRanges(tg.stepFill, z)), MainDevice.clockRanges(tg.stepFill, z));
        // watch main, its gap inside the ring's night or with the ring off as well
        MainDevice.Ring night = mdRing(day, z, 99, 99, 5000);
        night.sleeps.add(new double[] {mdAt(day, 12, z), mdAt(day, 12.5, z)});
        night.sleeps.add(new double[] {mdAt(day, 30, z), mdAt(day, 31, z)});
        MainDevice.Day ng = MainDevice.of(MainDevice.WATCH, day, from, to, z, night, mdWatch(day, z, 11, 15));
        check("edges: watch main: the ring's nap inside the gap gives no steps there", bits(ng.fillSteps, 2 * 105 * 15), ng.fillSteps);
        MainDevice.Ring bothOff = mdRing(day, z, 11, 15, 5000);
        MainDevice.Day bo = MainDevice.of(MainDevice.WATCH, day, from, to, z, bothOff, mdWatch(day, z, 11, 15));
        check("edges: watch main: where neither was worn nothing is filled", bo.fillSteps == 0 && bo.stepFill.isEmpty() && bo.hrFill.isEmpty(), bo.fillSteps);
        // watch main, the watch with heart rate only and the ring with movement in its gap: the ring's estimate alone
        MainDevice.Watch hrMorning = new MainDevice.Watch();
        for (double hh = 0; hh < 10; hh += 0.5) hrMorning.heart.add(new Records.Heart((long) mdAt(day, hh, z), 60));
        MainDevice.Day hm = MainDevice.of(MainDevice.WATCH, day, from, to, z, ringFull, hrMorning);
        check("edges: watch main without its steps: the ring's estimate is the day's steps", bits(hm.steps, hm.fillSteps) && hm.fillSteps == 4 * 105 * 15
                && bits(hm.metres, app.openring.core.analysis.Wellness.stepsToMeters(hm.fillSteps)), hm.steps);

        // one step, a night line with the watch main and no ring night
        MainDevice.Watch oneStep = new MainDevice.Watch();
        oneStep.steps.add(new Records.Steps((long) mdAt(day, 15, z), 900, 1, 1, 0));
        MainDevice.Day os = MainDevice.of(MainDevice.RING, day, from, to, z, mdRing(day, z, 14, 16, 3000), oneStep);
        check("edges: one step reads 'step'", "Includes 1 step from your watch, 14:00 to 16:00, when your ring was not worn.".equals(MainDevice.stepsLine(os, z, Locale.US)),
                MainDevice.stepsLine(os, z, Locale.US));
        MainDevice.Watch wn = new MainDevice.Watch();
        wn.sleep.add(new Records.Sleep((long) mdAt(day, -1, z), 7 * 3600, Records.REM));
        MainDevice.Ring noNight = mdRing(day, z, 99, 99, 3000);
        MainDevice.Day nn = MainDevice.of(MainDevice.WATCH, day, from, to, z, noNight, wn);
        check("edges: watch main, the ring without a night: no line about the ring's night", MainDevice.ringTooLine(nn, 70) == null && nn.watchNight != null
                && MainDevice.nightLine(nn) == null, MainDevice.ringTooLine(nn, 70));
        MainDevice.Day rn = MainDevice.of(MainDevice.RING, day, from, to, z, noNight, wn);
        check("edges: ring main: never the line about the ring's night", MainDevice.ringTooLine(rn, 70) == null && rn.nightFromOther() && rn.filled());
        MainDevice.Ring withNight = mdRing(day, z, 99, 99, 3000);
        withNight.night = true;
        MainDevice.Day wnn = MainDevice.of(MainDevice.WATCH, day, from, to, z, withNight, mdWatch(day, z, 99, 99));
        check("edges: watch main, no watch night: the ring's night named, no score line", MainDevice.ringTooLine(wnn, 70) == null && wnn.nightFromOther() && wnn.filled());
        check("edges: the devices' names", "your watch".equals(MainDevice.name(MainDevice.WATCH)) && "your ring".equals(MainDevice.name(MainDevice.RING)));
    }

    // ------------------------------------------------------------------- main device sources (issue #329, phase 1a)

    /**
     * What {@code MainDevice.of} gave before the sources (issue #329, phase 1a), taken from the old {@code ringMain} and
     * {@code watchMain} code (commit 4897c8c) on the cases of {@link #srcCases}: a fingerprint of every field and line of the
     * day (SHA-256, first 8 bytes), the steps and the filled steps. Never edit these to make a change pass.
     */
    static final String[] SRC_EXPECTED = {
        "ring gap, watch full / 0 = 3b129d7cd2560338 steps 7270.0 fill 727.0",
        "ring gap, watch full / 1 = c0099d75dda70b31 steps 8292.0 fill 0.0",
        "ring full, watch gap / 0 = 4b39a1c1279f9684 steps 7000.0 fill 0.0",
        "ring full, watch gap / 1 = 8e185703958aae90 steps 13172.0 fill 6300.0",
        "both full / 0 = 4b39a1c1279f9684 steps 7000.0 fill 0.0",
        "both full / 1 = c0099d75dda70b31 steps 8292.0 fill 0.0",
        "no ring, watch full / 0 = 5a6ba86523a2a434 steps 8292.0 fill 8292.0",
        "no ring, watch full / 1 = c0099d75dda70b31 steps 8292.0 fill 0.0",
        "ring full, watch elsewhere / 0 = acd2c8dd441efed0 steps 5000.0 fill 0.0",
        "ring full, watch elsewhere / 1 = 8039f46409f290fe steps 5000.0 fill 0.0",
        "two gaps / 0 = 0b2f51211513fac3 steps 5727.0 fill 727.0",
        "two gaps / 1 = 5435379fd05d3772 steps 7570.0 fill 0.0",
        "same gap / 0 = 834c56f4f2b5bd54 steps 5000.0 fill 0.0",
        "same gap / 1 = 0d18ab35400efc37 steps 6872.0 fill 0.0",
        "nights and workout / 0 = 077f852062745ac2 steps 7000.0 fill 0.0",
        "nights and workout / 1 = fa03833def504d58 steps 5881.0 fill 750.0",
        "ring only / 0 = cead221414d35f78 steps 6543.0 fill 0.0",
        "ring only / 1 = 9ecf581784ed5c62 steps 6543.0 fill 0.0",
        "heart only watch / 0 = 4430f54b090e0556 steps NaN fill 0.0",
        "heart only watch / 1 = 25629c0ad2f12e41 steps NaN fill 0.0",
        "odd ring points / 0 = 52e7c33663885819 steps 7570.0 fill 7570.0",
        "odd ring points / 1 = 85d528bef71d1440 steps 7570.0 fill 0.0",
        "no summary / 0 = 4606c240f9bd8ff0 steps 3439.0 fill 3439.0",
        "no summary / 1 = 4ec1a15c84969d08 steps 15621.0 fill 10800.0",
        "23 hour day / 0 = 0cb445d8b1719893 steps 4118.0 fill 1118.0",
        "23 hour day / 1 = 1895a85fbe431c01 steps 7928.0 fill 0.0",
        "25 hour day / 0 = aebeb098c1dd05e9 steps 4760.0 fill 1760.0",
        "25 hour day / 1 = 0abf12a20aedb4be steps 8292.0 fill 0.0",
        "nothing / 0 = c039674d3ec31ca7 steps NaN fill 0.0",
        "nothing / 1 = 4ff352036a5da7ed steps NaN fill 0.0"
    };

    static double srcAt(LocalDate d, double h) {
        return d.atStartOfDay(MD_ZONE).toEpochSecond() + h * 3600;
    }

    /** A ring worn all day except {@code offFrom} to {@code offTo} hours; brisk at noon, running 18:00 to 18:30, slow walking 8:00 to 9:00. */
    static MainDevice.Ring srcRing(LocalDate d, double offFrom, double offTo, double steps) {
        MainDevice.Ring r = new MainDevice.Ring();
        r.steps = steps;
        r.metres = app.openring.core.analysis.Wellness.stepsToMeters(steps);
        double from = srcAt(d, 0), to = d.plusDays(1).atStartOfDay(MD_ZONE).toEpochSecond();
        for (double t = from; t < to; t += 900) {
            double h = (t - from) / 3600;
            if (h >= offFrom && h < offTo) continue;
            int q = MainDevice.clockQuarter(t, MD_ZONE);
            r.met[q] = h >= 12 && h < 13 ? 3.0 : h >= 18 && h < 18.5 ? 7.5 : h >= 8 && h < 9 ? 1.9 : 1.3;
            r.hr.add(t + 450, 60 + (int) h);
        }
        return r;
    }

    /** A watch worn all day except {@code offFrom} to {@code offTo} hours, with uneven steps and distances and heart rate every 30 minutes. */
    static MainDevice.Watch srcWatch(LocalDate d, double offFrom, double offTo) {
        MainDevice.Watch w = new MainDevice.Watch();
        double from = srcAt(d, 0), to = d.plusDays(1).atStartOfDay(MD_ZONE).toEpochSecond();
        int i = 0;
        for (double t = from; t < to; t += 900) {
            double h = (t - from) / 3600;
            if (h >= offFrom && h < offTo) continue;
            w.steps.add(new Records.Steps((long) t + 60, 840, 37 + (i++ * 13) % 101, 21 + i % 50, 4));
            if (((long) (t - from)) % 1800 == 0) w.heart.add(new Records.Heart((long) t + 100, 60 + i % 30));
        }
        return w;
    }

    static String srcTs(app.openring.core.analysis.TS t) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < t.size(); i++) b.append(t.t(i)).append(':').append(t.v(i)).append(',');
        return b.append(']').toString();
    }

    static String srcRanges(List<double[]> l) {
        StringBuilder b = new StringBuilder("[");
        for (double[] r : l) b.append(r[0]).append('-').append(r[1]).append(',');
        return b.append(']').toString();
    }

    /** Every field and line of a day, as one text. */
    static String srcPrint(MainDevice.Day d) {
        return srcPrint(d, MainDevice.stepsNote(d));
    }

    /** As above with the Steps tile's note given (issue #370 changed only that note on the days it fixes). */
    static String srcPrint(MainDevice.Day d, String stepsNote) {
        ZoneId z = MD_ZONE;
        return d.main + "|" + d.steps + "|" + d.metres + "|" + d.fillSteps + "|" + srcRanges(d.stepFill) + "|" + srcTs(d.hr) + "|" + srcRanges(d.hrFill) + "|" + d.whole
                + "|" + (d.watchNight == null ? "-" : d.watchNight.start + "/" + d.watchNight.end + "/" + d.watchNight.asleepMin()) + "|" + d.ringNight + "|" + d.watchRows
                + "|" + d.workouts.size() + "|" + d.filled() + "|" + d.any() + "|" + d.nightFromOther() + "|" + d.other()
                + "|" + MainDevice.stepsLine(d, z, Locale.US) + "|" + MainDevice.heartLine(d, z) + "|" + MainDevice.nightLine(d) + "|" + MainDevice.ringTooLine(d, 80)
                + "|" + stepsNote;
    }

    static String srcSha(String s) throws Exception {
        byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 8; i++) b.append(String.format("%02x", h[i]));
        return b.toString();
    }

    /** The cases: {name, date, ring, watch}. */
    static List<Object[]> srcCases() {
        LocalDate day = LocalDate.of(2026, 6, 10), dst = LocalDate.of(2026, 3, 29), back = LocalDate.of(2026, 10, 25);
        List<Object[]> cases = new ArrayList<Object[]>();
        MainDevice.Ring sleepy = srcRing(day, 99, 99, 7000);
        sleepy.sleeps.add(new double[] {srcAt(day, -1), srcAt(day, 7)});
        sleepy.sleeps.add(new double[] {srcAt(day, 13), srcAt(day, 14)});
        sleepy.night = true;
        MainDevice.Watch wsleep = srcWatch(day, 0, 9);
        wsleep.sleep.add(new Records.Sleep((long) srcAt(day, -1.5), 3 * 3600, Records.DEEP));
        wsleep.sleep.add(new Records.Sleep((long) srcAt(day, 1.5), 4 * 3600, Records.LIGHT));
        wsleep.workouts.add(new Records.Workout((long) srcAt(day, 17), 1800, Records.SWIM, 0, 900, 120));
        MainDevice.Watch hrOnly = new MainDevice.Watch();
        hrOnly.heart.add(new Records.Heart((long) srcAt(day, 10), 66));
        hrOnly.heart.add(new Records.Heart((long) srcAt(day, 10.6), 71));
        MainDevice.Ring odd = new MainDevice.Ring();
        odd.steps = 0;
        odd.hr.add(srcAt(day, 0) - 450, 70);
        odd.hr.add(srcAt(day, 0) + 450, Double.NaN);
        odd.hr.add(srcAt(day, 24) + 450, 70);
        MainDevice.Ring noSummary = srcRing(day, 0, 12, Double.NaN);
        noSummary.metres = Double.NaN;
        cases.add(new Object[] {"ring gap, watch full", day, srcRing(day, 14, 16, 6543), srcWatch(day, 99, 99)});
        cases.add(new Object[] {"ring full, watch gap", day, srcRing(day, 99, 99, 7000), srcWatch(day, 11, 15)});
        cases.add(new Object[] {"both full", day, srcRing(day, 99, 99, 7000), srcWatch(day, 99, 99)});
        cases.add(new Object[] {"no ring, watch full", day, new MainDevice.Ring(), srcWatch(day, 99, 99)});
        cases.add(new Object[] {"ring full, watch elsewhere", day, srcRing(day, 99, 99, 5000), srcWatch(day.minusDays(3), 99, 99)});
        cases.add(new Object[] {"two gaps", day, srcRing(day, 14, 16, 5000), srcWatch(day, 19.5, 21.5)});
        cases.add(new Object[] {"same gap", day, srcRing(day, 11, 15, 5000), srcWatch(day, 11, 15)});
        cases.add(new Object[] {"nights and workout", day, sleepy, wsleep});
        cases.add(new Object[] {"ring only", day, srcRing(day, 14, 16, 6543), null});
        cases.add(new Object[] {"heart only watch", day, new MainDevice.Ring(), hrOnly});
        cases.add(new Object[] {"odd ring points", day, odd, srcWatch(day, 0, 2)});
        cases.add(new Object[] {"no summary", day, noSummary, srcWatch(day, 10, 20)});
        cases.add(new Object[] {"23 hour day", dst, srcRing(dst, 1, 4, 3000), srcWatch(dst, 99, 99)});
        cases.add(new Object[] {"25 hour day", back, srcRing(back, 20, 25, 3000), srcWatch(back, 2, 3)});
        cases.add(new Object[] {"nothing", day, new MainDevice.Ring(), new MainDevice.Watch()});
        return cases;
    }

    /** Issue #329, phase 1a: one source per device, one merge path, the same days as the old ring and watch paths. */
    static void mainDeviceSources() throws Exception {
        ZoneId z = MD_ZONE;
        List<String> got = new ArrayList<String>();
        boolean sameAsList = true, same370 = true;
        int fixed370Days = 0;
        for (Object[] c : srcCases()) {
            LocalDate d = (LocalDate) c[1];
            double from = d.atStartOfDay(z).toEpochSecond(), to = d.plusDays(1).atStartOfDay(z).toEpochSecond();
            MainDevice.Ring r = (MainDevice.Ring) c[2];
            MainDevice.Watch w = (MainDevice.Watch) c[3];
            String ringNote = null;
            for (int main : new int[] {MainDevice.RING, MainDevice.WATCH}) {
                MainDevice.Day x = MainDevice.of(main, d, from, to, z, r, w);
                if (main == MainDevice.RING) ringNote = MainDevice.stepsNote(x);
                // issue #370: watch main on a day without watch rows shows the ring's steps; only the tile's note changed (it named
                // the watch), so the fingerprint is taken with the old note and the new one must be the ring's own
                boolean fixed370 = main == MainDevice.WATCH && !x.watchRows && x.base == MainDevice.RING && !Double.isNaN(x.steps);
                if (fixed370) {
                    fixed370Days++;
                    same370 &= x.main == MainDevice.WATCH && (ringNote == null ? MainDevice.stepsNote(x) == null : ringNote.equals(MainDevice.stepsNote(x)));
                }
                got.add(c[0] + " / " + main + " = " + srcSha(fixed370 ? srcPrint(x, "Counted by your watch") : srcPrint(x)) + " steps " + x.steps + " fill " + x.fillSteps);
                // the list in the other order, through numbers() directly: the same numbers (night and workouts are of()'s)
                MainDevice.Day y = new MainDevice.Day();
                y.main = MainDevice.valid(main);
                y.watchRows = x.watchRows;
                List<MainDevice.Source> list = new ArrayList<MainDevice.Source>();
                list.add(MainDevice.watch(w == null ? new MainDevice.Watch() : w, from, to));
                list.add(MainDevice.ring(r, from, to, z));
                MainDevice.numbers(y, list, from, to);
                sameAsList &= bits(x.steps, y.steps) && bits(x.metres, y.metres) && bits(x.fillSteps, y.fillSteps) && x.whole == y.whole
                        && srcRanges(x.stepFill).equals(srcRanges(y.stepFill)) && srcRanges(x.hrFill).equals(srcRanges(y.hrFill)) && sameTs(x.hr, y.hr);
            }
        }
        check("#329 sources: as many days as before", got.size() == SRC_EXPECTED.length, got.size());
        for (int i = 0; i < Math.min(got.size(), SRC_EXPECTED.length); i++) {
            check("#329 sources: the same day as the old ring and watch paths: " + SRC_EXPECTED[i], SRC_EXPECTED[i].equals(got.get(i)), got.get(i));
        }
        check("#329 sources: the list in any order gives the same numbers", sameAsList);
        // "ring only / 1" is the one case of the list: watch main, no watch rows, the ring's steps
        check("#370 watch main, no watch rows: the tile's note is the ring's (as with the ring as main device), everything else as before",
                same370 && fixed370Days == 1, fixed370Days);

        // each source on its own
        LocalDate day = MD_DAY;
        double from = mdFrom(day, z), to = mdFrom(day.plusDays(1), z);
        MainDevice.Ring ring = srcRing(day, 14, 16, 6543);
        MainDevice.Source rs = MainDevice.ring(ring, from, to, z);
        int worn = 0;
        for (boolean b : rs.worn) if (b) worn++;
        check("#329 ring source: covers the day except its two hours off", rs.kind == MainDevice.RING && rs.present && worn == 96 - 8 && !rs.worn[56] && rs.worn[55] && rs.worn[64], worn);
        check("#329 ring source: its total is the day summary's, its parts are an estimate", bits(rs.steps, 6543) && rs.estimate && rs.line() == ring.hr, rs.steps);
        double lent = 0;
        for (double[] p : rs.parts) lent += p[1];
        check("#329 ring source: it lends noon (4 x 1575), running (2 x 2250) and slow walking (4 x 375)", rs.parts.size() == 10 && lent == 4 * 1575 + 2 * 2250 + 4 * 375, lent);
        MainDevice.Watch watch = srcWatch(day, 11, 15);
        MainDevice.Source ws = MainDevice.watch(watch, from, to);
        double sum = 0;
        for (Records.Steps s : watch.steps) sum += s.steps;
        check("#329 watch source: its total is the sum of its records, it lends each of them", ws.kind == MainDevice.WATCH && ws.present && !ws.estimate && bits(ws.steps, sum)
                && ws.parts.size() == watch.steps.size(), ws.steps);
        check("#329 watch source: its line is made from its readings", ws.line().size() > 0 && ws.heartIn(ws.worn).size() == 0, ws.line().size());
        MainDevice.Source empty = MainDevice.watch(new MainDevice.Watch(), from, to);
        check("#329 watch source without rows: absent, no total", !empty.present && Double.isNaN(empty.steps) && Double.isNaN(empty.metres) && empty.parts.isEmpty());

        // the list's rules
        MainDevice.Day d = new MainDevice.Day();
        boolean threw = false;
        try {
            MainDevice.numbers(d, Arrays.asList(rs, ws, MainDevice.watch(watch, from, to)), from, to);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("#329 sources: a second source of the same device is refused", threw);
        threw = false;
        try {
            MainDevice.numbers(d, Arrays.asList(ws), from, to);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("#329 sources: the main device must be in the list", threw);

        // the stored codes (phase 1b: the phone is a choice now; phase 1a only reserved 2 and read it as the ring)
        check("#329 codes: ring 0, watch 1, phone 2", MainDevice.RING == 0 && MainDevice.WATCH == 1 && MainDevice.PHONE == 2);
        check("#329b codes: the phone is a choice, a stored 2 stays 2, anything else unknown is the ring", MainDevice.valid(MainDevice.PHONE) == MainDevice.PHONE
                && MainDevice.known(MainDevice.PHONE) && MainDevice.known(MainDevice.RING) && MainDevice.known(MainDevice.WATCH) && !MainDevice.known(-1) && !MainDevice.known(7)
                && MainDevice.valid(7) == MainDevice.RING && MainDevice.valid(-1) == MainDevice.RING);
        check("#329b codes: Settings offers ring, watch and phone, in that order", Arrays.equals(MainDevice.choices(), new int[] {MainDevice.RING, MainDevice.WATCH, MainDevice.PHONE}));
        int[] mine = MainDevice.choices();
        mine[0] = 7;
        mine[1] = 8;
        mine[2] = 9;
        check("#329 codes: changing a copy changes neither the choices nor known()", Arrays.equals(MainDevice.choices(), new int[] {MainDevice.RING, MainDevice.WATCH, MainDevice.PHONE})
                && MainDevice.known(MainDevice.RING) && MainDevice.known(MainDevice.WATCH) && MainDevice.known(MainDevice.PHONE) && !MainDevice.known(7));
        Set<String> labels = new HashSet<String>();
        boolean labelled = true;
        for (int c : MainDevice.choices()) {
            String l = MainDevice.label(c);
            labelled &= l != null && !l.isEmpty() && plain(l) && labels.add(l);
        }
        check("#329 codes: every choice has its own label", labelled && labels.equals(new HashSet<String>(Arrays.asList("Ring", "Watch", "Phone"))), labels);
        check("#329 codes: the phone's label", "Phone".equals(MainDevice.label(MainDevice.PHONE)));
        // without the phone's data (of() with no phone source) a stored 2 is still the ring's day, as in phase 1a
        MainDevice.Day asPhone = MainDevice.of(MainDevice.PHONE, day, from, to, z, ring, srcWatch(day, 99, 99));
        MainDevice.Day asRing = MainDevice.of(MainDevice.RING, day, from, to, z, ring, srcWatch(day, 99, 99));
        check("#329 codes: a day asked for with 2 but no phone source is the ring's day", asPhone.main == MainDevice.RING && srcPrint(asPhone).equals(srcPrint(asRing)));
    }

    /** One phone interval {start, stop, steps} from clock hours of {@code d} in MD_ZONE. */
    static double[] ph(LocalDate d, double fromH, double toH, double steps) {
        return new double[] {srcAt(d, fromH), srcAt(d, toH), steps};
    }

    /** The phone's share of {@code p} in the quarter hours {@code lo} to {@code hi} (excluded) of the day from {@code from}. */
    static double phoneShare(MainDevice.Phone p, double from, int lo, int hi) {
        double sum = 0;
        for (double[] i : p.intervals) sum += PhoneSteps.share(i[0], i[1], i[2], from + lo * 900, from + hi * 900);
        return sum;
    }

    /** Issue #329, phase 1b: the phone as a third source. Ring and watch results stay the same; the phone fills last. */
    static void mainDevicePhone329() throws Exception {
        ZoneId z = MD_ZONE;
        // an empty phone source changes nothing on any of the fingerprint days, with ring or watch as main device
        boolean same = true;
        for (Object[] c : srcCases()) {
            LocalDate d = (LocalDate) c[1];
            double from = d.atStartOfDay(z).toEpochSecond(), to = d.plusDays(1).atStartOfDay(z).toEpochSecond();
            for (int main : new int[] {MainDevice.RING, MainDevice.WATCH}) {
                String without = srcPrint(MainDevice.of(main, d, from, to, z, (MainDevice.Ring) c[2], (MainDevice.Watch) c[3]));
                String with = srcPrint(MainDevice.of(main, d, from, to, z, (MainDevice.Ring) c[2], (MainDevice.Watch) c[3], new MainDevice.Phone()));
                same &= without.equals(with);
                if (!without.equals(with)) System.out.println("  differs: " + c[0] + " / " + main + "\n    " + without + "\n    " + with);
            }
        }
        check("#329b phone: an empty phone leaves every ring and watch day exactly as it was", same);

        LocalDate day = MD_DAY;
        double from = mdFrom(day, z), to = mdFrom(day.plusDays(1), z);
        MainDevice.Phone phone = new MainDevice.Phone();
        phone.intervals.add(ph(day, 13, 14 + 2 / 60.0, 300));
        phone.intervals.add(ph(day, 14 + 2 / 60.0, 15 + 4 / 60.0, 412));
        phone.intervals.add(ph(day, 15 + 4 / 60.0, 17, 600));
        MainDevice.Source ps = MainDevice.phone(phone, from, to);
        int on = 0;
        for (boolean b : ps.worn) if (b) on++;
        check("#329b phone source: covers 13:00 to 17:00, its total is all its steps, an estimate without a day of its own", ps.kind == MainDevice.PHONE && ps.present
                && on == 16 && ps.worn[52] && !ps.worn[51] && ps.worn[67] && !ps.worn[68] && Math.abs(ps.steps - 1312) < 1e-6 && ps.estimate && !ps.ownDay && ps.rows
                && ps.line().size() == 0, on + " " + ps.steps);
        double lent = 0;
        for (double[] p : ps.parts) lent += p[1];
        check("#329b phone source: lends its steps spread over the quarter hours", ps.parts.size() == 16 && Math.abs(lent - 1312) < 1e-6, lent);
        MainDevice.Source none = MainDevice.phone(new MainDevice.Phone(), from, to);
        check("#329b phone source without intervals: absent, no total", !none.present && Double.isNaN(none.steps) && none.parts.isEmpty());

        // ring main, off 14:00 to 16:00, no watch: the phone fills exactly those quarter hours, spread evenly, about
        MainDevice.Ring ring = srcRing(day, 14, 16, 6543);
        MainDevice.Day r = MainDevice.of(MainDevice.RING, day, from, to, z, ring, null, phone);
        long want = Math.round(phoneShare(phone, from, 56, 64));
        check("#329b ring main: the phone fills only the two hours off the finger", r.main == MainDevice.RING && Math.round(r.phoneSteps()) == want
                && bits(r.steps, 6543 + (double) want) && r.fillSteps == 0 && r.stepFill.isEmpty() && r.fills.size() == 1, r.phoneSteps() + " " + want + " " + r.steps);
        check("#329b ring main: the existing line style names the phone", ("Includes about " + String.format(Locale.US, "%,d", want)
                + " steps from your phone, 14:00 to 16:00, when your ring was not worn.").equals(MainDevice.stepsLine(r, z, Locale.US)), MainDevice.stepsLine(r, z, Locale.US));
        check("#329b ring main: the tile says some came from the phone", "Estimated from your movement, some counted by your phone".equals(MainDevice.stepsNote(r)), MainDevice.stepsNote(r));
        check("#329b ring main: the phone has no heart rate, the ring's line stays", r.hr == ring.hr && r.hrFill.isEmpty() && MainDevice.heartLine(r, z) == null);
        check("#329b ring main: the evidence keeps the day's phone intervals", r.phone.size() == 3 && r.base == MainDevice.RING);

        // ring and watch: the watch fills the ring's gap first, the phone only where neither was worn
        MainDevice.Watch watch = srcWatch(day, 14.75, 15.25);
        MainDevice.Day rw = MainDevice.of(MainDevice.RING, day, from, to, z, ring, watch, phone);
        MainDevice.Day rwNo = MainDevice.of(MainDevice.RING, day, from, to, z, ring, watch);
        check("#329b ring and watch: the watch covers the gap, the phone adds nothing", rw.phoneSteps() == 0 && bits(rw.steps, rwNo.steps) && bits(rw.fillSteps, rwNo.fillSteps)
                && srcPrint(rw).equals(srcPrint(rwNo)), rw.phoneSteps());
        MainDevice.Watch away = srcWatch(day, 10, 20);
        MainDevice.Day ra = MainDevice.of(MainDevice.RING, day, from, to, z, ring, away, phone);
        check("#329b ring and watch both off: the phone fills that time", Math.round(ra.phoneSteps()) == want && ra.fillSteps == 0
                && bits(ra.steps, 6543 + (double) want), ra.phoneSteps());
        // the watch off for a part of the ring's gap only: the phone takes the rest (the watch's own 30 minute reach counts as worn)
        MainDevice.Watch part = srcWatch(day, 14, 15.5);
        MainDevice.Day rp = MainDevice.of(MainDevice.RING, day, from, to, z, ring, part, phone);
        boolean[] ww = MainDevice.watch(part, from, to).worn;
        double share = 0;
        for (int k = 56; k < 64; k++) if (!ww[k]) share += phoneShare(phone, from, k, k + 1);
        check("#329b ring and watch: the phone only where neither was worn", Math.round(rp.phoneSteps()) == Math.round(share) && share > 0 && rp.fillSteps > 0
                && rp.fills.size() == 2 && rp.fills.get(0).kind == MainDevice.WATCH && rp.fills.get(1).kind == MainDevice.PHONE, rp.phoneSteps() + " " + share);
        check("#329b ring and watch: one sentence per device, the phone's last", MainDevice.stepsLine(rp, z, Locale.US).contains("from your watch")
                && MainDevice.stepsLine(rp, z, Locale.US).indexOf("from your phone") > MainDevice.stepsLine(rp, z, Locale.US).indexOf("from your watch")
                && "Estimated from your movement, some counted by your watch and phone".equals(MainDevice.stepsNote(rp)), MainDevice.stepsLine(rp, z, Locale.US));
        // the list in any order gives the same numbers
        MainDevice.Day y = new MainDevice.Day();
        y.main = MainDevice.RING;
        y.watchRows = rp.watchRows;
        MainDevice.numbers(y, Arrays.asList(MainDevice.phone(phone, from, to), MainDevice.watch(part, from, to), MainDevice.ring(ring, from, to, z)), from, to);
        check("#329b sources: three in any order give the same numbers", bits(y.steps, rp.steps) && bits(y.metres, rp.metres) && bits(y.phoneSteps(), rp.phoneSteps())
                && srcRanges(y.stepFill).equals(srcRanges(rp.stepFill)) && sameTs(y.hr, rp.hr));

        // watch main, off 12:00 to 17:00: the ring fills first (its noon walk), the phone where the ring was not worn either
        MainDevice.Watch wOff = srcWatch(day, 12, 17);
        MainDevice.Ring rOff = srcRing(day, 14, 16, 6543);
        MainDevice.Day w = MainDevice.of(MainDevice.WATCH, day, from, to, z, rOff, wOff, phone);
        check("#329b watch main: ring fills, then the phone, and the tile says both", w.fillSteps > 0 && w.phoneSteps() > 0
                && "Counted by your watch, some estimated by your ring and some counted by your phone".equals(MainDevice.stepsNote(w)), MainDevice.stepsNote(w));

        // the phone as main device: its own day; the ring fills where the phone counted nothing, the heart rate is the ring's
        MainDevice.Phone daylong = new MainDevice.Phone();
        daylong.intervals.add(ph(day, 9, 12, 4000));
        daylong.intervals.add(ph(day, 13, 22, 5000));
        MainDevice.Day p = MainDevice.of(MainDevice.PHONE, day, from, to, z, ring, null, daylong);
        double ringLent = 0;
        boolean[] pw = MainDevice.phone(daylong, from, to).worn;
        for (double[] q : MainDevice.ring(ring, from, to, z).parts) if (!pw[(int) q[0]]) ringLent += q[1];
        check("#329b phone main: its own total, the ring's estimate only outside the phone's intervals", p.main == MainDevice.PHONE && p.base == MainDevice.PHONE
                && bits(p.steps, 9000 + Math.round(ringLent / 10.0) * 10.0) && p.otherKind == MainDevice.RING, p.steps + " " + ringLent);
        check("#329b phone main: the tile and the heart rate line", "Counted by your phone, some estimated by your ring".equals(MainDevice.stepsNote(p))
                && p.hr.size() == ring.hr.size() && "From your ring, your phone measures no heart rate.".equals(MainDevice.heartLine(p, z)), MainDevice.stepsNote(p) + " / " + MainDevice.heartLine(p, z));
        // the phone main with nothing on this day: the ring's own day as stored, named
        MainDevice.Day pe = MainDevice.of(MainDevice.PHONE, day, from, to, z, ring, null, new MainDevice.Phone());
        check("#329b phone main without steps today: the ring's day as stored, said so", pe.whole && pe.wholeFrom == MainDevice.RING && pe.base == MainDevice.RING
                && bits(pe.steps, 6543) && "From your ring: your phone has no data for this day.".equals(MainDevice.stepsLine(pe, z, Locale.US)) && MainDevice.stepsNote(pe) == null,
                MainDevice.stepsLine(pe, z, Locale.US));
        // a phone only person: steps from the phone, nothing named
        MainDevice.Day only = MainDevice.of(MainDevice.PHONE, day, from, to, z, new MainDevice.Ring(), null, daylong);
        check("#329b phone only: the phone's steps, no line, its tile", bits(only.steps, 9000) && MainDevice.stepsLine(only, z, Locale.US) == null
                && "Counted by your phone".equals(MainDevice.stepsNote(only)) && !only.whole && only.hr.size() == 0 && only.any(), only.steps);
        check("#329b phone only: the distance follows from the steps", bits(only.metres, app.openring.core.analysis.Wellness.stepsToMeters(9000)), only.metres);
        // a ring only day: the ring's whole day when the ring has nothing and the phone has steps
        MainDevice.Day off = MainDevice.of(MainDevice.RING, day, from, to, z, new MainDevice.Ring(), null, daylong);
        check("#329b ring main, ring not worn all day: the phone's day, named", off.whole && off.wholeFrom == MainDevice.PHONE && bits(off.steps, 9000)
                && "From your phone: your ring has no data for this day.".equals(MainDevice.stepsLine(off, z, Locale.US))
                && "Counted by your phone".equals(MainDevice.stepsNote(off)), MainDevice.stepsLine(off, z, Locale.US));

        // which device is main: the stored choice, else the default ring, watch, phone; a stored 2 without phone steps is the ring
        check("#329b main shown: nothing stored, the default by what is there", MainDevice.shown(-1, true, true, true) == MainDevice.RING
                && MainDevice.shown(-1, false, true, true) == MainDevice.WATCH && MainDevice.shown(-1, false, false, true) == MainDevice.PHONE
                && MainDevice.shown(-1, false, false, false) == MainDevice.RING);
        check("#329b main shown: a stored 2 is the phone while it counts steps, otherwise the ring", MainDevice.shown(2, true, true, true) == MainDevice.PHONE
                && MainDevice.shown(2, true, true, false) == MainDevice.RING && MainDevice.shown(2, false, false, false) == MainDevice.RING);
        check("#329b main shown: ring and watch stay as stored", MainDevice.shown(1, true, false, true) == MainDevice.WATCH && MainDevice.shown(0, false, true, true) == MainDevice.RING
                && MainDevice.shown(7, true, true, true) == MainDevice.RING);
        check("#329b chips: only the devices present, in order", Arrays.equals(MainDevice.present(true, false, true), new int[] {MainDevice.RING, MainDevice.PHONE})
                && Arrays.equals(MainDevice.present(false, false, true), new int[] {MainDevice.PHONE}) && MainDevice.present(false, false, false).length == 0
                && Arrays.equals(MainDevice.present(true, true, true), MainDevice.choices()));
        check("#329b main line: Phone (steps only)", "Phone (steps only)".equals(MainDevice.mainLine(MainDevice.PHONE)) && "Ring".equals(MainDevice.mainLine(MainDevice.RING))
                && "your phone".equals(MainDevice.name(MainDevice.PHONE)));
        boolean plainAll = true;
        for (String t : new String[] {MainDevice.stepsLine(r, z, Locale.US), MainDevice.stepsLine(rp, z, Locale.US), MainDevice.stepsNote(w), MainDevice.heartLine(p, z),
            MainDevice.stepsLine(pe, z, Locale.US), MainDevice.nightLine(p)}) plainAll &= plain(t);
        check("#329b texts: plain, no dashes", plainAll);
        // a 23 hour day: 92 quarter hours, the phone's interval over the clock change spread by real time
        LocalDate dst = LocalDate.of(2026, 3, 29);
        double f23 = dst.atStartOfDay(z).toEpochSecond(), t23 = dst.plusDays(1).atStartOfDay(z).toEpochSecond();
        MainDevice.Phone night = new MainDevice.Phone();
        night.intervals.add(new double[] {f23 - 3600, f23 + 3 * 3600, 400});
        MainDevice.Day d23 = MainDevice.of(MainDevice.PHONE, dst, f23, t23, z, new MainDevice.Ring(), null, night);
        check("#329b 23 hour day: three of the four hours fall into it", MainDevice.slots(f23, t23) == 92 && Math.abs(d23.steps - 300) < 1e-9, d23.steps);
    }

    // ------------------------------------------------------------- first real watch data (owner's report of 11 November)

    /**
     * Issue #251, the owner's first real data: the sleep codes (0 awake, 1 light, 2 deep, 3 REM), the night's minutes adding
     * up to the chart, the night's heart rate, steps per hour adding up to the day, distance in centimetres, and where the
     * next request starts. Made up records only.
     */
    static void sleep251() {
        ZoneId zurich = ZoneId.of("Europe/Zurich");
        WatchDays.Zones z = new WatchDays.Zones() {
            @Override
            public ZoneId at(double unix) {
                return zurich;
            }
        };
        LocalDate d = LocalDate.of(2026, 11, 10);
        long midnight = d.atStartOfDay(zurich).toEpochSecond(), bed = midnight - 2 * 3600;
        check("251 sleep codes: 0 awake, 1 light, 2 deep, 3 REM, as the app's digits", WatchDays.stage(0) == 4 && WatchDays.stage(1) == 2 && WatchDays.stage(2) == 1
                && WatchDays.stage(3) == 3 && WatchDays.stage(5) == 0 && Records.AWAKE == 0 && Records.LIGHT == 1);
        // a night mostly light (code 1), with deep, REM, a wake up and a gap without a record
        List<Records.Sleep> sl = Arrays.asList(new Records.Sleep(bed, 600, 0), new Records.Sleep(bed + 600, 3000, 1), new Records.Sleep(bed + 3600, 1800, 2),
                new Records.Sleep(bed + 5400, 1200, 1), new Records.Sleep(bed + 6600, 300, 0), new Records.Sleep(bed + 6900, 1500, 3),
                new Records.Sleep(bed + 9000, 3600, 1));
        WatchDays.Night n = WatchDays.nightFor(sl, d, z);
        check("251 night: light is code 1 and no longer shown as no data", n != null && n.lightMin == 50 + 20 + 60 && n.deepMin == 30 && n.remMin == 25
                && n.awakeMin == 15 && n.otherMin == 10 && n.asleepMin() == 185, n == null ? null : n.lightMin + " " + n.otherMin);
        check("251 night: the rows add up to the whole night as the chart shows it", n.inBedMin() == n.stages.length && n.stages.length == 210, n.stages.length);
        check("251 night: awake minutes in the chart as awake, the gap as no data", n.stages[0] == 4 && n.stages[112] == 4 && n.stages[145] == 0 && n.stages[10] == 2,
                n.stages[145]);
        // overlapping pieces: each minute counts once (it counted twice before)
        WatchDays.Night o = WatchDays.nightFor(Arrays.asList(new Records.Sleep(midnight, 3600, 2), new Records.Sleep(midnight + 1800, 3600, 1)), d, z);
        check("251 night: overlapping pieces count each minute once", o.inBedMin() == 90 && o.deepMin == 30 && o.lightMin == 60, o.deepMin + " " + o.lightMin);

        // the night's heart rate: only readings from its start to its end, oldest first, lowest and average
        List<Records.Heart> hr = Arrays.asList(new Records.Heart(n.end, 60), new Records.Heart(bed + 3600, 48), new Records.Heart(bed - 1, 70),
                new Records.Heart(bed, 54), new Records.Heart(n.end + 1, 90), new Records.Heart(bed + 7200, 51));
        WatchDays.NightHeart h = WatchDays.heartIn(hr, n.start, n.end);
        check("251 night heart: the readings inside the night, both ends included, oldest first", h.points.size() == 4 && h.points.get(0)[0] == bed
                && h.points.get(3)[0] == n.end && h.points.get(1)[1] == 48, h.points.size());
        check("251 night heart: lowest with its time, average of the readings", h.lowest == 48 && h.lowestAt == bed + 3600 && Math.abs(h.average - 53.25) < 1e-9, h.average);
        WatchDays.NightHeart none = WatchDays.heartIn(hr, midnight + 12 * 3600, midnight + 13 * 3600);
        check("251 night heart: no reading, nothing made up", none.points.isEmpty() && none.lowest < 0 && Double.isNaN(none.average));
        // on the Sleep page through the main device: the watch's night comes with its heart rate
        MainDevice.Watch w = new MainDevice.Watch();
        w.sleep.addAll(sl);
        w.heart.addAll(hr);
        MainDevice.Day day = MainDevice.of(MainDevice.WATCH, d, midnight, d.plusDays(1).atStartOfDay(zurich).toEpochSecond(), zurich, new MainDevice.Ring(), w);
        check("251 night heart: the watch's night on Sleep carries its heart rate", day.watchNight != null && day.watchNightHeart != null
                && day.watchNightHeart.points.size() == 4 && day.watchNightHeart.lowest == 48, day.watchNightHeart == null ? null : day.watchNightHeart.points.size());

        // steps per hour: each record in the hour it starts in, adding up to exactly the day total
        long dayEnd = d.plusDays(1).atStartOfDay(zurich).toEpochSecond();
        List<Records.Steps> st = Arrays.asList(new Records.Steps(midnight + 8 * 3600, 900, 400, 300, 10), new Records.Steps(midnight + 8 * 3600 + 3599, 900, 7, 5, 0),
                new Records.Steps(midnight + 9 * 3600, 900, 123, 90, 3), new Records.Steps(midnight - 1, 900, 999, 700, 9), new Records.Steps(dayEnd, 900, 55, 40, 1),
                new Records.Steps(dayEnd - 1, 60, 3, 2, 0));
        double[] per = WatchDays.stepsPerHour(st, midnight, dayEnd);
        double sum = 0;
        for (double v : per) sum += v;
        check("251 steps per hour: 24 hours, each record in its starting hour", per.length == 24 && per[8] == 407 && per[9] == 123 && per[23] == 3 && per[0] == 0, per[8]);
        check("251 steps per hour: the hours add up to the day's total", sum == WatchDays.stepsPerDay(st, z).get(d), sum);
        WatchDays.Index ix = new WatchDays.Index(st, new ArrayList<Records.Moves>(), hr, new ArrayList<Records.Workout>(), sl, new ArrayList<Records.Battery>(), z);
        check("251 the Watch page's index gives the same hours and night heart rate", Arrays.equals(ix.stepsPerHour(d), per)
                && ix.heartIn(n).points.size() == 4 && ix.heartIn(n).lowest == 48);
        LocalDate back = LocalDate.of(2026, 10, 25), forward = LocalDate.of(2026, 3, 29);
        check("251 steps per hour: 25 hours when the clocks go back, 23 when they go forward",
                WatchDays.stepsPerHour(st, WatchDays.dayStart(back, z), WatchDays.dayStart(back.plusDays(1), z)).length == 25
                        && WatchDays.stepsPerHour(st, WatchDays.dayStart(forward, z), WatchDays.dayStart(forward.plusDays(1), z)).length == 23);

        // distance: the watch sends centimetres
        Records.Decoded dec = new Records.Decoded();
        Records.decode(Frame.message(Proto.ACTIVITY, WatchDemo.time(1000), WatchDemo.duration(900), WatchDemo.steps(3900, 315500), WatchDemo.end()), 2000, dec);
        check("251 distance: centimetres become metres (about 0.8 m a step)", dec.steps.get(0).metres == 3155, dec.steps.get(0).metres);
        check("251 distance: half a metre rounds up, nothing below 0", Records.metres(149) == 1 && Records.metres(150) == 2 && Records.metres(0) == 0
                && Records.metres(-5) == 0 && Records.metres(Long.MAX_VALUE / 2) == Integer.MAX_VALUE);

        // where the next request starts: only a whole answer counts
        List<byte[]> whole = WatchDemo.answer(Proto.HEART_RATE, Arrays.asList(new byte[][] {WatchDemo.time(500), WatchDemo.heart(60)},
                new byte[][] {WatchDemo.time(900), WatchDemo.heart(61)}), 1);
        check("251 cursor: a whole answer gives its newest record", Records.newestComplete(whole) == 900, Records.newestComplete(whole));
        check("251 cursor: an answer cut off before its end part gives nothing", Records.newestComplete(whole.subList(0, 1)) == -1);
        check("251 cursor: a whole answer without records gives 0", Records.newestComplete(Collections.singletonList(Frame.message(Proto.HEART_RATE, WatchDemo.end()))) == 0);

        // the demo's watch night: light, deep, REM and awake, with heart rate readings through it
        LocalDate today = LocalDate.of(2026, 11, 3);
        List<WatchDemo.Msg> msgs = WatchDemo.history(today, 10, at(today, 10, 0, zurich), zurich, new Random(251));
        List<byte[]> bodies = new ArrayList<byte[]>();
        List<Long> caps = new ArrayList<Long>();
        for (WatchDemo.Msg m : msgs) {
            bodies.add(m.body);
            caps.add(m.captured);
        }
        Records.Decoded demo = Records.decode(bodies, caps);
        WatchDays.Night dn = WatchDays.nightFor(demo.sleep, today, z);
        WatchDays.NightHeart dh = WatchDays.heartIn(demo.heart, dn.start, dn.end);
        check("251 demo night: light, deep, REM and awake, no gap", dn.lightMin > dn.deepMin && dn.deepMin > 30 && dn.remMin > 30 && dn.awakeMin > 0 && dn.awakeMin < 20
                && dn.otherMin == 0, dn.lightMin + " " + dn.deepMin + " " + dn.remMin + " " + dn.awakeMin + " " + dn.otherMin);
        check("251 demo night: a heart rate reading about every 10 minutes, lowest under the evening's", dh.points.size() > 40 && dh.lowest >= 45 && dh.lowest < 56
                && dh.average > dh.lowest, dh.points.size() + " " + dh.lowest);
        double km = WatchDays.metresPerDay(demo.steps, z).get(today.minusDays(1)) / (double) WatchDays.stepsPerDay(demo.steps, z).get(today.minusDays(1));
        check("251 demo: about 0.7 m a step", km > 0.65 && km < 0.8, km);
    }

    // ------------------------------------------------------------------------------------ scores without a ring (#379)

    static final ZoneId DS_ZONE = ZoneId.of("Europe/Zurich");
    static final LocalDate DS_DAY = LocalDate.of(2026, 11, 3);

    /** A made up watch: {@code days} days up to {@link #DS_DAY}, each with a night, steps every quarter hour by day and heart rate. */
    static MainDevice.Watch dsWatch(int days, int stepsPerQuarter, boolean nights, boolean heart) {
        MainDevice.Watch w = new MainDevice.Watch();
        for (int d = days - 1; d >= 0; d--) {
            LocalDate day = DS_DAY.minusDays(d);
            if (nights) dsNight(w, day, new int[][] {{Records.LIGHT, 60}, {Records.DEEP, 60}, {Records.LIGHT, 60}, {Records.REM, 30},
                {Records.AWAKE, 5}, {Records.LIGHT, 90}, {Records.DEEP, 30}, {Records.REM, 60}, {Records.LIGHT, 40}}, 23, 0, heart);
            for (int q = 7 * 4; q < 22 * 4; q++) {
                long t = at(day, q / 4, (q % 4) * 15, DS_ZONE);
                w.steps.add(new Records.Steps(t, 900, stepsPerQuarter, stepsPerQuarter * 7 / 10, stepsPerQuarter / 25));
                if (heart && q % 2 == 0) w.heart.add(new Records.Heart(t, 70));
            }
        }
        return w;
    }

    /** A night ending on {@code day}: pieces {stage, minutes} from {@code h}:{@code m} (the evening before from 12:00), heart rate every 10 minutes. */
    static void dsNight(MainDevice.Watch w, LocalDate day, int[][] pieces, int h, int m, boolean heart) {
        // a start in the evening is the evening before, one after midnight is on the day itself
        long t = at(h >= 12 ? day.minusDays(1) : day, h, m, DS_ZONE);
        long start = t;
        for (int[] p : pieces) {
            w.sleep.add(new Records.Sleep(t, p[1] * 60, p[0]));
            t += p[1] * 60L;
        }
        if (heart) for (long u = start; u < t; u += 600) w.heart.add(new Records.Heart(u, 52 + (int) ((u - start) / 600 % 7)));
    }

    static String keys(app.openring.core.analysis.Night.Score s) {
        StringBuilder b = new StringBuilder();
        for (app.openring.core.analysis.Night.Contributor c : s.contributors) b.append(b.length() == 0 ? "" : ",").append(c.key);
        return b.toString();
    }

    static String leftKeys(List<app.openring.core.DeviceScores.Left> l) {
        StringBuilder b = new StringBuilder();
        for (app.openring.core.DeviceScores.Left x : l) b.append(b.length() == 0 ? "" : ",").append(x.key);
        return b.toString();
    }

    /** The weighted mean of the contributors, as Scores.finish works it out (the left out weight shared out). */
    static int weighted(app.openring.core.analysis.Night.Score s) {
        double w = 0, v = 0;
        for (app.openring.core.analysis.Night.Contributor c : s.contributors) {
            w += c.weight;
            v += c.weight * c.score;
        }
        return (int) Math.round(v / w);
    }

    static void deviceScores379() throws Exception {
        // ---- the ring's scores byte for byte as before: 9,000 scores from seeded inputs, fingerprint taken on dev before #379
        check("#379 ring unchanged: sleep, readiness and activity scores of 9,000 seeded inputs as before the change",
                ringFingerprint().equals("c637f65e2f4c7b3d94253c54f8610d1199a7c1dada3dfd04e51251776bd6795e"), ringFingerprint());

        // ---- which device
        check("#379 ring only: no scores from another device", app.openring.core.DeviceScores.device(true, false, true) == -1
                && app.openring.core.DeviceScores.device(true, false, false) == -1);
        check("#379 ring and watch: the watch's version next to the ring's", app.openring.core.DeviceScores.device(true, true, true) == MainDevice.WATCH);
        check("#379 watch only: the watch, also with phone steps", app.openring.core.DeviceScores.device(false, true, true) == MainDevice.WATCH
                && app.openring.core.DeviceScores.device(false, true, false) == MainDevice.WATCH);
        check("#379 phone only: the phone; nothing at all: none", app.openring.core.DeviceScores.device(false, false, true) == MainDevice.PHONE
                && app.openring.core.DeviceScores.device(false, false, false) == -1);

        // ---- watch only, the demo watch
        long now = at(DS_DAY, 10, 0, DS_ZONE);
        List<WatchDemo.Msg> msgs = WatchDemo.history(DS_DAY, 35, now, DS_ZONE, new Random(251));
        List<byte[]> bodies = new ArrayList<byte[]>();
        List<Long> caps = new ArrayList<Long>();
        for (WatchDemo.Msg m : msgs) {
            bodies.add(m.body);
            caps.add(m.captured);
        }
        Records.Decoded dec = Records.decode(bodies, caps);
        MainDevice.Watch demo = new MainDevice.Watch();
        demo.steps.addAll(dec.steps);
        demo.heart.addAll(dec.heart);
        demo.sleep.addAll(dec.sleep);
        demo.workouts.addAll(dec.workouts);
        LocalDate y = DS_DAY.minusDays(1);
        app.openring.core.DeviceScores.Result r = app.openring.core.DeviceScores.of(MainDevice.WATCH, y, DS_ZONE, demo, null, 10000, 40);
        check("#379 watch only: all three scores", r.activity != null && r.sleep != null && r.readiness != null
                && r.activityNone == null && r.sleepNone == null && r.readinessNone == null, r.activityNone + " " + r.sleepNone + " " + r.readinessNone);
        check("#379 watch only: activity has every part of the ring's", keys(r.activity).equals("stay_active,move_hourly,targets,frequency,volume")
                && r.activityLeft.isEmpty(), keys(r.activity));
        check("#379 watch only: the demo night starts asleep, so latency is left out and said why", keys(r.sleep).equals("total,efficiency,restfulness,rem,deep,timing")
                && leftKeys(r.sleepLeft).equals("restless,latency"), keys(r.sleep) + " / " + leftKeys(r.sleepLeft));
        check("#379 watch only: readiness without HRV, temperature and recovery, each named", keys(r.readiness).equals("rhr,sleep,sleep_balance,prev_activity,activity_balance")
                && leftKeys(r.readinessLeft).equals("hrv,temperature,recovery"), keys(r.readiness) + " / " + leftKeys(r.readinessLeft));
        check("#379 the left out weight is shared out (the ring's rule)", r.readiness.value == weighted(r.readiness) && r.sleep.value == weighted(r.sleep)
                && r.activity.value == weighted(r.activity), r.readiness.value);
        check("#379 readiness takes the watch's sleep score", r.readiness.get("sleep").score == r.sleep.value);
        WatchDays.Night wn = WatchDays.nightFor(demo.sleep, y, new WatchDays.Zones() {
            @Override
            public ZoneId at(double unix) {
                return DS_ZONE;
            }
        });
        WatchDays.NightHeart nh = WatchDays.heartIn(demo.heart, wn.start, wn.end);
        check("#379 resting heart rate is the watch's lowest reading of the night", r.readiness.get("rhr").detail.startsWith(nh.lowest + " bpm (usual "),
                r.readiness.get("rhr").detail);
        check("#379 total sleep is the watch night's time asleep", r.sleep.get("total").detail.equals(app.openring.core.analysis.Scores.hm(wn.asleepMin())),
                r.sleep.get("total").detail);
        check("#379 the step goal stands in for the calorie goal, said in the detail", r.activity.get("targets").detail.endsWith(" at 10,000 steps")
                && r.readiness.get("prev_activity").detail.contains(" of 10,000 steps, ") && r.readiness.get("prev_activity").detail.endsWith(" your goal")
                && r.readiness.get("prev_activity").detail.equals(app.openring.core.analysis.DaySummary.goalLine(r.prevSteps, r.prevGoal, "steps", java.util.Locale.US))
                && r.prevGoal == 10000, r.readiness.get("prev_activity").detail);
        check("#379 the day's steps and goal for the Activity line", r.steps == WatchDays.stepsPerDay(demo.steps, new WatchDays.Zones() {
            @Override
            public ZoneId at(double unix) {
                return DS_ZONE;
            }
        }).get(y) && r.goal == 10000 && r.days7 == 7, r.steps);
        check("#379 demo watch: plausible scores", r.activity.value >= 60 && r.sleep.value >= 70 && r.readiness.value >= 60,
                r.activity.value + " " + r.sleep.value + " " + r.readiness.value);
        check("#379 the same rows give the same scores", app.openring.core.DeviceScores.of(MainDevice.WATCH, y, DS_ZONE, demo, null, 10000, 40).readiness.value == r.readiness.value);
        check("#379 a goal of 0 is the default 10,000", app.openring.core.DeviceScores.of(MainDevice.WATCH, y, DS_ZONE, demo, null, 0, 40).goal == 10000);

        // ---- phone only
        MainDevice.Phone ph = new MainDevice.Phone();
        for (PhoneSteps.Interval i : PhoneSteps.intervals(PhoneSteps.demo(DS_DAY, 35, now, DS_ZONE, new Random(329)))) ph.intervals.add(new double[] {i.start, i.stop, i.steps});
        app.openring.core.DeviceScores.Result p = app.openring.core.DeviceScores.of(MainDevice.PHONE, y, DS_ZONE, null, ph, 10000, 40);
        check("#379 phone only: activity without training volume, which is named", p.activity != null && keys(p.activity).equals("stay_active,move_hourly,targets,frequency")
                && leftKeys(p.activityLeft).equals("volume") && p.activityLeft.get(0).why.equals(app.openring.core.DeviceScores.STEP_KCAL_LEFT_OUT), p.activity == null ? p.activityNone : keys(p.activity));
        check("#379 phone only: no sleep, no readiness, said plainly", p.sleep == null && p.readiness == null
                && app.openring.core.DeviceScores.PHONE_NO_NIGHT.equals(p.sleepNone) && app.openring.core.DeviceScores.PHONE_NO_NIGHT.equals(p.readinessNone));
        check("#379 phone only: the line under the dial", app.openring.core.DeviceScores.from(MainDevice.PHONE, "activity_score").equals("From this phone's steps")
                && app.openring.core.DeviceScores.from(MainDevice.WATCH, "readiness").contains("fewer signals"));
        // a phone that counted all day, every quarter hour 0 steps: only 07:00 to 23:00 is awake, 16 hours inactive
        MainDevice.Phone still = new MainDevice.Phone();
        for (int d = 6; d >= 0; d--) still.intervals.add(new double[] {at(DS_DAY.minusDays(d), 0, 0, DS_ZONE), at(DS_DAY.minusDays(d).plusDays(1), 0, 0, DS_ZONE), 0});
        app.openring.core.DeviceScores.Result ps = app.openring.core.DeviceScores.of(MainDevice.PHONE, y, DS_ZONE, null, still, 10000, 40);
        check("#379 phone: no night known, so only 07:00 to 23:00 counts as awake", ps.activity.get("stay_active").detail.equals("16h 0m inactive"),
                ps.activity.get("stay_active").detail);
        check("#379 phone: a still day is one long sitting period from 08:00 to 22:00", ps.activity.get("move_hourly").detail.equals("1 long sitting period"),
                ps.activity.get("move_hourly").detail);

        // ---- a day with no steps, the watch worn (heart rate all day)
        MainDevice.Watch zero = dsWatch(7, 0, true, true);
        app.openring.core.DeviceScores.Result z = app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY.minusDays(1), DS_ZONE, zero, null, 10000, 40);
        // the ring's rule gives a whole day of sitting one long sitting period, so the score stays near 45, not near 0
        check("#379 a day with no steps still has a score, a low one", z.activity != null && z.activity.value < 50 && z.steps == 0
                && z.activity.get("stay_active").score <= 25, z.activity == null ? z.activityNone : z.activity.value);
        check("#379 a day with no steps: no target met, no training", z.activity.get("targets").detail.startsWith("0 of 7 days")
                && z.activity.get("frequency").detail.startsWith("0 training days"), z.activity.get("targets").detail);
        // ---- a day not worn: nothing from the watch on it
        MainDevice.Watch gap = dsWatch(7, 200, true, true);
        LocalDate later = DS_DAY.plusDays(2);
        app.openring.core.DeviceScores.Result g = app.openring.core.DeviceScores.of(MainDevice.WATCH, later, DS_ZONE, gap, null, 10000, 40);
        check("#379 a day without the watch: no scores, each says why", g.activity == null && g.sleep == null && g.readiness == null
                && app.openring.core.DeviceScores.WATCH_NO_ACTIVITY.equals(g.activityNone) && app.openring.core.DeviceScores.WATCH_NO_NIGHT.equals(g.sleepNone)
                && app.openring.core.DeviceScores.WATCH_NO_READINESS.equals(g.readinessNone) && Double.isNaN(g.steps), g.activityNone);
        check("#379 the result reads NaN for a score it has not", Double.isNaN(g.value("sleep")) && Double.isNaN(g.value("readiness")) && Double.isNaN(g.value("activity_score")));
        check("#379 nothing at all: no rows, no scores, no crash", app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY, DS_ZONE, null, null, 10000, 40).activity == null
                && app.openring.core.DeviceScores.of(MainDevice.PHONE, DS_DAY, DS_ZONE, null, null, 10000, 40).activity == null);

        // ---- a short night and a night with only light sleep
        app.openring.core.DeviceScores.Result full = app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY.minusDays(1), DS_ZONE, dsWatch(10, 200, true, true), null, 10000, 40);
        check("#379 a long night scores well", full.sleep != null && full.sleep.value >= 80, full.sleep == null ? full.sleepNone : full.sleep.value);
        MainDevice.Watch three = dsWatch(10, 200, true, true);
        three.sleep.clear();
        dsNight(three, DS_DAY, new int[][] {{Records.LIGHT, 60}, {Records.DEEP, 40}, {Records.LIGHT, 50}, {Records.REM, 30}}, 3, 0, false);
        app.openring.core.DeviceScores.Result s3 = app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY, DS_ZONE, three, null, 10000, 40);
        check("#379 a short night (3 hours): a low score, total sleep counts most", s3.sleep != null && s3.sleep.value < 60 && s3.sleep.get("total").score < 30,
                s3.sleep == null ? s3.sleepNone : s3.sleep.value + " " + s3.sleep.get("total").score);
        check("#379 a single night: no sleep balance, no usual heart rate, readiness provisional", s3.readiness != null && s3.readiness.provisional
                && s3.readiness.get("sleep_balance") == null && leftKeys(s3.readinessLeft).contains("sleep_balance")
                && s3.readiness.get("rhr") != null && !s3.readiness.get("rhr").detail.contains("usual"), s3.readiness == null ? null : keys(s3.readiness));
        MainDevice.Watch light = dsWatch(3, 200, false, true);
        dsNight(light, DS_DAY, new int[][] {{Records.LIGHT, 450}}, 23, 0, true);
        app.openring.core.DeviceScores.Result li = app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY, DS_ZONE, light, null, 10000, 40);
        check("#379 only light sleep: deep and REM count as none (0), not as left out", li.sleep.get("deep").score == 0 && li.sleep.get("rem").score == 0
                && li.sleep.get("total").score >= 90, keys(li.sleep));
        check("#379 only light sleep: a lower score than the same length with stages", li.sleep.value < full.sleep.value, li.sleep.value + " vs " + full.sleep.value);
        check("#379 the watch's heart rate of the night gives the resting heart rate", li.readiness.get("rhr") != null && li.readiness.get("rhr").detail.startsWith("52 bpm"),
                li.readiness.get("rhr") == null ? null : li.readiness.get("rhr").detail);

        // ---- latency, wake ups and an all awake night
        MainDevice.Watch lat = dsWatch(2, 200, false, false);
        dsNight(lat, DS_DAY, new int[][] {{Records.AWAKE, 12}, {Records.LIGHT, 200}, {Records.AWAKE, 3}, {Records.DEEP, 100}, {Records.AWAKE, 1}, {Records.REM, 120}}, 23, 0, false);
        app.openring.core.DeviceScores.Result la = app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY, DS_ZONE, lat, null, 10000, 40);
        check("#379 a night that starts awake has a latency", la.sleep.get("latency") != null && la.sleep.get("latency").detail.equals("12 min")
                && !leftKeys(la.sleepLeft).contains("latency"), keys(la.sleep));
        check("#379 wake ups and time awake between first and last sleep (the ring's rule)", la.sleep.get("restfulness").detail.equals("2 wake ups, 0h 4m awake"),
                la.sleep.get("restfulness").detail);
        check("#379 efficiency: asleep over the whole night", la.sleep.get("efficiency").detail.equals(Math.round(100.0 * 420 / 436) + "%"), la.sleep.get("efficiency").detail);
        check("#379 a night without heart rate: resting heart rate left out, said why", la.readiness.get("rhr") == null
                && leftKeys(la.readinessLeft).startsWith("hrv,temperature,recovery,rhr"), leftKeys(la.readinessLeft));
        MainDevice.Watch awake = dsWatch(2, 200, false, false);
        dsNight(awake, DS_DAY, new int[][] {{Records.AWAKE, 300}}, 23, 0, false);
        app.openring.core.DeviceScores.Result aw = app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY, DS_ZONE, awake, null, 10000, 40);
        check("#379 a night with no sleep at all: only total sleep scores, the rest left out", aw.sleep != null && keys(aw.sleep).equals("total,rem,deep")
                && aw.sleep.value < 20, aw.sleep == null ? aw.sleepNone : keys(aw.sleep));

        // ---- the activity parts on quarter hours
        MainDevice.Watch brisk = dsWatch(7, 200, true, true);
        // yesterday 12:00 to 12:30: two quarter hours of 1,200 steps (12 brisk minutes each), and a 40 minute workout at 18:00
        LocalDate b = DS_DAY.minusDays(1);
        for (Records.Steps st : new ArrayList<Records.Steps>(brisk.steps)) {
            if (st.start == at(b, 12, 0, DS_ZONE) || st.start == at(b, 12, 15, DS_ZONE)) {
                brisk.steps.remove(st);
                brisk.steps.add(new Records.Steps(st.start, 900, 1200, 900, 60));
            }
        }
        app.openring.core.DeviceScores.Day bd = app.openring.core.DeviceScores.day(MainDevice.WATCH, at(b, 0, 0, DS_ZONE), at(b.plusDays(1), 0, 0, DS_ZONE), DS_ZONE, brisk, null);
        check("#379 brisk quarter hours: steps / 100 minutes", Math.abs(bd.trainingMin - 24) < 1e-9 && bd.trainingKcal == 120, bd.trainingMin + " " + bd.trainingKcal);
        brisk.workouts.add(new Records.Workout(at(b, 18, 0, DS_ZONE), 40 * 60, 2, 4000, 5000, 300));
        bd = app.openring.core.DeviceScores.day(MainDevice.WATCH, at(b, 0, 0, DS_ZONE), at(b.plusDays(1), 0, 0, DS_ZONE), DS_ZONE, brisk, null);
        check("#379 a workout counts its minutes and calories", Math.abs(bd.trainingMin - 64) < 1e-9 && bd.trainingKcal == 420, bd.trainingMin + " " + bd.trainingKcal);
        app.openring.core.DeviceScores.Result br = app.openring.core.DeviceScores.of(MainDevice.WATCH, b, DS_ZONE, brisk, null, 10000, 40);
        check("#379 a day with 30 brisk minutes is a training day", br.activity.get("frequency").detail.startsWith("1 training day"), br.activity.get("frequency").detail);
        check("#379 no workout: training frequency still from steps", app.openring.core.DeviceScores.of(MainDevice.WATCH, b, DS_ZONE, dsWatch(7, 200, true, true), null, 10000, 40)
                .activity.get("frequency").detail.startsWith("0 training days"));
        // sitting from 21:00 to 23:00 (worn, heart rate): only 21:00 to 22:00 is daytime, so one long sitting period; 07:00 to 08:45 gives 45 daytime minutes, none
        MainDevice.Watch sit = new MainDevice.Watch();
        LocalDate sd = DS_DAY;
        for (int q = 7 * 4; q < 23 * 4; q++) {
            long t = at(sd, q / 4, (q % 4) * 15, DS_ZONE);
            boolean idle = q < 8 * 4 + 3 || q >= 21 * 4;
            sit.steps.add(new Records.Steps(t, 900, idle ? 10 : 300, 0, 0));
            sit.heart.add(new Records.Heart(t, 70));
        }
        app.openring.core.DeviceScores.Day sday = app.openring.core.DeviceScores.day(MainDevice.WATCH, at(sd, 0, 0, DS_ZONE), at(sd.plusDays(1), 0, 0, DS_ZONE), DS_ZONE, sit, null);
        check("#379 a sitting stretch over 22:00 counts its daytime hour, 45 minutes after 07:00 do not", sday.longSits == 1, sday.longSits);
        // 07:00 to 08:45 and 21:00 to 23:00, and the 30 minutes the watch counts as worn around its records (06:30 to 07:00, 23:00 to 23:45)
        check("#379 inactive: every worn awake quarter hour under 60 steps", sday.inactiveMin == (7 + 8 + 2 + 3) * 15, sday.inactiveMin);
        check("#379 an hour of the watch makes a worn day", sday.worn() && sday.wornQ >= app.openring.core.DeviceScores.WORN_QUARTERS);
        // asleep quarter hours are rest, not sitting
        MainDevice.Watch inBed = new MainDevice.Watch();
        for (int q = 7 * 4; q < 12 * 4; q++) inBed.heart.add(new Records.Heart(at(sd, q / 4, (q % 4) * 15, DS_ZONE), 60));
        inBed.sleep.add(new Records.Sleep(at(sd, 7, 0, DS_ZONE), 5 * 3600, Records.LIGHT));
        app.openring.core.DeviceScores.Day bed = app.openring.core.DeviceScores.day(MainDevice.WATCH, at(sd, 0, 0, DS_ZONE), at(sd.plusDays(1), 0, 0, DS_ZONE), DS_ZONE, inBed, null);
        // 07:00 to 12:00 asleep; only the worn quarter hours around it (06:30 to 07:00, 12:00 to 12:45) are inactive
        check("#379 time asleep is not inactive", bed.inactiveMin == 5 * 15 && bed.longSits == 0, bed.inactiveMin);
        // fewer than 3 worn days in the week: the weekly parts are left out, each said why
        app.openring.core.DeviceScores.Result two = app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY, DS_ZONE, dsWatch(2, 200, false, true), null, 10000, 40);
        check("#379 two days of the watch: only the daily parts, the weekly ones named", keys(two.activity).equals("stay_active,move_hourly")
                && leftKeys(two.activityLeft).equals("targets,frequency,volume") && two.days7 == 2, keys(two.activity));

        // ---- the ring's sleep function: "watch" counts as staged, other sources as before
        app.openring.core.analysis.Night n = new app.openring.core.analysis.Night();
        n.asleepMin = 420;
        n.remMin = 90;
        n.deepMin = 60;
        n.stageSource = "none";
        check("#379 a night without stages scores no REM or deep, as before", app.openring.core.analysis.Scores.sleep(n, 0, 40).get("rem") == null);
        n.stageSource = "watch";
        check("#379 the watch's stages count as stages", app.openring.core.analysis.Scores.sleep(n, 0, 40).get("rem") != null);

        // ---- texts
        boolean ok = true;
        for (String t : app.openring.core.DeviceScores.texts()) ok &= plain(t) && !t.isEmpty();
        for (String k : new String[] {"stay_active", "move_hourly", "targets", "frequency", "volume", "efficiency", "restfulness", "rem", "deep", "latency", "rhr",
            "sleep", "sleep_balance", "prev_activity", "activity_balance"}) {
            ok &= plain(app.openring.ui.Explain.ofDevice(k, true)) && plain(app.openring.ui.Explain.ofDevice(k, false)) && app.openring.ui.Explain.ofDevice(k, true) != null;
        }
        for (String t : new String[] {app.openring.ui.Explain.WATCH_NIGHT_SCORE, app.openring.ui.Explain.SLEEP_DEVICE, app.openring.ui.Explain.READINESS_DEVICE,
            app.openring.ui.Explain.ACTIVITY_DEVICE, app.openring.ui.Explain.activityDaysDevice(2, true), app.openring.ui.Explain.activityDaysDevice(5, false),
            app.openring.ui.Explain.SLEEP_WATCH_ONLY}) ok &= plain(t);
        check("#379 texts plain, no dashes as punctuation", ok);
        check("#379 texts: the comparison line and the goal line", app.openring.core.DeviceScores.version(77.6).equals("Watch version: 78")
                && app.openring.core.DeviceScores.goalLine(8412, 10000, java.util.Locale.US).equals("8,412 of 10,000 steps goal")
                && app.openring.core.DeviceScores.goalLine(Double.NaN, 10000, java.util.Locale.US).startsWith("0 of"));
        check("#379 unknown keys have no device text", app.openring.ui.Explain.ofDevice("hrv", true) == null && app.openring.ui.Explain.ofDevice(null, true) == null);
    }

    static String ringFingerprint() throws Exception {
        Random r = new Random(379);
        StringBuilder all = new StringBuilder();
        String[] sources = {"ring", "signals", "none"};
        for (int i = 0; i < 3000; i++) {
            app.openring.core.analysis.Night n = new app.openring.core.analysis.Night();
            n.stageSource = sources[i % 3];
            n.asleepMin = r.nextInt(700);
            n.efficiency = fpMaybe(r, 50 + r.nextDouble() * 50);
            n.wasoMin = fpMaybe(r, r.nextDouble() * 200);
            n.awakenings = r.nextInt(20);
            n.restlessPct = fpMaybe(r, r.nextDouble() * 70);
            n.remMin = r.nextDouble() * 130;
            n.deepMin = r.nextDouble() * 100;
            n.latencyMin = fpMaybe(r, r.nextDouble() * 100);
            n.midpoint = fpMaybe(r, 1.7e9 + r.nextInt(86400 * 30));
            all.append(fpText(app.openring.core.analysis.Scores.sleep(n, (r.nextInt(27) - 12) * 3600, 10 + r.nextInt(80)))).append('\n');
            app.openring.core.analysis.Scores.ReadinessInput ri = new app.openring.core.analysis.Scores.ReadinessInput();
            ri.sleepScore = fpMaybe(r, r.nextInt(101));
            ri.rhr = fpMaybe(r, 38 + r.nextDouble() * 60);
            ri.rhrBaseline = fpMaybe(r, 40 + r.nextDouble() * 40);
            ri.rhrSd = fpMaybe(r, r.nextDouble() * 5);
            ri.hrvRecent = fpMaybe(r, 10 + r.nextDouble() * 100);
            ri.hrvBaseline = fpMaybe(r, 10 + r.nextDouble() * 100);
            ri.tempDev = fpMaybe(r, r.nextDouble() * 3 - 1.5);
            ri.recoveryFraction = fpMaybe(r, r.nextDouble());
            ri.sleepBalance = fpMaybe(r, 0.5 + r.nextDouble() * 0.7);
            ri.prevDayActivity = fpMaybe(r, r.nextDouble() * 3.5);
            ri.activityBalance = fpMaybe(r, r.nextDouble() * 2.5);
            ri.historyNights = r.nextInt(30);
            all.append(fpText(app.openring.core.analysis.Scores.readiness(ri))).append('\n');
            app.openring.core.analysis.Scores.ActivityInput ai = new app.openring.core.analysis.Scores.ActivityInput();
            ai.inactiveMin = fpMaybe(r, r.nextDouble() * 900);
            ai.longInactiveStreaks = r.nextInt(8) - 1;
            ai.targetsMetFraction = fpMaybe(r, r.nextInt(8) / 7.0);
            ai.trainingDays7 = r.nextInt(9) - 1;
            ai.trainingKcal7 = fpMaybe(r, r.nextDouble() * 2500);
            ai.days7 = 1 + r.nextInt(7);
            all.append(fpText(app.openring.core.analysis.Scores.activity(ai))).append('\n');
        }
        byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(all.toString().getBytes("UTF-8"));
        StringBuilder x = new StringBuilder();
        for (byte v : h) x.append(String.format("%02x", v));
        return x.toString();
    }

    static double fpMaybe(Random r, double v) {
        return r.nextInt(8) == 0 ? Double.NaN : v;
    }

    /** Every bit of a score: value, provisional, each contributor's key, label, exact score and weight, detail. */
    static String fpText(app.openring.core.analysis.Night.Score s) {
        StringBuilder b = new StringBuilder();
        b.append(s.value).append(s.provisional ? "p" : "").append('[');
        for (app.openring.core.analysis.Night.Contributor c : s.contributors) b.append(c.key).append('|').append(c.label).append('|')
                .append(Double.doubleToLongBits(c.score)).append('|').append(Double.doubleToLongBits(c.weight)).append('|').append(c.detail).append(';');
        return b.append(']').toString();
    }

    // ------------------------------------------------------------------------------------ the statistics without a ring

    /** DeviceScores.of over 40 days of the demo watch and phone, taken on dev before the statistics without a ring (owner's report of 13 November). */
    static final String DS_FINGERPRINT = "337513e11329e3640555e4b61989cc0a4dedb32ccb830b8502588c2fe092b92c";

    static Records.Decoded dhDemo(int days) {
        long now = at(DS_DAY, 10, 0, DS_ZONE);
        List<WatchDemo.Msg> msgs = WatchDemo.history(DS_DAY, days, now, DS_ZONE, new Random(251));
        List<byte[]> bodies = new ArrayList<byte[]>();
        List<Long> caps = new ArrayList<Long>();
        for (WatchDemo.Msg m : msgs) {
            bodies.add(m.body);
            caps.add(m.captured);
        }
        return Records.decode(bodies, caps);
    }

    static List<double[]> dhPhone(int days) {
        List<double[]> ph = new ArrayList<double[]>();
        for (PhoneSteps.Interval i : PhoneSteps.intervals(PhoneSteps.demo(DS_DAY, days, at(DS_DAY, 10, 0, DS_ZONE), DS_ZONE, new Random(329)))) {
            ph.add(new double[] {i.start, i.stop, i.steps});
        }
        return ph;
    }

    /** The watch rows the day load reads for a day's dials ({@code DayData.merge}): from 35 days, an hour and a day before, to its end. */
    static MainDevice.Watch dhWindow(Records.Decoded dec, LocalDate d) {
        double ds = d.atStartOfDay(DS_ZONE).toEpochSecond(), de = d.plusDays(1).atStartOfDay(DS_ZONE).toEpochSecond();
        double wf = ds - (app.openring.core.DeviceScores.DAYS - 1) * 86400.0 - 3600 - 86400;
        MainDevice.Watch w = new MainDevice.Watch();
        for (Records.Steps s : dec.steps) if (s.start >= Math.floor(wf) && s.start < Math.ceil(de)) w.steps.add(s);
        for (Records.Heart h : dec.heart) if (h.t >= Math.floor(wf) && h.t < Math.ceil(de)) w.heart.add(h);
        for (Records.Sleep s : dec.sleep) if (s.start + s.dur > Math.floor(wf) && s.start < Math.ceil(de)) w.sleep.add(s);
        for (Records.Workout x : dec.workouts) if (x.start >= Math.floor(wf) && x.start < Math.ceil(de)) w.workouts.add(x);
        return w;
    }

    static MainDevice.Phone dhPhoneWindow(List<double[]> ph, LocalDate d) {
        double ds = d.atStartOfDay(DS_ZONE).toEpochSecond(), de = d.plusDays(1).atStartOfDay(DS_ZONE).toEpochSecond();
        double from = ds - (app.openring.core.DeviceScores.DAYS - 1) * 86400.0 - 3600;
        MainDevice.Phone p = new MainDevice.Phone();
        for (double[] i : ph) if (i[1] > from && i[0] < de) p.intervals.add(i);
        return p;
    }

    static MainDevice.Watch dhAll(Records.Decoded dec) {
        MainDevice.Watch w = new MainDevice.Watch();
        w.steps.addAll(dec.steps);
        w.heart.addAll(dec.heart);
        w.sleep.addAll(dec.sleep);
        w.workouts.addAll(dec.workouts);
        return w;
    }

    /** Every bit of a device result: steps, goal, days, why none, each score in full ({@link #fpText}) and each left out part. */
    static String dsText(app.openring.core.DeviceScores.Result r) {
        if (r == null) return "null";
        StringBuilder b = new StringBuilder();
        b.append(r.device).append('|').append(Double.doubleToLongBits(r.steps)).append('|').append(r.goal).append('|').append(r.days7).append('|')
                .append(r.activityNone).append('|').append(r.sleepNone).append('|').append(r.readinessNone).append('|');
        for (app.openring.core.analysis.Night.Score s : new app.openring.core.analysis.Night.Score[] {r.activity, r.sleep, r.readiness}) b.append(s == null ? "null" : fpText(s)).append('/');
        for (String k : new String[] {"activity_score", "sleep", "readiness"}) for (app.openring.core.DeviceScores.Left l : r.left(k)) b.append(l.key).append(l.label).append(l.why).append(';');
        return b.toString();
    }

    static String sha(String s) throws Exception {
        byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"));
        StringBuilder x = new StringBuilder();
        for (byte v : h) x.append(String.format("%02x", v));
        return x.toString();
    }

    static boolean sameNight(WatchDays.Night a, WatchDays.Night b) {
        if (a == null || b == null) return a == b;
        return a.start == b.start && a.end == b.end && Arrays.equals(a.stages, b.stages) && a.deepMin == b.deepMin && a.lightMin == b.lightMin
                && a.remMin == b.remMin && a.awakeMin == b.awakeMin && a.otherMin == b.otherMin;
    }

    static boolean same(double a, double b) {
        return Double.isNaN(a) ? Double.isNaN(b) : Math.abs(a - b) < 1e-9;
    }

    /**
     * The sleep pieces a day of {@code DeviceHistory.of} looks at come from an index by start (code health): the same pieces in the
     * same list order as going through every piece, as the code did before, on a long made up history with odd pieces (overlapping,
     * days long, no or a negative length, the same start, not in order); and the whole history of 400 days is as on dev.
     */
    static void sleepNear() throws Exception {
        java.util.Random rnd = new java.util.Random(4711);
        ZoneId z = DS_ZONE;
        MainDevice.Watch w = new MainDevice.Watch();
        for (int d = 730; d >= 0; d--) {
            long t = at(DS_DAY.minusDays(d + 1), 22, rnd.nextInt(60), z) + 60L * rnd.nextInt(60);
            int pieces = 5 + rnd.nextInt(30);
            for (int i = 0; i < pieces; i++) {
                int dur = 60 * (1 + rnd.nextInt(40));
                w.sleep.add(new Records.Sleep(t, dur, rnd.nextInt(4)));
                if (rnd.nextInt(20) == 0) w.sleep.add(new Records.Sleep(t, dur / 2, Records.AWAKE)); // the same start
                if (rnd.nextInt(25) == 0) w.sleep.add(new Records.Sleep(t + 30, 0, Records.LIGHT)); // no length
                if (rnd.nextInt(25) == 0) w.sleep.add(new Records.Sleep(t + 60, -600, Records.LIGHT)); // a negative length
                if (rnd.nextInt(30) == 0) w.sleep.add(new Records.Sleep(t - 1800, 3 * 3600, Records.LIGHT)); // overlapping
                t += dur;
            }
        }
        w.sleep.add(new Records.Sleep(at(DS_DAY.minusDays(300), 12, 0, z), 3 * 86400, Records.AWAKE)); // three days long
        java.util.Collections.shuffle(w.sleep, rnd); // not in order
        // every look a day of the history takes (for the day, and up to its end), and looks that end or start right at a piece's edge
        List<double[]> looks = new ArrayList<double[]>();
        for (LocalDate d = DS_DAY.minusDays(735); !d.isAfter(DS_DAY.plusDays(2)); d = d.plusDays(1)) {
            double from = d.atStartOfDay(z).toEpochSecond(), to = d.plusDays(1).atStartOfDay(z).toEpochSecond();
            looks.add(new double[] {from, to, Double.POSITIVE_INFINITY});
            looks.add(new double[] {from, to, to});
        }
        for (int i = 0; i < 2000; i++) {
            Records.Sleep s = w.sleep.get(rnd.nextInt(w.sleep.size()));
            double end = s.start + Math.max(0, s.dur);
            // a = end exactly (the piece is out), b = start exactly (out), and half a second either side
            looks.add(new double[] {end + 86400, end + 86400 + 3600, Double.POSITIVE_INFINITY});
            looks.add(new double[] {end + 86400 - 0.5, end + 90000, Double.POSITIVE_INFINITY});
            looks.add(new double[] {s.start - 90000, s.start - 86400, Double.POSITIVE_INFINITY});
            looks.add(new double[] {s.start - 90000, s.start - 86400 + 0.5, Double.POSITIVE_INFINITY});
            looks.add(new double[] {s.start - 200000, s.start + 100000, s.start + rnd.nextInt(3) - 1});
        }
        List<List<Records.Sleep>> got = app.openring.core.DeviceHistory.sleepNear(w, looks.toArray(new double[0][]));
        int diff = 0, pieces = 0;
        String firstDiff = null;
        for (int i = 0; i < looks.size(); i++) {
            double[] l = looks.get(i);
            // the code before: every piece for each look (DeviceHistory.Sorted.near on dev)
            double a = l[0] - 86400, b = Math.min(l[1] + 86400, l[2]);
            List<Records.Sleep> old = new ArrayList<Records.Sleep>();
            for (Records.Sleep s : w.sleep) if (s.start < b && s.start + Math.max(0, s.dur) > a) old.add(s);
            pieces += old.size();
            boolean same = old.size() == got.get(i).size();
            for (int j = 0; same && j < old.size(); j++) same = old.get(j) == got.get(i).get(j);
            if (!same) {
                diff++;
                if (firstDiff == null) firstDiff = java.util.Arrays.toString(l) + ": " + old.size() + " / " + got.get(i).size();
            }
        }
        check("sleep near: every look takes the same pieces in the same order as going through every piece (" + looks.size() + " looks)", diff == 0, firstDiff);
        check("sleep near: the looks found pieces (the test is not empty)", pieces > looks.size() * 10, pieces);
        List<List<Records.Sleep>> none = app.openring.core.DeviceHistory.sleepNear(new MainDevice.Watch(), new double[][] {{0, 86400, Double.POSITIVE_INFINITY}});
        check("sleep near: no pieces, no pieces", none.get(0).isEmpty());

        // the whole history over 400 days as on dev (before the index): every day's scores, nights and sums
        MainDevice.Watch hw = dsWatch(400 + app.openring.core.DeviceHistory.DEBT_BACK + 40, 150, true, true);
        hw.sleep.addAll(w.sleep);
        app.openring.core.DeviceHistory h = app.openring.core.DeviceHistory.of(MainDevice.WATCH, DS_DAY.minusDays(399), DS_DAY, z, hw, null, 9000, 41);
        StringBuilder all = new StringBuilder();
        for (LocalDate d = DS_DAY.minusDays(399); !d.isAfter(DS_DAY); d = d.plusDays(1)) {
            int k = h.index(d);
            all.append(d).append(dsText(h.result(d))).append('|').append(h.steps[k]).append('|').append(h.kcal[k]).append('|').append(h.workouts[k])
                    .append('|').append(h.workoutMin[k]).append('|').append(h.wornMin[k]).append('|').append(h.dayHr[k]).append('|').append(h.asleepMin[k])
                    .append('|').append(h.rhr[k]).append('\n');
        }
        int k0 = h.index(DS_DAY);
        check("sleep near: the 400 days have scores and nights (the fingerprint is not of empty days)", !Double.isNaN(h.sleep[k0]) && !Double.isNaN(h.readiness[k0])
                && !Double.isNaN(h.asleepMin[k0]) && !Double.isNaN(h.activity[0]), h.sleep[k0] + " " + h.readiness[k0] + " " + h.asleepMin[k0]);
        String nearOnDev = prevLineAsOnDev(all.toString());
        check("sleep near: 400 days of watch history are as on dev (fingerprint)", sha(nearOnDev).equals(NEAR_FINGERPRINT), sha(nearOnDev));
    }

    /** Issue #117 changed only the watch's Previous day activity line: "6,123 of 9,000 steps, below your goal" back to "6,123 steps of 9,000". */
    static final java.util.regex.Pattern PREV_LINE = java.util.regex.Pattern.compile("([0-9][0-9,]*) of ([0-9][0-9,]*) steps, (below|about|above|over twice) your goal");

    static String prevLineAsOnDev(String s) {
        return PREV_LINE.matcher(s).replaceAll("$1 steps of $2");
    }

    /** {@link #sleepNear}'s 400 days, worked out on dev before the index (7eb2352). */
    static final String NEAR_FINGERPRINT = "add8032caabdd638835a606bfc421f0fbc5cfaa568740d62e2dbd29319204644";

    static void deviceHistory() throws Exception {
        final ZoneId z = DS_ZONE;
        WatchDays.Zones zones = new WatchDays.Zones() {
            @Override
            public ZoneId at(double unix) {
                return z;
            }
        };
        Records.Decoded dec = dhDemo(70);
        List<double[]> ph = dhPhone(70);

        // ---- the scores of each day as before: DeviceScores.of byte for byte as on dev, and the history gives the same per day
        StringBuilder all = new StringBuilder();
        for (int k = 0; k < 40; k++) {
            LocalDate d = DS_DAY.minusDays(k);
            for (int dev : new int[] {MainDevice.WATCH, MainDevice.PHONE}) {
                app.openring.core.DeviceScores.Result r = app.openring.core.DeviceScores.of(dev, d, z, dev == MainDevice.WATCH ? dhWindow(dec, d) : null,
                        dev == MainDevice.PHONE ? dhPhoneWindow(ph, d) : null, 9000, 41);
                all.append(d).append(dev).append(':').append(dsText(r)).append('\n');
            }
        }
        // the code review of #467 changed only the phone's reason for leaving out Training volume: the old text back, the same fingerprint
        // issue #117: the watch's Previous day activity line says which way it is off; the old line back, the same fingerprint
        check("history: the watch's days say which way Previous day activity is off (#117)", PREV_LINE.matcher(all).find());
        String asOnDev = prevLineAsOnDev(all.toString()).replace(app.openring.core.DeviceScores.STEP_KCAL_LEFT_OUT, "This phone counts no calories.");
        check("history: the new reason for the left out Training volume is in the phone's days", all.indexOf(app.openring.core.DeviceScores.STEP_KCAL_LEFT_OUT) >= 0);
        check("history: the dials' scores without a ring are as before, 40 days of watch and phone (fingerprint from dev)", sha(asOnDev).equals(DS_FINGERPRINT), sha(asOnDev));
        check("history: the ring's own scores are as before (9,000 seeded inputs)", ringFingerprint().equals("c637f65e2f4c7b3d94253c54f8610d1199a7c1dada3dfd04e51251776bd6795e"));

        LocalDate first = DS_DAY.minusDays(29);
        app.openring.core.DeviceHistory h = app.openring.core.DeviceHistory.of(MainDevice.WATCH, first, DS_DAY, z, dhAll(dec), null, 9000, 41);
        int diff = 0;
        String firstDiff = null;
        for (LocalDate d = first; !d.isAfter(DS_DAY); d = d.plusDays(1)) {
            String a = dsText(app.openring.core.DeviceScores.of(MainDevice.WATCH, d, z, dhWindow(dec, d), null, 9000, 41)), b = dsText(h.result(d));
            if (!a.equals(b)) {
                diff++;
                if (firstDiff == null) firstDiff = d + ": " + a + " / " + b;
            }
        }
        check("history: each of 30 days has exactly the dial's scores (all parts, left out parts, steps), a clock change day included", diff == 0, firstDiff);
        // the phone's rows from 35 days before the first day, as the day load reads them
        MainDevice.Phone all30 = new MainDevice.Phone();
        double pFrom = app.openring.core.DeviceHistory.rowsFrom(first, z) + 86400;
        for (double[] i : ph) if (i[1] > pFrom && i[0] < DS_DAY.plusDays(1).atStartOfDay(z).toEpochSecond()) all30.intervals.add(i);
        app.openring.core.DeviceHistory hp = app.openring.core.DeviceHistory.of(MainDevice.PHONE, first, DS_DAY, z, null, all30, 9000, 41);
        diff = 0;
        for (LocalDate d = first; !d.isAfter(DS_DAY); d = d.plusDays(1)) {
            if (!dsText(app.openring.core.DeviceScores.of(MainDevice.PHONE, d, z, null, dhPhoneWindow(ph, d), 9000, 41)).equals(dsText(hp.result(d)))) diff++;
        }
        check("history: the phone's 30 days have exactly the dial's activity score and steps", diff == 0, diff);
        check("history: the phone has no nights, calories or workouts", hp.night(DS_DAY) == null && Double.isNaN(hp.kcal[29]) && hp.workouts[29] == 0
                && Double.isNaN(hp.workoutMin[29]) && Double.isNaN(hp.sleep[29]) && !Double.isNaN(hp.steps[29]) && !Double.isNaN(hp.activity[28]), hp.steps[29]);

        // ---- Today's Your day line from the watch's and the phone's days (owner's wish of 16 November)
        app.openring.core.DayLine.Facts wf = app.openring.core.DayLine.fromDevice(h, DS_DAY, false);
        int wi = h.index(DS_DAY);
        check("day line: the watch's facts are its own numbers of the day", wf.device == MainDevice.WATCH && same(wf.readiness, h.readiness[wi])
                && same(wf.sleepScore, h.sleep[wi]) && same(wf.asleepMin, h.asleepMin[wi]) && same(wf.rhr, h.rhr[wi]) && same(wf.steps, h.steps[wi])
                && same(wf.hardYesterdayMin, h.workoutMin[wi - 1]) && "Step goal".equals(wf.goalName) && Double.isNaN(wf.tempDev) && Double.isNaN(wf.hrv),
                wf.readiness + " " + wf.sleepScore + " " + wf.steps);
        check("day line: the watch's days before (up to 29) and its goal", wf.readinessBefore.length == Math.min(wi, 29) && same(wf.readinessBefore[wf.readinessBefore.length - 1], h.readiness[wi - 1])
                && same(wf.sleepBefore[0], h.sleep[wi - wf.sleepBefore.length]) && wf.goalBefore[wf.goalBefore.length - 1] == (h.steps[wi - 1] >= 9000)
                && Boolean.valueOf(h.steps[wi] >= 9000).equals(wf.goalToday), java.util.Arrays.toString(wf.goalBefore));
        check("day line: the watch's step goal and the steps of the days before (not worn: none)", wf.stepGoal == 9000
                && wf.stepsBefore.length == wf.readinessBefore.length && (h.wornMin[wi - 1] > 0 ? same(wf.stepsBefore[wf.stepsBefore.length - 1], h.steps[wi - 1])
                : Double.isNaN(wf.stepsBefore[wf.stepsBefore.length - 1])), wf.stepGoal + " " + java.util.Arrays.toString(wf.stepsBefore));
        double[] wd = h.debt(DS_DAY);
        check("day line: the watch's sleep debt and need, as its Sleep tab", wd[1] > 0 ? same(wf.debtMin, wd[0]) && same(wf.needMin, wd[2] * 60)
                : Double.isNaN(wf.debtMin), wf.debtMin + " " + wd[0]);
        check("day line: the watch's usual resting heart rate from its nights", !Double.isNaN(wf.rhrUsual), wf.rhrUsual);
        check("day line: the watch's day gets a sentence and a line", app.openring.core.DayLine.of(wf, new app.openring.core.DayLine.Memory(), false,
                java.util.Locale.UK).line != null);
        app.openring.core.DayLine.Facts pf = app.openring.core.DayLine.fromDevice(hp, DS_DAY, true);
        check("day line: the phone's facts are its steps, no sleep, no debt", pf.device == MainDevice.PHONE && same(pf.steps, hp.steps[29])
                && Double.isNaN(pf.sleepScore) && Double.isNaN(pf.debtMin) && Double.isNaN(pf.asleepMin), pf.steps);
        pf.sinceSyncH = 500;
        check("day line: the phone's day is never out of date and says its steps", app.openring.core.DayLine.decide(pf, java.util.Locale.UK).branch
                != app.openring.core.DayLine.STALE && app.openring.core.DayLine.decide(pf, java.util.Locale.UK).evidence.contains("steps"),
                app.openring.core.DayLine.decide(pf, java.util.Locale.UK).evidence);
        app.openring.core.DayLine.Facts outside = app.openring.core.DayLine.fromDevice(h, DS_DAY.plusDays(3), false);
        check("day line: a day outside the watch's days has no numbers", Double.isNaN(outside.readiness) && Double.isNaN(outside.steps));
        app.openring.core.DayLine.Facts firstDay = app.openring.core.DayLine.fromDevice(h, first, false);
        check("day line: the first day has no days before", firstDay.readinessBefore.length == 0 && Double.isNaN(firstDay.hardYesterdayMin));

        // ---- each series is the watch's own number of the day
        Map<LocalDate, Integer> steps = WatchDays.stepsPerDay(dec.steps, zones), kcal = WatchDays.kcalPerDay(dec.steps, zones);
        boolean ok = true;
        String bad = null;
        for (LocalDate d = first; !d.isAfter(DS_DAY); d = d.plusDays(1)) {
            int i = h.index(d);
            WatchDays.Night n = WatchDays.nightFor(dec.sleep, d, zones);
            WatchDays.NightHeart nh = n == null ? null : WatchDays.heartIn(dec.heart, n.start, n.end);
            double ds = d.atStartOfDay(z).toEpochSecond(), de = d.plusDays(1).atStartOfDay(z).toEpochSecond();
            double avg = app.openring.core.analysis.DayHeart.of(MainDevice.watch(dhAll(dec), ds, de).line(), ds, de).avg;
            int count = WatchDays.workoutsOn(dec.workouts, d, zones).size();
            boolean dayOk = same(h.steps[i], steps.containsKey(d) ? steps.get(d) : Double.NaN) && same(h.kcal[i], kcal.containsKey(d) ? kcal.get(d) : Double.NaN)
                    && same(h.asleepMin[i], n == null ? Double.NaN : n.asleepMin()) && same(h.rhr[i], nh == null || nh.lowest <= 0 ? Double.NaN : nh.lowest)
                    && same(h.dayHr[i], avg) && h.workouts[i] == count && sameNight(h.night(d).night, n)
                    && same(h.sleep[i], h.result(d).value("sleep")) && same(h.readiness[i], h.result(d).value("readiness"))
                    && same(h.activity[i], h.result(d).value("activity_score")) && same(h.night(d).score, h.sleep[i]);
            if (!dayOk && bad == null) bad = d + " steps " + h.steps[i] + " kcal " + h.kcal[i] + " asleep " + h.asleepMin[i] + " rhr " + h.rhr[i] + " hr " + h.dayHr[i];
            ok &= dayOk;
        }
        check("history: steps, calories, time asleep, resting and day heart rate, workouts and the night of each day are the watch's own", ok, bad);
        check("history: the demo has 30 nights, 30 days of steps and some workouts", app.openring.core.analysis.Stats.countFinite(h.asleepMin) == 30
                && app.openring.core.analysis.Stats.countFinite(h.steps) == 30 && app.openring.core.analysis.Stats.countFinite(h.workoutMin) == 30
                && h.workouts[1] + h.workouts[4] + h.workouts[7] > 0, app.openring.core.analysis.Stats.countFinite(h.asleepMin));
        double wm = 0;
        for (Records.Workout x : WatchDays.workoutsOn(dec.workouts, first.plusDays(1), zones)) wm += x.dur / 60.0;
        check("history: workout minutes are the day's workouts", same(h.workoutMin[1], wm), h.workoutMin[1]);

        // ---- slices, indices and the strip
        double[] w7 = h.last(h.steps, DS_DAY, 7);
        check("history: the last 7 days end at the day, oldest first", w7.length == 7 && w7[6] == h.steps[29] && w7[0] == h.steps[23]);
        double[] edge = h.last(h.steps, first.plusDays(2), 7);
        check("history: days before the first are NaN", Double.isNaN(edge[0]) && Double.isNaN(edge[3]) && edge[4] == h.steps[0] && edge[6] == h.steps[2]);
        check("history: index and result outside are -1 and null", h.index(first.minusDays(1)) == -1 && h.index(DS_DAY.plusDays(1)) == -1
                && h.result(DS_DAY.plusDays(1)) == null && h.index(DS_DAY) == 29 && h.size() == 30);
        check("history: nights of the weeks before the first day are there for debt and the usual", h.night(first.minusDays(20)) != null
                && h.night(first.minusDays(38)) != null && h.night(first.minusDays(app.openring.core.DeviceHistory.DEBT_BACK + 1)) == null
                && h.night(DS_DAY.plusDays(1)) == null);
        List<app.openring.core.DeviceHistory.NightRow> strip = h.nights(DS_DAY.minusDays(30), DS_DAY);
        check("history: the strip's nights, oldest first", strip.size() == 31 && strip.get(0).day.equals(DS_DAY.minusDays(30)) && strip.get(30).day.equals(DS_DAY), strip.size());

        // ---- the usual resting heart rate, sleep debt and cardio capacity
        double[] prior = new double[14];
        for (int k = 0; k < 14; k++) {
            WatchDays.Night n = WatchDays.nightFor(dec.sleep, DS_DAY.minusDays(14 - k), zones);
            prior[k] = n == null ? Double.NaN : WatchDays.heartIn(dec.heart, n.start, n.end).lowest;
        }
        check("history: the usual is the average lowest of the 14 nights before", same(h.usualRhr(DS_DAY), app.openring.core.analysis.Stats.mean(prior)), h.usualRhr(DS_DAY));
        app.openring.core.DeviceHistory few = app.openring.core.DeviceHistory.of(MainDevice.WATCH, DS_DAY.minusDays(2), DS_DAY, z, dsWatch(3, 200, true, true), null, 10000, 40);
        check("history: no usual with fewer than 3 nights before", Double.isNaN(few.usualRhr(DS_DAY)) && !Double.isNaN(few.rhr[2]), few.usualRhr(DS_DAY));
        double[] debt = h.debt(DS_DAY);
        int[] act = new int[14], need = new int[14];
        for (int i = 0; i < 14; i++) {
            WatchDays.Night n = WatchDays.nightFor(dec.sleep, DS_DAY.minusDays(i), zones);
            act[i] = n == null ? 0 : n.asleepMin() * 60;
            double[] pr = new double[90];
            Arrays.fill(pr, Double.NaN);
            // the ring's rule (Analyzer): the 90 nights before each of the 14 days, whatever the history's first day
            for (int k = 0; k < 90; k++) {
                LocalDate pd = DS_DAY.minusDays(i + k + 1);
                WatchDays.Night p = WatchDays.nightFor(dec.sleep, pd, zones);
                pr[k] = p == null ? Double.NaN : p.asleepMin() * 60.0;
            }
            need[i] = app.openring.core.analysis.Wellness.sleepNeedS(pr);
        }
        double[] want = app.openring.core.analysis.Wellness.sleepDebt(act, need);
        check("history: sleep debt is the ring's rule on the watch's nights", debt[0] == want[0] / 60 && debt[1] == want[1] && debt[2] == need[0] / 3600.0,
                debt[0] + " " + debt[1] + " " + debt[2]);
        check("history: five weeks of 7 to 8 hour nights, a valid and small debt", debt[1] == 1 && debt[0] < 180, debt[0]);
        double[] fewDebt = few.debt(DS_DAY);
        check("history: debt needs five nights", fewDebt[1] == 0 && fewDebt[2] == 8, fewDebt[1]);
        // a short week: 14 nights of 5 hours, the need 8 hours: a high debt
        MainDevice.Watch shortW = new MainDevice.Watch();
        for (int k = 0; k < 14; k++) dsNight(shortW, DS_DAY.minusDays(k), new int[][] {{Records.LIGHT, 180}, {Records.DEEP, 60}, {Records.REM, 60}}, 1, 0, true);
        double[] sd = app.openring.core.DeviceHistory.of(MainDevice.WATCH, DS_DAY.minusDays(29), DS_DAY, z, shortW, null, 10000, 40).debt(DS_DAY);
        check("history: two weeks of 5 hours against 8: a high debt", sd[1] == 1 && sd[0] >= 540, sd[0]);
        check("history: cardio capacity from the age and the night's lowest reading (the ring's Uth method)",
                same(h.vo2max(DS_DAY, 41), app.openring.core.analysis.Wellness.vo2maxUth(41, h.rhr[29])) && Double.isNaN(few.vo2max(DS_DAY.plusDays(1), 41))
                && Double.isNaN(h.vo2max(DS_DAY.minusDays(200), 41)), h.vo2max(DS_DAY, 41));

        // ---- the nights of a day computed once equal nightFor, also with overlapping pieces, a gap, a day sleep and an evening
        MainDevice.Watch odd = new MainDevice.Watch();
        odd.sleep.addAll(dec.sleep);
        long t = at(DS_DAY, 13, 0, z);
        odd.sleep.add(new Records.Sleep(t, 3600, Records.LIGHT)); // a nap ending before 18:00: longer than none, but not the night
        odd.sleep.add(new Records.Sleep(at(DS_DAY, 19, 0, z), 1800, Records.LIGHT)); // ends after 18:00: not a night of this day
        odd.sleep.add(new Records.Sleep(at(DS_DAY.minusDays(3), 2, 0, z), 7200, Records.DEEP)); // overlaps the night
        odd.sleep.add(new Records.Sleep(at(DS_DAY.minusDays(5), 9, 0, z), 900, Records.REM)); // after a gap of more than 2 hours
        TreeMap<LocalDate, WatchDays.Night> map = WatchDays.nights(odd.sleep, DS_DAY.minusDays(69), DS_DAY.plusDays(1), zones);
        ok = true;
        for (LocalDate d = DS_DAY.minusDays(69); !d.isAfter(DS_DAY.plusDays(1)); d = d.plusDays(1)) ok &= sameNight(map.get(d), WatchDays.nightFor(odd.sleep, d, zones));
        check("history: nights worked out once are each day's nightFor (70 days, odd pieces)", ok);
        check("history: no sleep rows, no nights", WatchDays.nights(new ArrayList<Records.Sleep>(), DS_DAY, DS_DAY, zones).isEmpty());

        // ---- Further analysis: every night of a period with its score and heart rate
        List<app.openring.core.DeviceHistory.NightRow> rows = app.openring.core.DeviceHistory.nightRows(dec.sleep, dec.heart, first, DS_DAY, z, 41, true);
        ok = rows.size() == 30;
        for (app.openring.core.DeviceHistory.NightRow r : rows) ok &= same(r.score, h.night(r.day).score) && r.lowest == h.night(r.day).lowest
                && r.lowestAt == h.night(r.day).lowestAt && same(r.average, h.night(r.day).average);
        check("history: Further analysis has the same nights, scores and heart rates as the charts", ok, rows.size());
        check("history: Further analysis without nights is empty", app.openring.core.DeviceHistory.nightRows(new ArrayList<Records.Sleep>(), dec.heart, first, DS_DAY, z, 41, true).isEmpty());
        // two years of nights in one go: worked out quickly
        MainDevice.Watch two = new MainDevice.Watch();
        for (int k = 0; k < 730; k++) dsNight(two, DS_DAY.minusDays(k), new int[][] {{Records.LIGHT, 60}, {Records.DEEP, 60}, {Records.LIGHT, 90}, {Records.REM, 40},
            {Records.AWAKE, 3}, {Records.LIGHT, 120}, {Records.REM, 60}}, 23, 15, true);
        long t0 = System.nanoTime();
        List<app.openring.core.DeviceHistory.NightRow> years = app.openring.core.DeviceHistory.nightRows(two.sleep, two.heart, DS_DAY.minusDays(729), DS_DAY, z, 41, true);
        double sec = (System.nanoTime() - t0) / 1e9;
        System.out.println("    history: two years of watch nights (" + two.sleep.size() + " pieces, " + two.heart.size() + " heart rates) in " + String.format("%.2f", sec) + " s");
        check("history: two years of nights for All time, each with a score", years.size() == 730 && !Double.isNaN(years.get(0).score) && sec < 20, years.size());

        // ---- nothing at all, and the gate
        app.openring.core.DeviceHistory none = app.openring.core.DeviceHistory.of(MainDevice.WATCH, first, DS_DAY, z, null, null, 0, 40);
        check("history: no rows, no values and no crash", app.openring.core.analysis.Stats.countFinite(none.steps) == 0 && none.night(DS_DAY) == null
                && Double.isNaN(none.usualRhr(DS_DAY)) && none.debt(DS_DAY)[1] == 0 && none.goal == 10000 && none.result(DS_DAY).activity == null);
        check("history: with a ring never (its own charts stay), else the watch, else the phone", app.openring.core.DeviceHistory.device(true, true, true) == -1
                && app.openring.core.DeviceHistory.device(true, false, true) == -1 && app.openring.core.DeviceHistory.device(true, true, false) == -1
                && app.openring.core.DeviceHistory.device(false, true, true) == MainDevice.WATCH && app.openring.core.DeviceHistory.device(false, false, true) == MainDevice.PHONE
                && app.openring.core.DeviceHistory.device(false, false, false) == -1);

        // ---- texts
        java.util.Locale us = java.util.Locale.US;
        check("history: the readout of a day", app.openring.core.DeviceHistory.tip(LocalDate.of(2026, 11, 3), app.openring.core.DeviceHistory.stepsText(8412, us), us)
                .equals("Tue 3.11.  8,412 steps"), app.openring.core.DeviceHistory.tip(LocalDate.of(2026, 11, 3), "x", us));
        app.openring.core.DeviceHistory.NightRow nr = h.night(DS_DAY);
        String times = app.openring.core.DeviceHistory.timesText(nr, z);
        check("history: a night's sleep times", times.matches("\\d\\d:\\d\\d to \\d\\d:\\d\\d, \\d+h \\d+m asleep") && plain(times), times);
        check("history: no night", app.openring.core.DeviceHistory.timesText(null, z).equals("No night from the watch"));
        ok = plain(app.openring.core.DeviceHistory.FROM_WATCH) && plain(app.openring.core.DeviceHistory.FROM_PHONE) && plain(times);
        for (String s : app.openring.ui.Explain.historyTexts()) ok &= plain(s) && !s.isEmpty();
        check("history: texts plain, no dashes as punctuation", ok);
        // the texts under the charts are the ones under the dials, word for word as before
        check("history: the texts under the charts", app.openring.core.DeviceHistory.FROM_WATCH.equals("From your watch")
                && app.openring.core.DeviceHistory.FROM_PHONE.equals("From this phone's steps")
                && app.openring.core.DeviceHistory.FROM_WATCH.equals(app.openring.core.DeviceScores.FROM_WATCH) && app.openring.core.DeviceHistory.FROM_PHONE.equals(app.openring.core.DeviceScores.FROM_PHONE));
        // the watch's rule numbers come from the ring's rules, with the values they had typed before
        check("history: sleep debt reads 103 nights back, the ring's balance window less the day", app.openring.core.DeviceHistory.DEBT_BACK == 13 + 90
                && app.openring.core.DeviceHistory.DEBT_BACK == app.openring.core.analysis.Wellness.BALANCE_BACK - 1, app.openring.core.DeviceHistory.DEBT_BACK);
        check("history: the usual resting heart rate's 14 nights and 3 at least are the baselines' numbers", app.openring.core.analysis.Baselines.RHR_NIGHTS == 14
                && app.openring.core.analysis.Baselines.MIN_NIGHTS == 3);
        // ---- a watch that does not tell REM from light sleep (owner's report of 13 November)
        Records.Decoded noRem = Records.decode(dhBodies(WatchDemo.history(DS_DAY, 70, at(DS_DAY, 10, 0, z), z, new Random(251), false)), dhCaps(
                WatchDemo.history(DS_DAY, 70, at(DS_DAY, 10, 0, z), z, new Random(251), false)));
        check("REM: a watch with REM records tells REM apart, the Steel HR's kind does not", WatchDays.tellsRem(dec.sleep) && !WatchDays.tellsRem(noRem.sleep)
                && !WatchDays.tellsRem(new ArrayList<Records.Sleep>()));
        WatchDays.Night with = WatchDays.nightFor(dec.sleep, DS_DAY, zones), without = WatchDays.nightFor(noRem.sleep, DS_DAY, zones);
        check("REM: the demo without REM is the same night, its REM as light", without.remMin == 0 && without.lightMin == with.lightMin + with.remMin
                && without.deepMin == with.deepMin && without.awakeMin == with.awakeMin && without.asleepMin() == with.asleepMin()
                && noRem.steps.size() == dec.steps.size() && noRem.heart.size() == dec.heart.size(), without.lightMin);
        app.openring.core.DeviceScores.Result nrs = app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY, z, dhWindow(noRem, DS_DAY), null, 9000, 41, false);
        check("REM: without REM the sleep score has no REM part", nrs.sleep != null && nrs.sleep.get("rem") == null && nrs.sleep.get("deep") != null
                && keys(nrs.sleep).equals("total,efficiency,restfulness,deep,timing"), keys(nrs.sleep));
        check("REM: its weight is shared out like any left out part", nrs.sleep.value == weighted(nrs.sleep), nrs.sleep.value);
        check("REM: the Left out card says why, once", leftKeys(nrs.sleepLeft).equals("restless,rem,latency")
                && nrs.sleepLeft.get(1).why.equals(app.openring.core.DeviceScores.REM_LEFT) && plain(app.openring.core.DeviceScores.REM_LEFT), leftKeys(nrs.sleepLeft));
        app.openring.core.DeviceScores.Result asIf = app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY, z, dhWindow(noRem, DS_DAY), null, 9000, 41, true);
        check("REM: the same night scored as if it had REM gets a REM part of 0 (the warning the owner saw)", asIf.sleep.get("rem") != null
                && asIf.sleep.get("rem").score == 0 && asIf.sleep.value < nrs.sleep.value, asIf.sleep.value + " " + nrs.sleep.value);
        check("REM: readiness takes the score without REM", nrs.readiness.get("sleep").score == nrs.sleep.value);
        check("REM: a watch with REM keeps its REM part", app.openring.core.DeviceScores.of(MainDevice.WATCH, DS_DAY, z, dhWindow(dec, DS_DAY), null, 9000, 41, true)
                .sleep.get("rem") != null);
        app.openring.core.DeviceHistory hn = app.openring.core.DeviceHistory.of(MainDevice.WATCH, first, DS_DAY, z, dhAll(noRem), null, 9000, 41, false);
        diff = 0;
        for (LocalDate d = first; !d.isAfter(DS_DAY); d = d.plusDays(1)) {
            if (!dsText(app.openring.core.DeviceScores.of(MainDevice.WATCH, d, z, dhWindow(noRem, d), null, 9000, 41, false)).equals(dsText(hn.result(d)))) diff++;
        }
        check("REM: the history without REM has each day's dial", diff == 0 && !hn.rem.any() && h.rem.any(), diff);
        check("REM: its nights are marked as without REM", app.openring.core.analysis.Scores.NO_REM.equals(hn.night(DS_DAY).fields.stageSource)
                && "watch".equals(h.night(DS_DAY).fields.stageSource), hn.night(DS_DAY).fields.stageSource);
        List<app.openring.core.DeviceHistory.NightRow> nrRows = app.openring.core.DeviceHistory.nightRows(noRem.sleep, noRem.heart, first, DS_DAY, z, 41, false);
        check("REM: Further analysis without REM has the charts' scores", same(nrRows.get(29).score, hn.sleep[29]) && same(hn.sleep[29], nrs.sleep.value), nrRows.get(29).score);
        app.openring.core.analysis.Night ringNight = new app.openring.core.analysis.Night();
        ringNight.asleepMin = 420;
        ringNight.remMin = 0;
        ringNight.deepMin = 60;
        ringNight.stageSource = "ring";
        check("REM: a ring night with no REM still scores its REM part (ring nights unchanged)", app.openring.core.analysis.Scores.sleep(ringNight, 0, 40).get("rem") != null);
        check("history: the mean of a series skips days without a value", app.openring.core.DeviceHistory.mean(new double[] {Double.NaN, 4, 6}) == 5
                && Double.isNaN(app.openring.core.DeviceHistory.mean(new double[] {Double.NaN})));
    }

    // ------------------------------------------------------------------------------------ code review of #389

    /** The rows of {@code all} as the day load reads them for the dial of {@code d} in {@code z} (35 days, an hour and a day before, to its end). */
    static MainDevice.Watch wWindow(MainDevice.Watch all, LocalDate d, ZoneId z) {
        double ds = d.atStartOfDay(z).toEpochSecond(), de = d.plusDays(1).atStartOfDay(z).toEpochSecond();
        double wf = ds - (app.openring.core.DeviceScores.DAYS - 1) * 86400.0 - 3600 - 86400;
        MainDevice.Watch w = new MainDevice.Watch();
        for (Records.Steps s : all.steps) if (s.start >= Math.floor(wf) && s.start < Math.ceil(de)) w.steps.add(s);
        for (Records.Heart h : all.heart) if (h.t >= Math.floor(wf) && h.t < Math.ceil(de)) w.heart.add(h);
        for (Records.Sleep s : all.sleep) if (s.start + s.dur > Math.floor(wf) && s.start < Math.ceil(de)) w.sleep.add(s);
        for (Records.Workout x : all.workouts) if (x.start >= Math.floor(wf) && x.start < Math.ceil(de)) w.workouts.add(x);
        return w;
    }

    /** A night of {@code hours} ending on {@code day} at 07:00, with REM pieces or (the Steel HR's kind) light in their place. */
    static void rvNight(MainDevice.Watch w, LocalDate day, double hours, boolean rem) {
        int mins = (int) Math.round(hours * 60);
        int[][] p = rem ? new int[][] {{Records.LIGHT, mins / 2}, {Records.DEEP, mins / 4}, {Records.REM, mins - mins / 2 - mins / 4}}
                : new int[][] {{Records.LIGHT, mins / 2}, {Records.DEEP, mins / 4}, {Records.LIGHT, mins - mins / 2 - mins / 4}};
        long end = at(day, 7, 0, DS_ZONE), t = end - mins * 60L;
        for (int[] x : p) {
            w.sleep.add(new Records.Sleep(t, x[1] * 60, x[0]));
            t += x[1] * 60L;
        }
        for (long u = end - mins * 60L; u < end; u += 600) w.heart.add(new Records.Heart(u, 55));
    }

    static void review389() throws Exception {
        final ZoneId z = DS_ZONE;
        // ---- 1. the recent nights strip: every night in it has the score its dial shows (80 identical nights)
        MainDevice.Watch same = dsWatch(80, 200, true, true);
        LocalDate[] range = app.openring.core.DeviceHistory.range(DS_DAY, DS_DAY);
        LocalDate first = range[0];
        app.openring.core.DeviceHistory h = app.openring.core.DeviceHistory.of(MainDevice.WATCH, range[0], range[1], z, same, null, 10000, 40);
        List<app.openring.core.DeviceHistory.NightRow> strip = h.strip(DS_DAY);
        boolean ok = strip.size() == 31 && strip.get(0).day.equals(DS_DAY.minusDays(30)) && range[1].equals(DS_DAY);
        String bad = null;
        for (app.openring.core.DeviceHistory.NightRow r : strip) {
            double dial = app.openring.core.DeviceScores.of(MainDevice.WATCH, r.day, z, wWindow(same, r.day, z), null, 10000, 40).value("sleep");
            if (!same(r.score, dial) || Double.isNaN(r.score)) {
                ok = false;
                if (bad == null) bad = r.day + " strip " + r.score + " dial " + dial;
            }
        }
        check("review #389: every night of the recent nights strip has its dial's score, the oldest too", ok, bad);
        LocalDate[] old = app.openring.core.DeviceHistory.range(DS_DAY.minusDays(60), DS_DAY);
        LocalDate[] future = app.openring.core.DeviceHistory.range(DS_DAY.plusDays(2), DS_DAY);
        check("review #389: the range reaches 30 nights back and 30 ahead, at most today, never before the shown day", old[0].equals(DS_DAY.minusDays(90))
                && old[1].equals(DS_DAY.minusDays(30)) && future[1].equals(DS_DAY.plusDays(2)) && h.size() == 31 && h.last(h.sleep, DS_DAY, 30)[0] == h.sleep[1]);

        // ---- 2. REM decided per night: a Steel HR before a watch with REM, and the other way round
        MainDevice.Watch steelFirst = new MainDevice.Watch(), remFirst = new MainDevice.Watch();
        for (int k = 60; k >= 0; k--) {
            rvNight(steelFirst, DS_DAY.minusDays(k), 7.5, k <= 30);
            rvNight(remFirst, DS_DAY.minusDays(k), 7.5, k > 30);
        }
        // each watch's own rows: the rule is per watch (WatchStore.rem reads them per device)
        List<Records.Sleep> steelRows = new ArrayList<Records.Sleep>(), scanRows = new ArrayList<Records.Sleep>();
        long cut = at(DS_DAY.minusDays(31), 12, 0, z);
        for (Records.Sleep x : steelFirst.sleep) (x.start < cut ? steelRows : scanRows).add(x);
        WatchDays.Rem steelThenScan = WatchDays.Rem.of(steelRows, scanRows);
        List<Records.Sleep> scanRows2 = new ArrayList<Records.Sleep>(), steelRows2 = new ArrayList<Records.Sleep>();
        for (Records.Sleep x : remFirst.sleep) (x.start < cut ? scanRows2 : steelRows2).add(x);
        WatchDays.Rem scanThenSteel = WatchDays.Rem.of(scanRows2, steelRows2);
        LocalDate from = DS_DAY.minusDays(45);
        app.openring.core.DeviceHistory.DayZones fz = app.openring.core.DeviceHistory.fixed(z);
        app.openring.core.DeviceHistory hs = app.openring.core.DeviceHistory.of(MainDevice.WATCH, from, DS_DAY, fz, steelFirst, null, 10000, 40, steelThenScan);
        check("review #389: Steel HR nights before a watch with REM keep Light and REM, no REM part of 0", hs.result(DS_DAY.minusDays(40)).sleep.get("rem") == null
                && app.openring.core.analysis.Scores.NO_REM.equals(hs.night(DS_DAY.minusDays(40)).fields.stageSource), keys(hs.result(DS_DAY.minusDays(40)).sleep));
        check("review #389: the watch with REM keeps its REM part from its first REM night on", hs.result(DS_DAY.minusDays(30)).sleep.get("rem") != null
                && hs.result(DS_DAY).sleep.get("rem") != null && "watch".equals(hs.night(DS_DAY).fields.stageSource), keys(hs.result(DS_DAY).sleep));
        app.openring.core.DeviceHistory hr = app.openring.core.DeviceHistory.of(MainDevice.WATCH, from, DS_DAY, fz, remFirst, null, 10000, 40, scanThenSteel);
        check("review #389: the other order, a Steel HR after a watch with REM: its nights have no REM part", hr.result(DS_DAY.minusDays(10)).sleep.get("rem") == null
                && hr.result(DS_DAY.minusDays(40)).sleep.get("rem") != null, keys(hr.result(DS_DAY.minusDays(10)).sleep));
        // each day still is its dial with the same rule, and Further analysis and the night objects follow it per night
        int remDiff = 0;
        for (LocalDate d = from; !d.isAfter(DS_DAY); d = d.plusDays(1)) {
            if (!dsText(app.openring.core.DeviceScores.of(MainDevice.WATCH, d, z, wWindow(steelFirst, d, z), null, 10000, 40, steelThenScan)).equals(dsText(hs.result(d)))) remDiff++;
            if (!dsText(app.openring.core.DeviceScores.of(MainDevice.WATCH, d, z, wWindow(remFirst, d, z), null, 10000, 40, scanThenSteel)).equals(dsText(hr.result(d)))) remDiff++;
        }
        check("review #389: with REM decided per night each day is still its dial, both orders", remDiff == 0, remDiff);
        List<app.openring.core.DeviceHistory.NightRow> mixed = app.openring.core.DeviceHistory.nightRows(steelFirst.sleep, steelFirst.heart, from, DS_DAY, fz, 40, steelThenScan);
        boolean perNight = mixed.size() == 46;
        for (app.openring.core.DeviceHistory.NightRow r : mixed) perNight &= same(r.score, hs.night(r.day).score)
                && r.fields.stageSource.equals(r.day.isBefore(DS_DAY.minusDays(30)) ? app.openring.core.analysis.Scores.NO_REM : "watch");
        check("review #389: Further analysis decides REM per night too, with the charts' scores", perNight, mixed.size());
        check("review #389: the rule: no REM watch, one answer, a watch's span from its first REM record", !WatchDays.Rem.of(steelRows).any()
                && WatchDays.Rem.of(true) == WatchDays.Rem.ALWAYS && WatchDays.Rem.of(false) == WatchDays.Rem.NEVER && WatchDays.Rem.ALWAYS.tells(0, 1)
                && !WatchDays.Rem.NEVER.tells(0, Long.MAX_VALUE) && !WatchDays.Rem.ALWAYS.tells(null) && steelThenScan.any()
                && !steelThenScan.tells(WatchDays.nightFor(steelFirst.sleep, DS_DAY.minusDays(31), zones(z)))
                && steelThenScan.tells(WatchDays.nightFor(steelFirst.sleep, DS_DAY.minusDays(30), zones(z))));

        // ---- 3. sleep debt by the ring's rule: 90 nights before each of the 14 days (Analyzer reads 104 days back)
        MainDevice.Watch debtW = new MainDevice.Watch();
        for (int k = 120; k >= 0; k--) rvNight(debtW, DS_DAY.minusDays(k), k >= 40 ? 9 : 6.5, true);
        app.openring.core.DeviceHistory hd = app.openring.core.DeviceHistory.of(MainDevice.WATCH, first, DS_DAY, z, debtW, null, 10000, 40);
        WatchDays.Zones zz = zones(z);
        int[] act = new int[14], need = new int[14];
        for (int i = 0; i < 14; i++) {
            WatchDays.Night n = WatchDays.nightFor(debtW.sleep, DS_DAY.minusDays(i), zz);
            act[i] = n == null ? 0 : n.asleepMin() * 60;
            double[] pr = new double[90];
            for (int k = 0; k < 90; k++) {
                WatchDays.Night p = WatchDays.nightFor(debtW.sleep, DS_DAY.minusDays(i + k + 1), zz);
                pr[k] = p == null ? Double.NaN : p.asleepMin() * 60.0;
            }
            need[i] = app.openring.core.analysis.Wellness.sleepNeedS(pr);
        }
        double[] want = app.openring.core.analysis.Wellness.sleepDebt(act, need), got = hd.debt(DS_DAY);
        check("review #389: sleep debt follows the ring's rule, 90 nights before each of the 14 days", got[0] == want[0] / 60 && got[1] == want[1]
                && got[2] == need[0] / 3600.0 && need[0] == 8 * 3600, got[0] + " " + got[2] + " want " + want[0] / 60 + " " + need[0] / 3600.0);

        // ---- 4. a week in another zone: each day's point is that day's dial in the day's own zone
        Records.Decoded dec = dhDemo(70);
        final ZoneId ny = ZoneId.of("America/New_York");
        final LocalDate tripFrom = DS_DAY.minusDays(12), tripTo = DS_DAY.minusDays(6);
        MainDevice.Watch all = dhAll(dec);
        app.openring.core.DeviceHistory.DayZones trip = new app.openring.core.DeviceHistory.DayZones() {
            @Override
            public ZoneId of(LocalDate day) {
                return !day.isBefore(tripFrom) && !day.isAfter(tripTo) ? ny : DS_ZONE;
            }
        };
        app.openring.core.DeviceHistory ht = app.openring.core.DeviceHistory.of(MainDevice.WATCH, first, DS_DAY, trip, all, null, 9000, 41, WatchDays.Rem.ALWAYS);
        int diff = 0;
        String firstDiff = null;
        for (LocalDate d = first; !d.isAfter(DS_DAY); d = d.plusDays(1)) {
            ZoneId dz = !d.isBefore(tripFrom) && !d.isAfter(tripTo) ? ny : z;
            String a = dsText(app.openring.core.DeviceScores.of(MainDevice.WATCH, d, dz, wWindow(all, d, dz), null, 9000, 41)), b = dsText(ht.result(d));
            if (!a.equals(b)) {
                diff++;
                if (firstDiff == null) firstDiff = d.toString();
            }
        }
        check("review #389: after a week in another zone each day's point is its dial (the day's own zone)", diff == 0, diff + " days, first " + firstDiff);
        Map<LocalDate, Integer> nySteps = WatchDays.stepsPerDay(dec.steps, zones(ny));
        boolean tripOk = true;
        for (LocalDate d = tripFrom; !d.isAfter(tripTo); d = d.plusDays(1)) {
            tripOk &= same(ht.steps[ht.index(d)], nySteps.get(d)) && sameNight(ht.night(d).night, WatchDays.nightFor(dec.sleep, d, zones(ny)))
                    && ht.night(d).zone.equals(ny) && ht.zone(d).equals(ny);
        }
        check("review #389: the trip's days count steps and nights by their own midnights", tripOk && ht.night(DS_DAY).zone.equals(DS_ZONE) && ht.zone.equals(DS_ZONE));
        List<app.openring.core.DeviceHistory.NightRow> tripRows = app.openring.core.DeviceHistory.nightRows(dec.sleep, dec.heart, first, DS_DAY, trip, 41, WatchDays.Rem.ALWAYS);
        boolean fa = tripRows.size() == 31;
        for (app.openring.core.DeviceHistory.NightRow r : tripRows) fa &= same(r.score, ht.night(r.day).score) && r.lowest == ht.night(r.day).lowest && r.zone.equals(ht.zone(r.day));
        check("review #389: Further analysis has each night in its day's zone, with the charts' scores", fa, tripRows.size());
        double rf = app.openring.core.DeviceHistory.rowsFrom(first, DS_DAY, trip);
        check("review #389: the rows are read from the earliest day any zone reads", rf == Math.min(app.openring.core.DeviceHistory.rowsFrom(first, DS_ZONE),
                app.openring.core.DeviceHistory.rowsFrom(tripFrom, ny)) && app.openring.core.DeviceHistory.sleepFrom(first, trip)
                <= first.minusDays(103).atStartOfDay(DS_ZONE).toEpochSecond() - 86400, rf);

        // ---- 5. the heart rates of each night by a binary search give what going through every row gave
        Random rnd = new Random(389);
        List<Records.Heart> hrRows = new ArrayList<Records.Heart>();
        long base = at(DS_DAY, 0, 0, z);
        for (int i = 0; i < 3000; i++) hrRows.add(new Records.Heart(base + rnd.nextInt(5 * 86400) / 60 * 60, 40 + rnd.nextInt(60)));
        WatchDays.HeartIndex hix = new WatchDays.HeartIndex(hrRows);
        boolean hsame = true;
        for (int i = 0; i < 300; i++) {
            long a = base + rnd.nextInt(5 * 86400) - 3600, b = a + rnd.nextInt(12 * 3600);
            WatchDays.NightHeart x = WatchDays.heartIn(hrRows, a, b), y = hix.in(a, b);
            boolean pts = x.points.size() == y.points.size();
            for (int j = 0; pts && j < x.points.size(); j++) pts = Arrays.equals(x.points.get(j), y.points.get(j));
            hsame &= pts && x.lowest == y.lowest && x.lowestAt == y.lowestAt && same(x.average, y.average);
        }
        check("review #389: the sorted heart rates give each night's readings, lowest and average as before (300 windows)", hsame
                && new WatchDays.HeartIndex(new ArrayList<Records.Heart>()).in(0, Long.MAX_VALUE).lowest == -1);
        // two years with a heart rate every 10 minutes, day and night
        MainDevice.Watch two = new MainDevice.Watch();
        for (int k = 0; k < 730; k++) rvNight(two, DS_DAY.minusDays(k), 7.5, true);
        two.heart.clear();
        for (long u = at(DS_DAY.minusDays(731), 0, 0, z); u < at(DS_DAY, 12, 0, z); u += 600) two.heart.add(new Records.Heart(u, 60 + (int) (u / 600 % 9)));
        long t0 = System.nanoTime();
        List<app.openring.core.DeviceHistory.NightRow> years = app.openring.core.DeviceHistory.nightRows(two.sleep, two.heart, LocalDate.of(2000, 1, 1), DS_DAY, fz, 41, WatchDays.Rem.ALWAYS);
        double sec = (System.nanoTime() - t0) / 1e9;
        System.out.println("    review #389: All time, two years of nights with " + two.heart.size() + " heart rates in " + String.format("%.2f", sec) + " s");
        WatchDays.Night n0 = WatchDays.nightFor(two.sleep, DS_DAY, zones(z));
        check("review #389: All time over two years of heart rates, each night's lowest as before", years.size() == 730 && sec < 10
                && years.get(729).lowest == WatchDays.heartIn(two.heart, n0.start, n0.end).lowest, years.size());
    }

    /** One zone for every time. */
    static WatchDays.Zones zones(final ZoneId z) {
        return new WatchDays.Zones() {
            @Override
            public ZoneId at(double unix) {
                return z;
            }
        };
    }

    static List<byte[]> dhBodies(List<WatchDemo.Msg> msgs) {
        List<byte[]> out = new ArrayList<byte[]>();
        for (WatchDemo.Msg m : msgs) out.add(m.body);
        return out;
    }

    static List<Long> dhCaps(List<WatchDemo.Msg> msgs) {
        List<Long> out = new ArrayList<Long>();
        for (WatchDemo.Msg m : msgs) out.add(m.captured);
        return out;
    }

    // ------------------------------------------------------------- every route that read only the ring (14 November)

    /**
     * The owner's report of 14 November (the Screen tab showed no sleep with only the watch): one rule for which device's night a
     * day shows, the one the Sleep tab uses, and the minutes worn of the device's days that the badges count.
     */
    static void routes251() {
        int[] mains = {MainDevice.RING, MainDevice.WATCH, MainDevice.PHONE, 7};
        boolean table = true;
        StringBuilder bad = new StringBuilder();
        for (int main : mains) {
            for (int r = 0; r < 2; r++) {
                for (int w = 0; w < 2; w++) {
                    boolean ring = r == 1, watch = w == 1;
                    // the rule as #319 wrote it in MainDevice.of: the watch's night when the watch is main or the ring has none
                    int want = watch && (main == MainDevice.WATCH || !ring) ? MainDevice.WATCH : ring ? MainDevice.RING : -1;
                    int got = MainDevice.nightFrom(main, ring, watch);
                    if (got != want) {
                        table = false;
                        bad.append(main).append(ring).append(watch).append("->").append(got).append(' ');
                    }
                }
            }
        }
        check("routes: the night shown is the main device's, else the other's (every main device, with and without each night)", table, bad);
        check("routes: with only the ring its night, always", MainDevice.nightFrom(MainDevice.RING, true, false) == MainDevice.RING
                && MainDevice.nightFrom(MainDevice.WATCH, true, false) == MainDevice.RING && MainDevice.nightFrom(MainDevice.PHONE, true, false) == MainDevice.RING);
        check("routes: with only the watch its night, whatever the main device", MainDevice.nightFrom(MainDevice.RING, false, true) == MainDevice.WATCH
                && MainDevice.nightFrom(MainDevice.PHONE, false, true) == MainDevice.WATCH && MainDevice.nightFrom(MainDevice.WATCH, false, true) == MainDevice.WATCH);
        check("routes: no night from either, none", MainDevice.nightFrom(MainDevice.WATCH, false, false) == -1);

        // the Sleep tab's day (MainDevice.of) shows the watch's night exactly when the rule says so
        final ZoneId z = DS_ZONE;
        Records.Decoded dec = dhDemo(10);
        boolean same = true;
        int watchShown = 0;
        for (int main : mains) {
            for (int r = 0; r < 2; r++) {
                for (int k = 0; k < 5; k++) {
                    LocalDate d = DS_DAY.minusDays(k);
                    double ds = d.atStartOfDay(z).toEpochSecond(), de = d.plusDays(1).atStartOfDay(z).toEpochSecond();
                    MainDevice.Ring ring = new MainDevice.Ring();
                    ring.night = r == 1;
                    MainDevice.Watch w = dhWindow(dec, d);
                    MainDevice.Day day = MainDevice.of(main, d, ds, de, z, ring, w, new MainDevice.Phone());
                    WatchDays.Night wn = WatchDays.nightFor(w.sleep, d, DeviceScoresZones.of(z));
                    int rule = MainDevice.nightFrom(day.main, ring.night, wn != null);
                    same &= (day.watchNight != null) == (rule == MainDevice.WATCH);
                    if (day.watchNight != null) watchShown++;
                }
            }
        }
        check("routes: the Sleep tab's night follows the same rule (each main device, ring night or not, 5 days)", same && watchShown > 0, watchShown);

        // minutes worn per day: the worn quarter hours of the day the dial reads, times 15 (watch and phone)
        LocalDate first = DS_DAY.minusDays(9);
        app.openring.core.DeviceHistory h = app.openring.core.DeviceHistory.of(MainDevice.WATCH, first, DS_DAY, z, dhAll(dec), null, 9000, 41);
        boolean worn = true;
        int wornDays = 0;
        for (LocalDate d = first; !d.isAfter(DS_DAY); d = d.plusDays(1)) {
            double ds = d.atStartOfDay(z).toEpochSecond(), de = d.plusDays(1).atStartOfDay(z).toEpochSecond();
            double want = app.openring.core.DeviceScores.day(MainDevice.WATCH, ds, de, z, dhWindow(dec, d), null).wornQ * 15.0;
            worn &= h.wornMin[h.index(d)] == want;
            if (want >= 720) wornDays++;
        }
        check("routes: the watch's minutes worn are its worn quarter hours of each day, as the dial counts them", worn && wornDays >= 5, wornDays);
        List<double[]> ph = dhPhone(20);
        MainDevice.Phone all = new MainDevice.Phone();
        all.intervals.addAll(ph);
        app.openring.core.DeviceHistory hp = app.openring.core.DeviceHistory.of(MainDevice.PHONE, first, DS_DAY, z, null, all, 9000, 41);
        boolean pw = true;
        for (LocalDate d = first; !d.isAfter(DS_DAY); d = d.plusDays(1)) {
            double ds = d.atStartOfDay(z).toEpochSecond(), de = d.plusDays(1).atStartOfDay(z).toEpochSecond();
            pw &= hp.wornMin[hp.index(d)] == app.openring.core.DeviceScores.day(MainDevice.PHONE, ds, de, z, null, dhPhoneWindow(ph, d)).wornQ * 15.0;
        }
        check("routes: the phone's minutes counting likewise", pw && hp.wornMin[hp.index(DS_DAY)] > 0, hp.wornMin[hp.index(DS_DAY)]);
    }

    /**
     * Code health: WatchDays finds a night with one rule, sums the per day steps, distance and calories with one loop and
     * collects a night's heart rates with one loop. Each answer is compared with a copy of the code as it was before (class
     * {@link OldWatchDays}) on made up histories with odd rows: overlapping pieces, no or a negative length, the same start,
     * not in order, stretches of the same length on one day, evenings, day sleep, and a trip that changes the zone.
     */
    static void codeHealthWatchDays() {
        final ZoneId home = ZoneId.of("Europe/Zurich"), away = ZoneId.of("America/New_York");
        final LocalDate first = LocalDate.of(2026, 3, 1);
        final long trip = first.plusDays(20).atStartOfDay(home).toEpochSecond();
        WatchDays.Zones z = new WatchDays.Zones() {
            @Override
            public ZoneId at(double unix) {
                return unix < trip ? home : away;
            }
        };
        long base = first.atStartOfDay(home).toEpochSecond();
        int nightsSame = 0, nightsFound = 0, heartSame = 0, daySame = 0, rounds = 0;
        boolean ok = true;
        for (int seed = 0; seed < 40; seed++) {
            Random r = new Random(1119 + seed);
            List<Records.Sleep> sleep = new ArrayList<Records.Sleep>();
            for (int k = 0; k < 40; k++) {
                long night = base + k * 86400L + 20 * 3600 + r.nextInt(6 * 3600);
                int pieces = r.nextInt(8);
                long t = night;
                for (int p = 0; p < pieces; p++) {
                    int dur = r.nextInt(10) == 0 ? -r.nextInt(600) : r.nextInt(10) == 0 ? 0 : 60 * (5 + r.nextInt(120));
                    sleep.add(new Records.Sleep(t, dur, r.nextInt(6)));
                    t += r.nextInt(5) == 0 ? 3 * 3600 + r.nextInt(3600) : r.nextInt(4) == 0 ? -r.nextInt(1800) : Math.max(0, dur) + r.nextInt(900);
                }
                if (r.nextInt(4) == 0) sleep.add(new Records.Sleep(base + k * 86400L + 13 * 3600, 60 * (20 + r.nextInt(60)), 2));
                if (r.nextInt(5) == 0) {
                    long s = base + k * 86400L + 3600 * (1 + r.nextInt(4));
                    sleep.add(new Records.Sleep(s, 3600, 1));
                    sleep.add(new Records.Sleep(s + 6 * 3600, 3600, 2));
                }
                if (r.nextInt(6) == 0 && !sleep.isEmpty()) {
                    Records.Sleep c = sleep.get(r.nextInt(sleep.size()));
                    sleep.add(new Records.Sleep(c.start, c.dur, r.nextInt(6)));
                }
            }
            Collections.shuffle(sleep, r);
            List<Records.Heart> heart = new ArrayList<Records.Heart>();
            for (int i = 0; i < 2000; i++) heart.add(new Records.Heart(base + r.nextInt(40 * 86400) / 30 * 30, 35 + r.nextInt(80)));
            List<Records.Steps> steps = new ArrayList<Records.Steps>();
            for (int i = 0; i < 1500; i++) {
                steps.add(new Records.Steps(base + r.nextInt(40 * 86400), 60 * r.nextInt(30), r.nextInt(20) == 0 ? -r.nextInt(50) : r.nextInt(3000),
                        r.nextInt(2500), r.nextInt(200)));
            }
            LocalDate from = first.minusDays(2), to = first.plusDays(42);
            TreeMap<LocalDate, WatchDays.Night> all = WatchDays.nights(sleep, from, to, z), oldAll = OldWatchDays.nights(sleep, from, to, z);
            ok &= all.keySet().equals(oldAll.keySet());
            for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
                WatchDays.Night n = WatchDays.nightFor(sleep, d, z), o = OldWatchDays.nightFor(sleep, d, z);
                boolean same = sameNight(n, o) && sameNight(all.get(d), oldAll.get(d)) && sameNight(n, all.get(d));
                ok &= same;
                if (same) nightsSame++;
                if (o != null) {
                    nightsFound++;
                    WatchDays.NightHeart h = WatchDays.heartIn(heart, o.start, o.end), oh = OldWatchDays.heartIn(heart, o.start, o.end);
                    boolean hs = sameHeart(h, oh);
                    ok &= hs;
                    if (hs) heartSame++;
                }
            }
            for (int w = 0; w < 50; w++) {
                long a = base + r.nextInt(41 * 86400) - 3600, b = a + r.nextInt(14 * 3600) - 600;
                boolean hs = sameHeart(WatchDays.heartIn(heart, a, b), OldWatchDays.heartIn(heart, a, b));
                ok &= hs;
                if (hs) heartSame++;
            }
            boolean ds = WatchDays.stepsPerDay(steps, z).equals(OldWatchDays.stepsPerDay(steps, z))
                    && WatchDays.metresPerDay(steps, z).equals(OldWatchDays.metresPerDay(steps, z))
                    && WatchDays.kcalPerDay(steps, z).equals(OldWatchDays.kcalPerDay(steps, z));
            ok &= ds;
            if (ds) daySame++;
            rounds++;
        }
        check("code health: nights, a night's heart rates and the day totals are as before (40 made up histories with odd rows)", ok
                && nightsFound > 500, nightsSame + " days, " + nightsFound + " nights, " + heartSame + " heart windows, " + daySame + "/" + rounds);
        List<Records.Sleep> none = new ArrayList<Records.Sleep>();
        check("code health: no rows give no night, no heart rate and empty days", WatchDays.nightFor(none, first, z) == null
                && WatchDays.nights(none, first, first, z).isEmpty() && WatchDays.heartIn(new ArrayList<Records.Heart>(), 0, Long.MAX_VALUE).lowest == -1
                && Double.isNaN(WatchDays.heartIn(new ArrayList<Records.Heart>(), 0, Long.MAX_VALUE).average)
                && WatchDays.stepsPerDay(new ArrayList<Records.Steps>(), z).isEmpty());
    }

    static boolean sameHeart(WatchDays.NightHeart x, WatchDays.NightHeart y) {
        if (x.points.size() != y.points.size()) return false;
        for (int j = 0; j < x.points.size(); j++) if (!Arrays.equals(x.points.get(j), y.points.get(j))) return false;
        return x.lowest == y.lowest && x.lowestAt == y.lowestAt && Double.doubleToLongBits(x.average) == Double.doubleToLongBits(y.average);
    }

    /** WatchDays' night, heart rate and day total code as it was before the code health change, to compare with. */
    static final class OldWatchDays {
        static TreeMap<LocalDate, Integer> stepsPerDay(List<Records.Steps> rows, WatchDays.Zones z) {
            TreeMap<LocalDate, Integer> out = new TreeMap<LocalDate, Integer>();
            for (Records.Steps s : rows) {
                LocalDate d = WatchDays.day(s.start, z);
                Integer v = out.get(d);
                out.put(d, (v == null ? 0 : v) + s.steps);
            }
            return out;
        }

        static TreeMap<LocalDate, Integer> metresPerDay(List<Records.Steps> rows, WatchDays.Zones z) {
            TreeMap<LocalDate, Integer> out = new TreeMap<LocalDate, Integer>();
            for (Records.Steps s : rows) {
                LocalDate d = WatchDays.day(s.start, z);
                Integer v = out.get(d);
                out.put(d, (v == null ? 0 : v) + s.metres);
            }
            return out;
        }

        static TreeMap<LocalDate, Integer> kcalPerDay(List<Records.Steps> rows, WatchDays.Zones z) {
            TreeMap<LocalDate, Integer> out = new TreeMap<LocalDate, Integer>();
            for (Records.Steps s : rows) {
                LocalDate d = WatchDays.day(s.start, z);
                Integer v = out.get(d);
                out.put(d, (v == null ? 0 : v) + s.kcal);
            }
            return out;
        }

        static List<Records.Sleep> sorted(List<Records.Sleep> rows) {
            List<Records.Sleep> s = new ArrayList<Records.Sleep>(rows);
            Collections.sort(s, new Comparator<Records.Sleep>() {
                @Override
                public int compare(Records.Sleep a, Records.Sleep b) {
                    return Long.compare(a.start, b.start);
                }
            });
            return s;
        }

        static WatchDays.Night nightFor(List<Records.Sleep> rows, LocalDate day, WatchDays.Zones z) {
            List<Records.Sleep> s = sorted(rows);
            WatchDays.Night best = null;
            int i = 0;
            while (i < s.size()) {
                int j = i;
                long end = s.get(i).start + Math.max(0, s.get(i).dur);
                while (j + 1 < s.size() && s.get(j + 1).start - end <= WatchDays.JOIN_S) {
                    j++;
                    end = Math.max(end, s.get(j).start + Math.max(0, s.get(j).dur));
                }
                long start = s.get(i).start;
                java.time.ZonedDateTime e = java.time.Instant.ofEpochSecond(end).atZone(z.at(end));
                if (e.toLocalDate().equals(day) && e.getHour() < 18 && end > start && (best == null || end - start > best.end - best.start)) {
                    best = night(s.subList(i, j + 1), start, end);
                }
                i = j + 1;
            }
            return best;
        }

        static TreeMap<LocalDate, WatchDays.Night> nights(List<Records.Sleep> rows, LocalDate first, LocalDate last, WatchDays.Zones z) {
            List<Records.Sleep> s = sorted(rows);
            TreeMap<LocalDate, int[]> best = new TreeMap<LocalDate, int[]>();
            TreeMap<LocalDate, long[]> span = new TreeMap<LocalDate, long[]>();
            int i = 0;
            while (i < s.size()) {
                int j = i;
                long end = s.get(i).start + Math.max(0, s.get(i).dur);
                while (j + 1 < s.size() && s.get(j + 1).start - end <= WatchDays.JOIN_S) {
                    j++;
                    end = Math.max(end, s.get(j).start + Math.max(0, s.get(j).dur));
                }
                long start = s.get(i).start;
                java.time.ZonedDateTime e = java.time.Instant.ofEpochSecond(end).atZone(z.at(end));
                LocalDate day = e.toLocalDate();
                long[] b = span.get(day);
                if (!day.isBefore(first) && !day.isAfter(last) && e.getHour() < 18 && end > start && (b == null || end - start > b[1] - b[0])) {
                    span.put(day, new long[] {start, end});
                    best.put(day, new int[] {i, j});
                }
                i = j + 1;
            }
            TreeMap<LocalDate, WatchDays.Night> out = new TreeMap<LocalDate, WatchDays.Night>();
            for (Map.Entry<LocalDate, int[]> e : best.entrySet()) {
                long[] b = span.get(e.getKey());
                out.put(e.getKey(), night(s.subList(e.getValue()[0], e.getValue()[1] + 1), b[0], b[1]));
            }
            return out;
        }

        static WatchDays.Night night(List<Records.Sleep> pieces, long start, long end) {
            WatchDays.Night n = new WatchDays.Night();
            n.start = start;
            n.end = end;
            int mins = (int) Math.max(1, (end - start + 59) / 60);
            n.stages = new int[mins];
            for (Records.Sleep p : pieces) {
                int a = (int) ((p.start - start) / 60), b = (int) Math.min(mins, (p.start + Math.max(0, p.dur) - start + 59) / 60);
                for (int k = Math.max(0, a); k < b; k++) n.stages[k] = WatchDays.stage(p.stage);
            }
            for (int st : n.stages) {
                if (st == 1) n.deepMin++;
                else if (st == 2) n.lightMin++;
                else if (st == 3) n.remMin++;
                else if (st == 4) n.awakeMin++;
                else n.otherMin++;
            }
            return n;
        }

        static WatchDays.NightHeart heartIn(List<Records.Heart> rows, long start, long end) {
            WatchDays.NightHeart h = new WatchDays.NightHeart();
            List<Records.Heart> s = new ArrayList<Records.Heart>();
            for (Records.Heart x : rows) if (x.t >= start && x.t <= end) s.add(x);
            Collections.sort(s, new Comparator<Records.Heart>() {
                @Override
                public int compare(Records.Heart a, Records.Heart b) {
                    return Long.compare(a.t, b.t);
                }
            });
            long sum = 0;
            for (Records.Heart x : s) {
                h.points.add(new long[] {x.t, x.bpm});
                sum += x.bpm;
                if (h.lowest < 0 || x.bpm < h.lowest) {
                    h.lowest = x.bpm;
                    h.lowestAt = x.t;
                }
            }
            if (!s.isEmpty()) h.average = sum / (double) s.size();
            return h;
        }
    }

    /** One zone for every moment, as the day load gives MainDevice.of. */
    static final class DeviceScoresZones {
        static WatchDays.Zones of(final ZoneId z) {
            return new WatchDays.Zones() {
                @Override
                public ZoneId at(double unix) {
                    return z;
                }
            };
        }
    }
}
