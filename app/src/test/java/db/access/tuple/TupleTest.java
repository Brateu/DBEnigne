package db.access.tuple;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TupleTest {

    // ---- construction ----

    @Test
    void keepsValuesInOrder() {
        Tuple tuple = Tuple.of(7, "ana", true);

        assertEquals(3, tuple.size());
        assertEquals(7, tuple.get(0));
        assertEquals("ana", tuple.get(1));
        assertEquals(true, tuple.get(2));
        assertEquals(List.of(7, "ana", true), tuple.values());
    }

    @Test
    void constructorAndFactoryAgree() {
        assertEquals(new Tuple(List.of(1, 2L, "x")), Tuple.of(1, 2L, "x"));
    }

    @Test
    void nullListThrowsNpe() {
        assertThrows(NullPointerException.class, () -> new Tuple(null));
    }

    @Test
    void nullVarargsArrayThrowsNpe() {
        assertThrows(NullPointerException.class, () -> Tuple.of((Object[]) null));
    }

    @Test
    void emptyIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Tuple(List.of()));
        assertThrows(IllegalArgumentException.class, Tuple::of);
    }

    // ---- SQL NULL ----

    @Test
    void nullValuesAreAllowed() {
        Tuple tuple = Tuple.of(1, null, "x");

        assertEquals(3, tuple.size());
        assertNull(tuple.get(1));
    }

    @Test
    void singleNullValueIsAOneColumnRow() {
        Tuple tuple = Tuple.of((Object) null);

        assertEquals(1, tuple.size());
        assertTrue(tuple.isNull(0));
    }

    @Test
    void constructorAcceptsListWithNulls() {
        // List.copyOf would throw here — this guards against using it in the constructor
        Tuple tuple = new Tuple(Arrays.asList(null, null));

        assertEquals(2, tuple.size());
        assertTrue(tuple.isNull(0));
        assertTrue(tuple.isNull(1));
    }

    @Test
    void isNullReportsEachPosition() {
        Tuple tuple = Tuple.of(1, null, false);

        assertFalse(tuple.isNull(0));
        assertTrue(tuple.isNull(1));
        assertFalse(tuple.isNull(2), "false is a value, not NULL");
    }

    // ---- bounds ----

    @Test
    void getAndIsNullRejectOutOfRangeIndex() {
        Tuple tuple = Tuple.of(1, 2);

        assertThrows(IndexOutOfBoundsException.class, () -> tuple.get(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> tuple.get(2));
        assertThrows(IndexOutOfBoundsException.class, () -> tuple.isNull(2));
    }

    // ---- immutability ----

    @Test
    void laterChangesToCallerListDoNotAffectTuple() {
        List<Object> values = new ArrayList<>(List.of(1, 2));
        Tuple tuple = new Tuple(values);

        values.set(0, 99);
        values.add(3);

        assertEquals(2, tuple.size());
        assertEquals(1, tuple.get(0));
    }

    @Test
    void laterChangesToVarargsArrayDoNotAffectTuple() {
        // Arrays.asList is a VIEW over the array — the constructor's copy is what protects us
        Object[] array = {1, 2};
        Tuple tuple = Tuple.of(array);

        array[0] = 99;

        assertEquals(1, tuple.get(0));
    }

    @Test
    void valuesListCannotBeModified() {
        Tuple tuple = Tuple.of(1, 2);

        assertThrows(UnsupportedOperationException.class, () -> tuple.values().add(3));
        assertThrows(UnsupportedOperationException.class, () -> tuple.values().set(0, 5));
        assertThrows(UnsupportedOperationException.class, () -> tuple.values().remove(0));
    }

    // ---- equality ----

    @Test
    void tuplesWithSameValuesAreEqual() {
        Tuple a = Tuple.of(1, "x", null);
        Tuple b = new Tuple(Arrays.asList(1, "x", null));

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
    }

    @Test
    void tuplesDifferingInValuesOrOrderAreNotEqual() {
        Tuple base = Tuple.of(1, "x");

        assertNotEquals(base, Tuple.of(1, "y"));
        assertNotEquals(base, Tuple.of("x", 1));
        assertNotEquals(base, Tuple.of(1, "x", null));
        assertNotEquals(base, Tuple.of(1, null));
        assertNotEquals(base, null);
        assertNotEquals(base, "not a tuple");
    }

    @Test
    void intAndLongWithSameNumberAreNotEqual() {
        // Integer.equals(Long) is false — the serializer must produce the exact Java type per column
        assertNotEquals(Tuple.of(1), Tuple.of(1L));
    }
}
