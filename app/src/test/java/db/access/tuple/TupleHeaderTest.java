package db.access.tuple;

import db.exception.CorruptTupleException;
import db.exception.StorageException;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static db.access.tuple.TupleHeader.*;
import static org.junit.jupiter.api.Assertions.*;

class TupleHeaderTest {

    /** A valid header for a 3-column row without NULLs (hoff 19). */
    private static TupleHeader plain() {
        return new TupleHeader(INVALID_XID, INVALID_XID, 0, 0, 0, 3, 19);
    }

    /** A valid header for a 3-column row with NULLs (1 bitmap byte, hoff 20). */
    private static TupleHeader withNulls() {
        return new TupleHeader(INVALID_XID, INVALID_XID, 0, 0, HAS_NULLS, 3, 20);
    }

    /** Writes the header into a fresh array of the given length. */
    private static byte[] bytes(TupleHeader header, int length) {
        byte[] data = new byte[length];
        header.writeTo(ByteBuffer.wrap(data));
        return data;
    }

    private static void putShort(byte[] data, int offset, int value) {
        ByteBuffer.wrap(data).putShort(offset, (short) value);
    }

    // ---- constructor: every field must fit in its bytes ----

    @Test
    void acceptsLargestValueOfEveryField() {
        TupleHeader h = new TupleHeader(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE,
                0xFFFF, 0xFFFF, 0xFFFF, 0xFF);

        assertEquals(0xFFFF, h.ctidSlot());
        assertEquals(0xFFFF, h.infomask());
        assertEquals(0xFFFF, h.natts());
        assertEquals(0xFF, h.hoff());
    }

    @Test
    void xidsMayBeAnyInt() {
        // xids become unsigned in Phase 4, so negative ints are legal bit patterns
        assertDoesNotThrow(() -> new TupleHeader(-1, Integer.MIN_VALUE, 0, 0, 0, 1, 19));
    }

    @Test
    void rejectsNegativeCtidPageNo() {
        assertThrows(IllegalArgumentException.class, () -> new TupleHeader(0, 0, -1, 0, 0, 1, 19));
    }

    @Test
    void rejectsTwoByteFieldsOutsideSixteenBits() {
        assertThrows(IllegalArgumentException.class, () -> new TupleHeader(0, 0, 0, 0x10000, 0, 1, 19));
        assertThrows(IllegalArgumentException.class, () -> new TupleHeader(0, 0, 0, -1, 0, 1, 19));
        assertThrows(IllegalArgumentException.class, () -> new TupleHeader(0, 0, 0, 0, 0x10000, 1, 19));
        assertThrows(IllegalArgumentException.class, () -> new TupleHeader(0, 0, 0, 0, -1, 1, 19));
        assertThrows(IllegalArgumentException.class, () -> new TupleHeader(0, 0, 0, 0, 0, 0x10000, 19));
        assertThrows(IllegalArgumentException.class, () -> new TupleHeader(0, 0, 0, 0, 0, -1, 19));
    }

    @Test
    void rejectsHoffOutsideEightBits() {
        assertThrows(IllegalArgumentException.class, () -> new TupleHeader(0, 0, 0, 0, 0, 1, 0x100));
        assertThrows(IllegalArgumentException.class, () -> new TupleHeader(0, 0, 0, 0, 0, 1, -1));
    }

    @Test
    void rejectionMessageIncludesTheValue() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new TupleHeader(0, 0, 0, 0, 0, 70000, 19));
        assertTrue(e.getMessage().contains("70000"), "message should include the value: " + e.getMessage());
    }

    // ---- hasNulls / bitmapSize / expectedHoff ----

    @Test
    void hasNullsReadsOnlyBitZero() {
        assertTrue(withNulls().hasNulls());
        assertFalse(plain().hasNulls());
        assertFalse(new TupleHeader(0, 0, 0, 0, 0xFFFE, 1, 19).hasNulls(), "other bits must not count");
        assertTrue(new TupleHeader(0, 0, 0, 0, 0xFFFF, 1, 20).hasNulls());
    }

    @Test
    void bitmapSizeRoundsUpToWholeBytes() {
        assertEquals(0, bitmapSize(0));
        assertEquals(1, bitmapSize(1));
        assertEquals(1, bitmapSize(8));
        assertEquals(2, bitmapSize(9));
        assertEquals(2, bitmapSize(16));
        assertEquals(3, bitmapSize(17));
        assertEquals(200, bitmapSize(Schema.MAX_COLUMNS));
    }

    @Test
    void expectedHoffAddsBitmapOnlyWithNulls() {
        assertEquals(FIXED_SIZE, expectedHoff(3, false));
        assertEquals(FIXED_SIZE, expectedHoff(Schema.MAX_COLUMNS, false));
        assertEquals(FIXED_SIZE + 1, expectedHoff(3, true));
        assertEquals(FIXED_SIZE + 2, expectedHoff(9, true));
    }

    @Test
    void largestHoffFitsInOneByte() {
        // the reason hoff can be a single byte: MAX_COLUMNS keeps it ≤ 255
        int largest = expectedHoff(Schema.MAX_COLUMNS, true);
        assertEquals(219, largest);
        assertTrue(largest <= 0xFF);
    }

    // ---- writeTo: exact bytes ----

    @Test
    void writesFieldsBigEndianAtDocumentedOffsets() {
        TupleHeader h = new TupleHeader(0x01020304, 0x05060708, 0x090A0B0C, 0x0D0E, 0x0F10, 0x0011, 0x12);

        byte[] expected = {
                0x01, 0x02, 0x03, 0x04,    // 0  xmin
                0x05, 0x06, 0x07, 0x08,    // 4  xmax
                0x09, 0x0A, 0x0B, 0x0C,    // 8  ctidPageNo
                0x0D, 0x0E,                // 12 ctidSlot
                0x0F, 0x10,                // 14 infomask
                0x00, 0x11,                // 16 natts
                0x12                       // 18 hoff
        };
        assertArrayEquals(expected, bytes(h, FIXED_SIZE));
    }

    @Test
    void writesUnsignedMaximumsAsAllOnes() {
        // (short) 0xFFFF is -1 in Java, but the bits on disk must be FF FF
        byte[] data = bytes(new TupleHeader(0, 0, 0, 0xFFFF, 0xFFFF, 0xFFFF, 0xFF), FIXED_SIZE);

        for (int i = CTID_SLOT_OFFSET; i < FIXED_SIZE; i++) {
            assertEquals((byte) 0xFF, data[i], "byte " + i);
        }
    }

    @Test
    void writesOnlyTheFixedNineteenBytes() {
        // catches putInt on a 2-byte field: it would spill into byte 19 (bitmap / first data byte)
        byte[] data = new byte[30];
        Arrays.fill(data, (byte) 0x55);

        withNulls().writeTo(ByteBuffer.wrap(data));

        for (int i = FIXED_SIZE; i < data.length; i++) {
            assertEquals((byte) 0x55, data[i], "byte " + i + " is not part of the header");
        }
    }

    @Test
    void fitsInBufferOfExactlyHeaderSize() {
        assertDoesNotThrow(() -> plain().writeTo(ByteBuffer.wrap(new byte[FIXED_SIZE])));
    }

    @Test
    void doesNotMoveBufferPosition() {
        // absolute puts: the serializer sets the position itself afterwards
        ByteBuffer buffer = ByteBuffer.wrap(new byte[30]);

        plain().writeTo(buffer);

        assertEquals(0, buffer.position());
    }

    // ---- round trip ----

    @Test
    void roundTripsDistinctValuesInEveryField() {
        // distinct non-zero values: if two fields overlap or swap, this fails
        TupleHeader h = new TupleHeader(101, 202, 303, 404, HAS_NULLS | 0x0100, 3, 20);

        assertEquals(h, read(bytes(h, 20)));
    }

    @Test
    void roundTripsUnsignedExtremes() {
        TupleHeader h = new TupleHeader(-1, Integer.MIN_VALUE, Integer.MAX_VALUE,
                0xFFFF, 0xFFFF, Schema.MAX_COLUMNS, expectedHoff(Schema.MAX_COLUMNS, true));

        assertEquals(h, read(bytes(h, h.hoff())));
    }

    @Test
    void roundTripsHeaderWithoutNullsInExactlyNineteenBytes() {
        assertEquals(plain(), read(bytes(plain(), FIXED_SIZE)));
    }

    @Test
    void readIgnoresColumnDataAfterHoff() {
        byte[] data = bytes(withNulls(), 100);
        Arrays.fill(data, 20, 100, (byte) 0x7F);

        assertEquals(withNulls(), read(data));
    }

    // ---- read: bad input ----

    @Test
    void readNullThrowsNpe() {
        assertThrows(NullPointerException.class, () -> read(null));
    }

    @Test
    void readShorterThanHeaderIsCorrupt() {
        assertThrows(CorruptTupleException.class, () -> read(new byte[0]));

        CorruptTupleException e = assertThrows(CorruptTupleException.class, () -> read(new byte[FIXED_SIZE - 1]));
        assertTrue(e.getMessage().contains("18"), "message should include the length: " + e.getMessage());
    }

    @Test
    void allZeroBytesAreCorrupt() {
        // zeroed memory is not a tuple: natts would be 0
        assertThrows(CorruptTupleException.class, () -> read(new byte[FIXED_SIZE]));
    }

    @Test
    void zeroNattsIsCorrupt() {
        byte[] data = bytes(plain(), FIXED_SIZE);
        putShort(data, NATTS_OFFSET, 0);

        assertThrows(CorruptTupleException.class, () -> read(data));
    }

    @Test
    void hasNullsBitFlippedOnIsCorrupt() {
        // without the hoff check, byte 19 (first data byte) would be read as a null bitmap
        byte[] data = bytes(plain(), 25);
        putShort(data, INFOMASK_OFFSET, HAS_NULLS);

        assertThrows(CorruptTupleException.class, () -> read(data));
    }

    @Test
    void hasNullsBitFlippedOffIsCorrupt() {
        byte[] data = bytes(withNulls(), 25);
        putShort(data, INFOMASK_OFFSET, 0);

        assertThrows(CorruptTupleException.class, () -> read(data));
    }

    @Test
    void wrongHoffIsCorruptWithBothValues() {
        byte[] data = bytes(plain(), 25);
        data[HOFF_OFFSET] = 23;

        CorruptTupleException e = assertThrows(CorruptTupleException.class, () -> read(data));
        assertTrue(e.getMessage().contains("23") && e.getMessage().contains("19"),
                "message should include found and expected hoff: " + e.getMessage());
    }

    @Test
    void changedNattsWithNullsIsCorrupt() {
        // 3 → 9 columns needs a 2-byte bitmap, so hoff 20 no longer matches
        byte[] data = bytes(withNulls(), 25);
        putShort(data, NATTS_OFFSET, 9);

        assertThrows(CorruptTupleException.class, () -> read(data));
    }

    @Test
    void bitmapCutOffIsCorrupt() {
        // header promises a bitmap byte at 19, but the array ends at 19
        byte[] data = bytes(withNulls(), FIXED_SIZE);

        assertThrows(CorruptTupleException.class, () -> read(data));
    }

    @Test
    void negativeCtidPageNoIsCorruptNotIllegalArgument() {
        // bytes from disk → corruption; the constructor's IAE would mean "caller bug"
        byte[] data = bytes(plain(), FIXED_SIZE);
        ByteBuffer.wrap(data).putInt(CTID_PAGE_OFFSET, -1);

        assertThrows(CorruptTupleException.class, () -> read(data));
    }

    @Test
    void corruptTupleIsAStorageException() {
        // callers can catch every kind of on-disk damage as StorageException
        StorageException e = assertThrows(StorageException.class, () -> read(new byte[3]));
        assertInstanceOf(CorruptTupleException.class, e);
    }

    @Test
    void readDoesNotModifyItsInput() {
        byte[] data = bytes(withNulls(), 25);
        byte[] copy = data.clone();

        read(data);

        assertArrayEquals(copy, data);
    }
}
