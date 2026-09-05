package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

/**
 * ItemType representing {@code processing-instruction()}.
 */
public final class PiTest implements ItemType {

    public static final PiTest INSTANCE = new PiTest();

    private PiTest() {}

    @Override
    public boolean matches(Item item) {
        return item instanceof NodeItem node && node.nodeKind() == NodeKind.PROCESSING_INSTRUCTION;
    }

    @Override
    public String typeName() {
        return "processing-instruction()";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
