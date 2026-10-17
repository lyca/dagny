package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

public record LetExpr(List<LetBinding> bindings, XPathNode returnExpr, SourceLocation location, SequenceType staticType) implements XPathNode {

    public record LetBinding(String varName, XPathNode assignExpr) {}

    public LetExpr {
        bindings = bindings == null ? List.of() : List.copyOf(bindings);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : (returnExpr != null ? returnExpr.staticType() : SequenceType.ITEM_STAR);
    }

    public LetExpr(List<LetBinding> bindings, XPathNode returnExpr, SourceLocation location) {
        this(bindings, returnExpr, location, returnExpr != null ? returnExpr.staticType() : SequenceType.ITEM_STAR);
    }

    public LetExpr(List<LetBinding> bindings, XPathNode returnExpr) {
        this(bindings, returnExpr, SourceLocation.UNKNOWN, returnExpr != null ? returnExpr.staticType() : SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LetExpr that)) return false;
        return Objects.equals(bindings, that.bindings) && Objects.equals(returnExpr, that.returnExpr);
    }

    @Override
    public int hashCode() {
        return Objects.hash(bindings, returnExpr);
    }
}
