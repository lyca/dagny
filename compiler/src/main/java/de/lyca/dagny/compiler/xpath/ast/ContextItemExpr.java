// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

public record ContextItemExpr(SourceLocation location, SequenceType staticType) implements XPathNode {

    public static final ContextItemExpr INSTANCE = new ContextItemExpr(SourceLocation.UNKNOWN, SequenceType.ITEM_OPTIONAL);

    public ContextItemExpr {
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_OPTIONAL;
    }

    public ContextItemExpr(SourceLocation location) {
        this(location, SequenceType.ITEM_OPTIONAL);
    }

    public ContextItemExpr() {
        this(SourceLocation.UNKNOWN, SequenceType.ITEM_OPTIONAL);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ContextItemExpr;
    }

    @Override
    public int hashCode() {
        return ContextItemExpr.class.hashCode();
    }
}
