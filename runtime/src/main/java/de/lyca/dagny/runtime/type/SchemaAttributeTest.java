// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.XdmNode;

/**
 * ItemType representing {@code schema-attribute(name)}.
 */
public record SchemaAttributeTest(String attributeName, String uri, String localName) implements ItemType {

    public SchemaAttributeTest(String attributeName) {
        this(attributeName, extractUri(attributeName), extractLocal(attributeName));
    }

    private static String extractUri(String name) {
        if (name != null && name.startsWith("Q{")) {
            int end = name.indexOf('}');
            return end > 0 ? name.substring(2, end) : null;
        }
        return null;
    }

    private static String extractLocal(String name) {
        if (name != null && name.startsWith("Q{")) {
            int end = name.indexOf('}');
            return end > 0 ? name.substring(end + 1) : name;
        }
        if (name != null && name.contains(":")) {
            return name.substring(name.indexOf(':') + 1);
        }
        return name;
    }

    @Override
    public boolean matches(Item item) {
        if (!(item instanceof XdmNode node)) {
            return false;
        }
        if (node.nodeKind() != NodeKind.ATTRIBUTE) {
            return false;
        }
        if (localName != null && !"*".equals(localName)) {
            if (uri != null) {
                String nodeUri = node.uri() != null ? node.uri() : "";
                if (!uri.equals(nodeUri) || !localName.equals(node.localName())) {
                    return false;
                }
            } else {
                boolean localMatches = localName.equals(node.localName());
                boolean qNameMatches = attributeName != null && attributeName.equals(node.qName());
                if (!localMatches && !qNameMatches) {
                    return false;
                }
            }
        } else if (uri != null) {
            String nodeUri = node.uri() != null ? node.uri() : "";
            if (!uri.equals(nodeUri)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String typeName() {
        return "schema-attribute(" + (attributeName != null ? attributeName : "*") + ")";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
