// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.Instant;
import de.lyca.dagny.runtime.collation.Collation;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.count;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.currentImplicitTimezone;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.head;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.max;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.min;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.name;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.resolveCollation;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.sum;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.toDouble;

public final class MathFunctions {
    private MathFunctions() {}

    // --- Numeric Functions ---

    public static Sequence number(Sequence seq) {
        return DoubleValue.of(numberAsDouble(seq));
    }

    public static double numberAsDouble(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Double.NaN;
        }
        if (seq.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new TypeError("XPTY0004", "fn:number argument cannot contain more than one item");
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return Double.NaN;
        }
        if (atom.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new TypeError("XPTY0004", "fn:number argument cannot atomize to more than one item");
        }
        Item item = atom.head();
        if (item instanceof NumericItem ni) return ni.asDouble();
        if (item instanceof BooleanValue bv) return bv.asBoolean() ? 1.0 : 0.0;
        if (item instanceof StringValue || item instanceof UntypedAtomic || item instanceof DoeStringValue) {
            return BuiltInFunctions.toDouble(Sequence.of(item));
        }
        return Double.NaN;
    }

    public static Sequence abs(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return Sequence.empty();
        }
        if (atom.size() > 1) {
            throw new TypeError("XPTY0004", "fn:abs argument cannot contain more than one item");
        }
        Item item = atom.head();
        if (item instanceof UntypedAtomic ua) {
            item = XdmCoercion.castAs(ua, AtomicType.DOUBLE);
        }
        if (item instanceof IntegerValue iv) {
            long v = iv.asLong();
            if (v == Long.MIN_VALUE) {
                return BigIntegerValue.of(NumericOperations.BIG_LONG_MIN.abs());
            }
            return IntegerValue.of(Math.abs(v));
        }
        if (item instanceof BigIntegerValue bv) {
            return NumericOperations.toIntegerItem(bv.value().abs());
        }
        if (item instanceof DecimalValue dv) {
            return DecimalValue.of(dv.asBigDecimal().abs());
        }
        if (item instanceof FloatValue fv) {
            return FloatValue.of(Math.abs(fv.value()));
        }
        if (item instanceof DoubleValue dv) {
            return DoubleValue.of(Math.abs(dv.value()));
        }
        throw new TypeError("XPTY0004", "fn:abs argument must be numeric, got " + item.getClass().getSimpleName());
    }

    public static Sequence pow(Sequence xSeq, Sequence ySeq) {
        double y = requireNumericAsDouble(ySeq, "math:pow", 2);
        if (xSeq == null || xSeq.isEmpty()) {
            return Sequence.empty();
        }
        Sequence atomX = XdmCoercion.atomize(xSeq);
        if (atomX.isEmpty()) {
            return Sequence.empty();
        }
        if (atomX.size() > 1) {
            throw new TypeError("XPTY0004", "First argument of math:pow cannot contain more than one item");
        }
        Item xItem = atomX.head();
        if (xItem instanceof UntypedAtomic ua) {
            xItem = XdmCoercion.castAs(ua, AtomicType.DOUBLE);
        }
        if (!(xItem instanceof NumericItem nx)) {
            throw new TypeError("XPTY0004", "First argument of math:pow must be numeric, got " + xItem.getClass().getSimpleName());
        }
        double x = nx.asDouble();
        if (x == 1.0 || (x == -1.0 && Double.isInfinite(y))) {
            return DoubleValue.of(1.0);
        }
        return DoubleValue.of(Math.pow(x, y));
    }

    private static double requireNumericAsDouble(Sequence seq, String fnName, int argPos) {
        if (seq == null || seq.isEmpty()) {
            throw new TypeError("XPTY0004", fnName + " argument " + argPos + " cannot be empty");
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty() || atom.size() > 1) {
            throw new TypeError("XPTY0004", fnName + " argument " + argPos + " must be a single numeric item");
        }
        Item item = atom.head();
        if (item instanceof UntypedAtomic ua) {
            item = XdmCoercion.castAs(ua, AtomicType.DOUBLE);
        }
        if (item instanceof NumericItem ni) {
            return ni.asDouble();
        }
        throw new TypeError("XPTY0004", fnName + " argument " + argPos + " must be numeric, got " + item.getClass().getSimpleName());
    }

    public static Sequence round(Sequence seq) {
        return RoundingFunctions.round(seq, null);
    }

    public static Sequence round(Sequence seq, Sequence precisionSeq) {
        return RoundingFunctions.round(seq, precisionSeq);
    }

    public static Sequence floor(Sequence seq) {
        return floorOrCeiling(seq, true);
    }

    public static Sequence ceiling(Sequence seq) {
        return floorOrCeiling(seq, false);
    }

    private static Sequence floorOrCeiling(Sequence seq, boolean isFloor) {
        if (seq == null || seq.isEmpty()) {
            return NumericOperations.isBackwardsCompatible() ? DoubleValue.NaN : Sequence.empty();
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return NumericOperations.isBackwardsCompatible() ? DoubleValue.NaN : Sequence.empty();
        }
        if (atom.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new TypeError("XPTY0004", "fn:" + (isFloor ? "floor" : "ceiling") + " argument cannot contain more than one item");
        }
        Item head = atom.head();
        if (head instanceof UntypedAtomic ua) {
            head = XdmCoercion.castAs(ua, AtomicType.DOUBLE);
        }
        if (head instanceof IntegerItem) return head;
        if (head instanceof DecimalValue dv) {
            return DecimalValue.of(dv.asBigDecimal().setScale(0, isFloor ? RoundingMode.FLOOR : RoundingMode.CEILING));
        }
        if (head instanceof FloatValue fv) {
            return FloatValue.of((float) (isFloor ? Math.floor(fv.value()) : Math.ceil(fv.value())));
        }
        if (head instanceof DoubleValue dv) {
            return DoubleValue.of(isFloor ? Math.floor(dv.value()) : Math.ceil(dv.value()));
        }
        if (NumericOperations.isBackwardsCompatible()) {
            double d = toDouble(atom);
            return DoubleValue.of(isFloor ? Math.floor(d) : Math.ceil(d));
        }
        throw new TypeError("XPTY0004", "fn:" + (isFloor ? "floor" : "ceiling")
                + " argument must be numeric, got " + head.getClass().getSimpleName());
    }

    public static Sequence avg(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        if (seq instanceof NodeSequence ns) {
            return avgNodeSequence(ns);
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return Sequence.empty();
        }
        Item first = atom.head();
        if (first instanceof DurationValue dvFirst) {
            if (dvFirst.durationType() != AtomicType.YEAR_MONTH_DURATION
                    && dvFirst.durationType() != AtomicType.DAY_TIME_DURATION) {
                throw new TypeError("FORG0006", "Cannot average xs:duration in fn:avg: " + dvFirst);
            }
            boolean isYM = dvFirst.durationType() == AtomicType.YEAR_MONTH_DURATION;
            int totalM = 0;
            double totalS = 0.0;
            int count = 0;
            for (int i = 0; i < atom.size(); i++) {
                Item item = atom.itemAt(i);
                if (item instanceof DurationValue dv && dv.durationType() == dvFirst.durationType()) {
                    if (isYM) totalM += dv.totalMonths();
                    else totalS += dv.totalSeconds();
                    count++;
                } else {
                    throw new TypeError("FORG0006", "Cannot average mixed or invalid duration types in fn:avg");
                }
            }
            if (count == 0) return Sequence.empty();
            if (isYM) return DurationValue.ofMonths((int) Math.round((double) totalM / count));
            return DurationValue.ofSeconds(totalS / count);
        }
        AtomicItem acc;
        if (first instanceof UntypedAtomic ua) {
            acc = DoubleValue.of(parseSumDouble(ua.stringValue()));
        } else if (first instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
            acc = ai;
        } else {
            throw new TypeError("FORG0006", "Cannot average non-numeric item: " + first);
        }

        int count = atom.size();
        for (int i = 1; i < count; i++) {
            Item item = atom.itemAt(i);
            AtomicItem next;
            if (item instanceof UntypedAtomic ua) {
                next = DoubleValue.of(parseSumDouble(ua.stringValue()));
            } else if (item instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
                next = ai;
            } else {
                throw new TypeError("FORG0006", "Cannot average non-numeric item: " + item);
            }
            acc = NumericOperations.add(acc, next);
        }
        return NumericOperations.divide(acc, IntegerValue.of(count));
    }

    public static Sequence sum(Sequence seq) {
        return sum(seq, IntegerValue.ZERO);
    }

    public static Sequence min(Sequence seq) {
        return min(seq, null);
    }

    static int compareAtomicItems(Item i1, Item i2, Collation collation) {
        if (isNumeric(i1) && isNumeric(i2) && i1 instanceof AtomicItem a1 && i2 instanceof AtomicItem a2) {
            return NumericOperations.compare(a1, a2);
        }
        if (i1 instanceof DateTimeValue dt1 && i2 instanceof DateTimeValue dt2) {
            ZoneOffset off1 = dt1.offset();
            ZoneOffset off2 = dt2.offset();
            ZoneOffset def = currentImplicitTimezone();
            Instant inst1 = dt1.asLocalDateTime().atOffset(off1 != null ? off1 : def).toInstant();
            Instant inst2 = dt2.asLocalDateTime().atOffset(off2 != null ? off2 : def).toInstant();
            return inst1.compareTo(inst2);
        }
        if (i1 instanceof DateValue dv1 && i2 instanceof DateValue dv2) {
            ZoneOffset off1 = dv1.offset();
            ZoneOffset off2 = dv2.offset();
            ZoneOffset def = currentImplicitTimezone();
            Instant inst1 = dv1.asLocalDate().atStartOfDay().atOffset(off1 != null ? off1 : def).toInstant();
            Instant inst2 = dv2.asLocalDate().atStartOfDay().atOffset(off2 != null ? off2 : def).toInstant();
            return inst1.compareTo(inst2);
        }
        if (i1 instanceof TimeValue tv1 && i2 instanceof TimeValue tv2) {
            ZoneOffset off1 = tv1.offset();
            ZoneOffset off2 = tv2.offset();
            ZoneOffset def = currentImplicitTimezone();
            LocalDate epoch = LocalDate.of(1972, 1, 1);
            Instant inst1 = epoch.atTime(tv1.asLocalTime()).atOffset(off1 != null ? off1 : def).toInstant();
            Instant inst2 = epoch.atTime(tv2.asLocalTime()).atOffset(off2 != null ? off2 : def).toInstant();
            return inst1.compareTo(inst2);
        }
        if (i1 instanceof DurationValue d1 && i2 instanceof DurationValue d2) {
            if (d1.durationType() == AtomicType.YEAR_MONTH_DURATION && d2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
                return Integer.compare(d1.totalMonths(), d2.totalMonths());
            }
            if (d1.durationType() == AtomicType.DAY_TIME_DURATION && d2.durationType() == AtomicType.DAY_TIME_DURATION) {
                return Double.compare(d1.totalSeconds(), d2.totalSeconds());
            }
            throw new DynamicError("FORG0006", "Cannot compare duration values with fn:min/fn:max: " + d1.durationType() + " and " + d2.durationType());
        }
        return collation.compare(i1.stringValue(), i2.stringValue());
    }

    public static Sequence min(Sequence seq, Sequence collationSeq) {
        return minMax(seq, collationSeq, false);
    }

    public static Sequence max(Sequence seq) {
        return max(seq, null);
    }

    public static Sequence max(Sequence seq, Sequence collationSeq) {
        return minMax(seq, collationSeq, true);
    }

    private enum MinMaxFamily {
        NUMERIC, STRING, BOOLEAN, DATE_TIME, DATE, TIME, YM_DURATION, DT_DURATION, HEX_BINARY, BASE64_BINARY
    }

    private static MinMaxFamily minMaxFamily(Item item, boolean findMax) {
        if (item instanceof NumericItem) return MinMaxFamily.NUMERIC;
        if (item instanceof StringValue || item instanceof AnyUriValue || item instanceof DoeStringValue) return MinMaxFamily.STRING;
        if (item instanceof BooleanValue) return MinMaxFamily.BOOLEAN;
        if (item instanceof DateTimeValue) return MinMaxFamily.DATE_TIME;
        if (item instanceof DateValue) return MinMaxFamily.DATE;
        if (item instanceof TimeValue) return MinMaxFamily.TIME;
        if (item instanceof DurationValue dv) {
            if (dv.durationType() == AtomicType.YEAR_MONTH_DURATION) return MinMaxFamily.YM_DURATION;
            if (dv.durationType() == AtomicType.DAY_TIME_DURATION) return MinMaxFamily.DT_DURATION;
        }
        if (item instanceof BinaryValue bv) {
            return bv.atomicType() == AtomicType.HEX_BINARY ? MinMaxFamily.HEX_BINARY : MinMaxFamily.BASE64_BINARY;
        }
        throw new DynamicError("FORG0006", "Item type is not ordered in fn:" + (findMax ? "max" : "min") + ": " + item);
    }

    private static int numericRank(NumericItem ni) {
        return switch (ni) {
            case IntegerItem _ -> 0;
            case DecimalValue _ -> 1;
            case FloatValue _ -> 2;
            case DoubleValue _ -> 3;
        };
    }

    private static Sequence promoteNumeric(NumericItem item, int rank) {
        return switch (rank) {
            case 0 -> item;
            case 1 -> item instanceof DecimalValue ? item : DecimalValue.of(item.asBigDecimal());
            case 2 -> item instanceof FloatValue ? item : FloatValue.of(item.asFloat());
            default -> item instanceof DoubleValue ? item : DoubleValue.of(item.asDouble());
        };
    }

    private static int compareSameMinMaxFamily(Item i1, Item i2, MinMaxFamily family) {
        return switch (family) {
            case BOOLEAN -> Boolean.compare(((BooleanValue) i1).asBoolean(), ((BooleanValue) i2).asBoolean());
            case DATE_TIME -> {
                DateTimeValue dt1 = (DateTimeValue) i1;
                DateTimeValue dt2 = (DateTimeValue) i2;
                ZoneOffset def = currentImplicitTimezone();
                Instant inst1 = dt1.asLocalDateTime().atOffset(dt1.offset() != null ? dt1.offset() : def).toInstant();
                Instant inst2 = dt2.asLocalDateTime().atOffset(dt2.offset() != null ? dt2.offset() : def).toInstant();
                yield inst1.compareTo(inst2);
            }
            case DATE -> {
                DateValue dv1 = (DateValue) i1;
                DateValue dv2 = (DateValue) i2;
                ZoneOffset def = currentImplicitTimezone();
                Instant inst1 = dv1.asLocalDate().atStartOfDay().atOffset(dv1.offset() != null ? dv1.offset() : def).toInstant();
                Instant inst2 = dv2.asLocalDate().atStartOfDay().atOffset(dv2.offset() != null ? dv2.offset() : def).toInstant();
                yield inst1.compareTo(inst2);
            }
            case TIME -> {
                TimeValue tv1 = (TimeValue) i1;
                TimeValue tv2 = (TimeValue) i2;
                ZoneOffset def = currentImplicitTimezone();
                LocalDate epoch = LocalDate.of(1972, 1, 1);
                Instant inst1 = epoch.atTime(tv1.asLocalTime()).atOffset(tv1.offset() != null ? tv1.offset() : def).toInstant();
                Instant inst2 = epoch.atTime(tv2.asLocalTime()).atOffset(tv2.offset() != null ? tv2.offset() : def).toInstant();
                yield inst1.compareTo(inst2);
            }
            case YM_DURATION -> Integer.compare(((DurationValue) i1).totalMonths(), ((DurationValue) i2).totalMonths());
            case DT_DURATION -> Double.compare(((DurationValue) i1).totalSeconds(), ((DurationValue) i2).totalSeconds());
            case HEX_BINARY, BASE64_BINARY -> ((BinaryValue) i1).compareBytesUnsigned((BinaryValue) i2);
            default -> throw new IllegalStateException("Unexpected family: " + family);
        };
    }

    private static Sequence minMax(Sequence seq, Sequence collationSeq, boolean findMax) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) return Sequence.empty();
        Collation collation = resolveCollation(collationSeq);
        Item best = null;
        MinMaxFamily family = null;
        int highestNumericRank = 0;
        boolean seenNaN = false;
        boolean hasString = false;

        int count = atom.size();
        for (int i = 0; i < count; i++) {
            Item item = atom.itemAt(i);
            if (item instanceof UntypedAtomic ua) {
                item = XdmCoercion.castAs(ua, AtomicType.DOUBLE);
            }
            MinMaxFamily itemFamily = minMaxFamily(item, findMax);
            if (i == 0) {
                family = itemFamily;
                best = item;
                if (family == MinMaxFamily.NUMERIC) {
                    NumericItem ni = (NumericItem) item;
                    highestNumericRank = numericRank(ni);
                    if (NumericOperations.isNaN(ni)) {
                        seenNaN = true;
                    }
                } else if (family == MinMaxFamily.STRING && !(item instanceof AnyUriValue)) {
                    hasString = true;
                }
            } else {
                if (itemFamily != family) {
                    throw new DynamicError("FORG0006", "Incompatible types in fn:" + (findMax ? "max" : "min") + ": " + family + " and " + itemFamily);
                }
                if (family == MinMaxFamily.NUMERIC) {
                    NumericItem ni = (NumericItem) item;
                    highestNumericRank = Math.max(highestNumericRank, numericRank(ni));
                    if (NumericOperations.isNaN(ni)) {
                        seenNaN = true;
                    } else if (!seenNaN) {
                        int cmp = NumericOperations.compare(ni, (NumericItem) best);
                        if ((findMax && cmp > 0) || (!findMax && cmp < 0)) {
                            best = item;
                        }
                    }
                } else if (family == MinMaxFamily.STRING) {
                    if (!(item instanceof AnyUriValue)) {
                        hasString = true;
                    }
                    int cmp = collation.compare(item.stringValue(), best.stringValue());
                    if ((findMax && cmp > 0) || (!findMax && cmp < 0)) {
                        best = item;
                    }
                } else {
                    int cmp = compareSameMinMaxFamily(item, best, family);
                    if ((findMax && cmp > 0) || (!findMax && cmp < 0)) {
                        best = item;
                    }
                }
            }
        }

        if (family == MinMaxFamily.NUMERIC) {
            if (seenNaN) {
                return highestNumericRank == 2 ? FloatValue.NaN : DoubleValue.NaN;
            }
            return promoteNumeric((NumericItem) best, highestNumericRank);
        }
        if (family == MinMaxFamily.STRING && hasString && best instanceof AnyUriValue) {
            return StringValue.of(best.stringValue());
        }
        return Sequence.of(best);
    }

    static boolean isNumeric(Item item) {
        if (item instanceof IntegerItem || item instanceof DecimalValue || item instanceof DoubleValue || item instanceof FloatValue) {
            return true;
        }
        try {
            Double.parseDouble(item.stringValue());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static Sequence sum(Sequence seq, Sequence zero) {
        if (seq == null || seq.isEmpty()) {
            return zero != null ? zero : IntegerValue.ZERO;
        }
        if (seq instanceof NodeSequence ns) {
            return sumNodeSequence(ns, zero);
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return zero != null ? zero : IntegerValue.ZERO;
        }
        Item first = atom.head();
        if (first instanceof DurationValue dvFirst) {
            if (dvFirst.durationType() != AtomicType.YEAR_MONTH_DURATION
                    && dvFirst.durationType() != AtomicType.DAY_TIME_DURATION) {
                throw new TypeError("FORG0006", "Cannot sum xs:duration in fn:sum: " + dvFirst);
            }
            boolean isYM = dvFirst.durationType() == AtomicType.YEAR_MONTH_DURATION;
            int totalM = 0;
            double totalS = 0.0;
            for (int i = 0; i < atom.size(); i++) {
                Item item = atom.itemAt(i);
                if (item instanceof DurationValue dv && dv.durationType() == dvFirst.durationType()) {
                    if (isYM) totalM += dv.totalMonths();
                    else totalS += dv.totalSeconds();
                } else {
                    throw new TypeError("FORG0006", "Cannot sum mixed or invalid duration types in fn:sum");
                }
            }
            if (isYM) return DurationValue.ofMonths(totalM);
            return DurationValue.ofSeconds(totalS);
        }
        AtomicItem acc;
        if (first instanceof UntypedAtomic ua) {
            acc = DoubleValue.of(parseSumDouble(ua.stringValue()));
        } else if (first instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
            acc = ai;
        } else {
            throw new TypeError("FORG0006", "Invalid item type in fn:sum: " + first);
        }

        for (int i = 1; i < atom.size(); i++) {
            Item item = atom.itemAt(i);
            AtomicItem next;
            if (item instanceof UntypedAtomic ua) {
                next = DoubleValue.of(parseSumDouble(ua.stringValue()));
            } else if (item instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
                next = ai;
            } else {
                throw new TypeError("FORG0006", "Invalid item type in fn:sum: " + item);
            }
            acc = NumericOperations.add(acc, next);
        }
        return acc;
    }

    private static Sequence sumNodeSequence(NodeSequence ns, Sequence zero) {
        int count = ns.size();
        if (count == 0) {
            return zero != null ? zero : IntegerValue.ZERO;
        }
        NodeStore store = ns.nodeStore();
        if (store instanceof FlatNodeStore flat) {
            return DoubleValue.of(sumFlatNodes(flat, ns, count, "Invalid item type in fn:sum: "));
        }
        if (count == 1) {
            int id = ns.firstNodeId();
            byte kind = store.getNodeKind(id);
            if (kind == NodeKind.COMMENT || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
                throw new TypeError("FORG0006", "Invalid item type in fn:sum: " + StringValue.of(store.getStringValue(id)));
            }
            return DoubleValue.of(parseNodeDouble(store, id, kind));
        }
        int[] ids = ns.nodeIds();
        double acc = 0.0;
        for (int i = 0; i < count; i++) {
            int id = ids[i];
            byte kind = store.getNodeKind(id);
            if (kind == NodeKind.COMMENT || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
                throw new TypeError("FORG0006", "Invalid item type in fn:sum: " + StringValue.of(store.getStringValue(id)));
            }
            double v = parseNodeDouble(store, id, kind);
            acc = i == 0 ? v : acc + v;
        }
        return DoubleValue.of(acc);
    }

    private static Sequence avgNodeSequence(NodeSequence ns) {
        int count = ns.size();
        if (count == 0) {
            return Sequence.empty();
        }
        NodeStore store = ns.nodeStore();
        if (store instanceof FlatNodeStore flat) {
            double total = sumFlatNodes(flat, ns, count, "Cannot average non-numeric item: ");
            return DoubleValue.of(count == 1 ? total : total / count);
        }
        if (count == 1) {
            int id = ns.firstNodeId();
            byte kind = store.getNodeKind(id);
            if (kind == NodeKind.COMMENT || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
                throw new TypeError("FORG0006", "Cannot average non-numeric item: " + StringValue.of(store.getStringValue(id)));
            }
            return DoubleValue.of(parseNodeDouble(store, id, kind));
        }
        int[] ids = ns.nodeIds();
        double acc = 0.0;
        for (int i = 0; i < count; i++) {
            int id = ids[i];
            byte kind = store.getNodeKind(id);
            if (kind == NodeKind.COMMENT || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
                throw new TypeError("FORG0006", "Cannot average non-numeric item: " + StringValue.of(store.getStringValue(id)));
            }
            double v = parseNodeDouble(store, id, kind);
            acc = i == 0 ? v : acc + v;
        }
        return DoubleValue.of(acc / count);
    }

    private static double sumFlatNodes(FlatNodeStore flat, NodeSequence ns, int count, String errorPrefix) {
        char[] textBuf = flat.getTextBuffer();
        int[] textOff = flat.getTextOffset();
        if (count == 1) {
            return parseFlatNodeDouble(flat, textBuf, textOff, ns.firstNodeId(), errorPrefix);
        }
        int[] ids = ns.nodeIds();
        double acc = parseFlatNodeDouble(flat, textBuf, textOff, ids[0], errorPrefix);
        for (int i = 1; i < count; i++) {
            acc += parseFlatNodeDouble(flat, textBuf, textOff, ids[i], errorPrefix);
        }
        return acc;
    }

    private static double parseFlatNodeDouble(
            FlatNodeStore flat, char[] textBuf, int[] textOff, int id, String errorPrefix) {
        int textNodeId = flat.directTextNodeId(id);
        if (textNodeId != NodeStore.NULL_NODE) {
            int off = textOff[textNodeId];
            int len = textOff[textNodeId + 1] - off;
            return NumericAsciiScanner.parseSumDoubleChars(textBuf, off, len);
        }
        byte kind = flat.getNodeKind(id);
        if (kind == NodeKind.COMMENT || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
            throw new TypeError("FORG0006", errorPrefix + StringValue.of(flat.getStringValue(id)));
        }
        return NumericAsciiScanner.parseSumDouble(flat.getStringValue(id));
    }

    static CharSequence fastNodeTextOrNull(NodeStore store, int id, byte kind) {
        if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.TEXT) {
            return store.getRawValue(id);
        }
        if (kind == NodeKind.ELEMENT) {
            int fc = store.getFirstChild(id);
            if (fc != NodeStore.NULL_NODE
                    && store.getNextSibling(fc) == NodeStore.NULL_NODE
                    && store.getNodeKind(fc) == NodeKind.TEXT) {
                return store.getRawValue(fc);
            }
        }
        return null;
    }

    private static double parseNodeDouble(NodeStore store, int id, byte kind) {
        CharSequence raw = fastNodeTextOrNull(store, id, kind);
        return raw != null ? NumericAsciiScanner.parseSumDouble(raw) : NumericAsciiScanner.parseSumDouble(store.getStringValue(id));
    }

    static double parseSumDouble(CharSequence raw) {
        return NumericAsciiScanner.parseSumDouble(raw);
    }

    public static Sequence formatNumber(Sequence value, Sequence picture, Sequence formatName) {
        DecimalFormatSymbolsDefinition symbols = DecimalFormatSymbolsDefinition.DEFAULT;
        Controller c = Controller.current();
        DecimalFormatResolver resolver = c != null ? c.getDecimalFormatResolver() : null;
        if (formatName != null && !formatName.isEmpty()) {
            String name = formatName.head().stringValue().trim();
            symbols = resolver != null ? resolver.resolve(name) : null;
            if (symbols == null) {
                throw new DynamicError("FODF1280", "Decimal format not declared: " + name);
            }
        } else {
            if (resolver != null) {
                DecimalFormatSymbolsDefinition resolved = resolver.resolve(null);
                if (resolved != null) {
                    symbols = resolved;
                }
            }
        }

        Sequence picAtom = picture != null ? XdmCoercion.atomize(picture) : Sequence.empty();
        if (picAtom.isEmpty()) {
            throw new DynamicError("FODF1310", "Empty decimal format picture");
        }
        if (picAtom.size() > 1) {
            throw new TypeError("XPTY0004", "Picture argument of fn:format-number must be a single xs:string");
        }
        Item picItem = picAtom.head();
        if (!NumericOperations.isBackwardsCompatible()
                && !(picItem instanceof StringValue || picItem instanceof UntypedAtomic || picItem instanceof DoeStringValue)) {
            throw new TypeError("XPTY0004", "Picture argument of fn:format-number must be xs:string, got: " + picItem.getClass().getSimpleName());
        }
        String pic = picItem.stringValue();

        Sequence atom = value != null ? XdmCoercion.atomize(value) : Sequence.empty();
        if (atom.isEmpty()) {
            XsltDecimalFormatter.validatePicture(pic, symbols);
            return StringValue.of(symbols.nan());
        }
        if (atom.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new TypeError("XPTY0004", "First argument of fn:format-number cannot contain more than one item");
        }

        Item item = atom.head();
        if (item instanceof DoubleValue dv) {
            return StringValue.of(XsltDecimalFormatter.formatDouble(dv.value(), pic, symbols));
        } else if (item instanceof FloatValue fv) {
            return StringValue.of(XsltDecimalFormatter.formatFloat(fv.value(), pic, symbols));
        } else if (item instanceof DecimalValue dec) {
            return StringValue.of(XsltDecimalFormatter.format(dec.value(), pic, symbols));
        } else if (item instanceof IntegerItem iv) {
            return StringValue.of(XsltDecimalFormatter.format(new BigDecimal(iv.asBigInteger()), pic, symbols));
        } else if (item instanceof UntypedAtomic ua) {
            XsltDecimalFormatter.validatePicture(pic, symbols);
            double d;
            try {
                d = XdmCoercion.castAs(ua, AtomicType.DOUBLE).asDouble();
            } catch (DynamicError e) {
                if (NumericOperations.isBackwardsCompatible()) {
                    return StringValue.of(symbols.nan());
                }
                throw e;
            }
            return StringValue.of(XsltDecimalFormatter.formatDouble(d, pic, symbols));
        } else if (NumericOperations.isBackwardsCompatible()) {
            double d = BuiltInFunctions.toDouble(Sequence.of(item));
            return StringValue.of(XsltDecimalFormatter.formatDouble(d, pic, symbols));
        } else {
            throw new TypeError("XPTY0004", "First argument of fn:format-number must be xs:numeric, got: " + item.getClass().getSimpleName());
        }
    }


}
