// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.io.IOException;
import java.io.Writer;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

/**
 * Zero-copy {@link CharSequence} view over a UTF-16 slice stored inside a native
 * {@link MemorySegment}.
 */
public final class OffHeapCharSequenceSlice implements CharSequence, Comparable<OffHeapCharSequenceSlice> {

    private final MemorySegment segment;
    private final long byteOffset;
    private final int charLength;
    private int hash;

    public OffHeapCharSequenceSlice(MemorySegment segment, long byteOffset, int charLength) {
        if (segment == null) {
            throw new NullPointerException("segment must not be null");
        }
        long byteLen = ((long) charLength) << 1;
        if (byteOffset < 0 || charLength < 0 || byteOffset + byteLen > segment.byteSize()) {
            throw new IndexOutOfBoundsException(
                    "byteOffset: " + byteOffset + ", charLength: " + charLength + ", byteSize: " + segment.byteSize());
        }
        this.segment = segment;
        this.byteOffset = byteOffset;
        this.charLength = charLength;
    }

    private OffHeapCharSequenceSlice(MemorySegment segment, long byteOffset, int charLength, boolean trusted) {
        this.segment = segment;
        this.byteOffset = byteOffset;
        this.charLength = charLength;
    }

    /**
     * Trusted internal factory for already-validated off-heap text slices from
     * {@link MemorySegmentNodeStore} and {@link #subSequence(int, int)}.
     */
    static OffHeapCharSequenceSlice ofTrusted(MemorySegment segment, long byteOffset, int charLength) {
        return new OffHeapCharSequenceSlice(segment, byteOffset, charLength, true);
    }

    @Override
    public int length() {
        return charLength;
    }

    @Override
    public char charAt(int index) {
        Objects.checkIndex(index, charLength);
        return segment.get(ValueLayout.JAVA_CHAR_UNALIGNED, byteOffset + (((long) index) << 1));
    }

    @Override
    public CharSequence subSequence(int start, int end) {
        if (start < 0 || end < start || end > charLength) {
            throw new IndexOutOfBoundsException("start: " + start + ", end: " + end + ", length: " + charLength);
        }
        if (start == 0 && end == charLength) {
            return this;
        }
        if (start == end) {
            return CharSequenceSlice.EMPTY;
        }
        return ofTrusted(segment, byteOffset + (((long) start) << 1), end - start);
    }

    /**
     * Bulk-copies {@code len} UTF-16 characters starting at {@code srcOffset} into {@code dst}
     * starting at {@code dstOffset} without intermediate heap allocation.
     */
    public void copyChars(int srcOffset, char[] dst, int dstOffset, int len) {
        Objects.requireNonNull(dst, "dst must not be null");
        Objects.checkFromIndexSize(srcOffset, len, charLength);
        Objects.checkFromIndexSize(dstOffset, len, dst.length);
        MemorySegment.copy(segment, ValueLayout.JAVA_CHAR_UNALIGNED,
                byteOffset + (((long) srcOffset) << 1), dst, dstOffset, len);
    }

    public void writeTo(Appendable out) throws IOException {
        if (charLength <= 0) {
            return;
        }
        if (charLength <= 64) {
            for (int i = 0; i < charLength; i++) {
                out.append(segment.get(ValueLayout.JAVA_CHAR_UNALIGNED, byteOffset + (((long) i) << 1)));
            }
            return;
        }
        writeTo(out, new char[Math.min(charLength, 1024)]);
    }

    /**
     * Streams the slice into {@code out} using a caller-supplied reusable {@code scratch} buffer
     * with zero heap allocation.
     */
    public void writeTo(Appendable out, char[] scratch) throws IOException {
        Objects.requireNonNull(out, "out must not be null");
        Objects.requireNonNull(scratch, "scratch must not be null");
        if (scratch.length == 0) {
            throw new IllegalArgumentException("scratch buffer must not be empty");
        }
        if (charLength <= 0) {
            return;
        }
        int remaining = charLength;
        long pos = byteOffset;
        while (remaining > 0) {
            int n = Math.min(remaining, scratch.length);
            MemorySegment.copy(segment, ValueLayout.JAVA_CHAR_UNALIGNED, pos, scratch, 0, n);
            if (out instanceof Writer w) {
                w.write(scratch, 0, n);
            } else if (out instanceof StringBuilder sb) {
                sb.append(scratch, 0, n);
            } else {
                for (int i = 0; i < n; i++) {
                    out.append(scratch[i]);
                }
            }
            pos += ((long) n) << 1;
            remaining -= n;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o instanceof CharSequence cs) {
            if (this.charLength != cs.length()) {
                return false;
            }
            if (cs instanceof OffHeapCharSequenceSlice other) {
                if (this.segment == other.segment && this.byteOffset == other.byteOffset) {
                    return true;
                }
                return MemorySegment.mismatch(
                        this.segment, this.byteOffset, this.byteOffset + (((long) charLength) << 1),
                        other.segment, other.byteOffset, other.byteOffset + (((long) charLength) << 1)) == -1L;
            }
            if (cs instanceof String s) {
                for (int i = 0; i < charLength; i++) {
                    if (segment.get(ValueLayout.JAVA_CHAR_UNALIGNED, byteOffset + (((long) i) << 1)) != s.charAt(i)) {
                        return false;
                    }
                }
                return true;
            }
            for (int i = 0; i < charLength; i++) {
                if (segment.get(ValueLayout.JAVA_CHAR_UNALIGNED, byteOffset + (((long) i) << 1)) != cs.charAt(i)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    @Override
    public int hashCode() {
        int h = hash;
        if (h == 0 && charLength > 0) {
            for (int i = 0; i < charLength; i++) {
                h = 31 * h + segment.get(ValueLayout.JAVA_CHAR_UNALIGNED, byteOffset + (((long) i) << 1));
            }
            hash = h;
        }
        return h;
    }

    @Override
    public int compareTo(OffHeapCharSequenceSlice other) {
        int len1 = this.charLength;
        int len2 = other.charLength;
        int lim = Math.min(len1, len2);
        if (lim >= 8) {
            long byteLim = ((long) lim) << 1;
            long mismatch = MemorySegment.mismatch(
                    this.segment, this.byteOffset, this.byteOffset + byteLim,
                    other.segment, other.byteOffset, other.byteOffset + byteLim);
            if (mismatch == -1L) {
                return len1 - len2;
            }
            int charIdx = (int) (mismatch >>> 1);
            char c1 = this.segment.get(ValueLayout.JAVA_CHAR_UNALIGNED, this.byteOffset + (((long) charIdx) << 1));
            char c2 = other.segment.get(ValueLayout.JAVA_CHAR_UNALIGNED, other.byteOffset + (((long) charIdx) << 1));
            return c1 - c2;
        }
        for (int k = 0; k < lim; k++) {
            long off = ((long) k) << 1;
            char c1 = this.segment.get(ValueLayout.JAVA_CHAR_UNALIGNED, this.byteOffset + off);
            char c2 = other.segment.get(ValueLayout.JAVA_CHAR_UNALIGNED, other.byteOffset + off);
            if (c1 != c2) {
                return c1 - c2;
            }
        }
        return len1 - len2;
    }

    @Override
    public String toString() {
        if (charLength == 0) {
            return "";
        }
        char[] chars = new char[charLength];
        MemorySegment.copy(segment, ValueLayout.JAVA_CHAR_UNALIGNED, byteOffset, chars, 0, charLength);
        return new String(chars);
    }
}
