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
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.GregorianValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.function.Supplier;

/**
 * Canonical XPath 3.1 / F&amp;O 3.1 hashing consistent with {@link XdmKeyEquality}.
 */
public final class XdmKeyHashing {

    private static final LocalDate EPOCH_DATE = LocalDate.of(1972, 1, 1);

    private XdmKeyHashing() {}

    public static int sequenceHash(Sequence seq, Collation collation, Supplier<ZoneOffset> implicitTz, boolean useFloat) {
        int size = seq.size();
        int h = size;
        for (int i = 0; i < size; i++) {
            h = 31 * h + itemHash(seq.itemAt(i), collation, implicitTz, useFloat);
        }
        return h;
    }

    public static int itemHash(Item item, Collation collation, Supplier<ZoneOffset> implicitTz, boolean useFloat) {
        if (!(item instanceof AtomicItem a)) return System.identityHashCode(item);
        return switch (a) {
            case NumericItem n -> mix(1, numericHash(n, useFloat));
            case StringValue _, UntypedAtomic _, AnyUriValue _, DoeStringValue _ -> mix(2, stringHash(a.stringValue(), collation));
            case BooleanValue bv -> mix(3, Boolean.hashCode(bv.asBoolean()));
            case DateTimeValue dt -> mix(4, dt.asLocalDateTime().atOffset(effectiveOffset(dt.offset(), implicitTz)).toInstant().hashCode());
            case DateValue dv -> mix(5, dv.asLocalDate().atStartOfDay().atOffset(effectiveOffset(dv.offset(), implicitTz)).toInstant().hashCode());
            case TimeValue tv -> mix(6, EPOCH_DATE.atTime(tv.asLocalTime()).atOffset(effectiveOffset(tv.offset(), implicitTz)).toInstant().hashCode());
            case GregorianValue gv -> mix(7, gregorianHash(gv, implicitTz));
            case DurationValue dur -> mix(8, durationHash(dur));
            case BinaryValue bv -> mix(9, bv.hashCode());
            case QNameValue qv -> mix(10, qv.hashCode());
        };
    }

    static boolean isNaN(Item item) {
        return item instanceof NumericItem ni && NumericOperations.isNaN(ni);
    }

    static boolean containsNaN(Sequence seq) {
        for (int i = 0, len = seq.size(); i < len; i++) {
            if (isNaN(seq.itemAt(i))) return true;
        }
        return false;
    }

    static boolean isExactNumericType(NumericItem ni) {
        return ni instanceof IntegerItem || ni instanceof DecimalValue;
    }

    static boolean isDoubleFloatMismatch(NumericItem ni) {
        double d = ni.asDouble();
        float f = ni.asFloat();
        return (d == 0.0 ? 0.0 : d) != (double) (f == 0.0f ? 0.0f : f);
    }

    private static int numericHash(NumericItem n, boolean useFloat) {
        if (NumericOperations.isNaN(n)) return 0x7fc00000;
        if (useFloat) {
            float f = n.asFloat();
            return Float.floatToRawIntBits(f == 0.0f ? 0.0f : f);
        }
        double d = n.asDouble();
        return Double.hashCode(d == 0.0 ? 0.0 : d);
    }

    private static int stringHash(String s, Collation collation) {
        if (collation == null) return s != null ? s.hashCode() : 0;
        Object key = collation.collationKey(s);
        return key != null ? key.hashCode() : 0;
    }

    private static int gregorianHash(GregorianValue g, Supplier<ZoneOffset> implicitTz) {
        int y = g.year() != 0 ? g.year() : 1972;
        int m = g.month() != 0 ? g.month() : 1;
        int d = g.day() != 0 ? g.day() : 1;
        Instant inst = LocalDate.of(y, m, d).atStartOfDay().atOffset(effectiveOffset(g.offset(), implicitTz)).toInstant();
        return 31 * g.type().hashCode() + inst.hashCode();
    }

    private static int durationHash(DurationValue dur) {
        BigDecimal sec = dur.totalSecondsBigDecimal();
        BigDecimal normSec = sec.signum() == 0 ? BigDecimal.ZERO : sec.stripTrailingZeros();
        return 31 * Long.hashCode(dur.totalMonthsLong()) + normSec.hashCode();
    }

    private static ZoneOffset effectiveOffset(ZoneOffset offset, Supplier<ZoneOffset> implicitTz) {
        return offset != null ? offset : implicitTz.get();
    }

    private static int mix(int kind, int hash) {
        int h = kind * 0x9E3779B9 ^ hash;
        return h ^ (h >>> 16);
    }
}
