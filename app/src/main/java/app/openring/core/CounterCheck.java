package app.openring.core;

import java.util.Locale;

/**
 * "Look first" for the ring's counter (issues #66, #106 and #134, option 3): at each sync the ring answers the time sync
 * with a number. If that number is the ring's own counter right now (tenths of a second since the ring started, the
 * same clock as the events), it is a little past the newest event and moves 10 steps a second, as fast as the phone's
 * clock. Nobody has checked that yet on Ring 4 firmware 2.6.7. This class only works out and words what the log and the
 * Data check show: the reply, the saved cursor and how far apart they are, the events held back as impossible, and how
 * far counter and clock moved since the sync before. It decides nothing: what is stored and where the cursor goes stay
 * as they were. Counters and minutes only, no health values.
 */
public final class CounterCheck {
    private CounterCheck() {}

    /** The one kv key this check writes ({@link Sync#encode}); nothing else is stored. */
    public static final String KEY = "counter_check";

    /** The ring's counter counts tenths of a second. */
    public static final long DS_PER_SECOND = 10, DS_PER_MINUTE = 600;

    /** Format of {@link #KEY}'s value: v2 adds the lowest held back counter; v1 (without it) is still read, another start word is read as nothing noted. */
    static final String VERSION = "v2", VERSION_1 = "v1";

    /** What one sync noted, and the reply and time of the sync before it (when there was one). */
    public static final class Sync {
        /** The ring's time reply, -1 when it gave none. */
        public final long reply;
        /** The phone's clock when the time sync was sent, unix seconds. */
        public final long at;
        /** The sync epoch and the saved cursor after the download (also after a failed one). */
        public final long epoch, cursor;
        /** Events the download held back as impossible, and the lowest counter among them (-1 for none). */
        public final long held, lowestHeld;
        /** The sync before: whether there was one, its reply (-1 for none), its time and epoch. */
        public final boolean hasPrev;
        public final long prevReply, prevAt, prevEpoch;

        public Sync(long reply, long at, long epoch, long cursor, long held, long lowestHeld, boolean hasPrev, long prevReply, long prevAt, long prevEpoch) {
            this.reply = reply;
            this.at = at;
            this.epoch = epoch;
            this.cursor = cursor;
            this.held = held;
            this.lowestHeld = lowestHeld;
            this.hasPrev = hasPrev;
            this.prevReply = prevReply;
            this.prevAt = prevAt;
            this.prevEpoch = prevEpoch;
        }

        /** The value stored under {@link #KEY}: numbers only. */
        public String encode() {
            return VERSION + " " + reply + " " + at + " " + epoch + " " + cursor + " " + held + " "
                    + (hasPrev ? 1 : 0) + " " + prevReply + " " + prevAt + " " + prevEpoch + " " + lowestHeld;
        }
    }

    /** What {@link Sync#encode} stored, or null for nothing, another format or a damaged value. */
    public static Sync parse(String stored) {
        if (stored == null) return null;
        String[] f = stored.trim().split(" +");
        boolean v1 = f.length == 10 && VERSION_1.equals(f[0]);
        if (!v1 && !(f.length == 11 && VERSION.equals(f[0]))) return null;
        try {
            long[] n = new long[10];
            n[9] = -1;
            for (int i = 0; i < f.length - 1; i++) n[i] = Long.parseLong(f[i + 1]);
            if (n[5] != 0 && n[5] != 1) return null;
            return new Sync(n[0], n[1], n[2], n[3], n[4], n[9], n[5] == 1, n[6], n[7], n[8]);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** This sync's note, with the reply and time of {@code before} (the last stored note, may be null) to compare with. */
    public static Sync next(Sync before, long reply, long at, long epoch, long cursor, long held) {
        return next(before, reply, at, epoch, cursor, held, -1);
    }

    /** As {@link #next(Sync, long, long, long, long, long)}, with the lowest held back counter (-1 for none). */
    public static Sync next(Sync before, long reply, long at, long epoch, long cursor, long held, long lowestHeld) {
        if (before == null) return new Sync(reply, at, epoch, cursor, held, lowestHeld, false, -1, 0, 0);
        return new Sync(reply, at, epoch, cursor, held, lowestHeld, true, before.reply, before.at, before.epoch);
    }

    /**
     * The notes of one sync (review of #540): a sync makes up to several connect and download attempts, and each notes
     * its counters. Every attempt is compared with the note stored before the sync started, read once, never with an
     * earlier attempt of the same sync seconds before ("less than 1 minute" would hide the real comparison).
     */
    public static final class PerSync {
        private final Sync before;

        /** {@code stored}: the value of {@link #KEY} when the sync started (may be null). */
        public PerSync(String stored) {
            this.before = parse(stored);
        }

        /** The note of one attempt, compared with the sync before. */
        public Sync note(long reply, long at, long epoch, long cursor, long held, long lowestHeld) {
            return next(before, reply, at, epoch, cursor, held, lowestHeld);
        }
    }

    /** A span of the counter or the clock in whole minutes: "less than 1 minute", "1 minute", "1,442 minutes (1.0 days)". */
    static String minutes(long seconds) {
        long s = Math.abs(seconds);
        if (s < 60) return "less than 1 minute";
        long m = s / 60;
        String t = String.format(Locale.US, "%,d %s", m, m == 1 ? "minute" : "minutes");
        if (m >= 24 * 60) t += String.format(Locale.US, " (%.1f days)", m / 1440.0);
        return t;
    }

    /**
     * How the reply stands to the saved cursor (the newest stored event's counter plus one): "the reply is 2 minutes past
     * the newest event", or below it, or why there is nothing to compare.
     */
    public static String gap(long reply, long cursor) {
        if (reply < 0) return "the ring gave no time reply, nothing to compare";
        if (cursor <= 0) return "no event of this boot epoch stored yet (cursor 0), nothing to compare";
        long d = reply - (cursor - 1);
        if (d == 0) return "the reply equals the newest event's counter";
        return "the reply is " + minutes(d / DS_PER_SECOND) + (d > 0 ? " past" : " below") + " the newest event's counter";
    }

    /**
     * "counter moved X minutes, clock moved Y minutes since the last sync (Z apart)", or why there is nothing to compare.
     * A counter that went back says so (a restarted ring, or a reply that is not the counter), and a new boot epoch since
     * then is named.
     */
    public static String moved(Sync s) {
        if (s == null || !s.hasPrev) return "no earlier sync noted yet, the next sync compares";
        if (s.reply < 0 || s.prevReply < 0) return "no time reply " + (s.reply < 0 ? "this time" : "at the sync before") + ", nothing to compare";
        long counterSec = (s.reply - s.prevReply) / DS_PER_SECOND;
        long clockSec = s.at - s.prevAt;
        StringBuilder t = new StringBuilder();
        t.append(counterSec < 0 ? "counter went back " : "counter moved ").append(minutes(counterSec));
        t.append(clockSec < 0 ? ", clock went back " : ", clock moved ").append(minutes(clockSec));
        t.append(" since the last sync");
        long apart = counterSec - clockSec;
        t.append(Math.abs(apart) < 60 ? " (within a minute of each other)" : " (" + minutes(apart) + " apart)");
        if (s.epoch != s.prevEpoch) t.append(", the app started a new boot epoch since then");
        return t.toString();
    }

    /**
     * The reply against the lowest counter of an event held back (issue #106: with cursor 0 there is no stored event to
     * compare with, but the held back ones show whether the reply is their counter), or null when none was held back.
     */
    public static String heldGap(long reply, long lowestHeld) {
        if (lowestHeld < 0) return null;
        String t = "the lowest held back event's counter is " + lowestHeld;
        if (reply < 0) return t;
        long d = reply - lowestHeld;
        if (d == 0) return t + ", the reply equals it";
        return t + ", the reply is " + minutes(d / DS_PER_SECOND) + (d > 0 ? " past" : " below") + " it";
    }

    /** "12 events held back as impossible" (more than 180 days past where the download stood). */
    public static String held(long n) {
        return Texts.count(n, "event", "events") + " held back as impossible";
    }

    /** The log's line after each sync (also a failed one). */
    public static String logLine(Sync s) {
        String hg = heldGap(s.reply, s.lowestHeld);
        return "counter check: time reply " + s.reply + ", cursor " + s.cursor + ", epoch " + s.epoch + "; " + gap(s.reply, s.cursor)
                + "; " + held(s.held) + (hg == null ? "" : " (" + hg + ")") + "; " + moved(s);
    }

    /**
     * The Data check's lines (counts and counters only, no health values): the last sync's reply, cursor and epoch, how
     * far apart reply and cursor are, how many events were held back, how far counter and clock moved, and one line on
     * what the numbers mean.
     */
    public static String checkLines(Sync s) {
        StringBuilder t = new StringBuilder("\nRing counter at the last sync (counters only)\n");
        if (s == null) return t.append("  not noted yet, the next sync notes it\n").toString();
        t.append("  Time reply ").append(s.reply).append(", cursor ").append(s.cursor).append(", sync epoch ").append(s.epoch)
                .append(": ").append(gap(s.reply, s.cursor)).append('\n');
        t.append("  ").append(cap(held(s.held))).append(" in that sync\n");
        String hg = heldGap(s.reply, s.lowestHeld);
        if (hg != null) t.append("  ").append(cap(hg)).append('\n');
        t.append("  ").append(cap(moved(s))).append('\n');
        t.append("  (The ring answers the time sync with a number. If it is the same counter as the events, counted in tenths of a"
                + " second, it is a little past the newest event and moves as fast as the clock.)\n");
        return t.toString();
    }

    static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
