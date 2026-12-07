// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.io.IOException;
import java.io.Writer;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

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

    @Override
    public int length() {
        return charLength;
    }

    @Override
    public char charAt(int index) {
        if (index < 0 || index >= charLength) {
            throw new IndexOutOfBoundsException("Index: " + index + ", length: " + charLength);
        }
        return segment.get(ValueLayout.JAVA_CHAR, byteOffset + (((long) index) << 1));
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
        return new OffHeapCharSequenceSlice(segment, byteOffset + (((long) start) << 1), end - start);
    }

    public void writeTo(Appendable out) throws IOException {
        if (charLength <= 0) {
            return;
        }
        if (charLength <= 64) {
            for (int i = 0; i < charLength; i++) {
                out.append(segment.get(ValueLayout.JAVA_CHAR, byteOffset + (((long) i) << 1)));
            }
            return;
        }
        char[] chunk = new char[Math.min(charLength, 1024)];
        int remaining = charLength;
        long pos = byteOffset;
        while (remaining > 0) {
            int n = Math.min(remaining, chunk.length);
            MemorySegment.copy(segment, ValueLayout.JAVA_CHAR, pos, chunk, 0, n);
            if (out instanceof StringBuilder sb) {
                sb.append(chunk, 0, n);
            } else if (out instanceof Writer w) {
                w.write(chunk, 0, n);
            } else {
                for (int i = 0; i < n; i++) {
                    out.append(chunk[i]);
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
                    if (segment.get(ValueLayout.JAVA_CHAR, byteOffset + (((long) i) << 1)) != s.charAt(i)) {
                        return false;
                    }
                }
                return true;
            }
            for (int i = 0; i < charLength; i++) {
                if (segment.get(ValueLayout.JAVA_CHAR, byteOffset + (((long) i) << 1)) != cs.charAt(i)) {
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
                h = 31 * h + segment.get(ValueLayout.JAVA_CHAR, byteOffset + (((long) i) << 1));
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
        for (int k = 0; k < lim; k++) {
            char c1 = this.charAt(k);
            char c2 = other.charAt(k);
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
        MemorySegment.copy(segment, ValueLayout.JAVA_CHAR, byteOffset, chars, 0, charLength);
        return new String(chars);
    }
}
