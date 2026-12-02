// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.transform.TransformComparisonHelper;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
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
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.GregorianValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationKeyWrapper;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import java.util.Arrays;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.currentImplicitZoneOffset;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.distinctValues;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.head;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.localName;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.name;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.resolveCollation;

public final class HigherOrderFunctions {
    private HigherOrderFunctions() {}

    // --- Higher-Order Functions ---

    public static Sequence forEach(Sequence seq, Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn) || fn.arity() != 1) {
            throw new XsltTypeError("XPTY0004", "Second argument to fn:for-each must be a single function item of arity 1");
        }
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Sequence res = fn.invoke(List.of(item));
            if (res != null && !res.isEmpty()) {
                SequenceIterator resIt = res.iterate();
                while (resIt.hasNext()) {
                    builder.add(resIt.next());
                }
            }
        }
        return builder.build();
    }

    public static Sequence filter(Sequence seq, Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn) || fn.arity() != 1) {
            throw new XsltTypeError("XPTY0004", "Second argument to fn:filter must be a single function item of arity 1");
        }
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Sequence res = fn.invoke(List.of(item));
            if (res == null || res.size() != 1 || !(res.head() instanceof BooleanValue bv)) {
                throw new XsltTypeError("XPTY0004", "Predicate function in fn:filter must return a single xs:boolean");
            }
            if (bv.asBoolean()) {
                builder.add(item);
            }
        }
        return builder.build();
    }

    public static Sequence distinctValues(Sequence seq) {
        return distinctValues(seq, null);
    }

    private static final long DISTINCT_SMALL_INT_LIMIT = (1L << 24) - 1;

    private record DurationKey(long months, BigDecimal seconds) {}

    private record TemporalKey(AtomicType type, Instant instant) {}

    private record QNameKey(String uri, String localName) {}

    private record BinaryKey(AtomicType type, ByteBuffer bytes) {}

    public static Sequence distinctValues(Sequence seq, Sequence collationSeq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Collation collation = resolveCollation(collationSeq);
        Sequence atomSeq = XdmCoercion.atomize(seq);
        if (atomSeq.isEmpty()) return Sequence.empty();
        List<Item> result = new ArrayList<>();
        Set<Object> seen = new HashSet<>();
        Set<Long> seenSmallInts = new HashSet<>();
        List<NumericItem> seenOtherNumerics = null;
        boolean seenNaN = false;
        ZoneOffset implicitTz = null;
        SequenceIterator it = atomSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (!(item instanceof AtomicItem ai)) continue;
            if (ai instanceof NumericItem ni) {
                if (NumericOperations.isNaN(ni)) {
                    if (!seenNaN) {
                        seenNaN = true;
                        result.add(ai);
                    }
                    continue;
                }
                Long small = tryExactSmallInt(ni);
                if (small != null) {
                    if (seenSmallInts.add(small)) {
                        result.add(ai);
                    }
                    continue;
                }
                if (seenOtherNumerics == null) {
                    seenOtherNumerics = new ArrayList<>();
                }
                boolean found = false;
                for (NumericItem prev : seenOtherNumerics) {
                    if (NumericOperations.compare(ni, prev) == 0) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    seenOtherNumerics.add(ni);
                    result.add(ai);
                }
                continue;
            }
            Object key;
            if (ai instanceof StringValue || ai instanceof UntypedAtomic || ai instanceof AnyUriValue || ai instanceof DoeStringValue) {
                key = CollationKeyWrapper.of(ai.stringValue(), collation);
            } else if (ai instanceof BooleanValue bv) {
                key = Boolean.valueOf(bv.asBoolean());
            } else if (ai instanceof DurationValue dur) {
                BigDecimal sec = dur.totalSecondsBigDecimal();
                key = new DurationKey(dur.totalMonthsLong(), sec.signum() == 0 ? BigDecimal.ZERO : sec.stripTrailingZeros());
            } else if (ai instanceof DateTimeValue dtv) {
                ZoneOffset eff = dtv.offset();
                if (eff == null) {
                    if (implicitTz == null) implicitTz = currentImplicitZoneOffset();
                    eff = implicitTz;
                }
                key = new TemporalKey(AtomicType.DATE_TIME, dtv.asLocalDateTime().atOffset(eff).toInstant());
            } else if (ai instanceof DateValue dv) {
                ZoneOffset eff = dv.offset();
                if (eff == null) {
                    if (implicitTz == null) implicitTz = currentImplicitZoneOffset();
                    eff = implicitTz;
                }
                key = new TemporalKey(AtomicType.DATE, dv.asLocalDate().atStartOfDay().atOffset(eff).toInstant());
            } else if (ai instanceof TimeValue tv) {
                ZoneOffset eff = tv.offset();
                if (eff == null) {
                    if (implicitTz == null) implicitTz = currentImplicitZoneOffset();
                    eff = implicitTz;
                }
                key = new TemporalKey(AtomicType.TIME, LocalDate.of(1972, 1, 1).atTime(tv.asLocalTime()).atOffset(eff).toInstant());
            } else if (ai instanceof GregorianValue gv) {
                ZoneOffset eff = gv.offset();
                if (eff == null) {
                    if (implicitTz == null) implicitTz = currentImplicitZoneOffset();
                    eff = implicitTz;
                }
                int y = gv.year() != 0 ? gv.year() : 1972;
                int m = gv.month() != 0 ? gv.month() : 1;
                int d = gv.day() != 0 ? gv.day() : 1;
                key = new TemporalKey(gv.type(), LocalDate.of(y, m, d).atStartOfDay().atOffset(eff).toInstant());
            } else if (ai instanceof QNameValue qv) {
                key = new QNameKey(qv.namespaceUri(), qv.localName());
            } else if (ai instanceof BinaryValue bv) {
                key = new BinaryKey(bv.atomicType(), ByteBuffer.wrap(bv.bytes()));
            } else {
                key = CollationKeyWrapper.of(ai.stringValue(), collation);
            }
            if (seen.add(key)) {
                result.add(ai);
            }
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    private static Long tryExactSmallInt(NumericItem ni) {
        if (ni instanceof IntegerValue iv) {
            long v = iv.asLong();
            return (v >= -DISTINCT_SMALL_INT_LIMIT && v <= DISTINCT_SMALL_INT_LIMIT) ? v : null;
        }
        if (ni instanceof BigIntegerValue bv) {
            BigInteger bi = bv.value();
            return bi.abs().compareTo(BigInteger.valueOf(DISTINCT_SMALL_INT_LIMIT)) <= 0 ? bi.longValue() : null;
        }
        if (ni instanceof DecimalValue dv) {
            BigDecimal bd = dv.value();
            if (bd.signum() == 0) return 0L;
            BigDecimal norm = bd.stripTrailingZeros();
            return (norm.scale() <= 0 && norm.abs().compareTo(BigDecimal.valueOf(DISTINCT_SMALL_INT_LIMIT)) <= 0)
                    ? norm.longValueExact() : null;
        }
        if (ni instanceof DoubleValue dv) {
            double d = dv.value();
            return (Double.isFinite(d) && d == Math.rint(d) && Math.abs(d) <= DISTINCT_SMALL_INT_LIMIT)
                    ? (d == 0.0 ? 0L : (long) d) : null;
        }
        if (ni instanceof FloatValue fv) {
            float f = fv.value();
            return (Float.isFinite(f) && f == (float) Math.rint(f) && Math.abs(f) <= DISTINCT_SMALL_INT_LIMIT)
                    ? (f == 0.0f ? 0L : (long) f) : null;
        }
        return null;
    }

    public static Sequence sort(Sequence input) {
        return sortImpl(input, null, null, false);
    }

    public static Sequence sort(Sequence input, Sequence collationSeq) {
        if (collationSeq != null && collationSeq.size() == 1
                && collationSeq.head() instanceof FunctionItem fi && !(fi instanceof ArrayItem)) {
            return sortImpl(input, null, collationSeq, true);
        }
        return sortImpl(input, collationSeq, null, false);
    }

    public static Sequence sort(Sequence input, Sequence collationSeq, Sequence keySeq) {
        return sortImpl(input, collationSeq, keySeq, true);
    }

    private static Sequence sortImpl(Sequence input, Sequence collationSeq, Sequence keySeq, boolean hasKey) {
        Collation collation = resolveSortCollation(collationSeq);
        FunctionItem keyFunc = null;
        if (hasKey) {
            if (keySeq == null || keySeq.size() != 1 || !(keySeq.head() instanceof FunctionItem fi) || fi.arity() != 1) {
                throw new XsltTypeError("XPTY0004", "Key argument to fn:sort must be a function item of arity 1");
            }
            keyFunc = fi;
        }
        if (input == null || input.isEmpty()) return Sequence.empty();

        List<Item> items = new ArrayList<>();
        SequenceIterator it = input.iterate();
        while (it.hasNext()) {
            items.add(it.next());
        }

        int n = items.size();
        List<Sequence> keys = new ArrayList<>(n);
        for (Item item : items) {
            Sequence rawKey = (keyFunc != null) ? keyFunc.invoke(List.of(Sequence.of(item))) : Sequence.of(item);
            Sequence atomKey = XdmCoercion.atomize(rawKey);
            for (int k = 0; k < atomKey.size(); k++) {
                if (!(atomKey.itemAt(k) instanceof AtomicItem)) {
                    throw new XsltTypeError("XPTY0004", "Sort keys must be atomic values");
                }
            }
            keys.add(atomKey);
        }
        if (n == 1) {
            return input;
        }

        Integer[] indices = new Integer[n];
        for (int i = 0; i < n; i++) indices[i] = i;

        Arrays.sort(indices, (i1, i2) -> {
            int cmp = compareSortKeys(keys.get(i1), keys.get(i2), collation);
            return cmp != 0 ? cmp : Integer.compare(i1, i2);
        });

        Item[] sorted = new Item[n];
        for (int i = 0; i < n; i++) {
            sorted[i] = items.get(indices[i]);
        }
        return Sequence.of(sorted);
    }

    private static Collation resolveSortCollation(Sequence collationSeq) {
        if (collationSeq == null || collationSeq.isEmpty()) {
            return resolveCollation(null);
        }
        Sequence atomColl = XdmCoercion.atomize(collationSeq);
        if (atomColl.isEmpty()) {
            return resolveCollation(null);
        }
        if (atomColl.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Collation argument to fn:sort must be a single xs:string");
        }
        Item head = atomColl.head();
        if (!(head instanceof StringValue || head instanceof UntypedAtomic || head instanceof AnyUriValue || head instanceof DoeStringValue)) {
            throw new XsltTypeError("XPTY0004", "Collation argument to fn:sort must be xs:string, got: " + head.getClass().getSimpleName());
        }
        return CollationRegistry.getCollation(head.stringValue());
    }

    private static int compareSortKeys(Sequence k1, Sequence k2, Collation collation) {
        int len1 = k1.size(), len2 = k2.size();
        int minLen = Math.min(len1, len2);
        for (int k = 0; k < minLen; k++) {
            int cmp = TransformComparisonHelper.compareAtomicForSort(
                    (AtomicItem) k1.itemAt(k), (AtomicItem) k2.itemAt(k), collation);
            if (cmp != 0) return cmp;
        }
        return Integer.compare(len1, len2);
    }

    public static Sequence foldLeft(Sequence seq, Sequence zero, Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn) || fn.arity() != 2) {
            throw new XsltTypeError("XPTY0004", "Third argument to fn:fold-left must be a single function item of arity 2");
        }
        Sequence result = zero != null ? zero : Sequence.empty();
        if (seq == null || seq.isEmpty()) return result;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            result = fn.invoke(List.of(result, item));
        }
        return result;
    }

    public static Sequence foldRight(Sequence seq, Sequence zero, Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn) || fn.arity() != 2) {
            throw new XsltTypeError("XPTY0004", "Third argument to fn:fold-right must be a single function item of arity 2");
        }
        Sequence result = zero != null ? zero : Sequence.empty();
        if (seq == null || seq.isEmpty()) return result;
        List<Item> items = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            items.add(it.next());
        }
        for (int i = items.size() - 1; i >= 0; i--) {
            result = fn.invoke(List.of(items.get(i), result));
        }
        return result;
    }

    public static Sequence forEachPair(Sequence seq1, Sequence seq2, Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn) || fn.arity() != 2) {
            throw new XsltTypeError("XPTY0004", "Third argument to fn:for-each-pair must be a single function item of arity 2");
        }
        if (seq1 == null || seq1.isEmpty() || seq2 == null || seq2.isEmpty()) return Sequence.empty();
        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it1 = seq1.iterate();
        SequenceIterator it2 = seq2.iterate();
        while (it1.hasNext() && it2.hasNext()) {
            Item item1 = it1.next();
            Item item2 = it2.next();
            Sequence res = fn.invoke(List.of(item1, item2));
            if (res != null && !res.isEmpty()) {
                SequenceIterator resIt = res.iterate();
                while (resIt.hasNext()) {
                    builder.add(resIt.next());
                }
            }
        }
        return builder.build();
    }

    public static Sequence functionName(Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "Argument to fn:function-name must be a single function item");
        }
        QNameValue name = fn.functionName();
        return name != null ? name : Sequence.empty();
    }

    public static Sequence functionArity(Sequence fnSeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "Argument to fn:function-arity must be a single function item");
        }
        return IntegerValue.of(fn.arity());
    }

    public static Sequence roundHalfToEven(Sequence val, Sequence precisionSeq) {
        return RoundingFunctions.roundHalfToEven(val, precisionSeq);
    }

    public static Sequence deepEqual(Sequence seq1, Sequence seq2) {
        return deepEqualWithCollation(seq1, seq2, resolveCollation(null));
    }

    public static Sequence deepEqual(Sequence seq1, Sequence seq2, Sequence collationSeq) {
        Collation collation;
        if (collationSeq != null) {
            Sequence atomColl = XdmCoercion.atomize(collationSeq);
            if (atomColl.isEmpty() || atomColl.size() > 1) {
                throw new XsltTypeError("XPTY0004", "Collation argument to fn:deep-equal must be a single xs:string");
            }
            Item head = atomColl.head();
            if (!(head instanceof StringValue || head instanceof UntypedAtomic || head instanceof AnyUriValue || head instanceof DoeStringValue)) {
                throw new XsltTypeError("XPTY0004", "Collation argument to fn:deep-equal must be xs:string");
            }
            collation = CollationRegistry.getCollation(head.stringValue());
        } else {
            collation = resolveCollation(null);
        }
        return deepEqualWithCollation(seq1, seq2, collation);
    }

    private static Sequence deepEqualWithCollation(Sequence seq1, Sequence seq2, Collation collation) {
        if (containsPlainFunctionItem(seq1) || containsPlainFunctionItem(seq2)) {
            throw new XsltTypeError("FOTY0015", "Cannot compare function items with fn:deep-equal");
        }
        return BooleanValue.of(deepEqualSequence(seq1, seq2, collation));
    }

    private static boolean deepEqualSequence(Sequence seq1, Sequence seq2, Collation collation) {
        if (seq1 == null || seq1.isEmpty()) {
            return seq2 == null || seq2.isEmpty();
        }
        if (seq2 == null || seq2.isEmpty()) {
            return false;
        }
        if (seq1.size() != seq2.size()) {
            return false;
        }
        SequenceIterator it1 = seq1.iterate();
        SequenceIterator it2 = seq2.iterate();
        while (it1.hasNext() && it2.hasNext()) {
            if (!deepEqualItem(it1.next(), it2.next(), collation)) {
                return false;
            }
        }
        return true;
    }

    private static boolean deepEqualItem(Item i1, Item i2, Collation collation) {
        if (i1 instanceof NodeItem n1 && i2 instanceof NodeItem n2) {
            return nodeDeepEqual(n1.nodeStore(), n1.nodeId(), n2.nodeStore(), n2.nodeId(), collation);
        }
        if (i1 instanceof MapItem m1 && i2 instanceof MapItem m2) {
            if (m1.mapSize() != m2.mapSize()) return false;
            for (Map.Entry<MapItem.ItemKey, Sequence> entry : m1.getEntries().entrySet()) {
                Item key = entry.getKey().item();
                if (!m2.contains(key)) {
                    return false;
                }
                Sequence v2 = m2.get(key);
                if (!deepEqualSequence(entry.getValue(), v2, collation)) {
                    return false;
                }
            }
            return true;
        }
        if (i1 instanceof ArrayItem a1 && i2 instanceof ArrayItem a2) {
            if (a1.arrayLength() != a2.arrayLength()) return false;
            for (int i = 1; i <= a1.arrayLength(); i++) {
                if (!deepEqualSequence(a1.get(i), a2.get(i), collation)) {
                    return false;
                }
            }
            return true;
        }
        if (i1 instanceof AtomicItem a1 && i2 instanceof AtomicItem a2) {
            return deepEqualAtomic(a1, a2, collation);
        }
        return false;
    }

    private static boolean deepEqualAtomic(AtomicItem a1, AtomicItem a2, Collation collation) {
        if (a1 instanceof NumericItem n1 && a2 instanceof NumericItem n2) {
            if (NumericOperations.isNaN(n1) && NumericOperations.isNaN(n2)) {
                return true;
            }
            if (NumericOperations.isNaN(n1) || NumericOperations.isNaN(n2)) {
                return false;
            }
            return NumericOperations.compare(n1, n2) == 0;
        }
        try {
            return TransformComparisonHelper.valueEqualAtomic(a1, a2, collation);
        } catch (XsltTypeError e) {
            return false;
        }
    }

    private static boolean nodeDeepEqual(NodeStore s1, int n1, NodeStore s2, int n2, Collation collation) {
        byte k1 = s1.getNodeKind(n1);
        byte k2 = s2.getNodeKind(n2);
        if (k1 != k2) return false;
        switch (k1) {
            case NodeKind.DOCUMENT, NodeKind.ELEMENT -> {
                if (k1 == NodeKind.ELEMENT) {
                    int code1 = s1.getNameCode(n1);
                    int code2 = s2.getNameCode(n2);
                    String local1 = s1.getNamePool().getLocalName(code1);
                    String local2 = s2.getNamePool().getLocalName(code2);
                    String uri1 = s1.getNamePool().getUri(code1);
                    String uri2 = s2.getNamePool().getUri(code2);
                    if (!local1.equals(local2) || !Objects.equals(uri1, uri2)) return false;

                    Map<String, String> attrs1 = new HashMap<>();
                    for (int a = s1.getFirstAttribute(n1); a != -1; a = s1.getNextAttribute(a)) {
                        int ac = s1.getNameCode(a);
                        String qn = "{" + Objects.toString(s1.getNamePool().getUri(ac), "") + "}" + s1.getNamePool().getLocalName(ac);
                        attrs1.put(qn, s1.getRawValue(a).toString());
                    }
                    Map<String, String> attrs2 = new HashMap<>();
                    for (int a = s2.getFirstAttribute(n2); a != -1; a = s2.getNextAttribute(a)) {
                        int ac = s2.getNameCode(a);
                        String qn = "{" + Objects.toString(s2.getNamePool().getUri(ac), "") + "}" + s2.getNamePool().getLocalName(ac);
                        attrs2.put(qn, s2.getRawValue(a).toString());
                    }
                    if (attrs1.size() != attrs2.size()) return false;
                    for (Map.Entry<String, String> entry : attrs1.entrySet()) {
                        String v2 = attrs2.get(entry.getKey());
                        if (v2 == null || !collation.equals(entry.getValue(), v2)) return false;
                    }
                }

                int c1 = nextSignificantChild(s1, s1.getFirstChild(n1));
                int c2 = nextSignificantChild(s2, s2.getFirstChild(n2));
                while (c1 != -1 && c2 != -1) {
                    if (!nodeDeepEqual(s1, c1, s2, c2, collation)) return false;
                    c1 = nextSignificantChild(s1, s1.getNextSibling(c1));
                    c2 = nextSignificantChild(s2, s2.getNextSibling(c2));
                }
                return c1 == -1 && c2 == -1;
            }
            case NodeKind.TEXT, NodeKind.COMMENT -> {
                return collation.equals(s1.getRawValue(n1).toString(), s2.getRawValue(n2).toString());
            }
            case NodeKind.ATTRIBUTE -> {
                int code1 = s1.getNameCode(n1);
                int code2 = s2.getNameCode(n2);
                String local1 = s1.getNamePool().getLocalName(code1);
                String local2 = s2.getNamePool().getLocalName(code2);
                String uri1 = s1.getNamePool().getUri(code1);
                String uri2 = s2.getNamePool().getUri(code2);
                return local1.equals(local2) && Objects.equals(uri1, uri2) &&
                        collation.equals(s1.getRawValue(n1).toString(), s2.getRawValue(n2).toString());
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                String t1 = s1.getNamePool().getLocalName(s1.getNameCode(n1));
                String t2 = s2.getNamePool().getLocalName(s2.getNameCode(n2));
                return t1.equals(t2) && collation.equals(s1.getRawValue(n1).toString(), s2.getRawValue(n2).toString());
            }
            default -> {
                return collation.equals(s1.getRawValue(n1).toString(), s2.getRawValue(n2).toString());
            }
        }
    }

    private static int nextSignificantChild(NodeStore s, int c) {
        while (c != -1) {
            byte k = s.getNodeKind(c);
            if (k == NodeKind.ELEMENT || k == NodeKind.TEXT) {
                if (k == NodeKind.TEXT && s.getRawValue(c).length() == 0) {
                    c = s.getNextSibling(c);
                    continue;
                }
                return c;
            }
            c = s.getNextSibling(c);
        }
        return -1;
    }

    private static boolean containsPlainFunctionItem(Sequence seq) {
        if (seq == null || seq.isEmpty()) return false;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            if (itemContainsPlainFunctionItem(it.next())) {
                return true;
            }
        }
        return false;
    }

    private static boolean itemContainsPlainFunctionItem(Item item) {
        if (item instanceof ArrayItem array) {
            for (Sequence member : array.members()) {
                if (containsPlainFunctionItem(member)) return true;
            }
            return false;
        }
        if (item instanceof MapItem map) {
            for (Sequence val : map.getEntries().values()) {
                if (containsPlainFunctionItem(val)) return true;
            }
            return false;
        }
        return item instanceof FunctionItem;
    }
}
