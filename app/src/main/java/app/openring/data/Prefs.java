package app.openring.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

import app.openring.core.InputLimit;

/**
 * Settings and the ring auth key. The key is encrypted with an AES key that lives in the Android Keystore. When the
 * Keystore fails (or the encrypted key does not read back the same), the key is kept without encryption in the app's
 * private settings ({@code "plain:" + hex}, also what older versions wrote then), so pairing and a restore never lose it;
 * {@link #sealPlainKey} encrypts it at the next sync once the Keystore works (issue #550).
 */
public final class Prefs {
    private static final String ALIAS = "openring_ring_key";
    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("openring", Context.MODE_PRIVATE);
    }

    /**
     * A random key made once and kept only in this app's settings (issue #604): the app puts it on the intents it makes for
     * its main screen, so other apps, which cannot read it, cannot send the extras that switch on demo mode or recording.
     */
    public String intentKey() {
        String k = sp.getString("intent_key", null);
        if (k != null && k.length() >= 32) return k;
        byte[] b = new byte[16];
        new java.security.SecureRandom().nextBytes(b);
        StringBuilder h = new StringBuilder();
        for (byte x : b) h.append(String.format("%02x", x & 0xff));
        k = h.toString();
        sp.edit().putString("intent_key", k).commit();
        return k;
    }

    public static Prefs of(Context c) {
        return new Prefs(c);
    }

    // ---- profile ----
    public int age() { return sp.getInt("age", InputLimit.AGE.def); }
    public int sex() { return sp.getInt("sex", 2); } // 0 male, 1 female, 2 unspecified
    public int weightKg() { return sp.getInt("weight", InputLimit.WEIGHT_KG.def); }
    /** Whether a weight was ever saved (Setup's About you, Settings, a restored backup); false: {@link #weightKg} is the default. */
    public boolean weightStored() { return sp.contains("weight"); }
    public int heightCm() { return sp.getInt("height", InputLimit.HEIGHT_CM.def); }
    /** Whether a height was ever entered (the finder's step length says so when it uses the default height). */
    public boolean hasHeight() { return sp.contains("height"); }
    /** Active calorie target; 0 means automatic. */
    public int targetKcal() { return sp.getInt("target_kcal", InputLimit.TARGET_KCAL.def); }

    public void setProfile(int age, int sex, int weight, int height, int target) {
        sp.edit().putInt("age", age).putInt("sex", sex).putInt("weight", weight).putInt("height", height).putInt("target_kcal", target).apply();
    }

    /** Sleep stage detail level, see {@code StageFilter} (0 detailed, 1 balanced, 2 calm). */
    public int stageDetail() { return sp.getInt("stage_detail", app.openring.core.analysis.StageFilter.BALANCED); }
    public void setStageDetail(int level) { sp.edit().putInt("stage_detail", level).apply(); }

    /** Daily screen time goal in minutes, 0 for none (issue #13). */
    public int screenGoalMin() { return sp.getInt("screen_goal", InputLimit.SCREEN_GOAL_MIN.def); }
    public void setScreenGoalMin(int m) { sp.edit().putInt("screen_goal", m).apply(); }
    /** Whether time with the phone screen on counts as awake in the sleep analysis (issue #13). */
    public boolean screenAwake() { return sp.getBoolean("screen_awake", true); }
    public void setScreenAwake(boolean b) { sp.edit().putBoolean("screen_awake", b).apply(); }
    /**
     * Apps whose time in front does not count as screen time (package names). The demo keeps its own
     * list, with its made up maps app left out, so demo and real settings never mix.
     */
    public java.util.Set<String> screenExcluded() {
        String v = demo() ? sp.getString("screen_exclude_demo", Demo.MAPS) : sp.getString("screen_exclude", "");
        java.util.Set<String> out = new java.util.TreeSet<String>();
        for (String x : v.split(",")) if (!x.trim().isEmpty()) out.add(x.trim());
        return out;
    }
    public void setScreenExcluded(java.util.Collection<String> pkgs) {
        StringBuilder b = new StringBuilder();
        for (String x : new java.util.TreeSet<String>(pkgs)) {
            if (x == null || x.trim().isEmpty()) continue;
            if (b.length() > 0) b.append(',');
            b.append(x.trim());
        }
        sp.edit().putString(demo() ? "screen_exclude_demo" : "screen_exclude", b.toString()).apply();
    }
    /** Minutes each phone use shows as at least on the Screen tab's clock and day rows (not in totals). */
    public int screenMinShowMin() { return sp.getInt("screen_min_show", 5); }
    public void setScreenMinShowMin(int m) { sp.edit().putInt("screen_min_show", m).apply(); }
    /** Ring games show in Settings (issue #15); the motion test is always there. */
    public boolean gamesOn() { return sp.getBoolean("games_on", false); }
    public void setGamesOn(boolean b) { sp.edit().putBoolean("games_on", b).apply(); }

    /**
     * The Settings switch "Show the period tracker" (issue #252): -1 not touched (shown when the profile says female), 0 hidden,
     * 1 shown. Hiding deletes nothing. {@code core/analysis/Cycles.shown} decides with the profile and demo mode.
     */
    public int periodChoice() { return sp.getInt("period_shown", -1); }
    public void setPeriodChoice(int v) { sp.edit().putInt("period_shown", v < 0 ? -1 : v > 0 ? 1 : 0).apply(); }

    /**
     * The daily CSV export's choices (issue #292): the life factors as columns, and Intimacy among them. Off by default, on
     * this phone only (not in a backup), as the tags are private.
     */
    public boolean csvLife() { return sp.getBoolean("csv_life", false); }
    public void setCsvLife(boolean b) { sp.edit().putBoolean("csv_life", b).apply(); }
    public boolean csvIntimacy() { return sp.getBoolean("csv_intimacy", false); }
    public void setCsvIntimacy(boolean b) { sp.edit().putBoolean("csv_intimacy", b).apply(); }
    /** The Settings switch "Show badges" (issue #265), on by default: the Recent badges row on Today. Nothing is stored either way. */
    public boolean badgesOn() { return sp.getBoolean("badges_on", true); }
    public void setBadgesOn(boolean b) { sp.edit().putBoolean("badges_on", b).apply(); }
    /**
     * "Remind me before my period" (issue #252, phase 1a2): days before the expected range ({@code core/PeriodRemind.DAYS},
     * 0 off, the default) and the time of day in minutes after midnight (9:00 by default). Anything else is stored as off
     * or 9:00. The reminder always comes from the person's own log, never from the demo's.
     */
    public int periodRemindDays() {
        int d = sp.getInt("period_remind_days", 0);
        return app.openring.core.PeriodRemind.validDays(d) ? d : 0;
    }
    public void setPeriodRemindDays(int d) { sp.edit().putInt("period_remind_days", app.openring.core.PeriodRemind.validDays(d) ? d : 0).apply(); }
    public int periodRemindMinute() { return app.openring.core.PeriodRemind.minute(sp.getInt("period_remind_min", app.openring.core.PeriodRemind.DEFAULT_MINUTE)); }
    public void setPeriodRemindMinute(int m) { sp.edit().putInt("period_remind_min", app.openring.core.PeriodRemind.minute(m)).apply(); }
    /**
     * Settings, Period tracker, Prediction (issue #383): {@code cycleforecast.Methods.BEST} (0, the default: the method the
     * backtest on the person's own cycles found closest) or a method's id. Display only, the log never changes; in a backup.
     * Demo and real share it (it is how the estimate is shown, not data).
     */
    public int periodMethod() {
        int m = sp.getInt("period_method", app.openring.core.analysis.cycleforecast.Methods.BEST);
        return app.openring.core.analysis.cycleforecast.Methods.valid(m) ? m : app.openring.core.analysis.cycleforecast.Methods.BEST;
    }
    public void setPeriodMethod(int m) {
        sp.edit().putInt("period_method", app.openring.core.analysis.cycleforecast.Methods.valid(m) ? m : app.openring.core.analysis.cycleforecast.Methods.BEST).apply();
    }
    /**
     * The "Your day" lines shown lately ({@code core/DayLine.Memory}): display memory only, so a line is not shown again within
     * 30 days. Demo mode keeps its own; not in backups.
     */
    public String dayLineSeen() { return sp.getString(demo() ? "day_line_seen_demo" : "day_line_seen", null); }
    public void setDayLineSeen(String s) { sp.edit().putString(demo() ? "day_line_seen_demo" : "day_line_seen", s).apply(); }

    // ---- the tiles of each tab (owner's wish of 18 November, core/Layout): display only, demo mode keeps its own ----
    private static String tileKey(String what, String tab, boolean demo) { return "tiles_" + what + "_" + tab + (demo ? "_demo" : ""); }
    /** The saved order of the tab's tiles ({@code core/Layout.join}), null for the standard order; demo mode keeps its own. */
    public String tileOrder(String tab) { return sp.getString(tileKey("order", tab, demo()), null); }
    public void setTileOrder(String tab, String order) { SharedPreferences.Editor e = sp.edit(); putText(e, tileKey("order", tab, demo()), order); e.apply(); }
    /** The saved fold states of the tab's tiles ({@code core/Layout.joinFolds}), null when none was changed; demo keeps its own. */
    public String tileFolds(String tab) { return sp.getString(tileKey("folds", tab, demo()), null); }
    public void setTileFolds(String tab, String folds) { SharedPreferences.Editor e = sp.edit(); putText(e, tileKey("folds", tab, demo()), folds); e.apply(); }
    /** The person's own layout, also while demo mode is on (the backup holds it, never the demo's). */
    public String tileOrderReal(String tab) { return sp.getString(tileKey("order", tab, false), null); }
    public String tileFoldsReal(String tab) { return sp.getString(tileKey("folds", tab, false), null); }
    /** Sets the person's own layout of one tab (a restore); null or empty for the standard. */
    public void setTilesReal(String tab, String order, String folds) {
        SharedPreferences.Editor e = sp.edit();
        putText(e, tileKey("order", tab, false), order);
        putText(e, tileKey("folds", tab, false), folds);
        e.apply();
    }
    /**
     * Back to the standard layout: one tab, or every tab for null (Settings). In demo mode only the demo's layout. The charts
     * go back to Main device too (issue #505, phase 1b).
     */
    public void resetTiles(String tab) {
        SharedPreferences.Editor e = sp.edit();
        boolean demo = demo();
        for (String t : app.openring.core.Layout.TABS) {
            if (tab != null && !tab.equals(t)) continue;
            e.remove(tileKey("order", t, demo)).remove(tileKey("folds", t, demo)).remove(chartKey(t, demo));
        }
        e.apply();
    }

    // ---- which device each chart shows (issue #505, phase 1b, core/ChartDevices): display only, demo mode keeps its own ----
    private static String chartKey(String tab, boolean demo) { return "charts_" + tab + (demo ? "_demo" : ""); }
    /** The tab's chart choices ({@code core/ChartDevices.join}), null when every chart shows Main device; demo keeps its own. */
    public String charts(String tab) { return sp.getString(chartKey(tab, demo()), null); }
    public void setCharts(String tab, String charts) { SharedPreferences.Editor e = sp.edit(); putText(e, chartKey(tab, demo()), charts); e.apply(); }
    /** The person's own chart choices, also while demo mode is on (the backup holds them, never the demo's). */
    public String chartsReal(String tab) { return sp.getString(chartKey(tab, false), null); }
    /** Sets the person's own chart choices of one tab (a restore); null or empty for Main device everywhere. */
    public void setChartsReal(String tab, String charts) { SharedPreferences.Editor e = sp.edit(); putText(e, chartKey(tab, false), charts); e.apply(); }
    private static void putText(SharedPreferences.Editor e, String k, String v) {
        if (v == null || v.isEmpty()) e.remove(k);
        else e.putString(k, v);
    }

    /** The cycle already reminded of (the start of its period), so one cycle never gets two; not in a backup. */
    public String periodRemindSent() { return sp.getString("period_remind_sent", null); }
    /** Written to disk before it returns, before the notification is posted, so a stop in between never sends twice. */
    public void setPeriodRemindSent(String key) { sp.edit().putString("period_remind_sent", key).commit(); }

    /**
     * "My periods have stopped": the day it was said (yyyy-mm-dd), null when not. Demo mode keeps its own, so the demo
     * never changes the person's. {@code core/analysis/Cycles} ends it by itself once a period is logged on that day or later.
     */
    public String periodStopped() { return sp.getString(demo() ? "period_stopped_demo" : "period_stopped", null); }
    /** The person's own, also while demo mode is on (the reminder and the backup use it). */
    public String periodStoppedReal() { return sp.getString("period_stopped", null); }
    public void setPeriodStopped(String day) { setDayKey(demo() ? "period_stopped_demo" : "period_stopped", day); }
    void setPeriodStoppedReal(String day) { setDayKey("period_stopped", day); }
    private void setDayKey(String key, String day) { // a date, or (null or not a date) none
        if (app.openring.core.analysis.Cycles.day(day) == null) sp.edit().remove(key).apply();
        else sp.edit().putString(key, day).apply();
    }
    /** When the person answered "Not yet" to "Have your periods stopped?" (yyyy-mm-dd), null when never; demo keeps its own. */
    public String periodAskLater() { return sp.getString(demo() ? "period_ask_later_demo" : "period_ask_later", null); }
    public String periodAskLaterReal() { return sp.getString("period_ask_later", null); }
    public void setPeriodAskLater(String day) { setDayKey(demo() ? "period_ask_later_demo" : "period_ask_later", day); }
    void setPeriodAskLaterReal(String day) { setDayKey("period_ask_later", day); }

    public boolean profileSet() { return sp.getBoolean("profile_set", false); }
    public void setProfileSet() { sp.edit().putBoolean("profile_set", true).apply(); }

    // ---- ring ----
    public String address() { return sp.getString("address", null); }
    public void setAddress(String a) { sp.edit().putString("address", a).apply(); }
    public String serial() { return sp.getString("serial", null); }
    public void setSerial(String s) { sp.edit().putString("serial", s).apply(); }
    public String firmware() { return sp.getString("firmware", null); }
    public void setFirmware(String s) { sp.edit().putString("firmware", s).apply(); }
    public String hardware() { return sp.getString("hardware", null); }
    public void setHardware(String s) { sp.edit().putString("hardware", s).apply(); }
    public int battery() { return sp.getInt("battery", -1); }
    public long batteryAt() { return sp.getLong("battery_at", 0); }
    /**
     * Saves a battery read. The read before is kept when it is at least 10 minutes older, so the
     * ring finder can tell whether the ring was charging in between (issue #74).
     */
    public void setBattery(int pct, long at) {
        SharedPreferences.Editor e = sp.edit();
        long before = batteryAt();
        if (before > 0 && at - before >= 600) e.putInt("battery_prev", battery()).putLong("battery_prev_at", before);
        e.putInt("battery", pct).putLong("battery_at", at).apply();
    }
    public int batteryBefore() { return sp.getInt("battery_prev", -1); }
    public long batteryBeforeAt() { return sp.getLong("battery_prev_at", 0); }
    // ---- measurement modes to put back on the ring (issue #221) ----

    /**
     * The mode to put {@code feature} back to after Live or the finder's blink changed it, or
     * {@code core/ModeRestore.NONE}. Only these Prefs; no ring data is touched.
     */
    public int pendingMode(int feature) { return sp.getInt("restore_mode_" + feature, app.openring.core.ModeRestore.NONE); }

    /** Written to disk before it returns ({@code commit}), so it outlives the app being ended right after. */
    public void setPendingMode(int feature, int mode) {
        if (mode < 0) sp.edit().remove("restore_mode_" + feature).commit();
        else sp.edit().putInt("restore_mode_" + feature, mode).commit();
    }

    /** "Use a different key or ring": the modes kept for the ring as it was no longer apply. */
    public void forgetPendingModes() {
        SharedPreferences.Editor e = sp.edit();
        for (int f : app.openring.core.ModeRestore.FEATURES) e.remove("restore_mode_" + f);
        e.commit();
    }

    /** The ring finder clicks and vibrates faster when closer; this switches both (issue #74). */
    public boolean finderSound() { return sp.getBoolean("finder_sound", true); }
    public void setFinderSound(boolean b) { sp.edit().putBoolean("finder_sound", b).apply(); }
    /**
     * Whether the person explicitly refused the Bluetooth permission at least once (Android offered its
     * explanation): only then does a later refusal without one mean Android no longer asks (issue #140).
     */
    public boolean permissionDenied() { return sp.getBoolean("perm_denied", false); }
    public void setPermissionDenied(boolean b) { sp.edit().putBoolean("perm_denied", b).apply(); }
    /** When this phone last heard the ring (a scan saw it or a connection opened), unix seconds, 0 never. */
    public long lastHeard() { return sp.getLong("last_heard", 0); }
    public void setLastHeard(long t) { sp.edit().putLong("last_heard", t).apply(); }
    public long lastSync() { return sp.getLong("last_sync", 0); }
    /** The day (yyyy-mm-dd) Not now was tapped on Today's question for a night by hand (issue #427): hidden for that night only. */
    public String handNotNow() { return sp.getString("hand_not_now", null); }
    public void setHandNotNow(String day) { sp.edit().putString("hand_not_now", day).apply(); }
    public long lastAttempt() { return sp.getLong("last_attempt", 0); }
    public void setLastAttempt(long t) { sp.edit().putLong("last_attempt", t).apply(); }
    public void setLastSync(long t) { sp.edit().putLong("last_sync", t).apply(); }
    public String lastSyncError() { return sp.getString("last_sync_error", null); }
    public void setLastSyncError(String e) { sp.edit().putString("last_sync_error", e).apply(); }
    public boolean backgroundSync() { return sp.getBoolean("bg_sync", true); }
    public void setBackgroundSync(boolean b) { sp.edit().putBoolean("bg_sync", b).apply(); }
    /** Demo mode: the app shows a made up history from its own database file. */
    // ---- the watch (issue #251, phase 1b) ----
    /** The watch this app syncs (its Bluetooth address), null for none. */
    public String watchAddress() { return sp.getString("watch_address", null); }
    public String watchName() { return sp.getString("watch_name", null); }
    /**
     * The watch to sync. Another address than before was never set up by this app (review of #332): its setup time and an
     * open hand calibration of the old watch are cleared. The same address again (a restore, a new name) keeps them.
     */
    public void setWatch(String address, String name) {
        String before = watchAddress(); // read before the editor: the test phone's editor writes at once
        SharedPreferences.Editor e = sp.edit().putString("watch_address", address).putString("watch_name", name).remove("watch_error");
        if (before == null || !before.equalsIgnoreCase(address)) e.remove("watch_setup_at").remove("watch_calibrating");
        e.apply();
    }
    /** Forget the watch: syncing stops, its stored data stays. */
    public void forgetWatch() {
        sp.edit().remove("watch_address").remove("watch_name").remove("watch_error").remove("watch_setup_at").remove("watch_calibrating").apply();
    }
    /**
     * True while a hand calibration may have left the watch in calibration mode (its link was lost before the end): the
     * next session switches it off first and sets the time. Not in the backup (it belongs to this phone's link).
     */
    public boolean watchCalibrating() { return sp.getBoolean("watch_calibrating", false); }
    public void setWatchCalibrating(boolean b) { sp.edit().putBoolean("watch_calibrating", b).apply(); }
    /** Syncs a day in the background: 0 by hand, 1, 2 or 4 ({@code core/withings/WatchDue}). */
    public int watchPerDay() { return sp.getInt("watch_per_day", app.openring.core.withings.WatchDue.DEFAULT); }
    public void setWatchPerDay(int n) {
        if (app.openring.core.withings.WatchDue.valid(n)) sp.edit().putInt("watch_per_day", n).apply();
    }
    /**
     * The main device ({@code core/MainDevice}): {@code RING} (the default) or {@code WATCH}. Only what is shown
     * follows it; nothing stored changes. In the backup.
     */
    public int mainDevice() { return app.openring.core.MainDevice.valid(sp.getInt("main_device", app.openring.core.MainDevice.RING)); }
    public void setMainDevice(int d) { sp.edit().putInt("main_device", app.openring.core.MainDevice.valid(d)).apply(); }
    /**
     * The main device as stored, -1 when the person never picked one (issue #329: then {@code MainDevice.defaultMain} picks
     * the ring, the watch or the phone by what is there). A stored phone (2) comes back as 2; {@code MainDevice.shown} reads it
     * as the ring while the phone counts no steps.
     */
    public int mainDeviceStored() { return sp.contains("main_device") ? app.openring.core.MainDevice.valid(sp.getInt("main_device", 0)) : -1; }

    // ---- the phone's own steps (issue #329, phase 1b); not in the backup: they belong to this phone ----
    /** The person chose "Use without a ring" in Setup ({@code core/KeyState.NO_RING} while no key is stored). */
    public boolean noRing() { return sp.getBoolean("no_ring", false); }
    public void setNoRing(boolean b) { sp.edit().putBoolean("no_ring", b).commit(); }
    /**
     * Used without a ring key on purpose: the choice without a ring, or a watch added ({@code core/Start.noRing}, the rule
     * {@link #keyState} counts with since #373). The one rule wherever a missing key is fine: backups, automatic backups,
     * going back to a copy and their texts in Settings (code review of the device choice).
     */
    public boolean withoutRing() { return app.openring.core.Start.noRing(noRing(), watchAddress() != null); }
    /**
     * The path picked on Getting started (issue #373, {@code core/Start}): none yet, a ring, a watch or just this phone. The
     * tap stores only this choice; {@link #setNoRing} comes when the watch or the phone path is done (after About you,
     * {@code SetupActivity.finishWithout}). A setup left before that (during Bluetooth access or About you) shows Getting
     * started again, where the person picks once more. In the backup; an older backup without it keeps the phone's.
     */
    public int startChoice() { return app.openring.core.Start.valid(sp.getInt("start_choice", app.openring.core.Start.NONE)); }
    public void setStartChoice(int c) { sp.edit().putInt("start_choice", app.openring.core.Start.valid(c)).commit(); }
    /**
     * This phone's own id for its step readings (issue #329): random, made once and written to disk before it is used, never
     * in a backup and never set by a restore (no restore step names this key), so another phone's readings brought by a
     * restore keep their own id and are never mixed with this phone's. Not ANDROID_ID.
     */
    public String phoneDevice() {
        synchronized (NO_READING_LOCK) {
            String id = sp.getString("phone_device", null);
            if (id != null) return id;
            id = newPhoneDevice();
            sp.edit().putString("phone_device", id).commit();
            return id;
        }
    }

    /**
     * This phone's id for a reading now ({@code boot} the boot key, {@code elapsedMs} the time since the start, {@code wall}
     * unix seconds), with the phone's state noted as the mark (code review of the device choice). Android's phone to phone
     * transfer copies these settings to a new phone, also with {@code allowBackup} off; the mark then does not fit
     * ({@code core/PhoneSteps.samePhone}) and the new phone gets its own id, so its readings are never differenced against the
     * old phone's (which stay as they are, under the old id). Written to disk before it is returned.
     */
    public String phoneDevice(long boot, long elapsedMs, double wall) {
        synchronized (NO_READING_LOCK) {
            String id = sp.getString("phone_device", null);
            boolean marked = sp.contains("phone_device_wall");
            if (id == null || !app.openring.core.PhoneSteps.samePhone(sp.getLong("phone_device_boot", 0), sp.getLong("phone_device_elapsed", 0),
                    marked ? sp.getLong("phone_device_wall", 0) / 1000.0 : 0, boot, elapsedMs, wall)) id = newPhoneDevice();
            sp.edit().putString("phone_device", id).putLong("phone_device_boot", boot).putLong("phone_device_elapsed", elapsedMs)
                    .putLong("phone_device_wall", Math.round(wall * 1000)).commit();
            return id;
        }
    }

    /** The stored id as it is, null before the first reading (for the log line when it changes). */
    public String phoneDeviceStored() { return sp.getString("phone_device", null); }

    private static String newPhoneDevice() {
        byte[] b = new byte[8];
        new java.security.SecureRandom().nextBytes(b);
        return app.openring.core.Hex.encode(b);
    }
    // ---- sleep sounds (issue #380, phase 1b) ----
    /**
     * The person agreed to the consent text before the first night. On this phone only, never in a backup: a new phone asks
     * again (the person next to you may be another).
     */
    public boolean soundConsent() { return sp.getBoolean("sound_consent", false); }
    public void setSoundConsent(boolean b) { sp.edit().putBoolean("sound_consent", b).apply(); }
    /** The microphone was refused explicitly once (the rule of issue #140, as for Bluetooth); on this phone only. */
    public boolean soundMicDenied() { return sp.getBoolean("sound_mic_denied", false); }
    public void setSoundMicDenied(boolean b) { sp.edit().putBoolean("sound_mic_denied", b).apply(); }
    /** Days a clip keeps its sound ({@code core/SleepSounds.KEEP_CHOICES}: 7 by default, 30, 0 until deleted). In the backup. */
    public int soundKeepDays() {
        int d = sp.getInt("sound_keep", app.openring.core.SleepSounds.KEEP_DEFAULT);
        return app.openring.core.SleepSounds.validKeep(d) ? d : app.openring.core.SleepSounds.KEEP_DEFAULT;
    }
    public void setSoundKeepDays(int d) {
        if (app.openring.core.SleepSounds.validKeep(d)) sp.edit().putInt("sound_keep", d).apply();
    }
    /**
     * The detector's start threshold in dB above the floor, from the microphone test (owner's wish of 21 November): stored in
     * tenths of a dB, 10 dB without a test, anything outside 6 to 15 dB is the default. In the backup.
     */
    public double soundThreshold() {
        double t = sp.getInt("sound_threshold", 100) / 10.0;
        return app.openring.core.SleepSounds.validThreshold(t) ? t : app.openring.core.analysis.SoundDetector.ABOVE_DB;
    }
    /** The last microphone test: when (unix seconds) and the voice's margin above the room (dB); the threshold from it. */
    public long soundTested() { return sp.getLong("sound_tested", 0); }
    public double soundMargin() { return sp.contains("sound_margin") ? sp.getInt("sound_margin", 0) / 10.0 : Double.NaN; }
    public void setSoundTest(long when, double margin) {
        double t = app.openring.core.SleepSounds.threshold(margin);
        sp.edit().putLong("sound_tested", when).putInt("sound_margin", (int) Math.round(margin * 10)).putInt("sound_threshold", (int) Math.round(t * 10)).apply();
    }
    /** Backup only: the stored values as they are (tenths of a dB), so a restore gives back exactly the same. */
    int soundThresholdX10() { return sp.getInt("sound_threshold", 100); }
    int soundMarginX10() { return sp.getInt("sound_margin", Integer.MIN_VALUE); }
    void restoreSoundTest(long when, int marginX10, int thresholdX10) {
        SharedPreferences.Editor e = sp.edit().putLong("sound_tested", Math.max(0, when));
        if (marginX10 != Integer.MIN_VALUE) e.putInt("sound_margin", marginX10);
        if (app.openring.core.SleepSounds.validThreshold(thresholdX10 / 10.0)) e.putInt("sound_threshold", thresholdX10);
        e.apply();
    }
    /** The bedtime notification, on by default (it only comes once the person agreed). In the backup. */
    public boolean soundRemind() { return sp.getBoolean("sound_remind", true); }
    public void setSoundRemind(boolean b) { sp.edit().putBoolean("sound_remind", b).apply(); }
    /** The day (yyyy-mm-dd) the bedtime notification was last sent, so it comes once a day. */
    public String soundRemindSent() { return sp.getString("sound_remind_sent", null); }
    public void setSoundRemindSent(String day) { sp.edit().putString("sound_remind_sent", day).apply(); }

    /** Physical activity was asked for once (a later "not allowed" is then a refusal, not "not asked yet"). */
    public boolean phoneAsked() { return sp.getBoolean("phone_asked", false); }
    public void setPhoneAsked() { sp.edit().putBoolean("phone_asked", true).apply(); }
    /** How often the step sensor sent no value in time, and the last time (unix seconds): for the Data check only. */
    public int phoneNoReading() { return sp.getInt("phone_no_reading", 0); }
    public long phoneNoReadingAt() { return sp.getLong("phone_no_reading_at", 0); }
    public void notePhoneNoReading(long now) {
        synchronized (NO_READING_LOCK) {
            sp.edit().putInt("phone_no_reading", phoneNoReading() + 1).putLong("phone_no_reading_at", now).apply();
        }
    }
    private static final Object NO_READING_LOCK = new Object();
    // ---- the watch's setup (issue #251, watch setup): what the watch is told, in the backup ----
    /** When the first setup was sent completely (unix seconds), 0 never. */
    public long watchSetupAt() { return sp.getLong("watch_setup_at", 0); }
    public void setWatchSetupAt(long t) { sp.edit().putLong("watch_setup_at", t).apply(); }
    /** The daily step goal the watch shows on its activity hand. */
    public int watchGoal() { return sp.getInt("watch_goal", app.openring.core.withings.WatchSetup.DEFAULT_GOAL); }
    public void setWatchGoal(int g) { if (g >= 1000 && g <= 50000) sp.edit().putInt("watch_goal", g).apply(); }
    /** Distance in km (true) or miles; by default miles only where the phone's country uses them. */
    public boolean watchMetric() {
        String c = java.util.Locale.getDefault().getCountry();
        return sp.getBoolean("watch_metric", !("US".equals(c) || "GB".equals(c) || "LR".equals(c) || "MM".equals(c)));
    }
    public void setWatchMetric(boolean b) { sp.edit().putBoolean("watch_metric", b).apply(); }
    /** The watch's alarm as the app last set it; {@link #watchAlarmPending} until the watch took it. */
    public app.openring.core.withings.WatchSetup.Alarm watchAlarm() {
        app.openring.core.withings.WatchSetup.Alarm a = new app.openring.core.withings.WatchSetup.Alarm();
        a.on = sp.getBoolean("watch_alarm_on", false);
        a.hour = sp.getInt("watch_alarm_h", 7);
        a.minute = sp.getInt("watch_alarm_m", 0);
        a.days = sp.getInt("watch_alarm_days", 0x1f) & 0x7f;
        a.smart = sp.getInt("watch_alarm_smart", 0);
        return a;
    }
    /** Guards the alarm's change counter: a change and "sent" never cross. */
    private static final Object ALARM_LOCK = new Object();
    /** Counts the alarm's changes; a session notes it with the alarm it sends ({@link #setWatchAlarmSent(int)}). */
    public int watchAlarmChange() { return sp.getInt("watch_alarm_change", 0); }
    public void setWatchAlarm(app.openring.core.withings.WatchSetup.Alarm a) {
        synchronized (ALARM_LOCK) {
            setAlarm(a);
        }
    }
    private void setAlarm(app.openring.core.withings.WatchSetup.Alarm a) {
        sp.edit().putInt("watch_alarm_change", watchAlarmChange() + 1).putBoolean("watch_alarm_on", a.on).putInt("watch_alarm_h", Math.max(0, Math.min(23, a.hour))).putInt("watch_alarm_m", Math.max(0, Math.min(59, a.minute)))
                .putInt("watch_alarm_days", a.days & 0x7f).putInt("watch_alarm_smart", Math.max(0, Math.min(60, a.smart))).putBoolean("watch_alarm_pending", true).apply();
    }
    /** True when the alarm changed and the watch has not taken it yet (the next sync sends it). */
    public boolean watchAlarmPending() { return sp.getBoolean("watch_alarm_pending", false); }
    /**
     * The watch took the alarm a session read when the counter was {@code change}: no longer pending, unless the alarm was
     * changed meanwhile (review of #332); then the newer one stays pending for the next sync.
     */
    public boolean setWatchAlarmSent(int change) {
        synchronized (ALARM_LOCK) {
            if (change != watchAlarmChange()) return false;
            sp.edit().putBoolean("watch_alarm_pending", false).apply();
            return true;
        }
    }

    public long watchLastOk() { return sp.getLong("watch_last_ok", 0); }
    public long watchLastAttempt() { return sp.getLong("watch_last_try", 0); }
    /** The plain sentence of the last watch sync that did not finish, null after one that did. */
    public String watchError() { return sp.getString("watch_error", null); }
    public void setWatchResult(long attempt, boolean ok, String error) {
        SharedPreferences.Editor e = sp.edit().putLong("watch_last_try", attempt);
        if (ok) e.putLong("watch_last_ok", attempt);
        if (error == null) e.remove("watch_error");
        else e.putString("watch_error", error);
        e.apply();
    }

    public boolean demo() { return sp.getBoolean("demo", false); }
    public void setDemo(boolean b) { sp.edit().putBoolean("demo", b).commit(); }

    /**
     * The short tour was done or skipped once (issue #453): it never starts by itself again, in demo mode or with a device.
     * One flag for both; not in backups (a hint, not data, so the backup format stays as it is).
     */
    public boolean tourSeen() { return sp.getBoolean("tour_seen", false); }
    public void setTourSeen() { sp.edit().putBoolean("tour_seen", true).remove("tour_after_setup").apply(); }

    /**
     * Setup ended before any sync (issue #476): the tour starts after the first sync that works, also when the main screen was
     * created again in between (Android ended the app, the watch setup synced first). Cleared when the tour starts or is
     * done or skipped ({@link #setTourSeen}). A hint like {@code tour_seen}, not in backups. Written at once: setup opens
     * another screen right after.
     */
    public boolean tourAfterSetup() { return sp.getBoolean("tour_after_setup", false); }
    public void setTourAfterSetup(boolean on) {
        if (on) sp.edit().putBoolean("tour_after_setup", true).commit();
        else sp.edit().remove("tour_after_setup").commit();
    }

    // ---- automatic backups (issue #242) ----
    /** The version code noted at the last start, 0 when none was noted yet. */
    public int notedVersion() { return sp.getInt("version_noted", 0); }
    /** Notes this version, written to disk before it returns: the copy before the update is complete (or not possible). */
    public boolean noteVersion(int code) { return sp.edit().putInt("version_noted", code).commit(); }
    /** Why no copy was made before the last update ({@code core/Backups.SPACE} or an error text), null when it was made. */
    public String beforeUpdateNote() { return sp.getString("before_note", null); }
    /** Whether the main screen still shows that no copy was made (until "OK"). */
    public boolean beforeUpdateUnseen() { return sp.getBoolean("before_unseen", false); }
    public void setBeforeUpdateNote(String note, boolean unseen) { sp.edit().putString("before_note", note).putBoolean("before_unseen", unseen).commit(); }
    public void clearBeforeUpdateUnseen() { sp.edit().putBoolean("before_unseen", false).apply(); }
    /** The newest update copy (its version code) that already went to the folder, 0 for none. */
    public int updateCopySent() { return sp.getInt("update_sent", 0); }
    public void setUpdateCopySent(int code) { sp.edit().putInt("update_sent", code).commit(); }
    /** The folder for the automatic backups (a tree URI with a kept permission), null when they are off. */
    public String backupFolder() { return sp.getString("backup_folder", null); }
    public String backupFolderName() { return sp.getString("backup_folder_name", null); }
    /**
     * Sets or (null) clears the folder. The list of files the app wrote belongs to the folder it wrote them to
     * ({@code auto_files_folder}): it stays when the backups are stopped and when the same folder is chosen again, so
     * the copies already there still count and the oldest of them still go (review of #259); another folder starts with
     * an empty list. The status starts afresh, except when the same folder is chosen again while it is set (only the
     * reason of the last failure goes: its permission was just given again).
     */
    public void setBackupFolder(String uri, String name) {
        SharedPreferences.Editor e = sp.edit();
        boolean same = uri != null && uri.equals(backupFolder());
        if (uri == null) e.remove("backup_folder").remove("backup_folder_name");
        else e.putString("backup_folder", uri).putString("backup_folder_name", name);
        e.remove("auto_error");
        if (!same) e.remove("auto_last_ok").remove("auto_last_size").remove("auto_kept").remove("auto_last_try").remove("auto_last_regular");
        if (uri != null && !uri.equals(sp.getString("auto_files_folder", null))) e.putString("auto_files_folder", uri).remove("auto_files");
        e.commit();
    }
    /** A copy every so many days (1, 7 or 30). */
    public int backupDays() { return sp.getInt("backup_days", app.openring.core.Backups.DEFAULT_DAYS); }
    public void setBackupDays(int d) { sp.edit().putInt("backup_days", d).apply(); }
    /** How many copies the folder keeps (3, 5 or 10). */
    public int backupKeep() { return sp.getInt("backup_keep", app.openring.core.Backups.DEFAULT_KEEP); }
    public void setBackupKeep(int k) { sp.edit().putInt("backup_keep", k).apply(); }
    /** The last good folder copy: when (unix seconds, 0 none), its size, how many copies the folder kept after it. */
    public long autoLastOk() { return sp.getLong("auto_last_ok", 0); }
    public long autoLastSize() { return sp.getLong("auto_last_size", 0); }
    public int autoKept() { return sp.getInt("auto_kept", 0); }
    /** The last good regular copy (not an update copy), which the schedule counts from. */
    public long autoLastRegular() { return sp.getLong("auto_last_regular", 0); }
    public long autoLastTry() { return sp.getLong("auto_last_try", 0); }
    /** Why the last try failed ({@code core/Backups} reason code), null when it worked. */
    public String autoError() { return sp.getString("auto_error", null); }
    public void setAutoResult(long tried, String error) {
        SharedPreferences.Editor e = sp.edit().putLong("auto_last_try", tried);
        if (error == null) e.remove("auto_error");
        else e.putString("auto_error", error);
        e.commit();
    }
    public void setAutoOk(long at, long size, int kept, boolean regular) {
        SharedPreferences.Editor e = sp.edit().putLong("auto_last_try", at).remove("auto_error").putLong("auto_last_ok", at).putLong("auto_last_size", size)
                .putInt("auto_kept", kept);
        if (regular) e.putLong("auto_last_regular", at);
        e.commit();
    }
    /** The folder files this app wrote (names, also of a file still being written), so it never deletes other files. */
    public java.util.Set<String> autoFiles() {
        java.util.Set<String> out = new java.util.TreeSet<String>();
        for (String x : sp.getString("auto_files", "").split("/")) if (!x.isEmpty()) out.add(x);
        return out;
    }
    /** Saved to disk before it returns, so a file is listed before it is created. */
    public boolean setAutoFiles(java.util.Collection<String> names) {
        StringBuilder b = new StringBuilder();
        for (String x : new java.util.TreeSet<String>(names)) {
            if (x == null || x.isEmpty() || x.contains("/")) continue;
            if (b.length() > 0) b.append('/');
            b.append(x);
        }
        return sp.edit().putString("auto_files", b.toString()).commit();
    }

    public boolean setupDone() { return sp.getBoolean("setup_done", false); }
    public void setSetupDone(boolean b) { sp.edit().putBoolean("setup_done", b).apply(); }

    // ---- auth key ----
    /** Whether a key is stored, also one this phone cannot read ({@link #keyState}, issue #199). */
    public boolean hasKey() { return sp.contains("key_enc"); }

    /**
     * {@code core/KeyState}: no key, a key this phone can read, or a stored key it cannot read (after a phone to phone
     * transfer the Keystore lock stays behind, issue #199). Reads the key once; never changes what is stored.
     */
    public int keyState() {
        // an added watch counts as no ring while no key is stored (issue #373): a watch only phone never opens the ring setup
        return app.openring.core.KeyState.of(hasKey(), loadKey() != null, withoutRing());
    }

    /**
     * {@code core/KeyState} without reading the key (issue #329): it never decrypts, so a stored key this phone cannot
     * read also gives {@code READABLE} (never {@code UNREADABLE}). Only for {@code KeyState.needsSetup} and
     * {@code KeyState.hasRing} (Settings, Find my ring, the main screen after a failed demo); never for
     * {@code KeyState.opensSetup} or {@code KeyState.syncs}, which need {@link #keyState}.
     */
    public int ringState() {
        return app.openring.core.KeyState.ofStored(hasKey(), withoutRing());
    }

    /** Why the last stored key could not be read (exception and message, for the Bluetooth log), null when none failed. */
    public static String keyError() { return keyError; }
    private static volatile String keyError;

    public void saveKey(byte[] key16) {
        synchronized (KEY_WRITE) {
            String[] e = encrypt(key16);
            put(sp.edit(), "key_enc", "key_iv", e).apply();
        }
    }

    public byte[] loadKey() {
        return decrypt("key_enc", "key_iv");
    }

    /** Also drops the note that the key page was not shown yet (issue #218). */
    public void clearKey() {
        synchronized (KEY_WRITE) {
            sp.edit().remove("key_enc").remove("key_iv").remove("pair_unseen").apply();
        }
    }

    /**
     * Every write of the saved or the kept key holds this lock (issue #550), so {@link #sealPlainKey} never puts an old key
     * back over one a pairing or a restore wrote at the same moment. Today these are saveKey, clearKey, seal,
     * keepPendingKey (also behind keepResetKey), forgetPendingKey and pairDone; a new method that writes key_enc, key_iv
     * or a pending_key value holds it too. One for all instances: {@code Prefs.of} makes a new one each time, the
     * settings behind it are the same.
     */
    private static final Object KEY_WRITE = new Object();
    /** Whether the Bluetooth log already said in this app run that a plain key could not be encrypted. */
    private static volatile boolean plainNoted;

    /**
     * Encrypts a key kept without encryption (the Keystore failed when it was saved, issue #550), the saved key and the
     * kept one. The plain value is replaced only by an encrypted pair that read back the same key, in one write, and only
     * while it is still the value read here; when the write fails or the stored pair does not read back the same, the plain
     * value is written back. A malformed plain value and a key this phone cannot read (issue #199) are left as they are.
     * Writes to disk: call it off the main thread. Returns the line for the Bluetooth log, or null.
     */
    public String sealPlainKey() {
        seal("pending_key_enc", "pending_key_iv");
        String[] r = seal("key_enc", "key_iv");
        if (r == null) return null;
        if (r[0] != null) {
            // a later failure in this app run is said again (review of #634)
            plainNoted = false;
            return app.openring.core.KeySeal.SEALED;
        }
        if (plainNoted) return null;
        plainNoted = true;
        return app.openring.core.KeySeal.stillPlain(r[1]);
    }

    /** Null when the value is not plain or did not change; {sealed line, null} when sealed; {null, why} when it stays plain. */
    private String[] seal(String encName, String ivName) {
        synchronized (KEY_WRITE) {
            String plain = sp.getString(encName, null);
            byte[] key = app.openring.core.KeySeal.plainKey(plain);
            if (key == null) return null;
            app.openring.core.KeySeal.Stored s = app.openring.core.KeySeal.store(KEYSTORE, key);
            if (s.plain()) return new String[]{null, s.why};
            // still the value read above (every key write holds KEY_WRITE), so nothing newer is overwritten
            boolean written = sp.edit().putString(encName, s.enc).putString(ivName, s.iv).commit();
            byte[] back = decrypt(encName, ivName);
            if (!written || !java.util.Arrays.equals(back, key)) {
                boolean restored = sp.edit().putString(encName, plain).remove(ivName).commit();
                String why = written ? "the stored key did not read back the same" : "the settings could not be written";
                // The plain value is in memory either way (a failed commit keeps its values there), so the key reads in this
                // run. On disk: when the pair was not written, the plain value stays. When the pair was written but read back
                // differently and the write back failed too, the disk keeps that pair. A lockout after a restart is very
                // unlikely: KeySeal.store decrypted this same pair moments before, and a pair that fails to read is kept
                // and tried again later (issue #199). Review of #634.
                return new String[]{null, restored ? why : why + ", and the plain key could not be written back"};
            }
            return new String[]{"sealed", null};
        }
    }

    // ---- pairing (issue #218) ----

    /**
     * Keeps a key about to be written to the ring, encrypted like the saved key, beside it (the saved key stays as it
     * is). Written to disk before it returns ({@code commit}); false when that failed, then nothing goes to the ring.
     */
    public boolean keepPendingKey(byte[] key16, String serial) {
        return keepPendingKey(key16, serial, false);
    }

    /**
     * Keeps the key of a ring about to be erased as the kept key, marked as from a factory reset (issue #574, review of
     * #622): Setup and Settings then say so, and "Pair and create a new key" makes a new key once the ring shows that it
     * was erased. Encrypted like the saved key (kept plain when the Keystore fails, issue #550). Written to disk before it
     * returns; false when that failed.
     */
    public boolean keepResetKey(byte[] key16, String serial) {
        return keepPendingKey(key16, serial, true);
    }

    private boolean keepPendingKey(byte[] key16, String serial, boolean reset) {
        synchronized (KEY_WRITE) {
            SharedPreferences.Editor e = put(sp.edit(), "pending_key_enc", "pending_key_iv", encrypt(key16));
            if (serial == null) e.remove("pending_key_serial");
            else e.putString("pending_key_serial", serial);
            if (reset) e.putBoolean("pending_key_reset", true);
            else e.remove("pending_key_reset");
            return e.commit();
        }
    }

    /** {@link #keepAfterReset}: the old key is now the kept key. */
    public static final int RESET_KEY_KEPT = 0;
    /** {@link #keepAfterReset}: a kept key of another ring is there and stays; nothing was written. */
    public static final int RESET_OTHER_KEPT = 1;
    /** {@link #keepAfterReset}: the write to disk failed (storage full); the saved key must stay (review of #622). */
    public static final int RESET_NOT_WRITTEN = 2;

    /**
     * Keeps the key of the ring a factory reset just erased as the kept key (issue #574). A kept key for another ring stays
     * as it is (it may be the only copy of that ring's key), so does a stored one that cannot be read now and is not marked
     * as this ring's (#199); a kept key for this ring is replaced, the ring just took the saved key. Returns one of the
     * RESET_ values: only after {@link #RESET_NOT_WRITTEN} the old key is nowhere else on disk, so the caller keeps the
     * saved key then.
     */
    public int keepAfterReset(byte[] key16, String serial) {
        synchronized (KEY_WRITE) {
            // stored, plain (#550) or sealed, also when it cannot be read now (#199): never written over unless it is this ring's
            boolean stored = sp.contains("pending_key_enc");
            if (!app.openring.core.Pairing.keepOnReset(stored, stored && pendingKey() != null, pendingKeySerial(), serial)) return RESET_OTHER_KEPT;
            String enc = sp.getString("pending_key_enc", null), iv = sp.getString("pending_key_iv", null);
            String was = pendingKeySerial();
            boolean wasReset = pendingKeyFromReset();
            if (keepResetKey(key16, serial)) return RESET_KEY_KEPT;
            // a failed commit keeps its values in memory: put the kept key as it was back there too, so Settings does not
            // show "Key from before the reset" until the next start for a key that is not on disk (review of 9d82004)
            SharedPreferences.Editor e = sp.edit();
            if (enc == null) e.remove("pending_key_enc");
            else e.putString("pending_key_enc", enc);
            if (iv == null) e.remove("pending_key_iv");
            else e.putString("pending_key_iv", iv);
            if (was == null) e.remove("pending_key_serial");
            else e.putString("pending_key_serial", was);
            if (wasReset) e.putBoolean("pending_key_reset", true);
            else e.remove("pending_key_reset");
            e.commit(); // on disk they never changed; this write may fail too, memory is right either way
            return RESET_NOT_WRITTEN;
        }
    }

    /** Whether the kept key is the one a factory reset kept (review of #622); false for a key from a pairing try. */
    public boolean pendingKeyFromReset() { return sp.getBoolean("pending_key_reset", false); }

    /** The serial of the ring the kept key was meant for, or null. */
    public String pendingKeySerial() { return sp.getString("pending_key_serial", null); }

    /** The key kept from a pairing that did not finish, or null. */
    public byte[] pendingKey() {
        return decrypt("pending_key_enc", "pending_key_iv");
    }

    public void forgetPendingKey() {
        synchronized (KEY_WRITE) {
            sp.edit().remove("pending_key_enc").remove("pending_key_iv").remove("pending_key_serial").remove("pending_key_reset").commit();
        }
    }

    /**
     * A pairing the ring accepted, in one write to disk: the key, the ring's address and serial, set up, and the note
     * that the key page was not shown yet; the kept key goes with {@code dropPending} (it was meant for this ring).
     * False when the write failed.
     */
    public boolean pairDone(byte[] key16, String address, String serial, String message, boolean dropPending) {
        synchronized (KEY_WRITE) {
            SharedPreferences.Editor e = put(sp.edit(), "key_enc", "key_iv", encrypt(key16));
            if (address != null) e.putString("address", address);
            // a ring paired after "Use without a ring" (issue #329): the key wins anyway, the choice is no longer needed
            e.putString("serial", serial).putBoolean("setup_done", true).putString("pair_unseen", message).remove("no_ring");
            if (dropPending) e.remove("pending_key_enc").remove("pending_key_iv").remove("pending_key_serial").remove("pending_key_reset");
            return e.commit();
        }
    }

    /** The message of a pairing whose key page the person has not left yet, or null. */
    public String pairUnseen() { return sp.getString("pair_unseen", null); }

    public void clearPairUnseen() { sp.edit().remove("pair_unseen").commit(); }

    /**
     * {enc, iv}: the key encrypted with the Keystore key, checked by reading it back; or {"plain:hex", null} when the
     * Keystore fails or the check does (issue #550: kept readable, never lost; {@link #sealPlainKey} encrypts it later).
     */
    private static String[] encrypt(byte[] key16) {
        app.openring.core.KeySeal.Stored s = app.openring.core.KeySeal.store(KEYSTORE, key16);
        // one line with the reason, never the key; the Bluetooth log gets its line from sealPlainKey at the next sync
        if (s.plain()) android.util.Log.w("OpenRing", "ring key saved without encryption: " + s.why);
        return new String[]{s.enc, s.iv};
    }

    /** The Android Keystore as {@code core/KeySeal} uses it: AES/GCM with the key under {@link #ALIAS}. */
    private static final app.openring.core.KeySeal.Lock KEYSTORE = new app.openring.core.KeySeal.Lock() {
        @Override
        public String[] seal(byte[] key) throws Exception {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, wrapKey());
            byte[] enc = c.doFinal(key);
            return new String[]{Base64.encodeToString(enc, Base64.NO_WRAP), Base64.encodeToString(c.getIV(), Base64.NO_WRAP)};
        }

        @Override
        public byte[] open(String enc, String iv) throws Exception {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, wrapKey(), new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            return c.doFinal(Base64.decode(enc, Base64.NO_WRAP));
        }
    };

    private static SharedPreferences.Editor put(SharedPreferences.Editor e, String encName, String ivName, String[] v) {
        e.putString(encName, v[0]);
        if (v[1] == null) e.remove(ivName);
        else e.putString(ivName, v[1]);
        return e;
    }

    private byte[] decrypt(String encName, String ivName) {
        String enc = sp.getString(encName, null);
        if (enc == null) return null;
        if (app.openring.core.KeySeal.isPlain(enc)) return app.openring.core.KeySeal.plainKey(enc);
        try {
            return KEYSTORE.open(enc, sp.getString(ivName, ""));
        } catch (Exception e) {
            // the stored value stays as it is: a lock that fails only for a while reads it again later (issue #199)
            if ("key_enc".equals(encName)) keyError = app.openring.core.KeySeal.reason(e);
            return null;
        }
    }

    private static SecretKey wrapKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return g.generateKey();
    }
}
