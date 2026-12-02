// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.runtime.transform.TransientNodeRegistry;

import de.lyca.dagny.runtime.transform.Controller;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.NodeTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StaxStreamCursor;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Evaluates whether an XPath 3.1 pattern matches an XDM node in a {@link NodeStore}.
 */
public final class PatternMatcher {

    private PatternMatcher() {}

    public static boolean matches(XPathNode patternAst, NodeStore store, int nodeId) {
        return matches(patternAst, null, store, nodeId, Collections.emptyMap());
    }

    public static boolean matches(XPathNode patternAst, NodeStore store, int nodeId, Map<String, Sequence> vars) {
        return matches(patternAst, null, store, nodeId, vars);
    }

    public static boolean matches(XPathNode patternAst, NodeStore store, int nodeId, Map<String, Sequence> vars, Item current) {
        return matches(patternAst, null, store, nodeId, vars, current);
    }

    public static boolean matches(XPathNode patternAst, Controller controller, NodeStore store, int nodeId) {
        return matches(patternAst, controller, store, nodeId, Collections.emptyMap());
    }

    public static boolean matches(XPathNode patternAst, Controller controller, NodeStore store, int nodeId, Map<String, Sequence> vars) {
        if (controller == null) {
            controller = Controller.current();
        }
        if (vars == null) {
            vars = Collections.emptyMap();
        }
        Item current = null;
        if (TransientNodeRegistry.isSyntheticId(nodeId)) {
            Item synth = controller != null ? controller.getSyntheticItem(nodeId) : TransformRuntime.getSyntheticItem(nodeId);
            if (synth instanceof NodeItem ni) {
                current = ni;
            } else {
                current = synth;
            }
        } else if (nodeId != NodeStore.NULL_NODE && requiresContextItem(patternAst)) {
            current = NodeItem.of(store, nodeId);
        }
        return matches(patternAst, controller, store, nodeId, vars, current);
    }

    public static boolean matches(XPathNode patternAst, Controller controller, NodeStore store, int nodeId, Map<String, Sequence> vars, Item current) {
        if (controller == null) {
            controller = Controller.current();
        }
        if (vars == null) {
            vars = Collections.emptyMap();
        }
        if (patternAst == null || (nodeId == NodeStore.NULL_NODE && current == null)) {
            return false;
        }

        if (current instanceof StreamedNodeItem sni && (store == null || nodeId == NodeStore.NULL_NODE)) {
            return matchesStreamedPattern(patternAst, controller, sni, vars);
        }

        if (current == null && TransientNodeRegistry.isSyntheticId(nodeId)) {
            Item synth = controller != null ? controller.getSyntheticItem(nodeId) : TransformRuntime.getSyntheticItem(nodeId);
            if (synth instanceof NodeItem ni) {
                current = ni;
            } else {
                current = synth;
            }
        } else if (current == null && nodeId != NodeStore.NULL_NODE && requiresContextItem(patternAst)) {
            current = NodeItem.of(store, nodeId);
        }

        if (TransientNodeRegistry.isSyntheticId(nodeId)) {
            Item synth = controller != null ? controller.getSyntheticItem(nodeId) : TransformRuntime.getSyntheticItem(nodeId);
            if (synth instanceof NodeItem ni) {
                store = ni.nodeStore();
                nodeId = ni.nodeId();
            }
        }

        if (patternAst instanceof BinaryExpr bin) {
            if (bin.op() == BinaryOp.UNION) {
                return matches(bin.left(), controller, store, nodeId, vars, current) || matches(bin.right(), controller, store, nodeId, vars, current);
            }
            if (bin.op() == BinaryOp.INTERSECT || bin.op() == BinaryOp.EXCEPT) {
                if (store == null && current instanceof NodeItem ni) {
                    store = ni.nodeStore();
                    nodeId = ni.nodeId();
                }
                if (store == null || nodeId == NodeStore.NULL_NODE) {
                    return false;
                }
                int curId = current instanceof NodeItem ni ? ni.nodeId() : nodeId;
                int anchor = nodeId;
                while (anchor != NodeStore.NULL_NODE) {
                    XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, anchor, 1, 1, vars, NodeItem.of(store, anchor), curId, current, true);
                    Sequence seq = XPathEvaluator.eval(bin, ctx);
                    if (containsNode(seq, store, nodeId)) {
                        return true;
                    }
                    anchor = store.getParent(anchor);
                }
                return false;
            }
        }

        if (current != null && !(current instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
            if (!isPredicatePattern(patternAst)) {
                return false;
            }
        }

        if (patternAst instanceof VariableRefExpr varRef) {
            if (current != null && !(current instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
                return false;
            }
            if (current == null && nodeId != NodeStore.NULL_NODE) {
                current = NodeItem.of(store, nodeId);
            }
            if (nodeId == NodeStore.NULL_NODE && !(current instanceof NodeItem)) {
                return false;
            }
            int curId = current instanceof NodeItem ni ? ni.nodeId() : nodeId;
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, nodeId, 1, 1, vars, current, curId, current, true);
            Sequence seq = XPathEvaluator.eval(varRef, ctx);
            if (seq != null) {
                SequenceIterator it = seq.iterate();
                while (it.hasNext()) {
                    Item item = it.next();
                    if (item instanceof NodeItem ni && ni.nodeStore() == store && ni.nodeId() == nodeId) {
                        return true;
                    }
                    if (current != null && item == current) {
                        return true;
                    }
                }
            }
            return false;
        }

        if (patternAst instanceof ContextItemExpr) {
            return true;
        }

        if (patternAst instanceof FilterExpr filter) {
            if (!matches(filter.expr(), controller, store, nodeId, vars, current)) {
                return false;
            }
            if (current == null && nodeId != NodeStore.NULL_NODE) {
                current = NodeItem.of(store, nodeId);
            }
            int curId = current instanceof NodeItem ni ? ni.nodeId() : nodeId;
            int total = 1;
            int currentPos = 1;
            if (store != null && nodeId != NodeStore.NULL_NODE) {
                int p = nodeId;
                while (store.getParent(p) != NodeStore.NULL_NODE) {
                    p = store.getParent(p);
                }
                XPathEvaluator.DynamicContext rootCtx = new XPathEvaluator.DynamicContext(controller, store, p, 1, 1, vars, NodeItem.of(store, p), curId, current, true);
                Sequence allMatching = null;
                try {
                    allMatching = XPathEvaluator.eval(filter.expr(), rootCtx);
                } catch (Exception ignored) {}
                if (allMatching != null && allMatching.size() > 1) {
                    total = allMatching.size();
                    int pos = 1;
                    SequenceIterator it = allMatching.iterate();
                    while (it.hasNext()) {
                        Item item = it.next();
                        if (item instanceof NodeItem ni && ni.nodeStore() == store && ni.nodeId() == nodeId) {
                            currentPos = pos;
                            break;
                        }
                        pos++;
                    }
                }
            }
            for (XPathNode pred : filter.predicates()) {
                Item ctxItem = current != null ? current : (nodeId != NodeStore.NULL_NODE ? NodeItem.of(store, nodeId) : null);
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, nodeId, currentPos, total, vars, ctxItem, curId, current, true);
                Sequence res;
                try {
                    res = XPathEvaluator.eval(pred, ctx);
                } catch (de.lyca.dagny.runtime.error.XsltStaticError se) {
                    throw se;
                } catch (de.lyca.dagny.runtime.error.XsltDynamicError de) {
                    if ("XTDE0640".equals(de.errorCode())) {
                        throw de;
                    }
                    return false;
                } catch (Exception e) {
                    return false;
                }
                Item head = res != null ? res.head() : null;
                if (res != null && res.size() == 1 && head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                    if (!XPathEvaluator.matchesPosition(ai, currentPos)) {
                        return false;
                    }
                } else if (!XdmCoercion.effectiveBooleanValue(res)) {
                    return false;
                }
            }
            return true;
        }

        if (patternAst instanceof FunctionCallExpr fn) {
            if (current == null && nodeId != NodeStore.NULL_NODE) {
                current = NodeItem.of(store, nodeId);
            }
            int curId = current instanceof NodeItem ni ? ni.nodeId() : nodeId;
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, nodeId, 1, 1, vars, current, curId, current, true);
            Sequence seq = XPathEvaluator.eval(fn, ctx);
            if (seq != null) {
                SequenceIterator it = seq.iterate();
                while (it.hasNext()) {
                    Item item = it.next();
                    if (item == current || Objects.equals(item, current)) return true;
                    if (item instanceof NodeItem ni && ni.nodeStore() == store && ni.nodeId() == nodeId) {
                        return true;
                    }
                }
            }
            return false;
        }

        if (patternAst instanceof SimpleMapExpr sme) {
            if (sme.isSlash()) {
                if (store == null && current instanceof NodeItem ni) {
                    store = ni.nodeStore();
                    nodeId = ni.nodeId();
                }
                if (store == null || nodeId == NodeStore.NULL_NODE) {
                    return false;
                }
                int curId = current instanceof NodeItem ni ? ni.nodeId() : nodeId;
                int parent = store.getParent(nodeId);
                if (parent != NodeStore.NULL_NODE) {
                    if (matches(sme.left(), controller, store, parent, vars, NodeItem.of(store, parent))) {
                        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, parent, 1, 1, vars, NodeItem.of(store, parent), curId, current, true);
                        Sequence seq = XPathEvaluator.eval(sme.right(), ctx);
                        if (containsNode(seq, store, nodeId)) {
                            return true;
                        }
                    }
                }
                int ancestor = parent != NodeStore.NULL_NODE ? store.getParent(parent) : NodeStore.NULL_NODE;
                while (ancestor != NodeStore.NULL_NODE) {
                    if (matches(sme.left(), controller, store, ancestor, vars, NodeItem.of(store, ancestor))) {
                        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, ancestor, 1, 1, vars, NodeItem.of(store, ancestor), curId, current, true);
                        Sequence seq = XPathEvaluator.eval(sme.right(), ctx);
                        if (containsNode(seq, store, nodeId)) {
                            return true;
                        }
                    }
                    ancestor = store.getParent(ancestor);
                }
                if (parent == NodeStore.NULL_NODE && matches(sme.left(), controller, store, nodeId, vars, current)) {
                    XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, nodeId, 1, 1, vars, current, curId, current, true);
                    Sequence seq = XPathEvaluator.eval(sme.right(), ctx);
                    if (containsNode(seq, store, nodeId)) {
                        return true;
                    }
                }
                return false;
            }
            if (current == null && nodeId != NodeStore.NULL_NODE) {
                current = NodeItem.of(store, nodeId);
            }
            int curId = current instanceof NodeItem ni ? ni.nodeId() : nodeId;
            int root = store.getDocumentNode();
            if (root != NodeStore.NULL_NODE) {
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, root, 1, 1, vars, NodeItem.of(store, root), curId, current, true);
                Sequence seq = XPathEvaluator.eval(sme, ctx);
                if (containsNode(seq, store, nodeId)) {
                    return true;
                }
            }
            int ancestor = store.getParent(nodeId);
            while (ancestor != NodeStore.NULL_NODE) {
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, ancestor, 1, 1, vars, NodeItem.of(store, ancestor), curId, current, true);
                Sequence seq = XPathEvaluator.eval(sme, ctx);
                if (containsNode(seq, store, nodeId)) {
                    return true;
                }
                ancestor = store.getParent(ancestor);
            }
            return false;
        }

        if (current instanceof StreamedNodeItem sni && (store == null || nodeId == NodeStore.NULL_NODE)) {
            return matchesStreamedPattern(patternAst, controller, sni, vars);
        }

        if (patternAst instanceof PathExpr path) {
            // Root document match: "/"
            if (path.isAbsolute() && path.steps().isEmpty() && path.initialExpr() == null) {
                return store.getNodeKind(nodeId) == NodeKind.DOCUMENT;
            }

            if (path.isAbsolute()) {
                int p = nodeId;
                while (store.getParent(p) != NodeStore.NULL_NODE) {
                    p = store.getParent(p);
                }
                if (store.getNodeKind(p) != NodeKind.DOCUMENT) {
                    return false;
                }
            }

            if (path.steps().isEmpty()) {
                if (path.initialExpr() != null) {
                    return matches(path.initialExpr(), controller, store, nodeId, vars, current);
                }
                return false;
            }

            int stepCount = path.steps().size();
            StepExpr lastStep = path.steps().get(stepCount - 1);

            if (stepCount > 1 && (lastStep.axis() == Axis.DESCENDANT || lastStep.axis() == Axis.DESCENDANT_OR_SELF) && !lastStep.predicates().isEmpty()) {
                if (!matchesNodeTest(lastStep.nodeTest(), store, nodeId, lastStep.axis())) {
                    return false;
                }
                int curId = current instanceof NodeItem ni ? ni.nodeId() : nodeId;
                int ancestor = lastStep.axis() == Axis.DESCENDANT_OR_SELF ? nodeId : store.getParent(nodeId);
                while (ancestor != NodeStore.NULL_NODE) {
                    boolean prefixMatches;
                    if (stepCount == 2) {
                        prefixMatches = matchesStep(path.steps().get(0), controller, store, ancestor, vars, current);
                        if (prefixMatches && path.isAbsolute()) {
                            int p = store.getParent(ancestor);
                            prefixMatches = p != NodeStore.NULL_NODE && store.getNodeKind(p) == NodeKind.DOCUMENT;
                        } else if (prefixMatches && path.initialExpr() != null) {
                            int p = store.getParent(ancestor);
                            prefixMatches = p != NodeStore.NULL_NODE && matches(path.initialExpr(), controller, store, p, vars, NodeItem.of(store, p));
                        }
                    } else {
                        prefixMatches = matchesStep(path.steps().get(stepCount - 2), controller, store, ancestor, vars, current)
                                && matchPathSteps(path.steps(), stepCount - 3, path.initialExpr(), controller, store, ancestor, path.isAbsolute(), vars, current);
                    }
                    if (prefixMatches) {
                        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, ancestor, 1, 1, vars, NodeItem.of(store, ancestor), curId, current, true);
                        Sequence seq = XPathEvaluator.eval(lastStep, ctx);
                        if (containsNode(seq, store, nodeId)) {
                            return true;
                        }
                    }
                    ancestor = store.getParent(ancestor);
                }
                return false;
            }

            if (!matchesStep(lastStep, controller, store, nodeId, vars, current)) {
                return false;
            }

            // Single step:
            if (stepCount == 1) {
                if (path.isAbsolute()) {
                    int parent = store.getParent(nodeId);
                    return parent != NodeStore.NULL_NODE && store.getNodeKind(parent) == NodeKind.DOCUMENT;
                }
                if (path.initialExpr() != null) {
                    if (lastStep.axis() == Axis.DESCENDANT || lastStep.axis() == Axis.DESCENDANT_OR_SELF) {
                        int ancestor = store.getParent(nodeId);
                        while (ancestor != NodeStore.NULL_NODE) {
                            if (matches(path.initialExpr(), controller, store, ancestor, vars, NodeItem.of(store, ancestor))) {
                                return true;
                            }
                            ancestor = store.getParent(ancestor);
                        }
                        return false;
                    } else {
                        int parent = store.getParent(nodeId);
                        if (parent == NodeStore.NULL_NODE) {
                            return false;
                        }
                        return matches(path.initialExpr(), controller, store, parent, vars, NodeItem.of(store, parent));
                    }
                }
                return true;
            }

            // Multi-step pattern, e.g. "chapter/section" or "doc//item"
            return matchPathSteps(path.steps(), stepCount - 2, path.initialExpr(), controller, store, nodeId, path.isAbsolute(), vars, current);
        }

        if (patternAst instanceof WildcardExpr) {
            return store.getNodeKind(nodeId) == NodeKind.ELEMENT;
        }

        if (patternAst instanceof StepExpr step) {
            return matchesStep(step, controller, store, nodeId, vars, current);
        }

        return false;
    }

    private static boolean requiresContextItem(XPathNode node) {
        if (node == null) {
            return false;
        }
        if (node instanceof VariableRefExpr || node instanceof FunctionCallExpr
                || node instanceof SimpleMapExpr || node instanceof FilterExpr) {
            return true;
        }
        if (node instanceof BinaryExpr bin) {
            return requiresContextItem(bin.left()) || requiresContextItem(bin.right());
        }
        if (node instanceof PathExpr path) {
            if (path.initialExpr() != null) {
                return true;
            }
            List<StepExpr> steps = path.steps();
            for (int i = 0, sz = steps.size(); i < sz; i++) {
                if (requiresContextItem(steps.get(i))) {
                    return true;
                }
            }
            return false;
        }
        if (node instanceof StepExpr step) {
            return !step.predicates().isEmpty();
        }
        return false;
    }

    private static boolean containsNode(Sequence seq, NodeStore store, int nodeId) {
        if (seq == null) return false;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni && ni.nodeStore() == store && ni.nodeId() == nodeId) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchPathSteps(java.util.List<StepExpr> steps, int stepIdx, XPathNode initialExpr, Controller controller, NodeStore store, int currentNode, boolean isAbsolute, Map<String, Sequence> vars, Item current) {
        if (stepIdx < 0) {
            if (isAbsolute) {
                int parent = store.getParent(currentNode);
                return parent != NodeStore.NULL_NODE && store.getNodeKind(parent) == NodeKind.DOCUMENT;
            }
            if (initialExpr != null) {
                int parent = store.getParent(currentNode);
                if (parent == NodeStore.NULL_NODE) {
                    return false;
                }
                return matches(initialExpr, controller, store, parent, vars, NodeItem.of(store, parent));
            }
            return true;
        }

        StepExpr step = steps.get(stepIdx);
        StepExpr nextStep = steps.get(stepIdx + 1);

        if (step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF) {
            if (stepIdx == 0) {
                if (isAbsolute) {
                    int p = currentNode;
                    while (store.getParent(p) != NodeStore.NULL_NODE) {
                        p = store.getParent(p);
                    }
                    return store.getNodeKind(p) == NodeKind.DOCUMENT;
                }
                if (initialExpr != null) {
                    int ancestor = store.getParent(currentNode);
                    while (ancestor != NodeStore.NULL_NODE) {
                        if (matches(initialExpr, controller, store, ancestor, vars, NodeItem.of(store, ancestor))) {
                            return true;
                        }
                        ancestor = store.getParent(ancestor);
                    }
                    return false;
                }
                return true;
            }
            int ancestor = store.getParent(currentNode);
            while (ancestor != NodeStore.NULL_NODE) {
                if (matchesStep(steps.get(stepIdx - 1), controller, store, ancestor, vars, current)) {
                    if (matchPathSteps(steps, stepIdx - 2, initialExpr, controller, store, ancestor, isAbsolute, vars, current)) {
                        return true;
                    }
                }
                ancestor = store.getParent(ancestor);
            }
            return false;
        } else if (nextStep.axis() == Axis.DESCENDANT) {
            int ancestor = store.getParent(currentNode);
            while (ancestor != NodeStore.NULL_NODE) {
                if (matchesStep(step, controller, store, ancestor, vars, current)) {
                    if (matchPathSteps(steps, stepIdx - 1, initialExpr, controller, store, ancestor, isAbsolute, vars, current)) {
                        return true;
                    }
                }
                ancestor = store.getParent(ancestor);
            }
            return false;
        } else {
            int parent = store.getParent(currentNode);
            if (parent == NodeStore.NULL_NODE || !matchesStep(step, controller, store, parent, vars, current)) {
                return false;
            }
            return matchPathSteps(steps, stepIdx - 1, initialExpr, controller, store, parent, isAbsolute, vars, current);
        }
    }

    private static boolean matchesStep(StepExpr step, Controller controller, NodeStore store, int nodeId, Map<String, Sequence> vars, Item current) {
        byte kind = store.getNodeKind(nodeId);

        if (step.axis() == Axis.ATTRIBUTE) {
            if (kind != NodeKind.ATTRIBUTE) {
                return false;
            }
        } else if (step.axis() == Axis.SELF) {
            // self:: axis can match any kind supported by node test
        } else if (step.axis() == Axis.NAMESPACE) {
            if (kind != NodeKind.NAMESPACE) {
                return false;
            }
        } else {
            // child axis patterns cannot match attributes, namespace, or document directly
            if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.NAMESPACE) {
                return false;
            }
            if (kind == NodeKind.DOCUMENT) {
                return false;
            }
        }

        if (!matchesNodeTest(step.nodeTest(), store, nodeId, step.axis())) {
            return false;
        }

        // Evaluate predicates if present
        if (!step.predicates().isEmpty()) {
            int parent = store.getParent(nodeId);
            List<Integer> candidates = new ArrayList<>();
            if (parent != NodeStore.NULL_NODE) {
                if (step.axis() == Axis.ATTRIBUTE) {
                    for (int a = store.getFirstAttribute(parent); a != -1; a = store.getNextAttribute(a)) {
                        if (matchesNodeTest(step.nodeTest(), store, a, step.axis())) {
                            candidates.add(a);
                        }
                    }
                } else {
                    for (int c = store.getFirstChild(parent); c != -1; c = store.getNextSibling(c)) {
                        if (matchesNodeTest(step.nodeTest(), store, c, step.axis())) {
                            candidates.add(c);
                        }
                    }
                }
            } else {
                candidates.add(nodeId);
            }

            if (current == null && nodeId != NodeStore.NULL_NODE) {
                current = NodeItem.of(store, nodeId);
            }
            int curId = current instanceof NodeItem ni ? ni.nodeId() : nodeId;
            for (XPathNode pred : step.predicates()) {
                int total = candidates.size();
                int currentPos = candidates.indexOf(nodeId) + 1;
                if (currentPos == 0) {
                    return false;
                }

                Item ctxItem = NodeItem.of(store, nodeId);
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, store, nodeId, currentPos, total, vars, ctxItem, curId, current, true);
                Sequence res;
                try {
                    res = XPathEvaluator.eval(pred, ctx);
                } catch (de.lyca.dagny.runtime.error.XsltStaticError se) {
                    throw se;
                } catch (de.lyca.dagny.runtime.error.XsltDynamicError de) {
                    if ("XTDE0640".equals(de.errorCode())) {
                        throw de;
                    }
                    return false;
                } catch (Exception e) {
                    return false;
                }
                Item head = res != null ? res.head() : null;
                if (res != null && res.size() == 1 && head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                    if (!XPathEvaluator.matchesPosition(ai, currentPos)) {
                        return false;
                    }
                } else {
                    boolean ebv;
                    try {
                        ebv = XdmCoercion.effectiveBooleanValue(res);
                    } catch (Exception e) {
                        return false;
                    }
                    if (!ebv) {
                        return false;
                    }
                }

                // Filter candidates for subsequent predicates
                List<Integer> nextCandidates = new ArrayList<>();
                for (int candId : candidates) {
                    int pos = candidates.indexOf(candId) + 1;
                    Item cItem = NodeItem.of(store, candId);
                    XPathEvaluator.DynamicContext cCtx = new XPathEvaluator.DynamicContext(controller, store, candId, pos, total, vars, cItem, curId, current, true);
                    Sequence cRes;
                    try {
                        cRes = XPathEvaluator.eval(pred, cCtx);
                    } catch (de.lyca.dagny.runtime.error.XsltStaticError se) {
                        throw se;
                    } catch (de.lyca.dagny.runtime.error.XsltDynamicError de) {
                        if ("XTDE0640".equals(de.errorCode())) {
                            throw de;
                        }
                        continue;
                    } catch (Exception e) {
                        continue;
                    }
                    Item cHead = cRes != null ? cRes.head() : null;
                    if (cRes != null && cRes.size() == 1 && cHead instanceof AtomicItem cAi && isNumeric(cAi.atomicType())) {
                        if (XPathEvaluator.matchesPosition(cAi, pos)) {
                            nextCandidates.add(candId);
                        }
                    } else {
                        boolean ebv;
                        try {
                            ebv = XdmCoercion.effectiveBooleanValue(cRes);
                        } catch (Exception e) {
                            continue;
                        }
                        if (ebv) {
                            nextCandidates.add(candId);
                        }
                    }
                }
                candidates = nextCandidates;
            }
        }

        return true;
    }

    private static boolean matchesNodeTest(NodeTest test, NodeStore store, int nodeId, Axis axis) {
        byte kind = store.getNodeKind(nodeId);
        if (test instanceof NameTest nt) {
            if (axis == Axis.ATTRIBUTE) {
                if (kind != NodeKind.ATTRIBUTE) return false;
            } else if (axis == Axis.NAMESPACE) {
                if (kind != NodeKind.NAMESPACE) return false;
            } else if (axis != Axis.SELF) {
                if (kind != NodeKind.ELEMENT) return false;
            }
            String local = store.getLocalName(nodeId);
            if (!Objects.equals(nt.localName(), local)) {
                return false;
            }
            String nodeUri = store.getUri(nodeId);
            if (nt.uri() != null) {
                return Objects.equals(nt.uri(), nodeUri);
            } else {
                return nodeUri == null || nodeUri.isEmpty();
            }
        } else if (test instanceof KindTest kt) {
            if (kt.kind() != NodeKind.ANY && kt.kind() != kind) {
                return false;
            }
            if (kt.kind() == NodeKind.DOCUMENT) {
                if (kt.elementTest() != null) {
                    int elemChild = NodeStore.NULL_NODE;
                    for (int c = store.getFirstChild(nodeId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                        byte ck = store.getNodeKind(c);
                        if (ck == NodeKind.ELEMENT) {
                            if (elemChild != NodeStore.NULL_NODE) return false;
                            elemChild = c;
                        } else if (ck == NodeKind.TEXT) {
                            String txt = store.getStringValue(c);
                            if (txt != null && !txt.isBlank()) return false;
                        }
                    }
                    if (elemChild == NodeStore.NULL_NODE) return false;
                    return matchesNodeTest(kt.elementTest(), store, elemChild, Axis.CHILD);
                }
                return true;
            }
            if (kt.name() != null && !kt.name().equals("*")) {
                String local = store.getLocalName(nodeId);
                String matchName = kt.name();
                if (matchName.contains(":")) {
                    matchName = matchName.substring(matchName.indexOf(":") + 1);
                }
                if (!Objects.equals(matchName, local)) {
                    return false;
                }
            }
            if (kt.typeName() != null) {
                String t = kt.typeName();
                if (t.contains(":")) t = t.substring(t.indexOf(":") + 1);
                if (kind == NodeKind.ATTRIBUTE) {
                    if (!t.equals("untypedAtomic") && !t.equals("anySimpleType") && !t.equals("anyAtomicType")) {
                        return false;
                    }
                } else if (kind == NodeKind.ELEMENT) {
                    if (!t.equals("untyped") && !t.equals("anyType")) {
                        return false;
                    }
                }
            }
            return true;
        } else if (test instanceof WildcardTest wt) {
            if (axis == Axis.ATTRIBUTE) {
                if (kind != NodeKind.ATTRIBUTE) return false;
            } else if (axis == Axis.NAMESPACE) {
                if (kind != NodeKind.NAMESPACE) return false;
            } else if (axis != Axis.SELF) {
                if (kind != NodeKind.ELEMENT) return false;
            }
            int code = store.getNameCode(nodeId);
            if (wt.localName() != null) {
                String local = store.getLocalName(nodeId);
                return Objects.equals(wt.localName(), local);
            }
            if (wt.uri() != null) {
                if (code == -1) return false;
                String uri = store.getNamePool().getUri(code);
                return Objects.equals(wt.uri(), uri);
            }
            if (wt.prefix() != null) {
                if (code == -1) return false;
                String p = store.getNamePool().getPrefix(code);
                return Objects.equals(wt.prefix(), p);
            }
            return true;
        }
        return false;
    }


    private static boolean matchesStreamedPattern(XPathNode patternAst, Controller controller, StreamedNodeItem sni, Map<String, Sequence> vars) {
        if (patternAst == null) return false;
        if (patternAst instanceof BinaryExpr bin) {
            if (bin.op() == BinaryOp.UNION) {
                return matchesStreamedPattern(bin.left(), controller, sni, vars) || matchesStreamedPattern(bin.right(), controller, sni, vars);
            }
            if (bin.op() == BinaryOp.INTERSECT) {
                return matchesStreamedPattern(bin.left(), controller, sni, vars) && matchesStreamedPattern(bin.right(), controller, sni, vars);
            }
            if (bin.op() == BinaryOp.EXCEPT) {
                return matchesStreamedPattern(bin.left(), controller, sni, vars) && !matchesStreamedPattern(bin.right(), controller, sni, vars);
            }
        }
        if (patternAst instanceof ContextItemExpr) {
            return true;
        }
        if (patternAst instanceof WildcardExpr) {
            return sni.nodeKind() == NodeKind.ELEMENT;
        }
        if (patternAst instanceof FilterExpr filter) {
            if (!matchesStreamedPattern(filter.expr(), controller, sni, vars)) {
                return false;
            }
            for (XPathNode pred : filter.predicates()) {
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, sni, 1, 1, vars);
                Sequence res;
                try {
                    res = XPathEvaluator.eval(pred, ctx);
                } catch (de.lyca.dagny.runtime.error.XsltStaticError se) {
                    throw se;
                } catch (de.lyca.dagny.runtime.error.XsltDynamicError de) {
                    if ("XTDE0640".equals(de.errorCode())) {
                        throw de;
                    }
                    return false;
                } catch (Exception e) {
                    return false;
                }
                Item head = res != null ? res.head() : null;
                if (res != null && res.size() == 1 && head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                    if (!XPathEvaluator.matchesPosition(ai, 1)) {
                        return false;
                    }
                } else {
                    boolean ebv;
                    try {
                        ebv = XdmCoercion.effectiveBooleanValue(res);
                    } catch (Exception e) {
                        return false;
                    }
                    if (!ebv) {
                        return false;
                    }
                }
            }
            return true;
        }
        if (patternAst instanceof StepExpr step) {
            return matchesStreamedStep(step, controller, sni, vars);
        }
        if (patternAst instanceof PathExpr path) {
            if (path.steps().isEmpty()) {
                return path.isAbsolute() && sni.nodeKind() == NodeKind.DOCUMENT;
            }
            int stepCount = path.steps().size();
            StepExpr lastStep = path.steps().get(stepCount - 1);
            if (!matchesStreamedStep(lastStep, controller, sni, vars)) {
                return false;
            }
            if (stepCount == 1) {
                if (path.isAbsolute()) {
                    if (sni.nodeKind() == NodeKind.ELEMENT) {
                        return sni.depth() == 1;
                    }
                    return false;
                }
                return true;
            }
            StreamContext sc = sni.streamContext();
            if (sc == null || sc.cursor() == null) {
                return false;
            }
            List<StaxStreamCursor.AncestorElement> stack = sc.cursor().getAncestorStack();
            List<StaxStreamCursor.AncestorElement> ancestors;
            if (sni.nodeKind() == NodeKind.ELEMENT) {
                if (stack.size() <= 1) {
                    ancestors = Collections.emptyList();
                } else {
                    ancestors = stack.subList(0, stack.size() - 1);
                }
            } else {
                ancestors = stack;
            }
            return matchStreamedPathSteps(path.steps(), stepCount - 2, ancestors, ancestors.size() - 1, sc, controller, path.isAbsolute(), vars);
        }
        return false;
    }

    private static boolean matchStreamedPathSteps(
            List<StepExpr> steps, int stepIdx,
            List<StaxStreamCursor.AncestorElement> ancestors, int ancestorIdx,
            StreamContext sc, Controller controller,
            boolean isAbsolute, Map<String, Sequence> vars) {

        if (stepIdx < 0) {
            if (isAbsolute) {
                return ancestorIdx == -1;
            }
            return true;
        }

        if (ancestorIdx < 0) {
            return false;
        }

        StepExpr step = steps.get(stepIdx);
        StepExpr nextStep = steps.get(stepIdx + 1);

        if (step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF) {
            if (stepIdx == 0) {
                return true;
            }
            StepExpr prevStep = steps.get(stepIdx - 1);
            for (int a = ancestorIdx; a >= 0; a--) {
                StreamedNodeItem aNode = StreamedNodeItem.forAncestor(sc, ancestors.get(a), a + 1);
                if (matchesStreamedStep(prevStep, controller, aNode, vars)) {
                    if (matchStreamedPathSteps(steps, stepIdx - 2, ancestors, a - 1, sc, controller, isAbsolute, vars)) {
                        return true;
                    }
                }
            }
            return false;
        } else if (nextStep.axis() == Axis.DESCENDANT) {
            for (int a = ancestorIdx; a >= 0; a--) {
                StreamedNodeItem aNode = StreamedNodeItem.forAncestor(sc, ancestors.get(a), a + 1);
                if (matchesStreamedStep(step, controller, aNode, vars)) {
                    if (matchStreamedPathSteps(steps, stepIdx - 1, ancestors, a - 1, sc, controller, isAbsolute, vars)) {
                        return true;
                    }
                }
            }
            return false;
        } else {
            StreamedNodeItem aNode = StreamedNodeItem.forAncestor(sc, ancestors.get(ancestorIdx), ancestorIdx + 1);
            if (!matchesStreamedStep(step, controller, aNode, vars)) {
                return false;
            }
            return matchStreamedPathSteps(steps, stepIdx - 1, ancestors, ancestorIdx - 1, sc, controller, isAbsolute, vars);
        }
    }

    public static boolean matchesStreamedStep(StepExpr step, Controller controller, StreamedNodeItem sni, Map<String, Sequence> vars) {
        return matchesStreamedStep(step, controller, sni, vars, 1);
    }

    public static boolean matchesStreamedStep(StepExpr step, Controller controller, StreamedNodeItem sni, Map<String, Sequence> vars, int position) {
        byte kind = sni.nodeKind();
        if (step.axis() == Axis.ATTRIBUTE) {
            if (kind != NodeKind.ATTRIBUTE) return false;
        } else if (step.axis() == Axis.SELF) {
            // self matches any kind
        } else {
            if (kind == NodeKind.ATTRIBUTE) return false;
            if (kind == NodeKind.DOCUMENT && !(step.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.DOCUMENT)) return false;
        }
        if (!matchesNodeTest(step.nodeTest(), sni, step.axis())) {
            return false;
        }
        if (!step.predicates().isEmpty()) {
            for (XPathNode pred : step.predicates()) {
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(controller, sni, position, -1, vars);
                Sequence res;
                try {
                    res = XPathEvaluator.eval(pred, ctx);
                } catch (de.lyca.dagny.runtime.error.XsltStaticError se) {
                    throw se;
                } catch (de.lyca.dagny.runtime.error.XsltDynamicError de) {
                    if ("XTDE0640".equals(de.errorCode())) {
                        throw de;
                    }
                    return false;
                } catch (Exception e) {
                    return false;
                }
                Item head = res != null ? res.head() : null;
                if (res != null && res.size() == 1 && head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                    if (!XPathEvaluator.matchesPosition(ai, position)) {
                        return false;
                    }
                } else {
                    boolean ebv;
                    try {
                        ebv = XdmCoercion.effectiveBooleanValue(res);
                    } catch (Exception e) {
                        return false;
                    }
                    if (!ebv) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    public static boolean matchesNodeTest(NodeTest test, de.lyca.dagny.runtime.xdm.XdmNode node, Axis axis) {
        byte kind = node.nodeKind();
        if (test instanceof NameTest nt) {
            if (axis == Axis.ATTRIBUTE) {
                if (kind != NodeKind.ATTRIBUTE) return false;
            } else if (axis != Axis.SELF) {
                if (kind != NodeKind.ELEMENT) return false;
            }
            if (!Objects.equals(nt.localName(), node.localName())) {
                return false;
            }
            String nodeUri = node.uri();
            if (nt.uri() != null) {
                return Objects.equals(nt.uri(), nodeUri);
            } else {
                return nodeUri == null || nodeUri.isEmpty();
            }
        } else if (test instanceof KindTest kt) {
            if (kt.kind() != NodeKind.ANY && kt.kind() != kind) {
                return false;
            }
            if (kt.kind() == NodeKind.DOCUMENT) {
                if (kt.elementTest() != null && node instanceof NodeItem ni) {
                    return matchesNodeTest(kt, ni.nodeStore(), ni.nodeId(), axis);
                }
                return true;
            }
            if (kt.name() != null && !kt.name().equals("*")) {
                String local = node.localName();
                String matchName = kt.name();
                if (matchName.contains(":")) {
                    matchName = matchName.substring(matchName.indexOf(":") + 1);
                }
                if (!Objects.equals(matchName, local)) {
                    return false;
                }
            }
            return true;
        } else if (test instanceof WildcardTest wt) {
            if (axis == Axis.ATTRIBUTE) {
                if (kind != NodeKind.ATTRIBUTE) return false;
            } else if (axis != Axis.SELF) {
                if (kind != NodeKind.ELEMENT) return false;
            }
            if (wt.localName() != null) {
                return Objects.equals(wt.localName(), node.localName());
            }
            if (wt.uri() != null) {
                return Objects.equals(wt.uri(), node.uri());
            }
            if (wt.prefix() != null) {
                return Objects.equals(wt.prefix(), node.prefix());
            }
            return true;
        }
        return false;
    }

    private static boolean isNumeric(AtomicType type) {
        return type == AtomicType.INTEGER || type == AtomicType.DECIMAL ||
               type == AtomicType.DOUBLE || type == AtomicType.FLOAT;
    }

    private static boolean isPredicatePattern(XPathNode ast) {
        if (ast instanceof ContextItemExpr) {
            return true;
        }
        if (ast instanceof FilterExpr filter) {
            return isPredicatePattern(filter.expr());
        }
        if (ast instanceof BinaryExpr bin) {
            return isPredicatePattern(bin.left()) && isPredicatePattern(bin.right());
        }
        return false;
    }
}
