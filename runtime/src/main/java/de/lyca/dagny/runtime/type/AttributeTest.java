package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

/**
 * ItemType representing {@code attribute()} or {@code attribute(name)}.
 */
public record AttributeTest(String localName) implements ItemType {

    public static final AttributeTest ANY = new AttributeTest(null);

    @Override
    public boolean matches(Item item) {
        if (!(item instanceof NodeItem node)) {
            return false;
        }
        if (node.nodeKind() != NodeKind.ATTRIBUTE) {
            return false;
        }
        if (localName == null || "*".equals(localName)) {
            return true;
        }
        return localName.equals(node.localName()) || localName.equals(node.qName());
    }

    @Override
    public String typeName() {
        return localName == null || "*".equals(localName) ? "attribute()" : "attribute(" + localName + ")";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
