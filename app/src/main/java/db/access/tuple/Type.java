package db.access.tuple;

/**
 * Data types a column can have.
 *
 * <p>Each type has a numeric code that identifies it on disk, a size in bytes if all its values
 * have the same size, and the Java class used for its values.
 */
public enum Type {
    /** 32-bit signed integer, stored in 4 bytes; values are {@link Integer}. */
    INT(1, 4, Integer.class),

    /** 64-bit signed integer, stored in 8 bytes; values are {@link Long}. */
    BIGINT(2, 8, Long.class),

    /** True or false, stored in 1 byte; values are {@link Boolean}. */
    BOOLEAN(3, 1, Boolean.class),

    /** Text with a maximum length, stored with variable size; values are {@link String}. */
    VARCHAR(4, -1, String.class);

    private final int code;
    private final int size;
    private final Class<?> javaClass;

    /** Creates a type with its code, size and value class. */
    Type(int code, int size, Class<?> javaClass) {
        this.code = code;
        this.size = size;
        this.javaClass = javaClass;
    }

    /**
     * Returns the numeric code that identifies this type on disk.
     *
     * @return the type code
     */
    public int code() {
        return this.code;
    }

    /**
     * Returns the Java class of values of this type.
     *
     * @return the value class
     */
    public Class<?> getJavaClass() {
        return this.javaClass;
    }

    /**
     * Returns the type with the given code.
     *
     * @param code type code
     * @return the matching type
     * @throws IllegalArgumentException if no type has this code
     */
    public static Type fromCode(int code) {
        for (Type type : values()) {
            if (type.code == code) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown type code " + code);
    }

    /**
     * Returns whether every value of this type takes the same number of bytes.
     *
     * @return {@code true} for fixed-size types
     */
    public boolean isFixedLength() {
        return this.size != -1;
    }

    /**
     * Returns the number of bytes a value of this type takes.
     *
     * @return the size in bytes
     * @throws IllegalStateException if the type has no fixed size
     */
    public int fixedSize() {
        if (!isFixedLength()) {
            throw new IllegalStateException(fromCode(this.code) + " has no fixed size");
        }
        return this.size;
    }
}
