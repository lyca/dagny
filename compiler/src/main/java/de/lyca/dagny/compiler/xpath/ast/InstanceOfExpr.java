// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

/**
 * AST node representing an XPath 3.1 {@code expr instance of SequenceType} expression.
 */
public record InstanceOfExpr(XPathNode expr, SequenceType sequenceType, SourceLocation location, SequenceType staticType) implements XPathNode {

    public InstanceOfExpr {
        Objects.requireNonNull(expr, "expr must not be null");
        Objects.requireNonNull(sequenceType, "sequenceType must not be null");
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.BOOLEAN;
    }

    public InstanceOfExpr(XPathNode expr, SequenceType sequenceType, SourceLocation location) {
        this(expr, sequenceType, location, SequenceType.BOOLEAN);
    }

    public InstanceOfExpr(XPathNode expr, SequenceType sequenceType) {
        this(expr, sequenceType, SourceLocation.UNKNOWN, SequenceType.BOOLEAN);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof InstanceOfExpr that)) return false;
        return Objects.equals(expr, that.expr) && Objects.equals(sequenceType, that.sequenceType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(expr, sequenceType);
    }
}
