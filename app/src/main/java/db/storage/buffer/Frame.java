package db.storage.buffer;

import db.storage.page.PageId;

import static db.storage.page.Page.PAGE_SIZE;
import static java.util.Objects.requireNonNull;

/**
 * Slot in the buffer pool that holds one page in memory.
 *
 * <p>Besides the page bytes, a frame tracks which page it holds, how many users currently have it
 * pinned, and whether it has changed since it was last written to disk. Frames are reused for
 * different pages over time.
 */
public class Frame {
    private final byte[] data;
    private PageId pageId;
    private int pinCount;
    private boolean dirty;

    /** Creates an empty frame that holds no page. */
    public Frame() {
        this.data = new byte[PAGE_SIZE];
        this.pinCount = 0;
        this.pageId = null;
        this.dirty = false;
    }

    /**
     * Returns the frame's page bytes.
     *
     * <p>The array is shared, not copied, so changes are visible to every user of the frame.
     *
     * @return the page bytes
     */
    public byte[] getData() {
        return data;
    }

    /**
     * Returns the page held by this frame.
     *
     * @return the page id, or {@code null} if the frame is empty
     */
    public PageId getPageId() {
        return pageId;
    }

    /**
     * Returns the number of users currently holding the page.
     *
     * <p>A frame with a positive pin count must not be evicted.
     *
     * @return the pin count
     */
    int getPinCount() {
        return pinCount;
    }

    /**
     * Returns whether the page has changed since it was last written to disk.
     *
     * @return {@code true} if the page must be written back before eviction
     */
    boolean isDirty() {
        return dirty;
    }

    /** Registers one more user of the page. */
    void pin() {
        pinCount++;
    }

    /**
     * Releases one user of the page.
     *
     * @throws IllegalStateException if the page is not pinned
     */
    void unpin() {
        if (pinCount == 0) {
            throw new IllegalStateException("cannot unpin page " + getPageId() + ", pin count is 0");
        }
        pinCount--;
    }

    /**
     * Assigns this frame to a different page.
     *
     * <p>The caller is responsible for filling in the page bytes.
     *
     * @param pageId the new page
     * @throws NullPointerException if {@code pageId} is null
     * @throws IllegalStateException if the frame is pinned or dirty
     */
    void reset(PageId pageId) {
        requireNonNull(pageId, "pageId must not be null");
        if (getPinCount() != 0) {
            throw new IllegalStateException("cannot reset page " + getPageId() + ", pin count is " + getPinCount());
        }
        if (isDirty()) {
            throw new IllegalStateException("cannot reset page " + getPageId() + ", page is dirty");
        }
        this.pageId = pageId;
    }

    /** Marks the page as changed, so that it is written back before eviction. */
    void markDirty() {
        this.dirty = true;
    }

    /** Marks the page as matching its copy on disk. */
    void clearDirty() {
        this.dirty = false;
    }

    /** Fills the page bytes with zeros. */
    void zeroData() {
        for (int i = 0; i < PAGE_SIZE; i++){
            this.data[i] = 0;
        }
    }
}
