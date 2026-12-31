package app.openring.data;

import android.content.Context;

import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import app.openring.core.HealthExport;
import app.openring.core.HealthExport.Rec;
import app.openring.core.analysis.TS;

/**
 * The records one run writes to Health Connect, read from the ring's stored nights and days ({@link HealthExport} says which
 * and why). Only reads. Left out times (issue #254) never reach it: the analysis drops them before a night or a day is stored.
 */
public final class HealthPlan {
    /** Everything Open Ring wrote from this moment on is replaced by {@link #records} (unix seconds, a noon). */
    public final double from;
    /** The newest day with data: where the next run goes on. */
    public final LocalDate latest;
    public final List<Rec> records = new ArrayList<Rec>();

    private HealthPlan(double from, LocalDate latest) {
        this.from = from;
        this.latest = latest;
    }

    /** The plan for the history in use, or null in demo mode (made up data never leaves the app) and without any day. */
    public static HealthPlan of(Context c, LocalDate written, boolean full, double now) {
        Db db = Db.get(c);
        // the file itself is asked, not the setting: demo mode may start or end meanwhile
        return Db.DEMO.equals(db.fileName) ? null : read(db, written, full, now, ZoneId.systemDefault());
    }

    static HealthPlan read(Db db, LocalDate written, boolean full, double now, ZoneId phone) {
        String newest = db.latestDay();
        if (newest == null) return null;
        LocalDate latest = LocalDate.parse(newest), first = HealthExport.firstDay(latest, written, full);
        // the nights of a day more on both sides: one can start before the first noon or be the next day's
        List<JSONObject> nights = new ArrayList<JSONObject>();
        for (String s : db.nightsJson(first.minusDays(1).toString(), latest.plusDays(1).toString(), false)) {
            JSONObject o = Json.parse(s);
            if (o != null && Json.d(o, "end") > Json.d(o, "start")) nights.add(o);
        }
        List<Double> noons = new ArrayList<Double>();
        List<ZoneId> zones = new ArrayList<ZoneId>();
        for (LocalDate d = first.minusDays(1); !d.isAfter(latest.plusDays(1)); d = d.plusDays(1)) {
            zones.add(zone(db, nights, d, phone));
            noons.add((double) d.atTime(12, 0).atZone(zones.get(zones.size() - 1)).toEpochSecond());
        }
        HealthPlan p = new HealthPlan(noons.get(0), latest);
        List<double[]> heart = new ArrayList<double[]>();
        for (JSONObject n : nights) p.night(n, heart, now);
        for (String[] r : db.daysJson(first.minusDays(1).toString(), latest.toString())) {
            JSONObject day = Json.parse(r[1]);
            if (day != null) p.day(day, LocalDate.parse(r[0]), zone(db, nights, LocalDate.parse(r[0]), phone), nights, heart, now);
        }
        p.records.addAll(HealthExport.heart(heart, noons, p.from, now));
        for (Rec r : p.records) {
            r.fromOffset = offset(r.from, first.minusDays(1), zones);
            r.toOffset = offset(r.to, first.minusDays(1), zones);
        }
        return p;
    }

    /** Seconds from UTC at {@code t}: by the zone of the last day that had begun ({@code zones} from {@code first} on). */
    private static int offset(double t, LocalDate first, List<ZoneId> zones) {
        int i = zones.size() - 1;
        while (i > 0 && first.plusDays(i).atStartOfDay(zones.get(i)).toEpochSecond() > t) i--;
        return zones.get(i).getRules().getOffset(Instant.ofEpochSecond((long) t)).getTotalSeconds();
    }

    /** The day's zone by the one rule of the screens and the export ({@link Json#dayZone}). */
    private static ZoneId zone(Db db, List<JSONObject> nights, LocalDate d, ZoneId phone) {
        JSONObject main = null;
        for (JSONObject n : nights) if (n.optBoolean("main") && d.toString().equals(n.optString("day"))) main = n;
        return Json.dayZone(main, db.zoneAt(Json.noon(d, phone)), phone);
    }

    private void night(JSONObject n, List<double[]> heart, double now) {
        double start = Json.d(n, "start"), end = Math.min(Json.d(n, "end"), now);
        TS hr = Json.series(n.optJSONArray("hr_series")), hrv = Json.series(n.optJSONArray("hrv_series"));
        for (int i = 0; i < hr.size(); i++) heart.add(new double[] {hr.t(i), hr.v(i)});
        for (int i = 0; i < hrv.size(); i++) reading(HealthExport.HRV, "hrv-" + (long) hrv.t(i), hrv.t(i), hrv.v(i), now);
        String day = n.optString("day");
        boolean main = n.optBoolean("main");
        if (start >= from && end > start) {
            // the stages before the detail setting, which only changes how the chart looks
            records.add(new Rec(HealthExport.SLEEP, main ? "sleep-" + day : "nap-" + (long) start, start, end, Double.NaN,
                    HealthExport.stages(Json.stagesRaw(n), start, end)));
        }
        if (!main) return;
        double low = Json.d(n, "lowest_hr_time");
        reading(HealthExport.RESTING, "resting-" + day, Double.isNaN(low) ? end : low, Json.d(n, "lowest_hr"), now);
        reading(HealthExport.OXYGEN, "oxygen-" + day, end, Json.d(n, "spo2"), now);
        reading(HealthExport.BREATH, "breath-" + day, end, Json.d(n, "breath"), now);
    }

    private void day(JSONObject o, LocalDate d, ZoneId z, List<JSONObject> nights, List<double[]> heart, double now) {
        // the day's own heart rate line where no night has its closer one
        TS hr = Json.series(o.optJSONArray("hr_day"));
        for (int i = 0; i < hr.size(); i++) {
            boolean asleep = false;
            for (JSONObject n : nights) if (hr.t(i) >= Json.d(n, "start") && hr.t(i) <= Json.d(n, "end")) asleep = true;
            if (!asleep) heart.add(new double[] {hr.t(i), hr.v(i)});
        }
        double a = d.atStartOfDay(z).toEpochSecond(), b = Math.min(d.plusDays(1).atStartOfDay(z).toEpochSecond(), now);
        if (a < from || b <= a) return;
        double steps = Json.d(o, "steps"), kcal = Json.d(o, "active_kcal");
        if (HealthExport.fits(HealthExport.STEPS, steps)) records.add(new Rec(HealthExport.STEPS, "steps-" + d, a, b, steps, null));
        if (HealthExport.fits(HealthExport.CALORIES, kcal)) records.add(new Rec(HealthExport.CALORIES, "calories-" + d, a, b, kcal, null));
    }

    private void reading(int type, String id, double t, double v, double now) {
        if (t >= from && t <= now && HealthExport.fits(type, v)) records.add(new Rec(type, id, t, t, v, null));
    }
}
