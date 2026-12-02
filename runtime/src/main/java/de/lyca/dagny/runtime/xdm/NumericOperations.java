// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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
        return item instanceof NumericItem;
    }

    public static boolean isNaN(NumericItem item) {
        return switch (item) {
            case DoubleValue d -> Double.isNaN(d.value());
            case FloatValue f -> Float.isNaN(f.value());
            case DecimalValue _, IntegerItem _ -> false;
        };
    }

    public static boolean isBackwardsCompatible() {
        de.lyca.dagny.runtime.transform.Controller c = de.lyca.dagny.runtime.transform.Controller.current();
        return c != null && c.isBackwardsCompatible();
    }

    public static boolean isNumericOrUntyped(Item item) {
        return isNumericOrUntyped(item, isBackwardsCompatible());
    }

    public static boolean isNumericOrUntyped(Item item, boolean bc) {
        if (item instanceof NumericItem || item instanceof UntypedAtomic) {
            return true;
        }
        if (item instanceof AtomicItem ai) {
            AtomicType t = ai.atomicType();
            if ((t == AtomicType.STRING || t == AtomicType.ANY_URI || t == AtomicType.BOOLEAN) && bc) {
                return true;
            }
        }
        return false;
    }

    public static void checkNumericOrUntyped(AtomicItem a) {
        checkNumericOrUntyped(a, isBackwardsCompatible());
    }

    public static void checkNumericOrUntyped(AtomicItem a, boolean bc) {
        if (!isNumericOrUntyped(a, bc)) {
            throw new XsltTypeError("XPTY0004", "Arithmetic operand is not numeric: " + a);
        }
    }

    public static IntegerItem toIntegerItem(BigInteger value) {
        if (value.compareTo(BIG_LONG_MIN) >= 0 && value.compareTo(BIG_LONG_MAX) <= 0) {
            return IntegerValue.of(value.longValue());
        }
        return BigIntegerValue.of(value);
    }

    private static double numericToDouble(NumericItem item) {
        return switch (item) {
            case DoubleValue d -> d.value();
            case FloatValue f -> f.value();
            case DecimalValue dec -> dec.asDouble();
            case IntegerItem i -> i.asDouble();
        };
    }

    private static float numericToFloat(NumericItem item) {
        return switch (item) {
            case DoubleValue d -> (float) d.value();
            case FloatValue f -> f.value();
            case DecimalValue dec -> dec.asFloat();
            case IntegerItem i -> i.asFloat();
        };
    }

    public static double toPrecisionDouble(AtomicItem item) {
        return toPrecisionDouble(item, isBackwardsCompatible());
    }

    public static double toPrecisionDouble(AtomicItem item, boolean bc) {
        if (item instanceof NumericItem ni) {
            return numericToDouble(ni);
        }
        if (item instanceof BooleanValue bv && bc) {
            return bv.asBoolean() ? 1.0 : 0.0;
        }
        if (item instanceof UntypedAtomic ua) {
            try {
                return Double.parseDouble(ua.stringValue().trim());
            } catch (NumberFormatException e) {
                if (bc) {
                    return Double.NaN;
                }
                throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double: " + ua.stringValue());
            }
        }
        if ((item instanceof StringValue || item instanceof AnyUriValue) && bc) {
            try {
                return Double.parseDouble(item.stringValue().trim());
            } catch (Exception e) {
                return Double.NaN;
            }
        }
        throw new XsltTypeError("XPTY0004", "Arithmetic operand is not numeric: " + item);
    }

    public static float toPrecisionFloat(AtomicItem item) {
        if (item instanceof NumericItem ni) {
            if (ni instanceof DoubleValue) {
                throw new XsltTypeError("XPTY0004", "Cannot demote xs:double to xs:float: " + item);
            }
            return numericToFloat(ni);
        }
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
        throw new XsltTypeError("XPTY0004", "Arithmetic operand is not numeric: " + item);
    }

    public static AtomicItem add(AtomicItem a, AtomicItem b) {
        return add(a, b, isBackwardsCompatible());
    }

    public static AtomicItem add(AtomicItem a, AtomicItem b, boolean bc) {
        checkNumericOrUntyped(a, bc);
        checkNumericOrUntyped(b, bc);
        if (bc) {
            return DoubleValue.of(toPrecisionDouble(a, true) + toPrecisionDouble(b, true));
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
        if (a instanceof IntegerValue ix && b instanceof IntegerValue iy) {
            long x = ix.value();
            long y = iy.value();
            try {
                return IntegerValue.of(Math.addExact(x, y));
            } catch (ArithmeticException e) {
                return BigIntegerValue.of(BigInteger.valueOf(x).add(BigInteger.valueOf(y)));
            }
        }
        return toIntegerItem(a.asBigInteger().add(b.asBigInteger()));
    }

    public static AtomicItem subtract(AtomicItem a, AtomicItem b) {
        return subtract(a, b, isBackwardsCompatible());
    }

    public static AtomicItem subtract(AtomicItem a, AtomicItem b, boolean bc) {
        checkNumericOrUntyped(a, bc);
        checkNumericOrUntyped(b, bc);
        if (bc) {
            return DoubleValue.of(toPrecisionDouble(a, true) - toPrecisionDouble(b, true));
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
        if (a instanceof IntegerValue ix && b instanceof IntegerValue iy) {
            long x = ix.value();
            long y = iy.value();
            try {
                return IntegerValue.of(Math.subtractExact(x, y));
            } catch (ArithmeticException e) {
                return BigIntegerValue.of(BigInteger.valueOf(x).subtract(BigInteger.valueOf(y)));
            }
        }
        return toIntegerItem(a.asBigInteger().subtract(b.asBigInteger()));
    }

    public static AtomicItem multiply(AtomicItem a, AtomicItem b) {
        return multiply(a, b, isBackwardsCompatible());
    }

    public static AtomicItem multiply(AtomicItem a, AtomicItem b, boolean bc) {
        checkNumericOrUntyped(a, bc);
        checkNumericOrUntyped(b, bc);
        if (bc) {
            return DoubleValue.of(toPrecisionDouble(a, true) * toPrecisionDouble(b, true));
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
        if (a instanceof IntegerValue ix && b instanceof IntegerValue iy) {
            long x = ix.value();
            long y = iy.value();
            try {
                return IntegerValue.of(Math.multiplyExact(x, y));
            } catch (ArithmeticException e) {
                return BigIntegerValue.of(BigInteger.valueOf(x).multiply(BigInteger.valueOf(y)));
            }
        }
        return toIntegerItem(a.asBigInteger().multiply(b.asBigInteger()));
    }

    public static AtomicItem divide(AtomicItem a, AtomicItem b) {
        return divide(a, b, isBackwardsCompatible());
    }

    public static AtomicItem divide(AtomicItem a, AtomicItem b, boolean bc) {
        checkNumericOrUntyped(a, bc);
        checkNumericOrUntyped(b, bc);
        if (bc) {
            return DoubleValue.of(toPrecisionDouble(a, true) / toPrecisionDouble(b, true));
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

        if (a instanceof IntegerValue ix && b instanceof IntegerValue iy) {
            long x = ix.value();
            long y = iy.value();
            if (x == Long.MIN_VALUE && y == -1) {
                return BigIntegerValue.of(BigInteger.valueOf(x).negate());
            }
            return IntegerValue.of(x / y);
        }

        BigInteger bi = bd1.divideToIntegralValue(bd2).toBigIntegerExact();
        return toIntegerItem(bi);
    }

    public static AtomicItem mod(AtomicItem a, AtomicItem b) {
        return mod(a, b, isBackwardsCompatible());
    }

    public static AtomicItem mod(AtomicItem a, AtomicItem b, boolean bc) {
        checkNumericOrUntyped(a, bc);
        checkNumericOrUntyped(b, bc);
        if (bc) {
            return DoubleValue.of(toPrecisionDouble(a, true) % toPrecisionDouble(b, true));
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
        if (a instanceof IntegerValue ix && b instanceof IntegerValue iy) {
            long y = iy.value();
            if (y == 0) {
                throw new XsltDynamicError("FOAR0001", "Division by zero");
            }
            return IntegerValue.of(ix.value() % y);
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
        return negate(a, isBackwardsCompatible());
    }

    public static AtomicItem negate(AtomicItem a, boolean bc) {
        checkNumericOrUntyped(a, bc);
        if (bc) {
            return DoubleValue.of(-toPrecisionDouble(a, true));
        }
        if (a instanceof NumericItem ni) {
            return switch (ni) {
                case IntegerValue iv -> {
                    long x = iv.value();
                    yield x == Long.MIN_VALUE
                            ? BigIntegerValue.of(BigInteger.valueOf(x).negate())
                            : IntegerValue.of(-x);
                }
                case BigIntegerValue bv -> toIntegerItem(bv.value().negate());
                case DecimalValue dv -> DecimalValue.of(dv.value().negate());
                case FloatValue fv -> FloatValue.of(-fv.value());
                case DoubleValue dv -> DoubleValue.of(-dv.value());
            };
        }
        if (a instanceof UntypedAtomic ua) {
            try {
                return DoubleValue.of(-Double.parseDouble(ua.stringValue().trim()));
            } catch (NumberFormatException e) {
                if (bc) {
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
        if (ai instanceof NumericItem ni) {
            return !isNaN(ni) && compare(ni, IntegerValue.of(pos)) == 0;
        }
        return compare(ai, IntegerValue.of(pos)) == 0;
    }

    /**
     * Compares two {@link NumericItem}s following W3C XPath 3.1 numeric type promotion rules:
     * {@code xs:double} > {@code xs:float} > {@code xs:decimal} > {@code xs:integer}.
     * Note: callers evaluating relational operators must check {@link #isNaN(NumericItem)} first.
     */
    public static int compare(NumericItem a, NumericItem b) {
        if (a instanceof DoubleValue || b instanceof DoubleValue) {
            double d1 = numericToDouble(a);
            double d2 = numericToDouble(b);
            if (d1 == 0.0 && d2 == 0.0) return 0;
            return Double.compare(d1, d2);
        }
        if (a instanceof FloatValue || b instanceof FloatValue) {
            float f1 = numericToFloat(a);
            float f2 = numericToFloat(b);
            if (f1 == 0.0f && f2 == 0.0f) return 0;
            return Float.compare(f1, f2);
        }
        if (a instanceof DecimalValue || b instanceof DecimalValue) {
            return a.asBigDecimal().compareTo(b.asBigDecimal());
        }
        return compareIntegers((IntegerItem) a, (IntegerItem) b);
    }

    private static int compareIntegers(IntegerItem a, IntegerItem b) {
        if (a instanceof IntegerValue ix && b instanceof IntegerValue iy) {
            return Long.compare(ix.value(), iy.value());
        }
        return a.asBigInteger().compareTo(b.asBigInteger());
    }

    public static int compare(AtomicItem a, AtomicItem b) {
        if (a instanceof NumericItem na && b instanceof NumericItem nb) {
            return compare(na, nb);
        }
        checkNumericOrUntyped(a);
        checkNumericOrUntyped(b);
        double d1 = toPrecisionDouble(a);
        double d2 = toPrecisionDouble(b);
        if (d1 == 0.0 && d2 == 0.0) return 0;
        return Double.compare(d1, d2);
    }
}
