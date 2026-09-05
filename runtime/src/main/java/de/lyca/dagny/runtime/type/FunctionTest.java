package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;

/**
 * ItemType representing {@code function(*)}.
 */
public final class FunctionTest implements ItemType {

    public static final FunctionTest ANY = new FunctionTest();

    private FunctionTest() {}

    @Override
    public boolean matches(Item item) {
        return item instanceof FunctionItem;
    }

    @Override
    public String typeName() {
        return "function(*)";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
