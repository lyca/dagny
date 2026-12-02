// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

/**
 * AST node for XPath 3.1 {@code expr castable as SingleType}.
 */
public record CastableExpr(XPathNode expr, SingleType singleType, SourceLocation location, SequenceType staticType) implements XPathNode {

    public CastableExpr {
        Objects.requireNonNull(expr, "expr must not be null");
        Objects.requireNonNull(singleType, "singleType must not be null");
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.BOOLEAN;
    }

    public CastableExpr(XPathNode expr, SingleType singleType, SourceLocation location) {
        this(expr, singleType, location, SequenceType.BOOLEAN);
    }

    public CastableExpr(XPathNode expr, SingleType singleType) {
        this(expr, singleType, SourceLocation.UNKNOWN, SequenceType.BOOLEAN);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CastableExpr that)) return false;
        return Objects.equals(expr, that.expr) && Objects.equals(singleType, that.singleType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(expr, singleType);
    }
}
