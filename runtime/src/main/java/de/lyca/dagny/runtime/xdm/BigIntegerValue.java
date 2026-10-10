package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Objects;

/**
 * An XDM xs:integer atomic value backed by an arbitrary-precision {@link BigInteger}.
 */
public record BigIntegerValue(BigInteger value) implements IntegerItem {

    public BigIntegerValue {
        Objects.requireNonNull(value, "value must not be null");
    }

    public static BigIntegerValue of(BigInteger value) {
        return new BigIntegerValue(value);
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
    public String toString() {
        return stringValue();
    }
}
