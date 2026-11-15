package de.lyca.dagny.runtime.transform;

import java.util.IdentityHashMap;
import java.util.Objects;

/**
 * Identity-based lookup table mapping compiled auxiliary instruction holders
 * (such as {@code KeyDefinition} or {@code AccumulatorRule}) to their compiled
 * body method index on {@link CompiledStylesheet}.
 */
public final class CompiledBodyIndexTable {

    private final IdentityHashMap<Object, Integer> indices;

    public CompiledBodyIndexTable(IdentityHashMap<Object, Integer> indices) {
        this.indices = new IdentityHashMap<>(Objects.requireNonNull(indices, "indices must not be null"));
    }

    public int indexOf(Object key) {
        return key != null ? indices.getOrDefault(key, -1) : -1;
    }
}
