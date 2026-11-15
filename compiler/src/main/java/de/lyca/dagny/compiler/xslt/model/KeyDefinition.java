package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;
import java.util.Map;

public record KeyDefinition(
        String name,
        String match,
        XPathNode matchAst,
        String use,
        XPathNode useAst,
        boolean composite,
        String collation,
        boolean hasSequenceConstructor,
        List<XsltInstruction> body
) implements de.lyca.dagny.runtime.transform.KeyDefinition {
    public KeyDefinition(String name, String match, XPathNode matchAst, String use, XPathNode useAst, boolean composite, String collation, boolean hasSequenceConstructor) {
        this(name, match, matchAst, use, useAst, composite, collation, hasSequenceConstructor, List.of());
    }

    public KeyDefinition(String name, String match, XPathNode matchAst, String use, XPathNode useAst, boolean composite, String collation) {
        this(name, match, matchAst, use, useAst, composite, collation, false, List.of());
    }

    public KeyDefinition(String name, String match, XPathNode matchAst, String use, XPathNode useAst) {
        this(name, match, matchAst, use, useAst, false, null, false, List.of());
    }

    @Override
    public boolean matches(NodeStore store, int node, Controller ctrl) {
        if (matchAst == null || store == null || node < 0) return false;
        return PatternMatcher.matches(matchAst, ctrl, store, node, Map.of());
    }

    @Override
    public Sequence evaluateUse(NodeStore store, int node, Controller ctrl) {
        if (body != null && !body.isEmpty()) {
            Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
            CompiledStylesheet compiled = (effCtrl != null && effCtrl.activeCompiledStylesheet() != null)
                    ? effCtrl.activeCompiledStylesheet()
                    : TransformRuntime.getActiveStylesheet();
            if (compiled != null) {
                int idx = compiled.compiledBodyIndex(this);
                if (idx >= 0) {
                    return compiled.invokeCompiledBody(idx, effCtrl, store, node);
                }
            }
            return Sequence.empty();
        }
        if (useAst == null || store == null || node < 0) return Sequence.empty();
        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(ctrl, store, node, 1, 1, Map.of());
        return XPathEvaluator.eval(useAst, ctx);
    }
}
