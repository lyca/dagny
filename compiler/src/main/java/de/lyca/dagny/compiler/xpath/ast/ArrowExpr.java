// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

public record ArrowExpr(XPathNode target, FunctionCallExpr functionCall, SourceLocation location, SequenceType staticType) implements XPathNode {

    public ArrowExpr {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(functionCall, "functionCall must not be null");
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public ArrowExpr(XPathNode target, FunctionCallExpr functionCall, SourceLocation location) {
        this(target, functionCall, location, SequenceType.ITEM_STAR);
    }

    public ArrowExpr(XPathNode target, FunctionCallExpr functionCall) {
        this(target, functionCall, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ArrowExpr that)) return false;
        return Objects.equals(target, that.target) && Objects.equals(functionCall, that.functionCall);
    }

    @Override
    public int hashCode() {
        return Objects.hash(target, functionCall);
    }
}
