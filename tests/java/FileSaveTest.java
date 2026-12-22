import app.openring.core.DripCsv;
import app.openring.core.FileSave;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Saving a backup over a file the person picked (issue #360, {@code core/FileSave.Picked}) against a stand in for the app
 * that holds the file, on a real file on disk: its plain "w" may leave the old file's end (as Android allows), "rwt" and
 * "wt" cut it. A smaller backup over a larger file reads back byte for byte, a provider that only knows "w" and leaves old
 * bytes makes the save fail and removes the file (never a file that looks like a good backup), a file that cannot be
 * opened stays as it was, and an out of memory error fails the save instead of closing the app. Also reading a picked drip
 * file at most {@link DripCsv#MAX_BYTES} (issue #433). Run with tests/run_tests.sh.
 */
public class FileSaveTest {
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
        File dir = Files.createTempDirectory("openring360").toFile();
        try {
            oldWay(dir);
            cutFirst(dir);
            onlyW(dir);
            notOpened(dir);
            outOfMemory(dir);
            sources();
        } finally {
            for (File f : dir.listFiles()) f.delete();
            dir.delete();
        }
        dripRead();
        System.out.println("file save: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    /** The app holding the picked file, as Android's document providers may behave. */
    static class Provider extends FileSave.Picked {
        final File file;
        /** Modes it refuses (an exception, as Android's FileNotFoundException or IllegalArgumentException). */
        final Set<String> refuses = new HashSet<String>();
        /** Its "w" cuts the file (most do); false: it writes from the start and leaves the old end. */
        boolean wCuts;
        /** It reports the file's size. */
        boolean hasSize = true;
        final List<String> tried = new ArrayList<String>();
        int deletes;

        Provider(File file) {
            this.file = file;
        }

        @Override
        protected OutputStream open(String mode) throws Exception {
            tried.add(mode);
            if (refuses.contains(mode)) throw new IllegalArgumentException("Bad mode: " + mode);
            if (mode.endsWith("t") || wCuts) return new FileOutputStream(file);
            // writes from the start without cutting: the old file's end stays
            final RandomAccessFile raf = new RandomAccessFile(file, "rw");
            return new OutputStream() {
                @Override
                public void write(int b) throws IOException {
                    raf.write(b);
                }

                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    raf.write(b, off, len);
                }

                @Override
                public void close() throws IOException {
                    raf.close();
                }
            };
        }

        @Override
        protected long size() {
            return hasSize && file.exists() ? file.length() : -1;
        }

        @Override
        public boolean delete() {
            deletes++;
            return file.delete();
        }
    }

    /** A zip with {@code entries} entries of random bytes (a backup's shape: its table of contents at the end). */
    static byte[] zip(String prefix, int entries, int size, long seed) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        ZipOutputStream z = new ZipOutputStream(bo);
        Random r = new Random(seed);
        for (int i = 0; i < entries; i++) {
            z.putNextEntry(new ZipEntry(prefix + i));
            byte[] b = new byte[size];
            r.nextBytes(b);
            z.write(b);
            z.closeEntry();
        }
        z.close();
        return bo.toByteArray();
    }

    static FileSave.Body body(final byte[] content) {
        return new FileSave.Body() {
            @Override
            public void write(OutputStream os) throws IOException {
                for (int i = 0; i < content.length; i += 8192) os.write(content, i, Math.min(8192, content.length - i));
            }
        };
    }

    static File oldFile(File dir, String name, byte[] content) throws IOException {
        File f = new File(dir, name);
        Files.write(f.toPath(), content);
        return f;
    }

    static List<String> names(File f) throws IOException {
        List<String> out = new ArrayList<String>();
        ZipFile z = new ZipFile(f);
        try {
            for (Enumeration<? extends ZipEntry> e = z.entries(); e.hasMoreElements();) out.add(e.nextElement().getName());
        } finally {
            z.close();
        }
        return out;
    }

    static byte[] bytes(File f) throws IOException {
        return Files.readAllBytes(f.toPath());
    }

    /** The bug: the old code opened with "w" only, and a provider whose "w" does not cut keeps the old file's end. */
    static void oldWay(File dir) throws Exception {
        byte[] big = zip("old", 6, 50000, 1), small = zip("new", 2, 50000, 2);
        final File f = oldFile(dir, "old-way.zip", big);
        final Provider p = new Provider(f);
        FileSave.Outcome o = FileSave.save(new FileSave.Target() {
            @Override
            public OutputStream open() throws Exception {
                return p.open("w");
            }

            @Override
            public boolean delete() {
                return p.delete();
            }
        }, body(small));
        check("#360 the bug: the old way (mode w only) says saved but the file keeps the old file's end", o.ok() && f.length() == big.length && big.length > small.length
                && !Arrays.equals(bytes(f), small));
    }

    /** A smaller backup over a larger file with a mode that cuts: the file is exactly the new backup. */
    static void cutFirst(File dir) throws Exception {
        byte[] big = zip("old", 6, 50000, 3), small = zip("new", 2, 50000, 4);
        File f = oldFile(dir, "cut.zip", big);
        Provider p = new Provider(f);
        FileSave.Outcome o = FileSave.save(p, body(small));
        check("#360 rwt first: saved, the file is the new backup byte for byte", o.ok() && "rwt".equals(p.mode) && Arrays.equals(bytes(f), small)
                && o.bytes == small.length && p.tried.equals(Arrays.asList("rwt")) && p.refused.length() == 0);
        eq("#360 rwt first: the zip lists exactly the new entries", names(f), Arrays.asList("new0", "new1"));
        check("#360 rwt first: the size is not asked (a cloud app may report the old one for a moment)", o.sizeAfter == -1 && p.deletes == 0);

        f = oldFile(dir, "cut-wt.zip", big);
        p = new Provider(f);
        p.refuses.add("rwt");
        o = FileSave.save(p, body(small));
        check("#360 rwt refused, wt used: the file is the new backup byte for byte", o.ok() && "wt".equals(p.mode) && Arrays.equals(bytes(f), small)
                && p.tried.equals(Arrays.asList("rwt", "wt")) && p.refused.toString().equals("rwt: IllegalArgumentException"));
        eq("#360 wt: the zip lists exactly the new entries", names(f), Arrays.asList("new0", "new1"));

        // a new, empty file from the picker: the same
        f = new File(dir, "new.zip");
        f.createNewFile();
        p = new Provider(f);
        o = FileSave.save(p, body(small));
        check("#360 a new file: saved, the new backup byte for byte", o.ok() && Arrays.equals(bytes(f), small));
        // a larger backup over a smaller file, and the same size: also exact
        byte[] bigger = zip("more", 8, 50000, 5);
        o = FileSave.save(new Provider(f), body(bigger));
        check("#360 a larger backup over a smaller one: exact", o.ok() && Arrays.equals(bytes(f), bigger));
        byte[] same = zip("same", 8, 50000, 6);
        o = FileSave.save(new Provider(f), body(same));
        check("#360 a backup of the same size: exact", o.ok() && same.length == bigger.length && Arrays.equals(bytes(f), same));
    }

    /** A provider that refuses both cutting modes. */
    static void onlyW(File dir) throws Exception {
        byte[] big = zip("old", 6, 50000, 7), small = zip("new", 2, 50000, 8);
        File f = oldFile(dir, "only-w.zip", big);
        Provider p = new Provider(f);
        p.refuses.addAll(Arrays.asList("rwt", "wt"));
        FileSave.Outcome o = FileSave.save(p, body(small));
        check("#360 only w, old bytes stay: the save fails and the file is removed, nothing looks like a good backup", !o.ok() && "w".equals(p.mode)
                && o.removed && !o.leftOver && !f.exists() && o.sizeAfter == big.length && o.error.getMessage().contains("the old file's end stayed"));
        check("#360 only w: the screen gets the usual failed sentence (the file is gone, nothing to delete)", o.removeError == null);

        f = oldFile(dir, "only-w-kept.zip", big);
        p = new Provider(f);
        p.refuses.addAll(Arrays.asList("rwt", "wt"));
        p.wCuts = true;
        o = FileSave.save(p, body(small));
        check("#360 only w, but it cuts: saved and exact, checked by its size", o.ok() && "w".equals(p.mode) && o.sizeAfter == small.length && Arrays.equals(bytes(f), small)
                && p.deletes == 0);

        // only w and no size: cannot be checked (the caller logs it), the save is kept as before
        f = oldFile(dir, "only-w-nosize.zip", big);
        p = new Provider(f);
        p.refuses.addAll(Arrays.asList("rwt", "wt"));
        p.wCuts = true;
        p.hasSize = false;
        o = FileSave.save(p, body(small));
        check("#360 only w, no size reported: kept as before, marked not checked", o.ok() && o.sizeAfter == -1 && Arrays.equals(bytes(f), small));

        // the file cannot be removed after the old bytes were found: called incomplete
        f = oldFile(dir, "only-w-stays.zip", big);
        final File ff = f;
        p = new Provider(f) {
            @Override
            public boolean delete() {
                deletes++;
                return false;
            }
        };
        p.refuses.addAll(Arrays.asList("rwt", "wt"));
        o = FileSave.save(p, body(small));
        check("#360 only w, old bytes stay and the file cannot be removed: failed and called incomplete", !o.ok() && o.leftOver && !o.removed && ff.exists());
    }

    /** Every mode refused: nothing was written and nothing removed; the picked file stays as it was. */
    static void notOpened(File dir) throws Exception {
        byte[] big = zip("old", 3, 50000, 9);
        File f = oldFile(dir, "refused.zip", big);
        Provider p = new Provider(f);
        p.refuses.addAll(Arrays.asList(FileSave.Picked.MODES));
        FileSave.Outcome o = FileSave.save(p, body(zip("new", 1, 1000, 10)));
        check("#360 every mode refused: failed, not opened, the picked file untouched", !o.ok() && !o.opened && !o.removed && !o.leftOver && p.deletes == 0
                && Arrays.equals(bytes(f), big) && p.mode == null && p.tried.equals(Arrays.asList("rwt", "wt", "w")));
        check("#360 every mode refused: the last refusal is the error, the others are in the log line", o.error.getMessage().equals("Bad mode: w")
                && p.refused.toString().equals("rwt: IllegalArgumentException; wt: IllegalArgumentException; w: IllegalArgumentException"));
        p = new Provider(f) {
            @Override
            protected OutputStream open(String mode) {
                tried.add(mode);
                return null;
            }
        };
        o = FileSave.save(p, body(big));
        check("#360 no stream for any mode: failed, not opened, untouched", !o.ok() && !o.opened && p.deletes == 0 && Arrays.equals(bytes(f), big));
        o = FileSave.save(new Provider(f), body(big));
        check("#360 opened: marked so", o.ok() && o.opened);
    }

    /** An Error (out of memory) while writing: the file is removed and the save fails, nothing is thrown on. */
    static void outOfMemory(File dir) throws Exception {
        byte[] big = zip("old", 3, 50000, 11);
        File f = oldFile(dir, "oom.zip", big);
        Provider p = new Provider(f);
        Throwable thrown = null;
        FileSave.Outcome o = null;
        try {
            o = FileSave.save(p, new FileSave.Body() {
                @Override
                public void write(OutputStream os) throws IOException {
                    os.write(new byte[5000]);
                    throw new OutOfMemoryError("test");
                }
            });
        } catch (Throwable t) {
            thrown = t;
        }
        check("#360 out of memory: no crash, a failed save, the started file removed", thrown == null && o != null && !o.ok() && o.fatal && o.removed && !f.exists()
                && o.error.getCause() instanceof OutOfMemoryError);
        // an Error when the file is closed: the same
        f = oldFile(dir, "oom-close.zip", big);
        final File fc = f;
        o = FileSave.save(new FileSave.Target() {
            @Override
            public OutputStream open() {
                return new ByteArrayOutputStream() {
                    @Override
                    public void close() {
                        throw new OutOfMemoryError("at close");
                    }
                };
            }

            @Override
            public boolean delete() {
                return fc.delete();
            }
        }, body(big));
        check("#360 an Error at close: a failed save, the file removed", !o.ok() && o.fatal && o.removed && !f.exists());
    }

    static String read(String path) throws IOException {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }

    static void sources() throws IOException {
        String s = read("app/src/main/java/app/openring/ui/SettingsActivity.java");
        check("#360 Settings opens the picked file through FileSave.Picked with the mode it is given", s.contains("new app.openring.core.FileSave.Picked()")
                && s.contains("openOutputStream(uri, mode)") && !s.contains("openOutputStream(uri)"));
        check("#360 a file that was not opened: only the picker's empty file goes", s.contains("if (!o.opened) removeIfEmpty();"));
        check("#360 the mode is logged", s.contains("file opened with mode "));
        String d = read("app/src/main/java/app/openring/ui/DripImportActivity.java");
        check("#433 drip import reads through DripCsv.read and catches out of memory", d.contains("return DripCsv.read(in);") && d.contains("catch (OutOfMemoryError e)")
                && !d.contains("MAX_BYTES = 32"));
    }

    /** Reading a picked drip file (issue #433). */
    static void dripRead() throws Exception {
        eq("#433 the limit is 8 MB", DripCsv.MAX_BYTES, 8 * 1024 * 1024);
        String csv = "\uFEFFdate,bleeding.value,note.value\n2026-01-02,2,Grüße\n";
        byte[] b = csv.getBytes(StandardCharsets.UTF_8);
        eq("#433 UTF-8 with umlauts and a byte order mark read whole (parse drops the mark)", DripCsv.read(new ByteArrayInputStream(b)), csv);
        eq("#433 an empty file is empty text (parse says so)", DripCsv.read(new ByteArrayInputStream(new byte[0])), "");
        // exactly at the limit, and one byte over, with a stream that hands out odd pieces
        byte[] at = new byte[DripCsv.MAX_BYTES];
        Arrays.fill(at, (byte) 'a');
        String got = DripCsv.read(new Trickle(at));
        check("#433 a file of exactly 8 MB is read whole", got != null && got.length() == DripCsv.MAX_BYTES);
        byte[] over = new byte[DripCsv.MAX_BYTES + 1];
        Arrays.fill(over, (byte) 'a');
        Trickle t = new Trickle(over);
        check("#433 one byte over 8 MB: null, the screen says too large", DripCsv.read(t) == null);
        // a much larger stream (a video) is not read to its end: it stops one byte over the limit
        Endless e = new Endless();
        check("#433 a stream far larger than the limit stops just over it", DripCsv.read(e) == null && e.given <= DripCsv.MAX_BYTES + 64 * 1024 + 1);
        eq("#433 the sentence", DripCsv.TOO_LARGE, "This file is too large for a drip export.");
    }

    /** Hands out its bytes in pieces of 1 to 70000 bytes. */
    static final class Trickle extends InputStream {
        final byte[] b;
        int pos;
        final Random r = new Random(433);

        Trickle(byte[] b) {
            this.b = b;
        }

        @Override
        public int read() {
            return pos < b.length ? b[pos++] & 0xff : -1;
        }

        @Override
        public int read(byte[] out, int off, int len) {
            if (pos >= b.length) return -1;
            int n = Math.min(Math.min(len, 1 + r.nextInt(70000)), b.length - pos);
            System.arraycopy(b, pos, out, off, n);
            pos += n;
            return n;
        }
    }

    /** Never ends; counts what it gave. */
    static final class Endless extends InputStream {
        long given;

        @Override
        public int read() {
            given++;
            return 'x';
        }

        @Override
        public int read(byte[] out, int off, int len) {
            Arrays.fill(out, off, off + len, (byte) 'x');
            given += len;
            return len;
        }
    }
}
