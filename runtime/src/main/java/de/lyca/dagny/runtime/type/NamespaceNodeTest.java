package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

/**
 * ItemType representing {@code namespace-node()}.
 */
public final class NamespaceNodeTest implements ItemType {

    public static final NamespaceNodeTest INSTANCE = new NamespaceNodeTest();

    private NamespaceNodeTest() {}

    @Override
    public boolean matches(Item item) {
        return item instanceof NodeItem node && node.nodeKind() == NodeKind.NAMESPACE;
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
