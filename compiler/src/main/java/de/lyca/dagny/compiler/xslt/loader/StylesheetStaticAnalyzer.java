// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.analyzer.StaticNameResolver;
import de.lyca.dagny.compiler.xpath.analyzer.StaticVariableScope;
import de.lyca.dagny.compiler.xpath.analyzer.XPathStaticAnalyzer;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.StylesheetInstructionAnalyzer.AnalysisState;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AccumulatorRule;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceLocationIndex;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.transform.StaticContext;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Runs {@link XPathStaticAnalyzer} across all compiled XSLT stylesheet declarations,
 * instructions, patterns, and AVTs, persisting resolved QNames and inferred types.
 */
public final class StylesheetStaticAnalyzer {

    private final StylesheetInstructionAnalyzer instrAnalyzer = new StylesheetInstructionAnalyzer();

    public Stylesheet analyze(Stylesheet stylesheet) {
        if (stylesheet == null) return null;

        boolean sheetBc = false;
        try {
            if (stylesheet.version() != null && !stylesheet.version().isEmpty()) {
                sheetBc = Double.parseDouble(stylesheet.version()) < 2.0;
            }
        } catch (NumberFormatException ignored) {}

        Map<String, String> rootNs = stylesheet.namespaces() != null ? stylesheet.namespaces() : Map.of();
        StaticContext rootCtx = new StaticContext(stylesheet.baseUri(), stylesheet.defaultCollation(), null, null, rootNs, sheetBc);
        SourceLocationIndex sourceLocations = stylesheet.sourceLocations() != null
                ? stylesheet.sourceLocations().snapshot()
                : new SourceLocationIndex();
        AnalysisState state = new AnalysisState(
                StaticNameResolver.fromFunctionDefinitions(stylesheet.functions()),
                new IdentityHashMap<>(),
                false,
                null,
                sourceLocations
        );

        StaticVariableScope globalScope = new StaticVariableScope();
        if (stylesheet.globalVariables() != null) {
            for (VariableInstruction vi : stylesheet.globalVariables()) {
                StylesheetInstructionAnalyzer.declareQName(globalScope, vi.name(), rootNs);
            }
        }

        List<VariableInstruction> globals = new ArrayList<>(stylesheet.globalVariables().size());
        for (VariableInstruction vi : stylesheet.globalVariables()) {
            globals.add(instrAnalyzer.analyzeVariable(vi, globalScope.createIsolatedChildScope(), rootCtx, rootNs, state));
        }

        List<TemplateRule> templates = new ArrayList<>(stylesheet.templates().size());
        for (TemplateRule tr : stylesheet.templates()) {
            templates.add(analyzeTemplate(tr, globalScope, rootCtx, rootNs, state));
        }

        List<FunctionDefinition> functions = new ArrayList<>(stylesheet.functions().size());
        for (FunctionDefinition fd : stylesheet.functions()) {
            functions.add(analyzeFunction(fd, globalScope, rootCtx, rootNs, state));
        }

        List<AttributeSetDefinition> attrSets = new ArrayList<>(stylesheet.attributeSets().size());
        for (AttributeSetDefinition asd : stylesheet.attributeSets()) {
            attrSets.add(analyzeAttributeSet(asd, globalScope, rootCtx, state));
        }

        List<KeyDefinition> keys = new ArrayList<>(stylesheet.keys().size());
        for (KeyDefinition kd : stylesheet.keys()) {
            keys.add(analyzeKey(kd, globalScope, rootCtx, state));
        }

        List<AccumulatorDefinition> accumulators = new ArrayList<>(stylesheet.accumulators().size());
        for (AccumulatorDefinition acc : stylesheet.accumulators()) {
            accumulators.add(analyzeAccumulator(acc, globalScope, rootCtx, state));
        }

        return new Stylesheet(
                stylesheet.version(), stylesheet.namespaces(), templates, globals, functions,
                stylesheet.modes(), attrSets, keys, stylesheet.namespaceAliases(), stylesheet.outputs(),
                stylesheet.characterMaps(), stylesheet.whitespaceRules(), stylesheet.defaultMode(),
                stylesheet.baseUri(), stylesheet.stylesheetStore(), stylesheet.isPackage(),
                stylesheet.packageName(), stylesheet.packageVersion(), stylesheet.exposeDeclarations(),
                stylesheet.declaredModesRequired(), accumulators, stylesheet.decimalFormats(), stylesheet.defaultCollation(),
                stylesheet.globalContextItemUse(), stylesheet.globalContextItemAs(), stylesheet.libraryGlobalContextItemRequired(),
                state.sourceLocations()
        );
    }

    private TemplateRule analyzeTemplate(
            TemplateRule tr, StaticVariableScope globalScope, StaticContext rootCtx,
            Map<String, String> rootNs, AnalysisState state) {
        if (tr.declaringStylesheet() != null) return tr;
        Map<String, String> ns = StylesheetInstructionAnalyzer.mergeNs(rootNs, tr.inScopeNamespaces());
        String base = tr.baseUri() != null ? tr.baseUri() : rootCtx.baseUri();
        String collation = tr.defaultCollation() != null ? tr.defaultCollation() : rootCtx.defaultCollation();
        boolean sameAsRoot = Objects.equals(base, rootCtx.baseUri())
                && Objects.equals(collation, rootCtx.defaultCollation())
                && ns == rootNs
                && tr.backwardsCompatible() == rootCtx.backwardsCompatible();
        StaticContext bodyCtx = sameAsRoot
                ? rootCtx
                : new StaticContext(base, collation, null, null, ns, tr.backwardsCompatible());
        StaticContext patternCtx = tr.xpathDefaultNamespace() == null
                ? bodyCtx
                : new StaticContext(base, collation, tr.xpathDefaultNamespace(), null, ns, tr.backwardsCompatible());

        XPathNode patternAst = instrAnalyzer.analyzeExpr(tr.patternAst(), globalScope.createIsolatedChildScope(), patternCtx, state);
        List<XsltInstruction> body = null;
        if (tr.body() != null) {
            body = state.bodyCache().get(tr.body());
            if (body == null) {
                body = instrAnalyzer.analyzeInstructions(tr.body(), globalScope.createIsolatedChildScope(), bodyCtx, state);
                state.bodyCache().put(tr.body(), body);
            }
        }
        TemplateRule updated = new TemplateRule(
                tr.matchPattern(), patternAst, tr.priority(), tr.mode(), tr.name(), body,
                tr.importPrecedence(), tr.minImportPrecedence(), tr.declarationId(), tr.asType(),
                tr.xpathDefaultNamespace(), tr.visibility(), tr.contextItemAbsent(), tr.contextItemUse(),
                tr.contextItemAs(), tr.defaultCollation(), tr.baseUri(), tr.backwardsCompatible(),
                tr.declaringStylesheet(), tr.explicitPriority(), tr.inScopeNamespaces(), tr.elementDeclarationId()
        );
        state.sourceLocations().copy(tr, updated);
        return updated;
    }

    private FunctionDefinition analyzeFunction(
            FunctionDefinition fd, StaticVariableScope globalScope, StaticContext rootCtx,
            Map<String, String> rootNs, AnalysisState state) {
        if (fd.declaringStylesheet() != null) return fd;
        StaticVariableScope fnScope = globalScope.createIsolatedChildScope();
        List<ParamInstruction> params = new ArrayList<>(fd.params() != null ? fd.params().size() : 0);
        if (fd.params() != null) {
            for (ParamInstruction p : fd.params()) {
                XPathNode selectAst = instrAnalyzer.analyzeExpr(p.selectAst(), globalScope.createIsolatedChildScope(), rootCtx, state);
                List<XsltInstruction> pBody = instrAnalyzer.analyzeInstructions(p.body(), globalScope.createIsolatedChildScope(), rootCtx, state);
                int slot = StylesheetInstructionAnalyzer.declareSlotQName(fnScope, p.name(), rootNs);
                ParamInstruction updatedParam = new ParamInstruction(p.name(), p.select(), selectAst, p.tunnel(), p.required(), pBody, p.asType(), slot);
                state.sourceLocations().copy(p, updatedParam);
                params.add(updatedParam);
            }
        }
        List<XsltInstruction> body = instrAnalyzer.analyzeInstructions(fd.body(), fnScope, rootCtx, state);
        FunctionDefinition updatedFn = new FunctionDefinition(
                fd.name(), fd.namespaceUri(), fd.asType(), fd.visibility(), params, body,
                fd.asSequenceType(), fd.declaredVisibility(), fd.cached(), fd.newEachTime(),
                fd.declaringStylesheet(), fd.streamability()
        );
        state.sourceLocations().copy(fd, updatedFn);
        return updatedFn;
    }

    private AttributeSetDefinition analyzeAttributeSet(
            AttributeSetDefinition asd, StaticVariableScope globalScope, StaticContext rootCtx, AnalysisState state) {
        List<AttributeInstruction> attrs = new ArrayList<>(asd.attributes() != null ? asd.attributes().size() : 0);
        if (asd.attributes() != null) {
            for (AttributeInstruction attr : asd.attributes()) {
                attrs.add((AttributeInstruction) instrAnalyzer.analyzeInstruction(attr, globalScope.createIsolatedChildScope(), rootCtx, state));
            }
        }
        return new AttributeSetDefinition(asd.name(), asd.useAttributeSets(), attrs, asd.importPrecedence(), asd.visibility(), asd.streamable());
    }

    private KeyDefinition analyzeKey(
            KeyDefinition kd, StaticVariableScope globalScope, StaticContext rootCtx, AnalysisState state) {
        return new KeyDefinition(
                kd.name(), kd.match(), instrAnalyzer.analyzeExpr(kd.matchAst(), globalScope.createIsolatedChildScope(), rootCtx, state),
                kd.use(), instrAnalyzer.analyzeExpr(kd.useAst(), globalScope.createIsolatedChildScope(), rootCtx, state),
                kd.composite(), kd.collation(), kd.hasSequenceConstructor(),
                instrAnalyzer.analyzeInstructions(kd.body(), globalScope.createIsolatedChildScope(), rootCtx, state));
    }

    private AccumulatorDefinition analyzeAccumulator(
            AccumulatorDefinition acc, StaticVariableScope globalScope, StaticContext rootCtx, AnalysisState state) {
        XPathNode initAst = instrAnalyzer.analyzeExpr(acc.initialValueAst(), globalScope.createIsolatedChildScope(), rootCtx, state);
        List<AccumulatorRule> rules = new ArrayList<>(acc.rules().size());
        for (AccumulatorRule rule : acc.rules()) {
            XPathNode matchAst = instrAnalyzer.analyzeExpr(rule.matchAst(), globalScope.createIsolatedChildScope(), rootCtx, state);
            StaticVariableScope ruleScope = globalScope.createIsolatedChildScope();
            ruleScope.declareNamedVariable(StructuredQName.of("", "", "value"));
            XPathNode selectAst = instrAnalyzer.analyzeExpr(rule.selectAst(), ruleScope, rootCtx, state);
            List<XsltInstruction> body = instrAnalyzer.analyzeInstructions(rule.body(), ruleScope.createChildScope(), rootCtx, state);
            rules.add(new AccumulatorRule(rule.match(), matchAst, rule.phase(), rule.select(), selectAst, body, rule.priority()));
        }
        return new AccumulatorDefinition(acc.name(), acc.qnameKey(), acc.asType(), acc.asSequenceType(), acc.initialValue(), initAst, acc.streamable(), rules, acc.importPrecedence());
    }
}
