package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;

/**
 * ItemType representing {@code map(*)}.
 */
public final class MapTest implements ItemType {

    public static final MapTest ANY = new MapTest();

    private MapTest() {}

    @Override
    public boolean matches(Item item) {
        return item instanceof MapItem;
    }

    @Override
    public String typeName() {
        return "map(*)";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
