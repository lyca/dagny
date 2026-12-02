// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import java.util.Objects;

/**
 * High-performance primitive int-to-object map using open addressing and linear probing.
 * Avoids {@link Integer} boxing and allocations during lookup.
 *
 * @param <V> value type
 */
public final class Int2ObjectMap<V> {

    private static final int DEFAULT_CAPACITY = 8;
    private static final float LOAD_FACTOR = 0.75f;

    private int[] keys;
    private Object[] values;
    private int size;
    private int threshold;

    public Int2ObjectMap() {
        this(DEFAULT_CAPACITY);
    }

    public Int2ObjectMap(int expectedCapacity) {
        int cap = tableSizeFor(Math.max(expectedCapacity, 4));
        this.keys = new int[cap];
        this.values = new Object[cap];
        this.size = 0;
        this.threshold = (int) (cap * LOAD_FACTOR);
    }

    private static int tableSizeFor(int cap) {
        int n = cap - 1;
        n |= n >>> 1;
        n |= n >>> 2;
        n |= n >>> 4;
        n |= n >>> 8;
        n |= n >>> 16;
        return (n < 0) ? 1 : (n >= 1 << 30) ? 1 << 30 : n + 1;
    }

    private static int mix(int x) {
        int h = x * 0x9e3779b9;
        return h ^ (h >>> 16);
    }

    @SuppressWarnings("unchecked")
    public V get(int key) {
        int mask = keys.length - 1;
        int idx = mix(key) & mask;
        while (values[idx] != null) {
            if (keys[idx] == key) {
                return (V) values[idx];
            }
            idx = (idx + 1) & mask;
        }
        return null;
    }

    public boolean containsKey(int key) {
        int mask = keys.length - 1;
        int idx = mix(key) & mask;
        while (values[idx] != null) {
            if (keys[idx] == key) {
                return true;
            }
            idx = (idx + 1) & mask;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public V put(int key, V value) {
        Objects.requireNonNull(value, "value must not be null");
        if (size >= threshold) {
            rehash(keys.length << 1);
        }
        int mask = keys.length - 1;
        int idx = mix(key) & mask;
        while (values[idx] != null) {
            if (keys[idx] == key) {
                V old = (V) values[idx];
                values[idx] = value;
                return old;
            }
            idx = (idx + 1) & mask;
        }
        keys[idx] = key;
        values[idx] = value;
        size++;
        return null;
    }

    private void rehash(int newCapacity) {
        int[] oldKeys = keys;
        Object[] oldValues = values;

        keys = new int[newCapacity];
        values = new Object[newCapacity];
        threshold = (int) (newCapacity * LOAD_FACTOR);
        int mask = newCapacity - 1;

        for (int i = 0; i < oldKeys.length; i++) {
            if (oldValues[i] != null) {
                int k = oldKeys[i];
                Object v = oldValues[i];
                int idx = mix(k) & mask;
                while (values[idx] != null) {
                    idx = (idx + 1) & mask;
                }
                keys[idx] = k;
                values[idx] = v;
            }
        }
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public int[] keys() {
        int[] result = new int[size];
        int count = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] != null) {
                result[count++] = keys[i];
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public void forEach(IntObjectConsumer<? super V> action) {
        Objects.requireNonNull(action, "action must not be null");
        for (int i = 0; i < values.length; i++) {
            if (values[i] != null) {
                action.accept(keys[i], (V) values[i]);
            }
        }
    }

    @FunctionalInterface
    public interface IntObjectConsumer<V> {
        void accept(int key, V value);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (int i = 0; i < values.length; i++) {
            if (values[i] != null) {
                if (!first) sb.append(", ");
                sb.append(keys[i]).append("=").append(values[i]);
                first = false;
            }
        }
        sb.append("}");
        return sb.toString();
    }
}
