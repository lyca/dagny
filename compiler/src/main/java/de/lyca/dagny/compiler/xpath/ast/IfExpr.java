// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

public record IfExpr(XPathNode condition, XPathNode thenExpr, XPathNode elseExpr, SourceLocation location, SequenceType staticType) implements XPathNode {

    public IfExpr {
        Objects.requireNonNull(condition, "condition must not be null");
        Objects.requireNonNull(thenExpr, "thenExpr must not be null");
        Objects.requireNonNull(elseExpr, "elseExpr must not be null");
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public IfExpr(XPathNode condition, XPathNode thenExpr, XPathNode elseExpr, SourceLocation location) {
        this(condition, thenExpr, elseExpr, location, SequenceType.ITEM_STAR);
    }

    public IfExpr(XPathNode condition, XPathNode thenExpr, XPathNode elseExpr) {
        this(condition, thenExpr, elseExpr, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof IfExpr that)) return false;
        return Objects.equals(condition, that.condition) && Objects.equals(thenExpr, that.thenExpr) && Objects.equals(elseExpr, that.elseExpr);
    }

    @Override
    public int hashCode() {
        return Objects.hash(condition, thenExpr, elseExpr);
    }
}
