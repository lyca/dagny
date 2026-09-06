package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

public record LetExpr(List<LetBinding> bindings, XPathNode returnExpr) implements XPathNode {
    public record LetBinding(String varName, XPathNode assignExpr) {}
}
