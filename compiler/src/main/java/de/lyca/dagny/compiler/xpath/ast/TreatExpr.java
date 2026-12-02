// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

/**
 * AST node for XPath 3.1 {@code expr treat as SequenceType}.
 */
public record TreatExpr(XPathNode expr, SequenceType sequenceType, SourceLocation location, SequenceType staticType) implements XPathNode {

    public TreatExpr {
        Objects.requireNonNull(expr, "expr must not be null");
        Objects.requireNonNull(sequenceType, "sequenceType must not be null");
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : sequenceType;
    }

    public TreatExpr(XPathNode expr, SequenceType sequenceType, SourceLocation location) {
        this(expr, sequenceType, location, sequenceType);
    }

    public TreatExpr(XPathNode expr, SequenceType sequenceType) {
        this(expr, sequenceType, SourceLocation.UNKNOWN, sequenceType);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TreatExpr that)) return false;
        return Objects.equals(expr, that.expr) && Objects.equals(sequenceType, that.sequenceType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(expr, sequenceType);
    }
}
