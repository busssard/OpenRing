package app.openring.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Which extras the main screen obeys from whoever starts it (issue #604). The main screen is exported (it has the launcher
 * icon), so any app on the phone can start it with extras. Only showing a tab or a day is open to everyone; every other
 * extra (demo mode, the night's recording, the screen test's previews) needs an intent this app made itself (marked with
 * a key only it can read) or one started through the test entry, which only the phone's shell (adb) may start.
 */
public final class LaunchExtras {
    private LaunchExtras() {}

    /** The extras anyone may send: they only choose what is shown. */
    public static final List<String> OPEN = Collections.unmodifiableList(Arrays.asList("tab", "day"));

    /** The extra holding this app's own key on the intents it makes. */
    public static final String KEY = "openring_key";

    /** The length of this app's key (16 random bytes in hex): a shorter stored key is made again, a shorter one trusts nothing. */
    public static final int KEY_LENGTH = 32;

    /** The test entry's class (an alias of the main screen that needs android.permission.DUMP, which the shell has). */
    public static final String TEST_ENTRY = "app.openring.ui.TestEntry";

    /**
     * Whether an intent is from this app or the test entry: {@code component} the class it was started as, {@code sent}
     * the key it carries (null without), {@code own} this app's key.
     */
    public static boolean trusted(String component, String sent, String own) {
        if (TEST_ENTRY.equals(component)) return true;
        return sent != null && own != null && own.length() >= KEY_LENGTH && constantEquals(sent, own);
    }

    /** Compares without stopping at the first difference. */
    static boolean constantEquals(String a, String b) {
        if (a.length() != b.length()) return false;
        int d = 0;
        for (int i = 0; i < a.length(); i++) d |= a.charAt(i) ^ b.charAt(i);
        return d == 0;
    }

    /** Whether {@code extra} is obeyed: an open one always, any other only from a trusted intent. */
    public static boolean obeyed(String extra, boolean trusted) {
        return trusted || OPEN.contains(extra);
    }
}
