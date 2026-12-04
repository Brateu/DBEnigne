package db.exception;

/**
 * Unchecked exception thrown when the storage layer fails.
 *
 * <p>It covers I/O errors while reading or writing pages and, through its subclasses, data found to
 * be corrupt on disk. It is unchecked so that code above the storage layer is not forced to handle
 * low-level I/O errors at every call.
 */
public class StorageException extends RuntimeException {
    /**
     * Creates an exception that wraps a lower-level failure.
     *
     * @param message description of the operation that failed
     * @param cause the underlying exception, usually an {@link java.io.IOException}
     */
    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Creates an exception with a message.
     *
     * @param message description of the failure
     */
    public StorageException(String message) {
        super(message);
    }
}
