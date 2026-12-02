// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

public record SimpleMapExpr(XPathNode left, XPathNode right, boolean isSlash, SourceLocation location, SequenceType staticType) implements XPathNode {

    public SimpleMapExpr {
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public SimpleMapExpr(XPathNode left, XPathNode right, boolean isSlash, SourceLocation location) {
        this(left, right, isSlash, location, SequenceType.ITEM_STAR);
    }

    public SimpleMapExpr(XPathNode left, XPathNode right, boolean isSlash) {
        this(left, right, isSlash, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public SimpleMapExpr(XPathNode left, XPathNode right) {
        this(left, right, false, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SimpleMapExpr that)) return false;
        return isSlash == that.isSlash && Objects.equals(left, that.left) && Objects.equals(right, that.right);
    }

    @Override
    public int hashCode() {
        return Objects.hash(left, right, isSlash);
    }
}
