package db.storage.disk;

import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.Objects;

import static db.storage.page.Page.PAGE_SIZE;
import static java.nio.file.StandardOpenOption.*;

/**
 * Reads and writes the pages of one file.
 *
 * <p>The file is a sequence of {@link db.storage.page.Page#PAGE_SIZE}-byte pages addressed by page
 * number. Pages are only appended, never removed. I/O errors are reported as {@link IOException};
 * the buffer pool translates them into {@link db.exception.StorageException}.
 */
public class DiskManager implements Closeable {
    private final FileChannel channel;
    private int numPages;

    /**
     * Opens the file at the given path, creating it if it does not exist.
     *
     * @param path location of the file
     * @throws NullPointerException if {@code path} is null
     * @throws IOException if the file cannot be opened
     */
    public DiskManager(Path path) throws IOException {
        Objects.requireNonNull(path, "path must not be null");
        channel = FileChannel.open(path, READ, WRITE, CREATE);
        this.numPages = (int) (channel.size() / PAGE_SIZE);
    }

    /**
     * Reads one page from the file.
     *
     * @param pageId number of the page
     * @return a new array holding the page bytes
     * @throws IllegalArgumentException if the page does not exist
     * @throws IOException if reading fails or the file ends in the middle of the page
     */
    public byte[] read(int pageId) throws IOException {
        checkPageId(pageId);
        long offset = (long) pageId * PAGE_SIZE;
        ByteBuffer buffer = ByteBuffer.allocate(PAGE_SIZE);
        while (buffer.hasRemaining()) {
            int bytesRead = channel.read(buffer, offset + buffer.position());
            if (bytesRead == -1) {
                throw new EOFException("page " + pageId + " truncated, got " + buffer.position() + " bytes, expected " + PAGE_SIZE);
            }
        }
        return buffer.array();
    }

    /**
     * Overwrites one existing page.
     *
     * @param pageId number of the page
     * @param data page bytes, exactly {@link db.storage.page.Page#PAGE_SIZE} long
     * @throws NullPointerException if data is null
     * @throws IllegalArgumentException if {@code data} has the wrong length or the page does not
     *     exist
     * @throws IOException if writing fails
     */
    public void write(int pageId, byte[] data) throws IOException {
        Objects.requireNonNull(data, "data must not be null");
        if (data.length != PAGE_SIZE) {
            throw new IllegalArgumentException("data length " + data.length + " is invalid, should be " + PAGE_SIZE);
        }
        checkPageId(pageId);
        writeRaw(pageId, data);
    }

    /**
     * Appends a new zero-filled page to the end of the file.
     *
     * @return the number of the new page
     * @throws IOException if writing fails
     */
    public int allocatePage() throws IOException {
        int pageId = getNumPages();
        byte[] emptyPage = new byte[PAGE_SIZE];
        writeRaw(pageId, emptyPage);
        this.numPages++;
        return pageId;
    }

    /**
     * Returns the number of pages in the file.
     *
     * @return the page count
     */
    public int getNumPages() {
        return this.numPages;
    }

    /**
     * Forces all written pages to the storage device.
     *
     * <p>Until this is called, the operating system may still hold recent writes in memory.
     *
     * @throws IOException if the flush fails
     */
    public void sync() throws IOException {
        channel.force(true);
    }

    @Override

    /**
     * Closes the file.
     *
     * @throws IOException if closing fails
     */
    public void close() throws IOException {
        channel.close();
    }

    /** Writes a full page at the given position without validating the page number. */
    private void writeRaw(int pageId, byte[] data) throws IOException {
        long offset = (long) pageId * PAGE_SIZE;
        ByteBuffer buffer = ByteBuffer.wrap(data);
        while (buffer.hasRemaining()) {
            channel.write(buffer, offset + buffer.position());
        }
    }

    /** Checks that the page number lies within the file. */
    private void checkPageId(int pageId) throws IOException {
        if (pageId < 0 || pageId >= getNumPages()) {
            throw new IllegalArgumentException("pageId " + pageId + " is out of range, file has " + getNumPages() + " pages");
        }
    }
}
