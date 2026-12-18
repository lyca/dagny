// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.analyzer.StaticNameResolver;
import de.lyca.dagny.compiler.xpath.analyzer.StaticTypeScope;
import de.lyca.dagny.compiler.xpath.analyzer.StaticVariableScope;
import de.lyca.dagny.compiler.xpath.analyzer.XPathStaticAnalyzer;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyImportsInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AssertInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.BreakInstruction;
import de.lyca.dagny.compiler.xslt.model.CallTemplateInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.CommentInstruction;
import de.lyca.dagny.compiler.xslt.model.ConditionalSequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyOfInstruction;
import de.lyca.dagny.compiler.xslt.model.DocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.EvaluateInstruction;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MapEntryInstruction;
import de.lyca.dagny.compiler.xslt.model.MapInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeKeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.MessageInstruction;
import de.lyca.dagny.compiler.xslt.model.NamespaceInstruction;
import de.lyca.dagny.compiler.xslt.model.NextIterationInstruction;
import de.lyca.dagny.compiler.xslt.model.NextMatchInstruction;
import de.lyca.dagny.compiler.xslt.model.NumberInstruction;
import de.lyca.dagny.compiler.xslt.model.OnCompletionInstruction;
import de.lyca.dagny.compiler.xslt.model.OnEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.ProcessingInstructionInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceLocationIndex;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.UnsupportedInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Package-private helper for {@link StylesheetStaticAnalyzer} that traverses
 * {@link XsltInstruction} subtrees and AVTs while keeping each class focused (&lt; 500 LOC).
 */
final class StylesheetInstructionAnalyzer {

    private static final List<String> CATCH_ERROR_VARS = List.of(
            "code", "description", "value", "module", "line-number", "column-number", "additional"
    );

    record AnalysisState(
            StaticNameResolver.FunctionChecker fnChecker,
            Map<List<XsltInstruction>, List<XsltInstruction>> bodyCache,
            boolean inTryBlock,
            Map<StructuredQName, Integer> iterateParamSlots,
            SourceLocationIndex sourceLocations,
            Map<StaticContext, XPathStaticAnalyzer> analyzerCache
    ) {
        AnalysisState(
                StaticNameResolver.FunctionChecker fnChecker,
                Map<List<XsltInstruction>, List<XsltInstruction>> bodyCache,
                boolean inTryBlock,
                Map<StructuredQName, Integer> iterateParamSlots,
                SourceLocationIndex sourceLocations) {
            this(fnChecker, bodyCache, inTryBlock, iterateParamSlots, sourceLocations, new HashMap<>());
        }

        AnalysisState(
                StaticNameResolver.FunctionChecker fnChecker,
                Map<List<XsltInstruction>, List<XsltInstruction>> bodyCache,
                boolean inTryBlock) {
            this(fnChecker, bodyCache, inTryBlock, null, new SourceLocationIndex(), new HashMap<>());
        }

        AnalysisState withTryBlock() {
            return inTryBlock ? this : new AnalysisState(fnChecker, bodyCache, true, iterateParamSlots, sourceLocations, analyzerCache);
        }

        AnalysisState withIterateParamSlots(Map<StructuredQName, Integer> slots) {
            return new AnalysisState(fnChecker, bodyCache, inTryBlock, slots, sourceLocations, analyzerCache);
        }

        XPathStaticAnalyzer analyzerFor(StaticContext ctx) {
            XPathStaticAnalyzer cached = analyzerCache.get(ctx);
            if (cached == null) {
                cached = new XPathStaticAnalyzer(ctx, FunctionRegistry.standardShared(), fnChecker, SequenceType.ITEM);
                analyzerCache.put(ctx, cached);
            }
            return cached;
        }
    }

    List<XsltInstruction> analyzeInstructions(
            List<XsltInstruction> instructions, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        if (instructions == null) return null;
        if (instructions.isEmpty()) return Collections.unmodifiableList(new ArrayList<>(0));
        List<XsltInstruction> result = new ArrayList<>(instructions.size());
        for (XsltInstruction inst : instructions) {
            result.add(analyzeInstruction(inst, scope, ctx, state));
        }
        return result;
    }

    XsltInstruction analyzeInstruction(
            XsltInstruction inst, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        if (inst == null) return null;
        XsltInstruction result = switch (inst) {
            case VariableInstruction vi -> {
                VariableInstruction updated = analyzeVariable(vi, scope, ctx, ctx.namespaces(), state);
                int slot = declareSlotQName(scope, vi.name(), mergeNs(ctx.namespaces(), vi.inScopeNamespaces()));
                yield updated.withSlotIndex(slot);
            }
            case ParamInstruction pi -> {
                XPathNode sel = analyzeExpr(pi.selectAst(), scope, ctx, state);
                List<XsltInstruction> body = analyzeInstructions(pi.body(), scope.createChildScope(), ctx, state);
                int slot = pi.tunnel()
                        ? declareQNameAndReturnMinusOne(scope, pi.name(), ctx.namespaces())
                        : declareSlotQName(scope, pi.name(), ctx.namespaces());
                yield new ParamInstruction(pi.name(), pi.select(), sel, pi.tunnel(), pi.required(), body, pi.asType(), slot);
            }
            case LiteralResultElement lre -> analyzeLre(lre, scope, ctx, state);
            case IfInstruction ii -> {
                StaticContext effCtx = ii.backwardsCompatible() != null ? withBc(ctx, ii.backwardsCompatible()) : ctx;
                yield new IfInstruction(
                        ii.test(), analyzeExpr(ii.testAst(), scope, effCtx, state),
                        analyzeInstructions(ii.body(), scope.createChildScope(), effCtx, state),
                        ii.backwardsCompatible());
            }
            case ChooseInstruction ci -> analyzeChoose(ci, scope, ctx, state);
            case ForEachInstruction fe -> analyzeForEach(fe, scope, ctx, state);
            case ForEachGroupInstruction feg -> analyzeForEachGroup(feg, scope, ctx, state);
            case IterateInstruction ii -> analyzeIterate(ii, scope, ctx, state);
            case TryCatchInstruction tc -> analyzeTryCatch(tc, scope, ctx, state);
            case ApplyTemplatesInstruction at -> {
                StaticContext effCtx = at.backwardsCompatible() ? withBc(ctx, true) : ctx;
                yield new ApplyTemplatesInstruction(
                        at.select(), analyzeExpr(at.selectAst(), scope, effCtx, state),
                        at.mode(), analyzeWithParams(at.withParams(), scope, effCtx, state),
                        analyzeSorts(at.sorts(), scope, effCtx, state), at.defaultCollation(), at.backwardsCompatible());
            }
            case ApplyImportsInstruction ai -> new ApplyImportsInstruction(analyzeWithParams(ai.withParams(), scope, ctx, state));
            case CallTemplateInstruction ct -> new CallTemplateInstruction(ct.name(), analyzeWithParams(ct.withParams(), scope, ctx, state));
            case NextMatchInstruction nm -> new NextMatchInstruction(
                    analyzeWithParams(nm.withParams(), scope, ctx, state),
                    analyzeInstructions(nm.fallbacks(), scope.createChildScope(), ctx, state));
            case NextIterationInstruction ni -> {
                List<WithParamInstruction> resolved = new ArrayList<>(ni.withParams() != null ? ni.withParams().size() : 0);
                if (ni.withParams() != null) {
                    Map<StructuredQName, Integer> iterSlots = state.iterateParamSlots();
                    for (WithParamInstruction wp : ni.withParams()) {
                        WithParamInstruction analyzedWp = analyzeWithParam(wp, scope, ctx, state);
                        if (iterSlots != null) {
                            StructuredQName qn = parseQName(wp.name(), ctx.namespaces());
                            Integer targetSlot = qn != null ? iterSlots.get(qn) : null;
                            if (targetSlot != null) {
                                WithParamInstruction withSlot = analyzedWp.withSlotIndex(targetSlot);
                                state.sourceLocations().copy(analyzedWp, withSlot);
                                analyzedWp = withSlot;
                            }
                        }
                        resolved.add(analyzedWp);
                    }
                }
                yield new NextIterationInstruction(resolved);
            }
            case BreakInstruction bi -> new BreakInstruction(
                    bi.select(), analyzeExpr(bi.selectAst(), scope, ctx, state),
                    analyzeInstructions(bi.body(), scope.createChildScope(), ctx, state));
            case ValueOfInstruction vo -> {
                StaticContext voCtx = new StaticContext(
                        vo.baseUri() != null ? vo.baseUri() : ctx.baseUri(),
                        vo.defaultCollation() != null ? vo.defaultCollation() : ctx.defaultCollation(),
                        null, null, ctx.namespaces(),
                        vo.backwardsCompatible() != null ? vo.backwardsCompatible() : ctx.backwardsCompatible());
                yield new ValueOfInstruction(
                        vo.select(), analyzeExpr(vo.selectAst(), scope, voCtx, state),
                        vo.disableOutputEscaping(), vo.separator(),
                        analyzeInstructions(vo.body(), scope.createChildScope(), voCtx, state),
                        vo.defaultCollation(), vo.baseUri(), vo.backwardsCompatible(),
                        analyzeAvt(vo.separatorTemplate(), scope, voCtx, state));
            }
            case SequenceInstruction si -> new SequenceInstruction(
                    si.select(), analyzeExpr(si.selectAst(), scope, ctx, state),
                    analyzeInstructions(si.children(), scope.createChildScope(), ctx, state), si.location());
            case ElementInstruction ei -> {
                StaticContext elemCtx = withNs(ctx, mergeNs(ctx.namespaces(), ei.inScopeNamespaces()));
                yield new ElementInstruction(
                        ei.id(), ei.nameAvt(), ei.namespaceAvt(), ei.inScopeNamespaces(), ei.defaultNamespace(), ei.useAttributeSets(),
                        analyzeInstructions(ei.children(), scope.createChildScope(), elemCtx, state),
                        analyzeAvt(ei.nameTemplate(), scope, elemCtx, state),
                        analyzeAvt(ei.namespaceTemplate(), scope, elemCtx, state), ei.inheritNamespaces());
            }
            case AttributeInstruction ai -> {
                StaticContext attrCtx = new StaticContext(
                        ai.baseUri() != null ? ai.baseUri() : ctx.baseUri(),
                        ctx.defaultCollation(), null, ctx.defaultFunctionNamespace(),
                        mergeNs(ctx.namespaces(), ai.inScopeNamespaces()), ctx.backwardsCompatible());
                yield new AttributeInstruction(
                        ai.id(), ai.nameAvt(), ai.namespaceAvt(), ai.inScopeNamespaces(),
                        ai.select(), analyzeExpr(ai.selectAst(), scope, attrCtx, state),
                        analyzeInstructions(ai.children(), scope.createChildScope(), attrCtx, state), ai.separator(),
                        analyzeAvt(ai.nameTemplate(), scope, attrCtx, state),
                        analyzeAvt(ai.namespaceTemplate(), scope, attrCtx, state),
                        analyzeAvt(ai.separatorTemplate(), scope, attrCtx, state), ai.baseUri());
            }
            case CopyInstruction ci -> new CopyInstruction(
                    ci.select(), analyzeExpr(ci.selectAst(), scope, ctx, state),
                    ci.copyNamespaces(), ci.inheritNamespaces(), ci.copyAccumulators(), ci.useAttributeSets(),
                    analyzeInstructions(ci.children(), scope.createChildScope(), ctx, state));
            case CopyOfInstruction co -> new CopyOfInstruction(
                    co.select(), analyzeExpr(co.selectAst(), scope, ctx, state), co.copyNamespaces(), co.copyAccumulators());
            case CommentInstruction ci -> new CommentInstruction(
                    ci.select(), analyzeExpr(ci.selectAst(), scope, ctx, state),
                    analyzeInstructions(ci.children(), scope.createChildScope(), ctx, state));
            case ProcessingInstructionInstruction pi -> new ProcessingInstructionInstruction(
                    pi.nameAvt(), pi.select(), analyzeExpr(pi.selectAst(), scope, ctx, state),
                    analyzeInstructions(pi.children(), scope.createChildScope(), ctx, state),
                    analyzeAvt(pi.nameTemplate(), scope, ctx, state));
            case NamespaceInstruction ni -> new NamespaceInstruction(
                    ni.nameAvt(), ni.select(), analyzeExpr(ni.selectAst(), scope, ctx, state),
                    analyzeInstructions(ni.children(), scope.createChildScope(), ctx, state),
                    analyzeAvt(ni.nameTemplate(), scope, ctx, state));
            case TextInstruction ti -> new TextInstruction(
                    ti.text(), ti.disableOutputEscaping(), analyzeAvt(ti.avt(), scope, ctx, state));
            case NumberInstruction ni -> analyzeNumber(ni, scope, ctx, state);
            case MessageInstruction mi -> new MessageInstruction(
                    mi.select(), analyzeExpr(mi.selectAst(), scope, ctx, state),
                    mi.terminateAvt(), mi.errorCodeAvt(),
                    analyzeInstructions(mi.body(), scope.createChildScope(), ctx, state),
                    analyzeAvt(mi.terminateTemplate(), scope, ctx, state),
                    analyzeAvt(mi.errorCodeTemplate(), scope, ctx, state));
            case AssertInstruction ai -> new AssertInstruction(
                    ai.test(), analyzeExpr(ai.testAst(), scope, ctx, state),
                    ai.errorCodeAvt(), ai.select(), analyzeExpr(ai.selectAst(), scope, ctx, state),
                    analyzeInstructions(ai.children(), scope.createChildScope(), ctx, state),
                    analyzeAvt(ai.errorCodeTemplate(), scope, ctx, state));
            case AnalyzeStringInstruction asi -> new AnalyzeStringInstruction(
                    asi.select(), analyzeExpr(asi.selectAst(), scope, ctx, state),
                    asi.regexAvt(), asi.flagsAvt(),
                    analyzeInstructions(asi.matchingSubstring(), scope.createChildScope(), ctx, state),
                    analyzeInstructions(asi.nonMatchingSubstring(), scope.createChildScope(), ctx, state),
                    analyzeInstructions(asi.fallbacks(), scope.createChildScope(), ctx, state),
                    analyzeAvt(asi.regexTemplate(), scope, ctx, state),
                    analyzeAvt(asi.flagsTemplate(), scope, ctx, state));
            case ResultDocumentInstruction rd -> {
                StaticContext rdCtx = withNs(ctx, mergeNs(ctx.namespaces(), rd.inScopeNamespaces()));
                Map<String, AttributeValueTemplate> optTemplates = new LinkedHashMap<>();
                if (rd.optionTemplates() != null) {
                    for (var entry : rd.optionTemplates().entrySet()) {
                        optTemplates.put(entry.getKey(), analyzeAvt(entry.getValue(), scope, rdCtx, state));
                    }
                }
                yield new ResultDocumentInstruction(
                        rd.hrefAvt(), rd.format(), rd.method(), rd.indent(), rd.omitXmlDeclaration(), rd.encoding(),
                        rd.byteOrderMark(), rd.cdataSectionElements(), rd.doctypePublic(), rd.doctypeSystem(), rd.mediaType(),
                        rd.standalone(), rd.outputVersion(), rd.useCharacterMaps(), rd.inScopeNamespaces(), rd.htmlVersion(),
                        rd.allowDuplicateNames(), rd.undeclarePrefixes(), rd.normalizationForm(), rd.escapeUriAttributes(),
                        rd.includeContentType(), analyzeInstructions(rd.children(), scope.createChildScope(), rdCtx, state),
                        analyzeAvt(rd.hrefTemplate(), scope, rdCtx, state),
                        rd.itemSeparator(), rd.suppressIndentation(), rd.location(), optTemplates,
                        rd.parameterDocument(), rd.buildTree(), rd.jsonNodeOutputMethod(), rd.baseUri());
            }
            case SourceDocumentInstruction sd -> new SourceDocumentInstruction(
                    sd.hrefAvt(), sd.baseUri(), sd.streamable(), sd.useAccumulators(), sd.validation(), sd.type(),
                    analyzeInstructions(sd.children(), scope.createChildScope(), ctx, state),
                    analyzeInstructions(sd.fallbacks(), scope.createChildScope(), ctx, state),
                    analyzeAvt(sd.hrefTemplate(), scope, ctx, state));
            case DocumentInstruction di -> new DocumentInstruction(
                    di.validation(), di.type(), analyzeInstructions(di.children(), scope.createChildScope(), ctx, state));
            case ForkInstruction fi -> new ForkInstruction(
                    analyzeInstructions(fi.children(), scope.createChildScope(), ctx, state),
                    analyzeInstructions(fi.fallbacks(), scope.createChildScope(), ctx, state));
            case MergeInstruction mi -> analyzeMerge(mi, scope, ctx, state);
            case WherePopulatedInstruction wp -> new WherePopulatedInstruction(analyzeInstructions(wp.children(), scope.createChildScope(), ctx, state));
            case OnEmptyInstruction oe -> new OnEmptyInstruction(oe.select(), analyzeExpr(oe.selectAst(), scope, ctx, state), analyzeInstructions(oe.children(), scope.createChildScope(), ctx, state));
            case OnNonEmptyInstruction one -> new OnNonEmptyInstruction(one.select(), analyzeExpr(one.selectAst(), scope, ctx, state), analyzeInstructions(one.children(), scope.createChildScope(), ctx, state));
            case ConditionalSequenceInstruction cs -> new ConditionalSequenceInstruction(analyzeInstructions(cs.instructions(), scope.createChildScope(), ctx, state));
            case FallbackInstruction fi -> new FallbackInstruction(analyzeInstructions(fi.instructions(), scope.createChildScope(), ctx, state));
            case MapInstruction mi -> new MapInstruction(analyzeInstructions(mi.children(), scope.createChildScope(), ctx, state));
            case MapEntryInstruction mei -> new MapEntryInstruction(
                    mei.key(), analyzeExpr(mei.keyAst(), scope, ctx, state),
                    mei.select(), analyzeExpr(mei.selectAst(), scope, ctx, state),
                    analyzeInstructions(mei.children(), scope.createChildScope(), ctx, state));
            case EvaluateInstruction ei -> analyzeEvaluate(ei, scope, ctx, state);
            case OnCompletionInstruction oc -> new OnCompletionInstruction(
                    oc.select(), analyzeExpr(oc.selectAst(), scope, ctx, state),
                    analyzeInstructions(oc.body(), scope.createChildScope(), ctx, state));
            case SortInstruction si -> analyzeSort(si, scope, ctx, state);
            case WithParamInstruction wp -> analyzeWithParam(wp, scope, ctx, state);
            case LiteralText lt -> inst;
            case UnsupportedInstruction ui -> inst;
        };
        if (state.sourceLocations() != null) {
            state.sourceLocations().copy(inst, result);
        }
        return result;
    }

    VariableInstruction analyzeVariable(
            VariableInstruction vi, StaticVariableScope scope, StaticContext ctx,
            Map<String, String> fallbackNs, AnalysisState state) {
        Map<String, String> ns = mergeNs(fallbackNs, vi.inScopeNamespaces());
        String base = vi.baseUri() != null ? vi.baseUri() : ctx.baseUri();
        StaticContext selectCtx = new StaticContext(base, ctx.defaultCollation(), vi.xpathDefaultNamespace(), null, ns, vi.backwardsCompatible());
        StaticContext bodyCtx = new StaticContext(base, ctx.defaultCollation(), null, null, ns, vi.backwardsCompatible());
        XPathNode selectAst = analyzeExpr(vi.selectAst(), scope, selectCtx, state);
        List<XsltInstruction> body = analyzeInstructions(vi.body(), scope.createChildScope(), bodyCtx, state);
        VariableInstruction updated = new VariableInstruction(
                vi.name(), vi.select(), selectAst, body, vi.asType(), vi.visibility(), vi.asTypeStr(),
                vi.contextItemAbsent(), vi.baseUri(), vi.backwardsCompatible(), vi.required(), vi.isParam(),
                vi.inScopeNamespaces(), vi.xpathDefaultNamespace());
        if (state.sourceLocations() != null) {
            state.sourceLocations().copy(vi, updated);
        }
        return updated;
    }

    private NumberInstruction analyzeNumber(NumberInstruction ni, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        StaticContext numCtx = withBc(ctx, ni.backwardsCompatible());
        return new NumberInstruction(
                ni.value(), analyzeExpr(ni.valueAst(), scope, numCtx, state),
                ni.select(), analyzeExpr(ni.selectAst(), scope, numCtx, state),
                ni.level(), ni.count(), analyzeExpr(ni.countAst(), scope, numCtx, state),
                ni.from(), analyzeExpr(ni.fromAst(), scope, numCtx, state),
                ni.formatAvt(), ni.langAvt(), ni.letterValueAvt(), ni.ordinalAvt(),
                ni.startAtAvt(), ni.groupingSeparatorAvt(), ni.groupingSizeAvt(), ni.backwardsCompatible(),
                analyzeAvt(ni.formatTemplate(), scope, numCtx, state),
                analyzeAvt(ni.langTemplate(), scope, numCtx, state),
                analyzeAvt(ni.letterValueTemplate(), scope, numCtx, state),
                analyzeAvt(ni.ordinalTemplate(), scope, numCtx, state),
                analyzeAvt(ni.startAtTemplate(), scope, numCtx, state),
                analyzeAvt(ni.groupingSeparatorTemplate(), scope, numCtx, state),
                analyzeAvt(ni.groupingSizeTemplate(), scope, numCtx, state));
    }

    private EvaluateInstruction analyzeEvaluate(EvaluateInstruction ei, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        Map<String, String> ns = mergeNs(ctx.namespaces(), ei.staticNamespaces());
        StaticContext evCtx = new StaticContext(
                ctx.baseUri(), ei.defaultCollation() != null ? ei.defaultCollation() : ctx.defaultCollation(),
                ei.xpathDefaultNamespace(), null, ns, ctx.backwardsCompatible());
        return new EvaluateInstruction(
                ei.id(), ei.xpath(), analyzeExpr(ei.xpathAst(), scope, evCtx, state),
                ei.contextItem(), analyzeExpr(ei.contextItemAst(), scope, evCtx, state),
                ei.withParamsExpr(), analyzeExpr(ei.withParamsAst(), scope, evCtx, state),
                ei.as(), ei.asType(), ei.namespaceContext(), analyzeExpr(ei.namespaceContextAst(), scope, evCtx, state),
                ei.baseUriAvt(), ei.schemaAwareAvt(), analyzeWithParams(ei.withParams(), scope, evCtx, state),
                ei.staticNamespaces(), ei.xpathDefaultNamespace(), ei.defaultCollation(),
                analyzeAvt(ei.baseUriTemplate(), scope, evCtx, state),
                analyzeAvt(ei.schemaAwareTemplate(), scope, evCtx, state));
    }

    private LiteralResultElement analyzeLre(LiteralResultElement lre, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        Map<String, String> ns = mergeNs(ctx.namespaces(), lre.inScopeNamespaces());
        StaticContext lreCtx = new StaticContext(
                lre.baseUri() != null ? lre.baseUri() : ctx.baseUri(),
                lre.defaultCollation() != null ? lre.defaultCollation() : ctx.defaultCollation(),
                null, null, ns, lre.backwardsCompatible() != null ? lre.backwardsCompatible() : ctx.backwardsCompatible());
        Map<String, AttributeValueTemplate> attrs = new LinkedHashMap<>();
        if (lre.attributes() != null) {
            for (var entry : lre.attributes().entrySet()) {
                attrs.put(entry.getKey(), analyzeAvt(entry.getValue(), scope, lreCtx, state));
            }
        }
        return new LiteralResultElement(
                lre.prefix(), lre.localName(), lre.uri(), lre.useAttributeSets(), attrs, lre.inScopeNamespaces(),
                analyzeInstructions(lre.children(), scope.createChildScope(), lreCtx, state),
                lre.defaultCollation(), lre.baseUri(), lre.backwardsCompatible(), lre.inheritNamespaces());
    }

    private ChooseInstruction analyzeChoose(ChooseInstruction ci, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        List<ChooseInstruction.WhenClause> whens = new ArrayList<>(ci.whenClauses().size());
        for (ChooseInstruction.WhenClause wc : ci.whenClauses()) {
            StaticContext wcCtx = wc.defaultCollation() != null
                    ? new StaticContext(ctx.baseUri(), wc.defaultCollation(), ctx.defaultElementNamespace(), ctx.defaultFunctionNamespace(), ctx.namespaces(), ctx.backwardsCompatible())
                    : ctx;
            whens.add(new ChooseInstruction.WhenClause(
                    wc.test(), analyzeExpr(wc.testAst(), scope, wcCtx, state),
                    analyzeInstructions(wc.body(), scope.createChildScope(), wcCtx, state), wc.defaultCollation()));
        }
        StaticContext owCtx = ci.otherwiseDefaultCollation() != null
                ? new StaticContext(ctx.baseUri(), ci.otherwiseDefaultCollation(), ctx.defaultElementNamespace(), ctx.defaultFunctionNamespace(), ctx.namespaces(), ctx.backwardsCompatible())
                : ctx;
        return new ChooseInstruction(whens, analyzeInstructions(ci.otherwise(), scope.createChildScope(), owCtx, state), ci.otherwiseDefaultCollation());
    }

    private ForEachInstruction analyzeForEach(ForEachInstruction fe, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        String coll = fe.defaultCollation() != null ? fe.defaultCollation() : ctx.defaultCollation();
        StaticContext selCtx = new StaticContext(ctx.baseUri(), coll, fe.xpathDefaultNamespace(), null, ctx.namespaces(), ctx.backwardsCompatible());
        StaticContext bodyCtx = new StaticContext(ctx.baseUri(), coll, null, null, ctx.namespaces(), ctx.backwardsCompatible());
        return new ForEachInstruction(
                fe.select(), analyzeExpr(fe.selectAst(), scope, selCtx, state),
                analyzeSorts(fe.sorts(), scope.createChildScope(), bodyCtx, state),
                analyzeInstructions(fe.body(), scope.createChildScope(), bodyCtx, state),
                fe.xpathDefaultNamespace(), fe.defaultCollation(), fe.isPerformSort());
    }

    private ForEachGroupInstruction analyzeForEachGroup(ForEachGroupInstruction feg, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        String coll = feg.defaultCollation() != null ? feg.defaultCollation() : ctx.defaultCollation();
        StaticContext grpCtx = new StaticContext(ctx.baseUri(), coll, null, null, ctx.namespaces(), ctx.backwardsCompatible());
        StaticVariableScope bodyScope = scope.createChildScope();
        if (feg.bindGroup() != null && !feg.bindGroup().isBlank()) declareQName(bodyScope, feg.bindGroup().trim(), ctx.namespaces());
        if (feg.bindGroupingKey() != null && !feg.bindGroupingKey().isBlank()) declareQName(bodyScope, feg.bindGroupingKey().trim(), ctx.namespaces());
        return new ForEachGroupInstruction(
                feg.select(), analyzeExpr(feg.selectAst(), scope, grpCtx, state),
                feg.groupBy(), analyzeExpr(feg.groupByAst(), scope, grpCtx, state),
                feg.groupAdjacent(), analyzeExpr(feg.groupAdjacentAst(), scope, grpCtx, state),
                feg.groupStartingWith(), analyzeExpr(feg.groupStartingWithAst(), scope, grpCtx, state),
                feg.groupEndingWith(), analyzeExpr(feg.groupEndingWithAst(), scope, grpCtx, state),
                feg.bindGroup(), feg.bindGroupingKey(), feg.collation(), feg.defaultCollation(), feg.composite(),
                analyzeSorts(feg.sorts(), scope.createChildScope(), grpCtx, state),
                analyzeInstructions(feg.body(), bodyScope, grpCtx, state),
                analyzeAvt(feg.collationTemplate(), scope, grpCtx, state));
    }

    private IterateInstruction analyzeIterate(IterateInstruction ii, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        XPathNode sel = analyzeExpr(ii.selectAst(), scope, ctx, state);
        StaticVariableScope iterScope = scope.createChildScope();
        List<ParamInstruction> params = new ArrayList<>(ii.params() != null ? ii.params().size() : 0);
        Map<StructuredQName, Integer> iterParamSlots = new HashMap<>();
        if (ii.params() != null) {
            for (ParamInstruction p : ii.params()) {
                XPathNode pSel = analyzeExpr(p.selectAst(), scope, ctx, state);
                List<XsltInstruction> pBody = analyzeInstructions(p.body(), scope.createChildScope(), ctx, state);
                int slot = declareSlotQName(iterScope, p.name(), ctx.namespaces());
                StructuredQName qn = parseQName(p.name(), ctx.namespaces());
                if (qn != null && slot >= 0) {
                    iterParamSlots.put(qn, slot);
                }
                ParamInstruction updatedParam = new ParamInstruction(p.name(), p.select(), pSel, p.tunnel(), p.required(), pBody, p.asType(), slot);
                if (state.sourceLocations() != null) {
                    state.sourceLocations().copy(p, updatedParam);
                }
                params.add(updatedParam);
            }
        }
        AnalysisState iterState = state.withIterateParamSlots(iterParamSlots);
        List<XsltInstruction> body = analyzeInstructions(ii.body(), iterScope.createChildScope(), ctx, iterState);
        OnCompletionInstruction onCompletion = null;
        if (ii.onCompletion() != null) {
            OnCompletionInstruction oc = ii.onCompletion();
            onCompletion = new OnCompletionInstruction(
                    oc.select(), analyzeExpr(oc.selectAst(), iterScope, ctx, state),
                    analyzeInstructions(oc.body(), iterScope.createChildScope(), ctx, state));
            if (state.sourceLocations() != null) {
                state.sourceLocations().copy(oc, onCompletion);
            }
        }
        return new IterateInstruction(ii.select(), sel, params, body, onCompletion);
    }

    private TryCatchInstruction analyzeTryCatch(TryCatchInstruction tc, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        AnalysisState tryState = state.withTryBlock();
        XPathNode sel = analyzeExpr(tc.selectAst(), scope, ctx, tryState);
        List<XsltInstruction> tryBody = analyzeInstructions(tc.tryBody(), scope.createChildScope(), ctx, tryState);
        List<TryCatchInstruction.CatchClause> catches = new ArrayList<>(tc.catchClauses() != null ? tc.catchClauses().size() : 0);
        if (tc.catchClauses() != null) {
            for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                StaticVariableScope catchScope = scope.createChildScope();
                for (String errVar : CATCH_ERROR_VARS) {
                    catchScope.declareNamedVariable(StructuredQName.of(StructuredQName.ERR_PREFIX, StructuredQName.ERR_NAMESPACE, errVar));
                }
                catches.add(new TryCatchInstruction.CatchClause(
                        cc.errors(), cc.select(), analyzeExpr(cc.selectAst(), catchScope, ctx, state),
                        analyzeInstructions(cc.body(), catchScope, ctx, state)));
            }
        }
        return new TryCatchInstruction(tc.select(), sel, tc.rollbackOutput(), tryBody, catches, tc.location());
    }

    private MergeInstruction analyzeMerge(MergeInstruction mi, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        List<MergeSourceDefinition> sources = new ArrayList<>(mi.sources().size());
        for (MergeSourceDefinition src : mi.sources()) {
            StaticContext srcCtx = src.baseUri() != null
                    ? new StaticContext(src.baseUri(), ctx.defaultCollation(), null, null, ctx.namespaces(), ctx.backwardsCompatible())
                    : ctx;
            List<MergeKeyDefinition> keys = new ArrayList<>(src.mergeKeys().size());
            for (MergeKeyDefinition mk : src.mergeKeys()) {
                keys.add(new MergeKeyDefinition(
                        mk.select(), analyzeExpr(mk.selectAst(), scope, srcCtx, state),
                        mk.lang(), mk.order(), mk.collation(), mk.dataType(), mk.caseOrder(),
                        analyzeInstructions(mk.children(), scope.createChildScope(), srcCtx, state),
                        analyzeAvt(mk.langTemplate(), scope, srcCtx, state),
                        analyzeAvt(mk.orderTemplate(), scope, srcCtx, state),
                        analyzeAvt(mk.collationTemplate(), scope, srcCtx, state),
                        analyzeAvt(mk.dataTypeTemplate(), scope, srcCtx, state),
                        analyzeAvt(mk.caseOrderTemplate(), scope, srcCtx, state)));
            }
            sources.add(new MergeSourceDefinition(
                    src.name(), src.forEachItem(), analyzeExpr(src.forEachItemAst(), scope, srcCtx, state),
                    src.forEachSource(), analyzeExpr(src.forEachSourceAst(), scope, srcCtx, state),
                    src.select(), analyzeExpr(src.selectAst(), scope, srcCtx, state),
                    src.sortBeforeMerge(), src.streamable(), src.validation(), keys, src.baseUri(), src.useAccumulators()));
        }
        return new MergeInstruction(sources, analyzeInstructions(mi.actionChildren(), scope.createChildScope(), ctx, state),
                analyzeInstructions(mi.fallbacks(), scope.createChildScope(), ctx, state));
    }

    private List<SortInstruction> analyzeSorts(List<SortInstruction> sorts, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        if (sorts == null) return null;
        if (sorts.isEmpty()) return List.of();
        List<SortInstruction> result = new ArrayList<>(sorts.size());
        for (SortInstruction si : sorts) result.add(analyzeSort(si, scope, ctx, state));
        return result;
    }

    private SortInstruction analyzeSort(SortInstruction si, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        Map<String, String> ns = mergeNs(ctx.namespaces(), si.inScopeNamespaces());
        StaticContext sortCtx = new StaticContext(ctx.baseUri(), ctx.defaultCollation(), si.xpathDefaultNamespace(), null, ns, ctx.backwardsCompatible());
        StaticContext bodyCtx = new StaticContext(ctx.baseUri(), ctx.defaultCollation(), null, null, ns, ctx.backwardsCompatible());
        SortInstruction updated = new SortInstruction(
                si.select(), analyzeExpr(si.selectAst(), scope, sortCtx, state),
                si.order(), si.dataType(), si.caseOrder(), si.lang(), si.collation(), si.stable(),
                analyzeInstructions(si.body(), scope.createChildScope(), bodyCtx, state),
                si.inScopeNamespaces(), si.xpathDefaultNamespace(),
                analyzeAvt(si.orderTemplate(), scope, sortCtx, state),
                analyzeAvt(si.dataTypeTemplate(), scope, sortCtx, state),
                analyzeAvt(si.caseOrderTemplate(), scope, sortCtx, state),
                analyzeAvt(si.langTemplate(), scope, sortCtx, state),
                analyzeAvt(si.collationTemplate(), scope, sortCtx, state),
                analyzeAvt(si.stableTemplate(), scope, sortCtx, state));
        if (state.sourceLocations() != null) {
            state.sourceLocations().copy(si, updated);
        }
        return updated;
    }

    private List<WithParamInstruction> analyzeWithParams(List<WithParamInstruction> withParams, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        if (withParams == null) return null;
        if (withParams.isEmpty()) return List.of();
        List<WithParamInstruction> result = new ArrayList<>(withParams.size());
        for (WithParamInstruction wp : withParams) result.add(analyzeWithParam(wp, scope, ctx, state));
        return result;
    }

    private WithParamInstruction analyzeWithParam(WithParamInstruction wp, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        WithParamInstruction updated = new WithParamInstruction(
                wp.name(), wp.select(), analyzeExpr(wp.selectAst(), scope, ctx, state),
                wp.tunnel(), analyzeInstructions(wp.body(), scope.createChildScope(), ctx, state), wp.asType(), wp.slotIndex());
        if (state.sourceLocations() != null) {
            state.sourceLocations().copy(wp, updated);
        }
        return updated;
    }

    private AttributeValueTemplate analyzeAvt(AttributeValueTemplate avt, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        if (avt == null || avt.parts() == null || avt.parts().isEmpty() || !avt.hasExpressions()) return avt;
        List<AttributeValueTemplate.AvtPart> parts = new ArrayList<>(avt.parts().size());
        for (AttributeValueTemplate.AvtPart part : avt.parts()) {
            if (part instanceof AttributeValueTemplate.ExpressionPart ep) {
                parts.add(new AttributeValueTemplate.ExpressionPart(ep.expr(), analyzeExpr(ep.ast(), scope, ctx, state)));
            } else {
                parts.add(part);
            }
        }
        return new AttributeValueTemplate(parts);
    }

    XPathNode analyzeExpr(XPathNode expr, StaticVariableScope scope, StaticContext ctx, AnalysisState state) {
        if (expr == null) return null;
        return state.analyzerFor(ctx).analyze(expr, scope, StaticTypeScope.EMPTY, state.inTryBlock());
    }

    static void declareQName(StaticVariableScope scope, String rawName, Map<String, String> ns) {
        StructuredQName qname = parseQName(rawName, ns);
        if (qname != null) {
            scope.declareNamedVariable(qname);
        }
    }

    static int declareSlotQName(StaticVariableScope scope, String rawName, Map<String, String> ns) {
        StructuredQName qname = parseQName(rawName, ns);
        return qname != null ? scope.declareVariable(qname) : -1;
    }

    private static int declareQNameAndReturnMinusOne(StaticVariableScope scope, String rawName, Map<String, String> ns) {
        declareQName(scope, rawName, ns);
        return -1;
    }

    private static StructuredQName parseQName(String rawName, Map<String, String> ns) {
        if (rawName == null || rawName.isBlank()) return null;
        String name = rawName.trim();
        if (name.startsWith("$")) name = name.substring(1);
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                return StructuredQName.of("", name.substring(2, close), name.substring(close + 1));
            }
        }
        int colon = name.indexOf(':');
        if (colon > 0) {
            String prefix = name.substring(0, colon);
            String uri = ns != null ? ns.getOrDefault(prefix, "") : "";
            return StructuredQName.of(prefix, uri, name.substring(colon + 1));
        }
        return StructuredQName.of("", "", name);
    }

    static Map<String, String> mergeNs(Map<String, String> base, Map<String, String> local) {
        if (local == null || local.isEmpty()) return base != null ? base : Map.of();
        if (base == null || base.isEmpty()) return local;
        if (base == local || base.equals(local)) return base;
        Map<String, String> merged = new HashMap<>(base);
        merged.putAll(local);
        return Collections.unmodifiableMap(merged);
    }

    private static StaticContext withBc(StaticContext ctx, boolean bc) {
        return ctx.backwardsCompatible() == bc ? ctx
                : new StaticContext(ctx.baseUri(), ctx.defaultCollation(), ctx.defaultElementNamespace(), ctx.defaultFunctionNamespace(), ctx.namespaces(), bc);
    }

    private static StaticContext withNs(StaticContext ctx, Map<String, String> ns) {
        return new StaticContext(ctx.baseUri(), ctx.defaultCollation(), null, ctx.defaultFunctionNamespace(), ns, ctx.backwardsCompatible());
    }
}
