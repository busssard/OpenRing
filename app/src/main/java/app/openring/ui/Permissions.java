package app.openring.ui;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

import app.openring.core.PermissionAsk;

/** Runtime permissions for Bluetooth (and notifications for the sync indicator). */
public final class Permissions {
    private Permissions() {}

    static String[] needed() {
        List<String> l = new ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 31) {
            l.add(Manifest.permission.BLUETOOTH_SCAN);
            l.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            l.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        return l.toArray(new String[0]);
    }

    public static boolean granted(Context c) {
        for (String p : needed()) if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    /** For each of {@link #needed}, whether Android would explain it now (it was refused once, issue #140). */
    static boolean[] rationale(Activity a) {
        String[] n = needed();
        boolean[] out = new boolean[n.length];
        for (int i = 0; i < n.length; i++) out[i] = a.checkSelfPermission(n[i]) != PackageManager.PERMISSION_GRANTED && a.shouldShowRequestPermissionRationale(n[i]);
        return out;
    }

    /**
     * Remembers an explicit refusal (Android explains the permission now) and forgets it once granted, so a
     * later refusal without explanation can be told from a dialog closed without choosing (issue #140).
     */
    static void remember(Activity a) {
        store(a, app.openring.core.PermissionAsk.remember(granted(a), rationale(a), app.openring.data.Prefs.of(a).permissionDenied()));
    }

    /** Saves the remembered explicit refusal when it changed. */
    static void store(Activity a, boolean denied) {
        app.openring.data.Prefs p = app.openring.data.Prefs.of(a);
        if (p.permissionDenied() != denied) p.setPermissionDenied(denied);
    }

    /**
     * The decision after a request came back (the rule of issue #140), with the remembered refusal stored.
     * {@code quietBefore}: the screen's last answer was a refusal without explanation.
     */
    static app.openring.core.PermissionAsk.Answer answer(Activity a, String[] perms, int[] results, boolean quietBefore) {
        app.openring.core.PermissionAsk.Answer r = app.openring.core.PermissionAsk.answer(granted(a), perms, results, needed(),
                rationale(a), app.openring.data.Prefs.of(a).permissionDenied(), quietBefore);
        store(a, r.denied);
        return r;
    }

    /** Opens this app's page in Android's settings, where a permission Android no longer asks for is switched on (issue #186); false when it did not open. */
    static boolean openSettings(Activity a) {
        try {
            a.startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", a.getPackageName(), null)));
            return true;
        } catch (RuntimeException e) {
            android.widget.Toast.makeText(a, "The app settings did not open. Find them in Settings, Apps.", android.widget.Toast.LENGTH_LONG).show();
            return false;
        }
    }

    /**
     * Android no longer shows its dialog: a window with what the task needs ({@code lead}), the sentence of Setup's first
     * step and "Open app settings" (issues #186, #290). {@code opened} runs when that button is tapped (may be null).
     */
    static void askSettings(final Activity a, String lead, final Runnable opened) {
        if (a.isFinishing() || a.isDestroyed()) return;
        new android.app.AlertDialog.Builder(a)
                .setTitle("Bluetooth access")
                .setMessage(lead + " " + PermissionAsk.settingsText(Build.VERSION.SDK_INT))
                .setPositiveButton(PermissionAsk.SETTINGS_BUTTON, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        // a failed open (the toast) leaves nothing waiting for a return (review of #545)
                        if (openSettings(a) && opened != null) opened.run();
                    }
                })
                .setNegativeButton("Not now", null)
                .show();
    }

    /**
     * Bluetooth access for a ring or watch action a tap starts (issue #290: Setup's pairing, Settings' ring and watch
     * actions). Without the permission the tap asks Android, or, once Android no longer asks (the rule of #140), shows
     * the way to the app's settings. The tapped action runs once it is allowed: right after Android's answer, or back
     * from the app's settings. The state and its decisions are {@link app.openring.core.PermissionGate} (tested on the
     * JVM); this part only reads Android and does what it answers. The screen passes its {@code onRequestPermissionsResult}
     * for {@link #REQUEST} to {@link #answer} and calls {@link #resumed} from {@code onResume}.
     */
    static final class Gate {
        /** The flags (kept through a turn of the phone by the screen) and the waiting action. */
        final app.openring.core.PermissionGate state = new app.openring.core.PermissionGate();
        /** What the waiting action needs Bluetooth for, the window's first sentence. */
        private String lead;

        /** True when the action may run now; else asks Android or shows the way to the settings, and {@code action} runs once allowed. */
        boolean ready(Activity a, String lead, Runnable action) {
            int next = state.ready(Build.VERSION.SDK_INT, granted(a), action);
            if (next == PermissionAsk.GO) return true;
            this.lead = lead;
            if (next == PermissionAsk.SETTINGS) settings(a);
            else request(a);
            return false;
        }

        /** Android's answer to this screen's request: allowed, the waiting action runs; blocked, the window. */
        void answer(Activity a, String[] perms, int[] results) {
            PermissionAsk.Answer r = Permissions.answer(a, perms, results, state.quiet);
            if (state.answer(granted(a), r) == PermissionAsk.SETTINGS) settings(a);
        }

        /** From the screen's {@code onResume}: back from the app's settings with it allowed, the waiting action goes on. */
        void resumed(Activity a) {
            state.resumed(granted(a));
        }

        private void settings(final Activity a) {
            askSettings(a, lead, new Runnable() {
                @Override
                public void run() {
                    // only when the app's settings really opened: a failed open never runs the action later
                    state.settingsOpened(true);
                }
            });
        }
    }

    /** Whether Location is on (Android 11 and older find Bluetooth devices only then); true when the phone has no location service. */
    static boolean locationOn(Context c) {
        android.location.LocationManager lm = (android.location.LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return true;
        if (Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
        return lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER);
    }

    /** The request code of {@link #request}. */
    static final int REQUEST = 1;

    public static void request(Activity a) {
        // a second request only comes after an answer to the first: a refusal then shows here
        remember(a);
        List<String> l = new ArrayList<String>();
        for (String p : needed()) l.add(p);
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS);
        a.requestPermissions(l.toArray(new String[0]), REQUEST);
    }
}
