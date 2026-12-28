package app.openring.core.garmin;

/**
 * The 16 bit check sum of FIT files (issue #570): the reflected polynomial 0xA001 (0x8005 bit reversed), starting from 0,
 * one byte at a time, low bit first. Its check value for the ASCII bytes "123456789" is 0xBB3D. Written from the public
 * description of the FIT format, our own code. GFDI messages use a CRC-16 too; that it is this one is assumed until a
 * real watch's message shows it.
 */
public final class Crc16 {
    private Crc16() {}

    /** The check sum of all of {@code b}, starting from 0. */
    public static int of(byte[] b) {
        return update(0, b, 0, b.length);
    }

    /** The check sum of {@code len} bytes of {@code b} from {@code from}, starting from {@code crc}. */
    public static int update(int crc, byte[] b, int from, int len) {
        int c = crc & 0xffff;
        for (int i = from; i < from + len; i++) {
            c ^= b[i] & 0xff;
            for (int bit = 0; bit < 8; bit++) c = (c & 1) != 0 ? (c >>> 1) ^ 0xa001 : c >>> 1;
        }
        return c;
    }
}
