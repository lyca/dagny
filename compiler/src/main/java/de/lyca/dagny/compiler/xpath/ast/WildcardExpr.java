// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

public record WildcardExpr(SourceLocation location, SequenceType staticType) implements XPathNode {

    public static final WildcardExpr INSTANCE = new WildcardExpr(SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);

    public WildcardExpr {
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public WildcardExpr(SourceLocation location) {
        this(location, SequenceType.ITEM_STAR);
    }

    public WildcardExpr() {
        this(SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof WildcardExpr;
    }

    @Override
    public int hashCode() {
        return WildcardExpr.class.hashCode();
    }
}
