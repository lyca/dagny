package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * An XDM xs:integer atomic value backed by a 64-bit long.
 */
public record IntegerValue(long value) implements IntegerItem {

    private static final int LOW = -128;
    private static final int HIGH = 127;
    private static final IntegerValue[] CACHE = new IntegerValue[HIGH - LOW + 1];

    static {
        for (int i = 0; i < CACHE.length; i++) {
            CACHE[i] = new IntegerValue(i + LOW);
        }
    }

    public static final IntegerValue ZERO = of(0);
    public static final IntegerValue ONE = of(1);

    public static IntegerValue of(long value) {
        if (value >= LOW && value <= HIGH) {
            return CACHE[(int) value - LOW];
        }
        return new IntegerValue(value);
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
    public String toString() {
        return stringValue();
    }
}
