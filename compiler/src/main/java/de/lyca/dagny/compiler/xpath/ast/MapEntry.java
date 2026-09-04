package de.lyca.dagny.compiler.xpath.ast;

import java.util.Objects;

public record MapEntry(XPathNode key, XPathNode value) {
    public MapEntry {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(value, "value must not be null");
    }
}
