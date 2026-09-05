package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.Item;

/**
 * Common interface for XDM item types in SequenceType declarations.
 */
public interface ItemType {

    /**
     * Checks whether the given runtime {@link Item} matches this item type.
     */
    boolean matches(Item item);

    /**
     * Returns the normalized type name (e.g., "xs:string", "element()", "item()").
     */
    String typeName();
}
