package db.access.tuple;

import db.exception.CorruptTupleException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static db.access.tuple.TupleHeader.*;
import static org.junit.jupiter.api.Assertions.*;

class TupleSerializerTest {

    /** users(id INT NOT NULL, name VARCHAR(20), active BOOLEAN) — the running example. */
    private static final Schema USERS = new Schema(List.of(
            Column.of("id", Type.INT, false),
            Column.varchar("name", 20, true),
            Column.of("active", Type.BOOLEAN, true)));

    /** Header bytes 0–13 (xmin, xmax, ctid) are all zero in Phase 1. */
    private static final String ZERO_MVCC = "00 00 00 00  00 00 00 00  00 00 00 00  00 00";

    /** "00 03 61" → {0x00, 0x03, 0x61}; whitespace is ignored. */
    private static byte[] hex(String s) {
        String digits = s.replaceAll("\\s+", "");
        byte[] out = new byte[digits.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(digits.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static Schema single(Column column) {
        return new Schema(List.of(column));
    }

    /** The column-data part of a serialized row (everything from hoff on). */
    private static byte[] data(byte[] row) {
        int hoff = row[HOFF_OFFSET] & 0xFF;
        return Arrays.copyOfRange(row, hoff, row.length);
    }

    // ---- exact bytes: the examples from the layout walkthrough ----

    @Test
    void rowWithoutNullsHasNoBitmap() {
        byte[] expected = hex(ZERO_MVCC
                + "00 00"           // infomask: HAS_NULLS off
                + "00 03"           // natts 3
                + "13"              // hoff 19 — data right after the header
                + "00 00 00 07"     // id = 7
                + "00 03 61 6E 61"  // name = "ana" (2-byte length + UTF-8)
                + "01");            // active = true

        assertArrayEquals(expected, TupleSerializer.serialize(USERS, Tuple.of(7, "ana", true)));
    }

    @Test
    void nullInMiddleColumnTakesNoDataBytes() {
        byte[] expected = hex(ZERO_MVCC
                + "00 01"           // infomask: HAS_NULLS
                + "00 03"           // natts 3
                + "14"              // hoff 20 = 19 + 1 bitmap byte
                + "02"              // bitmap 0000 0010 → column 1 (name) is NULL
                + "00 00 00 07"     // id = 7
                + "01");            // active = true — name contributed nothing

        assertArrayEquals(expected, TupleSerializer.serialize(USERS, Tuple.of(7, null, true)));
    }

    @Test
    void nullInLastColumn() {
        byte[] expected = hex(ZERO_MVCC
                + "00 01  00 03  14"
                + "04"              // bitmap 0000 0100 → column 2 (active) is NULL
                + "00 00 00 07"
                + "00 03 61 6E 61");

        assertArrayEquals(expected, TupleSerializer.serialize(USERS, Tuple.of(7, "ana", null)));
    }

    @Test
    void allNullableColumnsNullIsJustHeaderAndBitmap() {
        Schema schema = new Schema(List.of(
                Column.of("a", Type.INT, true),
                Column.of("b", Type.BIGINT, true),
                Column.varchar("c", 5, true)));

        byte[] expected = hex(ZERO_MVCC + "00 01  00 03  14" + "07");   // bitmap 0000 0111, no data

        assertArrayEquals(expected, TupleSerializer.serialize(schema, Tuple.of(null, null, null)));
    }

    // ---- header written by serialize ----

    @Test
    void headerIsReadableAndDescribesTheRow() {
        byte[] row = TupleSerializer.serialize(USERS, Tuple.of(7, null, true));

        TupleHeader header = TupleHeader.read(row);   // must pass all of read()'s corruption checks

        assertEquals(INVALID_XID, header.xmin());
        assertEquals(INVALID_XID, header.xmax());
        assertEquals(0, header.ctidPageNo());
        assertEquals(0, header.ctidSlot());
        assertEquals(3, header.natts());
        assertTrue(header.hasNulls());
        assertEquals(20, header.hoff());
    }

    @Test
    void lengthIsExactlyHeaderPlusData() {
        // no slack at the end: pass 1's size must equal what pass 2 writes
        assertEquals(19 + 4 + 5 + 1, TupleSerializer.serialize(USERS, Tuple.of(7, "ana", true)).length);
        assertEquals(20 + 4 + 1, TupleSerializer.serialize(USERS, Tuple.of(7, null, true)).length);
    }

    // ---- null bitmap across several bytes ----

    @Test
    void bitmapSpansTwoBytesForTenColumns() {
        List<Column> columns = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            columns.add(Column.of("c" + i, Type.INT, true));
        }
        Object[] values = {null, 1, 2, 3, 4, 5, 6, null, null, null};   // NULL at 0, 7, 8, 9

        byte[] row = TupleSerializer.serialize(new Schema(columns), Tuple.of(values));

        assertEquals(21, row[HOFF_OFFSET], "19 + 2 bitmap bytes");
        assertEquals((byte) 0b1000_0001, row[19], "byte 19: columns 0 and 7");
        assertEquals((byte) 0b0000_0011, row[20], "byte 20: columns 8 (bit 0) and 9 (bit 1)");
        assertEquals(21 + 6 * 4, row.length);
    }

    @Test
    void widestSchemaWithNullsUsesTwoHundredBitmapBytes() {
        List<Column> columns = new ArrayList<>();
        Object[] values = new Object[Schema.MAX_COLUMNS];
        for (int i = 0; i < Schema.MAX_COLUMNS; i++) {
            columns.add(Column.of("c" + i, Type.INT, true));
            values[i] = (i == Schema.MAX_COLUMNS - 1) ? null : i;   // only the very last column is NULL
        }

        byte[] row = TupleSerializer.serialize(new Schema(columns), Tuple.of(values));

        assertEquals(219, row[HOFF_OFFSET] & 0xFF, "hoff above 127 must survive as an unsigned byte");
        assertEquals((byte) 0b1000_0000, row[19 + 199], "column 1599 = byte 199 of the bitmap, bit 7");
        assertEquals(219 + 1599 * 4, row.length);
    }

    // ---- value encodings ----

    @Test
    void intIsFourBytesBigEndianTwosComplement() {
        Schema schema = single(Column.of("x", Type.INT, false));

        assertArrayEquals(hex("FF FF FF FF"), data(TupleSerializer.serialize(schema, Tuple.of(-1))));
        assertArrayEquals(hex("80 00 00 00"), data(TupleSerializer.serialize(schema, Tuple.of(Integer.MIN_VALUE))));
        assertArrayEquals(hex("12 34 56 78"), data(TupleSerializer.serialize(schema, Tuple.of(0x12345678))));
    }

    @Test
    void bigintIsEightBytesBigEndian() {
        Schema schema = single(Column.of("x", Type.BIGINT, false));

        assertArrayEquals(hex("01 02 03 04 05 06 07 08"),
                data(TupleSerializer.serialize(schema, Tuple.of(0x0102030405060708L))));
        assertArrayEquals(hex("80 00 00 00 00 00 00 00"),
                data(TupleSerializer.serialize(schema, Tuple.of(Long.MIN_VALUE))));
    }

    @Test
    void booleanIsOneByteZeroOrOne() {
        Schema schema = single(Column.of("x", Type.BOOLEAN, false));

        assertArrayEquals(hex("00"), data(TupleSerializer.serialize(schema, Tuple.of(false))));
        assertArrayEquals(hex("01"), data(TupleSerializer.serialize(schema, Tuple.of(true))));
    }

    @Test
    void emptyStringIsJustAZeroLengthPrefix() {
        // '' is a value, not NULL: it has a length (0) and no bitmap bit
        byte[] row = TupleSerializer.serialize(single(Column.varchar("s", 5, true)), Tuple.of(""));

        assertEquals(0, row[INFOMASK_OFFSET + 1] & HAS_NULLS);
        assertArrayEquals(hex("00 00"), data(row));
    }

    @Test
    void varcharLengthPrefixCountsUtf8BytesNotCharacters() {
        Schema schema = single(Column.varchar("s", 10, false));

        // é = U+00E9 → 2 bytes in UTF-8
        assertArrayEquals(hex("00 02 C3 A9"), data(TupleSerializer.serialize(schema, Tuple.of("é"))));
        // 😀 = U+1F600 → 4 bytes in UTF-8 (and 2 Java chars)
        assertArrayEquals(hex("00 04 F0 9F 98 80"), data(TupleSerializer.serialize(schema, Tuple.of("😀"))));
    }

    @Test
    void longestVarcharUsesUnsignedLengthPrefix() {
        // MAX_VARCHAR_LENGTH 4-byte characters = 65532 bytes → prefix FF FC, above Short.MAX_VALUE
        String s = "😀".repeat(Column.MAX_VARCHAR_LENGTH);
        Schema schema = single(Column.varchar("s", Column.MAX_VARCHAR_LENGTH, false));

        byte[] row = TupleSerializer.serialize(schema, Tuple.of(s));

        assertEquals((byte) 0xFF, row[19]);
        assertEquals((byte) 0xFC, row[20]);
        assertEquals(19 + 2 + 65532, row.length);
    }

    // ---- VARCHAR maxLength ----

    @Test
    void varcharAtMaxLengthIsAccepted() {
        assertDoesNotThrow(() -> TupleSerializer.serialize(single(Column.varchar("s", 3, false)), Tuple.of("abc")));
    }

    @Test
    void varcharOverMaxLengthIsRejectedWithColumnName() {
        Schema schema = single(Column.varchar("nick", 3, false));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TupleSerializer.serialize(schema, Tuple.of("abcd")));
        assertTrue(e.getMessage().contains("nick"), "message should name the column: " + e.getMessage());
    }

    @Test
    void maxLengthCountsCharactersNotJavaChars() {
        // "😀😀" has length() 4 but is 2 characters — SQL VARCHAR(2) must accept it
        Schema schema = single(Column.varchar("s", 2, false));

        assertDoesNotThrow(() -> TupleSerializer.serialize(schema, Tuple.of("😀😀")));
        assertThrows(IllegalArgumentException.class, () -> TupleSerializer.serialize(schema, Tuple.of("😀😀😀")));
    }

    // ---- invalid input ----

    @Test
    void nullArgumentsThrowNpe() {
        assertThrows(NullPointerException.class, () -> TupleSerializer.serialize(null, Tuple.of(1)));
        assertThrows(NullPointerException.class, () -> TupleSerializer.serialize(USERS, null));
    }

    @Test
    void valueCountMustMatchColumnCount() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TupleSerializer.serialize(USERS, Tuple.of(7, "ana")));
        assertTrue(e.getMessage().contains("2") && e.getMessage().contains("3"),
                "message should include both counts: " + e.getMessage());

        assertThrows(IllegalArgumentException.class,
                () -> TupleSerializer.serialize(USERS, Tuple.of(7, "ana", true, 1)));
    }

    @Test
    void nullInNotNullColumnIsRejectedWithColumnName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TupleSerializer.serialize(USERS, Tuple.of(null, "ana", true)));
        assertTrue(e.getMessage().contains("id"), "message should name the column: " + e.getMessage());
    }

    @Test
    void wrongJavaTypeIsRejectedWithColumnName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TupleSerializer.serialize(USERS, Tuple.of("7", "ana", true)));
        assertTrue(e.getMessage().contains("id"), "message should name the column: " + e.getMessage());
    }

    @Test
    void numericTypesAreNotConvertedImplicitly() {
        // Long for INT and Integer for BIGINT are both wrong — the analyzer converts, not the serializer
        assertThrows(IllegalArgumentException.class,
                () -> TupleSerializer.serialize(single(Column.of("x", Type.INT, false)), Tuple.of(7L)));
        assertThrows(IllegalArgumentException.class,
                () -> TupleSerializer.serialize(single(Column.of("x", Type.BIGINT, false)), Tuple.of(7)));
    }

    @Test
    void otherWrongTypesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> TupleSerializer.serialize(single(Column.of("x", Type.BOOLEAN, false)), Tuple.of(1)));
        assertThrows(IllegalArgumentException.class,
                () -> TupleSerializer.serialize(single(Column.varchar("x", 5, false)), Tuple.of(5)));
    }

    @Test
    void invalidLastColumnStillRejectsTheWholeRow() {
        // validation covers every column before anything is built
        assertThrows(IllegalArgumentException.class,
                () -> TupleSerializer.serialize(USERS, Tuple.of(7, "ana", "yes")));
    }

    @Test
    void serializeDoesNotChangeTheTuple() {
        Tuple tuple = Tuple.of(7, "ana", null);

        TupleSerializer.serialize(USERS, tuple);

        assertEquals(Tuple.of(7, "ana", null), tuple);
    }

    // =====================================================================
    // deserialize
    // =====================================================================

    private static Tuple roundTrip(Schema schema, Tuple tuple) {
        return TupleSerializer.deserialize(schema, TupleSerializer.serialize(schema, tuple));
    }

    // ---- decoding known bytes (independent of serialize) ----

    @Test
    void decodesTheWalkthroughBytes() {
        byte[] row = hex(ZERO_MVCC + "00 01  00 03  14" + "04" + "00 00 00 07" + "00 03 61 6E 61");

        assertEquals(Tuple.of(7, "ana", null), TupleSerializer.deserialize(USERS, row));
    }

    @Test
    void decodesRowWithoutBitmap() {
        byte[] row = hex(ZERO_MVCC + "00 00  00 03  13" + "00 00 00 07" + "00 03 61 6E 61" + "01");

        assertEquals(Tuple.of(7, "ana", true), TupleSerializer.deserialize(USERS, row));
    }

    // ---- round trip ----

    @Test
    void usersRowsRoundTrip() {
        for (Tuple t : List.of(
                Tuple.of(7, "ana", true),
                Tuple.of(7, null, true),
                Tuple.of(7, "ana", null),
                Tuple.of(0, null, null),
                Tuple.of(-1, "", false))) {
            assertEquals(t, roundTrip(USERS, t), "round trip of " + t);
        }
    }

    @Test
    void decodedValuesHaveTheExactJavaType() {
        // Integer(7) is not equal to Long(7): the reader must box to the column's type
        Schema schema = new Schema(List.of(
                Column.of("i", Type.INT, false),
                Column.of("l", Type.BIGINT, false),
                Column.of("b", Type.BOOLEAN, false),
                Column.varchar("s", 5, false)));

        Tuple decoded = roundTrip(schema, Tuple.of(7, 7L, true, "x"));

        assertInstanceOf(Integer.class, decoded.get(0));
        assertInstanceOf(Long.class, decoded.get(1));
        assertInstanceOf(Boolean.class, decoded.get(2));
        assertInstanceOf(String.class, decoded.get(3));
    }

    @Test
    void numericExtremesRoundTrip() {
        Schema ints = single(Column.of("x", Type.INT, false));
        for (int v : new int[]{0, 1, -1, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            assertEquals(Tuple.of(v), roundTrip(ints, Tuple.of(v)));
        }
        Schema longs = single(Column.of("x", Type.BIGINT, false));
        for (long v : new long[]{0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE}) {
            assertEquals(Tuple.of(v), roundTrip(longs, Tuple.of(v)));
        }
    }

    @Test
    void stringsRoundTripIncludingMultiByteCharacters() {
        Schema schema = single(Column.varchar("s", 10, true));

        for (String s : List.of("", "a", "é", "😀", "ćevapi 😀", "日本語")) {
            assertEquals(Tuple.of(s), roundTrip(schema, Tuple.of(s)), "round trip of '" + s + "'");
        }
    }

    @Test
    void longestVarcharRoundTrips() {
        // length prefix FF FC must be read back as unsigned 65532, not as -4
        String s = "😀".repeat(Column.MAX_VARCHAR_LENGTH);
        Schema schema = single(Column.varchar("s", Column.MAX_VARCHAR_LENGTH, false));

        assertEquals(Tuple.of(s), roundTrip(schema, Tuple.of(s)));
    }

    @Test
    void nullsAroundBitmapByteBoundaryRoundTrip() {
        List<Column> columns = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            columns.add(Column.of("c" + i, Type.INT, true));
        }
        Tuple t = Tuple.of(null, 1, 2, 3, 4, 5, 6, null, null, 9);   // NULL at 0, 7, 8

        assertEquals(t, roundTrip(new Schema(columns), t));
    }

    @Test
    void widestRowRoundTrips() {
        List<Column> columns = new ArrayList<>();
        Object[] values = new Object[Schema.MAX_COLUMNS];
        for (int i = 0; i < Schema.MAX_COLUMNS; i++) {
            columns.add(Column.of("c" + i, Type.BIGINT, true));
            values[i] = (i % 3 == 0) ? null : (long) i;
        }
        Tuple t = Tuple.of(values);

        assertEquals(t, roundTrip(new Schema(columns), t));
    }

    @Test
    void randomRowsRoundTrip() {
        // model-based: random schemas and rows, fixed seed so a failure is reproducible
        java.util.Random random = new java.util.Random(42);
        Type[] types = Type.values();

        for (int run = 0; run < 2000; run++) {
            int n = 1 + random.nextInt(20);
            List<Column> columns = new ArrayList<>();
            Object[] values = new Object[n];
            for (int i = 0; i < n; i++) {
                Type type = types[random.nextInt(types.length)];
                boolean nullable = random.nextBoolean();
                columns.add(type == Type.VARCHAR
                        ? Column.varchar("c" + i, 8, nullable)
                        : Column.of("c" + i, type, nullable));
                if (nullable && random.nextInt(4) == 0) {
                    values[i] = null;
                    continue;
                }
                values[i] = switch (type) {
                    case INT -> random.nextInt();
                    case BIGINT -> random.nextLong();
                    case BOOLEAN -> random.nextBoolean();
                    case VARCHAR -> "x".repeat(random.nextInt(9));
                };
            }
            Schema schema = new Schema(columns);
            Tuple t = Tuple.of(values);

            assertEquals(t, roundTrip(schema, t), "run " + run + ": " + schema + " " + t);
        }
    }

    // ---- deserialize: bad input ----

    @Test
    void deserializeNullArgumentsThrowNpe() {
        byte[] row = TupleSerializer.serialize(USERS, Tuple.of(7, "ana", true));

        assertThrows(NullPointerException.class, () -> TupleSerializer.deserialize(null, row));
        assertThrows(NullPointerException.class, () -> TupleSerializer.deserialize(USERS, null));
    }

    @Test
    void badHeaderIsCorrupt() {
        // TupleHeader.read's checks apply: too short for a header
        assertThrows(CorruptTupleException.class, () -> TupleSerializer.deserialize(USERS, new byte[5]));
    }

    @Test
    void columnCountDifferentFromSchemaIsCorrupt() {
        Schema twoColumns = new Schema(List.of(Column.of("a", Type.INT, false), Column.of("b", Type.INT, false)));
        byte[] row = TupleSerializer.serialize(twoColumns, Tuple.of(1, 2));

        CorruptTupleException e = assertThrows(CorruptTupleException.class,
                () -> TupleSerializer.deserialize(USERS, row));
        assertTrue(e.getMessage().contains("2") && e.getMessage().contains("3"),
                "message should include both counts: " + e.getMessage());
    }

    @Test
    void nullBitOnNotNullColumnIsCorrupt() {
        byte[] row = TupleSerializer.serialize(USERS, Tuple.of(7, null, true));
        row[19] |= 0b0000_0001;   // mark column 0 (id, NOT NULL) as NULL

        CorruptTupleException e = assertThrows(CorruptTupleException.class,
                () -> TupleSerializer.deserialize(USERS, row));
        assertTrue(e.getMessage().contains("id"), "message should name the column: " + e.getMessage());
    }

    @Test
    void booleanByteOtherThanZeroOrOneIsCorrupt() {
        Schema schema = single(Column.of("flag", Type.BOOLEAN, false));
        byte[] row = TupleSerializer.serialize(schema, Tuple.of(true));
        row[row.length - 1] = 2;

        CorruptTupleException e = assertThrows(CorruptTupleException.class,
                () -> TupleSerializer.deserialize(schema, row));
        assertTrue(e.getMessage().contains("flag"), "message should name the column: " + e.getMessage());
    }

    @Test
    void truncatedFixedLengthValuesAreCorruptNotBufferUnderflow() {
        // without requireBytes, ByteBuffer would throw BufferUnderflowException here
        for (Column column : List.of(
                Column.of("i", Type.INT, false),
                Column.of("l", Type.BIGINT, false),
                Column.of("b", Type.BOOLEAN, false))) {
            Schema schema = single(column);
            Object value = column.type() == Type.INT ? (Object) 1 : column.type() == Type.BIGINT ? (Object) 1L : true;
            byte[] row = TupleSerializer.serialize(schema, Tuple.of(value));
            byte[] cut = Arrays.copyOf(row, row.length - 1);

            CorruptTupleException e = assertThrows(CorruptTupleException.class,
                    () -> TupleSerializer.deserialize(schema, cut), column.type().toString());
            assertTrue(e.getMessage().contains(column.name()), "message should name the column: " + e.getMessage());
        }
    }

    @Test
    void truncatedVarcharLengthPrefixIsCorrupt() {
        Schema schema = single(Column.varchar("s", 5, false));
        byte[] row = TupleSerializer.serialize(schema, Tuple.of("ab"));

        assertThrows(CorruptTupleException.class,
                () -> TupleSerializer.deserialize(schema, Arrays.copyOf(row, FIXED_SIZE + 1)));
    }

    @Test
    void varcharLengthPrefixLargerThanRemainingBytesIsCorrupt() {
        // damaged prefix FF FF claims 65535 bytes, only 2 are there
        Schema schema = single(Column.varchar("s", 5, false));
        byte[] row = TupleSerializer.serialize(schema, Tuple.of("ab"));
        row[19] = (byte) 0xFF;
        row[20] = (byte) 0xFF;

        assertThrows(CorruptTupleException.class, () -> TupleSerializer.deserialize(schema, row));
    }

    @Test
    void varcharLengthPrefixTooSmallLeavesTrailingBytes() {
        // prefix says 1 instead of 2 → one byte is left over after the last column
        Schema schema = single(Column.varchar("s", 5, false));
        byte[] row = TupleSerializer.serialize(schema, Tuple.of("ab"));
        row[20] = 1;

        assertThrows(CorruptTupleException.class, () -> TupleSerializer.deserialize(schema, row));
    }

    @Test
    void trailingBytesAreCorruptWithCount() {
        byte[] row = TupleSerializer.serialize(USERS, Tuple.of(7, "ana", true));
        byte[] padded = Arrays.copyOf(row, row.length + 3);

        CorruptTupleException e = assertThrows(CorruptTupleException.class,
                () -> TupleSerializer.deserialize(USERS, padded));
        assertTrue(e.getMessage().contains("3"), "message should include the count: " + e.getMessage());
    }

    @Test
    void everyTruncationOfAValidRowIsCorrupt() {
        // cut the row at every possible length: always CorruptTupleException, never another exception
        byte[] row = TupleSerializer.serialize(USERS, Tuple.of(7, null, true));

        for (int length = 0; length < row.length; length++) {
            byte[] cut = Arrays.copyOf(row, length);
            assertThrows(CorruptTupleException.class, () -> TupleSerializer.deserialize(USERS, cut),
                    "truncated to " + length + " bytes");
        }
    }

    @Test
    void randomByteDamageNeverEscapesAsAnotherException() {
        // fuzzing: a damaged row either still decodes (e.g. a changed digit of id) or is
        // reported as corrupt — never IndexOutOfBounds, BufferUnderflow, NPE, IAE...
        java.util.Random random = new java.util.Random(7);
        byte[] original = TupleSerializer.serialize(USERS, Tuple.of(7, "ana", null));

        for (int run = 0; run < 5000; run++) {
            byte[] damaged = original.clone();
            int flips = 1 + random.nextInt(3);
            for (int f = 0; f < flips; f++) {
                damaged[random.nextInt(damaged.length)] ^= (byte) (1 << random.nextInt(8));
            }
            try {
                TupleSerializer.deserialize(USERS, damaged);
            } catch (CorruptTupleException expected) {
                // fine
            } catch (RuntimeException other) {
                fail("run " + run + ": " + other + " for bytes " + Arrays.toString(damaged));
            }
        }
    }

    @Test
    void deserializeDoesNotModifyItsInput() {
        byte[] row = TupleSerializer.serialize(USERS, Tuple.of(7, "ana", null));
        byte[] copy = row.clone();

        TupleSerializer.deserialize(USERS, row);

        assertArrayEquals(copy, row);
    }
}
