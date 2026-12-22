package app.openring.core;

/**
 * A stored time after now, from a phone clock that was ahead for a while (issue #607). Reads that go on from the newest
 * stored record start at the newest one that is not in the future instead, so one record ahead does not stop them until
 * its date comes; the record itself stays stored.
 */
public final class ClockAhead {
    private ClockAhead() {}

    /** How far after now a stored time may lie before it counts as from a clock that was ahead (seconds). */
    public static final long SLACK_S = 3600;

    /** Whether {@code newest} (unix seconds) lies further after {@code now} than {@link #SLACK_S}. */
    public static boolean beyond(double newest, double now) {
        return newest > now + SLACK_S;
    }

    /** The latest stored time a read may go on from: {@code now} plus {@link #SLACK_S}. */
    public static double limit(double now) {
        return now + SLACK_S;
    }
}
