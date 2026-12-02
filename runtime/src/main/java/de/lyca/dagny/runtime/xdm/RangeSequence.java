// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.math.BigInteger;
import java.util.NoSuchElementException;
import java.util.Objects;

/**
 * An immutable, lazy sequence representing an arithmetic range of integers from start to end (inclusive).
 * Evaluated from the XPath 3.1 range operator {@code start to end}.
 */
public final class RangeSequence implements Sequence {

    private final long start;
    private final long end;
    private final int count;

    public RangeSequence(long start, long end) {
        this.start = start;
        this.end = end;
        if (start > end) {
            this.count = 0;
        } else {
            long c = (end - start) + 1;
            this.count = c > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) c;
        }
    }

    public static Sequence of(long start, long end) {
        if (start > end) {
            return EmptySequence.INSTANCE;
        }
        if (start == end) {
            return IntegerValue.of(start);
        }
        return new RangeSequence(start, end);
    }

    public long start() {
        return start;
    }

    public long end() {
        return end;
    }

    public BigInteger exactCount() {
        if (start > end) {
            return BigInteger.ZERO;
        }
        return BigInteger.valueOf(end).subtract(BigInteger.valueOf(start)).add(BigInteger.ONE);
    }

    public boolean contains(long val) {
        return val >= start && val <= end;
    }

    @Override
    public int size() {
        return count;
    }

    @Override
    public boolean isEmpty() {
        return count == 0;
    }

    @Override
    public Item head() {
        return count > 0 ? IntegerValue.of(start) : null;
    }

    @Override
    public Item itemAt(int index) {
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException("Index " + index + " out of bounds for RangeSequence of size " + count);
        }
        return IntegerValue.of(start + index);
    }

    @Override
    public SequenceIterator iterate() {
        if (count == 0) {
            return SequenceIterator.empty();
        }
        return new SequenceIterator() {
            private long current = start;

            @Override
            public boolean hasNext() {
                return current <= end;
            }

            @Override
            public Item next() {
                if (current > end) {
                    throw new NoSuchElementException("RangeSequence exhausted");
                }
                return IntegerValue.of(current++);
            }
        };
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o instanceof RangeSequence that) {
            return this.start == that.start && this.end == that.end;
        }
        return false;
    }

    @Override
    public int hashCode() {
        return Objects.hash(start, end);
    }

    @Override
    public String toString() {
        return "(" + start + " to " + end + ")";
    }
}
