// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

import java.util.List;
import java.util.Map;

/**
 * State object controlling execution of {@code xsl:merge} groups.
 */
public final class MergeExecutionState {
    private final NodeStore fallbackStore;
    private final List<Controller.MergeGroup> groups;
    private final Map<Integer, RuntimeException> groupErrors;

    public MergeExecutionState(NodeStore fallbackStore, List<Controller.MergeGroup> groups) {
        this(fallbackStore, groups, Map.of());
    }

    public MergeExecutionState(NodeStore fallbackStore, List<Controller.MergeGroup> groups, Map<Integer, RuntimeException> groupErrors) {
        this.fallbackStore = fallbackStore;
        this.groups = groups != null ? groups : List.of();
        this.groupErrors = groupErrors != null ? groupErrors : Map.of();
    }

    public int groupCount() {
        return groups.size();
    }

    public int getGroupInitialNode(int index) {
        if (index < 0 || index >= groups.size()) return -1;
        List<Item> items = groups.get(index).allItems();
        if (items == null || items.isEmpty()) return -1;
        Item first = items.get(0);
        if (first instanceof NodeItem ni) {
            return ni.nodeId();
        }
        return TransformRuntime.toContextNode(fallbackStore, first);
    }

    public NodeStore getGroupInitialStore(int index) {
        if (index < 0 || index >= groups.size()) return fallbackStore;
        List<Item> items = groups.get(index).allItems();
        if (items == null || items.isEmpty()) return fallbackStore;
        Item first = items.get(0);
        if (first instanceof NodeItem ni) {
            return ni.nodeStore();
        }
        return fallbackStore;
    }

    public void enterGroup(int index) {
        RuntimeException err = groupErrors.get(index);
        if (err != null) {
            throw err;
        }
        Controller.MergeGroup grp = groups.get(index);
        TransformRuntime.pushMergeContext(grp);
        TransformRuntime.pushIteration(index + 1, groups.size());
        TransformRuntime.pushScope();
    }

    public void exitGroup() {
        TransformRuntime.popScope();
        TransformRuntime.popIteration();
        TransformRuntime.popMergeContext();
    }
}
