package de.lyca.dagny.compiler.xpath.ast;

public record SimpleMapExpr(XPathNode left, XPathNode right, boolean isSlash) implements XPathNode {
    public SimpleMapExpr(XPathNode left, XPathNode right) {
        this(left, right, false);
    }
}
