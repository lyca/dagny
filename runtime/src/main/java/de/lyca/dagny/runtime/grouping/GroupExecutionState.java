// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.grouping;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;

/**
 * Execution state for iterating groups formed by xsl:for-each-group.
 */
public final class GroupExecutionState {

    private final Controller controller;
    private final NodeStore store;
    private final List<GroupingRuntime.GroupRecord> groups;

    public GroupExecutionState(Controller controller, NodeStore store, List<GroupingRuntime.GroupRecord> groups) {
        this.controller = controller;
        this.store = store;
        this.groups = groups != null ? groups : List.of();
    }

    public GroupExecutionState(NodeStore store, List<GroupingRuntime.GroupRecord> groups) {
        this(Controller.current(), store, groups);
    }

    public int groupCount() {
        return groups.size();
    }

    public int getGroupInitialNode(int index) {
        if (index < 0 || index >= groups.size()) return -1;
        List<Integer> list = groups.get(index).nodes();
        return list.isEmpty() ? -1 : list.get(0);
    }

    public NodeStore getGroupInitialStore(int index) {
        return store;
    }

    public void enterGroup(int index, String bindGroup, String bindGroupingKey) {
        Controller ctrl = controller != null ? controller : Controller.current();
        GroupingRuntime.GroupRecord grp = groups.get(index);
        int[] nodeArr = grp.nodes().stream().mapToInt(Integer::intValue).toArray();
        if (ctrl != null) {
            ctrl.pushGroupingContext(store, nodeArr, grp.keySeq());
            ctrl.pushIteration(index + 1, groups.size());
            ctrl.pushScope();
            if (bindGroup != null && !bindGroup.isEmpty()) {
                ctrl.bindVariable(bindGroup, NodeSequence.of(store, nodeArr, nodeArr.length));
            }
            if (bindGroupingKey != null && !bindGroupingKey.isEmpty()) {
                ctrl.bindVariable(bindGroupingKey, grp.keySeq() != null ? grp.keySeq() : Sequence.empty());
            }
        }
    }

    public void exitGroup() {
        Controller ctrl = controller != null ? controller : Controller.current();
        if (ctrl != null) {
            ctrl.popScope();
            ctrl.popIteration();
            ctrl.popGroupingContext();
        }
    }
}
