package app.openring.core;

import java.util.HashMap;
import java.util.Map;

/**
 * The edit mode of the tiles (owner's wish of 20 November): Settings, Layout of the tabs, Rearrange tiles opens the tabs in an
 * edit session. Every move and fold in the session goes into this draft, for all tabs, and reaches the saved layout only with
 * Save; Reset puts the draft back to the standard layout (still to be saved); leaving without Save keeps the saved layout.
 * The device each chart shows (issue #505, phase 1b) is part of the session in the same way.
 * Plain Java, so the JVM tests run it.
 */
public final class LayoutDraft {
    private final Map<String, String> savedOrder = new HashMap<String, String>(), savedFolds = new HashMap<String, String>();
    private final Map<String, String> order = new HashMap<String, String>(), folds = new HashMap<String, String>();
    /** Which device each chart shows (issue #505, phase 1b, {@link ChartDevices}): saved and in the session, per tab. */
    private final Map<String, String> savedCharts = new HashMap<String, String>(), charts = new HashMap<String, String>();

    /** Starts from the saved layout of {@code tab} ({@code core/Layout} values, null for the standard). */
    public void load(String tab, String savedOrder, String savedFolds) {
        this.savedOrder.put(tab, empty(savedOrder));
        this.savedFolds.put(tab, empty(savedFolds));
        order.put(tab, empty(savedOrder));
        folds.put(tab, empty(savedFolds));
    }

    /**
     * Starts the chart choices of {@code tab} from the saved ones ({@link ChartDevices} values, null for none); a tab not loaded
     * has none.
     */
    public void loadCharts(String tab, String saved) {
        savedCharts.put(tab, empty(saved));
        charts.put(tab, empty(saved));
    }

    public String charts(String tab) { return charts.get(tab); }
    public void setCharts(String tab, String c) { charts.put(tab, empty(c)); }

    public String order(String tab) { return order.get(tab); }
    public String folds(String tab) { return folds.get(tab); }
    public void setOrder(String tab, String o) { order.put(tab, empty(o)); }
    public void setFolds(String tab, String f) { folds.put(tab, empty(f)); }

    /** Reset in the session: every tab in the standard order and open state, every chart on Main device; saved only with Save. */
    public void reset() {
        for (String t : Layout.TABS) {
            order.put(t, null);
            folds.put(t, null);
            charts.put(t, null);
        }
    }

    /** Whether Save would change anything (asked before leaving without saving); the order of the fold entries does not count. */
    public boolean changed() {
        for (String t : Layout.TABS) {
            if (!Layout.parse(order.get(t)).equals(Layout.parse(savedOrder.get(t)))) return true;
            if (!Layout.folds(folds.get(t)).equals(Layout.folds(savedFolds.get(t)))) return true;
            if (!ChartDevices.parse(charts.get(t)).equals(ChartDevices.parse(savedCharts.get(t)))) return true;
        }
        return false;
    }

    /** Whether every tab of the draft is in the standard layout, every chart on Main device (Reset has nothing to do then). */
    public boolean standard() {
        for (String t : Layout.TABS) if (!Layout.standard(order.get(t), folds.get(t)) || !ChartDevices.parse(charts.get(t)).isEmpty()) return false;
        return true;
    }

    private static String empty(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
