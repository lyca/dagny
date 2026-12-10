// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Canonical XDM-compliant O(1) hash bucket index supporting single and composite keys,
 * collations, dual-bucket float rounding boundaries, configurable NaN semantics,
 * and insertion-order preservation.
 */
public final class XdmKeyIndex<V> {

    private static final class Entry<V> {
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
    }

    private final Collation collation;
    private final boolean nanEqualsNan;
    private final List<Entry<V>> entries = new ArrayList<>();
    private final List<V> values = new ArrayList<>();
    private final List<V> unmodifiableValues = Collections.unmodifiableList(values);
    private final Map<Integer, Object> primaryBuckets = new HashMap<>();

    // Lazy secondary float-quantized index for mixed xs:float vs xs:integer/xs:decimal rounding boundaries.
    private Map<Integer, Object> floatBuckets;
    private boolean hasFloat;
    private boolean hasInexactForFloat;
    private ZoneOffset implicitTz;
    private final Supplier<ZoneOffset> implicitTzSupplier = () -> {
        if (implicitTz == null) implicitTz = BuiltInFunctions.currentImplicitZoneOffset();
        return implicitTz;
    };

    public XdmKeyIndex(Collation collation) {
        this(collation, true);
    }

    public XdmKeyIndex(Collation collation, boolean nanEqualsNan) {
        this.collation = collation;
        this.nanEqualsNan = nanEqualsNan;
    }

    public List<V> values() { return unmodifiableValues; }
    public int size() { return values.size(); }
    public boolean isEmpty() { return values.isEmpty(); }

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
        Entry<V> hit = findSingleHit(key, hash);
        if (hit != null) return replaceValue(hit, value);
        insertSingle(key, hash, value);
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
        Entry<V> hit = findCompositeHit(keySeq, hash);
        if (hit != null) return replaceValue(hit, value);
        insertComposite(keySeq, hash, value);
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
        if (key instanceof NumericItem ni
                && ((ni instanceof FloatValue && hasInexactForFloat)
                        || (hasFloat && XdmKeyHashing.isExactNumericType(ni) && XdmKeyHashing.isDoubleFloatMismatch(ni)))) {
            ensureFloatBuckets();
            return lookupSingle(floatBuckets.get(itemHash(ni, true)), ni);
        }
        return null;
    }

    private Entry<V> findCompositeHit(Sequence keySeq, int hash) {
        Entry<V> hit = lookupComposite(primaryBuckets.get(hash), keySeq);
        if (hit != null) return hit;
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
        Entry<V> created = new Entry<>(singleKey, compositeKey, values.size(), value);
        entries.add(created);
        values.add(value);
        return created;
    }

    private V replaceValue(Entry<V> entry, V newValue) {
        V prev = entry.value;
        entry.value = newValue;
        values.set(entry.index, newValue);
        return prev;
    }

    private void insertSingle(Item key, int hash, V value) {
        Entry<V> created = appendEntry(key, null, value);
        putBucket(primaryBuckets, hash, created);
        trackFloatFlags(key);
        if (floatBuckets != null && key instanceof NumericItem) {
            putBucket(floatBuckets, itemHash(key, true), created);
        }
    }

    private void insertComposite(Sequence keySeq, int hash, V value) {
        Entry<V> created = appendEntry(null, keySeq, value);
        putBucket(primaryBuckets, hash, created);
        for (int i = 0, len = keySeq.size(); i < len; i++) trackFloatFlags(keySeq.itemAt(i));
        if (floatBuckets != null) putBucket(floatBuckets, sequenceHash(keySeq, true), created);
    }

    private void trackFloatFlags(Item item) {
        if (item instanceof FloatValue) hasFloat = true;
        else if (item instanceof NumericItem ni && XdmKeyHashing.isExactNumericType(ni) && XdmKeyHashing.isDoubleFloatMismatch(ni)) hasInexactForFloat = true;
    }

    @SuppressWarnings("unchecked")
    private Entry<V> lookupSingle(Object bucket, Item key) {
        if (bucket == null) return null;
        if (bucket instanceof Entry<?> raw) {
            Entry<V> e = (Entry<V>) raw;
            return e.singleKey != null && XdmKeyEquality.itemsEqual(e.singleKey, key, collation, nanEqualsNan) ? e : null;
        }
        for (Entry<V> e : (List<Entry<V>>) bucket) {
            if (e.singleKey != null && XdmKeyEquality.itemsEqual(e.singleKey, key, collation, nanEqualsNan)) return e;
        }
        return null;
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

    private void ensureFloatBuckets() {
        if (floatBuckets != null) return;
        floatBuckets = new HashMap<>();
        for (Entry<V> e : entries) {
            if (e.compositeKey != null && (nanEqualsNan || !XdmKeyHashing.containsNaN(e.compositeKey))) {
                putBucket(floatBuckets, sequenceHash(e.compositeKey, true), e);
            } else if (e.singleKey instanceof NumericItem k && (nanEqualsNan || !NumericOperations.isNaN(k))) {
                putBucket(floatBuckets, itemHash(k, true), e);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <V> void putBucket(Map<Integer, Object> map, int hash, Entry<V> entry) {
        Object existing = map.get(hash);
        if (existing == null) {
            map.put(hash, entry);
        } else if (existing instanceof Entry<?> first) {
            List<Entry<V>> list = new ArrayList<>(4);
            list.add((Entry<V>) first);
            list.add(entry);
            map.put(hash, list);
        } else {
            ((List<Entry<V>>) existing).add(entry);
        }
    }

    private int itemHash(Item item, boolean useFloat) {
        return XdmKeyHashing.itemHash(item, collation, implicitTzSupplier, useFloat);
    }

    private int sequenceHash(Sequence seq, boolean useFloat) {
        return XdmKeyHashing.sequenceHash(seq, collation, implicitTzSupplier, useFloat);
    }
}
