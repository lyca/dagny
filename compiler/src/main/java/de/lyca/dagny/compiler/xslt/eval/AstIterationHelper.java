package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.codegen.MergePreparer;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.BreakInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.NextIterationInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.ForEachExecutionState;
import de.lyca.dagny.runtime.grouping.GroupExecutionState;
import de.lyca.dagny.runtime.transform.IterateRuntime.IterateExecutionState;
import de.lyca.dagny.runtime.transform.MergeExecutionState;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Iteration, grouping, merge, and loop flow evaluator extracted from {@link AstInstructionEvaluator}.
 */
final class AstIterationHelper {

    private AstIterationHelper() {}

    static void executeForEach(ForEachInstruction fe, NodeStore store, int contextNode, List<Item> resultItems) {
        XPathNode feSelectAst = fe.selectAst();
        if (fe.sorts() != null && !fe.sorts().isEmpty()) {
            int[] nodes = TransformRuntime.selectNodes(store, contextNode, feSelectAst);
            nodes = AstInstructionEvaluator.sortNodes(store, contextNode, nodes,
                    fe.sorts().stream().map(s -> s.body() != null && !s.body().isEmpty() ? (Object) s.body() : (Object) s.selectAst()).toArray(Object[]::new),
                    fe.sorts().stream().map(SortInstruction::order).toArray(String[]::new),
                    fe.sorts().stream().map(SortInstruction::dataType).toArray(String[]::new),
                    fe.sorts().stream().map(SortInstruction::lang).toArray(String[]::new),
                    fe.sorts().stream().map(SortInstruction::caseOrder).toArray(String[]::new),
                    fe.sorts().stream().map(SortInstruction::collation).toArray(String[]::new),
                    fe.defaultCollation());
            for (int j = 0; j < nodes.length; j++) {
                TransformRuntime.pushIteration(j + 1, nodes.length);
                TransformRuntime.pushScope();
                TransformRuntime.enterTemplateRuleAbsent();
                try {
                    AstInstructionEvaluator.evaluateFunctionInstructions(store, nodes[j], fe.body(), resultItems);
                } finally {
                    TransformRuntime.exitTemplateRuleAbsent();
                    TransformRuntime.popScope();
                    TransformRuntime.popIteration();
                }
            }
        } else {
            ForEachExecutionState state = TransformRuntime.prepareForEach(store, contextNode, feSelectAst);
            while (state.advance()) {
                TransformRuntime.pushIteration(state.position(), state.size(), state.currentItem());
                TransformRuntime.pushScope();
                TransformRuntime.enterTemplateRuleAbsent();
                try {
                    AstInstructionEvaluator.evaluateFunctionInstructions(state.currentStore(), state.currentNodeId(), fe.body(), resultItems);
                } finally {
                    TransformRuntime.exitTemplateRuleAbsent();
                    TransformRuntime.popScope();
                    TransformRuntime.popIteration();
                }
            }
        }
    }

    static void executeMerge(MergeInstruction mi, NodeStore store, int contextNode, List<Item> resultItems) {
        MergeExecutionState state = MergePreparer.prepareMerge(store, contextNode, mi);
        for (int g = 0; g < state.groupCount(); g++) {
            state.enterGroup(g);
            try {
                AstInstructionEvaluator.evaluateFunctionInstructions(state.getGroupInitialStore(g), state.getGroupInitialNode(g), mi.actionChildren(), resultItems);
            } finally {
                state.exitGroup();
            }
        }
    }

    static void executeForEachGroup(ForEachGroupInstruction feg, NodeStore store, int contextNode, List<Item> resultItems) {
        XPathNode fegSelectAst = feg.selectAst();
        XPathNode groupByAst = feg.groupByAst();
        XPathNode groupAdjacentAst = feg.groupAdjacentAst();
        XPathNode groupStartingWithAst = feg.groupStartingWithAst();
        XPathNode groupEndingWithAst = feg.groupEndingWithAst();
        GroupExecutionState state = AstInstructionEvaluator.prepareForEachGroup(
                store, contextNode, fegSelectAst, groupByAst, groupAdjacentAst,
                groupStartingWithAst, groupEndingWithAst,
                feg.collation(), feg.defaultCollation(), feg.composite(),
                feg.sorts() != null ? feg.sorts().stream().map(s -> s.body() != null && !s.body().isEmpty() ? (Object) s.body() : (Object) s.selectAst()).toArray(Object[]::new) : null,
                feg.sorts() != null ? feg.sorts().stream().map(SortInstruction::order).toArray(String[]::new) : null,
                feg.sorts() != null ? feg.sorts().stream().map(SortInstruction::dataType).toArray(String[]::new) : null
        );
        for (int g = 0; g < state.groupCount(); g++) {
            state.enterGroup(g, feg.bindGroup(), feg.bindGroupingKey());
            TransformRuntime.enterTemplateRuleAbsent();
            try {
                AstInstructionEvaluator.evaluateFunctionInstructions(store, state.getGroupInitialNode(g), feg.body(), resultItems);
            } finally {
                TransformRuntime.exitTemplateRuleAbsent();
                state.exitGroup();
            }
        }
    }

    static void executeIterate(IterateInstruction iter, NodeStore store, int contextNode, List<Item> resultItems) {
        TransformRuntime.pushIterateScope();
        try {
            for (ParamInstruction p : iter.params()) {
                if (p.selectAst() != null) {
                    TransformRuntime.bindIterateParam(store, contextNode, p.name(), p.selectAst());
                } else if (p.body() != null && !p.body().isEmpty()) {
                    List<Item> pItems = new ArrayList<>();
                    AstInstructionEvaluator.evaluateFunctionInstructions(store, contextNode, p.body(), pItems);
                    Sequence pSeq = Sequence.of(pItems.toArray(Item[]::new));
                    @SuppressWarnings("unchecked")
                    Map<String, Sequence> scope = (Map<String, Sequence>) TransformRuntime.getController().iterateStack().peek();
                    if (scope != null) {
                        scope.put(p.name(), pSeq);
                    }
                } else {
                    TransformRuntime.bindIterateParamLiteral(p.name(), "");
                }
            }
            Controller ctrl = TransformRuntime.getController();
            XPathNode iterSelectAst = iter.selectAst();
            IterateExecutionState state = TransformRuntime.prepareIterate(ctrl, store, contextNode, iterSelectAst);
            try {
                boolean broken = false;
                while (state.advance(ctrl)) {
                    TransformRuntime.pushIteration(state.position(), state.size());
                    TransformRuntime.enterIterateBody();
                    try {
                        AstInstructionEvaluator.evaluateFunctionInstructions(store, state.currentContextNode(), iter.body(), resultItems);
                    } finally {
                        TransformRuntime.exitIterateBody();
                        TransformRuntime.popIteration();
                    }
                    if (TransformRuntime.isIterateBreak()) {
                        broken = true;
                        TransformRuntime.clearIterateBreak();
                        break;
                    }
                    TransformRuntime.advanceIterateParams();
                }
                if (!broken && iter.onCompletion() != null) {
                    TransformRuntime.enterIterateBody();
                    try {
                        XPathNode compSelectAst = iter.onCompletion().selectAst();
                        if (compSelectAst != null) {
                            Sequence s = AstInstructionEvaluator.evalSequence(store, contextNode, compSelectAst);
                            SequenceIterator sit = s.iterate();
                            while (sit.hasNext()) {
                                resultItems.add(sit.next());
                            }
                        }
                        if (iter.onCompletion().body() != null && !iter.onCompletion().body().isEmpty()) {
                            AstInstructionEvaluator.evaluateFunctionInstructions(store, contextNode, iter.onCompletion().body(), resultItems);
                        }
                    } finally {
                        TransformRuntime.exitIterateBody();
                    }
                }
            } finally {
                state.close(ctrl);
            }
        } finally {
            TransformRuntime.popIterateScope();
        }
    }

    static void executeNextIteration(NextIterationInstruction nextIter, NodeStore store, int contextNode) {
        for (WithParamInstruction wp : nextIter.withParams()) {
            String asTypeStr = wp.asType() != null ? wp.asType().toString() : null;
            if (wp.selectAst() != null) {
                TransformRuntime.setNextIterateParam(store, contextNode, wp.name(), wp.selectAst(), asTypeStr);
            } else if (wp.body() != null && !wp.body().isEmpty()) {
                List<Item> wpItems = new ArrayList<>();
                AstInstructionEvaluator.evaluateFunctionInstructions(store, contextNode, wp.body(), wpItems);
                Sequence wpSeq = Sequence.of(wpItems.toArray(Item[]::new));
                if (asTypeStr != null) {
                    wpSeq = TypeValidator.validateAndCoerce(wp.name(), wpSeq, asTypeStr, "XTTE0590");
                }
                @SuppressWarnings("unchecked")
                Map<String, Sequence> scope = (Map<String, Sequence>) TransformRuntime.getController().iterateStack().peek();
                if (scope != null) {
                    scope.put(wp.name(), wpSeq);
                }
            }
        }
    }

    static void executeBreak(BreakInstruction brk, NodeStore store, int contextNode, List<Item> resultItems) {
        XPathNode brkSelectAst = brk.selectAst();
        if (brkSelectAst != null) {
            Sequence s = AstInstructionEvaluator.evalSequence(store, contextNode, brkSelectAst);
            SequenceIterator sit = s.iterate();
            while (sit.hasNext()) {
                resultItems.add(sit.next());
            }
        }
        if (brk.body() != null && !brk.body().isEmpty()) {
            AstInstructionEvaluator.evaluateFunctionInstructions(store, contextNode, brk.body(), resultItems);
        }
        TransformRuntime.triggerIterateBreak();
    }
}
