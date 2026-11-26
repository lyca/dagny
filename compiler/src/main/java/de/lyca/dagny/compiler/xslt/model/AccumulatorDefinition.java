package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;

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

    @Override
    public Sequence evaluateInitialValue(NodeStore store, int rootNode, Controller ctrl) {
        if (initialValueAst == null) return Sequence.empty();
        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(ctrl, store, rootNode, 1, 1, Map.of());
        Sequence res = XPathEvaluator.eval(initialValueAst, ctx);
        if (asSequenceType != null) {
            res = TypeValidator.validateAndCoerce(name, res, asType, "XPTY0004");
        }
        return res;
    }

    @Override
    public Sequence evaluateInitialValue(Controller ctrl) {
        if (initialValueAst == null) return Sequence.empty();
        String evalKey = System.identityHashCode(this) + "#" + qnameKey;
        if (ctrl != null) {
            if (ctrl.currentlyEvaluatingAccumulators().contains(evalKey)) {
                throw new XsltDynamicError("XTDE0640", "Circular dependency detected for accumulator: " + name);
            }
            ctrl.currentlyEvaluatingAccumulators().add(evalKey);
        }
        try {
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(ctrl, null, 1, 1, Map.of());
            Sequence res = XPathEvaluator.eval(initialValueAst, ctx);
            if (asSequenceType != null) {
                res = TypeValidator.validateAndCoerce(name, res, asType, "XPTY0004");
            }
            return res;
        } finally {
            if (ctrl != null) {
                ctrl.currentlyEvaluatingAccumulators().remove(evalKey);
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

    private AccumulatorRule findMatchingRule(NodeStore store, int nodeId, String phase, Controller ctrl) {
        AccumulatorRule bestRule = null;
        double bestPriority = Double.NEGATIVE_INFINITY;
        for (AccumulatorRule rule : rules) {
            if (phase.equals(rule.phase())) {
                boolean matches = rule.matchAst() != null
                        && PatternMatcher.matches(rule.matchAst(), ctrl, store, nodeId, Map.of());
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
        for (AccumulatorRule rule : rules) {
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
        Map<String, Sequence> vars = new HashMap<>();
        vars.put("value", currentVal);
        Sequence res;
        if (rule.selectAst() != null) {
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(ctrl, store, nodeId, 1, 1, vars);
            res = XPathEvaluator.eval(rule.selectAst(), ctx);
        } else if (rule.body() != null && !rule.body().isEmpty()) {
            if (ctrl != null) {
                CompiledStylesheet compiled = ctrl.activeCompiledStylesheet() != null
                        ? ctrl.activeCompiledStylesheet()
                        : TransformRuntime.getActiveStylesheet();
                int bodyIdx = compiled != null ? compiled.compiledBodyIndex(rule) : -1;
                if (bodyIdx >= 0) {
                    ctrl.pushFrame();
                    ctrl.bindVariable("value", currentVal);
                    try {
                        res = compiled.invokeCompiledBody(bodyIdx, ctrl, store, nodeId);
                    } finally {
                        ctrl.popFrame();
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
            res = TypeValidator.validateAndCoerce(name, res, asType, "XPTY0004");
        }
        return res;
    }

    private Sequence evaluateStreamedRule(StreamedNodeItem node, AccumulatorRule rule, Sequence currentVal, Controller ctrl, boolean isEndTag) {
        String evalKey = System.identityHashCode(this) + "#" + qnameKey;
        if (ctrl != null) {
            String postDescentAcc = ctrl.currentlyEvaluatingPostDescentAccumulator();
            if (isEndTag && postDescentAcc != null && (postDescentAcc.equals(evalKey) || postDescentAcc.equals(name) || postDescentAcc.equals(qnameKey))) {
                throw new XsltDynamicError("XTDE3400", "Accumulator cannot invoke accumulator-after for itself during its own post-descent evaluation: " + name);
            }
            if (ctrl.currentlyEvaluatingAccumulators().contains(evalKey)) {
                throw new XsltDynamicError("XTDE0640", "Circular dependency detected for accumulator: " + name);
            }
            ctrl.currentlyEvaluatingAccumulators().add(evalKey);
            if (isEndTag) {
                ctrl.setCurrentlyEvaluatingPostDescentAccumulator(evalKey);
            }
        }
        try {
            Map<String, Sequence> vars = new HashMap<>();
            vars.put("value", currentVal);
            Sequence res;
            if (rule.selectAst() != null) {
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
                res = TypeValidator.validateAndCoerce(name, res, asType, "XPTY0004");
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
