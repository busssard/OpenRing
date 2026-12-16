import app.openring.core.BackupCrypt;
import app.openring.core.BackupCrypt.Refused;
import app.openring.core.BackupCrypt.Sealed;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;
import java.util.Random;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The encrypted backup format, {@code core/BackupCrypt} (issue #506, step 1): round trips of 0 bytes, 1 byte, exactly
 * 1 MB, 1 MB + 1 and 64 MB made on the fly in a time limit; cuts at every byte of a small file and at and around every
 * chunk edge of a large one; a flipped byte in each part of the header and in each chunk; chunks swapped; wrong password
 * and wrong key; garbage and short headers; two files of one backup key with different keys and nonces; the password
 * record reused; the rounds read from the header; and known answer vectors for PBKDF2 HMAC SHA 256 (RFC 7914, section
 * 11), HMAC SHA 256 (RFC 4231, case 1) and AES-256-GCM (McGrew and Viega, test cases 13 to 16). Made up data only. Run
 * with tests/run_tests.sh.
 */
public class BackupCryptTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    static void eq(String name, Object got, Object want) {
        boolean ok = Objects.equals(got, want);
        if (!ok) System.out.println("  got <" + got + "> want <" + want + ">");
        check(name, ok);
    }

    /** Rounds for most tests: the minimum, so the suite stays fast; the default is tested once. */
    static final int FAST = BackupCrypt.MIN_ROUNDS;
    static final int MB = BackupCrypt.CHUNK;
    static final char[] PW = "correct horse battery staple".toCharArray();

    /** A seeded random source, so a test run is repeatable. */
    static SecureRandom seeded(long seed) {
        SecureRandom r;
        try {
            r = SecureRandom.getInstance("SHA1PRNG");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        r.setSeed(seed);
        return r;
    }

    static final SecureRandom RND = seeded(506);
    static final byte[] KEY = BackupCrypt.newBackupKey(RND);
    static final Sealed SEALED = BackupCrypt.seal(PW, KEY, FAST, RND);

    public static void main(String[] args) throws Exception {
        vectors();
        roundTrips();
        records();
        refusals();
        cuts();
        flips();
        swaps();
        twoFiles();
        rounds();
        zip();
        normalisedCopy();
        streaming();
        failures();
        large();
        System.out.println("backup crypt: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------ helpers

    static byte[] plain(int n, long seed) {
        byte[] b = new byte[n];
        new Random(seed).nextBytes(b);
        return b;
    }

    static byte[] enc(byte[] plain) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (BackupCrypt.Writer e = BackupCrypt.encrypt(out, KEY, SEALED, RND)) {
            e.write(plain);
            e.finish();
        }
        return out.toByteArray();
    }

    static byte[] dec(byte[] file, char[] pw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        BackupCrypt.decrypt(new ByteArrayInputStream(file), pw, out);
        return out.toByteArray();
    }

    /** The reason a file is refused with the password, 0 if it opens. */
    static int refusal(byte[] file, char[] pw) {
        try {
            dec(file, pw);
            return 0;
        } catch (Refused r) {
            return r.reason;
        } catch (IOException e) {
            return -1;
        }
    }

    static int refusal(byte[] file) {
        return refusal(file, PW);
    }

    static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    static final int H = BackupCrypt.HEADER_BYTES, FULL = MB + BackupCrypt.TAG_BYTES;

    /** The header's SHA 256 written again after a deliberate change (an attacker can, so the tags must catch it). */
    static void resum(byte[] f) throws Exception {
        byte[] sum = MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(f, H - 32));
        System.arraycopy(sum, 0, f, H - 32, 32);
    }

    // ------------------------------------------------------------------ known answers

    static void vectors() throws Exception {
        // RFC 7914, section 11: PBKDF2 HMAC SHA 256
        eq("pbkdf2 passwd salt 1", hex(BackupCrypt.pbkdf2("passwd".toCharArray(), "salt".getBytes(StandardCharsets.US_ASCII), 1, 64)),
                "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc"
                        + "49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783");
        eq("pbkdf2 Password NaCl 80000", hex(BackupCrypt.pbkdf2("Password".toCharArray(), "NaCl".getBytes(StandardCharsets.US_ASCII), 80000, 64)),
                "4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56"
                        + "a1d425a1225833549adb841b51c9b3176a272bdebba1d078478f62b397f33c8d");
        // RFC 4231, test case 1: HMAC SHA 256 (the per file key)
        byte[] k = new byte[20];
        Arrays.fill(k, (byte) 0x0b);
        eq("hmac rfc 4231 case 1", hex(BackupCrypt.fileKey(k, "Hi There".getBytes(StandardCharsets.US_ASCII))),
                "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7");
        // the password is read as UTF-8 after NFC: an "é" typed as e plus accent gives the same key as one "é"
        byte[] salt = hex("000102030405060708090a0b0c0d0e0f");
        byte[] composed = BackupCrypt.pbkdf2("café au lait".toCharArray(), salt, 1000, 32);
        eq("nfc: two spellings one key", hex(BackupCrypt.pbkdf2("café au lait".toCharArray(), salt, 1000, 32)), hex(composed));
        eq("utf-8 as in RFC 8018", hex(composed), hex(refPbkdf2("café au lait".getBytes(StandardCharsets.UTF_8), salt, 1000, 32)));
        // characters beyond 8 bits and beyond 16 bits (a surrogate pair) are UTF-8 too, not cut to their low byte
        String wide = "密码 пароль \ud83d\udd11";
        eq("utf-8 of wide characters", hex(BackupCrypt.pbkdf2(wide.toCharArray(), salt, 1000, 32)),
                hex(refPbkdf2(wide.getBytes(StandardCharsets.UTF_8), salt, 1000, 32)));
        // the empty password: HMAC pads the key with zeros, so it is the key of one zero byte
        eq("empty password", hex(BackupCrypt.pbkdf2(new char[0], salt, 1000, 32)), hex(refPbkdf2(new byte[1], salt, 1000, 32)));
        // the same answers as Java's own PBKDF2WithHmacSHA256 for ASCII passwords, also past one block
        for (int len : new int[]{16, 32, 33, 64, 100}) {
            javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(PW, salt, 2000, len * 8);
            byte[] want = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            eq("as the provider, " + len + " bytes", hex(BackupCrypt.pbkdf2(PW, salt, 2000, len)), hex(want));
        }

        // McGrew and Viega, The Galois/Counter Mode of Operation, test cases 13 to 16 (AES-256)
        byte[] z = new byte[32], iv0 = new byte[12];
        eq("gcm case 13", hex(gcm(z, iv0, new byte[0], null)), "530f8afbc74536b9a963b4f1c4cb738b");
        eq("gcm case 14", hex(gcm(z, iv0, new byte[16], null)), "cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919");
        byte[] key = hex("feffe9928665731c6d6a8f9467308308feffe9928665731c6d6a8f9467308308");
        byte[] iv = hex("cafebabefacedbaddecaf888");
        byte[] p = hex("d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a72"
                + "1c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b391aafd255");
        eq("gcm case 15", hex(gcm(key, iv, p, null)),
                "522dc1f099567d07f47f37a32a84427d643a8cdcbfe5c0c97598a2bd2555d1aa"
                        + "8cb08e48590dbb3da7b08b1056828838c5f61e6393ba7a0abcc9f662898015ad"
                        + "b094dac5d93471bdec1a502270e3cc6c");
        eq("gcm case 16", hex(gcm(key, iv, Arrays.copyOf(p, 60), hex("feedfacedeadbeeffeedfacedeadbeefabaddad2"))),
                "522dc1f099567d07f47f37a32a84427d643a8cdcbfe5c0c97598a2bd2555d1aa"
                        + "8cb08e48590dbb3da7b08b1056828838c5f61e6393ba7a0abcc9f662"
                        + "76fc6ece0f4e1768cddf8853bb2d551b");
    }

    /** AES/GCM/NoPadding as BackupCrypt asks for it, so a broken provider fails here. */
    static byte[] gcm(byte[] key, byte[] iv, byte[] plain, byte[] aad) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        if (aad != null) c.updateAAD(aad);
        return c.doFinal(plain);
    }

    /** PBKDF2 written out from RFC 8018 over bytes, to pin the password's encoding. */
    static byte[] refPbkdf2(byte[] pw, byte[] salt, int rounds, int len) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(pw, "HmacSHA256"));
        byte[] out = new byte[len];
        for (int block = 1, at = 0; at < len; block++) {
            m.update(salt);
            byte[] u = m.doFinal(new byte[]{(byte) (block >>> 24), (byte) (block >>> 16), (byte) (block >>> 8), (byte) block});
            byte[] t = u.clone();
            for (int i = 1; i < rounds; i++) {
                u = m.doFinal(u);
                for (int j = 0; j < t.length; j++) t[j] ^= u[j];
            }
            int n = Math.min(t.length, len - at);
            System.arraycopy(t, 0, out, at, n);
            at += n;
        }
        return out;
    }

    // ------------------------------------------------------------------ round trips

    static void roundTrips() throws Exception {
        for (int n : new int[]{0, 1, 2, 4096, MB - 1, MB, MB + 1, 2 * MB, 2 * MB + 5}) {
            byte[] p = plain(n, n);
            byte[] f = enc(p);
            int chunks = Math.max(1, (n + MB - 1) / MB);
            eq("size of " + n, (long) f.length, (long) H + n + 16L * chunks);
            check("starts with the magic " + n, BackupCrypt.looksEncrypted(f, f.length));
            check("round trip " + n, Arrays.equals(dec(f, PW), p));
            // with the backup key instead of the password (the background read back)
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream r = BackupCrypt.decrypt(new ByteArrayInputStream(f), KEY)) {
                byte[] b = new byte[7777];
                for (int k; (k = r.read(b)) != -1; ) out.write(b, 0, k);
            }
            check("round trip with the key " + n, Arrays.equals(out.toByteArray(), p));
        }
        // an empty input still writes one empty last chunk
        eq("empty file is header and one tag", enc(new byte[0]).length, H + 16);
        // written one byte at a time and in odd pieces gives the same plain text
        byte[] p = plain(MB + 3, 9);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (BackupCrypt.Writer e = BackupCrypt.encrypt(out, KEY, SEALED, RND)) {
            int at = 0;
            for (int step = 1; at < p.length; step = step * 3 % 70001 + 1) {
                int n = Math.min(step, p.length - at);
                if (n == 1) e.write(p[at]);
                else e.write(p, at, n);
                at += n;
            }
            e.finish();
        }
        check("pieces round trip", Arrays.equals(dec(out.toByteArray(), PW), p));
        // read one byte at a time
        byte[] f = enc(plain(300, 3));
        InputStream r = BackupCrypt.decrypt(new ByteArrayInputStream(f), PW);
        ByteArrayOutputStream o2 = new ByteArrayOutputStream();
        for (int b; (b = r.read()) != -1; ) o2.write(b);
        check("byte by byte read", Arrays.equals(o2.toByteArray(), plain(300, 3)));
        eq("read after the end", r.read(), -1);
        // finish then write is refused, finish twice is fine
        BackupCrypt.Writer w = BackupCrypt.encrypt(new ByteArrayOutputStream(), KEY, SEALED, RND);
        w.finish();
        w.finish();
        boolean refused = false;
        try {
            w.write(1);
        } catch (IOException e) {
            refused = true;
        }
        check("write after finish refused", refused);
    }

    // ------------------------------------------------------------------ the password record

    static void records() throws Exception {
        byte[] b = SEALED.toBytes();
        eq("record length", b.length, BackupCrypt.SEALED_BYTES);
        Sealed back = Sealed.fromBytes(b);
        check("record round trip", Arrays.equals(back.toBytes(), b));
        check("record belongs to its key", back.belongsTo(KEY));
        check("record not to another key", !back.belongsTo(BackupCrypt.newBackupKey(RND)));
        check("open gives the key", Arrays.equals(BackupCrypt.open(PW, back), KEY));
        eq("open with a wrong password", reason(() -> BackupCrypt.open("wrong".toCharArray(), back)), BackupCrypt.WRONG_PASSWORD);
        // stored records that cannot be read
        eq("record of another version", reason(() -> Sealed.fromBytes(withByte(b, 0, 2))), BackupCrypt.UNSUPPORTED);
        eq("record too short", reason(() -> Sealed.fromBytes(Arrays.copyOf(b, b.length - 1))), BackupCrypt.DAMAGED);
        eq("record empty", reason(() -> Sealed.fromBytes(new byte[0])), BackupCrypt.DAMAGED);
        eq("record null", reason(() -> Sealed.fromBytes(null)), BackupCrypt.DAMAGED);
        byte[] low = b.clone();
        low[1] = low[2] = low[3] = 0;
        low[4] = 1;
        eq("record rounds below the minimum", reason(() -> Sealed.fromBytes(low)), BackupCrypt.DAMAGED);
        // a changed wrapped key with the check intact: GCM refuses, read as a wrong password
        eq("record wrapped key flipped", reason(() -> BackupCrypt.open(PW, Sealed.fromBytes(withByte(b, 40, b[40] ^ 1)))),
                BackupCrypt.WRONG_PASSWORD);
        // a changed check with the wrapped key intact: the key opens but does not belong
        eq("record check flipped", reason(() -> BackupCrypt.open(PW, Sealed.fromBytes(withByte(b, b.length - 1, b[b.length - 1] ^ 1)))),
                BackupCrypt.DAMAGED);
        // encrypt refuses a key that is not the record's
        boolean refused = false;
        try {
            BackupCrypt.encrypt(new ByteArrayOutputStream(), BackupCrypt.newBackupKey(RND), SEALED, RND);
        } catch (IllegalArgumentException e) {
            refused = true;
        }
        check("encrypt refuses a key of another record", refused);
        refused = false;
        try {
            BackupCrypt.seal(PW, KEY, FAST - 1, RND);
        } catch (IllegalArgumentException e) {
            refused = true;
        }
        check("seal refuses too few rounds", refused);
        refused = false;
        try {
            BackupCrypt.seal(PW, new byte[16], FAST, RND);
        } catch (IllegalArgumentException e) {
            refused = true;
        }
        check("seal refuses a short key", refused);
        // a new password for the same key: new files open with it, older files keep the old one
        Sealed other = BackupCrypt.seal("a new password".toCharArray(), KEY, FAST, RND);
        byte[] oldFile = enc(plain(100, 1));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (BackupCrypt.Writer e = BackupCrypt.encrypt(out, KEY, other, RND)) {
            e.write(plain(100, 1));
            e.finish();
        }
        check("new password opens the new file", Arrays.equals(dec(out.toByteArray(), "a new password".toCharArray()), plain(100, 1)));
        eq("old password does not open the new file", refusal(out.toByteArray()), BackupCrypt.WRONG_PASSWORD);
        check("old password opens the old file", Arrays.equals(dec(oldFile, PW), plain(100, 1)));
        // the texts are plain sentences, without dashes as punctuation
        for (int r = 1; r <= 6; r++) {
            String t = BackupCrypt.text(r);
            check("text " + r, t.endsWith(".") && !t.contains(" - ") && !t.contains("–") && !t.contains("—"));
        }
        eq("text of a refusal", new Refused(BackupCrypt.WRONG_PASSWORD).getMessage(), "Wrong password for this backup.");
    }

    /** The wiring of phase 1b: a zip written through the writer, in the order its javadoc gives, and the wrong order. */
    static void zip() throws IOException {
        for (int size : new int[] {0, 100, BackupCrypt.CHUNK + 5000}) {
            byte[] want = plain(size, 506);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            BackupCrypt.Writer w = BackupCrypt.encrypt(out, KEY, SEALED, RND);
            java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(w);
            z.putNextEntry(new java.util.zip.ZipEntry("openring.db"));
            z.write(want);
            z.closeEntry();
            z.finish();
            w.finish();
            z.close();
            java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new ByteArrayInputStream(dec(out.toByteArray(), PW)));
            java.util.zip.ZipEntry e = in.getNextEntry();
            ByteArrayOutputStream got = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) got.write(buf, 0, n);
            check("a zip of " + size + " bytes through the writer reads back", e != null && "openring.db".equals(e.getName()) && Arrays.equals(got.toByteArray(), want)
                    && in.getNextEntry() == null);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(BackupCrypt.encrypt(out, KEY, SEALED, RND))) {
            z.putNextEntry(new java.util.zip.ZipEntry("openring.db"));
            z.write(plain(100, 1));
            z.closeEntry();
        }
        eq("a zip only closed, the writer never finished: refused as damaged", refusal(out.toByteArray()), BackupCrypt.DAMAGED);
    }

    /** The caller's password array is never wiped or changed, whether it needed a normalised copy or not. */
    static void normalisedCopy() {
        for (String p : new String[] {"plain words", "caf\u00e9 words", "cafe\u0301 words"}) {
            char[] typed = p.toCharArray();
            BackupCrypt.pbkdf2(typed, new byte[16], 2, 32);
            check("the caller's password stays as typed (" + p.length() + " characters)", new String(typed).equals(p));
        }
        check("one accent typed two ways gives one key", Arrays.equals(BackupCrypt.pbkdf2("caf\u00e9".toCharArray(), new byte[16], 2, 32),
                BackupCrypt.pbkdf2("cafe\u0301".toCharArray(), new byte[16], 2, 32)));
    }

    interface Call {
        void run() throws Exception;
    }

    static int reason(Call c) {
        try {
            c.run();
            return 0;
        } catch (Refused r) {
            return r.reason;
        } catch (Exception e) {
            return -1;
        }
    }

    static void putInt(byte[] b, int at, int v) {
        for (int i = 0; i < 4; i++) b[at + i] = (byte) (v >>> (24 - 8 * i));
    }

    static byte[] withByte(byte[] b, int at, int v) {
        byte[] c = b.clone();
        c[at] = (byte) v;
        return c;
    }

    // ------------------------------------------------------------------ refusals

    static void refusals() throws Exception {
        byte[] f = enc(plain(5000, 5));
        eq("wrong password", refusal(f, "correct horse battery stapl".toCharArray()), BackupCrypt.WRONG_PASSWORD);
        eq("empty password", refusal(f, new char[0]), BackupCrypt.WRONG_PASSWORD);
        eq("wrong backup key", reason(() -> BackupCrypt.decrypt(new ByteArrayInputStream(f), BackupCrypt.newBackupKey(RND))),
                BackupCrypt.WRONG_KEY);
        eq("short backup key", reason(() -> BackupCrypt.decrypt(new ByteArrayInputStream(f), new byte[3])), BackupCrypt.WRONG_KEY);
        eq("empty file", refusal(new byte[0]), BackupCrypt.NOT_ENCRYPTED);
        eq("a plain zip", refusal("PK\u0003\u0004 and the rest of a zip".getBytes(StandardCharsets.ISO_8859_1)), BackupCrypt.NOT_ENCRYPTED);
        eq("json", refusal("{\"key\":\"00\"}".getBytes(StandardCharsets.US_ASCII)), BackupCrypt.NOT_ENCRYPTED);
        eq("one other byte", refusal(new byte[]{'X'}), BackupCrypt.NOT_ENCRYPTED);
        Random r = new Random(1);
        for (int i = 0; i < 200; i++) {
            byte[] g = new byte[r.nextInt(400)];
            r.nextBytes(g);
            if (g.length > 0 && g[0] == 'O') g[0] = 'o';
            if (g.length == 0) continue;
            eq("garbage " + i, refusal(g), BackupCrypt.NOT_ENCRYPTED);
        }
        // the magic, then garbage: the header's sum fails
        for (int i = 0; i < 50; i++) {
            byte[] g = new byte[H + r.nextInt(300)];
            r.nextBytes(g);
            System.arraycopy(f, 0, g, 0, 13);
            eq("magic then garbage " + i, refusal(g), BackupCrypt.DAMAGED);
        }
        eq("magic alone", refusal(Arrays.copyOf(f, 12)), BackupCrypt.DAMAGED);
        eq("start of the magic", refusal(Arrays.copyOf(f, 5)), BackupCrypt.DAMAGED);
        eq("newer version", refusal(withByte(f, 12, 2)), BackupCrypt.UNSUPPORTED);
        eq("newer version, short", refusal(Arrays.copyOf(withByte(f, 12, 2), 13)), BackupCrypt.UNSUPPORTED);
        eq("version 0", refusal(withByte(f, 12, 0)), BackupCrypt.UNSUPPORTED);
        check("looksEncrypted on a zip", !BackupCrypt.looksEncrypted(new byte[]{'P', 'K', 3, 4}, 4));
        check("looksEncrypted on too few bytes", !BackupCrypt.looksEncrypted(f, 11));
        check("looksEncrypted on null", !BackupCrypt.looksEncrypted(null, 0));
        // rounds in the header out of range, with a correct sum
        byte[] big = f.clone();
        big[13] = (byte) 0x7f;
        resum(big);
        eq("rounds above the maximum", refusal(big), BackupCrypt.DAMAGED);
        // the bound: 5 000 000 rounds at most (a made up file must not keep a slow phone busy for minutes)
        eq("max rounds", BackupCrypt.MAX_ROUNDS, 5_000_000);
        byte[] rec = SEALED.toBytes();
        byte[] atMax = rec.clone(), aboveMax = rec.clone();
        putInt(atMax, 1, BackupCrypt.MAX_ROUNDS);
        putInt(aboveMax, 1, BackupCrypt.MAX_ROUNDS + 1);
        eq("record with the maximum rounds is read", Sealed.fromBytes(atMax).rounds, BackupCrypt.MAX_ROUNDS);
        eq("record with one round more is refused", reason(() -> Sealed.fromBytes(aboveMax)), BackupCrypt.DAMAGED);
        byte[] above = f.clone();
        putInt(above, 13, BackupCrypt.MAX_ROUNDS + 1);
        resum(above);
        eq("header with one round more than the maximum", refusal(above), BackupCrypt.DAMAGED);
        // the stream is refused before any plain byte: decrypt throws before it returns a stream
        eq("wrong password before the stream", reason(() -> BackupCrypt.decrypt(new ByteArrayInputStream(f), "x".toCharArray())),
                BackupCrypt.WRONG_PASSWORD);
    }

    // ------------------------------------------------------------------ cut off files

    static void cuts() throws Exception {
        // a small file cut at every byte
        byte[] f = enc(plain(100, 7));
        int bad = 0;
        for (int n = 0; n < f.length; n++) {
            int want = n == 0 ? BackupCrypt.NOT_ENCRYPTED : BackupCrypt.DAMAGED;
            if (refusal(Arrays.copyOf(f, n)) != want) {
                bad++;
                System.out.println("  cut at " + n + ": " + refusal(Arrays.copyOf(f, n)));
            }
        }
        eq("small file cut at every byte", bad, 0);
        // an empty plain file cut at every byte
        byte[] e = enc(new byte[0]);
        bad = 0;
        for (int n = 1; n < e.length; n++) if (refusal(Arrays.copyOf(e, n)) != BackupCrypt.DAMAGED) bad++;
        eq("empty plain cut at every byte", bad, 0);
        // a file of three chunks cut at each chunk edge, around it, in the middle and in the last tag
        byte[] big = enc(plain(2 * MB + 5, 8));
        int[] at = {H, H + 1, H + 15, H + 16, H + MB / 2, H + FULL - 1, H + FULL, H + FULL + 1, H + FULL + 16,
                H + FULL + MB / 3, H + 2 * FULL - 1, H + 2 * FULL, H + 2 * FULL + 1, H + 2 * FULL + 16, big.length - 16,
                big.length - 1};
        for (int n : at) eq("three chunks cut at " + n, refusal(Arrays.copyOf(big, n)), BackupCrypt.DAMAGED);
        // a file of exactly one full chunk cut at its edge would be the header only
        byte[] one = enc(plain(MB, 4));
        eq("one full chunk, header only", refusal(Arrays.copyOf(one, H)), BackupCrypt.DAMAGED);
        // something appended after the last chunk
        byte[] longer = Arrays.copyOf(f, f.length + 1);
        eq("a byte appended", refusal(longer), BackupCrypt.DAMAGED);
        byte[] twice = Arrays.copyOf(big, big.length + FULL);
        System.arraycopy(big, H, twice, big.length, FULL);
        eq("a chunk appended again", refusal(twice), BackupCrypt.DAMAGED);
        // the stream gives back no byte of a chunk whose tag failed; earlier chunks were proven
        byte[] cut = Arrays.copyOf(big, H + FULL + 100);
        InputStream r = BackupCrypt.decrypt(new ByteArrayInputStream(cut), PW);
        byte[] first = new byte[MB];
        int got = 0;
        for (int n; got < MB && (n = r.read(first, got, MB - got)) > 0; ) got += n;
        check("first chunk released", got == MB && Arrays.equals(first, Arrays.copyOf(plain(2 * MB + 5, 8), MB)));
        boolean thrown = false;
        try {
            r.read();
        } catch (Refused x) {
            thrown = x.reason == BackupCrypt.DAMAGED;
        }
        check("cut second chunk gives no byte", thrown);
        // after a refused chunk every later read is refused too, without reading on in the file
        byte[] flipped = withByte(big, H + FULL + 5, big[H + FULL + 5] ^ 1);
        ByteArrayInputStream under = new ByteArrayInputStream(flipped);
        InputStream r2 = BackupCrypt.decrypt(under, PW);
        got = 0;
        for (int n; got < MB && (n = r2.read(first, got, MB - got)) > 0; ) got += n;
        int refusals = 0;
        for (int i = 0; i < 3; i++) {
            int left = under.available();
            try {
                r2.read(first, 0, 10);
            } catch (Refused x) {
                if (x.reason == BackupCrypt.DAMAGED && (i == 0 || under.available() == left)) refusals++;
            }
        }
        eq("refused chunk: later reads keep refusing and read no further", refusals, 3);
        eq("refused chunk: read of one byte refused too", reason(r2::read), BackupCrypt.DAMAGED);
    }

    // ------------------------------------------------------------------ flipped bytes

    static void flips() throws Exception {
        byte[] f = enc(plain(2 * MB + 5, 11));
        // every byte of the header
        int bad = 0;
        for (int i = 0; i < H; i++) {
            int want = i < 12 ? BackupCrypt.NOT_ENCRYPTED : i == 12 ? BackupCrypt.UNSUPPORTED : BackupCrypt.DAMAGED;
            int got = refusal(withByte(f, i, f[i] ^ 0x20));
            if (got != want) {
                bad++;
                System.out.println("  header byte " + i + ": " + got);
            }
        }
        eq("each header byte flipped", bad, 0);
        // a changed header with its sum written again: the tags catch it
        int[][] parts = {{16, 1, BackupCrypt.WRONG_PASSWORD}, {13, 1, BackupCrypt.DAMAGED}, {17, 16, BackupCrypt.WRONG_PASSWORD},
                {33, 12, BackupCrypt.WRONG_PASSWORD}, {45, 48, BackupCrypt.WRONG_PASSWORD}, {93, 16, BackupCrypt.DAMAGED},
                {109, 16, BackupCrypt.DAMAGED}};
        String[] names = {"rounds (low byte)", "rounds (high byte, out of range)", "salt", "wrap nonce", "wrapped key", "key check", "file id"};
        for (int p = 0; p < parts.length; p++) {
            for (int i : new int[]{parts[p][0], parts[p][0] + parts[p][1] - 1}) {
                byte[] g = withByte(f, i, f[i] ^ 1);
                resum(g);
                eq("forged " + names[p] + " byte " + i, refusal(g), parts[p][2]);
            }
        }
        // each chunk: its first, middle and last byte, its tag
        for (int c = 0; c < 3; c++) {
            int start = H + c * FULL, end = Math.min(f.length, start + FULL);
            for (int i : new int[]{start, (start + end) / 2, end - 17, end - 16, end - 1}) {
                eq("chunk " + c + " byte " + i, refusal(withByte(f, i, f[i] ^ 0x01)), BackupCrypt.DAMAGED);
            }
        }
    }

    // ------------------------------------------------------------------ chunks swapped

    static void swaps() throws Exception {
        byte[] f = enc(plain(3 * MB, 12));
        byte[] s = f.clone();
        System.arraycopy(f, H, s, H + FULL, FULL);
        System.arraycopy(f, H + FULL, s, H, FULL);
        eq("first two chunks swapped", refusal(s), BackupCrypt.DAMAGED);
        // the last chunk is full here, so it fits in another place too
        byte[] t = f.clone();
        System.arraycopy(f, H + FULL, t, H + 2 * FULL, FULL);
        System.arraycopy(f, H + 2 * FULL, t, H + FULL, FULL);
        eq("last two chunks swapped", refusal(t), BackupCrypt.DAMAGED);
        // a chunk dropped from the middle
        byte[] d = new byte[f.length - FULL];
        System.arraycopy(f, 0, d, 0, H + FULL);
        System.arraycopy(f, H + 2 * FULL, d, H + FULL, FULL);
        eq("middle chunk dropped", refusal(d), BackupCrypt.DAMAGED);
        // a chunk of another file of the same key, at the same place
        byte[] g = enc(plain(3 * MB, 12));
        byte[] m = f.clone();
        System.arraycopy(g, H, m, H, FULL);
        eq("chunk from another file", refusal(m), BackupCrypt.DAMAGED);
        // another file's header in front of this body
        byte[] h = f.clone();
        System.arraycopy(g, 0, h, 0, H);
        eq("header from another file", refusal(h), BackupCrypt.DAMAGED);
    }

    // ------------------------------------------------------------------ two files, one key

    static void twoFiles() throws Exception {
        byte[] p = plain(1000, 13);
        ByteArrayOutputStream a = new ByteArrayOutputStream(), b = new ByteArrayOutputStream();
        BackupCrypt.Writer wa = BackupCrypt.encrypt(a, KEY, SEALED, RND), wb = BackupCrypt.encrypt(b, KEY, SEALED, RND);
        wa.write(p);
        wb.write(p);
        wa.finish();
        wb.finish();
        wa.close();
        wb.close();
        byte[] fa = a.toByteArray(), fb = b.toByteArray();
        check("file ids differ", !Arrays.equals(wa.fileId(), wb.fileId()));
        check("file id is in the header", Arrays.equals(Arrays.copyOfRange(fa, 109, 125), wa.fileId()));
        check("file keys differ", !Arrays.equals(BackupCrypt.fileKey(KEY, wa.fileId()), BackupCrypt.fileKey(KEY, wb.fileId())));
        check("file key is not the backup key", !Arrays.equals(BackupCrypt.fileKey(KEY, wa.fileId()), KEY));
        check("nonces differ", !Arrays.equals(BackupCrypt.nonce(wa.fileId(), 0), BackupCrypt.nonce(wb.fileId(), 0)));
        check("nonces of one file differ by chunk", !Arrays.equals(BackupCrypt.nonce(wa.fileId(), 0), BackupCrypt.nonce(wa.fileId(), 1)));
        eq("nonce layout", hex(BackupCrypt.nonce(hex("0102030405060708090a0b0c0d0e0f10"), 0x0102030405L)),
                "010203040000000102030405");
        check("same record in both", Arrays.equals(Arrays.copyOfRange(fa, 12, 109), Arrays.copyOfRange(fb, 12, 109)));
        check("record in the header is the stored one", Arrays.equals(Arrays.copyOfRange(fa, 12, 109), SEALED.toBytes()));
        check("bodies differ", !Arrays.equals(Arrays.copyOfRange(fa, H, fa.length), Arrays.copyOfRange(fb, H, fb.length)));
        check("both open", Arrays.equals(dec(fa, PW), p) && Arrays.equals(dec(fb, PW), p));
        // the stored record reused across many files (as the background job will), read back from its bytes each time
        Sealed stored = Sealed.fromBytes(SEALED.toBytes());
        int ok = 0;
        for (int i = 0; i < 20; i++) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            try (BackupCrypt.Writer e = BackupCrypt.encrypt(o, KEY, stored, RND)) {
                e.write(plain(i * 37, i));
                e.finish();
            }
            if (Arrays.equals(dec(o.toByteArray(), PW), plain(i * 37, i))) ok++;
        }
        eq("record reused for 20 files", ok, 20);
        // the plain text is not in the file
        byte[] text = "a recognisable plain text that must not appear".getBytes(StandardCharsets.US_ASCII);
        byte[] ft = enc(text);
        check("plain text not in the file", indexOf(ft, Arrays.copyOf(text, 12)) < 0);
    }

    static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    // ------------------------------------------------------------------ rounds

    static void rounds() throws Exception {
        // the rounds are read from the header: a record with 1500 rounds opens, and its header says 1500
        Sealed s = BackupCrypt.seal(PW, KEY, 1500, RND);
        eq("rounds kept", s.rounds, 1500);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (BackupCrypt.Writer e = BackupCrypt.encrypt(o, KEY, s, RND)) {
            e.write(plain(10, 1));
            e.finish();
        }
        byte[] f = o.toByteArray();
        eq("rounds in the header", ((f[13] & 0xff) << 24) | ((f[14] & 0xff) << 16) | ((f[15] & 0xff) << 8) | (f[16] & 0xff), 1500);
        check("lower rounds used as stored", Arrays.equals(dec(f, PW), plain(10, 1)));
        // the same password with other rounds is another key: the header's number is what counts
        byte[] g = f.clone();
        g[16] = (byte) (g[16] + 1);
        resum(g);
        eq("rounds changed in the header", refusal(g), BackupCrypt.WRONG_PASSWORD);
        // the default, once (slow on purpose: about a quarter second here)
        long t0 = System.nanoTime();
        Sealed d = BackupCrypt.seal(PW, KEY);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        eq("default rounds", d.rounds, 600_000);
        eq("default rounds constant", BackupCrypt.DEFAULT_ROUNDS, 600_000);
        ByteArrayOutputStream od = new ByteArrayOutputStream();
        try (BackupCrypt.Writer e = BackupCrypt.encrypt(od, KEY, d)) {
            e.write(plain(10, 2));
            e.finish();
        }
        check("default rounds round trip", Arrays.equals(dec(od.toByteArray(), PW), plain(10, 2)));
        check("default rounds take time (" + ms + " ms)", ms >= 20);
    }

    // ------------------------------------------------------------------ streaming

    /** An input stream that gives at most a few bytes per read, like a slow file or pipe. */
    static final class Trickle extends InputStream {
        final InputStream in;
        final Random r = new Random(3);

        Trickle(InputStream in) {
            this.in = in;
        }

        @Override
        public int read() throws IOException {
            return in.read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            return in.read(b, off, Math.min(len, 1 + r.nextInt(5000)));
        }
    }

    static void streaming() throws Exception {
        byte[] p = plain(MB + 12345, 14);
        byte[] f = enc(p);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        BackupCrypt.decrypt(new Trickle(new ByteArrayInputStream(f)), PW, out);
        check("trickled input", Arrays.equals(out.toByteArray(), p));
        // the writer emits a chunk as soon as the next byte comes, not at the end
        CountingOut c = new CountingOut();
        BackupCrypt.Writer w = BackupCrypt.encrypt(c, KEY, SEALED, RND);
        eq("header written at once", c.n, (long) H);
        w.write(new byte[MB]);
        eq("full chunk held until more comes", c.n, (long) H);
        w.write(0);
        eq("first chunk out", c.n, (long) H + FULL);
        w.finish();
        eq("last chunk on finish", c.n, (long) H + FULL + 1 + 16);
        check("finish leaves the stream under it open", !c.closed);
        w.close();
        eq("close after finish writes nothing more", c.n, (long) H + FULL + 1 + 16);
        check("close closes the stream under it", c.closed);
        // flush passes through; available is what is left of the checked chunk
        CountingOut c2 = new CountingOut();
        BackupCrypt.Writer w2 = BackupCrypt.encrypt(c2, KEY, SEALED, RND);
        w2.write(new byte[10]);
        w2.flush();
        eq("flush keeps the open chunk", c2.n, (long) H);
        w2.close();
        InputStream r = BackupCrypt.decrypt(new ByteArrayInputStream(enc(plain(50, 1))), PW);
        eq("available before the first chunk", r.available(), 0);
        r.read();
        eq("available in the chunk", r.available(), 49);
        eq("read of nothing", r.read(new byte[4], 0, 0), 0);
        r.close();
        // a stream that sometimes returns 0 bytes (allowed by some streams) still reads the whole file
        out.reset();
        final byte[] fz = f;
        InputStream zeros = new InputStream() {
            int at, calls;

            @Override
            public int read() {
                return at < fz.length ? fz[at++] & 0xff : -1;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (at >= fz.length) return -1;
                if (++calls % 3 == 0) return 0;
                int n = Math.min(Math.min(len, 999), fz.length - at);
                System.arraycopy(fz, at, b, off, n);
                at += n;
                return n;
            }
        };
        BackupCrypt.decrypt(zeros, PW, out);
        check("stream with empty reads", Arrays.equals(out.toByteArray(), p));
        // wrong arguments are programming errors, not refusals
        eq("encrypt with no key", reason(() -> BackupCrypt.encrypt(new ByteArrayOutputStream(), null, SEALED, RND)), -1);
        eq("seal with no key", reason(() -> BackupCrypt.seal(PW, null, FAST, RND)), -1);
        eq("seal with too many rounds", reason(() -> BackupCrypt.seal(PW, KEY, BackupCrypt.MAX_ROUNDS + 1, RND)), -1);
        eq("write past the array", reason(() -> BackupCrypt.encrypt(new ByteArrayOutputStream(), KEY, SEALED, RND).write(new byte[2], 1, 2)), -1);
        eq("read past the array", reason(() -> BackupCrypt.decrypt(new ByteArrayInputStream(enc(plain(5, 1))), PW).read(new byte[2], 1, 2)), -1);
    }

    // ------------------------------------------------------------------ failures while writing

    /** A stream that records each write call's bytes and throws on the given call (1 is the header). */
    static final class FailingOut extends OutputStream {
        final int failOn;
        final java.util.List<byte[]> writes = new java.util.ArrayList<>();
        final ByteArrayOutputStream kept = new ByteArrayOutputStream();
        boolean closed;

        FailingOut(int failOn) {
            this.failOn = failOn;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            writes.add(Arrays.copyOfRange(b, off, off + len));
            if (writes.size() == failOn) {
                kept.write(b, off, len / 2);  // half of it reached the file, then the disk was full
                throw new IOException("disk full");
            }
            kept.write(b, off, len);
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    static void failures() throws Exception {
        // a producer that fails inside try with resources: close without finish leaves no last chunk
        for (int n : new int[]{0, 100, MB, MB + 100, 2 * MB + 5}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            boolean thrown = false;
            try (BackupCrypt.Writer e = BackupCrypt.encrypt(out, KEY, SEALED, RND)) {
                e.write(plain(n, n));
                throw new IOException("the zip could not be read");
            } catch (IOException x) {
                thrown = true;
            }
            check("producer failed " + n, thrown);
            byte[] f = out.toByteArray();
            int fullChunks = n / MB - (n % MB == 0 && n > 0 ? 1 : 0);
            eq("producer failed " + n + ": only the full chunks before it were written", (long) f.length, (long) H + (long) fullChunks * FULL);
            eq("producer failed " + n + ": the file is refused", refusal(f), BackupCrypt.DAMAGED);
            // also with the backup key (the background read back)
            eq("producer failed " + n + ": refused with the key", reason(() -> {
                InputStream r = BackupCrypt.decrypt(new ByteArrayInputStream(f), KEY);
                byte[] b = new byte[65536];
                while (r.read(b) != -1) { }
            }), BackupCrypt.DAMAGED);
        }
        // close without finish: the writer takes nothing more
        BackupCrypt.Writer closed = BackupCrypt.encrypt(new ByteArrayOutputStream(), KEY, SEALED, RND);
        closed.write(1);
        closed.close();
        eq("write after close without finish", reason(() -> closed.write(2)), -1);
        eq("finish after close without finish", reason(closed::finish), -1);
        // the sink fails on the last chunk (write 2: header, then the only chunk)
        FailingOut sink = new FailingOut(2);
        boolean thrown = false;
        try (BackupCrypt.Writer e = BackupCrypt.encrypt(sink, KEY, SEALED, RND)) {
            e.write(plain(500, 3));
            e.finish();
        } catch (IOException x) {
            thrown = true;
        }
        check("sink failed on the last chunk: finish throws", thrown);
        eq("sink failed on the last chunk: nothing written after the failure", sink.writes.size(), 2);
        check("sink failed on the last chunk: closed", sink.closed);
        eq("sink failed on the last chunk: the file is refused", refusal(sink.kept.toByteArray()), BackupCrypt.DAMAGED);
        // the sink fails on a middle chunk; the caller ignores it and calls finish and close anyway
        FailingOut sink2 = new FailingOut(3);
        BackupCrypt.Writer w = BackupCrypt.encrypt(sink2, KEY, SEALED, RND);
        byte[] p = plain(3 * MB, 4);
        int failedWrites = 0;
        for (int at = 0; at < p.length; at += MB / 4) {
            try {
                w.write(p, at, MB / 4);
            } catch (IOException x) {
                failedWrites++;
            }
        }
        eq("sink failed on a middle chunk: finish refused", reason(w::finish), -1);
        w.close();
        check("sink failed on a middle chunk: every write after it refused", failedWrites == 12 - 2 * 4);
        eq("sink failed on a middle chunk: no chunk sealed after the failure", sink2.writes.size(), 3);
        eq("sink failed on a middle chunk: the file is refused", refusal(sink2.kept.toByteArray()), BackupCrypt.DAMAGED);
        // no key and nonce pair sealed twice: every chunk written in both runs has its own nonce, so its own number;
        // decrypt each written chunk with its number's nonce and check none repeats
        java.util.Set<Long> numbers = new java.util.HashSet<>();
        byte[] id = Arrays.copyOfRange(sink2.writes.get(0), 109, 125);
        byte[] fileKey = BackupCrypt.fileKey(KEY, id);
        int sealedOk = 0;
        for (int i = 1; i < sink2.writes.size(); i++) {
            byte[] c = sink2.writes.get(i);
            for (long n = 0; n < 4; n++) {
                if (opens(fileKey, id, sink2.writes.get(0), n, false, c) || opens(fileKey, id, sink2.writes.get(0), n, true, c)) {
                    if (numbers.add(n)) sealedOk++;
                    else sealedOk = -100;
                }
            }
        }
        eq("each chunk number sealed once", sealedOk, 2);
    }

    /** Whether a written chunk opens as chunk n with that last flag. */
    static boolean opens(byte[] key, byte[] id, byte[] header, long n, boolean last, byte[] chunk) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, BackupCrypt.nonce(id, n)));
            c.updateAAD(header);
            byte[] aad = new byte[9];
            for (int i = 0; i < 8; i++) aad[i] = (byte) (n >>> (56 - 8 * i));
            aad[8] = (byte) (last ? 1 : 0);
            c.updateAAD(aad);
            c.doFinal(chunk);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static final class CountingOut extends OutputStream {
        long n;
        boolean closed;

        @Override
        public void write(int b) {
            n++;
        }

        @Override
        public void write(byte[] b, int off, int len) {
            n += len;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    // ------------------------------------------------------------------ a large stream

    /** Made up bytes generated on the fly, so the test never holds the stream either. */
    static final class Source extends InputStream {
        final long size;
        long at;
        final Random r = new Random(64);

        Source(long size) {
            this.size = size;
        }

        @Override
        public int read() {
            byte[] b = new byte[1];
            return read(b, 0, 1) == -1 ? -1 : b[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (at >= size) return -1;
            int n = (int) Math.min(len, size - at);
            for (int i = 0; i < n; i++) b[off + i] = (byte) (r.nextInt() ^ (at + i));
            at += n;
            return n;
        }
    }

    /** Pipes the encrypted stream into the decrypting one through a temp file and compares digests. */
    static void large() throws Exception {
        long size = 64L * MB + 777;
        java.io.File tmp = java.io.File.createTempFile("backupcrypt", ".orenc");
        try {
            long t0 = System.nanoTime();
            MessageDigest before = MessageDigest.getInstance("SHA-256");
            try (BackupCrypt.Writer e = BackupCrypt.encrypt(new java.io.BufferedOutputStream(new java.io.FileOutputStream(tmp)), KEY, SEALED, RND);
                 InputStream s = new Source(size)) {
                byte[] b = new byte[100_000];
                for (int n; (n = s.read(b)) != -1; ) {
                    before.update(b, 0, n);
                    e.write(b, 0, n);
                }
                e.finish();
            }
            long chunks = (size + MB - 1) / MB;
            eq("64 MB file size", tmp.length(), H + size + 16 * chunks);
            MessageDigest after = MessageDigest.getInstance("SHA-256");
            long total = 0;
            try (InputStream r = BackupCrypt.decrypt(new java.io.BufferedInputStream(new java.io.FileInputStream(tmp)), PW)) {
                byte[] b = new byte[65536];
                for (int n; (n = r.read(b)) != -1; ) {
                    after.update(b, 0, n);
                    total += n;
                }
            }
            long ms = (System.nanoTime() - t0) / 1_000_000;
            eq("64 MB round trip length", total, size);
            check("64 MB round trip", Arrays.equals(before.digest(), after.digest()));
            check("64 MB in under 30 s (" + ms + " ms)", ms < 30_000);
            System.out.println("  64 MB encrypted and decrypted in " + ms + " ms");
        } finally {
            tmp.delete();
        }
    }
}
