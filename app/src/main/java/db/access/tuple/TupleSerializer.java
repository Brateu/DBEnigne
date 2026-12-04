package db.access.tuple;

// IMPORTS you'll need: java.nio.ByteBuffer, java.nio.charset.StandardCharsets,
//   java.util.ArrayList, java.util.List, static java.util.Objects.requireNonNull,
//   db.exception.CorruptTupleException

import db.exception.CorruptTupleException;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static db.access.tuple.TupleHeader.INVALID_XID;
import static java.util.Objects.requireNonNull;

/*
 * TupleSerializer = Tuple + Schema ⇄ byte[] that goes into HeapPage.insert / comes out of HeapPage.get.
 * Like Postgres heap_form_tuple / heap_deform_tuple.
 *
 *   [ TupleHeader 19B ][ null bitmap if any NULL ][ col 0 ][ col 1 ] ... [ col n-1 ]
 *                                                 ^ hoff
 * Column encodings (big-endian, no padding — Postgres aligns, we don't):
 *   INT      4 bytes   putInt
 *   BIGINT   8 bytes   putLong
 *   BOOLEAN  1 byte    0 = false, 1 = true   (anything else on read = corrupt)
 *   VARCHAR  2-byte unsigned BYTE length + UTF-8 bytes   (length counts bytes, not chars)
 *   NULL     0 bytes — only its bit in the bitmap. That's the point of a bitmap.
 *
 * Null bitmap: bit i SET = column i is NULL. byte i / 8, bit i % 8 (bit 0 = lowest).
 *   e.g. 3 columns, column 1 NULL → one byte 0b0000_0010.
 *   (Postgres is the reverse: set = NOT null. Either works; ours reads more naturally.)
 *
 * The serializer does NOT know about pages: a row too big for a page is HeapFile's check
 * (compare length with page.maxItemSize()).
 *
 * Utility class: static methods only.
 */
public final class TupleSerializer {

    // CONSTRUCTOR — private TupleSerializer() {}   → nobody can instantiate it
    private TupleSerializer() {}

    // CONSTANT — VARCHAR_LENGTH_SIZE = 2   (private static final)
    private static final int VARCHAR_LENGTH_SIZE = 2;

    // METHOD — public static byte[] serialize(Schema schema, Tuple tuple)
    //
    //   Two passes over the columns: first VALIDATE + MEASURE, then allocate exactly once + WRITE.
    //   why: you can't size the array before you know the VARCHAR byte lengths, and you must
    //        not start writing before everything is validated (check before mutating).
    //
    //   STEP 1 — requireNonNull both.
    //
    //   STEP 2 — tuple.size() != schema.columnCount() → IAE with both numbers.
    //
    //   STEP 3 — pass 1, for each i:
    //     value = tuple.get(i), column = schema.column(i)
    //     a) null:
    //          column not nullable → IAE naming the column ("column id is NOT NULL")
    //          else remember hasNulls = true, contributes 0 bytes, continue
    //     b) wrong Java type → IAE naming column, expected type, actual class
    //          column.type().getJavaClass().isInstance(value)   ← that's what javaClass on Type is for
    //     c) fixed-length type → size += type.fixedSize()
    //     d) VARCHAR:
    //          length check: s.codePointCount(0, s.length()) > column.maxLength() → IAE
    //            why code points, not s.length(): SQL counts characters; Java's length() counts
    //            UTF-16 units, so an emoji would count as 2.
    //            and why this guarantees the 2-byte prefix fits: ≤ maxLength code points × 4 bytes
    //            ≤ MAX_VARCHAR_LENGTH × 4 ≤ 65535 — exactly why Column picked 65535 / 4.
    //          encode once: bytes = s.getBytes(StandardCharsets.UTF_8); keep them (e.g. byte[][] encoded
    //            indexed by column) so pass 2 doesn't encode again
    //          size += VARCHAR_LENGTH_SIZE + bytes.length
    //
    //   STEP 4 — build the header:
    //     natts = columnCount, infomask = hasNulls ? HAS_NULLS : 0,
    //     hoff = TupleHeader.expectedHoff(natts, hasNulls),
    //     xmin = xmax = INVALID_XID, ctid = (0, 0) for now
    //
    //   STEP 5 — byte[] out = new byte[hoff + dataSize]; ByteBuffer buf = ByteBuffer.wrap(out)
    //     header.writeTo(buf)
    //     if hasNulls: set the bits at FIXED_SIZE + i / 8   →   out[...] |= (byte) (1 << (i % 8))
    //       (new byte[] starts zeroed, so you only ever SET bits)
    //
    //   STEP 6 — pass 2: buf.position(hoff), then RELATIVE puts per non-null column
    //     (relative = buffer tracks the position for you; natural for variable-length data)
    //     INT putInt, BIGINT putLong, BOOLEAN put((byte) (b ? 1 : 0)),
    //     VARCHAR putShort((short) len) then put(bytes)
    //     a switch over column.type() — the compiler warns if you forget an enum case
    //
    //   STEP 7 — return out.  (sanity: buf.position() == out.length here; worth an assert while developing)

    public static byte[] serialize(Schema schema, Tuple tuple) {
        requireNonNull(schema, "schema must not be null");
        requireNonNull(tuple, "tuple must not be null");
        if (tuple.size() != schema.columnCount()) {
            throw new IllegalArgumentException("tuple size " + tuple.size() + " does not match schema count " + schema.columnCount());
        }


        int dataSize = 0;
        boolean hasNull = false;
        byte[][] encoded = new byte[schema.columnCount()][];
        for (int i = 0; i < tuple.size(); i++) {
            Object value = tuple.get(i);
            Column column = schema.column(i);
            if (value == null) {
                hasNull = true;
                if (!column.nullable()) {
                    throw new IllegalArgumentException("column " + column.name() + " is NOT NULL but value is null");
                }
                continue;
            }

            if (!column.type().getJavaClass().isInstance(value)) {
                throw new IllegalArgumentException("column " + column.name() + " expected type " + column.type().getJavaClass().getSimpleName() + " but got " + value.getClass().getSimpleName());
            }
            switch (column.type()) {
                case INT, BIGINT, BOOLEAN:
                    dataSize += column.type().fixedSize();
                    break;
                case VARCHAR:
                    String s = (String) value;
                    int characters = s.codePointCount(0, s.length());
                    if (characters > column.maxLength()) {
                        throw new IllegalArgumentException("column " + column.name() + " exceeds max length " + column.maxLength() + " but got " + characters);
                    }
                    encoded[i] = s.getBytes(StandardCharsets.UTF_8);
                    dataSize += VARCHAR_LENGTH_SIZE + encoded[i].length;
                    break;

            }
        }

        int natts = schema.columnCount();
        int infomask = hasNull ? TupleHeader.HAS_NULLS : 0;
        int hoff = TupleHeader.expectedHoff(natts, hasNull);
        TupleHeader header = new TupleHeader(INVALID_XID, INVALID_XID, 0, 0, infomask, natts, hoff);

        byte[] out = new byte[dataSize + hoff];
        ByteBuffer buf = ByteBuffer.wrap(out);
        header.writeTo(buf);
        buf.position(hoff);


        for (int i = 0; i < natts; i++) {
            if (tuple.isNull(i)) {
                out[TupleHeader.FIXED_SIZE + i / 8] |= (byte) (1 << (i % 8));
                continue;
            }
            switch (schema.column(i).type()) {
                case INT:
                    buf.putInt((Integer) tuple.get(i));
                    break;
                case BIGINT:
                    buf.putLong((Long) tuple.get(i));
                    break;
                case BOOLEAN:
                    buf.put((byte) ((Boolean) tuple.get(i) ? 1 : 0));
                    break;
                case VARCHAR:
                    byte[] bytes = encoded[i];
                    buf.putShort((short) bytes.length);
                    buf.put(bytes);
                    break;
            }
        }

        return out;

    }

    // METHOD — public static Tuple deserialize(Schema schema, byte[] data)
    //
    //   Everything wrong in here means the BYTES are bad (they came from disk) → CorruptTupleException,
    //   except null arguments → NPE. The message should say what was expected vs found.
    //
    //   STEP 1 — requireNonNull both.
    //
    //   STEP 2 — header = TupleHeader.read(data)   (it already checks length, natts, hoff)
    //
    //   STEP 3 — header.natts() != schema.columnCount() → corrupt (for now)
    //     later (ALTER TABLE ADD COLUMN): natts < columnCount is legal — Postgres reads the missing
    //     trailing columns as NULL/default instead of rewriting every row. Not needed yet.
    //
    //   STEP 4 — ByteBuffer buf = ByteBuffer.wrap(data); buf.position(header.hoff())
    //     List<Object> values = new ArrayList<>(natts)
    //
    //   STEP 5 — for each i:
    //     isNull = header.hasNulls() && bit i is set:  (data[FIXED_SIZE + i / 8] & (1 << (i % 8))) != 0
    //     a) isNull:
    //          column not nullable → corrupt (a NOT NULL column can't have been written as NULL)
    //          values.add(null), continue
    //     b) before EVERY read: buf.remaining() < needed bytes → corrupt ("truncated at column <name>")
    //          tip: a small private helper requireBytes(buf, n, column) keeps this to one line per case
    //          (without it, ByteBuffer throws BufferUnderflowException — unchecked, unhelpful message)
    //     c) switch on type:
    //          INT getInt, BIGINT getLong
    //          BOOLEAN get(): 0 → false, 1 → true, else corrupt
    //          VARCHAR: len = getShort() & 0xFFFF; requireBytes(len); byte[] b = new byte[len]; buf.get(b);
    //                   new String(b, StandardCharsets.UTF_8)
    //          (VARCHAR maxLength is NOT re-checked on read — it was enforced on write)
    //
    //   STEP 6 — buf.hasRemaining() → corrupt ("N trailing bytes")
    //     why: if bytes are left over, our idea of the layout is wrong — better to fail loudly.
    //
    //   STEP 7 — return new Tuple(values)
    //
    //   Round-trip property (the main test): deserialize(s, serialize(s, t)).equals(t) for every valid t.

    public static Tuple deserialize(Schema schema, byte[] data) {
        requireNonNull(schema, "schema must not be null");
        requireNonNull(data, "data must not be null");
        TupleHeader header = TupleHeader.read(data);
        if (header.natts() != schema.columnCount()) {
            throw new CorruptTupleException("expected " + schema.columnCount() + " columns but found " + header.natts());
        }
        ByteBuffer buf = ByteBuffer.wrap(data);
        buf.position(header.hoff());
        List<Object> values = new ArrayList<>(header.natts());

        for (int i = 0; i < header.natts(); i++) {
            Column column = schema.column(i);
            boolean isNull = header.hasNulls() && (data[TupleHeader.FIXED_SIZE + i / 8] & (1 << (i % 8))) != 0;
            if (isNull) {
                if (!column.nullable()) {
                    throw new CorruptTupleException("column " + column.name() + " is NOT NULL but found NULL");
                }
                values.add(null);
                continue;
            }
            switch (schema.column(i).type()) {
                case INT:
                    requireBytes(buf, Integer.BYTES, column);
                    values.add(buf.getInt());
                    break;
                case BIGINT:
                    requireBytes(buf, Long.BYTES, column);
                    values.add(buf.getLong());
                    break;
                case BOOLEAN:
                    requireBytes(buf, Byte.BYTES, column);
                    byte b = buf.get();
                    if (b == 0) {
                        values.add(false);
                    } else if (b == 1) {
                        values.add(true);
                    } else {
                        throw new CorruptTupleException("column " + column.name() + " expected BOOLEAN but found " + b);
                    }
                    break;
                case VARCHAR:
                    requireBytes(buf, Short.BYTES, column);
                    int len = buf.getShort() & 0xFFFF;
                    requireBytes(buf, len, column);
                    byte[] bArr = new byte[len];
                    buf.get(bArr);
                    values.add(new String(bArr, StandardCharsets.UTF_8));
                    break;
            }
        }
        if (buf.hasRemaining()) {
            throw new CorruptTupleException("expected " + buf.remaining() + " trailing bytes but found " + buf.remaining());
        }
        return new Tuple(values);
    }

    private static void requireBytes(ByteBuffer buf, int n, Column column) {
        if (buf.remaining() < n) {
            throw new CorruptTupleException("column " + column.name() + " truncated: expected " + n + " bytes but only " + buf.remaining() + " remaining");
        }
    }
}
