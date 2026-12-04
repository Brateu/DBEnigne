package db.storage.page;

/**
 * Identifies a page across all files: the file it belongs to and its position in that file.
 *
 * <p>Page ids are used as buffer pool keys, so two ids are equal when both numbers are equal.
 *
 * @param fileId id of the table or index file
 * @param pageNo zero-based page number within the file
 */
public record PageId(int fileId, int pageNo) {
    /**
     * Creates a page id.
     *
     * @param fileId id of the table or index file
     * @param pageNo zero-based page number within the file
     * @throws IllegalArgumentException if {@code fileId} or {@code pageNo} is negative
     */
    public PageId {
        if (fileId < 0) {
            throw new IllegalArgumentException("fileId must be non-negative, got " + fileId);
        }
        if (pageNo < 0) {
            throw new IllegalArgumentException("pageNo must be non-negative, got " + pageNo);
        }
    }
}
