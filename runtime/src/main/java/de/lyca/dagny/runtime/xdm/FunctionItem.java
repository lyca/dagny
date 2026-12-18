// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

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

    /**
     * Fast-path 1-argument invocation avoiding intermediate {@link List} allocation.
     */
    default Sequence invoke1(Sequence arg0) {
        return invoke(List.of(arg0));
    }

    /**
     * Fast-path 1-argument invocation with dynamic call context.
     */
    default Sequence invoke1(Sequence arg0, DynamicCallContext callContext) {
        return invoke(List.of(arg0), callContext);
    }

    /**
     * Fast-path 2-argument invocation avoiding intermediate {@link List} allocation.
     */
    default Sequence invoke2(Sequence arg0, Sequence arg1) {
        return invoke(List.of(arg0, arg1));
    }

    /**
     * Fast-path 2-argument invocation with dynamic call context.
     */
    default Sequence invoke2(Sequence arg0, Sequence arg1, DynamicCallContext callContext) {
        return invoke(List.of(arg0, arg1), callContext);
    }

    @Override
    default String stringValue() {
        throw new TypeError("FOTY0014", "Function item does not have a string value");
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

    /**
     * Collects any {@link NodeStore} instances retained by captured closure values or focus
     * held by this function item so off-heap arenas stay open after transformation ends.
     *
     * @param out target set receiving retained node stores
     */
    default void collectRetainedNodeStores(Set<NodeStore> out) {
        if (out == null) {
            return;
        }
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        visited.add(this);
        collectRetainedNodeStores(out, visited);
    }

    /**
     * Cycle-guarded hook invoked during recursive retention traversal.
     *
     * @param out target set receiving retained node stores
     * @param visited identity-based set of already visited objects to break cycles
     */
    default void collectRetainedNodeStores(Set<NodeStore> out, Set<Object> visited) {}
}
