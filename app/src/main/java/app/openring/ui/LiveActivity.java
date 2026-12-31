package app.openring.ui;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.openring.ble.RingManager;
import app.openring.core.DemoLive;
import app.openring.core.LiveScreen;
import app.openring.core.Units;
import app.openring.core.analysis.LiveHrv;
import app.openring.core.analysis.TS;

/**
 * Live measurement: heart rate and HRV from live beats, blood oxygen on demand (experimental),
 * the ring's sensor temperature, and a breath hold timer for dry apnea training. It holds the ring only
 * while it is in front (issue #187); in demo mode it shows made up readings and never uses the ring
 * (issue #185). {@code core/LiveScreen} decides which.
 */
public final class LiveActivity extends Activity implements RingManager.LiveListener {
    private TextView state, source, hrV, hrvV, hrvNote, spo2V, tempV, holdBtn, holdTime, summary;
    private LinearLayout hrBox, spo2Box;
    /** Built at the first redraw and then only given new data, so a touch readout stays (issue #234). */
    private Charts.LineChart hrChart, spo2Chart;
    private Marked hrMarked, spo2Marked;
    private final TS hrSeries = new TS(), spo2Series = new TS();
    /** Only real beat to beat intervals (green IBI, live indications); never always on heart rate (issue #152). */
    private final LiveHrv hrv = new LiveHrv(40);
    /** Always on heart rate values this screen received: they give the heart rate only. */
    private int heartRates;
    private final List<double[]> holds = new ArrayList<double[]>(); // {start, end} unix
    private double holdStart = Double.NaN;
    private double started;
    private double spo2Min = Double.NaN;
    private boolean spo2, demo;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final LiveScreen screen = new LiveScreen();
    /** Demo mode: the made up readings and when they began (issue #185). */
    private DemoLive demoLive;
    private double demoStart;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        spo2 = getIntent().getBooleanExtra("spo2", false);
        demo = app.openring.data.Prefs.of(this).demo();
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.vbox(this);
        int p = Ui.dp(this, 16);
        root.setPadding(p, Ui.dp(this, 24), p, p);
        sv.addView(root);

        root.addView(Ui.h1(this, "Live measurement"));
        state = Ui.body(this, "Starting");
        root.addView(state);
        source = Ui.text(this, "", 12, Ui.TEXT_3, Ui.REGULAR);
        root.addView(source);
        root.addView(Ui.gap(this, 10));

        LinearLayout tiles = Ui.card(this);
        LinearLayout r1 = Ui.hbox(this), r2 = Ui.hbox(this);
        // one plain line under each number (issue #165); the line under the first row says what HRV is based on
        hrV = tile(r1, "Heart rate", "bpm", Ui.HEART, "Beats per minute, the newest reading");
        hrvV = tile(r1, "HRV", "ms", Ui.READY, "Change from beat to beat, higher is calmer");
        spo2V = tile(r2, "Blood oxygen", "%", Ui.OXY, "Oxygen in the blood, only with the switch below on");
        tempV = tile(r2, "Sensor temp", Units.degree(), Ui.TEMP, "The ring's own reading, lower than body temperature");
        tiles.addView(r1);
        hrvNote = Ui.text(this, "", 12, Ui.TEXT_3, Ui.REGULAR);
        tiles.addView(hrvNote);
        showHrv();
        tiles.addView(Ui.gap(this, 10));
        tiles.addView(r2);
        root.addView(tiles);

        LinearLayout opt = Ui.card(this);
        Switch sw = new Switch(this);
        sw.setText("Measure blood oxygen (experimental)");
        sw.setTextColor(Ui.TEXT);
        sw.setChecked(spo2);
        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton bt, boolean on) {
                spo2 = on;
                // a ring session starts again with the new choice; demo readings take it at their next batch
                if (screen.restart() == LiveScreen.Source.RING) {
                    state.setText("Restarting");
                    RingManager.get(LiveActivity.this).startLive(LiveActivity.this, spo2);
                }
            }
        });
        opt.addView(sw);
        opt.addView(Ui.text(this, "Blood oxygen needs a completely still hand and 30 to 60 seconds, and uses more battery. "
                + "It is a wellness reading, not a medical one.", 12, Ui.TEXT_3, Ui.REGULAR));
        root.addView(opt);

        LinearLayout hold = Ui.card(this);
        hold.addView(Ui.caption(this, "Breath hold timer"));
        holdTime = Ui.text(this, "0:00", 40, Ui.TEXT, Ui.LIGHT);
        holdTime.setGravity(Gravity.CENTER);
        hold.addView(holdTime, Ui.matchWrap());
        holdBtn = Ui.button(this, "Start hold", Ui.OXY, true);
        holdBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleHold();
            }
        });
        hold.addView(holdBtn, Ui.matchWrap());
        hold.addView(Ui.gap(this, 6));
        hold.addView(Ui.text(this, "Dry training only, sitting or lying down. Never practise breath holds in or near water alone. "
                + "Ring blood oxygen lags 10 to 30 seconds behind your body and is not a safety device.", 12, Ui.WARN, Ui.REGULAR));
        root.addView(hold);

        hrBox = chartCard(root, "Heart rate");
        spo2Box = chartCard(root, "Blood oxygen");
        summary = Ui.body(this, "");
        root.addView(summary);
        root.addView(Ui.gap(this, 12));
        TextView done = Ui.button(this, "Done", Ui.HEART, false);
        done.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        root.addView(done, Ui.matchWrap());
        setContentView(sv);
        started = now();
    }

    /** In front: measure (the ring, or demo readings in demo mode). */
    @Override
    protected void onResume() {
        super.onResume();
        LiveScreen.Source s = screen.resume(demo);
        if (s == null) return;
        state.setText(screen.startText());
        h.post(tick);
        if (s == LiveScreen.Source.DEMO) {
            source.setText(LiveScreen.DEMO_SOURCE);
            if (demoLive == null) {
                demoLive = new DemoLive(185);
                demoStart = now();
            } else {
                demoLive.skipTo(now() - demoStart);
            }
            h.postDelayed(demoTick, (long) (DemoLive.STEP_S * 1000));
        } else {
            RingManager.get(this).startLive(this, spo2);
        }
    }

    /** Not in front (Home, another app, screen off): give the ring back at once, so a sync can use it (issue #187). */
    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
        h.removeCallbacks(demoTick);
        if (screen.pause() == LiveScreen.Source.RING) RingManager.get(this).stopLive(this);
    }

    /** Demo mode: the next batch of made up readings, through the same steps as the ring's (issue #185). */
    final Runnable demoTick = new Runnable() {
        @Override
        public void run() {
            DemoLive.Batch b = demoLive.next(now() - demoStart, spo2);
            onValue("temp", b.temp);
            if (b.beats.length > 0) onSeries("ibi", b.beats);
            if (b.spo2.length > 0) onSeries("spo2", b.spo2);
            h.postDelayed(this, (long) (DemoLive.STEP_S * 1000));
        }
    };

    /** The line under the status: where the readings come from; in demo mode always that they are made up. */
    void showSource(String text) {
        source.setText(demo ? LiveScreen.DEMO_SOURCE : text);
    }

    /** A big live number with its label, unit and one line saying what it is. */
    TextView tile(LinearLayout row, String label, String unit, int color, String note) {
        LinearLayout t = Ui.vbox(this);
        t.addView(Ui.caption(this, label));
        LinearLayout v = Ui.hbox(this);
        v.setGravity(Gravity.BOTTOM);
        TextView val = Ui.text(this, "--", 34, Ui.TEXT, Ui.LIGHT);
        v.addView(val);
        TextView u = Ui.text(this, " " + unit, 13, color, Ui.MEDIUM);
        u.setPadding(0, 0, 0, Ui.dp(this, 6));
        v.addView(u);
        t.addView(v);
        TextView n = Ui.text(this, note, 11, Ui.TEXT_3, Ui.REGULAR);
        n.setPadding(0, 0, Ui.dp(this, 6), Ui.dp(this, 4));
        t.addView(n);
        row.addView(t, Ui.weight(1));
        return val;
    }

    LinearLayout chartCard(LinearLayout root, String title) {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.caption(this, title));
        LinearLayout box = Ui.vbox(this);
        c.addView(box, Ui.sized(this, -1, 150));
        root.addView(c);
        return box;
    }

    static double now() {
        return System.currentTimeMillis() / 1000.0;
    }

    final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!Double.isNaN(holdStart)) {
                long s = (long) (now() - holdStart);
                holdTime.setText(String.format(Locale.US, "%d:%02d", s / 60, s % 60));
            }
            h.postDelayed(this, 250);
        }
    };

    void toggleHold() {
        if (Double.isNaN(holdStart)) {
            holdStart = now();
            holdBtn.setText("Breathe");
        } else {
            holds.add(new double[] {holdStart, now()});
            holdStart = Double.NaN;
            holdBtn.setText("Start hold");
            redraw();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        h.removeCallbacks(tick);
        h.removeCallbacks(demoTick);
        // does nothing once onPause stopped it: only the screen that owns the session stops it
        RingManager.get(this).stopLive(this);
    }

    @Override
    public void onBeat(int b, int ibi) {
        hrV.setText(String.valueOf(b));
        if (ibi == 0) {
            showSource("Showing the ring's latest stored reading while waiting for live beats");
            return;
        }
        showSource("Live from the ring");
        hrSeries.add(now(), b);
        hrv.add(ibi);
        showHrv();
        redraw();
    }

    /** The HRV tile and its line: a value only from real beat to beat intervals (issue #152). */
    void showHrv() {
        double r = hrv.rmssd();
        hrvV.setText(Double.isNaN(r) ? "--" : String.valueOf(Math.round(r)));
        hrvNote.setText(LiveHrv.note(hrv.size(), hrv.cleanPairs(), heartRates, r));
    }

    @Override
    public void onValue(String kind, double v) {
        if ("spo2".equals(kind)) {
            spo2V.setText(String.valueOf(Math.round(v)));
            spo2Series.add(now(), v);
            spo2Min = Double.isNaN(spo2Min) ? v : Math.min(spo2Min, v);
            redraw();
        } else if ("spo2_hr".equals(kind)) {
            if (hrSeries.isEmpty()) hrV.setText(String.valueOf(Math.round(v)));
        } else if ("temp".equals(kind)) {
            tempV.setText(String.format(Locale.getDefault(), "%.1f", Units.temp(v)));
        }
    }

    @Override
    public void onSeries(String kind, int[] v) {
        double t = now();
        if ("ibi".equals(kind)) {
            // a batch of stored beats: lay them out backwards from now at their own spacing
            double at = t;
            double[] times = new double[v.length];
            for (int i = v.length - 1; i >= 0; i--) {
                times[i] = at;
                at -= v[i] / 1000.0;
            }
            for (int i = 0; i < v.length; i++) {
                hrSeries.add(times[i], 60000.0 / v[i]);
                hrv.add(v[i]);
            }
            int n = Math.min(5, v.length);
            int[] last = java.util.Arrays.copyOfRange(v, v.length - n, v.length);
            java.util.Arrays.sort(last);
            hrV.setText(String.valueOf(Math.round(60000.0 / last[n / 2])));
            showHrv();
            showSource("From the ring's measurements, updated every few seconds");
        } else if ("hr".equals(kind)) {
            // always on heart rate: averages about 1.92 s apart, for the number and the chart only
            for (int i = 0; i < v.length; i++) hrSeries.add(t - (v.length - 1 - i) * app.openring.core.analysis.LiveFeed.HR_STEP_S, v[i]);
            heartRates += v.length;
            int n = Math.min(5, v.length);
            int[] last = java.util.Arrays.copyOfRange(v, v.length - n, v.length);
            java.util.Arrays.sort(last);
            hrV.setText(String.valueOf(last[n / 2]));
            showHrv();
            showSource("From the ring's heart rate readings, updated every few seconds");
        } else if ("spo2".equals(kind)) {
            for (int i = 0; i < v.length; i++) {
                double x = v[i];
                spo2Series.add(t - (v.length - 1 - i), x);
                spo2Min = Double.isNaN(spo2Min) ? x : Math.min(spo2Min, x);
            }
            spo2V.setText(String.valueOf(v[v.length - 1]));
        }
        redraw();
    }

    @Override
    public void onLiveState(String s) {
        state.setText(s);
    }

    void redraw() {
        double t = now(), from = Math.max(started, t - 300);
        if (t - from < 30) from = t - 30;
        if (hrChart == null) {
            // the cards stay empty until the first value, as before; from then on the same two charts are kept
            hrChart = new Charts.LineChart(this, hrSeries, from, t, Ui.HEART).noFill().unit(" bpm");
            hrMarked = new Marked(hrChart, from, t);
            hrBox.addView(hrMarked, Ui.sized(this, -1, 150));
            spo2Chart = new Charts.LineChart(this, spo2Series, from, t, Ui.OXY).range(80, 100).unit("%");
            spo2Marked = new Marked(spo2Chart, from, t);
            spo2Box.addView(spo2Marked, Ui.sized(this, -1, 150));
        } else {
            hrChart.data(hrSeries, from, t);
            hrMarked.range(from, t);
            spo2Chart.data(spo2Series, from, t);
            spo2Marked.range(from, t);
        }
        StringBuilder sb = new StringBuilder();
        if (!holds.isEmpty()) {
            double best = 0;
            for (double[] hd : holds) best = Math.max(best, hd[1] - hd[0]);
            sb.append(holds.size()).append(holds.size() == 1 ? " hold" : " holds").append(", longest ")
                    .append((long) best / 60).append(':').append(String.format(Locale.US, "%02d", (long) best % 60)).append(". ");
        }
        if (!Double.isNaN(spo2Min)) sb.append("Lowest blood oxygen this session ").append(Math.round(spo2Min)).append("%.");
        summary.setText(sb.toString());
    }

    /** A chart with the breath holds shaded behind it; {@link #range} moves them with the chart's window. */
    final class Marked extends LinearLayout {
        double from, to;
        final Paint p = new Paint();

        Marked(View chart, double from, double to) {
            super(LiveActivity.this);
            this.from = from;
            this.to = to;
            setWillNotDraw(false);
            p.setColor(Ui.alpha(Ui.OXY, 0.14f));
            addView(chart, new LinearLayout.LayoutParams(-1, -1));
        }

        /** The chart's new time window: the holds are drawn again for it. */
        void range(double from, double to) {
            this.from = from;
            this.to = to;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float left = Ui.dp(getContext(), 30), w = getWidth();
            List<double[]> all = new ArrayList<double[]>(holds);
            if (!Double.isNaN(holdStart)) all.add(new double[] {holdStart, now()});
            for (double[] hd : all) {
                if (hd[1] < from || hd[0] > to || to <= from) continue;
                float x0 = (float) (left + (Math.max(from, hd[0]) - from) / (to - from) * (w - left));
                float x1 = (float) (left + (Math.min(to, hd[1]) - from) / (to - from) * (w - left));
                c.drawRect(x0, 0, x1, getHeight() - Ui.dp(getContext(), 18), p);
            }
        }
    }
}
