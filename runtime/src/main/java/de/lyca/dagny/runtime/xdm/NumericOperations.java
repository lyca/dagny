package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;

/**
 * Specification-compliant, allocation-efficient arithmetic and comparison operations
 * for W3C XPath 3.1 and XSLT 3.0 numeric data types.
 */
public final class NumericOperations {

    public static final BigInteger BIG_LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE);
    public static final BigInteger BIG_LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    private NumericOperations() {}

    public static boolean isNumeric(Item item) {
        if (item instanceof AtomicItem ai) {
            AtomicType t = ai.atomicType();
            return t == AtomicType.INTEGER || t == AtomicType.DECIMAL || t == AtomicType.FLOAT || t == AtomicType.DOUBLE;
        }
        return false;
    }

    public static boolean isBackwardsCompatible() {
        de.lyca.dagny.runtime.transform.Controller c = de.lyca.dagny.runtime.transform.Controller.current();
        return c != null && c.isBackwardsCompatible();
    }

    public static boolean isNumericOrUntyped(Item item) {
        if (item instanceof AtomicItem ai) {
            AtomicType t = ai.atomicType();
            if (t == AtomicType.INTEGER || t == AtomicType.DECIMAL || t == AtomicType.FLOAT || t == AtomicType.DOUBLE || t == AtomicType.UNTYPED_ATOMIC) {
                return true;
            }
            if ((t == AtomicType.STRING || t == AtomicType.ANY_URI || t == AtomicType.BOOLEAN) && isBackwardsCompatible()) {
                return true;
            }
        }
        return false;
    }

    public static void checkNumericOrUntyped(AtomicItem a) {
        if (!isNumericOrUntyped(a)) {
            throw new XsltTypeError("XPTY0004", "Arithmetic operand is not numeric: " + a);
        }
    }

    public static IntegerItem toIntegerItem(BigInteger value) {
        if (value.compareTo(BIG_LONG_MIN) >= 0 && value.compareTo(BIG_LONG_MAX) <= 0) {
            return IntegerValue.of(value.longValue());
        }
        return BigIntegerValue.of(value);
    }

    public static double toPrecisionDouble(AtomicItem item) {
        if (item instanceof BooleanValue bv && isBackwardsCompatible()) {
            return bv.asBoolean() ? 1.0 : 0.0;
        }
        if (item instanceof DoubleValue dv) return dv.value();
        if (item instanceof FloatValue fv) return fv.value();
        if (item instanceof UntypedAtomic ua) {
            try {
                return Double.parseDouble(ua.stringValue().trim());
            } catch (NumberFormatException e) {
                if (isBackwardsCompatible()) {
                    return Double.NaN;
                }
                throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double: " + ua.stringValue());
            }
        }
        if ((item instanceof StringValue || item instanceof AnyUriValue) && isBackwardsCompatible()) {
            try {
                return Double.parseDouble(item.stringValue().trim());
            } catch (Exception e) {
                return Double.NaN;
            }
        }
        if (item instanceof IntegerItem || item instanceof DecimalValue) {
            return item.asDouble();
        }
        throw new XsltTypeError("XPTY0004", "Arithmetic operand is not numeric: " + item);
    }

    public static float toPrecisionFloat(AtomicItem item) {
        if (item instanceof FloatValue fv) return fv.value();
        if (item instanceof UntypedAtomic ua) {
            try {
                return Float.parseFloat(ua.stringValue().trim());
            } catch (NumberFormatException e) {
                if (isBackwardsCompatible()) {
                    return Float.NaN;
                }
                throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to float: " + ua.stringValue());
            }
        }
        if ((item instanceof StringValue || item instanceof AnyUriValue) && isBackwardsCompatible()) {
            try {
                return Float.parseFloat(item.stringValue().trim());
            } catch (Exception e) {
                return Float.NaN;
            }
        }
        if (item instanceof IntegerItem || item instanceof DecimalValue) {
            return item.asFloat();
        }
        throw new XsltTypeError("XPTY0004", "Arithmetic operand is not numeric: " + item);
    }

    public static AtomicItem add(AtomicItem a, AtomicItem b) {
        checkNumericOrUntyped(a);
        checkNumericOrUntyped(b);
        if (isBackwardsCompatible()) {
            return DoubleValue.of(toPrecisionDouble(a) + toPrecisionDouble(b));
        }
        if (a instanceof UntypedAtomic || b instanceof UntypedAtomic ||
                a instanceof DoubleValue || b instanceof DoubleValue ||
                a instanceof StringValue || b instanceof StringValue ||
                a instanceof AnyUriValue || b instanceof AnyUriValue) {
            return DoubleValue.of(toPrecisionDouble(a) + toPrecisionDouble(b));
        }
        if (a instanceof FloatValue || b instanceof FloatValue) {
            return FloatValue.of(toPrecisionFloat(a) + toPrecisionFloat(b));
        }
        if (a instanceof DecimalValue || b instanceof DecimalValue) {
            return DecimalValue.of(a.asBigDecimal().add(b.asBigDecimal()));
        }
        if (a instanceof IntegerValue(long x) && b instanceof IntegerValue(long y)) {
            try {
                return IntegerValue.of(Math.addExact(x, y));
            } catch (ArithmeticException e) {
                return BigIntegerValue.of(BigInteger.valueOf(x).add(BigInteger.valueOf(y)));
            }
        }
        return toIntegerItem(a.asBigInteger().add(b.asBigInteger()));
    }

    public static AtomicItem subtract(AtomicItem a, AtomicItem b) {
        checkNumericOrUntyped(a);
        checkNumericOrUntyped(b);
        if (isBackwardsCompatible()) {
            return DoubleValue.of(toPrecisionDouble(a) - toPrecisionDouble(b));
        }
        if (a instanceof UntypedAtomic || b instanceof UntypedAtomic ||
                a instanceof DoubleValue || b instanceof DoubleValue ||
                a instanceof StringValue || b instanceof StringValue ||
                a instanceof AnyUriValue || b instanceof AnyUriValue) {
            return DoubleValue.of(toPrecisionDouble(a) - toPrecisionDouble(b));
        }
        if (a instanceof FloatValue || b instanceof FloatValue) {
            return FloatValue.of(toPrecisionFloat(a) - toPrecisionFloat(b));
        }
        if (a instanceof DecimalValue || b instanceof DecimalValue) {
            return DecimalValue.of(a.asBigDecimal().subtract(b.asBigDecimal()));
        }
        if (a instanceof IntegerValue(long x) && b instanceof IntegerValue(long y)) {
            try {
                return IntegerValue.of(Math.subtractExact(x, y));
            } catch (ArithmeticException e) {
                return BigIntegerValue.of(BigInteger.valueOf(x).subtract(BigInteger.valueOf(y)));
            }
        }
        return toIntegerItem(a.asBigInteger().subtract(b.asBigInteger()));
    }

    public static AtomicItem multiply(AtomicItem a, AtomicItem b) {
        checkNumericOrUntyped(a);
        checkNumericOrUntyped(b);
        if (isBackwardsCompatible()) {
            return DoubleValue.of(toPrecisionDouble(a) * toPrecisionDouble(b));
        }
        if (a instanceof UntypedAtomic || b instanceof UntypedAtomic ||
                a instanceof DoubleValue || b instanceof DoubleValue ||
                a instanceof StringValue || b instanceof StringValue ||
                a instanceof AnyUriValue || b instanceof AnyUriValue) {
            return DoubleValue.of(toPrecisionDouble(a) * toPrecisionDouble(b));
        }
        if (a instanceof FloatValue || b instanceof FloatValue) {
            return FloatValue.of(toPrecisionFloat(a) * toPrecisionFloat(b));
        }
        if (a instanceof DecimalValue || b instanceof DecimalValue) {
            return DecimalValue.of(a.asBigDecimal().multiply(b.asBigDecimal()));
        }
        if (a instanceof IntegerValue(long x) && b instanceof IntegerValue(long y)) {
            try {
                return IntegerValue.of(Math.multiplyExact(x, y));
            } catch (ArithmeticException e) {
                return BigIntegerValue.of(BigInteger.valueOf(x).multiply(BigInteger.valueOf(y)));
            }
        }
        return toIntegerItem(a.asBigInteger().multiply(b.asBigInteger()));
    }

    public static AtomicItem divide(AtomicItem a, AtomicItem b) {
        checkNumericOrUntyped(a);
        checkNumericOrUntyped(b);
        if (isBackwardsCompatible()) {
            return DoubleValue.of(toPrecisionDouble(a) / toPrecisionDouble(b));
        }
        if (a instanceof UntypedAtomic || b instanceof UntypedAtomic ||
                a instanceof DoubleValue || b instanceof DoubleValue ||
                a instanceof StringValue || b instanceof StringValue ||
                a instanceof AnyUriValue || b instanceof AnyUriValue) {
            return DoubleValue.of(toPrecisionDouble(a) / toPrecisionDouble(b));
        }
        if (a instanceof FloatValue || b instanceof FloatValue) {
            return FloatValue.of(toPrecisionFloat(a) / toPrecisionFloat(b));
        }
        BigDecimal bd1 = a.asBigDecimal();
        BigDecimal bd2 = b.asBigDecimal();
        if (bd2.compareTo(BigDecimal.ZERO) == 0) {
            throw new XsltDynamicError("FOAR0001", "Division by zero");
        }
        try {
            return DecimalValue.of(bd1.divide(bd2));
        } catch (ArithmeticException e) {
            return DecimalValue.of(bd1.divide(bd2, MathContext.DECIMAL128).stripTrailingZeros());
        }
    }

    public static AtomicItem integerDivide(AtomicItem a, AtomicItem b) {
        checkNumericOrUntyped(a);
        checkNumericOrUntyped(b);
        if (a instanceof UntypedAtomic || b instanceof UntypedAtomic ||
                a instanceof DoubleValue || b instanceof DoubleValue ||
                a instanceof StringValue || b instanceof StringValue ||
                a instanceof AnyUriValue || b instanceof AnyUriValue ||
                a instanceof FloatValue || b instanceof FloatValue) {
            double d1 = toPrecisionDouble(a);
            double d2 = toPrecisionDouble(b);
            if (Double.isNaN(d1) || Double.isNaN(d2)) {
                throw new XsltDynamicError("FOAR0002", "Numeric operation with NaN");
            }
            if (Double.isInfinite(d1)) {
                throw new XsltDynamicError("FOAR0001", "Cannot perform idiv on infinity");
            }
            if (Double.isInfinite(d2)) {
                return IntegerValue.ZERO;
            }
            if (d2 == 0.0) {
                throw new XsltDynamicError("FOAR0001", "Division by zero");
            }
            double quot = d1 / d2;
            double truncated = quot < 0 ? Math.ceil(quot) : Math.floor(quot);
            if (truncated >= Long.MIN_VALUE && truncated <= Long.MAX_VALUE) {
                return IntegerValue.of((long) truncated);
            }
            return toIntegerItem(new BigDecimal(truncated).toBigInteger());
        }

        BigDecimal bd1 = a.asBigDecimal();
        BigDecimal bd2 = b.asBigDecimal();
        if (bd2.compareTo(BigDecimal.ZERO) == 0) {
            throw new XsltDynamicError("FOAR0001", "Division by zero");
        }

        if (a instanceof IntegerValue(long x) && b instanceof IntegerValue(long y)) {
            if (x == Long.MIN_VALUE && y == -1) {
                return BigIntegerValue.of(BigInteger.valueOf(x).negate());
            }
            return IntegerValue.of(x / y);
        }

        BigInteger bi = bd1.divideToIntegralValue(bd2).toBigIntegerExact();
        return toIntegerItem(bi);
    }

    public static AtomicItem mod(AtomicItem a, AtomicItem b) {
        checkNumericOrUntyped(a);
        checkNumericOrUntyped(b);
        if (isBackwardsCompatible()) {
            return DoubleValue.of(toPrecisionDouble(a) % toPrecisionDouble(b));
        }
        if (a instanceof UntypedAtomic || b instanceof UntypedAtomic ||
                a instanceof DoubleValue || b instanceof DoubleValue ||
                a instanceof StringValue || b instanceof StringValue ||
                a instanceof AnyUriValue || b instanceof AnyUriValue) {
            return DoubleValue.of(toPrecisionDouble(a) % toPrecisionDouble(b));
        }
        if (a instanceof FloatValue || b instanceof FloatValue) {
            return FloatValue.of(toPrecisionFloat(a) % toPrecisionFloat(b));
        }
        if (a instanceof IntegerValue(long x) && b instanceof IntegerValue(long y)) {
            if (y == 0) {
                throw new XsltDynamicError("FOAR0001", "Division by zero");
            }
            return IntegerValue.of(x % y);
        }
        if (a instanceof IntegerItem && b instanceof IntegerItem) {
            BigInteger b2 = b.asBigInteger();
            if (b2.equals(BigInteger.ZERO)) {
                throw new XsltDynamicError("FOAR0001", "Division by zero");
            }
            return toIntegerItem(a.asBigInteger().remainder(b2));
        }
        BigDecimal bd1 = a.asBigDecimal();
        BigDecimal bd2 = b.asBigDecimal();
        if (bd2.compareTo(BigDecimal.ZERO) == 0) {
            throw new XsltDynamicError("FOAR0001", "Division by zero");
        }
        return DecimalValue.of(bd1.remainder(bd2));
    }

    public static AtomicItem negate(AtomicItem a) {
        checkNumericOrUntyped(a);
        if (isBackwardsCompatible()) {
            return DoubleValue.of(-toPrecisionDouble(a));
        }
        if (a instanceof IntegerValue(long x)) {
            if (x == Long.MIN_VALUE) {
                return BigIntegerValue.of(BigInteger.valueOf(x).negate());
            }
            return IntegerValue.of(-x);
        }
        if (a instanceof BigIntegerValue bv) {
            return toIntegerItem(bv.value().negate());
        }
        if (a instanceof DecimalValue dv) {
            return DecimalValue.of(dv.value().negate());
        }
        if (a instanceof FloatValue fv) {
            return FloatValue.of(-fv.value());
        }
        if (a instanceof DoubleValue dv) {
            return DoubleValue.of(-dv.value());
        }
        if (a instanceof UntypedAtomic ua) {
            try {
                return DoubleValue.of(-Double.parseDouble(ua.stringValue().trim()));
            } catch (NumberFormatException e) {
                if (isBackwardsCompatible()) {
                    return DoubleValue.NaN;
                }
                throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double: " + ua.stringValue());
            }
        }
        throw new XsltTypeError("XPTY0004", "Cannot negate non-numeric item: " + a);
    }

    public static boolean matchesPosition(AtomicItem ai, long pos) {
        if (ai instanceof IntegerValue iv) return iv.asLong() == pos;
        if (ai instanceof DoubleValue || ai instanceof FloatValue) return ai.asDouble() == (double) pos;
        return compare(ai, IntegerValue.of(pos)) == 0;
    }

    public static int compare(AtomicItem a, AtomicItem b) {
        checkNumericOrUntyped(a);
        checkNumericOrUntyped(b);
        if (a instanceof UntypedAtomic || b instanceof UntypedAtomic ||
                a instanceof DoubleValue || b instanceof DoubleValue ||
                a instanceof StringValue || b instanceof StringValue ||
                a instanceof AnyUriValue || b instanceof AnyUriValue) {
            double d1 = toPrecisionDouble(a);
            double d2 = toPrecisionDouble(b);
            if (d1 == 0.0 && d2 == 0.0) return 0;
            return Double.compare(d1, d2);
        }
        if (a instanceof FloatValue || b instanceof FloatValue) {
            float f1 = toPrecisionFloat(a);
            float f2 = toPrecisionFloat(b);
            if (f1 == 0.0f && f2 == 0.0f) return 0;
            return Float.compare(f1, f2);
        }
        if (a instanceof DecimalValue || b instanceof DecimalValue) {
            return a.asBigDecimal().compareTo(b.asBigDecimal());
        }
        if (a instanceof IntegerValue(long x) && b instanceof IntegerValue(long y)) {
            return Long.compare(x, y);
        }
        return a.asBigInteger().compareTo(b.asBigInteger());
    }
}
