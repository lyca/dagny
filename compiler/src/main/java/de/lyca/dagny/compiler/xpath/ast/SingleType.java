// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.XsCastHelper;

import java.util.Map;
import java.util.Objects;

/**
 * Represents an XPath 3.1 SingleType target for {@code cast as} and {@code castable as},
 * pre-binding XML Schema atomic types at parse/static-analysis time.
 */
public record SingleType(
        String targetType,
        boolean allowsEmpty,
        AtomicType resolvedAtomicType,
        AtomicItemType resolvedItemType
) {
    private static final String XS_PREFIX_QNAME = "Q{" + XsCastHelper.XS_NS + "}";

    public SingleType {
        Objects.requireNonNull(targetType, "targetType must not be null");
    }

    public SingleType(String targetType, boolean allowsEmpty) {
        this(targetType, allowsEmpty, resolveAtomicType(targetType), resolveAtomicItemType(targetType));
    }

    public SingleType resolve(Map<String, String> namespaces, String defaultElementNamespace) {
        if (targetType.startsWith("Q{")) {
            return this;
        }
        return resolve(targetType, allowsEmpty, namespaces, defaultElementNamespace);
    }

    public static SingleType resolve(
            String rawTypeName,
            boolean allowsEmpty,
            Map<String, String> namespaces,
            String defaultElementNamespace) {
        Objects.requireNonNull(rawTypeName, "rawTypeName must not be null");
        String typeName = rawTypeName.trim();
        if (typeName.startsWith("Q{")) {
            if (typeName.startsWith(XS_PREFIX_QNAME)) {
                validateNotAbstract(typeName.substring(XS_PREFIX_QNAME.length()), rawTypeName);
            }
            return new SingleType(typeName, allowsEmpty);
        }
        int colon = typeName.indexOf(':');
        if (colon > 0) {
            String prefix = typeName.substring(0, colon);
            String local = typeName.substring(colon + 1);
            String uri = resolvePrefix(prefix, namespaces);
            if (uri != null) {
                typeName = "Q{" + uri + "}" + local;
                if (XsCastHelper.XS_NS.equals(uri)) {
                    validateNotAbstract(local, rawTypeName);
                }
            } else if ("xs".equals(prefix) || "xsd".equals(prefix)) {
                validateNotAbstract(local, rawTypeName);
            }
            return new SingleType(typeName, allowsEmpty);
        }
        if (defaultElementNamespace != null && !defaultElementNamespace.isEmpty()) {
            typeName = "Q{" + defaultElementNamespace + "}" + typeName;
            if (XsCastHelper.XS_NS.equals(defaultElementNamespace)) {
                validateNotAbstract(rawTypeName.trim(), rawTypeName);
            }
        } else {
            validateNotAbstract(typeName, rawTypeName);
        }
        return new SingleType(typeName, allowsEmpty);
    }

    private static String stripKnownXsPrefix(String targetType) {
        if (targetType == null) {
            return null;
        }
        String s = targetType.trim();
        if (s.startsWith(XS_PREFIX_QNAME)) {
            return s.substring(XS_PREFIX_QNAME.length());
        }
        if (s.startsWith("xs:") || s.startsWith("xsd:")) {
            return s.substring(s.indexOf(':') + 1);
        }
        return null;
    }

    private static AtomicType resolveAtomicType(String targetType) {
        String local = stripKnownXsPrefix(targetType);
        return local != null ? XsCastHelper.toPrimitiveAtomicType(local) : null;
    }

    private static AtomicItemType resolveAtomicItemType(String targetType) {
        String local = stripKnownXsPrefix(targetType);
        if (local == null) {
            return null;
        }
        AtomicItemType itemType = AtomicItemType.fromSchemaTypeName(local);
        if (itemType == AtomicItemType.ANY_ATOMIC_TYPE || itemType == AtomicItemType.NOTATION) {
            return null;
        }
        return itemType;
    }

    private static void validateNotAbstract(String localName, String displayTypeName) {
        if ("anyAtomicType".equals(localName)
                || "anySimpleType".equals(localName)
                || "NOTATION".equals(localName)) {
            throw new StaticError("XPST0080", "Target type of cast or castable cannot be " + displayTypeName);
        }
    }

    private static String resolvePrefix(String prefix, Map<String, String> namespaces) {
        if (prefix == null) {
            return null;
        }
        if (namespaces != null && namespaces.containsKey(prefix)) {
            return namespaces.get(prefix);
        }
        if ("xml".equals(prefix)) {
            return "http://www.w3.org/XML/1998/namespace";
        }
        if (namespaces == null) {
            return null;
        }
        if (namespaces.containsValue("http://www.w3.org/1999/XSL/Transform")) {
            throw new StaticError("XPST0081", "Prefix " + prefix + " has not been declared");
        }
        return switch (prefix) {
            case "xs", "xsd" -> XsCastHelper.XS_NS;
            case "fn" -> "http://www.w3.org/2005/xpath-functions";
            case "math" -> "http://www.w3.org/2005/xpath-functions/math";
            case "map" -> "http://www.w3.org/2005/xpath-functions/map";
            case "array" -> "http://www.w3.org/2005/xpath-functions/array";
            case "xsl" -> "http://www.w3.org/1999/XSL/Transform";
            default -> throw new StaticError("XPST0081", "Prefix " + prefix + " has not been declared");
        };
    }
}
