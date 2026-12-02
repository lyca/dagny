// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.xdm.QNameValue;
import java.io.Serializable;
import java.util.Objects;

/**
 * Structured QName representation for error codes and identifiers (XPath 3.1 / XSLT 3.0).
 */
public record StructuredQName(String prefix, String uri, String localName) implements Serializable {

    public static final String ERR_NAMESPACE = "http://www.w3.org/2005/xqt-errors";
    public static final String ERR_PREFIX = "err";

    public StructuredQName {
        prefix = prefix != null ? prefix : "";
        uri = uri != null ? uri : "";
        localName = Objects.requireNonNull(localName, "localName must not be null");
    }

    public static StructuredQName of(String prefix, String uri, String localName) {
        return new StructuredQName(prefix, uri, localName);
    }

    public static StructuredQName of(String uri, String localName) {
        String prefix = ERR_NAMESPACE.equals(uri) ? ERR_PREFIX : "";
        return new StructuredQName(prefix, uri, localName);
    }

    public static StructuredQName fromErrorCode(String code) {
        if (code == null || code.isEmpty()) {
            return new StructuredQName(ERR_PREFIX, ERR_NAMESPACE, "");
        }
        // EQName syntax: Q{uri}local
        if (code.startsWith("Q{") && code.contains("}")) {
            int closeIdx = code.indexOf('}');
            String u = code.substring(2, closeIdx);
            String local = code.substring(closeIdx + 1);
            String p = ERR_NAMESPACE.equals(u) ? ERR_PREFIX : "";
            return new StructuredQName(p, u, local);
        }
        // Clark notation: {uri}local
        if (code.startsWith("{") && code.contains("}")) {
            int closeIdx = code.indexOf('}');
            String u = code.substring(1, closeIdx);
            String local = code.substring(closeIdx + 1);
            String p = ERR_NAMESPACE.equals(u) ? ERR_PREFIX : "";
            return new StructuredQName(p, u, local);
        }
        // Lexical QName: prefix:local
        if (code.contains(":")) {
            int colonIdx = code.indexOf(':');
            String p = code.substring(0, colonIdx);
            String local = code.substring(colonIdx + 1);
            String u = ERR_PREFIX.equals(p) ? ERR_NAMESPACE : "";
            return new StructuredQName(p, u, local);
        }
        // Plain error code (standard error if standard 4-letter + 4-digit code)
        if (isStandardErrorCode(code)) {
            return new StructuredQName(ERR_PREFIX, ERR_NAMESPACE, code);
        }
        return new StructuredQName("", "", code);
    }

    private static boolean isStandardErrorCode(String code) {
        if (code != null && code.length() == 8) {
            for (int i = 0; i < 4; i++) {
                if (!Character.isUpperCase(code.charAt(i))) return false;
            }
            for (int i = 4; i < 8; i++) {
                if (!Character.isDigit(code.charAt(i))) return false;
            }
            return true;
        }
        return false;
    }

    public static StructuredQName fromQName(QNameValue qname) {
        if (qname == null) return null;
        return new StructuredQName(qname.prefix(), qname.namespaceUri(), qname.localName());
    }

    public QNameValue toQNameValue() {
        return QNameValue.of(prefix, uri, localName);
    }

    public String clarkName() {
        if (uri.isEmpty()) {
            return localName;
        }
        return "{" + uri + "}" + localName;
    }

    public String eqName() {
        if (uri.isEmpty()) {
            return localName;
        }
        return "Q{" + uri + "}" + localName;
    }

    public String lexicalName() {
        if (prefix.isEmpty()) {
            return localName;
        }
        return prefix + ":" + localName;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof StructuredQName other)) return false;
        return Objects.equals(localName, other.localName)
                && Objects.equals(uri, other.uri);
    }

    @Override
    public int hashCode() {
        return Objects.hash(localName, uri);
    }

    @Override
    public String toString() {
        return eqName();
    }
}
