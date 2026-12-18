// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Compact open-addressing primitive {@code int -> V} hash map with power-of-two capacity,
 * Murmur3 key mixing, linear probing, and {@code null}-slot sentinel (values must be non-null).
 */
final class IntObjectHashMap<V> {

    private static final float LOAD_FACTOR = 0.7f;
    private static final int DEFAULT_CAPACITY = 16;
    private static final int MAX_CAPACITY = 1 << 30;

    private int[] keys;
    private Object[] values;
    private int size;
    private int threshold;

    IntObjectHashMap() {
        this(DEFAULT_CAPACITY);
    }

    IntObjectHashMap(int expectedEntries) {
        int desired = expectedEntries <= 0
                ? DEFAULT_CAPACITY
                : (int) Math.min(MAX_CAPACITY, (long) (expectedEntries / LOAD_FACTOR) + 1L);
        int cap = tableSizeFor(Math.max(DEFAULT_CAPACITY, desired));
        this.keys = new int[cap];
        this.values = new Object[cap];
        this.threshold = (int) (cap * LOAD_FACTOR);
    }

    @SuppressWarnings("unchecked")
    V get(int key) {
        int[] ks = this.keys;
        Object[] vs = this.values;
        int mask = ks.length - 1;
        int slot = mix(key) & mask;
        while (true) {
            Object v = vs[slot];
            if (v == null) {
                return null;
            }
            if (ks[slot] == key) {
                return (V) v;
            }
            slot = (slot + 1) & mask;
        }
    }

    /**
     * Probes for {@code key}. Returns a non-negative slot index if {@code key} is present,
     * or {@code ~emptySlot} (negative) identifying the first empty slot in the probe chain
     * where {@code key} can be inserted via {@link #insertAtEmptySlot(int, int, Object)}.
     */
    int findSlot(int key) {
        int[] ks = this.keys;
        Object[] vs = this.values;
        int mask = ks.length - 1;
        int slot = mix(key) & mask;
        while (true) {
            Object v = vs[slot];
            if (v == null) {
                return ~slot;
            }
            if (ks[slot] == key) {
                return slot;
            }
            slot = (slot + 1) & mask;
        }
    }

    @SuppressWarnings("unchecked")
    V valueAt(int slot) {
        return (V) values[slot];
    }

    void setValueAt(int slot, V value) {
        Objects.requireNonNull(value, "value must not be null");
        values[slot] = value;
    }

    void insertAtEmptySlot(int emptySlot, int key, V value) {
        Objects.requireNonNull(value, "value must not be null");
        keys[emptySlot] = key;
        values[emptySlot] = value;
        if (++size >= threshold) {
            rehash();
        }
    }

    @SuppressWarnings("unchecked")
    V put(int key, V value) {
        Objects.requireNonNull(value, "value must not be null");
        int mask = keys.length - 1;
        int slot = mix(key) & mask;
        while (true) {
            Object existing = values[slot];
            if (existing == null) {
                keys[slot] = key;
                values[slot] = value;
                if (++size >= threshold) {
                    rehash();
                }
                return null;
            }
            if (keys[slot] == key) {
                values[slot] = value;
                return (V) existing;
            }
            slot = (slot + 1) & mask;
        }
    }

    @SuppressWarnings("unchecked")
    V putIfAbsent(int key, V value) {
        Objects.requireNonNull(value, "value must not be null");
        int mask = keys.length - 1;
        int slot = mix(key) & mask;
        while (true) {
            Object existing = values[slot];
            if (existing == null) {
                keys[slot] = key;
                values[slot] = value;
                if (++size >= threshold) {
                    rehash();
                }
                return null;
            }
            if (keys[slot] == key) {
                return (V) existing;
            }
            slot = (slot + 1) & mask;
        }
    }

    int size() {
        return size;
    }

    @SuppressWarnings("unchecked")
    void forEachValue(Consumer<V> action) {
        Object[] vals = this.values;
        for (int i = 0, len = vals.length; i < len; i++) {
            Object v = vals[i];
            if (v != null) {
                action.accept((V) v);
            }
        }
    }

    private void rehash() {
        int oldCap = keys.length;
        if (oldCap >= MAX_CAPACITY) {
            threshold = Integer.MAX_VALUE;
            return;
        }
        int newCap = oldCap << 1;
        int[] newKeys = new int[newCap];
        Object[] newValues = new Object[newCap];
        int mask = newCap - 1;
        for (int i = 0; i < oldCap; i++) {
            Object v = values[i];
            if (v != null) {
                int k = keys[i];
                int slot = mix(k) & mask;
                while (newValues[slot] != null) {
                    slot = (slot + 1) & mask;
                }
                newKeys[slot] = k;
                newValues[slot] = v;
            }
        }
        this.keys = newKeys;
        this.values = newValues;
        this.threshold = (int) (newCap * LOAD_FACTOR);
    }

    private static int mix(int k) {
        k ^= (k >>> 16);
        k *= 0x85ebca6b;
        k ^= (k >>> 13);
        k *= 0xc2b2ae35;
        return k ^ (k >>> 16);
    }

    private static int tableSizeFor(int cap) {
        int n = Integer.highestOneBit(Math.max(cap - 1, 1)) << 1;
        return Math.min(Math.max(n, DEFAULT_CAPACITY), MAX_CAPACITY);
    }
}
