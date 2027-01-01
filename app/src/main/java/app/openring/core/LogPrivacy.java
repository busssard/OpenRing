package app.openring.core;

/**
 * Health values inside the session log (issue #575). The Log tab shows every line whole, but people paste the log into
 * public issues, so a value that tells something about the person's body or nights (sleep times and minutes, a score, a
 * skin temperature, a raw live or finder frame) is marked where the line is written ({@link #v}). The copy for sharing
 * puts {@link #HIDDEN} in its place; only "Copy with health values", which warns, gives them.
 */
public final class LogPrivacy {
    private LogPrivacy() {}

    /** The marks around a health value inside a log line (control characters no log text has). */
    static final char OPEN = '\u0001', CLOSE = '\u0002';
    /** What the copy for sharing shows instead of a health value. */
    public static final String HIDDEN = "(hidden)";

    /** {@code x} marked as a health value. */
    public static String v(Object x) {
        return OPEN + String.valueOf(x) + CLOSE;
    }

    /** The line as the Log tab and Android's log show it: every value, without the marks. */
    public static String shown(String line) {
        if (line == null) return null;
        StringBuilder b = new StringBuilder(line.length());
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c != OPEN && c != CLOSE) b.append(c);
        }
        return b.toString();
    }

    /** The line for sharing: each marked value replaced by {@link #HIDDEN}; a mark left open hides the rest of the line. */
    public static String shared(String line) {
        if (line == null) return null;
        StringBuilder b = new StringBuilder(line.length());
        boolean in = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == OPEN) {
                if (!in) b.append(HIDDEN);
                in = true;
            } else if (c == CLOSE) {
                in = false;
            } else if (!in) {
                b.append(c);
            }
        }
        return b.toString();
    }

    /** Whether the line holds a marked value. */
    public static boolean marked(String line) {
        return line != null && line.indexOf(OPEN) >= 0;
    }

    /** The text people are told before they copy the log with its health values. */
    public static final String COPIED_ALL = "Copied with health values (sleep times, scores, raw readings). Do not paste this into a public issue.";
    /** The text after the copy for sharing. */
    public static final String COPIED_SHARED = "Copied without health values, ready to share.";
}
