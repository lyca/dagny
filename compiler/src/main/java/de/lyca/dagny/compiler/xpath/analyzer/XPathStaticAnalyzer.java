package de.lyca.dagny.compiler.xpath.analyzer;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.transform.StaticContext;

/**
 * Multi-pass static analysis pipeline for XPath ASTs:
 * Pass 1: StaticNameResolver (name resolution, slot binding, XPST0008/XPST0017)
 * Pass 2: StaticTypeInferencer (bottom-up sequence type inference, XPTY0004/XPTY0019)
 * Pass 3: ConstantFolder (constant folding and normalization)
 */
public final class XPathStaticAnalyzer {

    private final StaticNameResolver nameResolver;
    private final StaticTypeInferencer typeInferencer;
    private final ConstantFolder constantFolder;

    public XPathStaticAnalyzer() {
        this(StaticContext.empty(), FunctionRegistry.standard(), null);
    }

    public XPathStaticAnalyzer(StaticContext staticContext) {
        this(staticContext, FunctionRegistry.standard(), null);
    }

    public XPathStaticAnalyzer(StaticContext staticContext, FunctionRegistry registry, StaticNameResolver.FunctionChecker fnChecker) {
        this.nameResolver = new StaticNameResolver(staticContext, registry, fnChecker);
        this.typeInferencer = new StaticTypeInferencer(registry);
        this.constantFolder = new ConstantFolder();
    }

    public static XPathNode analyzeExpression(XPathNode node) {
        return new XPathStaticAnalyzer().analyze(node);
    }

    public static XPathNode analyzeExpression(XPathNode node, StaticContext staticContext) {
        return new XPathStaticAnalyzer(staticContext).analyze(node);
    }

    public static XPathNode foldExpression(XPathNode node) {
        return ConstantFolder.foldExpression(node);
    }

    public ConstantFolder constantFolder() {
        return constantFolder;
    }

    public XPathNode analyze(XPathNode node) {
        return analyze(node, new StaticVariableScope(), new StaticTypeScope());
    }

    public XPathNode analyze(XPathNode node, StaticVariableScope varScope) {
        return analyze(node, varScope, new StaticTypeScope());
    }

    public XPathNode analyze(XPathNode node, StaticVariableScope varScope, StaticTypeScope typeScope) {
        if (node == null) return null;
        XPathNode resolved = nameResolver.resolve(node, varScope);
        XPathNode typed = typeInferencer.infer(resolved, typeScope);
        return constantFolder.fold(typed);
    }
}
