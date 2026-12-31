package app.openring.sync;

import android.content.Context;

import app.openring.ble.RingManager;
import app.openring.ui.ScoreWidget;

/** What follows a sync of the ring, once its nights are analysed: the home screen widget. */
final class AfterSync {
    private AfterSync() {}

    /** Runs on the sync's own background thread, so Android keeps the app until it is done. Never throws. */
    static void run(Context c) {
        try {
            ScoreWidget.refresh(c);
        } catch (Throwable e) {
            RingManager.get(c).log("after the sync: " + e.getClass().getSimpleName());
        }
    }
}
