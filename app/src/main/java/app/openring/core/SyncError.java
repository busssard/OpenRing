package app.openring.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns the technical text of a failed ring task into one plain sentence that says what to do: a sync (issue #47),
 * pairing in Setup, the ring actions in Settings, live heart rate and game motion (issue #60). The raw text stays in
 * the Bluetooth log and in the data check; only the screens show the sentence.
 */
public final class SyncError {
    private SyncError() {}

    public enum Kind { BLUETOOTH_OFF, NO_BLUETOOTH, NOT_FOUND, NOT_REACHED, BROKE_OFF, CONNECTION_SETUP, PAIRING, NOT_A_RING,
        KEY_REFUSED, RING_RESET, NO_KEY, KEY_UNREADABLE, BUSY, STOPPED, DEMO, KEY_EXISTS, KEY_NOT_TAKEN, KEY_NOT_KEPT, KEY_NOT_SAVED, NOT_SAVED, RESET_NOT_SENT, RESET_UNCONFIRMED, SERIAL_MISMATCH, OTHER_RING, BOND_LOST, REANALYSING, STORAGE, COUNTER_AHEAD, UNKNOWN }

    /** What the ring was doing: a sync, pairing in Setup, an action in Settings, live heart rate or game motion. */
    public enum Task { SYNC, PAIR, ACTION, LIVE }

    /** Names the place of the button by the section and button titles themselves, so it follows them (issue #605). */
    public static final String SETUP_AGAIN = "Set it up again in Settings, " + SettingsBlocks.RING_TITLE + ", " + SettingsBlocks.USE_OTHER_RING + ".";
    /** Added on the main screen, whose line then opens the Ring block (issue #605). */
    public static final String TAP_RING = "Tap here to go there.";
    /** A reset request that went out without a confirmed write (review of #622): the key stays, a sync tells. */
    public static final String RESET_UNCONFIRMED_TEXT = "The app could not confirm the reset. Your key is still saved. Sync once: if the ring was reset, the app says so.";
    public static final String DETAILS = "Details are in Settings, Help and diagnostics, Data check and log.";

    static final String SERIAL_PREFIX = "Refusing: the ring that answered is";
    /** Factory reset: the serial typed is the saved one, but another ring answered (RingManager). */
    public static final String OTHER_RING_PREFIX = "Refusing: a different ring answered";

    /**
     * A ring the scan found refused the key, and no new scan runs (issue #241, {@code core/RingConnect.refused}): someone
     * else's ring answered, not the person's. Read as {@link Kind#OTHER_RING}, not as a key to set up again.
     */
    public static final String OTHER_RINGS = "A different ring answered and refused the key";

    /** The background job's scan found a ring this phone was never paired with (issue #232): it does not ask to pair. */
    public static final String NOT_PAIRED_RING = "A different ring answered (not paired with this phone)";

    /**
     * The phone holds no bond with the saved ring and the background job, which nobody watches, does not ask to pair
     * (issue #232). Read as {@link Kind#BOND_LOST}, not tried again within the sync.
     */
    public static final String BOND_LOST = "The bond with the ring is gone, a background sync does not ask to pair";

    /** The games draw the ring state in at most this many lines of this many characters. */
    public static final int GAME_LINES = 3, GAME_LINE = 44;

    /** The games' ring state when the ring sent no motion in the first seconds; fits the lines above (issue #90). */
    public static final String GAME_NO_MOTION = "Your ring sent no motion data, so it probably cannot stream motion on this firmware. Touch steering works.";

    /** Stored for a failed sync that gave no reason, so it never reads as no error (issue #91). */
    public static final String NO_REASON = "Sync failed without a reason";

    /** The raw text of a failure for the log and the stored error: its message, or the exception's name when it has none (issue #91). */
    public static String raw(Throwable e) {
        if (e == null) return NO_REASON;
        String m = e.getMessage();
        return m == null || m.trim().isEmpty() ? e.getClass().getName() : m;
    }

    /** The error to store after a sync: none after one that worked, never none after one that failed (issue #91). */
    public static String stored(boolean ok, String raw) {
        if (ok) return null;
        return raw == null || raw.trim().isEmpty() ? NO_REASON : raw;
    }

    /**
     * Start of the raw text of a sync stopped by an unexpected error: then its class and place ({@link LoadNote#error}).
     * Older versions put the error's full text after it, which the data check leaves out (issue #362).
     */
    public static final String UNEXPECTED = "Unexpected error: ";

    /** Start of the raw text of a sync whose start failed with an error (issue #334). */
    public static final String START_FAILED = "Sync could not start: ";

    /**
     * The raw text of a sync whose start (before the download) failed with {@code e} (issue #334): the error's class and
     * its first place in Open Ring's code ({@link LoadNote#error}), never its message, which can carry a value (issue #289),
     * so the stored error and the data check stay safe to share. The full stack trace goes only to the log.
     */
    public static String startFailed(Throwable e) {
        return START_FAILED + LoadNote.error(e);
    }

    /**
     * Raw text of a ring task that does not start while a long analysis replaces the stored nights and days (issue #230):
     * every write it makes would wait minutes for the analysis with the ring held.
     */
    public static final String REANALYSING = "Re analysing your history, this takes a few minutes";

    /** The status line of a sync that waits for a long analysis before it takes the ring (issue #230). */
    public static final String SYNC_WAITS = REANALYSING + ". The sync starts after it.";

    /**
     * Raw text of a ring task refused in demo mode (issue #185): the demo never connects to a ring and never stores what
     * a ring sends. Starts with "Demo mode" like the sync's own "Demo mode: syncing is off", so both read as {@link Kind#DEMO}.
     */
    public static final String DEMO_RING = "Demo mode: the ring is not used";

    /** The text RingManager and RingScanner give when the phone's Bluetooth is off. */
    public static final String BLUETOOTH_OFF_TEXT = "Bluetooth is off";

    /**
     * The text for an unchecked exception from Android's Bluetooth scanner, or null when it is something else (issue #273):
     * {@code startScan} and {@code stopScan} throw an {@link IllegalStateException} when Bluetooth was switched off after
     * the check, which is "Bluetooth is off" like the check itself, not an unexpected problem. Only when the adapter
     * really is off now ({@code bluetoothOn} false, review of #277): any other scanner fault stays unexpected.
     */
    public static String scannerError(RuntimeException e, boolean bluetoothOn) {
        return e instanceof IllegalStateException && !bluetoothOn ? BLUETOOTH_OFF_TEXT : null;
    }

    /**
     * The error a failed sync attempt keeps: with the phone's Bluetooth off right after it, "Bluetooth is off" (the
     * attempt's own text, such as "ring disconnected", would send the person to the wrong advice); otherwise its text.
     */
    public static String attemptError(String raw, boolean bluetoothOn) {
        return bluetoothOn ? raw : BLUETOOTH_OFF_TEXT;
    }

    /**
     * The sentence of the notification after a sync the person started failed, or null for none: not after one that
     * worked, was stopped on purpose or is off in demo mode (issue #91).
     */
    public static String failureNotice(boolean ok, String raw) {
        if (ok) return null;
        Kind k = kind(stored(false, raw));
        if (k == Kind.STOPPED || k == Kind.DEMO) return null;
        return plain(stored(false, raw));
    }

    /**
     * Whether another sync attempt can help after the failure {@code raw}: not with Bluetooth off (the adapter, or the
     * text says so), no Bluetooth, no ring found (a whole scan already ran), a key the ring refuses, no key, demo mode, a stop, another person's ring that
     * answered after the new scans (issue #241) or a lost bond the background job does not ask about (issue #232). Passing Bluetooth errors such as
     * a refused write, a failed scan or a refused GATT connection are retried (issue #157).
     */
    public static boolean retryable(String raw, boolean bluetoothOn) {
        if (!bluetoothOn) return false;
        switch (kind(raw)) {
            case BLUETOOTH_OFF:
            case NO_BLUETOOTH:
            case NOT_FOUND:
            case STOPPED:
            case KEY_REFUSED:
            case RING_RESET:
            case NO_KEY:
            case KEY_UNREADABLE:
            case DEMO:
            case STORAGE:
            case OTHER_RING:
            case BOND_LOST:
            case COUNTER_AHEAD: // the same check fails the same way on every attempt (issue #106)
                return false;
            default:
                return true;
        }
    }

    /**
     * Whether the sentence for {@code raw} sends the person to set the ring up again (key refused, ring reset), so the main
     * screen's line opens Settings at the Ring block on a tap instead of leaving them to find the place (issue #605).
     */
    public static boolean opensRing(String raw) {
        Kind k = kind(raw);
        return k == Kind.KEY_REFUSED || k == Kind.RING_RESET;
    }

    /** Sorts a raw error text (from GattLink, RingScanner, RingManager, RingClient, Auth, HistoryBatch) into a class. */
    public static Kind kind(String raw) {
        if (raw == null) return Kind.UNKNOWN;
        String s = raw.toLowerCase(Locale.ROOT).trim();
        if (s.isEmpty() || s.startsWith("unexpected error")) return Kind.UNKNOWN;
        // the class names LoadNote keeps for a full or unwritable storage (issue #334)
        if (s.contains("sqlitefullexception") || s.contains("sqlitediskioexception")) return Kind.STORAGE;
        if (s.startsWith(SERIAL_PREFIX.toLowerCase(Locale.ROOT))) return Kind.SERIAL_MISMATCH;
        if (s.startsWith(OTHER_RING_PREFIX.toLowerCase(Locale.ROOT))) return Kind.OTHER_RING;
        // someone else's ring answered a scan (issues #241, #232): before the key and bonding checks below
        if (s.startsWith("a different ring answered")) return Kind.OTHER_RING;
        if (s.startsWith(BOND_LOST.toLowerCase(Locale.ROOT))) return Kind.BOND_LOST;
        if (s.startsWith("the ring already has a key")) return Kind.KEY_EXISTS;
        if (s.startsWith("the ring refused the key") || s.contains("unfinished factory tests") || s.startsWith("no set key response"))
            return Kind.KEY_NOT_TAKEN;
        if (s.startsWith(Pairing.KEY_NOT_KEPT.toLowerCase(Locale.ROOT))) return Kind.KEY_NOT_KEPT;
        if (s.startsWith(Pairing.KEY_NOT_SAVED.toLowerCase(Locale.ROOT))) return Kind.KEY_NOT_SAVED;
        if (s.equals("the ring did not accept the change")) return Kind.NOT_SAVED;
        if (s.startsWith(RingClient.RESET_NOT_SENT)) return Kind.RESET_NOT_SENT;
        if (s.startsWith(RingClient.RESET_UNCONFIRMED)) return Kind.RESET_UNCONFIRMED;
        if (s.startsWith("demo mode")) return Kind.DEMO;
        if (s.startsWith(REANALYSING.toLowerCase(Locale.ROOT))) return Kind.REANALYSING;
        if (s.startsWith("no ring key saved")) return Kind.NO_KEY;
        if (s.startsWith(KeyState.UNREADABLE_RAW.toLowerCase(Locale.ROOT))) return Kind.KEY_UNREADABLE;
        if (s.contains("ring is busy")) return Kind.BUSY;
        if (s.equals("sync stopped") || s.equals("interrupted") || s.equals("cancelled")) return Kind.STOPPED;
        if (s.contains("has no bluetooth")) return Kind.NO_BLUETOOTH;
        if (s.contains("bluetooth is off") || s.contains("scanner unavailable")) return Kind.BLUETOOTH_OFF;
        if (s.startsWith("no ring found")) return Kind.NOT_FOUND;
        if (s.contains("factory reset and has no key")) return Kind.RING_RESET;
        // an unknown and maybe passing state is no reason to set the ring up again (code review of #64)
        if (s.startsWith("authentication failed") && s.contains("unknown auth state")) return Kind.UNKNOWN;
        if (s.startsWith("authentication failed")) return Kind.KEY_REFUSED;
        if (s.contains("could not raise the bluetooth mtu")) return Kind.CONNECTION_SETUP;
        if (s.contains("bonding") || s.contains("could not subscribe")) return Kind.PAIRING;
        if (s.contains("no oura ring service") || s.contains("characteristics missing")) return Kind.NOT_A_RING;
        if (s.startsWith("connection failed") || s.contains("did not accept the connection") || s.contains("refused to open a gatt")
                || s.startsWith("service discovery") || s.contains("scan failed")) return Kind.NOT_REACHED;
        // every event of a batch held back as too far ahead of the cursor (issue #106): before the broken link check,
        // whose old text "bytes left but the batch was empty" this one replaces in that case
        if (s.contains(RingClient.ALL_HELD_BACK)) return Kind.COUNTER_AHEAD;
        if (s.equals("ring disconnected") || s.equals(LinkWait.NOT_CONNECTED) || s.equals("the ring disconnected") || s.startsWith("write failed") || s.contains("never acknowledged") || s.contains("refused the write")
                || s.contains("without a summary packet") || (s.startsWith("no ") && s.contains(" response")) || s.startsWith("storage failed")
                || s.contains("bytes left but the batch was empty") || s.contains("history request failed")) return Kind.BROKE_OFF;
        return Kind.UNKNOWN;
    }

    /**
     * The sentence after a download that stopped because no event of a batch could be kept, the ring's counter being
     * further along than the app's check allows (issue #106). Another attempt fails the same way, so it is not retried
     * ({@link #retryable}); nothing new is stored, as before. Data check shows the counters (issues #66, #134).
     */
    public static final String COUNTER_AHEAD_TEXT = "Your ring's newest data could not be stored, because the ring's internal clock is further along "
            + "than this app can handle yet. Syncing again will not help until an app update fixes this. " + DETAILS;

    /** The sentence for the screen after a failed sync. */
    public static String plain(String raw) {
        return plain(raw, Task.SYNC);
    }

    /**
     * The sentence for the screen after {@code task} failed. {@link Kind#REANALYSING} for a sync ("Sync again then.") is
     * not reached today: a sync waits for the re analysis instead of failing ({@code RingManager.waitForLongRun}, with
     * {@link #SYNC_WAITS}); it stays for a sync that might be refused one day (issue #260).
     */
    public static String plain(String raw, Task task) {
        boolean sync = task == Task.SYNC, pair = task == Task.PAIR, live = task == Task.LIVE;
        String again = sync ? "sync again" : "try again";
        String againCap = sync ? "Sync again" : "Try again";
        switch (kind(raw)) {
            case BLUETOOTH_OFF: return "Bluetooth is off or not ready. Turn it on and " + again + ".";
            case NO_BLUETOOTH: return "This phone has no Bluetooth, so it cannot reach the ring.";
            case NOT_FOUND: return "Your ring was not found. " + (live ? "Keep it close to the phone" : "Put it on its charger next to the phone")
                    + ", close the Oura app if it is installed, and " + again + ".";
            case NOT_REACHED: return "The ring could not be reached. Keep it close to the phone" + (live ? "" : " (on its charger is best)") + " and " + again + ".";
            case BROKE_OFF: return sync ? "The connection to the ring broke off during the sync. Keep the ring close and sync again, the next sync continues where this one stopped."
                    : "The connection to the ring broke off. Keep the ring close and try again.";
            case CONNECTION_SETUP: return "This phone's Bluetooth could not set up the connection the ring needs. Turn Bluetooth off and on, then " + again + ".";
            case PAIRING: return "The phone and the ring could not pair. " + againCap + " and accept the pairing request when it appears.";
            case NOT_A_RING: return "The device that answered is not an Oura ring. " + againCap + " with your ring close to the phone.";
            case KEY_REFUSED: return pair ? "Your ring did not accept this key. Check that the key is complete and belongs to this ring, "
                    + "or factory reset the ring and use Pair and create a new key."
                    : "Your ring did not accept the key saved on this phone (it may have been paired again with another app). " + SETUP_AGAIN;
            case RING_RESET: return pair ? "Your ring was factory reset and has no key yet. Use Pair and create a new key, or tick Install this key on a factory reset ring."
                    : "Your ring was factory reset and has no key yet. " + SETUP_AGAIN;
            case NO_KEY: return "No ring key is saved on this phone. Finish the setup first.";
            case KEY_UNREADABLE: return KeyState.PLAIN;
            case BUSY: return sync ? "The ring is busy with live heart rate or a game. Sync again in a minute."
                    : "The ring is busy with a sync, live heart rate or a game. Try again in a minute.";
            case STOPPED: return sync ? "The sync was stopped. Sync again when you like." : "This was stopped before it finished. Try again when you like.";
            case DEMO: return sync ? "Syncing is off in demo mode." : "The ring is not used in demo mode. Leave the demo in Settings to use your ring.";
            case REANALYSING: return REANALYSING + ". " + (sync ? "Sync again then." : live ? "Try Live again then." : "Try again then.");
            case KEY_EXISTS: return "The ring already has a key. Factory reset it first, or use the existing key.";
            case KEY_NOT_TAKEN: return "The ring did not take the new key. Check that it was factory reset (blinking blue on the dock means done), "
                    + "put it on its charger next to the phone and try again.";
            case KEY_NOT_KEPT: return "This phone could not save the key, so nothing was written to the ring. Free some storage and try again.";
            case KEY_NOT_SAVED: return "The ring took the key, but this phone could not save it. Free some storage and try again.";
            case NOT_SAVED: return "The ring did not save the change. Keep it close to the phone and try again.";
            case RESET_NOT_SENT: return "The ring was not reset, the request did not reach it. Your key is still saved. Keep the ring close to the phone and try again.";
            case RESET_UNCONFIRMED: return RESET_UNCONFIRMED_TEXT;
            case COUNTER_AHEAD: return sync ? COUNTER_AHEAD_TEXT
                    : "Your ring's newest data could not be read, because the ring's internal clock is further along than this app can handle yet. " + DETAILS;
            case SERIAL_MISMATCH: return serialMismatch(raw);
            case OTHER_RING: return raw.trim().toLowerCase(Locale.ROOT).startsWith(OTHER_RING_PREFIX.toLowerCase(Locale.ROOT)) ? otherRing(raw)
                    : "A different Oura ring answered, not yours. Keep your ring close to the phone" + (live ? "" : " (on its charger is best)")
                    + ", move other rings away and " + again + ".";
            case BOND_LOST: return sync ? "Pairing with the ring was lost, so the background sync stopped. Tap Sync and accept the pairing request when it appears."
                    : "Pairing with the ring was lost. Try again and accept the pairing request when it appears.";
            case STORAGE: return sync ? "This phone's storage is full or could not be written, so the sync could not start. Free some storage or restart the phone, then sync again."
                    : "This phone's storage is full or could not be written. Free some storage or restart the phone, then try again.";
            default:
                if (sync) return "The sync did not finish because of an unexpected problem. Sync again. " + DETAILS;
                if (pair) return "Pairing did not finish because of an unexpected problem. Try again.";
                if (live) return "Something unexpected went wrong. Try again. " + DETAILS;
                return "The ring did not finish this because of an unexpected problem. Try again. " + DETAILS;
        }
    }

    /**
     * The raw text of a failed ring task as the Bluetooth log keeps it (issue #534): the factory reset's two refusals without
     * the serials they carry for the screen ("the ring that answered is X, not Y", "a different ring answered (X), not the
     * saved Y"), every other text as it is. The log is pasted into public issues; the screen keeps the serials.
     */
    public static String forLog(String raw) {
        if (raw == null) return null;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith(SERIAL_PREFIX.toLowerCase(Locale.ROOT))) return SERIAL_PREFIX + " not the one typed";
        if (s.startsWith(OTHER_RING_PREFIX.toLowerCase(Locale.ROOT))) return OTHER_RING_PREFIX + ", not the saved one";
        return raw;
    }

    /** "Refusing: a different ring answered (X), ..." as a sentence: the serial was right, another ring was closer. */
    static String otherRing(String raw) {
        int a = raw.indexOf('('), b = a < 0 ? -1 : raw.indexOf(')', a);
        String other = b > a + 1 ? raw.substring(a + 1, b).trim() : "";
        return "Nothing was erased: a different ring" + (other.isEmpty() ? "" : " (" + other + ")")
                + " answered. Move other rings away from the phone and try again.";
    }

    /**
     * The short ring state of the games when motion stopped: the reason without its bracket, and that touch
     * steering goes on. Fits {@link #GAME_LINES} lines of {@link #GAME_LINE} characters (issue #60).
     */
    public static String game(String raw) {
        String t = plain(raw, Task.LIVE);
        int dot = t.indexOf(". ");
        String first = (dot < 0 ? t : t.substring(0, dot + 1)).replaceAll(" \\([^)]*\\)", "");
        return "Ring motion stopped. " + first + " Touch steering works meanwhile.";
    }

    /** Splits a text at spaces into lines of at most {@code max} characters (a longer word gets a line of its own). */
    public static List<String> wrap(String text, int max) {
        List<String> lines = new ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        for (String wd : text.trim().split(" +")) {
            if (cur.length() > 0 && cur.length() + 1 + wd.length() > max) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(wd);
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    /** "Refusing: the ring that answered is X, not Y" (factory reset in Settings) as a sentence that keeps both serials. */
    static String serialMismatch(String raw) {
        String rest = raw.trim().substring(SERIAL_PREFIX.length());
        int cut = rest.lastIndexOf(", not");
        String answered = (cut < 0 ? rest : rest.substring(0, cut)).trim();
        String typed = cut < 0 ? "" : rest.substring(cut + 5).trim();
        return "Nothing was erased: the ring that answered is " + (answered.isEmpty() ? "another one" : answered)
                + ", but you typed " + (typed.isEmpty() ? "nothing" : typed) + ". Start the reset again and type the serial the reset message shows.";
    }
}
