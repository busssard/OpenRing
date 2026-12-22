package app.openring.data;

import android.content.Context;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import app.openring.core.EventCodec;
import app.openring.core.analysis.LastWorn;

/**
 * The reads of the screens that must open when the history cannot be read (issue #537): Data check with its Raw events
 * tab, and Find my ring's last worn strip; also Sleep's Further analysis (issue #561) and the list of Apps not to count
 * (issue #555). A damaged file is kept since issue #255, so every read of it fails until a
 * copy replaces it; these return the error instead of throwing it, so the page meant to explain the problem, and the
 * search that needs no history, stay open. They only read: nothing stored changes, and a readable history gives exactly
 * what the plain calls give.
 */
public final class SafeRead {
    private SafeRead() {}

    /** A value, or the error that kept it from being read (then {@code value} is null). */
    public static final class Read<T> {
        public final T value;
        public final RuntimeException error;

        Read(T value, RuntimeException error) {
            this.value = value;
            this.error = error;
        }

        public boolean ok() {
            return error == null;
        }
    }

    /** {@link DataCheck#run(Context, LocalDate)}, or the error it stopped with. */
    public static Read<DataCheck.Report> check(Context c, LocalDate today) {
        try {
            return new Read<DataCheck.Report>(DataCheck.run(c, today), null);
        } catch (RuntimeException e) {
            return new Read<DataCheck.Report>(null, e);
        }
    }

    /** The Raw events tab: the newest {@code limit} events, one line each in {@code zone}, or the error. */
    public static Read<String> rawEvents(Context c, int limit, ZoneId zone) {
        try {
            return new Read<String>(rawText(Db.get(c).recentEvents(limit), zone), null);
        } catch (RuntimeException e) {
            return new Read<String>(null, e);
        }
    }

    /** The Raw events text of {@code rows} (as the tab showed it before issue #537). */
    static String rawText(List<Db.Row> rows, ZoneId zone) {
        DateTimeFormatter f = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(zone);
        StringBuilder sb = new StringBuilder();
        for (Db.Row r : rows) {
            sb.append(Double.isNaN(r.unix) ? "undated       " : f.format(Instant.ofEpochSecond((long) r.unix)))
                    .append("  ").append(EventCodec.name(r.tag)).append("  ").append(EventCodec.describe(r.tag, r.body)).append('\n');
        }
        return sb.length() == 0 ? "No events stored yet." : sb.toString();
    }

    /** {@link RightNow#lastWorn} of the history in use, or the error (Find my ring then searches without it). */
    public static Read<LastWorn.Result> lastWorn(Context c, double nowUnix) {
        try {
            return new Read<LastWorn.Result>(RightNow.lastWorn(Db.get(c), nowUnix), null);
        } catch (RuntimeException e) {
            return new Read<LastWorn.Result>(null, e);
        }
    }

    /** Sleep's Further analysis of the ring's nights from {@code fromDay} to {@code toDay} ({@link SleepHistory#load}), or the error (issue #561). */
    public static Read<SleepHistory> sleepHistory(Context c, String fromDay, String toDay, ZoneId zone) {
        try {
            return new Read<SleepHistory>(SleepHistory.load(Db.get(c), fromDay, toDay, zone), null);
        } catch (RuntimeException e) {
            return new Read<SleepHistory>(null, e);
        }
    }

    /**
     * Further analysis of the watch's nights without a ring ({@link WatchHistory#load}), or the error (issue #561): each night in
     * its day's zone as its dial and the charts (code review of #389), the shown day {@code shown} in the dial's {@code shownZone}.
     */
    public static Read<SleepHistory> watchHistory(Context c, String fromDay, String toDay, final LocalDate shown, final ZoneId shownZone,
            ZoneId phone, double age, app.openring.core.withings.WatchDays.Rem rem) {
        try {
            Db db = Db.get(c);
            final app.openring.core.DeviceHistory.DayZones noted = WatchHistory.dayZones(db, phone);
            app.openring.core.DeviceHistory.DayZones zones = new app.openring.core.DeviceHistory.DayZones() {
                @Override
                public ZoneId of(LocalDate day) {
                    return day.equals(shown) ? shownZone : noted.of(day);
                }
            };
            return new Read<SleepHistory>(WatchHistory.load(db, fromDay, toDay, zones, phone, age, rem), null);
        } catch (RuntimeException e) {
            return new Read<SleepHistory>(null, e);
        }
    }

    /** The apps of the last days for the list of Apps not to count (issue #555). */
    public static final class RecentApps {
        /** The days their times are averaged over: {@code days}, fewer while app times are known for less (right after 1.15). */
        public final double days;
        /** Each app with its seconds in front over those days, as {@link ScreenDays#recentApps}. */
        public final List<Map.Entry<String, Double>> apps;

        RecentApps(double days, List<Map.Entry<String, Double>> apps) {
            this.days = days;
            this.apps = apps;
        }
    }

    /** {@link ScreenDays#recentApps} of the last {@code days} days with the days to average over, or the error (issue #555). */
    public static Read<RecentApps> recentApps(Context c, int days) {
        try {
            Db db = Db.get(c);
            // per day over the days app times are known (fewer than 10 right after installing 1.15)
            double since = db.appsStart();
            double per = since < 0 ? days : Math.max(1, Math.min(days, (System.currentTimeMillis() / 1000.0 - since) / 86400));
            return new Read<RecentApps>(new RecentApps(per, ScreenDays.recentApps(db, days)), null);
        } catch (RuntimeException e) {
            return new Read<RecentApps>(null, e);
        }
    }
}
