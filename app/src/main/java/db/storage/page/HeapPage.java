package db.storage.page;

import db.exception.CorruptPageException;

import static db.storage.page.Page.PAGE_SIZE;

/**
 * Slotted page that stores the rows of a table.
 *
 * <p>A heap page uses the {@link Page} layout without special space, so the item area extends to
 * the end of the page.
 */
public class HeapPage extends Page {
    /**
     * Wraps the given page bytes.
     *
     * <p>The array is used directly, so changes made through this page change the array. An all-
     * zero array is accepted as a new page that still needs {@link #init()}.
     *
     * @param data page bytes, exactly {@link Page#PAGE_SIZE} long
     * @throws NullPointerException if data is null
     * @throws IllegalArgumentException if {@code data} has the wrong length
     * @throws CorruptPageException if the header is invalid or the page is not a heap page
     */
    public HeapPage(byte[] data) {
        super(data);
        if (!isNew() && getSpecial() != PAGE_SIZE) {
            throw new CorruptPageException("not a heap page, special = " + getSpecial() + ", expected " + PAGE_SIZE);
        }
    }

    /** Formats the page as an empty heap page, erasing all existing content. */
    public void init() {
        super.init(0);
    }
}
