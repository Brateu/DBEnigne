package db.storage.buffer;

import db.exception.CorruptPageException;
import db.exception.StorageException;
import db.storage.disk.DiskManager;
import db.storage.disk.StorageManager;
import db.storage.page.Page;
import db.storage.page.PageId;

import java.io.IOException;
import java.util.*;

import static java.util.Objects.requireNonNull;

/**
 * Caches pages in a fixed number of memory frames.
 *
 * <p>Callers fetch pages by {@link PageId}, which pins them in memory until they are unpinned. When
 * all frames are in use, an unpinned page chosen by the {@link Replacer} is evicted, after being
 * written back if it has changed. Checksums are stamped on every write and verified on every read.
 *
 * <p>Prefer the guard methods {@link #fetchPageRead}, {@link #fetchPageWrite} and {@link
 * #newPageGuarded}, which unpin the page automatically when the guard is closed.
 */
public class BufferPool {
    private final StorageManager storage;
    private final Frame[] frames;
    private final Map<PageId, Integer> pageIdToFrameId;
    private final Deque<Integer> freeList;
    private final Replacer replacer;

    /**
     * Creates a pool with the given number of frames.
     *
     * @param storage open files that the pool reads from and writes to
     * @param poolSize number of frames
     * @throws NullPointerException if {@code storage} is null
     * @throws IllegalArgumentException if {@code poolSize} is not positive
     */
    BufferPool(StorageManager storage, int poolSize) {
        requireNonNull(storage, "storageManager cannot be null");
        if (poolSize <= 0) {
            throw new IllegalArgumentException("poolSize must be greater than 0, got " + poolSize);
        }
        this.storage = storage;
        this.freeList = new ArrayDeque<>();
        this.frames = new Frame[poolSize];
        for (int i = 0; i < poolSize; i++) {
            frames[i] = new Frame();
            freeList.add(i);
        }
        this.pageIdToFrameId = new HashMap<>();
        this.replacer = new LruReplacer(poolSize);
    }

    /** Writes the frame's page to disk with a fresh checksum if it is dirty. */
    private void writeBack(Frame frame) {
        PageId pageId = frame.getPageId();
        if (frame.isDirty()) {
            try {
                Page.stampChecksum(frame.getData(), pageId.pageNo());
                diskOf(pageId).write(pageId.pageNo(), frame.getData());
            } catch (IOException e) {
                throw new StorageException("error while writing page " + pageId + " to disk", e);
            }
            frame.clearDirty();
        }
    }

    /**
     * Returns the frame that holds the page, throwing IllegalArgumentException if it is not in the
     * pool.
     */
    private int frameIdOf(PageId pageId) {
        int frameId = pageIdToFrameId.getOrDefault(pageId, -1);
        if (frameId == -1) {
            throw new IllegalArgumentException("page " + pageId + " is not resident in the buffer pool");
        }
        return frameId;
    }

    /** Returns the open file that holds the page. */
    private DiskManager diskOf(PageId pageId) {
        return storage.get(pageId.fileId());
    }

    /**
     * Returns a frame that can take a new page.
     *
     * <p>A free frame is used if there is one; otherwise the replacer's victim is evicted, after
     * being written back if dirty. If that write fails, the victim stays evictable.
     */
    private int acquireFrame() {
        if (!freeList.isEmpty()) {
            return freeList.pop();
        }
        OptionalInt victim = replacer.victim();
        if (victim.isEmpty()) {
            throw new IllegalStateException("no frame available to evict, the pool is exhausted");
        }
        int victimFrameId = victim.getAsInt();
        Frame oldFrame = frames[victimFrameId];
        PageId oldPageId = oldFrame.getPageId();
        try {
            writeBack(oldFrame);
        } catch (StorageException e) {
            replacer.markEvictable(victimFrameId);
            throw e;
        }
        pageIdToFrameId.remove(oldPageId);
        return victimFrameId;
    }

    /**
     * Returns the frame holding a page, reading the page from disk if it is not cached.
     *
     * <p>The page is pinned and stays in memory until {@link #unpinPage} is called once for this
     * fetch.
     *
     * @param pageId page to fetch
     * @return the frame holding the page
     * @throws NullPointerException if {@code pageId} is null
     * @throws IllegalArgumentException if the page's file is not open or the page does not exist
     * @throws CorruptPageException if the page fails checksum verification
     * @throws IllegalStateException if every frame is pinned
     * @throws StorageException if reading the page or writing back an evicted page fails
     */
    public Frame fetchPage(PageId pageId) {
        requireNonNull(pageId, "pageId must not be null");
        int frameId = pageIdToFrameId.getOrDefault(pageId, -1);
        if (frameId != -1) {
            frames[frameId].pin();
            replacer.markNonEvictable(frameId);
            return frames[frameId];
        }
        byte[] localRead;
        try {
            localRead = diskOf(pageId).read(pageId.pageNo());
        } catch (IOException e) {
            throw new StorageException("error while reading page " + pageId + " from disk", e);
        }
        if (!Page.verifyChecksum(localRead, pageId.pageNo())) {
            throw new CorruptPageException("checksum mismatch reading page " + pageId);
        }

        int newFrameId = acquireFrame();
        Frame newFrame = frames[newFrameId];
        System.arraycopy(localRead, 0, newFrame.getData(), 0, localRead.length);
        newFrame.reset(pageId);
        pageIdToFrameId.put(pageId, newFrameId);
        newFrame.pin();
        return newFrame;
    }

    /**
     * Allocates a new zero-filled page at the end of a file and pins it.
     *
     * @param fileId file to extend
     * @return the frame holding the new page
     * @throws IllegalArgumentException if the file is not open
     * @throws IllegalStateException if every frame is pinned
     * @throws StorageException if allocating the page or writing back an evicted page fails
     */
    public Frame newPage(int fileId) {
        DiskManager disk = storage.get(fileId);
        int newFrameId = acquireFrame();
        int pageNo;
        try {
            pageNo = disk.allocatePage();
        } catch (IOException e) {
            freeList.push(newFrameId);
            throw new StorageException("error while allocating a new page in file " + fileId + " for frame " + newFrameId, e);
        }
        PageId pageId = new PageId(fileId, pageNo);
        Frame newFrame = frames[newFrameId];
        newFrame.zeroData();
        newFrame.reset(pageId);
        pageIdToFrameId.put(pageId, newFrameId);
        newFrame.pin();
        return newFrame;
    }

    /**
     * Releases one pin on a page.
     *
     * <p>When the last pin is released, the page becomes a candidate for eviction.
     *
     * @param pageId page to unpin
     * @param dirty {@code true} if the caller changed the page
     * @throws IllegalArgumentException if the page is not in the pool
     * @throws IllegalStateException if the page is not pinned
     */
    public void unpinPage(PageId pageId, boolean dirty) {
        int frameId = frameIdOf(pageId);
        Frame frame = frames[frameId];
        frame.unpin();
        if (dirty) {
            frame.markDirty();
        }
        if (frame.getPinCount() == 0) {
            replacer.markEvictable(frameId);
        }
    }

    /**
     * Writes a page to disk if it has changed since it was last written.
     *
     * <p>The page stays in the pool and keeps its pins.
     *
     * @param pageId page to write
     * @throws IllegalArgumentException if the page is not in the pool
     * @throws StorageException if writing fails
     */
    public void flushPage(PageId pageId) {
        int frameId = frameIdOf(pageId);
        Frame frame = frames[frameId];
        writeBack(frame);
    }

    /**
     * Writes every changed page in the pool to disk.
     *
     * @throws StorageException if a write fails
     */
    public void flushAll() {
        for (PageId key : pageIdToFrameId.keySet()) {
            flushPage(key);
        }
    }

    /**
     * Fetches a page for reading and returns a guard that unpins it when closed.
     *
     * <p>Throws the same exceptions as {@link #fetchPage(PageId)}.
     *
     * @param pageId page to fetch
     * @return a guard holding the pinned page
     */
    public ReadPageGuard fetchPageRead(PageId pageId) {
        Frame frame = fetchPage(pageId);
        return new ReadPageGuard(this, frame);
    }

    /**
     * Fetches a page for writing and returns a guard that unpins it as dirty when closed.
     *
     * <p>Throws the same exceptions as {@link #fetchPage(PageId)}.
     *
     * @param pageId page to fetch
     * @return a guard holding the pinned page
     */
    public WritePageGuard fetchPageWrite(PageId pageId) {
        Frame frame = fetchPage(pageId);
        return new WritePageGuard(this, frame);
    }

    /**
     * Allocates a new page and returns a write guard for it.
     *
     * <p>Throws the same exceptions as {@link #newPage(int)}.
     *
     * @param fileId file to extend
     * @return a guard holding the new, pinned page
     */
    public WritePageGuard newPageGuarded(int fileId) {
        return new WritePageGuard(this, newPage(fileId));
    }
}
