package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

public record ForExpr(List<ForBinding> bindings, XPathNode returnExpr) implements XPathNode {
    public record ForBinding(String varName, XPathNode inExpr) {}
}
