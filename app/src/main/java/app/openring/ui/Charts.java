package app.openring.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;

import app.openring.core.analysis.TS;

/** Hand drawn chart views: score ring, hypnogram, line chart and bar chart. */
public final class Charts {
    private Charts() {}

    static String clock(double unix) {
        return clock(unix, ZoneId.systemDefault());
    }

    /** "07:42" in {@code zone}: each night shows in the zone it was slept in (issue #22). */
    static String clock(double unix, ZoneId zone) {
        ZonedDateTime z = Instant.ofEpochSecond((long) unix).atZone(zone == null ? ZoneId.systemDefault() : zone);
        return String.format(Locale.getDefault(), "%02d:%02d", z.getHour(), z.getMinute());
    }

    // ------------------------------------------------------------------- life factor bands (issue #435)

    /**
     * Draws the logged times of life factors on a chart with time on its x axis: a band in the life colour from start to end
     * (a thin line for a time without a length) between {@code top} and {@code bottom}, its name at the top. {@code x} maps a
     * moment to its x. Display only.
     */
    static void drawLife(Canvas cv, Context c, java.util.List<app.openring.core.LifeTimes.Band> bands, float top, float bottom, float left, float right,
            Paint fill, Paint label, X x) {
        // the end of the last name drawn: a name that would overlap it is left out (the touch readout names every band)
        float lastEnd = Float.NEGATIVE_INFINITY;
        for (app.openring.core.LifeTimes.Band b : bands) {
            float x0 = Math.max(left, x.at(b.start)), x1 = Math.min(right, x.at(b.stop));
            if (x1 < left || x0 > right) continue;
            if (b.hasLength && x1 - x0 >= Ui.dp(c, 2)) {
                fill.setAlpha(46);
                cv.drawRect(x0, top, x1, bottom, fill);
            } else {
                fill.setAlpha(200);
                cv.drawRect(x0 - Ui.dp(c, 0.75f), top, x0 + Ui.dp(c, 0.75f), bottom, fill);
            }
            // the name inside the band when it fits, else from its start as far as the chart allows
            float tw = label.measureText(b.name);
            float lx = Math.max(left, Math.min(right - tw, x0 + Ui.dp(c, 2)));
            if (lx < lastEnd + Ui.dp(c, 4)) continue;
            cv.drawText(b.name, lx, top + label.getTextSize(), label);
            lastEnd = lx + tw;
        }
    }

    /** "\nSauna 19:00 to 19:45" for each band at moment {@code t} (a time without a length within {@code near} s), or "". */
    static String lifeAt(java.util.List<app.openring.core.LifeTimes.Band> bands, double t, double near, ZoneId zone) {
        StringBuilder b = new StringBuilder();
        for (app.openring.core.LifeTimes.Band band : bands) if (band.holds(t, near)) b.append('\n').append(app.openring.core.LifeTimes.tip(band, zone));
        return b.toString();
    }

    /** A moment's x on a chart. */
    interface X {
        float at(double t);
    }

    static Paint lifeFill() {
        Paint p = new Paint();
        p.setColor(Ui.LIFE);
        return p;
    }

    static Paint lifeLabel(Context c) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Ui.LIFE);
        p.setTextSize(Ui.dp(c, 9.5f));
        p.setTypeface(Ui.MEDIUM);
        return p;
    }

    // ------------------------------------------------------------------- score ring

    public static final class ScoreRing extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG), lab = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private double value;
        private String label;
        private final int color;
        private final boolean big;

        public ScoreRing(Context c, double value, String label, int color, boolean big) {
            super(c);
            this.value = value;
            this.label = label;
            this.color = color;
            this.big = big;
            track.setStyle(Paint.Style.STROKE);
            track.setColor(Ui.LINE);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeCap(Paint.Cap.ROUND);
            num.setColor(Ui.TEXT);
            num.setTypeface(Ui.LIGHT);
            num.setTextAlign(Paint.Align.CENTER);
            lab.setColor(Ui.TEXT_2);
            lab.setTypeface(Ui.MEDIUM);
            lab.setTextAlign(Paint.Align.CENTER);
            lab.setLetterSpacing(0.06f);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float size = Math.min(w, h);
            float stroke = size * (big ? 0.06f : 0.085f);
            track.setStrokeWidth(stroke);
            arc.setStrokeWidth(stroke);
            float pad = stroke / 2 + 2;
            oval.set((w - size) / 2 + pad, (h - size) / 2 + pad, (w + size) / 2 - pad, (h + size) / 2 - pad);
            cv.drawArc(oval, 135, 270, false, track);
            if (!Double.isNaN(value) && value >= 0) {
                arc.setShader(new LinearGradient(oval.left, oval.bottom, oval.right, oval.top, Ui.alpha(color, 0.55f), color, Shader.TileMode.CLAMP));
                cv.drawArc(oval, 135, (float) (270 * Math.min(1, value / 100.0)), false, arc);
            }
            num.setTextSize(size * (big ? 0.30f : 0.32f));
            String t = Double.isNaN(value) || value < 0 ? "--" : String.valueOf(Math.round(value));
            cv.drawText(t, w / 2, h / 2 + num.getTextSize() * 0.33f, num);
            if (label != null) {
                lab.setTextSize(size * (big ? 0.075f : 0.105f));
                cv.drawText(label.toUpperCase(Locale.getDefault()), w / 2, (h + size) / 2 - pad - stroke * 0.2f, lab);
            }
        }
    }

    // ------------------------------------------------------------------ touch readout

    /**
     * A chart you can touch: tap or slide sideways to read the value at that moment. Vertical
     * swipes still scroll the page; the readout stays until the next tap on the same spot.
     */
    public abstract static class Scrub extends View {
        protected float scrubX = Float.NaN;
        private float downX, downY;
        private boolean dragging;
        private final int slop;
        private final Paint tipBg = new Paint(Paint.ANTI_ALIAS_FLAG), tipTxt = new Paint(Paint.ANTI_ALIAS_FLAG), cursor = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF tipR = new RectF();

        Scrub(Context c) {
            super(c);
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            tipBg.setColor(Ui.BG);
            tipTxt.setColor(Ui.TEXT);
            tipTxt.setTextSize(Ui.dp(c, 11.5f));
            tipTxt.setTypeface(Ui.MEDIUM);
            cursor.setColor(Ui.alpha(Ui.TEXT, 0.55f));
            cursor.setStrokeWidth(Ui.dp(c, 1));
        }

        /** A disabled chart (an old result shown faded while a new one loads) hides its readout and ignores touch. */
        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            if (!enabled && !Float.isNaN(scrubX)) {
                scrubX = Float.NaN;
                invalidate();
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            // View calls onTouchEvent even when disabled, so check here (issue #93)
            if (!isEnabled()) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging) {
                        float dx = Math.abs(e.getX() - downX), dy = Math.abs(e.getY() - downY);
                        if (dx > slop && dx > dy) {
                            dragging = true;
                            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        } else if (dy > slop) {
                            return false;
                        }
                    }
                    if (dragging) {
                        scrubX = e.getX();
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!dragging) {
                        boolean same = !Float.isNaN(scrubX) && Math.abs(scrubX - e.getX()) < slop * 2;
                        scrubX = same ? Float.NaN : e.getX();
                        invalidate();
                        performClick();
                    }
                    dragging = false;
                    return true;
                default:
                    dragging = false;
                    return true;
            }
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        /**
         * Vertical cursor at {@code x} from {@code top} to {@code bottom} with a label bubble on top (a line break gives two
         * lines; a line wider than the chart breaks at its last space that fits, issue #380, so no readout is cut off).
         */
        protected void drawTip(Canvas cv, float x, float top, float bottom, String text) {
            cv.drawLine(x, top, x, bottom, cursor);
            float pad = Ui.dp(getContext(), 6);
            String[] lines = wrap(text.split("\n"), getWidth() - pad * 2);
            float tw = 0;
            for (String l : lines) tw = Math.max(tw, tipTxt.measureText(l));
            float lh = tipTxt.getTextSize() * 1.25f;
            float bw = tw + pad * 2, bh = tipHeight(lines.length);
            float left = Math.max(0, Math.min(getWidth() - bw, x - bw / 2));
            tipR.set(left, 0, left + bw, bh);
            float r = Math.min(bh / 2, (tipTxt.getTextSize() + pad * 1.4f) / 2);
            cv.drawRoundRect(tipR, r, r, tipBg);
            float y = (tipTxt.getTextSize() + pad * 1.4f) / 2 + tipTxt.getTextSize() * 0.36f;
            for (String l : lines) {
                cv.drawText(l, left + pad, y, tipTxt);
                y += lh;
            }
        }

        /** The height of {@link #drawTip}'s bubble with {@code lines} lines. */
        private float tipHeight(int lines) {
            float pad = Ui.dp(getContext(), 6);
            return tipTxt.getTextSize() + pad * 1.4f + (lines - 1) * tipTxt.getTextSize() * 1.25f;
        }

        /** Px the readout room of a strip took on beyond its laid out height ({@link #roomFor}), 0 at rest. */
        private float grown;

        /**
         * For the strips whose readout sits in the {@code room} px above their marks (review of #482: a long readout covered
         * them): true when the bubble of {@code text}, wrapped as {@link #drawTip} wraps it, fits there with a small gap. Else
         * the view asks for that much more height (the marks keep theirs at the bottom, the room above them grows) and returns
         * false: the caller skips the bubble in this frame and the next, taller one draws it. {@code text} null: the readout
         * is gone and the view goes back to its own height. A display matter only, the values read stay the same.
         */
        protected boolean roomFor(String text, float room) {
            float want = 0, need = 0;
            if (text != null) {
                float pad = Ui.dp(getContext(), 6);
                need = tipHeight(wrap(text.split("\n"), getWidth() - pad * 2).length) + Ui.dp(getContext(), 2);
                want = need > room ? grown + need - room : grown;
            }
            if (want != grown) {
                grown = want;
                // never while drawing: the new height comes with the next layout
                post(new Runnable() {
                    @Override
                    public void run() {
                        requestLayout();
                        invalidate();
                    }
                });
            }
            return text == null || need <= room;
        }

        /** The laid out height plus what the readout took on ({@link #roomFor}); 0 extra for every other chart. */
        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            if (grown > 0) setMeasuredDimension(getMeasuredWidth(), getMeasuredHeight() + (int) Math.ceil(grown));
        }

        /** {@code lines} with each line wider than {@code max} broken at its last space that fits (a word wider stays whole). */
        private String[] wrap(String[] lines, float max) {
            if (!(max > 0)) return lines;
            java.util.List<String> out = new java.util.ArrayList<String>();
            for (String l : lines) {
                String rest = l;
                while (tipTxt.measureText(rest) > max) {
                    int cut = -1;
                    for (int i = rest.indexOf(' '); i > 0; i = rest.indexOf(' ', i + 1)) {
                        if (tipTxt.measureText(rest, 0, i) <= max) cut = i;
                        else break;
                    }
                    if (cut <= 0) break;
                    out.add(rest.substring(0, cut));
                    rest = rest.substring(cut + 1);
                }
                out.add(rest);
            }
            return out.toArray(new String[0]);
        }
    }

    // --------------------------------------------------------------------- hypnogram

    public static final class Hypnogram extends Scrub {
        private final int[] stages;
        private final double start, end;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint();
        private final RectF r = new RectF();
        private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private double markAt = Double.NaN;

        private ZoneId zone = ZoneId.systemDefault();
        /** The watch's heart rate readings {time, bpm} in a band under the stages, or null (the owner's wish of 11 November). */
        private java.util.List<long[]> heart;
        private final Paint hrLine = new Paint(Paint.ANTI_ALIAS_FLAG), hrDot = new Paint(Paint.ANTI_ALIAS_FLAG);

        /**
         * Draws {@code points} ({time, bpm}, oldest first) as a heart rate line under the stages, on the same time axis; touching
         * names the nearest reading too. Two readings further apart than {@link #HEART_JOIN_S} are not joined: the watch
         * measures only now and then, and a line across a long gap would show values nobody measured.
         */
        public Hypnogram heart(java.util.List<long[]> points) {
            heartDense = false;
            heart = points == null || points.isEmpty() ? null : points;
            setContentDescription(heart == null ? null : "Sleep stages and heart rate through the night, touch to read them");
            return this;
        }

        /** The heart rate band holds a dense line (the ring's, every few minutes): dots only for readings that stand alone. */
        private boolean heartDense;

        /**
         * As {@link #heart} for a dense line such as the ring's heart rate of its night (issue #505, phase 1b2, review of #568):
         * joined as there, but a dot only where a reading stands alone, so the line does not become a row of dots.
         */
        public Hypnogram heartLine(java.util.List<long[]> points) {
            heart(points);
            heartDense = true;
            return this;
        }

        /** Readings at most this far apart are joined by a line; a reading counts for a touch this far away (the watch's reach). */
        static final long HEART_JOIN_S = 2 * app.openring.core.MainDevice.WATCH_REACH_S, HEART_NEAR_S = app.openring.core.MainDevice.WATCH_REACH_S;

        /** The reading nearest to {@code t} within {@link #HEART_NEAR_S}, or null. */
        static long[] nearest(java.util.List<long[]> pts, double t) {
            long[] best = null;
            for (long[] p : pts) if (Math.abs(p[0] - t) <= HEART_NEAR_S && (best == null || Math.abs(p[0] - t) < Math.abs(best[0] - t))) best = p;
            return best;
        }

        /** Logged times of life factors that reach into the night (issue #435): bands with their names, read by touch. */
        private java.util.List<app.openring.core.LifeTimes.Band> life = java.util.Collections.emptyList();
        private Paint lifeFill, lifeLabel;

        public Hypnogram life(java.util.List<app.openring.core.LifeTimes.Band> bands) {
            if (bands != null) life = bands;
            lifeFill = lifeFill();
            lifeLabel = lifeLabel(getContext());
            return this;
        }

        /** A thin orange line where the clocks changed during the night (issue #22). */
        public Hypnogram clockChange(double at) {
            markAt = at;
            return this;
        }

        /** The zone the night's times are shown in (issue #22). */
        public Hypnogram zone(ZoneId z) {
            if (z != null) zone = z;
            return this;
        }

        /** Night times rounded to the nearest minute, as the timeline shows them (issue #138). */
        private String clock(double t) {
            return app.openring.core.analysis.WakeUps.clock(t, zone);
        }

        public Hypnogram(Context c, int[] stages, double start, double end) {
            super(c);
            this.stages = stages;
            this.start = start;
            this.end = end;
            txt.setColor(Ui.TEXT_3);
            txt.setTextSize(Ui.dp(c, 10));
            txt.setTypeface(Ui.REGULAR);
            grid.setColor(Ui.LINE);
            grid.setStrokeWidth(1);
            mark.setColor(Ui.ACTIVE);
            mark.setStrokeWidth(Ui.dp(c, 1.5f));
            hrLine.setColor(Ui.HEART);
            hrLine.setStrokeWidth(Ui.dp(c, 1.5f));
            hrDot.setColor(Ui.HEART);
        }

        private boolean lightRem;

        /**
         * A watch that does not tell REM from light sleep (owner's report of 13 November): three rows, Awake, "Light and REM" (one
         * colour) and Deep, no empty REM row.
         */
        public Hypnogram lightRem(boolean on) {
            lightRem = on;
            return this;
        }

        private int lv(int s) {
            if (!lightRem) return level(s);
            return s == 4 ? 0 : s == 3 || s == 2 ? 1 : s == 1 ? 2 : -1;
        }

        private String nameOf(int s) {
            return lightRem && (s == 2 || s == 3) ? "Light and REM" : name(s);
        }

        private int colorOf(int s) {
            return lightRem && s == 3 ? Ui.STAGE_LIGHT : color(s);
        }

        static int level(int s) {
            switch (s) {
                case 4: return 0;
                case 3: return 1;
                case 2: return 2;
                case 1: return 3;
                default: return -1;
            }
        }

        static String name(int s) {
            switch (s) {
                case 4: return "Awake";
                case 3: return "REM";
                case 2: return "Light";
                case 1: return "Deep";
                default: return "No data";
            }
        }

        static int color(int s) {
            switch (s) {
                case 4: return Ui.STAGE_AWAKE;
                case 3: return Ui.STAGE_REM;
                case 2: return Ui.STAGE_LIGHT;
                case 1: return Ui.STAGE_DEEP;
                default: return Ui.LINE;
            }
        }

        // ---- Both (issue #505, phase 1b2): the ring's stage rows above the watch's, on one time axis over both nights ----
        private app.openring.core.BothStages.Row rowA, rowB;
        private double axFrom = Double.NaN, axTo = Double.NaN;
        /** Times left out of the first row's device (the ring's, issue #254): its readout says "left out" there. */
        private app.openring.core.analysis.LeftOut leftA;
        /** Both on the watch's page: the heart rate of each device in the band under the rows (ring first), else null. */
        private app.openring.core.analysis.TS heartTsA, heartTsB;
        private java.util.List<long[]> heartA, heartB;

        /**
         * Draws two stage rows, {@code a} above {@code b}, each night as stored at its own times on the axis {@code from} to
         * {@code to} (nothing stitched or smoothed); touch reads the stage of each at that minute ({@code core/BothStages.tip}).
         * The chart's own stages and times (the constructor's) are not drawn in this mode.
         */
        public Hypnogram both(app.openring.core.BothStages.Row a, app.openring.core.BothStages.Row b, double from, double to) {
            rowA = a;
            rowB = b;
            axFrom = from;
            axTo = to;
            setContentDescription("Sleep stages of the ring and the watch through the night, touch to read both");
            return this;
        }

        /** Times left out because someone else wore the ring (issue #254), each {start, stop}: the ring's row reads "left out" there. */
        public Hypnogram leftOut(java.util.List<double[]> rows) {
            leftA = rows == null || rows.isEmpty() ? null : app.openring.core.analysis.LeftOut.of(rows);
            return this;
        }

        /** With {@link #both} on the watch's page: the ring's heart rate ({@code a}, violet) and the watch's ({@code b}, blue) in a band under the rows. */
        public Hypnogram hearts(app.openring.core.analysis.TS a, app.openring.core.analysis.TS b) {
            heartTsA = a == null ? new app.openring.core.analysis.TS() : a;
            heartTsB = b == null ? new app.openring.core.analysis.TS() : b;
            heartA = app.openring.core.BothStages.points(heartTsA);
            heartB = app.openring.core.BothStages.points(heartTsB);
            setContentDescription("Sleep stages and heart rate of the ring and the watch through the night, touch to read both");
            return this;
        }

        private static int lvOf(int s, boolean lightRem) {
            if (!lightRem) return level(s);
            return s == 4 ? 0 : s == 3 || s == 2 ? 1 : s == 1 ? 2 : -1;
        }

        private float axX(double t, float labelW, float w) {
            return labelW + (float) ((t - axFrom) / (axTo - axFrom)) * (w - labelW);
        }

        /** One device's stage rows from {@code top}, {@code rowH} each, its name above them in its colour. */
        private void drawRows(Canvas cv, app.openring.core.BothStages.Row row, float top, float rowH, float labelW, float w) {
            Paint head = new Paint(txt);
            head.setColor(BothViews.color(row.device));
            head.setTypeface(Ui.MEDIUM);
            cv.drawText(app.openring.core.MainDevice.label(row.device), 0, top - Ui.dp(getContext(), 3), head);
            int rows = row.lightRem ? 3 : 4;
            String[] names = row.lightRem ? new String[] {"Awake", "Light", "Deep"} : new String[] {"Awake", "REM", "Light", "Deep"};
            cv.drawLine(labelW, top, w, top, grid);
            for (int i = 0; i < rows; i++) {
                if (row.lightRem && i == 1) {
                    cv.drawText("Light and", 0, top + rowH * i + rowH * 0.45f, txt);
                    cv.drawText("REM", 0, top + rowH * i + rowH * 0.45f + txt.getTextSize() * 1.1f, txt);
                } else {
                    cv.drawText(names[i], 0, top + rowH * i + rowH * 0.62f, txt);
                }
                cv.drawLine(labelW, top + rowH * (i + 1), w, top + rowH * (i + 1), grid);
            }
            int n = row.stages.length;
            if (n == 0 || !(row.end > row.start)) return;
            double ep = (row.end - row.start) / n;
            float rad = Math.min(rowH * 0.25f, Ui.dp(getContext(), 3));
            Paint link = new Paint(Paint.ANTI_ALIAS_FLAG);
            link.setStrokeWidth(Ui.dp(getContext(), 1.2f));
            link.setColor(Ui.alpha(Ui.TEXT_2, 0.45f));
            int prevLevel = -1;
            for (int k = 0; k < n; k++) {
                int lv = lvOf(row.stages[k], row.lightRem);
                if (lv >= 0 && prevLevel >= 0 && lv != prevLevel) {
                    float x = axX(row.start + k * ep, labelW, w);
                    cv.drawLine(x, top + rowH * prevLevel + rowH * 0.5f, x, top + rowH * lv + rowH * 0.5f, link);
                }
                if (lv >= 0) prevLevel = lv;
            }
            int i = 0;
            while (i < n) {
                int s = row.stages[i];
                int j = i;
                while (j < n && row.stages[j] == s) j++;
                int lv = lvOf(s, row.lightRem);
                if (lv >= 0) {
                    p.setColor(row.lightRem && s == 3 ? Ui.STAGE_LIGHT : color(s));
                    r.set(axX(row.start + i * ep, labelW, w), top + rowH * lv + rowH * 0.18f, axX(row.start + j * ep, labelW, w), top + rowH * lv + rowH * 0.82f);
                    cv.drawRoundRect(r, rad, rad, p);
                }
                i = j;
            }
        }

        /** Both with two rows: the ring's above the watch's, the heart rate band under them on the watch's page, one time axis. */
        private void drawBoth(Canvas cv) {
            Context c = getContext();
            float w = getWidth(), h = getHeight();
            float labelW = Ui.dp(c, 44);
            float axisBottom = h - Ui.dp(c, 18);
            boolean withHr = heartA != null && heartB != null;
            float stagesBottom = withHr ? axisBottom * 0.72f : axisBottom;
            float head = Ui.dp(c, 14), between = Ui.dp(c, 8);
            int rowsA = rowA.lightRem ? 3 : 4, rowsB = rowB.lightRem ? 3 : 4;
            float rowH = Math.max(1, (stagesBottom - 2 * head - between) / (rowsA + rowsB));
            float topA = head, topB = head + rowsA * rowH + between + head;
            boolean axis = axTo > axFrom;
            if (axis && !life.isEmpty()) {
                final float lw = labelW, ww = w;
                drawLife(cv, c, life, 0, axisBottom, labelW, w, lifeFill, lifeLabel, new X() {
                    @Override
                    public float at(double t) {
                        return axX(t, lw, ww);
                    }
                });
            }
            if (axis) {
                drawRows(cv, rowA, topA, rowH, labelW, w);
                drawRows(cv, rowB, topB, rowH, labelW, w);
                if (!Double.isNaN(markAt) && markAt > axFrom && markAt < axTo) {
                    float x = axX(markAt, labelW, w);
                    cv.drawLine(x, 0, x, axisBottom, mark);
                }
                if (withHr) drawHearts(cv, labelW, w, stagesBottom + Ui.dp(c, 12), axisBottom - Ui.dp(c, 4));
                if (!Float.isNaN(scrubX)) {
                    double t = axFrom + Math.max(0, Math.min(1, (scrubX - labelW) / (w - labelW))) * (axTo - axFrom);
                    // the time rounded to the minute once, in core, and the clock and both stages read that minute (review of #568)
                    String label = app.openring.core.BothStages.tip(zone, rowA, leftA, rowB, t);
                    if (withHr) label += "\n" + app.openring.core.BothStages.heartTip(heartTsA, leftA, heartTsB, t);
                    if (!life.isEmpty()) label += lifeAt(life, t, (axTo - axFrom) / Math.max(1, w - labelW) * Ui.dp(c, 6), zone);
                    drawTip(cv, Math.max(labelW, Math.min(w, scrubX)), Ui.dp(c, 20), axisBottom, label);
                }
            }
            txt.setTextAlign(Paint.Align.LEFT);
            cv.drawText(clock(axFrom), labelW, h - Ui.dp(c, 3), txt);
            txt.setTextAlign(Paint.Align.RIGHT);
            cv.drawText(clock(axTo), w, h - Ui.dp(c, 3), txt);
            txt.setTextAlign(Paint.Align.CENTER);
            cv.drawText(clock((axFrom + axTo) / 2), labelW + (w - labelW) / 2, h - Ui.dp(c, 3), txt);
            txt.setTextAlign(Paint.Align.LEFT);
        }

        /** The band of {@link #hearts} from {@code top} to {@code bot}: each device in its colour, lines only across short gaps. */
        private void drawHearts(Canvas cv, float labelW, float w, float top, float bot) {
            long lo = Long.MAX_VALUE, hi = Long.MIN_VALUE;
            for (java.util.List<long[]> pts : java.util.Arrays.asList(heartA, heartB)) {
                for (long[] q : pts) {
                    lo = Math.min(lo, q[1]);
                    hi = Math.max(hi, q[1]);
                }
            }
            if (lo > hi) return;
            long span = Math.max(10, hi - lo);
            double mid = (hi + lo) / 2.0;
            double vlo = mid - span / 2.0, vhi = mid + span / 2.0;
            cv.drawText(hi + " bpm", 0, top + Ui.dp(getContext(), 8), txt);
            cv.drawText(String.valueOf(lo), 0, bot, txt);
            cv.drawLine(labelW, bot, w, bot, grid);
            float rad = Ui.dp(getContext(), 2);
            int[] devices = {app.openring.core.MainDevice.RING, app.openring.core.MainDevice.WATCH};
            java.util.List<java.util.List<long[]>> all = java.util.Arrays.asList(heartA, heartB);
            for (int d = 0; d < 2; d++) {
                java.util.List<long[]> pts = all.get(d);
                Paint ln = new Paint(Paint.ANTI_ALIAS_FLAG), dt = new Paint(Paint.ANTI_ALIAS_FLAG);
                ln.setColor(BothViews.color(devices[d]));
                ln.setStrokeWidth(Ui.dp(getContext(), 1.5f));
                dt.setColor(BothViews.color(devices[d]));
                for (int i = 0; i < pts.size(); i++) {
                    long[] q = pts.get(i);
                    if (q[0] < axFrom || q[0] > axTo) continue;
                    float x = axX(q[0], labelW, w);
                    float y = bot - (float) ((q[1] - vlo) / (vhi - vlo)) * (bot - top);
                    boolean joinPrev = i > 0 && q[0] - pts.get(i - 1)[0] <= HEART_JOIN_S && pts.get(i - 1)[0] >= axFrom;
                    if (joinPrev) {
                        long[] pq = pts.get(i - 1);
                        cv.drawLine(axX(pq[0], labelW, w), bot - (float) ((pq[1] - vlo) / (vhi - vlo)) * (bot - top), x, y, ln);
                    }
                    boolean joinNext = i + 1 < pts.size() && pts.get(i + 1)[0] - q[0] <= HEART_JOIN_S;
                    // the watch's readings as dots (as on its own chart), the ring's line only where a reading stands alone
                    if (devices[d] == app.openring.core.MainDevice.WATCH || !joinPrev && !joinNext) cv.drawCircle(x, y, rad, dt);
                }
            }
        }

        @Override
        protected void onDraw(Canvas cv) {
            if (rowA != null && rowB != null) {
                drawBoth(cv);
                return;
            }
            float w = getWidth(), h = getHeight();
            float labelW = Ui.dp(getContext(), 44);
            float bottom = h - Ui.dp(getContext(), 18);
            float axisBottom = bottom;
            // with heart rate: the stages above, the heart rate band below, one time axis
            if (heart != null) bottom = axisBottom * 0.62f;
            int rows = lightRem ? 3 : 4;
            float rowH = bottom / rows;
            String[] names = lightRem ? new String[] {"Awake", "Light", "Deep"} : new String[] {"Awake", "REM", "Light", "Deep"};
            for (int i = 0; i < rows; i++) {
                if (lightRem && i == 1) {
                    // "Light and REM" in two lines, it does not fit the label column in one
                    cv.drawText("Light and", 0, rowH * i + rowH * 0.45f, txt);
                    cv.drawText("REM", 0, rowH * i + rowH * 0.45f + txt.getTextSize() * 1.1f, txt);
                } else {
                    cv.drawText(names[i], 0, rowH * i + rowH * 0.62f, txt);
                }
                cv.drawLine(labelW, rowH * (i + 1), w, rowH * (i + 1), grid);
            }
            int n = stages.length;
            if (n == 0) return;
            if (!life.isEmpty() && end > start) {
                final float lw = labelW, ww = w;
                drawLife(cv, getContext(), life, 0, axisBottom, labelW, w, lifeFill, lifeLabel, new X() {
                    @Override
                    public float at(double t) {
                        return lw + (float) ((t - start) / (end - start)) * (ww - lw);
                    }
                });
            }
            float cw = (w - labelW) / n;
            float rad = Math.min(rowH * 0.25f, Ui.dp(getContext(), 3));
            // depth line: joins each stage to the next, so the night reads as one descent and climb
            Paint link = new Paint(Paint.ANTI_ALIAS_FLAG);
            link.setStrokeWidth(Ui.dp(getContext(), 1.2f));
            link.setColor(Ui.alpha(Ui.TEXT_2, 0.45f));
            int prevLevel = -1;
            for (int k = 0; k < n; k++) {
                int lv = lv(stages[k]);
                if (lv >= 0 && prevLevel >= 0 && lv != prevLevel) {
                    float x = labelW + k * cw;
                    cv.drawLine(x, rowH * prevLevel + rowH * 0.5f, x, rowH * lv + rowH * 0.5f, link);
                }
                if (lv >= 0) prevLevel = lv;
            }
            int i = 0;
            while (i < n) {
                int s = stages[i];
                int j = i;
                while (j < n && stages[j] == s) j++;
                int lv = lv(s);
                if (lv >= 0) {
                    p.setColor(colorOf(s));
                    r.set(labelW + i * cw, rowH * lv + rowH * 0.18f, labelW + j * cw, rowH * lv + rowH * 0.82f);
                    cv.drawRoundRect(r, rad, rad, p);
                }
                i = j;
            }
            if (!Double.isNaN(markAt) && markAt > start && markAt < end) {
                float x = labelW + (float) ((markAt - start) / (end - start)) * (w - labelW);
                cv.drawLine(x, 0, x, axisBottom, mark);
            }
            if (heart != null) drawHeart(cv, labelW, w, bottom + Ui.dp(getContext(), 12), axisBottom - Ui.dp(getContext(), 4));
            if (!Float.isNaN(scrubX)) {
                int k = (int) Math.max(0, Math.min(n - 1, Math.floor((scrubX - labelW) / cw)));
                int a = k, b = k + 1;
                while (a > 0 && (stages[a - 1] == stages[k] || lightRem && lv(stages[a - 1]) == 1 && lv(stages[k]) == 1)) a--;
                while (b < n && (stages[b] == stages[k] || lightRem && lv(stages[b]) == 1 && lv(stages[k]) == 1)) b++;
                double ep = (end - start) / n;
                double ta = start + a * ep, tb = start + b * ep;
                // in the hour that happens twice when the clocks go back, "(first time)" or "(second time)" (issue #97)
                String label = app.openring.core.analysis.ClockChange.roundedStageTip(zone, start + (k + 0.5) * ep, nameOf(stages[k]), ta, tb);
                if (heart != null) {
                    long[] near = nearest(heart, start + (k + 0.5) * ep);
                    label += near == null ? "\nNo heart rate reading near this time" : "\nHeart rate " + near[1] + " bpm at " + clock(near[0]);
                }
                if (!life.isEmpty()) label += lifeAt(life, start + (k + 0.5) * ep, Math.max(ep, (end - start) / Math.max(1, w - labelW) * Ui.dp(getContext(), 6)), zone);
                drawTip(cv, labelW + (k + 0.5f) * cw, Ui.dp(getContext(), 20), axisBottom, label);
            }
            // time axis
            txt.setTextAlign(Paint.Align.LEFT);
            cv.drawText(clock(start), labelW, h - Ui.dp(getContext(), 3), txt);
            txt.setTextAlign(Paint.Align.RIGHT);
            cv.drawText(clock(end), w, h - Ui.dp(getContext(), 3), txt);
            txt.setTextAlign(Paint.Align.CENTER);
            cv.drawText(clock((start + end) / 2), labelW + (w - labelW) / 2, h - Ui.dp(getContext(), 3), txt);
            txt.setTextAlign(Paint.Align.LEFT);
        }

        /** The heart rate band from {@code top} to {@code bot}: dots for the readings, lines only across short gaps. */
        private void drawHeart(Canvas cv, float labelW, float w, float top, float bot) {
            long lo = Long.MAX_VALUE, hi = Long.MIN_VALUE;
            for (long[] p : heart) {
                lo = Math.min(lo, p[1]);
                hi = Math.max(hi, p[1]);
            }
            long span = Math.max(10, hi - lo);
            double mid = (hi + lo) / 2.0;
            double vlo = mid - span / 2.0, vhi = mid + span / 2.0;
            cv.drawText(hi + " bpm", 0, top + Ui.dp(getContext(), 8), txt);
            cv.drawText(String.valueOf(lo), 0, bot, txt);
            cv.drawLine(labelW, bot, w, bot, grid);
            float rad = Ui.dp(getContext(), 2);
            float px = Float.NaN, py = Float.NaN;
            long pt = 0;
            for (int i = 0; i < heart.size(); i++) {
                long[] p = heart.get(i);
                float x = labelW + (float) ((p[0] - start) / (end - start)) * (w - labelW);
                float y = bot - (float) ((p[1] - vlo) / (vhi - vlo)) * (bot - top);
                boolean joinPrev = !Float.isNaN(px) && p[0] - pt <= HEART_JOIN_S;
                if (joinPrev) cv.drawLine(px, py, x, y, hrLine);
                boolean joinNext = i + 1 < heart.size() && heart.get(i + 1)[0] - p[0] <= HEART_JOIN_S;
                // every reading of the watch gets its dot (today's chart); a dense line only where a reading stands alone
                if (!heartDense || !joinPrev && !joinNext) cv.drawCircle(x, y, rad, hrDot);
                px = x;
                py = y;
                pt = p[0];
            }
        }
    }

    // ------------------------------------------------------------------- strip chart

    /** Height of the bars of {@link Strip} and the marks of {@link SoundStrip}, at their bottom; the readout goes above. */
    static final float STRIP_BARS_DP = 24;
    /** Width of the label column of the night's charts, so their times line up with the stages. */
    static final float NIGHT_LABEL_DP = 44;

    /**
     * A thin intensity strip (the movement through the night): taller and stronger = more. Readable by touch (code health of
     * issue #380): the bar under the finger with its time and value ({@link app.openring.core.NightStrip#movementTip}). The
     * bars take the series' own step ({@link app.openring.core.NightStrip#step}).
     */
    public static final class Strip extends Scrub {
        private final TS series;
        private final double from, to;
        private final int color;
        private final double[] times;
        private final double step;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ZoneId zone = ZoneId.systemDefault();

        public Strip(Context c, TS series, double from, double to, int color) {
            super(c);
            this.series = series.sort();
            this.from = from;
            this.to = to;
            this.color = color;
            times = new double[this.series.size()];
            for (int i = 0; i < times.length; i++) times[i] = this.series.t(i);
            step = app.openring.core.NightStrip.step(times);
            setContentDescription("Movement through the night, touch to read it");
        }

        /** The zone the night's times are shown in (issue #22). */
        public Strip zone(ZoneId z) {
            if (z != null) zone = z;
            return this;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float left = Ui.dp(getContext(), NIGHT_LABEL_DP);
            float barsH = Math.min(h, Ui.dp(getContext(), STRIP_BARS_DP));
            p.setColor(Ui.LINE);
            cv.drawRect(left, h - 1, w, h, p);
            double max = 1;
            for (int i = 0; i < series.size(); i++) max = Math.max(max, series.v(i));
            float bw = Math.max(1.5f, (float) ((w - left) * step / Math.max(1, to - from)) - 1);
            for (int i = 0; i < series.size(); i++) {
                double v = series.v(i);
                if (v <= 0 || Double.isNaN(v)) continue;
                float x = (float) (left + (series.t(i) - from) / (to - from) * (w - left));
                float bh = (float) (Math.min(1, v / max) * (barsH - 2));
                p.setColor(Ui.alpha(color, (float) (0.35 + 0.65 * Math.min(1, v / max))));
                cv.drawRect(x - bw / 2, h - 1 - bh, x + bw / 2, h - 1, p);
            }
            if (!Float.isNaN(scrubX) && to > from && w > left) {
                float sx = Math.max(left, Math.min(w, scrubX));
                double t = from + (sx - left) / (w - left) * (to - from);
                int k = app.openring.core.NightStrip.nearest(times, t, step);
                String tip = k < 0 ? app.openring.core.NightStrip.noReading(t, zone)
                        : app.openring.core.NightStrip.movementTip(times[k], step, series.v(k), zone, Locale.getDefault());
                float x = k < 0 ? sx : (float) (left + (times[k] - from) / (to - from) * (w - left));
                // the readout only above the bars: a wrapped one makes the strip taller instead of covering them (review of #482)
                if (roomFor(tip, h - barsH)) drawTip(cv, x, h - barsH, h, tip);
            } else {
                roomFor(null, 0);
            }
        }
    }

    // ------------------------------------------------------------------- sleep sounds strip

    /**
     * The Sounds strip under the night's stages (issue #380, phase 1c): the marks of the sounds the phone kept on the stages'
     * time axis (the sleep window, the same label column), the time it listened as a line along the bottom and the times it did
     * not as shaded bands. Touch reads the marks within {@link app.openring.core.SoundMarks#REACH_DP} of the finger, else what
     * the phone did at that moment ({@link app.openring.core.SoundMarks#tip}); the marks read are handed to {@link #onPick}, so
     * the card can show them with Play. Marks outside the window are not drawn (the card says how many).
     */
    public static final class SoundStrip extends Scrub {
        /** Told the marks a touch reads (empty when the readout goes). */
        public interface OnPick {
            void picked(java.util.List<app.openring.core.SleepSounds.Mark> marks);
        }

        private final java.util.List<app.openring.core.SleepSounds.Mark> marks;
        private final java.util.List<app.openring.core.SoundMarks.Gap> gaps;
        private final double from, to, listenStart, listenStop;
        private final String ended;
        private ZoneId zone = ZoneId.systemDefault();
        private OnPick onPick;
        private java.util.List<app.openring.core.SleepSounds.Mark> picked = new java.util.ArrayList<app.openring.core.SleepSounds.Mark>();
        /** The screen test's touch (extra sounds_mark, demo mode only): opens touched on the first snoring stretch. */
        private boolean touchSnore;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        /**
         * @param from the sleep window's start (the stages' axis), unix seconds
         * @param to its end
         * @param listenStart when the phone started listening
         * @param listenStop when it was last known to listen, NaN when unknown
         * @param ended why it stopped, null while it runs
         */
        public SoundStrip(Context c, java.util.List<app.openring.core.SleepSounds.Mark> marks, java.util.List<app.openring.core.SoundMarks.Gap> gaps,
                double from, double to, double listenStart, double listenStop, String ended) {
            super(c);
            this.marks = marks;
            this.gaps = gaps;
            this.from = from;
            this.to = to;
            this.listenStart = listenStart;
            this.listenStop = listenStop;
            this.ended = ended;
            label.setColor(Ui.TEXT_3);
            label.setTextSize(Ui.dp(c, 10));
            label.setTypeface(Ui.REGULAR);
            setContentDescription("Sleep sounds through the night, touch to read them");
        }

        /** The zone the night's times are shown in (issue #22). */
        public SoundStrip zone(ZoneId z) {
            if (z != null) zone = z;
            return this;
        }

        public SoundStrip onPick(OnPick l) {
            onPick = l;
            return this;
        }

        public SoundStrip touchSnore(boolean on) {
            touchSnore = on;
            return this;
        }

        private float x(double t, float left, float w) {
            return left + (float) (app.openring.core.NightStrip.frac(t, from, to) * (w - left));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            Context c = getContext();
            float left = Ui.dp(c, NIGHT_LABEL_DP);
            float marksH = Math.min(h, Ui.dp(c, STRIP_BARS_DP));
            float top = h - marksH;
            cv.drawText(app.openring.core.SoundMarks.LABEL, 0, top + marksH * 0.62f, label);
            if (!(to > from) || w <= left) return;
            // listening: a line along the bottom from start to stop, broken where a gap is
            float line = Ui.dp(c, 2);
            p.setColor(Ui.alpha(Ui.TEMP, 0.4f));
            for (double[] span : app.openring.core.SoundMarks.listening(listenStart, listenStop, gaps, from, to)) {
                cv.drawRect(x(span[0], left, w), h - line, x(span[1], left, w), h, p);
            }
            // not listening: shaded bands
            p.setColor(Ui.alpha(Ui.WARN, 0.18f));
            for (app.openring.core.SoundMarks.Gap g : gaps) {
                if (g.stop < from || g.start > to) continue;
                float x0 = x(Math.max(from, g.start), left, w), x1 = Math.max(x0 + Ui.dp(c, 1), x(Math.min(to, g.stop), left, w));
                cv.drawRect(x0, top, x1, h, p);
            }
            float tick = Ui.dp(c, 2), dot = Ui.dp(c, 3) / 2f;
            for (app.openring.core.SleepSounds.Mark m : marks) {
                if (Math.max(m.start, m.stop) < from || m.start > to) continue;
                boolean sel = picked.contains(m);
                float a = m.sound ? 1f : 0.4f;
                float x0 = x(Math.max(from, m.start), left, w);
                if (app.openring.core.analysis.SoundDetector.SNORE.equals(m.kind)) {
                    float x1 = Math.max(x0 + tick, x(Math.min(to, m.stop), left, w));
                    p.setColor(sel ? Ui.TEXT : Ui.alpha(Ui.TEMP, 0.55f * a));
                    r.set(x0, top + marksH * 0.4f, x1, h - line);
                    cv.drawRoundRect(r, tick, tick, p);
                } else if (app.openring.core.analysis.SoundDetector.COUGH.equals(m.kind)) {
                    p.setColor(sel ? Ui.TEXT : Ui.alpha(Ui.TEMP, a));
                    cv.drawRect(x0 - tick / 2, top + marksH * 0.5f, x0 + tick / 2, h - line, p);
                } else {
                    p.setColor(sel ? Ui.TEXT : Ui.alpha(Ui.TEMP, a));
                    cv.drawRect(x0 - tick / 2, top + dot * 2, x0 + tick / 2, h - line, p);
                    cv.drawCircle(x0, top + dot * 2, dot, p);
                }
            }
            if (touchSnore && Float.isNaN(scrubX)) {
                // the screen test's touch: the middle of the first snoring stretch in the window
                for (app.openring.core.SleepSounds.Mark m : marks) {
                    if (app.openring.core.analysis.SoundDetector.SNORE.equals(m.kind) && m.start >= from && m.start <= to) {
                        scrubX = x((m.start + Math.min(to, m.stop)) / 2, left, w);
                        break;
                    }
                }
                touchSnore = false;
            }
            java.util.List<app.openring.core.SleepSounds.Mark> now = new java.util.ArrayList<app.openring.core.SleepSounds.Mark>();
            if (!Float.isNaN(scrubX)) {
                float sx = Math.max(left, Math.min(w, scrubX));
                double t = from + (sx - left) / (w - left) * (to - from);
                double reach = Ui.dp(c, app.openring.core.SoundMarks.REACH_DP) / (w - left) * (to - from);
                // only the marks drawn in the window are read; the readout names two, the rows under the strip list all
                now = app.openring.core.SoundMarks.pick(marks, t, reach, from, to);
                String tip = app.openring.core.SoundMarks.tip(marks, gaps, listenStart, listenStop, ended, t, reach, zone, from, to);
                // only above the marks: a longer readout makes the strip taller instead of covering them (review of #482)
                if (roomFor(tip, top)) drawTip(cv, sx, top, h, tip);
            } else {
                roomFor(null, 0);
            }
            if (!now.equals(picked)) {
                picked = now;
                // the rows with Play change after this frame, never while drawing; the marks read are drawn in white
                final java.util.List<app.openring.core.SleepSounds.Mark> told = now;
                post(new Runnable() {
                    @Override
                    public void run() {
                        invalidate();
                        if (onPick != null) onPick.picked(told);
                    }
                });
            }
        }
    }

    // ---------------------------------------------------------------------- line chart

    public static final class LineChart extends Scrub {
        private TS series;
        private final int color;
        private double from, to;
        private double yMin = Double.NaN, yMax = Double.NaN;
        private double band = Double.NaN;
        private String unit = "";
        private boolean fill = true;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), area = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean markMin;
        private boolean ago;
        private double minSpan = Double.NaN;
        private boolean daily;
        private String emptyText = "No data";
        private java.time.LocalDate dayEnd;
        private ZoneId zone = ZoneId.systemDefault();

        /** The zone of the time labels and readout, the night's own for a night chart (issue #22). */
        public LineChart zone(ZoneId z) {
            if (z != null) zone = z;
            return this;
        }

        private boolean nearestMinute;

        /** Times rounded to the nearest minute, for the night charts on the Sleep page (issue #138). */
        public LineChart nearestMinute() {
            nearestMinute = true;
            return this;
        }

        private String clock(double t) {
            return nearestMinute ? app.openring.core.analysis.WakeUps.clock(t, zone) : Charts.clock(t, zone);
        }
        private int maxDays;
        private double midAt = Double.NaN;

        public LineChart(Context c, TS series, double from, double to, int color) {
            super(c);
            this.series = series.sort();
            this.from = from;
            this.to = to;
            this.color = color;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(Ui.dp(c, 2));
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setColor(color);
            txt.setColor(Ui.TEXT_3);
            txt.setTextSize(Ui.dp(c, 10));
            grid.setColor(Ui.LINE);
            grid.setStrokeWidth(1);
            grid.setPathEffect(new DashPathEffect(new float[] {Ui.dp(c, 3), Ui.dp(c, 4)}, 0));
            dot.setColor(color);
        }

        public LineChart range(double min, double max) {
            yMin = min;
            yMax = max;
            return this;
        }

        public LineChart reference(double y) {
            band = y;
            return this;
        }

        public LineChart unit(String u) {
            unit = u;
            return this;
        }

        private boolean signed;

        /** Values are changes: labels and readout with their sign, "+0.3" and "0.0", never "-0.0" (issue #226). */
        public LineChart signed() {
            signed = true;
            return this;
        }

        public LineChart markMin() {
            markMin = true;
            return this;
        }

        /**
         * One value per day (placed at noon). The time axis fits the data: from the first day with
         * a value (at least a week back) to {@code end}, at most {@code maxDays}.
         */
        public LineChart daily(java.time.LocalDate end, int maxDays) {
            daily = true;
            dayEnd = end;
            this.maxDays = maxDays;
            return this;
        }

        /**
         * The shown day in a chart of days (owner, 23 November): a faint line and a bigger dot, while newer days stay in view. Not
         * drawn when it is the chart's last day ({@link #daily}'s end, today), so the everyday look stays as it was.
         */
        private java.time.LocalDate pickDay;

        public LineChart pick(java.time.LocalDate day) {
            pickDay = day;
            return this;
        }

        public LineChart empty(String text) {
            emptyText = text;
            return this;
        }

        /** Put the middle time label at {@code t} (noon on a clock change day) instead of halfway along the axis. */
        public LineChart midLabel(double t) {
            midAt = t;
            return this;
        }

        public LineChart noFill() {
            fill = false;
            return this;
        }

        /** Logged times of life factors (issue #435): bands with their names, read by touch ("Sauna 19:00 to 19:45"). */
        private java.util.List<app.openring.core.LifeTimes.Band> life = java.util.Collections.emptyList();
        private Paint lifeFill, lifeLabel;

        public LineChart life(java.util.List<app.openring.core.LifeTimes.Band> bands) {
            if (bands != null) life = bands;
            lifeFill = lifeFill();
            lifeLabel = lifeLabel(getContext());
            return this;
        }

        /**
         * "\nSauna 19:00 to 19:45" for the bands that hold {@code t}, the time of the value the readout shows, or "": only the
         * value's own time names a band, so a value from before or after it never reads as measured during it (code review of
         * #444, a ring off during the sauna).
         */
        private String lifeAtT(double t, float left, float w) {
            if (life.isEmpty() || daily || !(to > from) || w <= left) return "";
            return lifeAt(life, t, (to - from) / (w - left) * Ui.dp(getContext(), 6), zone);
        }

        /**
         * As {@link #lifeAtT} for a Both readout (review of #547): only the bands that hold the own time of each value read
         * ({@code ta}, {@code tb}, NaN for none), never the touched moment, since a value can be up to 30 minutes from it.
         */
        private String lifeOfBoth(double ta, double tb, float left, float w) {
            if (life.isEmpty() || daily || !(to > from) || w <= left) return "";
            StringBuilder b = new StringBuilder();
            for (app.openring.core.LifeTimes.Band band : app.openring.core.BothDevices.bandsOf(life, (to - from) / (w - left) * Ui.dp(getContext(), 6), ta, tb)) {
                b.append('\n').append(app.openring.core.LifeTimes.tip(band, zone));
            }
            return b.toString();
        }

        /** Times left out because someone else wore the ring (issue #254), each {start, stop}: grey bands, read by touch. */
        private java.util.List<double[]> bands = java.util.Collections.emptyList();
        private final Paint bandPaint = new Paint();

        public LineChart leftOut(java.util.List<double[]> pieces) {
            if (pieces != null) bands = pieces;
            bandPaint.setColor(Ui.alpha(Ui.TEXT_3, 0.22f));
            return this;
        }

        /** Draws the grey bands between {@code top} and {@code bottom}. */
        private void drawBands(Canvas cv, float left, float w, float top, float bottom) {
            for (double[] b : bands) {
                float x0 = (float) (left + (Math.max(from, b[0]) - from) / (to - from) * (w - left));
                float x1 = (float) (left + (Math.min(to, b[1]) - from) / (to - from) * (w - left));
                if (x1 > x0) cv.drawRect(x0, top, x1, bottom, bandPaint);
            }
        }

        /** True when a left out band lies between the moments {@code a} and {@code b}: the line breaks there (review of #263). */
        private boolean bandBetween(double a, double b) {
            for (double[] band : bands) if (band[0] < b && band[1] > a) return true;
            return false;
        }

        /** The band under {@code x}, null when there is none. */
        private double[] bandAt(float x, float left, float w) {
            for (double[] b : bands) {
                float x0 = (float) (left + (Math.max(from, b[0]) - from) / (to - from) * (w - left));
                float x1 = (float) (left + (Math.min(to, b[1]) - from) / (to - from) * (w - left));
                if (x >= x0 && x <= x1) return b;
            }
            return null;
        }

        /**
         * A live chart (the ring finder, issue #74): the time axis reads "2 min ago" to "now" and the
         * readout says how long ago; the automatic y range spans at least {@code minSpan}.
         */
        public LineChart ago(double minSpan) {
            ago = true;
            this.minSpan = minSpan;
            return this;
        }

        /**
         * Both (issue #505, phase 1b): a second line over the first, in {@code color}, without fill; the first line's device is
         * {@code deviceA}, the second's {@code deviceB} ({@code core/MainDevice} codes). Touch reads both at the touched moment,
         * each its nearest point within {@code BothDevices.REACH_S} ("14:05 ring 62, watch 65 bpm"); a left out time
         * ({@link #leftOut}) holds no value of the first line only (it is the ring's).
         */
        private TS second;
        private int deviceA = -1, deviceB = -1;
        private final Paint line2 = new Paint(Paint.ANTI_ALIAS_FLAG), dot2 = new Paint(Paint.ANTI_ALIAS_FLAG);

        public LineChart both(TS second, int color, int deviceA, int deviceB) {
            this.second = second == null ? new TS() : second.sort();
            this.deviceA = deviceA;
            this.deviceB = deviceB;
            line2.setStyle(Paint.Style.STROKE);
            line2.setStrokeWidth(Ui.dp(getContext(), 2));
            line2.setStrokeJoin(Paint.Join.ROUND);
            line2.setColor(color);
            dot2.setColor(color);
            return this;
        }

        /** The longest step the line bridges, in seconds (a watch measures every 10 to 30 minutes); NaN: the chart's own rule. */
        private double gapS = Double.NaN, gap2S = Double.NaN;

        public LineChart gap(double seconds) {
            gapS = seconds;
            return this;
        }

        /** As {@link #gap} for the second line of {@link #both}. */
        public LineChart gap2(double seconds) {
            gap2S = seconds;
            return this;
        }

        /** New data for a live chart; a touch readout stays where it is (the ring finder, issue #74). */
        public void data(TS s, double from, double to) {
            series = s.sort();
            this.from = from;
            this.to = to;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float left = Ui.dp(getContext(), 30), bottom = h - Ui.dp(getContext(), 18), top = Ui.dp(getContext(), 8);
            boolean banded = !bands.isEmpty() && !daily && to > from;
            if (banded) drawBands(cv, left, w, top, bottom);
            if (!life.isEmpty() && !daily && to > from) {
                final float lw = left, ww = w;
                drawLife(cv, getContext(), life, top, bottom, left, w, lifeFill, lifeLabel, new X() {
                    @Override
                    public float at(double t) {
                        return (float) (lw + (t - from) / (to - from) * (ww - lw));
                    }
                });
            }
            boolean two = second != null && second.size() > 0;
            if (series.size() == 0 && !two) {
                txt.setTextAlign(Paint.Align.CENTER);
                if (!banded) {
                    cv.drawText(emptyText, w / 2, h / 2, txt);
                    return;
                }
                // a day left out as a whole: the band with its time axis, readable by touch
                float base = h - Ui.dp(getContext(), 3);
                txt.setTextAlign(Paint.Align.LEFT);
                cv.drawText(clockOrDate(from), left, base, txt);
                txt.setTextAlign(Paint.Align.RIGHT);
                cv.drawText(clockOrDate(to), w, base, txt);
                txt.setTextAlign(Paint.Align.LEFT);
                double[] b = Float.isNaN(scrubX) ? null : bandAt(scrubX, left, w);
                if (b != null) drawTip(cv, scrubX, Ui.dp(getContext(), 22), bottom, app.openring.core.analysis.LeftOut.bandTip(Math.max(from, b[0]), Math.min(to, b[1]), zone));
                return;
            }
            double lo = yMin, hi = yMax;
            if (Double.isNaN(lo) || Double.isNaN(hi)) {
                if (!Double.isNaN(minSpan)) {
                    double[] r = app.openring.core.analysis.Proximity.chartRange(series.min(), series.max(), minSpan);
                    lo = r[0];
                    hi = r[1];
                } else {
                    // both lines fit (issue #505, phase 1b); an empty one adds nothing
                    lo = series.size() > 0 ? series.min() : Double.NaN;
                    hi = series.size() > 0 ? series.max() : Double.NaN;
                    if (two) {
                        lo = Double.isNaN(lo) ? second.min() : Math.min(lo, second.min());
                        hi = Double.isNaN(hi) ? second.max() : Math.max(hi, second.max());
                    }
                    double padY = Math.max(1, (hi - lo) * 0.15);
                    lo -= padY;
                    hi += padY;
                }
            }
            if (hi - lo < 1e-6) hi = lo + 1;
            if (daily) {
                double endT = dayEnd.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toEpochSecond();
                double first = endT;
                for (int i = 0; i < series.size(); i++) if (series.t(i) >= endT - maxDays * 86400.0 && series.t(i) < first) first = series.t(i);
                int span = (int) Math.max(7, Math.min(maxDays, Math.ceil((endT - first) / 86400.0)));
                from = endT - span * 86400.0;
                to = endT;
            } else if (!(to > from)) {
                TS any = series.size() > 0 ? series : second;
                from = any.t(0);
                to = any.t(any.size() - 1) + 1;
            }
            // horizontal guides with labels
            txt.setTextAlign(Paint.Align.LEFT);
            for (int i = 0; i <= 2; i++) {
                double v = lo + (hi - lo) * i / 2;
                float y = (float) (bottom - (v - lo) / (hi - lo) * (bottom - top));
                cv.drawLine(left, y, w, y, grid);
                // a short chart (the finder's signal trail on a small phone) keeps only the top and bottom labels
                if (i == 1 && bottom - top < txt.getTextSize() * 2.5f) continue;
                cv.drawText(format(v), 0, y + Ui.dp(getContext(), 3), txt);
            }
            if (!Double.isNaN(band)) {
                Paint ref = new Paint(grid);
                ref.setColor(Ui.alpha(color, 0.5f));
                float y = (float) (bottom - (band - lo) / (hi - lo) * (bottom - top));
                cv.drawLine(left, y, w, y, ref);
            }
            Path path = new Path(), fillPath = new Path();
            boolean started = false;
            double prevT = 0;
            float lastX = 0, firstX = 0;
            float minX = -1, minY = 0;
            double minV = Double.POSITIVE_INFINITY;
            double gap = !Double.isNaN(gapS) ? gapS : daily ? 3.5 * 86400 : Math.max(1200, (to - from) / 24);
            float[] xs = new float[series.size()], ys = new float[series.size()];
            int[] idx = new int[series.size()];
            int shown = 0;
            for (int i = 0; i < series.size(); i++) {
                double t = series.t(i), v = series.v(i);
                if (t < from || t > to || Double.isNaN(v)) continue;
                float x = (float) (left + (t - from) / (to - from) * (w - left));
                float y = (float) (bottom - (Math.max(lo, Math.min(hi, v)) - lo) / (hi - lo) * (bottom - top));
                if (!started || t - prevT > gap || banded && bandBetween(prevT, t)) {
                    if (started && fill) {
                        fillPath.lineTo(lastX, bottom);
                        fillPath.lineTo(firstX, bottom);
                        fillPath.close();
                    }
                    path.moveTo(x, y);
                    fillPath.moveTo(x, bottom);
                    fillPath.lineTo(x, y);
                    firstX = x;
                    started = true;
                } else {
                    path.lineTo(x, y);
                    fillPath.lineTo(x, y);
                }
                lastX = x;
                prevT = t;
                xs[shown] = x;
                ys[shown] = y;
                idx[shown++] = i;
                if (v < minV) {
                    minV = v;
                    minX = x;
                    minY = y;
                }
            }
            if (fill && started) {
                fillPath.lineTo(lastX, bottom);
                fillPath.lineTo(firstX, bottom);
                fillPath.close();
                area.setShader(new LinearGradient(0, top, 0, bottom, Ui.alpha(color, 0.28f), Ui.alpha(color, 0.0f), Shader.TileMode.CLAMP));
                cv.drawPath(fillPath, area);
            }
            cv.drawPath(path, line);
            // Both (issue #505, phase 1b): the second line over the first, its own gaps, never broken by the ring's left out times
            float[] xs2 = new float[two ? second.size() : 0], ys2 = new float[xs2.length];
            if (two) {
                double g2 = !Double.isNaN(gap2S) ? gap2S : gap;
                Path p2 = new Path();
                boolean on = false;
                double prev = 0;
                for (int i = 0; i < second.size(); i++) {
                    double t = second.t(i), v = second.v(i);
                    xs2[i] = Float.NaN;
                    if (t < from || t > to || Double.isNaN(v)) continue;
                    float x = (float) (left + (t - from) / (to - from) * (w - left));
                    float y = (float) (bottom - (Math.max(lo, Math.min(hi, v)) - lo) / (hi - lo) * (bottom - top));
                    if (!on || t - prev > g2) p2.moveTo(x, y);
                    else p2.lineTo(x, y);
                    // a lone reading a line cannot show gets its dot
                    boolean alone = (!on || t - prev > g2) && (i == second.size() - 1 || second.t(i + 1) - t > g2);
                    if (alone) cv.drawCircle(x, y, Ui.dp(getContext(), 2.5f), dot2);
                    on = true;
                    prev = t;
                    xs2[i] = x;
                    ys2[i] = y;
                }
                cv.drawPath(p2, line2);
            }
            // dots for daily values and for lone points a line cannot show
            for (int k = 0; k < shown; k++) {
                boolean alone = (k == 0 || series.t(idx[k]) - series.t(idx[k - 1]) > gap)
                        && (k == shown - 1 || series.t(idx[k + 1]) - series.t(idx[k]) > gap);
                if (daily || alone) cv.drawCircle(xs[k], ys[k], Ui.dp(getContext(), daily ? 3 : 2.5f), dot);
            }
            // on the chart's last day (today, the everyday case) no mark: the chart looks as it always did (code review of #455)
            if (daily && pickDay != null && !pickDay.equals(dayEnd)) {
                double pt = pickDay.atStartOfDay(ZoneId.systemDefault()).toEpochSecond() + 43200;
                if (pt >= from && pt <= to) {
                    float px = (float) (left + (pt - from) / (to - from) * (w - left));
                    Paint mark = new Paint(grid);
                    mark.setColor(Ui.alpha(color, 0.45f));
                    mark.setStrokeWidth(Ui.dp(getContext(), 1));
                    cv.drawLine(px, top, px, bottom, mark);
                    for (int k = 0; k < shown; k++) {
                        if (Math.abs(series.t(idx[k]) - pt) < 43200) cv.drawCircle(xs[k], ys[k], Ui.dp(getContext(), 5), dot);
                    }
                }
            }
            if (markMin && minX >= 0) {
                cv.drawCircle(minX, minY, Ui.dp(getContext(), 4), dot);
                txt.setTextAlign(Paint.Align.CENTER);
                txt.setColor(Ui.TEXT_2);
                cv.drawText(format(minV) + unit, minX, Math.min(bottom - 2, minY + Ui.dp(getContext(), 16)), txt);
                txt.setColor(Ui.TEXT_3);
            }
            float base = h - Ui.dp(getContext(), 3);
            txt.setTextAlign(Paint.Align.LEFT);
            cv.drawText(clockOrDate(daily ? from + 43200 : from), left, base, txt);
            txt.setTextAlign(Paint.Align.CENTER);
            double mid = Double.isNaN(midAt) || daily || midAt <= from || midAt >= to ? (from + to) / 2 : midAt;
            cv.drawText(clockOrDate(mid), (float) (left + (mid - from) / (to - from) * (w - left)), base, txt);
            txt.setTextAlign(Paint.Align.RIGHT);
            cv.drawText(clockOrDate(daily ? to - 43200 : to), w, base, txt);
            txt.setTextAlign(Paint.Align.LEFT);
            double[] band = banded && !Float.isNaN(scrubX) ? bandAt(scrubX, left, w) : null;
            if (second != null && !Float.isNaN(scrubX) && !daily && to > from) {
                // Both: each line's own value at the touched moment, a left out time only for the first (the ring's)
                double t = from + Math.max(0, Math.min(1, (scrubX - left) / (w - left))) * (to - from);
                app.openring.core.analysis.LeftOut lo1 = banded ? app.openring.core.analysis.LeftOut.of(bands) : null;
                int ia = app.openring.core.BothDevices.nearest(series, t, app.openring.core.BothDevices.REACH_S, lo1);
                int ib = app.openring.core.BothDevices.nearest(second, t, app.openring.core.BothDevices.REACH_S, null);
                if (ia >= 0) {
                    float x = (float) (left + (series.t(ia) - from) / (to - from) * (w - left));
                    float y = (float) (bottom - (Math.max(lo, Math.min(hi, series.v(ia))) - lo) / (hi - lo) * (bottom - top));
                    cv.drawCircle(x, y, Ui.dp(getContext(), 4.5f), dot);
                }
                if (ib >= 0 && ib < xs2.length && !Float.isNaN(xs2[ib])) cv.drawCircle(xs2[ib], ys2[ib], Ui.dp(getContext(), 4.5f), dot2);
                String when = clock(t) + app.openring.core.analysis.ClockChange.repeatNote(zone, nearestMinute ? app.openring.core.analysis.WakeUps.roundMin(t) : t);
                drawTip(cv, scrubX, Ui.dp(getContext(), 22), bottom, app.openring.core.BothDevices.tip(when, deviceA, ia >= 0 ? series.v(ia) : Double.NaN,
                        band != null, deviceB, ib >= 0 ? second.v(ib) : Double.NaN, false, unit)
                        + lifeOfBoth(ia >= 0 ? series.t(ia) : Double.NaN, ib >= 0 ? second.t(ib) : Double.NaN, left, w));
            } else if (band != null) {
                // a touch on a left out time reads it, not the nearest value outside it (issue #254)
                drawTip(cv, scrubX, Ui.dp(getContext(), 22), bottom, app.openring.core.analysis.LeftOut.bandTip(Math.max(from, band[0]), Math.min(to, band[1]), zone));
            } else if (!Float.isNaN(scrubX) && shown > 0) {
                int best = 0;
                for (int k = 1; k < shown; k++) if (Math.abs(xs[k] - scrubX) < Math.abs(xs[best] - scrubX)) best = k;
                double t = series.t(idx[best]);
                // in the hour that happens twice when the clocks go back, "(first time)" or "(second time)" (issue #97)
                String when = daily ? dayLabel(t) : ago ? app.openring.core.analysis.Proximity.ago(to - t)
                        : clock(t) + app.openring.core.analysis.ClockChange.repeatNote(zone, nearestMinute ? app.openring.core.analysis.WakeUps.roundMin(t) : t);
                cv.drawCircle(xs[best], ys[best], Ui.dp(getContext(), 4.5f), dot);
                drawTip(cv, xs[best], Ui.dp(getContext(), 22), bottom, when + "  " + format(series.v(idx[best])) + unit + lifeAtT(t, left, w));
            }
        }

        private static String dayLabel(double t) {
            ZonedDateTime z = Instant.ofEpochSecond((long) t).atZone(ZoneId.systemDefault());
            return z.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault()) + " " + z.getDayOfMonth() + "." + z.getMonthValue() + ".";
        }

        private String clockOrDate(double t) {
            if (ago) return app.openring.core.analysis.Proximity.ago(to - t);
            if (daily || to - from > 3 * 86400) {
                ZonedDateTime z = Instant.ofEpochSecond((long) t).atZone(zone);
                return z.getDayOfMonth() + "." + z.getMonthValue() + ".";
            }
            return clock(t);
        }

        private String format(double v) {
            return app.openring.core.Texts.chartValue(v, signed, Locale.getDefault());
        }
    }

    // ----------------------------------------------------------------------- bar chart

    public static final class BarChart extends Scrub {
        private final double[] values;
        private final String[] labels;
        private final int color;
        private double target = Double.NaN;
        private int highlight = -1;
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), ref = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private String format = "%.0f";
        /** The readout of each bar when touched; null: the chart does not answer touch (as before). */
        private String[] tips;

        /** Logged times of life factors on a day by the hour (issue #435): {start, end} clock hours (0 to 24) and their tips. */
        private java.util.List<double[]> lifeHours = java.util.Collections.emptyList();
        private java.util.List<String> lifeNames = java.util.Collections.emptyList(), lifeTips = java.util.Collections.emptyList();
        private Paint lifeFill, lifeLabel;

        /**
         * Bands over the bars of a day by the hour (24 bars): {@code hours} each {start, end} as clock hours, {@code names} drawn
         * at the top, {@code tips} added to the touch readout of the bars they cover.
         */
        public BarChart life(java.util.List<double[]> hours, java.util.List<String> names, java.util.List<String> tips) {
            if (hours != null && names != null && tips != null && hours.size() == names.size() && hours.size() == tips.size()) {
                lifeHours = hours;
                lifeNames = names;
                lifeTips = tips;
            }
            lifeFill = lifeFill();
            lifeLabel = lifeLabel(getContext());
            return this;
        }

        /** Touch or slide along the bars to read each one (the watch's 7 and 30 day charts). */
        public BarChart tips(String[] t) {
            tips = t;
            return this;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            // without tips the chart ignores touch, so the page scrolls as it always did
            return tips != null && super.onTouchEvent(e);
        }

        public BarChart(Context c, double[] values, String[] labels, int color) {
            super(c);
            this.values = values;
            this.labels = labels;
            this.color = color;
            txt.setColor(Ui.TEXT_3);
            txt.setTextSize(Ui.dp(c, 10));
            txt.setTextAlign(Paint.Align.CENTER);
            ref.setColor(Ui.alpha(color, 0.6f));
            ref.setStrokeWidth(Ui.dp(c, 1));
            ref.setPathEffect(new DashPathEffect(new float[] {Ui.dp(c, 4), Ui.dp(c, 4)}, 0));
            highlight = values.length - 1;
        }

        public BarChart target(double t) {
            target = t;
            return this;
        }

        public BarChart valueFormat(String f) {
            format = f;
            return this;
        }

        public BarChart highlight(int i) {
            highlight = i;
            return this;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float bottom = h - Ui.dp(getContext(), 16), top = Ui.dp(getContext(), 14);
            double max = Double.isNaN(target) ? 0 : target;
            for (double v : values) if (!Double.isNaN(v)) max = Math.max(max, v);
            if (max <= 0) max = 1;
            int n = values.length;
            float slot = w / Math.max(1, n);
            float bw = Math.min(slot * 0.56f, Ui.dp(getContext(), 22));
            if (!lifeHours.isEmpty() && n == 24) {
                // a name that would overlap the one before is left out (the touch readout names every band)
                float lastEnd = Float.NEGATIVE_INFINITY;
                for (int i = 0; i < lifeHours.size(); i++) {
                    double[] hb = lifeHours.get(i);
                    float x0 = (float) (hb[0] / 24 * w), x1 = (float) (hb[1] / 24 * w);
                    if (x1 - x0 >= Ui.dp(getContext(), 2)) {
                        lifeFill.setAlpha(46);
                        cv.drawRect(x0, 0, x1, bottom, lifeFill);
                    } else {
                        lifeFill.setAlpha(200);
                        cv.drawRect(x0 - Ui.dp(getContext(), 0.75f), 0, x0 + Ui.dp(getContext(), 0.75f), bottom, lifeFill);
                    }
                    String name = lifeNames.get(i);
                    float tw = lifeLabel.measureText(name);
                    float lx = Math.max(0, Math.min(w - tw, x0 + Ui.dp(getContext(), 2)));
                    if (lx < lastEnd + Ui.dp(getContext(), 4)) continue;
                    cv.drawText(name, lx, lifeLabel.getTextSize(), lifeLabel);
                    lastEnd = lx + tw;
                }
            }
            for (int i = 0; i < n; i++) {
                float cx = slot * i + slot / 2;
                double v = values[i];
                if (!Double.isNaN(v)) {
                    float y = (float) (bottom - v / max * (bottom - top));
                    bar.setColor(i == highlight ? color : Ui.alpha(color, 0.45f));
                    r.set(cx - bw / 2, y, cx + bw / 2, bottom);
                    cv.drawRoundRect(r, bw / 3, bw / 3, bar);
                    if (i == highlight) {
                        txt.setColor(Ui.TEXT);
                        cv.drawText(String.format(Locale.getDefault(), format, v), cx, y - Ui.dp(getContext(), 4), txt);
                        txt.setColor(Ui.TEXT_3);
                    }
                }
                if (labels != null && i < labels.length) cv.drawText(labels[i], cx, h - Ui.dp(getContext(), 2), txt);
            }
            if (!Double.isNaN(target)) {
                float y = (float) (bottom - target / max * (bottom - top));
                cv.drawLine(0, y, w, y, ref);
            }
            if (tips != null && !Float.isNaN(scrubX) && n > 0) {
                int i = (int) Math.max(0, Math.min(n - 1, Math.floor(scrubX / slot)));
                if (i < tips.length && tips[i] != null) {
                    StringBuilder t = new StringBuilder(tips[i]);
                    // a band over this hour: its name and times on the next line (issue #435)
                    for (int k = 0; n == 24 && k < lifeHours.size(); k++) {
                        double[] hb = lifeHours.get(k);
                        boolean in = hb[1] > hb[0] ? hb[0] < i + 1 && hb[1] > i : hb[0] >= i && hb[0] < i + 1;
                        if (in) t.append('\n').append(lifeTips.get(k));
                    }
                    drawTip(cv, slot * i + slot / 2, Ui.dp(getContext(), 22), bottom, t.toString());
                }
            }
        }
    }

    // --------------------------------------------------------------- sleep times

    /**
     * One night per day as a bar from falling asleep (top) to waking up (bottom) on a clock axis, the newest at the right
     * (the watch's sleep times, 30 days). Touch or slide to read a night; days without one stay empty.
     */
    public static final class SleepTimes extends Scrub {
        private final double[] bed, wake;
        private final String[] tips, dates;
        private final ZoneId zone;
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        /** {@code bed} and {@code wake}: unix seconds per day, NaN for none; {@code dates}: the axis label of each day. */
        public SleepTimes(Context c, double[] bed, double[] wake, String[] tips, String[] dates, ZoneId zone) {
            super(c);
            this.bed = bed;
            this.wake = wake;
            this.tips = tips;
            this.dates = dates;
            this.zone = zone;
            txt.setColor(Ui.TEXT_3);
            txt.setTextSize(Ui.dp(c, 10));
            grid.setColor(Ui.LINE);
            grid.setStrokeWidth(1);
            grid.setPathEffect(new DashPathEffect(new float[] {Ui.dp(c, 3), Ui.dp(c, 4)}, 0));
            highlight = bed.length - 1;
        }

        /** The night in full colour: the newest by default, the picked day's when an older day is shown (code review of #455). */
        private int highlight;

        public SleepTimes highlight(int i) {
            highlight = i;
            return this;
        }

        /** Minutes after noon of the day before, so an evening lies above the morning after it. */
        private double offset(double unix) {
            ZonedDateTime z = Instant.ofEpochSecond((long) Math.floor(unix)).atZone(zone);
            double m = z.getHour() * 60 + z.getMinute();
            return (m - 720 + 1440) % 1440;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float left = Ui.dp(getContext(), 34), bottom = h - Ui.dp(getContext(), 18), top = Ui.dp(getContext(), 26);
            int n = bed.length;
            double lo = Double.NaN, hi = Double.NaN;
            double[] a = new double[n], b = new double[n];
            for (int i = 0; i < n; i++) {
                a[i] = Double.NaN;
                if (Double.isNaN(bed[i]) || Double.isNaN(wake[i]) || wake[i] <= bed[i]) continue;
                a[i] = offset(bed[i]);
                b[i] = a[i] + (wake[i] - bed[i]) / 60.0;
                lo = Double.isNaN(lo) ? a[i] : Math.min(lo, a[i]);
                hi = Double.isNaN(hi) ? b[i] : Math.max(hi, b[i]);
            }
            txt.setTextAlign(Paint.Align.CENTER);
            if (Double.isNaN(lo)) {
                cv.drawText("No nights from the watch yet", w / 2, h / 2, txt);
                return;
            }
            lo = Math.floor(lo / 60) * 60;
            hi = Math.ceil(hi / 60) * 60;
            if (hi - lo < 360) hi = lo + 360;
            // three clock labels on the left: the earliest hour, the middle, the latest
            txt.setTextAlign(Paint.Align.LEFT);
            for (int k = 0; k <= 2; k++) {
                double m = lo + (hi - lo) * k / 2;
                m = Math.round(m / 60) * 60;
                float y = (float) (top + (m - lo) / (hi - lo) * (bottom - top));
                cv.drawLine(left, y, w, y, grid);
                int clock = (int) ((m + 720) % 1440);
                cv.drawText(String.format(Locale.getDefault(), "%02d:00", clock / 60), 0, y + Ui.dp(getContext(), 3), txt);
            }
            float slot = (w - left) / Math.max(1, n);
            float bw = Math.max(Ui.dp(getContext(), 2), Math.min(slot * 0.6f, Ui.dp(getContext(), 14)));
            int touched = Float.isNaN(scrubX) ? -1 : (int) Math.max(0, Math.min(n - 1, Math.floor((scrubX - left) / slot)));
            for (int i = 0; i < n; i++) {
                if (Double.isNaN(a[i])) continue;
                float cx = left + slot * i + slot / 2;
                float y0 = (float) (top + (a[i] - lo) / (hi - lo) * (bottom - top)), y1 = (float) (top + (b[i] - lo) / (hi - lo) * (bottom - top));
                bar.setColor(i == highlight || i == touched ? Ui.SLEEP : Ui.alpha(Ui.SLEEP, 0.5f));
                r.set(cx - bw / 2, y0, cx + bw / 2, Math.max(y0 + 2, y1));
                cv.drawRoundRect(r, bw / 3, bw / 3, bar);
            }
            float base = h - Ui.dp(getContext(), 3);
            txt.setTextAlign(Paint.Align.LEFT);
            if (n > 0) cv.drawText(dates[0], left, base, txt);
            txt.setTextAlign(Paint.Align.CENTER);
            if (n > 2) cv.drawText(dates[n / 2], left + slot * (n / 2) + slot / 2, base, txt);
            txt.setTextAlign(Paint.Align.RIGHT);
            if (n > 1) cv.drawText(dates[n - 1], w, base, txt);
            if (touched >= 0 && touched < tips.length && tips[touched] != null) drawTip(cv, left + slot * touched + slot / 2, Ui.dp(getContext(), 22), bottom, tips[touched]);
        }
    }

    // ------------------------------------------------------------------- range gauge

    /** A horizontal band (your normal range) with today's value marked. */
    public static final class RangeGauge extends View {
        private final double value, lo, hi;
        private final boolean flagged;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        public RangeGauge(Context c, double value, double lo, double hi, boolean flagged) {
            super(c);
            this.value = value;
            this.lo = lo;
            this.hi = hi;
            this.flagged = flagged;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            double span = Math.max(1e-6, hi - lo);
            double min = Math.min(value, lo - span * 0.6), max = Math.max(value, hi + span * 0.6);
            float y = h / 2;
            p.setColor(Ui.LINE);
            r.set(0, y - Ui.dp(getContext(), 2), w, y + Ui.dp(getContext(), 2));
            cv.drawRoundRect(r, 4, 4, p);
            float x0 = (float) ((lo - min) / (max - min) * w), x1 = (float) ((hi - min) / (max - min) * w);
            p.setColor(Ui.alpha(Ui.READY, 0.45f));
            r.set(x0, y - Ui.dp(getContext(), 4), x1, y + Ui.dp(getContext(), 4));
            cv.drawRoundRect(r, 8, 8, p);
            float xv = (float) ((value - min) / (max - min) * w);
            p.setColor(flagged ? Ui.WARN : Ui.TEXT);
            cv.drawCircle(Math.max(6, Math.min(w - 6, xv)), y, Ui.dp(getContext(), 5), p);
        }
    }

    // ------------------------------------------------------------- recent nights bar

    /**
     * One night as a small column: height is time asleep (scaled to {@code maxMin}), split into
     * deep at the bottom, then light, REM and awake on top. Highlighted when selected.
     */
    public static final class NightBar extends View {
        private final double deep, light, rem, awake, maxMin;
        private final boolean selected;
        /** A night entered by hand (issue #427): no stages, its time asleep as one block in the muted colour. */
        private boolean hand;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        /** Draws a night by hand: {@code light} is its time asleep, shown as one block in no stage's colour. */
        public NightBar byHand() {
            hand = true;
            return this;
        }

        public NightBar(Context c, double deep, double light, double rem, double awake, double maxMin, boolean selected) {
            super(c);
            this.deep = nz(deep);
            this.light = nz(light);
            this.rem = nz(rem);
            this.awake = nz(awake);
            this.maxMin = Math.max(60, maxMin);
            this.selected = selected;
        }

        static double nz(double v) {
            return Double.isNaN(v) ? 0 : Math.max(0, v);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float bw = Math.min(w * 0.55f, Ui.dp(getContext(), 18));
            float x0 = (w - bw) / 2, x1 = x0 + bw;
            if (selected) {
                p.setColor(Ui.alpha(Ui.SLEEP, 0.16f));
                r.set(0, 0, w, h);
                cv.drawRoundRect(r, Ui.dp(getContext(), 8), Ui.dp(getContext(), 8), p);
            }
            double[] parts = {deep, light, rem, awake};
            int[] colors = {Ui.STAGE_DEEP, Ui.STAGE_LIGHT, Ui.STAGE_REM, Ui.STAGE_AWAKE};
            if (hand) colors = new int[] {Ui.TEXT_3, Ui.TEXT_3, Ui.TEXT_3, Ui.STAGE_AWAKE};
            float y = h - Ui.dp(getContext(), 4);
            float scale = (float) ((h - Ui.dp(getContext(), 8)) / maxMin);
            for (int i = 0; i < 4; i++) {
                float ph = (float) (parts[i] * scale);
                if (ph <= 0) continue;
                p.setColor(i == 3 ? Ui.alpha(colors[i], 0.55f) : colors[i]);
                cv.drawRect(x0, y - ph, x1, y, p);
                y -= ph;
            }
        }
    }

    // ---------------------------------------------------------- average night chart

    /**
     * The average night: for each clock time, the share of nights in deep, light, REM and awake,
     * stacked from the bottom. The top edge is the share of nights in bed at that time.
     */
    public static final class Pattern extends Scrub {
        private final app.openring.core.analysis.SleepPattern sp;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint();
        private final int a, b;

        private boolean lightRem;

        /** The watch's nights without REM: "Light and REM" as one stage in the bars, the legend and the readout. */
        public Pattern lightRem(boolean on) {
            lightRem = on;
            return this;
        }

        /** The share of stage {@code k} of {@code order} at {@code bin}, light with REM and REM as none when they are one stage. */
        private double share(int bin, int stage) {
            if (!lightRem) return sp.share(bin, stage);
            if (stage == 3) return 0;
            return stage == 2 ? sp.share(bin, 2) + sp.share(bin, 3) : sp.share(bin, stage);
        }

        public Pattern(Context c, app.openring.core.analysis.SleepPattern sp) {
            super(c);
            this.sp = sp;
            int[] rg = sp.range(0.05);
            a = rg[0];
            b = rg[1];
            txt.setColor(Ui.TEXT_3);
            txt.setTextSize(Ui.dp(c, 10));
            grid.setColor(Ui.LINE);
            grid.setStrokeWidth(1);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float left = Ui.dp(getContext(), 30), top = Ui.dp(getContext(), 24);
            float legendH = Ui.dp(getContext(), 18), axisH = Ui.dp(getContext(), 16);
            float bottom = h - legendH - axisH;
            if (sp.nights() == 0 || b <= a) {
                txt.setTextAlign(Paint.Align.CENTER);
                cv.drawText("No nights in this period", w / 2, h / 2, txt);
                return;
            }
            txt.setTextAlign(Paint.Align.LEFT);
            for (int k = 0; k <= 2; k++) {
                float y = bottom - (bottom - top) * k / 2f;
                cv.drawLine(left, y, w, y, grid);
                cv.drawText((k * 50) + "%", 0, y + Ui.dp(getContext(), 3), txt);
            }
            int n = b - a;
            float bw = (w - left) / n;
            int[] order = {1, 2, 3, 4};
            int[] colors = {Ui.STAGE_DEEP, Ui.STAGE_LIGHT, Ui.STAGE_REM, Ui.STAGE_AWAKE};
            for (int i = 0; i < n; i++) {
                int bin = a + i;
                float y = bottom;
                for (int k = 0; k < 4; k++) {
                    float hh = (float) (share(bin, order[k]) * (bottom - top));
                    if (hh <= 0) continue;
                    p.setColor(k == 3 ? Ui.alpha(colors[k], 0.6f) : colors[k]);
                    cv.drawRect(left + i * bw, y - hh, left + (i + 1) * bw + 0.5f, y, p);
                    y -= hh;
                }
            }
            // hour labels, every 2 hours (every 4 when the range is long)
            int perHour = 60 / app.openring.core.analysis.SleepPattern.BIN_MIN;
            int hours = n / perHour;
            int every = hours > 10 ? 4 : 2;
            txt.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i <= n; i += perHour) {
                int clock = app.openring.core.analysis.SleepPattern.clockMin(a + i) / 60;
                if (clock % every != 0) continue;
                float x = Math.max(left + Ui.dp(getContext(), 12), Math.min(w - Ui.dp(getContext(), 12), left + i * bw));
                cv.drawText(String.format(Locale.getDefault(), "%02d:00", clock), x, bottom + axisH - Ui.dp(getContext(), 3), txt);
            }
            // legend, or the readout at the touched time
            float ly = h - Ui.dp(getContext(), 4);
            String[] names = {"Deep", lightRem ? "Light and REM" : "Light", "REM", "Awake"};
            if (!Float.isNaN(scrubX)) {
                int i = (int) Math.max(0, Math.min(n - 1, Math.floor((scrubX - left) / bw)));
                int bin = a + i;
                int cm = app.openring.core.analysis.SleepPattern.clockMin(bin);
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < 4; k++) {
                    if (lightRem && k == 2) continue;
                    if (k > 0) sb.append(", ");
                    sb.append(names[k]).append(' ').append(Math.round(share(bin, order[k]) * 100)).append('%');
                }
                drawTip(cv, left + (i + 0.5f) * bw, top, bottom, String.format(Locale.getDefault(), "%02d:%02d  in bed %d%%",
                        cm / 60, cm % 60, Math.round(sp.inBed(bin) * 100)));
                txt.setTextAlign(Paint.Align.LEFT);
                txt.setColor(Ui.TEXT_2);
                cv.drawText(sb.toString(), left, ly, txt);
                txt.setColor(Ui.TEXT_3);
                return;
            }
            float x = left;
            txt.setTextAlign(Paint.Align.LEFT);
            for (int k = 0; k < 4; k++) {
                if (lightRem && k == 2) continue;
                p.setColor(colors[k]);
                cv.drawCircle(x + Ui.dp(getContext(), 4), ly - Ui.dp(getContext(), 3.5f), Ui.dp(getContext(), 4), p);
                cv.drawText(names[k], x + Ui.dp(getContext(), 11), ly, txt);
                x += Ui.dp(getContext(), 18) + txt.measureText(names[k]);
            }
        }
    }

    // ------------------------------------------------------------------ screen time

    /**
     * The day as a clock dial: a short line for every 5 minutes the phone was in use (brighter the
     * longer), the nights as a purple band inside, the total in the middle. Touch and slide around the
     * dial to read the time, the phone use at that moment and the app in front; tap the middle to
     * go back to the total.
     */
    public static final class ScreenDial extends View {
        /** Names for package names (Android's app names, looked up by the page). */
        public interface Names {
            String of(String pkg);
        }

        private final double[] fill;
        private final java.util.List<double[]> nights, sessions;
        /** Each session as long as it is drawn (at least the chosen minimum), same order as {@link #sessions}. */
        private java.util.List<double[]> shown;
        private final java.util.Map<String, java.util.List<double[]>> apps;
        private final Names names;
        private final double from, to, now;
        private final String total, sub;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), t = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        /** The moment picked by touch, NaN when none. */
        private double picked = Double.NaN;

        public ScreenDial(Context c, double[] fill, java.util.List<double[]> nights, double from, double to, double now, String total, String sub) {
            this(c, fill, nights, new java.util.ArrayList<double[]>(), new java.util.HashMap<String, java.util.List<double[]>>(), null, from, to, now, total, sub);
        }

        public ScreenDial(Context c, double[] fill, java.util.List<double[]> nights, java.util.List<double[]> sessions,
                java.util.Map<String, java.util.List<double[]>> apps, Names names, double from, double to, double now, String total, String sub) {
            super(c);
            this.fill = fill;
            this.nights = nights;
            this.sessions = sessions;
            this.shown = sessions;
            this.apps = apps;
            this.names = names;
            this.from = from;
            this.to = to;
            this.now = now;
            this.total = total;
            this.sub = sub;
            t.setTextAlign(Paint.Align.CENTER);
            // read out by TalkBack, and how the emulator test finds the clock on the screen (issue #261)
            setContentDescription("Phone use clock, midnight at the top");
            prepare();
        }

        /** The night band per 5 minutes of clock time and the clock change arc, worked out once per day and zone (issue #46). */
        private double[] band5;
        private double[] changeArc;

        private void prepare() {
            band5 = app.openring.core.analysis.DialMath.fill(nights, from, to, zone, 288);
            changeArc = app.openring.core.analysis.DialMath.changeArc(app.openring.core.analysis.ClockChange.onDay(zone, from, to));
        }

        /** Touching a mark finds its use even when short uses are drawn longer than they were. */
        public ScreenDial shownAs(java.util.List<double[]> widened) {
            if (widened != null && widened.size() == sessions.size()) shown = widened;
            return this;
        }

        float radius() {
            return Math.min(getWidth(), getHeight()) / 2f - Ui.dp(getContext(), 18);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            float dx = e.getX() - getWidth() / 2f, dy = e.getY() - getHeight() / 2f;
            double d = Math.sqrt(dx * dx + dy * dy);
            int action = e.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                // a tap in the middle clears the readout; only the ring of marks reads times, the rest
                // of the card scrolls the page as usual
                if (d < radius() * 0.45) {
                    picked = Double.NaN;
                    invalidate();
                    performClick();
                    return false;
                }
                if (d < radius() * 0.6 || d > radius() + Ui.dp(getContext(), 18)) return false;
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            if (action == android.view.MotionEvent.ACTION_DOWN || action == android.view.MotionEvent.ACTION_MOVE) {
                double a = Math.atan2(dy, dx) + Math.PI / 2; // 0 at the top, clockwise
                if (a < 0) a += 2 * Math.PI;
                picked = pick(a / (2 * Math.PI));
                invalidate();
                return true;
            }
            if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            }
            return true;
        }

        private ZoneId zone = ZoneId.systemDefault();

        /** The zone of the day shown (issue #22). */
        public ScreenDial zone(ZoneId z) {
            if (z != null && !z.equals(zone)) {
                zone = z;
                prepare();
            }
            return this;
        }

        String clock(double unix) {
            return Charts.clock(Math.floor(unix), zone);
        }

        /** Where a moment lies on the face: by its clock time, so 03:00 is at its tick also when the clocks change (issue #46). */
        float angle(double t) {
            return app.openring.core.analysis.DialMath.angle(t, from, to, zone);
        }

        /** The use the touch found (index into the sessions, -1 for none) and whether that moment was asleep (issue #109). */
        private int pickedSession = -1;
        private boolean pickedAsleep;

        /**
         * The moment at a touched clock time (share of 24 hours): on a lit line the use drawn there, also
         * when it is shorter than the line or drawn longer than it was (issue #109); in the hour that repeats
         * when the clocks go back, the pass with phone use (see {@code DialMath.touch}).
         */
        double pick(double fraction) {
            java.time.LocalDate day = Instant.ofEpochSecond((long) from).atZone(zone).toLocalDate();
            app.openring.core.analysis.DialMath.Touch tc = app.openring.core.analysis.DialMath.touch(fraction, day, from, to, zone, fill.length,
                    sessions, shown, nights);
            pickedSession = tc.session;
            pickedAsleep = tc.asleep;
            return tc.at;
        }

        /** The app in front at {@code at}, or null. */
        String appAt(double at) {
            for (java.util.Map.Entry<String, java.util.List<double[]>> e : apps.entrySet()) {
                for (double[] r : e.getValue()) if (at >= r[0] && at < r[1]) return names == null ? e.getKey() : names.of(e.getKey());
            }
            return null;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2;
            float label = Ui.dp(getContext(), 18);
            float r = radius();
            float r0 = r * 0.70f, r1 = r;
            // the hour ring under the lines
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dp(getContext(), 1));
            p.setColor(Ui.LINE);
            cv.drawCircle(cx, cy, r0, p);
            for (int hgt = 0; hgt < 24; hgt++) {
                double a = Math.toRadians(-90 + 15 * hgt);
                float l = hgt % 6 == 0 ? r * 0.08f : r * 0.04f;
                cv.drawLine(cx + (float) Math.cos(a) * (r0 - l), cy + (float) Math.sin(a) * (r0 - l),
                        cx + (float) Math.cos(a) * r0, cy + (float) Math.sin(a) * r0, p);
            }
            // nights: a band inside the hour ring
            float band = r * 0.06f, rb = r0 - r * 0.15f;
            p.setStrokeWidth(band);
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setColor(Ui.alpha(Ui.SLEEP, 0.55f));
            oval.set(cx - rb, cy - rb, cx + rb, cy + rb);
            // per 5 minutes of clock time, so a night through the repeated hour stays one band (issue #46)
            for (int i = 0; i < band5.length; i++) {
                if (band5[i] <= 0) continue;
                int j = i;
                while (j < band5.length && band5[j] > 0) j++;
                cv.drawArc(oval, -90 + 360f * i / band5.length, 360f * (j - i) / band5.length, false, p);
                i = j;
            }
            // the hour that repeats or is missing on a day the clocks change, in orange like the sleep chart (#22, #46)
            double[] arc = changeArc;
            if (arc != null) {
                p.setStrokeWidth(Ui.dp(getContext(), 2.5f));
                p.setColor(Ui.ACTIVE);
                oval.set(cx - r0, cy - r0, cx + r0, cy + r0);
                cv.drawArc(oval, (float) (-90 + 360 * arc[0]), (float) (360 * arc[1]), false, p);
            }
            // phone use: one line per step
            int n = fill.length;
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Math.max(1.5f, (float) (2 * Math.PI * r1 / n) * 0.55f));
            for (int i = 0; i < n; i++) {
                if (fill[i] <= 0) continue;
                double a = Math.toRadians(-90 + 360.0 * (i + 0.5) / n);
                p.setColor(Ui.alpha(Ui.OXY, (float) (0.30 + 0.70 * fill[i])));
                float ra = r0 + r * 0.05f;
                cv.drawLine(cx + (float) Math.cos(a) * ra, cy + (float) Math.sin(a) * ra, cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1, p);
            }
            // now, on today's dial: a dot on the hour ring, so it never covers an hour label
            if (now > from && now < to) {
                double a = Math.toRadians(angle(now));
                p.setStyle(Paint.Style.FILL);
                p.setColor(Ui.TEXT);
                cv.drawCircle(cx + (float) Math.cos(a) * r0, cy + (float) Math.sin(a) * r0, Ui.dp(getContext(), 3.5f), p);
            }
            // hour labels
            t.setColor(Ui.TEXT_3);
            t.setTypeface(Ui.MEDIUM);
            t.setTextSize(Ui.dp(getContext(), 11));
            float off = t.getTextSize() * 0.35f;
            cv.drawText("0", cx, cy - r - label * 0.35f + off, t);
            cv.drawText("12", cx, cy + r + label * 0.55f + off, t);
            cv.drawText("6", cx + r + label * 0.5f, cy + off, t);
            cv.drawText("18", cx - r - label * 0.55f, cy + off, t);
            if (!Double.isNaN(picked)) {
                // the picked moment: a hand from the middle to the edge, and what happened then
                double a = Math.toRadians(angle(picked));
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(Ui.dp(getContext(), 2));
                p.setColor(Ui.TEXT);
                cv.drawLine(cx + (float) Math.cos(a) * r * 0.62f, cy + (float) Math.sin(a) * r * 0.62f,
                        cx + (float) Math.cos(a) * (r1 + label * 0.2f), cy + (float) Math.sin(a) * (r1 + label * 0.2f), p);
                double[] s = pickedSession >= 0 && pickedSession < sessions.size() ? sessions.get(pickedSession) : null;
                String line1 = clock(picked), line2, line3 = null;
                if (s != null) {
                    double m = (s[1] - s[0]) / 60.0;
                    line2 = clock(s[0]) + " to " + clock(s[1]) + ", " + (m < 1 ? "less than 1 min" : Pages.span(m));
                    line3 = appAt(Math.min(Math.max(picked, s[0]), s[1] - 1));
                } else {
                    line2 = pickedAsleep ? "asleep, phone not used" : "phone not used";
                }
                t.setColor(Ui.TEXT);
                t.setTypeface(Ui.LIGHT);
                t.setTextSize(r * 0.20f);
                cv.drawText(line1, cx, cy - r * 0.02f, t);
                t.setColor(s != null ? Ui.OXY : Ui.TEXT_2);
                t.setTypeface(Ui.REGULAR);
                t.setTextSize(Math.min(Ui.dp(getContext(), 13), r * 0.085f));
                cv.drawText(line2, cx, cy + r * 0.16f, t);
                if (line3 != null) {
                    t.setColor(Ui.TEXT_2);
                    cv.drawText(line3, cx, cy + r * 0.29f, t);
                }
                return;
            }
            // the total in the middle
            t.setColor(Ui.TEXT);
            t.setTypeface(Ui.LIGHT);
            t.setTextSize(r * 0.22f);
            cv.drawText(total, cx, cy + t.getTextSize() * 0.15f, t);
            t.setColor(Ui.TEXT_2);
            t.setTypeface(Ui.REGULAR);
            t.setTextSize(Math.min(Ui.dp(getContext(), 13), r * 0.09f));
            cv.drawText(sub, cx, cy + r * 0.22f, t);
        }
    }

    /**
     * Several days as rows, midnight to midnight: blue where the screen was on, the nights shaded
     * purple, a green dot at the first look after waking, the total on the right. A tap on a row
     * picks that day.
     */
    public static final class ScreenRows extends View {
        public interface Pick {
            void day(java.time.LocalDate d);
        }

        private final app.openring.data.ScreenDays.Row[] rows;
        private final java.time.LocalDate selected;
        private final Pick pick;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), t = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float downX, downY;

        public ScreenRows(Context c, app.openring.data.ScreenDays.Row[] rows, java.time.LocalDate selected, Pick pick) {
            super(c);
            this.rows = rows;
            this.selected = selected;
            this.pick = pick;
        }

        float header() {
            return Ui.dp(getContext(), 18);
        }

        float rowH() {
            return Ui.dp(getContext(), 26);
        }

        /** Height in dp for all rows and the hour labels. */
        public static int heightDp(int n) {
            return 18 + n * 26;
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth();
            float left = Ui.dp(getContext(), 46), right = Ui.dp(getContext(), 52);
            float x0 = left, x1 = w - right, bw = x1 - x0;
            float hh = header(), rh = rowH(), track = Ui.dp(getContext(), 12);
            t.setTextSize(Ui.dp(getContext(), 11));
            t.setTypeface(Ui.MEDIUM);
            t.setColor(Ui.TEXT_3);
            t.setTextAlign(Paint.Align.CENTER);
            for (int hgt = 0; hgt <= 24; hgt += 6) cv.drawText(String.valueOf(hgt), x0 + bw * hgt / 24f, hh - Ui.dp(getContext(), 6), t);
            java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("EEE d", java.util.Locale.getDefault());
            // newest day at the top, like a diary
            for (int k = 0; k < rows.length; k++) {
                app.openring.data.ScreenDays.Row row = rows[rows.length - 1 - k];
                float top = hh + k * rh, cy = top + rh / 2;
                boolean sel = row.date.equals(selected);
                if (sel) {
                    p.setColor(Ui.alpha(Ui.OXY, 0.12f));
                    r.set(0, top + 1, w, top + rh - 1);
                    cv.drawRoundRect(r, Ui.dp(getContext(), 8), Ui.dp(getContext(), 8), p);
                }
                boolean known = !Double.isNaN(row.totalMin);
                t.setTextAlign(Paint.Align.LEFT);
                t.setTypeface(sel ? Ui.MEDIUM : Ui.REGULAR);
                t.setColor(sel ? Ui.TEXT : known ? Ui.TEXT_2 : Ui.TEXT_3);
                cv.drawText(row.date.format(f), Ui.dp(getContext(), 4), cy + t.getTextSize() * 0.35f, t);
                r.set(x0, cy - track / 2, x1, cy + track / 2);
                p.setColor(Ui.alpha(Ui.LINE, 0.6f));
                cv.drawRoundRect(r, track / 2, track / 2, p);
                p.setColor(Ui.alpha(Ui.SLEEP, 0.35f));
                // by clock time, like the hour labels; a night through the repeated hour keeps its width (issue #46)
                double[] nf = row.nightFill;
                for (int i = 0; i < nf.length; i++) {
                    if (nf[i] <= 0) continue;
                    int j = i;
                    while (j < nf.length && nf[j] > 0) j++;
                    cv.drawRect(x0 + bw * i / nf.length, cy - track / 2, x0 + bw * j / nf.length, cy + track / 2, p);
                    i = j;
                }
                int n = row.fill.length;
                float step = bw / n;
                for (int i = 0; i < n; i++) {
                    if (row.fill[i] <= 0) continue;
                    p.setColor(Ui.alpha(Ui.OXY, (float) (0.35 + 0.65 * row.fill[i])));
                    cv.drawRect(x0 + i * step, cy - track / 2, x0 + (i + 1) * step + 0.5f, cy + track / 2, p);
                }
                if (!Double.isNaN(row.firstLook)) {
                    p.setColor(Ui.GOOD);
                    cv.drawCircle(x0 + (float) (bw * app.openring.core.analysis.DialMath.fraction(row.firstLook, row.from, row.to, row.zone)), cy,
                            Ui.dp(getContext(), 3.5f), p);
                }
                t.setTextAlign(Paint.Align.RIGHT);
                t.setColor(known ? (sel ? Ui.TEXT : Ui.TEXT_2) : Ui.TEXT_3);
                cv.drawText(known ? Pages.span(row.totalMin) : "--", w - Ui.dp(getContext(), 4), cy + t.getTextSize() * 0.35f, t);
            }
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (pick == null) return false;
            if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                downX = e.getX();
                downY = e.getY();
                return true;
            }
            if (e.getAction() == android.view.MotionEvent.ACTION_UP) {
                float slop = Ui.dp(getContext(), 10);
                if (Math.abs(e.getX() - downX) > slop || Math.abs(e.getY() - downY) > slop) return true;
                int k = (int) ((e.getY() - header()) / rowH());
                if (k >= 0 && k < rows.length) {
                    performClick();
                    pick.day(rows[rows.length - 1 - k].date);
                }
                return true;
            }
            return true;
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }
    }

    // ------------------------------------------------------------------ months (Trends, issue #374)

    /**
     * Trends' chart (issue #374): each period of a measure as a dot (hollow when it has few days) with the middle half of its days
     * as a band, every day as a faint dot behind them, the whole history on one axis. Touch or slide to read a period: the bubble
     * gives its name and value, {@link Pick} the full readout for the line under the chart. {@link #select} opens it touched.
     */
    public static final class Months extends Scrub {
        /** Told the period touched, -1 when the touch is taken away. */
        public interface Pick {
            void picked(int index);
        }

        private final app.openring.core.analysis.Trends.View view;
        private final int color;
        private Pick pick;
        private int selected = -1, pending = -1;
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG), day = new Paint(Paint.ANTI_ALIAS_FLAG),
                band = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG),
                line = new Paint(Paint.ANTI_ALIAS_FLAG), dayRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        public Months(Context c, app.openring.core.analysis.Trends.View view, int color) {
            super(c);
            this.view = view;
            this.color = color;
            txt.setColor(Ui.TEXT_3);
            txt.setTextSize(Ui.dp(c, 10));
            grid.setColor(Ui.LINE);
            grid.setStrokeWidth(1);
            grid.setPathEffect(new DashPathEffect(new float[] {Ui.dp(c, 3), Ui.dp(c, 4)}, 0));
            day.setColor(Ui.alpha(color, 0.28f));
            dayRing.setColor(Ui.alpha(color, 0.7f));
            dayRing.setStyle(Paint.Style.STROKE);
            dayRing.setStrokeWidth(Ui.dp(c, 1f));
            band.setColor(Ui.alpha(color, 0.30f));
            dot.setColor(color);
            ring.setColor(color);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(Ui.dp(c, 1.6f));
            line.setColor(Ui.alpha(color, 0.55f));
            line.setStrokeWidth(Ui.dp(c, 1.2f));
            line.setStyle(Paint.Style.STROKE);
        }

        public Months pick(Pick p) {
            pick = p;
            return this;
        }

        /** Opens with period {@code i} touched (the month of the day the tab showed); -1 for none. */
        public Months select(int i) {
            pending = i;
            return this;
        }

        private app.openring.core.analysis.TrendChange.Drawn drawn;
        private final Paint stepLine = new Paint(Paint.ANTI_ALIAS_FLAG), level = new Paint(Paint.ANTI_ALIAS_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG),
                lifeMark = new Paint(Paint.ANTI_ALIAS_FLAG);

        /**
         * Phase 2 of #374: the steps found (a dashed line at each, the average before and after as lines over the days they
         * come from) and the events as small marks under the chart (a span as a bar), their columns worked out in the
         * background ({@code TrendChange.drawn}); drawing only scales them. Only drawn, never changes a number.
         */
        public Months marks(app.openring.core.analysis.TrendChange.Drawn drawn) {
            this.drawn = drawn;
            stepLine.setColor(Ui.TEXT);
            stepLine.setStrokeWidth(Ui.dp(getContext(), 1.5f));
            stepLine.setStyle(Paint.Style.STROKE);
            stepLine.setPathEffect(new DashPathEffect(new float[] {Ui.dp(getContext(), 5), Ui.dp(getContext(), 4)}, 0));
            level.setColor(Ui.alpha(color, 0.9f));
            level.setStrokeWidth(Ui.dp(getContext(), 2));
            mark.setColor(Ui.TEXT_2);
            mark.setStrokeWidth(Ui.dp(getContext(), 1.5f));
            // phase 3: the picked life factor's periods, a dot in the life factors' colour above the other marks
            lifeMark.setColor(Ui.LIFE);
            return this;
        }

        /** The x of a place in columns, NaN outside the chart. */
        private static float xOf(double p, float left, float slot) {
            return Double.isNaN(p) ? Float.NaN : left + slot * (float) p;
        }

        private String label(double v) {
            return app.openring.core.analysis.Trends.value(view.measure, v, Locale.getDefault());
        }

        private float y(double v, double lo, double hi, float top, float bottom) {
            return (float) (bottom - (Math.max(lo, Math.min(hi, v)) - lo) / (hi - lo) * (bottom - top));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            double[] range = view.range();
            if (view.buckets.isEmpty() || Double.isNaN(range[0])) {
                txt.setTextAlign(Paint.Align.CENTER);
                cv.drawText("No days with a value yet", w / 2, h / 2, txt);
                return;
            }
            double lo = range[0], hi = range[1];
            double pad = Math.max((hi - lo) * 0.12, view.measure == app.openring.core.analysis.Trends.TEMP ? 0.05 : 1);
            lo -= pad;
            hi += pad;
            // a count of days (phase 3), sounds or snoring minutes (#380 phase 2) never go under none: the grid and its labels
            // start at 0, the padding below stays so a dot at 0 sits on that line, not on the chart's edge (code review of 1534c56)
            double axisLo = app.openring.core.analysis.Trends.fromZero(view.measure) ? Math.max(0, lo) : lo;
            String[] ys = {label(axisLo), label(axisLo + (hi - axisLo) * 0.5), label(hi)};
            float left = 0;
            for (String s : ys) left = Math.max(left, txt.measureText(s));
            left += Ui.dp(getContext(), 6);
            float top = Ui.dp(getContext(), 38), bottom = h - Ui.dp(getContext(), 18);
            for (int i = 0; i <= 2; i++) {
                double v = axisLo + (hi - axisLo) * i / 2;
                float yy = y(v, lo, hi, top, bottom);
                cv.drawLine(left, yy, w, yy, grid);
                txt.setTextAlign(Paint.Align.LEFT);
                cv.drawText(ys[i], 0, yy + Ui.dp(getContext(), 3), txt);
            }
            java.util.List<app.openring.core.analysis.Trends.Bucket> bs = view.buckets;
            // one column of the same width per period, its dot in the middle and its days spread over it (Trends.View.dayOffset)
            float slot = (w - left) / bs.size();
            // phase 2, behind the dots and bands (as designed; code review of f04a5c5): the average before and after each step
            // over the days it comes from, and the step as a dashed line
            if (drawn != null) {
                for (int i = 0; i < drawn.levelValue.length; i++) {
                    float a = xOf(drawn.levelFrom[i], left, slot), b = xOf(drawn.levelTo[i], left, slot);
                    if (Float.isNaN(a) || Float.isNaN(b)) continue;
                    float yy = y(drawn.levelValue[i], lo, hi, top, bottom);
                    cv.drawLine(a, yy, Math.max(b, a + 1), yy, level);
                }
                for (double p : drawn.steps) {
                    float x = xOf(p, left, slot);
                    if (!Float.isNaN(x)) cv.drawLine(x, top - Ui.dp(getContext(), 4), x, bottom, stepLine);
                }
            }
            float small = Ui.dp(getContext(), 1.6f);
            for (int i = 0; i < view.dayDates.size(); i++) {
                float dx = left + slot * (view.dayBucket.get(i) + 0.5f) + (float) (view.dayOffset.get(i) * slot);
                // phase 3: a cycle left out of the tracker's averages as a hollow small dot, whatever else its period holds
                boolean hollow = i < view.dayHollow.size() && view.dayHollow.get(i);
                cv.drawCircle(dx, y(view.dayValues.get(i), lo, hi, top, bottom), hollow ? small + Ui.dp(getContext(), 0.8f) : small, hollow ? dayRing : day);
            }
            float half = Math.max(Ui.dp(getContext(), 1.5f), Math.min(Ui.dp(getContext(), 7), slot * 0.32f));
            float[] xs = new float[bs.size()];
            float px = Float.NaN, py = Float.NaN;
            for (int i = 0; i < bs.size(); i++) {
                app.openring.core.analysis.Trends.Bucket b = bs.get(i);
                xs[i] = left + slot * (i + 0.5f);
                if (Double.isNaN(b.value)) {
                    px = Float.NaN;
                    continue;
                }
                if (!Double.isNaN(b.lo) && !Double.isNaN(b.hi) && b.n > 1) {
                    r.set(xs[i] - half, y(b.hi, lo, hi, top, bottom), xs[i] + half, y(b.lo, lo, hi, top, bottom));
                    cv.drawRoundRect(r, half, half, band);
                }
                float yy = y(b.value, lo, hi, top, bottom);
                if (!Float.isNaN(px)) cv.drawLine(px, py, xs[i], yy, line);
                px = xs[i];
                py = yy;
            }
            float rad = Math.max(Ui.dp(getContext(), 2), Math.min(Ui.dp(getContext(), 4), slot * 0.3f));
            for (int i = 0; i < bs.size(); i++) {
                app.openring.core.analysis.Trends.Bucket b = bs.get(i);
                if (Double.isNaN(b.value)) continue;
                cv.drawCircle(xs[i], y(b.value, lo, hi, top, bottom), rad, b.hollow ? ring : dot);
            }
            float base = h - Ui.dp(getContext(), 3);
            txt.setTextAlign(Paint.Align.LEFT);
            cv.drawText(app.openring.core.analysis.Trends.axisLabel(bs.get(0).start, view.period), left, base, txt);
            txt.setTextAlign(Paint.Align.RIGHT);
            cv.drawText(app.openring.core.analysis.Trends.axisLabel(bs.get(bs.size() - 1).start, view.period), w, base, txt);
            if (bs.size() > 2) {
                int m = bs.size() / 2;
                txt.setTextAlign(Paint.Align.CENTER);
                cv.drawText(app.openring.core.analysis.Trends.axisLabel(bs.get(m).start, view.period), xs[m], base, txt);
            }
            // phase 2: the events as marks under the chart (a tick for a day, a bar for a span)
            if (drawn != null) {
                float tick = Ui.dp(getContext(), 5);
                for (int i = 0; i < drawn.eventFrom.length; i++) {
                    float a = xOf(drawn.eventFrom[i], left, slot), b = xOf(drawn.eventTo[i], left, slot);
                    if (Float.isNaN(a) && Float.isNaN(b)) continue;
                    if (Float.isNaN(a)) a = left;
                    if (Float.isNaN(b)) b = w;
                    if (drawn.eventLife[i]) {
                        cv.drawCircle(a, bottom - Ui.dp(getContext(), 9), Ui.dp(getContext(), 2.2f), lifeMark);
                        continue;
                    }
                    if (drawn.eventDay[i] || b - a < 2) cv.drawLine(a, bottom - tick, a, bottom, mark);
                    else cv.drawRect(a, bottom - Ui.dp(getContext(), 3), b, bottom, mark);
                }
            }
            // the touch, or the period it opens at
            if (Float.isNaN(scrubX) && pending >= 0 && pending < bs.size()) scrubX = xs[pending];
            pending = -1;
            int now = -1;
            if (!Float.isNaN(scrubX)) {
                now = 0;
                for (int i = 1; i < xs.length; i++) if (Math.abs(xs[i] - scrubX) < Math.abs(xs[now] - scrubX)) now = i;
                app.openring.core.analysis.Trends.Bucket b = bs.get(now);
                if (!Double.isNaN(b.value)) cv.drawCircle(xs[now], y(b.value, lo, hi, top, bottom), rad + Ui.dp(getContext(), 2), b.hollow ? ring : dot);
                drawTip(cv, xs[now], Ui.dp(getContext(), 34), bottom, app.openring.core.analysis.Trends.tip(view, now, Locale.getDefault()));
            }
            if (now != selected) {
                selected = now;
                final int told = now;
                // not from inside the drawing: the line under the chart changes its text after this frame
                if (pick != null) post(new Runnable() {
                    @Override
                    public void run() {
                        pick.picked(told);
                    }
                });
            }
        }
    }

    // ------------------------------------------------------------- life factors and your nights (issue #292, phase 2)

    /**
     * The evidence of one factor (issue #292, phase 2): every night of the last 12 months on a time axis, its difference from
     * your usual as a dot, filled in {@code color} after a day with the factor, small and grey without it; zero as a line. Touch
     * reads the nearest night ({@code FactorEffect.pointText}).
     */
    public static final class EffectDots extends Scrub {
        private final app.openring.core.analysis.FactorEffect.Result r;
        private final int measure, color;
        private final java.time.LocalDate today, first;
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG), zero = new Paint(Paint.ANTI_ALIAS_FLAG),
                with = new Paint(Paint.ANTI_ALIAS_FLAG), without = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int pending = -1;

        public EffectDots(Context c, app.openring.core.analysis.FactorEffect.Result r, int measure, int color, java.time.LocalDate today) {
            super(c);
            this.r = r;
            this.measure = measure;
            this.color = color;
            this.today = today;
            this.first = today.minusDays(app.openring.core.analysis.FactorEffect.DAYS);
            txt.setColor(Ui.TEXT_3);
            txt.setTextSize(Ui.dp(c, 10));
            grid.setColor(Ui.LINE);
            grid.setStrokeWidth(1);
            grid.setPathEffect(new DashPathEffect(new float[] {Ui.dp(c, 3), Ui.dp(c, 4)}, 0));
            zero.setColor(Ui.alpha(Ui.TEXT_2, 0.7f));
            zero.setStrokeWidth(Ui.dp(c, 1));
            with.setColor(color);
            without.setColor(Ui.alpha(Ui.TEXT_3, 0.9f));
            setContentDescription("Your nights after " + r.factor.name + " and without it, touch to read them");
        }

        /** Opens with the newest night after a day with the factor touched (the screen test); nothing when there is none. */
        public EffectDots touchNewest() {
            for (int i = r.points.size() - 1; i >= 0; i--) {
                if (r.with.get(i) && !Double.isNaN(r.points.get(i).diff[measure])) {
                    pending = i;
                    break;
                }
            }
            return this;
        }

        private float x(java.time.LocalDate d, float left, float w) {
            double span = app.openring.core.analysis.FactorEffect.daysBetween(first, today);
            return (float) (left + app.openring.core.analysis.FactorEffect.daysBetween(first, d) / span * (w - left));
        }

        private float y(double v, double lo, double hi, float top, float bottom) {
            return (float) (bottom - (Math.max(lo, Math.min(hi, v)) - lo) / (hi - lo) * (bottom - top));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            double lo = 0, hi = 0;
            int n = 0;
            for (app.openring.core.analysis.FactorEffect.Point p : r.points) {
                double v = p.diff[measure];
                if (Double.isNaN(v)) continue;
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
                n++;
            }
            if (n == 0) {
                txt.setTextAlign(Paint.Align.CENTER);
                cv.drawText("No nights with a value yet", w / 2, h / 2, txt);
                return;
            }
            double pad = Math.max((hi - lo) * 0.08, measure == app.openring.core.analysis.FactorEffect.TEMP ? 0.05 : 1);
            lo -= pad;
            hi += pad;
            Locale l = Locale.getDefault();
            String top1 = app.openring.core.analysis.FactorEffect.axis(measure, hi, l), bot1 = app.openring.core.analysis.FactorEffect.axis(measure, lo, l);
            float left = Math.max(txt.measureText(top1), txt.measureText(bot1)) + Ui.dp(getContext(), 6);
            float top = Ui.dp(getContext(), 38), bottom = h - Ui.dp(getContext(), 18);
            txt.setTextAlign(Paint.Align.LEFT);
            float yt = y(hi, lo, hi, top, bottom), yb = y(lo, lo, hi, top, bottom), y0 = y(0, lo, hi, top, bottom);
            cv.drawLine(left, yt, w, yt, grid);
            cv.drawLine(left, yb, w, yb, grid);
            cv.drawText(top1, 0, yt + Ui.dp(getContext(), 3), txt);
            cv.drawText(bot1, 0, yb + Ui.dp(getContext(), 3), txt);
            cv.drawLine(left, y0, w, y0, zero);
            cv.drawText("usual", 0, y0 + Ui.dp(getContext(), 3), txt);
            float small = Ui.dp(getContext(), 1.8f), big = Ui.dp(getContext(), 3.2f);
            // the nights without first, so the nights with the factor stay on top
            for (int pass = 0; pass < 2; pass++) {
                for (int i = 0; i < r.points.size(); i++) {
                    boolean w1 = r.with.get(i);
                    if (w1 != (pass == 1)) continue;
                    double v = r.points.get(i).diff[measure];
                    if (Double.isNaN(v)) continue;
                    cv.drawCircle(x(r.points.get(i).tagDay, left, w), y(v, lo, hi, top, bottom), w1 ? big : small, w1 ? with : without);
                }
            }
            float base = h - Ui.dp(getContext(), 3);
            java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", l);
            txt.setTextAlign(Paint.Align.LEFT);
            cv.drawText(first.format(f), left, base, txt);
            txt.setTextAlign(Paint.Align.RIGHT);
            cv.drawText(today.format(f), w, base, txt);
            if (Float.isNaN(scrubX) && pending >= 0) scrubX = x(r.points.get(pending).tagDay, left, w);
            pending = -1;
            if (!Float.isNaN(scrubX)) {
                int best = -1;
                float bestD = Float.MAX_VALUE;
                for (int i = 0; i < r.points.size(); i++) {
                    if (Double.isNaN(r.points.get(i).diff[measure])) continue;
                    float d = Math.abs(x(r.points.get(i).tagDay, left, w) - scrubX);
                    // on the same spot a night with the factor wins over one without
                    if (d < bestD - 0.01f || (Math.abs(d - bestD) <= 0.01f && r.with.get(i) && best >= 0 && !r.with.get(best))) {
                        bestD = d;
                        best = i;
                    }
                }
                if (best >= 0) {
                    float bx = x(r.points.get(best).tagDay, left, w), by = y(r.points.get(best).diff[measure], lo, hi, top, bottom);
                    cv.drawCircle(bx, by, big + Ui.dp(getContext(), 2), r.with.get(best) ? with : without);
                    drawTip(cv, bx, Ui.dp(getContext(), 34), bottom, app.openring.core.analysis.FactorEffect.pointText(r, best, measure, today, l));
                }
            }
        }
    }

    /**
     * The difference of one factor and its range on one line (issue #292, phase 2): the band from the low to the high end, the
     * difference as a dot, zero as a short upright line, the ends' values under it.
     */
    public static final class EffectBar extends View {
        private final double diff, lo, hi;
        private final int measure, color;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rr = new RectF();

        public EffectBar(Context c, double diff, double lo, double hi, int measure, int color) {
            super(c);
            this.diff = diff;
            this.lo = lo;
            this.hi = hi;
            this.measure = measure;
            this.color = color;
            txt.setColor(Ui.TEXT_3);
            txt.setTextSize(Ui.dp(c, 10));
            Locale l = Locale.getDefault();
            setContentDescription("Difference " + app.openring.core.analysis.FactorEffect.axis(measure, diff, l) + ", range "
                    + app.openring.core.analysis.FactorEffect.axis(measure, lo, l) + " to " + app.openring.core.analysis.FactorEffect.axis(measure, hi, l));
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            double min = Math.min(0, lo), max = Math.max(0, hi), span = Math.max(1e-6, max - min);
            min -= span * 0.15;
            max += span * 0.15;
            float pad = Ui.dp(getContext(), 6), y = Ui.dp(getContext(), 12);
            float x0 = (float) (pad + (lo - min) / (max - min) * (w - 2 * pad)), x1 = (float) (pad + (hi - min) / (max - min) * (w - 2 * pad));
            float xz = (float) (pad + (0 - min) / (max - min) * (w - 2 * pad)), xv = (float) (pad + (diff - min) / (max - min) * (w - 2 * pad));
            p.setColor(Ui.LINE);
            rr.set(pad, y - Ui.dp(getContext(), 1.5f), w - pad, y + Ui.dp(getContext(), 1.5f));
            cv.drawRoundRect(rr, 4, 4, p);
            p.setColor(Ui.alpha(color, 0.4f));
            rr.set(x0, y - Ui.dp(getContext(), 5), x1, y + Ui.dp(getContext(), 5));
            cv.drawRoundRect(rr, Ui.dp(getContext(), 5), Ui.dp(getContext(), 5), p);
            p.setColor(Ui.TEXT_2);
            p.setStrokeWidth(Ui.dp(getContext(), 1.5f));
            cv.drawLine(xz, y - Ui.dp(getContext(), 9), xz, y + Ui.dp(getContext(), 9), p);
            p.setColor(color);
            cv.drawCircle(xv, y, Ui.dp(getContext(), 5), p);
            Locale l = Locale.getDefault();
            float ty = h - Ui.dp(getContext(), 2);
            txt.setTextAlign(Paint.Align.CENTER);
            cv.drawText("0", xz, ty, txt);
            // the ends' values, kept apart from the 0 under the line
            float gap = Ui.dp(getContext(), 14);
            if (Math.abs(x0 - xz) > gap) cv.drawText(app.openring.core.analysis.FactorEffect.axis(measure, lo, l), Math.max(txt.measureText("+00 %") / 2, x0), ty, txt);
            if (Math.abs(x1 - xz) > gap) cv.drawText(app.openring.core.analysis.FactorEffect.axis(measure, hi, l), Math.min(w - txt.measureText("+00 %") / 2, x1), ty, txt);
        }
    }
}
