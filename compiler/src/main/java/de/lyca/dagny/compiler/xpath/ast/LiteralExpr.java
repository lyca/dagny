package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.xdm.AtomicItem;

import java.util.Objects;

public record LiteralExpr(AtomicItem value) implements XPathNode {
    public LiteralExpr {
        Objects.requireNonNull(value, "value must not be null");
    }
}
