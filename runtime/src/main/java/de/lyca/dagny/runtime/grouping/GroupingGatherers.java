// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.grouping;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.grouping.GroupingRuntime.GroupRecord;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.List;

/**
 * Single-pass primitive {@code int[]} partitioning helpers for {@code xsl:for-each-group}
 * ({@code group-adjacent}, {@code group-starting-with}, {@code group-ending-with})
 * without {@link Integer} boxing or speculative empty trailing groups.
 */
final class GroupingGatherers {

    private GroupingGatherers() {}

    static List<GroupRecord> groupAdjacent(
            int[] nodes,
            Controller controller,
            NodeStore store,
            Object groupAdjacentAst,
            Collation collation,
            boolean composite) {
        List<GroupRecord> groups = new ArrayList<>();
        GroupRecord current = null;
        int populationSize = nodes.length;
        for (int i = 0; i < populationSize; i++) {
            int nodeId = nodes[i];
            Sequence keySeq = controller != null
                    ? controller.evalSequenceWithFocus(store, nodeId, i + 1, populationSize, groupAdjacentAst)
                    : Sequence.empty();
            keySeq = XdmCoercion.atomize(keySeq);
            if (!composite && (keySeq.isEmpty() || keySeq.size() > 1)) {
                throw new TypeError("XTTE1100",
                        "Result of evaluating group-adjacent expression must be exactly one item when composite=no, got "
                                + keySeq.size());
            }
            if (current == null) {
                current = new GroupRecord(keySeq, new IntNodeList(4));
            } else if (!GroupingRuntime.groupingKeysMatch(current.keySeq(), keySeq, collation)) {
                groups.add(current);
                current = new GroupRecord(keySeq, new IntNodeList(4));
            }
            current.nodes().add(nodeId);
        }
        if (current != null) {
            groups.add(current);
        }
        return groups;
    }

    static List<GroupRecord> groupStartingWith(
            int[] nodes,
            Controller controller,
            NodeStore store,
            Object groupStartingWithAst) {
        List<GroupRecord> groups = new ArrayList<>();
        GroupRecord current = null;
        for (int i = 0; i < nodes.length; i++) {
            int nodeId = nodes[i];
            boolean matches = controller != null
                    && controller.matchesPattern(store, nodeId, groupStartingWithAst);
            if (current == null) {
                current = new GroupRecord(null, new IntNodeList(4));
            } else if (matches) {
                groups.add(current);
                current = new GroupRecord(null, new IntNodeList(4));
            }
            current.nodes().add(nodeId);
        }
        if (current != null) {
            groups.add(current);
        }
        return groups;
    }

    static List<GroupRecord> groupEndingWith(
            int[] nodes,
            Controller controller,
            NodeStore store,
            Object groupEndingWithAst) {
        List<GroupRecord> groups = new ArrayList<>();
        GroupRecord current = null;
        for (int i = 0; i < nodes.length; i++) {
            int nodeId = nodes[i];
            if (current == null) {
                current = new GroupRecord(null, new IntNodeList(4));
            }
            current.nodes().add(nodeId);
            boolean matches = controller != null
                    && controller.matchesPattern(store, nodeId, groupEndingWithAst);
            if (matches) {
                groups.add(current);
                current = null;
            }
        }
        if (current != null) {
            groups.add(current);
        }
        return groups;
    }
}
