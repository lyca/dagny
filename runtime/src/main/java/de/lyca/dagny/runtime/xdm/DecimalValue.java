// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Objects;

/**
 * An XDM xs:decimal atomic value backed by {@link BigDecimal}.
 */
public record DecimalValue(BigDecimal value) implements NumericItem {

    public static final DecimalValue ZERO = new DecimalValue(BigDecimal.ZERO);
    public static final DecimalValue ONE = new DecimalValue(BigDecimal.ONE);

    public DecimalValue {
        Objects.requireNonNull(value, "value must not be null");
    }

    public static DecimalValue of(BigDecimal value) {
        if (BigDecimal.ZERO.compareTo(value) == 0) {
            return ZERO;
        }
        return new DecimalValue(value);
    }

    public static DecimalValue of(String str) {
        return of(new BigDecimal(str));
    }

    public static DecimalValue of(long val) {
        return of(BigDecimal.valueOf(val));
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.DECIMAL;
    }

    @Override
    public BigDecimal asBigDecimal() {
        return value;
    }

    @Override
    public BigInteger asBigInteger() {
        return value.toBigInteger();
    }

    @Override
    public double asDouble() {
        return value.doubleValue();
    }

    @Override
    public float asFloat() {
        return value.floatValue();
    }

    @Override
    public long asLong() {
        return value.longValue();
    }

    @Override
    public String stringValue() {
        return value.stripTrailingZeros().toPlainString();
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
