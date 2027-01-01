package app.openring.core;

import java.util.Arrays;

/**
 * How the ring key is stored (issue #550). Normally sealed with a key of the Android Keystore ({@code enc} and {@code iv}
 * in Base64). The ring key is what lets the app talk to the ring, so losing it or storing it unreadable locks the person
 * out: when the Keystore fails, or a sealed key does not read back the same, the key is kept as {@code "plain:" + hex} in
 * the app's private settings instead, still readable, and sealed later once the Keystore works. Pure Java; the Keystore
 * sits behind {@link Lock} so the JVM tests can make it fail and work.
 */
public final class KeySeal {
    private KeySeal() {}

    /** The start of a key kept without encryption (also what older versions wrote). */
    public static final String PLAIN = "plain:";

    /** The Keystore: seals a key into {enc, iv} and opens such a pair again. */
    public interface Lock {
        String[] seal(byte[] key) throws Exception;

        byte[] open(String enc, String iv) throws Exception;
    }

    /** What to store: {@code iv} is null for a plain key, {@code why} says why it is plain (null when sealed). */
    public static final class Stored {
        public final String enc, iv, why;

        Stored(String enc, String iv, String why) {
            this.enc = enc;
            this.iv = iv;
            this.why = why;
        }

        public boolean plain() {
            return iv == null;
        }
    }

    /**
     * The value to store for {@code key}: sealed only when the sealed pair opens to exactly the same key; otherwise plain
     * with the reason (the exception's class and message, never the key), so a key is never stored unreadable.
     */
    public static Stored store(Lock lock, byte[] key) {
        try {
            String[] s = lock.seal(key);
            if (s == null || s.length < 2 || s[0] == null || s[1] == null || isPlain(s[0])) return plain(key, "the Keystore gave no sealed key");
            if (!Arrays.equals(lock.open(s[0], s[1]), key)) return plain(key, "the sealed key did not read back the same");
            return new Stored(s[0], s[1], null);
        } catch (Exception e) {
            return plain(key, reason(e));
        }
    }

    private static Stored plain(byte[] key, String why) {
        return new Stored(PLAIN + Hex.encode(key), null, why);
    }

    /** Whether a stored value is a key kept without encryption. */
    public static boolean isPlain(String enc) {
        return enc != null && enc.startsWith(PLAIN);
    }

    /** The key of a plain stored value, null for a sealed or malformed one. */
    public static byte[] plainKey(String enc) {
        return isPlain(enc) ? Hex.parseKey(enc.substring(PLAIN.length())) : null;
    }

    /** An exception as one short line for the log: its class and message (at most 120 characters). */
    public static String reason(Throwable e) {
        String m = e.getMessage();
        String s = e.getClass().getSimpleName() + (m == null ? "" : ": " + m);
        return s.length() > 120 ? s.substring(0, 120) : s;
    }

    /** The Bluetooth log's line after a plain key was sealed. */
    public static final String SEALED = "the ring key was kept without encryption (the Keystore failed when it was saved), it is encrypted now";

    /** The Bluetooth log's line while the Keystore still fails for a plain key. */
    public static String stillPlain(String why) {
        return "the ring key is kept without encryption in the app's private storage: the Keystore fails (" + why + "), tried again at the next sync";
    }
}
