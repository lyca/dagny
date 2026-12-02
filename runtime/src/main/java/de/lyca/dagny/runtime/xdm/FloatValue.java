// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import java.math.BigDecimal;

/**
 * An XDM xs:float atomic value backed by a 32-bit IEEE 754 floating point number.
 */
public record FloatValue(float value) implements NumericItem {

    public static final FloatValue ZERO = new FloatValue(0.0f);
    public static final FloatValue NaN = new FloatValue(Float.NaN);

    public static FloatValue of(float value) {
        if (Float.floatToRawIntBits(value) == Float.floatToRawIntBits(0.0f)) {
            return ZERO;
        }
        if (Float.isNaN(value)) {
            return NaN;
        }
        return new FloatValue(value);
    }

    @Override
    public AtomicType atomicType() {
        return AtomicType.FLOAT;
    }

    @Override
    public float asFloat() {
        return value;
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

    public static String format(float value) {
        if (Float.isNaN(value)) {
            return "NaN";
        }
        if (value == Float.POSITIVE_INFINITY) {
            return "INF";
        }
        if (value == Float.NEGATIVE_INFINITY) {
            return "-INF";
        }
        if (value == 0.0f) {
            return (1.0f / value < 0) ? "-0" : "0";
        }
        float abs = Math.abs(value);
        if (abs >= 0.000001f && abs < 1_000_000f) {
            if (value == (long) value) {
                return Long.toString((long) value);
            }
            return new BigDecimal(Float.toString(value)).stripTrailingZeros().toPlainString();
        }
        BigDecimal bd = new BigDecimal(Float.toString(abs)).stripTrailingZeros();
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
