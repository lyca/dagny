package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.Objects;
import java.util.function.IntConsumer;

/**
 * Highly optimized sequence of nodes backed by a primitive {@code int[]} array.
 * Eliminates object allocation during XPath navigation.
 */
public final class NodeSequence implements Sequence {

    private final NodeStore nodeStore;
    private final int[] nodeIds;
    private final int count;

    public NodeSequence(NodeStore nodeStore, int[] nodeIds, int count) {
        this.nodeStore = Objects.requireNonNull(nodeStore, "nodeStore must not be null");
        this.nodeIds = Objects.requireNonNull(nodeIds, "nodeIds must not be null");
        if (count < 0 || count > nodeIds.length) {
            throw new IllegalArgumentException("Invalid count: " + count + ", array length: " + nodeIds.length);
        }
        this.count = count;
    }

    public static NodeSequence of(NodeStore nodeStore, int[] nodeIds, int count) {
        return new NodeSequence(nodeStore, nodeIds, count);
    }

    public NodeStore nodeStore() {
        return nodeStore;
    }

    public int[] nodeIds() {
        return nodeIds;
    }

    public void forEachNodeId(IntConsumer consumer) {
        for (int i = 0; i < count; i++) {
            consumer.accept(nodeIds[i]);
        }
    }

    @Override
    public int size() {
        return count;
    }

    @Override
    public Item head() {
        return count > 0 ? new NodeItem(nodeStore, nodeIds[0]) : null;
    }

    @Override
    public Item itemAt(int index) {
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + count);
        }
        return new NodeItem(nodeStore, nodeIds[index]);
    }

    @Override
    public SequenceIterator iterate() {
        return new SequenceIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < count;
            }

            @Override
            public Item next() {
                return itemAt(cursor++);
            }
        };
    }
}
