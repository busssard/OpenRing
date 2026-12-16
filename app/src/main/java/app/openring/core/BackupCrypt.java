package app.openring.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Arrays;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The encrypted backup file (issue #506, step 1 of the design round's decisions of 8 December): a password protected
 * wrapper around any stream (the backup's zip), in plain Java ({@code javax.crypto} only, AES-256-GCM, PBKDF2 with
 * HMAC SHA 256, HMAC SHA 256), so the JVM tests cover every byte. Nothing in the app calls it yet.
 *
 * <p><b>Keys.</b> A random 256 bit <i>backup key</i> is made once when the lock is turned on ({@link #newBackupKey}).
 * {@link #seal} wraps it with a key derived from the password (PBKDF2 with HMAC SHA 256, {@link #DEFAULT_ROUNDS} rounds,
 * 16 byte random salt; the password is NFC normalised and read as UTF-8, and PBKDF2 is computed here over those bytes
 * with {@code Mac}, so no provider decides the encoding) into a {@link Sealed} record, made once per
 * password and stored; every file carries a copy of it. So a background job that holds the backup key (never the
 * password) can write files with {@link #encrypt}, and only the password opens them ({@link #decrypt(InputStream, char[])}),
 * on this phone or another one. Each file gets a random 16 byte <i>file id</i> and its own key,
 * {@code HMAC SHA 256(backup key, file id)}.
 *
 * <p><b>Header</b> ({@link #HEADER_BYTES} = 157 bytes, numbers big endian):
 * <pre>
 *   0  12  magic "OPENRING-ENC" (ASCII)
 *  12   1  format version, 1          \
 *  13   4  PBKDF2 rounds               |
 *  17  16  salt                        |  the Sealed record (97 bytes),
 *  33  12  nonce of the wrapped key    |  the same in every file made
 *  45  48  wrapped backup key          |  with one password
 *          (AES-256-GCM, 32 + 16 tag)  |
 *  93  16  key check                  /
 * 109  16  file id (random)
 * 125  32  SHA 256 of bytes 0 to 124
 * </pre>
 * The wrapped key's authenticated data is "OPENRING-KEY", the version, the rounds and the salt. The key check is the
 * first 16 bytes of {@code HMAC SHA 256(backup key, "OPENRING-CHECK")}: it lets {@link #encrypt} refuse a backup key
 * that does not belong to the record (files nobody could open) and lets {@link #decrypt(InputStream, byte[])} tell a
 * file of another key apart; it reveals nothing of the key. "OPENRING-CHECK" has 14 bytes and a file id 16, so the two
 * HMAC inputs never meet. The SHA 256 is no protection (anyone can recompute it), it only tells a damaged header apart
 * from a wrong password; the protection is the GCM tags.
 *
 * <p><b>Body.</b> The plain stream in chunks of {@link #CHUNK} (1 MB) bytes; every chunk but the last is full, the last
 * holds 0 to 1 MB (an empty input still writes one empty last chunk). Each chunk is AES-256-GCM under the file key with
 * a 128 bit tag, stored as its cipher text plus tag (1 MB + 16 bytes for a full chunk). Nonce (12 bytes): the first 4
 * bytes of the file id, then the chunk number as 8 bytes. It never repeats under one key: within a file the chunk
 * number only counts up, and a writer whose chunk failed to go out seals nothing more (so a chunk is never sealed
 * again with other content or another last flag); another file has another random file id and so another key (a
 * repeat needs two equal 128 bit random ids). Authenticated data of a chunk: the whole header (157 bytes), the chunk number (8 bytes) and a last
 * flag (1 byte, 1 on the last chunk). So a changed header, chunks swapped or moved, a file cut at a chunk edge (its new
 * last chunk was not written as last) and anything appended are all caught by a tag.
 *
 * <p><b>Streaming.</b> Both directions hold one chunk at a time (about 2 MB), never the file. The writer writes the last
 * chunk only in {@link Writer#finish}, the explicit commit: a {@code close} without it (a producer that failed inside a
 * try with resources) or after any failed write leaves a file without a last chunk, which every reader refuses as
 * {@link #DAMAGED}. The reader releases a chunk's bytes only after that chunk's tag checked, and after a refused chunk
 * it refuses every later read; the file as a whole is proven only when the stream reached its end ({@code read}
 * returned -1) or {@link #decrypt(InputStream, char[], OutputStream)} returned, so a caller copies into a temporary file
 * and uses it only then.
 *
 * <p><b>Refusals</b> ({@link Refused#reason}): {@link #NOT_ENCRYPTED} (no magic: a plain zip, another file),
 * {@link #UNSUPPORTED} (a newer format version), {@link #WRONG_PASSWORD}, {@link #WRONG_KEY} (opened with a backup key
 * the file was not made with), {@link #DAMAGED} (a changed byte, a cut off or half written file; the two cannot be told
 * apart in the last chunk, so they share one reason).
 */
public final class BackupCrypt {
    private BackupCrypt() {}

    /** The PBKDF2 rounds a new record gets (OWASP's advice for PBKDF2 HMAC SHA 256 in 2023); stored in each file. */
    public static final int DEFAULT_ROUNDS = 600_000;
    /**
     * The rounds a record may have: fewer are refused when sealing and reading; more are refused too, so a made up file
     * cannot keep a slow phone busy for minutes (5 000 000 is about 8 times the default). More rounds read as damaged, so an app
     * that ever writes more than this maximum must raise {@link #VERSION} too: today's app then says to update instead.
     */
    public static final int MIN_ROUNDS = 1_000, MAX_ROUNDS = 5_000_000;
    /** Plain bytes per chunk. */
    public static final int CHUNK = 1 << 20;
    public static final int VERSION = 1;
    public static final int KEY_BYTES = 32, SALT_BYTES = 16, NONCE_BYTES = 12, TAG_BYTES = 16, ID_BYTES = 16,
            CHECK_BYTES = 16, SUM_BYTES = 32;
    static final byte[] MAGIC = ascii("OPENRING-ENC");
    static final byte[] WRAP_LABEL = ascii("OPENRING-KEY");
    static final byte[] CHECK_LABEL = ascii("OPENRING-CHECK");
    /** Length of a {@link Sealed} record: version, rounds, salt, nonce, wrapped key, key check. */
    public static final int SEALED_BYTES = 1 + 4 + SALT_BYTES + NONCE_BYTES + KEY_BYTES + TAG_BYTES + CHECK_BYTES;
    public static final int HEADER_BYTES = MAGIC.length + SEALED_BYTES + ID_BYTES + SUM_BYTES;

    /** Why a file was refused. */
    public static final int NOT_ENCRYPTED = 1, UNSUPPORTED = 2, WRONG_PASSWORD = 3, WRONG_KEY = 4, DAMAGED = 5;

    /** A file refused, with one of the reasons above and a plain sentence. */
    public static final class Refused extends IOException {
        public final int reason;

        public Refused(int reason) {
            super(text(reason));
            this.reason = reason;
        }
    }

    /** The plain sentence for a reason. */
    public static String text(int reason) {
        switch (reason) {
            case NOT_ENCRYPTED: return "This file is not an encrypted Open Ring backup.";
            case UNSUPPORTED: return "This backup was made by a newer version of Open Ring. Update the app to open it.";
            case WRONG_PASSWORD: return "Wrong password for this backup.";
            case WRONG_KEY: return "This backup belongs to an earlier password lock or to another phone. Open it with the password used then.";
            case DAMAGED: return "This backup is damaged or incomplete and cannot be opened.";
            default: return "This backup cannot be opened.";
        }
    }

    // ------------------------------------------------------------------ keys

    /** A new random backup key. */
    public static byte[] newBackupKey(SecureRandom random) {
        byte[] k = new byte[KEY_BYTES];
        random.nextBytes(k);
        return k;
    }

    /** The backup key wrapped with a password: what is stored once per password and copied into every file. */
    public static final class Sealed {
        public final int rounds;
        final byte[] salt, nonce, wrapped, check;

        Sealed(int rounds, byte[] salt, byte[] nonce, byte[] wrapped, byte[] check) {
            this.rounds = rounds;
            this.salt = salt;
            this.nonce = nonce;
            this.wrapped = wrapped;
            this.check = check;
        }

        /** The record as {@link #SEALED_BYTES} bytes (version first), for storing it. */
        public byte[] toBytes() {
            byte[] b = new byte[SEALED_BYTES];
            b[0] = (byte) VERSION;
            putInt(b, 1, rounds);
            int at = 5;
            for (byte[] part : new byte[][]{salt, nonce, wrapped, check}) {
                System.arraycopy(part, 0, b, at, part.length);
                at += part.length;
            }
            return b;
        }

        /** Reads a stored record; refuses another version, a wrong length or rounds out of range. */
        public static Sealed fromBytes(byte[] b) throws Refused {
            if (b == null || b.length < 1) throw new Refused(DAMAGED);
            if ((b[0] & 0xff) != VERSION) throw new Refused(UNSUPPORTED);
            if (b.length != SEALED_BYTES) throw new Refused(DAMAGED);
            int rounds = getInt(b, 1);
            if (rounds < MIN_ROUNDS || rounds > MAX_ROUNDS) throw new Refused(DAMAGED);
            int at = 5;
            byte[] salt = Arrays.copyOfRange(b, at, at += SALT_BYTES);
            byte[] nonce = Arrays.copyOfRange(b, at, at += NONCE_BYTES);
            byte[] wrapped = Arrays.copyOfRange(b, at, at += KEY_BYTES + TAG_BYTES);
            byte[] check = Arrays.copyOfRange(b, at, at + CHECK_BYTES);
            return new Sealed(rounds, salt, nonce, wrapped, check);
        }

        /** Whether this record was made for that backup key (no password needed). */
        public boolean belongsTo(byte[] backupKey) {
            return MessageDigest.isEqual(check, keyCheck(backupKey));
        }
    }

    /** Wraps the backup key with the password, {@link #DEFAULT_ROUNDS} rounds. Slow on purpose: never on the main thread. */
    public static Sealed seal(char[] password, byte[] backupKey) {
        return seal(password, backupKey, DEFAULT_ROUNDS, new SecureRandom());
    }

    /** {@link #seal(char[], byte[])} with the rounds and the random source given (tests, a later change of rounds). */
    public static Sealed seal(char[] password, byte[] backupKey, int rounds, SecureRandom random) {
        if (backupKey == null || backupKey.length != KEY_BYTES) throw new IllegalArgumentException("backup key must be 32 bytes");
        if (rounds < MIN_ROUNDS || rounds > MAX_ROUNDS) throw new IllegalArgumentException("rounds out of range: " + rounds);
        byte[] salt = new byte[SALT_BYTES], nonce = new byte[NONCE_BYTES];
        random.nextBytes(salt);
        random.nextBytes(nonce);
        byte[] pk = passwordKey(password, salt, rounds);
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(pk, "AES"), new GCMParameterSpec(TAG_BYTES * 8, nonce));
            c.updateAAD(wrapAad(rounds, salt));
            byte[] wrapped = c.doFinal(backupKey);
            return new Sealed(rounds, salt, nonce, wrapped, keyCheck(backupKey));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM is missing", e);
        } finally {
            Arrays.fill(pk, (byte) 0);
        }
    }

    /** The backup key from a record and the password (also a password check); {@link #WRONG_PASSWORD} if it does not fit. */
    public static byte[] open(char[] password, Sealed s) throws Refused {
        byte[] pk = passwordKey(password, s.salt, s.rounds);
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(pk, "AES"), new GCMParameterSpec(TAG_BYTES * 8, s.nonce));
            c.updateAAD(wrapAad(s.rounds, s.salt));
            byte[] key = c.doFinal(s.wrapped);
            if (!s.belongsTo(key)) {
                Arrays.fill(key, (byte) 0);
                throw new Refused(DAMAGED);
            }
            return key;
        } catch (AEADBadTagException e) {
            throw new Refused(WRONG_PASSWORD);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM is missing", e);
        } finally {
            Arrays.fill(pk, (byte) 0);
        }
    }

    /**
     * PBKDF2 HMAC SHA 256 (RFC 8018) over the password's bytes, NFC normalised and UTF-8; public for the known answer
     * tests. Written out with {@code Mac} rather than {@code SecretKeyFactory}, because Android's providers do not all
     * turn a password's characters into bytes the same way (some take only the low 8 bits of each character), and a
     * backup must open with the same password on any phone.
     */
    public static byte[] pbkdf2(char[] password, byte[] salt, int rounds, int bytes) {
        if (rounds < 1 || bytes < 1) throw new IllegalArgumentException("rounds and length must be positive");
        char[] typed = normalised(password);
        byte[] pw = utf8(typed);
        if (typed != password) Arrays.fill(typed, (char) 0); // our own copy; the caller wipes its array
        byte[] u = null, t = null;
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            // HMAC pads a short key with zero bytes (RFC 2104), so the empty password is the key of one zero byte;
            // SecretKeySpec refuses an empty array
            m.init(new SecretKeySpec(pw.length == 0 ? new byte[1] : pw, "HmacSHA256"));
            int h = m.getMacLength();
            u = new byte[h];
            t = new byte[h];
            byte[] out = new byte[bytes];
            for (int block = 1, at = 0; at < bytes; block++) {
                m.update(salt);
                m.update(new byte[]{(byte) (block >>> 24), (byte) (block >>> 16), (byte) (block >>> 8), (byte) block});
                m.doFinal(u, 0);
                System.arraycopy(u, 0, t, 0, h);
                for (int i = 1; i < rounds; i++) {
                    m.update(u);
                    m.doFinal(u, 0);
                    for (int j = 0; j < h; j++) t[j] ^= u[j];
                }
                int n = Math.min(h, bytes - at);
                System.arraycopy(t, 0, out, at, n);
                at += n;
            }
            return out;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is missing", e);
        } finally {
            Arrays.fill(pw, (byte) 0);
            if (u != null) Arrays.fill(u, (byte) 0);
            if (t != null) Arrays.fill(t, (byte) 0);
        }
    }

    /** The characters as UTF-8 bytes (no String here, and the buffer the encoder used is wiped). */
    static byte[] utf8(char[] chars) {
        ByteBuffer bb = StandardCharsets.UTF_8.encode(CharBuffer.wrap(chars));
        byte[] b = new byte[bb.remaining()];
        bb.get(b);
        if (bb.hasArray()) Arrays.fill(bb.array(), (byte) 0);
        return b;
    }

    /**
     * The same password typed on two keyboards can come as different code points (an "e" with a separate accent or
     * one "é"); NFC makes them one. Plain ASCII passwords are used as they are (the same array, no copy). Any other
     * password passes through a String, because Java's {@code Normalizer} takes and gives only those: that String cannot
     * be wiped and stays in memory until the garbage collector takes it. The array returned is a copy the caller wipes.
     */
    static char[] normalised(char[] password) {
        for (char ch : password) {
            if (ch >= 0x80) return Normalizer.normalize(new String(password), Normalizer.Form.NFC).toCharArray();
        }
        return password;
    }

    static byte[] passwordKey(char[] password, byte[] salt, int rounds) {
        return pbkdf2(password, salt, rounds, KEY_BYTES);
    }

    static byte[] wrapAad(int rounds, byte[] salt) {
        byte[] a = new byte[WRAP_LABEL.length + 1 + 4 + salt.length];
        System.arraycopy(WRAP_LABEL, 0, a, 0, WRAP_LABEL.length);
        a[WRAP_LABEL.length] = (byte) VERSION;
        putInt(a, WRAP_LABEL.length + 1, rounds);
        System.arraycopy(salt, 0, a, WRAP_LABEL.length + 5, salt.length);
        return a;
    }

    static byte[] keyCheck(byte[] backupKey) {
        return Arrays.copyOf(hmac(backupKey, CHECK_LABEL), CHECK_BYTES);
    }

    /** A file's own key: HMAC SHA 256(backup key, file id). Public for the tests. */
    public static byte[] fileKey(byte[] backupKey, byte[] fileId) {
        return hmac(backupKey, fileId);
    }

    /** A chunk's nonce: the first 4 bytes of the file id, then the chunk number (8 bytes). Public for the tests. */
    public static byte[] nonce(byte[] fileId, long chunk) {
        byte[] n = new byte[NONCE_BYTES];
        System.arraycopy(fileId, 0, n, 0, 4);
        for (int i = 0; i < 8; i++) n[4 + i] = (byte) (chunk >>> (56 - 8 * i));
        return n;
    }

    static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is missing", e);
        }
    }

    /** Whether a file's first bytes are an encrypted backup's magic (for telling it apart from a plain zip). */
    public static boolean looksEncrypted(byte[] head, int length) {
        if (head == null || length < MAGIC.length) return false;
        for (int i = 0; i < MAGIC.length; i++) if (head[i] != MAGIC[i]) return false;
        return true;
    }

    // ------------------------------------------------------------------ writing

    /**
     * An encrypting stream: writes the header at once, the chunks as they fill, the last chunk only on
     * {@link Writer#finish} (call it when everything was written, then close). Around it a {@code ZipOutputStream z} on the
     * writer {@code w} needs this order: {@code z.finish(); w.finish(); z.close();}. Closing only the zip (also by try with
     * resources) closes the writer without its last chunk, and the backup reads as damaged.
     */
    public static Writer encrypt(OutputStream out, byte[] backupKey, Sealed sealed) throws IOException {
        return encrypt(out, backupKey, sealed, new SecureRandom());
    }

    /** {@link #encrypt(OutputStream, byte[], Sealed)} with the random source for the file id given (tests). */
    public static Writer encrypt(OutputStream out, byte[] backupKey, Sealed sealed, SecureRandom random) throws IOException {
        if (backupKey == null || backupKey.length != KEY_BYTES) throw new IllegalArgumentException("backup key must be 32 bytes");
        if (!sealed.belongsTo(backupKey)) {
            throw new IllegalArgumentException("the backup key does not belong to this password record");
        }
        byte[] id = new byte[ID_BYTES];
        random.nextBytes(id);
        return new Writer(out, backupKey, sealed, id);
    }

    /**
     * Writes the encrypted file. {@link #finish} is the commit: it writes the last chunk. {@link #close} only closes the
     * stream under it; without {@code finish} before it the file has no last chunk and is refused as damaged, so a
     * producer that failed half way (an exception inside try with resources) never leaves a file that looks complete.
     * After any failure while a chunk goes out the writer is broken: later writes and {@code finish} throw, and nothing
     * is sealed again (the same chunk number with other content would reuse a key and nonce pair).
     */
    public static final class Writer extends OutputStream {
        private final OutputStream out;
        private final byte[] header, id, key;
        private final byte[] buf = new byte[CHUNK];
        private int filled;
        private long chunk;
        private boolean finished, broken;

        Writer(OutputStream out, byte[] backupKey, Sealed sealed, byte[] id) throws IOException {
            this.out = out;
            this.id = id;
            this.key = fileKey(backupKey, id);
            byte[] h = new byte[HEADER_BYTES];
            System.arraycopy(MAGIC, 0, h, 0, MAGIC.length);
            byte[] rec = sealed.toBytes();
            System.arraycopy(rec, 0, h, MAGIC.length, rec.length);
            System.arraycopy(id, 0, h, MAGIC.length + SEALED_BYTES, ID_BYTES);
            byte[] sum = sha256(h, 0, HEADER_BYTES - SUM_BYTES);
            System.arraycopy(sum, 0, h, HEADER_BYTES - SUM_BYTES, SUM_BYTES);
            this.header = h;
            out.write(h);
        }

        /** The file id (tests). */
        public byte[] fileId() {
            return id.clone();
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (broken) throw new IOException("encrypted backup failed earlier");
            if (finished) throw new IOException("encrypted backup already finished");
            if (off < 0 || len < 0 || off + len > b.length) throw new IndexOutOfBoundsException();
            while (len > 0) {
                // a full buffer is sealed only when more data comes, so the last chunk is always written by finish
                if (filled == CHUNK) flushChunk(false);
                int n = Math.min(len, CHUNK - filled);
                System.arraycopy(b, off, buf, filled, n);
                filled += n;
                off += n;
                len -= n;
            }
        }

        private void flushChunk(boolean last) throws IOException {
            // broken until this chunk is out: any exception (the cipher, the stream under it) leaves it broken
            broken = true;
            out.write(seal(key, id, header, chunk, last, buf, filled));
            chunk++;
            filled = 0;
            broken = false;
        }

        private void wipe() {
            Arrays.fill(buf, (byte) 0);
            Arrays.fill(key, (byte) 0);
        }

        /**
         * Writes the last chunk (an empty one for an empty stream) without closing the stream under it: call it once
         * everything was written. Throws if an earlier write failed. A second call does nothing.
         */
        public void finish() throws IOException {
            if (broken) throw new IOException("encrypted backup failed earlier");
            if (finished) return;
            try {
                flushChunk(true);
            } finally {
                if (broken) wipe();
            }
            finished = true;
            wipe();
            out.flush();
        }

        @Override
        public void flush() throws IOException {
            out.flush();
        }

        /**
         * Closes the stream under it. Writes no last chunk: after {@link #finish} the file is complete, without it the
         * file is incomplete on purpose. The writer takes no more bytes after this.
         */
        @Override
        public void close() throws IOException {
            if (!finished) broken = true;
            wipe();
            out.close();
        }
    }

    static byte[] seal(byte[] key, byte[] id, byte[] header, long chunk, boolean last, byte[] plain, int length) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BYTES * 8, nonce(id, chunk)));
            c.updateAAD(header);
            c.updateAAD(chunkAad(chunk, last));
            return c.doFinal(plain, 0, length);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM is missing", e);
        }
    }

    static byte[] chunkAad(long chunk, boolean last) {
        byte[] a = new byte[9];
        for (int i = 0; i < 8; i++) a[i] = (byte) (chunk >>> (56 - 8 * i));
        a[8] = (byte) (last ? 1 : 0);
        return a;
    }

    // ------------------------------------------------------------------ reading

    /** A decrypting stream opened with the password; the header and password are checked before this returns. */
    public static Reader decrypt(InputStream in, char[] password) throws IOException {
        Header h = readHeader(in);
        byte[] backupKey = open(password, h.sealed);
        try {
            return new Reader(in, h, backupKey);
        } finally {
            Arrays.fill(backupKey, (byte) 0);
        }
    }

    /**
     * A decrypting stream opened with the backup key instead of the password (a background job reading back the copy it
     * just wrote); {@link #WRONG_KEY} if the file was made with another backup key.
     */
    public static Reader decrypt(InputStream in, byte[] backupKey) throws IOException {
        Header h = readHeader(in);
        if (backupKey == null || backupKey.length != KEY_BYTES || !h.sealed.belongsTo(backupKey)) throw new Refused(WRONG_KEY);
        return new Reader(in, h, backupKey);
    }

    /** Decrypts the whole file into {@code out}; when this returns, every chunk was checked. Does not close either stream. */
    public static long decrypt(InputStream in, char[] password, OutputStream out) throws IOException {
        Reader r = decrypt(in, password);
        byte[] b = new byte[64 * 1024];
        long total = 0;
        for (int n; (n = r.read(b, 0, b.length)) != -1; ) {
            out.write(b, 0, n);
            total += n;
        }
        return total;
    }

    static final class Header {
        final byte[] bytes, id;
        final Sealed sealed;

        Header(byte[] bytes, byte[] id, Sealed sealed) {
            this.bytes = bytes;
            this.id = id;
            this.sealed = sealed;
        }
    }

    static Header readHeader(InputStream in) throws IOException {
        byte[] h = new byte[HEADER_BYTES];
        int got = readFully(in, h, 0, MAGIC.length + 1);
        if (got == 0) throw new Refused(NOT_ENCRYPTED);
        for (int i = 0; i < Math.min(got, MAGIC.length); i++) if (h[i] != MAGIC[i]) throw new Refused(NOT_ENCRYPTED);
        if (got < MAGIC.length + 1) throw new Refused(DAMAGED);  // the start of the magic, then the end of the file
        if ((h[MAGIC.length] & 0xff) != VERSION) throw new Refused(UNSUPPORTED);
        int rest = HEADER_BYTES - got;
        if (readFully(in, h, got, rest) < rest) throw new Refused(DAMAGED);
        byte[] sum = sha256(h, 0, HEADER_BYTES - SUM_BYTES);
        if (!MessageDigest.isEqual(sum, Arrays.copyOfRange(h, HEADER_BYTES - SUM_BYTES, HEADER_BYTES))) {
            throw new Refused(DAMAGED);
        }
        Sealed s = Sealed.fromBytes(Arrays.copyOfRange(h, MAGIC.length, MAGIC.length + SEALED_BYTES));
        byte[] id = Arrays.copyOfRange(h, MAGIC.length + SEALED_BYTES, MAGIC.length + SEALED_BYTES + ID_BYTES);
        return new Header(h, id, s);
    }

    /** Reads the chunks; returns a chunk's bytes only after its tag checked, -1 only after the last chunk checked. */
    public static final class Reader extends InputStream {
        private final InputStream in;
        private final Header header;
        private final byte[] key;
        private final byte[] cipher = new byte[CHUNK + TAG_BYTES];
        private byte[] plain = new byte[0];
        private int pos;
        private long chunk;
        private boolean done;
        private int peeked = -1;  // a byte read to see whether more follows, or -1
        private IOException failed;  // the refusal of a chunk, or the stream's error: every later read throws it again

        Reader(InputStream in, Header header, byte[] backupKey) {
            this.in = in;
            this.header = header;
            this.key = fileKey(backupKey, header.id);
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n == -1 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (off < 0 || len < 0 || off + len > b.length) throw new IndexOutOfBoundsException();
            if (len == 0) return 0;
            while (pos == plain.length) {
                if (done) return -1;
                if (failed != null) throw again(failed);
                try {
                    nextChunk();
                } catch (IOException e) {
                    failed = e;
                    Arrays.fill(key, (byte) 0);
                    throw e;
                }
            }
            int n = Math.min(len, plain.length - pos);
            System.arraycopy(plain, pos, b, off, n);
            pos += n;
            return n;
        }

        @Override
        public int available() {
            return plain.length - pos;
        }

        private static IOException again(IOException e) {
            if (e instanceof Refused) return new Refused(((Refused) e).reason);
            return new IOException("encrypted backup failed earlier: " + e.getMessage(), e);
        }

        private void nextChunk() throws IOException {
            int got = 0;
            if (peeked >= 0) {
                cipher[0] = (byte) peeked;
                peeked = -1;
                got = 1;
            }
            got += readFully(in, cipher, got, cipher.length - got);
            boolean last;
            if (got < cipher.length) {
                last = true;  // a short chunk ends the file
            } else {
                peeked = in.read();
                last = peeked == -1;
            }
            if (got < TAG_BYTES) throw new Refused(DAMAGED);  // no room for a tag: the file was cut
            Arrays.fill(plain, (byte) 0);
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                        new GCMParameterSpec(TAG_BYTES * 8, nonce(header.id, chunk)));
                c.updateAAD(header.bytes);
                c.updateAAD(chunkAad(chunk, last));
                plain = c.doFinal(cipher, 0, got);
            } catch (AEADBadTagException e) {
                throw new Refused(DAMAGED);
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("AES-GCM is missing", e);
            }
            pos = 0;
            chunk++;
            if (last) {
                done = true;
                Arrays.fill(key, (byte) 0);
            }
        }

        /** Closes the stream under it. */
        @Override
        public void close() throws IOException {
            Arrays.fill(key, (byte) 0);
            in.close();
        }
    }

    // ------------------------------------------------------------------ small helpers

    /** Reads up to {@code len} bytes, fewer only at the end of the stream; returns how many. */
    static int readFully(InputStream in, byte[] b, int off, int len) throws IOException {
        int got = 0;
        while (got < len) {
            int n = in.read(b, off + got, len - got);
            if (n == -1) break;
            if (n == 0) {
                int one = in.read();
                if (one == -1) break;
                b[off + got++] = (byte) one;
                continue;
            }
            got += n;
        }
        return got;
    }

    static byte[] sha256(byte[] b, int off, int len) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            d.update(b, off, len);
            return d.digest();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is missing", e);
        }
    }

    static void putInt(byte[] b, int at, int v) {
        b[at] = (byte) (v >>> 24);
        b[at + 1] = (byte) (v >>> 16);
        b[at + 2] = (byte) (v >>> 8);
        b[at + 3] = (byte) v;
    }

    static int getInt(byte[] b, int at) {
        return (b[at] & 0xff) << 24 | (b[at + 1] & 0xff) << 16 | (b[at + 2] & 0xff) << 8 | (b[at + 3] & 0xff);
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }
}
