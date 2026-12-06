package app.openring.core.withings;

import java.util.Locale;
import java.util.UUID;

/**
 * The Withings service and its sync channel by their part (issue #469, phase 1): the service
 * {@code 00000020-5749-5448-XXXX-000000000000} and in it the channel {@code 00000024-5749-5448-XXXX-000000000000} with the
 * same four hex digits {@code XXXX}. The Steel HR shows part {@link #STEEL_HR}; the ScanWatch family may show another
 * (Gadgetbridge's ScanWatch pull request, Codeberg 7266, says its watches are tried on every set; facts only, our words).
 * Pure, so {@code ble/WatchChannel} (the sync) and {@code core/WatchCheck} (the Device check) use one rule.
 */
public final class WatchUuid {
    private WatchUuid() {}

    /**
     * Switching the channel's notifications on: tries in all, and the wait between them. A ScanWatch may refuse the switch
     * until its link is encrypted, a moment after connecting (public notes on the original ScanWatch: two seconds, up to three
     * tries; facts only, our words). The Steel HR takes it the first time, so it never waits.
     */
    public static final int NOTIFY_TRIES = 3;
    public static final long NOTIFY_WAIT_MS = 2000;

    /** Whether to try again after the {@code attempt}th refusal (1 for the first). */
    public static boolean retryNotifications(int attempt) {
        return attempt < NOTIFY_TRIES;
    }

    /**
     * Whether the first setup sends the Steel HR's display screens. Their 7 screen ids are the Steel HR's (from Gadgetbridge's
     * public Steel HR support); a ScanWatch has other screens, and ids it does not know could leave it with an odd or empty
     * screen list or refuse the setup. So only a watch that names itself a Steel HR (or whose name is not known, as before)
     * gets them; any other watch keeps its own screens, which can be changed in the Withings app later if wanted.
     */
    public static boolean sendSteelScreens(String watchName) {
        if (watchName == null || watchName.trim().isEmpty()) return true;
        String n = watchName.toLowerCase(Locale.ROOT);
        return n.contains("steel") || !(n.contains("scanwatch") || n.contains("scan watch") || n.contains("hwa"));
    }

    /** The Steel HR's part, the one the sync has always used and still tries first. */
    public static final String STEEL_HR = "0037";

    private static final String MIDDLE = "-5749-5448-", TAIL = "-000000000000";
    private static final String SERVICE_HEAD = "00000020", CHANNEL_HEAD = "00000024";

    /** The part of a Withings service UUID ("0037"), lower case, or null for any other UUID. */
    public static String servicePart(String uuid) {
        return part(uuid, SERVICE_HEAD);
    }

    /** The part of a Withings sync channel UUID ("0037"), lower case, or null for any other UUID. */
    public static String channelPart(String uuid) {
        return part(uuid, CHANNEL_HEAD);
    }

    /** The service with {@code part}. */
    public static UUID service(String part) {
        return UUID.fromString(SERVICE_HEAD + MIDDLE + part + TAIL);
    }

    /** The sync channel with {@code part}, the one in the service with the same part. */
    public static UUID channel(String part) {
        return UUID.fromString(CHANNEL_HEAD + MIDDLE + part + TAIL);
    }

    private static String part(String uuid, String head) {
        if (uuid == null) return null;
        String u = uuid.toLowerCase(Locale.ROOT);
        if (u.length() != 36 || !u.startsWith(head + MIDDLE) || !u.endsWith(TAIL)) return null;
        String p = u.substring(19, 23);
        for (int i = 0; i < 4; i++) if (Character.digit(p.charAt(i), 16) < 0) return null;
        return p;
    }
}
