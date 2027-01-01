import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

import app.openring.core.DeviceValues;
import app.openring.core.MainDevice;

/**
 * Which device counts for each value (issue #505, phase 2a, {@code core/DeviceValues}): the saved text, the top choice, the rows,
 * and that the default choices give every value exactly the main device of before: on all combinations of the top choice, the
 * devices there and a row, through {@link MainDevice#nightFrom}, and on WatchTest's 30 made up days through {@link MainDevice#of}
 * (every field and line the same). A row moves only its own value. Run with tests/run_tests.sh, after WatchTest (it reuses its
 * made up days).
 */
public class DeviceValuesTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++;
        else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name);
    }

    static void check(String name, boolean ok, Object detail) {
        check(name, ok);
        if (!ok) System.out.println("       got: " + detail);
    }

    static void eq(String name, Object got, Object want) {
        check(name, want == null ? got == null : want.equals(got), got);
    }

    static final int R = MainDevice.RING, W = MainDevice.WATCH, P = MainDevice.PHONE;

    public static void main(String[] args) throws Exception {
        System.out.println("Device per value (#505, phase 2a)");
        saved();
        combinations();
        days();
        texts();
        System.out.println("device values: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    /** The saved text: parse, join, set, Best for each, unknown entries. */
    static void saved() {
        eq("nothing saved: no entry", DeviceValues.join(DeviceValues.parse(null)), null);
        eq("unknown keys and words are left out, the last word of a key wins",
                DeviceValues.join(DeviceValues.parse("sleep=watch|heart=phone|steps=watch|main=ring|x=y|=watch|sleep|heart=ring|sleep=ring")), "heart=ring|sleep=ring");
        eq("spaces around keys and words are trimmed", DeviceValues.join(DeviceValues.parse(" sleep = watch | main = best ")), "sleep=watch|main=best");
        eq("Best for each is saved first", DeviceValues.withBest("heart=watch", true), "main=best|heart=watch");
        eq("a device picked removes Best for each, the rows stay", DeviceValues.withBest("main=best|heart=watch", false), "heart=watch");
        eq("Best for each off with nothing else: nothing left", DeviceValues.withBest("main=best", false), null);
        check("best() reads the entry", DeviceValues.best("main=best") && !DeviceValues.best("sleep=watch") && !DeviceValues.best(null));
        // the top choice: Best for each, or never picked, else the stored device
        check("top: never picked is Best for each", DeviceValues.top(null, -1) == DeviceValues.BEST);
        check("top: Best for each wins over a stored device", DeviceValues.top("main=best", W) == DeviceValues.BEST);
        check("top: a stored device", DeviceValues.top(null, W) == W && DeviceValues.top("sleep=watch", P) == P && DeviceValues.top(null, R) == R);
        check("top: a stored value that is no device is the ring", DeviceValues.top(null, 7) == R);
        // set: the device the top choice gives saves nothing
        eq("set: sleep on the watch with the ring as main device", DeviceValues.set(null, DeviceValues.SLEEP, W, R, true, true), "sleep=watch");
        eq("set: sleep back on the ring removes the row", DeviceValues.set("sleep=watch", DeviceValues.SLEEP, R, R, true, true), null);
        eq("set: the newest row last", DeviceValues.set("sleep=watch", DeviceValues.HEART, W, R, true, true), "sleep=watch|heart=watch");
        eq("set: with the watch as main device the ring is a row", DeviceValues.set(null, DeviceValues.HEART, R, W, true, true), "heart=ring");
        eq("set: with the phone as main device the ring is sleep's own default", DeviceValues.set(null, DeviceValues.SLEEP, R, P, true, true), null);
        eq("set: with the phone as main device the watch is a row", DeviceValues.set(null, DeviceValues.SLEEP, W, P, true, true), "sleep=watch");
        eq("set: steps have no row in this phase", DeviceValues.set(null, DeviceValues.STEPS, W, R, true, true), null);
        eq("set: no phone row", DeviceValues.set(null, DeviceValues.SLEEP, P, R, true, true), null);
        eq("set: Best for each stays", DeviceValues.set("main=best", DeviceValues.SLEEP, W, R, true, true), "main=best|sleep=watch");
        check("row: read back, -1 for none", DeviceValues.row("sleep=watch", DeviceValues.SLEEP) == W && DeviceValues.row("sleep=watch", DeviceValues.HEART) == -1
                && DeviceValues.row("heart=ring", DeviceValues.HEART) == R && DeviceValues.row(null, DeviceValues.STEPS) == -1);
        check("words of the devices", "ring".equals(DeviceValues.word(R)) && "watch".equals(DeviceValues.word(W)) && "phone".equals(DeviceValues.word(P))
                && DeviceValues.device("watch") == W && DeviceValues.device("phone") == -1 && DeviceValues.device(null) == -1);
        check("keys", "sleep".equals(DeviceValues.key(DeviceValues.SLEEP)) && "heart".equals(DeviceValues.key(DeviceValues.HEART))
                && DeviceValues.key(DeviceValues.STEPS) == null && DeviceValues.key(DeviceValues.WORKOUTS) == null);
        check("Choice.all and single", DeviceValues.Choice.all(W).single() && DeviceValues.Choice.all(W).night == W && !new DeviceValues.Choice(R, W, R).single());
        // a tap on a top chip drops a row that now equals the new default (review of #664): on Best for each, Sleep on the watch;
        // then Watch (the row now shows as the default, without "Your choice"); then Ring: no row comes back
        String seq = DeviceValues.set(DeviceValues.withBest(null, true), DeviceValues.SLEEP, W, MainDevice.defaultMain(true, true, false), true, true);
        eq("pick: Best for each with Sleep on the watch", seq, "main=best|sleep=watch");
        seq = DeviceValues.pick(seq, false, W, true, true);
        eq("pick: then Watch: the row equals the watch's default and is dropped", seq, null);
        eq("pick: the status then", DeviceValues.status(DeviceValues.top(seq, W), W, seq, true, true), "Watch");
        seq = DeviceValues.pick(seq, false, R, true, true);
        eq("pick: then Ring: no sleep from the watch comes back", DeviceValues.status(DeviceValues.top(seq, R), R, seq, true, true), "Ring");
        check("pick: then Ring: nothing saved, sleep from the ring", seq == null && DeviceValues.choice(seq, R, true, true).night == R);
        eq("pick: a row that differs from the new default stays", DeviceValues.pick("heart=watch", true, R, true, true), "main=best|heart=watch");
        eq("pick: a device picked over Best for each drops the row it now gives", DeviceValues.pick("main=best|heart=watch|sleep=watch", false, W, true, true), null);
        eq("pick: the phone as main device keeps a watch row (sleep's default is then the ring)", DeviceValues.pick("sleep=watch", false, P, true, true), "sleep=watch");
        check("rowDefault: workouts from the watch only, steps the main device", DeviceValues.rowDefault(DeviceValues.WORKOUTS, R, true, true) == W
                && DeviceValues.rowDefault(DeviceValues.WORKOUTS, R, true, false) == -1 && DeviceValues.rowDefault(DeviceValues.STEPS, P, true, true) == P
                && DeviceValues.rowDefault(DeviceValues.SLEEP, P, false, false) == -1);
    }

    /**
     * Every top choice (never picked, Best for each, Ring, Watch, Phone) times every set of devices (7) times every row (none, Ring,
     * Watch), for sleep and the heart rate of the day: without a row, or with a row for a device that is not there, the value has
     * exactly the main device of before; and the night through nightFrom on all 8 combinations of ring night, watch night and
     * night by hand is the main device's of before, or the row's.
     */
    static void combinations() {
        String[] tops = {null, "main=best", null, null, null};
        int[] stored = {-1, R, R, W, P};
        int cases = 0, nights = 0, bad = 0, badNight = 0, badOne = 0;
        StringBuilder why = new StringBuilder();
        for (int t = 0; t < tops.length; t++) {
            for (int set = 1; set < 8; set++) {
                boolean ring = (set & 1) != 0, watch = (set & 2) != 0, phone = (set & 4) != 0;
                int top = DeviceValues.top(tops[t], stored[t]);
                // the main device shown, as the day load works it out (without a ring a stored ring falls back)
                int st = !ring && top == R ? -1 : top;
                int main = MainDevice.shown(st, ring, watch, phone);
                // before this phase: never picked and Best for each did not exist, a never picked main device is the default
                // (Best for each is new: before, it was "never picked", the default main device)
                int before = t <= 1 ? MainDevice.defaultMain(ring, watch, phone) : MainDevice.shown(!ring && stored[t] == R ? -1 : stored[t], ring, watch, phone);
                for (int v : new int[] {DeviceValues.SLEEP, DeviceValues.HEART}) {
                    for (int rowDev : new int[] {-1, R, W}) {
                        String saved = rowDev < 0 ? tops[t] : DeviceValues.join(DeviceValues.parse((tops[t] == null ? "" : tops[t] + "|") + DeviceValues.key(v) + "=" + DeviceValues.word(rowDev)));
                        DeviceValues.Choice c = DeviceValues.choice(saved, main, ring, watch);
                        int got = v == DeviceValues.SLEEP ? c.night : c.heart;
                        boolean there = rowDev == R && ring || rowDev == W && watch;
                        int want = there ? rowDev : main;
                        cases++;
                        if (got != want || c.steps != main) {
                            bad++;
                            why.append(t).append('/').append(set).append('/').append(v).append('/').append(rowDev).append(' ');
                        }
                        // the default choices: exactly the main device of before
                        if (rowDev < 0 && (got != before || !c.single())) {
                            bad++;
                            why.append("default ").append(t).append('/').append(set).append(' ');
                        }
                        // a row for a device that is not there (one device of ring and watch) never changes a value
                        if (rowDev >= 0 && !there && got != main) badOne++;
                        if (v != DeviceValues.SLEEP) continue;
                        for (int n = 0; n < 8; n++) {
                            boolean rn = ring && (n & 1) != 0, wn = watch && (n & 2) != 0, hn = (n & 4) != 0;
                            int g = MainDevice.nightFrom(c.night, rn, wn, hn);
                            int w = MainDevice.nightFrom(there ? rowDev : before, rn, wn, hn);
                            nights++;
                            if (g != w) badNight++;
                        }
                    }
                }
            }
        }
        check("every top choice, set of devices and row: the device of each value (" + cases + " cases)", cases == 210 && bad == 0, why);
        check("a row for a device that is not there never changes a value", badOne == 0, badOne);
        check("the night through nightFrom: the main device's of before, or the row's (" + nights + " checks)", nights == 840 && badNight == 0, badNight);
    }

    /** WatchTest's 30 made up days through MainDevice.of: the default is the day of before, a row moves only its own value. */
    static void days() throws Exception {
        ZoneId z = WatchTest.MD_ZONE;
        boolean same = true, heart = true, night = true, forgotten = true, phone = true, lines = true;
        int days = 0, splitHeart = 0, splitNight = 0;
        StringBuilder why = new StringBuilder();
        for (Object[] c : WatchTest.srcCases()) {
            LocalDate d = (LocalDate) c[1];
            double from = d.atStartOfDay(z).toEpochSecond(), to = d.plusDays(1).atStartOfDay(z).toEpochSecond();
            MainDevice.Ring r = (MainDevice.Ring) c[2];
            MainDevice.Watch w = (MainDevice.Watch) c[3];
            days++;
            MainDevice.Day ring = MainDevice.of(R, d, from, to, z, r, w), watch = MainDevice.of(W, d, from, to, z, r, w);
            for (int m : new int[] {R, W}) {
                MainDevice.Day old = m == R ? ring : watch;
                // the default choices (no row): every field and line as before
                MainDevice.Day nw = MainDevice.of(DeviceValues.choice(null, m, true, true), d, from, to, z, r, w, null);
                if (!WatchTest.srcPrint(old).equals(WatchTest.srcPrint(nw)) || nw.nightMain != -1 || nw.heartMain != -1) {
                    same = false;
                    why.append("default ").append(c[0]).append('/').append(m).append(' ');
                }
            }
            // heart rate from the ring, steps from the watch: the watch's steps and night, the ring's line, exactly
            MainDevice.Day hs = MainDevice.of(new DeviceValues.Choice(W, R, W), d, from, to, z, r, w, null);
            boolean h1 = steps(hs).equals(steps(watch)) && heartOf(hs).equals(heartOf(ring)) && nightOf(hs).equals(nightOf(watch))
                    && eqs(MainDevice.heartLine(hs, z), MainDevice.heartLine(ring, z)) && eqs(MainDevice.nightLine(hs), MainDevice.nightLine(watch))
                    && eqs(MainDevice.stepsLine(hs, z, Locale.US), MainDevice.stepsLine(watch, z, Locale.US)) && eqs(MainDevice.stepsNote(hs), MainDevice.stepsNote(watch));
            // and the other way round
            MainDevice.Day hr = MainDevice.of(new DeviceValues.Choice(R, W, R), d, from, to, z, r, w, null);
            boolean h2 = steps(hr).equals(steps(ring)) && heartOf(hr).equals(heartOf(watch)) && nightOf(hr).equals(nightOf(ring))
                    && eqs(MainDevice.heartLine(hr, z), MainDevice.heartLine(watch, z)) && eqs(MainDevice.stepsLine(hr, z, Locale.US), MainDevice.stepsLine(ring, z, Locale.US));
            if (!h1 || !h2) {
                heart = false;
                why.append("heart ").append(c[0]).append(h1).append(h2).append(' ');
            }
            if (!heartOf(ring).equals(heartOf(watch))) splitHeart++;
            // sleep from the watch, the rest from the ring: the watch's night, the ring's steps and line
            MainDevice.Day ns = MainDevice.of(new DeviceValues.Choice(W, R, R), d, from, to, z, r, w, null);
            boolean n1 = nightOf(ns).equals(nightOf(watch)) && steps(ns).equals(steps(ring)) && heartOf(ns).equals(heartOf(ring))
                    && eqs(MainDevice.nightLine(ns), MainDevice.nightLine(watch)) && ns.nightFromOther() == watch.nightFromOther()
                    && eqs(MainDevice.heartLine(ns, z), MainDevice.heartLine(ring, z));
            String too = MainDevice.ringTooLine(ns, 80), tooOld = MainDevice.ringTooLine(watch, 80);
            boolean n2 = too == null ? tooOld == null : tooOld != null && too.endsWith(MainDevice.RING_FOR_SLEEP) && tooOld.startsWith(too.substring(0, too.length() - MainDevice.RING_FOR_SLEEP.length()));
            if (!n1 || !n2) {
                night = false;
                why.append("night ").append(c[0]).append(n1).append(n2).append(' ');
            }
            if (!nightOf(ring).equals(nightOf(watch))) splitNight++;
            // the watch forgotten (no rows) with rows on the watch saved: the ring's day, every field and line
            DeviceValues.Choice gone = DeviceValues.choice("sleep=watch|heart=watch", R, true, false);
            MainDevice.Day alone = MainDevice.of(R, d, from, to, z, r, null);
            forgotten &= gone.single() && WatchTest.srcPrint(alone).equals(WatchTest.srcPrint(MainDevice.of(gone, d, from, to, z, r, null, null)));
            // even when a row reaches of() for a device without rows: the ring's numbers and lines
            forgotten &= WatchTest.srcPrint(alone).equals(WatchTest.srcPrint(MainDevice.of(new DeviceValues.Choice(W, W, R), d, from, to, z, r, null, null)));
            // the phone as main device, the default choices: as before
            MainDevice.Day po = MainDevice.of(P, d, from, to, z, r, w, new MainDevice.Phone());
            phone &= WatchTest.srcPrint(po).equals(WatchTest.srcPrint(MainDevice.of(DeviceValues.choice(null, P, true, true), d, from, to, z, r, w, new MainDevice.Phone())));
            // a heart row on the ring with the phone as main device is the ring's line
            MainDevice.Day ph = MainDevice.of(new DeviceValues.Choice(P, R, P), d, from, to, z, r, w, new MainDevice.Phone());
            lines &= heartOf(ph).equals(heartOf(MainDevice.of(R, d, from, to, z, r, w, new MainDevice.Phone()))) && steps(ph).equals(steps(po));
        }
        check("WatchTest's made up days: the default choices give every field and line of before (" + days + " days, each with ring and watch as main device: its 30 fingerprints)", days == 15 && same, why);
        check("heart rate and steps from different devices: each exactly as that device as main device (" + splitHeart + " days where the lines differ)", heart && splitHeart > 0, why);
        check("sleep from the watch, the rest from the ring: the watch's night, the ring's steps and line (" + splitNight + " days where the nights differ)", night && splitNight > 0, why);
        check("a forgotten watch with rows saved: the ring's day, every field and line", forgotten);
        check("the phone as main device: the default choices as before", phone);
        check("the phone as main device with heart rate on the ring: the ring's line, the phone's steps", lines);
    }

    static boolean eqs(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    static String steps(MainDevice.Day d) {
        return d.main + "|" + d.steps + "|" + d.metres + "|" + d.fillSteps + "|" + WatchTest.srcRanges(d.stepFill) + "|" + d.whole + "|" + d.base + "|" + d.fills.size();
    }

    static String heartOf(MainDevice.Day d) {
        return WatchTest.srcTs(d.hr) + "|" + WatchTest.srcRanges(d.hrFill) + "|" + d.hrFrom;
    }

    static String nightOf(MainDevice.Day d) {
        return (d.watchNight == null ? "-" : d.watchNight.start + "/" + d.watchNight.end) + "|" + (d.otherNight == null ? "-" : d.otherNight.start + "/" + d.otherNight.end)
                + "|" + d.ringNight + "|" + (d.watchNightHeart == null) + (d.otherNightHeart == null);
    }

    /** The texts of the fold: exact, plain, no dashes as punctuation. */
    static void texts() {
        eq("status: never picked", DeviceValues.status(DeviceValues.BEST, R, null, true, true), "Best for each value");
        eq("status: the ring picked", DeviceValues.status(R, R, null, true, true), "Ring");
        eq("status: the phone picked", DeviceValues.status(P, P, null, true, true), "Phone (steps only)");
        eq("status: a row", DeviceValues.status(R, R, "sleep=watch", true, true), "Ring, sleep from your watch");
        eq("status: two rows with Best for each", DeviceValues.status(DeviceValues.BEST, R, "main=best|sleep=watch|heart=watch", true, true),
                "Best for each value, sleep from your watch, heart rate from your watch");
        eq("status: a row equal to the main device is not named", DeviceValues.status(W, W, "sleep=watch", true, true), "Watch");
        eq("status: a row for a device not there is not named", DeviceValues.status(R, R, "heart=watch", true, false), "Ring");
        eq("row line: sleep on the ring", DeviceValues.rowLine(DeviceValues.SLEEP, R, R, false),
                "Also the sleep score and the night's lowest heart rate. Best: your ring measures at the finger every 5 minutes. A night only your watch recorded still shows.");
        eq("row line: heart rate on the watch, changed", DeviceValues.rowLine(DeviceValues.HEART, W, R, true),
                "Your watch measures about every 10 to 30 minutes; your ring fills the time the watch was not worn. Your choice. Tap Ring to go back.");
        eq("row line: steps", DeviceValues.rowLine(DeviceValues.STEPS, R, R, false), "Follows the main device above; the others fill the time it was not worn.");
        eq("row line: steps with Best for each (no main device chip lit)", DeviceValues.rowLine(DeviceValues.STEPS, R, R, false, true),
                "For now from your ring; the others fill the time it was not worn.");
        eq("row line: steps with Best for each and only a watch and the phone", DeviceValues.rowLine(DeviceValues.STEPS, W, W, false, true),
                "For now from your watch; the others fill the time it was not worn.");
        eq("row line: sleep with Best for each is its own line", DeviceValues.rowLine(DeviceValues.SLEEP, R, R, false, true), DeviceValues.rowLine(DeviceValues.SLEEP, R, R, false));
        eq("row line: workouts", DeviceValues.rowLine(DeviceValues.WORKOUTS, W, W, false), "Only your watch records workouts.");
        eq("names", DeviceValues.name(DeviceValues.SLEEP) + "|" + DeviceValues.name(DeviceValues.HEART) + "|" + DeviceValues.name(DeviceValues.STEPS) + "|"
                + DeviceValues.name(DeviceValues.WORKOUTS) + "|" + DeviceValues.name(9), "Sleep and its stages|Heart rate of the day|Steps|Workouts|Sleep and its stages");
        boolean plain = true;
        java.util.List<String> all = new java.util.ArrayList<String>(java.util.Arrays.asList(DeviceValues.texts()));
        for (int v = 0; v < 4; v++) for (int dv : new int[] {R, W}) {
            all.add(DeviceValues.rowLine(v, dv, R, true));
            all.add(DeviceValues.rowLine(v, dv, W, false));
            all.add(DeviceValues.rowLine(v, dv, W, false, true));
        }
        all.add(MainDevice.RING_FOR_SLEEP);
        all.add(app.openring.ui.Explain.MAIN_BEST);
        for (String t : all) plain &= !t.contains(" - ") && !t.contains("\u2013") && !t.contains("\u2014") && !t.contains("--");
        check("texts are plain (no dashes)", plain);
        eq("explain text for Best for each: sleep and heart rate, steps keep their device for now", app.openring.ui.Explain.MAIN_BEST,
                "Sleep and the heart rate of the day come from the device that measures them best (the rows below); steps keep "
                + "their device of before for now. When a device was not worn, another one fills the time, and the screen says so. Switching changes only "
                + "what is shown, nothing stored.");
    }
}
