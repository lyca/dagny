// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.io.IOException;

/**
 * A zero-allocation view of a slice in a character buffer.
 */
public final class CharSequenceSlice implements CharSequence, Comparable<CharSequenceSlice> {

    public static final CharSequenceSlice EMPTY = new CharSequenceSlice(new char[0], 0, 0);

    private final char[] buffer;
    private final int offset;
    private final int length;
    private int hash;

    public CharSequenceSlice(char[] buffer, int offset, int length) {
        if (offset < 0 || length < 0 || offset + length > buffer.length) {
            throw new IndexOutOfBoundsException("offset: " + offset + ", length: " + length + ", buffer: " + buffer.length);
        }
        this.buffer = buffer;
        this.offset = offset;
        this.length = length;
    }

    public char[] buffer() {
        return buffer;
    }

    public int offset() {
        return offset;
    }

    @Override
    public int length() {
        return length;
    }

    @Override
    public char charAt(int index) {
        if (index < 0 || index >= length) {
            throw new IndexOutOfBoundsException("Index: " + index + ", length: " + length);
        }
        return buffer[offset + index];
    }

    @Override
    public CharSequence subSequence(int start, int end) {
        if (start < 0 || end < start || end > length) {
            throw new IndexOutOfBoundsException("start: " + start + ", end: " + end + ", length: " + length);
        }
        if (start == 0 && end == length) {
            return this;
        }
        return new CharSequenceSlice(buffer, offset + start, end - start);
    }

    public void writeTo(Appendable out) throws IOException {
        if (length > 0) {
            if (out instanceof StringBuilder sb) {
                sb.append(buffer, offset, length);
            } else if (out instanceof java.io.Writer w) {
                w.write(buffer, offset, length);
            } else {
                for (int i = 0; i < length; i++) {
                    out.append(buffer[offset + i]);
                }
            }
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o instanceof CharSequence cs) {
            if (this.length != cs.length()) return false;
            if (cs instanceof CharSequenceSlice other) {
                if (this.buffer == other.buffer && this.offset == other.offset) {
                    return true;
                }
                for (int i = 0; i < length; i++) {
                    if (this.buffer[this.offset + i] != other.buffer[other.offset + i]) {
                        return false;
                    }
                }
                return true;
            }
            if (cs instanceof String s) {
                for (int i = 0; i < length; i++) {
                    if (this.buffer[this.offset + i] != s.charAt(i)) {
                        return false;
                    }
                }
                return true;
            }
            for (int i = 0; i < length; i++) {
                if (this.buffer[this.offset + i] != cs.charAt(i)) {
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
        if (h == 0 && length > 0) {
            for (int i = 0; i < length; i++) {
                h = 31 * h + buffer[offset + i];
            }
            hash = h;
        }
        return h;
    }

    @Override
    public int compareTo(CharSequenceSlice other) {
        return compare(this, other);
    }

    public int compareToCharSequence(CharSequence other) {
        return compare(this, other);
    }

    private static int compare(CharSequence cs1, CharSequence cs2) {
        int len1 = cs1.length();
        int len2 = cs2.length();
        int lim = Math.min(len1, len2);
        for (int k = 0; k < lim; k++) {
            char c1 = cs1.charAt(k);
            char c2 = cs2.charAt(k);
            if (c1 != c2) {
                return c1 - c2;
            }
        }
        return len1 - len2;
    }

    @Override
    public String toString() {
        return length == 0 ? "" : new String(buffer, offset, length);
    }
}
