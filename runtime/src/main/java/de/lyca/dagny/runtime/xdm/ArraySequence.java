// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.util.Arrays;
import java.util.Objects;

/**
 * Array-backed sequence of multiple heterogeneous {@link Item}s.
 */
public final class ArraySequence implements Sequence {

    private final Item[] items;

    public ArraySequence(Item[] items) {
        this.items = Objects.requireNonNull(items, "items must not be null");
    }

    @Override
    public int size() {
        return items.length;
    }

    @Override
    public Item head() {
        return items.length > 0 ? items[0] : null;
    }

    @Override
    public Item itemAt(int index) {
        return items[index];
    }

    @Override
    public SequenceIterator iterate() {
        return new SequenceIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < items.length;
            }

            @Override
            public Item next() {
                return items[cursor++];
            }
        };
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o instanceof ArraySequence that) {
            return Arrays.equals(items, that.items);
        }
        return false;
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(items);
    }

    @Override
    public String toString() {
        return Arrays.toString(items);
    }
}
