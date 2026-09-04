package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;
import java.util.Objects;

public record StepExpr(Axis axis, NodeTest nodeTest, List<XPathNode> predicates) implements XPathNode {
    public StepExpr {
        Objects.requireNonNull(axis, "axis must not be null");
        Objects.requireNonNull(nodeTest, "nodeTest must not be null");
        predicates = predicates == null ? List.of() : List.copyOf(predicates);
    }
}
