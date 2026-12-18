package app.openring.core;

import java.util.Locale;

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
     * Whether a link whose key check failed with {@code authState} is closed, left out and the scan runs again: only a ring
     * the scan found ({@code scanned}) that refused the key ({@link Auth#WRONG_KEY}), while fewer than {@link #MAX_OTHERS}
     * are left out ({@code leftOut}). A direct connect to the saved address is the person's ring, its refusal is real.
     */
    public static boolean scanAgain(boolean scanned, int authState, int leftOut) {
        return scanned && authState == Auth.WRONG_KEY && leftOut < MAX_OTHERS;
    }

    /**
     * The raw text a key refusal ends with once no new scan runs: {@link SyncError#OTHER_RINGS} when a scanned ring refused
     * the key and no ring with the saved address refused it in this connection ({@code savedRefused}); otherwise
     * {@code raw}, the key error as before (it says to set the ring up again).
     */
    public static String refused(boolean scanned, int authState, boolean savedRefused, String raw) {
        return scanned && authState == Auth.WRONG_KEY && !savedRefused ? SyncError.OTHER_RINGS : raw;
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
