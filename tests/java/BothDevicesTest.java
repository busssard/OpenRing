import app.openring.core.BothDevices;
import app.openring.core.ChartDevices;
import app.openring.core.MainDevice;
import app.openring.core.analysis.LeftOut;
import app.openring.core.analysis.TS;
import app.openring.core.withings.Records;
import app.openring.core.withings.WatchDays;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Ring and watch worn together (issue #505, design round, phase 1a; {@code core/BothDevices}) and #370 (the Steps tile named from
 * the device the day's steps come from): the sources and the watch's other night kept on the day without changing a shown number,
 * nights paired by overlap (half the shorter one; clock change nights, another zone, a watch night ending after 18:00), step
 * totals only when both were worn an hour, the worn hours hint, the value of any two series at a time with left out times
 * (#254), and the texts. Made up days only. Run with tests/run_tests.sh, after WatchTest (it reuses WatchTest's made up days).
 */
public class BothDevicesTest {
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

    static final ZoneId Z = ZoneId.of("Europe/Zurich");
    static final LocalDate DAY = LocalDate.of(2026, 6, 10);

    static double at(LocalDate d, double h, ZoneId z) {
        return d.atStartOfDay(z).toEpochSecond() + h * 3600;
    }

    static double from(LocalDate d, ZoneId z) {
        return d.atStartOfDay(z).toEpochSecond();
    }

    static double to(LocalDate d, ZoneId z) {
        return d.plusDays(1).atStartOfDay(z).toEpochSecond();
    }

    public static void main(String[] args) throws Exception {
        sourcesKept();
        otherNight();
        sameNight();
        sleepPairs();
        clockChangeNights();
        anotherZone();
        lateWatchNight();
        stepPairs();
        leftOut();
        valueAt();
        notes370();
        texts();
        lines1b();
        numbersStay1b();
        dayHeart1b();
        nightHeart1b();
        tips1b();
        review547();
        stagesBoth1b2();
        plan1b2();
        rowAt1b2();
        tips1b2();
        wakes1b2();
        numbersStay1b2();
        sourcePins1b2();
        watchMinute660();
        legendPin661();
        System.out.println("both devices: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ---------------------------------------------------------------- the day keeps its sources, every shown number the same

    /** Every made up day of WatchTest's fingerprints: the sources kept are the ones built alone, read only, and nothing shown moved. */
    static void sourcesKept() throws Exception {
        boolean sameSources = true, readOnly = true, sameShown = true;
        int days = 0;
        for (Object[] c : WatchTest.srcCases()) {
            LocalDate d = (LocalDate) c[1];
            double f = from(d, Z), t = to(d, Z);
            MainDevice.Ring r = (MainDevice.Ring) c[2];
            MainDevice.Watch w = (MainDevice.Watch) c[3];
            for (int main : new int[] {MainDevice.RING, MainDevice.WATCH}) {
                MainDevice.Day x = MainDevice.of(main, d, f, t, Z, r, w);
                MainDevice.Source rs = MainDevice.ring(r, f, t, Z), ws = MainDevice.watch(w == null ? new MainDevice.Watch() : w, f, t);
                MainDevice.Source xr = BothDevices.source(x, MainDevice.RING), xw = BothDevices.source(x, MainDevice.WATCH);
                sameSources &= x.sources.size() == 2 && xr != null && xw != null && BothDevices.source(x, MainDevice.PHONE) == null
                        && same(xr, rs) && same(xw, ws);
                try {
                    x.sources.add(rs);
                    readOnly = false;
                } catch (UnsupportedOperationException e) {
                    // read only, as it should be
                }
                // reading the pairs changes nothing on the day: the fingerprint before and after is the same
                String before = WatchTest.srcPrint(x);
                BothDevices.steps(x, f, Double.NaN, Locale.US);
                BothDevices.bothWorn(x, MainDevice.RING, MainDevice.WATCH);
                BothDevices.watchNight(x);
                sameShown &= before.equals(WatchTest.srcPrint(x));
                days++;
            }
        }
        check("#505 sources: each day keeps the ring's and the watch's source, the same as built alone", sameSources && days == 30);
        check("#505 sources: the list is read only", readOnly);
        check("#505 sources: reading the pairs changes no shown field or line (WatchTest's fingerprints pin the rest)", sameShown);
        MainDevice.Phone p = new MainDevice.Phone();
        p.intervals.add(new double[] {at(DAY, 14, Z), at(DAY, 15, Z), 900});
        MainDevice.Day withPhone = MainDevice.of(MainDevice.RING, DAY, from(DAY, Z), to(DAY, Z), Z, WatchTest.srcRing(DAY, 99, 99, 7000), WatchTest.srcWatch(DAY, 99, 99), p);
        check("#505 sources: with the phone there are three, in the order ring, watch, phone", withPhone.sources.size() == 3
                && withPhone.sources.get(0).kind == MainDevice.RING && withPhone.sources.get(1).kind == MainDevice.WATCH && withPhone.sources.get(2).kind == MainDevice.PHONE);
    }

    static boolean same(MainDevice.Source a, MainDevice.Source b) {
        if (a.kind != b.kind || a.present != b.present || !WatchTest.bits(a.steps, b.steps) || !WatchTest.bits(a.metres, b.metres)) return false;
        if (!Arrays.equals(a.worn, b.worn) || a.parts.size() != b.parts.size()) return false;
        for (int i = 0; i < a.parts.size(); i++) if (!Arrays.equals(a.parts.get(i), b.parts.get(i))) return false;
        return true;
    }

    // ---------------------------------------------------------------- the watch's night when the ring's is shown

    static MainDevice.Ring nightRing(LocalDate d, double startH, double endH, ZoneId z) {
        MainDevice.Ring r = WatchTest.srcRing(d, 99, 99, 7000);
        r.sleeps.add(new double[] {at(d, startH, z), at(d, endH, z)});
        r.night = true;
        return r;
    }

    /** A watch night of pieces from {@code startH} to {@code endH} hours of {@code d} (negative: the evening before). */
    static MainDevice.Watch nightWatch(LocalDate d, double startH, double endH, ZoneId z) {
        MainDevice.Watch w = new MainDevice.Watch();
        long a = (long) at(d, startH, z), b = (long) at(d, endH, z);
        long mid = a + (b - a) / 2;
        w.sleep.add(new Records.Sleep(a, (int) (mid - a), Records.LIGHT));
        w.sleep.add(new Records.Sleep(mid, (int) (b - mid - 1800), Records.DEEP));
        w.sleep.add(new Records.Sleep(b - 1800, 1800, Records.AWAKE));
        return w;
    }

    static void otherNight() {
        double f = from(DAY, Z), t = to(DAY, Z);
        MainDevice.Ring r = nightRing(DAY, -1, 7, Z);
        MainDevice.Watch w = nightWatch(DAY, -0.5, 7.5, Z);
        MainDevice.Day ringMain = MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, w);
        MainDevice.Day watchMain = MainDevice.of(MainDevice.WATCH, DAY, f, t, Z, r, w);
        check("#505 other night: ring main: the ring's night shown, the watch's kept aside", ringMain.watchNight == null && ringMain.otherNight != null);
        check("#505 other night: watch main: the watch's night shown, none aside", watchMain.watchNight != null && watchMain.otherNight == null);
        WatchDays.Night a = BothDevices.watchNight(ringMain), b = BothDevices.watchNight(watchMain);
        check("#505 other night: the same watch night either way", a != null && b != null && a.start == b.start && a.end == b.end && a.asleepMin() == b.asleepMin());
        MainDevice.Day noWatch = MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, null);
        check("#505 other night: without a watch none", noWatch.otherNight == null && BothDevices.watchNight(noWatch) == null && BothDevices.watchNight(null) == null);
        MainDevice.Day phoneMain = MainDevice.of(MainDevice.PHONE, DAY, f, t, Z, r, w, new MainDevice.Phone());
        check("#505 other night: phone main: the ring's night shown, the watch's aside", phoneMain.watchNight == null && phoneMain.otherNight != null);
    }

    // ---------------------------------------------------------------- nights paired by overlap

    static void sameNight() {
        double h = 3600;
        check("#505 pair: the same times pair", BothDevices.sameNight(0, 8 * h, 0, 8 * h));
        check("#505 pair: a short night inside a long one pairs", BothDevices.sameNight(0, 8 * h, 2 * h, 3 * h));
        check("#505 pair: overlap of exactly half the shorter pairs", BothDevices.sameNight(0, 8 * h, 6 * h, 10 * h));
        check("#505 pair: a second less than half does not", !BothDevices.sameNight(0, 8 * h, 6 * h + 1, 10 * h + 1));
        check("#505 pair: nights that do not touch do not", !BothDevices.sameNight(0, 8 * h, 9 * h, 15 * h));
        check("#505 pair: a night without length or time does not", !BothDevices.sameNight(0, 0, 0, 8 * h) && !BothDevices.sameNight(Double.NaN, 8 * h, 0, 8 * h)
                && !BothDevices.sameNight(0, 8 * h, 5 * h, 4 * h));
        check("#505 pair: the threshold is a named half", BothDevices.NIGHT_OVERLAP == 0.5);
    }

    static void sleepPairs() {
        double h = 3600;
        BothDevices.Pair p = BothDevices.sleep(MainDevice.RING, 0, 8 * h, 432, MainDevice.WATCH, 600, 8 * h + 600, 451);
        eq("#505 sleep: the line", p == null ? null : p.line, "Ring 7h 12m, watch 7h 31m");
        check("#505 sleep: each value its own, no average", p != null && p.va == 432 && p.vb == 451 && p.a == MainDevice.RING && p.b == MainDevice.WATCH);
        check("#505 sleep: no pair without a time asleep", BothDevices.sleep(MainDevice.RING, 0, 8 * h, Double.NaN, MainDevice.WATCH, 0, 8 * h, 451) == null
                && BothDevices.sleep(MainDevice.RING, 0, 8 * h, -1, MainDevice.WATCH, 0, 8 * h, 451) == null);
        check("#505 sleep: no pair for nights that do not overlap", BothDevices.sleep(MainDevice.RING, 0, 8 * h, 432, MainDevice.WATCH, 20 * h, 28 * h, 451) == null);
        check("#505 sleep: no watch night, no pair", BothDevices.sleep(0, 8 * h, 432, null, null) == null);
        // any two series: the watch first works the same way
        BothDevices.Pair q = BothDevices.sleep(MainDevice.WATCH, 0, 8 * h, 451, MainDevice.RING, 0, 8 * h, 432);
        eq("#505 sleep: any two devices, the first named first", q == null ? null : q.line, "Watch 7h 31m, ring 7h 12m");
        // through the day: the ring's night and the watch's of the same night
        double f = from(DAY, Z), t = to(DAY, Z);
        MainDevice.Day d = MainDevice.of(MainDevice.RING, DAY, f, t, Z, nightRing(DAY, -1, 7, Z), nightWatch(DAY, -0.5, 7.5, Z));
        WatchDays.Night wn = BothDevices.watchNight(d);
        BothDevices.Pair r = BothDevices.sleep(at(DAY, -1, Z), at(DAY, 7, Z), 431, null, wn);
        eq("#505 sleep: the day's two nights", r == null ? null : r.line, "Ring 7h 11m, watch " + app.openring.core.Texts.hm(wn.asleepMin()));
        // the big line's rule: nothing measured (no sleep, no stage data) shows no number, so no pair; all awake keeps its 0h 0m
        check("#505 sleep: a ring night without sleep or stages, no big number, no pair", app.openring.core.SleepHero.asleep(0, new int[480]) == null
                && BothDevices.sleep(at(DAY, -1, Z), at(DAY, 7, Z), 0, new int[480], wn) == null && BothDevices.sleep(at(DAY, -1, Z), at(DAY, 7, Z), 0, null, wn) == null);
        BothDevices.Pair awake = BothDevices.sleep(at(DAY, -1, Z), at(DAY, 7, Z), 0, new int[] {4, 4, 4}, wn);
        check("#505 sleep: a ring night all awake keeps its 0h 0m, as the big line", awake != null && awake.line.startsWith("Ring 0h 0m, watch "));
    }

    /** Both clock change nights of 2026 in Zurich: real seconds overlap, the watch's night found for the day, its minutes real ones. */
    static void clockChangeNights() {
        for (LocalDate d : new LocalDate[] {LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25)}) {
            double f = from(d, Z), t = to(d, Z);
            // 23:00 to 07:00 by the clock: 7 real hours in spring, 9 in autumn
            double rs = d.minusDays(1).atTime(23, 0).atZone(Z).toEpochSecond(), re = d.atTime(7, 0).atZone(Z).toEpochSecond();
            MainDevice.Ring r = WatchTest.srcRing(d, 99, 99, 5000);
            r.sleeps.add(new double[] {rs, re});
            r.night = true;
            MainDevice.Watch w = new MainDevice.Watch();
            long ws = (long) rs + 1200, we = (long) re + 900;
            w.sleep.add(new Records.Sleep(ws, (int) (we - ws), Records.LIGHT));
            MainDevice.Day day = MainDevice.of(MainDevice.RING, d, f, t, Z, r, w);
            WatchDays.Night wn = BothDevices.watchNight(day);
            double real = (re - rs) / 60.0;
            BothDevices.Pair p = BothDevices.sleep(rs, re, real, null, wn);
            check("#505 clock change " + d + ": the watch night found and paired", wn != null && p != null);
            check("#505 clock change " + d + ": real minutes on both sides", p != null && Math.abs(p.vb - (we - ws) / 60.0) <= 1
                    && p.line.startsWith("Ring " + (d.getMonthValue() == 3 ? "7h 0m" : "9h 0m")));
        }
    }

    /** A night slept in Tokyo: with the day's own zone both nights are found and pair; another real night never pairs. */
    static void anotherZone() {
        ZoneId tokyo = ZoneId.of("Asia/Tokyo");
        double f = from(DAY, tokyo), t = to(DAY, tokyo);
        MainDevice.Ring r = nightRing(DAY, -1.5, 6.5, tokyo);
        MainDevice.Watch w = nightWatch(DAY, -1, 6.75, tokyo);
        // the next night too, so a wrong pick would be possible
        MainDevice.Watch next = nightWatch(DAY.plusDays(1), -1, 6.75, tokyo);
        w.sleep.addAll(next.sleep);
        MainDevice.Day d = MainDevice.of(MainDevice.RING, DAY, f, t, tokyo, r, w);
        WatchDays.Night wn = BothDevices.watchNight(d);
        check("#505 another zone: the watch's night of the same real night", wn != null && wn.start == (long) at(DAY, -1, tokyo));
        check("#505 another zone: it pairs", BothDevices.sleep(at(DAY, -1.5, tokyo), at(DAY, 6.5, tokyo), 450, null, wn) != null);
        // in Zurich the Tokyo night ends at 23:45 the day before: the watch gives it no day there, so nothing to pair it with
        MainDevice.Day zurich = MainDevice.of(MainDevice.RING, DAY, from(DAY, Z), to(DAY, Z), Z, r, w);
        WatchDays.Night wz = BothDevices.watchNight(zurich);
        check("#505 another zone: a watch night of another real night never pairs", wz == null
                || BothDevices.sleep(at(DAY, -1.5, tokyo), at(DAY, 6.5, tokyo), 450, null, wz) == null);
        BothDevices.Pair other = BothDevices.sleep(at(DAY, -1.5, tokyo), at(DAY, 6.5, tokyo), 450, null,
                WatchDays.nightFor(next.sleep, DAY.plusDays(1), zones(tokyo)));
        check("#505 another zone: the next night's watch night does not pair with this ring night", other == null);
    }

    static WatchDays.Zones zones(final ZoneId z) {
        return new WatchDays.Zones() {
            @Override
            public ZoneId at(double unix) {
                return z;
            }
        };
    }

    /** A day sleeper: the ring's night 10:00 to 19:00, the watch's ends after 18:00, so the watch has no night for the day. */
    static void lateWatchNight() {
        double f = from(DAY, Z), t = to(DAY, Z);
        MainDevice.Ring r = nightRing(DAY, 10, 19, Z);
        MainDevice.Watch w = nightWatch(DAY, 10.1, 19.2, Z);
        MainDevice.Day d = MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, w);
        check("#505 late night: a watch night ending after 18:00 is not the day's (the watch's rule), no pair", BothDevices.watchNight(d) == null);
        // with a short sleep in the early morning the watch's night of the day is that one: it does not pair with the ring's
        MainDevice.Watch early = nightWatch(DAY, 3, 4, Z);
        w.sleep.addAll(early.sleep);
        MainDevice.Day e = MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, w);
        WatchDays.Night wn = BothDevices.watchNight(e);
        check("#505 late night: the early sleep is the watch's night of the day, and does not pair", wn != null && wn.start == (long) at(DAY, 3, Z)
                && BothDevices.sleep(at(DAY, 10, Z), at(DAY, 19, Z), 500, null, wn) == null);
    }

    // ---------------------------------------------------------------- step totals

    static void stepPairs() {
        double f = from(DAY, Z), t = to(DAY, Z);
        MainDevice.Watch full = WatchTest.srcWatch(DAY, 99, 99);
        double watchSum = 0;
        for (Records.Steps s : full.steps) watchSum += s.steps;
        MainDevice.Day both = MainDevice.of(MainDevice.RING, DAY, f, t, Z, WatchTest.srcRing(DAY, 99, 99, 8410), full);
        BothDevices.Pair p = BothDevices.steps(both, f, Double.NaN, Locale.US);
        eq("#505 steps: the line, in the app's %,d", p == null ? null : p.line, "Ring 8,410, watch " + String.format(Locale.US, "%,d", Math.round(watchSum)));
        check("#505 steps: each device's own total", p != null && p.va == 8410 && p.vb == watchSum);
        check("#505 steps: the big number stays the main device's", both.steps == 8410);
        MainDevice.Day watchMain = MainDevice.of(MainDevice.WATCH, DAY, f, t, Z, WatchTest.srcRing(DAY, 99, 99, 8410), full);
        BothDevices.Pair pw = BothDevices.steps(watchMain, f, Double.NaN, Locale.US);
        check("#505 steps: the same line whichever is the main device, the big number the watch's", pw != null && p != null && pw.line.equals(p.line)
                && watchMain.steps == watchSum);
        // the watch worn 06:00 to 12:00 only
        MainDevice.Watch six = WatchTest.srcWatch(DAY, 0, 6);
        six.steps.clear();
        six.heart.clear();
        MainDevice.Watch src = WatchTest.srcWatch(DAY, 99, 99);
        for (Records.Steps s : src.steps) if (s.start >= at(DAY, 6.5, Z) && s.start < at(DAY, 11.5, Z)) six.steps.add(s);
        MainDevice.Day part = MainDevice.of(MainDevice.RING, DAY, f, t, Z, WatchTest.srcRing(DAY, 99, 99, 8410), six);
        int wq = BothDevices.wornQuarters(BothDevices.source(part, MainDevice.WATCH), 96);
        BothDevices.Pair pp = BothDevices.steps(part, f, Double.NaN, Locale.US);
        check("#505 steps: worn a quarter of the day: the hint", pp != null && wq >= 24 && wq <= 26 && pp.line.endsWith(" (watch worn 6 of 24 hours)"));
        // today at 09:00: the watch worn since 06:00 is more than half the day so far? 3 of 9 hours: no
        BothDevices.Pair soFar = BothDevices.steps(part, f, at(DAY, 9, Z), Locale.US);
        check("#505 steps: today: the hint counts the day so far", soFar != null && soFar.line.endsWith(" (watch worn 3 of 9 hours so far)"));
        BothDevices.Pair noon = BothDevices.steps(part, f, at(DAY, 12, Z), Locale.US);
        check("#505 steps: today at noon, worn half the day so far: no hint", noon != null && !noon.line.contains("worn"));
        check("#505 steps: the minimum is a named hour", BothDevices.MIN_WORN_QUARTERS == 4);
        // worn hours rounded down: 47 quarter hours of 96 is 11 hours 45 minutes, never "12 of 24" (reads like half)
        for (int[] hm : new int[][] {{9, 16}, {9, 50}, {9, 59}}) {
            BothDevices.Pair p916 = BothDevices.steps(part, f, at(DAY, hm[0] + hm[1] / 60.0, Z), Locale.US);
            check("#505 steps: at 09:" + hm[1] + " the day so far is 9 hours, not 10", p916 != null && p916.line.endsWith(" of 9 hours so far)"));
        }
        eq("#505 steps: 47 quarter hours read as 11 of 24", BothDevices.wornHint(MainDevice.RING, 96, MainDevice.WATCH, 47, 96, 24, false), "watch worn 11 of 24 hours");
        eq("#505 steps: 3 quarter hours read as 0", BothDevices.wornHint(MainDevice.RING, 96, MainDevice.WATCH, 3, 96, 24, false), "watch worn 0 of 24 hours");
        eq("#505 steps: 4 quarter hours read as 1", BothDevices.wornHint(MainDevice.RING, 96, MainDevice.WATCH, 4, 96, 24, false), "watch worn 1 of 24 hours");
        eq("#505 steps: so far, rounded down", BothDevices.wornHint(MainDevice.RING, 7, MainDevice.WATCH, 40, 70, 17, true), "ring worn 1 of 17 hours so far");
        eq("#505 steps: half the day or more: no hint", BothDevices.wornHint(MainDevice.RING, 48, MainDevice.WATCH, 48, 96, 24, false), null);
        MainDevice.Source rs = BothDevices.source(both, MainDevice.RING);
        check("#505 steps: worn 3 quarter hours no pair, 4 a pair", edge(rs, 3) == null && edge(rs, 4) != null);
        // no total on one side: no pair
        MainDevice.Ring noSum = WatchTest.srcRing(DAY, 99, 99, Double.NaN);
        check("#505 steps: the ring without a day summary: no pair", BothDevices.steps(MainDevice.of(MainDevice.RING, DAY, f, t, Z, noSum, full), f, Double.NaN, Locale.US) == null);
        check("#505 steps: without a watch: no pair", BothDevices.steps(MainDevice.of(MainDevice.RING, DAY, f, t, Z, WatchTest.srcRing(DAY, 99, 99, 8410), null), f, Double.NaN, Locale.US) == null);
        // both worn less than half: both named
        MainDevice.Day bothShort = MainDevice.of(MainDevice.RING, DAY, f, t, Z, WatchTest.srcRing(DAY, 0, 19, 3000), six);
        BothDevices.Pair bs = BothDevices.steps(bothShort, f, Double.NaN, Locale.US);
        eq("#505 steps: both worn under half the day", bs == null ? null : bs.line.substring(bs.line.indexOf('(')), "(ring worn 5 of 24 hours, watch worn 6 of 24 hours)");
        // a 23 hour day
        LocalDate dst = LocalDate.of(2026, 3, 29);
        MainDevice.Watch dw = WatchTest.srcWatch(dst, 99, 99);
        dw.steps.subList(20, dw.steps.size()).clear();
        dw.heart.clear();
        BothDevices.Pair d23 = BothDevices.steps(MainDevice.of(MainDevice.RING, dst, from(dst, Z), to(dst, Z), Z, WatchTest.srcRing(dst, 99, 99, 3000), dw),
                from(dst, Z), Double.NaN, Locale.US);
        check("#505 steps: a 23 hour day says 23 hours", d23 != null && d23.line.contains(" of 23 hours)"));
        check("#505 steps: the hint share is a named half", BothDevices.WORN_HINT_SHARE == 0.5);
        // the Data check's days: both worn an hour
        check("#505 steps: both worn counts the day", BothDevices.bothWorn(both, MainDevice.RING, MainDevice.WATCH)
                && !BothDevices.bothWorn(MainDevice.of(MainDevice.RING, DAY, f, t, Z, WatchTest.srcRing(DAY, 99, 99, 8410), null), MainDevice.RING, MainDevice.WATCH));
        // the phone against the watch works the same way (any two sources)
        MainDevice.Phone ph = new MainDevice.Phone();
        ph.intervals.add(new double[] {at(DAY, 8, Z), at(DAY, 20, Z), 6000});
        MainDevice.Day three3 = MainDevice.of(MainDevice.RING, DAY, f, t, Z, WatchTest.srcRing(DAY, 99, 99, 8410), full, ph);
        BothDevices.Pair pwp = BothDevices.steps(three3, MainDevice.WATCH, MainDevice.PHONE, f, Double.NaN, Locale.US);
        check("#505 steps: any two devices: watch and phone", pwp != null && pwp.line.startsWith("Watch ") && pwp.line.contains(", phone 6,000")
                && !pwp.line.contains("worn"));
        check("#505 steps: with the phone there, Activity's pair is still ring and watch", BothDevices.steps(three3, f, Double.NaN, Locale.US) != null
                && BothDevices.steps(three3, f, Double.NaN, Locale.US).line.equals(p.line));
    }

    /** The ring's source paired with a watch source of one record whose worn quarter hours are set to exactly {@code quarters}. */
    static BothDevices.Pair edge(MainDevice.Source ring, int quarters) {
        double f = from(DAY, Z), t = to(DAY, Z);
        MainDevice.Watch w = new MainDevice.Watch();
        w.steps.add(new Records.Steps((long) at(DAY, 12, Z), 600, 500, 400, 20));
        MainDevice.Source ws = MainDevice.watch(w, f, t);
        Arrays.fill(ws.worn, false);
        for (int k = 0; k < quarters; k++) ws.worn[40 + k] = true;
        MainDevice.Day d = new MainDevice.Day();
        d.sources = Arrays.asList(ring, ws);
        return BothDevices.steps(d, f, Double.NaN, Locale.US);
    }

    // ---------------------------------------------------------------- left out times (#254)

    static void leftOut() {
        double f = from(DAY, Z), t = to(DAY, Z);
        // someone else wore the ring 00:00 to 23:15: the analysis dropped its readings, so the ring has three quarter hours
        MainDevice.Ring r = WatchTest.srcRing(DAY, 0, 23.25, 600);
        MainDevice.Day d = MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, WatchTest.srcWatch(DAY, 99, 99));
        check("#505 left out: the ring's left out time is not worn", BothDevices.wornQuarters(BothDevices.source(d, MainDevice.RING), 96) == 3);
        check("#505 left out: so no steps pair", BothDevices.steps(d, f, Double.NaN, Locale.US) == null);
        // a heart rate touched in the left out time: the ring gives no value there, the watch does
        TS ring = new TS(), watch = new TS();
        for (double x = f; x < t; x += 900) ring.add(x, 60);
        for (double x = f; x < t; x += 1800) watch.add(x + 100, 70);
        LeftOut left = LeftOut.of(Collections.singletonList(new double[] {at(DAY, 13, Z), at(DAY, 17, Z)}));
        double[] in = BothDevices.at(ring, left, watch, null, at(DAY, 15, Z), BothDevices.REACH_S);
        check("#505 left out: touched inside: no ring value, the watch's", Double.isNaN(in[0]) && in[1] == 70);
        check("#505 left out: touched just inside, with a ring point outside within reach: still no ring value",
                Double.isNaN(BothDevices.at(ring, at(DAY, 13, Z) + 600, BothDevices.REACH_S, left)));
        double[] edgeOut = BothDevices.at(ring, left, watch, null, at(DAY, 17, Z), BothDevices.REACH_S);
        check("#505 left out: at its stop the ring counts again", edgeOut[0] == 60 && edgeOut[1] == 70);
        // just before the start: the ring's point inside the left out time is not used, the one before it is
        double justBefore = BothDevices.at(ring, at(DAY, 13, Z) - 1, BothDevices.REACH_S, left);
        check("#505 left out: a point inside it is never the nearest", justBefore == 60);
        TS onlyInside = new TS();
        onlyInside.add(at(DAY, 14, Z), 55);
        check("#505 left out: a series with points only inside gives nothing near it", Double.isNaN(BothDevices.at(onlyInside, at(DAY, 12.9, Z), BothDevices.REACH_S, left)));
    }

    // ---------------------------------------------------------------- the value of a series at a time

    static void valueAt() {
        TS s = new TS();
        s.add(1000, 60);
        s.add(2800, 64);
        s.add(1900, Double.NaN);
        s.add(4600, 70);
        check("#505 at: the nearest point", BothDevices.at(s, 1100, 1800, null) == 60 && BothDevices.at(s, 2700, 1800, null) == 64);
        check("#505 at: a tie takes the earlier point", BothDevices.at(s, 1900, 1800, null) == 60 && BothDevices.at(s, 3700, 1800, null) == 64);
        check("#505 at: an unknown value is never the answer", Double.isNaN(BothDevices.at(s, 1900, 100, null)) && BothDevices.at(s, 1900, 1800, null) == 60);
        check("#505 at: beyond the reach none", Double.isNaN(BothDevices.at(s, 8000, 1800, null)) && BothDevices.at(s, 6400, 1800, null) == 70
                && Double.isNaN(BothDevices.at(s, 6401, 1800, null)));
        check("#505 at: no series, no time, no value", Double.isNaN(BothDevices.at(null, 1000, 1800, null)) && Double.isNaN(BothDevices.at(s, Double.NaN, 1800, null))
                && Double.isNaN(BothDevices.at(new TS(), 1000, 1800, null)));
        TS b = new TS();
        b.add(3000, 80);
        double[] two = BothDevices.at(s, null, b, null, 2900, 1800);
        check("#505 at: two series at one time, each its own", two[0] == 64 && two[1] == 80);
        check("#505 at: the reach is the watch's 30 minutes", BothDevices.REACH_S == MainDevice.WATCH_REACH_S);
    }

    // ---------------------------------------------------------------- #370: the Steps tile names where the steps come from

    static void notes370() throws Exception {
        double f = from(DAY, Z), t = to(DAY, Z);
        MainDevice.Ring r = WatchTest.srcRing(DAY, 99, 99, 6543);
        MainDevice.Day ringMain = MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, null);
        MainDevice.Day noRows = MainDevice.of(MainDevice.WATCH, DAY, f, t, Z, r, null);
        check("#370 watch main, no watch rows: the ring's steps", noRows.base == MainDevice.RING && noRows.steps == 6543 && !noRows.watchRows && !noRows.whole);
        eq("#370 watch main, no watch rows: the tile does not say counted by your watch", MainDevice.stepsNote(noRows), MainDevice.stepsNote(ringMain));
        check("#370 watch main, no watch rows: the ring's own line (null)", MainDevice.stepsNote(noRows) == null);
        MainDevice.Phone p = new MainDevice.Phone();
        p.intervals.add(new double[] {at(DAY, 22, Z) + 3600, at(DAY, 23.5, Z), 300});
        MainDevice.Ring off = WatchTest.srcRing(DAY, 22.5, 24, 6543);
        MainDevice.Day withPhone = MainDevice.of(MainDevice.WATCH, DAY, f, t, Z, off, null, p);
        eq("#370 watch main, no watch rows, the phone filled: named as with the ring", MainDevice.stepsNote(withPhone), "Estimated from your movement, some counted by your phone");
        MainDevice.Day rows = MainDevice.of(MainDevice.WATCH, DAY, f, t, Z, r, WatchTest.srcWatch(DAY, 99, 99));
        eq("#370 watch main with its own day: as before", MainDevice.stepsNote(rows), "Counted by your watch");
        MainDevice.Day nothing = MainDevice.of(MainDevice.WATCH, DAY, f, t, Z, new MainDevice.Ring(), null);
        eq("#370 a day without any steps keeps the main device's name, as before", MainDevice.stepsNote(nothing), "Counted by your watch");
        // fingerprint of "watch main, no watch rows": every field and line of the day, the note now the ring's
        String fp = WatchTest.srcSha(WatchTest.srcPrint(noRows));
        String ringFp = WatchTest.srcSha(WatchTest.srcPrint(noRows, MainDevice.stepsNote(ringMain)));
        String oldFp = WatchTest.srcSha(WatchTest.srcPrint(noRows, "Counted by your watch"));
        check("#370 fingerprint: the day with the ring's note, and only the note differs from before", fp.equals(ringFp) && !fp.equals(oldFp));
    }

    // ---------------------------------------------------------------- texts

    static boolean plain(String t) {
        return t != null && !t.contains(" - ") && !t.contains("–") && !t.contains("—") && !t.contains("--");
    }

    static void texts() {
        eq("#505 Data check line", BothDevices.checkLine(5, 4), "Days with ring and watch: 5, nights paired: 4");
        eq("#505 explain text", app.openring.ui.Explain.BOTH_LINE, "Both were worn. The big number follows your main device (Settings, Main device), or the other device for times your main one has no data; "
                + "this line shows what each one measured on its own. They measure at different places, so small differences are normal.");
        check("#505 texts are plain (no dashes)", plain(app.openring.ui.Explain.BOTH_LINE) && plain(BothDevices.checkLine(1, 0))
                && plain("Ring 8,410, watch 9,120 (watch worn 6 of 24 hours)"));
    }

    // ---------------------------------------------------------------- phase 1b: the charts with Main device, Ring, Watch or Both

    static TS ts(double... tv) {
        TS s = new TS();
        for (int i = 0; i + 1 < tv.length; i += 2) s.add(tv[i], tv[i + 1]);
        return s;
    }

    static void lines1b() {
        TS main = ts(1, 60), ring = ts(1, 61), watch = ts(1, 62);
        int[] choices = {ChartDevices.MAIN, ChartDevices.RING, ChartDevices.WATCH, ChartDevices.BOTH};
        BothDevices.Lines m = BothDevices.lines(ChartDevices.MAIN, true, main, ring, watch);
        check("#505 1b lines: Main device draws the main line alone, today's chart", m.a == main && m.b == null && m.deviceA == -1 && !m.both() && m.shown == ChartDevices.MAIN);
        BothDevices.Lines r = BothDevices.lines(ChartDevices.RING, true, main, ring, watch);
        check("#505 1b lines: Ring draws the ring's own line", r.a == ring && r.b == null && r.deviceA == MainDevice.RING && r.shown == ChartDevices.RING);
        BothDevices.Lines w = BothDevices.lines(ChartDevices.WATCH, true, main, ring, watch);
        check("#505 1b lines: Watch draws the watch's own line", w.a == watch && w.b == null && w.deviceA == MainDevice.WATCH);
        BothDevices.Lines b = BothDevices.lines(ChartDevices.BOTH, true, main, ring, watch);
        check("#505 1b lines: Both draws the ring's and the watch's, the ring first", b.both() && b.a == ring && b.b == watch
                && b.deviceA == MainDevice.RING && b.deviceB == MainDevice.WATCH);
        boolean alwaysMain = true;
        for (int c : choices) {
            BothDevices.Lines x = BothDevices.lines(c, false, main, ring, watch);
            alwaysMain &= x.a == main && x.b == null && x.deviceA == -1 && x.shown == ChartDevices.MAIN;
        }
        check("#505 1b lines: without data from both every choice draws Main device (one device sees nothing new)", alwaysMain);
        BothDevices.Lines unknown = BothDevices.lines(9, true, main, ring, watch);
        check("#505 1b lines: an unknown choice is Main device", unknown.a == main && unknown.shown == ChartDevices.MAIN);
        BothDevices.Lines empty = BothDevices.lines(ChartDevices.BOTH, true, null, null, null);
        check("#505 1b lines: a missing line is an empty one, never null", empty.a != null && empty.b != null && empty.a.size() == 0 && empty.b.size() == 0);
    }

    /** The choice never changes a number: on WatchTest's 30 made up days the day and its heart rate numbers are the same for every choice. */
    static void numbersStay1b() throws Exception {
        boolean same = true;
        int days = 0, both = 0;
        for (Object[] c : WatchTest.srcCases()) {
            LocalDate d = (LocalDate) c[1];
            double f = from(d, Z), t = to(d, Z);
            for (int main : new int[] {MainDevice.RING, MainDevice.WATCH}) {
                MainDevice.Day x = MainDevice.of(main, d, f, t, Z, (MainDevice.Ring) c[2], (MainDevice.Watch) c[3]);
                String before = WatchTest.srcPrint(x);
                app.openring.core.analysis.DayHeart h0 = app.openring.core.analysis.DayHeart.of(x.hr, f, t);
                boolean has = BothDevices.bothDayHeart(x);
                if (has) both++;
                for (int choice = 0; choice < ChartDevices.count(); choice++) {
                    BothDevices.Lines l = BothDevices.lines(choice, has, x.hr, BothDevices.dayHeart(x, MainDevice.RING), BothDevices.dayHeart(x, MainDevice.WATCH));
                    // the card's numbers are worked out from the main line, whatever is drawn
                    app.openring.core.analysis.DayHeart h = app.openring.core.analysis.DayHeart.of(x.hr, f, t);
                    same &= l != null && WatchTest.bits(h.low, h0.low) && WatchTest.bits(h.avg, h0.avg) && WatchTest.bits(h.high, h0.high) && h.points == h0.points;
                }
                same &= before.equals(WatchTest.srcPrint(x));
                days++;
            }
        }
        check("#505 1b numbers: every choice leaves every shown field, line and heart rate number of the day the same (" + days + " days)", same && days == 30);
        check("#505 1b numbers: the made up days include days with both heart rates (" + both + ")", both > 0);
    }

    static void dayHeart1b() {
        double f = from(DAY, Z), t = to(DAY, Z);
        MainDevice.Ring r = WatchTest.srcRing(DAY, 99, 99, 7000);
        MainDevice.Watch w = WatchTest.srcWatch(DAY, 99, 99);
        MainDevice.Day d = MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, w);
        check("#505 1b day: the ring's line is its own stored line", BothDevices.dayHeart(d, MainDevice.RING).size() == r.hr.size());
        check("#505 1b day: the watch's line is the quarter hours of its readings", BothDevices.dayHeart(d, MainDevice.WATCH).size() == w.heart.size());
        check("#505 1b day: both have a heart rate, so the chips show", BothDevices.bothDayHeart(d));
        MainDevice.Watch noHeart = WatchTest.srcWatch(DAY, 99, 99);
        noHeart.heart.clear();
        check("#505 1b day: a watch with steps but no heart rate: no chips", !BothDevices.bothDayHeart(MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, noHeart)));
        check("#505 1b day: no watch: no chips", !BothDevices.bothDayHeart(MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, null)));
        MainDevice.Ring noRingHeart = WatchTest.srcRing(DAY, 99, 99, 7000);
        noRingHeart.hr = new TS();
        check("#505 1b day: a ring without a heart rate that day: no chips", !BothDevices.bothDayHeart(MainDevice.of(MainDevice.WATCH, DAY, f, t, Z, noRingHeart, w)));
        check("#505 1b day: no day: empty lines", BothDevices.dayHeart(null, MainDevice.RING).size() == 0 && !BothDevices.bothDayHeart(null));
        // the watch's line on the day is the same with either main device (its own, never filled)
        MainDevice.Day wm = MainDevice.of(MainDevice.WATCH, DAY, f, t, Z, r, w);
        check("#505 1b day: each device's line is the same whichever is the main device",
                WatchTest.srcTs(BothDevices.dayHeart(wm, MainDevice.WATCH)).equals(WatchTest.srcTs(BothDevices.dayHeart(d, MainDevice.WATCH)))
                        && WatchTest.srcTs(BothDevices.dayHeart(wm, MainDevice.RING)).equals(WatchTest.srcTs(BothDevices.dayHeart(d, MainDevice.RING))));
    }

    static void nightHeart1b() {
        double f = from(DAY, Z), t = to(DAY, Z);
        MainDevice.Ring r = nightRing(DAY, -1, 7, Z);
        MainDevice.Watch w = nightWatch(DAY, -0.5, 7.5, Z);
        for (double h = -2; h < 9; h += 0.5) w.heart.add(new Records.Heart((long) at(DAY, h, Z), 50 + (int) (h * 2)));
        MainDevice.Day ringMain = MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, w);
        MainDevice.Day watchMain = MainDevice.of(MainDevice.WATCH, DAY, f, t, Z, r, w);
        check("#505 1b night: ring main: the watch's readings of its own night are kept aside", ringMain.otherNightHeart != null && !ringMain.otherNightHeart.points.isEmpty());
        check("#505 1b night: watch main: none aside (its night is the one shown)", watchMain.otherNightHeart == null && watchMain.watchNightHeart != null);
        check("#505 1b night: the same readings either way", ringMain.otherNightHeart.points.size() == watchMain.watchNightHeart.points.size()
                && ringMain.otherNightHeart.lowest == watchMain.watchNightHeart.lowest);
        boolean inside = true;
        for (long[] p : ringMain.otherNightHeart.points) inside &= p[0] >= ringMain.otherNight.start && p[0] <= ringMain.otherNight.end;
        check("#505 1b night: only readings inside the watch's night", inside);
        check("#505 1b night: no watch, nothing aside", MainDevice.of(MainDevice.RING, DAY, f, t, Z, r, null).otherNightHeart == null);
        double rs = at(DAY, -1, Z), re = at(DAY, 7, Z);
        TS ringHr = ts(rs + 600, 55, rs + 900, 54);
        check("#505 1b night: paired nights with readings show the chips", BothDevices.bothNightHeart(rs, re, ringHr, ringMain.otherNight, ringMain.otherNightHeart));
        check("#505 1b night: a watch night that does not pair: no chips", !BothDevices.bothNightHeart(at(DAY, 10, Z), at(DAY, 14, Z), ringHr, ringMain.otherNight, ringMain.otherNightHeart));
        check("#505 1b night: a watch night without readings: no chips", !BothDevices.bothNightHeart(rs, re, ringHr, ringMain.otherNight, new WatchDays.NightHeart()));
        check("#505 1b night: no watch night: no chips", !BothDevices.bothNightHeart(rs, re, ringHr, null, null));
        // review of #547 (Should fix): both sides must have data, the ring's too
        check("#547 ring night without a heart rate: no chips", !BothDevices.bothNightHeart(rs, re, new TS(), ringMain.otherNight, ringMain.otherNightHeart)
                && !BothDevices.bothNightHeart(rs, re, null, ringMain.otherNight, ringMain.otherNightHeart)
                && !BothDevices.bothNightHeart(rs, re, ts(rs + 600, Double.NaN), ringMain.otherNight, ringMain.otherNightHeart));
        TS read = BothDevices.readings(ringMain.otherNightHeart);
        check("#505 1b night: the readings as a series, bpm at their times", read.size() == ringMain.otherNightHeart.points.size()
                && read.t(0) == ringMain.otherNightHeart.points.get(0)[0] && read.v(0) == ringMain.otherNightHeart.points.get(0)[1]);
        check("#505 1b night: no readings, an empty series", BothDevices.readings(null).size() == 0);
        double[] span = BothDevices.span(rs, re, ringMain.otherNight.start, ringMain.otherNight.end);
        check("#505 1b night: the axis covers both nights, each as measured", span[0] == rs && span[1] == ringMain.otherNight.end && span[1] > re);
        double[] one = BothDevices.span(Double.NaN, Double.NaN, 5, 9);
        check("#505 1b night: an unknown time is left out of the axis", one[0] == 5 && one[1] == 9);
        // the shown night's numbers are the same as before #505 1b: the night shown and the watch night as phase 1a had them
        check("#505 1b night: the shown night is unchanged", ringMain.watchNight == null && watchMain.watchNight.start == ringMain.otherNight.start);
    }

    static void tips1b() {
        int R = MainDevice.RING, W = MainDevice.WATCH;
        eq("#505 1b touch: both", BothDevices.tip("14:05", R, 62, false, W, 65.4, false, " bpm"), "14:05 ring 62, watch 65 bpm");
        eq("#505 1b touch: the watch has no reading near", BothDevices.tip("14:05", R, 62, false, W, Double.NaN, false, " bpm"), "14:05 ring 62 bpm, watch no reading");
        eq("#505 1b touch: the ring has no reading near", BothDevices.tip("14:05", R, Double.NaN, false, W, 65, false, " bpm"), "14:05 ring no reading, watch 65 bpm");
        eq("#505 1b touch: a left out time (#254)", BothDevices.tip("14:05", R, Double.NaN, true, W, 65, false, " bpm"), "14:05 ring left out, watch 65 bpm");
        eq("#505 1b touch: left out and no watch reading", BothDevices.tip("14:05", R, Double.NaN, true, W, Double.NaN, false, " bpm"), "14:05 ring left out, watch no reading");
        eq("#505 1b touch: neither", BothDevices.tip("14:05", R, Double.NaN, false, W, Double.NaN, false, " bpm"), "14:05 no reading from either");
        eq("#505 1b touch: any two devices, the first named first", BothDevices.tip("02:10 (first time)", W, 51, false, R, 49, false, " bpm"), "02:10 (first time) watch 51, ring 49 bpm");
        // the reach: a reading 30 minutes away is read, 30 minutes and a second is not
        TS w = ts(1000 + 1800, 70);
        int at = BothDevices.nearest(w, 1000, BothDevices.REACH_S, null), past = BothDevices.nearest(w, 999, BothDevices.REACH_S, null);
        check("#505 1b touch: a reading 30 minutes away is read, 30 minutes and a second is no reading", at == 0 && past == -1);
        eq("#505 1b touch: so the line says no reading", BothDevices.tip("00:16", R, 60, false, W, past >= 0 ? w.v(past) : Double.NaN, false, " bpm"), "00:16 ring 60 bpm, watch no reading");
        // nearest is what at reads, also with a left out time
        TS s = ts(1000, 60, 2800, 64, 4600, 70);
        LeftOut left = LeftOut.of(Collections.singletonList(new double[] {2500, 3100}));
        boolean same = true;
        for (double x = 0; x < 7000; x += 37) {
            int i = BothDevices.nearest(s, x, 1800, left);
            double v = BothDevices.at(s, x, 1800, left);
            same &= i < 0 ? Double.isNaN(v) : s.v(i) == v;
        }
        check("#505 1b touch: nearest points at the value at reads, at every moment", same);
        check("#505 1b touch: the watch's line bridges at most an hour", BothDevices.WATCH_GAP_S == 3600);
        boolean plainAll = true;
        for (String x : ChartDevices.texts()) plainAll &= plain(x) && x.length() >= 4;
        check("#505 1b texts are plain (no dashes)", plainAll && plain(BothDevices.tip("14:05", R, 62, true, W, 65, false, " bpm")));
        eq("#505 1b chips", ChartDevices.chip(0) + "|" + ChartDevices.chip(1) + "|" + ChartDevices.chip(2) + "|" + ChartDevices.chip(3), "Main device|Ring|Watch|Both");
    }

    /** The independent review of #547: life factor bands of a Both readout, and the cards' numbers read from the main line. */
    static void review547() throws Exception {
        app.openring.core.LifeTimes.Band sauna = app.openring.core.LifeTimes.band(DAY, "sauna", "Sauna", "19:00", 45, Z);
        app.openring.core.LifeTimes.Band coffee = app.openring.core.LifeTimes.band(DAY, "coffee", "Coffee", "19:30", null, Z);
        List<app.openring.core.LifeTimes.Band> life = Arrays.asList(sauna, coffee);
        double in = at(DAY, 19.25, Z), before = at(DAY, 18.75, Z), after = at(DAY, 19.9, Z);
        eq("#547 bands: both values inside the sauna name it", BothDevices.bandsOf(life, 60, in, at(DAY, 19.5, Z)).size(), 1);
        check("#547 bands: one value 15 minutes before it, the other inside: not named (only each value's own time counts)",
                BothDevices.bandsOf(life, 60, before, in).isEmpty());
        check("#547 bands: a value after it and none from the other device: not named", BothDevices.bandsOf(life, 60, after, Double.NaN).isEmpty());
        check("#547 bands: one value inside, the other device without a value: named", BothDevices.bandsOf(life, 60, Double.NaN, in).contains(sauna));
        check("#547 bands: no value read, nothing named", BothDevices.bandsOf(life, 60, Double.NaN, Double.NaN).isEmpty() && BothDevices.bandsOf(null, 60, in).isEmpty());
        List<app.openring.core.LifeTimes.Band> both = BothDevices.bandsOf(life, 60, at(DAY, 19.5, Z), at(DAY, 19.5, Z) + 30);
        check("#547 bands: a time without a length is named only near both values", both.contains(coffee) && both.contains(sauna)
                && !BothDevices.bandsOf(life, 60, at(DAY, 19.5, Z), at(DAY, 19.5, Z) + 600).contains(coffee));
        // the cards' numbers come from the main line, never from the lines a choice draws (pinned in the source)
        String body = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ui/BodyPage.java")), "UTF-8");
        String sleep = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ui/SleepPage.java")), "UTF-8");
        String charts = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ui/Charts.java")), "UTF-8");
        check("#547 Body: Lowest, Average, Highest and the life factors' values read the main line", body.contains("DayHeart.of(line, ds, de)")
                && body.contains("LifeCard.during(c, d, line, dayLife, dh.avg)") && body.contains("new Charts.LineChart(c, fline, fds, fde, Ui.HEART)"));
        check("#547 Sleep: the line under the chart reads the ring night's own lowest", sleep.contains("\"Lowest \" + Ui.fmt(Json.d(n, \"lowest_hr\"), 0)")
                && sleep.contains("if (l.deviceA == app.openring.core.MainDevice.RING) ch.markMin();"));
        check("#547 the Both readout names bands by each value's own time, not the touched moment", charts.contains("lifeOfBoth(ia >= 0 ? series.t(ia) : Double.NaN, ib >= 0 ? second.t(ib) : Double.NaN, left, w)")
                && !charts.contains("unit) + lifeAtT(t, left, w)"));
    }

    // ---------------------------------------------------------------- phase 1b2: the night's stages with Main device, Ring, Watch or Both

    static final int R = MainDevice.RING, W = MainDevice.WATCH;

    /** A ring night of 5 minute steps from {@code startH} for {@code stages.length} steps. */
    static app.openring.core.BothStages.Row ringRow(double startH, int... stages) {
        double s = at(DAY, startH, Z);
        return new app.openring.core.BothStages.Row(R, stages, s, s + stages.length * 300, false);
    }

    /** A watch night from its sleep records, as the app finds it ({@code WatchDays.nightFor}); {@code lightRem} for a Steel HR. */
    static app.openring.core.BothStages.Row watchRow(WatchDays.Night n, boolean lightRem) {
        return new app.openring.core.BothStages.Row(W, n.stages, n.start, n.end, lightRem);
    }

    static WatchDays.Night watchNight(Records.Sleep... pieces) {
        return WatchDays.nightFor(Arrays.asList(pieces), DAY, zones(Z));
    }

    static Records.Sleep piece(double fromH, double toH, int stage) {
        long a = (long) at(DAY, fromH, Z), b = (long) at(DAY, toH, Z);
        return new Records.Sleep(a, (int) (b - a), stage);
    }

    /** A Steel HR night 23:30 to 06:30: awake, light, deep, light, awake (no REM record). */
    static WatchDays.Night steel() {
        return watchNight(piece(-0.5, -0.25, Records.AWAKE), piece(-0.25, 1.5, Records.LIGHT), piece(1.5, 3, Records.DEEP), piece(3, 6.25, Records.LIGHT),
                piece(6.25, 6.5, Records.AWAKE));
    }

    static int[] fill(int n, int stage) {
        int[] a = new int[n];
        Arrays.fill(a, stage);
        return a;
    }

    /** When the chips show on the night chart: both have measured stages and the nights pair. */
    static void stagesBoth1b2() {
        app.openring.core.BothStages.Row ring = ringRow(-1, fill(96, 2)), watch = watchRow(steel(), true);
        check("#505 1b2 chips: both measured, paired nights: chips", app.openring.core.BothStages.both(ring, watch));
        check("#505 1b2 chips: a ring night of only no data: no chips", !app.openring.core.BothStages.both(ringRow(-1, fill(96, 0)), watch));
        check("#505 1b2 chips: a watch night of only no record: no chips", !app.openring.core.BothStages.both(ring,
                new app.openring.core.BothStages.Row(W, new int[420], watch.start, watch.end, true)));
        check("#505 1b2 chips: a ring night without stages: no chips", !app.openring.core.BothStages.both(ringRow(-1), watch)
                && !app.openring.core.BothStages.both(new app.openring.core.BothStages.Row(R, null, ring.start, ring.end, false), watch));
        check("#505 1b2 chips: nights that do not pair: no chips", !app.openring.core.BothStages.both(ringRow(10, fill(96, 2)), watch));
        check("#505 1b2 chips: no ring night or no watch night: no chips", !app.openring.core.BothStages.both(null, watch) && !app.openring.core.BothStages.both(ring, null));
        // the same rule as the heart rate's pairing: half the shorter night, at the edge
        app.openring.core.BothStages.Row w8 = new app.openring.core.BothStages.Row(W, fill(480, 2), at(DAY, -1, Z), at(DAY, 7, Z), false);
        check("#505 1b2 chips: an overlap of exactly half the shorter night pairs, a second less does not",
                app.openring.core.BothStages.both(new app.openring.core.BothStages.Row(R, fill(96, 2), at(DAY, 3, Z), at(DAY, 11, Z), false), w8)
                        && !app.openring.core.BothStages.both(new app.openring.core.BothStages.Row(R, fill(96, 2), at(DAY, 3, Z) + 1, at(DAY, 11, Z) + 1, false), w8));
        // through the day: the ring's night shown, the watch's aside; and with the watch's shown
        double f = from(DAY, Z), t = to(DAY, Z);
        MainDevice.Watch w = new MainDevice.Watch();
        w.sleep.addAll(Arrays.asList(piece(-0.5, 3, Records.LIGHT), piece(3, 6.5, Records.DEEP)));
        MainDevice.Day ringMain = MainDevice.of(MainDevice.RING, DAY, f, t, Z, nightRing(DAY, -1, 7, Z), w);
        MainDevice.Day watchMain = MainDevice.of(MainDevice.WATCH, DAY, f, t, Z, nightRing(DAY, -1, 7, Z), w);
        WatchDays.Night aside = ringMain.otherNight, shown = watchMain.watchNight;
        check("#505 1b2 chips: the watch's night is the same aside and shown", aside != null && shown != null && aside.start == shown.start
                && Arrays.equals(aside.stages, shown.stages));
        check("#505 1b2 chips: with it and the ring's night the chips show either way", app.openring.core.BothStages.both(ringRow(-1, fill(96, 1)), watchRow(aside, true))
                && app.openring.core.BothStages.both(ringRow(-1, fill(96, 1)), watchRow(shown, true)));
    }

    /** What each choice draws, on the ring's page and on the watch's page. */
    static void plan1b2() {
        app.openring.core.BothStages.Row ring = ringRow(-1, fill(96, 2)), watch = watchRow(steel(), true);
        for (boolean wp : new boolean[] {false, true}) {
            String page = wp ? "watch's page" : "ring's page";
            app.openring.core.BothStages.Plan m = app.openring.core.BothStages.plan(ChartDevices.MAIN, true, wp, ring, watch);
            check("#505 1b2 plan (" + page + "): Main device is the shown night alone, on its own axis", m.shown == ChartDevices.MAIN && m.top == (wp ? watch : ring)
                    && m.bottom == null && m.from == m.top.start && m.to == m.top.end);
            app.openring.core.BothStages.Plan r = app.openring.core.BothStages.plan(ChartDevices.RING, true, wp, ring, watch);
            check("#505 1b2 plan (" + page + "): Ring is the ring's own night alone", r.top == ring && !r.both() && r.from == ring.start && r.to == ring.end);
            app.openring.core.BothStages.Plan w = app.openring.core.BothStages.plan(ChartDevices.WATCH, true, wp, ring, watch);
            check("#505 1b2 plan (" + page + "): Watch is the watch's own night alone", w.top == watch && !w.both() && w.from == watch.start && w.to == watch.end);
            app.openring.core.BothStages.Plan b = app.openring.core.BothStages.plan(ChartDevices.BOTH, true, wp, ring, watch);
            check("#505 1b2 plan (" + page + "): Both is the ring above the watch, on an axis over both nights", b.both() && b.top == ring && b.bottom == watch
                    && b.from == Math.min(ring.start, watch.start) && b.to == Math.max(ring.end, watch.end));
            check("#505 1b2 plan (" + page + "): the rows are the nights as stored (the same arrays, nothing copied or changed)",
                    b.top.stages == ring.stages && b.bottom.stages == watch.stages);
            boolean main = true;
            for (int c = 0; c < ChartDevices.count(); c++) {
                app.openring.core.BothStages.Plan x = app.openring.core.BothStages.plan(c, false, wp, ring, watch);
                main &= x.shown == ChartDevices.MAIN && x.top == (wp ? watch : ring) && x.bottom == null;
            }
            check("#505 1b2 plan (" + page + "): without both every choice is Main device (one device sees nothing new)", main);
            if (wp) {
                check("#505 1b2 plan: the watch's page keeps its heart rate band, with each drawn device's",
                        Arrays.equals(m.hearts, new int[] {W}) && Arrays.equals(r.hearts, new int[] {R}) && Arrays.equals(w.hearts, new int[] {W})
                                && Arrays.equals(b.hearts, new int[] {R, W}));
            } else {
                check("#505 1b2 plan: the ring's page has no band (its heart rate has its own card)", m.hearts.length == 0 && r.hearts.length == 0
                        && w.hearts.length == 0 && b.hearts.length == 0);
            }
        }
        app.openring.core.BothStages.Plan none = app.openring.core.BothStages.plan(ChartDevices.BOTH, false, false, null, watch);
        check("#505 1b2 plan: no night of the shown device: nothing to draw, no axis (the page draws today's chart)", none.top == null && !none.both()
                && Double.isNaN(none.from) && Double.isNaN(none.to));
        check("#505 1b2 plan: an unknown choice is Main device", app.openring.core.BothStages.plan(7, true, false, ring, watch).shown == ChartDevices.MAIN);
        // a watch night in another hour than the ring's: the axis covers both, each as measured
        app.openring.core.BothStages.Row late = new app.openring.core.BothStages.Row(W, fill(480, 2), ring.start + 3600, ring.end + 3600, false);
        app.openring.core.BothStages.Plan b = app.openring.core.BothStages.plan(ChartDevices.BOTH, true, false, ring, late);
        check("#505 1b2 plan: a later watch night widens the axis, nothing cut or moved", b.from == ring.start && b.to == late.end && late.start == ring.start + 3600);
        eq("#505 1b2 key: the chart's key is the key of its caption", app.openring.core.Layout.key("Sleep depth through the night"), "sleep depth through the night");
        check("#505 1b2 key: and a real key", app.openring.core.Layout.valid("sleep depth through the night"));
        eq("#505 1b2 the line under the chips for Both on two rows", ChartDevices.note(ChartDevices.BOTH, true),
                "Ring above, watch below, touch reads both. The numbers on this card stay your main device's.");
        check("#505 1b2 the other lines are 1b1's", ChartDevices.note(ChartDevices.RING, true).equals(ChartDevices.note(ChartDevices.RING))
                && ChartDevices.note(ChartDevices.MAIN, true).equals(ChartDevices.note(ChartDevices.MAIN))
                && ChartDevices.note(ChartDevices.BOTH, false).equals(ChartDevices.note(ChartDevices.BOTH)));
    }

    /** The stage of a night at a time: its edges, outside it, unknown times. */
    static void rowAt1b2() {
        app.openring.core.BothStages.Row r = ringRow(0, 1, 2, 3, 4);
        double s = r.start;
        check("#505 1b2 at: each step its stage", r.at(s) == 1 && r.at(s + 299) == 1 && r.at(s + 300) == 2 && r.at(s + 600) == 3 && r.at(s + 1199) == 4);
        check("#505 1b2 at: before the start and from the end on: outside (-1)", r.at(s - 1) == -1 && r.at(r.end) == -1 && r.at(r.end + 60) == -1);
        check("#505 1b2 at: no time, no stages, no length: outside", r.at(Double.NaN) == -1 && ringRow(0).at(s) == -1
                && new app.openring.core.BothStages.Row(R, new int[] {2}, s, s, false).at(s) == -1);
        WatchDays.Night n = steel();
        app.openring.core.BothStages.Row w = watchRow(n, true);
        check("#505 1b2 at: the watch's minutes as stored", w.at(at(DAY, -0.4, Z)) == 4 && w.at(at(DAY, 1, Z)) == 2 && w.at(at(DAY, 2, Z)) == 1 && w.at(at(DAY, 6.4, Z)) == 4);
    }

    /** The readout of Both, word for word. */
    static void tips1b2() {
        WatchDays.Night n = steel();
        app.openring.core.BothStages.Row steelRow = watchRow(n, true), remRow = watchRow(n, false);
        // the ring from 23:00 in 5 minute steps: deep 01:00 to 01:25 (steps 24 to 28), REM 03:20 to 04:05, awake at 06:55, no data at 23:50
        int[] st = fill(96, 2);
        for (int k = 24; k < 29; k++) st[k] = 1;
        for (int k = 52; k < 61; k++) st[k] = 3;
        st[95] = 4;
        st[10] = 0;
        app.openring.core.BothStages.Row ring = ringRow(-1, st);
        eq("#505 1b2 touch: both", app.openring.core.BothStages.tip(Z, ring, null, remRow, at(DAY, 1 + 10 / 60.0, Z)), "01:10 ring deep, watch light");
        eq("#505 1b2 touch: a Steel HR says light and REM", app.openring.core.BothStages.tip(Z, ring, null, steelRow, at(DAY, 3 + 40 / 60.0, Z)),
                "03:40 ring REM, watch light and REM");
        eq("#505 1b2 touch: deep on a Steel HR is deep", app.openring.core.BothStages.tip(Z, ring, null, steelRow, at(DAY, 2, Z)), "02:00 ring light, watch deep");
        eq("#505 1b2 touch: a watch that tells REM says REM", app.openring.core.BothStages.tip(Z, ring, null,
                new app.openring.core.BothStages.Row(W, fill(600, 3), at(DAY, -1, Z), at(DAY, 9, Z), false), at(DAY, 3 + 40 / 60.0, Z)), "03:40 ring REM, watch REM");
        eq("#505 1b2 touch: after the watch's night", app.openring.core.BothStages.tip(Z, ring, null, steelRow, at(DAY, 6 + 55 / 60.0, Z)),
                "06:55 ring awake, watch outside its night");
        eq("#505 1b2 touch: before the watch's night", app.openring.core.BothStages.tip(Z, ring, null, steelRow, at(DAY, -50 / 60.0, Z)),
                "23:10 ring light, watch outside its night");
        eq("#505 1b2 touch: no data inside the ring's night", app.openring.core.BothStages.tip(Z, ring, null, steelRow, at(DAY, -10 / 60.0, Z)),
                "23:50 ring no data, watch light and REM");
        WatchDays.Night gap = watchNight(piece(-0.5, 1, Records.LIGHT), piece(2, 6, Records.DEEP));
        eq("#505 1b2 touch: a minute without a record inside the watch's night", app.openring.core.BothStages.tip(Z, ring, null, watchRow(gap, true),
                at(DAY, 1.5, Z)), "01:30 ring light, watch no data");
        LeftOut left = LeftOut.of(Collections.singletonList(new double[] {at(DAY, 1, Z), at(DAY, 2, Z)}));
        eq("#505 1b2 touch: a time left out (#254)", app.openring.core.BothStages.tip(Z, ring, left, steelRow, at(DAY, 1 + 10 / 60.0, Z)),
                "01:10 ring left out, watch light and REM");
        eq("#505 1b2 touch: at its stop the ring counts again", app.openring.core.BothStages.tip(Z, ring, left, steelRow, at(DAY, 2, Z)), "02:00 ring light, watch deep");
        eq("#505 1b2 touch: outside both nights", app.openring.core.BothStages.tip(Z, ring, null, steelRow, at(DAY, 12, Z)), "12:00 outside both nights");
        eq("#505 1b2 touch: left out and outside the watch's night", app.openring.core.BothStages.tip(Z, ring, LeftOut.of(Collections.singletonList(new double[] {at(DAY, 11, Z), at(DAY, 13, Z)})),
                steelRow, at(DAY, 12, Z)), "12:00 ring left out, watch outside its night");
java.time.ZonedDateTime first = java.time.ZonedDateTime.of(2026, 10, 25, 2, 10, 0, 0, Z).withEarlierOffsetAtOverlap();
        double back = first.toEpochSecond();
        app.openring.core.BothStages.Row nightBack = new app.openring.core.BothStages.Row(R, fill(120, 2), back - 4 * 3600, back + 6 * 3600, false);
        app.openring.core.BothStages.Row watchBack = new app.openring.core.BothStages.Row(W, fill(600, 1), back - 4 * 3600, back + 6 * 3600, true);
        eq("#505 1b2 touch: in the hour that happens twice the clock says which pass", app.openring.core.BothStages.tip(Z, nightBack, null, watchBack, back + 20),
                "02:10 (first time) ring light, watch deep");
        eq("#505 1b2 touch: the second pass", app.openring.core.BothStages.tip(Z, nightBack, null, watchBack, back + 3600), "02:10 (second time) ring light, watch deep");
        // review of #568: the time is rounded once and the stages read that same minute; the ring is deep until 01:25 (step 29 is light)
        eq("#568 touch: 01:24:40 reads the minute 01:25, light there", app.openring.core.BothStages.tip(Z, ring, null, steelRow, at(DAY, 1 + 24 / 60.0 + 40 / 3600.0, Z)),
                "01:25 ring light, watch light and REM");
        eq("#568 touch: 01:24:20 reads the minute 01:24, deep there", app.openring.core.BothStages.tip(Z, ring, null, steelRow, at(DAY, 1 + 24 / 60.0 + 20 / 3600.0, Z)),
                "01:24 ring deep, watch light and REM");
        // the stage names
        String names = "";
        for (int sNo = 0; sNo <= 4; sNo++) names += app.openring.core.BothStages.name(sNo, false) + "|";
        eq("#505 1b2 touch: the stage names", names, "no data|deep|light|REM|awake|");
        check("#505 1b2 touch: light and REM only on a watch that does not tell them apart", app.openring.core.BothStages.name(2, true).equals("light and REM")
                && app.openring.core.BothStages.name(3, true).equals("light and REM") && app.openring.core.BothStages.name(1, true).equals("deep")
                && app.openring.core.BothStages.name(4, true).equals("awake"));
        // the heart rate line on the watch's page, 1b1's rule: nearest within 30 minutes, the ring's left out time
        double t = at(DAY, 1, Z);
        TS rh = ts(t - 120, 54.4, t + 3000, 60), wh = ts(t + 200, 58);
        eq("#505 1b2 heart: both", app.openring.core.BothStages.heartTip(rh, null, wh, t), "Heart rate: ring 54, watch 58 bpm");
        eq("#505 1b2 heart: the watch's reading 30 minutes and a second away is no reading", app.openring.core.BothStages.heartTip(rh, null, ts(t + 1801, 58), t),
                "Heart rate: ring 54 bpm, watch no reading");
        eq("#505 1b2 heart: at 30 minutes it is read", app.openring.core.BothStages.heartTip(rh, null, ts(t + 1800, 58), t), "Heart rate: ring 54, watch 58 bpm");
        eq("#505 1b2 heart: the ring left out", app.openring.core.BothStages.heartTip(rh, LeftOut.of(Collections.singletonList(new double[] {t - 600, t + 600})), wh, t),
                "Heart rate: ring left out, watch 58 bpm");
        eq("#505 1b2 heart: neither", app.openring.core.BothStages.heartTip(new TS(), null, null, t), "Heart rate: no reading from either");
        // the band's points: rounded, oldest first, unknown values left out, the series itself untouched
        TS unsorted = ts(300, 61.6, 100, 60, 200, Double.NaN);
        List<long[]> pts = app.openring.core.BothStages.points(unsorted);
        check("#505 1b2 heart: the band's points, oldest first, rounded, no unknown", pts.size() == 2 && pts.get(0)[0] == 100 && pts.get(0)[1] == 60
                && pts.get(1)[0] == 300 && pts.get(1)[1] == 62 && unsorted.t(0) == 300 && app.openring.core.BothStages.points(null).isEmpty());
        boolean plainAll = true;
        for (String x : app.openring.core.BothStages.texts()) plainAll &= plain(x);
        for (String x : ChartDevices.texts()) plainAll &= plain(x);
        check("#505 1b2 texts are plain (no dashes)", plainAll && plain(app.openring.core.BothStages.tip(Z, ring, left, steelRow, at(DAY, 1.7, Z))));
    }

    /** The main tester wakes often: many short ring wakes the watch missed stay in the ring's row, each read as awake. */
    static void wakes1b2() {
        // a ring night of 30 second steps 23:00 to 07:00, a wake of one or two steps every 10 minutes
        int n = 960;
        int[] st = fill(n, 2);
        int wakes = 0;
        for (int k = 15; k < n; k += 20) {
            st[k] = 4;
            if (k % 40 == 15) st[k + 1] = 4;
            wakes++;
        }
        int[] copy = st.clone();
        double s = at(DAY, -1, Z);
        app.openring.core.BothStages.Row ring = new app.openring.core.BothStages.Row(R, st, s, s + n * 30, false);
        WatchDays.Night wn = watchNight(piece(-1, 7, Records.LIGHT));
        app.openring.core.BothStages.Row watch = watchRow(wn, true);
        app.openring.core.BothStages.Plan both = app.openring.core.BothStages.plan(ChartDevices.BOTH, app.openring.core.BothStages.both(ring, watch), false, ring, watch);
        // the runs of the stored wakes, each {first step, last step}
        List<int[]> wakeRuns = new ArrayList<int[]>();
        for (int k = 0; k < n; k++) {
            if (st[k] != 4) continue;
            int j = k;
            while (j + 1 < n && st[j + 1] == 4) j++;
            wakeRuns.add(new int[] {k, j});
            k = j;
        }
        // touch every minute, a little off the minute as a finger is: the readout rounds to the minute, and every wake (30 or
        // 60 seconds, many starting at a half minute) is read as awake in a minute it overlaps; light minutes read light
        Set<Integer> readMinutes = new HashSet<Integer>();
        boolean lightRight = true;
        for (int m = 0; m < n / 2; m++) {
            double t = s + m * 60 + 17;
            String tip = app.openring.core.BothStages.tip(Z, both.top, null, both.bottom, t);
            boolean awakeRead = tip.endsWith(" ring awake, watch light and REM");
            if (awakeRead) readMinutes.add(m);
            double a = s + m * 60 - 30, b = s + m * 60 + 30;
            boolean overlaps = false;
            for (int[] r : wakeRuns) overlaps |= s + r[0] * 30 < b && s + (r[1] + 1) * 30 > a;
            lightRight &= awakeRead == overlaps;
        }
        int found = 0;
        for (int[] r : wakeRuns) {
            boolean seen = false;
            for (int m : readMinutes) seen |= s + r[0] * 30 < s + m * 60 + 30 && s + (r[1] + 1) * 30 > s + m * 60 - 30;
            if (seen) found++;
        }
        check("#505 1b2 wakes: every short ring wake is drawn and read as awake in a minute it overlaps, none hidden by rounding (" + wakes + " wakes)",
                both.both() && wakeRuns.size() == wakes && found == wakes);
        check("#505 1b2 wakes: a minute reads awake exactly when a wake overlaps it", lightRight);
        check("#505 1b2 wakes: the ring's stages are the same after reading every step", Arrays.equals(st, copy));
        check("#505 1b2 wakes: the watch row is not changed by the ring's wakes", watch.stages == wn.stages && watch.at(s + 15 * 30 + 15) == 2);
    }

    /** A fingerprint of everything the night card shows from a night: time asleep, the stage rows and shares, the wake ups. */
    static String card(int[] st, double start, double end, double asleepMin) {
        int[] min = new int[5];
        for (int v : st) min[Math.max(0, Math.min(4, v))]++;
        double ep = (end - start) / Math.max(1, st.length);
        int[] share = app.openring.core.analysis.StageShare.sleepShares(min[1] * ep / 60, min[2] * ep / 60, min[3] * ep / 60);
        return app.openring.core.SleepHero.asleep(asleepMin, st) + "|" + Arrays.toString(min) + "|" + Arrays.toString(share) + "|"
                + Arrays.toString(app.openring.core.analysis.StageShare.noData(st, (end - start) / 60)) + "|" + app.openring.core.analysis.WakeUps.count(st, ep)
                + "|" + app.openring.core.analysis.WakeUps.shortOnes(st, ep) + "|" + Arrays.hashCode(st) + "|" + start + "|" + end;
    }

    static String card(WatchDays.Night n) {
        return card(n.stages, n.start, n.end, n.asleepMin()) + "|" + n.deepMin + "," + n.lightMin + "," + n.remMin + "," + n.awakeMin + "," + n.otherMin;
    }

    /**
     * The choice never changes a number (review of #547: a test that can fail). On seeded made up nights, for every choice on both
     * pages, it builds what the chart draws and reads every step of the readout, then works the card's numbers out again from the
     * same nights: time asleep, the stage rows and shares, No data, the wake ups, the watch's minutes. Any drawing code that
     * changes a night (for example merging light and REM in place for a Steel HR) makes it fail.
     */
    static void numbersStay1b2() throws Exception {
        Random rnd = new Random(505);
        boolean same = true;
        int nights = 0, withChips = 0;
        for (int i = 0; i < 60; i++) {
            int n = 60 + rnd.nextInt(80);
            int[] st = new int[n];
            for (int k = 0; k < n; k++) st[k] = rnd.nextInt(10) == 0 ? 4 : rnd.nextInt(5) == 0 ? 0 : 1 + rnd.nextInt(3);
            double rs = at(DAY, -2 + rnd.nextDouble() * 2, Z);
            app.openring.core.BothStages.Row ring = new app.openring.core.BothStages.Row(R, st, rs, rs + n * 300, false);
            List<Records.Sleep> pieces = new ArrayList<Records.Sleep>();
            long ws = (long) (rs + (rnd.nextDouble() - 0.5) * 7200);
            int[] codes = {Records.AWAKE, Records.LIGHT, Records.DEEP, Records.REM};
            boolean steelHr = rnd.nextBoolean();
            for (long x = ws; x < ws + 7 * 3600; x += 1200) pieces.add(new Records.Sleep(x, 1200, codes[rnd.nextInt(steelHr ? 3 : 4)]));
            WatchDays.Night wn = WatchDays.nightFor(pieces, DAY, zones(Z));
            if (wn == null) continue;
            app.openring.core.BothStages.Row watch = watchRow(wn, steelHr);
            double asleep = 0;
            for (int v : st) if (v >= 1 && v <= 3) asleep += 5;
            String ringBefore = card(st, rs, rs + n * 300, asleep), watchBefore = card(wn);
            boolean has = app.openring.core.BothStages.both(ring, watch);
            if (has) withChips++;
            for (boolean wp : new boolean[] {false, true}) {
                for (int c = 0; c < ChartDevices.count(); c++) {
                    app.openring.core.BothStages.Plan p = app.openring.core.BothStages.plan(c, has, wp, ring, watch);
                    if (p.top == null) continue;
                    for (double t = p.from - 600; t <= p.to + 600; t += 60) {
                        if (p.both()) app.openring.core.BothStages.tip(Z, p.top, null, p.bottom, t);
                        p.top.at(t);
                    }
                    same &= ringBefore.equals(card(st, rs, rs + n * 300, asleep)) && watchBefore.equals(card(wn));
                }
            }
            nights++;
        }
        check("#505 1b2 numbers: every choice on both pages leaves the card's numbers of both nights the same (" + nights + " nights)", same && nights >= 50);
        check("#505 1b2 numbers: the made up nights include nights with the chips (" + withChips + ")", withChips > 10);
    }

    /**
     * #660 (review of #568): the watch steps every minute, so a one minute wake reads as awake at exactly one rounded minute,
     * light at the minutes before and after, as drawn. The ring's 30 s steps keep the rule that a wake shorter than a minute is
     * never hidden by rounding.
     */
    static void watchMinute660() {
        double s = 1_767_000_000; // a whole minute
        int[] st = fill(30, 2);
        st[10] = 4;
        app.openring.core.BothStages.Row w = new app.openring.core.BothStages.Row(W, st, s, s + 30 * 60, false);
        check("#660 watch: the awake minute reads awake", w.minute(s + 10 * 60) == 4);
        check("#660 watch: the minute before reads light", w.minute(s + 9 * 60) == 2);
        check("#660 watch: the minute after reads light (was awake)", w.minute(s + 11 * 60) == 2);
        int awake = 0;
        for (int m = 0; m < 30; m++) if (w.minute(s + m * 60) == 4) awake++;
        eq("#660 watch: one awake minute in the readout for one awake step", awake, 1);
        // a watch night is rarely a whole number of minutes: its steps are then a little under 60 s (review of #663)
        for (double len : new double[] {30 * 60 - 30, 30 * 60 - 1, 30 * 60 + 20}) {
            app.openring.core.BothStages.Row u = new app.openring.core.BothStages.Row(W, st, s, s + len, false);
            int aw = 0;
            for (int m = 0; m < 30; m++) if (u.minute(s + m * 60) == 4) aw++;
            check("#660 watch: a night of " + len + " s reads one awake minute", aw == 1);
            if (len < 30 * 60) check("#660 watch: a night of " + len + " s reads the minute after the wake light", u.minute(s + 11 * 60) == 2);
        }
        // a watch night starts at the second of its first sleep record (core/withings/Records), so rarely on a whole minute:
        // then one step of a little under 60 s can hold no whole minute and reads at the minute its middle rounds to (review of a718e06)
        for (double off : new double[] {0, 1, 30, 59}) {
            for (double len : new double[] {3541, 3599, 3600}) {
                double s0 = s + off;
                int bad = 0, held = 0;
                for (int p = 0; p < 60; p++) {
                    int[] one = fill(60, 2);
                    one[p] = 4;
                    app.openring.core.BothStages.Row u = new app.openring.core.BothStages.Row(W, one, s0, s0 + len, false);
                    int aw = 0;
                    for (double m = s - 120; m <= s0 + len + 120; m += 60) if (u.minute(m) == 4) aw++;
                    if (aw != 1) bad++;
                    // a wake on a step that holds a whole minute of its own reads at that minute
                    double a = s0 + p * len / 60, b = s0 + (p + 1) * len / 60, m0 = Math.ceil(a / 60) * 60;
                    if (m0 < b && u.minute(m0) == 4) held++;
                    else if (m0 < b) bad++;
                }
                check("#660 watch: a night of " + len + " s starting " + off + " s past the minute reads each of the 60 wake positions at exactly one minute", bad == 0 && held > 0);
            }
        }
        check("#660 watch: a two minute step is read as drawn too",
                new app.openring.core.BothStages.Row(W, new int[] {2, 4, 2}, s, s + 360, false).minute(s + 240) == 2);
        // the ring: 30 s steps, a 30 s wake in the second half of a minute still reads awake at the minute it rounds to
        int[] rs = fill(60, 2);
        rs[21] = 4; // s + 630 to s + 660
        app.openring.core.BothStages.Row r = new app.openring.core.BothStages.Row(R, rs, s, s + 60 * 30, false);
        check("#660 ring: a 30 s wake is never hidden by the minute it rounds to", r.minute(s + 11 * 60) == 4);
        check("#660 ring: the minutes around it stay light", r.minute(s + 10 * 60) == 2 && r.minute(s + 12 * 60) == 2);
        // word for word: the readout at the minute after the watch's wake
        int[] ringSt = fill(60, 2);
        app.openring.core.BothStages.Row ring = new app.openring.core.BothStages.Row(R, ringSt, s, s + 60 * 30, false);
        String tip = app.openring.core.BothStages.tip(Z, ring, null, w, s + 11 * 60);
        check("#660 touch: the minute after the wake says watch light: " + tip, tip.endsWith("ring light, watch light"));
        tip = app.openring.core.BothStages.tip(Z, ring, null, w, s + 10 * 60 + 20);
        check("#660 touch: at the wake it says watch awake: " + tip, tip.endsWith("ring light, watch awake"));
    }

    /** #661: the chips' box takes the legend's visibility from {@code ChartDevices.legend}, with the chart's {@code rows}. */
    static void legendPin661() throws Exception {
        String v = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ui/BothViews.java")), "UTF-8");
        check("#661 the legend follows the core rule with rows", v.contains("int lg = ChartDevices.legend(l.shown, rows);")
                && v.contains("lg == ChartDevices.LEGEND_SHOWN ? View.VISIBLE : lg == ChartDevices.LEGEND_ROOM ? View.INVISIBLE : View.GONE")
                && !v.contains("legend.setVisibility(l.both() ? View.VISIBLE : View.INVISIBLE)"));
    }

    /** The pages' numbers read the shown night, never the rows a choice draws; the chips use the core rule. Pinned in the source. */
    static void sourcePins1b2() throws Exception {
        String sleep = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ui/SleepPage.java")), "UTF-8");
        check("#505 1b2 Sleep: the chips use the core rule and the chart's key", sleep.contains("app.openring.core.BothStages.both(ring, watch)")
                && sleep.contains("static final String STAGES_KEY = \"sleep depth through the night\"") && sleep.contains("hyp.addView(Ui.caption(c, \"Sleep depth through the night\"));"));
        check("#505 1b2 Sleep: the stage rows under the chart read the shown night (the ring's JSON, the watch's night)",
                sleep.contains("double deepMin = Json.d(n, \"deep_min\"), lightMin = Json.d(n, \"light_min\"), remMin = Json.d(n, \"rem_min\")")
                        && sleep.contains("int[] share = StageShare.sleepShares(wn.deepMin, wn.lightMin, wn.remMin);"));
        check("#505 1b2 Sleep: Main device draws today's chart on both pages", sleep.contains("if (l.shown == app.openring.core.ChartDevices.MAIN) return main.chart(l);")
                && sleep.contains("new Charts.Hypnogram(c, Json.stages(fn), Json.d(fn, \"start\"), Json.d(fn, \"end\")).clockChange(fClockAt).zone(fnz).life(fLife)")
                && sleep.contains("new Charts.Hypnogram(c, fwn.stages, fwn.start, fwn.end), app.openring.core.Tour.CHART).zone(fnz).heart(withHr ? hr.points : null).lightRem(lightRem)"));
        check("#547 Sleep's heart rate chips need the ring's heart rate too", sleep.contains("bothNightHeart(s, e, ring, wn, wh)"));
        String charts = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/ui/Charts.java")), "UTF-8");
        String both = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("app/src/main/java/app/openring/core/BothStages.java")), "UTF-8");
        String draw = charts.substring(charts.indexOf("private static int lvOf("), charts.indexOf("@Override", charts.indexOf("private void drawHearts(")));
        java.util.regex.Pattern write = java.util.regex.Pattern.compile("stages\\s*\\[[^\\]]*\\]\\s*(=[^=]|\\+\\+|--|[-+*/]=)");
        check("#568 the Both drawing (lvOf, drawRows, drawBoth, drawHearts) and core/BothStages never write into a night's stages",
                draw.contains("private void drawRows(") && draw.contains("private void drawBoth(") && !write.matcher(draw).find() && !write.matcher(both).find()
                        && write.matcher("x.stages[k] = 2").find());
        check("#568 Ring on the watch's page draws the ring's dense line without a dot on every point", sleep.contains("if (isRing) h.heartLine(")
                && charts.contains("if (!heartDense || !joinPrev && !joinNext) cv.drawCircle(x, y, rad, hrDot);"));
    }
}
