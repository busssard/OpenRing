package app.openring.core.rings;

import java.util.ArrayList;
import java.util.List;

/**
 * The commands a ring driver must never send (issue #418): every byte array a {@link RingDriver} writes passes
 * {@link #check}, which refuses a destructive command. The facts come from the Driver hunt on issue #418:
 * <ul>
 *   <li>QRing (Colmi, Yawell, KSIX): 16 byte packets, the command in byte 0; command 0xff is the factory reset.</li>
 *   <li>Ultrahuman: the opcode in byte 0; opcode 0x98 is a reset that wipes the ring's data.</li>
 *   <li>Garmin (issue #570): an <b>allow list</b>, not a deny list. The bytes are one whole GFDI message before COBS and
 *   Multi Link (docs/PROTOCOLS.md 6.4): length, message type, data, CRC-16. Only the requests a sync needs pass (directory
 *   filter, download) and the answers the watch expects (type 5000 to its device information, time request, file data and
 *   the like); everything else is refused, above all set file flags (its ERASE bit deletes a file on the watch), and with
 *   it every delete, upload (firmware), settings and reset message. The Multi Link registration on handle 0 has its own
 *   allow list, {@link #garminLink}.</li>
 * </ul>
 * A family whose framing is not written down here (every other one, and unknown devices) gets nothing through at all: a
 * driver for it has to add its rules here first, with a test.
 */
public final class Forbidden {
    private Forbidden() {}

    /** QRing's factory reset, in byte 0 of a packet. */
    public static final int QRING_RESET = 0xff;
    /** Ultrahuman's reset that wipes the ring's data, in byte 0. */
    public static final int ULTRAHUMAN_WIPE = 0x98;

    // Garmin GFDI message types. 5000, 5007 and 5008 and the file flags are in docs/PROTOCOLS.md; the others are assumed
    // from the public protocol description until a real watch shows them (issue #570). Nothing sends them yet.
    /** The answer to a message of the watch: the answered type, a status, then the answer's data. */
    public static final int GARMIN_RESPONSE = 5000;
    /** Asks for a file (or the directory) from the watch. Assumed number. */
    public static final int GARMIN_DOWNLOAD = 5002;
    /** A piece of a file the watch sends; answered with a 5000. Assumed number. */
    public static final int GARMIN_FILE_DATA = 5004;
    /** Narrows the directory to some file types. */
    public static final int GARMIN_DIRECTORY_FILTER = 5007;
    /** Sets a file's flags: refused, since its ERASE bit deletes the file on the watch. */
    public static final int GARMIN_SET_FILE_FLAGS = 5008;
    /** The watch's model and firmware, sent by the watch after registration; answered with a 5000. Assumed number. */
    public static final int GARMIN_DEVICE_INFORMATION = 5024;
    /** The watch says it has new data; answered with a 5000. Assumed number. */
    public static final int GARMIN_SYNCHRONIZATION = 5037;
    /** The watch's capabilities; answered with a 5000. Assumed number. */
    public static final int GARMIN_CONFIGURATION = 5050;
    /** The watch asks for the time; answered with a 5000 holding it. Assumed number. */
    public static final int GARMIN_TIME_REQUEST = 5052;
    /** The file flags of set file flags (docs/PROTOCOLS.md): ERASE deletes the file on the watch. */
    public static final int GARMIN_ARCHIVE = 0x10, GARMIN_ERASE = 0x20, GARMIN_WRITE = 0x40, GARMIN_READ = 0x80;
    /** The messages of the watch Open Ring may answer: device information, time, file data, synchronization, configuration. */
    static final int[] GARMIN_ANSWERED = {GARMIN_DEVICE_INFORMATION, GARMIN_TIME_REQUEST, GARMIN_FILE_DATA, GARMIN_SYNCHRONIZATION, GARMIN_CONFIGURATION};

    // Multi Link, handle 0 (docs/PROTOCOLS.md 6.4: handle 0 manages services, GFDI is service 1). The layout (handle, kind,
    // an 8 byte client id, a 2 byte service, little endian) and the numbers other than GFDI's are assumed.
    /** GFDI's service number on Multi Link. */
    public static final int GARMIN_SERVICE_GFDI = 1;
    /** REGISTRATION's service number: asked first, it answers which services the watch has. Assumed number. */
    public static final int GARMIN_SERVICE_REGISTRATION = 4;
    /** Garmin's own authentication service (docs/PROTOCOLS.md: not described publicly), never registered. */
    public static final int GARMIN_SERVICE_AUTH = 14;
    /** Handle 0 kinds: register a service, close one handle, close all. Assumed numbers. */
    public static final int GARMIN_REGISTER = 0, GARMIN_CLOSE = 2, GARMIN_CLOSE_ALL = 5;

    /** A write that was refused; a driver that builds one has a bug, so it ends the sync. */
    public static final class Refused extends RuntimeException {
        public Refused(String why) {
            super(why);
        }
    }

    /** Null when {@code bytes} may be sent to a ring of {@code family}, otherwise why not (for the log and the tests). */
    public static String reason(RingFamily family, byte[] bytes) {
        if (family == null) return "no family";
        if (bytes == null || bytes.length == 0) return "nothing to send";
        int first = bytes[0] & 0xff;
        switch (family) {
            case QRING:
                return first == QRING_RESET ? "QRing factory reset (0xff)" : null;
            case ULTRAHUMAN:
                return first == ULTRAHUMAN_WIPE ? "Ultrahuman wipe (0x98)" : null;
            case GARMIN:
                return garmin(bytes);
            default:
                return "no rules for " + family.name() + " yet";
        }
    }

    /** Little endian 16 bit number at {@code at}. GFDI's byte order is assumed little endian. */
    private static int u16(byte[] b, int at) {
        return (b[at] & 0xff) | (b[at + 1] & 0xff) << 8;
    }

    /** Null when the GFDI message {@code b} is on Garmin's allow list, otherwise why not. */
    static String garmin(byte[] b) {
        if (b.length < 6 || u16(b, 0) != b.length) return "Garmin: not one whole GFDI message";
        int type = u16(b, 2);
        // a set high bit is the short form of a type with a sequence number (assumed); Open Ring always writes the long form
        if ((type & 0x8000) != 0) return "Garmin: short message type";
        int data = b.length - 6; // after length and type, before the CRC
        switch (type) {
            case GARMIN_DIRECTORY_FILTER:
            case GARMIN_DOWNLOAD:
                return null;
            case GARMIN_SET_FILE_FLAGS:
                // file index (2 bytes), then the flags (assumed layout); refused either way, files stay untouched (#570)
                if (data >= 3 && (b[6] & GARMIN_ERASE) != 0) return "Garmin ERASE in set file flags (0x20)";
                return "Garmin set file flags: files on the watch stay untouched";
            case GARMIN_RESPONSE: {
                if (data < 3) return "Garmin: answer without its answered type and status";
                int answered = u16(b, 4);
                int status = b[6] & 0xff;
                if (status > 2) return "Garmin: answer with an unknown status " + status;
                for (int a : GARMIN_ANSWERED) if (a == answered) return null;
                return "Garmin: no answer to message " + answered;
            }
            default:
                return "Garmin message " + type + " is not on the allow list";
        }
    }

    /**
     * Null when the Multi Link message {@code b} on handle 0 may be sent to a Garmin watch: registering REGISTRATION or
     * GFDI, closing a handle or all of them (the end of a session). Every other kind or service is refused (above all
     * Garmin's authentication, service 14). Phase 2 must pass the final framed write through it (and every GFDI message
     * through {@link #check} before COBS), so nothing reaches the watch around these lists.
     */
    public static String garminLink(byte[] b) {
        if (b == null || b.length < 2) return "nothing to send";
        if (b[0] != 0) return "Garmin: not handle 0";
        int kind = b[1] & 0xff;
        if (kind == GARMIN_CLOSE_ALL) return b.length == 10 ? null : "Garmin: close all with a wrong length";
        if (kind != GARMIN_REGISTER && kind != GARMIN_CLOSE) return "Garmin: Multi Link kind " + kind + " is not on the allow list";
        if (b.length < 12) return "Garmin: Multi Link message too short";
        int service = u16(b, 10);
        if (service == GARMIN_SERVICE_GFDI || service == GARMIN_SERVICE_REGISTRATION) return null;
        return "Garmin: service " + service + " is not on the allow list";
    }

    /** True when {@code bytes} may be sent. */
    public static boolean allowed(RingFamily family, byte[] bytes) {
        return reason(family, bytes) == null;
    }

    /** Returns {@code bytes} unchanged when they may be sent; throws {@link Refused} otherwise. */
    public static byte[] check(RingFamily family, byte[] bytes) {
        String why = reason(family, bytes);
        if (why != null) throw new Refused(why);
        return bytes;
    }

    /** The driver's next requests from {@code cursor}, each one passed through {@link #check}: the only way a sync gets them. */
    public static List<byte[]> requests(RingDriver driver, long cursor) {
        List<byte[]> out = new ArrayList<byte[]>();
        for (byte[] b : driver.requests(cursor)) out.add(check(driver.family(), b));
        return out;
    }

    /** The acknowledgement of {@code message}, passed through {@link #check}; null when the driver sends none. */
    public static byte[] ack(RingDriver driver, byte[] message) {
        byte[] a = driver.ack(message);
        return a == null ? null : check(driver.family(), a);
    }
}
