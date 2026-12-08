package app.openring.core;

/**
 * The timers of one Live session on the ring (issue #233), kept apart from Android so the JVM tests cover them.
 * {@code ble/RingManager.startLive} calls {@link #pass} at the start of each loop pass with the time now, then asks
 * each timer whether its step is due in this pass. A step that is due counts as done at once (its next turn is
 * counted from this pass), so the caller asks each timer at most once per pass and only when it can do the step.
 * All times are milliseconds of the same clock ({@code System.currentTimeMillis}).
 *
 * <p>Every answer is the expression the session had inline before, unchanged, except the "No pulse" hint: it used to
 * be posted only when a pass happened to start between 45.0 and 46.1 s, which a pass with a history refresh can step
 * over, and two short passes in that window would post it twice. Now it comes once, at the first pass after 45 s.
 * Values still come from draining the ring's stored history every 4 s (Ring 4 fw 2.6.7 sends no live stream).
 */
public final class LiveTimers {
    /** The session ends after this long (30 minutes). */
    public static final long MAX_MS = 30 * 60 * 1000;
    /** The ring drops back to normal mode after about 48 s: the live mode is switched on again this often. */
    public static final long ARM_MS = 30000;
    /** No beat after this long: ask for the feature's data too, once (official app style). */
    public static final long SUBSCRIBE_AFTER_MS = 10000;
    /** Still no beat after this long: the ring's on demand measurement, once. */
    public static final long REALTIME_AFTER_MS = 20000;
    /** The ring's latest blood oxygen reading, this often (only with blood oxygen on). */
    public static final long SPO2_MS = 10000;
    /** What the ring just stored, this often: on a Ring 4 this is the live view. */
    public static final long REFRESH_MS = 4000;
    /** The ring's latest stored heart rate is shown when no beat came for this long ... */
    public static final long QUIET_MS = 12000;
    /** ... and the last ask for it is this long ago. */
    public static final long LATEST_MS = 15000;
    /** No beat and no frame after this long: the "No pulse" hint, once. */
    public static final long HINT_AFTER_MS = 45000;

    private final long started;
    private long now, quietFor;
    private long lastArm, lastSpo2, lastRefresh, lastLatest, lastBeat;
    private boolean subscribed, realtime, hinted;

    public LiveTimers(long started) {
        this.started = started;
        now = started;
        lastArm = started;
        lastSpo2 = started;
        lastRefresh = started;
        lastLatest = started;
    }

    /**
     * A loop pass starts at {@code nowMs}: the timers of this pass count from it, and the quiet time (since the last
     * beat, or the start) is read now, so a beat later in the same pass does not change it.
     */
    public void pass(long nowMs) {
        now = nowMs;
        quietFor = nowMs - Math.max(started, lastBeat);
    }

    /** Whether the session goes on at {@code nowMs}: until 30 minutes after its start. */
    public boolean running(long nowMs) {
        return nowMs - started < MAX_MS;
    }

    /** A beat or a batch of readings came in this pass. */
    public void beat() {
        lastBeat = now;
    }

    /** Switch the live mode on again (every 30 s). */
    public boolean arm() {
        if (now - lastArm > ARM_MS) {
            lastArm = now;
            return true;
        }
        return false;
    }

    /** Ask for the feature's data: once, after 10 s with no beat ({@code beats} counted so far). */
    public boolean subscribe(int beats) {
        if (beats == 0 && !subscribed && now - started > SUBSCRIBE_AFTER_MS) {
            subscribed = true;
            return true;
        }
        return false;
    }

    /** Start the on demand measurement: once, after 20 s with no beat. */
    public boolean realtime(int beats) {
        if (beats == 0 && !realtime && now - started > REALTIME_AFTER_MS) {
            realtime = true;
            return true;
        }
        return false;
    }

    /** Ask for the latest blood oxygen reading (every 10 s); only ask with blood oxygen on. */
    public boolean spo2() {
        if (now - lastSpo2 > SPO2_MS) {
            lastSpo2 = now;
            return true;
        }
        return false;
    }

    /** Download what the ring just stored (every 4 s). */
    public boolean refresh() {
        if (now - lastRefresh > REFRESH_MS) {
            lastRefresh = now;
            return true;
        }
        return false;
    }

    /** Ask for the ring's latest stored heart rate: quiet for 12 s at the start of this pass, the last ask 15 s ago. */
    public boolean latest() {
        if (quietFor > QUIET_MS && now - lastLatest > LATEST_MS) {
            lastLatest = now;
            return true;
        }
        return false;
    }

    /**
     * The "No pulse" hint: once, at the first pass after 45 s, when no beat ({@code beats}) and no frame ({@code frames})
     * came. Both counts only grow, so a hint not due at that pass never becomes due later.
     */
    public boolean hint(int beats, int frames) {
        if (hinted || now - started <= HINT_AFTER_MS) return false;
        hinted = true;
        return beats == 0 && frames == 0;
    }
}
