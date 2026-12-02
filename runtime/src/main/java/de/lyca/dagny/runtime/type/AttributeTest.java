// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.XdmNode;

/**
 * ItemType representing {@code attribute()}, {@code attribute(name)}, or {@code attribute(name, type)}.
 */
public record AttributeTest(String attributeName, String uri, String localName, String schemaTypeName) implements ItemType {

    public static final AttributeTest ANY = new AttributeTest(null, null, null, null);

    public AttributeTest(String attributeName) {
        this(attributeName, extractUri(attributeName), extractLocal(attributeName), null);
    }

    public AttributeTest(String attributeName, String schemaTypeName) {
        this(attributeName, extractUri(attributeName), extractLocal(attributeName), schemaTypeName);
    }

    public AttributeTest(String uri, String localName, String schemaTypeName) {
        this(formatAttributeName(uri, localName), uri, localName, schemaTypeName);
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
        if (name != null && name.contains(":") && !name.equals("*")) {
            return name.substring(name.indexOf(':') + 1);
        }
        return name;
    }

    private static String formatAttributeName(String uri, String localName) {
        if (uri != null && !uri.isEmpty()) {
            return "Q{" + uri + "}" + (localName != null ? localName : "*");
        }
        return localName;
    }

    public boolean isWildcard() {
        return localName == null || "*".equals(localName);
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
        if (schemaTypeName != null) {
            String cleanType = schemaTypeName.startsWith("xs:") ? schemaTypeName.substring(3) : schemaTypeName;
            if (!"untypedAtomic".equals(cleanType) && !"anySimpleType".equals(cleanType) && !"anyAtomicType".equals(cleanType)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String typeName() {
        if (attributeName == null && schemaTypeName == null) {
            return "attribute()";
        }
        String name = attributeName != null ? attributeName : "*";
        if (schemaTypeName != null) {
            return "attribute(" + name + ", " + schemaTypeName + ")";
        }
        return "attribute(" + name + ")";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
