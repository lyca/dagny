package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

/**
 * ItemType representing {@code comment()}.
 */
public final class CommentTest implements ItemType {

    public static final CommentTest INSTANCE = new CommentTest();

    private CommentTest() {}

    @Override
    public boolean matches(Item item) {
        return item instanceof NodeItem node && node.nodeKind() == NodeKind.COMMENT;
    }

    @Override
    public String typeName() {
        return "comment()";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
