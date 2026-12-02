// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

public record EmptySequenceExpr(SourceLocation location, SequenceType staticType) implements XPathNode {

    public static final EmptySequenceExpr INSTANCE = new EmptySequenceExpr(SourceLocation.UNKNOWN, SequenceType.EMPTY);

    public EmptySequenceExpr {
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.EMPTY;
    }

    public EmptySequenceExpr(SourceLocation location) {
        this(location, SequenceType.EMPTY);
    }

    public EmptySequenceExpr() {
        this(SourceLocation.UNKNOWN, SequenceType.EMPTY);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof EmptySequenceExpr;
    }

    @Override
    public int hashCode() {
        return EmptySequenceExpr.class.hashCode();
    }
}
