// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;

/**
 * Common runtime interface for XSLT stylesheet function definitions.
 */
public interface FunctionDefinition {

    /**
     * The qualified or local name of the function.
     */
    String name();

    /**
     * The namespace URI of the function name.
     */
    String namespaceUri();

    /**
     * The arity (number of declared parameters).
     */
    int arity();

    default String visibility() {
        return "private";
    }

    default String declaredVisibility() {
        return null;
    }

    default boolean cached() {
        return false;
    }

    default String streamability() {
        return "unclassified";
    }

    default List<SequenceType> parameterTypes() {
        return null;
    }

    default SequenceType returnType() {
        return SequenceType.ANY;
    }

    default Sequence invoke(NodeStore store, int contextNode, List<Sequence> args, Controller ctrl) {
        return Sequence.empty();
    }
}
