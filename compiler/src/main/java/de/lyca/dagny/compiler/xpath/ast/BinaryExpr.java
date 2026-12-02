// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Map;
import java.util.Objects;

public record BinaryExpr(BinaryOp op, XPathNode left, XPathNode right, SourceLocation location, SequenceType staticType, Map<String, String> inScopeNamespaces) implements XPathNode {

    public BinaryExpr {
        Objects.requireNonNull(op, "op must not be null");
        Objects.requireNonNull(left, "left must not be null");
        Objects.requireNonNull(right, "right must not be null");
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : defaultType(op);
        inScopeNamespaces = inScopeNamespaces != null ? Map.copyOf(inScopeNamespaces) : Map.of();
    }

    public BinaryExpr(BinaryOp op, XPathNode left, XPathNode right, SourceLocation location, SequenceType staticType) {
        this(op, left, right, location, staticType, Map.of());
    }

    public BinaryExpr(BinaryOp op, XPathNode left, XPathNode right, SourceLocation location) {
        this(op, left, right, location, defaultType(op), Map.of());
    }

    public BinaryExpr(BinaryOp op, XPathNode left, XPathNode right) {
        this(op, left, right, SourceLocation.UNKNOWN, defaultType(op), Map.of());
    }

    private static SequenceType defaultType(BinaryOp op) {
        if (op == null) return SequenceType.ITEM_STAR;
        return switch (op) {
            case OR, AND, EQ, NE, LT, LE, GT, GE,
                 EQ_V, NE_V, LT_V, LE_V, GT_V, GE_V,
                 IS, NODE_BEFORE, NODE_AFTER -> SequenceType.BOOLEAN;
            case CONCAT -> SequenceType.STRING;
            case TO -> SequenceType.INTEGER_STAR;
            default -> SequenceType.ITEM_STAR;
        };
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof BinaryExpr that)) return false;
        return op == that.op && Objects.equals(left, that.left) && Objects.equals(right, that.right);
    }

    @Override
    public int hashCode() {
        return Objects.hash(op, left, right);
    }
}
