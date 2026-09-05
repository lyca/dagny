package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

public record ArrayConstructorExpr(List<XPathNode> items, boolean isCurly) implements XPathNode {
    public ArrayConstructorExpr(List<XPathNode> items) {
        this(items, false);
    }

    public ArrayConstructorExpr {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
