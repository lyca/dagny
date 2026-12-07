// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.util.ArrayList;
import java.util.List;

/**
 * An XDM sequence representing an ordered collection of zero or more {@link Item}s.
 * In XPath 3.1, every value is a sequence; an individual Item is identical to a sequence of length 1.
 */
public sealed interface Sequence
        permits Item, EmptySequence, ArraySequence, RangeSequence, CompositeSequence,
                NodeSequence, ErrorSequence, AbstractVariableSequence {

    int size();

    default boolean isEmpty() {
        return size() == 0;
    }

    Item head();

    Item itemAt(int index);

    SequenceIterator iterate();

    static Sequence empty() {
        return EmptySequence.INSTANCE;
    }

    static Sequence of(Item item) {
        return item != null ? item : EmptySequence.INSTANCE;
    }

    static Sequence of(Item... items) {
        if (items == null || items.length == 0) {
            return EmptySequence.INSTANCE;
        }
        if (items.length == 1) {
            return items[0];
        }
        return new ArraySequence(items);
    }

    static Sequence concat(Sequence a, Sequence b) {
        if (a == null || a.isEmpty()) return b != null ? b : empty();
        if (b == null || b.isEmpty()) return a;
        return CompositeSequence.of(a, b);
    }

    static Builder builder() {
        return new Builder();
    }

    final class Builder {
        private final List<Item> items = new ArrayList<>();

        public Builder add(Item item) {
            if (item != null) {
                items.add(item);
            }
            return this;
        }

        public Builder addSequence(Sequence sequence) {
            if (sequence != null && !sequence.isEmpty()) {
                SequenceIterator it = sequence.iterate();
                while (it.hasNext()) {
                    items.add(it.next());
                }
            }
            return this;
        }

        public Sequence build() {
            if (items.isEmpty()) {
                return EmptySequence.INSTANCE;
            }
            if (items.size() == 1) {
                return items.get(0);
            }
            return new ArraySequence(items.toArray(new Item[0]));
        }
    }
}
