import app.openring.core.SyncRuns;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The order of the sync service's work, {@code core/SyncRuns} (issues #535, #592, #609): the watch, then the ring; a ring
 * asked again while it runs not run twice; a start in the moment the last part ended keeps the service (#592) and gets a new
 * worker; stopSelf with the newest start; the count of ended watch parts the main screen reloads on (#535); the notice
 * texts. With real threads: a main thread and the worker as the service runs them, thousands of starts, never two workers,
 * never an end with work waiting. Source checks pin where the service ends and that no screen runs the watch sync on a
 * thread of its own any more. Run at the end of tests/run_tests.sh.
 */
public class SyncRunsTest {
    static int passed, failed;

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
        order();
        race592();
        newLifetime();
        foregroundRefused();
        watchDone();
        texts();
        watchResults();
        threads();
        sources();
        System.out.println("SyncRunsTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static void order() {
        SyncRuns r = new SyncRuns();
        check("idle at first", !r.running());
        // the top bar's Sync with ring and watch: one start, the watch first, then the ring
        check("watch and ring start a worker", r.ask(true, true, "Watch synced. The ring is next.", 1));
        check("watch asked", r.watchAsked());
        eq("watch first", r.next(), SyncRuns.WATCH);
        eq("its note", r.note(), "Watch synced. The ring is next.");
        check("watch running counts as asked", r.watchAsked());
        eq("then the ring", r.next(), SyncRuns.RING);
        eq("no note for the ring", r.note(), null);
        check("watch no longer asked", !r.watchAsked());
        eq("then nothing", r.next(), SyncRuns.NONE);
        check("still running until the end", r.running());
        check("ends", r.end());
        check("idle after the end", !r.running());
        eq("newest start", r.lastStart(), 1);

        // a ring asked while the ring part runs is not run twice (as before: the service ignored it)
        r = new SyncRuns();
        check("ring starts", r.ask(false, true, null, 3));
        eq("ring", r.next(), SyncRuns.RING);
        check("ring again while it runs: no new worker", !r.ask(false, true, null, 4));
        eq("no second ring", r.next(), SyncRuns.NONE);
        check("ends", r.end());
        eq("newest start 4", r.lastStart(), 4);

        // a ring asked during the watch part runs after it
        r = new SyncRuns();
        check("watch only", r.ask(true, false, null, 1));
        eq("watch", r.next(), SyncRuns.WATCH);
        check("ring during the watch: taken by the worker", !r.ask(false, true, null, 2));
        eq("ring after", r.next(), SyncRuns.RING);
        eq("nothing", r.next(), SyncRuns.NONE);
        check("ends", r.end());

        // a watch asked twice: one watch part
        r = new SyncRuns();
        r.ask(true, false, "a", 1);
        check("a second watch: no new worker", !r.ask(true, false, "b", 2));
        eq("watch", r.next(), SyncRuns.WATCH);
        eq("the first note kept", r.note(), "a");
        eq("only one", r.next(), SyncRuns.NONE);
        check("ends", r.end());

        // a watch asked during the ring part (the ring's sync was started by opening the app): after it
        r = new SyncRuns();
        r.ask(false, true, null, 1);
        eq("ring", r.next(), SyncRuns.RING);
        check("watch while the ring runs: asked", !r.ask(true, true, null, 2) && r.watchAsked());
        eq("watch after", r.next(), SyncRuns.WATCH);
        eq("the ring not again", r.next(), SyncRuns.NONE);
        check("ends", r.end());

        // nothing to do: no worker, the service may stop
        r = new SyncRuns();
        check("no work no worker", !r.ask(false, false, null, 5));
        check("not running", !r.running());
        eq("start id kept", r.lastStart(), 5);
        // while a sync runs, start ids only go up (Android counts them up within one service)
        r = new SyncRuns();
        r.ask(false, true, null, 5);
        r.ask(false, true, null, 6);
        eq("newer id while running", r.lastStart(), 6);
        r.ask(false, true, null, 2);
        eq("an older id does not win while running", r.lastStart(), 6);
    }

    /**
     * Review of 2949437: Android counts start ids from 1 again for each new service, and stopSelf(int) stops only on the newest
     * one. Before, the shared counter only grew, so the second service of a process ended with stopSelf(2) and stayed started.
     */
    static void newLifetime() {
        SyncRuns r = new SyncRuns();
        // the first service: the auto sync (start 1), a tap on Sync during it (start 2)
        check("first lifetime starts", r.ask(false, true, null, 1));
        check("tap during it", !r.ask(false, true, null, 2));
        eq("ring", r.next(), SyncRuns.RING);
        eq("done", r.next(), SyncRuns.NONE);
        check("ends", r.end());
        eq("first lifetime stops with 2", r.lastStart(), 2);
        // a later Sync in the same process is start 1 of a new service
        check("second lifetime starts", r.ask(false, true, null, 1));
        eq("ring", r.next(), SyncRuns.RING);
        eq("done", r.next(), SyncRuns.NONE);
        check("ends", r.end());
        eq("second lifetime stops with stopSelf(1)", r.lastStart(), 1);
        // an idle start (nothing to do) stops its own service at its id, and the next service starts at 1 again
        check("idle start", !r.ask(false, false, null, 1));
        eq("idle stops with its id", r.lastStart(), 1);
        check("third lifetime starts", r.ask(true, false, null, 1));
        eq("watch", r.next(), SyncRuns.WATCH);
        eq("done", r.next(), SyncRuns.NONE);
        check("ends", r.end());
        eq("third lifetime stops with stopSelf(1)", r.lastStart(), 1);
    }

    /**
     * Review of 86b5c5a: a start whose startForeground throws while a sync runs never reaches ask(), but Android counts its
     * id; the end must stop up to it, else the service stays started without its notification.
     */
    static void foregroundRefused() {
        SyncRuns r = new SyncRuns();
        r.started(1);
        check("ring starts", r.ask(false, true, null, 1));
        eq("ring", r.next(), SyncRuns.RING);
        // start 2: the service could not go to the foreground, so only started() saw it
        r.started(2);
        eq("done", r.next(), SyncRuns.NONE);
        check("ends", r.end());
        eq("the end stops up to the refused start", r.lastStart(), 2);
        // idle and refused: its own id (stopSelf(startId) there), and the next service counts from 1 again
        r.started(1);
        eq("idle refused start", r.lastStart(), 1);
        r.started(1);
        check("next lifetime starts", r.ask(true, false, null, 1));
        eq("watch", r.next(), SyncRuns.WATCH);
        eq("done", r.next(), SyncRuns.NONE);
        check("ends", r.end());
        eq("next lifetime stops with stopSelf(1)", r.lastStart(), 1);
        // an older id during a run does not win
        r.ask(false, true, null, 5);
        r.started(3);
        eq("older id during a run ignored", r.lastStart(), 5);
        r.next();
        r.next();
        r.end();
    }

    /**
     * Review of 86b5c5a: every result sentence of the watch sync ({@code ble/WatchSync} and the session's endings in
     * {@code core/withings/Session}) either fits a toast and is toasted as it is, or goes into a notice in full while the
     * toast points there. None is cut (Texts.TOAST_MAX, #60, #89).
     */
    static void watchResults() throws Exception {
        List<String> all = new ArrayList<>();
        all.addAll(sentences(read("app/src/main/java/app/openring/ble/WatchSync.java"), false));
        all.addAll(sentences(read("app/src/main/java/app/openring/core/withings/Session.java"), true));
        check("found the watch results (" + all.size() + ")", all.size() >= 20);
        for (String n : new String[] {"The watch sync failed.", "The ring is busy right now. The watch", "The watch did not connect.",
                "This device did not show the Withings service.", "No watch added yet.", "The watch did not answer."}) {
            boolean found = false;
            for (String t : all) found |= t.startsWith(n);
            check("results include: " + n, found);
        }
        int longOnes = 0;
        for (String t : all) {
            String toast = SyncRuns.watchToast(t, "note"), notice = SyncRuns.watchNotice(t);
            if (app.openring.core.Texts.fitsToast(t)) {
                eq("fits, toasted as it is: " + t, toast, t);
                eq("no notice: " + t, notice, null);
            } else {
                longOnes++;
                eq("too long, the notice has all of it: " + t, notice, t);
            }
        }
        check("the long ones of the review are among them (FAILED, BUSY, NOT_CONNECTED, NO_SERVICE, NO_WATCH)", longOnes >= 5);
        eq("a good sync has no notice", SyncRuns.watchNotice(null), null);
        check("the pointer toast fits", app.openring.core.Texts.fitsToast(SyncRuns.WATCH_SEE_NOTICE));
        check("the notice title fits", app.openring.core.Texts.fitsToast(SyncRuns.WATCH_NOTICE_TITLE));
        for (String t : new String[] {SyncRuns.WATCH_SEE_NOTICE, SyncRuns.WATCH_NOTICE_TITLE}) {
            check("no dash as punctuation: " + t, !t.contains(" - ") && !t.contains("\u2013") && !t.contains("\u2014"));
        }
        String svc = read("app/src/main/java/app/openring/sync/SyncService.java");
        check("the watch part asks for the notice", svc.contains("SyncRuns.watchNotice(r)") && svc.contains("showWatchNotice(notice)"));
        check("the toast points to the notice when it was posted", svc.contains("shown ? SyncRuns.WATCH_SEE_NOTICE : text"));
        // review of e723e54: a notice Android drops without a word (notifications off for the app, the channel blocked) does
        // not count as shown, so the toast has the whole sentence; only a good watch sync removes an older notice
        String show = svc.substring(svc.indexOf("boolean showWatchNotice(String text)"));
        show = show.substring(0, show.indexOf("nm.notify(WATCH_FAILED_ID,"));
        check("notifications off for the app: not shown", show.contains("if (!nm.areNotificationsEnabled()) return false;"));
        check("the channel blocked or missing: not shown", show.contains("nm.getNotificationChannel(CHANNEL)")
                && show.contains("ch == null || ch.getImportance() == NotificationManager.IMPORTANCE_NONE) return false;"));
        check("no permission: not shown", show.contains("POST_NOTIFICATIONS"));
        check("showing a notice never removes one", !show.contains("cancel("));
        check("only a good watch sync removes the old notice", svc.contains("final boolean good = r == null;")
                && svc.contains("if (good) cancelWatchNotice();"));
        int cancels = 0;
        for (int i = svc.indexOf("cancel(WATCH_FAILED_ID)"); i >= 0; i = svc.indexOf("cancel(WATCH_FAILED_ID)", i + 1)) cancels++;
        eq("one place removes the watch notice", cancels, 1);
        eq("the notice title fits every result", SyncRuns.WATCH_NOTICE_TITLE, "Watch sync did not run");
        check("the watch notice has its own id", svc.contains("nm.notify(WATCH_FAILED_ID,") && svc.contains("WATCH_FAILED_ID = 9;"));
        check("every start is counted before startForeground", svc.indexOf("RUNS.started(startId);") > 0
                && svc.indexOf("RUNS.started(startId);") < svc.indexOf("startForeground(ID, n"));
    }

    /** The texts of {@code public static final String X = "...";} constants; {@code dot}: only sentences (not the message names). */
    static List<String> sentences(String src, boolean dot) {
        List<String> out = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("public static final String [A-Z_]+ = \"([^\"]*)\";").matcher(src);
        while (m.find()) if (!dot || m.group(1).endsWith(".")) out.add(m.group(1));
        return out;
    }

    /**
     * Issue #592: a start between the worker's last part and the end. Before, the old thread then removed the listener, the
     * notice and the service of the new sync. Now the end refuses and a new worker takes it.
     */
    static void race592() {
        SyncRuns r = new SyncRuns();
        check("first sync", r.ask(false, true, null, 1));
        eq("ring", r.next(), SyncRuns.RING);
        eq("worker finds nothing", r.next(), SyncRuns.NONE);
        // the person taps Sync now, before the end ran on the main thread
        check("the start does not start a second worker", !r.ask(false, true, null, 2));
        check("the end refuses: work waits", !r.end());
        check("still running", r.running());
        eq("the new worker gets the ring", r.next(), SyncRuns.RING);
        eq("then nothing", r.next(), SyncRuns.NONE);
        check("now it ends", r.end());
        eq("stopSelf with the newest start", r.lastStart(), 2);
        // and a start after the end is a fresh run
        check("a start after the end starts a worker", r.ask(false, true, null, 3));
    }

    static void watchDone() {
        SyncRuns r = new SyncRuns();
        eq("none yet", r.watchDone(), 0);
        r.ask(true, true, null, 1);
        r.next();
        eq("counted when the watch part ended, not when it began", r.watchDone(), 0);
        r.next(); // the ring
        eq("one after the watch part", r.watchDone(), 1);
        r.next();
        r.end();
        eq("the ring does not count", r.watchDone(), 1);
        r.ask(true, false, null, 2);
        r.next();
        r.next();
        r.end();
        eq("two", r.watchDone(), 2);
    }

    static void texts() {
        eq("watched synced", SyncRuns.watchToast(null, null), "Watch synced");
        eq("the plan's note", SyncRuns.watchToast(null, "note"), "note");
        eq("the sync's sentence wins", SyncRuns.watchToast("The watch did not connect.", "note"), "The watch did not connect.");
        eq("before the first step", SyncRuns.watchNotificationText(null), "Starting");
        eq("step line without the title", SyncRuns.watchNotificationText("Syncing your watch: step 2 of 5, activity"), "Step 2 of 5, activity");
        eq("background words dropped", SyncRuns.watchNotificationText("Syncing your watch in the background: connecting"), "Connecting");
        eq("title only", SyncRuns.watchNotificationText("Syncing your watch"), "Starting");
        eq("another line as it is", SyncRuns.watchNotificationText("Something else"), "Something else");
        for (String t : new String[] {SyncRuns.WATCH_TITLE, SyncRuns.WATCH_NOT_STARTED, SyncRuns.watchToast(null, null)}) {
            check("no dash as punctuation: " + t, !t.contains(" - ") && !t.contains("\u2013") && !t.contains("\u2014"));
        }
        check("the failure names where to look (Help, Data check and log), as WatchSync.FAILED", SyncRuns.WATCH_NOT_STARTED.contains("Help, Data check and log"));
        check("and fits a toast", app.openring.core.Texts.fitsToast(SyncRuns.WATCH_NOT_STARTED));
        // the watch's real line starts with the title the notice strips
        app.openring.core.SyncProgress.Watch w = new app.openring.core.SyncProgress.Watch();
        String line = w.line();
        check("no line while idle", line == null);
    }

    /**
     * The service's threads: one main thread (onStartCommand and the end) and the worker; thousands of starts at random
     * moments. Never two workers at once, every start's work done, never an end while work waits, and the service idle at
     * the end.
     */
    static void threads() throws Exception {
        final SyncRuns r = new SyncRuns();
        final ExecutorService main = Executors.newSingleThreadExecutor();
        final AtomicInteger workers = new AtomicInteger(), most = new AtomicInteger(), parts = new AtomicInteger(),
                ends = new AtomicInteger(), badEnds = new AtomicInteger();
        final Random rnd = new Random(592);
        final Runnable[] work = new Runnable[1];
        work[0] = new Runnable() {
            @Override
            public void run() {
                int now = workers.incrementAndGet();
                most.accumulateAndGet(now, Math::max);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        while (r.next() != SyncRuns.NONE) {
                            parts.incrementAndGet();
                            if ((parts.get() & 7) == 0) Thread.yield();
                        }
                        workers.decrementAndGet();
                        main.execute(new Runnable() {
                            @Override
                            public void run() {
                                if (r.end()) {
                                    ends.incrementAndGet();
                                    if (r.watchAsked()) badEnds.incrementAndGet();
                                } else work[0].run();
                            }
                        });
                    }
                }).start();
            }
        };
        int asks = 3000;
        final AtomicInteger id = new AtomicInteger();
        for (int i = 0; i < asks; i++) {
            final boolean watch = rnd.nextBoolean(), ring = !watch || rnd.nextBoolean();
            main.execute(new Runnable() {
                @Override
                public void run() {
                    if (r.ask(watch, ring, null, id.incrementAndGet())) work[0].run();
                }
            });
            if (rnd.nextInt(10) == 0) Thread.sleep(0, 200000);
        }
        long until = System.currentTimeMillis() + 10000;
        while (System.currentTimeMillis() < until) {
            Future<Boolean> idle = main.submit(new Callable<Boolean>() {
                @Override
                public Boolean call() {
                    return !r.running();
                }
            });
            if (idle.get() && workers.get() == 0) break;
            Thread.sleep(5);
        }
        main.shutdown();
        main.awaitTermination(5, TimeUnit.SECONDS);
        check("never two workers at once (" + most.get() + ")", most.get() == 1);
        check("idle at the end", !r.running() && workers.get() == 0);
        check("no end with a watch waiting", badEnds.get() == 0);
        check("work done (" + parts.get() + " parts, " + ends.get() + " ends)", parts.get() > 0 && ends.get() > 0);
        eq("the newest start id", r.lastStart(), asks);
    }

    static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    static void sources() throws Exception {
        String base = "app/src/main/java/app/openring/";
        String svc = read(base + "sync/SyncService.java");
        check("the service stops only up to the newest start (#592)", svc.contains("stopSelf(RUNS.lastStart())"));
        check("no plain stopSelf() left", !svc.contains("stopSelf();"));
        check("the end runs on the main thread", svc.contains("main.post(new Runnable()") && svc.contains("end(shown);"));
        check("the end refuses while work waits", svc.contains("if (!RUNS.end()) {"));
        check("the watch part runs in the service", svc.contains("app.openring.ble.WatchSync.run(getApplicationContext())"));
        check("the end is not on the worker any more", !svc.contains("running = false;"));
        check("connected device type kept", svc.contains("FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE"));
        check("one wake lock per worker, 3 hours as before", svc.contains("wl.acquire(3 * 60 * 60 * 1000L)"));
        String mainA = read(base + "ui/MainActivity.java");
        String settings = read(base + "ui/SettingsActivity.java");
        for (String[] s : new String[][] {{"MainActivity", mainA}, {"SettingsActivity", settings}}) {
            check(s[0] + " runs no watch sync thread of its own (#609)", !s[1].contains("\"watch sync\")") && !s[1].contains("WatchSync.run("));
            check(s[0] + " starts the watch through the service", s[1].contains("SyncService.startWatch("));
            check(s[0] + " says already running while the service has one", s[1].contains("SyncService.RUNS.watchAsked()"));
        }
        check("the main screen reloads after a watch part on any screen (#535)",
                mainA.contains("watchDone != seenWatchDone") && mainA.contains("SyncService.startWatch(this, thenRing, note)"));
        String manifest = read("app/src/main/AndroidManifest.xml");
        check("no new permission: the service keeps its one type",
                manifest.contains("android:name=\"app.openring.sync.SyncService\"") && manifest.contains("android:foregroundServiceType=\"connectedDevice\""));
    }
}
