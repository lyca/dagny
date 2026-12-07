// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import java.math.BigDecimal;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Implements W3C XPath 3.1 coercion rules: Effective Boolean Value (EBV), Atomization, and Type Casting.
 */
public final class XdmCoercion {

    private static final Pattern DOUBLE_LEXICAL_PATTERN =
            Pattern.compile("^[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d+)?$");

    private XdmCoercion() {}

    /**
     * Calculates the Effective Boolean Value (EBV) of a sequence according to W3C XPath 3.1 Section 2.4.3.
     */
    public static boolean effectiveBooleanValue(Sequence sequence) {
        return switch (sequence) {
            case null -> false;
            case EmptySequence _ -> false;
            case ErrorSequence es -> throw es.error();
            case AbstractVariableSequence avs ->
                    throw new XsltDynamicError("XTDE3052", "Cannot evaluate abstract variable: " + avs.name());
            case NodeSequence ns -> !ns.isEmpty();
            case ArraySequence _, CompositeSequence _, RangeSequence _ -> {
                if (sequence.isEmpty()) {
                    yield false;
                }
                Item head = sequence.head();
                if (head instanceof XdmNode) {
                    yield true;
                }
                if (sequence.size() > 1) {
                    throw new XdmException("FORG0006",
                            "Effective boolean value is not defined for a sequence of more than one item starting with an atomic value");
                }
                yield itemEffectiveBooleanValue(head);
            }
            case Item item -> itemEffectiveBooleanValue(item);
        };
    }

    private static boolean itemEffectiveBooleanValue(Item item) {
        return switch (item) {
            case XdmNode _ -> true;
            case AtomicItem atomic -> switch (atomic) {
                case BooleanValue bv -> bv.asBoolean();
                case StringValue sv -> !sv.stringValue().isEmpty();
                case UntypedAtomic ua -> !ua.value().isEmpty();
                case AnyUriValue au -> !au.value().isEmpty();
                case NumericItem numeric -> switch (numeric) {
                    case IntegerValue iv -> iv.value() != 0L;
                    case BigIntegerValue bv -> bv.value().signum() != 0;
                    case DecimalValue dv -> dv.value().signum() != 0;
                    case FloatValue fv -> {
                        float f = fv.value();
                        yield !Float.isNaN(f) && f != 0.0f;
                    }
                    case DoubleValue dv -> {
                        double d = dv.value();
                        yield !Double.isNaN(d) && d != 0.0;
                    }
                };
                case DoeStringValue _, QNameValue _, DateTimeValue _, DateValue _, DurationValue _,
                        TimeValue _, BinaryValue _, GregorianValue _ ->
                        throw new XdmException("FORG0006",
                                "Effective boolean value is not defined for " + atomic.getClass().getSimpleName());
            };
            case FunctionItem _ -> throw new XdmException("FORG0006",
                    "Effective boolean value is not defined for " + item.getClass().getSimpleName());
        };
    }

    /**
     * Atomizes a sequence according to W3C XPath 3.1 (fn:data).
     */
    public static Sequence atomize(Sequence sequence) {
        return switch (sequence) {
            case null -> Sequence.empty();
            case EmptySequence _ -> Sequence.empty();
            case ErrorSequence es -> throw es.error();
            case AbstractVariableSequence avs ->
                    throw new XsltDynamicError("XTDE3052", "Cannot evaluate abstract variable: " + avs.name());
            case NodeSequence nodeSeq -> nodeSeq.atomize();
            case RangeSequence range -> range;
            case AtomicItem atomic -> atomic;
            case XdmNode node -> atomizeNode(node);
            case ArrayItem arrayItem -> atomize(arrayItem.flatten());
            case FunctionItem _ -> throw new XsltTypeError("FOTY0013", "FOTY0013: Cannot atomize a function item");
            case CompositeSequence comp -> {
                boolean allAtomic = true;
                for (Sequence s : comp.sequences()) {
                    if (!(s instanceof AtomicItem || s instanceof RangeSequence)) {
                        allAtomic = false;
                        break;
                    }
                }
                yield allAtomic ? comp : atomizeMultiItem(comp);
            }
            case ArraySequence seq -> atomizeMultiItem(seq);
        };
    }

    private static AtomicItem atomizeNode(XdmNode node) {
        byte kind = node.nodeKind();
        if (kind == NodeKind.COMMENT || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
            return StringValue.of(node.stringValue());
        }
        return UntypedAtomic.of(node.stringValue());
    }

    private static Sequence atomizeMultiItem(Sequence sequence) {
        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = sequence.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            switch (item) {
                case AtomicItem atomic -> builder.add(atomic);
                case XdmNode node -> builder.add(atomizeNode(node));
                case ArrayItem arrayItem -> {
                    Sequence atomizedInner = atomize(arrayItem.flatten());
                    SequenceIterator ait = atomizedInner.iterate();
                    while (ait.hasNext()) {
                        builder.add(ait.next());
                    }
                }
                case FunctionItem _ -> throw new XsltTypeError("FOTY0013", "FOTY0013: Cannot atomize a function item");
            }
        }
        return builder.build();
    }

    /**
     * Casts an atomic item to the built-in union type {@code xs:numeric}.
     * Per W3C XPath 3.1 F&O Section 19.2: values already belonging to a member type
     * ({@code xs:decimal}/{@code xs:integer}, {@code xs:float}, {@code xs:double}) are
     * returned unchanged preserving their dynamic type; other castable values are converted
     * to the first member type ({@code xs:double}).
     */
    public static AtomicItem castToNumeric(AtomicItem item) {
        if (item instanceof NumericItem) {
            return item;
        }
        AtomicType sourceType = item.atomicType();
        if (sourceType == AtomicType.BOOLEAN) {
            return item.asBoolean() ? DoubleValue.of(1.0) : DoubleValue.ZERO;
        }
        if (sourceType == AtomicType.STRING || sourceType == AtomicType.UNTYPED_ATOMIC) {
            String str = item.stringValue().trim();
            if ("INF".equals(str)) return DoubleValue.of(Double.POSITIVE_INFINITY);
            if ("-INF".equals(str)) return DoubleValue.of(Double.NEGATIVE_INFINITY);
            if ("NaN".equals(str)) return DoubleValue.NaN;
            if (!DOUBLE_LEXICAL_PATTERN.matcher(str).matches()) {
                throw new XdmException("FORG0001", "Cannot cast '" + str + "' to xs:numeric");
            }
            try {
                return DoubleValue.of(Double.parseDouble(str));
            } catch (NumberFormatException e) {
                throw new XdmException("FORG0001", "Cannot cast '" + str + "' to xs:numeric", e);
            }
        }
        throw new XdmException("XPTY0004", "Cannot cast " + sourceType + " to xs:numeric");
    }

    /**
     * Casts an atomic item to a target atomic type according to the XPath 3.1 casting table.
     */
    public static AtomicItem castAs(AtomicItem item, AtomicType targetType) {
        if (item.atomicType() == targetType && item.schemaTypeName() == null) {
            return item;
        }

        AtomicType sourceType = item.atomicType();
        String str = XsCastHelper.trimXmlWhitespace(item.stringValue());

        try {
            return switch (targetType) {
                case STRING -> StringValue.of(item.stringValue());
                case UNTYPED_ATOMIC -> UntypedAtomic.of(item.stringValue());
                case BOOLEAN -> {
                    if (item instanceof IntegerItem ii) {
                        yield BooleanValue.of(ii.asBigInteger().signum() != 0);
                    }
                    if (item instanceof DecimalValue dv) {
                        yield BooleanValue.of(dv.asBigDecimal().signum() != 0);
                    }
                    if (item instanceof FloatValue fv) {
                        float f = fv.value();
                        yield BooleanValue.of(!Float.isNaN(f) && f != 0.0f);
                    }
                    if (item instanceof DoubleValue dv) {
                        double d = dv.value();
                        yield BooleanValue.of(!Double.isNaN(d) && d != 0.0);
                    }
                    if (!XsCastHelper.isStringCompatible(sourceType)) {
                        throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:boolean");
                    }
                    if ("true".equals(str) || "1".equals(str)) {
                        yield BooleanValue.TRUE;
                    } else if ("false".equals(str) || "0".equals(str)) {
                        yield BooleanValue.FALSE;
                    }
                    throw new XdmException("FORG0001", "Invalid boolean literal: " + str);
                }
                case INTEGER -> {
                    if (sourceType == AtomicType.BOOLEAN) {
                        yield item.asBoolean() ? IntegerValue.ONE : IntegerValue.ZERO;
                    }
                    if (item instanceof IntegerItem ii) {
                        if (ii.schemaTypeName() == null) {
                            yield ii;
                        }
                        yield ii instanceof BigIntegerValue bv
                                ? BigIntegerValue.of(bv.asBigInteger())
                                : IntegerValue.of(ii.asLong());
                    }
                    if (item instanceof DoubleValue || item instanceof FloatValue) {
                        double d = item.asDouble();
                        if (Double.isNaN(d) || Double.isInfinite(d)) {
                            throw new XdmException("FOCA0002", "Cannot cast NaN or Infinity to integer");
                        }
                        if (d >= -9223372036854775808.0 && d < 9223372036854775808.0) {
                            yield IntegerValue.of((long) d);
                        }
                        yield NumericOperations.toIntegerItem(new BigDecimal(d).toBigInteger());
                    }
                    if (item instanceof DecimalValue dv) {
                        yield NumericOperations.toIntegerItem(dv.asBigDecimal().toBigInteger());
                    }
                    if (!XsCastHelper.isStringCompatible(sourceType)) {
                        throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:integer");
                    }
                    if (!XsCastHelper.isValidIntegerLexical(str)) {
                        throw new XdmException("FORG0001", "Cannot cast to integer: " + str);
                    }
                    try {
                        yield IntegerItem.of(str);
                    } catch (NumberFormatException e) {
                        throw new XdmException("FORG0001", "Cannot cast to integer: " + str);
                    }
                }
                case DOUBLE -> {
                    if (sourceType == AtomicType.BOOLEAN) {
                        yield item.asBoolean() ? DoubleValue.of(1.0) : DoubleValue.ZERO;
                    }
                    if (item instanceof NumericItem ni) {
                        yield DoubleValue.of(ni.asDouble());
                    }
                    if (!XsCastHelper.isStringCompatible(sourceType)) {
                        throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:double");
                    }
                    if ("INF".equals(str) || "+INF".equals(str)) yield DoubleValue.of(Double.POSITIVE_INFINITY);
                    if ("-INF".equals(str)) yield DoubleValue.of(Double.NEGATIVE_INFINITY);
                    if ("NaN".equals(str)) yield DoubleValue.NaN;
                    if (!XsCastHelper.isValidFloatDoubleLexical(str)) {
                        throw new XdmException("FORG0001", "Cannot cast to double: " + str);
                    }
                    try {
                        yield DoubleValue.of(Double.parseDouble(str));
                    } catch (NumberFormatException e) {
                        throw new XdmException("FORG0001", "Cannot cast to double: " + str);
                    }
                }
                case FLOAT -> {
                    if (sourceType == AtomicType.BOOLEAN) {
                        yield item.asBoolean() ? FloatValue.of(1.0f) : FloatValue.ZERO;
                    }
                    if (item instanceof NumericItem ni) {
                        yield FloatValue.of(ni.asFloat());
                    }
                    if (!XsCastHelper.isStringCompatible(sourceType)) {
                        throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:float");
                    }
                    if ("INF".equals(str) || "+INF".equals(str)) yield FloatValue.of(Float.POSITIVE_INFINITY);
                    if ("-INF".equals(str)) yield FloatValue.of(Float.NEGATIVE_INFINITY);
                    if ("NaN".equals(str)) yield FloatValue.NaN;
                    if (!XsCastHelper.isValidFloatDoubleLexical(str)) {
                        throw new XdmException("FORG0001", "Cannot cast to float: " + str);
                    }
                    try {
                        yield FloatValue.of(Float.parseFloat(str));
                    } catch (NumberFormatException e) {
                        throw new XdmException("FORG0001", "Cannot cast to float: " + str);
                    }
                }
                case DECIMAL -> {
                    if (sourceType == AtomicType.BOOLEAN) {
                        yield item.asBoolean() ? DecimalValue.ONE : DecimalValue.ZERO;
                    }
                    if (item instanceof IntegerItem ii) {
                        yield DecimalValue.of(ii.asBigDecimal());
                    }
                    if (item instanceof DecimalValue dv) {
                        yield dv;
                    }
                    if (item instanceof FloatValue fv) {
                        float f = fv.value();
                        if (Float.isNaN(f) || Float.isInfinite(f)) {
                            throw new XdmException("FOCA0002", "Cannot cast NaN or Infinity to xs:decimal");
                        }
                        yield f == 0.0f ? DecimalValue.ZERO : DecimalValue.of(new BigDecimal((double) f));
                    }
                    if (item instanceof DoubleValue dv) {
                        double d = dv.value();
                        if (Double.isNaN(d) || Double.isInfinite(d)) {
                            throw new XdmException("FOCA0002", "Cannot cast NaN or Infinity to xs:decimal");
                        }
                        yield d == 0.0 ? DecimalValue.ZERO : DecimalValue.of(new BigDecimal(d));
                    }
                    if (!XsCastHelper.isStringCompatible(sourceType)) {
                        throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:decimal");
                    }
                    if (!XsCastHelper.isValidDecimalLexical(str)) {
                        throw new XdmException("FORG0001", "Cannot cast to decimal: " + str);
                    }
                    try {
                        yield DecimalValue.of(str);
                    } catch (Exception e) {
                        throw new XdmException("FORG0001", "Cannot cast to decimal: " + str);
                    }
                }
                case DATE -> {
                    if (item instanceof DateTimeValue dtv) {
                        yield DateValue.of(dtv.asLocalDateTime().toLocalDate(), dtv.offset());
                    }
                    if (item instanceof DateValue dv) {
                        yield dv;
                    }
                    if (XsCastHelper.isStringCompatible(sourceType)) {
                        yield DateValue.of(str);
                    }
                    throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:date");
                }
                case DATE_TIME -> {
                    if (item instanceof DateValue dv) {
                        yield DateTimeValue.of(dv.asLocalDate().atStartOfDay(), dv.offset());
                    }
                    if (item instanceof DateTimeValue dtv) {
                        yield dtv.schemaTypeName() == null ? dtv : new DateTimeValue(dtv.asLocalDateTime(), dtv.offset(), dtv.rawString(), null);
                    }
                    if (XsCastHelper.isStringCompatible(sourceType)) {
                        yield DateTimeValue.of(str);
                    }
                    throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:dateTime");
                }
                case TIME -> {
                    if (item instanceof DateTimeValue dtv) {
                        yield TimeValue.of(dtv.asLocalDateTime().toLocalTime(), dtv.offset());
                    }
                    if (item instanceof TimeValue tv) {
                        yield tv;
                    }
                    if (XsCastHelper.isStringCompatible(sourceType)) {
                        yield TimeValue.of(str);
                    }
                    throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:time");
                }
                case G_YEAR, G_YEAR_MONTH, G_MONTH, G_MONTH_DAY, G_DAY -> {
                    if (item instanceof DateValue dv) {
                        yield GregorianValue.fromDate(dv, targetType);
                    }
                    if (item instanceof DateTimeValue dtv) {
                        yield GregorianValue.fromDateTime(dtv, targetType);
                    }
                    if (XsCastHelper.isStringCompatible(sourceType)) {
                        yield GregorianValue.parse(str, targetType);
                    }
                    throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to " + targetType);
                }
                case HEX_BINARY -> {
                    if (item instanceof BinaryValue bv) {
                        yield bv.toHexBinary();
                    }
                    if (XsCastHelper.isStringCompatible(sourceType)) {
                        yield BinaryValue.parseHex(item.stringValue());
                    }
                    throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:hexBinary");
                }
                case BASE64_BINARY -> {
                    if (item instanceof BinaryValue bv) {
                        yield bv.toBase64Binary();
                    }
                    if (XsCastHelper.isStringCompatible(sourceType)) {
                        yield BinaryValue.parseBase64(item.stringValue());
                    }
                    throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:base64Binary");
                }
                case ANY_URI -> {
                    if (XsCastHelper.isStringCompatible(sourceType)) {
                        yield AnyUriValue.of(XsCastHelper.collapseXmlWhitespace(item.stringValue()));
                    }
                    throw new XsltTypeError("XPTY0004", "Cannot cast " + sourceType + " to xs:anyURI");
                }
                case DURATION -> {
                    if (item instanceof DurationValue dv) {
                        yield DurationValue.of(AtomicType.DURATION, dv.sign(), dv.years(), dv.months(), dv.days(), dv.hours(), dv.minutes(), dv.seconds());
                    }
                    if (item.atomicType() == AtomicType.STRING || item.atomicType() == AtomicType.UNTYPED_ATOMIC) {
                        yield DurationValue.parse(str, AtomicType.DURATION);
                    }
                    throw new XdmException("XPTY0004", "Cannot cast " + item.atomicType() + " to xs:duration");
                }
                case YEAR_MONTH_DURATION -> {
                    if (item instanceof DurationValue dv) {
                        yield DurationValue.of(AtomicType.YEAR_MONTH_DURATION, dv.sign(), dv.years(), dv.months(), 0, 0, 0, 0.0);
                    }
                    if (item.atomicType() == AtomicType.STRING || item.atomicType() == AtomicType.UNTYPED_ATOMIC) {
                        yield DurationValue.parse(str, AtomicType.YEAR_MONTH_DURATION);
                    }
                    throw new XdmException("XPTY0004", "Cannot cast " + item.atomicType() + " to xs:yearMonthDuration");
                }
                case DAY_TIME_DURATION -> {
                    if (item instanceof DurationValue dv) {
                        yield DurationValue.of(AtomicType.DAY_TIME_DURATION, dv.sign(), 0, 0, dv.days(), dv.hours(), dv.minutes(), dv.seconds());
                    }
                    if (item.atomicType() == AtomicType.STRING || item.atomicType() == AtomicType.UNTYPED_ATOMIC) {
                        yield DurationValue.parse(str, AtomicType.DAY_TIME_DURATION);
                    }
                    throw new XdmException("XPTY0004", "Cannot cast " + item.atomicType() + " to xs:dayTimeDuration");
                }
                case QNAME -> XsCastHelper.castAtomicItem(item, "QName", Map.of());
                default -> throw new XdmException("XPTY0004", "Unsupported target cast type: " + targetType);
            };
        } catch (XsltDynamicError e) {
            throw e;
        } catch (DateTimeParseException | IllegalArgumentException e) {
            if (targetType == AtomicType.DATE || targetType == AtomicType.DATE_TIME || targetType == AtomicType.DURATION
                    || targetType == AtomicType.YEAR_MONTH_DURATION || targetType == AtomicType.DAY_TIME_DURATION || targetType == AtomicType.TIME) {
                throw new XsltDynamicError("FORG0001", "Cannot cast '" + str + "' to " + targetType, e);
            }
            throw new XdmException("FORG0001", "Cannot cast '" + str + "' to " + targetType, e);
        }
    }
}
