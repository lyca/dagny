package de.lyca.dagny.compiler.xpath.ast;

import java.util.Objects;

public record VariableRefExpr(String prefix, String namespaceUri, String localName) implements XPathNode {
    public VariableRefExpr {
        Objects.requireNonNull(localName, "localName must not be null");
    }

    public VariableRefExpr(String prefix, String localName) {
        this(prefix, null, localName);
    }

    public VariableRefExpr(String localName) {
        this(null, null, localName);
    }

    public String name() {
        return prefix != null && !prefix.isEmpty() ? prefix + ":" + localName : localName;
    }

    public String eqName() {
        if (namespaceUri != null && !namespaceUri.isEmpty()) {
            return "Q{" + namespaceUri + "}" + localName;
        }
        if (prefix != null && !prefix.isEmpty()) {
            if (prefix.startsWith("Q{") || prefix.contains("/") || prefix.contains(":")) {
                return "Q{" + prefix.replace("Q{", "").replace("}", "") + "}" + localName;
            }
            return prefix + ":" + localName;
        }
        return localName;
    }
}
