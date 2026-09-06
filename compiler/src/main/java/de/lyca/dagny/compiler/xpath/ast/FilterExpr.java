package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

public record FilterExpr(XPathNode expr, List<XPathNode> predicates) implements XPathNode {
    public FilterExpr {
        predicates = predicates == null ? List.of() : List.copyOf(predicates);
    }
}
