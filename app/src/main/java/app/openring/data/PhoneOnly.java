package app.openring.data;

import android.database.sqlite.SQLiteDatabase;

/**
 * The phone's own records that no ring, watch or backup can bring back (issue #606): its screen sessions, the apps in front
 * and the spans of Android's usage log really read (Android keeps that log about a week), its time zones over time, and the
 * times the person left out because someone else wore the ring. A restore carries them from the phone into the restored
 * history ({@link Db#replaceWith}), the phone's row winning on the same key, like the period log and the life factors.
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
        TableRows.merge(d, phone, TABLES, ROWS, Db.MERGE_SCREEN);
        return first;
    }
}
