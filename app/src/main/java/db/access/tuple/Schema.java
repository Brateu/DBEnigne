package db.access.tuple;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static java.util.Objects.requireNonNull;

/**
 * Ordered list of the columns of a table.
 *
 * <p>The order defines how rows are stored: the value at position {@code i} of a {@link Tuple}
 * belongs to column {@code i}. Columns can also be looked up by name. A schema is immutable.
 */
public final class Schema {
    /** Maximum number of columns a table can have. */
    public static final int MAX_COLUMNS = 1600;

    private final List<Column> columns;
    private final Map<String, Integer> nameToIndex;

    /**
     * Creates a schema with the given columns, in order.
     *
     * <p>The list is copied, so later changes to it do not affect the schema.
     *
     * @param columns columns of the table
     * @throws NullPointerException if the list or any column in it is null
     * @throws IllegalArgumentException if the list is empty, has more than {@link #MAX_COLUMNS}
     *     columns, or two columns have the same name
     */
    public Schema(List<Column> columns) {
        requireNonNull(columns, "columns must not be null");
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("columns must not be empty");
        }
        if (columns.size() > MAX_COLUMNS) {
            throw new IllegalArgumentException("columns " + columns.size() + " exceeds max columns " + MAX_COLUMNS);
        }
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            Column column = columns.get(i);
            requireNonNull(column, "column at index " + i + " must not be null");
            if (index.put(column.name(), i) != null) {
                throw new IllegalArgumentException("duplicate column name: " + column.name());
            }
        }
        this.columns = List.copyOf(columns);
        this.nameToIndex = Map.copyOf(index);
    }

    /**
     * Returns the number of columns.
     *
     * @return the column count
     */
    public int columnCount() {
        return columns.size();
    }

    /**
     * Returns the column at a position.
     *
     * @param index zero-based position
     * @return the column
     * @throws IndexOutOfBoundsException if {@code index} is out of range
     */
    public Column column(int index) {
        if (index < 0 || index >= columnCount()) {
            throw new IndexOutOfBoundsException("index " + index + " is out of bounds for column count " + columnCount());
        }
        return columns.get(index);
    }

    /**
     * Returns all columns in order.
     *
     * @return an unmodifiable list of the columns
     */
    public List<Column> columns() {
        return this.columns;
    }

    /**
     * Returns the position of the column with the given name.
     *
     * @param name column name, matched exactly
     * @return the zero-based position
     * @throws NullPointerException if {@code name} is null
     * @throws IllegalArgumentException if no column has this name
     */
    public int indexOf(String name) {
        requireNonNull(name, "name must not be null");
        Integer index = nameToIndex.get(name);
        if (index == null) {
            throw new IllegalArgumentException("no column named " + name);
        }
        return index;
    }

    @Override

    /** Two schemas are equal when they have the same columns in the same order. */
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Schema schema = (Schema) o;
        return this.columns.equals(schema.columns);
    }

    @Override

    /** Returns a hash code consistent with {@link #equals(Object)}. */
    public int hashCode() {
        return columns.hashCode();
    }

    @Override

    /** Returns a readable description listing the columns. */
    public String toString() {
        return "Schema{" + "columns=" + columns + ", nameToIndex=" + nameToIndex + '}';
    }
}
