package db.access.tuple;

import db.exception.CorruptTupleException;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static db.access.tuple.TupleHeader.INVALID_XID;
import static java.util.Objects.requireNonNull;

/**
 * Converts table rows to and from the bytes stored on heap pages.
 *
 * <p>A stored row consists of a {@link TupleHeader}, an optional null bitmap with one bit per
 * column, and the non-NULL values in column order. INT and BIGINT values are stored big-endian,
 * BOOLEAN as one byte, and VARCHAR as a two-byte length followed by UTF-8 bytes. A NULL value takes
 * no space beyond its bit in the bitmap.
 */
public final class TupleSerializer {
    /** Not instantiable; all methods are static. */
    private TupleSerializer() {}

    private static final int VARCHAR_LENGTH_SIZE = 2;

    /**
     * Encodes a row as bytes, checking it against the schema.
     *
     * <p>The result is ready to be stored on a page. Transaction fields in the header are left
     * empty.
     *
     * @param schema schema of the table
     * @param tuple row values in column order
     * @return the stored form of the row
     * @throws NullPointerException if {@code schema} or {@code tuple} is null
     * @throws IllegalArgumentException if the tuple has the wrong number of values, a NOT NULL
     *     column holds NULL, a value has the wrong Java type, or a VARCHAR value is longer than its
     *     column allows
     */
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

    /**
     * Decodes the bytes of a stored row.
     *
     * @param schema schema the row was written with
     * @param data stored form of the row
     * @return the row values in column order
     * @throws NullPointerException if {@code schema} or {@code data} is null
     * @throws CorruptTupleException if the bytes are damaged or do not match the schema
     */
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

    /** Throws CorruptTupleException if fewer than {@code n} bytes are left for the column. */
    private static void requireBytes(ByteBuffer buf, int n, Column column) {
        if (buf.remaining() < n) {
            throw new CorruptTupleException("column " + column.name() + " truncated: expected " + n + " bytes but only " + buf.remaining() + " remaining");
        }
    }
}
