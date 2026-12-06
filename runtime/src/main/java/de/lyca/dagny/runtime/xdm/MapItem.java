// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.type.SequenceType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Represents an XPath 3.1 Map Item (map(*)) backed by a persistent Hash Array Mapped Trie (HAMT).
 * A map is also a FunctionItem with arity 1 and signature function(xs:anyAtomicType) as item()*.
 */
public final class MapItem implements FunctionItem {

    public static final MapItem EMPTY = new MapItem(EmptyNode.INSTANCE, 0, Collections.emptyMap());
    private static final List<SequenceType> MAP_PARAM_TYPES = List.of(SequenceType.ANY_ATOMIC_TYPE);

    private final HamtNode root;
    private final int size;
    private volatile Map<ItemKey, Sequence> cachedEntries;

    public MapItem(Map<ItemKey, Sequence> entries) {
        if (entries == null || entries.isEmpty()) {
            this.root = EmptyNode.INSTANCE;
            this.size = 0;
            this.cachedEntries = Collections.emptyMap();
        } else {
            HamtNode r = EmptyNode.INSTANCE;
            Box<Boolean> added = new Box<>(false);
            for (Map.Entry<ItemKey, Sequence> e : entries.entrySet()) {
                r = r.put(e.getKey(), e.getValue(), e.getKey().hashCode(), 0, added);
            }
            this.root = r;
            this.size = entries.size();
            this.cachedEntries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        }
    }

    private MapItem(HamtNode root, int size, Map<ItemKey, Sequence> cachedEntries) {
        this.root = root;
        this.size = size;
        this.cachedEntries = cachedEntries;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static MapItem of(Item key, Sequence value) {
        return EMPTY.put(key, value);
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
        if (key instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Map key cannot be a function item");
        }
        ItemKey ik = new ItemKey(key);
        Sequence seq = root.get(ik, ik.hashCode(), 0);
        return seq != null ? seq : EmptySequence.INSTANCE;
    }

    public MapItem put(Item key, Sequence value) {
        if (key == null) {
            throw new XsltTypeError("XPTY0004", "Map key cannot be empty/null");
        }
        if (key instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Function items cannot be used as map keys");
        }
        ItemKey ik = new ItemKey(key);
        Box<Boolean> added = new Box<>(false);
        HamtNode newRoot = root.put(ik, value != null ? value : EmptySequence.INSTANCE, ik.hashCode(), 0, added);
        int newSize = added.value ? size + 1 : size;
        return new MapItem(newRoot, newSize, null);
    }

    public MapItem remove(Item key) {
        if (key == null || isEmptyMap()) {
            return this;
        }
        if (key instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Map key cannot be a function item");
        }
        ItemKey ik = new ItemKey(key);
        Box<Boolean> removed = new Box<>(false);
        HamtNode newRoot = root.remove(ik, ik.hashCode(), 0, removed);
        if (!removed.value) {
            return this;
        }
        return new MapItem(newRoot, size - 1, null);
    }

    public boolean contains(Item key) {
        if (key == null) return false;
        if (key instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Map key cannot be a function item");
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
            throw new XsltTypeError("XPTY0004", "Map invocation requires exactly 1 argument (the key)");
        }
        Sequence argSeq = args.get(0);
        if (argSeq == null || argSeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        if (argSeq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Map invocation key cannot contain multiple items");
        }
        if (argSeq.head() instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Map invocation key cannot be a function item");
        }
        Sequence atom = XdmCoercion.atomize(argSeq);
        if (atom.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        return get(atom.head());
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
        throw new XsltTypeError("FOTY0014", "A map does not have a string value");
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MapItem mapItem)) return false;
        if (this.size != mapItem.size) return false;
        return Objects.equals(getEntries(), mapItem.getEntries());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getEntries());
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
        private final Map<ItemKey, Sequence> entries = new LinkedHashMap<>();

        public Builder put(Item key, Sequence value) {
            entries.put(new ItemKey(key), value != null ? value : EmptySequence.INSTANCE);
            return this;
        }

        public Builder put(ItemKey key, Sequence value) {
            entries.put(key, value != null ? value : EmptySequence.INSTANCE);
            return this;
        }

        public boolean containsKey(Item key) {
            return entries.containsKey(new ItemKey(key));
        }

        public boolean containsKey(ItemKey key) {
            return entries.containsKey(key);
        }

        public Sequence get(ItemKey key) {
            return entries.get(key);
        }

        public Sequence get(Item key) {
            return entries.get(new ItemKey(key));
        }

        public int size() {
            return entries.size();
        }

        public MapItem build() {
            if (entries.isEmpty()) return EMPTY;
            HamtNode root = EmptyNode.INSTANCE;
            Box<Boolean> added = new Box<>(false);
            for (var e : entries.entrySet()) {
                root = root.put(e.getKey(), e.getValue(), e.getKey().hashCode(), 0, added);
            }
            return new MapItem(root, entries.size(), Collections.unmodifiableMap(new LinkedHashMap<>(entries)));
        }
    }

    /**
     * Key wrapper implementing op:same-key equality for XPath 3.1 (§17.1.1).
     */
    public static final class ItemKey {
        private final Item item;
        private final int hash;

        public ItemKey(Item item) {
            if (item == null) {
                throw new XsltTypeError("XPTY0004", "Key item cannot be null");
            }
            if (item instanceof FunctionItem) {
                throw new XsltTypeError("XPTY0004", "Function items cannot be used as map keys");
            }
            if (item instanceof XdmNode ni) {
                this.item = UntypedAtomic.of(ni.stringValue());
            } else {
                this.item = item;
            }
            this.hash = computeHash(this.item);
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
            if (n1 instanceof IntegerValue ix && n2 instanceof IntegerValue iy) {
                return ix.value() == iy.value();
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

        private static BigDecimal toCanonicalBigDecimal(NumericItem n) {
            BigDecimal bd = toExactBigDecimal(n);
            if (bd.compareTo(BigDecimal.ZERO) == 0) {
                return BigDecimal.ZERO;
            }
            return bd.stripTrailingZeros();
        }

        private static boolean isStringLike(Item item) {
            if (item instanceof AtomicItem ai) {
                AtomicType t = ai.atomicType();
                return t == AtomicType.STRING || t == AtomicType.UNTYPED_ATOMIC || t == AtomicType.ANY_URI;
            }
            return false;
        }

        private static int computeHash(Item item) {
            if (item instanceof AtomicItem a) {
                if (a instanceof NumericItem n) {
                    if (NumericOperations.isNaN(n)) return 0x7fc00000;
                    if (isPositiveInfinity(n)) return 0x7f800000;
                    if (isNegativeInfinity(n)) return 0xff800000;
                    return toCanonicalBigDecimal(n).hashCode();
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

    private static final class Box<T> {
        T value;
        Box(T value) { this.value = value; }
    }

    private sealed interface HamtNode permits EmptyNode, LeafNode, BitmapNode, CollisionNode {
        Sequence get(ItemKey key, int hash, int shift);
        HamtNode put(ItemKey key, Sequence value, int hash, int shift, Box<Boolean> added);
        HamtNode remove(ItemKey key, int hash, int shift, Box<Boolean> removed);
        void collectEntries(Map<ItemKey, Sequence> map);
    }

    private static final class EmptyNode implements HamtNode {
        public static final EmptyNode INSTANCE = new EmptyNode();

        @Override
        public Sequence get(ItemKey key, int hash, int shift) {
            return null;
        }

        @Override
        public HamtNode put(ItemKey key, Sequence value, int hash, int shift, Box<Boolean> added) {
            added.value = true;
            return new LeafNode(key, value, hash);
        }

        @Override
        public HamtNode remove(ItemKey key, int hash, int shift, Box<Boolean> removed) {
            removed.value = false;
            return this;
        }

        @Override
        public void collectEntries(Map<ItemKey, Sequence> map) {
        }
    }

    private static final class LeafNode implements HamtNode {
        final ItemKey key;
        final Sequence value;
        final int hash;

        LeafNode(ItemKey key, Sequence value, int hash) {
            this.key = key;
            this.value = value;
            this.hash = hash;
        }

        @Override
        public Sequence get(ItemKey key, int hash, int shift) {
            if (this.hash == hash && this.key.equals(key)) {
                return this.value;
            }
            return null;
        }

        @Override
        public HamtNode put(ItemKey newKey, Sequence newValue, int newHash, int shift, Box<Boolean> added) {
            if (this.hash == newHash && this.key.equals(newKey)) {
                added.value = false;
                if (this.value == newValue) return this;
                return new LeafNode(newKey, newValue, newHash);
            }
            if (this.hash == newHash) {
                added.value = true;
                return new CollisionNode(newHash, new LeafNode[]{this, new LeafNode(newKey, newValue, newHash)});
            }
            int maskThis = 1 << ((this.hash >>> shift) & 0x1F);
            BitmapNode bn = new BitmapNode(maskThis, new HamtNode[]{this});
            return bn.put(newKey, newValue, newHash, shift, added);
        }

        @Override
        public HamtNode remove(ItemKey key, int hash, int shift, Box<Boolean> removed) {
            if (this.hash == hash && this.key.equals(key)) {
                removed.value = true;
                return EmptyNode.INSTANCE;
            }
            removed.value = false;
            return this;
        }

        @Override
        public void collectEntries(Map<ItemKey, Sequence> map) {
            map.put(key, value);
        }
    }

    private static final class CollisionNode implements HamtNode {
        final int hash;
        final LeafNode[] leaves;

        CollisionNode(int hash, LeafNode[] leaves) {
            this.hash = hash;
            this.leaves = leaves;
        }

        @Override
        public Sequence get(ItemKey key, int hash, int shift) {
            if (this.hash != hash) return null;
            for (LeafNode leaf : leaves) {
                if (leaf.key.equals(key)) {
                    return leaf.value;
                }
            }
            return null;
        }

        @Override
        public HamtNode put(ItemKey newKey, Sequence newValue, int newHash, int shift, Box<Boolean> added) {
            if (this.hash == newHash) {
                for (int i = 0; i < leaves.length; i++) {
                    if (leaves[i].key.equals(newKey)) {
                        added.value = false;
                        if (leaves[i].value == newValue) return this;
                        LeafNode[] copy = leaves.clone();
                        copy[i] = new LeafNode(newKey, newValue, newHash);
                        return new CollisionNode(hash, copy);
                    }
                }
                added.value = true;
                LeafNode[] newLeaves = new LeafNode[leaves.length + 1];
                System.arraycopy(leaves, 0, newLeaves, 0, leaves.length);
                newLeaves[leaves.length] = new LeafNode(newKey, newValue, newHash);
                return new CollisionNode(hash, newLeaves);
            }
            int maskThis = 1 << ((this.hash >>> shift) & 0x1F);
            BitmapNode bn = new BitmapNode(maskThis, new HamtNode[]{this});
            return bn.put(newKey, newValue, newHash, shift, added);
        }

        @Override
        public HamtNode remove(ItemKey key, int hash, int shift, Box<Boolean> removed) {
            if (this.hash != hash) {
                removed.value = false;
                return this;
            }
            for (int i = 0; i < leaves.length; i++) {
                if (leaves[i].key.equals(key)) {
                    removed.value = true;
                    if (leaves.length == 2) {
                        return leaves[1 - i];
                    }
                    LeafNode[] newLeaves = new LeafNode[leaves.length - 1];
                    System.arraycopy(leaves, 0, newLeaves, 0, i);
                    System.arraycopy(leaves, i + 1, newLeaves, i, leaves.length - 1 - i);
                    return new CollisionNode(hash, newLeaves);
                }
            }
            removed.value = false;
            return this;
        }

        @Override
        public void collectEntries(Map<ItemKey, Sequence> map) {
            for (LeafNode leaf : leaves) {
                map.put(leaf.key, leaf.value);
            }
        }
    }

    private static final class BitmapNode implements HamtNode {
        final int bitmap;
        final HamtNode[] children;

        BitmapNode(int bitmap, HamtNode[] children) {
            this.bitmap = bitmap;
            this.children = children;
        }

        @Override
        public Sequence get(ItemKey key, int hash, int shift) {
            int mask = 1 << ((hash >>> shift) & 0x1F);
            if ((bitmap & mask) == 0) return null;
            int index = Integer.bitCount(bitmap & (mask - 1));
            return children[index].get(key, hash, shift + 5);
        }

        @Override
        public HamtNode put(ItemKey newKey, Sequence newValue, int newHash, int shift, Box<Boolean> added) {
            int mask = 1 << ((newHash >>> shift) & 0x1F);
            int index = Integer.bitCount(bitmap & (mask - 1));
            if ((bitmap & mask) == 0) {
                added.value = true;
                HamtNode[] newChildren = new HamtNode[children.length + 1];
                System.arraycopy(children, 0, newChildren, 0, index);
                newChildren[index] = new LeafNode(newKey, newValue, newHash);
                System.arraycopy(children, index, newChildren, index + 1, children.length - index);
                return new BitmapNode(bitmap | mask, newChildren);
            }
            HamtNode child = children[index];
            HamtNode updated = child.put(newKey, newValue, newHash, shift + 5, added);
            if (updated == child) return this;
            HamtNode[] newChildren = children.clone();
            newChildren[index] = updated;
            return new BitmapNode(bitmap, newChildren);
        }

        @Override
        public HamtNode remove(ItemKey key, int hash, int shift, Box<Boolean> removed) {
            int mask = 1 << ((hash >>> shift) & 0x1F);
            if ((bitmap & mask) == 0) {
                removed.value = false;
                return this;
            }
            int index = Integer.bitCount(bitmap & (mask - 1));
            HamtNode child = children[index];
            HamtNode updated = child.remove(key, hash, shift + 5, removed);
            if (!removed.value) return this;
            if (updated == EmptyNode.INSTANCE) {
                if (children.length == 1) {
                    return EmptyNode.INSTANCE;
                }
                if (children.length == 2 && shift > 0) {
                    HamtNode other = children[1 - index];
                    if (other instanceof LeafNode singleLeaf) {
                        return singleLeaf;
                    }
                }
                HamtNode[] newChildren = new HamtNode[children.length - 1];
                System.arraycopy(children, 0, newChildren, 0, index);
                System.arraycopy(children, index + 1, newChildren, index, children.length - index - 1);
                return new BitmapNode(bitmap & ~mask, newChildren);
            }
            HamtNode[] newChildren = children.clone();
            newChildren[index] = updated;
            return new BitmapNode(bitmap, newChildren);
        }

        @Override
        public void collectEntries(Map<ItemKey, Sequence> map) {
            for (HamtNode child : children) {
                child.collectEntries(map);
            }
        }
    }
}
