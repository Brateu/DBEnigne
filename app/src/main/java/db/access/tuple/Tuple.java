package db.access.tuple;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static java.util.Objects.requireNonNull;

/**
 * Values of one table row, in column order.
 *
 * <p>A tuple does not know its schema; values are matched to columns by position, and {@code null}
 * stands for SQL NULL. The Java type of each value depends on its column: {@link Integer} for INT,
 * {@link Long} for BIGINT, {@link Boolean} for BOOLEAN and {@link String} for VARCHAR. A tuple is
 * immutable.
 */
public final class Tuple {
    private final List<Object> values;

    /**
     * Creates a tuple from a list of values.
     *
     * <p>The list is copied, so later changes to it do not affect the tuple. Elements may be null.
     *
     * @param values row values in column order
     * @throws NullPointerException if the list is null
     * @throws IllegalArgumentException if the list is empty
     */
    public Tuple(List<Object> values) {
        requireNonNull(values, "values must not be null");
        if (values.isEmpty()) {
            throw new IllegalArgumentException("values must not be empty");
        }
        this.values = Collections.unmodifiableList(new ArrayList<>(values));
    }

    /**
     * Creates a tuple from the given values.
     *
     * @param values row values in column order, with {@code null} for SQL NULL
     * @return the tuple
     * @throws NullPointerException if the array is null
     * @throws IllegalArgumentException if no values are given
     */
    public static Tuple of(Object... values) {
        requireNonNull(values, "values must not be null");
        return new Tuple(Arrays.asList(values));
    }

    /**
     * Returns the number of values.
     *
     * @return the value count
     */
    public int size() {
        return values.size();
    }

    /**
     * Returns the value at a position.
     *
     * @param index zero-based position
     * @return the value, or {@code null} for SQL NULL
     * @throws IndexOutOfBoundsException if {@code index} is out of range
     */
    public Object get(int index) {
        return values.get(index);
    }

    /**
     * Returns whether the value at a position is SQL NULL.
     *
     * @param index zero-based position
     * @return {@code true} if the value is NULL
     * @throws IndexOutOfBoundsException if {@code index} is out of range
     */
    public boolean isNull(int index) {
        return values.get(index) == null;
    }

    /**
     * Returns all values in order.
     *
     * @return an unmodifiable list of the values, which may contain nulls
     */
    public List<Object> values() {
        return values;
    }

    @Override

    /** Two tuples are equal when they have equal values in the same order. */
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Tuple tuple = (Tuple) o;
        return values.equals(tuple.values);
    }

    @Override

    /** Returns a hash code consistent with {@link #equals(Object)}. */
    public int hashCode() {
        return values.hashCode();
    }

    @Override

    /** Returns a readable description listing the values. */
    public String toString() {
        return "Tuple" + values;
    }
}
