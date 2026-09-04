package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;
import java.util.Objects;

public record FunctionCallExpr(String prefix, String localName, List<XPathNode> arguments) implements XPathNode {
    public FunctionCallExpr {
        Objects.requireNonNull(localName, "localName must not be null");
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
    }
}
