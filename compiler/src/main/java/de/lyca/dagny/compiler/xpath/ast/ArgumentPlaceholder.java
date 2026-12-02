// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

/**
 * Represents an argument placeholder {@code ?} in partial function application.
 */
public record ArgumentPlaceholder(SourceLocation location, SequenceType staticType) implements XPathNode {

    public static final ArgumentPlaceholder INSTANCE = new ArgumentPlaceholder(SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);

    public ArgumentPlaceholder {
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public ArgumentPlaceholder(SourceLocation location) {
        this(location, SequenceType.ITEM_STAR);
    }

    public ArgumentPlaceholder() {
        this(SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ArgumentPlaceholder;
    }

    @Override
    public int hashCode() {
        return ArgumentPlaceholder.class.hashCode();
    }
}
