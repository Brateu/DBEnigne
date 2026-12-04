package db.exception;

/**
 * Thrown when the bytes of a stored row cannot be decoded.
 *
 * <p>This happens when a row is truncated, its header is inconsistent, it does not match the table
 * schema, or it contains a value that could never have been written, such as NULL in a NOT NULL
 * column.
 */
public class CorruptTupleException extends StorageException {
    /**
     * Creates an exception with a message.
     *
     * @param message description of what is wrong with the row
     */
    public CorruptTupleException(String message) {
        super(message);
    }
}
