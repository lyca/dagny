package de.lyca.dagny.runtime.xdm;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Represents an XPath 3.1 Map Item (map(*)).
 * A map is also a FunctionItem with arity 1.
 */
public final class MapItem implements FunctionItem {

    public static final MapItem EMPTY = new MapItem(Collections.emptyMap());

    private final Map<ItemKey, Sequence> entries;

    public MapItem(Map<ItemKey, Sequence> entries) {
        this.entries = entries != null ? Collections.unmodifiableMap(new LinkedHashMap<>(entries)) : Collections.emptyMap();
    }

    public static MapItem of(Item key, Sequence value) {
        return EMPTY.put(key, value);
    }

    public static MapItem of(Map<Item, Sequence> map) {
        if (map == null || map.isEmpty()) return EMPTY;
        MapItem result = EMPTY;
        for (Map.Entry<Item, Sequence> entry : map.entrySet()) {
            result = result.put(entry.getKey(), entry.getValue());
        }
        return result;
    }


    public Sequence get(Item key) {
        if (key == null) return EmptySequence.INSTANCE;
        Sequence seq = entries.get(new ItemKey(key));
        return seq != null ? seq : EmptySequence.INSTANCE;
    }

    public MapItem put(Item key, Sequence value) {
        if (key == null) {
            throw new IllegalArgumentException("XPTY0004: Map key cannot be empty/null");
        }
        Map<ItemKey, Sequence> newEntries = new LinkedHashMap<>(entries);
        newEntries.put(new ItemKey(key), value != null ? value : EmptySequence.INSTANCE);
        return new MapItem(newEntries);
    }

    public MapItem remove(Item key) {
        if (key == null || !entries.containsKey(new ItemKey(key))) {
            return this;
        }
        Map<ItemKey, Sequence> newEntries = new LinkedHashMap<>(entries);
        newEntries.remove(new ItemKey(key));
        return new MapItem(newEntries);
    }

    public boolean contains(Item key) {
        if (key == null) return false;
        return entries.containsKey(new ItemKey(key));
    }

    @Override
    public int size() {
        return 1;
    }

    public int mapSize() {
        return entries.size();
    }

    public boolean isEmptyMap() {
        return entries.isEmpty();
    }

    public Set<Item> keys() {
        Map<Item, Sequence> keyMap = new LinkedHashMap<>();
        for (ItemKey ik : entries.keySet()) {
            keyMap.put(ik.item, EmptySequence.INSTANCE);
        }
        return Collections.unmodifiableSet(keyMap.keySet());
    }

    public Map<ItemKey, Sequence> getEntries() {
        return entries;
    }

    public Map<Item, Sequence> asMap() {
        Map<Item, Sequence> map = new LinkedHashMap<>();
        for (var entry : entries.entrySet()) {
            map.put(entry.getKey().item, entry.getValue());
        }
        return Collections.unmodifiableMap(map);
    }

    @Override
    public Sequence invoke(List<Sequence> args) {
        if (args == null || args.size() != 1) {
            throw new IllegalArgumentException("XPTY0004: Map invocation requires exactly 1 argument (the key)");
        }
        Sequence argSeq = args.get(0);
        if (argSeq == null || argSeq.isEmpty()) {
            return EmptySequence.INSTANCE;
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
    public String stringValue() {
        throw new de.lyca.dagny.runtime.error.XsltTypeError("FOTY0013", "A map does not have a string value");
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        MapItem mapItem = (MapItem) o;
        return Objects.equals(entries, mapItem.entries);
    }

    @Override
    public int hashCode() {
        return Objects.hash(entries);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("map {");
        boolean first = true;
        for (var entry : entries.entrySet()) {
            if (!first) sb.append(", ");
            first = false;
            sb.append(entry.getKey().item).append(": ").append(entry.getValue());
        }
        sb.append("}");
        return sb.toString();
    }

    /**
     * Key wrapper implementing op:same-key equality for XPath 3.1.
     */
    public static final class ItemKey {
        private final Item item;

        public ItemKey(Item item) {
            Objects.requireNonNull(item, "Key item cannot be null");
            if (item instanceof NodeItem ni) {
                this.item = UntypedAtomic.of(ni.stringValue());
            } else {
                this.item = item;
            }
        }

        public Item item() {
            return item;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ItemKey other)) return false;
            if (item instanceof AtomicItem a1 && other.item instanceof AtomicItem a2) {
                // If both numeric, compare double values
                if (isNumeric(a1) && isNumeric(a2)) {
                    return Double.compare(asDouble(a1), asDouble(a2)) == 0;
                }
                if (a1 instanceof DateTimeValue dt1 && a2 instanceof DateTimeValue dt2) {
                    boolean tz1 = dt1.rawString() != null && hasTz(dt1.rawString());
                    boolean tz2 = dt2.rawString() != null && hasTz(dt2.rawString());
                    if (tz1 != tz2) return false;
                } else if (a1 instanceof DateValue d1 && a2 instanceof DateValue d2) {
                    boolean tz1 = d1.rawString() != null && hasTz(d1.rawString());
                    boolean tz2 = d2.rawString() != null && hasTz(d2.rawString());
                    if (tz1 != tz2) return false;
                } else if (a1 instanceof TimeValue t1 && a2 instanceof TimeValue t2) {
                    boolean tz1 = t1.rawString() != null && hasTz(t1.rawString());
                    boolean tz2 = t2.rawString() != null && hasTz(t2.rawString());
                    if (tz1 != tz2) return false;
                }
                return a1.stringValue().equals(a2.stringValue());
            }
            return item.equals(other.item);
        }

        @Override
        public int hashCode() {
            if (item instanceof AtomicItem a && isNumeric(a)) {
                return Double.hashCode(asDouble(a));
            }
            return item instanceof AtomicItem a ? a.stringValue().hashCode() : item.hashCode();
        }

        private static boolean hasTz(String s) {
            return s.endsWith("Z") || s.contains("+") || s.lastIndexOf('-') > 10;
        }

        private static boolean isNumeric(AtomicItem a) {
            return a instanceof IntegerValue || a instanceof DecimalValue ||
                    a instanceof DoubleValue || a instanceof FloatValue;
        }

        private static double asDouble(AtomicItem a) {
            if (a instanceof IntegerValue iv) return iv.asLong();
            if (a instanceof DecimalValue dv) return dv.value().doubleValue();
            if (a instanceof DoubleValue dbv) return dbv.value();
            if (a instanceof FloatValue fv) return fv.value();
            return 0.0;
        }
    }
}
