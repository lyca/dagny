package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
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
        if (sequence == null || sequence.isEmpty()) {
            return false;
        }

        Item head = sequence.head();
        if (head instanceof XdmNode) {
            return true;
        }

        if (sequence.size() > 1) {
            throw new XdmException("FORG0006", "Effective boolean value is not defined for a sequence of more than one item starting with an atomic value");
        }

        if (head instanceof BooleanValue bv) {
            return bv.asBoolean();
        }

        if (head instanceof StringValue || head instanceof UntypedAtomic || head instanceof AnyUriValue) {
            return !head.stringValue().isEmpty();
        }

        if (head instanceof AtomicItem atomic) {
            AtomicType type = atomic.atomicType();
            if (type == AtomicType.INTEGER || type == AtomicType.DOUBLE || type == AtomicType.FLOAT || type == AtomicType.DECIMAL) {
                double val = atomic.asDouble();
                return !Double.isNaN(val) && val != 0.0;
            }
        }

        throw new XdmException("FORG0006", "Effective boolean value is not defined for " + head.getClass().getSimpleName());
    }

    /**
     * Atomizes a sequence according to W3C XPath 3.1 (fn:data).
     */
    public static Sequence atomize(Sequence sequence) {
        if (sequence == null || sequence.isEmpty()) {
            return Sequence.empty();
        }

        if (sequence instanceof NodeSequence nodeSeq) {
            return nodeSeq.atomize();
        }

        if (sequence instanceof RangeSequence range) {
            return range;
        }

        if (sequence instanceof CompositeSequence comp) {
            boolean allAtomic = true;
            for (Sequence s : comp.sequences()) {
                if (!(s instanceof AtomicItem || s instanceof RangeSequence)) {
                    allAtomic = false;
                    break;
                }
            }
            if (allAtomic) {
                return comp;
            }
        }

        if (sequence instanceof ArrayItem arrayItem) {
            return atomize(arrayItem.flatten());
        }

        if (sequence instanceof FunctionItem) {
            throw new XsltTypeError("FOTY0013", "FOTY0013: Cannot atomize a function item");
        }

        if (sequence instanceof AtomicItem atomic) {
            return atomic;
        }

        if (sequence instanceof XdmNode node) {
            byte kind = node.nodeKind();
            if (kind == de.lyca.dagny.runtime.nodestore.NodeKind.COMMENT || kind == de.lyca.dagny.runtime.nodestore.NodeKind.PROCESSING_INSTRUCTION || kind == de.lyca.dagny.runtime.nodestore.NodeKind.NAMESPACE) {
                return StringValue.of(node.stringValue());
            }
            return UntypedAtomic.of(node.stringValue());
        }

        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = sequence.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof AtomicItem atomic) {
                builder.add(atomic);
            } else if (item instanceof XdmNode node) {
                byte kind = node.nodeKind();
                if (kind == de.lyca.dagny.runtime.nodestore.NodeKind.COMMENT || kind == de.lyca.dagny.runtime.nodestore.NodeKind.PROCESSING_INSTRUCTION || kind == de.lyca.dagny.runtime.nodestore.NodeKind.NAMESPACE) {
                    builder.add(StringValue.of(node.stringValue()));
                } else {
                    builder.add(UntypedAtomic.of(node.stringValue()));
                }
            } else if (item instanceof ArrayItem arrayItem) {
                Sequence atomizedInner = atomize(arrayItem.flatten());
                SequenceIterator ait = atomizedInner.iterate();
                while (ait.hasNext()) {
                    builder.add(ait.next());
                }
            } else if (item instanceof FunctionItem) {
                throw new XsltTypeError("FOTY0013", "FOTY0013: Cannot atomize a function item");
            } else {
                throw new XdmException("FOTY0012", "Cannot atomize item: " + item.getClass().getSimpleName());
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
        if (item.atomicType() == targetType) {
            return item;
        }

        String str = item.stringValue().trim();

        try {
            return switch (targetType) {
                case STRING -> StringValue.of(item.stringValue());
                case UNTYPED_ATOMIC -> UntypedAtomic.of(item.stringValue());
                case BOOLEAN -> {
                    if ("true".equals(str) || "1".equals(str)) {
                        yield BooleanValue.TRUE;
                    } else if ("false".equals(str) || "0".equals(str)) {
                        yield BooleanValue.FALSE;
                    }
                    throw new XdmException("FORG0001", "Invalid boolean literal: " + str);
                }
                case INTEGER -> {
                    if (item.atomicType() == AtomicType.BOOLEAN) {
                        yield item.asBoolean() ? IntegerValue.ONE : IntegerValue.ZERO;
                    }
                    if (item instanceof DoubleValue || item instanceof FloatValue) {
                        double d = item.asDouble();
                        if (Double.isNaN(d) || Double.isInfinite(d)) {
                            throw new XdmException("FOCA0002", "Cannot cast NaN or Infinity to integer");
                        }
                        if (d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) {
                            yield IntegerValue.of((long) d);
                        }
                        yield NumericOperations.toIntegerItem(new BigDecimal(d).toBigInteger());
                    }
                    if (item instanceof DecimalValue dv) {
                        yield NumericOperations.toIntegerItem(dv.asBigDecimal().toBigInteger());
                    }
                    try {
                        yield IntegerItem.of(str);
                    } catch (NumberFormatException e) {
                        throw new XdmException("FORG0001", "Cannot cast to integer: " + str);
                    }
                }
                case DOUBLE -> {
                    if (item.atomicType() == AtomicType.BOOLEAN) {
                        yield item.asBoolean() ? DoubleValue.of(1.0) : DoubleValue.ZERO;
                    }
                    if ("INF".equals(str)) yield DoubleValue.of(Double.POSITIVE_INFINITY);
                    if ("-INF".equals(str)) yield DoubleValue.of(Double.NEGATIVE_INFINITY);
                    if ("NaN".equals(str)) yield DoubleValue.NaN;
                    try {
                        yield DoubleValue.of(Double.parseDouble(str));
                    } catch (NumberFormatException e) {
                        throw new XdmException("FORG0001", "Cannot cast to double: " + str);
                    }
                }
                case FLOAT -> {
                    if (item.atomicType() == AtomicType.BOOLEAN) {
                        yield item.asBoolean() ? FloatValue.of(1.0f) : FloatValue.ZERO;
                    }
                    if ("INF".equals(str)) yield FloatValue.of(Float.POSITIVE_INFINITY);
                    if ("-INF".equals(str)) yield FloatValue.of(Float.NEGATIVE_INFINITY);
                    if ("NaN".equals(str)) yield FloatValue.NaN;
                    try {
                        yield FloatValue.of(Float.parseFloat(str));
                    } catch (NumberFormatException e) {
                        throw new XdmException("FORG0001", "Cannot cast to float: " + str);
                    }
                }
                case DECIMAL -> {
                    if (item.atomicType() == AtomicType.BOOLEAN) {
                        yield item.asBoolean() ? DecimalValue.ONE : DecimalValue.ZERO;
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
                    yield DateValue.of(str);
                }
                case DATE_TIME -> {
                    if (item instanceof DateValue dv) {
                        yield DateTimeValue.of(dv.asLocalDate().atStartOfDay(), dv.offset());
                    }
                    if (item instanceof DateTimeValue dtv) {
                        yield dtv;
                    }
                    yield DateTimeValue.of(str);
                }
                case TIME -> {
                    if (item instanceof DateTimeValue dtv) {
                        yield TimeValue.of(dtv.asLocalDateTime().toLocalTime(), dtv.offset());
                    }
                    if (item instanceof TimeValue tv) {
                        yield tv;
                    }
                    yield TimeValue.of(str);
                }
                case ANY_URI -> AnyUriValue.of(str);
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
                case QNAME -> QNameValue.of(str);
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
