// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * An XDM xs:integer (or built-in integer subtype) atomic value backed by a 64-bit long.
 */
public final class IntegerValue implements IntegerItem {

    private static final int LOW = -128;
    private static final int HIGH = 127;
    private static final IntegerValue[] CACHE = new IntegerValue[HIGH - LOW + 1];

    static {
        for (int i = 0; i < CACHE.length; i++) {
            CACHE[i] = new IntegerValue(i + LOW, null);
        }
    }

    public static final IntegerValue ZERO = of(0);
    public static final IntegerValue ONE = of(1);

    private final long value;
    private final String schemaTypeName;

    public IntegerValue(long value) {
        this(value, null);
    }

    private IntegerValue(long value, String schemaTypeName) {
        this.value = value;
        this.schemaTypeName = schemaTypeName;
    }

    public static IntegerValue of(long value) {
        if (value >= LOW && value <= HIGH) {
            return CACHE[(int) value - LOW];
        }
        return new IntegerValue(value, null);
    }

    public static IntegerValue of(long value, String schemaTypeName) {
        if (schemaTypeName == null || "integer".equals(schemaTypeName)) {
            return of(value);
        }
        return new IntegerValue(value, schemaTypeName);
    }

    public long value() {
        return value;
    }

    @Override
    public String schemaTypeName() {
        return schemaTypeName;
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.INTEGER;
    }

    @Override
    public long asLong() {
        return value;
    }

    @Override
    public BigInteger asBigInteger() {
        return BigInteger.valueOf(value);
    }

    @Override
    public double asDouble() {
        return (double) value;
    }

    @Override
    public float asFloat() {
        return (float) value;
    }

    @Override
    public BigDecimal asBigDecimal() {
        return BigDecimal.valueOf(value);
    }

    @Override
    public String stringValue() {
        return Long.toString(value);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof IntegerValue other)) return false;
        return value == other.value;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(value);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
