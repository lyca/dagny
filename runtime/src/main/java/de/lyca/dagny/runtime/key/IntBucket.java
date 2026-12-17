// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.key;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.XdmKeyIndex;
import de.lyca.dagny.runtime.xdm.NodeSequence;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Primitive growing int bucket storing deduplicated node IDs in strict document order,
 * with O(log K) subtree range filtering and document-order merge utilities.
 */
final class IntBucket {

    static final int[] EMPTY_INT_ARRAY = new int[0];

    private int[] ids = EMPTY_INT_ARRAY;
    private int size;

    static IntBucket ofPair(int first, int second) {
        IntBucket bucket = new IntBucket();
        bucket.ids = new int[] { first, second, 0, 0 };
        bucket.size = 2;
        return bucket;
    }

    void add(int nodeId) {
        if (size > 0 && ids[size - 1] == nodeId) {
            return;
        }
        if (size == ids.length) {
            ids = size == 0 ? new int[1] : Arrays.copyOf(ids, size == 1 ? 4 : size * 2);
        }
        ids[size++] = nodeId;
    }

    int size() {
        return size;
    }

    int[] rawIds() {
        return ids;
    }

    int[] toArray() {
        if (size == 0) {
            return EMPTY_INT_ARRAY;
        }
        return size == ids.length ? ids : Arrays.copyOf(ids, size);
    }

    static boolean isNodeInSubtree(NodeStore store, int nodeId, int topNode, boolean hasVirtualNs) {
        if (NodeStore.isVirtualNamespace(topNode)) {
            return hasVirtualNs && nodeId == topNode;
        }
        int checkId = (hasVirtualNs && NodeStore.isVirtualNamespace(nodeId))
                ? store.getParent(nodeId)
                : nodeId;
        return checkId >= topNode && checkId <= store.getSubtreeEnd(topNode);
    }

    static NodeSequence singleSlotResult(
            NodeStore store,
            XdmKeyIndex.Slot<IntBucket> slot,
            int docRoot,
            int topNode,
            boolean hasVirtualNs) {
        if (slot == null) {
            return NodeSequence.empty(store);
        }
        if (!slot.hasValue()) {
            int nodeId = slot.intValue();
            if (topNode == docRoot || isNodeInSubtree(store, nodeId, topNode, hasVirtualNs)) {
                return NodeSequence.ofSingle(store, nodeId);
            }
            return NodeSequence.empty(store);
        }
        IntBucket bucket = slot.value();
        if (bucket.size == 0) {
            return NodeSequence.empty(store);
        }
        if (topNode == docRoot) {
            return bucket.size == 1
                    ? NodeSequence.ofSingle(store, bucket.ids[0])
                    : NodeSequence.ofCanonical(store, bucket.ids, bucket.size);
        }
        int[] filtered = filterSubtree(store, bucket, topNode, hasVirtualNs);
        if (filtered.length == 0) {
            return NodeSequence.empty(store);
        }
        if (filtered.length == 1) {
            return NodeSequence.ofSingle(store, filtered[0]);
        }
        return NodeSequence.ofCanonical(store, filtered, filtered.length);
    }

    static NodeSequence slotsToNodeSequence(
            NodeStore store,
            List<XdmKeyIndex.Slot<IntBucket>> slots,
            int docRoot,
            int topNode,
            boolean hasVirtualNs) {
        if (slots.isEmpty()) {
            return NodeSequence.empty(store);
        }
        if (slots.size() == 1) {
            return singleSlotResult(store, slots.get(0), docRoot, topNode, hasVirtualNs);
        }
        List<int[]> slices = new ArrayList<>(slots.size());
        for (int i = 0, n = slots.size(); i < n; i++) {
            XdmKeyIndex.Slot<IntBucket> slot = slots.get(i);
            if (!slot.hasValue()) {
                int nodeId = slot.intValue();
                if (topNode == docRoot || isNodeInSubtree(store, nodeId, topNode, hasVirtualNs)) {
                    slices.add(new int[] { nodeId });
                }
                continue;
            }
            IntBucket b = slot.value();
            if (b.size == 0) {
                continue;
            }
            int[] slice = (topNode == docRoot) ? b.toArray() : filterSubtree(store, b, topNode, hasVirtualNs);
            if (slice.length > 0) {
                slices.add(slice);
            }
        }
        return slicesToNodeSequence(store, slices, hasVirtualNs);
    }

    static NodeSequence toNodeSequence(
            NodeStore store,
            List<IntBucket> buckets,
            int docRoot,
            int topNode,
            boolean hasVirtualNs) {
        if (buckets.isEmpty()) {
            return NodeSequence.empty(store);
        }
        if (buckets.size() == 1) {
            IntBucket single = buckets.get(0);
            if (single.size == 0) {
                return NodeSequence.empty(store);
            }
            if (topNode == docRoot) {
                return single.size == 1
                        ? NodeSequence.ofSingle(store, single.ids[0])
                        : NodeSequence.ofCanonical(store, single.ids, single.size);
            }
            int[] filtered = filterSubtree(store, single, topNode, hasVirtualNs);
            return filtered.length == 0
                    ? NodeSequence.empty(store)
                    : filtered.length == 1
                            ? NodeSequence.ofSingle(store, filtered[0])
                            : NodeSequence.ofCanonical(store, filtered, filtered.length);
        }
        List<int[]> slices = new ArrayList<>(buckets.size());
        for (int i = 0, n = buckets.size(); i < n; i++) {
            IntBucket b = buckets.get(i);
            if (b.size == 0) {
                continue;
            }
            int[] slice = (topNode == docRoot) ? b.toArray() : filterSubtree(store, b, topNode, hasVirtualNs);
            if (slice.length > 0) {
                slices.add(slice);
            }
        }
        return slicesToNodeSequence(store, slices, hasVirtualNs);
    }

    private static NodeSequence slicesToNodeSequence(NodeStore store, List<int[]> slices, boolean hasVirtualNs) {
        if (slices.isEmpty()) {
            return NodeSequence.empty(store);
        }
        if (slices.size() == 1) {
            int[] only = slices.get(0);
            return only.length == 1
                    ? NodeSequence.ofSingle(store, only[0])
                    : NodeSequence.ofCanonical(store, only, only.length);
        }
        int[] merged = mergeSortedUnique(slices, store, hasVirtualNs);
        return merged.length == 1
                ? NodeSequence.ofSingle(store, merged[0])
                : NodeSequence.ofCanonical(store, merged, merged.length);
    }

    static int[] filterSubtree(NodeStore store, IntBucket bucket, int topNode, boolean hasVirtualNs) {
        int len = bucket.size;
        if (len == 0) {
            return EMPTY_INT_ARRAY;
        }
        int[] arr = bucket.ids;
        if (NodeStore.isVirtualNamespace(topNode)) {
            if (!hasVirtualNs) {
                return EMPTY_INT_ARRAY;
            }
            for (int i = 0; i < len; i++) {
                if (arr[i] == topNode) {
                    return new int[] { topNode };
                }
            }
            return EMPTY_INT_ARRAY;
        }
        int subtreeEnd = store.getSubtreeEnd(topNode);
        if (!hasVirtualNs) {
            int lo = lowerBound(arr, len, topNode);
            if (lo >= len || arr[lo] > subtreeEnd) {
                return EMPTY_INT_ARRAY;
            }
            int hi = upperBound(arr, lo, len, subtreeEnd);
            return (lo == 0 && hi == len && len == arr.length) ? arr : Arrays.copyOfRange(arr, lo, hi);
        }
        int[] buf = EMPTY_INT_ARRAY;
        int outLen = 0;
        for (int i = 0; i < len; i++) {
            int id = arr[i];
            int checkId = NodeStore.isVirtualNamespace(id) ? store.getParent(id) : id;
            if (checkId >= topNode && checkId <= subtreeEnd) {
                if (outLen == buf.length) {
                    buf = outLen == 0 ? new int[4] : Arrays.copyOf(buf, outLen * 2);
                }
                buf[outLen++] = id;
            }
        }
        if (outLen == 0) {
            return EMPTY_INT_ARRAY;
        }
        return outLen == buf.length ? buf : Arrays.copyOf(buf, outLen);
    }

    static int[] mergeSortedUnique(List<int[]> slices, NodeStore store, boolean hasVirtualNs) {
        int count = slices.size();
        if (count == 0) {
            return EMPTY_INT_ARRAY;
        }
        if (count == 1) {
            return slices.get(0);
        }
        List<int[]> current = new ArrayList<>(slices);
        while (current.size() > 1) {
            List<int[]> next = new ArrayList<>((current.size() + 1) / 2);
            for (int i = 0; i < current.size(); i += 2) {
                if (i + 1 < current.size()) {
                    next.add(mergeTwo(current.get(i), current.get(i + 1), store, hasVirtualNs));
                } else {
                    next.add(current.get(i));
                }
            }
            current = next;
        }
        return current.get(0);
    }

    private static int[] mergeTwo(int[] a, int[] b, NodeStore store, boolean hasVirtualNs) {
        int lenA = a.length;
        int lenB = b.length;
        int[] out = new int[lenA + lenB];
        int i = 0, j = 0, k = 0;
        if (!hasVirtualNs) {
            while (i < lenA && j < lenB) {
                int va = a[i];
                int vb = b[j];
                if (va < vb) {
                    out[k++] = va;
                    i++;
                } else if (vb < va) {
                    out[k++] = vb;
                    j++;
                } else {
                    out[k++] = va;
                    i++;
                    j++;
                }
            }
        } else {
            while (i < lenA && j < lenB) {
                int va = a[i];
                int vb = b[j];
                int cmp = store.compareDocumentOrder(va, vb);
                if (cmp < 0) {
                    out[k++] = va;
                    i++;
                } else if (cmp > 0) {
                    out[k++] = vb;
                    j++;
                } else {
                    out[k++] = va;
                    i++;
                    j++;
                }
            }
        }
        if (i < lenA) {
            int rem = lenA - i;
            System.arraycopy(a, i, out, k, rem);
            k += rem;
        } else if (j < lenB) {
            int rem = lenB - j;
            System.arraycopy(b, j, out, k, rem);
            k += rem;
        }
        return k == out.length ? out : Arrays.copyOf(out, k);
    }

    private static int lowerBound(int[] arr, int len, int target) {
        int lo = 0;
        int hi = len;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (arr[mid] < target) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    private static int upperBound(int[] arr, int start, int len, int target) {
        int lo = start;
        int hi = len;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (arr[mid] <= target) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }
}
