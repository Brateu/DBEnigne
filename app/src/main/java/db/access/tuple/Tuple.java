package db.access.tuple;

// IMPORTS you'll need: java.util.ArrayList, java.util.Arrays, java.util.Collections,
//   java.util.List, static java.util.Objects.requireNonNull

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static java.util.Objects.requireNonNull;

/*
 * Tuple = one row's VALUES, in column order. Nothing else.
 *   values[i] belongs to schema.column(i). Java types per column type:
 *     INT → Integer, BIGINT → Long, BOOLEAN → Boolean, VARCHAR → String, SQL NULL → null
 *   It does NOT know its schema (like Postgres: values + a separate TupleDesc).
 *   → type checks happen in TupleSerializer, which has both.
 *   It does NOT hold xmin/xmax — that's TupleHeader, it lives in the bytes on the page.
 * Immutable, like Schema.
 */
public final class Tuple {

    // FIELD — private final List<Object> values

    private final List<Object> values;

    // CONSTRUCTOR — public Tuple(List<Object> values)
    //
    //   STEP 1 — requireNonNull on the list (NPE). Elements MAY be null — that's SQL NULL.
    //
    //   STEP 2 — empty list → IAE
    //     why: Schema has at least 1 column, so a 0-value row can never be valid.
    //
    //   STEP 3 — defensive, unmodifiable copy
    //     TRAP: List.copyOf THROWS on null elements — it worked for Schema, but here
    //           null is a legal value. Use Collections.unmodifiableList(new ArrayList<>(values)):
    //           new ArrayList = the copy (caller changes don't leak in),
    //           unmodifiableList = the wrapper (our callers can't change it).
    //
    //   No type checks here — Tuple doesn't know the column types.

    public Tuple(List<Object> values) {
        requireNonNull(values, "values must not be null");
        if (values.isEmpty()) {
            throw new IllegalArgumentException("values must not be empty");
        }
        this.values = Collections.unmodifiableList(new ArrayList<>(values));
    }

    // FACTORY — public static Tuple of(Object... values)
    //   convenience for tests and later the executor: Tuple.of(7, "ana", true)
    //   requireNonNull(values) then delegate to the constructor via Arrays.asList(values)
    //   (Arrays.asList allows nulls; List.of does not — same trap as above)
    //   note: Tuple.of(1, null) works; Tuple.of((Object) null) is a 1-value row of NULL.

    public static Tuple of(Object... values) {
        requireNonNull(values, "values must not be null");
        return new Tuple(Arrays.asList(values));
    }

    // METHOD — public int size()
    public int size() {
        return values.size();
    }

    // METHOD — public Object get(int index)
    //   list.get → IndexOutOfBoundsException for free (same rule as Schema.column)
    public Object get(int index) {
        return values.get(index);
    }
    // METHOD — public boolean isNull(int index)
    //   get(index) == null. reads better in the serializer: if (tuple.isNull(i)) ...

    public boolean isNull(int index) {
        return values.get(index) == null;
    }
    // METHOD — public List<Object> values()
    //   return the unmodifiable list directly.

    public List<Object> values() {
        return values;
    }
    // METHOD — equals / hashCode / toString   (@Override)
    //   same pattern as Schema: delegate to the list.
    //   List.equals handles null elements correctly (null equals null), so a row
    //   with NULLs round-trips and compares equal — the serializer tests rely on that.

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Tuple tuple = (Tuple) o;
        return values.equals(tuple.values);
    }

    @Override
    public int hashCode() {
        return values.hashCode();
    }

    @Override
    public String toString() {
        return "Tuple" + values;
    }
}
