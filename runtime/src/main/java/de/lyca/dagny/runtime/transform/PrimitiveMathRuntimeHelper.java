// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.fn.MathFunctions;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.math.BigInteger;

/**
 * Unboxed primitive runtime helpers for compiled XPath integer and floating-point fast-paths.
 * Happy paths perform zero heap allocations and preserve W3C XPath 3.1 / XSLT 3.0 error codes
 * as well as {@link BigIntegerValue} promotion on 64-bit {@code xs:integer} overflow.
 */
public final class PrimitiveMathRuntimeHelper {

    private PrimitiveMathRuntimeHelper() {}

    public static long addLong(long a, long b) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException e) {
            throw new XsltDynamicError("FOAR0002", "Integer addition overflow: " + a + " + " + b, e);
        }
    }

    public static IntegerItem addLongOrBig(long a, long b) {
        try {
            return IntegerValue.of(Math.addExact(a, b));
        } catch (ArithmeticException e) {
            return BigIntegerValue.of(BigInteger.valueOf(a).add(BigInteger.valueOf(b)));
        }
    }

    public static long subLong(long a, long b) {
        try {
            return Math.subtractExact(a, b);
        } catch (ArithmeticException e) {
            throw new XsltDynamicError("FOAR0002", "Integer subtraction overflow: " + a + " - " + b, e);
        }
    }

    public static IntegerItem subLongOrBig(long a, long b) {
        try {
            return IntegerValue.of(Math.subtractExact(a, b));
        } catch (ArithmeticException e) {
            return BigIntegerValue.of(BigInteger.valueOf(a).subtract(BigInteger.valueOf(b)));
        }
    }

    public static long mulLong(long a, long b) {
        try {
            return Math.multiplyExact(a, b);
        } catch (ArithmeticException e) {
            throw new XsltDynamicError("FOAR0002", "Integer multiplication overflow: " + a + " * " + b, e);
        }
    }

    public static IntegerItem mulLongOrBig(long a, long b) {
        try {
            return IntegerValue.of(Math.multiplyExact(a, b));
        } catch (ArithmeticException e) {
            return BigIntegerValue.of(BigInteger.valueOf(a).multiply(BigInteger.valueOf(b)));
        }
    }

    public static long negLong(long a) {
        if (a == Long.MIN_VALUE) {
            throw new XsltDynamicError("FOAR0002", "Integer negation overflow: -" + a);
        }
        return -a;
    }

    public static IntegerItem negLongOrBig(long a) {
        if (a == Long.MIN_VALUE) {
            return BigIntegerValue.of(NumericOperations.BIG_LONG_MIN.negate());
        }
        return IntegerValue.of(-a);
    }

    public static long idivLong(long a, long b) {
        if (b == 0L) {
            throw new XsltDynamicError("FOAR0001", "Division by zero");
        }
        if (a == Long.MIN_VALUE && b == -1L) {
            throw new XsltDynamicError("FOAR0002", "Integer division overflow: " + a + " idiv " + b);
        }
        return a / b;
    }

    public static IntegerItem idivLongOrBig(long a, long b) {
        if (b == 0L) {
            throw new XsltDynamicError("FOAR0001", "Division by zero");
        }
        if (a == Long.MIN_VALUE && b == -1L) {
            return BigIntegerValue.of(NumericOperations.BIG_LONG_MIN.negate());
        }
        return IntegerValue.of(a / b);
    }

    public static long modLong(long a, long b) {
        if (b == 0L) {
            throw new XsltDynamicError("FOAR0001", "Division by zero");
        }
        if (a == Long.MIN_VALUE && b == -1L) {
            return 0L;
        }
        return a % b;
    }

    public static long positionLong(Controller ctrl) {
        return positionLong(ctrl, -1);
    }

    public static long positionLong(Controller ctrl, int contextNode) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        int curPos = eff != null ? eff.currentPosition() : 0;
        if (curPos > 0) {
            return curPos;
        }
        if (contextNode < 0 && (eff == null || (eff.currentIterationItem() == null && !eff.hasStreamContext()))) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:position()");
        }
        return 1L;
    }

    public static long lastLong(Controller ctrl) {
        return lastLong(ctrl, -1);
    }

    public static long lastLong(Controller ctrl, int contextNode) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        int curSize = eff != null ? eff.currentSize() : 0;
        if (curSize > 0) {
            return curSize;
        }
        if (contextNode < 0 && (eff == null || (eff.currentIterationItem() == null && !eff.hasStreamContext()))) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:last()");
        }
        return 1L;
    }

    public static long countLong(Sequence seq) {
        if (seq == null) {
            return 0L;
        }
        if (seq instanceof RangeSequence rs) {
            BigInteger c = rs.exactCount();
            try {
                return c.longValueExact();
            } catch (ArithmeticException e) {
                throw new XsltDynamicError("FOAR0002", "Sequence count overflows xs:long: " + c, e);
            }
        }
        return seq.size();
    }

    public static double numberDouble(Controller ctrl, Sequence seq) {
        return MathFunctions.numberAsDouble(seq);
    }

    public static long unboxLong(Sequence seq) {
        if (seq instanceof IntegerValue iv) {
            return iv.asLong();
        }
        if (seq != null && seq.size() == 1) {
            Item head = seq.head();
            if (head instanceof IntegerValue iv) {
                return iv.asLong();
            }
            if (head instanceof BigIntegerValue bv) {
                try {
                    return bv.asBigInteger().longValueExact();
                } catch (ArithmeticException e) {
                    throw new XsltDynamicError("FOAR0002", "Integer value overflows xs:long: " + bv, e);
                }
            }
        }
        throw new XsltDynamicError("XPTY0004", "Expected single xs:long-compatible integer value, found: " + seq);
    }

    public static double unboxDouble(Sequence seq) {
        if (seq instanceof DoubleValue dv) {
            return dv.asDouble();
        }
        if (seq != null && seq.size() == 1 && seq.head() instanceof DoubleValue dv) {
            return dv.asDouble();
        }
        throw new XsltDynamicError("XPTY0004", "Expected single xs:double value, found: " + seq);
    }
}
