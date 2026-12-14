// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.axis;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.NodeSequence;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.IntConsumer;

/**
 * Primitive axis evaluator executing XPath 3.1 axis navigations over {@link NodeStore}
 * with zero-allocation scans and O(1) subtree skipping.
 */
public final class AxisNavigator {

    private static final int INITIAL_CAPACITY = 16;

    private AxisNavigator() {}

    /**
     * Traverses the specified axis using a primitive {@link IntConsumer} with zero object allocations.
     */
    public static void iterate(AxisKind axis, NodeStore store, int contextNode, NodeFilter filter, IntConsumer consumer) {
        Objects.requireNonNull(axis, "axis must not be null");
        Objects.requireNonNull(store, "store must not be null");
        Objects.requireNonNull(filter, "filter must not be null");
        Objects.requireNonNull(consumer, "consumer must not be null");
        if (contextNode < 0) {
            throw new DynamicError("XPDY0002", "Context item is absent for axis navigation");
        }

        switch (axis) {
            case CHILD -> {
                int curr = store.getFirstChild(contextNode);
                while (curr != -1) {
                    if (filter.test(store, curr)) {
                        consumer.accept(curr);
                    }
                    curr = store.getNextSibling(curr);
                }
            }
            case DESCENDANT -> {
                int end = store.getSubtreeEnd(contextNode);
                for (int id = contextNode + 1; id <= end; id++) {
                    byte kind = store.getNodeKind(id);
                    if (kind != NodeKind.ATTRIBUTE && kind != NodeKind.NAMESPACE) {
                        if (filter.test(store, id)) {
                            consumer.accept(id);
                        }
                    }
                }
            }
            case DESCENDANT_OR_SELF -> {
                if (filter.test(store, contextNode)) {
                    consumer.accept(contextNode);
                }
                int end = store.getSubtreeEnd(contextNode);
                for (int id = contextNode + 1; id <= end; id++) {
                    byte kind = store.getNodeKind(id);
                    if (kind != NodeKind.ATTRIBUTE && kind != NodeKind.NAMESPACE) {
                        if (filter.test(store, id)) {
                            consumer.accept(id);
                        }
                    }
                }
            }
            case PARENT -> {
                int p = store.getParent(contextNode);
                if (p != -1 && filter.test(store, p)) {
                    consumer.accept(p);
                }
            }
            case ATTRIBUTE -> {
                int curr = store.getFirstAttribute(contextNode);
                while (curr != -1) {
                    if (filter.test(store, curr)) {
                        consumer.accept(curr);
                    }
                    curr = store.getNextAttribute(curr);
                }
            }
            case FOLLOWING_SIBLING -> {
                int curr = store.getNextSibling(contextNode);
                while (curr != -1) {
                    if (filter.test(store, curr)) {
                        consumer.accept(curr);
                    }
                    curr = store.getNextSibling(curr);
                }
            }
            case PRECEDING_SIBLING -> {
                int curr = store.getPrevSibling(contextNode);
                while (curr != -1) {
                    if (filter.test(store, curr)) {
                        consumer.accept(curr);
                    }
                    curr = store.getPrevSibling(curr);
                }
            }
            case FOLLOWING -> {
                int start;
                if (store.getNodeKind(contextNode) == NodeKind.NAMESPACE) {
                    int p = store.getParent(contextNode);
                    start = p != -1 ? p + 1 : store.nodeCount();
                } else {
                    start = store.getSubtreeEnd(contextNode) + 1;
                }
                int total = store.nodeCount();
                for (int id = start; id < total; id++) {
                    byte kind = store.getNodeKind(id);
                    if (kind != NodeKind.ATTRIBUTE && kind != NodeKind.NAMESPACE) {
                        if (filter.test(store, id)) {
                            consumer.accept(id);
                        }
                    }
                }
            }
            case PRECEDING -> {
                int fromNode = contextNode;
                int targetSubtreeCheck = contextNode;
                if (store.getNodeKind(contextNode) == NodeKind.NAMESPACE) {
                    int p = store.getParent(contextNode);
                    fromNode = p != -1 ? p : 0;
                    targetSubtreeCheck = p != -1 ? p : 0;
                }
                for (int id = fromNode - 1; id >= 1; id--) {
                    byte kind = store.getNodeKind(id);
                    if (kind != NodeKind.ATTRIBUTE && kind != NodeKind.NAMESPACE) {
                        boolean isAncestor = store.getSubtreeEnd(id) >= targetSubtreeCheck;
                        if (!isAncestor && filter.test(store, id)) {
                            consumer.accept(id);
                        }
                    }
                }
            }
            case ANCESTOR -> {
                int curr = store.getParent(contextNode);
                while (curr != -1) {
                    if (filter.test(store, curr)) {
                        consumer.accept(curr);
                    }
                    curr = store.getParent(curr);
                }
            }
            case ANCESTOR_OR_SELF -> {
                int curr = contextNode;
                while (curr != -1) {
                    if (filter.test(store, curr)) {
                        consumer.accept(curr);
                    }
                    curr = store.getParent(curr);
                }
            }
            case SELF -> {
                if (filter.test(store, contextNode)) {
                    consumer.accept(contextNode);
                }
            }
            case NAMESPACE -> {
                if (store.getNodeKind(contextNode) == NodeKind.ELEMENT) {
                    store.iterateNamespaces(contextNode, filter, consumer);
                }
            }
        }
    }

    /**
     * Returns {@code true} if {@link #iterate} emits matching nodes in strictly ascending
     * document order without duplicates for a single context node.
     */
    public static boolean isAscendingDocumentOrderAxis(AxisKind axis) {
        return switch (axis) {
            case CHILD, DESCENDANT, DESCENDANT_OR_SELF, PARENT, ATTRIBUTE,
                 FOLLOWING_SIBLING, FOLLOWING, SELF, NAMESPACE -> true;
            case PRECEDING_SIBLING, PRECEDING, ANCESTOR, ANCESTOR_OR_SELF -> false;
        };
    }

    /**
     * Returns {@code true} if {@link #iterate} emits matching nodes in strictly descending
     * (reverse) document order without duplicates for a single context node.
     */
    public static boolean isReverseAxis(AxisKind axis) {
        return switch (axis) {
            case PRECEDING_SIBLING, PRECEDING, ANCESTOR, ANCESTOR_OR_SELF -> true;
            default -> false;
        };
    }

    /**
     * Evaluates the axis and returns the resulting nodes as a {@link NodeSequence}.
     * Forward axes (and single-node axes) return a canonical {@link NodeSequence};
     * reverse axes preserve reverse document order for positional predicate evaluation.
     */
    public static NodeSequence select(AxisKind axis, NodeStore store, int contextNode, NodeFilter filter) {
        IntBuffer buffer = new IntBuffer(INITIAL_CAPACITY);
        iterate(axis, store, contextNode, filter, buffer::add);
        int size = buffer.size();
        if (size == 0) {
            return NodeSequence.empty(store);
        }
        if (isAscendingDocumentOrderAxis(axis)) {
            return NodeSequence.ofCanonical(store, buffer.toArray(), size);
        }
        return NodeSequence.of(store, buffer.toArray(), size);
    }

    private static final class IntBuffer {
        private int[] data;
        private int size = 0;

        IntBuffer(int capacity) {
            this.data = new int[capacity];
        }

        void add(int value) {
            if (size == data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = value;
        }

        int size() {
            return size;
        }

        int[] toArray() {
            return data;
        }
    }
}
