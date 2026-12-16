import app.openring.core.BothDevices;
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
}
