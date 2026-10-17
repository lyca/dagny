package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

public record FunctionCallExpr(String prefix, String localName, List<XPathNode> arguments, String namespaceUri, SourceLocation location, SequenceType staticType) implements XPathNode {

    public FunctionCallExpr {
        Objects.requireNonNull(localName, "localName must not be null");
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public FunctionCallExpr(StructuredQName qname, List<XPathNode> arguments, SourceLocation location, SequenceType staticType) {
        this(qname.prefix().isEmpty() ? null : qname.prefix(), qname.localName(), arguments, qname.uri().isEmpty() ? null : qname.uri(), location, staticType);
    }

    public FunctionCallExpr(StructuredQName qname, List<XPathNode> arguments, SourceLocation location) {
        this(qname, arguments, location, SequenceType.ITEM_STAR);
    }

    public FunctionCallExpr(StructuredQName qname, List<XPathNode> arguments) {
        this(qname, arguments, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public FunctionCallExpr(String prefix, String localName, List<XPathNode> arguments, String namespaceUri, SourceLocation location) {
        this(prefix, localName, arguments, namespaceUri, location, SequenceType.ITEM_STAR);
    }

    public FunctionCallExpr(String prefix, String localName, List<XPathNode> arguments, String namespaceUri) {
        this(prefix, localName, arguments, namespaceUri, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public FunctionCallExpr(String prefix, String localName, List<XPathNode> arguments) {
        this(prefix, localName, arguments, null, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public StructuredQName qname() {
        return StructuredQName.of(prefix != null ? prefix : "", namespaceUri != null ? namespaceUri : "", localName);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof FunctionCallExpr that)) return false;
        return Objects.equals(prefix, that.prefix) && Objects.equals(localName, that.localName)
                && Objects.equals(arguments, that.arguments) && Objects.equals(namespaceUri, that.namespaceUri);
    }

    @Override
    public int hashCode() {
        return Objects.hash(prefix, localName, arguments, namespaceUri);
    }
}
