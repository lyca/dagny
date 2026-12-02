// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.Objects;

public record LiteralExpr(AtomicItem value, SourceLocation location, SequenceType staticType) implements XPathNode {

    public LiteralExpr {
        Objects.requireNonNull(value, "value must not be null");
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : defaultType(value);
    }

    public LiteralExpr(AtomicItem value, SourceLocation location) {
        this(value, location, defaultType(value));
    }

    public LiteralExpr(AtomicItem value) {
        this(value, SourceLocation.UNKNOWN, defaultType(value));
    }

    private static SequenceType defaultType(AtomicItem value) {
        if (value instanceof IntegerItem) return SequenceType.INTEGER;
        if (value instanceof StringValue) return SequenceType.STRING;
        if (value instanceof BooleanValue) return SequenceType.BOOLEAN;
        if (value instanceof DoubleValue) return SequenceType.DOUBLE;
        if (value instanceof DecimalValue) return SequenceType.DECIMAL;
        return SequenceType.ITEM;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LiteralExpr that)) return false;
        return Objects.equals(value, that.value);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(value);
    }
}
