// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XsCastHelper;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/**
 * Implements W3C XPath 3.1 {@code fn:round($arg[, $precision])} and
 * {@code fn:round-half-to-even($arg[, $precision])} with negative-zero preservation,
 * exact IEEE 754 float/double semantics, and overflow-safe arbitrary {@code xs:integer} precision.
 */
public final class RoundingFunctions {

    private static final BigInteger MAX_DOUBLE_PREC = BigInteger.valueOf(1075);
    private static final BigInteger MIN_DOUBLE_PREC = BigInteger.valueOf(-310);
    private static final BigInteger MAX_FLOAT_PREC = BigInteger.valueOf(150);
    private static final BigInteger MIN_FLOAT_PREC = BigInteger.valueOf(-40);

    private RoundingFunctions() {}

    public static Sequence round(Sequence seq, Sequence precisionSeq) {
        return roundInternal(seq, precisionSeq, false);
    }

    public static Sequence roundHalfToEven(Sequence seq, Sequence precisionSeq) {
        return roundInternal(seq, precisionSeq, true);
    }

    private static Sequence roundInternal(Sequence seq, Sequence precisionSeq, boolean halfToEven) {
        boolean bc = !halfToEven && NumericOperations.isBackwardsCompatible();
        if (seq == null || seq.isEmpty()) {
            return bc ? DoubleValue.NaN : Sequence.empty();
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return bc ? DoubleValue.NaN : Sequence.empty();
        }
        if (atom.size() > 1) {
            throw new XsltTypeError("XPTY0004", "First argument to rounding function cannot have more than one item");
        }

        BigInteger prec = extractPrecision(precisionSeq);

        Item head = atom.head();
        if (head instanceof UntypedAtomic ua) {
            try {
                head = XdmCoercion.castAs(ua, AtomicType.DOUBLE);
            } catch (Exception e) {
                if (bc) {
                    return DoubleValue.NaN;
                }
                throw new XsltDynamicError("FORG0001", "Cannot cast untypedAtomic to xs:double: " + ua.stringValue(), e);
            }
        }
        if (!(head instanceof NumericItem)) {
            if (bc) {
                head = DoubleValue.of(BuiltInFunctions.toDouble(Sequence.of(head)));
            } else {
                throw new XsltTypeError("XPTY0004", "First argument to rounding function must be numeric, got " + head.getClass().getSimpleName());
            }
        }

        if (head instanceof IntegerItem iv) {
            return roundInteger(iv, prec, halfToEven);
        }
        if (head instanceof DecimalValue dv) {
            return roundDecimal(dv, prec, halfToEven);
        }
        if (head instanceof FloatValue fv) {
            return roundFloat(fv, prec, halfToEven);
        }
        return roundDouble((DoubleValue) head, prec, halfToEven);
    }

    private static BigInteger extractPrecision(Sequence precisionSeq) {
        if (precisionSeq == null) {
            return BigInteger.ZERO;
        }
        Sequence atomPrec = XdmCoercion.atomize(precisionSeq);
        if (atomPrec.isEmpty()) {
            throw new XsltTypeError("XPTY0004", "Precision argument to rounding function cannot be empty sequence");
        }
        if (atomPrec.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Precision argument to rounding function must be single xs:integer");
        }
        Item pItem = atomPrec.head();
        if (pItem instanceof IntegerItem iv) {
            return iv.asBigInteger();
        }
        if (pItem instanceof UntypedAtomic ua) {
            String s = XsCastHelper.trimXmlWhitespace(ua.stringValue());
            if (!XsCastHelper.isValidIntegerLexical(s)) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:integer precision: " + ua.stringValue());
            }
            return new BigInteger(s);
        }
        throw new XsltTypeError("XPTY0004", "Precision argument to rounding function must be xs:integer, got " + pItem.getClass().getSimpleName());
    }

    private static IntegerItem roundInteger(IntegerItem iv, BigInteger prec, boolean halfToEven) {
        if (prec.signum() >= 0) {
            return iv;
        }
        BigInteger bi = iv.asBigInteger();
        if (bi.signum() == 0) {
            return IntegerValue.ZERO;
        }
        BigInteger negPrec = prec.negate();
        int digitLen = bi.abs().toString().length();
        if (negPrec.compareTo(BigInteger.valueOf(digitLen + 1L)) > 0) {
            return IntegerValue.ZERO;
        }
        int scale = prec.intValueExact();
        BigDecimal bd = new BigDecimal(bi);
        RoundingMode mode = roundingMode(bd.signum(), halfToEven);
        return NumericOperations.toIntegerItem(bd.setScale(scale, mode).toBigInteger());
    }

    private static DecimalValue roundDecimal(DecimalValue dv, BigInteger prec, boolean halfToEven) {
        BigDecimal bd = dv.asBigDecimal();
        int currentScale = bd.scale();
        if (prec.compareTo(BigInteger.valueOf(Math.max(0, currentScale))) >= 0) {
            return dv;
        }
        if (bd.signum() == 0) {
            return DecimalValue.ZERO;
        }
        if (prec.signum() < 0) {
            int intDigits = Math.max(0, bd.precision() - bd.scale());
            if (prec.negate().compareTo(BigInteger.valueOf(intDigits + 1L)) > 0) {
                return DecimalValue.ZERO;
            }
        }
        int scale = prec.intValueExact();
        RoundingMode mode = roundingMode(bd.signum(), halfToEven);
        return DecimalValue.of(bd.setScale(scale, mode));
    }

    private static FloatValue roundFloat(FloatValue fv, BigInteger prec, boolean halfToEven) {
        float f = fv.value();
        if (Float.isNaN(f) || Float.isInfinite(f) || f == 0.0f) {
            return fv;
        }
        if (prec.compareTo(MAX_FLOAT_PREC) >= 0) {
            return fv;
        }
        if (prec.compareTo(MIN_FLOAT_PREC) <= 0) {
            return f < 0.0f ? FloatValue.of(-0.0f) : FloatValue.ZERO;
        }
        int scale = prec.intValueExact();
        BigDecimal bd = new BigDecimal((double) f);
        RoundingMode mode = roundingMode(bd.signum(), halfToEven);
        float res = bd.setScale(scale, mode).floatValue();
        if (res == 0.0f && f < 0.0f) {
            return FloatValue.of(-0.0f);
        }
        return FloatValue.of(res);
    }

    private static DoubleValue roundDouble(DoubleValue dv, BigInteger prec, boolean halfToEven) {
        double d = dv.value();
        if (Double.isNaN(d) || Double.isInfinite(d) || d == 0.0) {
            return dv;
        }
        if (prec.compareTo(MAX_DOUBLE_PREC) >= 0) {
            return dv;
        }
        if (prec.compareTo(MIN_DOUBLE_PREC) <= 0) {
            return d < 0.0 ? DoubleValue.of(-0.0) : DoubleValue.ZERO;
        }
        int scale = prec.intValueExact();
        BigDecimal bd = new BigDecimal(d);
        RoundingMode mode = roundingMode(bd.signum(), halfToEven);
        double res = bd.setScale(scale, mode).doubleValue();
        if (res == 0.0 && d < 0.0) {
            return DoubleValue.of(-0.0);
        }
        return DoubleValue.of(res);
    }

    private static RoundingMode roundingMode(int signum, boolean halfToEven) {
        if (halfToEven) {
            return RoundingMode.HALF_EVEN;
        }
        return signum >= 0 ? RoundingMode.HALF_UP : RoundingMode.HALF_DOWN;
    }
}
