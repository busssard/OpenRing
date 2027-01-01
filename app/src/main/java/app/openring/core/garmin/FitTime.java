package app.openring.core.garmin;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * FIT's times (issue #570): seconds since 31 December 1989, 00:00 UTC, which is 631065600 s after 1 January 1970.
 * A FIT time is always UTC; some messages carry a local time beside it, and their difference is the watch's own offset.
 * Open Ring dates by the UTC time and the phone's zones, like the ring, and keeps the watch's offset only as a check
 * (the plan on issue #570). Below 0x10000000 a time counts from the watch's power on, not from 1989, so it is no date.
 */
public final class FitTime {
    private FitTime() {}

    /** Seconds from 1970-01-01 to 1989-12-31, both 00:00 UTC. */
    public static final long EPOCH = 631065600L;
    /** Times below this count from the watch's power on, not from 1989. */
    public static final long MIN_DATE = 0x10000000L;
    /** FIT's invalid uint32. */
    public static final long INVALID = 0xffffffffL;

    /** True when {@code fit} is a date (not invalid, not a time since power on). */
    public static boolean isDate(long fit) {
        return fit >= MIN_DATE && fit < INVALID;
    }

    /** Seconds since 1970 for a FIT time. */
    public static long unix(long fit) {
        return fit + EPOCH;
    }

    /** Milliseconds since 1970 for a FIT time. */
    public static long millis(long fit) {
        return unix(fit) * 1000L;
    }

    /** The FIT time of {@code unixSeconds} (seconds since 1970). */
    public static long fromUnix(long unixSeconds) {
        return unixSeconds - EPOCH;
    }

    /** The time on the clock in {@code zone} at the FIT time {@code fit}. */
    public static LocalDateTime local(long fit, ZoneId zone) {
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(unix(fit)), zone);
    }

    /** The day in {@code zone} at the FIT time {@code fit}. */
    public static LocalDate day(long fit, ZoneId zone) {
        return local(fit, zone).toLocalDate();
    }

    /** The watch's own offset from UTC in seconds: a FIT local time minus the UTC time of the same moment. */
    public static long offset(long utcFit, long localFit) {
        return localFit - utcFit;
    }
}
