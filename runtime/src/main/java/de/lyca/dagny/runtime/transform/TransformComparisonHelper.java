// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationContext;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.transform.TransformExpressionHelper.CompareOp;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.CompositeSequence;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.GregorianValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;
import de.lyca.dagny.runtime.xdm.XsCastHelper;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;

/**
 * General and value comparison helper for compiled and interpreted XPath expressions.
 */
public final class TransformComparisonHelper {

    private TransformComparisonHelper() {}

    public static boolean valueEqualAtomic(AtomicItem left, AtomicItem right, Collation collation) {
        return compareAtomicPair(left, right, CompareOp.EQ, true, false, null, collation, null);
    }

    public static int compareAtomicForSort(AtomicItem left, AtomicItem right, Collation collation) {
        if (left instanceof UntypedAtomic ua) {
            left = StringValue.of(ua.stringValue());
        }
        if (right instanceof UntypedAtomic ua) {
            right = StringValue.of(ua.stringValue());
        }
        if (left instanceof NumericItem ln && right instanceof NumericItem rn) {
            boolean lNaN = NumericOperations.isNaN(ln);
            boolean rNaN = NumericOperations.isNaN(rn);
            if (lNaN && rNaN) return 0;
            if (lNaN) return -1;
            if (rNaN) return 1;
            return NumericOperations.compare(ln, rn);
        }
        if (isStringCompatible(left) && isStringCompatible(right)) {
            Collation col = collation != null ? collation : CollationRegistry.getCollation(CollationContext.getDefaultCollation());
            return col.compare(left.stringValue(), right.stringValue());
        }
        if (compareAtomicPair(left, right, CompareOp.LT, true, false, null, collation, null)) {
            return -1;
        }
        if (compareAtomicPair(left, right, CompareOp.GT, true, false, null, collation, null)) {
            return 1;
        }
        return 0;
    }

    public static Sequence compare(Controller ctrl, Sequence left, Sequence right, CompareOp op, boolean isValueComp) {
        return compare(ctrl, left, right, op, isValueComp, null);
    }

    public static Sequence compare(Controller ctrl, Sequence left, Sequence right, CompareOp op, boolean isValueComp,
                                   Map<String, String> inScopeNamespaces) {
        if (isValueComp && left instanceof IntegerValue li && right instanceof IntegerValue ri) {
            return BooleanValue.of(testLong(op, li.value(), ri.value()));
        }
        Controller effective = ctrl != null ? ctrl : Controller.current();
        boolean bc = !isValueComp && (effective != null && effective.isBackwardsCompatible());
        if (!bc && left instanceof IntegerValue li && right instanceof IntegerValue ri) {
            return BooleanValue.of(testLong(op, li.value(), ri.value()));
        }
        String defColl = (effective != null && effective.defaultCollation() != null)
                ? effective.defaultCollation()
                : CollationContext.getDefaultCollation();
        return compare(left, right, op, isValueComp, bc, defColl, inScopeNamespaces);
    }

    public static Sequence compare(Sequence left, Sequence right, CompareOp op, boolean isValueComp, boolean bc, String defaultCollation) {
        return compare(left, right, op, isValueComp, bc, defaultCollation, null);
    }

    public static Sequence compare(Sequence left, Sequence right, CompareOp op, boolean isValueComp, boolean bc,
                                   String defaultCollation, Map<String, String> inScopeNamespaces) {
        boolean effectiveBc = !isValueComp && bc;
        if (!effectiveBc && left instanceof IntegerValue li && right instanceof IntegerValue ri) {
            return BooleanValue.of(testLong(op, li.value(), ri.value()));
        }
        if (left == null) left = Sequence.empty();
        if (right == null) right = Sequence.empty();

        if (effectiveBc) {
            boolean isEq = (op == CompareOp.EQ || op == CompareOp.NE);
            boolean leftHasBool = left.size() == 1 && left.head() instanceof BooleanValue;
            boolean rightHasBool = right.size() == 1 && right.head() instanceof BooleanValue;
            if (leftHasBool || rightHasBool) {
                boolean b1 = leftHasBool ? ((BooleanValue) left.head()).asBoolean() : XdmCoercion.effectiveBooleanValue(left);
                boolean b2 = rightHasBool ? ((BooleanValue) right.head()).asBoolean() : XdmCoercion.effectiveBooleanValue(right);
                if (isEq) {
                    return BooleanValue.of(op == CompareOp.EQ ? b1 == b2 : b1 != b2);
                } else {
                    return BooleanValue.of(testDouble(op, b1 ? 1.0 : 0.0, b2 ? 1.0 : 0.0));
                }
            }
        }

        if (left.isEmpty() || right.isEmpty()) {
            return isValueComp ? Sequence.empty() : BooleanValue.FALSE;
        }

        Sequence atomLeft = XdmCoercion.atomize(left);
        Sequence atomRight = XdmCoercion.atomize(right);
        if (atomLeft.isEmpty() || atomRight.isEmpty()) {
            return isValueComp ? Sequence.empty() : BooleanValue.FALSE;
        }

        if (isValueComp) {
            if (atomLeft.size() > 1 || atomRight.size() > 1) {
                throw new TypeError("XPTY0004", "Value comparison operand cannot be a sequence of length greater than one");
            }
            return BooleanValue.of(compareAtomicPair(atomLeft.head(), atomRight.head(), op, true, false, defaultCollation, null, inScopeNamespaces));
        }

        // Fast-path: RangeSequence and CompositeSequence comparisons
        if (atomLeft instanceof RangeSequence rL && atomRight instanceof RangeSequence rR) {
            return BooleanValue.of(compareRangesFast(rL, rR, op));
        } else if (atomRight instanceof RangeSequence rR) {
            if (atomLeft instanceof CompositeSequence compL) {
                for (Sequence subL : compL.sequences()) {
                    if (compare(subL, rR, op, false, effectiveBc, defaultCollation, inScopeNamespaces) == BooleanValue.TRUE) {
                        return BooleanValue.TRUE;
                    }
                }
                return BooleanValue.FALSE;
            }
            SequenceIterator itL = atomLeft.iterate();
            while (itL.hasNext()) {
                Item l = itL.next();
                Boolean res = compareRangeFast(l, rR, true, op, effectiveBc);
                if (res != null) {
                    if (res) return BooleanValue.TRUE;
                } else {
                    SequenceIterator itR = rR.iterate();
                    while (itR.hasNext()) {
                        if (compareAtomicPair(l, itR.next(), op, false, effectiveBc, defaultCollation, null, inScopeNamespaces)) {
                            return BooleanValue.TRUE;
                        }
                    }
                }
            }
            return BooleanValue.FALSE;
        } else if (atomLeft instanceof RangeSequence rL) {
            if (atomRight instanceof CompositeSequence compR) {
                for (Sequence subR : compR.sequences()) {
                    if (compare(rL, subR, op, false, effectiveBc, defaultCollation, inScopeNamespaces) == BooleanValue.TRUE) {
                        return BooleanValue.TRUE;
                    }
                }
                return BooleanValue.FALSE;
            }
            SequenceIterator itR = atomRight.iterate();
            while (itR.hasNext()) {
                Item r = itR.next();
                Boolean res = compareRangeFast(r, rL, false, op, effectiveBc);
                if (res != null) {
                    if (res) return BooleanValue.TRUE;
                } else {
                    SequenceIterator itL = rL.iterate();
                    while (itL.hasNext()) {
                        if (compareAtomicPair(itL.next(), r, op, false, effectiveBc, defaultCollation, null, inScopeNamespaces)) {
                            return BooleanValue.TRUE;
                        }
                    }
                }
            }
            return BooleanValue.FALSE;
        } else if (atomLeft instanceof CompositeSequence compL) {
            for (Sequence subL : compL.sequences()) {
                if (compare(subL, atomRight, op, false, effectiveBc, defaultCollation, inScopeNamespaces) == BooleanValue.TRUE) {
                    return BooleanValue.TRUE;
                }
            }
            return BooleanValue.FALSE;
        } else if (atomRight instanceof CompositeSequence compR) {
            for (Sequence subR : compR.sequences()) {
                if (compare(atomLeft, subR, op, false, effectiveBc, defaultCollation, inScopeNamespaces) == BooleanValue.TRUE) {
                    return BooleanValue.TRUE;
                }
            }
            return BooleanValue.FALSE;
        }

        SequenceIterator itL = atomLeft.iterate();
        while (itL.hasNext()) {
            Item l = itL.next();
            SequenceIterator itR = atomRight.iterate();
            while (itR.hasNext()) {
                Item r = itR.next();
                if (compareAtomicPair(l, r, op, false, effectiveBc, defaultCollation, null, inScopeNamespaces)) {
                    return BooleanValue.TRUE;
                }
            }
        }
        return BooleanValue.FALSE;
    }

    private static boolean compareRangesFast(RangeSequence r1, RangeSequence r2, CompareOp op) {
        long S1 = r1.start(), E1 = r1.end();
        long S2 = r2.start(), E2 = r2.end();
        if (S1 > E1 || S2 > E2) return false;
        return switch (op) {
            case EQ -> Math.max(S1, S2) <= Math.min(E1, E2);
            case NE -> (S1 != E1) || (S2 != E2) || (S1 != S2);
            case LT -> S1 < E2;
            case LE -> S1 <= E2;
            case GT -> E1 > S2;
            case GE -> E1 >= S2;
        };
    }

    private static Boolean compareRangeFast(Item item, RangeSequence range, boolean itemOnLeft, CompareOp op, boolean bc) {
        long S = range.start();
        long E = range.end();
        if (S > E) return false;

        if (!bc) {
            if (item instanceof IntegerValue iv) {
                return compareLongRange(iv.value(), S, E, itemOnLeft, op);
            }
            if (item instanceof BigIntegerValue bv) {
                return compareBigIntegerRange(bv.value(), S, E, itemOnLeft, op);
            }
            if (item instanceof DecimalValue dv) {
                return compareBigDecimalRange(dv.value(), S, E, itemOnLeft, op);
            }
            if (item instanceof FloatValue fv) {
                return compareFloatRange(fv.value(), S, E, itemOnLeft, op);
            }
        }

        double v;
        if (NumericOperations.isNumeric(item)) {
            v = ((AtomicItem) item).asDouble();
        } else if (!bc && item instanceof UntypedAtomic) {
            try {
                v = Double.parseDouble(item.stringValue());
            } catch (NumberFormatException e) {
                throw new DynamicError("FORG0001", "Cannot cast xs:untypedAtomic to double: " + item.stringValue(), e);
            }
        } else {
            return null;
        }

        if (itemOnLeft) {
            return switch (op) {
                case EQ -> (v == Math.floor(v)) && (v >= (double) S && v <= (double) E);
                case NE -> ((double) S < (double) E) || (v != (double) S);
                case LT -> v < (double) E;
                case LE -> v <= (double) E;
                case GT -> v > (double) S;
                case GE -> v >= (double) S;
            };
        } else {
            return switch (op) {
                case EQ -> (v == Math.floor(v)) && (v >= (double) S && v <= (double) E);
                case NE -> ((double) S < (double) E) || (v != (double) S);
                case LT -> (double) S < v;
                case LE -> (double) S <= v;
                case GT -> (double) E > v;
                case GE -> (double) E >= v;
            };
        }
    }

    private static boolean compareLongRange(long v, long S, long E, boolean itemOnLeft, CompareOp op) {
        return switch (op) {
            case EQ -> v >= S && v <= E;
            case NE -> (S < E) || (v != S);
            case LT -> itemOnLeft ? v < E : S < v;
            case LE -> itemOnLeft ? v <= E : S <= v;
            case GT -> itemOnLeft ? v > S : E > v;
            case GE -> itemOnLeft ? v >= S : E >= v;
        };
    }

    private static boolean compareBigIntegerRange(BigInteger v, long S, long E, boolean itemOnLeft, CompareOp op) {
        BigInteger bigS = BigInteger.valueOf(S);
        BigInteger bigE = BigInteger.valueOf(E);
        return switch (op) {
            case EQ -> v.compareTo(bigS) >= 0 && v.compareTo(bigE) <= 0;
            case NE -> (S < E) || (v.compareTo(bigS) != 0);
            case LT -> itemOnLeft ? v.compareTo(bigE) < 0 : bigS.compareTo(v) < 0;
            case LE -> itemOnLeft ? v.compareTo(bigE) <= 0 : bigS.compareTo(v) <= 0;
            case GT -> itemOnLeft ? v.compareTo(bigS) > 0 : bigE.compareTo(v) > 0;
            case GE -> itemOnLeft ? v.compareTo(bigS) >= 0 : bigE.compareTo(v) >= 0;
        };
    }

    private static boolean compareBigDecimalRange(BigDecimal v, long S, long E, boolean itemOnLeft, CompareOp op) {
        BigDecimal bdS = BigDecimal.valueOf(S);
        BigDecimal bdE = BigDecimal.valueOf(E);
        return switch (op) {
            case EQ -> v.stripTrailingZeros().scale() <= 0 && v.compareTo(bdS) >= 0 && v.compareTo(bdE) <= 0;
            case NE -> (S < E) || (v.compareTo(bdS) != 0);
            case LT -> itemOnLeft ? v.compareTo(bdE) < 0 : bdS.compareTo(v) < 0;
            case LE -> itemOnLeft ? v.compareTo(bdE) <= 0 : bdS.compareTo(v) <= 0;
            case GT -> itemOnLeft ? v.compareTo(bdS) > 0 : bdE.compareTo(v) > 0;
            case GE -> itemOnLeft ? v.compareTo(bdS) >= 0 : bdE.compareTo(v) >= 0;
        };
    }

    private static boolean compareFloatRange(float v, long S, long E, boolean itemOnLeft, CompareOp op) {
        float fS = (float) S;
        float fE = (float) E;
        return switch (op) {
            case EQ -> (v == Math.floor(v)) && (v >= fS && v <= fE);
            case NE -> (fS < fE) || (v != fS);
            case LT -> itemOnLeft ? v < fE : fS < v;
            case LE -> itemOnLeft ? v <= fE : fS <= v;
            case GT -> itemOnLeft ? v > fS : fE > v;
            case GE -> itemOnLeft ? v >= fS : fE >= v;
        };
    }

    private static boolean compareAtomicPair(Item l, Item r, CompareOp op, boolean isValueComp, boolean bc,
                                             String defaultCollation, Collation resolvedCollation,
                                             Map<String, String> inScopeNamespaces) {
        if (isValueComp) {
            if (l instanceof UntypedAtomic ua) {
                l = StringValue.of(ua.stringValue());
            }
            if (r instanceof UntypedAtomic ua) {
                r = StringValue.of(ua.stringValue());
            }
        }

        boolean effectiveBc = !isValueComp && bc;
        if (!isValueComp && !effectiveBc) {
            if (l instanceof UntypedAtomic ua && r instanceof QNameValue) {
                l = XsCastHelper.castToQName(ua, inScopeNamespaces);
            } else if (r instanceof UntypedAtomic ua && l instanceof QNameValue) {
                r = XsCastHelper.castToQName(ua, inScopeNamespaces);
            }
        }

        if (l instanceof QNameValue q1 && r instanceof QNameValue q2) {
            if (op == CompareOp.EQ) {
                return q1.equals(q2);
            } else if (op == CompareOp.NE) {
                return !q1.equals(q2);
            }
            throw new TypeError("XPTY0004", "xs:QName values cannot be compared using ordering operators");
        }

        if (effectiveBc) {
            boolean isEq = (op == CompareOp.EQ || op == CompareOp.NE);
            if (isEq && (l instanceof BooleanValue || r instanceof BooleanValue)) {
                boolean b1 = (l instanceof BooleanValue bv) ? bv.asBoolean() : XdmCoercion.effectiveBooleanValue(Sequence.of(l));
                boolean b2 = (r instanceof BooleanValue bv) ? bv.asBoolean() : XdmCoercion.effectiveBooleanValue(Sequence.of(r));
                return op == CompareOp.EQ ? b1 == b2 : b1 != b2;
            }
            if (NumericOperations.isNumeric(l) || NumericOperations.isNumeric(r) || !isEq) {
                double d1 = NumericOperations.isNumeric(l) ? ((AtomicItem) l).asDouble() : BuiltInFunctions.toDouble(Sequence.of(l));
                double d2 = NumericOperations.isNumeric(r) ? ((AtomicItem) r).asDouble() : BuiltInFunctions.toDouble(Sequence.of(r));
                return testDouble(op, d1, d2);
            }
        }

        if (l instanceof UntypedAtomic ua) {
            l = promoteUntypedForComparison(ua, r);
        }
        if (r instanceof UntypedAtomic ua) {
            r = promoteUntypedForComparison(ua, l);
        }

        if (l instanceof BooleanValue b1 && r instanceof BooleanValue b2) {
            return testInt(op, Boolean.compare(b1.asBoolean(), b2.asBoolean()), 0);
        }

        if (l instanceof DateTimeValue dt1 && r instanceof DateTimeValue dt2) {
            return testInt(op, compareDateTime(dt1, dt2), 0);
        }
        if (l instanceof DateValue d1 && r instanceof DateValue d2) {
            return testInt(op, compareDate(d1, d2), 0);
        }
        if (l instanceof TimeValue t1 && r instanceof TimeValue t2) {
            return testInt(op, compareTime(t1, t2), 0);
        }
        if (l instanceof DurationValue dur1 && r instanceof DurationValue dur2) {
            return testInt(op, compareDuration(dur1, dur2, op), 0);
        }
        if (l instanceof BinaryValue b1 && r instanceof BinaryValue b2 && b1.atomicType() == b2.atomicType()) {
            return testInt(op, b1.compareBytesUnsigned(b2), 0);
        }
        if (l instanceof GregorianValue g1 && r instanceof GregorianValue g2 && g1.type() == g2.type()) {
            if (op != CompareOp.EQ && op != CompareOp.NE) {
                throw new TypeError("XPTY0004", g1.type() + " values cannot be compared using ordering operators");
            }
            return testInt(op, compareGregorianEqual(g1, g2) ? 0 : 1, 0);
        }

        if (l instanceof NumericItem ln && r instanceof NumericItem rn) {
            if (NumericOperations.isNaN(ln) || NumericOperations.isNaN(rn)) {
                return op == CompareOp.NE;
            }
            return testInt(op, NumericOperations.compare(ln, rn), 0);
        }
        boolean lIsNum = NumericOperations.isNumeric(l);
        boolean rIsNum = NumericOperations.isNumeric(r);
        if (lIsNum && r instanceof UntypedAtomic) {
            try {
                return testDouble(op, ((AtomicItem) l).asDouble(), Double.parseDouble(r.stringValue()));
            } catch (NumberFormatException e) {
                throw new DynamicError("FORG0001", "Cannot cast xs:untypedAtomic to double: " + r.stringValue(), e);
            }
        }
        if (rIsNum && l instanceof UntypedAtomic) {
            try {
                return testDouble(op, Double.parseDouble(l.stringValue()), ((AtomicItem) r).asDouble());
            } catch (NumberFormatException e) {
                throw new DynamicError("FORG0001", "Cannot cast xs:untypedAtomic to double: " + l.stringValue(), e);
            }
        }

        if (!effectiveBc) {
            if (!isStringCompatible(l) || !isStringCompatible(r)) {
                throw new TypeError("XPTY0004", "Cannot compare incompatible atomic types: "
                        + l.getClass().getSimpleName() + " and " + r.getClass().getSimpleName() + " in XPath 2.0+ mode");
            }
        }

        Collation col = resolvedCollation != null ? resolvedCollation : CollationRegistry.getCollation(defaultCollation);
        return testInt(op, col.compare(l.stringValue(), r.stringValue()), 0);
    }

    private static Item promoteUntypedForComparison(UntypedAtomic ua, Item target) {
        return switch (target) {
            case BooleanValue _ -> {
                try {
                    yield XdmCoercion.castAs(ua, AtomicType.BOOLEAN);
                } catch (Exception e) {
                    throw new DynamicError("FORG0001", "Cannot cast xs:untypedAtomic to xs:boolean: " + ua.stringValue(), e);
                }
            }
            case DateTimeValue _ -> castTemporal(ua, () -> DateTimeValue.of(ua.stringValue()));
            case DateValue _ -> castTemporal(ua, () -> DateValue.of(ua.stringValue()));
            case TimeValue _ -> castTemporal(ua, () -> TimeValue.of(ua.stringValue()));
            case DurationValue dv -> castTemporal(ua, () -> DurationValue.parse(ua.stringValue(), dv.durationType()));
            case BinaryValue bv -> XdmCoercion.castAs(ua, bv.atomicType());
            case GregorianValue gv -> XdmCoercion.castAs(ua, gv.type());
            case NumericItem _, StringValue _, UntypedAtomic _, QNameValue _, AnyUriValue _,
                    DoeStringValue _, XdmNode _, FunctionItem _ -> ua;
        };
    }

    private static Item castTemporal(UntypedAtomic ua, java.util.function.Supplier<Item> parser) {
        try {
            return parser.get();
        } catch (Exception e) {
            throw new DynamicError("FORG0001",
                    "Cannot cast xs:untypedAtomic to target temporal/duration type: " + ua.stringValue(), e);
        }
    }

    public static boolean compareGregorianEqual(GregorianValue g1, GregorianValue g2) {
        if (g1.type() != g2.type()) {
            return false;
        }
        if (g1.year() != g2.year() || g1.month() != g2.month() || g1.day() != g2.day()) {
            if (g1.offset() == null && g2.offset() == null) {
                return false;
            }
        }
        ZoneOffset def = BuiltInFunctions.currentImplicitZoneOffset();
        ZoneOffset o1 = g1.offset() != null ? g1.offset() : def;
        ZoneOffset o2 = g2.offset() != null ? g2.offset() : def;
        int y1 = g1.year() != 0 ? g1.year() : 1972;
        int y2 = g2.year() != 0 ? g2.year() : 1972;
        int m1 = g1.month() != 0 ? g1.month() : 1;
        int m2 = g2.month() != 0 ? g2.month() : 1;
        int d1 = g1.day() != 0 ? g1.day() : 1;
        int d2 = g2.day() != 0 ? g2.day() : 1;
        return LocalDate.of(y1, m1, d1).atStartOfDay().atOffset(o1).toInstant()
                .equals(LocalDate.of(y2, m2, d2).atStartOfDay().atOffset(o2).toInstant());
    }

    public static boolean isStringCompatible(Item item) {
        return item instanceof StringValue || item instanceof AnyUriValue || item instanceof UntypedAtomic || item instanceof DoeStringValue;
    }

    private static boolean testDouble(CompareOp op, double a, double b) {
        return switch (op) {
            case EQ -> a == b;
            case NE -> a != b;
            case LT -> a < b;
            case LE -> a <= b;
            case GT -> a > b;
            case GE -> a >= b;
        };
    }

    private static boolean testLong(CompareOp op, long a, long b) {
        return switch (op) {
            case EQ -> a == b;
            case NE -> a != b;
            case LT -> a < b;
            case LE -> a <= b;
            case GT -> a > b;
            case GE -> a >= b;
        };
    }

    private static boolean testInt(CompareOp op, int a, int b) {
        return switch (op) {
            case EQ -> a == b;
            case NE -> a != b;
            case LT -> a < b;
            case LE -> a <= b;
            case GT -> a > b;
            case GE -> a >= b;
        };
    }

    public static boolean compareDurationEqual(DurationValue dur1, DurationValue dur2) {
        if (dur1.durationType() == AtomicType.YEAR_MONTH_DURATION && dur2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
            return dur1.totalMonthsLong() == dur2.totalMonthsLong();
        }
        if (dur1.durationType() == AtomicType.DAY_TIME_DURATION && dur2.durationType() == AtomicType.DAY_TIME_DURATION) {
            return dur1.totalSecondsBigDecimal().compareTo(dur2.totalSecondsBigDecimal()) == 0;
        }
        return dur1.totalMonthsLong() == dur2.totalMonthsLong()
                && dur1.totalSecondsBigDecimal().compareTo(dur2.totalSecondsBigDecimal()) == 0;
    }

    private static int compareDuration(DurationValue dur1, DurationValue dur2, CompareOp op) {
        if (dur1.durationType() == AtomicType.YEAR_MONTH_DURATION && dur2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
            return Long.compare(dur1.totalMonthsLong(), dur2.totalMonthsLong());
        }
        if (dur1.durationType() == AtomicType.DAY_TIME_DURATION && dur2.durationType() == AtomicType.DAY_TIME_DURATION) {
            return dur1.totalSecondsBigDecimal().compareTo(dur2.totalSecondsBigDecimal());
        }
        if (op == CompareOp.EQ || op == CompareOp.NE) {
            return compareDurationEqual(dur1, dur2) ? 0 : 1;
        }
        throw new TypeError("XPTY0004", "xs:duration values can only be compared for equality, not ordering: " + dur1 + " vs " + dur2);
    }

    public static int compareDateTime(DateTimeValue dt1, DateTimeValue dt2) {
        ZoneOffset off1 = dt1.offset();
        ZoneOffset off2 = dt2.offset();
        if (off1 != null && off2 != null) {
            return dt1.asLocalDateTime().atOffset(off1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(off2).toInstant());
        } else if (off1 == null && off2 == null) {
            return dt1.asLocalDateTime().compareTo(dt2.asLocalDateTime());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            return dt1.asLocalDateTime().atOffset(eff1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(eff2).toInstant());
        }
    }

    public static int compareDate(DateValue d1, DateValue d2) {
        ZoneOffset off1 = d1.offset();
        ZoneOffset off2 = d2.offset();
        if (off1 == null && off2 == null) {
            return d1.asLocalDate().compareTo(d2.asLocalDate());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            return d1.asLocalDate().atStartOfDay().atOffset(eff1).toInstant()
                    .compareTo(d2.asLocalDate().atStartOfDay().atOffset(eff2).toInstant());
        }
    }

    public static int compareTime(TimeValue t1, TimeValue t2) {
        ZoneOffset off1 = t1.offset();
        ZoneOffset off2 = t2.offset();
        if (off1 == null && off2 == null) {
            return t1.asLocalTime().compareTo(t2.asLocalTime());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            LocalDate epoch = LocalDate.of(1972, 1, 1);
            return epoch.atTime(t1.asLocalTime()).atOffset(eff1).toInstant()
                    .compareTo(epoch.atTime(t2.asLocalTime()).atOffset(eff2).toInstant());
        }
    }
}
