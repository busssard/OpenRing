package app.openring.core;

import java.util.Locale;
import java.util.Set;

/**
 * The decisions of connecting and logging in to the person's ring, shared by every ring task (issues #241 and #232): when a
 * ring that refused the key is left out and the scan runs again, which text a refusal ends with, when "last heard" is noted
 * for Find my ring, and whether a connection may ask Android to pair. {@code ble/RingManager} and {@code ble/GattLink}
 * carry them out; Bluetooth itself needs a phone.
 */
public final class RingConnect {
    private RingConnect() {}

    /** At most this many scanned rings that refused the key are left out, each followed by a new scan (the sync's rule). */
    public static final int MAX_OTHERS = 2;

    /** True when {@code address} is the saved ring's address; false when either is unknown. Case is ignored. */
    public static boolean same(String saved, String address) {
        return saved != null && address != null && !saved.isEmpty() && saved.toUpperCase(Locale.ROOT).equals(address.toUpperCase(Locale.ROOT));
    }

    /**
     * Whether a connection to {@code connected} notes "last heard" for Find my ring (issue #74): only for the saved ring,
     * never for another ring that answered, and not before an address is saved (during the first pairing).
     */
    public static boolean noteHeard(String saved, String connected) {
        return same(saved, connected);
    }

    /**
     * Whether a ring the scan found is left out and the scan runs again: only another ring than the saved one ({@code saved}
     * false), while fewer than {@link #MAX_OTHERS} are left out ({@code leftOut}). A direct connect ({@code scanned} false)
     * reaches the saved address; the saved ring itself is never left out (review of #544: with no other ring near, leaving it
     * out ended with "Your ring was not found" instead of its key error).
     */
    public static boolean leaveOut(boolean scanned, boolean saved, int leftOut) {
        return scanned && !saved && leftOut < MAX_OTHERS;
    }

    /**
     * Whether a link whose key check failed with {@code authState} is closed, left out and the scan runs again: a ring the
     * scan found that is not the saved one and refused the key ({@link Auth#WRONG_KEY}), by {@link #leaveOut}.
     */
    public static boolean scanAgain(boolean scanned, int authState, boolean saved, int leftOut) {
        return authState == Auth.WRONG_KEY && leaveOut(scanned, saved, leftOut);
    }

    /**
     * The raw text a key refusal ends with once no new scan runs: {@link SyncError#OTHER_RINGS} when a scanned ring that is
     * not the saved one refused the key (the saved ring is never left out, so it never refused before in this task);
     * otherwise {@code raw}, the key error as before (it says to set the ring up again).
     */
    public static String refused(boolean scanned, int authState, boolean saved, String raw) {
        return scanned && authState == Auth.WRONG_KEY && !saved ? SyncError.OTHER_RINGS : raw;
    }

    /**
     * The one decision after the ring at {@code address} refused the key with {@code authState} ({@code raw} its text), as
     * {@code RingManager.openLoggedIn} applies it: null when the ring is added to {@code exclude} and the scan runs again,
     * otherwise the raw text the task ends with. {@code savedAddress} is the saved ring's, or null.
     */
    public static String afterRefusal(boolean scanned, int authState, String address, String savedAddress, Set<String> exclude, String raw) {
        boolean saved = same(savedAddress, address);
        if (scanAgain(scanned, authState, saved, exclude.size())) {
            exclude.add(address);
            return null;
        }
        return refused(scanned, authState, saved, raw);
    }

    /**
     * The background job's scan found a ring at {@code address} this phone was never paired with (issue #232): true when it
     * is added to {@code exclude} and the scan runs again, by the same rule as a refused key ({@link #leaveOut}); false
     * ends the sync with {@link SyncError#NOT_PAIRED_RING}.
     */
    public static boolean afterUnpaired(String address, String savedAddress, Set<String> exclude) {
        if (!leaveOut(true, same(savedAddress, address), exclude.size())) return false;
        exclude.add(address);
        return true;
    }

    /** What a connection does about bonding before it connects (issue #232). */
    public enum Bond {
        /** The phone holds a bond with this device: connect as usual. */
        BONDED,
        /** No bond, and someone can answer the pairing request: ask Android to bond, as before. */
        ASK,
        /** No bond with the saved ring, and nobody watches: fail at once with {@link SyncError#BOND_LOST}. */
        LOST,
        /** No bond with another device the scan found, and nobody watches: fail at once with {@link SyncError#NOT_PAIRED_RING}. */
        NOT_OURS
    }

    /**
     * The bonding step of a connection: {@code bonded} the phone holds a bond with the device, {@code allowBond} a person
     * started the task (or pairs), {@code saved} the device is the saved ring.
     */
    public static Bond bond(boolean bonded, boolean allowBond, boolean saved) {
        if (bonded) return Bond.BONDED;
        if (allowBond) return Bond.ASK;
        return saved ? Bond.LOST : Bond.NOT_OURS;
    }

    /** Whether a connection may ask Android to pair: not for the background job ({@code background}), which nobody watches. */
    public static boolean allowBond(boolean background) {
        return !background;
    }
}
