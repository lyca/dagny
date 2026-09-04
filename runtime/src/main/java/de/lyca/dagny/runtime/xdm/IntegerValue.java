package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;

/**
 * An XDM xs:integer atomic value backed by a 64-bit long.
 */
public final class IntegerValue implements AtomicItem {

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

    private final long value;

    private IntegerValue(long value) {
        this.value = value;
    }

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
    public double asDouble() {
        return (double) value;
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
        if (o instanceof IntegerValue that) {
            return this.value == that.value;
        }
        return false;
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
