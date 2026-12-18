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

    /** Opens this app's page in Android's settings, where a permission Android no longer asks for is switched on (issue #186). */
    static void openSettings(Activity a) {
        try {
            a.startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", a.getPackageName(), null)));
        } catch (RuntimeException e) {
            android.widget.Toast.makeText(a, "The app settings did not open. Find them in Settings, Apps.", android.widget.Toast.LENGTH_LONG).show();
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
                        if (opened != null) opened.run();
                        openSettings(a);
                    }
                })
                .setNegativeButton("Not now", null)
                .show();
    }

    /**
     * Bluetooth access for a ring or watch action a tap starts (issue #290: Setup's pairing, Settings' ring and watch
     * actions). Without the permission the tap asks Android, or, once Android no longer asks (the rule of #140), shows
     * the way to the app's settings. The tapped action runs once it is allowed: right after Android's answer, or back
     * from the app's settings. The decisions are {@link PermissionAsk#before} and {@link PermissionAsk#after}.
     * The screen passes its {@code onRequestPermissionsResult} for {@link #request}'s code to {@link #answer} and calls
     * {@link #resumed} from {@code onResume}.
     */
    static final class Gate {
        /** Android no longer asks; the last answer here was a refusal without explanation (issue #140). */
        boolean blocked, quiet;
        /** The tapped action waiting for the permission, and what it needs Bluetooth for. */
        private Runnable pending;
        private String lead;
        /** The window's button sent the person to the app's settings. */
        private boolean toSettings;

        /** True when the action may run now; else asks Android or shows the way to the settings, and {@code action} runs once allowed. */
        boolean ready(Activity a, String lead, Runnable action) {
            int next = PermissionAsk.before(Build.VERSION.SDK_INT, granted(a), blocked, true, false, true);
            if (next == PermissionAsk.GO) {
                pending = null;
                return true;
            }
            pending = action;
            this.lead = lead;
            if (next == PermissionAsk.SETTINGS) settings(a);
            else request(a);
            return false;
        }

        /** Android's answer to this screen's request. */
        void answer(Activity a, String[] perms, int[] results) {
            PermissionAsk.Answer r = Permissions.answer(a, perms, results, quiet);
            boolean asked = pending != null;
            if (asked) {
                blocked = r.blocked;
                quiet = r.quiet;
            }
            switch (PermissionAsk.after(asked, granted(a), r.blocked)) {
                case PermissionAsk.GO:
                    run();
                    break;
                case PermissionAsk.SETTINGS:
                    settings(a);
                    break;
                default:
                    // a first refusal: nothing more, the next tap asks again
                    pending = null;
                    break;
            }
        }

        /** From the screen's {@code onResume}: allowed in the app's settings, the waiting action goes on. */
        void resumed(Activity a) {
            boolean back = toSettings;
            toSettings = false;
            if (!granted(a)) {
                if (back) pending = null; // back without allowing it: the next tap starts again
                return;
            }
            blocked = quiet = false;
            if (back && pending != null) run();
        }

        private void run() {
            Runnable p = pending;
            pending = null;
            blocked = quiet = false;
            if (p != null) p.run();
        }

        private void settings(Activity a) {
            askSettings(a, lead, new Runnable() {
                @Override
                public void run() {
                    toSettings = true;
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
