// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import java.util.IdentityHashMap;
import java.util.Objects;

/**
 * Identity-based lookup table mapping compiled auxiliary instruction holders
 * (such as {@code KeyDefinition} or {@code AccumulatorRule}) to their compiled
 * body, XPath expression, and pattern method indices on {@link CompiledStylesheet}.
 */
public final class CompiledBodyIndexTable {

    private final IdentityHashMap<Object, Integer> indices;
    private final IdentityHashMap<Object, int[]> xpathIndices;
    private final IdentityHashMap<Object, Integer> patternIndices;

    public CompiledBodyIndexTable(IdentityHashMap<Object, Integer> indices) {
        this(indices, new IdentityHashMap<>(), new IdentityHashMap<>());
    }

    public CompiledBodyIndexTable(
            IdentityHashMap<Object, Integer> indices,
            IdentityHashMap<Object, int[]> xpathIndices,
            IdentityHashMap<Object, Integer> patternIndices
    ) {
        this.indices = new IdentityHashMap<>(Objects.requireNonNull(indices, "indices must not be null"));
        this.xpathIndices = xpathIndices != null ? new IdentityHashMap<>(xpathIndices) : new IdentityHashMap<>();
        this.patternIndices = patternIndices != null ? new IdentityHashMap<>(patternIndices) : new IdentityHashMap<>();
    }

    public int indexOf(Object key) {
        return key != null ? indices.getOrDefault(key, -1) : -1;
    }

    public int xpathIndexOf(Object key, int slot) {
        if (key == null || slot < 0) {
            return -1;
        }
        int[] slots = xpathIndices.get(key);
        return (slots != null && slot < slots.length) ? slots[slot] : -1;
    }

    public int patternIndexOf(Object key) {
        return key != null ? patternIndices.getOrDefault(key, -1) : -1;
    }
}
