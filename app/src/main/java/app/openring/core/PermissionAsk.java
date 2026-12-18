package app.openring.core;

/**
 * Whether Android still shows its permission dialog after a request came back without the permission
 * (issue #140). Android offers an explanation ({@code shouldShowRequestPermissionRationale}) only after
 * the person explicitly said no once; after a second no (or "Don't ask again") it stops asking and says
 * nothing. But it also offers no explanation for a permission that was never refused, so a dialog closed
 * with Back, or a request cut off (empty results), looks the same right after it. Only a refusal that
 * follows an earlier one means Android no longer asks.
 */
public final class PermissionAsk {
    private PermissionAsk() {}

    /** Android's {@code PackageManager.PERMISSION_GRANTED} and {@code PERMISSION_DENIED}. */
    public static final int GRANTED = 0, DENIED = -1;

    /** The button that opens the app's page in Android's settings (issue #186). */
    public static final String SETTINGS_BUTTON = "Open app settings";

    /**
     * The permission a Bluetooth scan needs, as Find my ring and the Watch check name it ("To hear the ring, this
     * app needs ..."): Android 12 and newer ask for Nearby devices, older ones for Location.
     */
    public static String neededText(int sdk) {
        return sdk >= 31 ? "the Nearby devices permission"
                : "the Location permission (Android 11 and older ask for it to find Bluetooth devices; Open Ring has no internet and keeps no place)";
    }

    /**
     * What Setup and Sync say once Android no longer asks (issue #186). Android 12 and newer call the Bluetooth
     * permission Nearby devices, older ones ask for Location to find Bluetooth devices.
     */
    public static String settingsText(int sdk) {
        return "Android no longer asks for this. Open the app's settings and allow " + (sdk >= 31 ? "Nearby devices." : "Location.");
    }

    /** The button that asks Android again (Find my ring, the Watch check and Watch setup). */
    public static final String ALLOW_BUTTON = "Allow";

    /** A scan on Android 11 and older with Location off (the Watch check's words, issue #401). */
    public static final String LOCATION_OFF = "Location is off. Android 11 and older only find Bluetooth devices while Location is on.";

    /** The button that opens Android's Location settings. */
    public static final String LOCATION_BUTTON = "Open Location settings";

    /**
     * What a scanning screen says while the Bluetooth permission is missing, word for word as the Watch check had it
     * ({@code thing}: "the device", "the watch"). {@code blocked}: Android no longer asks.
     */
    public static String findText(String thing, int sdk, boolean blocked) {
        return "To find " + thing + ", this app needs " + neededText(sdk) + "."
                + (blocked ? " Android no longer asks, so switch it on in the app's settings." : "");
    }

    /**
     * The first sentence of the window that leads to the app's settings for a ring or watch action (issue #290), as
     * Sync's: "Pairing needs Bluetooth access to reach your ring."
     */
    public static String accessText(String task, boolean watch) {
        return task + " needs Bluetooth access to reach your " + (watch ? "watch." : "ring.");
    }

    /** What a screen does before a Bluetooth action ({@link #before}) or after Android's answer ({@link #after}). */
    public static final int GO = 0, ASK = 1, OFFER = 2, SETTINGS = 3, LOCATION = 4, NOTHING = 5;

    /**
     * Before a ring or watch action (issues #290, #401): {@link #GO} on; {@link #ASK} Android (its dialog);
     * {@link #OFFER} the "Allow" button and wait for a tap (the screen asked by itself already, so it does not ask again
     * on its own); {@link #SETTINGS} the way to the app's settings (Android no longer asks); {@link #LOCATION} a scan on
     * Android 11 and older with Location off finds nothing, so it stops with {@link #LOCATION_OFF}.
     *
     * @param granted    the Bluetooth permission is granted
     * @param blocked    Android no longer asks ({@link Answer#blocked} of an earlier answer on this screen)
     * @param mayAsk     a tap started this, or the screen has not asked by itself yet
     * @param scan       the action is a scan (only a scan needs Location on Android 11 and older)
     * @param locationOn Location is on (or the phone has no location service)
     */
    public static int before(int sdk, boolean granted, boolean blocked, boolean mayAsk, boolean scan, boolean locationOn) {
        if (!granted) return blocked ? SETTINGS : mayAsk ? ASK : OFFER;
        if (scan && sdk < 31 && !locationOn) return LOCATION;
        return GO;
    }

    /**
     * After Android's answer to a request (issue #290): {@link #GO} on with the action a tap started; {@link #SETTINGS}
     * the way to the app's settings; {@link #NOTHING} for a first refusal (the next tap asks again) or a request no
     * action started here.
     *
     * @param asked   a tap on an action of this screen started the request
     * @param granted the permission is granted now
     * @param blocked {@link Answer#blocked} of this answer
     */
    public static int after(boolean asked, boolean granted, boolean blocked) {
        if (!asked) return NOTHING;
        if (granted) return GO;
        return blocked ? SETTINGS : NOTHING;
    }

    /**
     * Whether only the app's settings can switch the permission on now.
     *
     * @param perms        the permissions of the request, as Android returns them (may be empty)
     * @param results      Android's answer for each of them (may be empty or shorter: no answer)
     * @param needed       the permissions the screen needs
     * @param rationale    for each needed one, whether Android would explain it now
     * @param deniedBefore whether the person explicitly refused before this request
     */
    public static boolean blocked(String[] perms, int[] results, String[] needed, boolean[] rationale, boolean deniedBefore) {
        if (!deniedBefore || perms == null || results == null) return false;
        for (int i = 0; i < needed.length; i++) {
            if (rationale[i]) continue;
            for (int j = 0; j < perms.length && j < results.length; j++) {
                if (needed[i].equals(perms[j]) && results[j] == DENIED) return true;
            }
        }
        return false;
    }

    /** Whether the person explicitly refused at least once: Android explains a needed permission only then. */
    public static boolean deniedOnce(boolean[] rationale) {
        for (boolean b : rationale) if (b) return true;
        return false;
    }

    /** What the screen does after a permission request came back (see {@link #answer}). */
    public static final class Answer {
        /** Only the app's settings can switch it on: show "Open app settings" instead of "Allow". */
        public boolean blocked;
        /** This answer was a refusal without explanation; the next one like it blocks (see {@link #quietDenial}). */
        public boolean quiet;
        /** The new value of the remembered explicit refusal ({@link #remember}). */
        public boolean denied;
    }

    /**
     * The screen's whole decision after a request (issue #140), so the test drives the code the app runs.
     *
     * @param granted      whether all needed permissions are granted now
     * @param deniedBefore the remembered explicit refusal from before this request
     * @param quietBefore  the last answer on this screen was a refusal without explanation
     */
    public static Answer answer(boolean granted, String[] perms, int[] results, String[] needed, boolean[] rationale,
                                boolean deniedBefore, boolean quietBefore) {
        Answer a = new Answer();
        a.denied = remember(granted, rationale, deniedBefore);
        if (granted) return a;
        a.blocked = blocked(perms, results, needed, rationale, deniedBefore || quietBefore);
        a.quiet = quietDenial(perms, results, needed, rationale);
        return a;
    }

    /**
     * The remembered explicit refusal, updated: set once Android explains a needed permission, cleared once
     * they are all granted (Android may take an unused app's permissions back later and then asks afresh,
     * so a refusal from before the grant must not count).
     */
    public static boolean remember(boolean granted, boolean[] rationale, boolean stored) {
        if (granted) return false;
        return stored || deniedOnce(rationale);
    }

    /**
     * Whether Android answered a needed permission with DENIED without explaining it: a dialog closed without
     * choosing, or a refusal Android no longer asks about. Two of these in a row on one screen mean Android
     * does not ask (a phone where the refusals happened before the app remembered them).
     */
    public static boolean quietDenial(String[] perms, int[] results, String[] needed, boolean[] rationale) {
        return blocked(perms, results, needed, rationale, true);
    }
}
