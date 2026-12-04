package db.storage.disk;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Opens and tracks the data files of a database directory.
 *
 * <p>Each table or index has its own file, named after its file id. The manager keeps at most one
 * {@link DiskManager} per file id, so every component works with the same open file.
 */
public class StorageManager implements Closeable {
    private final Path dataDir;
    private final Map<Integer, DiskManager> files;

    /**
     * Creates a manager for the files in the given directory.
     *
     * <p>No file is opened until {@link #open(int)} is called.
     *
     * @param dataDir directory that holds the data files
     * @throws NullPointerException if {@code dataDir} is null
     */
    public StorageManager(Path dataDir) {
        Objects.requireNonNull(dataDir, "dataDir must not be null");
        this.dataDir = dataDir;
        this.files = new HashMap<>();
    }

    /**
     * Opens the file with the given id, creating it if needed.
     *
     * <p>Calling this again for the same id returns the file that is already open.
     *
     * @param fileId id of the file
     * @return the file's disk manager
     * @throws IllegalArgumentException if {@code fileId} is negative
     * @throws IOException if the file cannot be opened
     */
    public DiskManager open(int fileId) throws IOException {
        if (fileId < 0) {
            throw new IllegalArgumentException("fileId must be non-negative, got " + fileId);
        }
        if (files.containsKey(fileId)) {
            return files.get(fileId);
        } else {
            DiskManager diskManager = new DiskManager(dataDir.resolve(String.valueOf(fileId)));
            files.put(fileId, diskManager);
            return diskManager;
        }
    }

    /**
     * Returns a file that is already open.
     *
     * @param fileId id of the file
     * @return the file's disk manager
     * @throws IllegalArgumentException if {@code fileId} is negative or the file is not open
     */
    public DiskManager get(int fileId) {
        if (fileId < 0) {
            throw new IllegalArgumentException("fileId must be non-negative, got " + fileId);
        }
        if (files.containsKey(fileId)) {
            return files.get(fileId);
        } else {
            throw new IllegalArgumentException("file " + fileId + " is not open");
        }
    }

    @Override

    /**
     * Closes every open file.
     *
     * <p>All files are closed even if some of them fail; the first failure is thrown, with the
     * others attached as suppressed exceptions.
     *
     * @throws IOException if any file fails to close
     */
    public void close() throws IOException {
        IOException first = null;
        for (DiskManager disks : files.values()) {
            try {
                disks.close();
            } catch (IOException e) {
                if (first == null) {
                    first = e;
                } else {
                    first.addSuppressed(e);
                }
            }
        }
        files.clear();
        if (first != null) {
            throw first;
        }
    }
}
