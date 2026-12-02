// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * An immutable composite sequence representing the concatenation of multiple sequences.
 */
public final class CompositeSequence implements Sequence {

    private final Sequence[] sequences;
    private final int totalSize;

    public CompositeSequence(Sequence[] sequences) {
        this.sequences = sequences;
        long sum = 0;
        for (Sequence s : sequences) {
            sum += s.size();
        }
        this.totalSize = sum > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) sum;
    }

    public static Sequence of(Sequence... sequences) {
        if (sequences == null || sequences.length == 0) {
            return EmptySequence.INSTANCE;
        }
        List<Sequence> nonEmpties = new ArrayList<>(sequences.length);
        for (Sequence s : sequences) {
            if (s != null && !s.isEmpty()) {
                if (s instanceof CompositeSequence comp) {
                    for (Sequence inner : comp.sequences) {
                        if (inner != null && !inner.isEmpty()) {
                            nonEmpties.add(inner);
                        }
                    }
                } else {
                    nonEmpties.add(s);
                }
            }
        }
        if (nonEmpties.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        if (nonEmpties.size() == 1) {
            return nonEmpties.get(0);
        }
        return new CompositeSequence(nonEmpties.toArray(new Sequence[0]));
    }

    public static Sequence of(List<Sequence> sequences) {
        if (sequences == null || sequences.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        return of(sequences.toArray(new Sequence[0]));
    }

    public Sequence[] sequences() {
        return sequences;
    }

    @Override
    public int size() {
        return totalSize;
    }

    @Override
    public boolean isEmpty() {
        return totalSize == 0;
    }

    @Override
    public Item head() {
        for (Sequence s : sequences) {
            if (!s.isEmpty()) {
                return s.head();
            }
        }
        return null;
    }

    @Override
    public Item itemAt(int index) {
        if (index < 0 || index >= totalSize) {
            throw new IndexOutOfBoundsException("Index " + index + " out of bounds for CompositeSequence of size " + totalSize);
        }
        int cur = index;
        for (Sequence seq : sequences) {
            int sz = seq.size();
            if (cur < sz) {
                return seq.itemAt(cur);
            }
            cur -= sz;
        }
        throw new IndexOutOfBoundsException("Index " + index + " out of bounds");
    }

    @Override
    public SequenceIterator iterate() {
        return new SequenceIterator() {
            private int seqIdx = 0;
            private SequenceIterator currentIt = (sequences.length > 0) ? sequences[0].iterate() : SequenceIterator.empty();

            @Override
            public boolean hasNext() {
                while (!currentIt.hasNext()) {
                    seqIdx++;
                    if (seqIdx >= sequences.length) {
                        return false;
                    }
                    currentIt = sequences[seqIdx].iterate();
                }
                return true;
            }

            @Override
            public Item next() {
                if (!hasNext()) {
                    throw new NoSuchElementException("CompositeSequence exhausted");
                }
                return currentIt.next();
            }
        };
    }
}
