package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

/**
 * ItemType representing {@code text()}.
 */
public final class TextTest implements ItemType {

    public static final TextTest INSTANCE = new TextTest();

    private TextTest() {}

    @Override
    public boolean matches(Item item) {
        return item instanceof NodeItem node && node.nodeKind() == NodeKind.TEXT;
    }

    @Override
    public String typeName() {
        return "text()";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
