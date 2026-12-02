// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;

/**
 * An XDM xs:double atomic value backed by a 64-bit IEEE 754 floating point number.
 */
public record DoubleValue(double value) implements NumericItem {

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

    public static String format(double value) {
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (value == Double.POSITIVE_INFINITY) {
            return "INF";
        }
        if (value == Double.NEGATIVE_INFINITY) {
            return "-INF";
        }
        if (value == 0.0) {
            return (1.0 / value < 0) ? "-0" : "0";
        }
        double abs = Math.abs(value);
        if (abs >= 0.000001 && abs < 1_000_000) {
            if (value == (long) value) {
                return Long.toString((long) value);
            }
            return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
        }
        BigDecimal bd = BigDecimal.valueOf(abs).stripTrailingZeros();
        String digits = bd.unscaledValue().toString();
        int exp = bd.precision() - bd.scale() - 1;
        String frac = digits.length() > 1 ? digits.substring(1) : "0";
        return (value < 0 ? "-" : "") + digits.charAt(0) + "." + frac + "E" + exp;
    }

    @Override
    public String stringValue() {
        return format(value);
    }

    @Override
    public String toString() {
        return stringValue();
    }
}
