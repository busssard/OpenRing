import app.openring.core.withings.Session;
import app.openring.core.withings.SetupRun;
import app.openring.core.withings.SetupSteps;
import app.openring.core.withings.WatchSetup;

import java.util.*;

/**
 * The Watch setup's cards and sessions, {@code core/withings/SetupSteps} and {@code SetupRun}: after Find another watch
 * the second watch's pairing ends and the first watch's messages are ignored (issue #608); a screen opened again during
 * a session shows its steps and hears its end, a closed screen is not kept (issue #416). Run with tests/run_tests.sh.
 */
public class WatchSetupTest {
    static int passed, failed;
    static final String A = "AA:00:00:00:00:01", B = "BB:00:00:00:00:02";

    static void check(String name, boolean ok) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    static void eq(String name, Object got, Object want) {
        boolean ok = Objects.equals(got, want);
        if (!ok) System.out.println("  got <" + got + "> want <" + want + ">");
        check(name, ok);
    }

    public static void main(String[] args) throws Exception {
        pairing608();
        resumed608();
        findAgain608();
        session416();
        endWithoutScreen416();
        replaySame416();
        threads416();
        kinds416();
        always416();
        sessionSteps();
        texts();
        source();
        System.out.println("watch setup: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    /** The issue's steps: tap A, its pairing fails, Find another watch, tap B, accept: the step ends. */
    static void pairing608() {
        SetupSteps s = new SetupSteps();
        s.picked("A");
        s.pairStarted(A, true);
        eq("#608 pairing A runs", s.state(SetupSteps.PAIR), SetupSteps.RUNNING);
        eq("#608 its note", s.note(SetupSteps.PAIR), SetupSteps.PAIR_WAIT);
        check("#608 bonding is no end", !s.bond(A, SetupSteps.BOND_BONDING) && s.state(SetupSteps.PAIR) == SetupSteps.RUNNING);
        check("#608 A's pairing failed", s.bond(A, SetupSteps.BOND_NONE) && s.state(SetupSteps.PAIR) == SetupSteps.FAILED);
        eq("#608 the failure's sentence", s.note(SetupSteps.PAIR), SetupSteps.NOT_PAIRED);
        s.findAgain();
        s.picked("B");
        s.pairStarted(B, true);
        check("#608 a late message about A is ignored", !s.bond(A, SetupSteps.BOND_NONE) && !s.bond(A, SetupSteps.BOND_BONDED)
                && s.state(SetupSteps.PAIR) == SetupSteps.RUNNING);
        check("#608 B's pairing ends: Done (the old listener compared with A and waited for ever)", s.bond(B, SetupSteps.BOND_BONDED)
                && s.state(SetupSteps.PAIR) == SetupSteps.OK);
        eq("#608 B paired note", s.note(SetupSteps.PAIR), SetupSteps.PAIRED);
        check("#608 a message after the end changes nothing", !s.bond(B, SetupSteps.BOND_NONE) && s.state(SetupSteps.PAIR) == SetupSteps.OK);
        check("#608 no pairing waits after the end", s.pairing() == null);

        SetupSteps c = new SetupSteps();
        c.pairStarted(B, true);
        check("#608 the address compared without case", c.bond(B.toLowerCase(Locale.ROOT), SetupSteps.BOND_BONDED) && c.state(SetupSteps.PAIR) == SetupSteps.OK);
        SetupSteps n = new SetupSteps();
        check("#608 no pairing started: every message ignored", !n.bond(A, SetupSteps.BOND_BONDED) && !n.bond(null, SetupSteps.BOND_NONE)
                && n.state(SetupSteps.PAIR) == SetupSteps.WAITING);
        n.pairStarted(A, false);
        check("#608 Android refused to start: Failed, Retry, and nothing waits", n.state(SetupSteps.PAIR) == SetupSteps.FAILED
                && SetupSteps.PAIR_NOT_STARTED.equals(n.note(SetupSteps.PAIR)) && n.pairing() == null && !n.bond(A, SetupSteps.BOND_BONDED));
        n.pairStarted(A, true);
        n.pairFailed("Bluetooth is off");
        check("#608 a failure to ask Android forgets the pairing", n.pairing() == null && n.state(SetupSteps.PAIR) == SetupSteps.FAILED && !n.bond(A, SetupSteps.BOND_BONDED));
        check("#608 the Android values", SetupSteps.BOND_NONE == 10 && SetupSteps.BOND_BONDING == 11 && SetupSteps.BOND_BONDED == 12);
    }

    /** The screen comes back while the pairing waits: Android's bond state now ends it. */
    static void resumed608() {
        SetupSteps s = new SetupSteps();
        s.pairStarted(B, true);
        check("#608 back in front, still bonding: still running", !s.resumed(B, SetupSteps.BOND_BONDING) && s.state(SetupSteps.PAIR) == SetupSteps.RUNNING);
        check("#608 back in front, Android cannot say: still running", !s.resumed(B, -1) && s.state(SetupSteps.PAIR) == SetupSteps.RUNNING);
        check("#608 back in front, bonded: Done", s.resumed(B, SetupSteps.BOND_BONDED) && s.state(SetupSteps.PAIR) == SetupSteps.OK);
        s.pairStarted(B, true);
        check("#608 back in front, no bond: Failed with Retry", s.resumed(B, SetupSteps.BOND_NONE) && s.state(SetupSteps.PAIR) == SetupSteps.FAILED);
        check("#608 back in front without a running pairing: nothing", !s.resumed(B, SetupSteps.BOND_BONDED) && s.state(SetupSteps.PAIR) == SetupSteps.FAILED);
        // the saved watch's known state reaches a waiting pairing too (refreshKnown in onResume)
        SetupSteps k = new SetupSteps();
        k.picked("B");
        k.pairStarted(B, true);
        k.known(B, "B", SetupSteps.BOND_BONDED, false, false, false);
        check("#608 onResume's look at the saved watch ends the waiting pairing", k.state(SetupSteps.PAIR) == SetupSteps.OK && k.pairing() == null);
        SetupSteps w = new SetupSteps();
        w.picked("B");
        w.pairStarted(B, true);
        w.known(B, "B", SetupSteps.BOND_BONDING, false, false, false);
        check("#608 and leaves it alone while Android still bonds", w.state(SetupSteps.PAIR) == SetupSteps.RUNNING && w.pairing() != null);
    }

    /** Find another watch: the saved watch does not fill the steps in again (a permission answer resumes the screen). */
    static void findAgain608() {
        SetupSteps s = new SetupSteps();
        s.known(A, "Steel HR", SetupSteps.BOND_BONDED, true, true, false);
        check("the saved watch: found, paired, set up", s.state(SetupSteps.FIND) == SetupSteps.OK && s.state(SetupSteps.PAIR) == SetupSteps.OK
                && s.state(SetupSteps.SEND) == SetupSteps.OK && s.state(SetupSteps.FIRST) == SetupSteps.OK && s.state(SetupSteps.DONE) == SetupSteps.OK);
        eq("the saved watch's name", s.note(SetupSteps.FIND), "Steel HR");
        s.findAgain();
        for (String k : SetupSteps.CARDS) eq("#608 Find another watch: " + k + " waits", s.state(k), SetupSteps.WAITING);
        check("#608 choosing", s.choosing());
        s.known(A, "Steel HR", SetupSteps.BOND_BONDED, true, true, false);
        check("#608 the saved watch does not come back while choosing, so the scan can go on", s.state(SetupSteps.FIND) == SetupSteps.WAITING
                && s.state(SetupSteps.PAIR) == SetupSteps.WAITING);
        s.picked("ScanWatch");
        s.known(B, "ScanWatch", SetupSteps.BOND_NONE, false, false, false);
        check("#608 a watch picked: its own pairing state", !s.choosing() && s.state(SetupSteps.FIND) == SetupSteps.OK && s.state(SetupSteps.PAIR) == SetupSteps.WAITING);
        eq("#608 the picked watch's name stays", s.note(SetupSteps.FIND), "ScanWatch");
        SetupSteps none = new SetupSteps();
        none.known(null, null, -1, true, true, false);
        check("no saved watch: nothing known", none.state(SetupSteps.FIND) == SetupSteps.WAITING);
        SetupSteps unnamed = new SetupSteps();
        unnamed.known(A, null, -1, false, false, false);
        eq("a saved watch without a name", unnamed.note(SetupSteps.FIND), "Saved");
        eq("Android cannot say: Pair waits", unnamed.state(SetupSteps.PAIR), SetupSteps.WAITING);
        SetupSteps run = new SetupSteps();
        run.known(A, "x", SetupSteps.BOND_BONDED, true, true, true);
        check("a running session keeps the setup steps", run.state(SetupSteps.SEND) == SetupSteps.WAITING && run.state(SetupSteps.DONE) == SetupSteps.WAITING);
        SetupSteps notSynced = new SetupSteps();
        notSynced.known(A, "x", SetupSteps.BOND_BONDED, true, false, false);
        check("set up, never synced: the first sync waits", notSynced.state(SetupSteps.FIRST) == SetupSteps.WAITING && notSynced.state(SetupSteps.SEND) == SetupSteps.OK);
    }

    /** A screen that applies every report like ui/WatchSetupActivity.apply. */
    static final class Screen implements SetupRun.Screen {
        final SetupSteps steps = new SetupSteps();
        final List<String> heard = new ArrayList<String>();
        String alarmNote, handsNote;
        boolean ownsHands;
        int replays;

        @Override
        public synchronized void event(SetupRun.Event e, boolean replay) {
            if (replay) replays++;
            heard.add(e.type + ":" + e.key + ":" + e.state + ":" + e.result);
            if (e.kind == SetupRun.SETUP) {
                if (e.type == SetupRun.BEGIN) steps.begin();
                else if (e.type == SetupRun.STEP) steps.progress(e.key, e.state);
                else steps.finished(e.result);
            } else if (e.kind == SetupRun.ALARM) {
                alarmNote = e.type == SetupRun.BEGIN ? "Sending the alarm" : e.type == SetupRun.END ? (e.result == null ? "On the watch." : e.result) : alarmNote;
            } else if (e.kind == SetupRun.HANDS) {
                if (e.type == SetupRun.BEGIN && !ownsHands) handsNote = "Connecting";
                else if (e.type == SetupRun.STEP && WatchSetup.HANDS_START.equals(e.key) && e.state == Session.DONE) handsNote = null;
                else if (e.type == SetupRun.END) handsNote = e.result == null ? "Done" : e.result;
            }
        }

        String cards() {
            StringBuilder b = new StringBuilder();
            for (String k : SetupSteps.CARDS) b.append(k).append('=').append(steps.state(k)).append('/').append(steps.note(k)).append(' ');
            return b.toString().trim();
        }
    }

    static void steps(SetupRun run, String... keysAndStates) {
        for (int i = 0; i < keysAndStates.length; i += 2) run.step(keysAndStates[i], Integer.parseInt(keysAndStates[i + 1]));
    }

    static final String ST = String.valueOf(Session.STARTED), DN = String.valueOf(Session.DONE);

    /** The issue's flow: A starts Send the setup, Back, B opens, the session ends: B shows the end. */
    static void session416() {
        SetupRun run = new SetupRun();
        Screen a = new Screen(), b = new Screen(), whole = new Screen();
        run.attach(a);
        check("#416 the start", run.start(SetupRun.SETUP) && run.running() && run.kind() == SetupRun.SETUP);
        check("#416 one session at a time", !run.start(SetupRun.ALARM) && !run.start(SetupRun.SETUP) && run.kind() == SetupRun.SETUP);
        eq("#416 A shows Connecting", a.steps.note(SetupSteps.SIGN), SetupSteps.CONNECTING);
        steps(run, Session.HELLO, ST, Session.HELLO, DN, Session.SIGN_IN, ST);
        run.detach(a); // Back: onPause
        int heardByA = a.heard.size();
        steps(run, Session.SIGN_IN, DN, WatchSetup.USER, ST, WatchSetup.USER, DN);
        eq("#416 A no longer hears anything", a.heard.size(), heardByA);
        run.attach(b); // the screen opened again: onResume
        check("#416 B was told the steps so far as a replay", b.replays == 7 && b.heard.size() == 7);
        eq("#416 B shows the sign in accepted", b.steps.state(SetupSteps.SIGN), SetupSteps.OK);
        eq("#416 B shows the setup being sent", b.steps.state(SetupSteps.SEND), SetupSteps.RUNNING);
        check("#416 the session still runs, so B hides Send (it is not lost)", run.running());
        steps(run, WatchSetup.FINISHED, ST, WatchSetup.FINISHED, DN, Session.ACTIVITY, ST, Session.HEART, ST, Session.HEART, DN);
        run.end(null);
        check("#416 B hears the end live", !run.running() && b.heard.size() == 7 + 6 && b.replays == 7);
        for (String k : SetupSteps.CARDS) if (!SetupSteps.FIND.equals(k) && !SetupSteps.PAIR.equals(k)) eq("#416 B shows done: " + k, b.steps.state(k), SetupSteps.OK);
        eq("#416 B's first sync note", b.steps.note(SetupSteps.FIRST), SetupSteps.SYNCED);
        // the same reports to a screen in front all the time give the same cards
        SetupRun run2 = new SetupRun();
        run2.attach(whole);
        run2.start(SetupRun.SETUP);
        steps(run2, Session.HELLO, ST, Session.HELLO, DN, Session.SIGN_IN, ST, Session.SIGN_IN, DN, WatchSetup.USER, ST, WatchSetup.USER, DN,
                WatchSetup.FINISHED, ST, WatchSetup.FINISHED, DN, Session.ACTIVITY, ST, Session.HEART, ST, Session.HEART, DN);
        run2.end(null);
        eq("#416 left and opened again: the same cards as staying", b.cards(), whole.cards());
        Screen c = new Screen();
        run.attach(c);
        check("#416 the end is told once: a later screen hears nothing", c.heard.isEmpty());
        run.detach(a);
        Screen d = new Screen();
        run.end("late");
        run.step("x", 0);
        run.attach(d);
        check("#416 reports after the end are ignored", d.heard.isEmpty() && c.heard.isEmpty());
        run.detach(c);
        run.detach(d);
        check("#416 a new session after the end", run.start(SetupRun.SETUP));
    }

    /** The session ends while no screen is in front: the next screen hears the end, once. */
    static void endWithoutScreen416() {
        SetupRun run = new SetupRun();
        Screen a = new Screen();
        run.attach(a);
        run.start(SetupRun.SETUP);
        steps(run, Session.HELLO, ST, Session.SIGN_IN, ST);
        run.detach(a);
        run.end("The watch did not answer.");
        check("#416 ended, nobody heard: not running", !run.running());
        Screen b = new Screen();
        run.attach(b);
        eq("#416 B shows the failure on the step that ran", b.steps.state(SetupSteps.SIGN), SetupSteps.FAILED);
        eq("#416 with its sentence", b.steps.note(SetupSteps.SIGN), "The watch did not answer.");
        run.detach(b);
        Screen c = new Screen();
        run.attach(c);
        check("#416 the end was told once", c.heard.isEmpty());
        // detaching another screen leaves the one in front attached
        SetupRun r2 = new SetupRun();
        Screen x = new Screen(), y = new Screen();
        r2.attach(x);
        r2.attach(y);
        r2.detach(x);
        r2.start(SetupRun.ALARM);
        check("#416 a late onPause of the old screen does not detach the new one", y.heard.size() == 1 && x.heard.isEmpty());
        r2.attach(null);
        r2.end(null);
        Screen z = new Screen();
        r2.attach(z);
        eq("#416 attach(null) is no screen: the end waits", z.alarmNote, "On the watch.");
    }

    /** onPause and onResume of the same screen during a session: the replay gives the same cards again. */
    static void replaySame416() {
        SetupRun run = new SetupRun();
        Screen a = new Screen();
        run.attach(a);
        run.start(SetupRun.SETUP);
        steps(run, Session.HELLO, ST, Session.SIGN_IN, ST, Session.SIGN_IN, DN, WatchSetup.USER, ST);
        String before = a.cards();
        run.detach(a);
        run.attach(a);
        eq("#416 replayed on the same screen: the same cards", a.cards(), before);
        run.step(WatchSetup.USER, Session.FAILED);
        run.end("Sending the setup failed.");
        eq("#416 a failed step keeps the sentence", a.steps.note(SetupSteps.SEND), "Sending the setup failed.");
        eq("#416 failed", a.steps.state(SetupSteps.SEND), SetupSteps.FAILED);
    }

    /** The session thread reports while screens come and go: every screen sees each report once, in order, without gaps. */
    static void threads416() throws Exception {
        for (int round = 0; round < 20; round++) {
            final SetupRun run = new SetupRun();
            run.start(SetupRun.SETUP);
            final int n = 2000;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    for (int i = 0; i < n; i++) run.step("k" + i, Session.STARTED);
                    run.end(null);
                }
            });
            List<Screen> screens = new ArrayList<Screen>();
            t.start();
            while (t.isAlive()) {
                Screen s = new Screen();
                screens.add(s);
                run.attach(s);
                Thread.yield();
                run.detach(s);
            }
            t.join();
            Screen last = new Screen();
            run.attach(last);
            screens.add(last);
            boolean ok = true, endSeen = false;
            for (Screen s : screens) {
                synchronized (s) {
                    if (s.heard.isEmpty()) continue;
                    // a screen hears BEGIN first, then k0, k1, ... with no gap and no repeat
                    ok &= s.heard.get(0).startsWith(SetupRun.BEGIN + ":");
                    for (int i = 1; i < s.heard.size(); i++) {
                        String h = s.heard.get(i);
                        if (h.startsWith(SetupRun.END + ":")) {
                            ok &= i == s.heard.size() - 1 && i == n + 1;
                            endSeen = true;
                        } else ok &= h.startsWith(SetupRun.STEP + ":k" + (i - 1) + ":");
                    }
                }
            }
            check("#416 threads, round " + round + ": in order, no gap, no repeat", ok);
            check("#416 threads, round " + round + ": the end reached a screen", endSeen);
        }
    }

    /** The alarm and the hands report the same way. */
    static void kinds416() {
        SetupRun run = new SetupRun();
        Screen a = new Screen();
        run.attach(a);
        run.start(SetupRun.ALARM);
        eq("#416 the alarm is being sent", a.alarmNote, "Sending the alarm");
        run.detach(a);
        Screen b = new Screen();
        run.attach(b);
        eq("#416 a screen opened again shows the alarm being sent", b.alarmNote, "Sending the alarm");
        run.end(null);
        eq("#416 and that it is on the watch", b.alarmNote, "On the watch.");
        check("#416 the alarm's end does not touch the setup steps", b.steps.state(SetupSteps.SIGN) == SetupSteps.WAITING);
        run.detach(b);

        Screen owner = new Screen();
        owner.ownsHands = true;
        owner.handsNote = "Connecting, set by the owner";
        run.attach(owner);
        run.start(SetupRun.HANDS);
        eq("#416 the hands' owner keeps its own note", owner.handsNote, "Connecting, set by the owner");
        run.step(WatchSetup.HANDS_START, Session.DONE);
        check("#416 the hands at home: the note goes", owner.handsNote == null);
        run.detach(owner); // onStop ends the hands
        Screen later = new Screen();
        run.attach(later);
        check("#416 another screen sees the hands running and at home", later.handsNote == null && later.replays == 2);
        run.end(null);
        eq("#416 and their end", later.handsNote, "Done");
        eq("#416 the kind of the last session", run.kind(), SetupRun.HANDS);
        eq("#416 no session yet", new SetupRun().kind(), 0);
    }

    /** A session's work that throws still ends the session (else every button stays hidden until the app is closed). */
    static void always416() {
        SetupRun run = new SetupRun();
        Screen a = new Screen();
        run.attach(a);
        run.start(SetupRun.SETUP);
        run.runAndEnd(new SetupRun.Work() {
            @Override
            public String run() {
                throw new IllegalStateException("Bluetooth gone");
            }
        }, "failed");
        check("#416 an error ends the session with the failure sentence", !run.running() && "failed".equals(a.steps.note(SetupSteps.SIGN))
                && a.steps.state(SetupSteps.SIGN) == SetupSteps.FAILED);
        run.start(SetupRun.ALARM);
        run.runAndEnd(new SetupRun.Work() {
            @Override
            public String run() {
                return null;
            }
        }, "failed");
        check("#416 a success ends it with null", !run.running() && "On the watch.".equals(a.alarmNote));
        check("#416 a new session can start", run.start(SetupRun.HANDS));
    }

    /** The session's steps on the cards, as the screen had them before the move to core. */
    static void sessionSteps() {
        SetupSteps s = new SetupSteps();
        s.allDone();
        s.begin();
        check("begin: the sign in connects, the rest waits", s.state(SetupSteps.SIGN) == SetupSteps.RUNNING && SetupSteps.CONNECTING.equals(s.note(SetupSteps.SIGN))
                && s.state(SetupSteps.SEND) == SetupSteps.WAITING && s.state(SetupSteps.FIRST) == SetupSteps.WAITING && s.state(SetupSteps.DONE) == SetupSteps.WAITING
                && s.state(SetupSteps.FIND) == SetupSteps.OK && s.state(SetupSteps.PAIR) == SetupSteps.OK);
        s.progress(Session.SIGN_IN, Session.DONE);
        eq("the sign in accepted", s.note(SetupSteps.SIGN), SetupSteps.ACCEPTED);
        s.progress(WatchSetup.USER, Session.STARTED);
        eq("a setup step runs on Send", s.note(SetupSteps.SEND), "Sending: " + WatchSetup.USER);
        s.progress(WatchSetup.USER, Session.FAILED);
        eq("a failed step", s.state(SetupSteps.SEND), SetupSteps.FAILED);
        s.progress(Session.ACTIVITY, Session.STARTED);
        check("the first sync starts, a failed send stays failed", s.state(SetupSteps.SEND) == SetupSteps.FAILED && s.state(SetupSteps.FIRST) == SetupSteps.RUNNING);
        s.finished("x");
        check("the end's sentence goes to the first failed or running step", s.state(SetupSteps.SEND) == SetupSteps.FAILED && "x".equals(s.note(SetupSteps.SEND)));
        SetupSteps t = new SetupSteps();
        t.begin();
        t.progress(Session.SIGN_IN, Session.STARTED);
        t.progress(Session.ACTIVITY, Session.STARTED);
        check("past the sign in: signed and sent", t.state(SetupSteps.SIGN) == SetupSteps.OK && t.state(SetupSteps.SEND) == SetupSteps.OK);
        t.progress(Session.HEART, Session.DONE);
        eq("the heart rate ends the first sync", t.state(SetupSteps.FIRST), SetupSteps.OK);
        SetupSteps u = new SetupSteps();
        u.finished("y");
        check("an end with nothing running fails the sign in", u.state(SetupSteps.SIGN) == SetupSteps.FAILED && "y".equals(u.note(SetupSteps.SIGN)));
        eq("cards", SetupSteps.cardOf(Session.HELLO) + SetupSteps.cardOf(Session.MOVEMENT) + SetupSteps.cardOf(WatchSetup.GOAL), "signfirstsend");
    }

    static void texts() {
        for (String t : new String[] {SetupSteps.PAIRED, SetupSteps.NOT_PAIRED, SetupSteps.PAIR_WAIT, SetupSteps.PAIR_NOT_STARTED, SetupSteps.CONNECTING,
                SetupSteps.TOOK, SetupSteps.SYNCED, SetupSteps.ACCEPTED}) {
            check("plain text without dashes: " + t, !t.contains(" - ") && !t.contains("\u2013") && !t.contains("\u2014"));
        }
        eq("the texts the screen had", SetupSteps.NOT_PAIRED, "Not paired. Accept the request on the phone, keep the watch close, and tap Retry.");
    }

    static String src(String path) throws java.io.IOException {
        return new String(java.nio.file.Files.readAllBytes(new java.io.File(path).toPath()), "UTF-8");
    }

    static int occurrences(String s, String part) {
        int n = 0;
        for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + 1)) n++;
        return n;
    }

    /** The screen uses the decisions (Android code, read as source). */
    static void source() throws java.io.IOException {
        String ws = src("app/src/main/java/app/openring/ui/WatchSetupActivity.java");
        check("#416 no flag shared by screens without the result", !ws.contains("sessionRunning"));
        int rs = ws.indexOf("protected void onResume() {"), ps = ws.indexOf("protected void onPause() {");
        check("#416 attach in onResume, detach in onPause", rs > 0 && ps > rs && ws.substring(rs, ps).contains("RUN.attach(listener);")
                && ws.substring(ps, ws.indexOf("protected void onStop()", ps)).contains("RUN.detach(listener);"));
        check("#416 the session threads are static, so a closed screen is not kept", ws.contains("static void runSetup(final Context app)")
                && ws.contains("static void runHands(final Context app, final LinkedBlockingQueue<Session.Step> q)"));
        int sa = ws.indexOf("void sendAlarm() {");
        String alarm = ws.substring(sa, ws.indexOf("void startHands()", sa));
        check("#416 the alarm's thread is static and only knows the application and the board", alarm.contains("static void runAlarm(final Context app)")
                && alarm.contains("return WatchSync.alarm(app);") && !alarm.contains("h.post") && !alarm.contains("render") && !alarm.contains("alarmNote"));
        check("#416 every session ends, also after an unexpected error", occurrences(ws, "}, WatchSync.FAILED);") == 3 && !ws.contains("RUN.end("));
        check("#416 every start goes through the board", ws.contains("if (!RUN.start(SetupRun.SETUP)) return;") && ws.contains("if (!RUN.start(SetupRun.ALARM)) return;")
                && ws.contains("if (!RUN.start(SetupRun.HANDS)) return;"));
        int pr = ws.indexOf("void pair() {");
        String pair = ws.substring(pr, ws.indexOf("void apply(SetupRun.Event e)", pr));
        check("#608 the receiver asks which device is paired now", pair.contains("if (steps.bond(dev.getAddress(), s)) render();")
                && !pair.contains("address.equals(dev.getAddress())") && pair.contains("steps.pairStarted(address, d.createBond());"));
        check("#608 Find another watch forgets the waiting pairing", ws.contains("steps.findAgain();"));
        check("#608 onResume looks at the bond also while the pairing waits", ws.contains("steps.known(address, p.watchName(), bondState(address), "));
    }
}
