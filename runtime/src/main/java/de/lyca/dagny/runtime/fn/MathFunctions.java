package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.json.JsonParser;
import de.lyca.dagny.runtime.json.JsonToXmlConverter;
import de.lyca.dagny.runtime.json.XmlToJsonConverter;
import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.Instant;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import de.lyca.dagny.runtime.fn.regex.XPathRegexTranslator;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import de.lyca.dagny.runtime.collation.*;
import java.util.Arrays;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.*;

public final class MathFunctions {
    private MathFunctions() {}

    // --- Numeric Functions ---

    public static Sequence number(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return DoubleValue.of(Double.NaN);
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return DoubleValue.of(Double.NaN);
        }
        return DoubleValue.of(BuiltInFunctions.toDouble(atom));
    }

    public static Sequence abs(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        Item item = seq.head();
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
        double d = toDouble(seq);
        return DoubleValue.of(Math.abs(d));
    }

    public static Sequence round(Sequence seq) {
        return round(seq, null);
    }

    public static Sequence round(Sequence seq, Sequence precisionSeq) {
        if (seq == null || seq.isEmpty()) return NumericOperations.isBackwardsCompatible() ? DoubleValue.NaN : Sequence.empty();
        int prec = 0;
        if (precisionSeq != null && !precisionSeq.isEmpty()) {
            prec = (int) toDouble(precisionSeq);
        }
        Item head = seq.head();
        if (head instanceof IntegerItem iv) {
            if (prec >= 0) return iv;
            BigDecimal bd = new BigDecimal(iv.asBigInteger());
            RoundingMode mode = bd.signum() >= 0 ? RoundingMode.HALF_UP : RoundingMode.HALF_DOWN;
            bd = bd.setScale(prec, mode);
            return NumericOperations.toIntegerItem(bd.toBigInteger());
        }
        if (head instanceof DecimalValue dv) {
            BigDecimal bd = dv.asBigDecimal();
            RoundingMode mode = bd.signum() >= 0 ? RoundingMode.HALF_UP : RoundingMode.HALF_DOWN;
            return DecimalValue.of(bd.setScale(prec, mode));
        }
        if (head instanceof FloatValue fv) {
            float f = fv.value();
            if (Float.isNaN(f) || Float.isInfinite(f) || f == 0.0f) {
                return fv;
            }
            BigDecimal bd = BigDecimal.valueOf((double) f);
            RoundingMode mode = bd.signum() >= 0 ? RoundingMode.HALF_UP : RoundingMode.HALF_DOWN;
            return FloatValue.of(bd.setScale(prec, mode).floatValue());
        }
        double d = toDouble(seq);
        if (Double.isNaN(d) || Double.isInfinite(d) || d == 0.0) {
            return DoubleValue.of(d);
        }
        BigDecimal bd = BigDecimal.valueOf(d);
        RoundingMode mode = bd.signum() >= 0 ? RoundingMode.HALF_UP : RoundingMode.HALF_DOWN;
        return DoubleValue.of(bd.setScale(prec, mode).doubleValue());
    }

    public static Sequence floor(Sequence seq) {
        if (seq == null || seq.isEmpty()) return NumericOperations.isBackwardsCompatible() ? DoubleValue.NaN : Sequence.empty();
        Item head = seq.head();
        if (head instanceof IntegerItem) return head;
        if (head instanceof DecimalValue dv) {
            return DecimalValue.of(dv.asBigDecimal().setScale(0, java.math.RoundingMode.FLOOR));
        }
        if (head instanceof FloatValue fv) {
            return FloatValue.of((float) Math.floor(fv.value()));
        }
        double d = toDouble(seq);
        return DoubleValue.of(Math.floor(d));
    }

    public static Sequence ceiling(Sequence seq) {
        if (seq == null || seq.isEmpty()) return NumericOperations.isBackwardsCompatible() ? DoubleValue.NaN : Sequence.empty();
        Item head = seq.head();
        if (head instanceof IntegerItem) return head;
        if (head instanceof DecimalValue dv) {
            return DecimalValue.of(dv.asBigDecimal().setScale(0, java.math.RoundingMode.CEILING));
        }
        if (head instanceof FloatValue fv) {
            return FloatValue.of((float) Math.ceil(fv.value()));
        }
        double d = toDouble(seq);
        return DoubleValue.of(Math.ceil(d));
    }

    public static Sequence avg(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return Sequence.empty();
        }
        Item first = atom.head();
        if (first instanceof DurationValue dvFirst) {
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
                    throw new XsltTypeError("FORG0006", "Cannot average mixed or invalid duration types in fn:avg");
                }
            }
            if (count == 0) return Sequence.empty();
            if (isYM) return DurationValue.ofMonths((int) Math.round((double) totalM / count));
            return DurationValue.ofSeconds(totalS / count);
        }
        AtomicItem acc;
        if (first instanceof UntypedAtomic ua) {
            try {
                acc = DoubleValue.of(Double.parseDouble(ua.stringValue().trim()));
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double in fn:avg: " + ua.stringValue());
            }
        } else if (first instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
            acc = ai;
        } else {
            throw new XsltTypeError("FORG0006", "Cannot average non-numeric item: " + first);
        }

        int count = atom.size();
        for (int i = 1; i < count; i++) {
            Item item = atom.itemAt(i);
            AtomicItem next;
            if (item instanceof UntypedAtomic ua) {
                try {
                    next = DoubleValue.of(Double.parseDouble(ua.stringValue().trim()));
                } catch (NumberFormatException e) {
                    throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double in fn:avg: " + ua.stringValue());
                }
            } else if (item instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
                next = ai;
            } else {
                throw new XsltTypeError("FORG0006", "Cannot average non-numeric item: " + item);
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
            throw new XsltDynamicError("FORG0006", "Cannot compare duration values with fn:min/fn:max: " + d1.durationType() + " and " + d2.durationType());
        }
        return collation.compare(i1.stringValue(), i2.stringValue());
    }

    public static Sequence min(Sequence seq, Sequence collationSeq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) return Sequence.empty();
        Item minItem = atom.head();
        Collation collation = resolveCollation(collationSeq);
        for (int i = 1; i < atom.size(); i++) {
            Item item = atom.itemAt(i);
            if (isNumeric(minItem) && isNumeric(item)) {
                if (minItem instanceof AtomicItem a1 && item instanceof AtomicItem a2) {
                    double d1 = NumericOperations.toPrecisionDouble(a1);
                    double d2 = NumericOperations.toPrecisionDouble(a2);
                    if (Double.isNaN(d1) || Double.isNaN(d2)) {
                        return DoubleValue.NaN;
                    }
                    if (NumericOperations.compare(a2, a1) < 0) {
                        minItem = item;
                    }
                }
            } else {
                if (compareAtomicItems(item, minItem, collation) < 0) {
                    minItem = item;
                }
            }
        }
        return Sequence.of(minItem);
    }

    public static Sequence max(Sequence seq) {
        return max(seq, null);
    }

    public static Sequence max(Sequence seq, Sequence collationSeq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) return Sequence.empty();
        Item maxItem = atom.head();
        Collation collation = resolveCollation(collationSeq);
        for (int i = 1; i < atom.size(); i++) {
            Item item = atom.itemAt(i);
            if (isNumeric(maxItem) && isNumeric(item)) {
                if (maxItem instanceof AtomicItem a1 && item instanceof AtomicItem a2) {
                    double d1 = NumericOperations.toPrecisionDouble(a1);
                    double d2 = NumericOperations.toPrecisionDouble(a2);
                    if (Double.isNaN(d1) || Double.isNaN(d2)) {
                        return DoubleValue.NaN;
                    }
                    if (NumericOperations.compare(a2, a1) > 0) {
                        maxItem = item;
                    }
                }
            } else {
                if (compareAtomicItems(item, maxItem, collation) > 0) {
                    maxItem = item;
                }
            }
        }
        return Sequence.of(maxItem);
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
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return zero != null ? zero : IntegerValue.ZERO;
        }
        Item first = atom.head();
        if (first instanceof DurationValue dvFirst) {
            boolean isYM = dvFirst.durationType() == AtomicType.YEAR_MONTH_DURATION;
            int totalM = 0;
            double totalS = 0.0;
            for (int i = 0; i < atom.size(); i++) {
                Item item = atom.itemAt(i);
                if (item instanceof DurationValue dv && dv.durationType() == dvFirst.durationType()) {
                    if (isYM) totalM += dv.totalMonths();
                    else totalS += dv.totalSeconds();
                } else {
                    throw new XsltTypeError("FORG0006", "Cannot sum mixed or invalid duration types in fn:sum");
                }
            }
            if (isYM) return DurationValue.ofMonths(totalM);
            return DurationValue.ofSeconds(totalS);
        }
        AtomicItem acc;
        if (first instanceof UntypedAtomic ua) {
            try {
                acc = DoubleValue.of(Double.parseDouble(ua.stringValue().trim()));
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double in fn:sum: " + ua.stringValue());
            }
        } else if (first instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
            acc = ai;
        } else {
            throw new XsltTypeError("FORG0006", "Invalid item type in fn:sum: " + first);
        }

        for (int i = 1; i < atom.size(); i++) {
            Item item = atom.itemAt(i);
            AtomicItem next;
            if (item instanceof UntypedAtomic ua) {
                try {
                    next = DoubleValue.of(Double.parseDouble(ua.stringValue().trim()));
                } catch (NumberFormatException e) {
                    throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double in fn:sum: " + ua.stringValue());
                }
            } else if (item instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
                next = ai;
            } else {
                throw new XsltTypeError("FORG0006", "Invalid item type in fn:sum: " + item);
            }
            acc = NumericOperations.add(acc, next);
        }
        return acc;
    }

    public static Sequence formatNumber(Sequence value, Sequence picture, Sequence formatName) {
        DecimalFormatSymbolsDefinition symbols = DecimalFormatSymbolsDefinition.DEFAULT;
        Controller c = Controller.current();
        DecimalFormatResolver resolver = c != null ? c.getDecimalFormatResolver() : null;
        if (formatName != null && !formatName.isEmpty()) {
            String name = formatName.head().stringValue().trim();
            symbols = resolver != null ? resolver.resolve(name) : null;
            if (symbols == null) {
                throw new XsltDynamicError("FODF1280", "Decimal format not declared: " + name);
            }
        } else {
            if (resolver != null) {
                DecimalFormatSymbolsDefinition resolved = resolver.resolve(null);
                if (resolved != null) {
                    symbols = resolved;
                }
            }
        }

        if (picture == null || picture.isEmpty()) {
            throw new XsltDynamicError("FODF1310", "Empty decimal format picture");
        }
        String pic = picture.head().stringValue();

        if (value == null || value.isEmpty()) {
            return StringValue.of(symbols.nan());
        }

        Item item = value.head();
        if (item instanceof DoubleValue dv) {
            double d = dv.value();
            if (Double.isNaN(d)) return StringValue.of(symbols.nan());
            if (Double.isInfinite(d)) return StringValue.of(XsltDecimalFormatter.formatInfinite(d, pic, symbols));
            return StringValue.of(XsltDecimalFormatter.format(d, pic, symbols));
        } else if (item instanceof FloatValue fv) {
            float f = fv.value();
            if (Float.isNaN(f)) return StringValue.of(symbols.nan());
            if (Float.isInfinite(f)) return StringValue.of(XsltDecimalFormatter.formatInfinite(f, pic, symbols));
            return StringValue.of(XsltDecimalFormatter.format(f, pic, symbols));
        } else if (item instanceof DecimalValue dec) {
            return StringValue.of(XsltDecimalFormatter.format(dec.value(), pic, symbols));
        } else if (item instanceof IntegerItem iv) {
            return StringValue.of(XsltDecimalFormatter.format(new java.math.BigDecimal(iv.asBigInteger()), pic, symbols));
        } else {
            try {
                String str = item.stringValue().trim();
                java.math.BigDecimal bd = new java.math.BigDecimal(str);
                return StringValue.of(XsltDecimalFormatter.format(bd, pic, symbols));
            } catch (Exception e) {
                return StringValue.of(symbols.nan());
            }
        }
    }


}
