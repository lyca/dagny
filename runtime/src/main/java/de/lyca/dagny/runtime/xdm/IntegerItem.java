// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.math.BigInteger;

/**
 * An XDM xs:integer atomic item.
 * Sealed interface implemented by {@link IntegerValue} (fast 64-bit long)
 * and {@link BigIntegerValue} (arbitrary-precision integer).
 */
public sealed interface IntegerItem extends NumericItem permits IntegerValue, BigIntegerValue {

    BigInteger asBigInteger();

    @Override
    default AtomicType atomicType() {
        return AtomicType.INTEGER;
    }

    static IntegerItem of(long value) {
        return IntegerValue.of(value);
    }

    static IntegerItem of(BigInteger value) {
        return NumericOperations.toIntegerItem(value);
    }

    static IntegerItem of(String text) {
        String trimmed = text.trim();
        try {
            return IntegerValue.of(Long.parseLong(trimmed));
        } catch (NumberFormatException e) {
            return of(new BigInteger(trimmed));
        }
    }
}
