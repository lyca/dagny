// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

public record FilterExpr(XPathNode expr, List<XPathNode> predicates, SourceLocation location, SequenceType staticType) implements XPathNode {

    public FilterExpr {
        predicates = predicates == null ? List.of() : List.copyOf(predicates);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : (expr != null ? expr.staticType() : SequenceType.ITEM_STAR);
    }

    public FilterExpr(XPathNode expr, List<XPathNode> predicates, SourceLocation location) {
        this(expr, predicates, location, expr != null ? expr.staticType() : SequenceType.ITEM_STAR);
    }

    public FilterExpr(XPathNode expr, List<XPathNode> predicates) {
        this(expr, predicates, SourceLocation.UNKNOWN, expr != null ? expr.staticType() : SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof FilterExpr that)) return false;
        return Objects.equals(expr, that.expr) && Objects.equals(predicates, that.predicates);
    }

    @Override
    public int hashCode() {
        return Objects.hash(expr, predicates);
    }
}
