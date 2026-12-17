// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.runtime.transform.TransientNodeRegistry;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.streaming.StaxStreamCursor;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import javax.xml.stream.XMLStreamConstants;
import java.util.List;
import java.util.Collections;
import java.util.Map;

/**
 * Traverses forward streams matching XPath step and path expressions,
 * invoking callbacks on each matching stream node or materialized slice.
 */
public final class StreamingPathNavigator implements Controller.StreamingNavigatorBridge {

    public static final StreamingPathNavigator INSTANCE = new StreamingPathNavigator();

    @Override
    public void navigate(Controller controller, StreamContext sCtx, Object selectAst,
                         Controller.StreamNodeConsumer consumer) throws Exception {
        if (sCtx == null) {
            return;
        }

        // Case 00: ContextItemExpr (.)
        if (selectAst instanceof ContextItemExpr) {
            consumer.accept(sCtx.currentNode(), null, -1, sCtx.depth());
            return;
        }

        // Case 0: SequenceConstructorExpr (e.g. expr1, expr2)
        if (selectAst instanceof SequenceConstructorExpr seq) {
            if (seq.items().size() > 1 && sCtx.depth() <= 1) {
                navigateGeneralSequence(controller, sCtx, selectAst, consumer);
                return;
            }
            for (XPathNode item : seq.items()) {
                navigate(controller, sCtx, item, consumer);
            }
            return;
        }

        // Case 0b: FunctionCallExpr "outermost"
        if (selectAst instanceof FunctionCallExpr fn && "outermost".equals(fn.localName()) && fn.arguments().size() == 1) {
            navigateOutermost(controller, sCtx, fn.arguments().get(0), consumer);
            return;
        }

        // Case 0bb: FunctionCallExpr "data"
        if (selectAst instanceof FunctionCallExpr fn && "data".equals(fn.localName()) && fn.arguments().size() == 1) {
            navigate(controller, sCtx, fn.arguments().get(0), (item, store, contextNode, depth) -> {
                String val = null;
                if (item != null) {
                    val = item.stringValue();
                } else if (store != null && contextNode >= 0) {
                    val = store.getStringValue(contextNode);
                } else if (TransientNodeRegistry.isSyntheticId(contextNode) && controller != null) {
                    Item syn = controller.getSyntheticItem(contextNode);
                    if (syn != null) val = syn.stringValue();
                }
                if (val != null) {
                    int synthId = controller != null ? controller.registerSyntheticItem(de.lyca.dagny.runtime.xdm.StringValue.of(val)) : -1;
                    try {
                        consumer.accept(null, null, synthId, depth);
                    } finally {
                        if (controller != null && TransientNodeRegistry.isSyntheticId(synthId)) {
                            controller.removeSyntheticItem(synthId);
                        }
                    }
                }
            });
            return;
        }

        // Case 0c: SimpleMapExpr (e.g. expr / expr or expr ! expr)
        if (selectAst instanceof SimpleMapExpr map) {
            navigate(controller, sCtx, map.left(), (item, store, contextNode, depth) -> {
                Sequence rightSeq;
                if (item != null) {
                    rightSeq = controller.evalSequenceWithFocus(item, 1, 1, map.right());
                } else {
                    rightSeq = controller.evalSequenceWithFocus(store, contextNode, 1, 1, map.right());
                }
                if (rightSeq != null) {
                    SequenceIterator it = rightSeq.iterate();
                    while (it.hasNext()) {
                        Item mappedItem = it.next();
                        if (mappedItem instanceof StreamedNodeItem sni) {
                            consumer.accept(sni, null, -1, sni.depth());
                        } else if (mappedItem instanceof NodeItem ni) {
                            consumer.accept(null, ni.nodeStore(), ni.nodeId(), depth);
                        } else {
                            int synthId = controller != null ? controller.registerSyntheticItem(mappedItem) : -1;
                            try {
                                consumer.accept(null, null, synthId, depth);
                            } finally {
                                if (controller != null && TransientNodeRegistry.isSyntheticId(synthId)) {
                                    controller.removeSyntheticItem(synthId);
                                }
                            }
                        }
                    }
                }
            });
            return;
        }

        // Case 0d: FilterExpr (e.g. expr[pred])
        if (selectAst instanceof FilterExpr filter) {
            final int predCount = filter.predicates().size();
            final int[] predPositions = new int[predCount];
            navigate(controller, sCtx, filter.expr(), (item, store, contextNode, depth) -> {
                boolean matches = true;
                for (int pi = 0; pi < predCount; pi++) {
                    XPathNode pred = filter.predicates().get(pi);
                    int pos = ++predPositions[pi];
                    Sequence res;
                    if (item != null) {
                        res = controller.evalSequenceWithFocus(item, pos, -1, pred);
                    } else {
                        res = controller.evalSequenceWithFocus(store, contextNode, pos, -1, pred);
                    }
                    Item head = res != null ? res.head() : null;
                    if (res != null && res.size() == 1 && head instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
                        if (!NumericOperations.matchesPosition(ai, pos)) {
                            matches = false;
                            break;
                        }
                    } else if (!de.lyca.dagny.runtime.xdm.XdmCoercion.effectiveBooleanValue(res)) {
                        matches = false;
                        break;
                    }
                }
                if (matches) {
                    consumer.accept(item, store, contextNode, depth);
                }
            });
            return;
        }

        // Case 0e: FunctionCallExpr "snapshot"
        if (selectAst instanceof FunctionCallExpr fn && "snapshot".equals(fn.localName()) && fn.arguments().size() == 1) {
            navigate(controller, sCtx, fn.arguments().get(0), (item, store, contextNode, depth) -> {
                if (store != null) {
                    consumer.accept(null, store, contextNode, depth);
                } else if (item != null) {
                    NodeItem slice = item.snapshot();
                    consumer.accept(null, slice.nodeStore(), slice.nodeId(), depth);
                }
            });
            return;
        }

        // Case 0f: FunctionCallExpr "copy-of"
        if (selectAst instanceof FunctionCallExpr fn && "copy-of".equals(fn.localName()) && fn.arguments().size() == 1) {
            navigate(controller, sCtx, fn.arguments().get(0), (item, store, contextNode, depth) -> {
                if (store != null) {
                    consumer.accept(null, store, contextNode, depth);
                } else if (item != null) {
                    NodeItem slice = (item.nodeKind() == NodeKind.ELEMENT || item.nodeKind() == NodeKind.DOCUMENT)
                            ? item.materializeSubtree()
                            : de.lyca.dagny.runtime.fn.NodePathFunctions.copyStreamedNode(item);
                    consumer.accept(null, slice.nodeStore(), slice.nodeId(), depth);
                }
            });
            return;
        }

        // Case 1: select is null or wildcard -> all child elements at current element
        if (selectAst == null || selectAst instanceof WildcardExpr) {
            navigateAllChildren(sCtx, consumer);
            return;
        }

        // Case 2: select is a StepExpr
        if (selectAst instanceof StepExpr step) {
            navigateSingleStep(controller, sCtx, step, consumer);
            return;
        }

        // Case 3: select is a PathExpr
        if (selectAst instanceof PathExpr path && (path.initialExpr() == null || path.initialExpr() instanceof ContextItemExpr)) {
            if (path.steps().isEmpty()) {
                consumer.accept(sCtx.currentNode(), null, -1, sCtx.depth());
                return;
            }
            if (path.steps().size() >= 2 && path.steps().get(0).axis() == Axis.DESCENDANT_OR_SELF) {
                StepExpr targetStep = path.steps().get(1);
                navigateCrawling(controller, sCtx, targetStep, consumer, false);
                return;
            }
            if (path.isAbsolute() && sCtx.depth() == 1) {
                StepExpr firstStep = path.steps().get(0);
                Map<String, Sequence> vars = Collections.emptyMap();
                if (PatternMatcher.matchesStreamedStep(firstStep, controller, sCtx.currentNode(), vars)) {
                    if (path.steps().size() == 1) {
                        consumer.accept(sCtx.currentNode(), null, -1, sCtx.depth());
                    } else {
                        navigatePathSteps(controller, sCtx, path.steps(), 1, consumer);
                    }
                    return;
                }
            }
            navigatePathSteps(controller, sCtx, path.steps(), 0, consumer);
            return;
        }

        // Case 4: General expression fallback
        navigateGeneralSequence(controller, sCtx, selectAst, consumer);
    }

    private void navigateOutermost(Controller controller, StreamContext sCtx, XPathNode arg,
                                   Controller.StreamNodeConsumer consumer) throws Exception {
        if (arg instanceof PathExpr path && (path.initialExpr() == null || path.initialExpr() instanceof ContextItemExpr)) {
            if (path.steps().size() >= 2 && path.steps().get(0).axis() == Axis.DESCENDANT_OR_SELF) {
                StepExpr targetStep = path.steps().get(1);
                navigateCrawling(controller, sCtx, targetStep, consumer, true);
                return;
            }
            if (path.steps().size() == 1 && (path.steps().get(0).axis() == Axis.DESCENDANT || path.steps().get(0).axis() == Axis.DESCENDANT_OR_SELF)) {
                StepExpr targetStep = path.steps().get(0);
                navigateCrawling(controller, sCtx, targetStep, consumer, true);
                return;
            }
        }
        if (arg instanceof StepExpr step && (step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF)) {
            navigateCrawling(controller, sCtx, step, consumer, true);
            return;
        }
        navigate(controller, sCtx, arg, (item, store, contextNode, depth) -> {
            consumer.accept(item, store, contextNode, depth);
            if (item != null && item.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= depth) {
                sCtx.cursor().skipSubtree(depth);
            }
        });
    }

    private void navigateCrawling(Controller controller, StreamContext sCtx, StepExpr step,
                                  Controller.StreamNodeConsumer consumer, boolean outermostOnly) throws Exception {
        Map<String, Sequence> vars = Collections.emptyMap();
        int rootDepth = sCtx.depth();
        StaxStreamCursor c = sCtx.cursor();
        int childPos = 0;
        while (c.hasNext()) {
            int ev = c.next();
            if (ev == XMLStreamConstants.START_ELEMENT) {
                sCtx.ensureCurrentNodeUpdated();
                StreamedNodeItem item = sCtx.currentNode();
                int itemDepth = sCtx.depth();
                if (PatternMatcher.matchesNodeTest(step.nodeTest(), item, step.axis())) {
                    childPos++;
                    if (PatternMatcher.matchesStreamedStep(step, controller, item, vars, childPos)) {
                        consumer.accept(item, null, -1, itemDepth);
                        if (outermostOnly && c.depth() >= itemDepth) {
                            c.skipSubtree(itemDepth);
                        }
                    }
                }
            } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA
                    || ev == XMLStreamConstants.COMMENT || ev == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                sCtx.ensureCurrentNodeUpdated();
                StreamedNodeItem item = sCtx.currentNode();
                int itemDepth = sCtx.depth();
                if (PatternMatcher.matchesNodeTest(step.nodeTest(), item, step.axis())) {
                    childPos++;
                    if (PatternMatcher.matchesStreamedStep(step, controller, item, vars, childPos)) {
                        consumer.accept(item, null, -1, itemDepth);
                    }
                }
            } else if (ev == XMLStreamConstants.END_ELEMENT && (rootDepth == 0 ? c.depth() == 0 : c.depth() < rootDepth)) {
                sCtx.ensureCurrentNodeUpdated();
                break;
            }
        }
    }

    private void navigatePathSteps(Controller controller, StreamContext sCtx, List<StepExpr> steps,
                                   int stepIdx, Controller.StreamNodeConsumer consumer) throws Exception {
        if (stepIdx >= steps.size()) {
            consumer.accept(sCtx.currentNode(), null, -1, sCtx.depth());
            return;
        }

        StepExpr currentStep = steps.get(stepIdx);
        boolean isLastStep = stepIdx == steps.size() - 1;

        if (isLastStep) {
            navigateSingleStep(controller, sCtx, currentStep, consumer);
            return;
        }

        if (currentStep.axis() == Axis.DESCENDANT || currentStep.axis() == Axis.DESCENDANT_OR_SELF) {
            navigateCrawling(controller, sCtx, currentStep, consumer, false);
            return;
        }

        if (currentStep.axis() == Axis.ATTRIBUTE) {
            StreamedNodeItem current = sCtx.currentNode();
            if (current != null && current.nodeKind() == NodeKind.ELEMENT) {
                for (StreamedNodeItem attr : current.attributes()) {
                    if (PatternMatcher.matchesNodeTest(currentStep.nodeTest(), attr, Axis.ATTRIBUTE)) {
                        consumer.accept(attr, null, -1, sCtx.depth());
                    }
                }
            }
            return;
        }

        int parentDepth = sCtx.depth();
        Map<String, Sequence> vars = Collections.emptyMap();
        int childPos = 0;
        boolean onlyElements = currentStep.nodeTest() instanceof NameTest
                || currentStep.nodeTest() instanceof WildcardTest
                || (currentStep.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.ELEMENT);

        if (onlyElements) {
            while (sCtx.nextChildElement(parentDepth)) {
                StreamedNodeItem child = sCtx.currentNode();
                int chDepth = sCtx.depth();
                if (PatternMatcher.matchesNodeTest(currentStep.nodeTest(), child, currentStep.axis())) {
                    childPos++;
                    if (PatternMatcher.matchesStreamedStep(currentStep, controller, child, vars, childPos)) {
                        navigatePathSteps(controller, sCtx, steps, stepIdx + 1, consumer);
                    }
                }
                if (child.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                    sCtx.cursor().skipSubtree(chDepth);
                }
            }
        } else {
            while (sCtx.nextChildNode(parentDepth)) {
                StreamedNodeItem child = sCtx.currentNode();
                int chDepth = sCtx.depth();
                if (PatternMatcher.matchesNodeTest(currentStep.nodeTest(), child, currentStep.axis())) {
                    childPos++;
                    if (PatternMatcher.matchesStreamedStep(currentStep, controller, child, vars, childPos)) {
                        navigatePathSteps(controller, sCtx, steps, stepIdx + 1, consumer);
                    }
                }
                if (child.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                    sCtx.cursor().skipSubtree(chDepth);
                }
            }
        }
    }

    private void navigateAllChildren(StreamContext sCtx, Controller.StreamNodeConsumer consumer) throws Exception {
        int parentDepth = sCtx.depth();
        while (sCtx.nextChildNode(parentDepth)) {
            StreamedNodeItem child = sCtx.currentNode();
            int chDepth = sCtx.depth();
            consumer.accept(child, null, -1, chDepth);
            if (child.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                sCtx.cursor().skipSubtree(chDepth);
            }
        }
    }

    private void navigateSingleStep(Controller controller, StreamContext sCtx, StepExpr step,
                                    Controller.StreamNodeConsumer consumer) throws Exception {
        Map<String, Sequence> vars = Collections.emptyMap();

        if (step.axis() == Axis.ATTRIBUTE) {
            StreamedNodeItem currentElem = sCtx.currentNode();
            if (currentElem != null && currentElem.nodeKind() == NodeKind.ELEMENT) {
                int attrPos = 0;
                for (StreamedNodeItem attr : currentElem.attributes()) {
                    if (PatternMatcher.matchesNodeTest(step.nodeTest(), attr, step.axis())) {
                        attrPos++;
                        if (PatternMatcher.matchesStreamedStep(step, controller, attr, vars, attrPos)) {
                            sCtx.setCurrentNode(attr);
                            try {
                                consumer.accept(attr, null, -1, sCtx.depth());
                            } finally {
                                sCtx.setCurrentNode(currentElem);
                            }
                        }
                    }
                }
            }
        } else if (step.axis() == Axis.ANCESTOR || step.axis() == Axis.ANCESTOR_OR_SELF) {
            List<StaxStreamCursor.AncestorElement> ancestors = sCtx.cursor().getAncestorElements();
            int d = 1;
            int pos = 0;
            for (StaxStreamCursor.AncestorElement a : ancestors) {
                StreamedNodeItem aItem = StreamedNodeItem.forAncestor(sCtx, a, d++);
                if (PatternMatcher.matchesNodeTest(step.nodeTest(), aItem, step.axis())) {
                    pos++;
                    if (PatternMatcher.matchesStreamedStep(step, controller, aItem, vars, pos)) {
                        consumer.accept(aItem, null, -1, d - 1);
                    }
                }
            }
            if (step.axis() == Axis.ANCESTOR_OR_SELF) {
                StreamedNodeItem current = sCtx.currentNode();
                if (PatternMatcher.matchesNodeTest(step.nodeTest(), current, step.axis())) {
                    pos++;
                    if (PatternMatcher.matchesStreamedStep(step, controller, current, vars, pos)) {
                        consumer.accept(current, null, -1, sCtx.depth());
                    }
                }
            }
        } else if (step.axis() == Axis.SELF) {
            StreamedNodeItem current = sCtx.currentNode();
            if (PatternMatcher.matchesStreamedStep(step, controller, current, vars)) {
                consumer.accept(current, null, -1, sCtx.depth());
            }
        } else if (step.axis() == Axis.CHILD) {
            int parentDepth = sCtx.depth();
            int childPos = 0;
            boolean onlyElements = step.nodeTest() instanceof NameTest
                    || step.nodeTest() instanceof WildcardTest
                    || (step.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.ELEMENT);
            if (onlyElements) {
                while (sCtx.nextChildElement(parentDepth)) {
                    StreamedNodeItem child = sCtx.currentNode();
                    int chDepth = sCtx.depth();
                    if (PatternMatcher.matchesNodeTest(step.nodeTest(), child, step.axis())) {
                        childPos++;
                        if (PatternMatcher.matchesStreamedStep(step, controller, child, vars, childPos)) {
                            consumer.accept(child, null, -1, chDepth);
                        }
                    }
                    if (child.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                        sCtx.cursor().skipSubtree(chDepth);
                    }
                }
            } else {
                while (sCtx.nextChildNode(parentDepth)) {
                    StreamedNodeItem child = sCtx.currentNode();
                    int chDepth = sCtx.depth();
                    if (PatternMatcher.matchesNodeTest(step.nodeTest(), child, step.axis())) {
                        childPos++;
                        if (PatternMatcher.matchesStreamedStep(step, controller, child, vars, childPos)) {
                            consumer.accept(child, null, -1, chDepth);
                        }
                    }
                    if (child.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                        sCtx.cursor().skipSubtree(chDepth);
                    }
                }
            }
        } else if (step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF) {
            if (step.axis() == Axis.DESCENDANT_OR_SELF) {
                StreamedNodeItem current = sCtx.currentNode();
                if (PatternMatcher.matchesStreamedStep(step, controller, current, vars)) {
                    consumer.accept(current, null, -1, sCtx.depth());
                }
            }
            navigateCrawling(controller, sCtx, step, consumer, false);
        }
    }

    private void navigateGeneralSequence(Controller controller, StreamContext sCtx, Object selectAst,
                                         Controller.StreamNodeConsumer consumer) throws Exception {
        Sequence seq = controller.evalSequence(null, -1, selectAst);
        if (seq == null) return;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof StreamedNodeItem sni) {
                consumer.accept(sni, null, -1, sni.depth());
            } else if (item instanceof NodeItem ni) {
                consumer.accept(null, ni.nodeStore(), ni.nodeId(), 0);
            } else {
                int synthId = controller != null ? controller.registerSyntheticItem(item) : -1;
                try {
                    consumer.accept(null, null, synthId, 0);
                } finally {
                    if (controller != null && TransientNodeRegistry.isSyntheticId(synthId)) {
                        controller.removeSyntheticItem(synthId);
                    }
                }
            }
        }
    }
}
