// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

/**
 * An XDM Item (either a Node, an Atomic Value, or a Function/Map/Array).
 * In XDM, an Item is directly a Sequence of length 1 (zero wrapper allocation).
 */
public sealed interface Item extends Sequence
        permits XdmNode, AtomicItem, FunctionItem {

    @Override
    default int size() {
        return 1;
    }

    @Override
    default boolean isEmpty() {
        return false;
    }

    @Override
    default Item head() {
        return this;
    }

    @Override
    default Item itemAt(int index) {
        if (index == 0) {
            return this;
        }
        throw new IndexOutOfBoundsException("Item sequence has size 1; index was: " + index);
    }

    @Override
    default SequenceIterator iterate() {
        return SequenceIterator.of(this);
    }

    String stringValue();
}
