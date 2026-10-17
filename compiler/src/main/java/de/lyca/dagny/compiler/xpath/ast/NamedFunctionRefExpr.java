package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

/**
 * Represents a named function reference: {@code fn:concat#2}, {@code math:sqrt#1}.
 */
public record NamedFunctionRefExpr(String functionName, int arity, SourceLocation location, SequenceType staticType) implements XPathNode {

    public NamedFunctionRefExpr {
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.FUNCTION;
    }

    public NamedFunctionRefExpr(String functionName, int arity, SourceLocation location) {
        this(functionName, arity, location, SequenceType.FUNCTION);
    }

    public NamedFunctionRefExpr(String functionName, int arity) {
        this(functionName, arity, SourceLocation.UNKNOWN, SequenceType.FUNCTION);
    }

    public StructuredQName qname() {
        if (functionName == null) return null;
        if (functionName.startsWith("Q{")) {
            int close = functionName.indexOf('}');
            if (close != -1) {
                return StructuredQName.of("", functionName.substring(2, close), functionName.substring(close + 1));
            }
        }
        int colon = functionName.indexOf(':');
        if (colon > 0) {
            return StructuredQName.of(functionName.substring(0, colon), "", functionName.substring(colon + 1));
        }
        return StructuredQName.of("", "", functionName);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof NamedFunctionRefExpr that)) return false;
        return arity == that.arity && Objects.equals(functionName, that.functionName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(functionName, arity);
    }
}
