package db.storage.page;

/**
 * State of a slot in a page's line pointer array.
 *
 * <p>The state is stored in two bits of each line pointer, so it is saved to disk with the page.
 */
public enum LinePointerState {
    /** The slot is free and points to no item. */
    UNUSED (0),

    /** The slot points to a live item. */
    NORMAL (1),

    /** The slot points to another slot; reserved for in-page update chains. */
    REDIRECT (2),

    /** The item was deleted; its space can be reclaimed when the page is compacted. */
    DEAD (3);

    private final int code;

    /** Creates a state with its on-disk code. */
    LinePointerState(int code) {
        this.code = code;
    }

    /**
     * Returns the code stored in the line pointer for this state.
     *
     * @return the on-disk code, from 0 to 3
     */
    public int getCode() {
        return code;
    }

    /**
     * Returns the state for a code read from a line pointer.
     *
     * @param code on-disk code
     * @return the matching state
     * @throws IllegalArgumentException if no state has this code
     */
    public static LinePointerState fromCode(int code) {
        for (LinePointerState state : values()) {
            if (state.code == code) {
                return state;
            }
        }
        throw new IllegalArgumentException("Invalid LinePointerState code: " + code);
    }
}
