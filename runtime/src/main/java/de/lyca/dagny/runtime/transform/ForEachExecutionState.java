// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

/**
 * Execution state for iterating sequences formed by {@code xsl:for-each}.
 * Supports unboxed primitive iteration over node arrays as well as direct item-based
 * iteration without allocating synthetic node IDs in {@link TransientNodeRegistry}.
 */
public final class ForEachExecutionState {
    private static final ForEachExecutionState EMPTY = new ForEachExecutionState(null, (int[]) null, 0);

    private final NodeStore primaryStore;
    private final int[] nodeIds;
    private final SequenceIterator iterator;
    private final int size;

    private int index = -1;
    private int position = 0;
    private int currentNodeId = NodeStore.NULL_NODE;
    private NodeStore currentStore;
    private Item currentItem;

    public ForEachExecutionState(NodeStore primaryStore, int[] nodeIds, int size) {
        this.primaryStore = primaryStore;
        this.nodeIds = nodeIds;
        this.size = size;
        this.iterator = null;
        this.currentStore = primaryStore;
    }

    public ForEachExecutionState(NodeStore primaryStore, Sequence sequence) {
        this.primaryStore = primaryStore;
        this.nodeIds = null;
        this.size = sequence != null ? sequence.size() : 0;
        this.iterator = sequence != null ? sequence.iterate() : SequenceIterator.empty();
        this.currentStore = primaryStore;
    }

    public static ForEachExecutionState empty() {
        return EMPTY;
    }

    public static ForEachExecutionState prepare(Controller ctrl, NodeStore store, int contextNode, Object selectAst) {
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        NodeStore origStore = store;
        if (ctrl != null) {
            store = ctrl.resolveStore(store, contextNode);
            contextNode = ctrl.resolveNodeId(contextNode);
        }
        if (selectAst == null) {
            if (contextNode < 0) {
                throw new XsltDynamicError("XPDY0002", "Context item is absent");
            }
            if (store == null) {
                return empty();
            }
            int count = 0;
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                count++;
            }
            if (count == 0) {
                return empty();
            }
            int[] buf = new int[count];
            int idx = 0;
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                buf[idx++] = c;
            }
            return new ForEachExecutionState(store, buf, count);
        }
        Sequence seq = ctrl != null ? ctrl.evalSequence(store, contextNode, selectAst) : Sequence.empty();
        if (seq == null || seq.isEmpty()) {
            return empty();
        }
        if (seq instanceof NodeSequence ns) {
            return new ForEachExecutionState(ns.nodeStore(), ns.nodeIds(), ns.size());
        }
        return new ForEachExecutionState(origStore, seq);
    }

    public boolean advance() {
        if (nodeIds != null) {
            index++;
            if (index < size) {
                currentNodeId = nodeIds[index];
                currentStore = primaryStore;
                currentItem = null;
                position = index + 1;
                return true;
            }
            currentNodeId = NodeStore.NULL_NODE;
            currentItem = null;
            return false;
        }
        if (iterator == null || !iterator.hasNext()) {
            currentNodeId = NodeStore.NULL_NODE;
            currentItem = null;
            return false;
        }
        Item next = iterator.next();
        position++;
        if (next instanceof NodeItem ni) {
            currentNodeId = ni.nodeId();
            currentStore = ni.nodeStore();
            currentItem = null;
        } else {
            currentNodeId = NodeStore.NULL_NODE;
            currentStore = primaryStore;
            currentItem = next;
        }
        return true;
    }

    public int position() {
        return position;
    }

    public int size() {
        return size;
    }

    public int currentNodeId() {
        return currentNodeId;
    }

    public NodeStore currentStore() {
        return currentStore;
    }

    public Item currentItem() {
        return currentItem;
    }
}
