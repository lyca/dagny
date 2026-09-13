package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;

/**
 * An XDM xs:double atomic value backed by a 64-bit IEEE 754 floating point number.
 */
public record DoubleValue(double value) implements AtomicItem {

    public static final DoubleValue ZERO = new DoubleValue(0.0);
    public static final DoubleValue NaN = new DoubleValue(Double.NaN);

    public static DoubleValue of(double value) {
        if (Double.doubleToRawLongBits(value) == Double.doubleToRawLongBits(0.0)) {
            return ZERO;
        }
        if (Double.isNaN(value)) {
            return NaN;
        }
        return new DoubleValue(value);
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.DOUBLE;
    }

    @Override
    public double asDouble() {
        return value;
    }

    @Override
    public long asLong() {
        return (long) value;
    }

    @Override
    public BigDecimal asBigDecimal() {
        return BigDecimal.valueOf(value);
    }

    @Override
    public String stringValue() {
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (value == Double.POSITIVE_INFINITY) {
            return "INF";
        }
        if (value == Double.NEGATIVE_INFINITY) {
            return "-INF";
        }
        if (value == 0.0 && 1.0 / value < 0) {
            return "-0";
        }
        return Double.toString(value);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o instanceof DoubleValue dv) {
            return Double.doubleToLongBits(value) == Double.doubleToLongBits(dv.value);
        }
        if (o instanceof IntegerValue iv) {
            return !Double.isNaN(value) && value == iv.asLong();
        }
        if (o instanceof DecimalValue dv) {
            return !Double.isNaN(value) && !Double.isInfinite(value) && BigDecimal.valueOf(value).compareTo(dv.asBigDecimal()) == 0;
        }
        return false;
    }

    @Override
    public int hashCode() {
        long bits = Double.doubleToLongBits(value);
        return (int) (bits ^ (bits >>> 32));
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
