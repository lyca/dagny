package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Collections;

/**
 * Helper class handling XPath/AVT evaluation and pattern matching dispatch for Controller.
 */
public final class ControllerEvaluationHelper {

    private ControllerEvaluationHelper() {}

    private static CompiledStylesheet resolveCompiledStylesheet(Controller ctrl) {
        if (ctrl != null && ctrl.activeCompiledStylesheet() != null) {
            return ctrl.activeCompiledStylesheet();
        }
        return TransformRuntime.getActiveStylesheet();
    }

    public static Sequence evalSequence(Controller ctrl, NodeStore store, int contextNode, Object ast) {
        if (ast == null) return Sequence.empty();
        if (ast instanceof Sequence seq) return seq;
        int curPos = ctrl.currentPosition();
        int curSz = ctrl.currentSize();
        int pos = curPos > 0 ? curPos : 1;
        int sz = curSz > 0 ? curSz : 1;
        if (TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item item = ctrl.getSyntheticItem(contextNode);
            if (item != null) return evalSequenceWithFocus(ctrl, item, pos, sz, ast);
        }
        if (contextNode == NodeStore.NULL_NODE && ctrl.currentIterationItem() != null) {
            return evalSequenceWithFocus(ctrl, ctrl.currentIterationItem(), pos, sz, ast);
        }
        if ((store == null || contextNode < 0) && ctrl.hasStreamContext()) {
            StreamedNodeItem sni = ctrl.currentStreamedNode();
            if (sni != null) return evalSequenceWithFocus(ctrl, sni, pos, sz, ast);
        }
        if (ast instanceof CompiledBodyRef ref) {
            CompiledStylesheet cs = resolveCompiledStylesheet(ctrl);
            return cs != null ? cs.invokeCompiledBody(ref.index(), ctrl, store, contextNode) : Sequence.empty();
        }
        Controller.XPathEvaluatorBridge bridge = ctrl.xpathEvaluatorBridge();
        if (bridge != null) {
            return bridge.evaluate(ast, store, contextNode, pos, sz, Collections.emptyMap());
        }
        return Sequence.empty();
    }

    public static Sequence evalSequenceWithFocus(Controller ctrl, NodeStore store, int contextNode, int position, int last, Object ast) {
        if (ast == null) return Sequence.empty();
        if (TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item item = ctrl.getSyntheticItem(contextNode);
            if (item != null) return evalSequenceWithFocus(ctrl, item, position, last, ast);
        }
        if ((store == null || contextNode < 0) && ctrl.hasStreamContext()) {
            StreamedNodeItem sni = ctrl.currentStreamedNode();
            if (sni != null) return evalSequenceWithFocus(ctrl, sni, position, last, ast);
        }
        if (ast instanceof CompiledBodyRef ref) {
            CompiledStylesheet cs = resolveCompiledStylesheet(ctrl);
            if (cs == null) return Sequence.empty();
            if (ctrl != null) {
                ctrl.pushIteration(position, last);
                try {
                    return cs.invokeCompiledBody(ref.index(), ctrl, store, contextNode);
                } finally {
                    ctrl.popIteration();
                }
            }
            return cs.invokeCompiledBody(ref.index(), null, store, contextNode);
        }
        Controller.XPathEvaluatorBridge bridge = ctrl.xpathEvaluatorBridge();
        if (bridge != null) {
            return bridge.evaluate(ast, store, contextNode, position, last, Collections.emptyMap());
        }
        return Sequence.empty();
    }

    public static Sequence evalSequenceWithFocus(Controller ctrl, Item item, int position, int last, Object ast) {
        if (ast == null) return Sequence.empty();
        if (item instanceof NodeItem ni) {
            return evalSequenceWithFocus(ctrl, ni.nodeStore(), ni.nodeId(), position, last, ast);
        }
        if (ast instanceof CompiledBodyRef ref) {
            CompiledStylesheet cs = resolveCompiledStylesheet(ctrl);
            if (cs == null) return Sequence.empty();
            if (ctrl != null) {
                if (item instanceof StreamedNodeItem) {
                    ctrl.pushIteration(position, last);
                } else {
                    ctrl.pushIteration(position, last, item);
                }
                try {
                    return cs.invokeCompiledBody(ref.index(), ctrl, null, NodeStore.NULL_NODE);
                } finally {
                    ctrl.popIteration();
                }
            }
            return cs.invokeCompiledBody(ref.index(), null, null, NodeStore.NULL_NODE);
        }
        Controller.XPathEvaluatorBridge bridge = ctrl.xpathEvaluatorBridge();
        if (bridge != null) {
            return bridge.evaluateItem(ctrl, ast, item, position, last, Collections.emptyMap());
        }
        return Sequence.empty();
    }

    public static boolean matchesPattern(Controller ctrl, NodeStore store, int contextNode, Object patternAst) {
        return matchesPattern(ctrl, store, contextNode, patternAst, null);
    }

    public static boolean matchesPattern(Controller ctrl, NodeStore store, int contextNode, Object patternAst, Item current) {
        if (patternAst == null) return false;
        if (TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item item = ctrl.getSyntheticItem(contextNode);
            if (item != null) return matchesPattern(ctrl, item, patternAst);
        }
        if (contextNode == NodeStore.NULL_NODE && ctrl.currentIterationItem() != null) {
            return matchesPattern(ctrl, ctrl.currentIterationItem(), patternAst);
        }
        if ((store == null || contextNode < 0) && ctrl.hasStreamContext()) {
            StreamedNodeItem sni = ctrl.currentStreamedNode();
            if (sni != null) return matchesPattern(ctrl, sni, patternAst);
        }
        if (store == null || contextNode < 0) return false;
        Controller.PatternMatcherBridge bridge = ctrl.patternMatcherBridge();
        if (bridge != null) {
            return bridge.matches(patternAst, store, contextNode, current);
        }
        return false;
    }

    public static boolean matchesPattern(Controller ctrl, Item item, Object patternAst) {
        if (patternAst == null || item == null) return false;
        if (item instanceof NodeItem ni) {
            return matchesPattern(ctrl, ni.nodeStore(), ni.nodeId(), patternAst);
        }
        Controller.PatternMatcherBridge bridge = ctrl.patternMatcherBridge();
        if (bridge != null) {
            return bridge.matchesItem(ctrl, patternAst, item);
        }
        return false;
    }

    public static String evaluateAvt(Controller ctrl, NodeStore store, int contextNode, Object avt) {
        if (avt == null) return "";
        if (avt instanceof String s && !s.contains("{")) return s;
        if (TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item item = ctrl.getSyntheticItem(contextNode);
            if (item != null) return evaluateAvt(ctrl, item, avt);
        }
        if (contextNode == NodeStore.NULL_NODE && ctrl.currentIterationItem() != null) {
            return evaluateAvt(ctrl, ctrl.currentIterationItem(), avt);
        }
        if ((store == null || contextNode < 0) && ctrl.hasStreamContext()) {
            StreamedNodeItem sni = ctrl.currentStreamedNode();
            if (sni != null) return evaluateAvt(ctrl, sni, avt);
        }
        Controller.AvtEvaluator eval = ctrl.avtEvaluator();
        if (eval != null) {
            return eval.evaluate(store, contextNode, avt);
        }
        return avt.toString();
    }

    public static String evaluateAvt(Controller ctrl, Item item, Object avt) {
        if (avt == null) return "";
        if (avt instanceof String s && !s.contains("{")) return s;
        if (item instanceof NodeItem ni) {
            return evaluateAvt(ctrl, ni.nodeStore(), ni.nodeId(), avt);
        }
        Controller.AvtEvaluator eval = ctrl.avtEvaluator();
        if (eval != null) {
            return eval.evaluateItem(ctrl, item, avt);
        }
        return avt.toString();
    }
}
