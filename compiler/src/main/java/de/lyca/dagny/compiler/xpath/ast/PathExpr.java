// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

public record PathExpr(boolean isAbsolute, XPathNode initialExpr, List<StepExpr> steps, SourceLocation location, SequenceType staticType) implements XPathNode {

    public PathExpr {
        steps = steps == null ? List.of() : List.copyOf(steps);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.NODE_STAR;
    }

    public PathExpr(boolean isAbsolute, XPathNode initialExpr, List<StepExpr> steps, SourceLocation location) {
        this(isAbsolute, initialExpr, steps, location, SequenceType.NODE_STAR);
    }

    public PathExpr(boolean isAbsolute, XPathNode initialExpr, List<StepExpr> steps) {
        this(isAbsolute, initialExpr, steps, SourceLocation.UNKNOWN, SequenceType.NODE_STAR);
    }

    public PathExpr(boolean isAbsolute, List<StepExpr> steps, SourceLocation location) {
        this(isAbsolute, null, steps, location, SequenceType.NODE_STAR);
    }

    public PathExpr(boolean isAbsolute, List<StepExpr> steps) {
        this(isAbsolute, null, steps, SourceLocation.UNKNOWN, SequenceType.NODE_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PathExpr that)) return false;
        return isAbsolute == that.isAbsolute && Objects.equals(initialExpr, that.initialExpr) && Objects.equals(steps, that.steps);
    }

    @Override
    public int hashCode() {
        return Objects.hash(isAbsolute, initialExpr, steps);
    }
}
