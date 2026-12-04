package db.access.tuple;

// IMPORTS you'll need: java.nio.ByteBuffer, db.exception.CorruptTupleException

import db.exception.CorruptTupleException;

import java.nio.ByteBuffer;

import static java.util.Objects.requireNonNull;

/*
 * TupleHeader = the fixed bytes at the START of every serialized row.
 * Simplified Postgres HeapTupleHeaderData (htup_details.h). Big-endian, like Page.
 *
 *   offset size  field
 *   0      4     xmin       xid that inserted this version      (Phase 4; 0 = invalid xid for now)
 *   4      4     xmax       xid that deleted/updated it         (Phase 4; 0 = not deleted)
 *   8      4     ctidPageNo ┐ ctid = where the NEWER version is (Phase 4 UPDATE chains;
 *   12     2     ctidSlot   ┘ points at itself / 0 for now)     slot: unsigned 16-bit
 *   14     2     infomask   flag bits, unsigned 16-bit (see below)
 *   16     2     natts      number of columns stored, unsigned 16-bit
 *   18     1     hoff       offset where column DATA starts, unsigned 8-bit
 *   19     ...   null bitmap — ONLY if HAS_NULLS is set: (natts + 7) / 8 bytes
 *   hoff   ...   column data (TupleSerializer's job)
 *
 *   FIXED_SIZE = 19. hoff = 19 without nulls, 19 + bitmap bytes with nulls.
 *   hoff fits in ONE byte only because natts ≤ Schema.MAX_COLUMNS: 19 + 1600/8 = 219 ≤ 255.
 *   (Postgres has the same t_hoff byte — that's one reason a column cap exists.)
 *
 * WHY FIXED OFFSETS MATTER: in Phase 4, DELETE doesn't rewrite the row — it writes xmax
 * straight into the page bytes at offset 4. VACUUM/visibility read xmin at offset 0
 * without decoding any column. Never move these fields.
 *
 * Postgres also has t_cid (command id, 4B) for "rows my own statement inserted".
 * Skip it now; if Phase 4 needs it, bump Page.LAYOUT_VERSION and add it.
 */
public record TupleHeader(int xmin, int xmax, int ctidPageNo, int ctidSlot, int infomask, int natts, int hoff) {

    // CONSTANTS — public static final int:
    //   XMIN_OFFSET = 0, XMAX_OFFSET = 4, CTID_PAGE_OFFSET = 8, CTID_SLOT_OFFSET = 12,
    //   INFOMASK_OFFSET = 14, NATTS_OFFSET = 16, HOFF_OFFSET = 18,
    //   FIXED_SIZE = 19 (= the null bitmap's offset)
    //   INVALID_XID = 0   (Postgres InvalidTransactionId is also 0)
    //   infomask bits:
    //     HAS_NULLS = 0x0001     → a null bitmap follows the fixed part
    //     (Phase 4 hint bits go here later: XMIN_COMMITTED, XMIN_INVALID, XMAX_COMMITTED, ...
    //      leave a comment, don't define them yet)

    public static final int XMIN_OFFSET = 0;
    public static final int XMAX_OFFSET = 4;
    public static final int CTID_PAGE_OFFSET = 8;
    public static final int CTID_SLOT_OFFSET = 12;
    public static final int INFOMASK_OFFSET = 14;
    public static final int NATTS_OFFSET = 16;
    public static final int HOFF_OFFSET = 18;
    public static final int FIXED_SIZE = 19;
    public static final int INVALID_XID = 0;
    public static final int HAS_NULLS = 0x0001;

    // COMPACT CONSTRUCTOR — range checks only, IAE with the value in the message:
    //   ctidPageNo ≥ 0
    //   ctidSlot, infomask, natts in 0..0xFFFF   (they're written as 2 bytes — anything
    //                                            bigger would be silently truncated)
    //   hoff in 0..0xFF
    //   xmin/xmax: any int is fine (xids will be treated as unsigned later).
    //   No cross-field checks here (e.g. hoff vs natts) — see read().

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

    // METHOD — public boolean hasNulls()
    //   (infomask & HAS_NULLS) != 0
    //   this is the shift-and-mask pattern from line pointers, but just one bit.

    public boolean hasNulls() {
        return (infomask & HAS_NULLS) != 0;
    }

    // STATIC — public static int bitmapSize(int natts)
    //   (natts + 7) / 8 = ceil(natts / 8) with integer math. 1..8 cols → 1 byte, 9 → 2.

    public static int bitmapSize(int natts) {
        return (natts + 7) / 8;
    }

    // STATIC — public static int expectedHoff(int natts, boolean hasNulls)
    //   FIXED_SIZE + (hasNulls ? bitmapSize(natts) : 0)
    //   one formula, used by BOTH the writer (to compute hoff) and read() (to check it).

    public static int expectedHoff(int natts, boolean hasNulls) {
        return FIXED_SIZE + (hasNulls ? bitmapSize(natts) : 0);
    }

    // METHOD — public void writeTo(ByteBuffer buffer)
    //   absolute puts at the offsets above (putInt / putShort((short) x) / put((byte) x)).
    //   writes ONLY the 19 fixed bytes; the serializer writes the bitmap and data.
    //   caller guarantees buffer.capacity() ≥ hoff (private-ish contract, no check needed,
    //   but keep the method public — HeapFile will patch xmax with it in Phase 4).

    public void writeTo(ByteBuffer buffer) {
        buffer.putInt(XMIN_OFFSET, xmin);
        buffer.putInt(XMAX_OFFSET, xmax);
        buffer.putInt(CTID_PAGE_OFFSET, ctidPageNo);
        buffer.putShort(CTID_SLOT_OFFSET, (short) ctidSlot);
        buffer.putShort(INFOMASK_OFFSET, (short) infomask);
        buffer.putShort(NATTS_OFFSET, (short) natts);
        buffer.put(HOFF_OFFSET, (byte) hoff);
    }

    // STATIC — public static TupleHeader read(byte[] data)
    //   requireNonNull(data)
    //   data.length < FIXED_SIZE → CorruptTupleException ("tuple of N bytes is shorter than header")
    //   wrap in ByteBuffer, absolute gets; UNSIGNED reads like Page:
    //     2 bytes: getShort(off) & 0xFFFF     1 byte: get(off) & 0xFF
    //   cross-field checks → CorruptTupleException (these bytes came from disk = corruption, not caller error):
    //     natts == 0
    //     hoff != expectedHoff(natts, HAS_NULLS bit)
    //     data.length < hoff   (bitmap cut off)
    //   then return new TupleHeader(...)
    //   why read() validates but the constructor doesn't: the constructor sees values from
    //   our own code (bug → IAE), read() sees bytes from disk (corruption → StorageException family).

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
