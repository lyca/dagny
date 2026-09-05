package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

/**
 * Represents a sequence constructed via the comma operator: {@code expr1, expr2, ...}.
 */
public record SequenceConstructorExpr(List<XPathNode> items) implements XPathNode {
    public SequenceConstructorExpr {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
