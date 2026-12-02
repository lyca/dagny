// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

/**
 * Represents an inline/anonymous function expression: {@code function($x as xs:integer, $y) as xs:integer { $x + $y }}.
 */
public record InlineFunctionExpr(
        List<String> paramNames,
        List<SequenceType> paramTypes,
        SequenceType returnType,
        XPathNode body,
        SourceLocation location,
        SequenceType staticType,
        List<Integer> paramSlots
) implements XPathNode {

    public InlineFunctionExpr {
        paramNames = paramNames == null ? List.of() : List.copyOf(paramNames);
        paramTypes = paramTypes == null ? List.of() : List.copyOf(paramTypes);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.FUNCTION;
        paramSlots = paramSlots == null ? List.of() : List.copyOf(paramSlots);
    }

    public InlineFunctionExpr(List<String> paramNames, List<SequenceType> paramTypes, SequenceType returnType,
                              XPathNode body, SourceLocation location, SequenceType staticType) {
        this(paramNames, paramTypes, returnType, body, location, staticType, List.of());
    }

    public InlineFunctionExpr(List<String> paramNames, List<SequenceType> paramTypes, SequenceType returnType, XPathNode body, SourceLocation location) {
        this(paramNames, paramTypes, returnType, body, location, SequenceType.FUNCTION, List.of());
    }

    public InlineFunctionExpr(List<String> paramNames, List<SequenceType> paramTypes, SequenceType returnType, XPathNode body) {
        this(paramNames, paramTypes, returnType, body, SourceLocation.UNKNOWN, SequenceType.FUNCTION, List.of());
    }

    public InlineFunctionExpr(List<String> paramNames, XPathNode body) {
        this(paramNames, null, null, body, SourceLocation.UNKNOWN, SequenceType.FUNCTION, List.of());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof InlineFunctionExpr that)) return false;
        return Objects.equals(paramNames, that.paramNames) && Objects.equals(paramTypes, that.paramTypes)
                && Objects.equals(returnType, that.returnType) && Objects.equals(body, that.body);
    }

    @Override
    public int hashCode() {
        return Objects.hash(paramNames, paramTypes, returnType, body);
    }
}
