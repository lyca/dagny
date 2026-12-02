// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyImportsInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AssertInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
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
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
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
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.UnsupportedInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StructuredQName;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AST-based topological dependency sorter for global {@code <xsl:variable>} and {@code <xsl:param>} declarations.
 * Walks both {@code select} XPath ASTs and sequence constructor {@code body} instructions, resolving variable
 * references canonically via {@link StructuredQName} while respecting local lexical variable bindings.
 */
final class GlobalVariableDependencySorter {

    private GlobalVariableDependencySorter() {}

    static List<VariableInstruction> sort(List<VariableInstruction> vars, Map<String, String> stylesheetNamespaces) {
        return sort(vars, List.of(), List.of(), List.of(), stylesheetNamespaces);
    }

    static List<VariableInstruction> sort(List<VariableInstruction> vars, List<FunctionDefinition> functions, Map<String, String> stylesheetNamespaces) {
        return sort(vars, functions, List.of(), List.of(), stylesheetNamespaces);
    }

    static List<VariableInstruction> sort(
            List<VariableInstruction> vars,
            List<FunctionDefinition> functions,
            List<TemplateRule> templates,
            List<AttributeSetDefinition> attributeSets,
            Map<String, String> stylesheetNamespaces
    ) {
        if (vars == null || vars.size() <= 1) {
            return vars;
        }

        GlobalVariableCallGraphHelper.CallGraph callGraph = GlobalVariableCallGraphHelper.buildCallGraph(
                functions, templates, attributeSets, stylesheetNamespaces);

        Map<StructuredQName, VariableInstruction> byName = new LinkedHashMap<>();
        Map<VariableInstruction, StructuredQName> varQNames = new IdentityHashMap<>();
        for (VariableInstruction v : vars) {
            Map<String, String> mergedNs = mergeNamespaces(stylesheetNamespaces, v.inScopeNamespaces());
            StructuredQName qn = toStructuredQName(v.name(), mergedNs);
            byName.put(qn, v);
            varQNames.put(v, qn);
        }
        List<VariableInstruction> deduped = new ArrayList<>(byName.values());

        Map<StructuredQName, Set<StructuredQName>> deps = new LinkedHashMap<>();
        for (VariableInstruction v : deduped) {
            deps.put(varQNames.get(v), new LinkedHashSet<>());
        }

        for (VariableInstruction v : deduped) {
            StructuredQName selfQn = varQNames.get(v);
            Set<StructuredQName> d = deps.get(selfQn);
            Map<String, String> varNs = mergeNamespaces(stylesheetNamespaces, v.inScopeNamespaces());
            Set<StructuredQName> freeVars = new LinkedHashSet<>();
            GlobalVariableCallGraphHelper.CallTargets targets = callGraph.isEmpty()
                    ? null
                    : new GlobalVariableCallGraphHelper.CallTargets();

            XPathNode selectAst = v.selectAst();
            if (selectAst == null && v.select() != null && !v.select().isBlank()) {
                selectAst = safeParse(v.select(), v.xpathDefaultNamespace(), varNs);
            }
            if (selectAst != null) {
                collectFreeVariablesInXPath(selectAst, varNs, Set.of(), freeVars, targets);
            }
            if (v.body() != null && !v.body().isEmpty()) {
                collectFreeVariablesInInstructions(v.body(), varNs, Set.of(), freeVars, targets);
            }
            callGraph.expandTargets(targets, freeVars);

            for (StructuredQName ref : freeVars) {
                if (byName.containsKey(ref) && !ref.equals(selfQn)) {
                    d.add(ref);
                }
            }
        }

        List<VariableInstruction> result = new ArrayList<>(deduped.size());
        Set<StructuredQName> resolved = new HashSet<>();

        boolean progress = true;
        while (result.size() < deduped.size() && progress) {
            progress = false;
            for (VariableInstruction v : deduped) {
                StructuredQName qn = varQNames.get(v);
                if (resolved.contains(qn)) continue;
                if (resolved.containsAll(deps.get(qn))) {
                    result.add(v);
                    resolved.add(qn);
                    progress = true;
                }
            }
        }

        for (VariableInstruction v : deduped) {
            if (!resolved.contains(varQNames.get(v))) {
                result.add(v);
            }
        }

        return result;
    }

    static Map<String, String> mergeNamespaces(Map<String, String> base, Map<String, String> local) {
        if ((base == null || base.isEmpty()) && (local == null || local.isEmpty())) {
            return Map.of();
        }
        if (base == null || base.isEmpty()) {
            return local;
        }
        if (local == null || local.isEmpty()) {
            return base;
        }
        Map<String, String> merged = new HashMap<>(base);
        merged.putAll(local);
        return merged;
    }

    static void collectFreeVariablesInInstructions(
            List<XsltInstruction> instructions,
            Map<String, String> namespaces,
            Set<StructuredQName> boundVars,
            Set<StructuredQName> freeVars,
            GlobalVariableCallGraphHelper.CallTargets targets
    ) {
        if (instructions == null || instructions.isEmpty()) {
            return;
        }
        Set<StructuredQName> blockBound = new HashSet<>(boundVars);
        for (XsltInstruction inst : instructions) {
            switch (inst) {
                case VariableInstruction var -> {
                    Map<String, String> varNs = mergeNamespaces(namespaces, var.inScopeNamespaces());
                    XPathNode selAst = var.selectAst();
                    if (selAst == null && var.select() != null && !var.select().isBlank()) {
                        selAst = safeParse(var.select(), var.xpathDefaultNamespace(), varNs);
                    }
                    collectFreeVariablesInXPath(selAst, varNs, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(var.body(), varNs, blockBound, freeVars, targets);
                    if (var.name() != null) {
                        blockBound.add(toStructuredQName(var.name(), varNs));
                    }
                }
                case ParamInstruction p -> {
                    XPathNode selAst = p.selectAst();
                    if (selAst == null && p.select() != null && !p.select().isBlank()) {
                        selAst = safeParse(p.select(), null, namespaces);
                    }
                    collectFreeVariablesInXPath(selAst, namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(p.body(), namespaces, blockBound, freeVars, targets);
                    if (p.name() != null) {
                        blockBound.add(toStructuredQName(p.name(), namespaces));
                    }
                }
                case WithParamInstruction wp -> {
                    collectFreeVariablesInXPath(wp.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(wp.body(), namespaces, blockBound, freeVars, targets);
                }
                case ValueOfInstruction val -> {
                    collectFreeVariablesInXPath(val.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(val.body(), namespaces, blockBound, freeVars, targets);
                    collectAvt(val.separatorTemplate(), val.separator(), namespaces, blockBound, freeVars, targets);
                }
                case SequenceInstruction seq -> {
                    collectFreeVariablesInXPath(seq.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(seq.children(), namespaces, blockBound, freeVars, targets);
                }
                case CopyOfInstruction co ->
                        collectFreeVariablesInXPath(co.selectAst(), namespaces, blockBound, freeVars, targets);
                case CopyInstruction c -> {
                    GlobalVariableCallGraphHelper.addAttributeSetRefs(c.useAttributeSets(), namespaces, targets);
                    collectFreeVariablesInXPath(c.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(c.children(), namespaces, blockBound, freeVars, targets);
                }
                case IfInstruction ifInst -> {
                    collectFreeVariablesInXPath(ifInst.testAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(ifInst.body(), namespaces, blockBound, freeVars, targets);
                }
                case ChooseInstruction ch -> {
                    if (ch.whenClauses() != null) {
                        for (ChooseInstruction.WhenClause wc : ch.whenClauses()) {
                            collectFreeVariablesInXPath(wc.testAst(), namespaces, blockBound, freeVars, targets);
                            collectFreeVariablesInInstructions(wc.body(), namespaces, blockBound, freeVars, targets);
                        }
                    }
                    collectFreeVariablesInInstructions(ch.otherwise(), namespaces, blockBound, freeVars, targets);
                }
                case ForEachInstruction fe -> {
                    collectFreeVariablesInXPath(fe.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectSorts(fe.sorts(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(fe.body(), namespaces, blockBound, freeVars, targets);
                }
                case ForEachGroupInstruction feg -> {
                    collectFreeVariablesInXPath(feg.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(feg.groupByAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(feg.groupAdjacentAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(feg.groupStartingWithAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(feg.groupEndingWithAst(), namespaces, blockBound, freeVars, targets);
                    collectAvt(feg.collationTemplate(), feg.collation(), namespaces, blockBound, freeVars, targets);
                    collectSorts(feg.sorts(), namespaces, blockBound, freeVars, targets);
                    Set<StructuredQName> bodyBound = new HashSet<>(blockBound);
                    if (feg.bindGroup() != null && !feg.bindGroup().isBlank()) {
                        bodyBound.add(toStructuredQName(feg.bindGroup(), namespaces));
                    }
                    if (feg.bindGroupingKey() != null && !feg.bindGroupingKey().isBlank()) {
                        bodyBound.add(toStructuredQName(feg.bindGroupingKey(), namespaces));
                    }
                    collectFreeVariablesInInstructions(feg.body(), namespaces, bodyBound, freeVars, targets);
                }
                case SortInstruction s -> {
                    Map<String, String> sortNs = mergeNamespaces(namespaces, s.inScopeNamespaces());
                    collectFreeVariablesInXPath(s.selectAst(), sortNs, blockBound, freeVars, targets);
                    collectAvt(s.orderTemplate(), s.order(), sortNs, blockBound, freeVars, targets);
                    collectAvt(s.dataTypeTemplate(), s.dataType(), sortNs, blockBound, freeVars, targets);
                    collectAvt(s.caseOrderTemplate(), s.caseOrder(), sortNs, blockBound, freeVars, targets);
                    collectAvt(s.langTemplate(), s.lang(), sortNs, blockBound, freeVars, targets);
                    collectAvt(s.collationTemplate(), s.collation(), sortNs, blockBound, freeVars, targets);
                    collectAvt(s.stableTemplate(), s.stable(), sortNs, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(s.body(), sortNs, blockBound, freeVars, targets);
                }
                case ApplyTemplatesInstruction apply -> {
                    collectFreeVariablesInXPath(apply.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectWithParams(apply.withParams(), namespaces, blockBound, freeVars, targets);
                    collectSorts(apply.sorts(), namespaces, blockBound, freeVars, targets);
                }
                case ApplyImportsInstruction ai ->
                        collectWithParams(ai.withParams(), namespaces, blockBound, freeVars, targets);
                case NextMatchInstruction nm -> {
                    collectWithParams(nm.withParams(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(nm.fallbacks(), namespaces, blockBound, freeVars, targets);
                }
                case CallTemplateInstruction ct -> {
                    collectWithParams(ct.withParams(), namespaces, blockBound, freeVars, targets);
                    if (targets != null && ct.name() != null && !ct.name().isBlank()) {
                        targets.templates.add(toStructuredQName(ct.name(), namespaces));
                    }
                }
                case LiteralResultElement lre -> {
                    Map<String, String> lreNs = mergeNamespaces(namespaces, lre.inScopeNamespaces());
                    GlobalVariableCallGraphHelper.addAttributeSetRefs(lre.useAttributeSets(), lreNs, targets);
                    if (lre.attributes() != null) {
                        for (AttributeValueTemplate avt : lre.attributes().values()) {
                            collectAvt(avt, lreNs, blockBound, freeVars, targets);
                        }
                    }
                    collectFreeVariablesInInstructions(lre.children(), lreNs, blockBound, freeVars, targets);
                }
                case ElementInstruction el -> {
                    Map<String, String> elNs = mergeNamespaces(namespaces, el.inScopeNamespaces());
                    GlobalVariableCallGraphHelper.addAttributeSetRefs(el.useAttributeSets(), elNs, targets);
                    collectAvt(el.nameTemplate(), el.nameAvt(), elNs, blockBound, freeVars, targets);
                    collectAvt(el.namespaceTemplate(), el.namespaceAvt(), elNs, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(el.children(), elNs, blockBound, freeVars, targets);
                }
                case AttributeInstruction attr -> {
                    Map<String, String> attrNs = mergeNamespaces(namespaces, attr.inScopeNamespaces());
                    collectAvt(attr.nameTemplate(), attr.nameAvt(), attrNs, blockBound, freeVars, targets);
                    collectAvt(attr.namespaceTemplate(), attr.namespaceAvt(), attrNs, blockBound, freeVars, targets);
                    collectAvt(attr.separatorTemplate(), attr.separator(), attrNs, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(attr.selectAst(), attrNs, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(attr.children(), attrNs, blockBound, freeVars, targets);
                }
                case NamespaceInstruction ns -> {
                    collectAvt(ns.nameTemplate(), ns.nameAvt(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(ns.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(ns.children(), namespaces, blockBound, freeVars, targets);
                }
                case CommentInstruction comm -> {
                    collectFreeVariablesInXPath(comm.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(comm.children(), namespaces, blockBound, freeVars, targets);
                }
                case ProcessingInstructionInstruction pi -> {
                    collectAvt(pi.nameTemplate(), pi.nameAvt(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(pi.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(pi.children(), namespaces, blockBound, freeVars, targets);
                }
                case TextInstruction txt ->
                        collectAvt(txt.avt(), namespaces, blockBound, freeVars, targets);
                case LiteralText ignored -> {}
                case DocumentInstruction doc ->
                        collectFreeVariablesInInstructions(doc.children(), namespaces, blockBound, freeVars, targets);
                case MessageInstruction msg -> {
                    collectFreeVariablesInXPath(msg.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectAvt(msg.terminateTemplate(), msg.terminateAvt(), namespaces, blockBound, freeVars, targets);
                    collectAvt(msg.errorCodeTemplate(), msg.errorCodeAvt(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(msg.body(), namespaces, blockBound, freeVars, targets);
                }
                case TryCatchInstruction tc -> {
                    collectFreeVariablesInXPath(tc.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(tc.tryBody(), namespaces, blockBound, freeVars, targets);
                    if (tc.catchClauses() != null) {
                        for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                            collectFreeVariablesInXPath(cc.selectAst(), namespaces, blockBound, freeVars, targets);
                            collectFreeVariablesInInstructions(cc.body(), namespaces, blockBound, freeVars, targets);
                        }
                    }
                }
                case IterateInstruction iter -> {
                    collectFreeVariablesInXPath(iter.selectAst(), namespaces, blockBound, freeVars, targets);
                    Set<StructuredQName> iterBound = new HashSet<>(blockBound);
                    if (iter.params() != null) {
                        for (ParamInstruction p : iter.params()) {
                            collectFreeVariablesInXPath(p.selectAst(), namespaces, iterBound, freeVars, targets);
                            collectFreeVariablesInInstructions(p.body(), namespaces, iterBound, freeVars, targets);
                            if (p.name() != null) {
                                iterBound.add(toStructuredQName(p.name(), namespaces));
                            }
                        }
                    }
                    collectFreeVariablesInInstructions(iter.body(), namespaces, iterBound, freeVars, targets);
                    if (iter.onCompletion() != null) {
                        collectFreeVariablesInXPath(iter.onCompletion().selectAst(), namespaces, iterBound, freeVars, targets);
                        collectFreeVariablesInInstructions(iter.onCompletion().body(), namespaces, iterBound, freeVars, targets);
                    }
                }
                case NextIterationInstruction ni ->
                        collectWithParams(ni.withParams(), namespaces, blockBound, freeVars, targets);
                case BreakInstruction brk -> {
                    collectFreeVariablesInXPath(brk.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(brk.body(), namespaces, blockBound, freeVars, targets);
                }
                case OnCompletionInstruction oc -> {
                    collectFreeVariablesInXPath(oc.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(oc.body(), namespaces, blockBound, freeVars, targets);
                }
                case EvaluateInstruction eval -> {
                    Map<String, String> evalNs = mergeNamespaces(namespaces, eval.staticNamespaces());
                    collectFreeVariablesInXPath(eval.xpathAst(), evalNs, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(eval.contextItemAst(), evalNs, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(eval.withParamsAst(), evalNs, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(eval.namespaceContextAst(), evalNs, blockBound, freeVars, targets);
                    collectWithParams(eval.withParams(), evalNs, blockBound, freeVars, targets);
                    collectAvt(eval.baseUriTemplate(), eval.baseUriAvt(), evalNs, blockBound, freeVars, targets);
                    collectAvt(eval.schemaAwareTemplate(), eval.schemaAwareAvt(), evalNs, blockBound, freeVars, targets);
                }
                case ResultDocumentInstruction rd -> {
                    Map<String, String> rdNs = mergeNamespaces(namespaces, rd.inScopeNamespaces());
                    collectAvt(rd.hrefTemplate(), rd.hrefAvt(), rdNs, blockBound, freeVars, targets);
                    if (rd.optionTemplates() != null) {
                        for (AttributeValueTemplate optAvt : rd.optionTemplates().values()) {
                            collectAvt(optAvt, rdNs, blockBound, freeVars, targets);
                        }
                    }
                    collectFreeVariablesInInstructions(rd.children(), rdNs, blockBound, freeVars, targets);
                }
                case FallbackInstruction fb ->
                        collectFreeVariablesInInstructions(fb.instructions(), namespaces, blockBound, freeVars, targets);
                case UnsupportedInstruction ignored -> {}
                case OnEmptyInstruction oe -> {
                    collectFreeVariablesInXPath(oe.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(oe.children(), namespaces, blockBound, freeVars, targets);
                }
                case OnNonEmptyInstruction one -> {
                    collectFreeVariablesInXPath(one.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(one.children(), namespaces, blockBound, freeVars, targets);
                }
                case ConditionalSequenceInstruction cs ->
                        collectFreeVariablesInInstructions(cs.instructions(), namespaces, blockBound, freeVars, targets);
                case WherePopulatedInstruction wp ->
                        collectFreeVariablesInInstructions(wp.children(), namespaces, blockBound, freeVars, targets);
                case AssertInstruction ai -> {
                    collectFreeVariablesInXPath(ai.testAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(ai.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectAvt(ai.errorCodeTemplate(), ai.errorCodeAvt(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(ai.children(), namespaces, blockBound, freeVars, targets);
                }
                case NumberInstruction num -> {
                    collectFreeVariablesInXPath(num.valueAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(num.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(num.countAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(num.fromAst(), namespaces, blockBound, freeVars, targets);
                    collectAvt(num.formatTemplate(), num.formatAvt(), namespaces, blockBound, freeVars, targets);
                    collectAvt(num.langTemplate(), num.langAvt(), namespaces, blockBound, freeVars, targets);
                    collectAvt(num.letterValueTemplate(), num.letterValueAvt(), namespaces, blockBound, freeVars, targets);
                    collectAvt(num.ordinalTemplate(), num.ordinalAvt(), namespaces, blockBound, freeVars, targets);
                    collectAvt(num.startAtTemplate(), num.startAtAvt(), namespaces, blockBound, freeVars, targets);
                    collectAvt(num.groupingSeparatorTemplate(), num.groupingSeparatorAvt(), namespaces, blockBound, freeVars, targets);
                    collectAvt(num.groupingSizeTemplate(), num.groupingSizeAvt(), namespaces, blockBound, freeVars, targets);
                }
                case MapInstruction m ->
                        collectFreeVariablesInInstructions(m.children(), namespaces, blockBound, freeVars, targets);
                case MapEntryInstruction me -> {
                    collectFreeVariablesInXPath(me.keyAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInXPath(me.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(me.children(), namespaces, blockBound, freeVars, targets);
                }
                case AnalyzeStringInstruction asi -> {
                    collectFreeVariablesInXPath(asi.selectAst(), namespaces, blockBound, freeVars, targets);
                    collectAvt(asi.regexTemplate(), asi.regexAvt(), namespaces, blockBound, freeVars, targets);
                    collectAvt(asi.flagsTemplate(), asi.flagsAvt(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(asi.matchingSubstring(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(asi.nonMatchingSubstring(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(asi.fallbacks(), namespaces, blockBound, freeVars, targets);
                }
                case MergeInstruction mi -> {
                    if (mi.sources() != null) {
                        for (MergeSourceDefinition src : mi.sources()) {
                            collectFreeVariablesInXPath(src.forEachItemAst(), namespaces, blockBound, freeVars, targets);
                            collectFreeVariablesInXPath(src.forEachSourceAst(), namespaces, blockBound, freeVars, targets);
                            collectFreeVariablesInXPath(src.selectAst(), namespaces, blockBound, freeVars, targets);
                            if (src.mergeKeys() != null) {
                                for (MergeKeyDefinition mk : src.mergeKeys()) {
                                    collectFreeVariablesInXPath(mk.selectAst(), namespaces, blockBound, freeVars, targets);
                                    collectAvt(mk.langTemplate(), mk.lang(), namespaces, blockBound, freeVars, targets);
                                    collectAvt(mk.orderTemplate(), mk.order(), namespaces, blockBound, freeVars, targets);
                                    collectAvt(mk.collationTemplate(), mk.collation(), namespaces, blockBound, freeVars, targets);
                                    collectAvt(mk.dataTypeTemplate(), mk.dataType(), namespaces, blockBound, freeVars, targets);
                                    collectAvt(mk.caseOrderTemplate(), mk.caseOrder(), namespaces, blockBound, freeVars, targets);
                                    collectFreeVariablesInInstructions(mk.children(), namespaces, blockBound, freeVars, targets);
                                }
                            }
                        }
                    }
                    collectFreeVariablesInInstructions(mi.actionChildren(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(mi.fallbacks(), namespaces, blockBound, freeVars, targets);
                }
                case SourceDocumentInstruction sdi -> {
                    collectAvt(sdi.hrefTemplate(), sdi.hrefAvt(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(sdi.children(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(sdi.fallbacks(), namespaces, blockBound, freeVars, targets);
                }
                case ForkInstruction fork -> {
                    collectFreeVariablesInInstructions(fork.children(), namespaces, blockBound, freeVars, targets);
                    collectFreeVariablesInInstructions(fork.fallbacks(), namespaces, blockBound, freeVars, targets);
                }
            }
        }
    }

    private static void collectSorts(List<SortInstruction> sorts, Map<String, String> namespaces, Set<StructuredQName> boundVars, Set<StructuredQName> freeVars, GlobalVariableCallGraphHelper.CallTargets targets) {
        if (sorts == null) return;
        for (SortInstruction s : sorts) {
            Map<String, String> sortNs = mergeNamespaces(namespaces, s.inScopeNamespaces());
            collectFreeVariablesInXPath(s.selectAst(), sortNs, boundVars, freeVars, targets);
            collectAvt(s.orderTemplate(), s.order(), sortNs, boundVars, freeVars, targets);
            collectAvt(s.dataTypeTemplate(), s.dataType(), sortNs, boundVars, freeVars, targets);
            collectAvt(s.caseOrderTemplate(), s.caseOrder(), sortNs, boundVars, freeVars, targets);
            collectAvt(s.langTemplate(), s.lang(), sortNs, boundVars, freeVars, targets);
            collectAvt(s.collationTemplate(), s.collation(), sortNs, boundVars, freeVars, targets);
            collectAvt(s.stableTemplate(), s.stable(), sortNs, boundVars, freeVars, targets);
            collectFreeVariablesInInstructions(s.body(), sortNs, boundVars, freeVars, targets);
        }
    }

    private static void collectWithParams(List<WithParamInstruction> withParams, Map<String, String> namespaces, Set<StructuredQName> boundVars, Set<StructuredQName> freeVars, GlobalVariableCallGraphHelper.CallTargets targets) {
        if (withParams == null) return;
        for (WithParamInstruction wp : withParams) {
            collectFreeVariablesInXPath(wp.selectAst(), namespaces, boundVars, freeVars, targets);
            collectFreeVariablesInInstructions(wp.body(), namespaces, boundVars, freeVars, targets);
        }
    }

    private static void collectAvt(AttributeValueTemplate avt, Map<String, String> namespaces, Set<StructuredQName> boundVars, Set<StructuredQName> freeVars, GlobalVariableCallGraphHelper.CallTargets targets) {
        if (avt == null) return;
        for (AttributeValueTemplate.AvtPart part : avt.parts()) {
            if (part instanceof AttributeValueTemplate.ExpressionPart ep) {
                XPathNode ast = ep.ast();
                if (ast == null && ep.expr() != null && !ep.expr().isBlank()) {
                    ast = safeParse(ep.expr(), null, namespaces);
                }
                collectFreeVariablesInXPath(ast, namespaces, boundVars, freeVars, targets);
            }
        }
    }

    private static void collectAvt(AttributeValueTemplate avt, String rawFallback, Map<String, String> namespaces, Set<StructuredQName> boundVars, Set<StructuredQName> freeVars, GlobalVariableCallGraphHelper.CallTargets targets) {
        if (avt != null) {
            collectAvt(avt, namespaces, boundVars, freeVars, targets);
        } else {
            collectAvtString(rawFallback, namespaces, boundVars, freeVars, targets);
        }
    }

    private static void collectAvtString(String rawAvt, Map<String, String> namespaces, Set<StructuredQName> boundVars, Set<StructuredQName> freeVars, GlobalVariableCallGraphHelper.CallTargets targets) {
        if (rawAvt == null || !rawAvt.contains("{")) return;
        try {
            AttributeValueTemplate avt = AttributeValueTemplate.parse(rawAvt, null, namespaces);
            collectAvt(avt, namespaces, boundVars, freeVars, targets);
        } catch (Exception ignored) {
        }
    }

    static void collectFreeVariablesInXPath(
            XPathNode node,
            Map<String, String> namespaces,
            Set<StructuredQName> boundVars,
            Set<StructuredQName> freeVars
    ) {
        collectFreeVariablesInXPath(node, namespaces, boundVars, freeVars, null);
    }

    private static void collectFreeVariablesInXPath(
            XPathNode node,
            Map<String, String> namespaces,
            Set<StructuredQName> boundVars,
            Set<StructuredQName> freeVars,
            GlobalVariableCallGraphHelper.CallTargets targets
    ) {
        if (node == null) return;
        switch (node) {
            case ArgumentPlaceholder ignored -> {}
            case LiteralExpr ignored -> {}
            case ContextItemExpr ignored -> {}
            case EmptySequenceExpr ignored -> {}
            case WildcardExpr ignored -> {}
            case NamedFunctionRefExpr nfr -> {
                if (targets != null && nfr.functionName() != null) {
                    Map<String, String> nfrNs = mergeNamespaces(namespaces, nfr.inScopeNamespaces());
                    StructuredQName qn = toStructuredQName(nfr.functionName(), nfrNs);
                    targets.funcs.add(new GlobalVariableCallGraphHelper.FuncKey(qn.uri(), qn.localName(), nfr.arity()));
                }
            }
            case VariableRefExpr vr -> {
                StructuredQName qn = resolveVarRef(vr, namespaces);
                if (!boundVars.contains(qn)) {
                    freeVars.add(qn);
                }
            }
            case FunctionCallExpr fn -> {
                Map<String, String> fnNs = mergeNamespaces(namespaces, fn.inScopeNamespaces());
                if (targets != null) {
                    targets.funcs.add(resolveCallKey(fn, fn.arguments().size(), fnNs));
                }
                for (XPathNode arg : fn.arguments()) {
                    collectFreeVariablesInXPath(arg, fnNs, boundVars, freeVars, targets);
                }
            }
            case ArrowExpr ae -> {
                collectFreeVariablesInXPath(ae.target(), namespaces, boundVars, freeVars, targets);
                FunctionCallExpr fn = ae.functionCall();
                if (fn != null) {
                    Map<String, String> fnNs = mergeNamespaces(namespaces, fn.inScopeNamespaces());
                    if (targets != null) {
                        targets.funcs.add(resolveCallKey(fn, fn.arguments().size() + 1, fnNs));
                    }
                    for (XPathNode arg : fn.arguments()) {
                        collectFreeVariablesInXPath(arg, fnNs, boundVars, freeVars, targets);
                    }
                }
            }
            case ForExpr fe -> {
                Set<StructuredQName> childBound = new HashSet<>(boundVars);
                for (ForExpr.ForBinding b : fe.bindings()) {
                    collectFreeVariablesInXPath(b.inExpr(), namespaces, childBound, freeVars, targets);
                    StructuredQName bQn = b.varQName() != null ? b.varQName() : toStructuredQName(b.varName(), namespaces);
                    childBound.add(bQn);
                }
                collectFreeVariablesInXPath(fe.returnExpr(), namespaces, childBound, freeVars, targets);
            }
            case LetExpr le -> {
                Set<StructuredQName> childBound = new HashSet<>(boundVars);
                for (LetExpr.LetBinding b : le.bindings()) {
                    collectFreeVariablesInXPath(b.assignExpr(), namespaces, childBound, freeVars, targets);
                    StructuredQName bQn = b.varQName() != null ? b.varQName() : toStructuredQName(b.varName(), namespaces);
                    childBound.add(bQn);
                }
                collectFreeVariablesInXPath(le.returnExpr(), namespaces, childBound, freeVars, targets);
            }
            case QuantifiedExpr qe -> {
                Set<StructuredQName> childBound = new HashSet<>(boundVars);
                for (QuantifiedExpr.QuantBinding b : qe.bindings()) {
                    collectFreeVariablesInXPath(b.inExpr(), namespaces, childBound, freeVars, targets);
                    StructuredQName bQn = b.varQName() != null ? b.varQName() : toStructuredQName(b.varName(), namespaces);
                    childBound.add(bQn);
                }
                collectFreeVariablesInXPath(qe.satisfiesExpr(), namespaces, childBound, freeVars, targets);
            }
            case InlineFunctionExpr ife -> {
                Set<StructuredQName> childBound = new HashSet<>(boundVars);
                for (String param : ife.paramNames()) {
                    childBound.add(toStructuredQName(param, namespaces));
                }
                collectFreeVariablesInXPath(ife.body(), namespaces, childBound, freeVars, targets);
            }
            case BinaryExpr bin -> {
                collectFreeVariablesInXPath(bin.left(), namespaces, boundVars, freeVars, targets);
                collectFreeVariablesInXPath(bin.right(), namespaces, boundVars, freeVars, targets);
            }
            case UnaryExpr un ->
                    collectFreeVariablesInXPath(un.operand(), namespaces, boundVars, freeVars, targets);
            case IfExpr ife -> {
                collectFreeVariablesInXPath(ife.condition(), namespaces, boundVars, freeVars, targets);
                collectFreeVariablesInXPath(ife.thenExpr(), namespaces, boundVars, freeVars, targets);
                collectFreeVariablesInXPath(ife.elseExpr(), namespaces, boundVars, freeVars, targets);
            }
            case PathExpr pe -> {
                collectFreeVariablesInXPath(pe.initialExpr(), namespaces, boundVars, freeVars, targets);
                for (StepExpr step : pe.steps()) {
                    collectFreeVariablesInXPath(step, namespaces, boundVars, freeVars, targets);
                }
            }
            case StepExpr se -> {
                for (XPathNode pred : se.predicates()) {
                    collectFreeVariablesInXPath(pred, namespaces, boundVars, freeVars, targets);
                }
            }
            case FilterExpr fe -> {
                collectFreeVariablesInXPath(fe.expr(), namespaces, boundVars, freeVars, targets);
                for (XPathNode pred : fe.predicates()) {
                    collectFreeVariablesInXPath(pred, namespaces, boundVars, freeVars, targets);
                }
            }
            case DynamicFunctionCallExpr dfc -> {
                collectFreeVariablesInXPath(dfc.functionExpr(), namespaces, boundVars, freeVars, targets);
                for (XPathNode arg : dfc.arguments()) {
                    collectFreeVariablesInXPath(arg, namespaces, boundVars, freeVars, targets);
                }
            }
            case MapConstructorExpr mce -> {
                for (MapEntry entry : mce.entries()) {
                    collectFreeVariablesInXPath(entry.key(), namespaces, boundVars, freeVars, targets);
                    collectFreeVariablesInXPath(entry.value(), namespaces, boundVars, freeVars, targets);
                }
            }
            case ArrayConstructorExpr ace -> {
                for (XPathNode item : ace.items()) {
                    collectFreeVariablesInXPath(item, namespaces, boundVars, freeVars, targets);
                }
            }
            case SequenceConstructorExpr sce -> {
                for (XPathNode item : sce.items()) {
                    collectFreeVariablesInXPath(item, namespaces, boundVars, freeVars, targets);
                }
            }
            case SimpleMapExpr sme -> {
                collectFreeVariablesInXPath(sme.left(), namespaces, boundVars, freeVars, targets);
                collectFreeVariablesInXPath(sme.right(), namespaces, boundVars, freeVars, targets);
            }
            case CastExpr ce ->
                    collectFreeVariablesInXPath(ce.expr(), namespaces, boundVars, freeVars, targets);
            case CastableExpr ce ->
                    collectFreeVariablesInXPath(ce.expr(), namespaces, boundVars, freeVars, targets);
            case TreatExpr te ->
                    collectFreeVariablesInXPath(te.expr(), namespaces, boundVars, freeVars, targets);
            case InstanceOfExpr ioe ->
                    collectFreeVariablesInXPath(ioe.expr(), namespaces, boundVars, freeVars, targets);
            case LookupExpr lke -> {
                collectFreeVariablesInXPath(lke.target(), namespaces, boundVars, freeVars, targets);
                collectFreeVariablesInXPath(lke.keySpecifier(), namespaces, boundVars, freeVars, targets);
            }
        }
    }

    private static GlobalVariableCallGraphHelper.FuncKey resolveCallKey(FunctionCallExpr fn, int arity, Map<String, String> namespaces) {
        String uri = fn.namespaceUri();
        if ((uri == null || uri.isEmpty()) && fn.prefix() != null && !fn.prefix().isEmpty()) {
            uri = resolvePrefix(fn.prefix(), namespaces);
        }
        return new GlobalVariableCallGraphHelper.FuncKey(uri != null ? uri : "", fn.localName(), arity);
    }

    private static StructuredQName resolveVarRef(VariableRefExpr vr, Map<String, String> namespaces) {
        if (vr.qname() != null && !vr.qname().uri().isEmpty()) {
            return vr.qname();
        }
        String pfx = vr.prefix();
        String local = vr.localName();
        if (pfx != null && !pfx.isEmpty()) {
            String uri = resolvePrefix(pfx, namespaces);
            return StructuredQName.of(pfx, uri, local);
        }
        return StructuredQName.of("", "", local);
    }

    static StructuredQName toStructuredQName(String rawName, Map<String, String> namespaces) {
        if (rawName == null || rawName.isEmpty()) {
            return StructuredQName.of("", "", "");
        }
        String name = rawName.startsWith("$") ? rawName.substring(1).trim() : rawName.trim();
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close > 0) {
                return StructuredQName.of("", name.substring(2, close), name.substring(close + 1));
            }
        }
        if (name.startsWith("{")) {
            int close = name.indexOf('}');
            if (close > 0) {
                return StructuredQName.of("", name.substring(1, close), name.substring(close + 1));
            }
        }
        int colon = name.indexOf(':');
        if (colon > 0) {
            String prefix = name.substring(0, colon);
            String local = name.substring(colon + 1);
            String uri = resolvePrefix(prefix, namespaces);
            return StructuredQName.of(prefix, uri, local);
        }
        return StructuredQName.of("", "", name);
    }

    static String resolvePrefix(String prefix, Map<String, String> namespaces) {
        if (namespaces != null) {
            String uri = namespaces.get(prefix);
            if (uri != null) {
                return uri;
            }
        }
        return switch (prefix) {
            case "xml" -> "http://www.w3.org/XML/1998/namespace";
            case "xs", "xsd" -> "http://www.w3.org/2001/XMLSchema";
            case "fn" -> "http://www.w3.org/2005/xpath-functions";
            case "math" -> "http://www.w3.org/2005/xpath-functions/math";
            case "map" -> "http://www.w3.org/2005/xpath-functions/map";
            case "array" -> "http://www.w3.org/2005/xpath-functions/array";
            case "xsl" -> "http://www.w3.org/1999/XSL/Transform";
            default -> "";
        };
    }

    private static XPathNode safeParse(String expr, String defaultNamespace, Map<String, String> namespaces) {
        try {
            return XPathParser.parse(expr, defaultNamespace, namespaces);
        } catch (Exception ignored) {
            return null;
        }
    }
}
