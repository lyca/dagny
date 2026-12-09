// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.grouping;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.grouping.GroupingRuntime.GroupRecord;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Canonical XDM-compliant hash bucket index for O(1) amortized lookup in
 * {@code xsl:for-each-group group-by} while preserving order of first appearance.
 */
final class GroupingKeyIndex {

    private static final LocalDate EPOCH_DATE = LocalDate.of(1972, 1, 1);

    private final Collation collation;
    private final List<GroupRecord> groups = new ArrayList<>();
    private final Map<Integer, Object> primaryBuckets = new HashMap<>();

    // Lazy secondary float-quantized index for mixed xs:float vs xs:integer/xs:decimal rounding boundaries.
    private Map<Integer, Object> floatBuckets;
    private boolean hasFloat;
    private boolean hasInexactForFloat;
    private ZoneOffset implicitTz;

    GroupingKeyIndex(Collation collation) {
        this.collation = collation;
    }

    List<GroupRecord> groups() {
        return groups;
    }

    GroupRecord findOrCreateSingle(Item item) {
        int hash = itemHash(item, false);
        GroupRecord hit = lookup(primaryBuckets.get(hash), null, item, false);
        if (hit != null) return hit;

        if (item instanceof NumericItem ni) {
            if (ni instanceof FloatValue || (hasFloat && isExactNumericType(ni) && isDoubleFloatMismatch(ni))) {
                ensureFloatBuckets(false);
                hit = lookup(floatBuckets.get(itemHash(ni, true)), null, ni, false);
                if (hit != null) return hit;
            }
        }
        GroupRecord created = new GroupRecord(Sequence.of(item), new ArrayList<>(4));
        groups.add(created);
        putBucket(primaryBuckets, hash, created);
        if (item instanceof FloatValue) hasFloat = true;
        if (floatBuckets != null && item instanceof NumericItem) {
            putBucket(floatBuckets, itemHash(item, true), created);
        }
        return created;
    }

    GroupRecord findOrCreateComposite(Sequence keySeq) {
        int hash = sequenceHash(keySeq, false);
        GroupRecord hit = lookup(primaryBuckets.get(hash), keySeq, null, true);
        if (hit != null) return hit;

        boolean keyHasFloat = false;
        boolean keyHasMismatch = false;
        for (int i = 0, len = keySeq.size(); i < len; i++) {
            Item item = keySeq.itemAt(i);
            if (item instanceof FloatValue) {
                keyHasFloat = true;
            } else if (item instanceof NumericItem ni && isExactNumericType(ni) && isDoubleFloatMismatch(ni)) {
                keyHasMismatch = true;
            }
        }
        if ((keyHasFloat && hasInexactForFloat) || (keyHasMismatch && hasFloat)) {
            ensureFloatBuckets(true);
            hit = lookup(floatBuckets.get(sequenceHash(keySeq, true)), keySeq, null, true);
            if (hit != null) return hit;
        }
        GroupRecord created = new GroupRecord(keySeq, new ArrayList<>(4));
        groups.add(created);
        putBucket(primaryBuckets, hash, created);
        hasFloat |= keyHasFloat;
        hasInexactForFloat |= keyHasMismatch;
        if (floatBuckets != null) {
            putBucket(floatBuckets, sequenceHash(keySeq, true), created);
        }
        return created;
    }

    @SuppressWarnings("unchecked")
    private GroupRecord lookup(Object bucket, Sequence keySeq, Item item, boolean isComposite) {
        if (bucket == null) return null;
        if (bucket instanceof GroupRecord g) {
            return matches(g.keySeq(), keySeq, item, isComposite) ? g : null;
        }
        for (GroupRecord g : (List<GroupRecord>) bucket) {
            if (matches(g.keySeq(), keySeq, item, isComposite)) return g;
        }
        return null;
    }

    private boolean matches(Sequence existing, Sequence keySeq, Item item, boolean isComposite) {
        return isComposite
                ? GroupingRuntime.groupingKeysMatch(existing, keySeq, collation)
                : GroupingRuntime.groupingItemsMatch(existing.itemAt(0), item, collation);
    }

    private void ensureFloatBuckets(boolean isComposite) {
        if (floatBuckets != null) return;
        floatBuckets = new HashMap<>();
        for (GroupRecord g : groups) {
            if (isComposite) {
                putBucket(floatBuckets, sequenceHash(g.keySeq(), true), g);
            } else if (g.keySeq().itemAt(0) instanceof NumericItem k) {
                putBucket(floatBuckets, itemHash(k, true), g);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void putBucket(Map<Integer, Object> map, int hash, GroupRecord record) {
        Object existing = map.get(hash);
        if (existing == null) {
            map.put(hash, record);
        } else if (existing instanceof GroupRecord first) {
            List<GroupRecord> list = new ArrayList<>(4);
            list.add(first);
            list.add(record);
            map.put(hash, list);
        } else {
            ((List<GroupRecord>) existing).add(record);
        }
    }

    private int sequenceHash(Sequence seq, boolean useFloat) {
        int size = seq.size();
        int h = size;
        for (int i = 0; i < size; i++) {
            h = 31 * h + itemHash(seq.itemAt(i), useFloat);
        }
        return h;
    }

    private int itemHash(Item item, boolean useFloat) {
        if (!(item instanceof AtomicItem a)) {
            return System.identityHashCode(item);
        }
        return switch (a) {
            case NumericItem n -> mix(1, numericHash(n, useFloat));
            case StringValue _, UntypedAtomic _, AnyUriValue _, DoeStringValue _ -> mix(2, stringHash(a.stringValue()));
            case BooleanValue bv -> mix(3, Boolean.hashCode(bv.asBoolean()));
            case DateTimeValue dt -> mix(4, dt.asLocalDateTime().atOffset(effectiveOffset(dt.offset())).toInstant().hashCode());
            case DateValue dv -> mix(5, dv.asLocalDate().atStartOfDay().atOffset(effectiveOffset(dv.offset())).toInstant().hashCode());
            case TimeValue tv -> mix(6, EPOCH_DATE.atTime(tv.asLocalTime()).atOffset(effectiveOffset(tv.offset())).toInstant().hashCode());
            case GregorianValue gv -> mix(7, gregorianHash(gv));
            case DurationValue dur -> mix(8, durationHash(dur));
            case BinaryValue bv -> mix(9, bv.hashCode());
            case QNameValue qv -> mix(10, qv.hashCode());
        };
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

    private static boolean isExactNumericType(NumericItem ni) {
        return ni instanceof IntegerItem || ni instanceof DecimalValue;
    }

    private static boolean isDoubleFloatMismatch(NumericItem ni) {
        double d = ni.asDouble();
        float f = ni.asFloat();
        return (d == 0.0 ? 0.0 : d) != (double) (f == 0.0f ? 0.0f : f);
    }

    private int stringHash(String s) {
        if (collation == null) return s != null ? s.hashCode() : 0;
        Object key = collation.collationKey(s);
        return key != null ? key.hashCode() : 0;
    }

    private int gregorianHash(GregorianValue g) {
        int y = g.year() != 0 ? g.year() : 1972;
        int m = g.month() != 0 ? g.month() : 1;
        int d = g.day() != 0 ? g.day() : 1;
        Instant inst = LocalDate.of(y, m, d).atStartOfDay().atOffset(effectiveOffset(g.offset())).toInstant();
        return 31 * g.type().hashCode() + inst.hashCode();
    }

    private static int durationHash(DurationValue dur) {
        BigDecimal sec = dur.totalSecondsBigDecimal();
        BigDecimal normSec = sec.signum() == 0 ? BigDecimal.ZERO : sec.stripTrailingZeros();
        return 31 * Long.hashCode(dur.totalMonthsLong()) + normSec.hashCode();
    }

    private ZoneOffset effectiveOffset(ZoneOffset offset) {
        if (offset != null) return offset;
        if (implicitTz == null) implicitTz = BuiltInFunctions.currentImplicitZoneOffset();
        return implicitTz;
    }

    private static int mix(int kind, int hash) {
        int h = kind * 0x9E3779B9 ^ hash;
        return h ^ (h >>> 16);
    }
}
