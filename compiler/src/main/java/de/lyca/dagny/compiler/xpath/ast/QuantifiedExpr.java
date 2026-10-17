package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

public record QuantifiedExpr(boolean isEvery, List<QuantBinding> bindings, XPathNode satisfiesExpr, SourceLocation location, SequenceType staticType) implements XPathNode {

    public record QuantBinding(String varName, XPathNode inExpr) {}

    public QuantifiedExpr {
        bindings = bindings == null ? List.of() : List.copyOf(bindings);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.BOOLEAN;
    }

    public QuantifiedExpr(boolean isEvery, List<QuantBinding> bindings, XPathNode satisfiesExpr, SourceLocation location) {
        this(isEvery, bindings, satisfiesExpr, location, SequenceType.BOOLEAN);
    }

    public QuantifiedExpr(boolean isEvery, List<QuantBinding> bindings, XPathNode satisfiesExpr) {
        this(isEvery, bindings, satisfiesExpr, SourceLocation.UNKNOWN, SequenceType.BOOLEAN);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof QuantifiedExpr that)) return false;
        return isEvery == that.isEvery && Objects.equals(bindings, that.bindings) && Objects.equals(satisfiesExpr, that.satisfiesExpr);
    }

    @Override
    public int hashCode() {
        return Objects.hash(isEvery, bindings, satisfiesExpr);
    }
}
