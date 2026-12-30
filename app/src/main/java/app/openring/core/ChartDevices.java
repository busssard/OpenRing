package app.openring.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Which device a chart shows (issue #505, phase 1b, the owner's answer 3 of 8 December: "remember chart choice ... in the layout
 * editor I can have a toggle between all active devices and save what device to see on a given chart"): Main device (the
 * default, the chart as the numbers are counted), Ring, Watch or Both. Display only: no number, score or stored row depends
 * on it.
 *
 * <p>The choice is kept per chart by the chart's tile key ({@link Layout#key}), per tab, as "key=word" entries between
 * {@code |} ("heart rate today=both"). Main device saves nothing, so a chart left on it stays standard. Unknown keys and words
 * are left out (read as Main device).
 */
public final class ChartDevices {
    private ChartDevices() {}

    /** The choices, in the order of the chips. */
    public static final int MAIN = 0, RING = 1, WATCH = 2, BOTH = 3;
    /** The stored words (Prefs and backups): never change them. */
    private static final String[] WORDS = {"main", "ring", "watch", "both"};
    /** The chips' names, in the order of {@link #MAIN} to {@link #BOTH}. */
    private static final String[] CHIPS = {"Main device", "Ring", "Watch", "Both"};
    /** The words of the tile menu in the layout editor. */
    private static final String[] MENU = {"Show main device", "Show ring", "Show watch", "Show both"};
    private static final char SEP = '|', EQ = '=';

    /** The label above the chips. */
    public static final String SHOW = "Show";
    /** The line under the chips for each choice. */
    private static final String KEPT = " The numbers on this card stay your main device's.";
    private static final String[] NOTES = {
        "The chart your numbers come from (Settings, Main device).",
        "Your ring alone, its gaps left empty." + KEPT,
        "Your watch alone, its gaps left empty." + KEPT,
        "Ring and watch over each other, touch reads both." + KEPT,
    };
    /** Both on the night chart (phase 1b2): two stage rows, not two lines over each other. */
    private static final String BOTH_ROWS = "Ring above, watch below, touch reads both." + KEPT;

    /** How many choices there are. */
    public static int count() {
        return WORDS.length;
    }

    /** A choice's chip ("Main device", "Ring", "Watch", "Both"); Main device for anything else. */
    public static String chip(int choice) {
        return CHIPS[valid(choice)];
    }

    /** A choice's item in the tile menu of the layout editor ("Show both"). */
    public static String menu(int choice) {
        return MENU[valid(choice)];
    }

    /** The line under the chips that says what the chart draws. */
    public static String note(int choice) {
        return NOTES[valid(choice)];
    }

    /** As {@link #note}; {@code rows}: a chart that draws Both as two rows, one above the other (the night's stages, phase 1b2). */
    public static String note(int choice, boolean rows) {
        return rows && valid(choice) == BOTH ? BOTH_ROWS : note(choice);
    }

    /** A choice that is one of the four, else {@link #MAIN}. */
    public static int valid(int choice) {
        return choice >= MAIN && choice <= BOTH ? choice : MAIN;
    }

    /** The stored word of a choice. */
    public static String word(int choice) {
        return WORDS[valid(choice)];
    }

    /** The choice of a stored word, -1 for an unknown word or null. */
    public static int of(String word) {
        if (word == null) return -1;
        for (int i = 0; i < WORDS.length; i++) if (WORDS[i].equals(word.trim())) return i;
        return -1;
    }

    /**
     * The saved choices of one tab: chart key to choice, in the saved order. Entries that are not a real key ({@link
     * Layout#valid}) with a known word other than Main device are left out; a key named twice keeps its last word.
     */
    public static Map<String, Integer> parse(String saved) {
        Map<String, Integer> out = new LinkedHashMap<String, Integer>();
        if (saved == null || saved.isEmpty()) return out;
        int start = 0;
        for (int i = 0; i <= saved.length(); i++) {
            if (i < saved.length() && saved.charAt(i) != SEP) continue;
            String e = saved.substring(start, i);
            start = i + 1;
            int eq = e.lastIndexOf(EQ);
            if (eq <= 0) continue;
            String k = e.substring(0, eq).trim();
            int v = of(e.substring(eq + 1));
            if (!Layout.valid(k) || v < 0) continue;
            out.remove(k);
            if (v != MAIN) out.put(k, v);
        }
        return out;
    }

    /** The choices as they are saved; null when there is none (the tab is standard). */
    public static String join(Map<String, Integer> choices) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Integer> e : choices.entrySet()) {
            if (!Layout.valid(e.getKey()) || e.getValue() == null) continue;
            int v = e.getValue();
            if (v <= MAIN || v > BOTH) continue;
            if (b.length() > 0) b.append(SEP);
            b.append(e.getKey()).append(EQ).append(WORDS[v]);
        }
        return b.length() == 0 ? null : b.toString();
    }

    /** The choice of the chart {@code key}: its saved one, else Main device. */
    public static int get(String saved, String key) {
        Integer v = parse(saved).get(key);
        return v == null ? MAIN : v;
    }

    /**
     * {@code saved} with the chart {@code key} set to {@code choice} (the newest change last); Main device removes it. Null when
     * no choice is left. A key that is not a real key changes nothing.
     */
    public static String set(String saved, String key, int choice) {
        Map<String, Integer> m = parse(saved);
        if (Layout.valid(key)) {
            m.remove(key);
            int v = valid(choice);
            if (v != MAIN) m.put(key, v);
        }
        return join(m);
    }

    /**
     * The choice a chart draws: the saved one when both devices have data for it ({@code both}), else Main device (people
     * with one device, or a day with only one, see the chart as before; the saved choice stays for the next such day).
     */
    public static int shown(int choice, boolean both) {
        return both ? valid(choice) : MAIN;
    }

    /** The legend under a chart: not there at all ({@link #LEGEND_GONE}), its room kept but empty, or shown. */
    public static final int LEGEND_GONE = 0, LEGEND_ROOM = 1, LEGEND_SHOWN = 2;

    /**
     * The "Ring, Watch" legend under a chart for the choice drawn ({@code shown}): shown only for Both on a chart of two lines in
     * the devices' colours, its room kept under the other choices so the page does not move. A chart that draws Both as two
     * named rows ({@code rows}, the night chart) never has the legend: the rows carry the names (#661).
     */
    public static int legend(int shown, boolean rows) {
        if (rows) return LEGEND_GONE;
        return valid(shown) == BOTH ? LEGEND_SHOWN : LEGEND_ROOM;
    }

    /** Every text of the chips, for the tests. */
    public static String[] texts() {
        String[] out = new String[CHIPS.length + MENU.length + NOTES.length + 2];
        int k = 0;
        for (String s : CHIPS) out[k++] = s;
        for (String s : MENU) out[k++] = s;
        for (String s : NOTES) out[k++] = s;
        out[k++] = BOTH_ROWS;
        out[k] = SHOW;
        return out;
    }
}
