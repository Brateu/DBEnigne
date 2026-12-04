package db.storage.buffer;

import java.util.OptionalInt;

/**
 * Decides which buffer pool frame to evict when the pool needs space.
 *
 * <p>Only frames whose pages are not pinned are candidates. Implementations differ in which
 * candidate they choose.
 */
public interface Replacer {
    /**
     * Removes a frame from the eviction candidates because its page has been pinned.
     *
     * <p>Does nothing if the frame is not a candidate.
     *
     * @param frameId index of the frame
     * @throws IllegalArgumentException if {@code frameId} is out of range
     */
    void markNonEvictable(int frameId);

    /**
     * Adds a frame to the eviction candidates because its page is no longer pinned.
     *
     * <p>Does nothing if the frame is already a candidate.
     *
     * @param frameId index of the frame
     * @throws IllegalArgumentException if {@code frameId} is out of range
     */
    void markEvictable(int frameId);

    /**
     * Chooses a frame to evict and removes it from the candidates.
     *
     * @return the chosen frame, or empty if no frame can be evicted
     */
    OptionalInt victim();
}
