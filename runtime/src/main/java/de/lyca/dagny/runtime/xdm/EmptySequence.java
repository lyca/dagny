// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

/**
 * Singleton representation of the empty sequence () in XDM.
 */
public final class EmptySequence implements Sequence {

    public static final EmptySequence INSTANCE = new EmptySequence();

    private EmptySequence() {}

    @Override
    public int size() {
        return 0;
    }

    @Override
    public boolean isEmpty() {
        return true;
    }

    @Override
    public Item head() {
        return null;
    }

    @Override
    public Item itemAt(int index) {
        throw new IndexOutOfBoundsException("Cannot access item from empty sequence (index: " + index + ")");
    }

    @Override
    public SequenceIterator iterate() {
        return SequenceIterator.empty();
    }

    @Override
    public String toString() {
        return "()";
    }
}
