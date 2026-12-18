package app.openring.data;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;

/**
 * Every row of some tables of one file, as a restore reads them before its swap and writes them into the restored file after
 * it ({@link Db#replaceWith}): the period log ({@link Periods}), the life factors ({@link LifeLog}), the sleep sound marks
 * ({@link Sounds}) and the nights entered by hand ({@link HandNights}). One reader and one writer for all of them (issue #501),
 * so a fix reaches every log at once.
 *
 * The tables and columns come from the caller: {@code tables[t]} with {@code columns[t][0]} (the column list, as in SQL) and
 * {@code columns[t][1]} (one type letter per column: T text, I integer, anything else real). A value is read as it always was:
 * NULL stays null, T with {@code getString}, I with {@code getLong} and every other letter with {@code getDouble}.
 */
final class TableRows {
    /** Per table, in the order of the caller's list, its rows with the values of its columns. */
    final List<List<Object[]>> tables = new ArrayList<List<Object[]>>();

    /** Reads every row of each of {@code tables} of {@code d}. */
    static TableRows read(SQLiteDatabase d, String[] tables, String[][] columns) {
        TableRows r = new TableRows();
        for (int t = 0; t < tables.length; t++) {
            List<Object[]> rows = new ArrayList<Object[]>();
            String types = columns[t][1];
            Cursor c = d.rawQuery("SELECT " + columns[t][0] + " FROM " + tables[t], null);
            try {
                while (c.moveToNext()) {
                    Object[] row = new Object[types.length()];
                    for (int i = 0; i < row.length; i++) row[i] = value(c, i, types.charAt(i));
                    rows.add(row);
                }
            } finally {
                c.close();
            }
            r.tables.add(rows);
        }
        return r;
    }

    /** Column {@code i} of the cursor's row as type {@code k} (T, I, else real); null for NULL. */
    static Object value(Cursor c, int i, char k) {
        if (c.isNull(i)) return null;
        return k == 'T' ? c.getString(i) : k == 'I' ? (Object) c.getLong(i) : (Object) c.getDouble(i);
    }

    /**
     * Writes {@code r} into {@code d}, each row replacing the one with the same key, so the rows read before the swap win
     * over the restored file's; {@code step} ({@link Db#mergeStep}) after the first table, where a test can stop it. No
     * transaction of its own: the caller's ({@link #merge}, or {@link Sounds#merge} with its check of the clip files).
     */
    static void write(SQLiteDatabase d, TableRows r, String[] tables, String[][] columns, String step) throws java.io.IOException {
        for (int t = 0; t < tables.length; t++) {
            StringBuilder q = new StringBuilder();
            for (int i = 0; i < columns[t][1].length(); i++) q.append(i == 0 ? "?" : ", ?");
            String sql = "INSERT OR REPLACE INTO " + tables[t] + "(" + columns[t][0] + ") VALUES (" + q + ")";
            for (Object[] row : r.tables.get(t)) d.execSQL(sql, row);
            if (t == 0) Db.mergeStep(step);
        }
    }

    /** {@link #write} in one transaction: all rows or none. Running it twice gives the same result. */
    static void merge(SQLiteDatabase d, TableRows r, String[] tables, String[][] columns, String step) throws java.io.IOException {
        d.beginTransaction();
        try {
            write(d, r, tables, columns, step);
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }
}
