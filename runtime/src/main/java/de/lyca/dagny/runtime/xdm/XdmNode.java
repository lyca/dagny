// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

/**
 * Common interface for XDM nodes (both in-memory NodeStore nodes and streamed nodes).
 */
public sealed interface XdmNode extends Item
        permits NodeItem, StreamedNode {

    /**
     * The node kind (from {@link de.lyca.dagny.runtime.nodestore.NodeKind}).
     */
    byte nodeKind();

    /**
     * Local name of the node, or empty string if unnamed.
     */
    String localName();

    /**
     * Namespace URI of the node, or empty string if in no namespace.
     */
    String uri();

    /**
     * Namespace prefix of the node, or empty string if no prefix.
     */
    String prefix();

    /**
     * Qualified name of the node (prefix:localName or localName).
     */
    String qName();
}
