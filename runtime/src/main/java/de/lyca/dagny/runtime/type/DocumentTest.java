package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

/**
 * ItemType representing {@code document-node()} or {@code document-node(element(...))}.
 */
public record DocumentTest(ItemType elementTest) implements ItemType {

    public static final DocumentTest ANY = new DocumentTest(null);
    public static final DocumentTest INSTANCE = ANY;

    public DocumentTest() {
        this(null);
    }

    @Override
    public boolean matches(Item item) {
        if (!(item instanceof NodeItem docNode) || docNode.nodeKind() != NodeKind.DOCUMENT) {
            return false;
        }
        if (elementTest == null) {
            return true;
        }
        int elementChild = NodeStore.NULL_NODE;
        int child = docNode.nodeStore().getFirstChild(docNode.nodeId());
        while (child != NodeStore.NULL_NODE) {
            byte kind = docNode.nodeStore().getNodeKind(child);
            if (kind == NodeKind.ELEMENT) {
                if (elementChild != NodeStore.NULL_NODE) {
                    return false;
                }
                elementChild = child;
            } else if (kind == NodeKind.TEXT) {
                String text = docNode.nodeStore().getStringValue(child);
                if (text != null && !text.isBlank()) {
                    return false;
                }
            }
            child = docNode.nodeStore().getNextSibling(child);
        }
        if (elementChild == NodeStore.NULL_NODE) {
            return false;
        }
        return elementTest.matches(NodeItem.of(docNode.nodeStore(), elementChild));
    }

    @Override
    public String typeName() {
        return elementTest == null ? "document-node()" : "document-node(" + elementTest.typeName() + ")";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
