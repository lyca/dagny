package de.lyca.dagny.compiler.xpath.ast;

import java.util.Objects;

public record BinaryExpr(BinaryOp op, XPathNode left, XPathNode right) implements XPathNode {
    public BinaryExpr {
        Objects.requireNonNull(op, "op must not be null");
        Objects.requireNonNull(left, "left must not be null");
        Objects.requireNonNull(right, "right must not be null");
    }
}
