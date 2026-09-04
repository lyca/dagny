package de.lyca.dagny.compiler.xpath.ast;

import java.util.Objects;

public record UnaryExpr(UnaryOp op, XPathNode operand) implements XPathNode {
    public UnaryExpr {
        Objects.requireNonNull(op, "op must not be null");
        Objects.requireNonNull(operand, "operand must not be null");
    }
}
