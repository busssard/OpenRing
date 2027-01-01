package app.openring.core;

/**
 * The state of Bluetooth access for the ring and watch actions a tap starts (issue #290: Setup's pairing, Settings' ring
 * and watch actions), without Android, so the sequences are tested on the JVM. {@code ui/Permissions.Gate} feeds it
 * Android's facts and does what it answers: ask Android, or show the window with "Open app settings".
 *
 * <p>The tapped action waits here while the permission is missing. It runs once: right after Android's answer allowed it,
 * or back from the app's settings (opened from that window) with it allowed. It is dropped on a first refusal, on coming
 * back from the settings without allowing it, and when the permission turns up any other way (allowed by hand in
 * Android's settings after "Not now": nothing runs without a tap).
 *
 * <p>Watch setup keeps only its flags here (issue #636): it never calls {@link #ready}, so no action waits there, and the
 * flags follow every answer, also one that arrives at a rebuilt screen while Android's dialog was open (dark mode, language,
 * font or display size changed, or Android ended the app in the background; a turn does not rebuild Watch setup).
 */
public final class PermissionGate {
    /** Android no longer asks; the last answer was a refusal without explanation (issue #140). */
    public boolean blocked, quiet;
    private Runnable pending;
    /** The window's "Open app settings" opened the app's settings. */
    private boolean toSettings;

    /**
     * Before a tapped action: {@link PermissionAsk#GO} (the caller runs it now), {@link PermissionAsk#ASK} (the caller
     * asks Android) or {@link PermissionAsk#SETTINGS} (the caller shows the window). Without access the action waits.
     */
    public int ready(int sdk, boolean granted, Runnable action) {
        int next = PermissionAsk.before(sdk, granted, blocked, true, false, true);
        pending = next == PermissionAsk.GO ? null : action;
        toSettings = false;
        return next;
    }

    /**
     * Android's answer to a request of the screen. The flags follow every answer (also one that came after a turn of the
     * phone, when no action waits any more). Allowed: the waiting action runs here, once. Returns
     * {@link PermissionAsk#after}: {@link PermissionAsk#SETTINGS} means the caller shows the window.
     */
    public int answer(boolean granted, PermissionAsk.Answer a) {
        blocked = a.blocked;
        quiet = a.quiet;
        int next = PermissionAsk.after(pending != null, granted, a.blocked);
        if (next == PermissionAsk.GO) run();
        else if (next == PermissionAsk.NOTHING) pending = null; // a first refusal: the next tap asks again
        return next;
    }

    /** "Open app settings" was tapped; {@code opened}: Android opened the app's settings (false when that failed). */
    public void settingsOpened(boolean opened) {
        toSettings = opened;
    }

    /** From the screen's onResume: back from the app's settings with access allowed, the waiting action runs, once. */
    public void resumed(boolean granted) {
        boolean back = toSettings;
        toSettings = false;
        if (granted) {
            blocked = quiet = false;
            if (back) run();
            else pending = null; // allowed some other way: nothing runs without a tap
        } else if (back) {
            pending = null; // back without allowing it: the next tap starts again
        }
    }

    /** Whether a tapped action waits for access (for the tests). */
    public boolean waiting() {
        return pending != null;
    }

    private void run() {
        Runnable p = pending;
        pending = null;
        blocked = quiet = false;
        if (p != null) p.run();
    }
}
