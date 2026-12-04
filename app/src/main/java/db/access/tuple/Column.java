package db.access.tuple;

import static java.util.Objects.requireNonNull;

/**
 * Definition of one table column.
 *
 * @param name column name; names are case-sensitive
 * @param type data type of the column
 * @param nullable whether the column accepts NULL
 * @param maxLength maximum number of characters for a VARCHAR column; 0 for other types
 */
public record Column(String name, Type type, boolean nullable, int maxLength) {
    /**
     * Largest allowed VARCHAR length, in characters.
     *
     * <p>It is chosen so that the longest possible value, at four UTF-8 bytes per character, still
     * fits in the two-byte length stored on disk.
     */
    public static final int MAX_VARCHAR_LENGTH = 65535 / 4;

    /**
     * Creates a column definition.
     *
     * @param name column name; names are case-sensitive
     * @param type data type of the column
     * @param nullable whether the column accepts NULL
     * @param maxLength maximum number of characters for a VARCHAR column; 0 for other types
     * @throws NullPointerException if {@code name} or {@code type} is null
     * @throws IllegalArgumentException if {@code name} is blank, a VARCHAR length is outside 1 to
     *     {@link #MAX_VARCHAR_LENGTH}, or another type has a non-zero {@code maxLength}
     */
    public Column {
        requireNonNull(name, "column name must not be null");
        requireNonNull(type, "type of column " + name + " must not be null");
        if (name.isBlank()) {
            throw new IllegalArgumentException("column name must not be blank");
        }

        if (type == Type.VARCHAR) {
            if (maxLength < 1) {
                throw new IllegalArgumentException("VARCHAR column " + name + " needs maxLength of at least 1, got " + maxLength);
            }
            if (maxLength > MAX_VARCHAR_LENGTH) {
                throw new IllegalArgumentException("VARCHAR column " + name + " maxLength must be at most " + MAX_VARCHAR_LENGTH + ", got " + maxLength);
            }
        } else {
            if (maxLength != 0) {
                throw new IllegalArgumentException("maxLength applies only to VARCHAR, got " + maxLength + " for " + type + " column " + name);
            }
        }
    }

    /**
     * Creates a column of a fixed-size type.
     *
     * @param name column name
     * @param type any type except {@link Type#VARCHAR}
     * @param nullable whether the column accepts NULL
     * @return the column
     * @throws NullPointerException if {@code name} or {@code type} is null
     * @throws IllegalArgumentException if {@code name} is blank or {@code type} is VARCHAR
     */
    public static Column of(String name, Type type, boolean nullable) {
        return new Column(name, type, nullable, 0);
    }

    /**
     * Creates a VARCHAR column.
     *
     * @param name column name
     * @param maxLength maximum number of characters
     * @param nullable whether the column accepts NULL
     * @return the column
     * @throws NullPointerException if {@code name} is null
     * @throws IllegalArgumentException if {@code name} is blank or {@code maxLength} is outside 1
     *     to {@link #MAX_VARCHAR_LENGTH}
     */
    public static Column varchar(String name, int maxLength, boolean nullable) {
        return new Column(name, Type.VARCHAR, nullable, maxLength);
    }
}
