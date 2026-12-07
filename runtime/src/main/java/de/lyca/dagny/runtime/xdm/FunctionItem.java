// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.type.SequenceType;
import java.util.List;

/**
 * Represents a Function Item in XPath 3.0/3.1 XDM.
 * A function item is an Item that can be invoked dynamically with a sequence of argument values.
 */
@FunctionalInterface
public non-sealed interface FunctionItem extends Item {

    /**
     * Invokes this function item with the supplied argument sequences.
     *
     * @param args the argument sequences
     * @return the result sequence
     */
    Sequence invoke(List<Sequence> args);

    /**
     * Invokes this function item with the supplied argument sequences and dynamic call context.
     *
     * @param args the argument sequences
     * @param callContext dynamic call context at the invocation site
     * @return the result sequence
     */
    default Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
        return invoke(args);
    }

    @Override
    default String stringValue() {
        throw new XsltTypeError("FOTY0014", "Function item does not have a string value");
    }

    /**
     * Returns the arity of this function item (-1 if variadic/unknown).
     */
    default int arity() {
        return -1;
    }

    /**
     * Returns the QName of this function if named, or null if anonymous.
     */
    default QNameValue functionName() {
        return null;
    }

    /**
     * Returns the declared parameter types if known, or null.
     */
    default List<SequenceType> parameterTypes() {
        return null;
    }

    /**
     * Returns the declared return type if known, or null.
     */
    default SequenceType returnType() {
        return null;
    }
}
