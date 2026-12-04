package db.storage.buffer;

import db.storage.page.PageId;

/**
 * Pinned page opened for reading.
 *
 * <p>Created by {@link BufferPool#fetchPageRead}. Closing the guard unpins the page, so it should
 * be used in a try-with-resources statement. Closing it more than once has no effect.
 */
public class ReadPageGuard implements AutoCloseable {
    private final BufferPool pool;
    private final Frame frame;
    private final PageId pageId;
    private boolean closed;

    /** Wraps a frame that the caller has already pinned. */
    ReadPageGuard(BufferPool pool, Frame frame) {
        this.pool = pool;
        this.frame = frame;
        this.pageId = frame.getPageId();
    }

    /**
     * Returns the id of the guarded page.
     *
     * @return the page id
     * @throws IllegalStateException if the guard is closed
     */
    public PageId getPageId() {
        checkOpen();
        return this.pageId;
    }

    /**
     * Returns the page bytes.
     *
     * <p>The bytes must not be modified through a read guard.
     *
     * @return the page bytes
     * @throws IllegalStateException if the guard is closed
     */
    public byte[] getData() {
        checkOpen();
        return this.frame.getData();
    }

    /** Throws IllegalStateException if the guard is closed. */
    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("guard for page " + this.pageId + " is already closed");
        }
    }

    @Override

    /** Unpins the page without marking it dirty. Calls after the first have no effect. */
    public void close() {
        if (!closed) {
            closed = true;
            pool.unpinPage(this.pageId, false);
        }
    }
}
