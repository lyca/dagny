// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import java.util.Arrays;

/**
 * Compact, insertion-ordered pending attribute buffer backed by flat parallel arrays.
 * Eliminates per-attribute {@code LinkedHashMap$Entry} allocations during XML serialization
 * while preserving last-write-wins attribute overwrite semantics and supporting zero-copy
 * {@link CharSequence} values.
 */
final class PendingAttributeList {

    private static final int INITIAL_CAPACITY = 8;

    private String[] names = new String[INITIAL_CAPACITY];
    private CharSequence[] values = new CharSequence[INITIAL_CAPACITY];
    private int size;

    int size() {
        return size;
    }

    boolean isEmpty() {
        return size == 0;
    }

    String name(int index) {
        return names[index];
    }

    CharSequence value(int index) {
        return values[index];
    }

    boolean containsKey(String name) {
        return indexOf(name) >= 0;
    }

    CharSequence get(String name) {
        int idx = indexOf(name);
        return idx >= 0 ? values[idx] : null;
    }

    String getString(String name) {
        CharSequence val = get(name);
        return val != null ? val.toString() : null;
    }

    void put(String name, CharSequence value) {
        int idx = indexOf(name);
        if (idx >= 0) {
            values[idx] = value;
            return;
        }
        int s = size;
        if (s == names.length) {
            int newCap = s << 1;
            names = Arrays.copyOf(names, newCap);
            values = Arrays.copyOf(values, newCap);
        }
        names[s] = name;
        values[s] = value;
        size = s + 1;
    }

    void remove(String name) {
        int idx = indexOf(name);
        if (idx < 0) {
            return;
        }
        int last = --size;
        if (idx < last) {
            System.arraycopy(names, idx + 1, names, idx, last - idx);
            System.arraycopy(values, idx + 1, values, idx, last - idx);
        }
        names[last] = null;
        values[last] = null;
    }

    void clear() {
        int s = size;
        if (s > 0) {
            for (int i = 0; i < s; i++) {
                names[i] = null;
                values[i] = null;
            }
            size = 0;
        }
    }

    private int indexOf(String name) {
        String[] ns = this.names;
        int s = this.size;
        for (int i = 0; i < s; i++) {
            String k = ns[i];
            if (k == name || (k != null && k.equals(name))) {
                return i;
            }
        }
        return -1;
    }
}
