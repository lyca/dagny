// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.XdmNode;

/**
 * ItemType representing {@code node()}, matching any XDM node.
 */
public final class AnyNodeType implements ItemType {

    public static final AnyNodeType INSTANCE = new AnyNodeType();

    private AnyNodeType() {}

    @Override
    public boolean matches(Item item) {
        return item instanceof XdmNode;
    }

    @Override
    public String typeName() {
        return "node()";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
