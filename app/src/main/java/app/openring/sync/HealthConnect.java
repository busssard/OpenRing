package app.openring.sync;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.health.connect.HealthConnectException;
import android.health.connect.HealthConnectManager;
import android.health.connect.HealthPermissions;
import android.health.connect.InsertRecordsResponse;
import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.ActiveCaloriesBurnedRecord;
import android.health.connect.datatypes.Device;
import android.health.connect.datatypes.HeartRateRecord;
import android.health.connect.datatypes.HeartRateVariabilityRmssdRecord;
import android.health.connect.datatypes.Metadata;
import android.health.connect.datatypes.OxygenSaturationRecord;
import android.health.connect.datatypes.Record;
import android.health.connect.datatypes.RespiratoryRateRecord;
import android.health.connect.datatypes.RestingHeartRateRecord;
import android.health.connect.datatypes.SleepSessionRecord;
import android.health.connect.datatypes.StepsRecord;
import android.health.connect.datatypes.units.Energy;
import android.health.connect.datatypes.units.Percentage;
import android.os.Build;
import android.os.OutcomeReceiver;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import app.openring.ble.RingManager;
import app.openring.core.HealthExport;
import app.openring.core.SettingsBlocks;
import app.openring.data.HealthPlan;
import app.openring.data.Prefs;

/**
 * Writes the ring's nights and days to Health Connect ({@link HealthExport} says what, {@link HealthPlan} reads it). Uses
 * Android's own classes, there since Android 14, so no library is needed; ask {@link #supported} before anything else here.
 * Open Ring only ever writes and removes its own records: it asks for no permission to read, and Android removes only the
 * records an app wrote itself.
 */
public final class HealthConnect {
    private HealthConnect() {}

    /** Records handed over at once. */
    private static final int CHUNK = 500;
    /** Longest wait for one answer of Health Connect. */
    private static final long WAIT_S = 60;

    public static boolean supported(Context c) {
        return Build.VERSION.SDK_INT >= 34 && c.getSystemService(HealthConnectManager.class) != null;
    }

    /** The permission of each type, by the order of {@link HealthExport}'s constants. */
    public static String[] permissions() {
        return new String[] {HealthPermissions.WRITE_SLEEP, HealthPermissions.WRITE_HEART_RATE, HealthPermissions.WRITE_HEART_RATE_VARIABILITY,
            HealthPermissions.WRITE_RESTING_HEART_RATE, HealthPermissions.WRITE_OXYGEN_SATURATION, HealthPermissions.WRITE_RESPIRATORY_RATE,
            HealthPermissions.WRITE_STEPS, HealthPermissions.WRITE_ACTIVE_CALORIES_BURNED};
    }

    private static Class<? extends Record> kind(int type) {
        switch (type) {
            case HealthExport.SLEEP: return SleepSessionRecord.class;
            case HealthExport.HEART: return HeartRateRecord.class;
            case HealthExport.HRV: return HeartRateVariabilityRmssdRecord.class;
            case HealthExport.RESTING: return RestingHeartRateRecord.class;
            case HealthExport.OXYGEN: return OxygenSaturationRecord.class;
            case HealthExport.BREATH: return RespiratoryRateRecord.class;
            case HealthExport.STEPS: return StepsRecord.class;
            default: return ActiveCaloriesBurnedRecord.class;
        }
    }

    private static boolean[] allowed(Context c) {
        String[] p = permissions();
        boolean[] out = new boolean[p.length];
        for (int i = 0; i < p.length; i++) out[i] = c.checkSelfPermission(p[i]) == PackageManager.PERMISSION_GRANTED;
        return out;
    }

    /** Android allows writing at least one of the kinds. */
    public static boolean anyAllowed(Context c) {
        for (boolean b : allowed(c)) if (b) return true;
        return false;
    }

    /** Android's page where the person chooses what Open Ring may write. */
    public static Intent choose(Context c) {
        return new Intent(HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS).putExtra(Intent.EXTRA_PACKAGE_NAME, c.getPackageName());
    }

    /** After a sync: writes the newest days when the person switched it on. Never throws; a failure is noted for Settings. */
    static void afterSync(Context c) {
        if (Prefs.of(c).healthOn() && supported(c)) write(c, false);
    }

    /**
     * Writes the newest days ({@code full}: the last 30) and waits for the answer; the sentence for the screen. One run at a
     * time. The written day moves on only when everything worked, so a run that failed is repeated by the next one.
     */
    public static synchronized String write(Context c, boolean full) {
        Prefs p = Prefs.of(c);
        if (p.demo() || !p.healthOn() || !anyAllowed(c)) return HealthExport.result(true, 0, null);
        long now = System.currentTimeMillis() / 1000;
        try {
            String was = p.healthDay();
            HealthPlan plan = HealthPlan.of(c, was == null ? null : LocalDate.parse(was), full, now);
            if (plan == null) return HealthExport.result(true, 0, null);
            boolean[] allowed = allowed(c);
            Metadata.Builder meta = new Metadata.Builder().setClientRecordVersion(now).setRecordingMethod(Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED)
                    .setDevice(new Device.Builder().setManufacturer("Oura").setModel(SettingsBlocks.shortModel(p.hardware())).setType(Device.DEVICE_TYPE_RING).build());
            List<Record> records = new ArrayList<Record>();
            // built before anything is removed, so a value Health Connect refuses leaves the old records alone
            for (HealthExport.Rec r : plan.records) if (allowed[r.type]) records.add(record(r, meta.setClientRecordId(r.id).build()));
            // a full run cut off after the removal: the next one is a full run again, or weeks would stay empty
            if (full) p.forgetHealthDay();
            remove(c, allowed, Instant.ofEpochSecond((long) plan.from));
            for (int i = 0; i < records.size(); i += CHUNK) {
                Answer<InsertRecordsResponse> a = new Answer<InsertRecordsResponse>();
                manager(c).insertRecords(records.subList(i, Math.min(records.size(), i + CHUNK)), DIRECT, a);
                a.await();
            }
            p.setHealthResult(now, plan.latest.toString(), null);
            RingManager.get(c).log("Health Connect: " + records.size() + " records written");
            return HealthExport.result(true, records.size(), null);
        } catch (Exception e) {
            // the kind only: a message could hold a value
            String problem = problem(e);
            p.setHealthResult(now, null, problem);
            RingManager.get(c).log("Health Connect: not written, " + problem);
            return HealthExport.result(false, 0, problem);
        }
    }

    /** Removes everything Open Ring wrote (of the kinds still allowed); the sentence for the screen. */
    public static synchronized String removeAll(Context c) {
        try {
            remove(c, allowed(c), Instant.EPOCH);
            return "Removed from Health Connect";
        } catch (Exception e) {
            RingManager.get(c).log("Health Connect: not removed, " + problem(e));
            return "Could not remove it: " + problem(e) + ". You can delete it in Health Connect itself.";
        }
    }

    private static void remove(Context c, boolean[] allowed, Instant from) throws Exception {
        TimeInstantRangeFilter span = new TimeInstantRangeFilter.Builder().setStartTime(from).setEndTime(Instant.now().plusSeconds(86400)).build();
        for (int t = 0; t < allowed.length; t++) {
            if (!allowed[t]) continue;
            Answer<Void> a = new Answer<Void>();
            manager(c).deleteRecords(kind(t), span, DIRECT, a);
            a.await();
        }
    }

    private static HealthConnectManager manager(Context c) {
        return c.getSystemService(HealthConnectManager.class);
    }

    private static Instant at(double unix) {
        return Instant.ofEpochMilli(Math.round(unix * 1000));
    }

    private static Record record(HealthExport.Rec r, Metadata m) {
        Instant a = at(r.from), b = at(r.to);
        // the clock where the person was then, not where the phone is now
        ZoneOffset za = ZoneOffset.ofTotalSeconds(r.fromOffset), zb = ZoneOffset.ofTotalSeconds(r.toOffset);
        switch (r.type) {
            case HealthExport.SLEEP: {
                List<SleepSessionRecord.Stage> stages = new ArrayList<SleepSessionRecord.Stage>();
                for (double[] s : r.parts) stages.add(new SleepSessionRecord.Stage(at(s[0]), at(s[1]), (int) s[2]));
                return new SleepSessionRecord.Builder(m, a, b).setStartZoneOffset(za).setEndZoneOffset(zb).setStages(stages).build();
            }
            case HealthExport.HEART: {
                List<HeartRateRecord.HeartRateSample> beats = new ArrayList<HeartRateRecord.HeartRateSample>();
                for (double[] s : r.parts) beats.add(new HeartRateRecord.HeartRateSample(Math.round(s[1]), at(s[0])));
                return new HeartRateRecord.Builder(m, a, b, beats).setStartZoneOffset(za).setEndZoneOffset(zb).build();
            }
            case HealthExport.HRV: return new HeartRateVariabilityRmssdRecord.Builder(m, a, r.value).setZoneOffset(za).build();
            case HealthExport.RESTING: return new RestingHeartRateRecord.Builder(m, a, Math.round(r.value)).setZoneOffset(za).build();
            case HealthExport.OXYGEN: return new OxygenSaturationRecord.Builder(m, a, Percentage.fromValue(r.value)).setZoneOffset(za).build();
            case HealthExport.BREATH: return new RespiratoryRateRecord.Builder(m, a, r.value).setZoneOffset(za).build();
            case HealthExport.STEPS: return new StepsRecord.Builder(m, a, b, Math.round(r.value)).setStartZoneOffset(za).setEndZoneOffset(zb).build();
            // Energy counts in calories, the app in kilocalories
            default: return new ActiveCaloriesBurnedRecord.Builder(m, a, b, Energy.fromCalories(r.value * 1000)).setStartZoneOffset(za).setEndZoneOffset(zb).build();
        }
    }

    private static String problem(Exception e) {
        if (e instanceof HealthConnectException) return "Health Connect error " + ((HealthConnectException) e).getErrorCode();
        return e instanceof java.util.concurrent.TimeoutException ? "Health Connect did not answer" : e.getClass().getSimpleName();
    }

    private static final Executor DIRECT = new Executor() {
        @Override
        public void execute(Runnable r) {
            r.run();
        }
    };

    /** One answer of Health Connect, waited for on the calling background thread. */
    private static final class Answer<T> implements OutcomeReceiver<T, HealthConnectException> {
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile HealthConnectException error;

        @Override
        public void onResult(T result) {
            done.countDown();
        }

        @Override
        public void onError(HealthConnectException e) {
            error = e;
            done.countDown();
        }

        void await() throws Exception {
            if (!done.await(WAIT_S, TimeUnit.SECONDS)) throw new java.util.concurrent.TimeoutException();
            if (error != null) throw error;
        }
    }
}
