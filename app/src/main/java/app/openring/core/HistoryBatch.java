package app.openring.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Decoding and validation of one history batch. Port of open_oura {@code oura-link/src/history.rs}.
 */
public final class HistoryBatch {
    /** A retained batch may skip quiet periods but never by years (180 days in ds). */
    static final long MAX_CURSOR_ADVANCE_DS = 180L * 24 * 60 * 60 * 10;

    public final List<RingEvent> events;
    public final long bytesLeft;
    public long nextCursor;
    public int rejected;
    /** The events {@link #validate} dropped as impossible (counted by the log and the Data check only, issues #66, #106). */
    public final List<RingEvent> rejectedEvents = new ArrayList<RingEvent>();
    public int replayed;
    /** The next cursor stays at the newest time because the batch was full (issue #577). */
    public boolean held;
    /** With {@link #held}: the keys of the events at that time, which the next batch gives again. */
    public final java.util.Set<String> atNewest = new java.util.HashSet<String>();
    /** Pauses of more than 27 hours inside one extended bundle (see {@link ExtEnvelopeParser}). */
    public int longPauses;
    /** The longest of those pauses in ms, 0 when there was none. */
    public long longestPauseMs;

    HistoryBatch(List<RingEvent> events, long bytesLeft) {
        this.events = events;
        this.bytesLeft = bytesLeft;
    }

    public boolean progressed(long previousCursor) {
        return !events.isEmpty() && nextCursor > previousCursor;
    }

    /** Thrown when a batch is unusable (no terminator, or the ring reported an error code). */
    public static final class BatchException extends Exception {
        public final int resultCode;

        public BatchException(String msg, int resultCode) {
            super(msg);
            this.resultCode = resultCode;
        }
    }

    public static HistoryBatch decode(List<Packet> packets) throws BatchException {
        long bytesLeft = -1;
        int resultCode = -1;
        List<RingEvent> events = new ArrayList<RingEvent>();
        ExtEnvelopeParser envelopes = new ExtEnvelopeParser();
        for (Packet p : packets) {
            if (p.tag == 0x11) {
                if (p.payload.length >= 6) bytesLeft = Protocol.Le.u32(p.payload, 2);
            } else if (p.tag == 0x2f && p.extTag() == 0x42) {
                if (p.payload.length >= 10) {
                    bytesLeft = Protocol.Le.u32(p.payload, 4);
                    resultCode = p.payload[9] & 0xff;
                }
            } else if (p.tag == 0x2f && p.extTag() == 0x43) {
                for (Packet e : envelopes.push(p)) {
                    if (e.tag >= Protocol.HISTORY_EVENT_PREFIX) events.add(RingEvent.fromPacket(e));
                }
            } else if (p.tag >= Protocol.HISTORY_EVENT_PREFIX) {
                events.add(RingEvent.fromPacket(p));
            }
        }
        if (bytesLeft < 0) {
            throw new BatchException("event batch ended without a summary packet (" + packets.size()
                    + " packets); the link was probably lost mid batch", -1);
        }
        if (resultCode > 0) {
            throw new BatchException(String.format("extended history request failed with result code 0x%02x", resultCode), resultCode);
        }
        HistoryBatch out = new HistoryBatch(events, bytesLeft);
        out.longPauses = envelopes.longPauses;
        out.longestPauseMs = envelopes.longestPauseMs;
        return out;
    }

    /** Drop replayed (older than cursor) and implausible events and compute the next cursor. */
    public static HistoryBatch validate(HistoryBatch batch, long batchStart) {
        return validate(batch, batchStart, false, null);
    }

    /**
     * Whether the next request must start again at the newest time of a full batch (issue #577): the ring cut the batch at
     * the number asked for, so more events with that same time may follow. Not when every event kept has that one time (a
     * group larger than a batch): then the cursor goes one further, as before, or the download would never move on.
     */
    static boolean holdAtNewest(boolean full, long minKept, long max) {
        return full && minKept < max;
    }

    /**
     * The counter time of the phone anchor after the batch that reached the present: the newest event's own time. Usually
     * that is {@code next - 1}; after a full last batch the cursor stays at its newest time (issue #577), so {@code next} is
     * that time itself. A batch without events (the one that only gave a held time's events again) keeps {@code next - 1}.
     */
    public static long anchorDs(List<RingEvent> events, long next) {
        long newest = -1;
        for (RingEvent e : events) newest = Math.max(newest, e.ds);
        return newest >= 0 ? newest : next - 1;
    }

    /** The key of an event inside one time group (tag, time and body, as the events table's unique key). */
    static String key(RingEvent e) {
        return e.tag + ":" + e.ds + ":" + Hex.encode(e.body);
    }

    /**
     * As {@link #validate(HistoryBatch, long)}; {@code full} when the ring sent as many events as asked for, and
     * {@code sameTime} the keys of the events at {@code batchStart} the batch before already gave (they come again after a
     * held cursor and count as replayed). A full batch keeps the cursor at its newest time (issue #577).
     */
    public static HistoryBatch validate(HistoryBatch batch, long batchStart, boolean full, java.util.Set<String> sameTime) {
        long max = batchStart, minKept = Long.MAX_VALUE;
        // At cursor 0 there is no known position to be too far ahead of (issue #106): a ring that ran
        // more than 180 days since boot has every counter past the limit. Anchor the limit on the
        // batch's own first counter instead, so later batches are still checked against the cursor.
        long limitBase = batchStart;
        if (batchStart == 0 && !batch.events.isEmpty()) {
            limitBase = Long.MAX_VALUE;
            for (RingEvent e : batch.events) limitBase = Math.min(limitBase, e.ds);
        }
        List<RingEvent> kept = new ArrayList<RingEvent>();
        List<RingEvent> dropped = new ArrayList<RingEvent>();
        int rejected = 0, replayed = 0;
        for (RingEvent e : batch.events) {
            if (e.ds < batchStart || (e.ds == batchStart && sameTime != null && sameTime.contains(key(e)))) {
                replayed++;
            } else if (e.ds <= limitBase + MAX_CURSOR_ADVANCE_DS) {
                max = Math.max(max, e.ds);
                minKept = Math.min(minKept, e.ds);
                kept.add(e);
            } else {
                rejected++;
                dropped.add(e);
            }
        }
        HistoryBatch out = new HistoryBatch(kept, batch.bytesLeft);
        out.held = !kept.isEmpty() && holdAtNewest(full, minKept, max);
        out.nextCursor = kept.isEmpty() ? batchStart : out.held ? max : max + 1;
        if (out.held) for (RingEvent e : kept) if (e.ds == max) out.atNewest.add(key(e));
        out.rejected = rejected;
        out.rejectedEvents.addAll(dropped);
        out.replayed = replayed;
        out.longPauses = batch.longPauses;
        out.longestPauseMs = batch.longestPauseMs;
        return out;
    }
}
