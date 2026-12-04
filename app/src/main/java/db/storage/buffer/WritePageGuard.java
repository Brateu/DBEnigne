package db.storage.buffer;

import db.storage.page.PageId;

/**
 * Pinned page opened for writing.
 *
 * <p>Created by {@link BufferPool#fetchPageWrite} or {@link BufferPool#newPageGuarded}. Closing the
 * guard unpins the page and marks it dirty, so it is written to disk before being evicted. It
 * should be used in a try-with-resources statement. Closing it more than once has no effect.
 */
public class WritePageGuard implements AutoCloseable {
    private final BufferPool pool;
    private final Frame frame;
    private final PageId pageId;
    private boolean closed;

    /** Wraps a frame that the caller has already pinned. */
    WritePageGuard(BufferPool pool, Frame frame) {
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
     * Returns the page bytes, which may be modified.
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

    /** Unpins the page and marks it dirty. Calls after the first have no effect. */
    public void close() {
        if (!closed) {
            closed = true;
            pool.unpinPage(this.pageId, true);
        }
    }
}
