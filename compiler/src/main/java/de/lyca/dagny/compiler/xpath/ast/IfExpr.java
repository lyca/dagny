package de.lyca.dagny.compiler.xpath.ast;

import java.util.Objects;

public record IfExpr(XPathNode condition, XPathNode thenExpr, XPathNode elseExpr) implements XPathNode {
    public IfExpr {
        Objects.requireNonNull(condition, "condition must not be null");
        Objects.requireNonNull(thenExpr, "thenExpr must not be null");
        Objects.requireNonNull(elseExpr, "elseExpr must not be null");
    }
}
