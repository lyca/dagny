package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.error.StructuredQName;

import java.util.*;

/**
 * AST-based topological dependency sorter for global {@code <xsl:variable>} and {@code <xsl:param>} declarations.
 * Walks both {@code select} XPath ASTs and sequence constructor {@code body} instructions, resolving variable
 * references canonically via {@link StructuredQName} while respecting local lexical variable bindings.
 */
final class GlobalVariableDependencySorter {

    private GlobalVariableDependencySorter() {}

    static List<VariableInstruction> sort(List<VariableInstruction> vars, Map<String, String> stylesheetNamespaces) {
        return sort(vars, List.of(), stylesheetNamespaces);
    }

    static List<VariableInstruction> sort(List<VariableInstruction> vars, List<FunctionDefinition> functions, Map<String, String> stylesheetNamespaces) {
        if (vars == null || vars.size() <= 1) {
            return vars;
        }

        Map<FuncKey, Set<StructuredQName>> fnFreeVars = computeFunctionFreeVars(functions, stylesheetNamespaces);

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
            Set<FuncKey> calledFns = fnFreeVars.isEmpty() ? null : new LinkedHashSet<>();

            XPathNode selectAst = v.selectAst();
            if (selectAst == null && v.select() != null && !v.select().isBlank()) {
                selectAst = safeParse(v.select(), v.xpathDefaultNamespace(), varNs);
            }
            if (selectAst != null) {
                collectFreeVariablesInXPath(selectAst, varNs, Set.of(), freeVars, calledFns);
            }
            if (v.body() != null && !v.body().isEmpty()) {
                collectFreeVariablesInInstructions(v.body(), varNs, Set.of(), freeVars, calledFns);
            }
            if (calledFns != null) {
                for (FuncKey fk : calledFns) {
                    Set<StructuredQName> fnVars = fnFreeVars.get(fk);
                    if (fnVars != null) freeVars.addAll(fnVars);
                }
            }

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

    private record FuncKey(String uri, String local, int arity) {}

    private static Map<FuncKey, Set<StructuredQName>> computeFunctionFreeVars(
            List<FunctionDefinition> functions, Map<String, String> stylesheetNamespaces) {
        if (functions == null || functions.isEmpty()) {
            return Map.of();
        }
        Map<FuncKey, Set<StructuredQName>> fnFreeVars = new LinkedHashMap<>();
        Map<FuncKey, Set<FuncKey>> fnCalls = new LinkedHashMap<>();
        for (FunctionDefinition fn : functions) {
            FuncKey key = toFuncKey(fn, stylesheetNamespaces);
            Set<StructuredQName> bound = new HashSet<>();
            if (fn.params() != null) {
                for (ParamInstruction p : fn.params()) {
                    if (p.name() != null) {
                        bound.add(toStructuredQName(p.name(), stylesheetNamespaces));
                    }
                }
            }
            Set<StructuredQName> vars = fnFreeVars.computeIfAbsent(key, _ -> new LinkedHashSet<>());
            Set<FuncKey> calls = fnCalls.computeIfAbsent(key, _ -> new LinkedHashSet<>());
            collectFreeVariablesInInstructions(fn.body(), stylesheetNamespaces, bound, vars, calls);
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Map.Entry<FuncKey, Set<FuncKey>> entry : fnCalls.entrySet()) {
                Set<StructuredQName> callerVars = fnFreeVars.get(entry.getKey());
                for (FuncKey callee : entry.getValue()) {
                    Set<StructuredQName> calleeVars = fnFreeVars.get(callee);
                    if (calleeVars != null && callerVars.addAll(calleeVars)) {
                        changed = true;
                    }
                }
            }
        }
        return fnFreeVars;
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

    private static void collectFreeVariablesInInstructions(
            List<XsltInstruction> instructions,
            Map<String, String> namespaces,
            Set<StructuredQName> boundVars,
            Set<StructuredQName> freeVars,
            Set<FuncKey> calledFns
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
                    collectFreeVariablesInXPath(selAst, varNs, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(var.body(), varNs, blockBound, freeVars, calledFns);
                    if (var.name() != null) {
                        blockBound.add(toStructuredQName(var.name(), varNs));
                    }
                }
                case ParamInstruction p -> {
                    XPathNode selAst = p.selectAst();
                    if (selAst == null && p.select() != null && !p.select().isBlank()) {
                        selAst = safeParse(p.select(), null, namespaces);
                    }
                    collectFreeVariablesInXPath(selAst, namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(p.body(), namespaces, blockBound, freeVars, calledFns);
                    if (p.name() != null) {
                        blockBound.add(toStructuredQName(p.name(), namespaces));
                    }
                }
                case WithParamInstruction wp -> {
                    collectFreeVariablesInXPath(wp.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(wp.body(), namespaces, blockBound, freeVars, calledFns);
                }
                case ValueOfInstruction val -> {
                    collectFreeVariablesInXPath(val.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(val.body(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(val.separatorTemplate(), val.separator(), namespaces, blockBound, freeVars, calledFns);
                }
                case SequenceInstruction seq -> {
                    collectFreeVariablesInXPath(seq.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(seq.children(), namespaces, blockBound, freeVars, calledFns);
                }
                case CopyOfInstruction co ->
                        collectFreeVariablesInXPath(co.selectAst(), namespaces, blockBound, freeVars, calledFns);
                case CopyInstruction c -> {
                    collectFreeVariablesInXPath(c.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(c.children(), namespaces, blockBound, freeVars, calledFns);
                }
                case IfInstruction ifInst -> {
                    collectFreeVariablesInXPath(ifInst.testAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(ifInst.body(), namespaces, blockBound, freeVars, calledFns);
                }
                case ChooseInstruction ch -> {
                    if (ch.whenClauses() != null) {
                        for (ChooseInstruction.WhenClause wc : ch.whenClauses()) {
                            collectFreeVariablesInXPath(wc.testAst(), namespaces, blockBound, freeVars, calledFns);
                            collectFreeVariablesInInstructions(wc.body(), namespaces, blockBound, freeVars, calledFns);
                        }
                    }
                    collectFreeVariablesInInstructions(ch.otherwise(), namespaces, blockBound, freeVars, calledFns);
                }
                case ForEachInstruction fe -> {
                    collectFreeVariablesInXPath(fe.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectSorts(fe.sorts(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(fe.body(), namespaces, blockBound, freeVars, calledFns);
                }
                case ForEachGroupInstruction feg -> {
                    collectFreeVariablesInXPath(feg.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(feg.groupByAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(feg.groupAdjacentAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(feg.groupStartingWithAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(feg.groupEndingWithAst(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(feg.collationTemplate(), feg.collation(), namespaces, blockBound, freeVars, calledFns);
                    collectSorts(feg.sorts(), namespaces, blockBound, freeVars, calledFns);
                    Set<StructuredQName> bodyBound = new HashSet<>(blockBound);
                    if (feg.bindGroup() != null && !feg.bindGroup().isBlank()) {
                        bodyBound.add(toStructuredQName(feg.bindGroup(), namespaces));
                    }
                    if (feg.bindGroupingKey() != null && !feg.bindGroupingKey().isBlank()) {
                        bodyBound.add(toStructuredQName(feg.bindGroupingKey(), namespaces));
                    }
                    collectFreeVariablesInInstructions(feg.body(), namespaces, bodyBound, freeVars, calledFns);
                }
                case SortInstruction s -> {
                    Map<String, String> sortNs = mergeNamespaces(namespaces, s.inScopeNamespaces());
                    collectFreeVariablesInXPath(s.selectAst(), sortNs, blockBound, freeVars, calledFns);
                    collectAvt(s.orderTemplate(), s.order(), sortNs, blockBound, freeVars, calledFns);
                    collectAvt(s.dataTypeTemplate(), s.dataType(), sortNs, blockBound, freeVars, calledFns);
                    collectAvt(s.caseOrderTemplate(), s.caseOrder(), sortNs, blockBound, freeVars, calledFns);
                    collectAvt(s.langTemplate(), s.lang(), sortNs, blockBound, freeVars, calledFns);
                    collectAvt(s.collationTemplate(), s.collation(), sortNs, blockBound, freeVars, calledFns);
                    collectAvt(s.stableTemplate(), s.stable(), sortNs, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(s.body(), sortNs, blockBound, freeVars, calledFns);
                }
                case ApplyTemplatesInstruction apply -> {
                    collectFreeVariablesInXPath(apply.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectWithParams(apply.withParams(), namespaces, blockBound, freeVars, calledFns);
                    collectSorts(apply.sorts(), namespaces, blockBound, freeVars, calledFns);
                }
                case ApplyImportsInstruction ai ->
                        collectWithParams(ai.withParams(), namespaces, blockBound, freeVars, calledFns);
                case NextMatchInstruction nm -> {
                    collectWithParams(nm.withParams(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(nm.fallbacks(), namespaces, blockBound, freeVars, calledFns);
                }
                case CallTemplateInstruction ct ->
                        collectWithParams(ct.withParams(), namespaces, blockBound, freeVars, calledFns);
                case LiteralResultElement lre -> {
                    Map<String, String> lreNs = mergeNamespaces(namespaces, lre.inScopeNamespaces());
                    if (lre.attributes() != null) {
                        for (AttributeValueTemplate avt : lre.attributes().values()) {
                            collectAvt(avt, lreNs, blockBound, freeVars, calledFns);
                        }
                    }
                    collectFreeVariablesInInstructions(lre.children(), lreNs, blockBound, freeVars, calledFns);
                }
                case ElementInstruction el -> {
                    Map<String, String> elNs = mergeNamespaces(namespaces, el.inScopeNamespaces());
                    collectAvt(el.nameTemplate(), el.nameAvt(), elNs, blockBound, freeVars, calledFns);
                    collectAvt(el.namespaceTemplate(), el.namespaceAvt(), elNs, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(el.children(), elNs, blockBound, freeVars, calledFns);
                }
                case AttributeInstruction attr -> {
                    Map<String, String> attrNs = mergeNamespaces(namespaces, attr.inScopeNamespaces());
                    collectAvt(attr.nameTemplate(), attr.nameAvt(), attrNs, blockBound, freeVars, calledFns);
                    collectAvt(attr.namespaceTemplate(), attr.namespaceAvt(), attrNs, blockBound, freeVars, calledFns);
                    collectAvt(attr.separatorTemplate(), attr.separator(), attrNs, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(attr.selectAst(), attrNs, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(attr.children(), attrNs, blockBound, freeVars, calledFns);
                }
                case NamespaceInstruction ns -> {
                    collectAvt(ns.nameTemplate(), ns.nameAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(ns.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(ns.children(), namespaces, blockBound, freeVars, calledFns);
                }
                case CommentInstruction comm -> {
                    collectFreeVariablesInXPath(comm.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(comm.children(), namespaces, blockBound, freeVars, calledFns);
                }
                case ProcessingInstructionInstruction pi -> {
                    collectAvt(pi.nameTemplate(), pi.nameAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(pi.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(pi.children(), namespaces, blockBound, freeVars, calledFns);
                }
                case TextInstruction txt ->
                        collectAvt(txt.avt(), namespaces, blockBound, freeVars, calledFns);
                case LiteralText ignored -> {}
                case DocumentInstruction doc ->
                        collectFreeVariablesInInstructions(doc.children(), namespaces, blockBound, freeVars, calledFns);
                case MessageInstruction msg -> {
                    collectFreeVariablesInXPath(msg.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(msg.terminateTemplate(), msg.terminateAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(msg.errorCodeTemplate(), msg.errorCodeAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(msg.body(), namespaces, blockBound, freeVars, calledFns);
                }
                case TryCatchInstruction tc -> {
                    collectFreeVariablesInXPath(tc.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(tc.tryBody(), namespaces, blockBound, freeVars, calledFns);
                    if (tc.catchClauses() != null) {
                        for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                            collectFreeVariablesInXPath(cc.selectAst(), namespaces, blockBound, freeVars, calledFns);
                            collectFreeVariablesInInstructions(cc.body(), namespaces, blockBound, freeVars, calledFns);
                        }
                    }
                }
                case IterateInstruction iter -> {
                    collectFreeVariablesInXPath(iter.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    Set<StructuredQName> iterBound = new HashSet<>(blockBound);
                    if (iter.params() != null) {
                        for (ParamInstruction p : iter.params()) {
                            collectFreeVariablesInXPath(p.selectAst(), namespaces, iterBound, freeVars, calledFns);
                            collectFreeVariablesInInstructions(p.body(), namespaces, iterBound, freeVars, calledFns);
                            if (p.name() != null) {
                                iterBound.add(toStructuredQName(p.name(), namespaces));
                            }
                        }
                    }
                    collectFreeVariablesInInstructions(iter.body(), namespaces, iterBound, freeVars, calledFns);
                    if (iter.onCompletion() != null) {
                        collectFreeVariablesInXPath(iter.onCompletion().selectAst(), namespaces, iterBound, freeVars, calledFns);
                        collectFreeVariablesInInstructions(iter.onCompletion().body(), namespaces, iterBound, freeVars, calledFns);
                    }
                }
                case NextIterationInstruction ni ->
                        collectWithParams(ni.withParams(), namespaces, blockBound, freeVars, calledFns);
                case BreakInstruction brk -> {
                    collectFreeVariablesInXPath(brk.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(brk.body(), namespaces, blockBound, freeVars, calledFns);
                }
                case OnCompletionInstruction oc -> {
                    collectFreeVariablesInXPath(oc.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(oc.body(), namespaces, blockBound, freeVars, calledFns);
                }
                case EvaluateInstruction eval -> {
                    Map<String, String> evalNs = mergeNamespaces(namespaces, eval.staticNamespaces());
                    collectFreeVariablesInXPath(eval.xpathAst(), evalNs, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(eval.contextItemAst(), evalNs, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(eval.withParamsAst(), evalNs, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(eval.namespaceContextAst(), evalNs, blockBound, freeVars, calledFns);
                    collectWithParams(eval.withParams(), evalNs, blockBound, freeVars, calledFns);
                    collectAvt(eval.baseUriTemplate(), eval.baseUriAvt(), evalNs, blockBound, freeVars, calledFns);
                    collectAvt(eval.schemaAwareTemplate(), eval.schemaAwareAvt(), evalNs, blockBound, freeVars, calledFns);
                }
                case ResultDocumentInstruction rd -> {
                    Map<String, String> rdNs = mergeNamespaces(namespaces, rd.inScopeNamespaces());
                    collectAvt(rd.hrefTemplate(), rd.hrefAvt(), rdNs, blockBound, freeVars, calledFns);
                    if (rd.optionTemplates() != null) {
                        for (AttributeValueTemplate optAvt : rd.optionTemplates().values()) {
                            collectAvt(optAvt, rdNs, blockBound, freeVars, calledFns);
                        }
                    }
                    collectFreeVariablesInInstructions(rd.children(), rdNs, blockBound, freeVars, calledFns);
                }
                case FallbackInstruction fb ->
                        collectFreeVariablesInInstructions(fb.instructions(), namespaces, blockBound, freeVars, calledFns);
                case UnsupportedInstruction ignored -> {}
                case OnEmptyInstruction oe -> {
                    collectFreeVariablesInXPath(oe.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(oe.children(), namespaces, blockBound, freeVars, calledFns);
                }
                case OnNonEmptyInstruction one -> {
                    collectFreeVariablesInXPath(one.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(one.children(), namespaces, blockBound, freeVars, calledFns);
                }
                case ConditionalSequenceInstruction cs ->
                        collectFreeVariablesInInstructions(cs.instructions(), namespaces, blockBound, freeVars, calledFns);
                case WherePopulatedInstruction wp ->
                        collectFreeVariablesInInstructions(wp.children(), namespaces, blockBound, freeVars, calledFns);
                case AssertInstruction ai -> {
                    collectFreeVariablesInXPath(ai.testAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(ai.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(ai.errorCodeTemplate(), ai.errorCodeAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(ai.children(), namespaces, blockBound, freeVars, calledFns);
                }
                case NumberInstruction num -> {
                    collectFreeVariablesInXPath(num.valueAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(num.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(num.countAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(num.fromAst(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(num.formatTemplate(), num.formatAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(num.langTemplate(), num.langAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(num.letterValueTemplate(), num.letterValueAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(num.ordinalTemplate(), num.ordinalAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(num.startAtTemplate(), num.startAtAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(num.groupingSeparatorTemplate(), num.groupingSeparatorAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(num.groupingSizeTemplate(), num.groupingSizeAvt(), namespaces, blockBound, freeVars, calledFns);
                }
                case MapInstruction m ->
                        collectFreeVariablesInInstructions(m.children(), namespaces, blockBound, freeVars, calledFns);
                case MapEntryInstruction me -> {
                    collectFreeVariablesInXPath(me.keyAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInXPath(me.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(me.children(), namespaces, blockBound, freeVars, calledFns);
                }
                case AnalyzeStringInstruction asi -> {
                    collectFreeVariablesInXPath(asi.selectAst(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(asi.regexTemplate(), asi.regexAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectAvt(asi.flagsTemplate(), asi.flagsAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(asi.matchingSubstring(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(asi.nonMatchingSubstring(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(asi.fallbacks(), namespaces, blockBound, freeVars, calledFns);
                }
                case MergeInstruction mi -> {
                    if (mi.sources() != null) {
                        for (MergeSourceDefinition src : mi.sources()) {
                            collectFreeVariablesInXPath(src.forEachItemAst(), namespaces, blockBound, freeVars, calledFns);
                            collectFreeVariablesInXPath(src.forEachSourceAst(), namespaces, blockBound, freeVars, calledFns);
                            collectFreeVariablesInXPath(src.selectAst(), namespaces, blockBound, freeVars, calledFns);
                            if (src.mergeKeys() != null) {
                                for (MergeKeyDefinition mk : src.mergeKeys()) {
                                    collectFreeVariablesInXPath(mk.selectAst(), namespaces, blockBound, freeVars, calledFns);
                                    collectAvt(mk.langTemplate(), mk.lang(), namespaces, blockBound, freeVars, calledFns);
                                    collectAvt(mk.orderTemplate(), mk.order(), namespaces, blockBound, freeVars, calledFns);
                                    collectAvt(mk.collationTemplate(), mk.collation(), namespaces, blockBound, freeVars, calledFns);
                                    collectAvt(mk.dataTypeTemplate(), mk.dataType(), namespaces, blockBound, freeVars, calledFns);
                                    collectAvt(mk.caseOrderTemplate(), mk.caseOrder(), namespaces, blockBound, freeVars, calledFns);
                                    collectFreeVariablesInInstructions(mk.children(), namespaces, blockBound, freeVars, calledFns);
                                }
                            }
                        }
                    }
                    collectFreeVariablesInInstructions(mi.actionChildren(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(mi.fallbacks(), namespaces, blockBound, freeVars, calledFns);
                }
                case SourceDocumentInstruction sdi -> {
                    collectAvt(sdi.hrefTemplate(), sdi.hrefAvt(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(sdi.children(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(sdi.fallbacks(), namespaces, blockBound, freeVars, calledFns);
                }
                case ForkInstruction fork -> {
                    collectFreeVariablesInInstructions(fork.children(), namespaces, blockBound, freeVars, calledFns);
                    collectFreeVariablesInInstructions(fork.fallbacks(), namespaces, blockBound, freeVars, calledFns);
                }
            }
        }
    }

    private static void collectSorts(List<SortInstruction> sorts, Map<String, String> namespaces, Set<StructuredQName> boundVars, Set<StructuredQName> freeVars, Set<FuncKey> calledFns) {
        if (sorts == null) return;
        for (SortInstruction s : sorts) {
            Map<String, String> sortNs = mergeNamespaces(namespaces, s.inScopeNamespaces());
            collectFreeVariablesInXPath(s.selectAst(), sortNs, boundVars, freeVars, calledFns);
            collectAvt(s.orderTemplate(), s.order(), sortNs, boundVars, freeVars, calledFns);
            collectAvt(s.dataTypeTemplate(), s.dataType(), sortNs, boundVars, freeVars, calledFns);
            collectAvt(s.caseOrderTemplate(), s.caseOrder(), sortNs, boundVars, freeVars, calledFns);
            collectAvt(s.langTemplate(), s.lang(), sortNs, boundVars, freeVars, calledFns);
            collectAvt(s.collationTemplate(), s.collation(), sortNs, boundVars, freeVars, calledFns);
            collectAvt(s.stableTemplate(), s.stable(), sortNs, boundVars, freeVars, calledFns);
            collectFreeVariablesInInstructions(s.body(), sortNs, boundVars, freeVars, calledFns);
        }
    }

    private static void collectWithParams(List<WithParamInstruction> withParams, Map<String, String> namespaces, Set<StructuredQName> boundVars, Set<StructuredQName> freeVars, Set<FuncKey> calledFns) {
        if (withParams == null) return;
        for (WithParamInstruction wp : withParams) {
            collectFreeVariablesInXPath(wp.selectAst(), namespaces, boundVars, freeVars, calledFns);
            collectFreeVariablesInInstructions(wp.body(), namespaces, boundVars, freeVars, calledFns);
        }
    }

    private static void collectAvt(AttributeValueTemplate avt, Map<String, String> namespaces, Set<StructuredQName> boundVars, Set<StructuredQName> freeVars, Set<FuncKey> calledFns) {
        if (avt == null) return;
        for (AttributeValueTemplate.AvtPart part : avt.parts()) {
            if (part instanceof AttributeValueTemplate.ExpressionPart ep) {
                XPathNode ast = ep.ast();
                if (ast == null && ep.expr() != null && !ep.expr().isBlank()) {
                    ast = safeParse(ep.expr(), null, namespaces);
                }
                collectFreeVariablesInXPath(ast, namespaces, boundVars, freeVars, calledFns);
            }
        }
    }

    private static void collectAvt(AttributeValueTemplate avt, String rawFallback, Map<String, String> namespaces, Set<StructuredQName> boundVars, Set<StructuredQName> freeVars, Set<FuncKey> calledFns) {
        if (avt != null) {
            collectAvt(avt, namespaces, boundVars, freeVars, calledFns);
        } else {
            collectAvtString(rawFallback, namespaces, boundVars, freeVars, calledFns);
        }
    }

    private static void collectAvtString(String rawAvt, Map<String, String> namespaces, Set<StructuredQName> boundVars, Set<StructuredQName> freeVars, Set<FuncKey> calledFns) {
        if (rawAvt == null || !rawAvt.contains("{")) return;
        try {
            AttributeValueTemplate avt = AttributeValueTemplate.parse(rawAvt, null, namespaces);
            collectAvt(avt, namespaces, boundVars, freeVars, calledFns);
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
            Set<FuncKey> calledFns
    ) {
        if (node == null) return;
        switch (node) {
            case ArgumentPlaceholder ignored -> {}
            case LiteralExpr ignored -> {}
            case ContextItemExpr ignored -> {}
            case EmptySequenceExpr ignored -> {}
            case WildcardExpr ignored -> {}
            case NamedFunctionRefExpr nfr -> {
                if (calledFns != null && nfr.functionName() != null) {
                    Map<String, String> nfrNs = mergeNamespaces(namespaces, nfr.inScopeNamespaces());
                    StructuredQName qn = toStructuredQName(nfr.functionName(), nfrNs);
                    calledFns.add(new FuncKey(qn.uri(), qn.localName(), nfr.arity()));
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
                if (calledFns != null) {
                    calledFns.add(resolveCallKey(fn, fn.arguments().size(), fnNs));
                }
                for (XPathNode arg : fn.arguments()) {
                    collectFreeVariablesInXPath(arg, fnNs, boundVars, freeVars, calledFns);
                }
            }
            case ArrowExpr ae -> {
                collectFreeVariablesInXPath(ae.target(), namespaces, boundVars, freeVars, calledFns);
                FunctionCallExpr fn = ae.functionCall();
                if (fn != null) {
                    Map<String, String> fnNs = mergeNamespaces(namespaces, fn.inScopeNamespaces());
                    if (calledFns != null) {
                        calledFns.add(resolveCallKey(fn, fn.arguments().size() + 1, fnNs));
                    }
                    for (XPathNode arg : fn.arguments()) {
                        collectFreeVariablesInXPath(arg, fnNs, boundVars, freeVars, calledFns);
                    }
                }
            }
            case ForExpr fe -> {
                Set<StructuredQName> childBound = new HashSet<>(boundVars);
                for (ForExpr.ForBinding b : fe.bindings()) {
                    collectFreeVariablesInXPath(b.inExpr(), namespaces, childBound, freeVars, calledFns);
                    StructuredQName bQn = b.varQName() != null ? b.varQName() : toStructuredQName(b.varName(), namespaces);
                    childBound.add(bQn);
                }
                collectFreeVariablesInXPath(fe.returnExpr(), namespaces, childBound, freeVars, calledFns);
            }
            case LetExpr le -> {
                Set<StructuredQName> childBound = new HashSet<>(boundVars);
                for (LetExpr.LetBinding b : le.bindings()) {
                    collectFreeVariablesInXPath(b.assignExpr(), namespaces, childBound, freeVars, calledFns);
                    StructuredQName bQn = b.varQName() != null ? b.varQName() : toStructuredQName(b.varName(), namespaces);
                    childBound.add(bQn);
                }
                collectFreeVariablesInXPath(le.returnExpr(), namespaces, childBound, freeVars, calledFns);
            }
            case QuantifiedExpr qe -> {
                Set<StructuredQName> childBound = new HashSet<>(boundVars);
                for (QuantifiedExpr.QuantBinding b : qe.bindings()) {
                    collectFreeVariablesInXPath(b.inExpr(), namespaces, childBound, freeVars, calledFns);
                    StructuredQName bQn = b.varQName() != null ? b.varQName() : toStructuredQName(b.varName(), namespaces);
                    childBound.add(bQn);
                }
                collectFreeVariablesInXPath(qe.satisfiesExpr(), namespaces, childBound, freeVars, calledFns);
            }
            case InlineFunctionExpr ife -> {
                Set<StructuredQName> childBound = new HashSet<>(boundVars);
                for (String param : ife.paramNames()) {
                    childBound.add(toStructuredQName(param, namespaces));
                }
                collectFreeVariablesInXPath(ife.body(), namespaces, childBound, freeVars, calledFns);
            }
            case BinaryExpr bin -> {
                collectFreeVariablesInXPath(bin.left(), namespaces, boundVars, freeVars, calledFns);
                collectFreeVariablesInXPath(bin.right(), namespaces, boundVars, freeVars, calledFns);
            }
            case UnaryExpr un ->
                    collectFreeVariablesInXPath(un.operand(), namespaces, boundVars, freeVars, calledFns);
            case IfExpr ife -> {
                collectFreeVariablesInXPath(ife.condition(), namespaces, boundVars, freeVars, calledFns);
                collectFreeVariablesInXPath(ife.thenExpr(), namespaces, boundVars, freeVars, calledFns);
                collectFreeVariablesInXPath(ife.elseExpr(), namespaces, boundVars, freeVars, calledFns);
            }
            case PathExpr pe -> {
                collectFreeVariablesInXPath(pe.initialExpr(), namespaces, boundVars, freeVars, calledFns);
                for (StepExpr step : pe.steps()) {
                    collectFreeVariablesInXPath(step, namespaces, boundVars, freeVars, calledFns);
                }
            }
            case StepExpr se -> {
                for (XPathNode pred : se.predicates()) {
                    collectFreeVariablesInXPath(pred, namespaces, boundVars, freeVars, calledFns);
                }
            }
            case FilterExpr fe -> {
                collectFreeVariablesInXPath(fe.expr(), namespaces, boundVars, freeVars, calledFns);
                for (XPathNode pred : fe.predicates()) {
                    collectFreeVariablesInXPath(pred, namespaces, boundVars, freeVars, calledFns);
                }
            }
            case DynamicFunctionCallExpr dfc -> {
                collectFreeVariablesInXPath(dfc.functionExpr(), namespaces, boundVars, freeVars, calledFns);
                for (XPathNode arg : dfc.arguments()) {
                    collectFreeVariablesInXPath(arg, namespaces, boundVars, freeVars, calledFns);
                }
            }
            case MapConstructorExpr mce -> {
                for (MapEntry entry : mce.entries()) {
                    collectFreeVariablesInXPath(entry.key(), namespaces, boundVars, freeVars, calledFns);
                    collectFreeVariablesInXPath(entry.value(), namespaces, boundVars, freeVars, calledFns);
                }
            }
            case ArrayConstructorExpr ace -> {
                for (XPathNode item : ace.items()) {
                    collectFreeVariablesInXPath(item, namespaces, boundVars, freeVars, calledFns);
                }
            }
            case SequenceConstructorExpr sce -> {
                for (XPathNode item : sce.items()) {
                    collectFreeVariablesInXPath(item, namespaces, boundVars, freeVars, calledFns);
                }
            }
            case SimpleMapExpr sme -> {
                collectFreeVariablesInXPath(sme.left(), namespaces, boundVars, freeVars, calledFns);
                collectFreeVariablesInXPath(sme.right(), namespaces, boundVars, freeVars, calledFns);
            }
            case CastExpr ce ->
                    collectFreeVariablesInXPath(ce.expr(), namespaces, boundVars, freeVars, calledFns);
            case CastableExpr ce ->
                    collectFreeVariablesInXPath(ce.expr(), namespaces, boundVars, freeVars, calledFns);
            case TreatExpr te ->
                    collectFreeVariablesInXPath(te.expr(), namespaces, boundVars, freeVars, calledFns);
            case InstanceOfExpr ioe ->
                    collectFreeVariablesInXPath(ioe.expr(), namespaces, boundVars, freeVars, calledFns);
            case LookupExpr lke -> {
                collectFreeVariablesInXPath(lke.target(), namespaces, boundVars, freeVars, calledFns);
                collectFreeVariablesInXPath(lke.keySpecifier(), namespaces, boundVars, freeVars, calledFns);
            }
        }
    }

    private static FuncKey toFuncKey(FunctionDefinition fn, Map<String, String> ns) {
        StructuredQName qn = toStructuredQName(fn.name(), ns);
        String uri = (fn.namespaceUri() != null && !fn.namespaceUri().isEmpty()) ? fn.namespaceUri() : qn.uri();
        return new FuncKey(uri != null ? uri : "", qn.localName(), fn.arity());
    }

    private static FuncKey resolveCallKey(FunctionCallExpr fn, int arity, Map<String, String> namespaces) {
        String uri = fn.namespaceUri();
        if ((uri == null || uri.isEmpty()) && fn.prefix() != null && !fn.prefix().isEmpty()) {
            uri = resolvePrefix(fn.prefix(), namespaces);
        }
        return new FuncKey(uri != null ? uri : "", fn.localName(), arity);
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

    private static String resolvePrefix(String prefix, Map<String, String> namespaces) {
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
