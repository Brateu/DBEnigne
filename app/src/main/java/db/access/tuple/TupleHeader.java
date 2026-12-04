package db.access.tuple;

import db.exception.CorruptTupleException;

import java.nio.ByteBuffer;

import static java.util.Objects.requireNonNull;

/**
 * Header stored at the start of every row on disk.
 *
 * <p>The header takes 19 bytes and is followed by a null bitmap when the row contains NULLs, and
 * then by the column values. Its fields sit at fixed offsets, so they can be read or changed in
 * place without decoding the rest of the row.
 *
 * @param xmin id of the transaction that created this row version, or {@link #INVALID_XID}
 * @param xmax id of the transaction that deleted or replaced it, or {@link #INVALID_XID}
 * @param ctidPageNo page number of the newer version of this row
 * @param ctidSlot slot of the newer version of this row
 * @param infomask flag bits, such as {@link #HAS_NULLS}
 * @param natts number of columns stored in the row
 * @param hoff offset at which the column values start
 */
public record TupleHeader(int xmin, int xmax, int ctidPageNo, int ctidSlot, int infomask, int natts, int hoff) {
    /** Byte offset of {@code xmin}. */
    public static final int XMIN_OFFSET = 0;

    /** Byte offset of {@code xmax}. */
    public static final int XMAX_OFFSET = 4;

    /** Byte offset of {@code ctidPageNo}. */
    public static final int CTID_PAGE_OFFSET = 8;

    /** Byte offset of {@code ctidSlot}. */
    public static final int CTID_SLOT_OFFSET = 12;

    /** Byte offset of {@code infomask}. */
    public static final int INFOMASK_OFFSET = 14;

    /** Byte offset of {@code natts}. */
    public static final int NATTS_OFFSET = 16;

    /** Byte offset of {@code hoff}. */
    public static final int HOFF_OFFSET = 18;

    /** Size of the header without the null bitmap, which is also the offset of the bitmap. */
    public static final int FIXED_SIZE = 19;

    /** Transaction id meaning "no transaction". */
    public static final int INVALID_XID = 0;

    /** Flag in {@code infomask} that is set when the row has a null bitmap. */
    public static final int HAS_NULLS = 0x0001;

    /**
     * Creates a header.
     *
     * @param xmin id of the transaction that created this row version, or {@link #INVALID_XID}
     * @param xmax id of the transaction that deleted or replaced it, or {@link #INVALID_XID}
     * @param ctidPageNo page number of the newer version of this row
     * @param ctidSlot slot of the newer version of this row
     * @param infomask flag bits, such as {@link #HAS_NULLS}
     * @param natts number of columns stored in the row
     * @param hoff offset at which the column values start
     * @throws IllegalArgumentException if {@code ctidPageNo} is negative, {@code ctidSlot}, {@code
     *     infomask} or {@code natts} is outside 0 to 65535, or {@code hoff} is outside 0 to 255
     */
    public TupleHeader {
        if (ctidPageNo < 0) {
            throw new IllegalArgumentException("ctidPageNo must not be negative but was " + ctidPageNo);
        }
        if (ctidSlot >>> 16 != 0 || infomask >>> 16 != 0 || natts >>> 16 != 0) {
            throw new IllegalArgumentException("ctidSlot, infomask, and natts must be in 0..65535 but were " + ctidSlot + ", " + infomask + ", " + natts);
        }
        if (hoff >>> 8 != 0) {
            throw new IllegalArgumentException("hoff must be in 0..255 but was " + hoff);
        }
    }

    /**
     * Returns whether the row contains NULLs and therefore has a null bitmap.
     *
     * @return {@code true} if {@link #HAS_NULLS} is set
     */
    public boolean hasNulls() {
        return (infomask & HAS_NULLS) != 0;
    }

    /**
     * Returns the size of the null bitmap for a number of columns.
     *
     * <p>The bitmap has one bit per column, rounded up to whole bytes.
     *
     * @param natts number of columns
     * @return the bitmap size, in bytes
     */
    public static int bitmapSize(int natts) {
        return (natts + 7) / 8;
    }

    /**
     * Returns the offset at which column values start.
     *
     * @param natts number of columns
     * @param hasNulls whether the row has a null bitmap
     * @return {@link #FIXED_SIZE} plus the bitmap size, if there is a bitmap
     */
    public static int expectedHoff(int natts, boolean hasNulls) {
        return FIXED_SIZE + (hasNulls ? bitmapSize(natts) : 0);
    }

    /**
     * Writes the header fields at the start of a buffer.
     *
     * <p>Only the fixed part is written; the null bitmap and column values are left to the caller.
     * The buffer's position does not change.
     *
     * @param buffer buffer of at least {@link #FIXED_SIZE} bytes
     */
    public void writeTo(ByteBuffer buffer) {
        buffer.putInt(XMIN_OFFSET, xmin);
        buffer.putInt(XMAX_OFFSET, xmax);
        buffer.putInt(CTID_PAGE_OFFSET, ctidPageNo);
        buffer.putShort(CTID_SLOT_OFFSET, (short) ctidSlot);
        buffer.putShort(INFOMASK_OFFSET, (short) infomask);
        buffer.putShort(NATTS_OFFSET, (short) natts);
        buffer.put(HOFF_OFFSET, (byte) hoff);
    }

    /**
     * Reads the header at the start of a stored row and checks that it is consistent.
     *
     * @param data bytes of a stored row
     * @return the header
     * @throws NullPointerException if data is null
     * @throws CorruptTupleException if {@code data} is shorter than the header or its null bitmap,
     *     {@code natts} is 0, {@code ctidPageNo} is negative, or {@code hoff} does not match {@code
     *     natts} and the null flag
     */
    public static TupleHeader read(byte[] data) {
        requireNonNull(data, "data must not be null");
        if (data.length < FIXED_SIZE) {
            throw new CorruptTupleException("tuple of " + data.length + " bytes is shorter than header");
        }
        ByteBuffer buffer = ByteBuffer.wrap(data);
        int xmin = buffer.getInt(XMIN_OFFSET);
        int xmax = buffer.getInt(XMAX_OFFSET);
        int ctidPageNo = buffer.getInt(CTID_PAGE_OFFSET);
        int ctidSlot = buffer.getShort(CTID_SLOT_OFFSET) & 0xFFFF;
        int infomask = buffer.getShort(INFOMASK_OFFSET) & 0xFFFF;
        int natts = buffer.getShort(NATTS_OFFSET) & 0xFFFF;
        int hoff = buffer.get(HOFF_OFFSET) & 0xFF;

        if (ctidPageNo < 0) {
            throw new CorruptTupleException("ctidPageNo must not be negative but was " + ctidPageNo);
        }
        if (natts == 0) {
            throw new CorruptTupleException("tuple has 0 columns");
        }
        if (hoff != expectedHoff(natts, (infomask & HAS_NULLS) != 0)) {
            throw new CorruptTupleException("tuple hoff " + hoff + " does not match expected " + expectedHoff(natts, (infomask & HAS_NULLS) != 0) + " for natts " + natts + " and infomask " + infomask);
        }
        if (data.length < hoff) {
            throw new CorruptTupleException("tuple of " + data.length + " bytes is shorter than hoff " + hoff);
        }
        return new TupleHeader(xmin, xmax, ctidPageNo, ctidSlot, infomask, natts, hoff);
    }
}
