// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.util.Objects;

/**
 * Represents an xs:QName atomic value.
 */
public record QNameValue(String prefix, String namespaceUri, String localName) implements AtomicItem {

    public QNameValue {
        prefix = prefix != null ? prefix : "";
        namespaceUri = namespaceUri != null ? namespaceUri : "";
        localName = Objects.requireNonNull(localName, "localName must not be null");
    }

    public static QNameValue of(String localName) {
        if (localName == null) return new QNameValue("", "", "");
        if (localName.startsWith("Q{") && localName.contains("}")) {
            int closeIdx = localName.indexOf('}');
            String uri = localName.substring(2, closeIdx);
            String local = localName.substring(closeIdx + 1);
            String prefix = "http://www.w3.org/2005/xqt-errors".equals(uri) ? "err" : "";
            return new QNameValue(prefix, uri, local);
        }
        if (localName.contains(":")) {
            int idx = localName.indexOf(':');
            String prefix = localName.substring(0, idx);
            String local = localName.substring(idx + 1);
            String uri = switch (prefix) {
                case "fn" -> "http://www.w3.org/2005/xpath-functions";
                case "xs" -> "http://www.w3.org/2001/XMLSchema";
                case "math" -> "http://www.w3.org/2005/xpath-functions/math";
                case "map" -> "http://www.w3.org/2005/xpath-functions/map";
                case "array" -> "http://www.w3.org/2005/xpath-functions/array";
                case "xsl" -> "http://www.w3.org/1999/XSL/Transform";
                case "err" -> "http://www.w3.org/2005/xqt-errors";
                default -> "";
            };
            return new QNameValue(prefix, uri, local);
        }
        return new QNameValue("", "", localName);
    }

    public static QNameValue of(String prefix, String namespaceUri, String localName) {
        return new QNameValue(prefix, namespaceUri, localName);
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.QNAME;
    }

    public String toEQName() {
        return namespaceUri.isEmpty() ? localName : "Q{" + namespaceUri + "}" + localName;
    }

    @Override
    public String stringValue() {
        return prefix.isEmpty() ? localName : prefix + ":" + localName;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof QNameValue other)) return false;
        return Objects.equals(localName, other.localName)
                && Objects.equals(namespaceUri, other.namespaceUri);
    }

    @Override
    public int hashCode() {
        return Objects.hash(localName, namespaceUri);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
