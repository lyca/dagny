// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.XdmNode;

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
        if (!(item instanceof XdmNode docNode) || docNode.nodeKind() != NodeKind.DOCUMENT) {
            return false;
        }
        if (elementTest == null) {
            return true;
        }
        if (docNode instanceof NodeItem nodeItem) {
            int elementChild = NodeStore.NULL_NODE;
            int child = nodeItem.nodeStore().getFirstChild(nodeItem.nodeId());
            while (child != NodeStore.NULL_NODE) {
                byte kind = nodeItem.nodeStore().getNodeKind(child);
                if (kind == NodeKind.ELEMENT) {
                    if (elementChild != NodeStore.NULL_NODE) {
                        return false;
                    }
                    elementChild = child;
                } else if (kind == NodeKind.TEXT) {
                    String text = nodeItem.nodeStore().getStringValue(child);
                    if (text != null && !text.isBlank()) {
                        return false;
                    }
                }
                child = nodeItem.nodeStore().getNextSibling(child);
            }
            if (elementChild == NodeStore.NULL_NODE) {
                return false;
            }
            return elementTest.matches(NodeItem.of(nodeItem.nodeStore(), elementChild));
        }
        return true;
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
