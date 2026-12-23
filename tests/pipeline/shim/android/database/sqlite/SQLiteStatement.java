package android.database.sqlite;
import java.sql.*;
public class SQLiteStatement {
    final SQLiteDatabase db;
    final PreparedStatement p;
    /** Statements compiled and not closed yet, so a test can see one left open (Android only frees it in its finalizer). */
    public static final java.util.concurrent.atomic.AtomicInteger OPEN = new java.util.concurrent.atomic.AtomicInteger();
    private boolean closed;
    SQLiteStatement(SQLiteDatabase db, PreparedStatement p) { this.db = db; this.p = p; OPEN.incrementAndGet(); }
    public void bindLong(int i, long v) { try { p.setLong(i, v); } catch (SQLException e) { throw new RuntimeException(e); } }
    public void bindDouble(int i, double v) { try { p.setDouble(i, v); } catch (SQLException e) { throw new RuntimeException(e); } }
    public void bindNull(int i) { try { p.setNull(i, Types.NULL); } catch (SQLException e) { throw new RuntimeException(e); } }
    public void bindString(int i, String v) { try { p.setString(i, v); } catch (SQLException e) { throw new RuntimeException(e); } }
    public void bindBlob(int i, byte[] v) { try { p.setBytes(i, v); } catch (SQLException e) { throw new RuntimeException(e); } }
    public int executeUpdateDelete() { db.mayWrite(); try { return p.executeUpdate(); } catch (SQLException e) { throw db.fail(e); } }
    public void close() { if (!closed) { closed = true; OPEN.decrementAndGet(); } try { p.close(); } catch (SQLException e) { throw new RuntimeException(e); } }
    /** -1 when the row was ignored by a conflict clause, as on Android. */
    public long executeInsert() {
        db.mayWrite();
        try { int n = p.executeUpdate(); if (n == 0) return -1;
            try (Statement s = p.getConnection().createStatement(); ResultSet r = s.executeQuery("SELECT last_insert_rowid()")) { r.next(); return r.getLong(1); }
        } catch (SQLException e) { throw db.fail(e); }
    }
}
