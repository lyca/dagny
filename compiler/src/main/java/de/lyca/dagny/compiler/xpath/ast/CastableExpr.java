package de.lyca.dagny.compiler.xpath.ast;

import java.util.Objects;

/**
 * AST node for XPath 3.1 {@code expr castable as SingleType}.
 */
public record CastableExpr(XPathNode expr, SingleType singleType) implements XPathNode {
    public CastableExpr {
        Objects.requireNonNull(expr, "expr must not be null");
        Objects.requireNonNull(singleType, "singleType must not be null");
    }
}
