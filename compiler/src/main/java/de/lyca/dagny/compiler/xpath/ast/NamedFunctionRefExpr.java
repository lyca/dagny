// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Represents a named function reference: {@code fn:concat#2}, {@code math:sqrt#1}.
 */
public record NamedFunctionRefExpr(String functionName, int arity, SourceLocation location, SequenceType staticType, Map<String, String> inScopeNamespaces) implements XPathNode {

    public NamedFunctionRefExpr {
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.FUNCTION;
        inScopeNamespaces = inScopeNamespaces != null ? Collections.unmodifiableMap(new HashMap<>(inScopeNamespaces)) : null;
    }

    public NamedFunctionRefExpr(String functionName, int arity, SourceLocation location, SequenceType staticType) {
        this(functionName, arity, location, staticType, null);
    }

    public NamedFunctionRefExpr(String functionName, int arity, SourceLocation location) {
        this(functionName, arity, location, SequenceType.FUNCTION, null);
    }

    public NamedFunctionRefExpr(String functionName, int arity) {
        this(functionName, arity, SourceLocation.UNKNOWN, SequenceType.FUNCTION, null);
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
        return arity == that.arity && Objects.equals(functionName, that.functionName)
                && Objects.equals(inScopeNamespaces, that.inScopeNamespaces);
    }

    @Override
    public int hashCode() {
        return Objects.hash(functionName, arity, inScopeNamespaces);
    }
}
