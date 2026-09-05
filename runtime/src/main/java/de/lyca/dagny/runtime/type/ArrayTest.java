package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.Item;

/**
 * ItemType representing {@code array(*)}.
 */
public final class ArrayTest implements ItemType {

    public static final ArrayTest ANY = new ArrayTest();

    private ArrayTest() {}

    @Override
    public boolean matches(Item item) {
        return item instanceof ArrayItem;
    }

    @Override
    public String typeName() {
        return "array(*)";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
