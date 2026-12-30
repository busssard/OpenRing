package app.openring.ui;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.openring.core.BothDevices;
import app.openring.core.ChartDevices;
import app.openring.core.MainDevice;
import app.openring.core.analysis.TS;

/**
 * Ring and watch worn together on the charts (issue #505, phase 1b): the chip row "Main device, Ring, Watch, Both" above a
 * chart, shown only on a day where both devices have data for it, the choice saved per chart by its tile key (in the session's
 * draft while Rearrange tiles is open, {@link Tiles#chartOf}), and the legend under a chart with both lines. What each choice
 * draws is picked in {@code core/BothDevices.lines}; the numbers on the card never depend on it. Display only.
 */
final class BothViews {
    private BothViews() {}

    /** Builds the chart for the lines of a choice (the page's own chart for Main device). */
    interface Draw {
        View chart(BothDevices.Lines lines);
    }

    /** A device's colour on the charts, the colour of its icon ({@link DeviceIcon}): ring violet, watch blue. */
    static int color(int device) {
        return device == MainDevice.WATCH ? Ui.OXY : device == MainDevice.PHONE ? Ui.ACTIVE : Ui.SLEEP;
    }

    /**
     * The chart of {@code card} with its chips: a box with the chip row and the line under it (only when {@code both}), the chart
     * ({@code heightDp} high, built by {@code draw}) and, for Both, the legend. Without data from both the box holds only the
     * Main device chart, so the card looks as before. {@code key} is the card's tile key on {@code tab}; the tile's menu in the
     * layout editor gets the same choice ({@link Tiles.Spec#chart}).
     */
    static LinearLayout chooser(final Context c, LinearLayout card, final int tab, final String key, final boolean both,
            final TS main, final TS ring, final TS watch, final int heightDp, final Draw draw) {
        return chooser(c, card, tab, key, both, main, ring, watch, new int[] {heightDp, heightDp, heightDp, heightDp}, false, draw);
    }

    /**
     * As above with a height for each choice ({@code heightsDp}, in the order of {@link ChartDevices#MAIN} to {@link
     * ChartDevices#BOTH}: the night chart is taller with two stage rows, phase 1b2) and {@code rows}: the chart draws Both as two
     * rows, one above the other, which the line under the chips says ({@link ChartDevices#note(int, boolean)}). The page moves
     * only when the chart's own height changes; the line under the chips keeps the height of the longest.
     */
    static LinearLayout chooser(final Context c, LinearLayout card, final int tab, final String key, final boolean both,
            final TS main, final TS ring, final TS watch, final int[] heightsDp, final boolean rows, final Draw draw) {
        final LinearLayout box = Ui.vbox(c);
        final LinearLayout holder = Ui.vbox(c);
        if (!both) {
            holder.addView(draw.chart(BothDevices.lines(ChartDevices.MAIN, false, main, ring, watch)), Ui.sized(c, -1, heightsDp[ChartDevices.MAIN]));
            box.addView(holder, Ui.matchWrap());
            return box;
        }
        final int[] current = {ChartDevices.valid(Tiles.chartOf(c, tab, key))};
        box.addView(Ui.text(c, ChartDevices.SHOW, 11, Ui.TEXT_3, Ui.MEDIUM));
        box.addView(Ui.gap(c, 4));
        LinearLayout row = Ui.hbox(c);
        final TextView[] chips = new TextView[ChartDevices.count()];
        // every choice's line in one cell, only the picked one visible: the cell keeps the height of the longest, so the chart
        // and the card below do not move when another chip is picked (review of #547)
        final android.widget.FrameLayout note = new android.widget.FrameLayout(c);
        final TextView[] notes = new TextView[ChartDevices.count()];
        for (int i = 0; i < notes.length; i++) {
            notes[i] = Ui.text(c, ChartDevices.note(i, rows), 11, Ui.TEXT_3, Ui.REGULAR);
            note.addView(notes[i], new android.widget.FrameLayout.LayoutParams(-1, -2));
        }
        // the legend keeps its room under every choice, shown only for Both (the two lines' colours); a chart of two named rows
        // (the night chart) has none, its rows carry the names (#661)
        final View legend = legend(c, MainDevice.RING, MainDevice.WATCH);
        final Runnable[] show = new Runnable[1];
        show[0] = new Runnable() {
            @Override
            public void run() {
                int k = current[0];
                for (int j = 0; j < chips.length; j++) {
                    Ui.outline(c, chips[j], j == k ? Ui.SLEEP : Ui.TEXT_3);
                    chips[j].setSelected(j == k);
                }
                for (int j = 0; j < notes.length; j++) notes[j].setVisibility(j == k ? View.VISIBLE : View.INVISIBLE);
                holder.removeAllViews();
                BothDevices.Lines l = BothDevices.lines(k, true, main, ring, watch);
                holder.addView(draw.chart(l), Ui.sized(c, -1, heightsDp[l.shown]));
                int lg = ChartDevices.legend(l.both() ? ChartDevices.BOTH : ChartDevices.MAIN, rows);
                legend.setVisibility(lg == ChartDevices.LEGEND_SHOWN ? View.VISIBLE : lg == ChartDevices.LEGEND_ROOM ? View.INVISIBLE : View.GONE);
            }
        };
        for (int i = 0; i < chips.length; i++) {
            final int k = i;
            chips[i] = Ui.button(c, ChartDevices.chip(i), Ui.TEXT_3, false);
            chips[i].setTextSize(12);
            chips[i].setSingleLine(true);
            chips[i].setEllipsize(TextUtils.TruncateAt.END);
            int ph = Ui.dp(c, 4), pv = Ui.dp(c, 7);
            chips[i].setPadding(ph, pv, ph, pv);
            chips[i].setContentDescription(ChartDevices.menu(i));
            chips[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (k == current[0]) return;
                    current[0] = k;
                    Tiles.setChartOf(c, tab, key, k);
                    show[0].run();
                }
            });
            // "Main device" is the longest name: a wider chip, so every name fits on a small phone
            LinearLayout.LayoutParams lp = Ui.weight(i == ChartDevices.MAIN ? 1.5f : 1f);
            lp.setMargins(Ui.dp(c, 2), 0, Ui.dp(c, 2), 0);
            row.addView(chips[i], lp);
        }
        box.addView(row, Ui.matchWrap());
        box.addView(Ui.gap(c, 4));
        box.addView(note, Ui.matchWrap());
        box.addView(Ui.gap(c, 6));
        box.addView(holder, Ui.matchWrap());
        box.addView(legend);
        show[0].run();
        // the layout editor's toggle of the devices: the tile menu picks the same choice (owner's answer 3 of 8 December)
        Tiles.spec(card).chart = new Tiles.Chart() {
            @Override
            public int choice() {
                return current[0];
            }

            @Override
            public void pick(int choice) {
                int k = ChartDevices.valid(choice);
                if (k == current[0]) return;
                current[0] = k;
                Tiles.setChartOf(c, tab, key, k);
                show[0].run();
            }
        };
        return box;
    }

    /** "● Ring  ● Watch" in the devices' colours, under a chart with both lines. */
    static View legend(Context c, int a, int b) {
        LinearLayout row = Ui.hbox(c);
        row.setPadding(0, Ui.dp(c, 4), 0, 0);
        row.addView(Ui.text(c, "\u25CF " + MainDevice.label(a) + "   ", 12, color(a), Ui.MEDIUM));
        row.addView(Ui.text(c, "\u25CF " + MainDevice.label(b), 12, color(b), Ui.MEDIUM));
        row.setContentDescription(MainDevice.label(a) + " and " + MainDevice.label(b).toLowerCase(java.util.Locale.ROOT) + " lines");
        return row;
    }

    /**
     * A heart rate line chart for a choice other than Main device: one device alone in the heart colour, or Both (the ring's
     * line in its colour without fill, the watch's over it). A watch's line bridges at most {@link BothDevices#WATCH_GAP_S}.
     * The caller adds the zone, the bands and the labels its chart has.
     */
    static Charts.LineChart heart(Context c, BothDevices.Lines l, double from, double to) {
        if (l.both()) {
            return new Charts.LineChart(c, l.a, from, to, color(l.deviceA)).noFill().unit(" bpm")
                    .both(l.b, color(l.deviceB), l.deviceA, l.deviceB).gap2(BothDevices.WATCH_GAP_S);
        }
        Charts.LineChart ch = new Charts.LineChart(c, l.a, from, to, Ui.HEART).unit(" bpm");
        if (l.deviceA == MainDevice.WATCH) ch.gap(BothDevices.WATCH_GAP_S);
        return ch;
    }
}
