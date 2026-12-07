// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.util.Objects;

/**
 * Deferred error placeholder bound into a variable slot when dynamic evaluation
 * of a variable or parameter fails, raising the error only if dereferenced.
 */
public final class ErrorSequence implements Sequence {

    private final String name;
    private final XsltDynamicError error;

    public ErrorSequence(String name, XsltDynamicError error) {
        this.name = name;
        this.error = Objects.requireNonNull(error, "error must not be null");
    }

    public String name() {
        return name;
    }

    public XsltDynamicError error() {
        return error;
    }

    @Override
    public int size() {
        throw error;
    }

    @Override
    public Item head() {
        throw error;
    }

    @Override
    public Item itemAt(int index) {
        throw error;
    }

    @Override
    public SequenceIterator iterate() {
        throw error;
    }
}
