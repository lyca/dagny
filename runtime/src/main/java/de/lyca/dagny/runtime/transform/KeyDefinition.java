// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Common runtime interface for XSLT key definitions (xsl:key).
 */
public interface KeyDefinition {

    /**
     * The name of the key (EQName or QName string).
     */
    String name();

    /**
     * The pattern against which nodes are matched.
     */
    String match();

    /**
     * The expression or sequence constructor producing the key values.
     */
    String use();

    /**
     * Whether the key values are composite (composite="yes").
     */
    boolean composite();

    /**
     * The collation URI used for string key comparisons, or null for default.
     */
    String collation();

    /**
     * Whether the key uses a sequence constructor rather than a use attribute.
     */
    boolean hasSequenceConstructor();

    default boolean matches(NodeStore store, int node, Controller ctrl) {
        return false;
    }

    default Sequence evaluateUse(NodeStore store, int node, Controller ctrl) {
        return Sequence.empty();
    }
}
