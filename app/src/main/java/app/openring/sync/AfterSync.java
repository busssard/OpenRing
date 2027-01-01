package app.openring.sync;

import android.content.Context;

import app.openring.ble.RingManager;

/** What follows a sync of the ring, once its nights are analysed: Health Connect. */
final class AfterSync {
    private AfterSync() {}

    /** Runs on the sync's own background thread, so Android keeps the app until it is done. Never throws. */
    static void run(Context c) {
        try {
            HealthConnect.afterSync(c);
        } catch (Throwable e) {
            RingManager.get(c).log("after the sync: " + e.getClass().getSimpleName());
        }
    }
}
