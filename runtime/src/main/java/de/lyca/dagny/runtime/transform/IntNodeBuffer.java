// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Arrays;
import java.util.function.IntConsumer;

/**
 * Compact primitive {@code int[]} accumulator implementing {@link IntConsumer} for zero-lambda
 * axis navigation in {@link PathRuntimeHelper}.
 */
final class IntNodeBuffer implements IntConsumer {

    int[] data;
    int size = 0;
    boolean strictlyAscending = true;
    boolean hasVirtualNs = false;

    IntNodeBuffer(int capacity) {
        this.data = new int[Math.max(capacity, 16)];
    }

    @Override
    public void accept(int value) {
        add(value);
    }

    void add(int value) {
        if (size == data.length) {
            data = Arrays.copyOf(data, Math.max(data.length * 2, 16));
        }
        if (NodeStore.isVirtualNamespace(value)) {
            hasVirtualNs = true;
            strictlyAscending = false;
        } else if (size > 0 && value <= data[size - 1]) {
            strictlyAscending = false;
        }
        data[size++] = value;
    }

    void addAll(int[] values, int len) {
        if (len <= 0) {
            return;
        }
        if (size + len > data.length) {
            data = Arrays.copyOf(data, Math.max(data.length * 2, size + len));
        }
        if (strictlyAscending) {
            int prev = size > 0 ? data[size - 1] : Integer.MIN_VALUE;
            for (int i = 0; i < len; i++) {
                int v = values[i];
                if (NodeStore.isVirtualNamespace(v)) {
                    hasVirtualNs = true;
                    strictlyAscending = false;
                    break;
                }
                if ((size > 0 || i > 0) && v <= prev) {
                    strictlyAscending = false;
                    break;
                }
                prev = v;
            }
        }
        if (!hasVirtualNs && !strictlyAscending) {
            for (int i = 0; i < len; i++) {
                if (NodeStore.isVirtualNamespace(values[i])) {
                    hasVirtualNs = true;
                    break;
                }
            }
        }
        System.arraycopy(values, 0, data, size, len);
        size += len;
    }

    Sequence toNodeSequence(NodeStore store, AxisKind axis, boolean singleContext) {
        if (size == 0) {
            return Sequence.empty();
        }
        if (size == 1) {
            return NodeSequence.ofSingle(store, data[0]);
        }
        if (strictlyAscending) {
            return NodeSequence.ofCanonical(store, trimIfOversized(data, size), size);
        }
        if (singleContext) {
            if (!hasVirtualNs && AxisNavigator.isReverseAxis(axis)) {
                reverseInPlace(data, size);
                return NodeSequence.ofCanonical(store, trimIfOversized(data, size), size);
            }
            if (axis == AxisKind.NAMESPACE && isStrictlyAscendingRawIds(data, size)) {
                return NodeSequence.ofCanonical(store, trimIfOversized(data, size), size);
            }
        }
        return NodeSequence.sortAndDeduplicate(store, data, size);
    }

    private static int[] trimIfOversized(int[] arr, int size) {
        return (arr.length > size * 2 && arr.length > 64) ? Arrays.copyOf(arr, size) : arr;
    }

    private static void reverseInPlace(int[] arr, int size) {
        for (int l = 0, r = size - 1; l < r; l++, r--) {
            int tmp = arr[l];
            arr[l] = arr[r];
            arr[r] = tmp;
        }
    }

    private static boolean isStrictlyAscendingRawIds(int[] arr, int size) {
        for (int i = 1; i < size; i++) {
            if (arr[i] <= arr[i - 1]) {
                return false;
            }
        }
        return true;
    }
}
