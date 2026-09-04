package de.lyca.dagny.compiler.xpath.ast;

import java.util.Objects;

public record VariableRefExpr(String prefix, String localName) implements XPathNode {
    public VariableRefExpr {
        Objects.requireNonNull(localName, "localName must not be null");
    }

    public VariableRefExpr(String localName) {
        this(null, localName);
    }

    public String name() {
        return prefix != null && !prefix.isEmpty() ? prefix + ":" + localName : localName;
    }
}
