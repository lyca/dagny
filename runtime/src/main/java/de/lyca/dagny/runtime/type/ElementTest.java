// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.XdmNode;

/**
 * ItemType representing {@code element()}, {@code element(name)}, or {@code element(name, type)}.
 */
public record ElementTest(String elementName, String uri, String localName, String schemaTypeName, boolean nillable) implements ItemType {

    public static final ElementTest ANY = new ElementTest(null, null, null, null, false);

    public ElementTest(String elementName) {
        this(elementName, extractUri(elementName), extractLocal(elementName), null, false);
    }

    public ElementTest(String elementName, String schemaTypeName) {
        this(elementName, extractUri(elementName), extractLocal(elementName), schemaTypeName, false);
    }

    public ElementTest(String elementName, String schemaTypeName, boolean nillable) {
        this(elementName, extractUri(elementName), extractLocal(elementName), schemaTypeName, nillable);
    }

    public ElementTest(String uri, String localName, String schemaTypeName, boolean nillable) {
        this(formatElementName(uri, localName), uri, localName, schemaTypeName, nillable);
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

    private static String formatElementName(String uri, String localName) {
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
        if (node.nodeKind() != NodeKind.ELEMENT) {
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
                boolean qNameMatches = elementName != null && elementName.equals(node.qName());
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
            if (!"untyped".equals(cleanType) && !"anyType".equals(cleanType)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String typeName() {
        if (elementName == null && schemaTypeName == null) {
            return "element()";
        }
        String name = elementName != null ? elementName : "*";
        if (schemaTypeName != null) {
            return "element(" + name + ", " + schemaTypeName + (nillable ? "?" : "") + ")";
        }
        return "element(" + name + ")";
    }

    @Override
    public String toString() {
        return typeName();
    }
}
