package app.openring.ui;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.os.AsyncTask;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;

import app.openring.R;
import app.openring.ble.RingManager;
import app.openring.data.Prefs;
import app.openring.sync.SyncJob;
import app.openring.sync.SyncService;

/** Home: date navigation, the six tabs (the last one is screen time) and the sync status strip. */
public final class MainActivity extends Activity implements RingManager.Listener, Pages.Nav {
    private LocalDate date = LocalDate.now();
    private int tab = Pages.TODAY;
    private ScrollView scroll;
    private TextView dateLabel, statusText;
    private ProgressBar statusBar;
    private LinearLayout statusStrip;
    private LinearLayout nav;
    private boolean wasBusy;
    private DayData data;
    private int loadToken;
    private boolean askedPermissions;
    /** Sync asked for Bluetooth access; Android no longer asks; its last answer was a refusal without explanation (issue #186). */
    private boolean syncAsked, permissionBlocked, quietDenial;
    /** {@code core/KeyState} of the saved ring key, read in onResume (issue #199); readable in demo mode. */
    private int keyState = app.openring.core.KeyState.READABLE;
    /** Screen test, demo mode only: the status line of a saved key this phone cannot read (issue #199); never the ring. */
    private boolean previewUnreadable;
    /** True until the person picks a date: the screen then follows the newest day with data. */
    private boolean autoDate = true;

    private static final int[] ICONS = {R.drawable.ic_home, R.drawable.ic_sleep, R.drawable.ic_readiness, R.drawable.ic_activity, R.drawable.ic_heart, R.drawable.ic_screen};
    private static final String[] LABELS = {"Today", "Sleep", "Ready", "Activity", "Body", "Screen"};
    private static final int[] COLORS = {Ui.TEXT, Ui.SLEEP, Ui.READY, Ui.ACTIVE, Ui.HEART, Ui.OXY};

    @Override
    protected void onCreate(Bundle b) {
        long created = SpeedLog.now();
        super.onCreate(b);
        Object last = getLastNonConfigurationInstance();
        // handed over by a turned phone: the same process, which already checked the demo
        boolean handedOver = last instanceof DemoRun;
        if (handedOver) demoRun = (DemoRun) last;
        demoRun.owner = this;
        if (b != null) {
            tab = b.getInt("tab", Pages.TODAY);
            String d = b.getString("date");
            if (d != null) date = LocalDate.parse(d);
            autoDate = b.getBoolean("auto", true);
            // a turn of the phone while Android's dialog is open keeps the Sync tap's answer (review of #279)
            syncAsked = b.getBoolean("syncAsked", false);
            permissionBlocked = b.getBoolean("permissionBlocked", false);
            quietDenial = b.getBoolean("quietDenial", false);
            // the tour's step through a turn of the phone (issue #453)
            tourPending = b.getInt("tour_step", -1);
            tourFirst = b.getBoolean("tour_first", false);
            tourQuiet = b.getBoolean("tour_quiet", false);
        } else {
            // only on a fresh start: a turned screen keeps its tab and date and does not start
            // the demo or open Settings again (issue #29)
            handleExtras(getIntent());
        }
        Window w = getWindow();
        w.setStatusBarColor(Ui.BG);
        w.setNavigationBarColor(Ui.CARD);

        LinearLayout root = Ui.vbox(this);
        root.setBackgroundColor(Ui.BG);

        // header: date navigation and settings
        header = Ui.hbox(this);
        int p = Ui.dp(this, 12);
        header.setPadding(p, Ui.dp(this, 10), p, Ui.dp(this, 4));
        header.addView(iconButton(R.drawable.ic_chevron_left, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stepDay(date.minusDays(1));
            }
        }));
        dateLabel = Ui.text(this, "", 18, Ui.TEXT, Ui.MEDIUM);
        dateLabel.setGravity(Gravity.CENTER);
        dateLabel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                autoDate = true;
                setDate(LocalDate.now());
            }
        });
        header.addView(dateLabel, Ui.weight(1));
        header.addView(iconButton(R.drawable.ic_chevron_right, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!date.isBefore(LocalDate.now())) return;
                stepDay(date.plusDays(1));
            }
        }));
        header.addView(TourOverlay.mark(iconButton(R.drawable.ic_sync, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sync();
            }
        }), app.openring.core.Tour.SYNC));
        header.addView(TourOverlay.mark(iconButton(R.drawable.ic_settings, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        }), app.openring.core.Tour.SETTINGS));
        root.addView(header);
        // the edit session's header (owner's wish of 20 November): Reset and Save where Sync and Settings are
        editBar = editBar();
        root.addView(editBar);

        // status strip
        statusStrip = Ui.vbox(this);
        statusStrip.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), Ui.dp(this, 6));
        statusText = Ui.text(this, "", 12, Ui.TEXT_2, Ui.REGULAR);
        statusText.setGravity(Gravity.CENTER);
        statusStrip.addView(statusText);
        statusBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        statusBar.setProgressTintList(ColorStateList.valueOf(Ui.SLEEP));
        statusBar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.LINE));
        statusBar.setMax(1000);
        statusStrip.addView(statusBar, Ui.sized(this, -1, 4));
        root.addView(statusStrip);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        nav = Ui.hbox(this);
        nav.setBackgroundColor(Ui.CARD);
        nav.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        navPx = -1;
        for (int i = 0; i < ICONS.length; i++) nav.addView(navItem(i), Ui.weight(1));
        root.addView(TourOverlay.mark(nav, app.openring.core.Tour.TABS));
        setContentView(root);
        syncedBefore = synced(Prefs.of(this));
        showEditing();
        if (demoRun.running) {
            // a preparation started before the phone was turned: show its progress again
            preparingDemo = true;
            showDemoDialog();
        } else if (app.openring.data.Demo.finishOnStart(Prefs.of(this).demo(), demoRun.running, handedOver)) {
            // Android may have ended the app while the demo was prepared, also when it is opened again
            // from the launcher (no saved screen then): finish it, progress shows only if work is left (issue #69)
            startDemo(false);
        }
        // the Log tab's first line of a session and a slow start (owner's wish of 28 November)
        SpeedLog.start(this);
        SpeedLog.slow(this, "main screen opened", created, null);
    }

    /**
     * The phone running short of memory while the app is in use is written to the Log tab (owner's wish of 28 November).
     * Android 14 and newer no longer send these two levels (code review of aa6601c), so there no memory line appears; the
     * memory in each slow and took line is the guide on those phones.
     */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL) SpeedLog.trim(this, level);
    }

    /**
     * Demo preparation that outlives a turned screen (issue #29), handed to the new screen like
     * SetupActivity's restore. The task reports to whichever screen is attached now.
     */
    static final class DemoRun {
        MainActivity owner;
        /** Message shown now, null while nothing needs to be shown. */
        String step;
        boolean running;
        /** Why the demo was not turned on (issue #219), shown once instead of the general failure. */
        String refused;
        /** The step shown is a wait for the ring or an analysis: Back may stop it (review of #248). */
        boolean waiting;
        /** Back stopped the wait; nothing changes. */
        volatile boolean stop;
    }

    private DemoRun demoRun = new DemoRun();
    private android.app.ProgressDialog demoDialog;

    @Override
    public Object onRetainNonConfigurationInstance() {
        return demoRun;
    }

    @Override
    protected void onDestroy() {
        if (demoDialog != null) {
            demoDialog.dismiss();
            demoDialog = null;
        }
        if (demoRun.owner == this) demoRun.owner = null;
        super.onDestroy();
    }

    private boolean preparingDemo;
    private LinearLayout header, editBar;

    /** The header of the edit session: its name, Reset and Save, and the hint under them. */
    private LinearLayout editBar() {
        LinearLayout bar = Ui.vbox(this);
        bar.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 6));
        LinearLayout row = Ui.hbox(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(Ui.text(this, "Rearrange tiles", 18, Ui.TEXT, Ui.MEDIUM), Ui.weight(1));
        TextView reset = Ui.textButton(this, "Reset", Ui.TEXT_2);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Tiles.resetDraft();
                render();
            }
        });
        row.addView(reset);
        TextView save = Ui.button(this, "Save", Ui.SLEEP, true);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Tiles.save(MainActivity.this);
                showEditing();
                render();
                android.widget.Toast.makeText(MainActivity.this, "Layout saved", android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.setMargins(Ui.dp(this, 8), 0, 0, 0);
        row.addView(save, sl);
        bar.addView(row);
        TextView hint = Ui.text(this, Explain.EDIT_HINT, 12, Ui.TEXT_2, Ui.REGULAR);
        hint.setPadding(0, Ui.dp(this, 6), 0, 0);
        bar.addView(hint);
        return bar;
    }

    /** Shows the edit session's header in place of the normal one, or the other way round. */
    void showEditing() {
        if (header == null || editBar == null) return;
        boolean e = Tiles.editing();
        header.setVisibility(e ? View.GONE : View.VISIBLE);
        editBar.setVisibility(e ? View.VISIBLE : View.GONE);
    }

    /** Back in the edit session leaves it; with changes not saved it asks first. */
    @Override
    public void onBackPressed() {
        // the tour (issue #453): Back goes a step back, on its first step it closes
        if (tour != null) {
            tour.back();
            return;
        }
        if (!Tiles.editing()) {
            super.onBackPressed();
            return;
        }
        if (!Tiles.draftChanged()) {
            leaveEditing();
            return;
        }
        new android.app.AlertDialog.Builder(this).setTitle("Rearrange tiles").setMessage(Explain.EDIT_LEAVE)
                .setPositiveButton("Leave", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        leaveEditing();
                    }
                }).setNegativeButton("Keep editing", null).show();
    }

    private void leaveEditing() {
        Tiles.stopEditing();
        showEditing();
        render();
    }
    /** Scroll position to return to while stepping through days, -1 when none is pending. */
    private int wantedY = -1;
    /**
     * Screen test, demo mode only (extra {@code card}, underscores for spaces): the page opens scrolled to the first text that
     * starts with it, so a shot of a card near the end of a long page needs no swipes (the watch statistics). Null for none.
     */
    private String cardPending;

    /**
     * The top of the first text inside {@code v} that starts with {@code start}, relative to {@code v}; -1 when none. Without
     * an exact match the case is ignored (a tile's title is a caption in capitals, "Further analysis" since issue of 18 November).
     */
    static int textTop(View v, String start) {
        int t = textTop(v, start, false);
        return t >= 0 ? t : textTop(v, start, true);
    }

    private static int textTop(View v, String start, boolean anyCase) {
        if (v instanceof TextView) {
            String s = ((TextView) v).getText().toString();
            if (anyCase ? s.toLowerCase(java.util.Locale.ROOT).startsWith(start.toLowerCase(java.util.Locale.ROOT)) : s.startsWith(start)) return 0;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View ch = g.getChildAt(i);
                int t = textTop(ch, start, anyCase);
                if (t >= 0) return ch.getTop() + t;
            }
        }
        return -1;
    }

    void stepDay(LocalDate d) {
        if (wantedY < 0) wantedY = scroll.getScrollY();
        autoDate = false;
        setDate(d);
    }

    /**
     * Extras used by the setup screen and by the emulator screenshot test, read on a fresh start
     * and for a new intent, not when a turned screen is recreated:
     * demo (boolean) starts demo mode, tab (int) opens a tab, analysis (boolean) unfolds
     * Further analysis on the Sleep page, period (int) picks its range, day (yyyy-mm-dd) a date,
     * finder (boolean) opens Find my ring, finder_turn (boolean) with it shows the demo's turn on the
     * spot instead of its walk, finder_start (boolean) the screen before any walk, finder_details
     * (boolean) opens the full last worn text and How it works (issue #191), finder_blink (boolean) the demo's
     * Make it blink (issue #192; the demo never connects), live (boolean, demo mode
     * only) opens Live with its made up readings and live_spo2 (boolean) with blood oxygen on (issue #185), left_out
     * (boolean, demo mode only) leaves out the day before yesterday 13:00 to 17:00 in the demo file (issue #254), unworn
     * (boolean, demo mode only) leaves out the day before yesterday 00:00 to 21:30 the same way, a day off the finger (issue #240),
     * key_unreadable (boolean, demo mode only) shows the status line of a saved key this phone cannot read (issue #199),
     * period_edit (boolean, demo mode only, with tab 4) opens the period tracker's day editor on Body (issue #252),
     * badges (boolean) opens the Badges page (issue #265),
     * trends (int, the group: 0 Sleep, 1 Readiness, 2 Activity, 3 Body, 4 Screen, 5 Life) opens Trends (issue #374), with trends_measure (int,
     * a measure of {@code core/analysis/Trends}), trends_period (int, 0 weeks, 1 months, 2 years), day (the shown day) and
     * trends_factor (string, a life factor's key: the factor shown in the Life group, else the one marked under the chart),
     * period_ask (boolean, demo mode only) shows the question "Have your periods stopped?" on the period cards until answered,
     * period_rise (boolean, demo mode only) opens Body's night temperature line touched on the first high night of the newest
     * rise it marks (phase 2),
     * sounds_mark (boolean, demo mode only) opens the Sleep tab's Sounds strip touched on the demo's snoring stretch, with its
     * row and Play (issue #380, phase 1c),
     * period_how (boolean, demo mode only) opens How it works on the Period card, in Your cycles and on the night
     * temperature card (issue #363),
     * drip (boolean, demo mode only) opens Import from drip with a made up drip file (the preview only, nothing is imported in
     * demo mode) and drip_correct (boolean) with it opens Correct on its first short period,
     * main_device (int, demo mode only: 0 ring, 1 watch, 2 phone) picks the main device as Settings does (issue #251),
     * devices (int, demo mode only: 1 only the watch, 2 only the phone) shows the tabs as for a person with only that (issue #373),
     * phone_ask (boolean, demo mode only) shows Activity's card that asks for Physical activity instead of the demo's phone steps
     * (issue #329; nothing is asked without a tap, and demo mode never asks),
     * hand_night (boolean, demo mode only) shows today and the day before yesterday as without a device night, hand_entry
     * (boolean, demo mode only) opens the entry of a night by hand for last night with two wake marks (issue #427),
     * sounds (string, demo mode only: consent, test or list) opens the sleep sounds' consent, the microphone test's made up
     * result or the clip list of the demo's night (issue #380; demo mode never records), sounds_start (boolean, the bedtime
     * notification's Start) starts listening,
     * life_time (boolean, demo mode only) opens "When and how long?" for Sauna on Today's row (issue #435; nothing is saved),
     * life_effect (string, demo mode only, a factor's key such as alcohol) opens its row of Body's Life factors and your nights, its chart touched
     * (issue #292, phase 2).
     */
    void handleExtras(Intent i) {
        // from another app only a tab or a day is obeyed: demo mode, recording and the test previews need this app's own
        // intent or the test entry (issue #604)
        i = Trusted.obeyed(this, i);
        if (i == null) return;
        if (i.hasExtra("tab")) tab = i.getIntExtra("tab", tab);
        // the short tour (issue #453): tour (int) opens it at a step (0 to 6, 7 the demo's ending; Settings' Show the tour again
        // sends 0), -1 keeps it from starting by itself on this start (the screen test sends it with every launch)
        if (i.hasExtra("tour")) {
            int t = i.getIntExtra("tour", -1);
            if (t < 0) tourQuiet = true;
            else {
                tourPending = Math.min(t, app.openring.core.Tour.END);
                tourFirst = false; // asked for: step 1 never says "Your first sync worked" again
            }
        }
        // Settings, Rearrange tiles (owner's wish of 20 November): the tabs open in the edit session
        if (i.getBooleanExtra("edit_layout", false) && !Tiles.editing()) Tiles.startEditing(this);
        // screen test, demo mode only: every tab in the standard layout (owner's wish of 18 November), before anything below
        if (i.getBooleanExtra("layout_reset", false) && Prefs.of(this).demo()) Prefs.of(this).resetTiles(null);
        // Further analysis shown open once (its tile is folded in the standard layout); nothing is saved
        if (i.getBooleanExtra("analysis", false)) Tiles.openOnce.add(app.openring.core.Layout.tab(Pages.SLEEP) + ":" + Pages.ANALYSIS_KEY);
        if (i.hasExtra("period")) SleepPage.analysisPeriod = i.getIntExtra("period", 1);
        String card = i.getStringExtra("card");
        cardPending = card != null && Prefs.of(this).demo() ? card.replace('_', ' ') : null;
        String day = i.getStringExtra("day");
        if (day != null) {
            try {
                date = LocalDate.parse(day);
                autoDate = false;
            } catch (RuntimeException ignored) {
            }
        }
        if (i.getBooleanExtra("demo", false)) startDemo(true);
        // screen test: open Settings at a card ("stages")
        String section = i.getStringExtra("settings");
        if (section != null) startActivity(new Intent(this, SettingsActivity.class).putExtra("section", section));
        // screen test: open Live with its made up readings (issue #185); only in demo mode, so no other app can start a
        // ring session this way
        if (i.getBooleanExtra("live", false) && Prefs.of(this).demo()) live(i.getBooleanExtra("live_spo2", false));
        // screen test: a left out time in the demo (issue #254); Analyzer.leaveOutDemo writes only into the demo file
        if (i.getBooleanExtra("left_out", false) && Prefs.of(this).demo()) leftOutDemo(2, 13, 0, 17, 0);
        // screen test: the day before yesterday off the finger (issue #240), as a left out time 00:00 to 21:30 in the demo
        // file, so yesterday's readiness leaves Previous day activity out. The demo's day ends at 22:18 (Demo dayEnd), so
        // under an hour of ring data stays (about 57 minutes); a later demo day must keep that under Scores.WORN_DAY_MIN
        if (i.getBooleanExtra("unworn", false) && Prefs.of(this).demo()) leftOutDemo(2, 0, 0, 21, 30);
        // screen test: the status line of a saved key this phone cannot read (issue #199), demo mode only
        previewUnreadable = i.getBooleanExtra("key_unreadable", false) && Prefs.of(this).demo();
        // screen test: the period tracker's day editor on Body (issue #252), demo mode only; nothing is saved without a tap
        if (i.getBooleanExtra("period_edit", false) && Prefs.of(this).demo()) PeriodCard.editPending = true;
        // screen test: the period calendar some months ahead (owner's feedback of 11 November), demo mode only
        PeriodCard.monthsPending = Prefs.of(this).demo() ? Math.max(0, i.getIntExtra("period_month", 0)) : 0;
        // screen test: the gentle question of phase 1a2 on the period cards, demo mode only; nothing is saved without a tap
        PeriodCard.askPending = i.getBooleanExtra("period_ask", false) && Prefs.of(this).demo();
        // screen test: the marked temperature rise of phase 2, read by touch on its first high night, demo mode only
        PeriodAnalysis.risePending = i.getBooleanExtra("period_rise", false) && Prefs.of(this).demo();
        // screen test: the Sounds strip under the night's stages touched on the demo's snoring stretch (issue #380, phase 1c)
        SoundViews.markPending = i.getBooleanExtra("sounds_mark", false) && Prefs.of(this).demo();
        // screen test: How it works opened on the Period card, in Your cycles and on the night temperature card (owner's feedback
        // of 3 November, issue #363), demo mode only
        if (i.getBooleanExtra("period_how", false) && Prefs.of(this).demo()) {
            PeriodCard.howOpen[0] = PeriodAnalysis.howOpen[0] = PeriodAnalysis.tempHowOpen[0] = true;
        }
        // screen test: "Why this line" opened on Today's Your day card (owner's wish of 16 November), demo mode only
        if (i.getBooleanExtra("day_line_why", false) && Prefs.of(this).demo()) Pages.dayWhyOpen[0] = true;
        // the battery lines on Today folded open (owner's wish of 17 November), for the screen test
        if (i.getBooleanExtra("battery_open", false) && Prefs.of(this).demo()) BatteryViews.open[0] = true;
        // the life factors row's More opened on Today (issue #292), for the screen test, demo mode only
        if (i.getBooleanExtra("life_more", false) && Prefs.of(this).demo()) LifeCard.moreOpen[0] = true;
        // "When and how long?" opened on Today's row (issue #435), for the screen test, demo mode only; nothing saved without a tap
        LifeCard.timePending = i.getBooleanExtra("life_time", false) && Prefs.of(this).demo();
        // Body's life factors month view with a past day read (issue #292): days before today, demo mode only
        LifeCard.readPending = Prefs.of(this).demo() ? Math.max(-1, i.getIntExtra("life_read", -1)) : -1;
        // Body's Life factors and your nights with the row of this factor opened and its chart touched (issue #292, phase 2), demo
        // mode only
        LifeCard.effectPending = Prefs.of(this).demo() ? i.getStringExtra("life_effect") : null;
        // screen test: the drip import's preview of a made up file (issue #252, phase 1b), demo mode only; demo never imports
        if (i.getBooleanExtra("drip", false) && Prefs.of(this).demo()) {
            startActivity(new Intent(this, DripImportActivity.class).putExtra("demo_file", true)
                    .putExtra("demo_correct", i.getBooleanExtra("drip_correct", false)));
        }
        // screen test: the Device check with its made up scan, with watch_report the made up watch's report (issue #251) and
        // with device_ring the made up ring's (issue #418), with device_oura the made up Oura ring's two lines (issue #458); only in
        // demo mode, which never touches Bluetooth
        if (i.getBooleanExtra("watch_data", false) && Prefs.of(this).demo()) startActivity(new Intent(this, WatchPageActivity.class));
        // screen test: the main device (issue #251), demo mode only; the same choice as the chips in Settings
        if (i.hasExtra("main_device") && Prefs.of(this).demo()) Prefs.of(this).setMainDevice(i.getIntExtra("main_device", 0));
        // screen test: the demo shown as with only the watch (1) or only the phone (2), issue #373; demo mode only, nothing stored
        DayData.preview = Prefs.of(this).demo() ? i.getIntExtra("devices", app.openring.core.Start.PREVIEW_NONE) : app.openring.core.Start.PREVIEW_NONE;
        // screen test: today and the day before yesterday as without a device night (issue #427), demo mode only, nothing stored:
        // Today asks for last night, and the demo's night by hand shows on its day
        DayData.previewNoNight = i.getBooleanExtra("hand_night", false) && Prefs.of(this).demo();
        // screen test: the entry of a night by hand for last night with two wake marks (issue #427), demo mode only; nothing is
        // saved without a tap on Save; its times as at 09:00 of today, whatever the hour the test runs (issue #458)
        if (i.getBooleanExtra("hand_entry", false) && Prefs.of(this).demo()) {
            startActivity(new Intent(this, HandNightActivity.class).putExtra("day", LocalDate.now().toString()).putExtra("demo_marks", 2)
                    .putExtra("demo_clock", true));
        }
        // screen test: Activity's card that asks for Physical activity (issue #329), demo mode only; demo mode never asks
        PhoneViews.previewAsk = i.getBooleanExtra("phone_ask", false) && Prefs.of(this).demo();
        // screen test: the watch setup (issue #251), demo mode only: watch_setup_part 1 scrolls to the alarm, watch_setup_hands
        // shows the hand calibration's controls
        if (i.getBooleanExtra("watch_setup", false) && Prefs.of(this).demo()) {
            startActivity(new Intent(this, WatchSetupActivity.class).putExtra("part", i.getIntExtra("watch_setup_part", 0))
                    .putExtra("demo_hands", i.getBooleanExtra("watch_setup_hands", false)));
        }
        if (i.getBooleanExtra("watch", false) && Prefs.of(this).demo()) {
            startActivity(new Intent(this, WatchActivity.class).putExtra("demo_report", i.getBooleanExtra("watch_report", false))
                    .putExtra("demo_ring", i.getBooleanExtra("device_ring", false)) // the made up QRing ring's result (issue #418)
                    .putExtra("demo_oura", i.getBooleanExtra("device_oura", false))); // the made up Oura ring, left alone (issue #458)
        }
        // the bedtime notification's Start (issue #380): listening starts from here, a screen in front, as Android requires
        if (i.getBooleanExtra("sounds_start", false)) {
            i.removeExtra("sounds_start");
            SoundViews.listen(this);
        }
        // screen test: sleep sounds (issue #380), demo mode only, which never records: the consent ("consent"), the microphone
        // test's made up result ("test") or the clip list of the demo's night ("list")
        String sounds = i.getStringExtra("sounds");
        if (sounds != null && Prefs.of(this).demo()) startActivity(new Intent(this, SoundsActivity.class).putExtra(SoundsActivity.MODE, sounds));
        // screen test: the Badges page (issue #265); it only reads, so it needs no demo mode
        if (i.getBooleanExtra("badges", false)) startActivity(new Intent(this, BadgesActivity.class));
        // screen test: Trends (issue #374) at a group, with trends_measure and trends_period; it only reads, so no demo mode needed
        if (i.hasExtra("trends")) {
            Intent t = new Intent(this, TrendsActivity.class).putExtra(TrendsActivity.GROUP, i.getIntExtra("trends", 0))
                    .putExtra(TrendsActivity.MEASURE, i.getIntExtra("trends_measure", -1))
                    .putExtra(TrendsActivity.PERIOD, i.getIntExtra("trends_period", app.openring.core.analysis.Trends.MONTHS));
            if (day != null) t.putExtra(TrendsActivity.DAY, day);
            // phase 3: a factor's key, shown in the Life group (trends 5) or marked on the other groups' measures
            String factor = i.getStringExtra("trends_factor");
            if (factor != null) t.putExtra(TrendsActivity.FACTOR, factor);
            startActivity(t);
        }
        // screen test: open Find my ring (issue #74)
        if (i.getBooleanExtra("finder", false)) {
            startActivity(new Intent(this, FinderActivity.class).putExtra("demo_turn", i.getBooleanExtra("finder_turn", false))
                    .putExtra("demo_start", i.getBooleanExtra("finder_start", false))
                    .putExtra("demo_details", i.getBooleanExtra("finder_details", false))
                    .putExtra("demo_blink", i.getBooleanExtra("finder_blink", false)));
        }
    }

    /**
     * The demo's example of a left out time (screen test, issue #254), {@code daysBack} days before today from the clock
     * time {@code h0:m0} to {@code h1:m1}, then the day is loaded again.
     */
    void leftOutDemo(final int daysBack, final int h0, final int m0, final int h1, final int m1) {
        final android.content.Context ctx = getApplicationContext();
        new android.os.AsyncTask<Void, Void, Boolean>() {
            @Override
            protected Boolean doInBackground(Void... v) {
                try {
                    java.time.ZoneId z = java.time.ZoneId.systemDefault();
                    LocalDate d = LocalDate.now(z).minusDays(daysBack);
                    return app.openring.data.Analyzer.leaveOutDemo(ctx, d.atTime(h0, m0).atZone(z).toEpochSecond(), d.atTime(h1, m1).atZone(z).toEpochSecond());
                } catch (Throwable e) {
                    return false;
                }
            }

            @Override
            protected void onPostExecute(Boolean ok) {
                if (ok && !isFinishing() && !isDestroyed() && scroll != null && !preparingDemo) load();
            }
        }.executeOnExecutor(android.os.AsyncTask.THREAD_POOL_EXECUTOR);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleExtras(i);
        showEditing();
        // while the demo is prepared the database is half written; the task loads when it is done
        if (scroll != null && !preparingDemo) {
            scroll.scrollTo(0, 0);
            load();
        }
    }

    /**
     * Prepares the demo in the background. {@code fresh}: the person asked for it (build it unless
     * that was done today, with progress shown at once); otherwise only finish a demo that was cut
     * off, and show progress only if there is work to do.
     */
    void startDemo(boolean fresh) {
        preparingDemo = true;
        if (demoRun.running) return; // one preparation at a time (issue #29)
        demoRun.running = true;
        demoRun.step = fresh ? "Preparing demo data" : null;
        demoRun.waiting = false;
        demoRun.stop = false;
        showDemoDialog();
        new DemoTask(getApplicationContext(), demoRun, fresh).executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
    }

    /** Holds only the application and the hand over state, never a screen, so a turned screen can go. */
    private static final class DemoTask extends AsyncTask<Void, String, Integer> {
        static final int FAILED = -1, KEPT = 0, BUILT = 1;
        private final android.content.Context ctx;
        private final DemoRun run;
        private final boolean fresh;

        DemoTask(android.content.Context ctx, DemoRun run, boolean fresh) {
            this.ctx = ctx;
            this.run = run;
            this.fresh = fresh;
        }

        @Override
        protected Integer doInBackground(Void... v) {
            // Back stops a wait for the ring (review of #248); a build that has begun always ends
            final class Steps implements app.openring.data.Demo.Progress, app.openring.core.RingGate.Stop {
                @Override
                public void step(String what) {
                    publishProgress(what);
                }

                @Override
                public boolean stopped() {
                    return run.stop;
                }
            }
            app.openring.data.Demo.Progress p = new Steps();
            try {
                boolean built = fresh ? app.openring.data.Demo.enter(ctx, p) : app.openring.data.Demo.complete(ctx, p);
                // the emulator test looks for "demo: finish check, built now" after ending the app (issue #69)
                android.util.Log.i("OpenRing", "demo: " + (fresh ? "start" : "finish check") + (built ? ", built now" : ", nothing to do"));
                return built ? BUILT : KEPT;
            } catch (app.openring.data.Demo.NotNow e) {
                // a ring task or an analysis still ran, or Back stopped the wait (issue #219): nothing changed, demo mode stays off
                android.util.Log.i("OpenRing", "demo: not turned on, reason " + e.why);
                run.refused = app.openring.core.RingGate.demoRefused(e.why);
                return FAILED;
            } catch (RuntimeException e) {
                android.util.Log.w("OpenRing", "demo: preparing the demo data failed", e);
                // back to the person's own data (or Setup), so the demo can be started again
                try {
                    app.openring.data.Demo.leave(ctx);
                } catch (RuntimeException ignored) {
                }
                return FAILED;
            }
        }

        @Override
        protected void onProgressUpdate(String... s) {
            run.step = s[0];
            run.waiting = s[0].equals(app.openring.core.RingGate.WAIT_SYNC) || s[0].equals(app.openring.core.RingGate.WAIT_RING)
                    || s[0].equals(app.openring.core.RingGate.WAIT_ANALYSIS);
            if (run.owner != null) run.owner.showDemoDialog();
        }

        @Override
        protected void onPostExecute(Integer r) {
            run.running = false;
            run.step = null;
            MainActivity a = run.owner;
            if (a != null && !a.isDestroyed()) a.demoReady(r == FAILED, fresh || r == BUILT);
        }
    }

    void showDemoDialog() {
        if (demoRun.step == null || isDestroyed()) return;
        if (demoDialog == null) {
            demoDialog = new android.app.ProgressDialog(this);
            demoDialog.setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
                @Override
                public void onCancel(android.content.DialogInterface d) {
                    // the wait ends at its next look (a tenth of a second), nothing changed; demoReady says so
                    demoRun.stop = true;
                    demoDialog = null;
                }
            });
        }
        demoDialog.setCancelable(demoRun.waiting);
        demoDialog.setCanceledOnTouchOutside(false);
        demoDialog.setMessage(demoRun.step);
        if (!demoDialog.isShowing()) demoDialog.show();
    }

    /**
     * The preparation ended. {@code newest}: show the newest day (the demo was just asked for or
     * built); otherwise keep the date the screen had before Android ended the app.
     */
    void demoReady(boolean failed, boolean newest) {
        preparingDemo = false;
        if (demoDialog != null) {
            demoDialog.dismiss();
            demoDialog = null;
        }
        if (failed) {
            String why = demoRun.refused != null ? demoRun.refused : "Demo data could not be prepared. Please try again.";
            demoRun.refused = null;
            android.widget.Toast.makeText(this, why, android.widget.Toast.LENGTH_LONG).show();
            Prefs prefs = Prefs.of(this);
            if (app.openring.core.KeyState.needsSetup(prefs.setupDone(), prefs.ringState())) {
                startActivity(new Intent(this, SetupActivity.class));
                return;
            }
        }
        if (newest) {
            autoDate = true;
            date = LocalDate.now();
        }
        // the demo is on now: its status line (the key_unreadable screen test, review of #281)
        readKeyState(Prefs.of(this));
        updateStatus();
        load();
    }

    /** {@link #keyState}: one decrypt; in demo mode readable, or unreadable for the key_unreadable screen test (issue #199). */
    void readKeyState(Prefs prefs) {
        keyState = prefs.demo() ? (previewUnreadable ? app.openring.core.KeyState.UNREADABLE : app.openring.core.KeyState.READABLE) : prefs.keyState();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        out.putString("date", date.toString());
        out.putBoolean("auto", autoDate);
        out.putBoolean("syncAsked", syncAsked);
        out.putBoolean("permissionBlocked", permissionBlocked);
        out.putBoolean("quietDenial", quietDenial);
        out.putInt("tour_step", tour != null ? tour.step : tourPending);
        out.putBoolean("tour_first", tour != null ? tour.firstSync : tourFirst);
        out.putBoolean("tour_quiet", tourQuiet);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Prefs prefs = Prefs.of(this);
        // read once per resume, before a demo that is still prepared returns (review of #281)
        readKeyState(prefs);
        if (preparingDemo) return;
        // a pairing whose key page the person has not left yet opens there (issue #218); a saved key this phone cannot
        // read keeps this screen, the status line says so (issue #199)
        // nothing set up yet: Getting started (issue #373); never with a watch added, so a watch only phone stays here
        if (app.openring.core.Start.opensSetup(prefs.demo(), prefs.setupDone(), keyState, prefs.pairUnseen() != null, prefs.watchAddress() != null)) {
            startActivity(new Intent(this, SetupActivity.class));
            return;
        }
        // a grant clears a remembered refusal, so a permission Android takes back later asks afresh (issue #140)
        if (!prefs.demo()) Permissions.remember(this);
        // allowed in the app's settings after Sync found it blocked: that sync starts now, also right after a recent one (#186)
        boolean allowedNow = !prefs.demo() && permissionBlocked && Permissions.granted(this);
        if (!prefs.demo() && Permissions.granted(this)) permissionBlocked = quietDenial = false;
        // just this phone (issue #329) needs no Bluetooth: it is asked for when a ring is added; a watch needs it, also
        // without a ring (code review of the device choice)
        if (app.openring.core.SyncPlan.asksBluetooth(prefs.demo(), keyState, prefs.watchAddress() != null) && !Permissions.granted(this) && !askedPermissions) {
            askedPermissions = true;
            Permissions.request(this);
        }
        SyncJob.schedule(this, keyState);
        // steps from this phone (issue #329): its own hourly job, and a reading now (into the real history, also in demo mode);
        // a new reading loads the day again
        app.openring.sync.PhoneJob.schedule(this);
        app.openring.sync.PhoneReader.readLater(this, "app opened", app.openring.core.PhoneSteps.OPEN_SKIP_S, new app.openring.sync.PhoneReader.Done() {
            @Override
            public void done(final int result) {
                if (result != app.openring.data.PhoneStore.STORED) return;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!isFinishing() && !isDestroyed() && !Prefs.of(MainActivity.this).demo()) load();
                    }
                });
            }
        });
        // the automatic backups' daily job, and the check of a copy made before an update (issue #242)
        app.openring.sync.BackupJob.schedule(this);
        // the reminder before the expected period (issue #252): planned again from the person's own log, in the background
        app.openring.sync.PeriodReminder.planLater(this);
        // the bedtime notification for sleep sounds (issue #380): planned again from the usual bedtime, in the background
        app.openring.sync.SoundReminder.planLater(this);
        RingManager.get(this).addListener(this);
        wasBusy = RingManager.get(this).busy();
        updateStatus();
        load();
        boolean recent = app.openring.core.BackgroundJob.recent(System.currentTimeMillis() / 1000, prefs.lastSync(), prefs.lastAttempt());
        if (allowedNow && prefs.watchAddress() != null) {
            // allowed in the app's settings after Sync with a watch found it blocked: that Sync goes on (watch, then the ring)
            sync();
        } else if (!prefs.demo() && app.openring.core.KeyState.syncs(keyState) && (!recent || allowedNow) && !RingManager.get(this).busy() && Permissions.granted(this)) {
            SyncService.start(this);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        RingManager.get(this).removeListener(this);
        // a sleep sound clip stops with its screen (issue #380)
        SoundViews.stopPlaying();
    }

    void setDate(LocalDate d) {
        date = d;
        load();
    }

    void load() {
        dateLabel.setText(dateTitle(date));
        final int token = ++loadToken;
        final LocalDate d = date;
        new AsyncTask<Void, Void, DayData>() {
            String latest, problem;

            @Override
            protected DayData doInBackground(Void... v) {
                // while an analysis runs (a re analysis of the whole history takes minutes) the screen shows the stored
                // nights at once; the zone note, the screen log and their analysis wait for the next load (review of #243)
                boolean ok = true;
                long t = SpeedLog.now();
                try {
                    // the phone's time zone at every start (issue #22); a new zone analyses the nights since
                    // the last note again, so they count in the zone you woke up in. Demo mode notes nothing.
                    app.openring.data.Analyzer.beforeLoad(MainActivity.this);
                    SpeedLog.slow(MainActivity.this, "time zone check", t, null);
                } catch (Throwable e) {
                    // a failed analysis rolled back and stored its error, also out of memory (issue #230); a failed
                    // zone note stored nothing, so both are noted for the data check (issue #235)
                    ok = DayData.failed(MainActivity.this, d, "time zone note or its analysis", e);
                }
                try {
                    // screen time is read on this phone (issue #13); the very first read also updates the
                    // nights of the week it brings in
                    t = SpeedLog.now();
                    boolean first = !app.openring.data.ScreenDays.any(app.openring.data.Db.get(MainActivity.this));
                    boolean analysed = false;
                    if (!app.openring.data.Analyzer.running() && app.openring.data.ScreenUse.collect(MainActivity.this) > 0 && first) {
                        app.openring.data.Analyzer.run(MainActivity.this, null);
                        analysed = true;
                    }
                    // the very first read includes its analysis, so the line says so (code review of aa6601c)
                    SpeedLog.slow(MainActivity.this, "screen time read", t, analysed ? "with analysis" : null);
                } catch (Throwable e) {
                    // as above (issues #230, #235)
                    ok = DayData.failed(MainActivity.this, d, "screen log read or its analysis", e);
                }
                try {
                    // the ring's newest day, or the phone's newest steps (issue #329): a phone reading after midnight moves here
                    t = SpeedLog.now();
                    latest = app.openring.data.Db.get(MainActivity.this).latestDayWithPhone();
                    DayData r = DayData.load(MainActivity.this, d);
                    // the Log tab says when loading a day is slow (owner's wish of 28 November)
                    SpeedLog.slow(MainActivity.this, "day loaded", t, d.toString());
                    if (ok && r.ok) DayData.allRead(MainActivity.this, d);
                    return r;
                } catch (RuntimeException e) {
                    // a damaged file is kept since issue #255, so it fails here on every start: one line on the
                    // screen instead of a crash, and Settings stays reachable to go back to a copy (review of #266)
                    RingManager.get(MainActivity.this).log("history could not be read: " + e);
                    problem = app.openring.core.Backups.unreadable(e.toString());
                    return null;
                }
            }

            @Override
            protected void onPostExecute(DayData result) {
                // a screen gone with a turn of the phone is not finished: its load must not render or start another
                if (token != loadToken || isFinishing() || isDestroyed()) return;
                if (result == null) {
                    data = null;
                    showProblem(problem);
                    return;
                }
                // until the person picks a date, follow the newest day with data: today if it has
                // any, else the last one. A morning sync then moves the screen to last night.
                if (autoDate && latest != null && !latest.equals(d.toString())) {
                    LocalDate l = LocalDate.parse(latest);
                    boolean newer = l.isAfter(d) && !l.isAfter(LocalDate.now());
                    if (newer || (result.empty() && l.isBefore(d))) {
                        setDate(l);
                        return;
                    }
                }
                data = result;
                render();
            }
        }.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
    }

    /** The one line shown instead of the day when the history cannot be read (review of #266). */
    void showProblem(String text) {
        LinearLayout box = Ui.vbox(this);
        LinearLayout card = Ui.card(this);
        card.setBackground(Ui.rounded(Ui.alpha(Ui.WARN, 0.14f), Ui.dp(this, 14)));
        card.addView(Ui.text(this, text, 15, Ui.TEXT, Ui.MEDIUM));
        box.addView(card);
        int p = Ui.dp(this, 16);
        box.setPadding(p, Ui.dp(this, 4), p, p);
        scroll.removeAllViews();
        scroll.addView(box);
    }

    static String dateTitle(LocalDate d) {
        LocalDate today = LocalDate.now();
        if (d.equals(today)) return "Today";
        if (d.equals(today.minusDays(1))) return "Yesterday";
        return d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
    }

    void render() {
        if (data == null) return;
        // a tile held under the finger: the page is replaced once it is let go (owner's wish of 18 November)
        if (Tiles.waitForDrop(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing() && !isDestroyed()) render();
            }
        })) return;
        final long built = SpeedLog.now();
        View content;
        switch (tab) {
            case Pages.SLEEP:
                content = Pages.sleep(this, data, this);
                break;
            case Pages.READINESS:
                content = Pages.readiness(this, data, this);
                break;
            case Pages.ACTIVITY:
                content = Pages.activity(this, data);
                break;
            case Pages.BODY:
                content = Pages.body(this, data, this);
                break;
            case Pages.SCREEN:
                content = Pages.screen(this, data, this);
                break;
            default:
                content = Pages.today(this, data, this, syncLine());
        }
        // Trends (issue #374): one card at the bottom of every tab but Today, so Today's first screen stays as it is;
        // added before the tiles are arranged, so it is a tile like every other card (it folds and moves)
        if (content instanceof LinearLayout) TrendsCard.add(this, (LinearLayout) content, data, tab);
        // every card a tile that folds and moves, in the order and with the folds the person left (owner's wish of 18 November);
        // before the notices below, which are not tiles
        if (content instanceof LinearLayout) Tiles.arrange(this, scroll, tab, (LinearLayout) content, new Runnable() {
            @Override
            public void run() {
                render();
            }
        });
        // the Log tab says when building a tab is slow (owner's wish of 28 November); this runs on the screen's own thread
        final String tabName = app.openring.core.Layout.tab(tab);
        final String cards = content instanceof ViewGroup ? ((ViewGroup) content).getChildCount() + " cards" : null;
        SpeedLog.slow(this, tabName + " tab built", built, cards);
        // no copy could be made before this update (issue #242): said once on Today, until OK
        final Prefs np = Prefs.of(this);
        if (tab == Pages.TODAY && !np.demo() && np.beforeUpdateUnseen() && content instanceof LinearLayout) {
            final LinearLayout notice = Ui.card(this);
            notice.setBackground(Ui.rounded(Ui.alpha(Ui.WARN, 0.14f), Ui.dp(this, 14)));
            notice.addView(Ui.text(this, app.openring.core.Backups.SPACE.equals(np.beforeUpdateNote()) ? app.openring.core.Backups.NOTICE_SPACE
                    : app.openring.core.Backups.NOTICE_OTHER, 14, Ui.TEXT, Ui.MEDIUM));
            TextView ok = Ui.smallButton(this, "OK", Ui.TEXT_2);
            ok.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    np.clearBeforeUpdateUnseen();
                    notice.setVisibility(View.GONE);
                }
            });
            LinearLayout.LayoutParams olp = Ui.matchWrap();
            olp.setMargins(0, Ui.dp(this, 8), 0, 0);
            notice.addView(ok, olp);
            ((LinearLayout) content).addView(notice, 0);
        }
        if (Prefs.of(this).demo() && content instanceof LinearLayout) {
            LinearLayout banner = Ui.card(this);
            banner.setBackground(Ui.rounded(Ui.alpha(Ui.OXY, 0.14f), Ui.dp(this, 14)));
            banner.addView(Ui.text(this, "Demo: a made up person's data", 14, Ui.TEXT, Ui.MEDIUM));
            String how = DayData.preview == app.openring.core.Start.PREVIEW_WATCH ? "Shown as with only a watch. Leave the demo in Settings."
                    : DayData.preview == app.openring.core.Start.PREVIEW_PHONE ? "Shown as with only this phone. Leave the demo in Settings."
                    : "Everything works like with a real ring. Leave the demo in Settings.";
            banner.addView(Ui.text(this, how, 12, Ui.TEXT_2, Ui.REGULAR));
            ((LinearLayout) content).addView(banner, 0);
        }
        int p = Ui.dp(this, 16);
        content.setPadding(p, Ui.dp(this, 4), p, p);
        // keep the reading position when stepping through days (issue #6); the new content has no
        // height yet, so scroll after layout. A short day (no data) does not lose the position.
        final int y = wantedY >= 0 ? wantedY : scroll.getScrollY();
        scroll.removeAllViews();
        scroll.addView(content);
        final View shown = content;
        scroll.post(new Runnable() {
            @Override
            public void run() {
                // the whole wait for the person: building plus Android's first measure, layout and draw of the new page
                // (code review of aa6601c); this runs after that first pass, as the scroll restore below relies on
                SpeedLog.slow(MainActivity.this, tabName + " tab shown", built, cards);
                scroll.scrollTo(0, y);
                if (scroll.getScrollY() >= y) wantedY = -1;
                // the screen test's card (demo mode only): once it is on the page, scroll to it a little below the top
                int top = cardPending == null ? -1 : textTop(shown, cardPending);
                if (top >= 0) {
                    scroll.scrollTo(0, Math.max(0, top - Ui.dp(MainActivity.this, 12)));
                    cardPending = null;
                }
                if (tab == Pages.TODAY && np.demo()) firstScreen(shown);
                tourCheck();
            }
        });
        for (int i = 0; i < nav.getChildCount(); i++) {
            LinearLayout item = (LinearLayout) nav.getChildAt(i);
            int col = i == tab ? COLORS[i] : Ui.TEXT_3;
            ((ImageView) item.getChildAt(0)).setImageTintList(ColorStateList.valueOf(col));
            ((TextView) item.getChildAt(1)).setTextColor(col);
        }
    }

    /**
     * For the screen test (demo mode only, owner's wish of 17 November): logs where Today's day line ends on the page and how
     * much of the page the first screen shows, so screens.sh can check the sentence and the line need no scrolling.
     */
    void firstScreen(View content) {
        View line = content.findViewWithTag(Pages.DAY_LINE_TAG);
        if (line == null || line.getHeight() == 0 || scroll.getHeight() == 0) return;
        int bottom = line.getHeight();
        for (View v = line; v != null && v != content; v = v.getParent() instanceof View ? (View) v.getParent() : null) bottom += v.getTop();
        String preview = DayData.preview == app.openring.core.Start.PREVIEW_WATCH ? "watch" : DayData.preview == app.openring.core.Start.PREVIEW_PHONE ? "phone" : "ring";
        android.util.Log.i("OpenRing", "today first screen (" + preview + "): the line ends at " + bottom + " of " + scroll.getHeight() + " px, "
                + (bottom <= scroll.getHeight() ? "fits" : "cut"));
    }

    // ---- the short tour (issue #453) ----
    /** The tour on screen, null when none. */
    private TourOverlay tour;
    /** A step to open after the next build of the page (a turned phone, the extra tour, Show the tour again), -1 for none. */
    private int tourPending = -1;
    /** The tour started after the first sync; the tour does not start by itself on this start (screen test, extra tour -1). */
    private boolean tourFirst, tourQuiet;
    /**
     * The newest good sync (ring or watch) this screen knew at its last look, 0 for none: the first sync starts the tour. Only
     * in memory; setup's saved mark ({@code Prefs.tourAfterSetup}, issue #476) covers a screen created again after that sync.
     */
    private long syncedBefore;

    static long synced(Prefs p) {
        return Math.max(p.lastSync(), p.watchLastOk());
    }

    /** After each build of the page: the tour follows it, or opens as asked, or starts by itself ({@code core/Tour.autoStart}). */
    void tourCheck() {
        if (isFinishing() || isDestroyed()) return;
        // Rearrange tiles opened while the tour shows (the gear, then Settings, from its last step or the demo's ending): the tour
        // closes and counts as seen, so it never sits over the edit session
        if (tour != null && Tiles.editing()) tour.close();
        if (tour != null && tourPending < 0) {
            tour.pageChanged();
            return;
        }
        // Show the tour again while the demo's ending still waits (the gear opened Settings): the new tour replaces it
        if (tour != null) tour.close();
        Prefs p = Prefs.of(this);
        long now = synced(p);
        int pending = tourPending;
        tourPending = -1;
        int why = pending >= 0 ? app.openring.core.Tour.NONE
                : app.openring.core.Tour.autoStart(p.demo(), p.tourSeen(), Tiles.editing() || tourQuiet, p.tourAfterSetup(), syncedBefore, now);
        boolean first = pending >= 0 ? tourFirst : why == app.openring.core.Tour.FIRST_SYNC;
        syncedBefore = now;
        if (pending < 0 && why == app.openring.core.Tour.NONE) return;
        if (Tiles.editing()) {
            android.widget.Toast.makeText(this, "Save or leave Rearrange tiles first.", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        // started by itself once (issue #476): setup's mark is used up, it never starts again by itself
        if (why == app.openring.core.Tour.FIRST_SYNC) p.setTourAfterSetup(false);
        if (why != app.openring.core.Tour.NONE) {
            android.util.Log.i("OpenRing", "tour: started by itself (" + (why == app.openring.core.Tour.DEMO ? "demo" : "first sync") + ")");
        }
        tourFirst = first;
        tour = TourOverlay.start(this, tourHost, pending >= 0 ? pending : 0, first);
    }

    private final TourOverlay.Host tourHost = new TourOverlay.Host() {
        @Override
        public int tab() {
            return MainActivity.this.tab;
        }

        @Override
        public void goTab(int t) {
            go(t);
        }

        @Override
        public ScrollView scroll() {
            return scroll;
        }

        @Override
        public boolean demo() {
            return Prefs.of(MainActivity.this).demo();
        }

        @Override
        public boolean hasDevice() {
            Prefs p = Prefs.of(MainActivity.this);
            return p.hasKey() || p.withoutRing();
        }

        @Override
        public void seen() {
            Prefs.of(MainActivity.this).setTourSeen();
        }

        @Override
        public boolean leaveDemo() {
            // as Settings' Leave the demo: the main screen again, which opens Getting started when nothing is set up
            if (!app.openring.data.Demo.leave(MainActivity.this)) return false;
            startActivity(new Intent(MainActivity.this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            return true;
        }

        @Override
        public String leaveRefused() {
            return app.openring.core.SyncError.plain(app.openring.core.SyncError.REANALYSING, app.openring.core.SyncError.Task.ACTION);
        }

        @Override
        public void closed() {
            tour = null;
        }
    };

    String syncLine() {
        Prefs p = Prefs.of(this);
        StringBuilder sb = new StringBuilder();
        // without a ring (issue #329) there is no sync to name
        if (keyState == app.openring.core.KeyState.NO_RING && !p.demo() && p.watchAddress() != null) {
            // only a watch (issue #373): its own last sync
            long ok = p.watchLastOk();
            return (ok > 0 ? "Watch synced " + DateUtils.getRelativeTimeSpanString(ok * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    : "Watch not synced yet") + "\nAll analysis runs on this phone";
        }
        if (keyState == app.openring.core.KeyState.NO_RING && !p.demo() && p.lastSync() == 0) return "All analysis runs on this phone";
        if (p.lastSync() > 0) {
            sb.append("Synced ").append(DateUtils.getRelativeTimeSpanString(p.lastSync() * 1000, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
        } else {
            sb.append("Not synced yet");
        }
        if (p.battery() >= 0) sb.append("  ·  Ring battery ").append(p.battery()).append('%');
        sb.append("\nAll analysis runs on this phone");
        return sb.toString();
    }

    /** The tab label size worked out by {@link #navTextPx} for the first tab, -1 before. */
    float navPx = -1;

    View navItem(final int i) {
        LinearLayout item = Ui.vbox(this);
        item.setGravity(Gravity.CENTER);
        ImageView icon = new ImageView(this);
        icon.setImageResource(ICONS[i]);
        item.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
        // centred under its icon in the full cell, one line, one size that lets the longest label fit (issue #119)
        TextView t = Ui.text(this, LABELS[i], 11, Ui.TEXT_3, Ui.MEDIUM);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (navPx < 0) navPx = navTextPx(t.getPaint()); // measured once for all six tabs
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, navPx);
        item.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        item.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                go(i);
            }
        });
        return item;
    }

    /**
     * The tab label size in pixels: 11 sp, or smaller (not below 8 sp) when the widest label would not fit a sixth of the
     * screen with 2 dp on each side (large font settings on a narrow phone; "Activity" needs about 45 of 60 dp at 11 sp).
     */
    float navTextPx(android.graphics.Paint paint) {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float wanted = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 11, dm);
        float min = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 8, dm);
        android.graphics.Paint p = new android.graphics.Paint(paint);
        p.setTextSize(wanted);
        float widest = 0;
        for (String l : LABELS) widest = Math.max(widest, p.measureText(l));
        float room = dm.widthPixels / (float) LABELS.length - Ui.dp(this, 4);
        return app.openring.core.Texts.fitSize(wanted, widest, room, min);
    }

    View iconButton(int res, View.OnClickListener l) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(Ui.TEXT_2));
        int p = Ui.dp(this, 9);
        v.setPadding(p, p, p, p);
        v.setOnClickListener(l);
        v.setBackgroundResource(android.R.drawable.list_selector_background);
        v.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)));
        return v;
    }

    /** The status line's tap while it says the saved key cannot be read: Setup (issue #199); never in demo mode. */
    private final View.OnClickListener enterKey = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            if (!Prefs.of(MainActivity.this).demo() && !RingManager.get(MainActivity.this).busy()) enterKeyAgain();
        }
    };

    /** The status line's tap during a watch sync: what its step and percent mean (review of 2fc3d99), short as a toast. */
    private final View.OnClickListener explainWatch = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            android.widget.Toast.makeText(MainActivity.this, app.openring.core.SyncProgress.WATCH_EXPLAIN, android.widget.Toast.LENGTH_LONG).show();
        }
    };

    private final View.OnClickListener openRing = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            startActivity(new Intent(MainActivity.this, SettingsActivity.class).putExtra("section", "ring"));
        }
    };

    void updateStatus() {
        RingManager m = RingManager.get(this);
        // the line about an unreadable key is a button (TalkBack announces it as one, review of #281), a watch sync's line too (below)
        // a watch sync, by hand or the background job's, with its step and percent (issue #478); a ring task's line wins, then the
        // unreadable key warning (it asks for something the person can do, review of dbc5c9d), then the watch's progress
        String watch = app.openring.ble.WatchSync.SHOWN.line();
        boolean busy = m.busy();
        boolean keyWarn = !busy && keyState == app.openring.core.KeyState.UNREADABLE;
        boolean tap = keyWarn;
        // a watch sync's line explains its numbers on a tap, as Settings does under its line
        boolean explain = !busy && !keyWarn && watch != null;
        statusStrip.setOnClickListener(tap ? enterKey : explain ? explainWatch : null);
        statusStrip.setClickable(tap || explain);
        String err = Prefs.of(this).lastSyncError();
        if (busy || explain) {
            statusStrip.setVisibility(View.VISIBLE);
            statusText.setText(busy ? m.status() : watch);
            statusText.setTextColor(Ui.TEXT_2);
            double pr = busy ? m.progress() : app.openring.ble.WatchSync.SHOWN.fraction();
            statusBar.setVisibility(View.VISIBLE);
            statusBar.setIndeterminate(pr < 0);
            if (pr >= 0) statusBar.setProgress((int) (pr * 1000));
        } else if (keyWarn) {
            statusStrip.setVisibility(View.VISIBLE);
            statusText.setText(app.openring.core.KeyState.STATUS);
            statusText.setTextColor(Ui.WARN);
            statusBar.setVisibility(View.GONE);
        } else if (err != null) {
            statusStrip.setVisibility(View.VISIBLE);
            // a refused key or a reset ring: the line opens Settings at the Ring block, where the button is (issue #605)
            boolean ring = app.openring.core.SyncError.opensRing(err);
            if (ring) {
                statusStrip.setOnClickListener(openRing);
                statusStrip.setClickable(true);
            }
            statusText.setText(app.openring.core.SyncError.plain(err) + (ring ? " " + app.openring.core.SyncError.TAP_RING : "")); // raw text stays in the data check (issue #47)
            statusText.setTextColor(Ui.WARN);
            statusBar.setVisibility(View.GONE);
        } else {
            statusStrip.setVisibility(View.GONE);
        }
        if (wasBusy && !busy) load();
        wasBusy = busy;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        // Physical activity, asked on Activity (issue #329): the job follows the answer, and a first reading comes at once
        if (code == PhoneViews.REQUEST) {
            app.openring.sync.PhoneJob.schedule(this);
            if (app.openring.sync.PhoneReader.counting(this)) {
                app.openring.sync.PhoneReader.readLater(this, "allowed", 0, new app.openring.sync.PhoneReader.Done() {
                    @Override
                    public void done(int result) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!isFinishing() && !isDestroyed()) load();
                            }
                        });
                    }
                });
            }
            load();
            return;
        }
        boolean fromSync = syncAsked;
        syncAsked = false;
        // asked by Sync (ring or watch) and allowed: that Sync goes on (code review of the device choice), else the first
        // ring sync after pairing starts as before
        boolean granted = Permissions.granted(this);
        if (!(fromSync && granted) && granted && app.openring.core.KeyState.syncs(keyState) && !RingManager.get(this).busy() && Prefs.of(this).lastSync() == 0)
            SyncService.start(this);
        if (Prefs.of(this).demo()) return;
        // the same rule as Find my ring: a refusal after an earlier one, without explanation, means Android no longer asks (#140, #186)
        app.openring.core.PermissionAsk.Answer a = Permissions.answer(this, perms, results, quietDenial);
        if (fromSync) {
            quietDenial = a.quiet;
            permissionBlocked = a.blocked;
        }
        switch (app.openring.core.SyncPlan.afterAnswer(fromSync, granted, a.blocked)) {
            case app.openring.core.SyncPlan.GO_ON:
                permissionBlocked = quietDenial = false;
                sync();
                break;
            case app.openring.core.SyncPlan.TO_SETTINGS:
                askSettings();
                break;
            default:
                break;
        }
    }

    /** Setup at "Connect your ring", for a saved key this phone cannot read (issue #199); the saved key stays until a new one works. */
    void enterKeyAgain() {
        startActivity(new Intent(this, SetupActivity.class));
    }

    /** Android no longer shows its dialog: the way to the app's settings, where Bluetooth access is switched on (issue #186). */
    void askSettings() {
        // the window Setup's pairing and Settings' ring actions show too (issue #290)
        Permissions.askSettings(this, app.openring.core.SyncPlan.accessText(app.openring.core.SyncPlan.of(false, keyState, Prefs.of(this).watchAddress() != null)), null);
    }

    @Override
    public void onRingStatus() {
        updateStatus();
    }

    // ---- Pages.Nav ----
    @Override
    public void go(int t) {
        tab = t;
        wantedY = -1;
        scroll.scrollTo(0, 0);
        render();
    }

    @Override
    public void reload() {
        load();
    }

    @Override
    public void showDay(LocalDate day) {
        if (day.isAfter(LocalDate.now())) day = LocalDate.now();
        stepDay(day);
    }

    @Override
    public void live(boolean spo2) {
        // without a ring by choice (issue #329): the way to add one instead
        if (PhoneViews.noRing(this)) {
            PhoneViews.addRingDialog(this);
            return;
        }
        // in demo mode Live shows made up readings and never uses the ring (issue #185)
        startActivity(new Intent(this, LiveActivity.class).putExtra("spo2", spo2));
    }

    @Override
    public void sync() {
        if (Prefs.of(this).demo()) {
            android.widget.Toast.makeText(this, "This is demo data. Leave the demo in Settings to sync.", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        // with a watch added, Sync always syncs it, whatever the ring key's state; a usable ring syncs right after it
        // (owner's report of 11 November, core/SyncPlan)
        app.openring.core.SyncPlan plan = app.openring.core.SyncPlan.of(false, keyState, Prefs.of(this).watchAddress() != null);
        if (plan.watch) {
            syncWatch(plan.ring, plan.note);
            return;
        }
        if (plan.addRing) {
            PhoneViews.addRingDialog(this);
            return;
        }
        if (plan.keyDialog) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle(app.openring.core.KeyState.SYNC_TITLE)
                    .setMessage(app.openring.core.KeyState.SYNC_TEXT)
                    .setPositiveButton(app.openring.core.KeyState.BUTTON, new android.content.DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(android.content.DialogInterface d, int w) {
                            enterKeyAgain();
                        }
                    })
                    .setNegativeButton("Not now", null)
                    .show();
            return;
        }
        syncRing();
    }

    /** The ring part of Sync: Bluetooth access first, then the ring sync as before. */
    void syncRing() {
        if (!Permissions.granted(this)) {
            if (permissionBlocked) {
                askSettings();
                return;
            }
            syncAsked = true;
            Permissions.request(this);
            return;
        }
        if (!RingManager.get(this).busy()) SyncService.start(this);
    }

    /** True while the top bar's Sync runs a watch sync (issue #373). */
    private static volatile boolean watchSyncing;

    /** Sync with only a watch (issue #373): the same as Settings, Watch, Sync the watch now; the day loads again after it. */
    void syncWatch() {
        syncWatch(false, null);
    }

    /**
     * The watch part of Sync: as Settings, Watch, Sync the watch now; the day loads again after it. {@code thenRing}: the
     * ring syncs right after (core/SyncPlan); {@code note}: shown after a good watch sync instead of "Watch synced".
     */
    void syncWatch(final boolean thenRing, final String note) {
        // Bluetooth access as for the ring (code review of the device choice): refused for good, the way to the app
        // settings; else Android's dialog, and once allowed this Sync goes on (onRequestPermissionsResult)
        if (!Permissions.granted(this)) {
            if (permissionBlocked) {
                askSettings();
                return;
            }
            syncAsked = true;
            Permissions.request(this);
            return;
        }
        if (watchSyncing || app.openring.ble.WatchSync.running()) {
            android.widget.Toast.makeText(this, app.openring.ble.WatchSync.ALREADY, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        watchSyncing = true;
        android.widget.Toast.makeText(this, "Syncing the watch, this takes up to two minutes.", android.widget.Toast.LENGTH_LONG).show();
        final android.content.Context appCtx = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String r = app.openring.ble.WatchSync.run(appCtx);
                watchSyncing = false;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        android.widget.Toast.makeText(appCtx, r == null ? (note != null ? note : "Watch synced") : r, android.widget.Toast.LENGTH_LONG).show();
                        if (!isFinishing() && !isDestroyed()) {
                            updateStatus();
                            load();
                            if (thenRing) syncRing();
                        }
                    }
                });
            }
        }, "watch sync").start();
    }
}
