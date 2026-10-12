package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Map;

public record KeyDefinition(
        String name,
        String match,
        XPathNode matchAst,
        String use,
        XPathNode useAst,
        boolean composite,
        String collation,
        boolean hasSequenceConstructor
) implements de.lyca.dagny.runtime.transform.KeyDefinition {
    public KeyDefinition(String name, String match, XPathNode matchAst, String use, XPathNode useAst, boolean composite, String collation) {
        this(name, match, matchAst, use, useAst, composite, collation, false);
    }

    public KeyDefinition(String name, String match, XPathNode matchAst, String use, XPathNode useAst) {
        this(name, match, matchAst, use, useAst, false, null, false);
    }

    @Override
    public boolean matches(NodeStore store, int node, Controller ctrl) {
        if (matchAst == null || store == null || node < 0) return false;
        Map<String, Sequence> vars = ctrl != null ? ctrl.currentVariables() : Map.of();
        return PatternMatcher.matches(matchAst, ctrl, store, node, vars);
    }

    @Override
    public Sequence evaluateUse(NodeStore store, int node, Controller ctrl) {
        if (useAst == null || store == null || node < 0) return Sequence.empty();
        Map<String, Sequence> vars = ctrl != null ? ctrl.currentVariables() : Map.of();
        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(store, node, 1, 1, vars);
        return XPathEvaluator.eval(useAst, ctx);
    }
}
