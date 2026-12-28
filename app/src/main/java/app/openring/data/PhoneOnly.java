package app.openring.data;

import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;

/**
 * The phone's own records that no ring, watch or backup can bring back (issue #606): its screen sessions, the apps in front
 * and the spans of Android's usage log really read (Android keeps that log about a week), its time zones over time, and the
 * times the person left out because someone else wore the ring. A restore carries them from the phone into the restored
 * history ({@link Db#replaceWith}), the phone's row winning on the same key, like the period log and the life factors; zones and
 * screen sessions only where they do not overlap the backup's ({@link #merge}).
 */
final class PhoneOnly {
    private PhoneOnly() {}

    static final String[] TABLES = {"screen", "apps", "screen_reads", "zones", "excluded"};
    /** Their columns and types for {@link TableRows} (R real, T text). */
    private static final String[][] ROWS = {
        {"start, stop", "RR"},
        {"pkg, start, stop", "TRR"},
        {"start, stop", "RR"},
        {"start, stop, id", "RRT"},
        {"start, stop, made, note", "RRRT"},
    };

    /** The kv notes that belong to rows of these tables (issue #607): the starts set aside from a clock that was ahead. */
    static final String[] NOTES = {Db.SCREEN_AHEAD, Db.APPS_AHEAD};
    /** The table each of {@link #NOTES} names rows of. */
    private static final String[] NOTED = {"screen", "apps"};

    /** The phone's rows of {@link #TABLES} and its values of {@link #NOTES} (null for none), read before a restore's swap. */
    static final class Rows {
        final TableRows rows;
        final String[] notes;

        Rows(TableRows rows, String[] notes) {
            this.rows = rows;
            this.notes = notes;
        }
    }

    /** Every row of the tables and the notes on them, read before a restore's swap. */
    static Rows read(SQLiteDatabase d) {
        String[] notes = new String[NOTES.length];
        for (int i = 0; i < NOTES.length; i++) notes[i] = kv(d, NOTES[i]);
        return new Rows(TableRows.read(d, TABLES, ROWS), notes);
    }

    /** What {@link #merge} found for the analysis: where nights must be analysed again (NaN for nowhere). */
    static final class Merged {
        /** The earliest start of a left out time the backup did not have. */
        double leftOut = Double.NaN;
        /** The earliest start of a carried screen session the backup did not have as it is. */
        double screen = Double.NaN;
        /**
         * The earliest start of a carried zone row in another zone than the backup's newest one (review of e0e69d4): time the
         * backup analysed in that zone now has another, as when {@link Analyzer#noteZone} opens a row.
         */
        double zone = Double.NaN;
    }

    /**
     * Writes the phone's rows into the restored file in one transaction, each replacing the backup's row with the same key.
     * Two tables take only what cannot clash with the backup's rows (review of #629): the time zones only after the backup's
     * zone history ({@link #zonesAfter}) and the screen sessions only where the backup has none ({@link #screenBeside}). The
     * notes on screen and app rows from a clock that was ahead ({@link #NOTES}) become the backup's and the phone's together,
     * only starts that still have a row. Returns where the nights must be analysed again ({@link Merged}). Running it twice
     * gives the same result.
     */
    static Merged merge(SQLiteDatabase d, Rows phone) throws java.io.IOException {
        Merged out = new Merged();
        int ex = TABLES.length - 1;
        for (Object[] row : phone.rows.tables.get(ex)) {
            android.database.Cursor c = d.rawQuery("SELECT 1 FROM excluded WHERE made = ? AND start = ? AND stop = ?",
                    new String[] {String.valueOf(row[2]), String.valueOf(row[0]), String.valueOf(row[1])});
            try {
                if (!c.moveToFirst() && row[0] != null) out.leftOut = Double.isNaN(out.leftOut) ? (Double) row[0] : Math.min(out.leftOut, (Double) row[0]);
            } finally {
                c.close();
            }
        }
        TableRows carry = new TableRows();
        for (int t = 0; t < TABLES.length; t++) {
            List<Object[]> rows = phone.rows.tables.get(t);
            if (TABLES[t].equals("zones")) {
                String newest = newestZone(d);
                rows = zonesAfter(d, rows);
                // a backup without any zone row was analysed in the phone's zone, as noteZone's first row changes nothing
                if (newest != null) for (Object[] r : rows) if (!newest.equals(r[2])) out.zone = Double.isNaN(out.zone) ? (Double) r[0] : Math.min(out.zone, (Double) r[0]);
            } else if (TABLES[t].equals("screen")) {
                rows = screenBeside(d, rows);
                out.screen = firstNew(d, rows);
            }
            carry.tables.add(rows);
        }
        d.beginTransaction();
        try {
            TableRows.write(d, carry, TABLES, ROWS, Db.MERGE_SCREEN);
            for (int i = 0; i < NOTES.length; i++) {
                String had = kv(d, NOTES[i]);
                java.util.TreeSet<Double> all = app.openring.core.ClockAhead.starts(had);
                all.addAll(app.openring.core.ClockAhead.starts(phone.notes[i]));
                java.util.TreeSet<Double> kept = new java.util.TreeSet<Double>();
                for (double s : all) if (has(d, NOTED[i], s)) kept.add(s);
                String v = kept.isEmpty() ? null : app.openring.core.ClockAhead.starts(kept);
                if (v == null ? had == null : v.equals(had)) continue;
                if (v == null) d.delete("kv", "k = ?", new String[] {NOTES[i]});
                else d.execSQL("INSERT OR REPLACE INTO kv(k, v) VALUES (?, ?)", new Object[] {NOTES[i], v});
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
        return out;
    }

    /** The zone id of the newest zone row of {@code d}, null for none. */
    private static String newestZone(SQLiteDatabase d) {
        android.database.Cursor c = d.rawQuery("SELECT id FROM zones ORDER BY start DESC LIMIT 1", null);
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    /** kv value {@code k} of {@code d}, or null. */
    private static String kv(SQLiteDatabase d, String k) {
        android.database.Cursor c = d.rawQuery("SELECT v FROM kv WHERE k = ?", new String[] {k});
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    /** Whether {@code table} has a row that starts at {@code start}. */
    private static boolean has(SQLiteDatabase d, String table, double start) {
        android.database.Cursor c = d.rawQuery("SELECT 1 FROM " + table + " WHERE start = ? LIMIT 1", new String[] {String.valueOf(start)});
        try {
            return c.moveToFirst();
        } finally {
            c.close();
        }
    }

    /**
     * The earliest start among the screen sessions {start, stop} that the restored file does not hold as they are (new, or
     * with another stop), read before they are written; NaN when there is none.
     */
    private static double firstNew(SQLiteDatabase d, List<Object[]> rows) {
        double first = Double.NaN;
        for (Object[] r : rows) {
            double s = (Double) r[0];
            if (!Double.isNaN(first) && s >= first) continue;
            android.database.Cursor c = d.rawQuery("SELECT 1 FROM screen WHERE start = ? AND stop = ?", new String[] {String.valueOf(r[0]), String.valueOf(r[1])});
            try {
                if (!c.moveToFirst()) first = s;
            } finally {
                c.close();
            }
        }
        return first;
    }

    /**
     * The phone's zone rows {start, stop, id} that may join the restored ones without overlapping them. A zone row holds
     * everything up to its stop and the first row starts at 0, so a new phone's only row would, carried as it is, replace the
     * backup's first row and cover all of its past (a trip in the backup dated in the new phone's zone). So: all of them when
     * the backup has no zone row; else the rows that start after the backup's newest row stops, and the phone's row that
     * holds that stop (review of e2c1b7c), from that stop on: in the backup's newest zone it extends that row (as after going
     * back to the phone's own copy), in another zone it opens a row at the backup's stop (one second after the newest row's
     * start when both are the same, as {@link Db#noteZone} does). A row starting exactly at the backup's stop counts as one
     * that holds it. The backup's rows never change otherwise, so every span keeps its zone.
     */
    static List<Object[]> zonesAfter(SQLiteDatabase d, List<Object[]> phone) {
        android.database.Cursor c = d.rawQuery("SELECT start, stop, id FROM zones ORDER BY start DESC LIMIT 1", null);
        double start, stop;
        String id;
        try {
            if (!c.moveToFirst()) return phone;
            start = c.getDouble(0);
            stop = c.getDouble(1);
            id = c.getString(2);
        } finally {
            c.close();
        }
        List<Object[]> out = new ArrayList<Object[]>();
        for (Object[] r : phone) {
            double s = (Double) r[0], e = (Double) r[1];
            if (s > stop) {
                out.add(r);
            } else if (e > stop || (s == stop && !id.equals(r[2]))) {
                // the phone's row that holds the backup's newest stop: only its part from that stop on
                if (id.equals(r[2])) {
                    out.add(new Object[] {start, e, id});
                } else {
                    double from = stop <= start ? start + 1 : stop;
                    out.add(new Object[] {from, Math.max(e, from), r[2]});
                }
            }
        }
        return out;
    }

    /**
     * The phone's screen sessions {start, stop} that do not overlap a session of the restored file (review of #629): a backup
     * from another phone and this phone's first read of Android's log (about a week back) can both hold the same minutes,
     * which would count twice. A session with the same start as one of the backup's is the same session and replaces it (the
     * phone's, maybe longer, wins as for every carried table), unless it then overlaps another of the backup's sessions
     * (review of e2c1b7c). A binary search over the backup's sessions, sorted by start, for each.
     */
    static List<Object[]> screenBeside(SQLiteDatabase d, List<Object[]> phone) {
        List<double[]> own = new ArrayList<double[]>();
        android.database.Cursor c = d.rawQuery("SELECT start, stop FROM screen ORDER BY start", null);
        try {
            while (c.moveToNext()) own.add(new double[] {c.getDouble(0), c.getDouble(1)});
        } finally {
            c.close();
        }
        if (own.isEmpty()) return phone;
        double[] starts = new double[own.size()], reach = new double[own.size()];
        for (int i = 0; i < starts.length; i++) {
            starts[i] = own.get(i)[0];
            reach[i] = Math.max(i == 0 ? Double.NEGATIVE_INFINITY : reach[i - 1], own.get(i)[1]);
        }
        List<Object[]> out = new ArrayList<Object[]>();
        for (Object[] r : phone) {
            double s = (Double) r[0], e = (Double) r[1];
            // the backup's sessions that start before this one starts and before it stops
            int at = below(starts, s), lo = below(starts, e);
            if (at < starts.length && starts[at] == s) {
                // the same start replaces that session (review of e2c1b7c): the others must not overlap, the ones before it
                // reach past this start or one after it starts before this one stops
                if ((at == 0 || reach[at - 1] <= s) && lo <= at + 1) out.add(r);
            } else if (lo == 0 || reach[lo - 1] <= s) {
                // one of the backup's sessions that start before this one stops overlaps when the furthest stop among them
                // lies after this one's start
                out.add(r);
            }
        }
        return out;
    }

    /** How many of {@code sorted} lie below {@code x} (the index of the first one at or after it). */
    private static int below(double[] sorted, double x) {
        int lo = 0, hi = sorted.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (sorted[mid] < x) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }
}
