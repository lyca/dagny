// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.Item;

/**
 * ItemType representing {@code item()}, which matches any XDM item.
 */
public final class AnyItemType implements ItemType {

    public static final AnyItemType INSTANCE = new AnyItemType();

    private AnyItemType() {}

    @Override
    public boolean matches(Item item) {
        return item != null;
    }

    @Override
    public String typeName() {
        return "item()";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
