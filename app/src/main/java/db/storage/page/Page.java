package db.storage.page;

import db.exception.CorruptPageException;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.NoSuchElementException;
import java.util.zip.CRC32C;

import static java.util.Objects.requireNonNull;

/**
 * View over the bytes of one page in the PostgreSQL slotted-page layout.
 *
 * <p>A page starts with a 24-byte header, followed by an array of line pointers that grows forward,
 * then free space, then the items themselves, which grow backward from the end of the page. An
 * optional special space at the very end is reserved for subclasses such as index pages. Items are
 * addressed by slot number, which stays the same when the page is compacted.
 *
 * <p>A page keeps no state of its own: every getter and setter reads or writes the underlying byte
 * array, so the array can be written to disk at any time.
 */
public class Page {
    /** Size of every page, in bytes. */
    public static final int PAGE_SIZE = 4096;

    /** Size of the page header, in bytes. */
    public static final int HEADER_SIZE = 24;

    /** Size of one line pointer, in bytes. */
    public static final int LINE_POINTER_SIZE = 4;

    /** Layout version written when a page is formatted and required when one is read. */
    public static final int LAYOUT_VERSION = 1;
    private static final int LSN_OFFSET = 0;
    private static final int CHECKSUM_OFFSET = 8;
    private static final int CHECKSUM_SIZE = 4;
    private static final int FLAGS_OFFSET = 12;
    private static final int LOWER_OFFSET = 14;
    private static final int UPPER_OFFSET = 16;
    private static final int SPECIAL_OFFSET = 18;
    private static final int VERSION_OFFSET = 20;
    private static final int RESERVED_OFFSET = 22;

    private static final int LP_OFFSET_MASK = 0x7FFF;
    private static final int LP_STATE_SHIFT = 15;
    private static final int LP_STATE_MASK = 0x3;
    private static final int LP_LENGTH_SHIFT = 17;
    private static final int LP_LENGTH_MASK = 0x7FFF;

    private final ByteBuffer buffer;

    /** Decoded line pointer: where its item starts, how long it is, and its state. */
    private record LinePointer(int offset, int length, LinePointerState state) {
    }

    /**
     * Wraps the given page bytes.
     *
     * <p>The array is used directly, so changes made through this page change the array. An all-
     * zero array is accepted as a new page; any other content must have a valid header.
     *
     * @param data page bytes, exactly {@link #PAGE_SIZE} long
     * @throws NullPointerException if data is null
     * @throws IllegalArgumentException if {@code data} has the wrong length
     * @throws CorruptPageException if the header is inconsistent or has an unknown layout version
     */
    public Page(byte[] data) {
        requireNonNull(data, "data must not be null");
        if (data.length != PAGE_SIZE) {
            throw new IllegalArgumentException("data length " + data.length + " must be " + PAGE_SIZE);
        }
        buffer = ByteBuffer.wrap(data);
        if (!isNew()) {
            validateHeader();
        }
    }

    /**
     * Checks that the header fields describe a possible page layout, throwing CorruptPageException
     * if not.
     */
    private void validateHeader() {
        if (!(HEADER_SIZE <= getLower() && getLower() <= getUpper() && getUpper() <= getSpecial() && getSpecial() <= PAGE_SIZE)) {
            throw new CorruptPageException("corrupt page header: expected 24 <= lower <= upper <= special <= 4096, got lower = " + getLower() + " upper = " + getUpper() + " special = " + getSpecial());
        }
        if (!((getLower() - HEADER_SIZE) % LINE_POINTER_SIZE == 0)) {
            throw new CorruptPageException("corrupt page header: line pointer array size " + (getLower() - HEADER_SIZE) + " is not a multiple of " + LINE_POINTER_SIZE);
        }
        if (!(getVersion() == LAYOUT_VERSION)) {
            throw new CorruptPageException("corrupt page header: unsupported layout version " + getVersion() + ", expected " + LAYOUT_VERSION);
        }
    }

    /**
     * Formats the page as empty, erasing all existing content.
     *
     * @param specialSize number of bytes to reserve at the end of the page for subclass data
     * @throws IllegalArgumentException if {@code specialSize} is negative or leaves no room for an
     *     item
     */
    protected void init(int specialSize) {
        if (specialSize < 0 || specialSize > PAGE_SIZE - HEADER_SIZE - LINE_POINTER_SIZE) {
            throw new IllegalArgumentException("specialSize must be between 0 and " + (PAGE_SIZE - HEADER_SIZE - LINE_POINTER_SIZE) + ", got " + specialSize);
        }
        Arrays.fill(buffer.array(), (byte) 0);
        setLower(HEADER_SIZE);
        setSpecial(PAGE_SIZE - specialSize);
        setUpper(PAGE_SIZE - specialSize);
        setVersion(LAYOUT_VERSION);
    }

    /**
     * Returns the offset where the item area begins.
     *
     * <p>Items occupy the bytes from this offset up to the special space.
     *
     * @return the upper offset, or 0 for a new page
     */
    public int getUpper() {
        return buffer.getShort(UPPER_OFFSET) & 0xFFFF;
    }

    /** Sets the offset where the item area begins. */
    private void setUpper(int upper) {
        buffer.putShort(UPPER_OFFSET, (short) upper);
    }

    /**
     * Returns the offset just past the last line pointer.
     *
     * @return the lower offset, or 0 for a new page
     */
    public int getLower() {
        return buffer.getShort(LOWER_OFFSET) & 0xFFFF;
    }

    /** Sets the offset just past the last line pointer. */
    private void setLower(int lower) {
        buffer.putShort(LOWER_OFFSET, (short) lower);
    }

    /**
     * Returns the log sequence number of the last change to this page.
     *
     * <p>Recovery compares it with log records to decide whether a change is already on the page.
     *
     * @return the page LSN
     */
    public long getLsn() {
        return buffer.getLong(LSN_OFFSET);
    }

    /**
     * Sets the log sequence number of the last change to this page.
     *
     * @param lsn the new LSN
     * @throws IllegalArgumentException if {@code lsn} is negative
     */
    public void setLsn(long lsn) {
        if (lsn < 0) {
            throw new IllegalArgumentException("lsn must be non-negative, got " + lsn);
        }
        buffer.putLong(LSN_OFFSET, lsn);
    }

    /**
     * Returns the page flag bits.
     *
     * @return the flags, from 0 to 65535
     */
    protected int getFlags() {
        return buffer.getShort(FLAGS_OFFSET) & 0xFFFF;
    }

    /**
     * Sets the page flag bits.
     *
     * @param flags the flags, from 0 to 65535
     */
    protected void setFlags(int flags) {
        buffer.putShort(FLAGS_OFFSET, (short) flags);
    }

    /**
     * Computes the CRC32C checksum of a page.
     *
     * <p>The checksum covers every byte except the checksum field itself, plus the page number, so
     * a page written to the wrong position in its file is detected as well.
     *
     * @param data page bytes
     * @param pageNo number of the page within its file
     * @return the checksum
     * @throws NullPointerException if data is null
     * @throws IllegalArgumentException if {@code data} has the wrong length or {@code pageNo} is
     *     negative
     */
    public static int computeChecksum(byte[] data, int pageNo) {
        requireNonNull(data);
        if (data.length != PAGE_SIZE) {
            throw new IllegalArgumentException("data length " + data.length + " must be " + PAGE_SIZE);
        }
        if (pageNo < 0) {
            throw new IllegalArgumentException("invalid page number, got " + pageNo);
        }
        CRC32C crc = new CRC32C();
        byte[] four = ByteBuffer.allocate(4).putInt(pageNo).array();
        crc.update(data, 0, CHECKSUM_OFFSET);
        crc.update(data, CHECKSUM_OFFSET + CHECKSUM_SIZE, PAGE_SIZE - (CHECKSUM_OFFSET + CHECKSUM_SIZE));
        crc.update(four);
        return (int) crc.getValue();
    }

    /**
     * Computes the checksum of a page and stores it in the page's checksum field.
     *
     * <p>Called just before a page is written to disk.
     *
     * @param data page bytes, modified in place
     * @param pageNo number of the page within its file
     * @throws NullPointerException if data is null
     * @throws IllegalArgumentException if {@code data} has the wrong length or {@code pageNo} is
     *     negative
     */
    public static void stampChecksum(byte[] data, int pageNo) {
        int c = computeChecksum(data, pageNo);
        ByteBuffer.wrap(data).putInt(CHECKSUM_OFFSET, c);
    }

    /** Returns whether every byte of the array is zero. */
    private static boolean isAllZeros(byte[] data) {
        for (byte goat : data) {
            if (goat != 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks whether a page read from disk is intact.
     *
     * <p>A page that was allocated but never written consists only of zeros and has no checksum
     * yet; it is accepted as intact.
     *
     * @param data page bytes
     * @param pageNo number of the page within its file
     * @return {@code true} if the stored checksum matches or the page is all zeros
     * @throws NullPointerException if data is null
     * @throws IllegalArgumentException if {@code data} has the wrong length or {@code pageNo} is
     *     negative
     */
    public static boolean verifyChecksum(byte[] data, int pageNo) {
        int created = computeChecksum(data, pageNo);
        int stored = ByteBuffer.wrap(data).getInt(CHECKSUM_OFFSET);
        if (created == stored) {
            return true;
        }
        return isAllZeros(data);
    }

    /**
     * Returns the checksum stored in the header.
     *
     * @return the stored checksum
     */
    public int getChecksum() {
        return buffer.getInt(CHECKSUM_OFFSET);
    }

    /**
     * Stores a checksum in the header.
     *
     * @param checksum the checksum value
     */
    public void setChecksum(int checksum) {
        buffer.putInt(CHECKSUM_OFFSET, checksum);
    }

    /**
     * Returns the layout version stored in the header.
     *
     * @return the layout version
     */
    public int getVersion() {
        return buffer.getShort(VERSION_OFFSET) & 0xFFFF;
    }

    /** Sets the layout version stored in the header. */
    private void setVersion(int version) {
        buffer.putShort(VERSION_OFFSET, (short) version);
    }

    /**
     * Returns the offset where the special space begins.
     *
     * @return the special offset; {@link #PAGE_SIZE} when the page has no special space
     */
    public int getSpecial() {
        return buffer.getShort(SPECIAL_OFFSET) & 0xFFFF;
    }

    /** Sets the offset where the special space begins. */
    private void setSpecial(int special) {
        buffer.putShort(SPECIAL_OFFSET, (short) special);
    }

    /**
     * Returns whether the page has not been formatted yet.
     *
     * <p>Newly allocated pages are all zeros and must be initialized before items can be stored.
     *
     * @return {@code true} if the page is unformatted
     */
    public boolean isNew() {
        return getUpper() == 0;
    }

    /**
     * Returns the number of slots on the page, including dead ones.
     *
     * @return the slot count, or 0 for a new page
     */
    public int slotCount() {
        if (isNew()) {
            return 0;
        }
        return (getLower() - HEADER_SIZE) / LINE_POINTER_SIZE;
    }

    /**
     * Returns the number of free bytes between the line pointers and the items.
     *
     * <p>Space held by dead items is not counted; see {@link #canFit(int)}.
     *
     * @return the free bytes available without compaction
     */
    public int freeSpace() {
        return getUpper() - getLower();
    }

    /** Reads and decodes the line pointer of a slot. */
    private LinePointer readLinePointer(int slot) {
        int lp = buffer.getInt(HEADER_SIZE + (slot * LINE_POINTER_SIZE));
        int offset = lp & LP_OFFSET_MASK;
        int length = (lp >>> LP_LENGTH_SHIFT) & LP_LENGTH_MASK;
        LinePointerState state = LinePointerState.fromCode((lp >>> LP_STATE_SHIFT) & LP_STATE_MASK);
        return new LinePointer(offset, length, state);
    }

    /** Encodes and writes the line pointer of a slot. */
    private void writeLinePointer(int slot, int offset, int length, LinePointerState state) {
        int lp = offset | (state.getCode() << LP_STATE_SHIFT) | (length << LP_LENGTH_SHIFT);
        buffer.putInt(HEADER_SIZE + (slot * LINE_POINTER_SIZE), lp);
    }

    /**
     * Returns the size of the largest item this page could hold if it were empty.
     *
     * @return the maximum item size, in bytes
     */
    public int maxItemSize() {
        return getSpecial() - HEADER_SIZE - LINE_POINTER_SIZE;
    }

    /**
     * Stores an item in a new slot.
     *
     * <p>If the free space is too small but dead items leave enough room, the page is compacted
     * first.
     *
     * @param item bytes to store
     * @return the slot number of the new item
     * @throws NullPointerException if {@code item} is null
     * @throws IllegalStateException if the page is not formatted or the item does not fit
     * @throws IllegalArgumentException if {@code item} is empty or larger than {@link
     *     #maxItemSize()}
     */
    public int insert(byte[] item) {
        requireNonNull(item, "item must not be null");
        if (isNew()) {
            throw new IllegalStateException("The page is not formatted");
        }
        if (item.length > maxItemSize() || item.length == 0) {
            throw new IllegalArgumentException("item length " + item.length + " must be greater than 0 and at most " + maxItemSize());
        }
        if (!canFit(item.length)) {
            throw new IllegalStateException("item length " + item.length + " is larger than available space, left " + reclaimableSpace());
        }
        if (freeSpace() < item.length + LINE_POINTER_SIZE) {
            compact();
        }
        int newUpper = getUpper() - item.length;
        System.arraycopy(item, 0, buffer.array(), newUpper, item.length);
        int slot = slotCount();
        writeLinePointer(slot, newUpper, item.length, LinePointerState.NORMAL);
        setUpper(newUpper);
        setLower(getLower() + LINE_POINTER_SIZE);
        return slot;
    }

    /** Checks that the page is formatted and the slot exists. */
    private void checkSlot(int slot) {
        if (isNew()) {
            throw new IllegalStateException("The page is not formatted");
        }
        if (slot < 0 || slot >= slotCount()) {
            throw new IllegalArgumentException("slot " + slot + " is out of bounds [0, " + slotCount() + ")");
        }
    }

    /**
     * Returns a copy of the item stored in a slot.
     *
     * @param slot slot number
     * @return the item bytes
     * @throws IllegalStateException if the page is not formatted
     * @throws IllegalArgumentException if the slot does not exist
     * @throws NoSuchElementException if the slot does not hold a live item
     */
    public byte[] get(int slot) {
        checkSlot(slot);
        LinePointer lp = readLinePointer(slot);
        if (lp.state() != LinePointerState.NORMAL) {
            throw new NoSuchElementException("slot " + slot + " is " + lp.state());
        }
        return Arrays.copyOfRange(buffer.array(), lp.offset(), lp.offset() + lp.length());
    }

    /**
     * Returns the state of a slot.
     *
     * @param slot slot number
     * @return the slot's state
     * @throws IllegalStateException if the page is not formatted
     * @throws IllegalArgumentException if the slot does not exist
     */
    public LinePointerState stateOf(int slot) {
        checkSlot(slot);
        return readLinePointer(slot).state();
    }

    /**
     * Marks the item in a slot as dead.
     *
     * <p>The slot number is not reused, and the item's space is reclaimed the next time the page is
     * compacted.
     *
     * @param slot slot number
     * @throws IllegalStateException if the page is not formatted
     * @throws IllegalArgumentException if the slot does not exist
     * @throws NoSuchElementException if the slot does not hold a live item
     */
    public void delete(int slot) {
        checkSlot(slot);
        LinePointer lp = readLinePointer(slot);
        if (lp.state() != LinePointerState.NORMAL) {
            throw new NoSuchElementException("slot " + slot + " is " + lp.state());
        }
        writeLinePointer(slot, lp.offset(), lp.length(), LinePointerState.DEAD);
    }

    /** Returns the free bytes the page would have after compaction. */
    private int reclaimableSpace() {
        int liveBytes = 0;
        for (int slot = 0; slot < slotCount(); slot++) {
            LinePointer lp = readLinePointer(slot);
            if (lp.state() == LinePointerState.NORMAL) {
                liveBytes += lp.length();
            }
        }
        return getSpecial() - getLower() - liveBytes;
    }

    /**
     * Returns whether an item of the given length can be inserted.
     *
     * <p>Space held by dead items is counted, because an insert reclaims it by compacting the page.
     *
     * @param length item length, in bytes
     * @return {@code true} if the item and its line pointer fit
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public boolean canFit(int length) {
        if (length < 0) {
            throw new IllegalArgumentException("length must be non-negative, got " + length);
        }
        if (length + LINE_POINTER_SIZE <= freeSpace()) {
            return true;
        }
        return length + LINE_POINTER_SIZE <= reclaimableSpace();
    }

    /**
     * Moves all live items together at the end of the item area.
     *
     * <p>This removes the gaps left by deleted and shrunk items. Slot numbers stay the same; only
     * item offsets change.
     */
    void compact() {
        byte[] temp = new byte[PAGE_SIZE];
        int newUpper = getSpecial();
        for (int slot = 0; slot < slotCount(); slot++) {
            LinePointer lp = readLinePointer(slot);
            if (lp.state() == LinePointerState.NORMAL) {
                newUpper -= lp.length();
                System.arraycopy(buffer.array(), lp.offset(), temp, newUpper, lp.length());
                writeLinePointer(slot, newUpper, lp.length(), LinePointerState.NORMAL);
            } else {
                writeLinePointer(slot, 0, 0, lp.state());
            }
        }
        System.arraycopy(temp, newUpper, buffer.array(), newUpper, getSpecial() - newUpper);
        setUpper(newUpper);
    }

    /**
     * Replaces the item in a slot with new bytes, keeping the slot number.
     *
     * <p>An item of the same size or smaller is written in place; a larger one is moved, and the
     * page is compacted first if needed.
     *
     * @param slot slot number
     * @param item new bytes
     * @throws NullPointerException if {@code item} is null
     * @throws IllegalStateException if the page is not formatted or the new item does not fit
     * @throws IllegalArgumentException if the slot does not exist, or {@code item} is empty or
     *     larger than {@link #maxItemSize()}
     * @throws NoSuchElementException if the slot does not hold a live item
     */
    public void update(int slot, byte[] item) {
        requireNonNull(item, "item must not be null");
        checkSlot(slot);
        if (item.length > maxItemSize() || item.length == 0) {
            throw new IllegalArgumentException("item length " + item.length + " must be greater than 0 and at most " + maxItemSize());
        }
        LinePointer lp = readLinePointer(slot);
        if (lp.state() != LinePointerState.NORMAL) {
            throw new NoSuchElementException("can not update slot " + slot + " in state " + lp.state());
        }
        if (item.length <= lp.length()) {
            System.arraycopy(item, 0, buffer.array(), lp.offset(), item.length);
            writeLinePointer(slot, lp.offset(), item.length, LinePointerState.NORMAL);
        } else {
            int availableSpace = reclaimableSpace() + lp.length();
            if (item.length > availableSpace) {
                throw new IllegalStateException("item length " + item.length + " exceeds available space " + availableSpace);
            }
            writeLinePointer(slot, lp.offset(), lp.length(), LinePointerState.DEAD);
            if (freeSpace() < item.length) {
                compact();
            }
            int newUpper = getUpper() - item.length;
            System.arraycopy(item, 0, buffer.array(), newUpper, item.length);
            setUpper(newUpper);
            writeLinePointer(slot, newUpper, item.length, LinePointerState.NORMAL);
        }
    }
}
