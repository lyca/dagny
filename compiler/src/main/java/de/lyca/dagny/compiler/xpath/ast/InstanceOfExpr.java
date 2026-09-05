package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

/**
 * AST node representing an XPath 3.1 {@code expr instance of SequenceType} expression.
 */
public record InstanceOfExpr(XPathNode expr, SequenceType sequenceType) implements XPathNode {
    public InstanceOfExpr {
        Objects.requireNonNull(expr, "expr must not be null");
        Objects.requireNonNull(sequenceType, "sequenceType must not be null");
    }
}
