// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternClassification;
import de.lyca.dagny.compiler.xslt.dispatch.PatternClassifier;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.nodestore.NodeKind;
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

    private static CompiledStylesheet resolveCompiledStylesheet(Controller ctrl) {
        if (ctrl != null && ctrl.activeCompiledStylesheet() != null) {
            return ctrl.activeCompiledStylesheet();
        }
        return TransformRuntime.getActiveStylesheet();
    }

    @Override
    public boolean mayMatchNamespaceNode() {
        return matchAst != null
                ? PatternClassifier.mayMatchNamespaceNode(matchAst)
                : de.lyca.dagny.runtime.transform.KeyDefinition.super.mayMatchNamespaceNode();
    }

    @Override
    public byte targetNodeKind() {
        return matchAst != null ? PatternClassifier.classify(matchAst, null).targetNodeKind() : NodeKind.ANY;
    }

    @Override
    public String targetNameUri() {
        if (matchAst == null) {
            return null;
        }
        PatternClassification pc = PatternClassifier.classify(matchAst, null);
        if (!pc.isNameSpecific() || pc.localName() == null) {
            return null;
        }
        return pc.uri() != null ? pc.uri() : "";
    }

    @Override
    public String targetLocalName() {
        if (matchAst == null) {
            return null;
        }
        PatternClassification pc = PatternClassifier.classify(matchAst, null);
        return (pc.isNameSpecific() && pc.localName() != null) ? pc.localName() : null;
    }

    @Override
    public boolean isSimpleNameMatch() {
        return extractSimpleMatchNameTest(matchAst) != null;
    }

    @Override
    public String simpleUseAttributeUri() {
        NameTest nt = extractSimpleUseAttribute();
        return nt != null ? (nt.uri() != null ? nt.uri() : "") : null;
    }

    @Override
    public String simpleUseAttributeLocalName() {
        NameTest nt = extractSimpleUseAttribute();
        return nt != null ? nt.localName() : null;
    }

    @Override
    public int resolveCompiledPatternIndex(CompiledStylesheet compiled) {
        return compiled != null ? compiled.compiledPatternIndex(this) : -1;
    }

    @Override
    public int resolveCompiledUseXPathIndex(CompiledStylesheet compiled) {
        if (compiled == null || (body != null && !body.isEmpty()) || useAst == null) {
            return -1;
        }
        return compiled.compiledXPathIndex(this, 0);
    }

    @Override
    public int resolveCompiledUseBodyIndex(CompiledStylesheet compiled) {
        if (compiled == null || body == null || body.isEmpty()) {
            return -1;
        }
        return compiled.compiledBodyIndex(this);
    }

    private NameTest extractSimpleUseAttribute() {
        if (hasSequenceConstructor || (body != null && !body.isEmpty()) || useAst == null) {
            return null;
        }
        StepExpr step = extractSingleRelativeStep(useAst);
        if (step == null || step.axis() != Axis.ATTRIBUTE || !step.predicates().isEmpty()) {
            return null;
        }
        return extractResolvedNameTest(step);
    }

    private static NameTest extractSimpleMatchNameTest(XPathNode ast) {
        StepExpr step = extractSingleRelativeStep(ast);
        if (step == null || !step.predicates().isEmpty()) {
            return null;
        }
        if (step.axis() != Axis.CHILD && step.axis() != Axis.ATTRIBUTE) {
            return null;
        }
        return extractResolvedNameTest(step);
    }

    private static StepExpr extractSingleRelativeStep(XPathNode ast) {
        if (ast instanceof StepExpr step) {
            return step;
        }
        if (ast instanceof PathExpr path && !path.isAbsolute() && path.initialExpr() == null && path.steps().size() == 1) {
            return path.steps().get(0);
        }
        return null;
    }

    private static NameTest extractResolvedNameTest(StepExpr step) {
        if (step.nodeTest() instanceof NameTest nt
                && nt.localName() != null
                && !nt.localName().isEmpty()
                && (nt.uri() != null || nt.prefix() == null || nt.prefix().isEmpty())) {
            return nt;
        }
        return null;
    }

    @Override
    public boolean matches(NodeStore store, int node, Controller ctrl) {
        if (matchAst == null || store == null || node < 0) return false;
        Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
        CompiledStylesheet compiled = resolveCompiledStylesheet(effCtrl);
        if (compiled != null) {
            int patternIdx = compiled.compiledPatternIndex(this);
            if (patternIdx >= 0) {
                return compiled.invokeCompiledPattern(patternIdx, effCtrl, store, node);
            }
        }
        if (effCtrl != null && effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
            throw new IllegalStateException("Unexpected AST interpreter fallback for xsl:key/@match: " + match);
        }
        return PatternMatcher.matches(matchAst, effCtrl, store, node, Map.of());
    }

    @Override
    public Sequence evaluateUse(NodeStore store, int node, Controller ctrl) {
        Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
        CompiledStylesheet compiled = resolveCompiledStylesheet(effCtrl);
        if (body != null && !body.isEmpty()) {
            if (compiled != null) {
                int idx = compiled.compiledBodyIndex(this);
                if (idx >= 0) {
                    return compiled.invokeCompiledBody(idx, effCtrl, store, node);
                }
            }
            if (effCtrl != null && effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
                throw new IllegalStateException("Unexpected uncompiled body fallback for xsl:key: " + name);
            }
            return Sequence.empty();
        }
        if (useAst == null || store == null || node < 0) return Sequence.empty();
        if (compiled != null) {
            int xpathIdx = compiled.compiledXPathIndex(this, 0);
            if (xpathIdx >= 0) {
                return compiled.invokeCompiledXPath(xpathIdx, effCtrl, store, node);
            }
        }
        if (effCtrl != null && effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()) {
            throw new IllegalStateException("Unexpected AST interpreter fallback for xsl:key/@use: " + use);
        }
        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(effCtrl, store, node, 1, 1, Map.of());
        return XPathEvaluator.eval(useAst, ctx);
    }
}
