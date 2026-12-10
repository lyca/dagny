// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.GregorianValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;

/**
 * Canonical XPath 3.1 / F&amp;O 3.1 key-equality semantics shared across
 * {@code fn:distinct-values}, {@code xsl:for-each-group}, and {@code xsl:key}.
 */
public final class XdmKeyEquality {

    private XdmKeyEquality() {}

    public static boolean itemsEqual(Item it1, Item it2, Collation collation, boolean nanEqualsNan) {
        if (it1 == null || it2 == null) {
            return false;
        }
        if (it1 instanceof AtomicItem a1 && it2 instanceof AtomicItem a2) {
            return atomicItemsEqual(a1, a2, collation, nanEqualsNan);
        }
        return it1 == it2;
    }

    public static boolean sequencesEqual(Sequence s1, Sequence s2, Collation collation, boolean nanEqualsNan) {
        if (s1 == null || s2 == null) {
            return false;
        }
        int size = s1.size();
        if (size != s2.size()) {
            return false;
        }
        for (int i = 0; i < size; i++) {
            if (!itemsEqual(s1.itemAt(i), s2.itemAt(i), collation, nanEqualsNan)) {
                return false;
            }
        }
        return true;
    }

    public static boolean atomicItemsEqual(AtomicItem a1, AtomicItem a2, Collation collation, boolean nanEqualsNan) {
        if (a1 == null || a2 == null) {
            return false;
        }
        if (a1 == a2) {
            return !(a1 instanceof NumericItem n && NumericOperations.isNaN(n)) || nanEqualsNan;
        }
        return switch (a1) {
            case NumericItem n1 -> {
                if (!(a2 instanceof NumericItem n2)) {
                    yield false;
                }
                boolean nan1 = NumericOperations.isNaN(n1);
                boolean nan2 = NumericOperations.isNaN(n2);
                if (nan1 || nan2) {
                    yield nanEqualsNan && nan1 && nan2;
                }
                yield NumericOperations.compare(n1, n2) == 0;
            }
            case StringValue _, UntypedAtomic _, AnyUriValue _, DoeStringValue _ -> {
                if (!TransformComparisonHelper.isStringCompatible(a2)) {
                    yield false;
                }
                String s1 = a1.stringValue();
                String s2 = a2.stringValue();
                yield collation != null ? collation.equals(s1, s2) : s1.equals(s2);
            }
            case BooleanValue bv1 -> a2 instanceof BooleanValue bv2 && bv1.asBoolean() == bv2.asBoolean();
            case DateTimeValue dt1 -> a2 instanceof DateTimeValue dt2
                    && TransformComparisonHelper.compareDateTime(dt1, dt2) == 0;
            case DateValue dv1 -> a2 instanceof DateValue dv2
                    && TransformComparisonHelper.compareDate(dv1, dv2) == 0;
            case TimeValue tv1 -> a2 instanceof TimeValue tv2
                    && TransformComparisonHelper.compareTime(tv1, tv2) == 0;
            case DurationValue dur1 -> a2 instanceof DurationValue dur2
                    && TransformComparisonHelper.compareDurationEqual(dur1, dur2);
            case GregorianValue g1 -> a2 instanceof GregorianValue g2
                    && TransformComparisonHelper.compareGregorianEqual(g1, g2);
            case BinaryValue b1 -> a2 instanceof BinaryValue b2
                    && b1.atomicType() == b2.atomicType()
                    && b1.compareBytesUnsigned(b2) == 0;
            case QNameValue qn1 -> a2 instanceof QNameValue qn2 && qn1.equals(qn2);
        };
    }
}
