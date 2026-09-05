package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

/**
 * AST node for XPath 3.1 {@code expr treat as SequenceType}.
 */
public record TreatExpr(XPathNode expr, SequenceType sequenceType) implements XPathNode {
    public TreatExpr {
        Objects.requireNonNull(expr, "expr must not be null");
        Objects.requireNonNull(sequenceType, "sequenceType must not be null");
    }
}
