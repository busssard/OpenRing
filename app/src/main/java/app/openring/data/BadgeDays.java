package app.openring.data;

import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.openring.core.analysis.Badges;
import app.openring.core.analysis.LeftOut;
import app.openring.core.analysis.ScreenScore;
import app.openring.core.analysis.ScreenTime;

/**
 * Reads what the badges need for a range of dates (issue #265, phase 1b) with one query per table: one {@link Db#daysJson},
 * one {@link Db#nightsJson} of main nights, one read of the screen sessions and one of the apps in front, the read times of
 * the usage log, the time zones and the left out times. Never {@code ScreenDays.info} or a day load per date. Blocks; call
 * it from a background thread. Nothing is stored.
 *
 * <p>Screen minutes and the evening before a night are counted with the Screen tab's own code
 * ({@code ScreenDays.counted}, {@code span}, {@code nightRead}, {@code bedMin}), each day in the zone the Screen tab
 * shows it in (its main night's, else the zone noted then, else the phone's), so a badge says what the Screen tab says
 * (pipeline test, every demo day). To stay linear over years of sessions, each day only takes the sessions and the
 * left out app times that reach its window; the minutes are the same, since a cut outside the window only splits a
 * session outside it.
 */
public final class BadgeDays {
    private BadgeDays() {}

    /**
     * The badges of the dates from {@code from} to {@code to}, exactly the ones the whole history gives those dates (the
     * Badges page): it reads {@link Badges#REACH} days before {@code from}, and further back as long as
     * {@link Badges#exactFrom} says an "at most once in 7 days" chain or the 28 worn days of "Above your usual" reach
     * further ({@link Badges#recent}). {@code ownTarget}: the profile's activity target (0 without), {@code excluded}:
     * the apps not counted in screen time.
     */
    public static List<Badges.Badge> badges(final Db db, LocalDate from, final LocalDate to, final int ownTarget, final Set<String> excluded,
            final LocalDate today, final double now) {
        return badges(db, from, to, ownTarget, excluded, today, now, ShownNights.Devices.RING);
    }

    /**
     * As above with the nights of {@code dev}'s main device, filled by the other, and without a ring the watch's or the phone's
     * days for the scores and steps ({@link #read}, owner's report of 14 November).
     */
    public static List<Badges.Badge> badges(final Db db, LocalDate from, final LocalDate to, final int ownTarget, final Set<String> excluded,
            final LocalDate today, final double now, final ShownNights.Devices dev) {
        final ZoneId phone = ZoneId.systemDefault();
        return Badges.recent(new Badges.Reader() {
            @Override
            public List<Badges.Day> from(LocalDate start) {
                return read(db, start, to, ownTarget, excluded, today, now, phone, dev);
            }
        }, from, to, first(db, today, dev), today);
    }

    /**
     * The year without a period (issue #252) from the period log of {@code db} ({@link Badges#yearWithoutPeriod}), added beside
     * the day badges with {@link Badges#with}: it comes from the log, so the days the other badges read stay as they are (#536).
     * {@code periodStopped}: the day the person said "My periods have stopped", null when not or while the period tracker is
     * hidden; then nothing is read and the answer is null. Reads only.
     */
    public static Badges.Badge yearWithoutPeriod(Db db, LocalDate periodStopped, LocalDate today) {
        if (periodStopped == null) return null;
        return Badges.yearWithoutPeriod(Periods.cycles(db, today, periodStopped));
    }

    /** The Badges page's history: every badge, and how many nights with a sleep score there are. */
    public static final class History {
        public final List<Badges.Badge> badges;
        public final int nights;
        /** Days that count for the step badges ({@link Badges#stepDays}): what the page waits for with only the phone (issue #329). */
        public final int stepDays;

        History(List<Badges.Badge> badges, int nights, int stepDays) {
            this.badges = badges;
            this.nights = nights;
            this.stepDays = stepDays;
        }

        /** The same history with {@code extra} among its badges ({@link Badges#with}), for the year without a period (issue #252). */
        public History with(Badges.Badge extra) {
            return new History(Badges.with(badges, extra), nights, stepDays);
        }
    }

    /** Every badge of the whole history (the Badges page), from the first stored day or the first read of the usage log. */
    public static History all(Db db, int ownTarget, Set<String> excluded, LocalDate today, double now) {
        return all(db, ownTarget, excluded, today, now, ShownNights.Devices.RING);
    }

    /** As above with the devices of {@link #badges(Db, LocalDate, LocalDate, int, Set, LocalDate, double, ShownNights.Devices)}. */
    public static History all(Db db, int ownTarget, Set<String> excluded, LocalDate today, double now, ShownNights.Devices dev) {
        List<Badges.Day> days = read(db, first(db, today, dev), today, ownTarget, excluded, today, now, ZoneId.systemDefault(), dev);
        return new History(Badges.of(days, today), nights(days), Badges.stepDays(days));
    }

    /**
     * The first date with a day summary or a read of the usage log (in the phone's zone), and without a ring the day of the
     * device's first record (the watch's, or the phone's first interval); {@code today} without any.
     */
    public static LocalDate first(Db db, LocalDate today, ShownNights.Devices dev) {
        LocalDate f = today;
        String d = db.firstDay();
        if (d != null) f = min(f, parse(d));
        LocalDate dd = ShownNights.firstDay(db, dev.history, ZoneId.systemDefault());
        if (dd != null) f = min(f, dd);
        List<double[]> reads = ScreenDays.reads(db);
        if (!reads.isEmpty() && reads.get(0)[0] > 0) {
            LocalDate r = java.time.Instant.ofEpochSecond((long) Math.floor(reads.get(0)[0])).atZone(ZoneId.systemDefault()).toLocalDate();
            f = min(f, r);
        }
        // never more than the badges can use (Badges.MAX_SPAN), however old a stray row is
        return f.isBefore(today.minusDays(Badges.MAX_SPAN)) ? today.minusDays(Badges.MAX_SPAN) : f;
    }

    /** Dates with a sleep score: how many nights the comparisons have. */
    public static int nights(List<Badges.Day> days) {
        int n = 0;
        for (Badges.Day d : days) if (!Double.isNaN(d.sleepScore) && !d.leftOut) n++;
        return n;
    }

    /**
     * One {@link Badges.Day} per date from {@code from} to {@code to}, every date (empty ones stay NaN). {@code phone}: the
     * phone's zone, for days without a night or a noted zone.
     */
    public static List<Badges.Day> read(Db db, LocalDate from, LocalDate to, int ownTarget, Set<String> excluded, LocalDate today,
            double now, ZoneId phone) {
        return read(db, from, to, ownTarget, excluded, today, now, phone, ShownNights.Devices.RING);
    }

    /**
     * As above with {@code dev} (owner's report of 14 November): each day's night is the one the Screen tab shows
     * ({@link ShownNights}), so the phone free evening counts the watch's night too. Without a ring ({@code dev.history} not
     * -1) a day without the ring's summary takes the device's day as its dial has it ({@link app.openring.core.DeviceHistory}):
     * readiness, the sleep score of its night, steps and the minutes worn. Burn against the activity target stays the ring's
     * (its movement analysis); without a ring the step goal stands in for it (issue #329, phase 2), as in the activity score.
     */
    public static List<Badges.Day> read(Db db, LocalDate from, LocalDate to, int ownTarget, Set<String> excluded, LocalDate today,
            double now, ZoneId phone, ShownNights.Devices dev) {
        List<Badges.Day> out = new ArrayList<Badges.Day>();
        if (to.isBefore(from)) return out;
        Map<String, JSONObject> days = new HashMap<String, JSONObject>();
        if (dev.ring) {
            for (String[] r : db.daysJson(from.toString(), to.toString())) {
                JSONObject o = Json.parse(r[1]);
                if (o != null) days.put(r[0], o);
            }
        }
        // the main night of each day, the newest one when a day has two, as DayData and the Screen tab take it
        List<Object[]> zones = db.zones();
        app.openring.core.DeviceHistory.DayZones dayZones = dayZones(zones, phone);
        Map<String, JSONObject> nights = new HashMap<String, JSONObject>();
        for (JSONObject o : ShownNights.main(db, from, to, dev, dayZones)) nights.put(o.optString("day"), o);
        app.openring.core.DeviceHistory h = dev.history < 0 ? null : history(db, from, to, dev, dayZones);
        LeftOut left = db.leftOut();
        List<double[]> reads = ScreenDays.reads(db);
        double qFrom = from.minusDays(1).atStartOfDay(phone).toEpochSecond() - 2 * 86400, qTo = to.plusDays(1).atStartOfDay(phone).toEpochSecond() + 2 * 86400;
        boolean screenKnown = !reads.isEmpty();
        Window sessions = null, cuts = null;
        if (screenKnown) {
            sessions = new Window(db.screen(qFrom, qTo));
            if (!excluded.isEmpty()) cuts = new Window(ScreenTime.ranges(db.apps(qFrom, qTo), excluded));
        }
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            String key = d.toString();
            Badges.Day b = new Badges.Day(d);
            JSONObject day = days.get(key), night = nights.get(key);
            ZoneId zone = Json.dayZone(night, Db.zoneIn(zones, Json.noon(d, phone)), phone);
            double[] edges = ScreenDays.hourEdges(d, zone);
            double ds = edges[0], de = edges[edges.length - 1];
            if (day != null) {
                JSONObject rd = day.optJSONObject("readiness");
                if (rd != null && rd.has("value")) b.readiness = rd.optDouble("value");
                if (day.has("sleep_score")) b.sleepScore = day.optDouble("sleep_score");
                b.steps = Json.d(day, "steps");
                b.coveredMin = Json.d(day, "covered_min");
                b.restMin = Json.d(day, "rest_min");
                b.activeKcal = Json.d(day, "active_kcal");
                b.targetKcal = Json.d(day, "target_kcal");
                b.goalLowered = Badges.goalLowered(ownTarget, b.targetKcal, b.readiness);
            } else if (h != null) {
                // without a ring the device's day, as its dials show it (a day the ring has a summary keeps the ring's)
                int i = h.index(d);
                b.readiness = h.readiness[i];
                if (h.night(d) != null) b.sleepScore = h.sleep[i];
                b.steps = h.steps[i];
                b.coveredMin = h.wornMin[i];
                b.restMin = 0;
                b.with = h.device == app.openring.core.MainDevice.WATCH ? "your watch" : "this phone";
                b.stepGoal = h.goal;
            }
            // a day analysed while it ran keeps its numbers "so far" (total_until) until it is analysed again
            b.running = !d.isBefore(today) || day != null && day.has("total_until");
            b.leftOut = !left.isEmpty() && left.seconds(ds, de) > 0;
            if (screenKnown && ScreenTime.coverage(reads, ds, de, now) == ScreenTime.COVERED) {
                double[] span = ScreenDays.span(night);
                double a = span == null ? ds : Math.min(ds, span[0] - ScreenScore.BEDTIME_WINDOW_S);
                List<double[]> raw = sessions.reaching(a, de);
                List<double[]> counted = ScreenDays.counted(raw, cuts == null ? null : cuts.reaching(a, de));
                b.screenMin = ScreenTime.minutes(counted, ds, de);
                if (ScreenDays.nightRead(reads, span, now)) b.eveningMin = ScreenDays.bedMin(counted, span);
            }
            out.add(b);
        }
        return out;
    }

    /** The zone of each day as the day load gives it (its noted zone at noon, else the phone's); a night's own zone wins in {@link #read}. */
    static app.openring.core.DeviceHistory.DayZones dayZones(final List<Object[]> zones, final ZoneId phone) {
        final HashMap<LocalDate, ZoneId> seen = new HashMap<LocalDate, ZoneId>();
        return new app.openring.core.DeviceHistory.DayZones() {
            @Override
            public ZoneId of(LocalDate day) {
                ZoneId z = seen.get(day);
                if (z == null) seen.put(day, z = Json.dayZone(null, Db.zoneIn(zones, Json.noon(day, phone)), phone));
                return z;
            }
        };
    }

    /**
     * The device's days from {@code first} to {@code last} as the day load works them out for its dials and charts (rows from 35
     * days before the first day), read once for the whole range.
     */
    static app.openring.core.DeviceHistory history(Db db, LocalDate first, LocalDate last, ShownNights.Devices dev,
            app.openring.core.DeviceHistory.DayZones zones) {
        double from = app.openring.core.DeviceHistory.rowsFrom(first, last, zones);
        double to = last.plusDays(1).atStartOfDay(zones.of(last)).toEpochSecond();
        app.openring.core.MainDevice.Watch w = null;
        app.openring.core.MainDevice.Phone ph = null;
        app.openring.core.withings.WatchDays.Rem rem = app.openring.core.withings.WatchDays.Rem.ALWAYS;
        if (dev.history == app.openring.core.MainDevice.WATCH && WatchStore.any(db)) {
            w = WatchStore.window(db, from, to);
            rem = WatchStore.rem(db);
        } else if (dev.history == app.openring.core.MainDevice.PHONE && PhoneStore.any(db)) {
            ph = PhoneStore.window(db, from + 86400, to);
        }
        return app.openring.core.DeviceHistory.of(dev.history, first, last, zones, w, ph, dev.goal, dev.age, rem);
    }

    /**
     * Ranges sorted by start, so the ranges reaching a window are found without a full scan: the usual ones (up to 2 days)
     * by a binary search back by the longest of them, the few longer ones (a session or a left out app time running for
     * days) from their own list, so one range of weeks does not make every day scan weeks of ranges.
     */
    static final class Window {
        static final double LONG_S = 2 * 86400;
        final double[][] r;
        final double longest;
        final int[] longOnes;

        Window(List<double[]> ranges) {
            r = ranges.toArray(new double[0][]);
            // stable, so ranges with the same start keep the order the Screen tab sees them in
            Arrays.sort(r, new Comparator<double[]>() {
                @Override
                public int compare(double[] x, double[] y) {
                    return Double.compare(x[0], y[0]);
                }
            });
            double l = 0;
            List<Integer> lo = new ArrayList<Integer>();
            for (int i = 0; i < r.length; i++) {
                double len = r[i][1] - r[i][0];
                if (len > LONG_S) lo.add(i);
                else l = Math.max(l, len);
            }
            longest = l;
            longOnes = new int[lo.size()];
            for (int i = 0; i < longOnes.length; i++) longOnes[i] = lo.get(i);
        }

        /** The ranges that overlap [a, b), in start order. */
        List<double[]> reaching(double a, double b) {
            if (r.length == 0) return Collections.emptyList();
            int lo = 0, hi = r.length;
            double from = a - longest;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (r[mid][0] < from) lo = mid + 1;
                else hi = mid;
            }
            List<double[]> out = new ArrayList<double[]>();
            // long ranges that start before the search point come first: their place in start order is before it
            for (int i : longOnes) if (i < lo && r[i][1] > a) out.add(r[i]);
            for (int i = lo; i < r.length && r[i][0] < b; i++) if (r[i][1] > a) out.add(r[i]);
            return out;
        }
    }

    static LocalDate parse(String s) {
        try {
            return LocalDate.parse(s);
        } catch (RuntimeException e) {
            return LocalDate.MAX;
        }
    }

    static LocalDate min(LocalDate a, LocalDate b) {
        return b.isBefore(a) ? b : a;
    }
}
