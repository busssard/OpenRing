package app.openring.core;

/**
 * The order of the sync service's work (issues #535, #592, #609): what waits (the watch, the ring), what runs now, the
 * newest start of the service and how many watch parts have ended. The service asks and ends on the main thread, its worker
 * takes the parts in order (the watch first, then the ring), so a start in the moment the last part ended keeps the
 * service instead of being stopped by the end of the one before (#592). Every call is synchronized.
 */
public final class SyncRuns {
    public static final int NONE = 0, WATCH = 1, RING = 2;

    /** The sync notification's title during the watch part (the ring part keeps {@link SyncProgress#NOTIFICATION_TITLE}). */
    public static final String WATCH_TITLE = "Syncing your watch";
    /** The watch part could not start (the service was refused, Bluetooth access taken back). */
    public static final String WATCH_NOT_STARTED = "The watch sync did not start. See Help, Data check and log.";
    /**
     * The title of the notice with a watch result too long for a toast (as the ring's "Sync did not finish", #91); "did not
     * run" also fits the results where nothing started (no watch added yet).
     */
    public static final String WATCH_NOTICE_TITLE = "Watch sync did not run";
    /** The toast while that notice shows the whole sentence. */
    public static final String WATCH_SEE_NOTICE = "The watch sync did not run. See the notification.";

    private boolean running, watch, ring;
    private int current = NONE;
    private int lastStart = -1;
    private int watchDone;
    private String note, currentNote;

    /**
     * A start was delivered (main thread), also one whose service could not go to the foreground, so the end stops up to it.
     * Android counts the start ids from 1 again for each new service, and stopSelf(int) stops only on the newest one: an idle
     * service was stopped (or stops up to this start), so this start begins a new count; while a sync runs they only go up.
     */
    public synchronized void started(int startId) {
        if (!running || startId > lastStart) lastStart = startId;
    }

    /**
     * A start of the service (main thread). {@code note}: shown after a good watch part instead of "Watch synced". A ring
     * asked while the ring part runs is not run twice (as before), a ring asked during the watch part runs after it. True
     * when a worker must start now; false when the running worker takes it, or there is nothing to do.
     */
    public synchronized boolean ask(boolean wantWatch, boolean wantRing, String note, int startId) {
        started(startId);
        if (wantWatch && current != WATCH && !watch) {
            watch = true;
            this.note = note;
        }
        if (wantRing && current != RING) ring = true;
        if (running || !(watch || ring)) return false;
        running = true;
        return true;
    }

    /**
     * The worker's next part, after the one it just did: {@link #WATCH} before {@link #RING}, or {@link #NONE} when nothing
     * waits. The service still counts as running until {@link #end()} on the main thread agrees.
     */
    public synchronized int next() {
        if (current == WATCH) watchDone++;
        current = NONE;
        currentNote = null;
        if (watch) {
            watch = false;
            current = WATCH;
            currentNote = note;
            note = null;
        } else if (ring) {
            ring = false;
            current = RING;
        }
        return current;
    }

    /**
     * The end, on the main thread, after the worker found nothing more: true when the service may stop now; false when a
     * start came meanwhile, so a new worker takes it (the end of one sync never stops the next one, #592).
     */
    public synchronized boolean end() {
        if (watch || ring) return false;
        running = false;
        current = NONE;
        return true;
    }

    /**
     * The newest start id of this service's lifetime, for {@code stopSelf(int)}: Android keeps the service when a newer start
     * was delivered. A start while nothing runs begins a new lifetime's count (ids start at 1 again for a new service).
     */
    public synchronized int lastStart() {
        return lastStart;
    }

    public synchronized boolean running() {
        return running;
    }

    /** The part running now. */
    public synchronized int current() {
        return current;
    }

    /** The note of the watch part running now (null: "Watch synced"). */
    public synchronized String note() {
        return currentNote;
    }

    /** A watch part waits or runs, so another tap says "A watch sync is already running.". */
    public synchronized boolean watchAsked() {
        return watch || current == WATCH;
    }

    /** How many watch parts have ended: a screen that saw another number loads the day again (#535). */
    public synchronized int watchDone() {
        return watchDone;
    }

    /** The toast after a watch part: the sync's own sentence, else the note, else "Watch synced". */
    public static String watchToast(String result, String note) {
        if (result != null) return result;
        return note != null ? note : "Watch synced";
    }

    /**
     * The whole sentence for a notice when the watch part's result does not fit a toast (60 characters, {@link
     * Texts#fitsToast}), as a Settings dialog showed it before (#60, #89); null when the toast shows it in full. The toast
     * then says {@link #WATCH_SEE_NOTICE}.
     */
    public static String watchNotice(String result) {
        return result == null || Texts.fitsToast(result) ? null : result;
    }

    /**
     * The notification's text during the watch part: the watch's step line without the words the title already says
     * ("Step 2 of 5, ..."), "Starting" before the first step.
     */
    public static String watchNotificationText(String line) {
        if (line == null) return "Starting";
        if (!line.startsWith(WATCH_TITLE)) return line;
        String rest = line.substring(WATCH_TITLE.length());
        if (rest.startsWith(" in the background")) rest = rest.substring(" in the background".length());
        if (rest.startsWith(":") || rest.startsWith(",")) rest = rest.substring(1);
        rest = rest.trim();
        if (rest.isEmpty()) return "Starting";
        return Character.toUpperCase(rest.charAt(0)) + rest.substring(1);
    }
}
