package app.openring.data;

import android.content.Context;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import app.openring.core.EventCodec;
import app.openring.core.analysis.LastWorn;

/**
 * The reads of the screens that must open when the history cannot be read (issue #537): Data check with its Raw events
 * tab, and Find my ring's last worn strip. A damaged file is kept since issue #255, so every read of it fails until a
 * copy replaces it; these return the error instead of throwing it, so the page meant to explain the problem, and the
 * search that needs no history, stay open. They only read: nothing stored changes, and a readable history gives exactly
 * what the plain calls give.
 */
public final class SafeRead {
    private SafeRead() {}

    /** A value, or the error that kept it from being read (then {@code value} is null). */
    public static final class Read<T> {
        public final T value;
        public final RuntimeException error;

        Read(T value, RuntimeException error) {
            this.value = value;
            this.error = error;
        }

        public boolean ok() {
            return error == null;
        }
    }

    /** {@link DataCheck#run(Context, LocalDate)}, or the error it stopped with. */
    public static Read<DataCheck.Report> check(Context c, LocalDate today) {
        try {
            return new Read<DataCheck.Report>(DataCheck.run(c, today), null);
        } catch (RuntimeException e) {
            return new Read<DataCheck.Report>(null, e);
        }
    }

    /** The Raw events tab: the newest {@code limit} events, one line each in {@code zone}, or the error. */
    public static Read<String> rawEvents(Context c, int limit, ZoneId zone) {
        try {
            return new Read<String>(rawText(Db.get(c).recentEvents(limit), zone), null);
        } catch (RuntimeException e) {
            return new Read<String>(null, e);
        }
    }

    /** The Raw events text of {@code rows} (as the tab showed it before issue #537). */
    static String rawText(List<Db.Row> rows, ZoneId zone) {
        DateTimeFormatter f = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(zone);
        StringBuilder sb = new StringBuilder();
        for (Db.Row r : rows) {
            sb.append(Double.isNaN(r.unix) ? "undated       " : f.format(Instant.ofEpochSecond((long) r.unix)))
                    .append("  ").append(EventCodec.name(r.tag)).append("  ").append(EventCodec.describe(r.tag, r.body)).append('\n');
        }
        return sb.length() == 0 ? "No events stored yet." : sb.toString();
    }

    /** {@link RightNow#lastWorn} of the history in use, or the error (Find my ring then searches without it). */
    public static Read<LastWorn.Result> lastWorn(Context c, double nowUnix) {
        try {
            return new Read<LastWorn.Result>(RightNow.lastWorn(Db.get(c), nowUnix), null);
        } catch (RuntimeException e) {
            return new Read<LastWorn.Result>(null, e);
        }
    }
}
