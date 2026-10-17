package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xslt.eval.AstInstructionEvaluator;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.ArrayList;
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
        Map<String, Sequence> vars = ctrl != null ? ctrl.currentVariables() : Map.of();
        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(store, rootNode, 1, 1, vars);
        Sequence res = XPathEvaluator.eval(initialValueAst, ctx);
        if (asSequenceType != null) {
            res = TypeValidator.validateAndCoerce(name, res, asType, "XPTY0004");
        }
        return res;
    }

    @Override
    public Sequence evaluateStartTag(NodeStore store, int node, Sequence currentVal, Controller ctrl) {
        AccumulatorRule rule = findMatchingRule(store, node, "start-tag", ctrl);
        return rule != null ? evaluateRule(store, node, rule, currentVal, ctrl) : currentVal;
    }

    @Override
    public Sequence evaluateEndTag(NodeStore store, int node, Sequence currentVal, Controller ctrl) {
        AccumulatorRule rule = findMatchingRule(store, node, "end-tag", ctrl);
        return rule != null ? evaluateRule(store, node, rule, currentVal, ctrl) : currentVal;
    }

    private AccumulatorRule findMatchingRule(NodeStore store, int nodeId, String phase, Controller ctrl) {
        AccumulatorRule bestRule = null;
        double bestPriority = Double.NEGATIVE_INFINITY;
        Map<String, Sequence> vars = ctrl != null ? ctrl.currentVariables() : Map.of();
        for (AccumulatorRule rule : rules) {
            if (phase.equals(rule.phase())) {
                boolean matches = rule.matchAst() != null
                        && PatternMatcher.matches(rule.matchAst(), ctrl, store, nodeId, vars);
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
        Map<String, Sequence> vars = new HashMap<>(ctrl != null ? ctrl.currentVariables() : Map.of());
        vars.put("value", currentVal);
        Sequence res;
        if (rule.selectAst() != null) {
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(store, nodeId, 1, 1, vars);
            res = XPathEvaluator.eval(rule.selectAst(), ctx);
        } else if (rule.body() != null && !rule.body().isEmpty()) {
            List<Item> items = new ArrayList<>();
            if (ctrl != null) {
                ctrl.pushFrame();
                ctrl.bindVariable("value", currentVal);
                try {
                    AstInstructionEvaluator.evaluateFunctionInstructions(store, nodeId, rule.body(), items);
                    res = Sequence.of(items.toArray(new Item[0]));
                } finally {
                    ctrl.popFrame();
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
}
