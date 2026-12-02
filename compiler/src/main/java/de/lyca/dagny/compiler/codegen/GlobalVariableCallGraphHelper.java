// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StructuredQName;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Computes transitive global variable dependencies across user-defined functions,
 * named templates ({@code xsl:call-template}), and attribute sets ({@code use-attribute-sets}).
 */
final class GlobalVariableCallGraphHelper {

    record FuncKey(String uri, String local, int arity) {}

    static final class CallTargets {
        final Set<FuncKey> funcs = new LinkedHashSet<>();
        final Set<StructuredQName> templates = new LinkedHashSet<>();
        final Set<StructuredQName> attrSets = new LinkedHashSet<>();
    }

    static final class CallGraph {
        final Map<FuncKey, Set<StructuredQName>> fnFreeVars = new LinkedHashMap<>();
        final Map<StructuredQName, Set<StructuredQName>> tplFreeVars = new LinkedHashMap<>();
        final Map<StructuredQName, Set<StructuredQName>> attrSetFreeVars = new LinkedHashMap<>();
        private final Map<FuncKey, CallTargets> fnCalls = new LinkedHashMap<>();
        private final Map<StructuredQName, CallTargets> tplCalls = new LinkedHashMap<>();
        private final Map<StructuredQName, CallTargets> attrSetCalls = new LinkedHashMap<>();

        boolean isEmpty() {
            return fnFreeVars.isEmpty() && tplFreeVars.isEmpty() && attrSetFreeVars.isEmpty();
        }

        void expandTargets(CallTargets targets, Set<StructuredQName> outVars) {
            if (targets == null) return;
            for (FuncKey fk : targets.funcs) {
                Set<StructuredQName> vars = fnFreeVars.get(fk);
                if (vars != null) outVars.addAll(vars);
            }
            for (StructuredQName tn : targets.templates) {
                Set<StructuredQName> vars = tplFreeVars.get(tn);
                if (vars != null) outVars.addAll(vars);
            }
            for (StructuredQName asName : targets.attrSets) {
                Set<StructuredQName> vars = attrSetFreeVars.get(asName);
                if (vars != null) outVars.addAll(vars);
            }
        }
    }

    private GlobalVariableCallGraphHelper() {}

    static CallGraph buildCallGraph(
            List<FunctionDefinition> functions,
            List<TemplateRule> templates,
            List<AttributeSetDefinition> attributeSets,
            Map<String, String> stylesheetNamespaces
    ) {
        CallGraph graph = new CallGraph();

        if (functions != null) {
            for (FunctionDefinition fn : functions) {
                FuncKey key = toFuncKey(fn, stylesheetNamespaces);
                Set<StructuredQName> bound = new HashSet<>();
                if (fn.params() != null) {
                    for (ParamInstruction p : fn.params()) {
                        if (p.name() != null) {
                            bound.add(GlobalVariableDependencySorter.toStructuredQName(p.name(), stylesheetNamespaces));
                        }
                    }
                }
                Set<StructuredQName> vars = graph.fnFreeVars.computeIfAbsent(key, _ -> new LinkedHashSet<>());
                CallTargets calls = graph.fnCalls.computeIfAbsent(key, _ -> new CallTargets());
                GlobalVariableDependencySorter.collectFreeVariablesInInstructions(
                        fn.body(), stylesheetNamespaces, bound, vars, calls);
            }
        }

        if (templates != null) {
            Map<StructuredQName, TemplateRule> bestNamed = new LinkedHashMap<>();
            for (TemplateRule tpl : templates) {
                if (tpl.name() == null || tpl.name().isBlank()) continue;
                Map<String, String> tplNs = GlobalVariableDependencySorter.mergeNamespaces(
                        stylesheetNamespaces, tpl.inScopeNamespaces());
                StructuredQName qn = GlobalVariableDependencySorter.toStructuredQName(tpl.name(), tplNs);
                TemplateRule prev = bestNamed.get(qn);
                if (prev == null || tpl.importPrecedence() > prev.importPrecedence()
                        || (tpl.importPrecedence() == prev.importPrecedence()
                        && !"private".equals(tpl.visibility()) && "private".equals(prev.visibility()))) {
                    bestNamed.put(qn, tpl);
                }
            }
            for (Map.Entry<StructuredQName, TemplateRule> entry : bestNamed.entrySet()) {
                TemplateRule tpl = entry.getValue();
                Map<String, String> tplNs = GlobalVariableDependencySorter.mergeNamespaces(
                        stylesheetNamespaces, tpl.inScopeNamespaces());
                Set<StructuredQName> vars = graph.tplFreeVars.computeIfAbsent(entry.getKey(), _ -> new LinkedHashSet<>());
                CallTargets calls = graph.tplCalls.computeIfAbsent(entry.getKey(), _ -> new CallTargets());
                GlobalVariableDependencySorter.collectFreeVariablesInInstructions(
                        tpl.body(), tplNs, Set.of(), vars, calls);
            }
        }

        if (attributeSets != null) {
            for (AttributeSetDefinition asd : attributeSets) {
                if (asd.name() == null || asd.name().isBlank()) continue;
                StructuredQName qn = GlobalVariableDependencySorter.toStructuredQName(asd.name(), stylesheetNamespaces);
                Set<StructuredQName> vars = graph.attrSetFreeVars.computeIfAbsent(qn, _ -> new LinkedHashSet<>());
                CallTargets calls = graph.attrSetCalls.computeIfAbsent(qn, _ -> new CallTargets());
                addAttributeSetRefs(asd.useAttributeSets(), stylesheetNamespaces, calls);
                if (asd.attributes() != null) {
                    List<XsltInstruction> attrInsts = new ArrayList<>(asd.attributes());
                    GlobalVariableDependencySorter.collectFreeVariablesInInstructions(
                            attrInsts, stylesheetNamespaces, Set.of(), vars, calls);
                }
            }
        }

        boolean changed = true;
        while (changed) {
            changed = false;
            changed |= propagate(graph.fnFreeVars, graph.fnCalls, graph);
            changed |= propagate(graph.tplFreeVars, graph.tplCalls, graph);
            changed |= propagate(graph.attrSetFreeVars, graph.attrSetCalls, graph);
        }
        return graph;
    }

    private static <K> boolean propagate(Map<K, Set<StructuredQName>> freeVars, Map<K, CallTargets> callMap, CallGraph graph) {
        boolean changed = false;
        for (Map.Entry<K, CallTargets> entry : callMap.entrySet()) {
            Set<StructuredQName> callerVars = freeVars.get(entry.getKey());
            if (callerVars == null) continue;
            int before = callerVars.size();
            graph.expandTargets(entry.getValue(), callerVars);
            if (callerVars.size() > before) {
                changed = true;
            }
        }
        return changed;
    }

    static void addAttributeSetRefs(List<String> attrSetNames, Map<String, String> namespaces, CallTargets targets) {
        if (targets == null || attrSetNames == null || attrSetNames.isEmpty()) return;
        for (String name : attrSetNames) {
            if (name != null && !name.isBlank()) {
                targets.attrSets.add(GlobalVariableDependencySorter.toStructuredQName(name, namespaces));
            }
        }
    }

    static FuncKey toFuncKey(FunctionDefinition fn, Map<String, String> ns) {
        StructuredQName qn = GlobalVariableDependencySorter.toStructuredQName(fn.name(), ns);
        String uri = (fn.namespaceUri() != null && !fn.namespaceUri().isEmpty()) ? fn.namespaceUri() : qn.uri();
        return new FuncKey(uri != null ? uri : "", qn.localName(), fn.arity());
    }
}
