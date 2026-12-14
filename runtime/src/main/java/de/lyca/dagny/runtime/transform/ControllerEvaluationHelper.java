// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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

    private static Object unwrapAst(Object ast) {
        if (ast instanceof CompiledXPathRef ref) {
            return ref.fallbackAst();
        }
        if (ast instanceof CompiledPatternRef ref) {
            return ref.fallbackAst();
        }
        return ast;
    }

    private static IllegalStateException unexpectedAstFallback(String kind, Object ast) {
        return new IllegalStateException("Unexpected AST interpreter fallback for " + kind + ": " + ast);
    }

    public static Sequence evalSequence(Controller ctrl, NodeStore store, int contextNode, Object ast) {
        if (ast == null) return Sequence.empty();
        if (ast instanceof Sequence seq) return seq;
        Controller effCtrl = TransformFunctionHelper.ensureController(ctrl);
        int curPos = effCtrl != null ? effCtrl.currentPosition() : 0;
        int curSz = effCtrl != null ? effCtrl.currentSize() : 0;
        int pos = curPos > 0 ? curPos : 1;
        int sz = curSz > 0 ? curSz : 1;
        if (TransientNodeRegistry.isSyntheticId(contextNode) && effCtrl != null) {
            Item item = effCtrl.getSyntheticItem(contextNode);
            if (item != null) return evalSequenceWithFocus(effCtrl, item, pos, sz, ast);
        }
        if (contextNode == NodeStore.NULL_NODE && effCtrl != null && effCtrl.currentIterationItem() != null) {
            return evalSequenceWithFocus(effCtrl, effCtrl.currentIterationItem(), pos, sz, ast);
        }
        if ((store == null || contextNode < 0) && effCtrl != null && effCtrl.hasStreamContext()) {
            StreamedNodeItem sni = effCtrl.currentStreamedNode();
            if (sni != null) return evalSequenceWithFocus(effCtrl, sni, pos, sz, ast);
        }
        if (ast instanceof CompiledBodyRef ref) {
            CompiledStylesheet cs = resolveCompiledStylesheet(effCtrl);
            return cs != null ? cs.invokeCompiledBody(ref.index(), effCtrl, store, contextNode) : Sequence.empty();
        }
        if (ast instanceof CompiledXPathRef ref && ref.index() >= 0) {
            CompiledStylesheet cs = resolveCompiledStylesheet(effCtrl);
            if (cs != null && effCtrl != null) {
                return cs.invokeCompiledXPath(ref.index(), effCtrl, store, contextNode);
            }
        }
        Object fallbackAst = unwrapAst(ast);
        if (fallbackAst != null && effCtrl != null && effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
            throw unexpectedAstFallback("XPath expression", fallbackAst);
        }
        Controller.XPathEvaluatorBridge bridge = effCtrl != null ? effCtrl.xpathEvaluatorBridge() : null;
        if (bridge != null && fallbackAst != null) {
            return bridge.evaluate(fallbackAst, store, contextNode, pos, sz, Collections.emptyMap());
        }
        return Sequence.empty();
    }

    public static Sequence evalSequenceWithFocus(Controller ctrl, NodeStore store, int contextNode, int position, int last, Object ast) {
        if (ast == null) return Sequence.empty();
        Controller effCtrl = TransformFunctionHelper.ensureController(ctrl);
        if (TransientNodeRegistry.isSyntheticId(contextNode) && effCtrl != null) {
            Item item = effCtrl.getSyntheticItem(contextNode);
            if (item != null) return evalSequenceWithFocus(effCtrl, item, position, last, ast);
        }
        if ((store == null || contextNode < 0) && effCtrl != null && effCtrl.hasStreamContext()) {
            StreamedNodeItem sni = effCtrl.currentStreamedNode();
            if (sni != null) return evalSequenceWithFocus(effCtrl, sni, position, last, ast);
        }
        if (ast instanceof CompiledBodyRef ref) {
            CompiledStylesheet cs = resolveCompiledStylesheet(effCtrl);
            if (cs == null) return Sequence.empty();
            if (effCtrl != null) {
                effCtrl.pushIteration(position, last);
                try {
                    return cs.invokeCompiledBody(ref.index(), effCtrl, store, contextNode);
                } finally {
                    effCtrl.popIteration();
                }
            }
            return cs.invokeCompiledBody(ref.index(), null, store, contextNode);
        }
        if (ast instanceof CompiledXPathRef ref && ref.index() >= 0) {
            CompiledStylesheet cs = resolveCompiledStylesheet(effCtrl);
            if (cs != null && effCtrl != null) {
                effCtrl.pushIteration(position, last);
                try {
                    return cs.invokeCompiledXPath(ref.index(), effCtrl, store, contextNode);
                } finally {
                    effCtrl.popIteration();
                }
            }
        }
        Object fallbackAst = unwrapAst(ast);
        if (fallbackAst != null && effCtrl != null && effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
            throw unexpectedAstFallback("XPath expression", fallbackAst);
        }
        Controller.XPathEvaluatorBridge bridge = effCtrl != null ? effCtrl.xpathEvaluatorBridge() : null;
        if (bridge != null && fallbackAst != null) {
            return bridge.evaluate(fallbackAst, store, contextNode, position, last, Collections.emptyMap());
        }
        return Sequence.empty();
    }

    public static Sequence evalSequenceWithFocus(Controller ctrl, Item item, int position, int last, Object ast) {
        if (ast == null) return Sequence.empty();
        if (item instanceof NodeItem ni) {
            return evalSequenceWithFocus(ctrl, ni.nodeStore(), ni.nodeId(), position, last, ast);
        }
        Controller effCtrl = TransformFunctionHelper.ensureController(ctrl);
        if (ast instanceof CompiledBodyRef ref) {
            CompiledStylesheet cs = resolveCompiledStylesheet(effCtrl);
            if (cs == null) return Sequence.empty();
            if (effCtrl != null) {
                if (item instanceof StreamedNodeItem) {
                    effCtrl.pushIteration(position, last);
                } else {
                    effCtrl.pushIteration(position, last, item);
                }
                try {
                    return cs.invokeCompiledBody(ref.index(), effCtrl, null, NodeStore.NULL_NODE);
                } finally {
                    effCtrl.popIteration();
                }
            }
            return cs.invokeCompiledBody(ref.index(), null, null, NodeStore.NULL_NODE);
        }
        if (ast instanceof CompiledXPathRef ref && ref.index() >= 0) {
            CompiledStylesheet cs = resolveCompiledStylesheet(effCtrl);
            if (cs != null && effCtrl != null) {
                if (item instanceof StreamedNodeItem) {
                    effCtrl.pushIteration(position, last);
                } else {
                    effCtrl.pushIteration(position, last, item);
                }
                try {
                    return cs.invokeCompiledXPath(ref.index(), effCtrl, null, NodeStore.NULL_NODE);
                } finally {
                    effCtrl.popIteration();
                }
            }
        }
        Object fallbackAst = unwrapAst(ast);
        if (fallbackAst != null && effCtrl != null && effCtrl.isStrictBytecodeOnly()
                && !effCtrl.dynamicEvaluation() && !(item instanceof StreamedNodeItem)) {
            throw unexpectedAstFallback("XPath expression", fallbackAst);
        }
        Controller.XPathEvaluatorBridge bridge = effCtrl != null ? effCtrl.xpathEvaluatorBridge() : null;
        if (bridge != null && fallbackAst != null) {
            return bridge.evaluateItem(effCtrl, fallbackAst, item, position, last, Collections.emptyMap());
        }
        return Sequence.empty();
    }

    public static boolean matchesPattern(Controller ctrl, NodeStore store, int contextNode, Object patternAst) {
        return matchesPattern(ctrl, store, contextNode, patternAst, null);
    }

    public static boolean matchesPattern(Controller ctrl, NodeStore store, int contextNode, Object patternAst, Item current) {
        if (patternAst == null) return false;
        Controller effCtrl = TransformFunctionHelper.ensureController(ctrl);
        if (TransientNodeRegistry.isSyntheticId(contextNode) && effCtrl != null) {
            Item item = effCtrl.getSyntheticItem(contextNode);
            if (item != null) return matchesPattern(effCtrl, item, patternAst);
        }
        if (contextNode == NodeStore.NULL_NODE && effCtrl != null && effCtrl.currentIterationItem() != null) {
            return matchesPattern(effCtrl, effCtrl.currentIterationItem(), patternAst);
        }
        if ((store == null || contextNode < 0) && effCtrl != null && effCtrl.hasStreamContext()) {
            StreamedNodeItem sni = effCtrl.currentStreamedNode();
            if (sni != null) return matchesPattern(effCtrl, sni, patternAst);
        }
        if (store == null || contextNode < 0) return false;
        if (current == null && patternAst instanceof CompiledPatternRef ref && ref.index() >= 0) {
            CompiledStylesheet cs = resolveCompiledStylesheet(effCtrl);
            if (cs != null) {
                return cs.invokeCompiledPattern(ref.index(), effCtrl, store, contextNode);
            }
        }
        Object fallbackPattern = unwrapAst(patternAst);
        if (fallbackPattern != null && effCtrl != null && effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
            throw new IllegalStateException("Unexpected AST pattern matcher fallback in strictBytecodeOnly mode: " + fallbackPattern);
        }
        Controller.PatternMatcherBridge bridge = effCtrl != null ? effCtrl.patternMatcherBridge() : null;
        if (bridge != null && fallbackPattern != null) {
            return bridge.matches(fallbackPattern, store, contextNode, current);
        }
        return false;
    }

    public static boolean matchesPattern(Controller ctrl, Item item, Object patternAst) {
        if (patternAst == null || item == null) return false;
        if (item instanceof NodeItem ni) {
            return matchesPattern(ctrl, ni.nodeStore(), ni.nodeId(), patternAst);
        }
        Controller effCtrl = TransformFunctionHelper.ensureController(ctrl);
        if (!(item instanceof StreamedNodeItem) && patternAst instanceof CompiledPatternRef ref && ref.index() >= 0) {
            CompiledStylesheet cs = resolveCompiledStylesheet(effCtrl);
            if (cs != null && effCtrl != null) {
                effCtrl.pushIteration(1, 1, item);
                try {
                    return cs.invokeCompiledPattern(ref.index(), effCtrl, null, NodeStore.NULL_NODE);
                } finally {
                    effCtrl.popIteration();
                }
            }
        }
        Object fallbackPattern = unwrapAst(patternAst);
        if (fallbackPattern != null && effCtrl != null && effCtrl.isStrictBytecodeOnly()
                && !effCtrl.dynamicEvaluation() && !(item instanceof StreamedNodeItem)) {
            throw new IllegalStateException("Unexpected AST pattern matcher fallback in strictBytecodeOnly mode: " + fallbackPattern);
        }
        Controller.PatternMatcherBridge bridge = effCtrl != null ? effCtrl.patternMatcherBridge() : null;
        if (bridge != null && fallbackPattern != null) {
            return bridge.matchesItem(effCtrl, fallbackPattern, item);
        }
        return false;
    }

    public static String evaluateAvt(Controller ctrl, NodeStore store, int contextNode, Object avt) {
        if (avt == null) return "";
        if (avt instanceof String s && !s.contains("{")) return s;
        if (ctrl != null && TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item item = ctrl.getSyntheticItem(contextNode);
            if (item != null) return evaluateAvt(ctrl, item, avt);
        }
        if (ctrl != null && contextNode == NodeStore.NULL_NODE && ctrl.currentIterationItem() != null) {
            return evaluateAvt(ctrl, ctrl.currentIterationItem(), avt);
        }
        if (ctrl != null && (store == null || contextNode < 0) && ctrl.hasStreamContext()) {
            StreamedNodeItem sni = ctrl.currentStreamedNode();
            if (sni != null) return evaluateAvt(ctrl, sni, avt);
        }
        if (ctrl != null && ctrl.isStrictBytecodeOnly() && !ctrl.dynamicEvaluation()) {
            throw new IllegalStateException("Unexpected AST AVT interpreter fallback in strictBytecodeOnly mode: " + avt);
        }
        Controller.AvtEvaluator eval = ctrl != null ? ctrl.avtEvaluator() : null;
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
        if (ctrl != null && ctrl.isStrictBytecodeOnly() && !ctrl.dynamicEvaluation()) {
            throw new IllegalStateException("Unexpected AST AVT interpreter fallback in strictBytecodeOnly mode: " + avt);
        }
        Controller.AvtEvaluator eval = ctrl != null ? ctrl.avtEvaluator() : null;
        if (eval != null) {
            return eval.evaluateItem(ctrl, item, avt);
        }
        return avt.toString();
    }
}
