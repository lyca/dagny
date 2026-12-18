// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.CodepointCollation;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Canonical XDM-compliant O(1) hash bucket index supporting single and composite keys,
 * collations, dual-bucket float rounding boundaries, configurable NaN semantics,
 * and insertion-order preservation.
 */
public final class XdmKeyIndex<V> {

    /**
     * Read-only view of an index entry supporting inline primitive {@code int} single-hit storage
     * ({@code !hasValue()}) alongside promoted multi-hit containers ({@code hasValue()}).
     */
    public interface Slot<V> {
        boolean hasValue();
        int intValue();
        V value();
    }

    @FunctionalInterface
    public interface IntPairFactory<V> {
        V create(int first, int second);
    }

    @FunctionalInterface
    public interface IntValueAppender<V> {
        void add(V bucket, int value);
    }

    private static final class Entry<V> implements Slot<V> {
        final Item singleKey;
        final Sequence compositeKey;
        final int index;
        V value;

        Entry(Item singleKey, Sequence compositeKey, int index, V value) {
            this.singleKey = singleKey;
            this.compositeKey = compositeKey;
            this.index = index;
            this.value = value;
        }

        @Override
        public boolean hasValue() {
            return value != null;
        }

        @Override
        public int intValue() {
            return index;
        }

        @Override
        public V value() {
            return value;
        }
    }

    private static final int STRING_HASH_SEED = 2 * 0x9E3779B9;

    private final Collation collation;
    private final boolean isCodepointCollation;
    private final boolean nanEqualsNan;
    private final List<Entry<V>> entries;
    private final List<V> values;
    private final List<V> unmodifiableValues;
    private final IntObjectHashMap<Object> primaryBuckets;
    private int size;

    // Lazy secondary float-quantized index for mixed xs:float vs xs:integer/xs:decimal rounding boundaries.
    private IntObjectHashMap<Object> floatBuckets;
    private boolean hasFloat;
    private boolean hasInexactForFloat;
    private ZoneOffset implicitTz;
    private final Supplier<ZoneOffset> implicitTzSupplier = () -> {
        if (implicitTz == null) implicitTz = BuiltInFunctions.currentImplicitZoneOffset();
        return implicitTz;
    };

    public XdmKeyIndex(Collation collation) {
        this(collation, true, true, 0);
    }

    public XdmKeyIndex(Collation collation, boolean nanEqualsNan) {
        this(collation, nanEqualsNan, true, 0);
    }

    public XdmKeyIndex(Collation collation, boolean nanEqualsNan, boolean trackInsertionOrder) {
        this(collation, nanEqualsNan, trackInsertionOrder, 0);
    }

    public XdmKeyIndex(Collation collation, boolean nanEqualsNan, boolean trackInsertionOrder, int expectedEntries) {
        this.isCodepointCollation = (collation == null || collation instanceof CodepointCollation);
        this.collation = this.isCodepointCollation ? null : collation;
        this.nanEqualsNan = nanEqualsNan;
        this.primaryBuckets = expectedEntries > 0 ? new IntObjectHashMap<>(expectedEntries) : new IntObjectHashMap<>();
        if (trackInsertionOrder) {
            this.entries = new ArrayList<>();
            this.values = new ArrayList<>();
            this.unmodifiableValues = Collections.unmodifiableList(this.values);
        } else {
            this.entries = null;
            this.values = null;
            this.unmodifiableValues = null;
        }
    }

    public List<V> values() {
        if (unmodifiableValues == null) {
            throw new UnsupportedOperationException("Insertion order is not tracked for this XdmKeyIndex");
        }
        return unmodifiableValues;
    }

    public int size() { return size; }
    public boolean isEmpty() { return size == 0; }

    public Slot<V> findSingleSlot(Item key) {
        if (key == null || (!nanEqualsNan && XdmKeyHashing.isNaN(key))) return null;
        return findSingleHit(key, itemHash(key, false));
    }

    public Slot<V> findCompositeSlot(Sequence keySeq) {
        if (keySeq == null || (!nanEqualsNan && XdmKeyHashing.containsNaN(keySeq))) return null;
        return findCompositeHit(keySeq, sequenceHash(keySeq, false));
    }

    /**
     * Associates a primitive {@code int} payload with a single key without boxing or allocating a
     * container on the first hit. Requires {@code trackInsertionOrder == false}.
     */
    public void addIntSingle(Item key, int intVal, IntPairFactory<V> promoter, IntValueAppender<V> appender) {
        Objects.requireNonNull(key, "key must not be null");
        if (entries != null) {
            throw new IllegalStateException("addIntSingle requires trackInsertionOrder == false");
        }
        if (!nanEqualsNan && key instanceof NumericItem ni && NumericOperations.isNaN(ni)) {
            return;
        }
        int hash = itemHash(key, false);
        int slot = primaryBuckets.findSlot(hash);
        if (slot >= 0) {
            Object bucket = primaryBuckets.valueAt(slot);
            Entry<V> hit = lookupSingle(bucket, key);
            if (hit != null) {
                recordIntHit(hit, intVal, promoter, appender);
                return;
            }
            if (key instanceof NumericItem ni) {
                Entry<V> floatHit = findSingleFloatFallback(ni);
                if (floatHit != null) {
                    recordIntHit(floatHit, intVal, promoter, appender);
                    return;
                }
            }
            Entry<V> created = new Entry<>(key, null, intVal, null);
            size++;
            appendBucketAtSlot(primaryBuckets, slot, bucket, created);
            afterInsertSingle(key, created);
            return;
        }
        if (key instanceof NumericItem ni) {
            Entry<V> floatHit = findSingleFloatFallback(ni);
            if (floatHit != null) {
                recordIntHit(floatHit, intVal, promoter, appender);
                return;
            }
        }
        Entry<V> created = new Entry<>(key, null, intVal, null);
        size++;
        primaryBuckets.insertAtEmptySlot(~slot, hash, created);
        afterInsertSingle(key, created);
    }

    /**
     * Associates a primitive {@code int} payload with a composite key without boxing or allocating a
     * container on the first hit. Requires {@code trackInsertionOrder == false}.
     */
    public void addIntComposite(Sequence keySeq, int intVal, IntPairFactory<V> promoter, IntValueAppender<V> appender) {
        Objects.requireNonNull(keySeq, "keySeq must not be null");
        if (entries != null) {
            throw new IllegalStateException("addIntComposite requires trackInsertionOrder == false");
        }
        if (!nanEqualsNan && XdmKeyHashing.containsNaN(keySeq)) {
            return;
        }
        int hash = sequenceHash(keySeq, false);
        int slot = primaryBuckets.findSlot(hash);
        if (slot >= 0) {
            Object bucket = primaryBuckets.valueAt(slot);
            Entry<V> hit = lookupComposite(bucket, keySeq);
            if (hit != null) {
                recordIntHit(hit, intVal, promoter, appender);
                return;
            }
            Entry<V> floatHit = findCompositeFloatFallback(keySeq);
            if (floatHit != null) {
                recordIntHit(floatHit, intVal, promoter, appender);
                return;
            }
            Entry<V> created = new Entry<>(null, keySeq, intVal, null);
            size++;
            appendBucketAtSlot(primaryBuckets, slot, bucket, created);
            afterInsertComposite(keySeq, created);
            return;
        }
        Entry<V> floatHit = findCompositeFloatFallback(keySeq);
        if (floatHit != null) {
            recordIntHit(floatHit, intVal, promoter, appender);
            return;
        }
        Entry<V> created = new Entry<>(null, keySeq, intVal, null);
        size++;
        primaryBuckets.insertAtEmptySlot(~slot, hash, created);
        afterInsertComposite(keySeq, created);
    }

    private static <V> void recordIntHit(Entry<V> hit, int intVal, IntPairFactory<V> promoter, IntValueAppender<V> appender) {
        V existing = hit.value;
        if (existing != null) {
            appender.add(existing, intVal);
        } else if (hit.index != intVal) {
            hit.value = promoter.create(hit.index, intVal);
        }
    }

    public V findSingle(Item key) {
        if (key == null || (!nanEqualsNan && XdmKeyHashing.isNaN(key))) return null;
        Entry<V> hit = findSingleHit(key, itemHash(key, false));
        return hit != null ? hit.value : null;
    }

    public V putSingle(Item key, V value) {
        Objects.requireNonNull(key, "key must not be null");
        if (!nanEqualsNan && XdmKeyHashing.isNaN(key)) {
            appendEntry(key, null, value);
            return null;
        }
        int hash = itemHash(key, false);
        int slot = primaryBuckets.findSlot(hash);
        if (slot >= 0) {
            Object bucket = primaryBuckets.valueAt(slot);
            Entry<V> hit = lookupSingle(bucket, key);
            if (hit != null) return replaceValue(hit, value);
            if (key instanceof NumericItem ni) {
                Entry<V> floatHit = findSingleFloatFallback(ni);
                if (floatHit != null) return replaceValue(floatHit, value);
            }
            Entry<V> created = appendEntry(key, null, value);
            appendBucketAtSlot(primaryBuckets, slot, bucket, created);
            afterInsertSingle(key, created);
            return null;
        }
        if (key instanceof NumericItem ni) {
            Entry<V> floatHit = findSingleFloatFallback(ni);
            if (floatHit != null) return replaceValue(floatHit, value);
        }
        Entry<V> created = appendEntry(key, null, value);
        primaryBuckets.insertAtEmptySlot(~slot, hash, created);
        afterInsertSingle(key, created);
        return null;
    }

    public V findOrComputeSingle(Item key, Function<Item, V> mappingFunction) {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(mappingFunction, "mappingFunction must not be null");
        if (!nanEqualsNan && XdmKeyHashing.isNaN(key)) {
            V created = mappingFunction.apply(key);
            appendEntry(key, null, created);
            return created;
        }
        int hash = itemHash(key, false);
        Entry<V> hit = findSingleHit(key, hash);
        if (hit != null) return hit.value;
        V created = mappingFunction.apply(key);
        insertSingle(key, hash, created);
        return created;
    }

    public V findComposite(Sequence keySeq) {
        if (keySeq == null || (!nanEqualsNan && XdmKeyHashing.containsNaN(keySeq))) return null;
        Entry<V> hit = findCompositeHit(keySeq, sequenceHash(keySeq, false));
        return hit != null ? hit.value : null;
    }

    public V putComposite(Sequence keySeq, V value) {
        Objects.requireNonNull(keySeq, "keySeq must not be null");
        if (!nanEqualsNan && XdmKeyHashing.containsNaN(keySeq)) {
            appendEntry(null, keySeq, value);
            return null;
        }
        int hash = sequenceHash(keySeq, false);
        int slot = primaryBuckets.findSlot(hash);
        if (slot >= 0) {
            Object bucket = primaryBuckets.valueAt(slot);
            Entry<V> hit = lookupComposite(bucket, keySeq);
            if (hit != null) return replaceValue(hit, value);
            Entry<V> floatHit = findCompositeFloatFallback(keySeq);
            if (floatHit != null) return replaceValue(floatHit, value);
            Entry<V> created = appendEntry(null, keySeq, value);
            appendBucketAtSlot(primaryBuckets, slot, bucket, created);
            afterInsertComposite(keySeq, created);
            return null;
        }
        Entry<V> floatHit = findCompositeFloatFallback(keySeq);
        if (floatHit != null) return replaceValue(floatHit, value);
        Entry<V> created = appendEntry(null, keySeq, value);
        primaryBuckets.insertAtEmptySlot(~slot, hash, created);
        afterInsertComposite(keySeq, created);
        return null;
    }

    public V findOrComputeComposite(Sequence keySeq, Function<Sequence, V> mappingFunction) {
        Objects.requireNonNull(keySeq, "keySeq must not be null");
        Objects.requireNonNull(mappingFunction, "mappingFunction must not be null");
        if (!nanEqualsNan && XdmKeyHashing.containsNaN(keySeq)) {
            V created = mappingFunction.apply(keySeq);
            appendEntry(null, keySeq, created);
            return created;
        }
        int hash = sequenceHash(keySeq, false);
        Entry<V> hit = findCompositeHit(keySeq, hash);
        if (hit != null) return hit.value;
        V created = mappingFunction.apply(keySeq);
        insertComposite(keySeq, hash, created);
        return created;
    }

    private Entry<V> findSingleHit(Item key, int hash) {
        Entry<V> hit = lookupSingle(primaryBuckets.get(hash), key);
        if (hit != null) return hit;
        if (key instanceof NumericItem ni) {
            return findSingleFloatFallback(ni);
        }
        return null;
    }

    private Entry<V> findSingleFloatFallback(NumericItem ni) {
        if ((ni instanceof FloatValue && hasInexactForFloat)
                || (hasFloat && XdmKeyHashing.isExactNumericType(ni) && XdmKeyHashing.isDoubleFloatMismatch(ni))) {
            ensureFloatBuckets();
            return lookupSingle(floatBuckets.get(itemHash(ni, true)), ni);
        }
        return null;
    }

    private Entry<V> findCompositeHit(Sequence keySeq, int hash) {
        Entry<V> hit = lookupComposite(primaryBuckets.get(hash), keySeq);
        if (hit != null) return hit;
        return findCompositeFloatFallback(keySeq);
    }

    private Entry<V> findCompositeFloatFallback(Sequence keySeq) {
        if (!hasFloat && !hasInexactForFloat) {
            return null;
        }
        boolean keyHasFloat = false;
        boolean keyHasMismatch = false;
        for (int i = 0, len = keySeq.size(); i < len; i++) {
            Item item = keySeq.itemAt(i);
            if (item instanceof FloatValue) keyHasFloat = true;
            else if (item instanceof NumericItem ni && XdmKeyHashing.isExactNumericType(ni) && XdmKeyHashing.isDoubleFloatMismatch(ni)) keyHasMismatch = true;
        }
        if ((keyHasFloat && hasInexactForFloat) || (keyHasMismatch && hasFloat)) {
            ensureFloatBuckets();
            return lookupComposite(floatBuckets.get(sequenceHash(keySeq, true)), keySeq);
        }
        return null;
    }

    private Entry<V> appendEntry(Item singleKey, Sequence compositeKey, V value) {
        int idx = size++;
        Entry<V> created = new Entry<>(singleKey, compositeKey, idx, value);
        if (entries != null) {
            entries.add(created);
            values.add(value);
        }
        return created;
    }

    private V replaceValue(Entry<V> entry, V newValue) {
        V prev = entry.value;
        entry.value = newValue;
        if (values != null) {
            values.set(entry.index, newValue);
        }
        return prev;
    }

    private void insertSingle(Item key, int hash, V value) {
        Entry<V> created = appendEntry(key, null, value);
        putBucket(primaryBuckets, hash, created);
        afterInsertSingle(key, created);
    }

    private void insertComposite(Sequence keySeq, int hash, V value) {
        Entry<V> created = appendEntry(null, keySeq, value);
        putBucket(primaryBuckets, hash, created);
        afterInsertComposite(keySeq, created);
    }

    private void afterInsertSingle(Item key, Entry<V> created) {
        if (key instanceof NumericItem ni) {
            trackFloatFlagsNumeric(ni);
            if (floatBuckets != null) {
                putBucket(floatBuckets, itemHash(ni, true), created);
            }
        }
    }

    private void afterInsertComposite(Sequence keySeq, Entry<V> created) {
        for (int i = 0, len = keySeq.size(); i < len; i++) {
            if (keySeq.itemAt(i) instanceof NumericItem ni) {
                trackFloatFlagsNumeric(ni);
            }
        }
        if (floatBuckets != null) {
            putBucket(floatBuckets, sequenceHash(keySeq, true), created);
        }
    }

    private void trackFloatFlagsNumeric(NumericItem ni) {
        if (ni instanceof FloatValue) hasFloat = true;
        else if (XdmKeyHashing.isExactNumericType(ni) && XdmKeyHashing.isDoubleFloatMismatch(ni)) hasInexactForFloat = true;
    }

    @SuppressWarnings("unchecked")
    private Entry<V> lookupSingle(Object bucket, Item key) {
        if (bucket == null) return null;
        if (bucket instanceof Entry<?> raw) {
            Entry<V> e = (Entry<V>) raw;
            return e.singleKey != null && singleKeysEqual(e.singleKey, key) ? e : null;
        }
        for (Entry<V> e : (List<Entry<V>>) bucket) {
            if (e.singleKey != null && singleKeysEqual(e.singleKey, key)) return e;
        }
        return null;
    }

    private boolean singleKeysEqual(Item k1, Item k2) {
        if (isCodepointCollation) {
            if (k1 instanceof UntypedAtomic u1) {
                if (k2 instanceof UntypedAtomic u2) {
                    return u1.value().equals(u2.value());
                }
                if (k2 instanceof StringValue s2) {
                    return u1.value().equals(s2.value());
                }
            } else if (k1 instanceof StringValue s1) {
                if (k2 instanceof StringValue s2) {
                    return s1.value().equals(s2.value());
                }
                if (k2 instanceof UntypedAtomic u2) {
                    return s1.value().equals(u2.value());
                }
            }
        }
        return XdmKeyEquality.itemsEqual(k1, k2, collation, nanEqualsNan);
    }

    @SuppressWarnings("unchecked")
    private Entry<V> lookupComposite(Object bucket, Sequence keySeq) {
        if (bucket == null) return null;
        if (bucket instanceof Entry<?> raw) {
            Entry<V> e = (Entry<V>) raw;
            return e.compositeKey != null && XdmKeyEquality.sequencesEqual(e.compositeKey, keySeq, collation, nanEqualsNan) ? e : null;
        }
        for (Entry<V> e : (List<Entry<V>>) bucket) {
            if (e.compositeKey != null && XdmKeyEquality.sequencesEqual(e.compositeKey, keySeq, collation, nanEqualsNan)) return e;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private void ensureFloatBuckets() {
        if (floatBuckets != null) return;
        floatBuckets = new IntObjectHashMap<>(size);
        if (entries != null) {
            for (Entry<V> e : entries) {
                indexIntoFloatBuckets(e);
            }
        } else {
            primaryBuckets.forEachValue(bucket -> {
                if (bucket instanceof Entry<?> raw) {
                    indexIntoFloatBuckets((Entry<V>) raw);
                } else {
                    List<Entry<V>> list = (List<Entry<V>>) bucket;
                    for (int i = 0, n = list.size(); i < n; i++) {
                        indexIntoFloatBuckets(list.get(i));
                    }
                }
            });
        }
    }

    private void indexIntoFloatBuckets(Entry<V> e) {
        if (e.compositeKey != null && (nanEqualsNan || !XdmKeyHashing.containsNaN(e.compositeKey))) {
            putBucket(floatBuckets, sequenceHash(e.compositeKey, true), e);
        } else if (e.singleKey instanceof NumericItem k && (nanEqualsNan || !NumericOperations.isNaN(k))) {
            putBucket(floatBuckets, itemHash(k, true), e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <V> void appendBucketAtSlot(IntObjectHashMap<Object> map, int slot, Object existing, Entry<V> entry) {
        if (existing instanceof Entry<?> first) {
            List<Entry<V>> list = new ArrayList<>(4);
            list.add((Entry<V>) first);
            list.add(entry);
            map.setValueAt(slot, list);
        } else {
            ((List<Entry<V>>) existing).add(entry);
        }
    }

    @SuppressWarnings("unchecked")
    private static <V> void putBucket(IntObjectHashMap<Object> map, int hash, Entry<V> entry) {
        int slot = map.findSlot(hash);
        if (slot < 0) {
            map.insertAtEmptySlot(~slot, hash, entry);
            return;
        }
        appendBucketAtSlot(map, slot, map.valueAt(slot), entry);
    }

    private int itemHash(Item item, boolean useFloat) {
        if (!useFloat && isCodepointCollation) {
            if (item instanceof UntypedAtomic ua) {
                return mixStringHash(ua.value());
            }
            if (item instanceof StringValue sv) {
                return mixStringHash(sv.value());
            }
        }
        return XdmKeyHashing.itemHash(item, collation, implicitTzSupplier, useFloat);
    }

    private static int mixStringHash(String s) {
        int h = STRING_HASH_SEED ^ s.hashCode();
        return h ^ (h >>> 16);
    }

    private int sequenceHash(Sequence seq, boolean useFloat) {
        return XdmKeyHashing.sequenceHash(seq, collation, implicitTzSupplier, useFloat);
    }
}
