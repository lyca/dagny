package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

public record MapConstructorExpr(List<MapEntry> entries) implements XPathNode {
    public MapConstructorExpr {
        entries = entries == null ? List.of() : List.copyOf(entries);
    }
}
