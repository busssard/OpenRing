package app.openring.core.withings;

import java.util.HashMap;
import java.util.Map;

/**
 * The cards of the watch setup (issue #251) and what changes them: each step's state and note, Android's pairing
 * messages and the setup session's steps. Plain Java so the decisions are tested on the JVM; {@code ui/WatchSetupActivity}
 * reads Android (the bond state, the saved watch) and draws.
 *
 * <p>Pairing (issue #608): only the device being paired now counts. Android's message about another device (the first
 * one tapped before Find another watch) is ignored, and when the screen comes back while the pairing waits, Android's
 * bond state now ends it. Sessions (issue #416): every step of a setup session goes through {@link #begin},
 * {@link #progress} and {@link #finished}, so a screen opened later that replays them from {@link SetupRun} shows the
 * same cards as the screen that started it.
 */
public final class SetupSteps {
    /** The setup's cards, in order. */
    public static final String FIND = "find", PAIR = "pair", SIGN = "sign", SEND = "send", FIRST = "first", DONE = "done";
    public static final String[] CARDS = {FIND, PAIR, SIGN, SEND, FIRST, DONE};
    public static final int WAITING = 0, RUNNING = 1, OK = 2, FAILED = 3;

    /** Android's bond states (the values of {@code BluetoothDevice.BOND_NONE}, {@code BOND_BONDING} and {@code BOND_BONDED}). */
    public static final int BOND_NONE = 10, BOND_BONDING = 11, BOND_BONDED = 12;

    public static final String PAIRED = "Paired with this phone";
    public static final String NOT_PAIRED = "Not paired. Accept the request on the phone, keep the watch close, and tap Retry.";
    public static final String PAIR_WAIT = "Waiting for the pairing";
    public static final String PAIR_NOT_STARTED = "Android did not start the pairing. Tap Retry.";
    public static final String CONNECTING = "Connecting";
    public static final String TOOK = "The watch took the setup";
    public static final String SYNCED = "Synced. The watch page shows what came.";
    public static final String ACCEPTED = "Accepted";

    private final Map<String, Integer> state = new HashMap<String, Integer>();
    private final Map<String, String> note = new HashMap<String, String>();
    /** The address Android is pairing for this screen now; null when no pairing waits. */
    private String pairing;
    /** Find another watch was tapped and no watch picked since: the saved watch does not fill the find step again. */
    private boolean choosing;

    public int state(String k) {
        Integer s = state.get(k);
        return s == null ? WAITING : s;
    }

    public String note(String k) {
        return note.get(k);
    }

    public void set(String k, int s, String n) {
        state.put(k, s);
        if (n != null) note.put(k, n);
        else note.remove(k);
    }

    /** Every step done (demo mode). */
    public void allDone() {
        for (String k : CARDS) set(k, OK, null);
    }

    // ------------------------------------------------------------------------------------------ find and pair

    /** Find another watch: every step back to waiting, a pairing still waiting is forgotten. */
    public void findAgain() {
        for (String k : CARDS) set(k, WAITING, null);
        pairing = null;
        choosing = true;
    }

    /** A watch was tapped in the list. */
    public void picked(String shown) {
        choosing = false;
        set(FIND, OK, shown);
    }

    /** True after Find another watch until a watch is tapped: the saved watch must not fill in the steps again. */
    public boolean choosing() {
        return choosing;
    }

    /** Android was asked to pair {@code address}: {@code started} is what {@code createBond} answered. */
    public void pairStarted(String address, boolean started) {
        pairing = started ? address : null;
        set(PAIR, started ? RUNNING : FAILED, started ? PAIR_WAIT : PAIR_NOT_STARTED);
    }

    /** Android could not be asked (no adapter, an error): the step fails with {@code why}. */
    public void pairFailed(String why) {
        pairing = null;
        set(PAIR, FAILED, why);
    }

    /** The address a waiting pairing is for, or null. */
    public String pairing() {
        return pairing;
    }

    /**
     * Android's message that a bond changed. Only the device being paired now counts (issue #608: the listener kept the
     * first device's address, so after Find another watch the second watch's pairing never ended). True when a card changed.
     */
    public boolean bond(String address, int bond) {
        if (pairing == null || address == null || !pairing.equalsIgnoreCase(address)) return false;
        if (bond == BOND_BONDED) {
            pairing = null;
            set(PAIR, OK, PAIRED);
            return true;
        }
        if (bond == BOND_NONE) {
            pairing = null;
            set(PAIR, FAILED, NOT_PAIRED);
            return true;
        }
        return false; // still bonding
    }

    /**
     * The screen is in front again (the pairing dialog closed): while the pairing waits, Android's bond state of the watch
     * now ends it, in case its message came while nobody listened. {@code bond} is -1 when Android could not say.
     */
    public boolean resumed(String address, int bond) {
        if (state(PAIR) != RUNNING) return false;
        if (pairing == null) {
            // a running step without a pairing of this screen cannot end by a message: back to Pair
            set(PAIR, WAITING, null);
            return true;
        }
        return bond(address, bond);
    }

    /**
     * What the phone already knows about the saved watch at {@code address}: it is found, its bond, a setup sent before
     * ({@code setupSent}) and a sync after it ({@code synced}). Leaves a waiting pairing alone, and does nothing after Find
     * another watch until a watch is picked; while {@code sessionRunning} the setup steps are the session's.
     */
    public void known(String address, String name, int bond, boolean setupSent, boolean synced, boolean sessionRunning) {
        if (address == null || choosing) return;
        if (state(FIND) != OK) set(FIND, OK, name != null ? name : "Saved");
        if (state(PAIR) == RUNNING) resumed(address, bond);
        else set(PAIR, bond == BOND_BONDED ? OK : WAITING, bond == BOND_BONDED ? PAIRED : null);
        if (setupSent && !sessionRunning) {
            for (String k : new String[] {SIGN, SEND}) if (state(k) == WAITING) set(k, OK, null);
            if (state(FIRST) == WAITING && synced) set(FIRST, OK, null);
            if (state(DONE) == WAITING) set(DONE, OK, null);
        }
    }

    // ------------------------------------------------------------------------------------------ the setup session

    /** Which card a session step belongs to. */
    public static String cardOf(String key) {
        if (Session.HELLO.equals(key) || Session.SIGN_IN.equals(key)) return SIGN;
        if (Session.ACTIVITY.equals(key) || Session.MOVEMENT.equals(key) || Session.HEART.equals(key)) return FIRST;
        return SEND;
    }

    /** Send the setup started: the steps from the sign in on wait, the sign in connects. */
    public void begin() {
        for (String k : new String[] {SIGN, SEND, FIRST, DONE}) set(k, WAITING, null);
        set(SIGN, RUNNING, CONNECTING);
    }

    /** One step of the session ({@link Session#STARTED}, {@link Session#DONE} or {@link Session#FAILED}). */
    public void progress(String key, int s) {
        String card = cardOf(key);
        if (s == Session.STARTED) {
            // the watch went past the sign in: it was answered (or not asked for)
            if (!SIGN.equals(card) && state(SIGN) != OK) set(SIGN, OK, null);
            if (FIRST.equals(card) && state(SEND) != OK) set(SEND, state(SEND) == FAILED ? FAILED : OK, null);
            set(card, RUNNING, "Sending: " + key);
        } else if (s == Session.FAILED) {
            set(card, FAILED, null);
        } else if (WatchSetup.FINISHED.equals(key)) {
            set(SEND, OK, TOOK);
        } else if (Session.SIGN_IN.equals(key)) {
            set(SIGN, OK, ACCEPTED);
        } else if (Session.HEART.equals(key)) {
            set(FIRST, OK, null);
        }
    }

    /** The session ended: null for success, otherwise its sentence on the step that failed or ran. */
    public void finished(String result) {
        if (result == null) {
            set(SIGN, OK, note(SIGN));
            set(SEND, OK, TOOK);
            set(FIRST, OK, SYNCED);
            set(DONE, OK, null);
            return;
        }
        for (String k : new String[] {SIGN, SEND, FIRST}) {
            if (state(k) == FAILED || state(k) == RUNNING) {
                set(k, FAILED, result);
                return;
            }
        }
        set(SIGN, FAILED, result);
    }
}
