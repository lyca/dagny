package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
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

    default Sequence evaluateStartTag(NodeStore store, int node, Sequence currentVal, Controller ctrl) {
        return currentVal;
    }

    default Sequence evaluateEndTag(NodeStore store, int node, Sequence currentVal, Controller ctrl) {
        return currentVal;
    }
}
