// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Arrays;

/**
 * Cached accumulator pre-descent ('before') and post-descent ('after') values
 * backed by dense {@link Sequence} arrays indexed directly by primitive node ID.
 */
public final class AccumulatorValues {

    private static final int DEFAULT_CAPACITY = 16;

    private Sequence[] before;
    private Sequence[] after;

    /**
     * Creates an {@code AccumulatorValues} table pre-sized for the given node count.
     *
     * @param nodeCount number of nodes in the backing {@link NodeStore}
     */
    public AccumulatorValues(int nodeCount) {
        int cap = Math.max(0, nodeCount);
        this.before = new Sequence[cap];
        this.after = new Sequence[cap];
    }

    /**
     * Creates an {@code AccumulatorValues} table with a small default capacity that grows dynamically.
     */
    public AccumulatorValues() {
        this(DEFAULT_CAPACITY);
    }

    /**
     * Returns the pre-descent ('before') accumulator value for {@code nodeId},
     * or {@code null} if not populated or out of bounds (including virtual namespace / synthetic IDs).
     */
    public Sequence getBefore(int nodeId) {
        if (nodeId < 0 || nodeId >= before.length) {
            return null;
        }
        return before[nodeId];
    }

    /**
     * Stores the pre-descent ('before') accumulator value for {@code nodeId}.
     * Virtual namespace IDs, synthetic IDs, and negative IDs are ignored.
     */
    public void setBefore(int nodeId, Sequence value) {
        if (nodeId < 0 || NodeStore.isVirtualNamespace(nodeId) || TransientNodeRegistry.isSyntheticId(nodeId)) {
            return;
        }
        if (nodeId >= before.length) {
            before = grow(before, nodeId + 1);
        }
        before[nodeId] = value != null ? value : Sequence.empty();
    }

    /**
     * Returns {@code true} if a pre-descent ('before') value is cached for {@code nodeId}.
     */
    public boolean hasBefore(int nodeId) {
        return getBefore(nodeId) != null;
    }

    /**
     * Returns the post-descent ('after') accumulator value for {@code nodeId},
     * or {@code null} if not populated or out of bounds (including virtual namespace / synthetic IDs).
     */
    public Sequence getAfter(int nodeId) {
        if (nodeId < 0 || nodeId >= after.length) {
            return null;
        }
        return after[nodeId];
    }

    /**
     * Stores the post-descent ('after') accumulator value for {@code nodeId}.
     * Virtual namespace IDs, synthetic IDs, and negative IDs are ignored.
     */
    public void setAfter(int nodeId, Sequence value) {
        if (nodeId < 0 || NodeStore.isVirtualNamespace(nodeId) || TransientNodeRegistry.isSyntheticId(nodeId)) {
            return;
        }
        if (nodeId >= after.length) {
            after = grow(after, nodeId + 1);
        }
        after[nodeId] = value != null ? value : Sequence.empty();
    }

    /**
     * Returns {@code true} if a post-descent ('after') value is cached for {@code nodeId}.
     */
    public boolean hasAfter(int nodeId) {
        return getAfter(nodeId) != null;
    }

    /**
     * Returns the current slot capacity of the dense backing arrays.
     */
    public int size() {
        return Math.max(before.length, after.length);
    }

    private static Sequence[] grow(Sequence[] array, int minCapacity) {
        int oldCap = array.length;
        int newCap = oldCap == 0 ? Math.max(DEFAULT_CAPACITY, minCapacity) : oldCap + (oldCap >> 1);
        if (newCap < minCapacity) {
            newCap = minCapacity;
        }
        return Arrays.copyOf(array, newCap);
    }
}
