import java.util.Arrays;

import app.openring.core.Hex;
import app.openring.core.KeySeal;

/**
 * How the ring key is stored (issue #550), {@code core/KeySeal}: sealed only when the sealed pair reads back the same key,
 * otherwise kept plain with a reason that never holds the key, so a key is never lost or stored unreadable. Made up keys
 * only. Run by tests/run_tests.sh from the repository root.
 */
public final class KeySealTest {
    private static int passed, failed;

    static void check(String name, boolean ok, Object detail) {
        if (ok) {
            passed++;
            System.out.println("  ok   " + name);
        } else {
            failed++;
            System.out.println("  FAIL " + name + "  (" + detail + ")");
        }
    }

    static final byte[] KEY = Hex.parseKey("00112233445566778899aabbccddeeff");
    static final String HEX = "00112233445566778899aabbccddeeff";

    /** A made up lock: XOR with a pad, the iv a counter; each step can throw or lie. */
    static final class Fake implements KeySeal.Lock {
        boolean sealFails, openFails, openLies, sealGivesNull, sealGivesPlain;
        int n;

        @Override
        public String[] seal(byte[] key) throws Exception {
            if (sealFails) throw new java.security.KeyStoreException("keystore locked");
            if (sealGivesNull) return null;
            if (sealGivesPlain) return new String[]{KeySeal.PLAIN + Hex.encode(key), "x"};
            byte[] out = new byte[key.length];
            for (int i = 0; i < key.length; i++) out[i] = (byte) (key[i] ^ 0x5a);
            return new String[]{Hex.encode(out), "iv" + (n++)};
        }

        @Override
        public byte[] open(String enc, String iv) throws Exception {
            if (openFails) throw new javax.crypto.AEADBadTagException("tag mismatch");
            byte[] in = Hex.decode(enc);
            for (int i = 0; i < in.length; i++) in[i] = (byte) (in[i] ^ (openLies ? 0x5b : 0x5a));
            return in;
        }
    }

    public static void main(String[] args) {
        System.out.println("The ring key's storage (issue #550)");
        Fake ok = new Fake();
        KeySeal.Stored s = KeySeal.store(ok, KEY);
        check("a working lock seals the key", !s.plain() && s.why == null && s.iv != null && !KeySeal.isPlain(s.enc), s.enc);
        check("the sealed value is not the key in hex", !s.enc.contains(HEX), s.enc);
        check("the sealed value opens to the key", Arrays.equals(open(ok, s), KEY), null);

        String[] names = {"seal throws", "the check throws", "the check reads other bytes", "seal gives nothing", "seal gives a plain value"};
        for (int i = 0; i < names.length; i++) {
            Fake f = new Fake();
            f.sealFails = i == 0;
            f.openFails = i == 1;
            f.openLies = i == 2;
            f.sealGivesNull = i == 3;
            f.sealGivesPlain = i == 4;
            KeySeal.Stored p = KeySeal.store(f, KEY);
            check(names[i] + ": kept plain, no iv", p.plain() && p.iv == null && KeySeal.isPlain(p.enc), p.enc);
            check(names[i] + ": the plain value reads the same key", Arrays.equals(KeySeal.plainKey(p.enc), KEY), p.enc);
            check(names[i] + ": a reason, without the key", p.why != null && !p.why.isEmpty() && !p.why.toLowerCase().contains(HEX), p.why);
        }
        Fake thrower = new Fake();
        thrower.sealFails = true;
        check("the reason names the exception", KeySeal.store(thrower, KEY).why.equals("KeyStoreException: keystore locked"), KeySeal.store(thrower, KEY).why);
        check("the plain value is what older versions wrote", KeySeal.store(thrower, KEY).enc.equals("plain:" + HEX), null);

        // plainKey
        check("plainKey of a plain value", Arrays.equals(KeySeal.plainKey("plain:" + HEX), KEY), null);
        check("plainKey of upper case hex", Arrays.equals(KeySeal.plainKey("plain:" + HEX.toUpperCase()), KEY), null);
        check("plainKey of a sealed value is null", KeySeal.plainKey(s.enc) == null, null);
        check("plainKey of a short key is null", KeySeal.plainKey("plain:0011") == null, null);
        check("plainKey of an empty plain value is null", KeySeal.plainKey("plain:") == null, null);
        check("plainKey of null is null", KeySeal.plainKey(null) == null && !KeySeal.isPlain(null), null);
        check("plainKey of garbage is null", KeySeal.plainKey("plain:zz112233445566778899aabbccddeeff") == null, null);

        // reason and the log lines
        check("a reason without a message", KeySeal.reason(new IllegalStateException()).equals("IllegalStateException"), null);
        StringBuilder longMsg = new StringBuilder();
        for (int i = 0; i < 300; i++) longMsg.append('a');
        check("a long reason is cut to 120", KeySeal.reason(new RuntimeException(longMsg.toString())).length() == 120, null);
        check("the line after sealing", KeySeal.SEALED.contains("encrypted now"), KeySeal.SEALED);
        check("the line while it fails names the reason", KeySeal.stillPlain("X: y").contains("(X: y)") && KeySeal.stillPlain("X: y").contains("next sync"), null);
        check("no dashes as punctuation in the lines", !KeySeal.SEALED.contains(" - ") && !KeySeal.stillPlain("r").contains(" - "), null);

        // a working lock again and again: a new sealed pair each time, every one reads back
        boolean all = true;
        for (int i = 0; i < 200; i++) {
            byte[] k = new byte[16];
            new java.util.Random(i).nextBytes(k);
            KeySeal.Stored x = KeySeal.store(ok, k);
            all &= !x.plain() && Arrays.equals(open(ok, x), k);
            Fake bad = new Fake();
            bad.openLies = true;
            KeySeal.Stored y = KeySeal.store(bad, k);
            all &= y.plain() && Arrays.equals(KeySeal.plainKey(y.enc), k);
        }
        check("200 made up keys: sealed when the lock works, plain and readable when it lies", all, null);

        // from the source: Prefs stores the key only through KeySeal, and every sync with a readable key seals a plain one
        String prefs = read("app/src/main/java/app/openring/data/Prefs.java");
        String ring = read("app/src/main/java/app/openring/ble/RingManager.java");
        check("source: Prefs writes no plain key of its own", !prefs.contains("{\"plain:\" +") && prefs.contains("KeySeal.store(KEYSTORE, key16)"), null);
        check("source: Prefs no longer says the key never sits in plain text", !prefs.contains("never sits in plain text"), null);
        int sync = ring.indexOf("public SyncResult syncBlocking(SyncTicket ticket)");
        int noKey = ring.indexOf("return res;", ring.indexOf("byte[] key = prefs.loadKey();", sync));
        int seal = ring.indexOf("prefs.sealPlainKey()", sync);
        check("source: the sync seals a plain key right after reading a readable one", sync > 0 && noKey > sync && seal > noKey && seal - noKey < 300, seal - noKey);

        System.out.println("keyseal: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static String read(String path) {
        try {
            return new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(path)), "UTF-8");
        } catch (java.io.IOException e) {
            return "";
        }
    }

    static byte[] open(KeySeal.Lock l, KeySeal.Stored s) {
        try {
            return l.open(s.enc, s.iv);
        } catch (Exception e) {
            return null;
        }
    }
}
