package app.openring.core;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Writing a file the person picked in Settings (a backup or an export, issue #222). Android makes the file before the
 * app writes anything, so a save that fails would leave it behind: empty, or cut off on the way (disk full, the file's
 * app gone) and looking like a backup. After any failure the file that was started is removed; when it cannot be
 * removed and holds something, {@link Outcome#leftOver} says so, so the screen can tell the person it is incomplete.
 * A save the app does not live to finish (Android ended it) cannot be cleaned up here: restoring such a file says it is
 * damaged and changes nothing. A file picked to replace another is cut first ({@link Picked}, issue #360), so a smaller
 * backup never keeps the old file's last bytes. Plain Java so the JVM tests cover it.
 */
public final class FileSave {
    private FileSave() {}

    /** The file the person picked. */
    public interface Target {
        /** Opens it for writing; null when Android gave none. */
        OutputStream open() throws Exception;

        /** Removes it; false (or an exception) when that did not work. */
        boolean delete() throws Exception;

        /**
         * After a save that worked: how many bytes the file holds now, or -1 when that is not known or need not be
         * checked. More than were written means old bytes stayed at its end (issue #360), and the save counts as failed.
         */
        default long sizeAfter() throws Exception {
            return -1;
        }
    }

    /**
     * A file the person picked (issue #360). Android's plain "w" may or may not cut a file that already holds something,
     * depending on the app that holds it (Android's documentation, its issues 176124891 and 180526528), so a smaller backup
     * written over a larger file could keep the old file's end, and a zip reads its table of contents from there. So it
     * opens with "rwt", then "wt" (both cut the file first), and the plain "w" only when the app refuses both; then
     * {@link #sizeAfter} asks the file's size, and a file longer than what was written fails like any cut off save. With
     * a cutting mode the size is not asked: a cloud app may report the old size for a moment, which must not throw a good
     * backup away.
     */
    public abstract static class Picked implements Target {
        /** Tried in this order. */
        public static final String[] MODES = {"rwt", "wt", "w"};
        /** The mode that opened the file, null before or when none did. */
        public String mode;
        /** How the modes before {@link #mode} were refused (the kind of error), for the log; empty when the first one worked. */
        public final StringBuilder refused = new StringBuilder();

        /** Opens the file with this mode; null or an exception when the app refuses it. */
        protected abstract OutputStream open(String mode) throws Exception;

        /** The file's size as the app reports it now, -1 when it reports none. */
        protected abstract long size() throws Exception;

        @Override
        public final OutputStream open() throws Exception {
            Exception last = null;
            for (String m : MODES) {
                try {
                    OutputStream os = open(m);
                    if (os != null) {
                        mode = m;
                        return os;
                    }
                    last = new IOException("no stream for mode " + m);
                } catch (Exception e) {
                    last = e;
                }
                if (refused.length() > 0) refused.append("; ");
                refused.append(m).append(": ").append(last.getClass().getSimpleName()); // the kind only: a message may name the file
            }
            throw last;
        }

        @Override
        public final long sizeAfter() throws Exception {
            return "w".equals(mode) ? size() : -1;
        }
    }

    /** What goes into the file. */
    public interface Body {
        void write(OutputStream os) throws Exception;
    }

    /** How a save went. */
    public static final class Outcome {
        /** Why it failed, null when the file is complete. */
        public Exception error;
        /** Bytes that reached the file. */
        public long bytes;
        /** The file that was started was removed after the failure. */
        public boolean removed;
        /** The failed file is still there and holds part of the content: it is incomplete. */
        public boolean leftOver;
        /** Why the started file could not be removed (for the log), null when it was or nothing was started. */
        public String removeError;
        /**
         * The file was opened. False: nothing was written and nothing was removed, so a file picked to replace another
         * stays as it was; the caller removes only the empty new file the picker made (issue #360).
         */
        public boolean opened;
        /** An {@link Error} (out of memory) stopped the save; the file was cleaned up like after any failure (issue #360). */
        public boolean fatal;
        /** The size the file reported after a save checked for old bytes at its end (issue #360), -1 when not asked. */
        public long sizeAfter = -1;

        public boolean ok() {
            return error == null;
        }
    }

    /**
     * Writes the file. An {@link Error} from {@code b} (out of memory) fails the save like an exception, after the
     * started file was removed, and is not thrown on: the app tells the person instead of closing (issue #360).
     */
    public static Outcome save(Target t, Body b) {
        final Outcome o = new Outcome();
        OutputStream raw;
        try {
            raw = t.open();
        } catch (Exception e) {
            o.error = e;
            return o;
        }
        if (raw == null) {
            o.error = new IOException("Android gave no file to write to");
            return o;
        }
        o.opened = true;
        OutputStream os = new FilterOutputStream(raw) {
            @Override
            public void write(int x) throws IOException {
                out.write(x);
                o.bytes++;
            }

            @Override
            public void write(byte[] x, int off, int len) throws IOException {
                out.write(x, off, len);
                o.bytes += len;
            }
        };
        // also an Error (out of memory) removes the started file, and the caller gets a failed save (issue #360)
        try {
            b.write(os);
            os.flush();
        } catch (Exception e) {
            o.error = e;
        } catch (Error e) {
            o.fatal = true;
            o.error = new IOException(e.toString(), e);
        }
        try {
            os.close();
        } catch (Exception e) {
            // a file whose last bytes did not reach the disk is not complete either
            if (o.error == null) o.error = e;
        } catch (Error e) {
            if (o.error == null) {
                o.fatal = true;
                o.error = new IOException(e.toString(), e);
            }
        }
        if (o.error == null) {
            // a file that was not cut first: longer than what was written means the old file's end stayed (issue #360)
            try {
                o.sizeAfter = t.sizeAfter();
            } catch (Exception e) {
                o.sizeAfter = -1;
            }
            if (o.sizeAfter > o.bytes) {
                o.error = new IOException("the file holds " + o.sizeAfter + " bytes but " + o.bytes + " were written: the old file's end stayed");
            }
        }
        if (o.error == null) return o;
        try {
            o.removed = t.delete();
            if (!o.removed) o.removeError = "not removed";
        } catch (Exception e) {
            o.removeError = String.valueOf(e);
        }
        o.leftOver = !o.removed && o.bytes > 0;
        return o;
    }
}
