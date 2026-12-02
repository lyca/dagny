// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Common runtime interface for XSLT accumulator definitions (xsl:accumulator).
 */
public interface AccumulatorDefinition {

    /**
     * The name of the accumulator.
     */
    String name();

    /**
     * The unique canonical QName key for accumulator caching and lookup.
     */
    String qnameKey();

    /**
     * Expected sequence type as declared, e.g. "xs:integer".
     */
    String asType();

    /**
     * Whether the accumulator is declared streamable.
     */
    boolean streamable();

    /**
     * Import precedence of the defining module.
     */
    int importPrecedence();

    default Sequence evaluateInitialValue(NodeStore store, int root, Controller ctrl) {
        return Sequence.empty();
    }

    default Sequence evaluateInitialValue(Controller ctrl) {
        return evaluateInitialValue(null, -1, ctrl);
    }

    default Sequence evaluateStartTag(NodeStore store, int node, Sequence currentVal, Controller ctrl) {
        return currentVal;
    }

    default Sequence evaluateStartTag(StreamedNodeItem node, Sequence currentVal, Controller ctrl) {
        return currentVal;
    }

    default Sequence evaluateEndTag(NodeStore store, int node, Sequence currentVal, Controller ctrl) {
        return currentVal;
    }

    default Sequence evaluateEndTag(StreamedNodeItem node, Sequence currentVal, Controller ctrl) {
        return currentVal;
    }

    default Sequence evaluateLeaf(StreamedNodeItem node, Sequence currentVal, Controller ctrl) {
        return currentVal;
    }
}
