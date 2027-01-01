package app.openring.ui;

import android.content.Context;
import android.content.Intent;

import app.openring.core.LaunchExtras;
import app.openring.data.Prefs;

/** Marks the intents this app makes for its main screen and checks the ones it gets (issue #604, {@link LaunchExtras}). */
public final class Trusted {
    private Trusted() {}

    /** Puts this app's key on {@code i}, so the main screen obeys all of its extras. */
    public static Intent mark(Context c, Intent i) {
        return i.putExtra(LaunchExtras.KEY, Prefs.of(c).intentKey());
    }

    /** Whether {@code i} came from this app or from the test entry. */
    static boolean from(Context c, Intent i) {
        if (i == null) return false;
        String component = i.getComponent() == null ? null : i.getComponent().getClassName();
        String sent;
        try {
            sent = i.getStringExtra(LaunchExtras.KEY);
        } catch (RuntimeException e) {
            sent = null; // a damaged bundle from another app
        }
        return LaunchExtras.trusted(component, sent, Prefs.of(c).intentKey());
    }

    /**
     * The intent the main screen acts on: {@code i} itself when trusted, otherwise a copy with only the open extras (a tab, a
     * day), so the extras that switch on demo mode or start the microphone are not seen at all.
     */
    static Intent obeyed(Context c, Intent i) {
        if (i == null || from(c, i)) return i;
        Intent safe = new Intent();
        try {
            if (i.hasExtra("tab")) safe.putExtra("tab", i.getIntExtra("tab", 0));
            if (i.hasExtra("day")) safe.putExtra("day", i.getStringExtra("day"));
        } catch (RuntimeException e) {
            // a damaged bundle from another app: nothing is taken from it
        }
        return safe;
    }
}
