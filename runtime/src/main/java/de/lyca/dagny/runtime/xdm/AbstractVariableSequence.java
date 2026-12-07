// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

/**
 * Placeholder sequence bound to an abstract package variable ({@code XTDE3052}).
 */
public final class AbstractVariableSequence implements Sequence {

    private final String name;

    public AbstractVariableSequence(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }

    private XsltDynamicError error() {
        return new XsltDynamicError("XTDE3052", "Cannot evaluate abstract variable: " + name);
    }

    @Override
    public int size() {
        throw error();
    }

    @Override
    public Item head() {
        throw error();
    }

    @Override
    public Item itemAt(int index) {
        throw error();
    }

    @Override
    public SequenceIterator iterate() {
        throw error();
    }
}
