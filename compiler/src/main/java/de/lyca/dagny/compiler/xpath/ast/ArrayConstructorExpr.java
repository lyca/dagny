package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

public record ArrayConstructorExpr(List<XPathNode> items) implements XPathNode {
    public ArrayConstructorExpr {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
