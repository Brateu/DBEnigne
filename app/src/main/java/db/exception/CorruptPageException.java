package db.exception;

/**
 * Thrown when a page read from disk fails validation.
 *
 * <p>This means the page checksum does not match or the page header is inconsistent: the bytes on
 * disk are damaged or were not written by this engine.
 */
public class CorruptPageException extends StorageException {
    /**
     * Creates an exception with a message.
     *
     * @param message description of what is wrong with the page
     */
    public CorruptPageException(String message) {
        super(message);
    }
}
