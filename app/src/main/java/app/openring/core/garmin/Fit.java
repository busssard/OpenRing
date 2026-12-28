package app.openring.core.garmin;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Reads FIT files, the format Garmin watches keep their data in (issue #570, phase 1). Written from the public description
 * of the FIT format in our own words; no code of Garmin's FIT SDK or of another project was used.
 *
 * <p>What it reads: the 12 or 14 byte file header (with its own check sum when the 14 byte header has one), definition
 * records (little or big endian, per local message type), data records with normal or compressed time headers, the
 * invalid value of every base type, developer fields (skipped by their size, nothing of them is kept), the file's check
 * sum, and several FIT files one after the other in one download. A message number it does not know is kept with its
 * fields, so nothing is lost. A cut file, a wrong check sum or a record that breaks the rules gives a {@link FitError} with
 * a plain sentence, never a half file.
 *
 * <p>Nothing calls it yet: phase 1 proves it on files the tests make up. What the fields mean (steps, heart rate) comes in
 * a later phase, from the message and field numbers of the public profile.
 */
public final class Fit {
    private Fit() {}

    /** The field that holds a message's time, in every message that has one. */
    public static final int TIMESTAMP = 253;

    // base types: the low 5 bits name the type, the 0x80 bit marks a number of more than one byte
    public static final int ENUM = 0x00, SINT8 = 0x01, UINT8 = 0x02, SINT16 = 0x83, UINT16 = 0x84, SINT32 = 0x85, UINT32 = 0x86,
            STRING = 0x07, FLOAT32 = 0x88, FLOAT64 = 0x89, UINT8Z = 0x0a, UINT16Z = 0x8b, UINT32Z = 0x8c, BYTE = 0x0d,
            SINT64 = 0x8e, UINT64 = 0x8f, UINT64Z = 0x90;

    /** The plain sentences of a file that cannot be read. */
    public static final String CUT = "The file is cut off.";
    public static final String NOT_FIT = "This is not a FIT file.";
    public static final String BAD_CRC = "The file is damaged: its check sum does not match.";
    public static final String BAD_HEADER_CRC = "The file is damaged: the check sum of its header does not match.";
    public static final String UNDEFINED = "The file is damaged: a record uses a message type it never defined.";
    public static final String NO_TIME = "The file is damaged: a short time comes before any full time.";
    public static final String BAD_DEFINITION = "The file is damaged: a definition breaks the rules.";

    /** A file that cannot be read, with a plain sentence. */
    public static final class FitError extends Exception {
        public FitError(String why) {
            super(why);
        }
    }

    /** One field of a data message: its number, base type and the bytes as stored, read in the message's byte order. */
    public static final class Field {
        public final int number;
        public final int type;
        public final boolean bigEndian;
        private final byte[] raw;

        Field(int number, int type, boolean bigEndian, byte[] raw) {
            this.number = number;
            this.type = type;
            this.bigEndian = bigEndian;
            this.raw = raw;
        }

        /** The bytes as stored. */
        public byte[] bytes() {
            return raw.clone();
        }

        /** Bytes of one value of this base type (1, 2, 4 or 8); 1 for strings and bytes. */
        public int width() {
            return baseSize(type);
        }

        /** How many values the field holds (an array has more than one). */
        public int count() {
            return base() == STRING || raw.length % width() != 0 ? 1 : raw.length / width();
        }

        /** The value at {@code i} as a whole number (unsigned types as their unsigned value, uint64 above 2^63 negative). */
        public long get(int i) {
            int w = width();
            if (raw.length % w != 0) w = 1; // a size that is no multiple of the type: read as bytes
            long v = 0;
            for (int k = 0; k < w; k++) {
                int at = i * w + (bigEndian ? k : w - 1 - k);
                v = v << 8 | (raw[at] & 0xff);
            }
            if (signed(type) && w < 8) {
                int shift = 64 - 8 * w;
                v = v << shift >> shift;
            }
            return v;
        }

        /** The base type number, the low 5 bits: the same type whether or not a file set the 0x80 bit. */
        int base() {
            return type & 0x1f;
        }

        /** The value at {@code i} as a real number: float types as stored, others as {@link #get}. */
        public double real(int i) {
            if (base() == (FLOAT32 & 0x1f) && raw.length % 4 == 0) return Float.intBitsToFloat((int) get(i));
            if (base() == (FLOAT64 & 0x1f) && raw.length % 8 == 0) return Double.longBitsToDouble(get(i));
            return get(i);
        }

        /** The text of a string field, up to its first 0 byte. */
        public String text() {
            int n = 0;
            while (n < raw.length && raw[n] != 0) n++;
            return new String(raw, 0, n, StandardCharsets.UTF_8);
        }

        /** False when the value at {@code i} is the base type's invalid value (the watch did not measure it). */
        public boolean valid(int i) {
            int base = base();
            if (base == STRING) return raw.length > 0 && raw[0] != 0;
            if (base == BYTE) {
                for (byte b : raw) if ((b & 0xff) != 0xff) return true;
                return false;
            }
            int w = width();
            if (raw.length % w != 0) return true;
            long v = get(i);
            switch (base) {
                case UINT8Z: case UINT16Z & 0x1f: case UINT32Z & 0x1f: case UINT64Z & 0x1f:
                    return v != 0;
                case SINT8: return v != 0x7f;
                case SINT16 & 0x1f: return v != 0x7fff;
                case SINT32 & 0x1f: return v != 0x7fffffffL;
                case SINT64 & 0x1f: return v != Long.MAX_VALUE;
                default: // enum, uint8 to uint64 and the floats: all bits set
                    return w == 8 ? v != -1L : v != (1L << (8 * w)) - 1;
            }
        }
    }

    /** One data message: its global number, its local type, its time (FIT seconds, -1 without one) and its fields. */
    public static final class Message {
        public final int global;
        public final int local;
        /** The message's time in FIT seconds: its timestamp field or its compressed time header; -1 when it has neither. */
        public final long time;
        public final List<Field> fields;

        Message(int global, int local, long time, List<Field> fields) {
            this.global = global;
            this.local = local;
            this.time = time;
            this.fields = Collections.unmodifiableList(fields);
        }

        /** The field with {@code number}, or null. */
        public Field field(int number) {
            for (Field f : fields) if (f.number == number) return f;
            return null;
        }

        /** The first value of field {@code number}, or null when it is missing or invalid. */
        public Long value(int number) {
            Field f = field(number);
            return f == null || !f.valid(0) ? null : f.get(0);
        }
    }

    /** A whole download: the header's versions of the first file and every data message of all files, in order. */
    public static final class File {
        public final int protocol;
        public final int profile;
        public final List<Message> messages;
        /** How many developer fields were skipped (their meaning is not read). */
        public final int developerFieldsSkipped;

        File(int protocol, int profile, List<Message> messages, int skipped) {
            this.protocol = protocol;
            this.profile = profile;
            this.messages = Collections.unmodifiableList(messages);
            this.developerFieldsSkipped = skipped;
        }

        /** The messages with global number {@code global}. */
        public List<Message> all(int global) {
            List<Message> out = new ArrayList<Message>();
            for (Message m : messages) if (m.global == global) out.add(m);
            return out;
        }
    }

    /** Bytes of one value of a base type. */
    static int baseSize(int type) {
        switch (type & 0x1f) {
            case 0x03: case 0x04: case 0x0b: return 2;
            case 0x05: case 0x06: case 0x08: case 0x0c: return 4;
            case 0x09: case 0x0e: case 0x0f: case 0x10: return 8;
            default: return 1;
        }
    }

    /** True for the signed base types, by the base type number (the low 5 bits). */
    static boolean signed(int type) {
        switch (type & 0x1f) {
            case SINT8: case SINT16 & 0x1f: case SINT32 & 0x1f: case SINT64 & 0x1f: return true;
            default: return false;
        }
    }

    private static final class Definition {
        int global;
        boolean bigEndian;
        int[] numbers, sizes, types;
        int developerBytes;
        int developerCount;
    }

    /** Reads a whole download (one or more FIT files one after the other); throws with a plain sentence if any part is wrong. */
    public static File decode(byte[] b) throws FitError {
        if (b == null || b.length == 0) throw new FitError(CUT);
        List<Message> out = new ArrayList<Message>();
        int[] skipped = {0};
        int at = 0, protocol = -1, profile = -1;
        while (at < b.length) {
            int[] versions = new int[2];
            at = one(b, at, out, skipped, versions);
            if (protocol < 0) {
                protocol = versions[0];
                profile = versions[1];
            }
        }
        return new File(protocol, profile, out, skipped[0]);
    }

    /** Reads one FIT file starting at {@code start}, adds its messages to {@code out}, returns where the next one starts. */
    private static int one(byte[] b, int start, List<Message> out, int[] skipped, int[] versions) throws FitError {
        if (b.length - start < 12) throw new FitError(CUT);
        int header = b[start] & 0xff;
        if (header != 12 && header != 14) throw new FitError(NOT_FIT);
        if (b.length - start < header) throw new FitError(CUT);
        if (b[start + 8] != '.' || b[start + 9] != 'F' || b[start + 10] != 'I' || b[start + 11] != 'T') throw new FitError(NOT_FIT);
        versions[0] = b[start + 1] & 0xff;
        versions[1] = le(b, start + 2, 2);
        long size = le(b, start + 4, 4) & 0xffffffffL;
        if (header == 14) {
            int stored = le(b, start + 12, 2);
            if (stored != 0 && stored != Crc16.update(0, b, start, 12)) throw new FitError(BAD_HEADER_CRC);
        }
        long end = start + header + size; // the first byte after the records, where the file's check sum starts
        if (end + 2 > b.length) throw new FitError(CUT);
        int crcAt = (int) end;
        if (le(b, crcAt, 2) != Crc16.update(0, b, start, crcAt - start)) throw new FitError(BAD_CRC);

        List<Message> mine = new ArrayList<Message>();
        Definition[] defs = new Definition[16];
        long last = -1; // the last full time, for compressed time headers
        int at = start + header;
        while (at < crcAt) {
            int h = b[at++] & 0xff;
            if ((h & 0x80) != 0) {
                // compressed time header: local type in bits 5 and 6, a 5 bit offset on the last full time
                int local = (h >> 5) & 0x03;
                int offset = h & 0x1f;
                if (last < 0) throw new FitError(NO_TIME);
                long t = (last & ~0x1fL) + offset;
                if (offset < (last & 0x1f)) t += 0x20; // the 5 bits rolled over
                last = t;
                Definition d = defs[local];
                if (d == null) throw new FitError(UNDEFINED);
                at = data(b, at, crcAt, d, local, t, mine, skipped);
                continue;
            }
            int local = h & 0x0f;
            if ((h & 0x40) != 0) {
                boolean dev = (h & 0x20) != 0;
                if (at + 5 > crcAt) throw new FitError(CUT);
                Definition d = new Definition();
                int arch = b[at + 1] & 0xff;
                if (arch > 1) throw new FitError(BAD_DEFINITION);
                d.bigEndian = arch == 1;
                d.global = d.bigEndian ? ((b[at + 2] & 0xff) << 8 | (b[at + 3] & 0xff)) : le(b, at + 2, 2);
                int n = b[at + 4] & 0xff;
                at += 5;
                if (at + 3 * n > crcAt) throw new FitError(CUT);
                d.numbers = new int[n];
                d.sizes = new int[n];
                d.types = new int[n];
                for (int i = 0; i < n; i++) {
                    d.numbers[i] = b[at] & 0xff;
                    d.sizes[i] = b[at + 1] & 0xff;
                    d.types[i] = b[at + 2] & 0xff;
                    if (d.sizes[i] == 0) throw new FitError(BAD_DEFINITION);
                    at += 3;
                }
                if (dev) {
                    if (at + 1 > crcAt) throw new FitError(CUT);
                    int dn = b[at++] & 0xff;
                    if (at + 3 * dn > crcAt) throw new FitError(CUT);
                    for (int i = 0; i < dn; i++) {
                        d.developerBytes += b[at + 1] & 0xff;
                        at += 3;
                    }
                    d.developerCount = dn;
                }
                defs[local] = d;
            } else {
                Definition d = defs[local];
                if (d == null) throw new FitError(UNDEFINED);
                int before = mine.size();
                at = data(b, at, crcAt, d, local, -1, mine, skipped);
                Message m = mine.get(before);
                if (m.time >= 0) last = m.time;
            }
        }
        out.addAll(mine); // only a whole file reaches the result
        return crcAt + 2;
    }

    /** Reads one data record of definition {@code d} at {@code at}; {@code time} is the compressed header's time or -1. */
    private static int data(byte[] b, int at, int end, Definition d, int local, long time, List<Message> out, int[] skipped) throws FitError {
        List<Field> fields = new ArrayList<Field>();
        for (int i = 0; i < d.numbers.length; i++) {
            if (at + d.sizes[i] > end) throw new FitError(CUT);
            byte[] raw = new byte[d.sizes[i]];
            System.arraycopy(b, at, raw, 0, raw.length);
            at += raw.length;
            fields.add(new Field(d.numbers[i], d.types[i], d.bigEndian, raw));
        }
        if (at + d.developerBytes > end) throw new FitError(CUT);
        at += d.developerBytes; // developer fields: skipped by their size
        skipped[0] += d.developerCount;
        long t = time;
        if (t < 0) {
            for (Field f : fields) {
                if (f.number == TIMESTAMP && f.raw.length == 4 && f.valid(0)) t = f.get(0) & 0xffffffffL;
            }
        }
        out.add(new Message(d.global, local, t, fields));
        return at;
    }

    /** Little endian number of {@code n} bytes at {@code at}. */
    private static int le(byte[] b, int at, int n) {
        int v = 0;
        for (int i = n - 1; i >= 0; i--) v = v << 8 | (b[at + i] & 0xff);
        return v;
    }
}
