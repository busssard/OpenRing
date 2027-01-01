package app.openring.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Which device counts for each value (issue #505, phase 2a, the owner's answer 1 of 8 December: "Best sensor per value makes
 * sense. Maybe with a manual override in settings"). Settings, Main device: the top choice is Best for each (the default for
 * everyone who never picked one), Ring, Watch or Phone; under it one row per value can be set to another device. Display only:
 * nothing stored changes, the device not chosen still fills the time the chosen one was not worn ({@link MainDevice#numbers}).
 *
 * <p>Saved in one Prefs text as "key=word" entries between {@code |} ("main=best|sleep=watch"): {@code main=best} for Best for
 * each, and a row only when it differs from what the top choice gives. Unknown keys and words are left out. The main device
 * itself stays in its own key ({@code main_device}, codes of {@link MainDevice}), so an older version reads it as before.
 *
 * <p>With the default choices every value comes from exactly the device it came from before (the ring first): Best for each is
 * {@link MainDevice#defaultMain}, a picked device is that device for every value, as before. Steps keep following the top choice
 * in this phase (2b brings their own rule).
 */
public final class DeviceValues {
    private DeviceValues() {}

    /** The values with a row in Settings, in their order. */
    public static final int SLEEP = 0, HEART = 1, STEPS = 2, WORKOUTS = 3;
    /** The top choice Best for each (never stored as a main device code). */
    public static final int BEST = -1;
    /** The stored keys of the rows that can be set (Prefs and backups): never change them. */
    private static final String[] KEYS = {"sleep", "heart"};
    /** The key of the top choice's entry, and its one word. */
    public static final String MAIN_KEY = "main", BEST_WORD = "best";
    private static final char SEP = '|', EQ = '=';

    /** The stored key of a value's row ("sleep", "heart"), null for a value without a choice. */
    public static String key(int value) {
        return value == SLEEP || value == HEART ? KEYS[value] : null;
    }

    /** The stored word of a device ("ring", "watch", "phone"). */
    public static String word(int device) {
        return device == MainDevice.WATCH ? "watch" : device == MainDevice.PHONE ? "phone" : "ring";
    }

    /** The device of a stored word for a row (ring or watch: the values with a row have no phone), -1 for anything else. */
    public static int device(String word) {
        if (word == null) return -1;
        String w = word.trim();
        if ("ring".equals(w)) return MainDevice.RING;
        if ("watch".equals(w)) return MainDevice.WATCH;
        return -1;
    }

    /**
     * The saved entries: "main" to "best" when Best for each was picked, each row's key to its device's word. Entries with an
     * unknown key or word are left out; a key named twice keeps its last word.
     */
    public static Map<String, String> parse(String saved) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        if (saved == null || saved.isEmpty()) return out;
        int start = 0;
        for (int i = 0; i <= saved.length(); i++) {
            if (i < saved.length() && saved.charAt(i) != SEP) continue;
            String e = saved.substring(start, i);
            start = i + 1;
            int eq = e.indexOf(EQ);
            if (eq <= 0) continue;
            String k = e.substring(0, eq).trim(), v = e.substring(eq + 1).trim();
            if (!known(k, v)) continue;
            out.remove(k);
            out.put(k, v);
        }
        return out;
    }

    /** A key and word that may be saved. */
    public static boolean known(String key, String word) {
        if (key == null || word == null) return false;
        if (MAIN_KEY.equals(key)) return BEST_WORD.equals(word.trim());
        for (String k : KEYS) if (k.equals(key)) return device(word) >= 0;
        return false;
    }

    /** The entries as they are saved; null when there is none. */
    public static String join(Map<String, String> entries) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : entries.entrySet()) {
            if (!known(e.getKey(), e.getValue())) continue;
            if (b.length() > 0) b.append(SEP);
            b.append(e.getKey()).append(EQ).append(e.getValue().trim());
        }
        return b.length() == 0 ? null : b.toString();
    }

    /** Best for each is picked ({@code main=best}). */
    public static boolean best(String saved) {
        return parse(saved).containsKey(MAIN_KEY);
    }

    /**
     * The top choice: {@link #BEST} when Best for each was picked or no main device was ever picked ({@code stored} -1, as
     * {@code Prefs.mainDeviceStored}), else the stored main device.
     */
    public static int top(String saved, int stored) {
        return best(saved) || stored < 0 ? BEST : MainDevice.valid(stored);
    }

    /** {@code saved} with Best for each picked ({@code on}) or not (a device picked); the rows stay. Null when nothing is left. */
    public static String withBest(String saved, boolean on) {
        Map<String, String> m = parse(saved);
        m.remove(MAIN_KEY);
        if (on) {
            // first, so the saved text reads as the screen does
            Map<String, String> out = new LinkedHashMap<String, String>();
            out.put(MAIN_KEY, BEST_WORD);
            out.putAll(m);
            m = out;
        }
        return join(m);
    }

    /**
     * {@code saved} after a tap on a top chip: Best for each ({@code best}) or a device, with {@code main} the main device shown
     * after it ({@link MainDevice#shown}). The rows stay, but a row that now equals what the new top choice gives is dropped, so
     * the saved text never holds a row the screen shows as the default (review of #664: a row shown without "Your choice" came
     * back after the next switch). Null when nothing is left.
     */
    public static String pick(String saved, boolean best, int main, boolean ring, boolean watch) {
        Map<String, String> m = parse(withBest(saved, best));
        for (int v = SLEEP; v <= HEART; v++) {
            String k = key(v);
            int r = device(m.get(k));
            if (r >= 0 && r == rowDefault(v, main, ring, watch)) m.remove(k);
        }
        return join(m);
    }

    /** The row of {@code value} as saved, -1 for none. */
    public static int row(String saved, int value) {
        String k = key(value);
        return k == null ? -1 : device(parse(saved).get(k));
    }

    /**
     * The device a value comes from by the top choice alone, as before this phase: the main device shown ({@code main}, from
     * {@link MainDevice#shown}). Sleep and the heart rate of the day have no phone: with the phone as main device the ring comes
     * first, then the watch, as {@link MainDevice#nightFrom} and {@link MainDevice#numbers} take them. -1 when neither is there.
     */
    public static int rowDefault(int value, int main, boolean ring, boolean watch) {
        if (value == WORKOUTS) return watch ? MainDevice.WATCH : -1;
        if (value == STEPS) return main;
        if (main == MainDevice.WATCH && watch) return MainDevice.WATCH;
        if (main == MainDevice.RING && ring) return MainDevice.RING;
        return ring ? MainDevice.RING : watch ? MainDevice.WATCH : -1;
    }

    /**
     * {@code saved} with the row of {@code value} set to {@code device}; the device the top choice gives ({@code main}, the main
     * device shown) removes the row, so a row left as it is saves nothing. Null when nothing is left. A value without a row, or a
     * device that is not ring or watch, changes nothing.
     */
    public static String set(String saved, int value, int device, int main, boolean ring, boolean watch) {
        Map<String, String> m = parse(saved);
        String k = key(value);
        if (k != null && (device == MainDevice.RING || device == MainDevice.WATCH)) {
            m.remove(k);
            if (device != rowDefault(value, main, ring, watch)) m.put(k, word(device));
        }
        return join(m);
    }

    /**
     * The device that acts as main device for {@code value}: its row when one is saved and that device is there ({@code ring},
     * {@code watch}), else {@code main} (the main device shown, as before). So without a row, or with only one device, every
     * value has exactly the main device of before.
     */
    public static int from(int value, String saved, int main, boolean ring, boolean watch) {
        int r = row(saved, value);
        if (r == MainDevice.RING && ring || r == MainDevice.WATCH && watch) return r;
        return main;
    }

    /** The device each value comes from, for one day load: {@link MainDevice#of} reads it. */
    public static final class Choice {
        /** The device acting as main device for the night ({@link MainDevice#nightFrom}), the heart rate line and steps. */
        public final int night, heart, steps;

        public Choice(int night, int heart, int steps) {
            this.night = night;
            this.heart = heart;
            this.steps = steps;
        }

        /** Every value from {@code main}: the one main device of before. */
        public static Choice all(int main) {
            return new Choice(main, main, main);
        }

        /** One device for every value. */
        public boolean single() {
            return night == steps && heart == steps;
        }
    }

    /** The choice of a day load: the main device shown ({@code main}) and the saved rows, for the devices there. */
    public static Choice choice(String saved, int main, boolean ring, boolean watch) {
        return new Choice(from(SLEEP, saved, main, ring, watch), from(HEART, saved, main, ring, watch), main);
    }

    // ------------------------------------------------------------------------------------------ texts

    /** The title of the fold in Settings. */
    public static final String TITLE = "Main device";
    /** The top chip of Best for each. */
    public static final String BEST_CHIP = "Best for each";
    /** The rows' names. */
    private static final String[] NAMES = {"Sleep and its stages", "Heart rate of the day", "Steps", "Workouts"};
    /** The rows' names in the status line ("sleep from your watch"). */
    private static final String[] SHORT = {"sleep", "heart rate"};

    /** A row's name. */
    public static String name(int value) {
        return value >= SLEEP && value <= WORKOUTS ? NAMES[value] : NAMES[SLEEP];
    }

    /**
     * The fold's status line: "Best for each value", the main device's line ("Ring", "Phone (steps only)"), and every row that
     * differs from it ("Ring, sleep from your watch").
     */
    public static String status(int top, int main, String saved, boolean ring, boolean watch) {
        StringBuilder b = new StringBuilder(top == BEST ? "Best for each value" : MainDevice.mainLine(main));
        for (int v = SLEEP; v <= HEART; v++) {
            int r = row(saved, v);
            if (r < 0 || !(r == MainDevice.RING && ring || r == MainDevice.WATCH && watch)) continue;
            if (r == rowDefault(v, main, ring, watch)) continue;
            b.append(", ").append(SHORT[v]).append(" from ").append(MainDevice.name(r));
        }
        return b.toString();
    }

    /** The line under a row: why its device counts, and how to go back after a change ({@code changed}). */
    public static String rowLine(int value, int device, int byDefault, boolean changed) {
        return rowLine(value, device, byDefault, changed, false);
    }

    /**
     * As above; {@code best}: the top choice is Best for each, so no main device chip is lit and the Steps row names its device
     * (steps keep the device of before in this phase).
     */
    public static String rowLine(int value, int device, int byDefault, boolean changed, boolean best) {
        if (value == STEPS && best) return "For now from " + MainDevice.name(device) + "; the others fill the time it was not worn.";
        String why;
        switch (value) {
            case SLEEP:
                why = device == MainDevice.WATCH ? "Also the sleep score and the night's lowest heart rate. Your watch's own stages; a night only your ring recorded still shows."
                        : "Also the sleep score and the night's lowest heart rate. Best: your ring measures at the finger every 5 minutes. A night only your watch recorded still shows.";
                break;
            case HEART:
                why = device == MainDevice.WATCH ? "Your watch measures about every 10 to 30 minutes; your ring fills the time the watch was not worn."
                        : "Best: your ring measures every 5 minutes, the watch about every 10 to 30. The other one fills the time it was not worn.";
                break;
            case STEPS:
                why = "Follows the main device above; the others fill the time it was not worn.";
                break;
            default:
                why = "Only your watch records workouts.";
                break;
        }
        if (!changed) return why;
        return why + " Your choice. Tap " + MainDevice.label(byDefault) + " to go back.";
    }

    /** Every fixed text, for the tests (no dashes as punctuation). */
    public static String[] texts() {
        return new String[] {TITLE, BEST_CHIP, NAMES[0], NAMES[1], NAMES[2], NAMES[3], "Best for each value", rowLine(STEPS, MainDevice.RING, MainDevice.RING, false, true)};
    }
}
