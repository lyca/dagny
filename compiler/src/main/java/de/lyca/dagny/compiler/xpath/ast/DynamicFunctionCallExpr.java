// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

/**
 * Represents a dynamic function call: {@code $fn(arg1, arg2)} or {@code (expr)(arg1, arg2)}.
 */
public record DynamicFunctionCallExpr(XPathNode functionExpr, List<XPathNode> arguments, SourceLocation location, SequenceType staticType) implements XPathNode {

    public DynamicFunctionCallExpr {
        arguments = arguments == null ? List.of() : List.copyOf(arguments);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public DynamicFunctionCallExpr(XPathNode functionExpr, List<XPathNode> arguments, SourceLocation location) {
        this(functionExpr, arguments, location, SequenceType.ITEM_STAR);
    }

    public DynamicFunctionCallExpr(XPathNode functionExpr, List<XPathNode> arguments) {
        this(functionExpr, arguments, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DynamicFunctionCallExpr that)) return false;
        return Objects.equals(functionExpr, that.functionExpr) && Objects.equals(arguments, that.arguments);
    }

    @Override
    public int hashCode() {
        return Objects.hash(functionExpr, arguments);
    }
}
