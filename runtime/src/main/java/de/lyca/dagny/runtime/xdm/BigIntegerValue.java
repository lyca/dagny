// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Objects;

/**
 * An XDM xs:integer (or built-in integer subtype) atomic value backed by an arbitrary-precision {@link BigInteger}.
 */
public final class BigIntegerValue implements IntegerItem {

    private final BigInteger value;
    private final String schemaTypeName;

    public BigIntegerValue(BigInteger value) {
        this(value, null);
    }

    public BigIntegerValue(BigInteger value, String schemaTypeName) {
        this.value = Objects.requireNonNull(value, "value must not be null");
        this.schemaTypeName = schemaTypeName;
    }

    public static BigIntegerValue of(BigInteger value) {
        return new BigIntegerValue(value, null);
    }

    public static BigIntegerValue of(BigInteger value, String schemaTypeName) {
        if (schemaTypeName == null || "integer".equals(schemaTypeName)) {
            return of(value);
        }
        return new BigIntegerValue(value, schemaTypeName);
    }

    public static BigIntegerValue of(String value) {
        return of(new BigInteger(value));
    }

    public static BigIntegerValue of(String value, String schemaTypeName) {
        return of(new BigInteger(value), schemaTypeName);
    }

    public BigInteger value() {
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
    public BigInteger asBigInteger() {
        return value;
    }

    @Override
    public long asLong() {
        return value.longValue();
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
    public BigDecimal asBigDecimal() {
        return new BigDecimal(value);
    }

    @Override
    public String stringValue() {
        return value.toString();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof BigIntegerValue other)) return false;
        return Objects.equals(value, other.value);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(value);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
