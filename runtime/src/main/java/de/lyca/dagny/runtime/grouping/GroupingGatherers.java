// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.grouping;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.grouping.GroupingRuntime.GroupRecord;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.stream.Gatherer;

/**
 * JEP 485 {@link Gatherer} implementations for single-pass {@code xsl:for-each-group}
 * partitioning ({@code group-adjacent}, {@code group-starting-with}, {@code group-ending-with})
 * without intermediate buffer duplication or speculative empty trailing groups.
 */
final class GroupingGatherers {

    private GroupingGatherers() {}

    static Gatherer<Integer, ?, GroupRecord> groupAdjacent(
            Controller controller,
            NodeStore store,
            Object groupAdjacentAst,
            Collation collation,
            boolean composite,
            int populationSize) {
        class State {
            int index;
            GroupRecord current;
        }
        return Gatherer.ofSequential(
                State::new,
                Gatherer.Integrator.ofGreedy((state, nodeId, downstream) -> {
                    int pos = ++state.index;
                    Sequence keySeq = controller != null
                            ? controller.evalSequenceWithFocus(store, nodeId, pos, populationSize, groupAdjacentAst)
                            : Sequence.empty();
                    keySeq = XdmCoercion.atomize(keySeq);
                    if (!composite && (keySeq.isEmpty() || keySeq.size() > 1)) {
                        throw new XsltDynamicError("XTTE1100",
                                "Result of evaluating group-adjacent expression must be exactly one item when composite=no, got "
                                        + keySeq.size());
                    }
                    if (state.current == null) {
                        state.current = new GroupRecord(keySeq, new ArrayList<>());
                    } else if (!GroupingRuntime.groupingKeysMatch(state.current.keySeq(), keySeq, collation)) {
                        GroupRecord completed = state.current;
                        state.current = new GroupRecord(keySeq, new ArrayList<>());
                        state.current.nodes().add(nodeId);
                        return downstream.push(completed);
                    }
                    state.current.nodes().add(nodeId);
                    return true;
                }),
                (state, downstream) -> {
                    if (state.current != null && !downstream.isRejecting()) {
                        downstream.push(state.current);
                    }
                });
    }

    static Gatherer<Integer, ?, GroupRecord> groupStartingWith(
            Controller controller,
            NodeStore store,
            Object groupStartingWithAst) {
        class State {
            GroupRecord current;
        }
        return Gatherer.ofSequential(
                State::new,
                Gatherer.Integrator.ofGreedy((state, nodeId, downstream) -> {
                    boolean matches = controller != null
                            && controller.matchesPattern(store, nodeId, groupStartingWithAst);
                    if (state.current == null) {
                        state.current = new GroupRecord(null, new ArrayList<>());
                        state.current.nodes().add(nodeId);
                        return true;
                    }
                    if (matches) {
                        GroupRecord completed = state.current;
                        state.current = new GroupRecord(null, new ArrayList<>());
                        state.current.nodes().add(nodeId);
                        return downstream.push(completed);
                    }
                    state.current.nodes().add(nodeId);
                    return true;
                }),
                (state, downstream) -> {
                    if (state.current != null && !downstream.isRejecting()) {
                        downstream.push(state.current);
                    }
                });
    }

    static Gatherer<Integer, ?, GroupRecord> groupEndingWith(
            Controller controller,
            NodeStore store,
            Object groupEndingWithAst) {
        class State {
            GroupRecord current;
        }
        return Gatherer.ofSequential(
                State::new,
                Gatherer.Integrator.ofGreedy((state, nodeId, downstream) -> {
                    if (state.current == null) {
                        state.current = new GroupRecord(null, new ArrayList<>());
                    }
                    state.current.nodes().add(nodeId);
                    boolean matches = controller != null
                            && controller.matchesPattern(store, nodeId, groupEndingWithAst);
                    if (matches) {
                        GroupRecord completed = state.current;
                        state.current = null;
                        return downstream.push(completed);
                    }
                    return true;
                }),
                (state, downstream) -> {
                    if (state.current != null && !downstream.isRejecting()) {
                        downstream.push(state.current);
                    }
                });
    }
}
