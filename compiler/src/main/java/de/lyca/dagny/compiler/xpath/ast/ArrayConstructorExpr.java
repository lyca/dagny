// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

public record ArrayConstructorExpr(List<XPathNode> items, boolean isCurly, SourceLocation location, SequenceType staticType) implements XPathNode {

    public ArrayConstructorExpr {
        items = items == null ? List.of() : List.copyOf(items);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ARRAY;
    }

    public ArrayConstructorExpr(List<XPathNode> items, boolean isCurly, SourceLocation location) {
        this(items, isCurly, location, SequenceType.ARRAY);
    }

    public ArrayConstructorExpr(List<XPathNode> items, boolean isCurly) {
        this(items, isCurly, SourceLocation.UNKNOWN, SequenceType.ARRAY);
    }

    public ArrayConstructorExpr(List<XPathNode> items) {
        this(items, false, SourceLocation.UNKNOWN, SequenceType.ARRAY);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ArrayConstructorExpr that)) return false;
        return isCurly == that.isCurly && Objects.equals(items, that.items);
    }

    @Override
    public int hashCode() {
        return Objects.hash(items, isCurly);
    }
}
