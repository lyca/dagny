package de.lyca.dagny.compiler.xpath.ast;

import java.util.Objects;

public record ArrowExpr(XPathNode target, FunctionCallExpr functionCall) implements XPathNode {
    public ArrowExpr {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(functionCall, "functionCall must not be null");
    }
}
