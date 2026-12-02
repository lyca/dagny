// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.util.Objects;

/**
 * An XDM xs:anyURI atomic value.
 */
public record AnyUriValue(String value) implements AtomicItem {

    public static final AnyUriValue EMPTY = new AnyUriValue("");

    public AnyUriValue {
        Objects.requireNonNull(value, "value must not be null");
    }

    public static AnyUriValue of(String value) {
        if (value == null || value.isEmpty()) {
            return EMPTY;
        }
        return new AnyUriValue(value);
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.ANY_URI;
    }

    @Override
    public String stringValue() {
        return value;
    }

    @Override
    public String toString() {
        return value;
    }
}
