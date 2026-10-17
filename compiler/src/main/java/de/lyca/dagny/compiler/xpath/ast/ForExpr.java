package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

public record ForExpr(List<ForBinding> bindings, XPathNode returnExpr, SourceLocation location, SequenceType staticType) implements XPathNode {

    public record ForBinding(String varName, XPathNode inExpr) {}

    public ForExpr {
        bindings = bindings == null ? List.of() : List.copyOf(bindings);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public ForExpr(List<ForBinding> bindings, XPathNode returnExpr, SourceLocation location) {
        this(bindings, returnExpr, location, SequenceType.ITEM_STAR);
    }

    public ForExpr(List<ForBinding> bindings, XPathNode returnExpr) {
        this(bindings, returnExpr, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ForExpr that)) return false;
        return Objects.equals(bindings, that.bindings) && Objects.equals(returnExpr, that.returnExpr);
    }

    @Override
    public int hashCode() {
        return Objects.hash(bindings, returnExpr);
    }
}
