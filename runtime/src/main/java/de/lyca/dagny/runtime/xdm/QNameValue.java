package de.lyca.dagny.runtime.xdm;

import java.util.Objects;

/**\n * Represents an xs:QName atomic value.\n */
public record QNameValue(String prefix, String namespaceUri, String localName) implements AtomicItem {

    public QNameValue {
        prefix = prefix != null ? prefix : "";
        namespaceUri = namespaceUri != null ? namespaceUri : "";
        localName = Objects.requireNonNull(localName, "localName must not be null");
    }

    public static QNameValue of(String localName) {
        if (localName.contains(":")) {
            int idx = localName.indexOf(':');
            return new QNameValue(localName.substring(0, idx), "", localName.substring(idx + 1));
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
