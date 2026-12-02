// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

import java.util.HashMap;
import java.util.Map;

/**
 * Manages transformation-local synthetic items and handles without global state or race conditions.
 * Assigns collision-free IDs (&gt;= 1,000,000,000) for items originating outside the primary store.
 */
public final class TransientNodeRegistry {

    public static final int SYNTHETIC_ID_START = 1_000_000_000;
    private static final int VIRTUAL_NS_BIT = 0x4000_0000;

    private int counter = SYNTHETIC_ID_START;
    private final Map<Integer, Item> items = new HashMap<>();

    /**
     * Checks whether the given ID falls into the non-virtual synthetic ID range.
     */
    public static boolean isSyntheticId(int id) {
        return id >= SYNTHETIC_ID_START && (id & VIRTUAL_NS_BIT) == 0;
    }

    /**
     * Registers an Item and returns a unique synthetic ID for this transformation.
     *
     * @param item the item to register
     * @return synthetic ID &gt;= 1,000,000,000
     */
    public int register(Item item) {
        int id = ++counter;
        if (!isSyntheticId(id)) {
            counter = SYNTHETIC_ID_START;
            id = ++counter;
        }
        while (items.containsKey(id)) {
            id = ++counter;
            if (!isSyntheticId(id)) {
                counter = SYNTHETIC_ID_START;
                id = ++counter;
            }
        }
        items.put(id, item);
        return id;
    }

    /**
     * Puts an Item at a specific synthetic ID.
     */
    public void put(int id, Item item) {
        items.put(id, item);
        if (id > counter) {
            counter = id;
        }
    }

    /**
     * Removes and returns the synthetic Item for the given ID.
     * If all registered items have been removed, resets the ID counter to avoid ID exhaustion.
     */
    public Item remove(int id) {
        Item removed = items.remove(id);
        if (items.isEmpty()) {
            counter = SYNTHETIC_ID_START;
        }
        return removed;
    }

    /**
     * Retrieves the synthetic Item for the given ID, or null if not found.
     */
    public Item get(int id) {
        return items.get(id);
    }

    /**
     * Checks whether the given node ID falls into the synthetic ID range.
     */
    public boolean isSynthetic(int id) {
        return isSyntheticId(id);
    }

    /**
     * Checks whether the given ID is present in the registry.
     */
    public boolean contains(int id) {
        return items.containsKey(id);
    }

    /**
     * Number of registered synthetic items.
     */
    public int size() {
        return items.size();
    }

    /**
     * Resolves the effective {@link NodeStore} for a given context node ID.
     * If the context node is synthetic and wraps a {@link NodeItem}, returns the underlying store.
     */
    public NodeStore resolveStore(NodeStore store, int contextNode) {
        if (isSynthetic(contextNode)) {
            Item synth = items.get(contextNode);
            if (synth instanceof NodeItem ni) {
                return ni.nodeStore();
            }
        }
        return store;
    }

    /**
     * Resolves the real node ID within its store. If the node is synthetic and wraps a {@link NodeItem},
     * returns {@link NodeItem#nodeId()}; otherwise returns the given contextNode.
     */
    public int resolveNodeId(int contextNode) {
        if (isSynthetic(contextNode)) {
            Item synth = items.get(contextNode);
            if (synth instanceof NodeItem ni) {
                return ni.nodeId();
            }
        }
        return contextNode;
    }

    /**
     * Converts an {@link Item} to a context node ID. If the item is already a {@link NodeItem} from
     * the primary store, its native ID is returned. Otherwise, the item is registered as a synthetic item.
     */
    public int toContextNode(NodeStore store, Item item) {
        if (item == null) {
            return -1;
        }
        if (item instanceof NodeItem ni && ni.nodeStore() == store) {
            return ni.nodeId();
        }
        return register(item);
    }

    /**
     * Clears all registered synthetic items and resets the ID counter.
     */
    public void clear() {
        items.clear();
        counter = SYNTHETIC_ID_START;
    }
}
