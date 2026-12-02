// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.XdmNode;

/**
 * ItemType representing {@code namespace-node()}.
 */
public final class NamespaceNodeTest implements ItemType {

    public static final NamespaceNodeTest INSTANCE = new NamespaceNodeTest();

    private NamespaceNodeTest() {}

    @Override
    public boolean matches(Item item) {
        return item instanceof XdmNode node && node.nodeKind() == NodeKind.NAMESPACE;
    }

    @Override
    public String typeName() {
        return "namespace-node()";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
