package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

public record VariableRefExpr(String prefix, String namespaceUri, String localName, SourceLocation location, SequenceType staticType) implements XPathNode {

    public VariableRefExpr {
        Objects.requireNonNull(localName, "localName must not be null");
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public VariableRefExpr(String prefix, String namespaceUri, String localName, SourceLocation location) {
        this(prefix, namespaceUri, localName, location, SequenceType.ITEM_STAR);
    }

    public VariableRefExpr(String prefix, String namespaceUri, String localName) {
        this(prefix, namespaceUri, localName, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public VariableRefExpr(String prefix, String localName) {
        this(prefix, null, localName, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public VariableRefExpr(String localName) {
        this(null, null, localName, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public String name() {
        return prefix != null && !prefix.isEmpty() ? prefix + ":" + localName : localName;
    }

    public String eqName() {
        if (namespaceUri != null && !namespaceUri.isEmpty()) {
            return "Q{" + namespaceUri + "}" + localName;
        }
        if (prefix != null && !prefix.isEmpty()) {
            if (prefix.startsWith("Q{") || prefix.contains("/") || prefix.contains(":")) {
                return "Q{" + prefix.replace("Q{", "").replace("}", "") + "}" + localName;
            }
            return prefix + ":" + localName;
        }
        return localName;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VariableRefExpr that)) return false;
        return Objects.equals(prefix, that.prefix) && Objects.equals(namespaceUri, that.namespaceUri) && Objects.equals(localName, that.localName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(prefix, namespaceUri, localName);
    }
}
