import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.openring.core.Auth;
import app.openring.core.ConnectPlan;
import app.openring.core.RingConnect;
import app.openring.core.SyncError;

/**
 * Connecting and logging in to the person's ring (issues #241, #534 and #232), {@code core/RingConnect} and the texts of
 * {@code core/SyncError}: when a ring that refused the key is left out and the scan runs again, which text a refusal ends
 * with, "last heard" only for the saved ring, bonding only when someone can answer, the new sentences, and from the source:
 * every task uses the one helper, no log call writes an address or a serial, the background plan reaches GattLink.
 * Run by tests/run_tests.sh from the repository root.
 */
public final class RingConnectTest {
    private static int passed, failed;

    static void check(String name, boolean ok, Object detail) {
        if (ok) {
            passed++;
            System.out.println("  ok   " + name);
        } else {
            failed++;
            System.out.println("  FAIL " + name + "  (" + detail + ")");
        }
    }

    static void check(String name, boolean ok) {
        check(name, ok, "");
    }

    static void eq(String name, Object got, Object want) {
        check(name, want == null ? got == null : want.equals(got), "got " + got + ", want " + want);
    }

    static String read(String path) throws Exception {
        return new String(Files.readAllBytes(new File(path).toPath()), "UTF-8");
    }

    public static void main(String[] args) throws Exception {
        scanAgain();
        refused();
        heard();
        bond();
        replay();
        texts();
        forLog();
        logSources();
        connectSources();
        System.out.println("ring connect: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    /** #241: the sync's rule, now shared: a scanned ring that refused the key is left out, at most twice, never the saved ring. */
    static void scanAgain() {
        eq("#241 at most 2 rings left out", RingConnect.MAX_OTHERS, 2);
        check("#241 scanned other ring, wrong key, none left out yet: scan again", RingConnect.scanAgain(true, Auth.WRONG_KEY, false, 0));
        check("#241 scanned other ring, wrong key, one left out: scan again", RingConnect.scanAgain(true, Auth.WRONG_KEY, false, 1));
        check("#241 scanned other ring, wrong key, two left out: no third scan", !RingConnect.scanAgain(true, Auth.WRONG_KEY, false, 2));
        check("#544 the scan found the saved ring and it refused: no new scan, its key error", !RingConnect.scanAgain(true, Auth.WRONG_KEY, true, 0));
        check("#241 direct connect to the saved address, wrong key: the real key error, no scan", !RingConnect.scanAgain(false, Auth.WRONG_KEY, true, 0));
        check("#241 scanned, a factory reset ring: no scan, its own error", !RingConnect.scanAgain(true, Auth.IN_FACTORY_RESET, false, 0));
        check("#241 scanned, another auth state: no scan", !RingConnect.scanAgain(true, Auth.NOT_ORIGINAL_DEVICE, false, 0) && !RingConnect.scanAgain(true, 0x7f, false, 0));
        check("#232 leave out: another scanned ring while fewer than 2 are out", RingConnect.leaveOut(true, false, 0) && RingConnect.leaveOut(true, false, 1)
                && !RingConnect.leaveOut(true, false, 2) && !RingConnect.leaveOut(true, true, 0) && !RingConnect.leaveOut(false, false, 0));
    }

    /** #241: after the scans, only other rings refusing reads as "a different ring answered", never as a key to set up again. */
    static void refused() {
        String keyRaw = "authentication failed: " + Auth.describe(Auth.WRONG_KEY);
        eq("#241 a scanned other ring refused: a different ring answered", RingConnect.refused(true, Auth.WRONG_KEY, false, keyRaw), SyncError.OTHER_RINGS);
        eq("#544 the scanned saved ring refused: the key error as before", RingConnect.refused(true, Auth.WRONG_KEY, true, keyRaw), keyRaw);
        eq("#241 direct connect: the key error as before", RingConnect.refused(false, Auth.WRONG_KEY, true, keyRaw), keyRaw);
        String reset = "authentication failed: " + Auth.describe(Auth.IN_FACTORY_RESET);
        eq("#241 a factory reset ring keeps its text", RingConnect.refused(true, Auth.IN_FACTORY_RESET, false, reset), reset);
        eq("#241 the key error still says to set the ring up again", SyncError.kind(keyRaw), SyncError.Kind.KEY_REFUSED);
        eq("#241 the new text is another ring", SyncError.kind(SyncError.OTHER_RINGS), SyncError.Kind.OTHER_RING);
    }

    /** #241, #74: "last heard" only for the saved ring. */
    static void heard() {
        check("#241 last heard: the saved address, noted", RingConnect.noteHeard("A0:38:F8:00:00:01", "A0:38:F8:00:00:01"));
        check("#241 last heard: case does not matter", RingConnect.noteHeard("a0:38:f8:00:00:01", "A0:38:F8:00:00:01"));
        check("#241 last heard: another ring, not noted", !RingConnect.noteHeard("A0:38:F8:00:00:01", "A0:38:F8:00:00:02"));
        check("#241 last heard: no saved address yet (first pairing), not noted", !RingConnect.noteHeard(null, "A0:38:F8:00:00:01")
                && !RingConnect.noteHeard("", "A0:38:F8:00:00:01"));
        check("#241 last heard: no address of the link, not noted", !RingConnect.noteHeard("A0:38:F8:00:00:01", null));
        check("#241 same: two unknowns are not the same", !RingConnect.same(null, null));
    }

    /** #232: bonding only when someone can answer; the background job fails at once instead. */
    static void bond() {
        for (boolean allow : new boolean[] {true, false}) {
            for (boolean saved : new boolean[] {true, false}) {
                eq("#232 bonded (allow " + allow + ", saved " + saved + "): connect as usual", RingConnect.bond(true, allow, saved), RingConnect.Bond.BONDED);
            }
        }
        eq("#232 no bond, a person's task, the saved ring: ask as before", RingConnect.bond(false, true, true), RingConnect.Bond.ASK);
        eq("#232 no bond, a person's task, another ring: ask as before (pairing a new ring)", RingConnect.bond(false, true, false), RingConnect.Bond.ASK);
        eq("#232 no bond, background, the saved ring: the bond is lost", RingConnect.bond(false, false, true), RingConnect.Bond.LOST);
        eq("#232 no bond, background, another ring: not ours", RingConnect.bond(false, false, false), RingConnect.Bond.NOT_OURS);
        check("#232 the background job never asks to pair", !RingConnect.allowBond(ConnectPlan.BACKGROUND.background));
        check("#232 a person's sync, Live, Settings, the games, the finder and pairing may", RingConnect.allowBond(ConnectPlan.PERSON.background));
        check("#232 the plan of a background ticket is the background plan", ConnectPlan.of(true) == ConnectPlan.BACKGROUND && ConnectPlan.of(false) == ConnectPlan.PERSON);
    }

    /**
     * The decision {@code RingManager.openLoggedIn} calls after each refused key, {@code RingConnect.afterRefusal}, and after a
     * ring the background scan found unpaired, {@code afterUnpaired}, run on the answers of made up scans with one exclude set
     * kept between them (as the sync keeps it across its rounds). Only the Bluetooth around it needs a phone.
     */
    static void replay() {
        String key = "authentication failed: " + Auth.describe(Auth.WRONG_KEY);
        // the realistic case of the review of #544: no other ring near, the saved ring found by the scan refuses
        Set<String> ex = new LinkedHashSet<String>();
        eq("#544 the saved ring alone, found by the scan, refuses: its key error at once",
                RingConnect.afterRefusal(true, Auth.WRONG_KEY, "AA:00", "AA:00", ex, key), key);
        check("#544 ... and it is not left out (the next scan would find nothing: \"Your ring was not found\")", ex.isEmpty(), ex);
        eq("#544 the saved ring's address in other case: the same", RingConnect.afterRefusal(true, Auth.WRONG_KEY, "aa:00", "AA:00", new LinkedHashSet<String>(), key), key);
        // each step: the address that answered, whether the scan found it, whether it accepts the key
        eq("#241 a partner's ring first, then the person's: logged in after one new scan",
                replay("own", new Object[][] {{"other1", true, false}, {"own", true, true}}, key), "in own, left out [other1]");
        eq("#241 two other rings, then the person's: logged in after two new scans",
                replay("own", new Object[][] {{"other1", true, false}, {"other2", true, false}, {"own", true, true}}, key), "in own, left out [other1, other2]");
        eq("#241 three other rings: a different ring answered, no fourth scan",
                replay("own", new Object[][] {{"other1", true, false}, {"other2", true, false}, {"other3", true, false}, {"own", true, true}}, key),
                SyncError.OTHER_RINGS);
        eq("#544 one other ring left out, then the saved ring refuses: the key error",
                replay("own", new Object[][] {{"other1", true, false}, {"own", true, false}}, key), key);
        eq("#241 a direct connect refuses: the key error at once",
                replay("own", new Object[][] {{"own", false, false}, {"other1", true, true}}, key), key);
        eq("#241 no saved address, another ring refuses three times: a different ring answered",
                replay(null, new Object[][] {{"a", true, false}, {"b", true, false}, {"c", true, false}}, key), SyncError.OTHER_RINGS);
        // the sync keeps its exclude set across rounds: two rings left out in round 1, a third refusal in round 2 ends
        Set<String> rounds = new LinkedHashSet<String>();
        check("#241 sync round 1: two others left out", RingConnect.afterRefusal(true, Auth.WRONG_KEY, "o1", "own", rounds, key) == null
                && RingConnect.afterRefusal(true, Auth.WRONG_KEY, "o2", "own", rounds, key) == null, rounds);
        eq("#241 sync round 2: a third other ring ends with a different ring", RingConnect.afterRefusal(true, Auth.WRONG_KEY, "o3", "own", rounds, key), SyncError.OTHER_RINGS);
        eq("#544 sync round 2: the saved ring refusing ends with the key error", RingConnect.afterRefusal(true, Auth.WRONG_KEY, "own", "own", rounds, key), key);
        // #232: an unpaired ring found by the background scan is left out by the same rule
        Set<String> bg = new LinkedHashSet<String>();
        check("#232 an unpaired other ring: left out, scan again", RingConnect.afterUnpaired("p1", "own", bg) && bg.contains("p1"));
        check("#232 a second one: left out too", RingConnect.afterUnpaired("p2", "own", bg));
        check("#232 a third: no more scans, the sync ends with a different ring", !RingConnect.afterUnpaired("p3", "own", bg) && bg.size() == 2);
        check("#232 the saved ring is never left out as unpaired", !RingConnect.afterUnpaired("own", "own", new LinkedHashSet<String>()));
        Set<String> mixed = new LinkedHashSet<String>();
        RingConnect.afterUnpaired("p1", "own", mixed);
        check("#232 unpaired and refusing rings share the limit of 2", RingConnect.afterRefusal(true, Auth.WRONG_KEY, "o1", "own", mixed, key) == null
                && RingConnect.afterRefusal(true, Auth.WRONG_KEY, "o2", "own", mixed, key).equals(SyncError.OTHER_RINGS), mixed);
    }

    /** Scans answered by {@code answers} in turn, through {@code RingConnect.afterRefusal} with one exclude set. */
    static String replay(String saved, Object[][] answers, String keyRaw) {
        Set<String> exclude = new LinkedHashSet<String>();
        for (Object[] a : answers) {
            String at = (String) a[0];
            boolean scanned = (Boolean) a[1], accepts = (Boolean) a[2];
            if (exclude.contains(at)) return "scanned a left out ring";
            if (accepts) return "in " + at + ", left out " + exclude;
            String end = RingConnect.afterRefusal(scanned, Auth.WRONG_KEY, at, saved, exclude, keyRaw);
            if (end != null) return end;
        }
        return "no answer";
    }

    /** #241, #232: the new sentences, their kinds, and that neither is tried again within one sync. */
    static void texts() {
        SyncError.Task sync = SyncError.Task.SYNC, action = SyncError.Task.ACTION, live = SyncError.Task.LIVE, pair = SyncError.Task.PAIR;
        eq("#241 sync: a different ring", SyncError.plain(SyncError.OTHER_RINGS, sync),
                "A different Oura ring answered, not yours. Keep your ring close to the phone (on its charger is best), move other rings away and sync again.");
        eq("#241 Settings: a different ring", SyncError.plain(SyncError.OTHER_RINGS, action),
                "A different Oura ring answered, not yours. Keep your ring close to the phone (on its charger is best), move other rings away and try again.");
        eq("#241 Live: a different ring, no charger", SyncError.plain(SyncError.OTHER_RINGS, live),
                "A different Oura ring answered, not yours. Keep your ring close to the phone, move other rings away and try again.");
        eq("#232 the background's unpaired ring reads the same", SyncError.plain(SyncError.NOT_PAIRED_RING, sync), SyncError.plain(SyncError.OTHER_RINGS, sync));
        eq("#232 the unpaired ring is another ring", SyncError.kind(SyncError.NOT_PAIRED_RING), SyncError.Kind.OTHER_RING);
        check("#241 no text says to set the ring up again", !SyncError.plain(SyncError.OTHER_RINGS, sync).contains(SyncError.SETUP_AGAIN)
                && !SyncError.plain(SyncError.OTHER_RINGS, action).contains("Set it up"));
        String game = SyncError.game(SyncError.OTHER_RINGS);
        eq("#241 the games' line", game, "Ring motion stopped. A different Oura ring answered, not yours. Touch steering works meanwhile.");
        List<String> lines = SyncError.wrap(game, SyncError.GAME_LINE);
        check("#241 the games' line fits their 3 lines of 44", lines.size() <= SyncError.GAME_LINES, lines);
        eq("#241 the factory reset's own text stays", SyncError.plain(SyncError.OTHER_RING_PREFIX + " (3A1B2C), not the saved 3A1B2D", action),
                "Nothing was erased: a different ring (3A1B2C) answered. Move other rings away from the phone and try again.");
        eq("#232 the lost bond's kind", SyncError.kind(SyncError.BOND_LOST), SyncError.Kind.BOND_LOST);
        eq("#232 the lost bond, the background sync", SyncError.plain(SyncError.BOND_LOST, sync),
                "Pairing with the ring was lost, so the background sync stopped. Tap Sync and accept the pairing request when it appears.");
        eq("#232 the lost bond, any other task", SyncError.plain(SyncError.BOND_LOST, action),
                "Pairing with the ring was lost. Try again and accept the pairing request when it appears.");
        check("#232 the lost bond is not tried again within the sync", !SyncError.retryable(SyncError.BOND_LOST, true));
        check("#241 another ring is not tried again within the sync", !SyncError.retryable(SyncError.OTHER_RINGS, true)
                && !SyncError.retryable(SyncError.NOT_PAIRED_RING, true));
        // what was retried before still is: a bonding that failed while the person watched, a refused subscription
        check("#232 a person's failed bonding is still the pairing text and retried", SyncError.kind("bonding was declined or failed") == SyncError.Kind.PAIRING
                && SyncError.retryable("bonding was declined or failed", true)
                && SyncError.retryable("could not subscribe to ring notifications even after bonding (status 5)", true));
        check("#232 the failure notice of a person's sync shows the sentence", SyncError.plain(SyncError.BOND_LOST).equals(SyncError.failureNotice(false, SyncError.BOND_LOST)));
        for (SyncError.Task t : new SyncError.Task[] {sync, action, live, pair}) {
            for (String raw : new String[] {SyncError.OTHER_RINGS, SyncError.NOT_PAIRED_RING, SyncError.BOND_LOST}) {
                String p = SyncError.plain(raw, t);
                check("plain text without dashes (" + t + ", " + raw + ")", !p.contains(" - ") && !p.contains("\u2014") && !p.contains("\u2013"), p);
            }
        }
    }

    /** #534: the log keeps no serial of the factory reset's refusals; the screen keeps them. */
    static void forLog() {
        String mismatch = "Refusing: the ring that answered is 3A1B2C, not 3A1B2D";
        String other = SyncError.OTHER_RING_PREFIX + " (3A1B2C), not the saved 3A1B2D";
        eq("#534 the serial mismatch without serials", SyncError.forLog(mismatch), "Refusing: the ring that answered is not the one typed");
        eq("#534 another ring without serials", SyncError.forLog(other), "Refusing: a different ring answered, not the saved one");
        check("#534 neither keeps a serial", !SyncError.forLog(mismatch).contains("3A1B") && !SyncError.forLog(other).contains("3A1B"));
        eq("#534 the log text keeps its kind", SyncError.kind(SyncError.forLog(mismatch)), SyncError.Kind.SERIAL_MISMATCH);
        eq("#534 the log text keeps its kind (another ring)", SyncError.kind(SyncError.forLog(other)), SyncError.Kind.OTHER_RING);
        check("#534 the screen keeps the serials", SyncError.plain(mismatch, SyncError.Task.ACTION).contains("3A1B2C"));
        for (String raw : new String[] {"ring disconnected", "authentication failed: x", SyncError.OTHER_RINGS, SyncError.BOND_LOST, "No ring found. Put it"}) {
            eq("#534 every other text as it is: " + raw, SyncError.forLog(raw), raw);
        }
        eq("#534 null stays null", SyncError.forLog(null), null);
    }

    /** Words that name one device: its Bluetooth address, its name or its serial, outside the texts of a log call. */
    static final Pattern NAMES = Pattern.compile("getAddress\\(|getName\\(|watchName\\(|\\bserial\\b|serial\\(\\)|\\baddress\\(\\)|\\baddr\\b|confirmSerial");
    /** The start of a log call: log(...), x.log(...) and android.util.Log's i, w, e, d, v. */
    static final Pattern CALL = Pattern.compile("(?<![A-Za-z0-9_])(log|Log\\.[diwev])\\(");

    /** Each log call of {@code src}, from its name to its closing bracket, with its string and char texts blanked out. */
    static List<String> logCalls(String src) {
        List<String> out = new ArrayList<String>();
        Matcher m = CALL.matcher(src);
        while (m.find()) {
            int depth = 0, k = m.end() - 1;
            StringBuilder code = new StringBuilder();
            boolean text = false;
            char quote = 0;
            for (; k < src.length(); k++) {
                char ch = src.charAt(k);
                if (text) {
                    if (ch == '\\') k++;
                    else if (ch == quote) {
                        text = false;
                        code.append(ch);
                    }
                    continue;
                }
                code.append(ch);
                if (ch == '"' || ch == '\'') {
                    text = true;
                    quote = ch;
                } else if (ch == '(') {
                    depth++;
                } else if (ch == ')' && --depth == 0) {
                    break;
                }
            }
            out.add(m.group(1) + code);
        }
        return out;
    }

    /** #534: no log call in ble/, sync/ or data/ writes a device's address, name or serial (like #532 for the watch's name). */
    static void logSources() throws Exception {
        // the checker itself: the two lines of dev before this change are caught, their fixed texts are not
        check("#534 the check catches the old address line", NAMES.matcher(logCalls("log.log(\"connecting to \" + device.getAddress());").get(0)).find());
        check("#534 the check catches the old serial line", NAMES.matcher(logCalls("    log(serial + \" was reset\");").get(0)).find());
        check("#534 the check leaves a text that only says serial alone", !NAMES.matcher(logCalls("log(\"note: this ring's serial differs (x)\");").get(0)).find());
        check("#534 the check reads a call over several lines", logCalls("log(\"a\"\n   + b.getAddress());").get(0).contains("getAddress("));
        String root = "app/src/main/java/app/openring/";
        int files = 0, calls = 0;
        List<String> named = new ArrayList<String>();
        for (String dir : new String[] {"ble", "sync", "data"}) {
            File[] list = new File(root + dir).listFiles();
            if (list == null) continue;
            for (File f : list) {
                if (!f.getName().endsWith(".java")) continue;
                files++;
                for (String c : logCalls(read(f.getPath()))) {
                    calls++;
                    if (NAMES.matcher(c).find()) named.add(dir + "/" + f.getName() + ": " + c);
                }
            }
        }
        check("#534 log calls found in ble/, sync/ and data/", files > 20 && calls > 150, files + " files, " + calls + " calls");
        check("#534 no log call writes a Bluetooth address, a device name or a serial", named.isEmpty(), named);
        String gl = read(root + "ble/GattLink.java"), rm = read(root + "ble/RingManager.java");
        check("#534 GattLink says connecting to the ring", gl.contains("log.log(\"connecting to the ring\");") && !gl.contains("\"connecting to \" +"));
        check("#534 the factory reset says the ring was reset", rm.contains("log(\"the ring was reset\");") && !rm.contains("\" was reset\""));
        check("#534 a failed Settings action logs its text through forLog", rm.contains("log(\"failed: \" + SyncError.forLog(raw));"));
    }

    /** #241, #232: every task connects through the one helper, last heard only through the rule, the flag reaches GattLink. */
    static void connectSources() throws Exception {
        String root = "app/src/main/java/app/openring/";
        String rm = read(root + "ble/RingManager.java"), gl = read(root + "ble/GattLink.java");
        int person = rm.split("openLoggedIn\\(ConnectPlan\\.PERSON, new HashSet<String>\\(\\), key\\(ringKey, ", -1).length - 1;
        eq("#241 Settings read and change, Live, Find my ring and the games use the helper", person, 5);
        check("#241 the sync uses it with its own plan and left out rings", rm.contains("s = openLoggedIn(plan, exclude, login);")
                && rm.contains("res.events += syncSession(s, login, prefs, counters);"));
        eq("#241 the key is checked right after open only by the factory reset (after its serial check, #60)",
                rm.split("authenticate\\(ringKey\\)", -1).length - 1, 1);
        int reset = rm.indexOf("public void factoryReset("), resetEnd = rm.indexOf("// ---", reset);
        String r = reset > 0 && resetEnd > reset ? rm.substring(reset, resetEnd) : "";
        check("#241 the factory reset keeps open, then its serial check, then the key", r.indexOf("s = open(false, null);") > 0
                && r.indexOf("s = open(false, null);") < r.indexOf("String serial = s.client.serial();")
                && r.indexOf("String serial = s.client.serial();") < r.indexOf("s.client.authenticate(ringKey);"));
        eq("#241 open(false, null) only in the factory reset", rm.split("open\\(false, null\\)", -1).length - 1, 1);
        eq("#241 pairing keeps open(true, null)", rm.split("open\\(true, null\\)", -1).length - 1, 1);
        int h = rm.indexOf("private Session openLoggedIn("), he = rm.indexOf("\n    }\n", h);
        String helper = h > 0 && he > h ? rm.substring(h, he) : "";
        check("#241 the helper decides with RingConnect.afterRefusal and keeps the sync's log line",
                helper.contains("String raw = RingConnect.afterRefusal(s.scanned, e.state, s.link.device().getAddress(), Prefs.of(ctx).address(), exclude, SyncError.raw(e));")
                && helper.contains("if (raw == null) {\n                    log(\"a different ring answered first; scanning again\");\n                    continue;")
                && !helper.contains("exclude.add("), helper.length());
        check("#232 the helper leaves an unpaired ring out by RingConnect.afterUnpaired", helper.contains("} catch (NotPaired e) {")
                && helper.contains("if (!RingConnect.afterUnpaired(e.address, Prefs.of(ctx).address(), exclude)) throw e;")
                && rm.contains("if (SyncError.NOT_PAIRED_RING.equals(e.getMessage())) throw new NotPaired(d.getAddress(), e);"));
        check("#241 the helper closes every link it does not return", helper.contains("if (!in) close(s);"));
        check("#193 the helper checks a stop before each new scan", helper.contains("if (round > 0 && login.stopped()) throw login.stopError();")
                && rm.contains("IOException stopError() {\n            return new SyncStopped();"));
        check("#544 Live, Find my ring and the games stop between scans once left", rm.contains("key(ringKey, liveLeft(token))") && rm.contains("key(ringKey, fingerLeft(token))")
                && rm.contains("key(ringKey, motionLeft(token))") && rm.contains("return !live.isCurrent(token);") && rm.contains("return token != fingerToken.get();")
                && rm.contains("return token != motionToken.get();"));
        check("#195 a round counts as connected only for its own link", helper.indexOf("login.connected = false;") >= 0
                && helper.indexOf("login.connected = false;") < helper.indexOf("open(false, exclude, plan)")
                && helper.indexOf("open(false, exclude, plan)") < helper.indexOf("login.connected = true;"));
        // the sync's steps before the key, in the order they always had
        int sl = rm.indexOf("private final class SyncLogin"), sle = rm.indexOf("boolean stopped()", sl);
        String login = sl > 0 && sle > sl ? rm.substring(sl, sle) : "";
        String[] order = {"if (cancelRequested) {", "c.cancel();", "throw new SyncStopped();", "info = c.firmware();", "serial = c.serial();", "hw = c.hardwareId();",
                "log(\"note: this ring's serial differs from the saved one\");", "setStatus(\"Checking your key\");", "c.authenticate(key);"};
        int at = 0;
        boolean inOrder = true;
        for (String step : order) {
            int i = login.indexOf(step, at);
            if (i < 0) inOrder = false;
            else at = i;
        }
        check("#241 the sync's log in keeps its steps and order (stop check, firmware, serial, hardware, key)", inOrder, login.length());
        check("#241 the sync ends a stop and a refused key as before", rm.contains("} catch (SyncStopped e) {\n                    res.message = \"Sync stopped\";\n                    break;")
                && rm.contains("} catch (RingClient.AuthException e) {\n                    res.message = SyncError.raw(e);\n                    break;"));
        // last heard
        eq("#241 last heard is written in one place", rm.split("setLastHeard\\(", -1).length - 1, 1);
        check("#241 ... only when RingConnect says it is the saved ring",
                rm.contains("if (RingConnect.noteHeard(p.address(), s.link.device().getAddress())) p.setLastHeard(System.currentTimeMillis() / 1000);"));
        // the bond flag
        check("#232 open() reads the flag from the plan", rm.contains("boolean allowBond = RingConnect.allowBond(plan.background);"));
        List<String> opens = new ArrayList<String>();
        Matcher m = Pattern.compile("GattLink\\.open\\(([^;]*)\\);").matcher(rm);
        while (m.find()) opens.add(m.group(1));
        check("#232 both GattLink.open calls pass the flag", opens.size() == 2 && opens.get(0).endsWith("allowBond, true")
                && opens.get(1).endsWith("allowBond, RingConnect.same(addr, d.getAddress())"), opens);
        check("#232 a lost bond ends the direct connects", rm.contains("if (SyncError.kind(e.getMessage()) == SyncError.Kind.BOND_LOST) throw e;"));
        check("#232 GattLink decides before connecting", gl.indexOf("RingConnect.bond(device.getBondState() == BluetoothDevice.BOND_BONDED, allowBond, saved)") > 0
                && gl.indexOf("RingConnect.bond(") < gl.indexOf("gatt = device.connectGatt("));
        check("#232 GattLink fails with the two texts", gl.contains("throw new IOException(SyncError.BOND_LOST);") && gl.contains("throw new IOException(SyncError.NOT_PAIRED_RING);"));
        int eb = gl.indexOf("private void ensureBond()"), ebe = gl.indexOf("createBond()", eb);
        check("#232 ensureBond never asks Android without the flag", eb > 0 && ebe > eb
                && gl.substring(eb, ebe).contains("if (!allowBond) throw new IOException(saved ? SyncError.BOND_LOST : SyncError.NOT_PAIRED_RING);"));
        check("#232 the public open takes the flag", gl.contains("public static GattLink open(Context ctx, BluetoothDevice device, Log log, long timeoutMs, boolean allowBond, boolean saved)"));
        String job = read(root + "sync/SyncJob.java"), svc = read(root + "sync/SyncService.java");
        check("#232 only the background job syncs with the background ticket", job.contains("RingManager.SyncTicket.background()") && !svc.contains("background()"));
        // no other file connects to the ring by itself
        int others = 0;
        for (String dir : new String[] {"ble", "sync", "ui", "data"}) {
            File[] list = new File(root + dir).listFiles();
            if (list == null) continue;
            for (File f : list) if (f.getName().endsWith(".java") && !f.getName().equals("RingManager.java") && read(f.getPath()).contains("GattLink.open(")) others++;
        }
        eq("#232 GattLink.open is called only by RingManager", others, 0);
    }
}
