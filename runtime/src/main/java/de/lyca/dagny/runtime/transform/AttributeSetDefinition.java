// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;

import java.util.List;

/**
 * Common runtime interface for XSLT attribute sets (xsl:attribute-set).
 */
public interface AttributeSetDefinition {

    String name();

    List<String> useAttributeSets();

    int importPrecedence();

    String visibility();

    default boolean streamable() {
        return false;
    }

    default void apply(NodeStore store, int contextNode, XmlSerializer serializer, Controller ctrl) {
    }
}
