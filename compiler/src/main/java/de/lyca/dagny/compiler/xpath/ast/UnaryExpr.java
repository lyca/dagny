// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

public record UnaryExpr(UnaryOp op, XPathNode operand, SourceLocation location, SequenceType staticType) implements XPathNode {

    public UnaryExpr {
        Objects.requireNonNull(op, "op must not be null");
        Objects.requireNonNull(operand, "operand must not be null");
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : (operand != null ? operand.staticType() : SequenceType.ITEM_STAR);
    }

    public UnaryExpr(UnaryOp op, XPathNode operand, SourceLocation location) {
        this(op, operand, location, operand != null ? operand.staticType() : SequenceType.ITEM_STAR);
    }

    public UnaryExpr(UnaryOp op, XPathNode operand) {
        this(op, operand, SourceLocation.UNKNOWN, operand != null ? operand.staticType() : SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UnaryExpr that)) return false;
        return op == that.op && Objects.equals(operand, that.operand);
    }

    @Override
    public int hashCode() {
        return Objects.hash(op, operand);
    }
}
