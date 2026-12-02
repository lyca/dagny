// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.util.Objects;

/**
 * ItemType representing {@code processing-instruction(target?)}.
 */
public final class PiTest implements ItemType {

    public static final PiTest INSTANCE = new PiTest(null);

    private final String target;

    public PiTest() {
        this(null);
    }

    public PiTest(String target) {
        this.target = target;
    }

    public String target() {
        return target;
    }

    @Override
    public boolean matches(Item item) {
        if (!(item instanceof XdmNode node) || node.nodeKind() != NodeKind.PROCESSING_INSTRUCTION) {
            return false;
        }
        if (target == null) {
            return true;
        }
        return Objects.equals(target, node.localName());
    }

    @Override
    public String typeName() {
        return target != null ? "processing-instruction('" + target + "')" : "processing-instruction()";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
