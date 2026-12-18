package app.openring.data;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * The one way this package copies a whole file of the history (issue #359): the restore's swap ({@link Db#replaceWith}), the
 * copy before an update ({@link BeforeUpdate}) and the export's copy on older phones ({@link Exporter}). Each copy is on
 * storage before it returns ({@code flush} and {@code getFD().sync()}), so nothing that comes after it (a restore deleting the
 * old file, a copy renamed as complete) can reach storage before the copy does. The bytes written are the source's, unchanged.
 */
final class FileCopy {
    private FileCopy() {}

    /** Copies {@code src} to {@code dst} (replaced when it exists) and waits until the copy is on storage. */
    static void copy(File src, File dst) throws IOException {
        InputStream in = new FileInputStream(src);
        try {
            FileOutputStream out = new FileOutputStream(dst);
            try {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    /**
     * Asks for the names in folder {@code dir} to be on storage (a new file, a rename), as a sync of the folder itself. Best
     * effort: returns false when the folder cannot be synced (a file system that refuses it, a folder that is gone), and the
     * caller goes on as before; the files it wrote are synced on their own by {@link #copy}.
     */
    static boolean syncFolder(File dir) {
        try {
            java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(dir.toPath(), java.nio.file.StandardOpenOption.READ);
            try {
                ch.force(true);
                return true;
            } finally {
                ch.close();
            }
        } catch (IOException | RuntimeException e) {
            // nothing to do: the copy itself is on storage, only the order of the folder's names is left to the file system
            return false;
        }
    }
}
