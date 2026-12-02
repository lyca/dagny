// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

public record StepExpr(
        Axis axis,
        NodeTest nodeTest,
        List<XPathNode> predicates,
        SourceLocation location,
        SequenceType staticType,
        StructuredQName resolvedName
) implements XPathNode {

    public StepExpr {
        Objects.requireNonNull(axis, "axis must not be null");
        Objects.requireNonNull(nodeTest, "nodeTest must not be null");
        predicates = predicates == null ? List.of() : List.copyOf(predicates);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.NODE_STAR;
    }

    public StepExpr(Axis axis, NodeTest nodeTest, List<XPathNode> predicates, SourceLocation location, SequenceType staticType) {
        this(axis, nodeTest, predicates, location, staticType, null);
    }

    public StepExpr(Axis axis, NodeTest nodeTest, List<XPathNode> predicates, SourceLocation location) {
        this(axis, nodeTest, predicates, location, SequenceType.NODE_STAR, null);
    }

    public StepExpr(Axis axis, NodeTest nodeTest, List<XPathNode> predicates) {
        this(axis, nodeTest, predicates, SourceLocation.UNKNOWN, SequenceType.NODE_STAR, null);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StepExpr that)) return false;
        return axis == that.axis && Objects.equals(nodeTest, that.nodeTest) && Objects.equals(predicates, that.predicates);
    }

    @Override
    public int hashCode() {
        return Objects.hash(axis, nodeTest, predicates);
    }
}
