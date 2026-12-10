// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.CodepointCollation;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.GregorianValue;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

/**
 * Canonical total-order comparator for XDM atomic values used by
 * {@code xsl:sort}, {@code xsl:for-each-group} sorting, and {@code xsl:merge}.
 */
public final class XdmOrderComparator {

    private XdmOrderComparator() {}

    public static int compareOrder(AtomicItem a1, AtomicItem a2, Collation collation, String incompatibleErrorCode) {
        return compareOrder(a1, a2, collation, incompatibleErrorCode, false);
    }

    public static int compareOrder(
            AtomicItem a1,
            AtomicItem a2,
            Collation collation,
            String incompatibleErrorCode,
            boolean promoteUntyped
    ) {
        if (promoteUntyped) {
            if (a1 instanceof UntypedAtomic ua1 && !(a2 instanceof UntypedAtomic) && !isStringCompatible(a2)) {
                a1 = promoteUntyped(ua1, a2, incompatibleErrorCode);
            } else if (a2 instanceof UntypedAtomic ua2 && !(a1 instanceof UntypedAtomic) && !isStringCompatible(a1)) {
                a2 = promoteUntyped(ua2, a1, incompatibleErrorCode);
            }
        }

        Collation effCollation = collation != null ? collation : CodepointCollation.INSTANCE;

        return switch (a1) {
            case NumericItem n1 -> {
                if (!(a2 instanceof NumericItem n2)) {
                    throw incompatible(a1, a2, incompatibleErrorCode);
                }
                boolean nan1 = NumericOperations.isNaN(n1);
                boolean nan2 = NumericOperations.isNaN(n2);
                if (nan1 && nan2) yield 0;
                if (nan1) yield -1;
                if (nan2) yield 1;
                yield NumericOperations.compare(n1, n2);
            }
            case StringValue _, UntypedAtomic _, AnyUriValue _, DoeStringValue _ -> {
                if (!isStringCompatible(a2)) {
                    throw incompatible(a1, a2, incompatibleErrorCode);
                }
                yield effCollation.compare(a1.stringValue(), a2.stringValue());
            }
            case DateTimeValue dt1 -> {
                if (!(a2 instanceof DateTimeValue dt2)) {
                    throw incompatible(a1, a2, incompatibleErrorCode);
                }
                yield TransformComparisonHelper.compareDateTime(dt1, dt2);
            }
            case DateValue d1 -> {
                if (!(a2 instanceof DateValue d2)) {
                    throw incompatible(a1, a2, incompatibleErrorCode);
                }
                yield TransformComparisonHelper.compareDate(d1, d2);
            }
            case TimeValue t1 -> {
                if (!(a2 instanceof TimeValue t2)) {
                    throw incompatible(a1, a2, incompatibleErrorCode);
                }
                yield TransformComparisonHelper.compareTime(t1, t2);
            }
            case DurationValue dur1 -> {
                if (!(a2 instanceof DurationValue dur2)) {
                    throw incompatible(a1, a2, incompatibleErrorCode);
                }
                yield compareDurations(dur1, dur2, incompatibleErrorCode);
            }
            case BooleanValue b1 -> {
                if (!(a2 instanceof BooleanValue b2)) {
                    throw incompatible(a1, a2, incompatibleErrorCode);
                }
                yield Boolean.compare(b1.asBoolean(), b2.asBoolean());
            }
            case BinaryValue bin1 -> {
                if (!(a2 instanceof BinaryValue bin2) || bin1.atomicType() != bin2.atomicType()) {
                    throw incompatible(a1, a2, incompatibleErrorCode);
                }
                yield bin1.compareBytesUnsigned(bin2);
            }
            case QNameValue _, GregorianValue _ ->
                    throw createError(incompatibleErrorCode,
                            "Type " + a1.atomicType() + " does not define an ordering", null);
        };
    }

    private static boolean isStringCompatible(AtomicItem item) {
        return item instanceof StringValue
                || item instanceof UntypedAtomic
                || item instanceof AnyUriValue
                || item instanceof DoeStringValue;
    }

    private static AtomicItem promoteUntyped(UntypedAtomic ua, AtomicItem target, String errorCode) {
        try {
            return switch (target) {
                case NumericItem _ -> XdmCoercion.castAs(ua, AtomicType.DOUBLE);
                case BooleanValue _ -> XdmCoercion.castAs(ua, AtomicType.BOOLEAN);
                case DateTimeValue _ -> DateTimeValue.of(ua.stringValue());
                case DateValue _ -> DateValue.of(ua.stringValue());
                case TimeValue _ -> TimeValue.of(ua.stringValue());
                case DurationValue dv -> DurationValue.parse(ua.stringValue(), dv.durationType());
                case BinaryValue bv -> XdmCoercion.castAs(ua, bv.atomicType());
                case QNameValue _, GregorianValue _ ->
                        throw incompatible(ua, target, errorCode);
                case StringValue _, UntypedAtomic _, AnyUriValue _, DoeStringValue _ -> ua;
            };
        } catch (XPathException e) {
            if (errorCode.equals(e.getErrorCode())) {
                throw e;
            }
            throw createError(errorCode,
                    "Cannot promote xs:untypedAtomic '" + ua.stringValue() + "' to " + target.atomicType(), e);
        } catch (RuntimeException e) {
            throw createError(errorCode,
                    "Cannot promote xs:untypedAtomic '" + ua.stringValue() + "' to " + target.atomicType(), e);
        }
    }

    private static int compareDurations(DurationValue d1, DurationValue d2, String errorCode) {
        if (d1.durationType() == AtomicType.YEAR_MONTH_DURATION && d2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
            return Long.compare(d1.totalMonthsLong(), d2.totalMonthsLong());
        }
        if (d1.durationType() == AtomicType.DAY_TIME_DURATION && d2.durationType() == AtomicType.DAY_TIME_DURATION) {
            return d1.totalSecondsBigDecimal().compareTo(d2.totalSecondsBigDecimal());
        }
        throw createError(errorCode,
                "Cannot compare duration types: " + d1.durationType() + " vs " + d2.durationType(), null);
    }

    private static XPathException incompatible(AtomicItem a1, AtomicItem a2, String errorCode) {
        return createError(errorCode,
                "Incomparable key types: " + a1.atomicType() + " vs " + a2.atomicType(), null);
    }

    private static XPathException createError(String code, String msg, Throwable cause) {
        if (code != null && (code.startsWith("XTTE") || code.startsWith("XPTY"))) {
            return cause != null ? new TypeError(code, msg, cause) : new TypeError(code, msg);
        }
        return cause != null ? new DynamicError(code, msg, cause) : new DynamicError(code, msg);
    }
}
