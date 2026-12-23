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

    /** Every row of the tables, read before a restore's swap. */
    static TableRows read(SQLiteDatabase d) {
        return TableRows.read(d, TABLES, ROWS);
    }

    /**
     * Writes the phone's rows into the restored file in one transaction, each replacing the backup's row with the same key.
     * Two tables take only what cannot clash with the backup's rows (review of #629): the time zones only after the backup's
     * zone history ({@link #zonesAfter}) and the screen sessions only where the backup has none ({@link #screenBeside}).
     * Returns the earliest start of a left out time the backup did not have (its nights must be analysed again without that
     * time), or NaN when there is none. Running it twice gives the same result.
     */
    static double merge(SQLiteDatabase d, TableRows phone) throws java.io.IOException {
        double first = Double.NaN;
        int ex = TABLES.length - 1;
        for (Object[] row : phone.tables.get(ex)) {
            android.database.Cursor c = d.rawQuery("SELECT 1 FROM excluded WHERE made = ? AND start = ? AND stop = ?",
                    new String[] {String.valueOf(row[2]), String.valueOf(row[0]), String.valueOf(row[1])});
            try {
                if (!c.moveToFirst() && row[0] != null) first = Double.isNaN(first) ? (Double) row[0] : Math.min(first, (Double) row[0]);
            } finally {
                c.close();
            }
        }
        TableRows carry = new TableRows();
        for (int t = 0; t < TABLES.length; t++) {
            List<Object[]> rows = phone.tables.get(t);
            if (TABLES[t].equals("zones")) rows = zonesAfter(d, rows);
            else if (TABLES[t].equals("screen")) rows = screenBeside(d, rows);
            carry.tables.add(rows);
        }
        TableRows.merge(d, carry, TABLES, ROWS, Db.MERGE_SCREEN);
        return first;
    }

    /**
     * The phone's zone rows {start, stop, id} that may join the restored ones without overlapping them. A zone row holds
     * everything up to its stop and the first row starts at 0, so a new phone's only row would, carried as it is, replace the
     * backup's first row and cover all of its past (a trip in the backup dated in the new phone's zone). So: all of them when
     * the backup has no zone row; else the rows that start after the backup's newest row stops, plus the backup's newest row
     * with the phone's later stop when the phone has that same row (same start and zone), as it has after going back to its
     * own copy. The backup's rows never change otherwise.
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
            double s = (Double) r[0];
            if (s > stop) out.add(r);
            else if (s == start && id.equals(r[2]) && (Double) r[1] > stop) out.add(r);
        }
        return out;
    }

    /**
     * The phone's screen sessions {start, stop} that do not overlap a session of the restored file (review of #629): a backup
     * from another phone and this phone's first read of Android's log (about a week back) can both hold the same minutes,
     * which would count twice. A session with the same start as one of the backup's is the same session and is kept (the
     * phone's, maybe longer, wins as for every carried table). One pass over the backup's sessions, sorted by start.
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
        java.util.Set<Double> same = new java.util.HashSet<Double>();
        for (int i = 0; i < starts.length; i++) {
            starts[i] = own.get(i)[0];
            reach[i] = Math.max(i == 0 ? Double.NEGATIVE_INFINITY : reach[i - 1], own.get(i)[1]);
            same.add(starts[i]);
        }
        List<Object[]> out = new ArrayList<Object[]>();
        for (Object[] r : phone) {
            double s = (Double) r[0], e = (Double) r[1];
            if (same.contains(s)) {
                out.add(r);
                continue;
            }
            // the backup's sessions that start before this one stops: one of them overlaps when the furthest stop among them
            // lies after this one's start
            int lo = 0, hi = starts.length;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (starts[mid] < e) lo = mid + 1;
                else hi = mid;
            }
            if (lo == 0 || reach[lo - 1] <= s) out.add(r);
        }
        return out;
    }
}
