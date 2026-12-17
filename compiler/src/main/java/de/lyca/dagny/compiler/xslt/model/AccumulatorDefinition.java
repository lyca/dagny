// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public record AccumulatorDefinition(
        String name,
        String qnameKey,
        String asType,
        SequenceType asSequenceType,
        String initialValue,
        XPathNode initialValueAst,
        boolean streamable,
        List<AccumulatorRule> rules,
        int importPrecedence
) implements de.lyca.dagny.runtime.transform.AccumulatorDefinition {
    public AccumulatorDefinition {
        rules = rules != null ? List.copyOf(rules) : List.of();
    }

    public AccumulatorDefinition(
            String name,
            String qnameKey,
            String asType,
            SequenceType asSequenceType,
            String initialValue,
            XPathNode initialValueAst,
            boolean streamable,
            List<AccumulatorRule> rules
    ) {
        this(name, qnameKey, asType, asSequenceType, initialValue, initialValueAst, streamable, rules, 0);
    }

    public AccumulatorDefinition withStreamable(boolean newStreamable) {
        return new AccumulatorDefinition(name, qnameKey, asType, asSequenceType, initialValue, initialValueAst, newStreamable, rules, importPrecedence);
    }

    private static CompiledStylesheet resolveCompiledStylesheet(Controller ctrl) {
        if (ctrl != null && ctrl.activeCompiledStylesheet() != null) {
            return ctrl.activeCompiledStylesheet();
        }
        return TransformRuntime.getActiveStylesheet();
    }

    @Override
    public Sequence evaluateInitialValue(NodeStore store, int rootNode, Controller ctrl) {
        if (initialValueAst == null) return Sequence.empty();
        Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
        CompiledStylesheet compiled = resolveCompiledStylesheet(effCtrl);
        int xpathIdx = (effCtrl != null && compiled != null) ? compiled.compiledXPathIndex(this, 0) : -1;
        Sequence res;
        if (xpathIdx >= 0) {
            res = compiled.invokeCompiledXPath(xpathIdx, effCtrl, store, rootNode);
        } else {
            if (effCtrl != null && effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
                throw new IllegalStateException("Unexpected AST interpreter fallback for xsl:accumulator initial-value: " + initialValue);
            }
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(effCtrl, store, rootNode, 1, 1, Map.of());
            res = XPathEvaluator.eval(initialValueAst, ctx);
        }
        if (asSequenceType != null) {
            res = TypeValidator.validateAndCoerce(name, res, asSequenceType, "XPTY0004");
        }
        return res;
    }

    @Override
    public Sequence evaluateInitialValue(Controller ctrl) {
        if (initialValueAst == null) return Sequence.empty();
        Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
        String evalKey = System.identityHashCode(this) + "#" + qnameKey;
        if (effCtrl != null) {
            if (effCtrl.currentlyEvaluatingAccumulators().contains(evalKey)) {
                throw new DynamicError("XTDE0640", "Circular dependency detected for accumulator: " + name);
            }
            effCtrl.currentlyEvaluatingAccumulators().add(evalKey);
        }
        try {
            CompiledStylesheet compiled = resolveCompiledStylesheet(effCtrl);
            int xpathIdx = (effCtrl != null && compiled != null) ? compiled.compiledXPathIndex(this, 0) : -1;
            Sequence res;
            if (xpathIdx >= 0) {
                res = compiled.invokeCompiledXPath(xpathIdx, effCtrl, null, NodeStore.NULL_NODE);
            } else {
                if (effCtrl != null && effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
                    throw new IllegalStateException("Unexpected AST interpreter fallback for xsl:accumulator initial-value: " + initialValue);
                }
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(effCtrl, null, 1, 1, Map.of());
                res = XPathEvaluator.eval(initialValueAst, ctx);
            }
            if (asSequenceType != null) {
                res = TypeValidator.validateAndCoerce(name, res, asSequenceType, "XPTY0004");
            }
            return res;
        } finally {
            if (effCtrl != null) {
                effCtrl.currentlyEvaluatingAccumulators().remove(evalKey);
            }
        }
    }

    @Override
    public Sequence evaluateStartTag(NodeStore store, int node, Sequence currentVal, Controller ctrl) {
        AccumulatorRule rule = findMatchingRule(store, node, "start-tag", ctrl);
        return rule != null ? evaluateRule(store, node, rule, currentVal, ctrl) : currentVal;
    }

    @Override
    public Sequence evaluateStartTag(StreamedNodeItem node, Sequence currentVal, Controller ctrl) {
        AccumulatorRule rule = findMatchingStreamedRule(node, "start-tag", ctrl);
        return rule != null ? evaluateStreamedRule(node, rule, currentVal, ctrl, false) : currentVal;
    }

    @Override
    public Sequence evaluateEndTag(NodeStore store, int node, Sequence currentVal, Controller ctrl) {
        AccumulatorRule rule = findMatchingRule(store, node, "end-tag", ctrl);
        return rule != null ? evaluateRule(store, node, rule, currentVal, ctrl) : currentVal;
    }

    @Override
    public Sequence evaluateEndTag(StreamedNodeItem node, Sequence currentVal, Controller ctrl) {
        AccumulatorRule rule = findMatchingStreamedRule(node, "end-tag", ctrl);
        return rule != null ? evaluateStreamedRule(node, rule, currentVal, ctrl, true) : currentVal;
    }

    @Override
    public Sequence evaluateLeaf(StreamedNodeItem node, Sequence currentVal, Controller ctrl) {
        AccumulatorRule rule = findMatchingStreamedRule(node, "start-tag", ctrl);
        return rule != null ? evaluateStreamedRule(node, rule, currentVal, ctrl, false) : currentVal;
    }

    @Override
    public boolean hasEndTagRules() {
        for (int i = 0, n = rules.size(); i < n; i++) {
            if ("end-tag".equals(rules.get(i).phase())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean hasLeafMatchRules() {
        for (int i = 0, n = rules.size(); i < n; i++) {
            AccumulatorRule rule = rules.get(i);
            if ("start-tag".equals(rule.phase()) && canMatchLeafEvent(rule.matchAst())) {
                return true;
            }
        }
        return false;
    }

    private static boolean canMatchLeafEvent(XPathNode pattern) {
        if (pattern == null) {
            return false;
        }
        if (pattern instanceof WildcardExpr) {
            return false;
        }
        if (pattern instanceof FilterExpr filter) {
            return canMatchLeafEvent(filter.expr());
        }
        if (pattern instanceof BinaryExpr bin) {
            return canMatchLeafEvent(bin.left()) || canMatchLeafEvent(bin.right());
        }
        if (pattern instanceof PathExpr path) {
            if (path.steps().isEmpty()) {
                return false;
            }
            return canMatchLeafEvent(path.steps().get(path.steps().size() - 1));
        }
        if (pattern instanceof StepExpr step) {
            if (step.axis() == Axis.ATTRIBUTE) {
                return false;
            }
            if (step.axis() != Axis.SELF) {
                if (step.nodeTest() instanceof NameTest || step.nodeTest() instanceof WildcardTest) {
                    return false;
                }
                if (step.nodeTest() instanceof KindTest kt
                        && (kt.kind() == NodeKind.ELEMENT || kt.kind() == NodeKind.DOCUMENT || kt.kind() == NodeKind.ATTRIBUTE)) {
                    return false;
                }
            }
            return true;
        }
        return true;
    }

    private AccumulatorRule findMatchingRule(NodeStore store, int nodeId, String phase, Controller ctrl) {
        Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
        CompiledStylesheet compiled = resolveCompiledStylesheet(effCtrl);
        AccumulatorRule bestRule = null;
        double bestPriority = Double.NEGATIVE_INFINITY;
        for (AccumulatorRule rule : rules) {
            if (phase.equals(rule.phase())) {
                boolean matches = false;
                if (rule.matchAst() != null) {
                    int patternIdx = compiled != null ? compiled.compiledPatternIndex(rule) : -1;
                    if (patternIdx >= 0) {
                        matches = compiled.invokeCompiledPattern(patternIdx, effCtrl, store, nodeId);
                    } else {
                        if (effCtrl != null && effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
                            throw new IllegalStateException("Unexpected AST interpreter fallback for xsl:accumulator-rule/@match: " + rule.match());
                        }
                        matches = PatternMatcher.matches(rule.matchAst(), effCtrl, store, nodeId, Map.of());
                    }
                }
                if (matches) {
                    if (bestRule == null || rule.priority() >= bestPriority) {
                        bestRule = rule;
                        bestPriority = rule.priority();
                    }
                }
            }
        }
        return bestRule;
    }

    private AccumulatorRule findMatchingStreamedRule(StreamedNodeItem node, String phase, Controller ctrl) {
        AccumulatorRule bestRule = null;
        double bestPriority = Double.NEGATIVE_INFINITY;
        for (int i = 0, n = rules.size(); i < n; i++) {
            AccumulatorRule rule = rules.get(i);
            if (phase.equals(rule.phase())) {
                boolean matches = rule.matchAst() != null
                        && PatternMatcher.matches(rule.matchAst(), ctrl, null, NodeStore.NULL_NODE, Map.of(), node);
                if (matches) {
                    if (bestRule == null || rule.priority() >= bestPriority) {
                        bestRule = rule;
                        bestPriority = rule.priority();
                    }
                }
            }
        }
        return bestRule;
    }

    private Sequence evaluateRule(NodeStore store, int nodeId, AccumulatorRule rule, Sequence currentVal, Controller ctrl) {
        Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
        CompiledStylesheet compiled = resolveCompiledStylesheet(effCtrl);
        Sequence res;
        if (rule.selectAst() != null) {
            int xpathIdx = (effCtrl != null && compiled != null) ? compiled.compiledXPathIndex(rule, 0) : -1;
            if (xpathIdx >= 0) {
                effCtrl.pushFrame();
                effCtrl.bindVariable("value", currentVal);
                try {
                    res = compiled.invokeCompiledXPath(xpathIdx, effCtrl, store, nodeId);
                } finally {
                    effCtrl.popFrame();
                }
            } else {
                if (effCtrl != null && effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
                    throw new IllegalStateException("Unexpected AST interpreter fallback for xsl:accumulator-rule/@select: " + rule.select());
                }
                Map<String, Sequence> vars = new HashMap<>();
                vars.put("value", currentVal);
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(effCtrl, store, nodeId, 1, 1, vars);
                res = XPathEvaluator.eval(rule.selectAst(), ctx);
            }
        } else if (rule.body() != null && !rule.body().isEmpty()) {
            if (effCtrl != null) {
                int bodyIdx = compiled != null ? compiled.compiledBodyIndex(rule) : -1;
                if (bodyIdx >= 0) {
                    effCtrl.pushFrame();
                    effCtrl.bindVariable("value", currentVal);
                    try {
                        res = compiled.invokeCompiledBody(bodyIdx, effCtrl, store, nodeId);
                    } finally {
                        effCtrl.popFrame();
                    }
                } else {
                    if (effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
                        throw new IllegalStateException("Unexpected uncompiled body fallback for xsl:accumulator-rule: " + name);
                    }
                    res = Sequence.empty();
                }
            } else {
                res = Sequence.empty();
            }
        } else {
            res = Sequence.empty();
        }

        if (asSequenceType != null) {
            res = TypeValidator.validateAndCoerce(name, res, asSequenceType, "XPTY0004");
        }
        return res;
    }

    private Sequence evaluateStreamedRule(StreamedNodeItem node, AccumulatorRule rule, Sequence currentVal, Controller ctrl, boolean isEndTag) {
        String evalKey = System.identityHashCode(this) + "#" + qnameKey;
        if (ctrl != null) {
            String postDescentAcc = ctrl.currentlyEvaluatingPostDescentAccumulator();
            if (isEndTag && postDescentAcc != null && (postDescentAcc.equals(evalKey) || postDescentAcc.equals(name) || postDescentAcc.equals(qnameKey))) {
                throw new DynamicError("XTDE3400", "Accumulator cannot invoke accumulator-after for itself during its own post-descent evaluation: " + name);
            }
            if (ctrl.currentlyEvaluatingAccumulators().contains(evalKey)) {
                throw new DynamicError("XTDE0640", "Circular dependency detected for accumulator: " + name);
            }
            ctrl.currentlyEvaluatingAccumulators().add(evalKey);
            if (isEndTag) {
                ctrl.setCurrentlyEvaluatingPostDescentAccumulator(evalKey);
            }
        }
        try {
            Sequence res;
            if (rule.selectAst() != null) {
                Map<String, Sequence> vars = Collections.singletonMap("value", currentVal);
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(ctrl, node, 1, 1, vars);
                res = XPathEvaluator.eval(rule.selectAst(), ctx);
            } else if (rule.body() != null && !rule.body().isEmpty()) {
                if (ctrl != null) {
                    CompiledStylesheet compiled = ctrl.activeCompiledStylesheet() != null
                            ? ctrl.activeCompiledStylesheet()
                            : TransformRuntime.getActiveStylesheet();
                    int bodyIdx = compiled != null ? compiled.compiledBodyIndex(rule) : -1;
                    if (bodyIdx >= 0) {
                        StreamedNodeItem prev = ctrl.hasStreamContext() ? ctrl.streamContext().currentNode() : null;
                        if (ctrl.hasStreamContext() && node != null) {
                            ctrl.streamContext().setCurrentNode(node);
                        }
                        ctrl.pushFrame();
                        ctrl.bindVariable("value", currentVal);
                        try {
                            res = compiled.invokeCompiledBody(bodyIdx, ctrl, null, NodeStore.NULL_NODE);
                        } finally {
                            ctrl.popFrame();
                            if (ctrl.hasStreamContext()) {
                                ctrl.streamContext().setCurrentNode(prev);
                            }
                        }
                    } else {
                        res = Sequence.empty();
                    }
                } else {
                    res = Sequence.empty();
                }
            } else {
                res = Sequence.empty();
            }

            if (asSequenceType != null) {
                res = TypeValidator.validateAndCoerce(name, res, asSequenceType, "XPTY0004");
            }
            return res;
        } finally {
            if (ctrl != null) {
                ctrl.currentlyEvaluatingAccumulators().remove(evalKey);
                if (isEndTag) {
                    ctrl.setCurrentlyEvaluatingPostDescentAccumulator(null);
                }
            }
        }
    }
}
