// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Objects;

public record MapConstructorExpr(List<MapEntry> entries, SourceLocation location, SequenceType staticType) implements XPathNode {

    public MapConstructorExpr {
        entries = entries == null ? List.of() : List.copyOf(entries);
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.MAP;
    }

    public MapConstructorExpr(List<MapEntry> entries, SourceLocation location) {
        this(entries, location, SequenceType.MAP);
    }

    public MapConstructorExpr(List<MapEntry> entries) {
        this(entries, SourceLocation.UNKNOWN, SequenceType.MAP);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MapConstructorExpr that)) return false;
        return Objects.equals(entries, that.entries);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(entries);
    }
}
