package db.storage.buffer;

import db.util.DoublyLinkedList;
import db.util.DoublyLinkedList.Node;

import java.util.HashMap;
import java.util.Map;
import java.util.OptionalInt;

/**
 * {@link Replacer} that evicts the frame that has been unpinned the longest.
 *
 * <p>All operations take constant time.
 */
public class LruReplacer implements Replacer {
    private final int capacity;
    private final DoublyLinkedList<Integer> list;
    private final Map<Integer, Node<Integer>> nodes;

    /**
     * Creates a replacer for frame ids from 0 to {@code capacity - 1}.
     *
     * @param capacity number of frames in the pool
     * @throws IllegalArgumentException if {@code capacity} is not positive
     */
    LruReplacer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive, got " + capacity);
        }
        this.capacity = capacity;
        list = new DoublyLinkedList<>();
        nodes = new HashMap<>();
    }

    @Override

    /** {@inheritDoc} */
    public void markNonEvictable(int frameId) {
        checkFrameId(frameId);
        Node<Integer> node = nodes.remove(frameId);
        if (node != null) {
            list.remove(node);
        }
    }

    @Override

    /** {@inheritDoc} */
    public void markEvictable(int frameId) {
        checkFrameId(frameId);
        if (!nodes.containsKey(frameId)) {
            nodes.put(frameId, list.addLast(frameId));
        }
    }

    @Override

    /**
     * {@inheritDoc}
     *
     * <p>The frame chosen is the one that became evictable earliest.
     */
    public OptionalInt victim() {
        if (list.isEmpty()) {
            return OptionalInt.empty();
        }
        int frameId = list.removeFirst();
        nodes.remove(frameId);
        return OptionalInt.of(frameId);
    }

    /**
     * Returns the number of frames that can currently be evicted.
     *
     * @return the number of candidates
     */
    public int size() {
        return list.size();
    }

    /** Checks that the frame id is within the pool. */
    private void checkFrameId(int frameId) {
        if (frameId < 0 || frameId >= capacity) {
            throw new IllegalArgumentException("frameId " + frameId + " is out of bounds, must be in [0, " + (capacity - 1) + "]");
        }
    }
}
