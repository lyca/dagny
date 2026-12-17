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
    private boolean scopePushed;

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
        if (index < 0 || index >= groups.size()) {
            return -1;
        }
        IntNodeList list = groups.get(index).nodes();
        return list.isEmpty() ? -1 : list.get(0);
    }

    public NodeStore getGroupInitialStore(int index) {
        return store;
    }

    public void enterGroup(int index, String bindGroup, String bindGroupingKey) {
        Controller ctrl = controller != null ? controller : Controller.current();
        GroupingRuntime.GroupRecord grp = groups.get(index);
        IntNodeList bucket = grp.nodes();
        if (ctrl != null) {
            ctrl.pushGroupingContext(store, bucket.rawIds(), bucket.size(),
                    bucket.isCanonical(), bucket.hasSynthetic(), grp.keySeq());
            ctrl.pushIteration(index + 1, groups.size());
            boolean hasBindGroup = bindGroup != null && !bindGroup.isEmpty();
            boolean hasBindKey = bindGroupingKey != null && !bindGroupingKey.isEmpty();
            if (hasBindGroup || hasBindKey) {
                ctrl.pushScope();
                scopePushed = true;
                if (hasBindGroup) {
                    Sequence groupSeq = !bucket.hasSynthetic() && store != null
                            ? (bucket.size() == 1
                                    ? NodeSequence.ofSingle(store, bucket.get(0))
                                    : (bucket.isCanonical()
                                            ? NodeSequence.ofCanonical(store, bucket.rawIds(), bucket.size())
                                            : NodeSequence.of(store, bucket.rawIds(), bucket.size())))
                            : ctrl.getCurrentGroup(store);
                    ctrl.bindVariable(bindGroup, groupSeq);
                }
                if (hasBindKey) {
                    ctrl.bindVariable(bindGroupingKey, grp.keySeq() != null ? grp.keySeq() : Sequence.empty());
                }
            } else {
                scopePushed = false;
            }
        }
    }

    public void exitGroup() {
        Controller ctrl = controller != null ? controller : Controller.current();
        if (ctrl != null) {
            if (scopePushed) {
                ctrl.popScope();
                scopePushed = false;
            }
            ctrl.popIteration();
            ctrl.popGroupingContext();
        }
    }
}
