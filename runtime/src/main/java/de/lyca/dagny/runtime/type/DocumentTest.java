package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

/**
 * ItemType representing {@code document-node()}.
 */
public final class DocumentTest implements ItemType {

    public static final DocumentTest INSTANCE = new DocumentTest();

    private DocumentTest() {}

    @Override
    public boolean matches(Item item) {
        return item instanceof NodeItem node && node.nodeKind() == NodeKind.DOCUMENT;
    }

    @Override
    public String typeName() {
        return "document-node()";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
