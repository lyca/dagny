// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

public record LookupExpr(XPathNode target, XPathNode keySpecifier, SourceLocation location, SequenceType staticType) implements XPathNode {

    public LookupExpr {
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public LookupExpr(XPathNode target, XPathNode keySpecifier, SourceLocation location) {
        this(target, keySpecifier, location, SequenceType.ITEM_STAR);
    }

    public LookupExpr(XPathNode target, XPathNode keySpecifier) {
        this(target, keySpecifier, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LookupExpr that)) return false;
        return Objects.equals(target, that.target) && Objects.equals(keySpecifier, that.keySpecifier);
    }

    @Override
    public int hashCode() {
        return Objects.hash(target, keySpecifier);
    }
}
