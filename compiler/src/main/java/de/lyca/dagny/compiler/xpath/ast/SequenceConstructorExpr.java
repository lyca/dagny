// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

/**
 * Represents a sequence constructed via the comma operator: {@code expr1, expr2, ...}.
 */
public record SequenceConstructorExpr(List<XPathNode> items, SourceLocation location, SequenceType staticType) implements XPathNode {

    public SequenceConstructorExpr {
        items = items == null ? List.of() : List.copyOf(items);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public SequenceConstructorExpr(List<XPathNode> items, SourceLocation location) {
        this(items, location, SequenceType.ITEM_STAR);
    }

    public SequenceConstructorExpr(List<XPathNode> items) {
        this(items, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SequenceConstructorExpr that)) return false;
        return Objects.equals(items, that.items);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(items);
    }
}
