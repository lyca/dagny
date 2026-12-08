// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.analyzer;

import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.SingleType;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.type.AnyItemType;
import de.lyca.dagny.runtime.type.AnyNodeType;
import de.lyca.dagny.runtime.type.ArrayTest;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.AttributeTest;
import de.lyca.dagny.runtime.type.CommentTest;
import de.lyca.dagny.runtime.type.DocumentTest;
import de.lyca.dagny.runtime.type.ElementTest;
import de.lyca.dagny.runtime.type.FunctionTest;
import de.lyca.dagny.runtime.type.ItemType;
import de.lyca.dagny.runtime.type.MapTest;
import de.lyca.dagny.runtime.type.NamespaceNodeTest;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.PiTest;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.TextTest;
import de.lyca.dagny.runtime.type.TypedFunctionTest;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;

import java.util.Objects;

final class StaticTypeRules {

    private StaticTypeRules() {}

    static SequenceType typeForLiteral(AtomicItem val) {
        if (val == null) return SequenceType.EMPTY;
        if (val instanceof IntegerValue) return SequenceType.INTEGER;
        if (val instanceof DecimalValue) return SequenceType.DECIMAL;
        if (val instanceof DoubleValue) return SequenceType.DOUBLE;
        if (val instanceof FloatValue) return SequenceType.FLOAT;
        if (val instanceof StringValue) return SequenceType.STRING;
        if (val instanceof BooleanValue) return SequenceType.BOOLEAN;
        if (val instanceof DateValue) return SequenceType.DATE;
        if (val instanceof TimeValue) return SequenceType.TIME;
        if (val instanceof DateTimeValue) return SequenceType.DATE_TIME;
        if (val instanceof DurationValue dv) {
            if (dv.atomicType() == AtomicType.DAY_TIME_DURATION) return SequenceType.DAY_TIME_DURATION;
            if (dv.atomicType() == AtomicType.YEAR_MONTH_DURATION) return SequenceType.YEAR_MONTH_DURATION;
            return SequenceType.DURATION;
        }
        if (val instanceof AnyUriValue) return SequenceType.ANY_URI;
        if (val instanceof QNameValue) return SequenceType.QNAME;
        if (val instanceof UntypedAtomic) return SequenceType.UNTYPED_ATOMIC;
        return SequenceType.ANY_ATOMIC_TYPE;
    }

    static void validateEqualityComparison(SequenceType lt, SequenceType rt, SourceLocation loc, boolean backwardsCompatible) {
        if (backwardsCompatible) {
            return;
        }
        if (isStrictlyIncomparable(lt, rt)) {
            throw new TypeError(TypeError.XPTY0004, loc,
                    "Cannot compare incomparable types: " + lt + " and " + rt);
        }
    }

    static void validateRelationalComparison(SequenceType lt, SequenceType rt, SourceLocation loc, boolean backwardsCompatible) {
        validateEqualityComparison(lt, rt, loc, backwardsCompatible);
        if (backwardsCompatible) {
            return;
        }
        if (isOrderingDisallowed(lt) || isOrderingDisallowed(rt)) {
            throw new TypeError(TypeError.XPTY0004, loc,
                    "Ordering comparison (<, <=, >, >=) not supported for type " + (isOrderingDisallowed(lt) ? lt : rt));
        }
    }

    static void validateValueComparison(SequenceType lt, SequenceType rt, SourceLocation loc, boolean isRelational, boolean backwardsCompatible) {
        if (!backwardsCompatible && (lt.occurrence().min() > 1 || rt.occurrence().min() > 1)) {
            throw new TypeError(TypeError.XPTY0004, loc,
                    "Value comparison operands cannot contain more than one item, got " + lt + " and " + rt);
        }
        if (isRelational) {
            validateRelationalComparison(lt, rt, loc, backwardsCompatible);
        } else {
            validateEqualityComparison(lt, rt, loc, backwardsCompatible);
        }
    }

    private static boolean isOrderingDisallowed(SequenceType st) {
        if (st.itemType() instanceof AtomicItemType atomic) {
            return atomic == AtomicItemType.QNAME
                    || atomic == AtomicItemType.DURATION;
        }
        return false;
    }

    private static boolean isStrictlyIncomparable(SequenceType lt, SequenceType rt) {
        if (lt.itemType() instanceof AtomicItemType atL && rt.itemType() instanceof AtomicItemType atR) {
            if (atL == AtomicItemType.ANY_ATOMIC_TYPE || atR == AtomicItemType.ANY_ATOMIC_TYPE) return false;
            if (atL == AtomicItemType.UNTYPED_ATOMIC || atR == AtomicItemType.UNTYPED_ATOMIC) return false;
            if (isNumeric(atL) && isNumeric(atR)) return false;
            if (atL == AtomicItemType.STRING && atR == AtomicItemType.STRING) return false;
            if (atL == AtomicItemType.STRING && atR == AtomicItemType.ANY_URI) return false;
            if (atL == AtomicItemType.ANY_URI && atR == AtomicItemType.STRING) return false;
            if (atL == AtomicItemType.ANY_URI && atR == AtomicItemType.ANY_URI) return false;
            if (atL == AtomicItemType.BOOLEAN && atR == AtomicItemType.BOOLEAN) return false;
            if (atL == AtomicItemType.DATE && atR == AtomicItemType.DATE) return false;
            if (atL == AtomicItemType.TIME && atR == AtomicItemType.TIME) return false;
            if (atL == AtomicItemType.DATE_TIME && atR == AtomicItemType.DATE_TIME) return false;
            if (atL == AtomicItemType.QNAME && atR == AtomicItemType.QNAME) return false;
            if (atL == AtomicItemType.DAY_TIME_DURATION && atR == AtomicItemType.DAY_TIME_DURATION) return false;
            if (atL == AtomicItemType.YEAR_MONTH_DURATION && atR == AtomicItemType.YEAR_MONTH_DURATION) return false;
            if (atL == AtomicItemType.DURATION && isDuration(atR)) return false;
            if (isDuration(atL) && atR == AtomicItemType.DURATION) return false;
            return true;
        }
        return false;
    }

    static SequenceType inferArithmetic(BinaryOp op, SequenceType lt, SequenceType rt, SourceLocation loc, boolean backwardsCompatible) {
        if (!backwardsCompatible && (isStaticallyIncompatibleArithmetic(lt) || isStaticallyIncompatibleArithmetic(rt))) {
            throw new TypeError(TypeError.XPTY0004, loc,
                    "Incompatible type for arithmetic " + op + ": " + lt + " and " + rt);
        }

        if (lt.occurrence() == Occurrence.EMPTY || rt.occurrence() == Occurrence.EMPTY) {
            return SequenceType.EMPTY;
        }

        Occurrence occ = (lt.allowsEmpty() || rt.allowsEmpty()) ? Occurrence.ZERO_OR_ONE : Occurrence.EXACTLY_ONE;

        boolean leftNumeric = isNumericOrUntyped(lt);
        boolean rightNumeric = isNumericOrUntyped(rt);

        if (leftNumeric && rightNumeric) {
            if (op == BinaryOp.IDIV) {
                return SequenceType.INTEGER.withOccurrence(occ);
            }
            if (backwardsCompatible) {
                return SequenceType.DOUBLE.withOccurrence(occ);
            }
            if (op == BinaryOp.DIV && isInteger(lt) && isInteger(rt)) {
                return SequenceType.DECIMAL.withOccurrence(occ);
            }
            if (isDoubleOrUntyped(lt) || isDoubleOrUntyped(rt)) {
                return SequenceType.DOUBLE.withOccurrence(occ);
            }
            if (isFloat(lt) || isFloat(rt)) {
                return SequenceType.FLOAT.withOccurrence(occ);
            }
            if (isDecimal(lt) || isDecimal(rt)) {
                return SequenceType.DECIMAL.withOccurrence(occ);
            }
            if (isInteger(lt) && isInteger(rt)) {
                return SequenceType.INTEGER.withOccurrence(occ);
            }
            return SequenceType.NUMERIC.withOccurrence(occ);
        }

        ItemType lit = lt.itemType();
        ItemType rit = rt.itemType();

        if (lit instanceof AtomicItemType lat && rit instanceof AtomicItemType rat) {
            if (op == BinaryOp.PLUS) {
                if (lat == AtomicItemType.DATE && isDuration(rat)) return SequenceType.DATE.withOccurrence(occ);
                if (isDuration(lat) && rat == AtomicItemType.DATE) return SequenceType.DATE.withOccurrence(occ);
                if (lat == AtomicItemType.DATE_TIME && isDuration(rat)) return SequenceType.DATE_TIME.withOccurrence(occ);
                if (isDuration(lat) && rat == AtomicItemType.DATE_TIME) return SequenceType.DATE_TIME.withOccurrence(occ);
                if (lat == AtomicItemType.TIME && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.TIME.withOccurrence(occ);
                if (lat == AtomicItemType.DAY_TIME_DURATION && rat == AtomicItemType.TIME) return SequenceType.TIME.withOccurrence(occ);
                if (lat == AtomicItemType.DAY_TIME_DURATION && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.YEAR_MONTH_DURATION && rat == AtomicItemType.YEAR_MONTH_DURATION) return SequenceType.YEAR_MONTH_DURATION.withOccurrence(occ);
            } else if (op == BinaryOp.MINUS) {
                if (lat == AtomicItemType.DATE && rat == AtomicItemType.DATE) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.DATE_TIME && rat == AtomicItemType.DATE_TIME) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.TIME && rat == AtomicItemType.TIME) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.DATE && isDuration(rat)) return SequenceType.DATE.withOccurrence(occ);
                if (lat == AtomicItemType.DATE_TIME && isDuration(rat)) return SequenceType.DATE_TIME.withOccurrence(occ);
                if (lat == AtomicItemType.TIME && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.TIME.withOccurrence(occ);
                if (lat == AtomicItemType.DAY_TIME_DURATION && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.YEAR_MONTH_DURATION && rat == AtomicItemType.YEAR_MONTH_DURATION) return SequenceType.YEAR_MONTH_DURATION.withOccurrence(occ);
            } else if (op == BinaryOp.MULTIPLY) {
                if (lat == AtomicItemType.DAY_TIME_DURATION && isNumeric(rat)) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (isNumeric(lat) && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.YEAR_MONTH_DURATION && isNumeric(rat)) return SequenceType.YEAR_MONTH_DURATION.withOccurrence(occ);
                if (isNumeric(lat) && rat == AtomicItemType.YEAR_MONTH_DURATION) return SequenceType.YEAR_MONTH_DURATION.withOccurrence(occ);
            } else if (op == BinaryOp.DIV) {
                if (lat == AtomicItemType.DAY_TIME_DURATION && isNumeric(rat)) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.YEAR_MONTH_DURATION && isNumeric(rat)) return SequenceType.YEAR_MONTH_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.DAY_TIME_DURATION && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.DECIMAL.withOccurrence(occ);
                if (lat == AtomicItemType.YEAR_MONTH_DURATION && rat == AtomicItemType.YEAR_MONTH_DURATION) return SequenceType.DECIMAL.withOccurrence(occ);
            }

            if (!backwardsCompatible
                    && lat != AtomicItemType.ANY_ATOMIC_TYPE && rat != AtomicItemType.ANY_ATOMIC_TYPE
                    && lat != AtomicItemType.UNTYPED_ATOMIC && rat != AtomicItemType.UNTYPED_ATOMIC
                    && (isDateOrTimeOrDuration(lat) || isDateOrTimeOrDuration(rat))) {
                throw new TypeError(TypeError.XPTY0004, loc,
                        "Operator " + op + " not defined for " + lat + " and " + rat);
            }
        }

        return SequenceType.ANY_ATOMIC_TYPE_OPTIONAL;
    }

    static boolean isStaticallyNonNode(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY) return false;
        ItemType it = st.itemType();
        if (it == null) return false;
        return it instanceof AtomicItemType
                || it instanceof MapTest
                || it instanceof ArrayTest
                || it instanceof FunctionTest
                || it instanceof TypedFunctionTest;
    }

    static boolean isStaticallyNonCallable(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY) return false;
        ItemType it = st.itemType();
        if (it == null || it instanceof AnyItemType) return false;
        return it instanceof AtomicItemType
                || it instanceof AnyNodeType
                || it instanceof ElementTest
                || it instanceof AttributeTest
                || it instanceof TextTest
                || it instanceof CommentTest
                || it instanceof PiTest
                || it instanceof DocumentTest
                || it instanceof NamespaceNodeTest;
    }

    static boolean isStaticallyNonMapOrArray(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY
                || st.occurrence() == Occurrence.ZERO_OR_ONE
                || st.occurrence() == Occurrence.ZERO_OR_MORE) {
            return false;
        }
        ItemType it = st.itemType();
        if (it == null || it instanceof AnyItemType) return false;
        return it instanceof AtomicItemType
                || it instanceof AnyNodeType
                || it instanceof ElementTest
                || it instanceof AttributeTest
                || it instanceof TextTest
                || it instanceof CommentTest
                || it instanceof PiTest
                || it instanceof DocumentTest
                || it instanceof NamespaceNodeTest
                || (it instanceof TypedFunctionTest tft && tft.paramTypes().size() != 1);
    }

    static boolean isStaticallyIncompatibleArithmetic(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY) return false;
        ItemType it = st.itemType();
        if (it == null) return false;
        if (it instanceof MapTest || it instanceof ArrayTest || it instanceof FunctionTest || it instanceof TypedFunctionTest) {
            return true;
        }
        if (it instanceof AtomicItemType atomic) {
            return atomic.isSubtypeOfAtomic(AtomicItemType.STRING)
                    || atomic == AtomicItemType.BOOLEAN
                    || atomic == AtomicItemType.QNAME
                    || atomic == AtomicItemType.ANY_URI;
        }
        return false;
    }

    static boolean isKnownNonNumeric(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY) return false;
        ItemType it = st.itemType();
        if (it == null || it instanceof AnyItemType) return false;
        if (it instanceof MapTest || it instanceof ArrayTest || it instanceof FunctionTest || it instanceof TypedFunctionTest) {
            return true;
        }
        if (it instanceof AtomicItemType atomic) {
            return !atomic.isSubtypeOfAtomic(AtomicItemType.NUMERIC)
                    && atomic != AtomicItemType.UNTYPED_ATOMIC
                    && atomic != AtomicItemType.ANY_ATOMIC_TYPE;
        }
        return false;
    }

    static boolean isStaticallyNonInteger(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY) return false;
        ItemType it = st.itemType();
        if (it == null || it instanceof AnyItemType) return false;
        if (it instanceof MapTest || it instanceof ArrayTest || it instanceof FunctionTest || it instanceof TypedFunctionTest) {
            return true;
        }
        if (it instanceof AtomicItemType atomic) {
            return !atomic.isSubtypeOfAtomic(AtomicItemType.INTEGER)
                    && atomic != AtomicItemType.UNTYPED_ATOMIC
                    && atomic != AtomicItemType.ANY_ATOMIC_TYPE;
        }
        return false;
    }

    static boolean isFunctionOrMapOrArray(SequenceType st) {
        if (st == null) return false;
        ItemType it = st.itemType();
        return it instanceof MapTest || it instanceof ArrayTest || it instanceof FunctionTest || it instanceof TypedFunctionTest;
    }

    private static boolean isNumeric(ItemType it) {
        return it instanceof AtomicItemType atomic && atomic.isSubtypeOfAtomic(AtomicItemType.NUMERIC);
    }

    private static boolean isNumeric(SequenceType st) {
        return st != null && isNumeric(st.itemType());
    }

    private static boolean isNumericOrUntyped(SequenceType st) {
        if (st == null) return false;
        ItemType it = st.itemType();
        return isNumeric(it) || it == AtomicItemType.UNTYPED_ATOMIC;
    }

    private static boolean isInteger(SequenceType st) {
        return st != null && st.itemType() instanceof AtomicItemType atomic && atomic.isSubtypeOfAtomic(AtomicItemType.INTEGER);
    }

    private static boolean isDecimal(SequenceType st) {
        return st != null && st.itemType() == AtomicItemType.DECIMAL;
    }

    private static boolean isFloat(SequenceType st) {
        return st != null && st.itemType() == AtomicItemType.FLOAT;
    }

    private static boolean isDoubleOrUntyped(SequenceType st) {
        if (st == null) return false;
        ItemType it = st.itemType();
        return it == AtomicItemType.DOUBLE || it == AtomicItemType.UNTYPED_ATOMIC;
    }

    private static boolean isDuration(ItemType it) {
        return it == AtomicItemType.DURATION || it == AtomicItemType.DAY_TIME_DURATION || it == AtomicItemType.YEAR_MONTH_DURATION;
    }

    private static boolean isDateOrTimeOrDuration(ItemType it) {
        return it == AtomicItemType.DATE || it == AtomicItemType.TIME || it == AtomicItemType.DATE_TIME || isDuration(it);
    }

    static boolean isStaticallyIncompatibleSubtype(SequenceType src, SequenceType target) {
        if (src == null || target == null) return false;
        if (src.itemType() instanceof AtomicItemType srcAt && target.itemType() instanceof AtomicItemType tgtAt) {
            if (srcAt == AtomicItemType.ANY_ATOMIC_TYPE || tgtAt == AtomicItemType.ANY_ATOMIC_TYPE
                    || srcAt == AtomicItemType.UNTYPED_ATOMIC) {
                return false;
            }
            if (tgtAt == AtomicItemType.NUMERIC) return !isNumeric(srcAt);
            if (srcAt == AtomicItemType.NUMERIC) return !isNumeric(tgtAt);
            return !srcAt.isSubtypeOfAtomic(tgtAt) && !tgtAt.isSubtypeOfAtomic(srcAt);
        }
        return isStaticallyNonNode(src) && target.itemType() instanceof AnyNodeType;
    }

    static SequenceType combineTypes(SequenceType a, SequenceType b) {
        if (a == null || a.occurrence() == Occurrence.EMPTY) return b;
        if (b == null || b.occurrence() == Occurrence.EMPTY) return a;

        ItemType combinedItem;
        if (Objects.equals(a.itemType(), b.itemType())) {
            combinedItem = a.itemType();
        } else if (isNumeric(a) && isNumeric(b)) {
            if (isDoubleOrUntyped(a) || isDoubleOrUntyped(b)) combinedItem = AtomicItemType.DOUBLE;
            else if (isFloat(a) || isFloat(b)) combinedItem = AtomicItemType.FLOAT;
            else if (isDecimal(a) || isDecimal(b)) combinedItem = AtomicItemType.DECIMAL;
            else combinedItem = AtomicItemType.INTEGER;
        } else if (a.itemType() instanceof AnyNodeType && b.itemType() instanceof AnyNodeType) {
            combinedItem = AnyNodeType.INSTANCE;
        } else if (a.itemType() instanceof AtomicItemType && b.itemType() instanceof AtomicItemType) {
            combinedItem = AtomicItemType.ANY_ATOMIC_TYPE;
        } else {
            combinedItem = AnyItemType.INSTANCE;
        }

        Occurrence combinedOcc = combineOccurrences(a.occurrence(), b.occurrence());
        return new SequenceType(combinedItem, combinedOcc);
    }

    static Occurrence combineOccurrences(Occurrence a, Occurrence b) {
        if (a == null) return b != null ? b : Occurrence.ZERO_OR_MORE;
        if (b == null) return a;
        int min = Math.min(a.min(), b.min());
        int max = Math.max(a.max(), b.max());
        if (min == 0 && max == 0) return Occurrence.EMPTY;
        if (min == 1 && max == 1) return Occurrence.EXACTLY_ONE;
        if (min == 0 && max == 1) return Occurrence.ZERO_OR_ONE;
        if (min == 1 && max > 1) return Occurrence.ONE_OR_MORE;
        return Occurrence.ZERO_OR_MORE;
    }

    static SequenceType resolveSingleType(SingleType st, boolean allowsEmpty) {
        String target = st.targetType();
        String local = extractLocalTypeName(target);
        Occurrence occ = (st.allowsEmpty() && allowsEmpty) ? Occurrence.ZERO_OR_ONE : Occurrence.EXACTLY_ONE;
        AtomicItemType resolved = AtomicItemType.fromSchemaTypeName(local);
        ItemType itemType = resolved != null ? resolved : AtomicItemType.ANY_ATOMIC_TYPE;
        return new SequenceType(itemType, occ);
    }

    private static String extractLocalTypeName(String target) {
        if (target == null) return "";
        if (target.startsWith("Q{") && target.contains("}")) {
            return target.substring(target.indexOf('}') + 1);
        }
        int colon = target.indexOf(':');
        return colon >= 0 ? target.substring(colon + 1) : target;
    }
}
