// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.type.SequenceType;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Represents an XPath 3.1 Map Item (map(*)) backed by a persistent Hash Array Mapped Trie (HAMT).
 * A map is also a FunctionItem with arity 1 and signature function(xs:anyAtomicType) as item()*.
 */
public final class MapItem implements FunctionItem {

    public static final MapItem EMPTY = new MapItem(MapHamtNode.EmptyNode.INSTANCE, 0, Collections.emptyMap());
    private static final List<SequenceType> MAP_PARAM_TYPES = List.of(SequenceType.ANY_ATOMIC_TYPE);

    private final MapHamtNode root;
    private final int size;
    private volatile Map<ItemKey, Sequence> cachedEntries;

    public MapItem(Map<ItemKey, Sequence> entries) {
        if (entries == null || entries.isEmpty()) {
            this.root = MapHamtNode.EmptyNode.INSTANCE;
            this.size = 0;
            this.cachedEntries = Collections.emptyMap();
        } else {
            MapHamtNode r = MapHamtNode.EmptyNode.INSTANCE;
            boolean[] added = new boolean[1];
            for (Map.Entry<ItemKey, Sequence> e : entries.entrySet()) {
                r = r.put(e.getKey(), e.getValue(), e.getKey().hashCode(), 0, added);
            }
            this.root = r;
            this.size = entries.size();
            this.cachedEntries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        }
    }

    private MapItem(MapHamtNode root, int size, Map<ItemKey, Sequence> cachedEntries) {
        this.root = root;
        this.size = size;
        this.cachedEntries = cachedEntries;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static MapItem of(Item key, Sequence value) {
        if (key == null) {
            throw new TypeError("XPTY0004", "Map key cannot be empty/null");
        }
        if (key instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Function items cannot be used as map keys");
        }
        ItemKey ik = new ItemKey(key);
        return new MapItem(new MapHamtNode.LeafNode(ik, value != null ? value : EmptySequence.INSTANCE, ik.hashCode()), 1, null);
    }

    public static MapItem of(Map<Item, Sequence> map) {
        if (map == null || map.isEmpty()) return EMPTY;
        Builder builder = builder();
        for (Map.Entry<Item, Sequence> entry : map.entrySet()) {
            builder.put(entry.getKey(), entry.getValue());
        }
        return builder.build();
    }

    public Sequence get(Item key) {
        if (key == null) return EmptySequence.INSTANCE;
        if (key instanceof StringValue sv) {
            String s = sv.value();
            Sequence seq = root.getByString(s, s.hashCode(), 0);
            return seq != null ? seq : EmptySequence.INSTANCE;
        }
        if (key instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Map key cannot be a function item");
        }
        ItemKey ik = new ItemKey(key);
        Sequence seq = root.get(ik, ik.hashCode(), 0);
        return seq != null ? seq : EmptySequence.INSTANCE;
    }

    public Sequence getByString(String key) {
        if (key == null) return EmptySequence.INSTANCE;
        Sequence seq = root.getByString(key, key.hashCode(), 0);
        return seq != null ? seq : EmptySequence.INSTANCE;
    }

    public MapItem put(Item key, Sequence value) {
        if (key == null) {
            throw new TypeError("XPTY0004", "Map key cannot be empty/null");
        }
        if (key instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Function items cannot be used as map keys");
        }
        ItemKey ik = new ItemKey(key);
        boolean[] added = new boolean[1];
        MapHamtNode newRoot = root.put(ik, value != null ? value : EmptySequence.INSTANCE, ik.hashCode(), 0, added);
        int newSize = added[0] ? size + 1 : size;
        return new MapItem(newRoot, newSize, null);
    }

    public MapItem remove(Item key) {
        if (key == null || isEmptyMap()) {
            return this;
        }
        if (key instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Map key cannot be a function item");
        }
        ItemKey ik = new ItemKey(key);
        boolean[] removed = new boolean[1];
        MapHamtNode newRoot = root.remove(ik, ik.hashCode(), 0, removed);
        if (!removed[0]) {
            return this;
        }
        return new MapItem(newRoot, size - 1, null);
    }

    public boolean contains(Item key) {
        if (key == null) return false;
        if (key instanceof StringValue sv) {
            String s = sv.value();
            return root.getByString(s, s.hashCode(), 0) != null;
        }
        if (key instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Map key cannot be a function item");
        }
        ItemKey ik = new ItemKey(key);
        return root.get(ik, ik.hashCode(), 0) != null;
    }

    @Override
    public int size() {
        return 1;
    }

    public int mapSize() {
        return size;
    }

    public boolean isEmptyMap() {
        return size == 0;
    }

    public Set<Item> keys() {
        return asMap().keySet();
    }

    public void forEachEntry(BiConsumer<ItemKey, Sequence> consumer) {
        root.forEach(consumer);
    }

    public Map<ItemKey, Sequence> getEntries() {
        if (cachedEntries == null) {
            Map<ItemKey, Sequence> map = new LinkedHashMap<>();
            root.collectEntries(map);
            cachedEntries = Collections.unmodifiableMap(map);
        }
        return cachedEntries;
    }

    public Map<Item, Sequence> asMap() {
        Map<Item, Sequence> map = new LinkedHashMap<>();
        for (var entry : getEntries().entrySet()) {
            map.put(entry.getKey().item(), entry.getValue());
        }
        return Collections.unmodifiableMap(map);
    }

    @Override
    public Sequence invoke(List<Sequence> args) {
        if (args == null || args.size() != 1) {
            throw new TypeError("XPTY0004", "Map invocation requires exactly 1 argument (the key)");
        }
        return invoke1(args.get(0));
    }

    @Override
    public Sequence invoke1(Sequence arg0) {
        if (arg0 instanceof StringValue sv) {
            String s = sv.value();
            Sequence seq = root.getByString(s, s.hashCode(), 0);
            return seq != null ? seq : EmptySequence.INSTANCE;
        }
        if (arg0 == null || arg0.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        if (arg0 instanceof AtomicItem ai) {
            return get(ai);
        }
        if (arg0.size() > 1) {
            throw new TypeError("XPTY0004", "Map invocation key cannot contain multiple items");
        }
        if (arg0.head() instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Map invocation key cannot be a function item");
        }
        Sequence atom = XdmCoercion.atomize(arg0);
        if (atom.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        return get(atom.head());
    }

    @Override
    public Sequence invoke1(Sequence arg0, DynamicCallContext callContext) {
        return invoke1(arg0);
    }

    @Override
    public int arity() {
        return 1;
    }

    @Override
    public List<SequenceType> parameterTypes() {
        return MAP_PARAM_TYPES;
    }

    @Override
    public SequenceType returnType() {
        return SequenceType.ITEM_STAR;
    }

    @Override
    public String stringValue() {
        throw new TypeError("FOTY0014", "A map does not have a string value");
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MapItem mapItem)) return false;
        if (this.size != mapItem.size) return false;
        if (this.size == 0 || this.root == mapItem.root) return true;
        Map<ItemKey, Sequence> c1 = this.cachedEntries;
        Map<ItemKey, Sequence> c2 = mapItem.cachedEntries;
        if (c1 != null && c2 != null) {
            return c1.equals(c2);
        }
        if (c1 != null) {
            for (var e : c1.entrySet()) {
                Sequence otherVal = mapItem.root.get(e.getKey(), e.getKey().hashCode(), 0);
                if (otherVal == null || !Objects.equals(e.getValue(), otherVal)) return false;
            }
            return true;
        }
        return this.root.entriesMatch(mapItem.root);
    }

    @Override
    public int hashCode() {
        Map<ItemKey, Sequence> cached = this.cachedEntries;
        if (cached != null) {
            return Objects.hash(cached);
        }
        return 31 + root.entriesHashCode();
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("map {");
        boolean first = true;
        for (var entry : getEntries().entrySet()) {
            if (!first) sb.append(", ");
            first = false;
            sb.append(entry.getKey().item()).append(": ").append(entry.getValue());
        }
        sb.append("}");
        return sb.toString();
    }

    /**
     * Transient builder for bulk MapItem construction (e.g. MapConstructorExpr, map:merge).
     */
    public static final class Builder {
        private MapHamtNode root = MapHamtNode.EmptyNode.INSTANCE;
        private int size;
        private final boolean[] added = new boolean[1];

        public Builder put(Item key, Sequence value) {
            return put(new ItemKey(key), value);
        }

        public Builder put(ItemKey key, Sequence value) {
            added[0] = false;
            root = root.put(key, value != null ? value : EmptySequence.INSTANCE, key.hashCode(), 0, added);
            if (added[0]) {
                size++;
            }
            return this;
        }

        public boolean containsKey(Item key) {
            if (key instanceof StringValue sv) {
                String s = sv.value();
                return root.getByString(s, s.hashCode(), 0) != null;
            }
            return containsKey(new ItemKey(key));
        }

        public boolean containsKey(ItemKey key) {
            return root.get(key, key.hashCode(), 0) != null;
        }

        public Sequence get(ItemKey key) {
            return root.get(key, key.hashCode(), 0);
        }

        public Sequence get(Item key) {
            if (key instanceof StringValue sv) {
                String s = sv.value();
                return root.getByString(s, s.hashCode(), 0);
            }
            return get(new ItemKey(key));
        }

        public int size() {
            return size;
        }

        public MapItem build() {
            return size == 0 ? EMPTY : new MapItem(root, size, null);
        }
    }

    /**
     * Key wrapper implementing op:same-key equality for XPath 3.1 (§17.1.1).
     */
    public static final class ItemKey {
        private final Item item;
        private final int hash;

        public ItemKey(Item item) {
            if (item instanceof StringValue sv) {
                this.item = sv;
                this.hash = sv.value().hashCode();
                return;
            }
            if (item == null) {
                throw new TypeError("XPTY0004", "Key item cannot be null");
            }
            if (item instanceof FunctionItem) {
                throw new TypeError("XPTY0004", "Function items cannot be used as map keys");
            }
            if (item instanceof XdmNode ni) {
                this.item = UntypedAtomic.of(ni.stringValue());
            } else {
                this.item = item;
            }
            this.hash = computeHash(this.item);
        }

        static boolean matchesString(Item item, String keyStr) {
            if (item instanceof StringValue sv) {
                return sv.value().equals(keyStr);
            }
            return isStringLike(item) && item.stringValue().equals(keyStr);
        }

        public Item item() {
            return item;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ItemKey other)) return false;
            return sameKey(this.item, other.item);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public String toString() {
            return item.toString();
        }

        public static boolean sameKey(Item i1, Item i2) {
            if (i1 == i2) return true;
            if (i1 == null || i2 == null) return false;
            if (i1 instanceof StringValue s1 && i2 instanceof StringValue s2) {
                return s1.value().equals(s2.value());
            }

            if (i1 instanceof AtomicItem a1 && i2 instanceof AtomicItem a2) {
                if (a1 instanceof NumericItem n1 && a2 instanceof NumericItem n2) {
                    return numericSameKey(n1, n2);
                }

                if (isStringLike(a1) && isStringLike(a2)) {
                    return a1.stringValue().equals(a2.stringValue());
                }

                if (a1 instanceof DateTimeValue dt1 && a2 instanceof DateTimeValue dt2) {
                    if ((dt1.offset() == null) != (dt2.offset() == null)) return false;
                    if (dt1.offset() != null) {
                        Instant inst1 = dt1.asLocalDateTime().atOffset(dt1.offset()).toInstant();
                        Instant inst2 = dt2.asLocalDateTime().atOffset(dt2.offset()).toInstant();
                        return inst1.equals(inst2);
                    }
                    return dt1.asLocalDateTime().equals(dt2.asLocalDateTime());
                }

                if (a1 instanceof DateValue d1 && a2 instanceof DateValue d2) {
                    if ((d1.offset() == null) != (d2.offset() == null)) return false;
                    if (d1.offset() != null) {
                        Instant inst1 = d1.asLocalDate().atStartOfDay().atOffset(d1.offset()).toInstant();
                        Instant inst2 = d2.asLocalDate().atStartOfDay().atOffset(d2.offset()).toInstant();
                        return inst1.equals(inst2);
                    }
                    return d1.asLocalDate().equals(d2.asLocalDate());
                }

                if (a1 instanceof TimeValue t1 && a2 instanceof TimeValue t2) {
                    if ((t1.offset() == null) != (t2.offset() == null)) return false;
                    if (t1.offset() != null) {
                        LocalDate epoch = LocalDate.of(1972, 1, 1);
                        Instant inst1 = epoch.atTime(t1.asLocalTime()).atOffset(t1.offset()).toInstant();
                        Instant inst2 = epoch.atTime(t2.asLocalTime()).atOffset(t2.offset()).toInstant();
                        return inst1.equals(inst2);
                    }
                    return t1.asLocalTime().equals(t2.asLocalTime());
                }

                if (a1 instanceof BooleanValue b1 && a2 instanceof BooleanValue b2) {
                    return b1.asBoolean() == b2.asBoolean();
                }

                if (a1 instanceof DurationValue dur1 && a2 instanceof DurationValue dur2) {
                    return dur1.totalMonthsLong() == dur2.totalMonthsLong()
                            && dur1.totalSecondsBigDecimal().compareTo(dur2.totalSecondsBigDecimal()) == 0;
                }

                if (a1 instanceof GregorianValue g1 && a2 instanceof GregorianValue g2) {
                    if (g1.type() != g2.type()) return false;
                    if ((g1.offset() == null) != (g2.offset() == null)) return false;
                    if (g1.offset() != null) {
                        return gregorianInstant(g1).equals(gregorianInstant(g2));
                    }
                    return g1.year() == g2.year() && g1.month() == g2.month() && g1.day() == g2.day();
                }

                if (a1.atomicType() == a2.atomicType()) {
                    return a1.equals(a2);
                }
                return false;
            }

            return i1.equals(i2);
        }

        private static final double MIN_LONG_AS_DOUBLE = -0x1.0p63;
        private static final double MAX_LONG_EXCLUSIVE_AS_DOUBLE = 0x1.0p63;
        private static final BigDecimal BD_LONG_MIN = BigDecimal.valueOf(Long.MIN_VALUE);
        private static final BigDecimal BD_LONG_MAX = BigDecimal.valueOf(Long.MAX_VALUE);

        private static int mixInt64(long v) {
            v ^= (v >>> 33);
            v *= 0xff51afd7ed558ccdL;
            v ^= (v >>> 33);
            return (int) (v ^ (v >>> 32));
        }

        private static boolean isExactLongDouble(double d) {
            return d >= MIN_LONG_AS_DOUBLE && d < MAX_LONG_EXCLUSIVE_AS_DOUBLE && Math.rint(d) == d;
        }

        private static boolean numericSameKey(NumericItem n1, NumericItem n2) {
            boolean nan1 = NumericOperations.isNaN(n1);
            boolean nan2 = NumericOperations.isNaN(n2);
            if (nan1 || nan2) {
                return nan1 && nan2;
            }
            boolean posInf1 = isPositiveInfinity(n1);
            boolean posInf2 = isPositiveInfinity(n2);
            if (posInf1 || posInf2) {
                return posInf1 && posInf2;
            }
            boolean negInf1 = isNegativeInfinity(n1);
            boolean negInf2 = isNegativeInfinity(n2);
            if (negInf1 || negInf2) {
                return negInf1 && negInf2;
            }
            if (n1 instanceof IntegerValue ix) {
                return switch (n2) {
                    case IntegerValue iy -> ix.value() == iy.value();
                    case DoubleValue(double d) -> isExactLongDouble(d) && ix.value() == (long) d;
                    case FloatValue(float f) -> isExactLongDouble(f) && ix.value() == (long) (double) f;
                    case DecimalValue(BigDecimal bd) ->
                            bd.scale() == 0 && bd.precision() <= 18
                                    ? ix.value() == bd.longValue()
                                    : BigDecimal.valueOf(ix.value()).compareTo(bd) == 0;
                    case BigIntegerValue bv -> {
                        BigInteger bi = bv.value();
                        yield bi.bitLength() <= 63 && ix.value() == bi.longValue();
                    }
                };
            }
            if (n2 instanceof IntegerValue iy) {
                return numericSameKey(iy, n1);
            }
            if ((n1 instanceof DoubleValue || n1 instanceof FloatValue)
                    && (n2 instanceof DoubleValue || n2 instanceof FloatValue)) {
                return n1.asDouble() == n2.asDouble();
            }
            return toExactBigDecimal(n1).compareTo(toExactBigDecimal(n2)) == 0;
        }

        private static boolean isPositiveInfinity(NumericItem n) {
            return switch (n) {
                case DoubleValue d -> d.value() == Double.POSITIVE_INFINITY;
                case FloatValue f -> f.value() == Float.POSITIVE_INFINITY;
                case DecimalValue _, IntegerItem _ -> false;
            };
        }

        private static boolean isNegativeInfinity(NumericItem n) {
            return switch (n) {
                case DoubleValue d -> d.value() == Double.NEGATIVE_INFINITY;
                case FloatValue f -> f.value() == Float.NEGATIVE_INFINITY;
                case DecimalValue _, IntegerItem _ -> false;
            };
        }

        private static BigDecimal toExactBigDecimal(NumericItem n) {
            return switch (n) {
                case IntegerValue iv -> BigDecimal.valueOf(iv.value());
                case BigIntegerValue bv -> new BigDecimal(bv.value());
                case DecimalValue(BigDecimal d) -> d;
                case DoubleValue(double d) -> new BigDecimal(d);
                case FloatValue(float f) -> new BigDecimal((double) f);
            };
        }

        private static int numericHash(NumericItem n) {
            return switch (n) {
                case IntegerValue iv -> mixInt64(iv.value());
                case BigIntegerValue bv -> {
                    BigInteger bi = bv.value();
                    if (bi.bitLength() <= 63) {
                        yield mixInt64(bi.longValue());
                    }
                    double d = bi.doubleValue();
                    if (Double.isFinite(d) && new BigDecimal(d).toBigInteger().equals(bi)) {
                        yield Double.hashCode(d);
                    }
                    yield new BigDecimal(bi).stripTrailingZeros().hashCode();
                }
                case DoubleValue(double d) -> {
                    if (Double.isNaN(d)) yield 0x7fc00000;
                    if (d == Double.POSITIVE_INFINITY) yield 0x7f800000;
                    if (d == Double.NEGATIVE_INFINITY) yield 0xff800000;
                    if (isExactLongDouble(d)) yield mixInt64((long) d);
                    yield Double.hashCode(d);
                }
                case FloatValue(float f) -> {
                    if (Float.isNaN(f)) yield 0x7fc00000;
                    if (f == Float.POSITIVE_INFINITY) yield 0x7f800000;
                    if (f == Float.NEGATIVE_INFINITY) yield 0xff800000;
                    double d = f;
                    if (isExactLongDouble(d)) yield mixInt64((long) d);
                    yield Double.hashCode(d);
                }
                case DecimalValue(BigDecimal bd) -> decimalHash(bd);
            };
        }

        private static int decimalHash(BigDecimal bd) {
            if (bd.signum() == 0) {
                return mixInt64(0L);
            }
            int scale = bd.scale();
            long intDigits = (long) bd.precision() - (long) scale;
            if (scale <= 0) {
                if (intDigits < 19 || (intDigits == 19 && bd.compareTo(BD_LONG_MIN) >= 0 && bd.compareTo(BD_LONG_MAX) <= 0)) {
                    return mixInt64(scale == 0 ? bd.longValue() : bd.longValueExact());
                }
                return canonicalNonLongDecimalHash(bd, null);
            }
            if (intDigits > 0 && intDigits <= 19) {
                BigDecimal stripped = bd.stripTrailingZeros();
                if (stripped.scale() <= 0) {
                    long sDigits = (long) stripped.precision() - (long) stripped.scale();
                    if (sDigits < 19 || (sDigits == 19 && stripped.compareTo(BD_LONG_MIN) >= 0 && stripped.compareTo(BD_LONG_MAX) <= 0)) {
                        return mixInt64(stripped.scale() == 0 ? stripped.longValue() : stripped.longValueExact());
                    }
                }
                return canonicalNonLongDecimalHash(bd, stripped);
            }
            return canonicalNonLongDecimalHash(bd, null);
        }

        private static int canonicalNonLongDecimalHash(BigDecimal bd, BigDecimal preStripped) {
            double d = bd.doubleValue();
            if (Double.isFinite(d) && d != 0.0) {
                long intDigits = (long) bd.precision() - (long) bd.scale();
                if (intDigits >= -325 && intDigits <= 310) {
                    BigDecimal stripped = preStripped != null ? preStripped : bd.stripTrailingZeros();
                    if ((stripped.scale() <= 0 || Math.abs(d) < 0x1.0p52)
                            && new BigDecimal(d).compareTo(stripped) == 0) {
                        return Double.hashCode(d);
                    }
                    return stripped.hashCode();
                }
            }
            BigDecimal stripped = preStripped != null ? preStripped : bd.stripTrailingZeros();
            return stripped.hashCode();
        }

        private static boolean isStringLike(Item item) {
            if (item instanceof AtomicItem ai) {
                AtomicType t = ai.atomicType();
                return t == AtomicType.STRING || t == AtomicType.UNTYPED_ATOMIC || t == AtomicType.ANY_URI;
            }
            return false;
        }

        private static int computeHash(Item item) {
            if (item instanceof StringValue sv) {
                return sv.value().hashCode();
            }
            if (item instanceof AtomicItem a) {
                if (a instanceof NumericItem n) {
                    return numericHash(n);
                }

                if (isStringLike(a)) {
                    return a.stringValue().hashCode();
                }

                if (a instanceof DateTimeValue dt) {
                    if (dt.offset() != null) {
                        return dt.asLocalDateTime().atOffset(dt.offset()).toInstant().hashCode() ^ 0x5a5a5a5a;
                    }
                    return dt.asLocalDateTime().hashCode();
                }

                if (a instanceof DateValue d) {
                    if (d.offset() != null) {
                        return d.asLocalDate().atStartOfDay().atOffset(d.offset()).toInstant().hashCode() ^ 0x3c3c3c3c;
                    }
                    return d.asLocalDate().hashCode() ^ 0x3c3c3c3c;
                }

                if (a instanceof TimeValue t) {
                    if (t.offset() != null) {
                        LocalDate epoch = LocalDate.of(1972, 1, 1);
                        return epoch.atTime(t.asLocalTime()).atOffset(t.offset()).toInstant().hashCode() ^ 0x69696969;
                    }
                    return t.asLocalTime().hashCode() ^ 0x69696969;
                }

                if (a instanceof BooleanValue b) {
                    return Boolean.hashCode(b.asBoolean());
                }

                if (a instanceof DurationValue dur) {
                    BigDecimal sec = dur.totalSecondsBigDecimal();
                    BigDecimal normSec = sec.signum() == 0 ? BigDecimal.ZERO : sec.stripTrailingZeros();
                    return Objects.hash(dur.totalMonthsLong(), normSec);
                }

                if (a instanceof GregorianValue g) {
                    if (g.offset() != null) {
                        return Objects.hash(g.type(), gregorianInstant(g)) ^ 0x47474747;
                    }
                    return Objects.hash(g.type(), g.year(), g.month(), g.day()) ^ 0x47474747;
                }

                return a.hashCode();
            }
            return item.hashCode();
        }

        private static Instant gregorianInstant(GregorianValue g) {
            int y = g.year() != 0 ? g.year() : 1972;
            int m = g.month() != 0 ? g.month() : 1;
            int d = g.day() != 0 ? g.day() : 1;
            return LocalDate.of(y, m, d).atStartOfDay().atOffset(g.offset()).toInstant();
        }
    }
}
