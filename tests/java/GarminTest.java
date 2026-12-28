import app.openring.core.garmin.Crc16;
import app.openring.core.garmin.Fit;
import app.openring.core.garmin.FitTime;
import app.openring.core.rings.Forbidden;
import app.openring.core.rings.RingFamily;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;

/**
 * Garmin watches, phase 1 (issue #570): FIT's check sum ({@link Crc16}), FIT's times ({@link FitTime}) across the clock
 * changes of 2026 in Zurich and a trip to New York, the FIT decoder ({@link Fit}) on files a small writer below makes up
 * from made up values (both header sizes, both byte orders, compressed times rolling over, invalid values, developer
 * fields, a bad check sum, a cut file, an unknown message, two files in one download), and Garmin's allow list in
 * {@link Forbidden}. No real watch file and no real health value is used. Numbers that are not in docs/PROTOCOLS.md are
 * named "assumed" in the checks. Run with tests/run_tests.sh.
 */
public class GarminTest {
    static int passed, failed;

    static void check(String name, boolean ok) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    static void eq(String name, Object got, Object want) {
        boolean ok = Objects.equals(got, want);
        if (!ok) System.out.println("  got <" + got + "> want <" + want + ">");
        check(name, ok);
    }

    public static void main(String[] args) throws Exception {
        crc();
        time();
        byHand();
        fitBasics();
        fitByteOrders();
        fitCompressed();
        fitInvalid();
        fitDeveloper();
        fitBroken();
        fitMany();
        forbidden();
        link();
        System.out.println("garmin: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------ a FIT writer, for these tests only

    /** Builds FIT files from made up values. Our own code, written from the public format description. */
    static final class Writer {
        final ByteArrayOutputStream rec = new ByteArrayOutputStream();
        final Map<Integer, boolean[]> order = new HashMap<Integer, boolean[]>();
        final Map<Integer, int[][]> defs = new HashMap<Integer, int[][]>();
        final Map<Integer, Integer> devBytes = new HashMap<Integer, Integer>();

        /** A definition: fields as {number, size, type}; {@code dev} as {number, size, index} or null. */
        Writer define(int local, int global, boolean big, int[][] fields, int[][] dev) {
            rec.write(0x40 | (dev != null ? 0x20 : 0) | local);
            rec.write(0);
            rec.write(big ? 1 : 0);
            if (big) {
                rec.write(global >> 8);
                rec.write(global & 0xff);
            } else {
                rec.write(global & 0xff);
                rec.write(global >> 8);
            }
            rec.write(fields.length);
            for (int[] f : fields) {
                rec.write(f[0]);
                rec.write(f[1]);
                rec.write(f[2]);
            }
            int db = 0;
            if (dev != null) {
                rec.write(dev.length);
                for (int[] d : dev) {
                    rec.write(d[0]);
                    rec.write(d[1]);
                    rec.write(d[2]);
                    db += d[1];
                }
            }
            order.put(local, new boolean[] {big});
            defs.put(local, fields);
            devBytes.put(local, db);
            return this;
        }

        Writer define(int local, int global, boolean big, int[][] fields) {
            return define(local, global, big, fields, null);
        }

        /** A data record with one value per field (each field written as {@code size} bytes of that value). */
        Writer data(int local, long... values) {
            rec.write(local);
            body(local, values);
            return this;
        }

        /** A data record with a compressed time header (5 bit offset). */
        Writer compressed(int local, int offset, long... values) {
            rec.write(0x80 | (local & 3) << 5 | (offset & 0x1f));
            body(local, values);
            return this;
        }

        void body(int local, long[] values) {
            boolean big = order.get(local)[0];
            int[][] f = defs.get(local);
            for (int i = 0; i < f.length; i++) {
                int size = f[i][1];
                int w = Math.min(size, widthOf(f[i][2]));
                for (int k = 0; k < size; k += w) number(values[i], w, big);
            }
            for (int k = 0; k < devBytes.get(local); k++) rec.write(0x5a); // developer bytes: made up, skipped by size
        }

        void number(long v, int w, boolean big) {
            for (int k = 0; k < w; k++) {
                int shift = big ? 8 * (w - 1 - k) : 8 * k;
                rec.write((int) (v >>> shift) & 0xff);
            }
        }

        Writer raw(int... bytes) {
            for (int x : bytes) rec.write(x);
            return this;
        }

        /** The whole file with a 12 or 14 byte header and the file's check sum. */
        byte[] file(int header) {
            byte[] r = rec.toByteArray();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(header);
            o.write(0x20); // protocol 2.0
            o.write(2132 & 0xff);
            o.write(2132 >> 8); // profile 21.32
            for (int k = 0; k < 4; k++) o.write(r.length >>> (8 * k) & 0xff);
            o.write('.');
            o.write('F');
            o.write('I');
            o.write('T');
            byte[] h = o.toByteArray();
            if (header == 14) {
                int c = Crc16.of(h);
                o.write(c & 0xff);
                o.write(c >> 8);
            }
            o.write(r, 0, r.length);
            byte[] all = o.toByteArray();
            int c = Crc16.of(all);
            o.write(c & 0xff);
            o.write(c >> 8);
            return o.toByteArray();
        }
    }

    static int widthOf(int type) {
        switch (type & 0x1f) {
            case 0x03: case 0x04: case 0x0b: return 2;
            case 0x05: case 0x06: case 0x08: case 0x0c: return 4;
            case 0x09: case 0x0e: case 0x0f: case 0x10: return 8;
            default: return 1;
        }
    }

    static int[] f(int number, int size, int type) {
        return new int[] {number, size, type};
    }

    static Fit.File decode(byte[] b) {
        try {
            return Fit.decode(b);
        } catch (Fit.FitError e) {
            System.out.println("  " + e.getMessage());
            return null;
        }
    }

    static String error(byte[] b) {
        try {
            Fit.decode(b);
            return null;
        } catch (Fit.FitError e) {
            return e.getMessage();
        }
    }

    // ------------------------------------------------------------------ the check sum

    static void crc() {
        eq("CRC: the check value of \"123456789\" is 0xBB3D", Crc16.of("123456789".getBytes(StandardCharsets.US_ASCII)), 0xbb3d);
        eq("CRC: nothing gives 0", Crc16.of(new byte[0]), 0);
        byte[] b = "made up bytes for a check sum".getBytes(StandardCharsets.US_ASCII);
        int whole = Crc16.of(b);
        eq("CRC: in two parts the same as at once", Crc16.update(Crc16.update(0, b, 0, 10), b, 10, b.length - 10), whole);
        byte[] with = Arrays.copyOf(b, b.length + 2);
        with[b.length] = (byte) whole;
        with[b.length + 1] = (byte) (whole >> 8);
        eq("CRC: over the bytes and their own sum (low byte first) gives 0", Crc16.of(with), 0);
        b[3] ^= 1;
        check("CRC: one flipped bit changes it", Crc16.of(b) != whole);
    }

    // ------------------------------------------------------------------ times

    static final ZoneId ZURICH = ZoneId.of("Europe/Zurich");
    static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    static long fitAt(int y, int mo, int d, int h, int mi, ZoneId z) {
        return FitTime.fromUnix(ZonedDateTime.of(y, mo, d, h, mi, 0, 0, z).toEpochSecond());
    }

    static void time() {
        eq("time: the FIT epoch is 631065600 s after 1970", FitTime.EPOCH, 631065600L);
        eq("time: FIT 0 is 31 December 1989, 00:00 UTC", FitTime.local(0, ZoneId.of("UTC")), LocalDateTime.of(1989, 12, 31, 0, 0));
        eq("time: back and forth", FitTime.fromUnix(FitTime.unix(1_100_000_000L)), 1_100_000_000L);
        eq("time: milliseconds", FitTime.millis(1), (631065600L + 1) * 1000L);
        check("time: below 0x10000000 counts from power on, no date", !FitTime.isDate(0x0fffffffL) && FitTime.isDate(0x10000000L)
                && !FitTime.isDate(FitTime.INVALID));

        // the night into 29 March 2026: 23:00 CET to 07:00 CEST is 7 hours, not 8
        long bed = fitAt(2026, 3, 28, 23, 0, ZURICH), up = fitAt(2026, 3, 29, 7, 0, ZURICH);
        eq("time: the night into 29 March 2026 is 7 hours long", up - bed, 7 * 3600L);
        eq("time: it ends at 07:00 on the Zurich clock", FitTime.local(up, ZURICH), LocalDateTime.of(2026, 3, 29, 7, 0));
        eq("time: the watch's offset before the change is +1 h", FitTime.offset(bed, bed + 3600), 3600L);
        eq("time: and after it +2 h, read from the local time beside the UTC one", FitTime.offset(up, up + 7200),
                (long) ZURICH.getRules().getOffset(java.time.Instant.ofEpochSecond(FitTime.unix(up))).getTotalSeconds());
        // the night into 25 October 2026: 23:00 CEST to 07:00 CET is 9 hours
        long bed2 = fitAt(2026, 10, 24, 23, 0, ZURICH), up2 = fitAt(2026, 10, 25, 7, 0, ZURICH);
        eq("time: the night into 25 October 2026 is 9 hours long", up2 - bed2, 9 * 3600L);
        eq("time: the 02:30 that comes twice: the first is 00:30 UTC", FitTime.local(fitAt(2026, 10, 25, 0, 30, ZoneId.of("UTC")), ZURICH),
                LocalDateTime.of(2026, 10, 25, 2, 30));
        eq("time: and the second 01:30 UTC", FitTime.local(fitAt(2026, 10, 25, 1, 30, ZoneId.of("UTC")), ZURICH), LocalDateTime.of(2026, 10, 25, 2, 30));
        // a trip to New York: the same moment on two clocks, the day follows the zone of the place
        long late = fitAt(2026, 7, 10, 22, 30, NEW_YORK);
        eq("time: 22:30 in New York is 04:30 the next morning in Zurich", FitTime.local(late, ZURICH), LocalDateTime.of(2026, 7, 11, 4, 30));
        eq("time: its day in New York", FitTime.day(late, NEW_YORK), LocalDate.of(2026, 7, 10));
        eq("time: its day in Zurich", FitTime.day(late, ZURICH), LocalDate.of(2026, 7, 11));
        eq("time: the watch's offset in New York in summer is -4 h", FitTime.offset(late, late - 4 * 3600), -4 * 3600L);
    }

    // ------------------------------------------------------------------ the decoder

    /** A made up monitoring like message: number 55 (assumed as monitoring), timestamp, steps (uint32), heart rate (uint8). */
    static final int MON = 55;

    static Writer simple(boolean big) {
        long t = fitAt(2026, 6, 1, 8, 0, ZoneId.of("UTC"));
        return new Writer()
                .define(0, 0, big, new int[][] {f(0, 1, Fit.ENUM), f(4, 4, Fit.UINT32)}) // file id: type, time created
                .data(0, 32, t)
                .define(1, MON, big, new int[][] {f(Fit.TIMESTAMP, 4, Fit.UINT32), f(3, 4, Fit.UINT32), f(27, 1, Fit.UINT8), f(5, 2, Fit.SINT16)})
                .data(1, t, 1234, 61, -5)
                .data(1, t + 60, 1300, 64, 300);
    }

    /**
     * An outside anchor, not made by the writer above: a 14 byte header and one file id message typed out byte by byte,
     * with the header's and the file's check sums worked out beforehand by the nibble table form of the FIT description
     * (0x62F8 and 0x2F54).
     */
    static final int[] BY_HAND = {
        0x0e, 0x20, 0x54, 0x08, 0x0b, 0x00, 0x00, 0x00, '.', 'F', 'I', 'T', 0xf8, 0x62, // header: 14 bytes, protocol 2.0, profile 21.32, 11 bytes of records
        0x40, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, // definition: local 0, little endian, message 0 (file id), one field: 0, 1 byte, enum
        0x00, 0x04, // data: local 0, file type 4
        0x54, 0x2f}; // the file's check sum

    static void byHand() {
        byte[] b = new byte[BY_HAND.length];
        for (int i = 0; i < b.length; i++) b[i] = (byte) BY_HAND[i];
        eq("by hand: the header's check sum", Crc16.update(0, b, 0, 12), 0x62f8);
        eq("by hand: the file's check sum", Crc16.update(0, b, 0, b.length - 2), 0x2f54);
        Fit.File f = decode(b);
        check("by hand: read", f != null && f.messages.size() == 1 && f.messages.get(0).global == 0 && f.messages.get(0).value(0) == 4L
                && f.protocol == 0x20 && f.profile == 2132);
        // the same with the field's base type written without its 0x80 bit: uint16 as 0x04 instead of 0x84
        Fit.File t = decode(new Writer().define(0, 1, false, new int[][] {f(1, 2, 0x04), f(2, 2, 0x03), f(3, 2, 0x0b)}).raw(0, 0xff, 0xff, 0xfe, 0xff, 0, 0).file(12));
        check("base type without its 0x80 bit: still a uint16, a sint16 and a uint16z", t != null && !t.messages.get(0).field(1).valid(0)
                && t.messages.get(0).field(2).get(0) == -2 && !t.messages.get(0).field(3).valid(0));
    }

    static void fitBasics() {
        for (int header : new int[] {12, 14}) {
            Fit.File file = decode(simple(false).file(header));
            check("FIT " + header + " byte header: read", file != null);
            if (file == null) continue;
            eq("FIT " + header + ": the versions", file.protocol + " " + file.profile, 0x20 + " " + 2132);
            eq("FIT " + header + ": three data messages", file.messages.size(), 3);
            List<Fit.Message> mon = file.all(MON);
            eq("FIT " + header + ": steps", mon.get(0).value(3), 1234L);
            eq("FIT " + header + ": heart rate", mon.get(1).value(27), 64L);
            eq("FIT " + header + ": a negative sint16", mon.get(0).value(5), -5L);
            eq("FIT " + header + ": the time from the timestamp field", mon.get(1).time, fitAt(2026, 6, 1, 8, 1, ZoneId.of("UTC")));
            eq("FIT " + header + ": the time of a message without timestamp is -1", file.messages.get(0).time, -1L);
            check("FIT " + header + ": a missing field is null", mon.get(0).value(99) == null && mon.get(0).field(99) == null);
        }
        // a 14 byte header whose own check sum is 0 means "not computed" and still reads
        byte[] b = simple(false).file(14);
        b[12] = 0;
        b[13] = 0;
        fixCrc(b);
        check("FIT: a header check sum of 0 is not checked", decode(b) != null);
        // strings and arrays
        Fit.File s = decode(new Writer().define(2, 9999, false, new int[][] {f(1, 8, Fit.STRING), f(2, 6, Fit.UINT16)})
                .raw(2, 'R', 'u', 'n', 0, 0, 0, 0, 0, 1, 0, 2, 0, 0xff, 0xff).file(12));
        check("FIT: a string and an array read", s != null);
        if (s != null) {
            Fit.Message m = s.messages.get(0);
            eq("FIT: an unknown message number is kept with its number", m.global, 9999);
            eq("FIT: the text up to its 0 byte", m.field(1).text(), "Run");
            eq("FIT: an array of three uint16", m.field(2).count(), 3);
            check("FIT: its values, the last one invalid", m.field(2).get(0) == 1 && m.field(2).get(1) == 2 && !m.field(2).valid(2) && m.field(2).valid(0));
        }
        // floats
        Fit.File fl = decode(new Writer().define(0, 1000, false, new int[][] {f(1, 4, Fit.FLOAT32), f(2, 8, Fit.FLOAT64)})
                .data(0, Float.floatToIntBits(36.5f), Double.doubleToLongBits(-1.25)).file(12));
        check("FIT: floats", fl != null && fl.messages.get(0).field(1).real(0) == 36.5 && fl.messages.get(0).field(2).real(0) == -1.25);
        // a size that is no multiple of its type is read as bytes; the stored bytes come back as a copy; a whole number as real
        Fit.File odd = decode(new Writer().define(0, 1001, false, new int[][] {f(1, 3, Fit.UINT16), f(2, 2, Fit.UINT16)}).raw(0, 9, 8, 7, 0x34, 0x12).file(12));
        check("FIT: an odd size reads as one value of bytes", odd != null && odd.messages.get(0).field(1).count() == 1 && odd.messages.get(0).field(1).get(0) == 9
                && odd.messages.get(0).field(1).valid(0));
        if (odd != null) {
            byte[] copy = odd.messages.get(0).field(2).bytes();
            copy[0] = 0;
            check("FIT: the stored bytes come back as a copy", odd.messages.get(0).field(2).get(0) == 0x1234 && odd.messages.get(0).field(2).real(0) == 0x1234
                    && odd.messages.get(0).field(2).width() == 2);
        }
        // a local type defined again replaces the old definition
        Fit.File re = decode(new Writer().define(0, 100, false, new int[][] {f(1, 1, Fit.UINT8)}).data(0, 7)
                .define(0, 200, false, new int[][] {f(1, 2, Fit.UINT16)}).data(0, 700).file(12));
        check("FIT: a local type defined again", re != null && re.messages.get(0).global == 100 && re.messages.get(1).global == 200
                && re.messages.get(1).value(1) == 700L);
    }

    /** Puts the right file check sum on {@code b} after a test changed it. */
    static void fixCrc(byte[] b) {
        int c = Crc16.update(0, b, 0, b.length - 2);
        b[b.length - 2] = (byte) c;
        b[b.length - 1] = (byte) (c >> 8);
    }

    static void fitByteOrders() {
        Fit.File little = decode(simple(false).file(14)), big = decode(simple(true).file(14));
        check("FIT: big endian reads", big != null && little != null);
        if (big == null || little == null) return;
        for (int i = 0; i < 3; i++) {
            Fit.Message a = little.messages.get(i), b = big.messages.get(i);
            check("FIT: both byte orders give the same message " + i, a.global == b.global && a.time == b.time && a.fields.size() == b.fields.size());
            for (Fit.Field fa : a.fields) eq("FIT: field " + fa.number + " of message " + i + " in both byte orders", b.value(fa.number), a.value(fa.number));
        }
        check("FIT: the field knows its byte order", big.messages.get(1).field(3).bigEndian && !little.messages.get(1).field(3).bigEndian);
        eq("FIT: big endian sint16 300", big.messages.get(2).value(5), 300L);
    }

    static void fitCompressed() {
        // a full time ending in ...11101 (offset 29), then short times 30, 31, then 2 (rolled over), then 5
        long t = (fitAt(2026, 6, 1, 8, 0, ZoneId.of("UTC")) & ~0x1fL) + 29;
        Writer w = new Writer().define(0, MON, false, new int[][] {f(Fit.TIMESTAMP, 4, Fit.UINT32), f(27, 1, Fit.UINT8)}).data(0, t, 60)
                .define(1, MON, false, new int[][] {f(27, 1, Fit.UINT8)})
                .compressed(1, 30, 61).compressed(1, 31, 62).compressed(1, 2, 63).compressed(1, 5, 64);
        Fit.File file = decode(w.file(12));
        check("FIT: compressed times read", file != null);
        if (file == null) return;
        long[] want = {t, t + 1, t + 2, t + 5, t + 8};
        for (int i = 0; i < want.length; i++) eq("FIT: compressed time " + i + " (rolls over after 31)", file.messages.get(i).time, want[i]);
        eq("FIT: the value beside a compressed time", file.messages.get(3).value(27), 63L);
        // a full time after short ones becomes the new base
        Writer w2 = new Writer().define(0, MON, false, new int[][] {f(Fit.TIMESTAMP, 4, Fit.UINT32)}).data(0, t)
                .define(1, MON, false, new int[][] {f(27, 1, Fit.UINT8)}).compressed(1, 30, 1)
                .data(0, t + 1000).compressed(1, (int) ((t + 1003) & 0x1f), 2);
        Fit.File f2 = decode(w2.file(12));
        check("FIT: a new full time is the base of the next short one", f2 != null && f2.messages.get(3).time == t + 1003);
        // a short time before any full time
        eq("FIT: a short time first is an error", error(new Writer().define(1, MON, false, new int[][] {f(27, 1, Fit.UINT8)}).compressed(1, 3, 1).file(12)),
                Fit.NO_TIME);
    }

    static void fitInvalid() {
        Writer w = new Writer().define(0, MON, false, new int[][] {f(1, 1, Fit.UINT8), f(2, 2, Fit.UINT16), f(3, 4, Fit.UINT32), f(4, 1, Fit.SINT8),
            f(5, 2, Fit.SINT16), f(6, 4, Fit.SINT32), f(7, 1, Fit.UINT8Z), f(8, 2, Fit.UINT16Z), f(9, 4, Fit.UINT32Z), f(10, 1, Fit.ENUM),
            f(11, 4, Fit.FLOAT32), f(12, 8, Fit.SINT64), f(13, 8, Fit.UINT64), f(14, 8, Fit.UINT64Z), f(15, 2, Fit.BYTE), f(16, 4, Fit.STRING),
            f(17, 8, Fit.FLOAT64)});
        w.data(0, 0xff, 0xffff, 0xffffffffL, 0x7f, 0x7fff, 0x7fffffffL, 0, 0, 0, 0xff, 0xffffffffL, Long.MAX_VALUE, -1L, 0, 0xff, 0, -1L);
        w.data(0, 0xfe, 0xfffe, 0xfffffffeL, -128, -32768, Integer.MIN_VALUE, 1, 1, 1, 3, Float.floatToIntBits(1f), Long.MIN_VALUE, 5, 6, 0x12, 'a',
                Double.doubleToLongBits(2.0));
        Fit.File file = decode(w.file(12));
        check("FIT: invalid values read", file != null);
        if (file == null) return;
        Fit.Message bad = file.messages.get(0), good = file.messages.get(1);
        for (int n = 1; n <= 17; n++) {
            check("FIT: field " + n + " holds its type's invalid value", !bad.field(n).valid(0) && bad.value(n) == null);
            check("FIT: field " + n + " holds a valid value", good.field(n).valid(0));
        }
        eq("FIT: the largest valid uint8", good.value(1), 0xfeL);
        eq("FIT: the largest valid uint32", good.value(3), 0xfffffffeL);
        eq("FIT: the smallest sint8", good.value(4), -128L);
        eq("FIT: the smallest sint32", good.value(6), (long) Integer.MIN_VALUE);
    }

    static void fitDeveloper() {
        long t = fitAt(2026, 6, 1, 8, 0, ZoneId.of("UTC"));
        Writer w = new Writer().define(0, MON, false, new int[][] {f(Fit.TIMESTAMP, 4, Fit.UINT32), f(27, 1, Fit.UINT8)}, new int[][] {{0, 3, 0}, {1, 2, 0}})
                .data(0, t, 70).data(0, t + 60, 71)
                .define(1, MON, true, new int[][] {f(27, 1, Fit.UINT8)}, new int[][] {{0, 5, 1}}).data(1, 72);
        Fit.File file = decode(w.file(14));
        check("FIT: developer fields are skipped by their size", file != null && file.messages.size() == 3 && file.messages.get(1).value(27) == 71L
                && file.messages.get(2).value(27) == 72L && file.messages.get(1).time == t + 60);
        check("FIT: nothing of a developer field is kept, only how many were skipped", file != null && file.developerFieldsSkipped == 5
                && file.messages.get(0).fields.size() == 2);
    }

    static void fitBroken() {
        byte[] good = simple(false).file(14);
        check("FIT: the made up file reads", decode(good) != null);
        byte[] flipped = good.clone();
        flipped[20] ^= 0x04;
        eq("FIT: one changed byte is a bad check sum", error(flipped), Fit.BAD_CRC);
        byte[] header = good.clone();
        header[2] ^= 1;
        fixCrc(header);
        eq("FIT: a changed header with its own check sum", error(header), Fit.BAD_HEADER_CRC);
        for (int cut = 0; cut < good.length; cut++) {
            String e = error(Arrays.copyOf(good, cut));
            check("FIT: cut at byte " + cut + " is an error, never a half file", e != null);
            if (cut >= 14 && e != null) eq("FIT: cut at byte " + cut + " says it is cut off", e, Fit.CUT);
        }
        byte[] notFit = good.clone();
        notFit[9] = 'X';
        eq("FIT: no .FIT in the header", error(notFit), Fit.NOT_FIT);
        byte[] size13 = good.clone();
        size13[0] = 13;
        eq("FIT: a header of 13 bytes", error(size13), Fit.NOT_FIT);
        eq("FIT: nothing at all", error(new byte[0]), Fit.CUT);
        eq("FIT: null", error(null), Fit.CUT);
        // a data record of a local type never defined, with a right check sum
        eq("FIT: an undefined local type", error(new Writer().raw(3, 1, 2).file(12)), Fit.UNDEFINED);
        // a definition with an architecture byte other than 0 or 1
        eq("FIT: a wrong architecture", error(new Writer().raw(0x40, 0, 2, 0, 0, 0).file(12)), Fit.BAD_DEFINITION);
        // a field of size 0
        eq("FIT: a field of size 0", error(new Writer().raw(0x40, 0, 0, 0, 0, 1, 3, 0, 2).file(12)), Fit.BAD_DEFINITION);
        // a record that runs past the end of the records (the header's size is right, the record is not whole)
        Writer half = new Writer().define(0, MON, false, new int[][] {f(3, 4, Fit.UINT32)}).raw(0, 1, 2);
        eq("FIT: a record cut inside the file", error(half.file(12)), Fit.CUT);
        // a data size in the header larger than the file
        byte[] longer = good.clone();
        longer[4] = (byte) 0xff;
        longer[5] = (byte) 0xff;
        byte[] hd = Arrays.copyOf(longer, 12);
        int hc = Crc16.of(hd);
        longer[12] = (byte) hc;
        longer[13] = (byte) (hc >> 8);
        eq("FIT: a data size beyond the end", error(longer), Fit.CUT);
        // a good file followed by a broken one: the whole download is refused, nothing of the first comes back
        byte[] both = Arrays.copyOf(good, good.length + flipped.length);
        System.arraycopy(flipped, 0, both, good.length, flipped.length);
        eq("FIT: a good file then a damaged one is refused as a whole", error(both), Fit.BAD_CRC);
    }

    static void fitMany() {
        byte[] a = simple(false).file(12), b = simple(true).file(14);
        byte[] both = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, both, a.length, b.length);
        Fit.File file = decode(both);
        check("FIT: two files in one download", file != null && file.messages.size() == 6 && file.all(MON).size() == 4);
        // each file has its own definitions: a data record in the second file may not use the first one's
        byte[] c = new Writer().raw(1, 5).file(12);
        byte[] mixed = Arrays.copyOf(a, a.length + c.length);
        System.arraycopy(c, 0, mixed, a.length, c.length);
        eq("FIT: definitions do not carry over to the next file", error(mixed), Fit.UNDEFINED);
    }

    // ------------------------------------------------------------------ never send

    /** A GFDI message: length (with itself and the CRC), type, data, CRC, little endian (assumed). */
    static byte[] gfdi(int type, int... data) {
        int n = 6 + data.length;
        byte[] b = new byte[n];
        b[0] = (byte) n;
        b[1] = (byte) (n >> 8);
        b[2] = (byte) type;
        b[3] = (byte) (type >> 8);
        for (int i = 0; i < data.length; i++) b[4 + i] = (byte) data[i];
        int c = Crc16.update(0, b, 0, n - 2);
        b[n - 2] = (byte) c;
        b[n - 1] = (byte) (c >> 8);
        return b;
    }

    static byte[] answer(int answered, int status) {
        return gfdi(Forbidden.GARMIN_RESPONSE, answered & 0xff, answered >> 8, status);
    }

    static boolean ok(byte[] b) {
        return Forbidden.allowed(RingFamily.GARMIN, b);
    }

    static void forbidden() {
        check("Garmin: the directory filter passes (5007, PROTOCOLS.md)", ok(gfdi(5007, 3, 0)));
        check("Garmin: a download passes (5002, assumed)", ok(gfdi(5002, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)));
        for (int a : new int[] {5024, 5052, 5004, 5037, 5050}) {
            check("Garmin: the answer to " + a + " passes (assumed number)", ok(answer(a, 0)));
            check("Garmin: a nak or not supported to " + a + " passes", ok(answer(a, 1)) && ok(answer(a, 2)));
        }
        check("Garmin: an answer with an unknown status is refused", !ok(answer(5024, 3)));
        check("Garmin: an answer to an answer is refused (answers are not answered)", !ok(answer(5000, 0)));
        check("Garmin: an answer without its type and status is refused", !ok(gfdi(5000, 0xa0)));
        // set file flags: refused always, ERASE named
        for (int flags = 0; flags < 256; flags++) {
            String why = Forbidden.reason(RingFamily.GARMIN, gfdi(5008, 1, 0, flags));
            check("Garmin: set file flags " + flags + " is refused", why != null);
            if ((flags & Forbidden.GARMIN_ERASE) != 0) eq("Garmin: ERASE in set file flags is named, flags " + flags, why, "Garmin ERASE in set file flags (0x20)");
        }
        eq("Garmin: the file flags of PROTOCOLS.md", Forbidden.GARMIN_ARCHIVE + " " + Forbidden.GARMIN_ERASE + " " + Forbidden.GARMIN_WRITE + " "
                + Forbidden.GARMIN_READ, "16 32 64 128");
        eq("Garmin: set file flags without ERASE says why", Forbidden.reason(RingFamily.GARMIN, gfdi(5008, 1, 0, 0x10)),
                "Garmin set file flags: files on the watch stay untouched");
        // every other type is refused: the whole range of 16 bit types
        Set<Integer> allowed = new HashSet<Integer>(Arrays.asList(5000, 5002, 5007));
        int through = 0;
        for (int type = 0; type < 0x10000; type++) {
            if (allowed.contains(type)) continue;
            if (ok(gfdi(type, 0x98, 0x13, 0, 0, 0, 0, 0, 0))) through++;
        }
        eq("Garmin: no message outside the allow list gets through (all 65533 other types)", through, 0);
        // the messages named in the plan: delete, upload (firmware), create file, system event (reset), settings, protobuf
        for (int t : new int[] {5003, 5005, 5030, 5026, 5043, 5101}) check("Garmin: message " + t + " is refused (assumed number)", !ok(gfdi(t, 0, 0, 0, 0)));
        // framing: only one whole message
        byte[] wrongLength = gfdi(5007, 3, 0);
        wrongLength[0]++;
        check("Garmin: a wrong length is refused", !ok(wrongLength));
        check("Garmin: too short, empty, nothing", !ok(new byte[] {6, 0, (byte) 0x8f, 0x13}) && !ok(new byte[0]) && !ok(null));
        check("Garmin: the short form of a type is refused", !ok(gfdi(0x8000 | 7, 3, 0)));
        check("Garmin: a QRing reset shaped packet is refused", !ok(RingsTest.qring(0xff)) && !ok(RingsTest.qring(0x03)));
    }

    /** A Multi Link handle 0 message: handle 0, kind, an 8 byte client id, a 2 byte service (layout assumed). */
    static byte[] ml(int kind, int service) {
        byte[] b = new byte[12];
        b[1] = (byte) kind;
        for (int i = 2; i < 10; i++) b[i] = (byte) (0x10 + i);
        b[10] = (byte) service;
        b[11] = (byte) (service >> 8);
        return b;
    }

    static void link() {
        check("Garmin link: registering REGISTRATION passes (4, assumed)", Forbidden.garminLink(ml(0, 4)) == null);
        check("Garmin link: registering GFDI passes (1, PROTOCOLS.md)", Forbidden.garminLink(ml(0, 1)) == null);
        check("Garmin link: closing GFDI passes", Forbidden.garminLink(ml(2, 1)) == null);
        check("Garmin link: close all passes", Forbidden.garminLink(Arrays.copyOf(ml(5, 0), 10)) == null);
        check("Garmin link: Garmin's authentication (14) is never registered", Forbidden.garminLink(ml(0, 14)) != null);
        int through = 0;
        for (int s = 0; s < 0x10000; s++) if (s != 1 && s != 4 && Forbidden.garminLink(ml(0, s)) == null) through++;
        eq("Garmin link: no other service is registered", through, 0);
        for (int k = 0; k < 256; k++) {
            if (k == 0 || k == 2 || k == 5) continue;
            check("Garmin link: kind " + k + " is refused", Forbidden.garminLink(ml(k, 1)) != null);
        }
        byte[] other = ml(0, 1);
        other[0] = 1;
        check("Garmin link: only handle 0", Forbidden.garminLink(other) != null);
        check("Garmin link: nothing, too short", Forbidden.garminLink(null) != null && Forbidden.garminLink(new byte[] {0}) != null
                && Forbidden.garminLink(Arrays.copyOf(ml(0, 1), 11)) != null && Forbidden.garminLink(ml(5, 0)) != null);
    }
}
