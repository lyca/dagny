// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.util.NoSuchElementException;

/**
 * High-performance cursor for traversing XDM sequences.
 */
public interface SequenceIterator {

    boolean hasNext();

    Item next();

    static SequenceIterator empty() {
        return EmptyIterator.INSTANCE;
    }

    static SequenceIterator of(Item item) {
        return new SingleItemIterator(item);
    }
}

final class EmptyIterator implements SequenceIterator {
    static final EmptyIterator INSTANCE = new EmptyIterator();

    private EmptyIterator() {}

    @Override
    public boolean hasNext() {
        return false;
    }

    @Override
    public Item next() {
        throw new NoSuchElementException("Sequence is empty");
    }
}

final class SingleItemIterator implements SequenceIterator {
    private Item item;

    SingleItemIterator(Item item) {
        this.item = item;
    }

    @Override
    public boolean hasNext() {
        return item != null;
    }

    @Override
    public Item next() {
        if (item == null) {
            throw new NoSuchElementException("Iterator exhausted");
        }
        Item res = item;
        item = null;
        return res;
    }
}
