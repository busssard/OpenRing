import android.content.Context;
import android.content.SharedPreferences;

import java.nio.file.Files;
import java.security.Key;
import java.security.KeyStore;
import java.security.KeyStoreSpi;
import java.security.SecureRandom;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.spec.AlgorithmParameterSpec;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Random;

import javax.crypto.KeyGeneratorSpi;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import app.openring.core.Hex;
import app.openring.core.KeySeal;
import app.openring.core.RingEvent;
import app.openring.data.Backup;
import app.openring.data.Db;
import app.openring.data.Demo;
import app.openring.data.Prefs;

/**
 * Issue #550: the ring key when the Android Keystore fails, through the real {@code data/Prefs} with a made up
 * "AndroidKeyStore" provider that can fail at any single call and work again. Pairing, a restore and the kept key stay
 * readable when it fails (plain, as older versions wrote); {@code sealPlainKey} encrypts a plain key once it works, only
 * with a sealed pair that reads back the same key, and puts the plain value back after any failure; a pairing at the same
 * moment wins; a key this phone cannot read (#199) is never touched. Made up keys and the demo's made up events only.
 * Run by tests/run_pipeline.sh after EffectPipelineTest.
 */
public class KeySealPipelineTest {
    static int passed, failed;

    static void check(String name, boolean ok, Object info) {
        if (ok) passed++;
        else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + (info == null ? "" : "  (" + info + ")"));
    }

    // ---- the made up Keystore ----

    /** The key under the app's alias, null when none (or its lock stayed on another phone, #199). */
    static volatile SecretKey stored;
    /** Each use of the Keystore (one per {@code KeyStore.load}) is counted; it fails while this says so. */
    static volatile java.util.function.IntPredicate fails = n -> false;
    static volatile int uses;
    /** Runs at a use of the Keystore (the race test starts a pairing there). */
    static volatile Runnable atUse;

    public static final class Store extends KeyStoreSpi {
        @Override
        public void engineLoad(java.io.InputStream in, char[] pw) throws java.io.IOException {
            int n = uses++;
            Runnable r = atUse;
            if (r != null) {
                atUse = null;
                r.run();
            }
            if (fails.test(n)) throw new java.io.IOException("made up Keystore failure at use " + n);
        }

        @Override
        public boolean engineContainsAlias(String alias) { return stored != null; }

        @Override
        public KeyStore.Entry engineGetEntry(String alias, KeyStore.ProtectionParameter p) {
            return stored == null ? null : new KeyStore.SecretKeyEntry(stored);
        }

        @Override
        public Key engineGetKey(String alias, char[] pw) { return stored; }
        @Override
        public Certificate[] engineGetCertificateChain(String alias) { return null; }
        @Override
        public Certificate engineGetCertificate(String alias) { return null; }
        @Override
        public Date engineGetCreationDate(String alias) { return null; }
        @Override
        public void engineSetKeyEntry(String alias, Key key, char[] pw, Certificate[] chain) {}
        @Override
        public void engineSetKeyEntry(String alias, byte[] key, Certificate[] chain) {}
        @Override
        public void engineSetCertificateEntry(String alias, Certificate cert) {}
        @Override
        public void engineDeleteEntry(String alias) { stored = null; }
        @Override
        public Enumeration<String> engineAliases() { return Collections.enumeration(Collections.<String>emptyList()); }
        @Override
        public int engineSize() { return stored == null ? 0 : 1; }
        @Override
        public boolean engineIsKeyEntry(String alias) { return stored != null; }
        @Override
        public boolean engineIsCertificateEntry(String alias) { return false; }
        @Override
        public String engineGetCertificateAlias(Certificate cert) { return null; }
        @Override
        public void engineStore(java.io.OutputStream out, char[] pw) {}
    }

    public static final class Gen extends KeyGeneratorSpi {
        @Override
        protected void engineInit(SecureRandom r) {}
        @Override
        protected void engineInit(AlgorithmParameterSpec p, SecureRandom r) {}
        @Override
        protected void engineInit(int size, SecureRandom r) {}

        @Override
        protected SecretKey engineGenerateKey() {
            byte[] k = new byte[32];
            new SecureRandom().nextBytes(k);
            stored = new SecretKeySpec(k, "AES");
            return stored;
        }
    }

    @SuppressWarnings("deprecation")
    static final class Provider extends java.security.Provider {
        Provider() {
            super("AndroidKeyStore", 1.0, "made up Android Keystore for the tests");
            put("KeyStore.AndroidKeyStore", Store.class.getName());
            put("KeyGenerator.AES", Gen.class.getName());
        }
    }

    static void keystoreWorks() { fails = n -> false; }
    static void keystoreFails() { fails = n -> true; }
    /** Fails only at the use {@code k} uses from now (0: the next one). */
    static void keystoreFailsAt(int k) {
        final int at = uses + k;
        fails = n -> n == at;
    }

    // ---- helpers ----

    static final byte[] K1 = Hex.parseKey("00112233445566778899aabbccddeeff");
    static final byte[] K2 = Hex.parseKey("ffeeddccbbaa99887766554433221100");
    static final String PLAIN1 = "plain:00112233445566778899aabbccddeeff";
    static final ZoneId ZONE = ZoneId.of("Europe/Zurich");

    static Context fresh(String name) throws Exception {
        java.lang.reflect.Field f = Db.class.getDeclaredField("instance");
        f.setAccessible(true);
        Db open = (Db) f.get(null);
        if (open != null) open.close();
        f.set(null, null);
        stored = null;
        keystoreWorks();
        return new Context(Files.createTempDirectory(name).toFile());
    }

    static SharedPreferences sp(Context c) { return c.getSharedPreferences("openring", 0); }
    static String enc(Context c) { return sp(c).getString("key_enc", null); }
    static String iv(Context c) { return sp(c).getString("key_iv", null); }

    public static void main(String[] args) throws Exception {
        System.out.println("The ring key when the Keystore fails (issue #550)");
        Security.addProvider(new Provider());
        working();
        failingThenWorking();
        olderPlainKeyWithHistory();
        failsAtEachStep();
        settingsNotWritten();
        pairingAtTheSameTime();
        restores();
        pendingKey();
        resetKey();
        unreadableUntouched();
        System.out.println("keyseal pipeline: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    /** A working Keystore: the key is sealed (not in hex on disk) and reads; sealPlainKey has nothing to do. */
    static void working() throws Exception {
        Context c = fresh("key550-ok");
        Prefs p = Prefs.of(c);
        check("working: pairing written", p.pairDone(K1, null, "2X0001", "Paired", true), null);
        check("working: the key is sealed", !KeySeal.isPlain(enc(c)) && iv(c) != null && !enc(c).toLowerCase().contains("00112233"), enc(c));
        check("working: the key reads", Arrays.equals(p.loadKey(), K1), null);
        String before = enc(c);
        check("working: nothing to seal, no log line", p.sealPlainKey() == null && before.equals(enc(c)), null);
    }

    /** Pairing while the Keystore fails keeps the key readable; at the next sync with a working Keystore it is sealed. */
    static void failingThenWorking() throws Exception {
        Context c = fresh("key550-fail");
        Prefs p = Prefs.of(c);
        keystoreFails();
        check("failing: pairing is still written", p.pairDone(K1, null, "2X0001", "Paired", true), null);
        check("failing: kept plain, as older versions did", PLAIN1.equals(enc(c)) && iv(c) == null, enc(c));
        check("failing: the key reads, nobody is locked out", Arrays.equals(p.loadKey(), K1), null);
        String line = p.sealPlainKey();
        check("failing: the Bluetooth log gets one line with the reason", line != null && line.contains("kept without encryption")
                && line.contains("made up Keystore failure") && !line.contains("00112233"), line);
        check("failing: the plain key stays exactly as it was", PLAIN1.equals(enc(c)) && iv(c) == null, enc(c));
        check("failing: the line comes once per app run", p.sealPlainKey() == null && PLAIN1.equals(enc(c)), null);
        keystoreWorks();
        check("working again: sealed, with its line", KeySeal.SEALED.equals(p.sealPlainKey()), null);
        check("working again: no plain key left", !KeySeal.isPlain(enc(c)) && iv(c) != null, enc(c));
        check("working again: the same key reads", Arrays.equals(p.loadKey(), K1) && Arrays.equals(Prefs.of(c).loadKey(), K1), null);
        String sealed = enc(c), sealedIv = iv(c);
        check("working again: a second call changes nothing", p.sealPlainKey() == null && sealed.equals(enc(c)) && sealedIv.equals(iv(c)), null);
        check("working again: the rest of the pairing stays", p.setupDone() && "2X0001".equals(p.serial()), null);
        // review of #634: after the key was sealed, a later failure in the same app run gets its line again
        keystoreFails();
        check("failing later: a new pairing is kept plain", p.pairDone(K2, null, "2X0002", "Paired", true) && KeySeal.isPlain(enc(c)), enc(c));
        line = p.sealPlainKey();
        check("failing later in the same run: the Bluetooth log says it again", line != null && line.contains("kept without encryption"), line);
        keystoreWorks();
        check("failing later: sealed at the next try", KeySeal.SEALED.equals(p.sealPlainKey()) && Arrays.equals(p.loadKey(), K2), enc(c));
    }

    /**
     * Review of #634: the settings could not be written. The sealed pair's write fails: the plain value goes back, the key
     * reads, the line says why. The write back fails too: the line says that as well (a reason of its own).
     */
    static void settingsNotWritten() throws Exception {
        for (int n = 1; n <= 2; n++) {
            Context c = fresh("key550-commit" + n);
            sp(c).edit().putString("key_enc", PLAIN1).commit();
            Prefs p = Prefs.of(c);
            SharedPreferences.failCommits = n;
            String line;
            try {
                line = p.sealPlainKey();
            } finally {
                SharedPreferences.failCommits = 0;
            }
            String what = n == 1 ? "the write fails" : "the write and the write back fail";
            check(what + ": the plain value is back, byte for byte", PLAIN1.equals(enc(c)) && iv(c) == null, enc(c) + " " + iv(c));
            check(what + ": the key reads", Arrays.equals(p.loadKey(), K1), null);
            check(what + ": the line says the settings could not be written" + (n == 2 ? ", and not written back" : ""), line != null
                    && line.contains("the settings could not be written") && line.contains("could not be written back") == (n == 2) && !line.contains("00112233"), line);
            check(what + ": sealed at the next try", KeySeal.SEALED.equals(p.sealPlainKey()) && Arrays.equals(p.loadKey(), K1), enc(c));
        }
    }

    /** A plain key an older version wrote, with a history: sealed at the next sync, the same key and the same events. */
    static void olderPlainKeyWithHistory() throws Exception {
        Context c = fresh("key550-older");
        Db db = Db.get(c);
        long t0 = LocalDate.of(2026, 10, 7).atStartOfDay(ZONE).toEpochSecond();
        long end = t0 + 8 * 86400L;
        List<RingEvent> ev = Demo.history(t0, 7, end, ZONE, new Random(550));
        for (int i = 0; i < ev.size(); i += 4000) db.insertBatch(ev.subList(i, Math.min(ev.size(), i + 4000)), 1, end);
        long events = db.eventCount();
        sp(c).edit().putString("key_enc", PLAIN1).putBoolean("setup_done", true).putString("serial", "2X0001").commit();
        Prefs p = Prefs.of(c);
        check("older: the plain key reads before", Arrays.equals(p.loadKey(), K1), null);
        check("older: sealed at the next sync", KeySeal.SEALED.equals(p.sealPlainKey()) && !KeySeal.isPlain(enc(c)), enc(c));
        check("older: the same key after", Arrays.equals(p.loadKey(), K1), null);
        check("older: the history is untouched", events > 1000 && Db.get(c).eventCount() == events, events + " " + Db.get(c).eventCount());
        // malformed plain values (never a key) are left exactly as they are
        for (String bad : new String[]{"plain:", "plain:0011", "plain:zz112233445566778899aabbccddeeff"}) {
            sp(c).edit().putString("key_enc", bad).remove("key_iv").commit();
            check("older: a malformed plain value stays (" + bad.length() + " characters)", p.sealPlainKey() == null && bad.equals(enc(c)) && iv(c) == null, enc(c));
        }
    }

    /**
     * The Keystore failing at each single use while sealing (the seal, its check, the read back after the write) and a
     * stop at any point: the plain value stays or is put back byte for byte, and the key reads.
     */
    static void failsAtEachStep() throws Exception {
        String[] step = {"the seal", "its check", "the read back after the write"};
        for (int k = 0; k < 3; k++) {
            Context c = fresh("key550-step" + k);
            sp(c).edit().putString("key_enc", PLAIN1).commit();
            Prefs p = Prefs.of(c);
            keystoreFailsAt(k);
            String line = p.sealPlainKey();
            check("fails at " + step[k] + ": still plain, byte for byte", PLAIN1.equals(enc(c)) && iv(c) == null, enc(c) + " " + iv(c));
            check("fails at " + step[k] + ": the key reads", Arrays.equals(p.loadKey(), K1), null);
            check("fails at " + step[k] + ": no line claims it was encrypted", !KeySeal.SEALED.equals(line), line);
            keystoreWorks();
            check("fails at " + step[k] + ": sealed at the next try", KeySeal.SEALED.equals(p.sealPlainKey()) && Arrays.equals(p.loadKey(), K1), enc(c));
        }
        // a stop of the app at any point: one write holds enc and iv, so either the old plain value or the whole pair is on disk
        Context c = fresh("key550-stop");
        sp(c).edit().putString("key_enc", PLAIN1).commit();
        Prefs p = Prefs.of(c);
        int u = uses;
        p.sealPlainKey();
        check("a stop: the sealing used the Keystore three times (seal, check, read back)", uses - u == 3, uses - u);
    }

    /** A pairing (or restore) that writes a new key while a plain key is being sealed always wins. */
    static void pairingAtTheSameTime() throws Exception {
        final Context c = fresh("key550-race");
        sp(c).edit().putString("key_enc", PLAIN1).commit();
        final Prefs p = Prefs.of(c);
        final boolean[] paired = {false};
        final Thread[] t = new Thread[1];
        atUse = () -> {
            t[0] = new Thread(() -> paired[0] = Prefs.of(c).pairDone(K2, null, "2X0002", "Paired", true));
            t[0].start();
            try {
                t[0].join(300); // it waits for the sealing to finish (one lock for every key write)
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        p.sealPlainKey();
        t[0].join(5000);
        check("same time: the pairing waited and was written", paired[0], null);
        check("same time: the new key wins", Arrays.equals(p.loadKey(), K2) && "2X0002".equals(p.serial()), Hex.encode(p.loadKey()));
        // the other order: the pairing first, then a plain value written elsewhere never comes back
        check("same time: nothing left to seal", p.sealPlainKey() == null && Arrays.equals(p.loadKey(), K2), null);
    }

    /** Restores of this version's backup and of older ones (a JSON key, the bare key text) with a failing and a working Keystore. */
    static void restores() throws Exception {
        Context c = fresh("key550-restore");
        Prefs p = Prefs.of(c);
        p.pairDone(K1, null, "2X0001", "Paired", true);
        p.clearPairUnseen();
        java.io.ByteArrayOutputStream now = new java.io.ByteArrayOutputStream();
        check("restore: this version's backup holds the key", Backup.write(c, now, false), null);
        byte[][] files = {now.toByteArray(), ("{\"key\":\"" + Hex.encode(K1) + "\"}").getBytes("UTF-8"), Hex.encode(K1).getBytes("UTF-8")};
        String[] names = {"this version", "an older JSON file", "an older key text file"};
        for (int i = 0; i < files.length; i++) {
            for (int works = 0; works < 2; works++) {
                p.saveKey(K2);
                if (works == 0) keystoreFails();
                else keystoreWorks();
                Backup.Result r = Backup.read(c, new java.io.ByteArrayInputStream(files[i]));
                String how = names[i] + (works == 0 ? ", Keystore failing" : ", Keystore working");
                check("restore of " + how + ": the key reads", r.ok && Arrays.equals(p.loadKey(), K1), r.message);
                check("restore of " + how + ": plain only while it fails", KeySeal.isPlain(enc(c)) == (works == 0), enc(c));
                keystoreWorks();
                p.sealPlainKey();
                check("restore of " + how + ": sealed at the next sync, same key", !KeySeal.isPlain(enc(c)) && Arrays.equals(p.loadKey(), K1), null);
            }
        }
    }

    /** The kept key of a pairing that did not finish (#218) is kept readable and sealed the same way. */
    static void pendingKey() throws Exception {
        Context c = fresh("key550-pending");
        Prefs p = Prefs.of(c);
        keystoreFails();
        check("kept key: written while the Keystore fails", p.keepPendingKey(K2, "2X0002"), null);
        check("kept key: plain and readable", KeySeal.isPlain(sp(c).getString("pending_key_enc", null)) && Arrays.equals(p.pendingKey(), K2), null);
        keystoreWorks();
        p.sealPlainKey();
        check("kept key: sealed, same key, same serial", !KeySeal.isPlain(sp(c).getString("pending_key_enc", null))
                && sp(c).getString("pending_key_iv", null) != null && Arrays.equals(p.pendingKey(), K2) && "2X0002".equals(p.pendingKeySerial()), null);
        check("kept key: no saved key was made from it", !p.hasKey(), null);
        p.forgetPendingKey();
        check("kept key: forgotten", p.pendingKey() == null, null);
    }

    /**
     * The key a factory reset keeps (#574, review of #622) goes through the same write as the kept key: plain and readable
     * while the Keystore fails, sealed later with its mark and serial, and an older plain kept key being sealed at the same
     * moment never comes back over it (one lock for every key write).
     */
    static void resetKey() throws Exception {
        Context c = fresh("key550-reset");
        Prefs p = Prefs.of(c);
        keystoreFails();
        check("reset key: written while the Keystore fails", p.keepResetKey(K1, "2X0001"), null);
        check("reset key: plain and readable", KeySeal.isPlain(sp(c).getString("pending_key_enc", null))
                && Arrays.equals(p.pendingKey(), K1) && p.pendingKeyFromReset() && "2X0001".equals(p.pendingKeySerial()), null);
        keystoreWorks();
        p.sealPlainKey();
        check("reset key: sealed, same key, still marked as from the reset", !KeySeal.isPlain(sp(c).getString("pending_key_enc", null))
                && Arrays.equals(p.pendingKey(), K1) && p.pendingKeyFromReset() && "2X0001".equals(p.pendingKeySerial()), null);
        p.forgetPendingKey();
        check("reset key: forgotten with its mark", p.pendingKey() == null && !p.pendingKeyFromReset(), null);

        // an older plain kept key (a pairing try while the Keystore failed) is being sealed while the reset keeps its key
        final Context r = fresh("key550-reset-race");
        sp(r).edit().putString("pending_key_enc", "plain:" + Hex.encode(K2)).putString("pending_key_serial", "2X0002").commit();
        final Prefs q = Prefs.of(r);
        final boolean[] kept = {false};
        final Thread[] t = new Thread[1];
        atUse = () -> {
            t[0] = new Thread(() -> kept[0] = Prefs.of(r).keepResetKey(K1, "2X0001"));
            t[0].start();
            try {
                t[0].join(300); // it waits for the sealing to finish
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        q.sealPlainKey();
        t[0].join(5000);
        check("reset key, same time: written after the sealing", kept[0], null);
        check("reset key, same time: the reset key wins, the older key does not come back", Arrays.equals(q.pendingKey(), K1)
                && q.pendingKeyFromReset() && "2X0001".equals(q.pendingKeySerial()), Hex.encode(q.pendingKey()));
        q.sealPlainKey();
        check("reset key, same time: still the reset key after the next sealing", Arrays.equals(q.pendingKey(), K1) && q.pendingKeyFromReset(), null);

        // what RingManager.factoryReset does with the answer of keepAfterReset (review of #622)
        Context k = fresh("key574-after");
        Prefs a = Prefs.of(k);
        a.saveKey(K1);
        check("after a reset: no kept key, the old key is kept", a.keepAfterReset(K1, "2X0001") == Prefs.RESET_KEY_KEPT
                && Arrays.equals(a.pendingKey(), K1) && a.pendingKeyFromReset(), null);
        check("after a reset: a kept key of the same ring is replaced", a.keepAfterReset(K1, "2x0001") == Prefs.RESET_KEY_KEPT, null);
        a.keepPendingKey(K2, "2X0002");
        check("after a reset: a kept key of another ring stays, nothing written", a.keepAfterReset(K1, "2X0001") == Prefs.RESET_OTHER_KEPT
                && Arrays.equals(a.pendingKey(), K2) && "2X0002".equals(a.pendingKeySerial()) && !a.pendingKeyFromReset(), null);
        a.forgetPendingKey();
        SharedPreferences.failCommits = 1;
        int r0;
        try {
            r0 = a.keepAfterReset(K1, "2X0001");
        } finally {
            SharedPreferences.failCommits = 0;
        }
        check("after a reset, storage full: said as not written (not as another ring's key)", r0 == Prefs.RESET_NOT_WRITTEN, r0);
        check("after a reset, storage full: the saved key is still there", a.hasKey() && Arrays.equals(a.loadKey(), K1), null);
        check("after a reset, storage full: no reset key left in memory (Settings shows no key from before the reset)",
                a.pendingKey() == null && !a.pendingKeyFromReset() && a.pendingKeySerial() == null, null);
        a.keepPendingKey(K2, "2X0001"); // a pairing try's key for this same ring
        SharedPreferences.failCommits = 2; // the write back fails too: memory is right either way
        try {
            r0 = a.keepAfterReset(K1, "2X0001");
        } finally {
            SharedPreferences.failCommits = 0;
        }
        check("after a reset, storage full: the earlier kept key is back as it was", r0 == Prefs.RESET_NOT_WRITTEN && Arrays.equals(a.pendingKey(), K2)
                && "2X0001".equals(a.pendingKeySerial()) && !a.pendingKeyFromReset(), r0);

        // a kept key that cannot be read at that moment (#199, review of 9d82004): it may be the only copy of another
        // ring's key, so it stays unless it is marked as this ring's
        Context u = fresh("key574-unreadable");
        Prefs b = Prefs.of(u);
        b.saveKey(K1);
        b.keepPendingKey(K2, "2X0002");
        String ke = sp(u).getString("pending_key_enc", null), kv = sp(u).getString("pending_key_iv", null);
        keystoreFails();
        check("after a reset, unreadable kept key: it cannot be read now", b.pendingKey() == null, null);
        int r1 = b.keepAfterReset(K1, "2X0001");
        check("after a reset, unreadable kept key of another ring: it stays, nothing written", r1 == Prefs.RESET_OTHER_KEPT
                && ke.equals(sp(u).getString("pending_key_enc", null)) && kv.equals(sp(u).getString("pending_key_iv", null))
                && "2X0002".equals(b.pendingKeySerial()) && !b.pendingKeyFromReset(), r1);
        keystoreWorks();
        check("after a reset, unreadable kept key of another ring: it reads again once the Keystore works", Arrays.equals(b.pendingKey(), K2), null);
        sp(u).edit().remove("pending_key_serial").commit();
        keystoreFails();
        int r2 = b.keepAfterReset(K1, "2X0001");
        check("after a reset, unreadable kept key without a serial: it stays (it may be another ring's)", r2 == Prefs.RESET_OTHER_KEPT
                && ke.equals(sp(u).getString("pending_key_enc", null)), r2);
        sp(u).edit().putString("pending_key_serial", "2x0001").commit();
        int r3 = b.keepAfterReset(K1, "2X0001");
        check("after a reset, unreadable kept key of this ring: replaced by the reset key", r3 == Prefs.RESET_KEY_KEPT
                && Arrays.equals(b.pendingKey(), K1) && b.pendingKeyFromReset(), r3);
        keystoreWorks();
        Context m = fresh("key574-malformed");
        Prefs d = Prefs.of(m);
        d.saveKey(K1);
        sp(m).edit().putString("pending_key_enc", "plain:12").putString("pending_key_serial", "2X0002").commit();
        check("after a reset, malformed plain kept key of another ring: it stays", d.keepAfterReset(K1, "2X0001") == Prefs.RESET_OTHER_KEPT
                && "plain:12".equals(sp(m).getString("pending_key_enc", null)), null);
    }

    /** A sealed key whose Keystore lock stayed on another phone (#199): never touched, never replaced by sealing. */
    static void unreadableUntouched() throws Exception {
        Context c = fresh("key550-199");
        Prefs p = Prefs.of(c);
        p.saveKey(K1);
        String e = enc(c), v = iv(c);
        stored = null; // the lock stays behind
        check("#199: unreadable", p.loadKey() == null && p.hasKey(), null);
        check("#199: sealPlainKey leaves it", p.sealPlainKey() == null && e.equals(enc(c)) && v.equals(iv(c)), enc(c));
    }
}
