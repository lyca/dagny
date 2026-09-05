package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

/**
 * ItemType representing {@code element()} or {@code element(name)}.
 */
public record ElementTest(String localName) implements ItemType {

    public static final ElementTest ANY = new ElementTest(null);

    @Override
    public boolean matches(Item item) {
        if (!(item instanceof NodeItem node)) {
            return false;
        }
        if (node.nodeKind() != NodeKind.ELEMENT) {
            return false;
        }
        if (localName == null || "*".equals(localName)) {
            return true;
        }
        return localName.equals(node.localName()) || localName.equals(node.qName());
    }

    @Override
    public String typeName() {
        return localName == null || "*".equals(localName) ? "element()" : "element(" + localName + ")";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
