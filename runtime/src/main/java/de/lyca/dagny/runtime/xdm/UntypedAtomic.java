// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.util.Objects;

/**
 * An XDM xs:untypedAtomic atomic value.
 */
public record UntypedAtomic(String value) implements AtomicItem {

    public static final UntypedAtomic EMPTY = new UntypedAtomic("");

    public UntypedAtomic {
        Objects.requireNonNull(value, "value must not be null");
    }

    public static UntypedAtomic of(String value) {
        if (value == null || value.isEmpty()) {
            return EMPTY;
        }
        return new UntypedAtomic(value);
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.UNTYPED_ATOMIC;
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
