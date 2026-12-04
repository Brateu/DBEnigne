package db.exception;

/*
 * Bytes of a serialized row don't match the expected layout: truncated, bad header,
 * NULL in a NOT NULL column, invalid boolean byte, trailing bytes...
 * Same family as CorruptPageException — both mean "what's on disk is wrong".
 *
 * TODO — copy CorruptPageException: extends StorageException, one constructor (String message).
 * (When it's done, delete this comment.)
 */

public class CorruptTupleException extends StorageException {
    public CorruptTupleException(String message) {
        super(message);
    }
}