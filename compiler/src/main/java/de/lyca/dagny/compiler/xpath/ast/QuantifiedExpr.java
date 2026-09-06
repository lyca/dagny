package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

public record QuantifiedExpr(boolean isEvery, List<QuantBinding> bindings, XPathNode satisfiesExpr) implements XPathNode {
    public record QuantBinding(String varName, XPathNode inExpr) {}
}
