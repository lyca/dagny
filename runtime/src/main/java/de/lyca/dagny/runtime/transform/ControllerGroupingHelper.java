// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;

/**
 * Helper class handling current-group, current-grouping-key, current-merge-group,
 * and current-merge-key state resolution for Controller.
 */
public final class ControllerGroupingHelper {

    private ControllerGroupingHelper() {}

    public static Sequence getCurrentGroup(Controller ctrl, NodeStore store) {
        if (ctrl.currentGroupSupplier() != null) {
            return ctrl.currentGroupSupplier().get();
        }
        if (ctrl.groupingStack().isEmpty()) {
            throw new DynamicError("XTDE1061", "current-group() called when no grouping context is active");
        }
        Controller.GroupingContext gc = ctrl.groupingStack().peek();
        if (gc == Controller.GroupingContext.ABSENT || gc.group() == null) {
            throw new DynamicError("XTDE1061", "current-group() called when no grouping context is active");
        }
        NodeStore s = store != null ? store : gc.store();
        int[] g = gc.group();
        int len = gc.groupSize();
        if (g == null || len == 0) {
            return Sequence.empty();
        }
        if (!gc.hasSynthetic() && s != null) {
            if (len == 1) {
                return NodeSequence.ofSingle(s, g[0]);
            }
            return gc.canonical() ? NodeSequence.ofCanonical(s, g, len) : NodeSequence.of(s, g, len);
        }
        boolean hasSynthetic = false;
        for (int i = 0; i < len; i++) {
            if (TransientNodeRegistry.isSyntheticId(g[i])) {
                hasSynthetic = true;
                break;
            }
        }
        if (!hasSynthetic && s != null) {
            return len == 1 ? NodeSequence.ofSingle(s, g[0]) : NodeSequence.of(s, g, len);
        }
        Item[] items = new Item[len];
        for (int i = 0; i < len; i++) {
            items[i] = TransientNodeRegistry.isSyntheticId(g[i]) ? ctrl.getSyntheticItem(g[i]) : NodeItem.of(s, g[i]);
        }
        return Sequence.of(items);
    }

    public static Sequence getCurrentGroupingKey(Controller ctrl) {
        if (ctrl.currentGroupingKeySupplier() != null) {
            return ctrl.currentGroupingKeySupplier().get();
        }
        if (ctrl.groupingStack().isEmpty() || ctrl.groupingStack().peek() == Controller.GroupingContext.ABSENT) {
            throw new DynamicError("XTDE1071", "current-grouping-key() called when no grouping context is active");
        }
        Sequence key = ctrl.groupingStack().peek().key();
        if (key == null) {
            throw new DynamicError("XTDE1071", "current-grouping-key() called when grouping without keys");
        }
        return key;
    }

    public static Sequence getCurrentMergeGroup(Controller ctrl, String sourceName) {
        if (ctrl.currentMergeGroupResolver() != null) {
            return ctrl.currentMergeGroupResolver().apply(sourceName);
        }
        if (ctrl.mergeStack().isEmpty() || ctrl.mergeStack().peek() == Controller.MergeGroup.ABSENT || ctrl.mergeStack().peek().allItems() == null) {
            throw new DynamicError("XTDE3480", "current-merge-group() called when current merge group is absent");
        }
        Controller.MergeGroup grp = ctrl.mergeStack().peek();
        if (sourceName == null) {
            return Sequence.of(grp.allItems().toArray(Item[]::new));
        }
        if (!grp.validSourceNames().contains(sourceName)) {
            throw new DynamicError("XTDE3490", "No xsl:merge-source with name '" + sourceName + "' in current merge");
        }
        List<Item> items = grp.sourceItems().get(sourceName);
        if (items == null || items.isEmpty()) {
            return Sequence.empty();
        }
        return Sequence.of(items.toArray(Item[]::new));
    }

    public static Sequence getCurrentMergeKey(Controller ctrl) {
        if (ctrl.currentMergeKeySupplier() != null) {
            return ctrl.currentMergeKeySupplier().get();
        }
        if (ctrl.mergeStack().isEmpty() || ctrl.mergeStack().peek() == Controller.MergeGroup.ABSENT || ctrl.mergeStack().peek().compositeKey() == null) {
            throw new DynamicError("XTDE3510", "current-merge-key() called when current merge key is absent");
        }
        return ctrl.mergeStack().peek().compositeKey();
    }
}
