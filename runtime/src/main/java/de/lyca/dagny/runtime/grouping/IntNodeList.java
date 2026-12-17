// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.grouping;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.TransientNodeRegistry;

import java.util.Arrays;

/**
 * Primitive growing {@code int[]} node ID list for {@code xsl:for-each-group} buckets.
 * Tracks document-order monotonicity and absence of synthetic/virtual-namespace IDs so
 * {@code current-group()} can construct canonical {@code NodeSequence}s without boxing or copying.
 */
public final class IntNodeList {

    private static final int[] EMPTY = new int[0];

    private int[] ids;
    private int size;
    private boolean canonical = true;
    private boolean hasSynthetic;

    public IntNodeList() {
        this.ids = EMPTY;
    }

    public IntNodeList(int initialCapacity) {
        this.ids = initialCapacity > 0 ? new int[initialCapacity] : EMPTY;
    }

    private IntNodeList(int[] ids, int size, boolean canonical, boolean hasSynthetic) {
        this.ids = ids;
        this.size = size;
        this.canonical = canonical;
        this.hasSynthetic = hasSynthetic;
    }

    public static IntNodeList of(int[] nodeIds) {
        if (nodeIds == null || nodeIds.length == 0) {
            return new IntNodeList();
        }
        boolean canon = true;
        boolean synth = false;
        int prev = Integer.MIN_VALUE;
        for (int i = 0; i < nodeIds.length; i++) {
            int id = nodeIds[i];
            if (TransientNodeRegistry.isSyntheticId(id)) {
                synth = true;
                canon = false;
            } else if (NodeStore.isVirtualNamespace(id)) {
                canon = false;
            } else if (i > 0 && id <= prev) {
                canon = false;
            }
            prev = id;
        }
        return new IntNodeList(nodeIds, nodeIds.length, canon, synth);
    }

    public void add(int nodeId) {
        if (TransientNodeRegistry.isSyntheticId(nodeId)) {
            hasSynthetic = true;
            canonical = false;
        } else if (NodeStore.isVirtualNamespace(nodeId)) {
            canonical = false;
        } else if (size > 0 && nodeId <= ids[size - 1]) {
            canonical = false;
        }
        if (size == ids.length) {
            ids = size == 0 ? new int[4] : Arrays.copyOf(ids, size << 1);
        }
        ids[size++] = nodeId;
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public int get(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
        }
        return ids[index];
    }

    public int[] rawIds() {
        return ids;
    }

    public boolean isCanonical() {
        return canonical;
    }

    public boolean hasSynthetic() {
        return hasSynthetic;
    }

    public int[] toArray() {
        if (size == 0) {
            return EMPTY;
        }
        return size == ids.length ? ids : Arrays.copyOf(ids, size);
    }
}
