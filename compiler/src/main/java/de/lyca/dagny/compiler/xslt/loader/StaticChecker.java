package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.compiler.xpath.analyzer.StaticNameResolver;
import de.lyca.dagny.compiler.xpath.analyzer.StaticTypeInferencer;
import de.lyca.dagny.compiler.xpath.analyzer.StaticVariableScope;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.*;

public final class StaticChecker {

    public void validateDeclaredModes(boolean isDeclaredModesRequired, String defaultMode, Set<String> declaredModeNames) {
        if (isDeclaredModesRequired && defaultMode != null && !"#default".equals(defaultMode)) {
            if (!declaredModeNames.contains(defaultMode)) {
                throw new XsltStaticError("XTSE3085", "Default mode '" + defaultMode + "' is not declared in an xsl:mode declaration");
            }
        }
    }

    public void validateUseAccumulators(List<RawModeDeclaration> allRawModes, Set<String> declaredAccumulators, List<AccumulatorDefinition> accumulators) {
        for (RawModeDeclaration rmd : allRawModes) {
            if (rmd.useAccumulators() != null && !rmd.useAccumulators().isEmpty()) {
                String[] tokens = rmd.useAccumulators().split("\\s+");
                for (String token : tokens) {
                    if (token.isEmpty() || "#all".equals(token) || "#none".equals(token)) {
                        continue;
                    }
                    String qnameKey;
                    if (token.startsWith("Q{")) {
                        qnameKey = token;
                    } else if (token.contains(":")) {
                        String p = token.substring(0, token.indexOf(':'));
                        String l = token.substring(token.indexOf(':') + 1);
                        String u = rmd.inScopeNamespaces() != null ? rmd.inScopeNamespaces().get(p) : null;
                        if (u == null) {
                            throw new XsltStaticError("XTSE0280", "Undeclared prefix in use-accumulators: " + p);
                        }
                        qnameKey = "Q{" + u + "}" + l;
                    } else {
                        qnameKey = token;
                    }
                    if (!declaredAccumulators.contains(qnameKey) && !declaredAccumulators.contains(token)) {
                        boolean found = false;
                        for (AccumulatorDefinition acc : accumulators) {
                            if (acc.name().equals(token) || acc.qnameKey().equals(qnameKey)) {
                                found = true;
                                break;
                            }
                        }
                        if (!found) {
                            throw new XsltStaticError("XTSE0130", "Accumulator '" + token + "' in use-accumulators is not declared in the package");
                        }
                    }
                }
            }
        }
    }

    public void validateDuplicateAccumulators(List<AccumulatorDefinition> accumulators) {
        Map<String, List<AccumulatorDefinition>> accsByKey = new HashMap<>();
        for (AccumulatorDefinition ad : accumulators) {
            accsByKey.computeIfAbsent(ad.qnameKey(), k -> new ArrayList<>()).add(ad);
        }
        for (List<AccumulatorDefinition> group : accsByKey.values()) {
            if (group.size() > 1) {
                int maxPrec = group.stream().mapToInt(AccumulatorDefinition::importPrecedence).max().orElse(0);
                long countAtMax = group.stream().filter(ad -> ad.importPrecedence() == maxPrec).count();
                if (countAtMax > 1) {
                    throw new XsltStaticError("XTSE3350", "Duplicate xsl:accumulator declaration: " + group.get(0).name());
                }
            }
        }
    }

    public void validateNoCircularCharacterMaps(List<CharacterMapDefinition> maps) {
        if (maps == null || maps.isEmpty()) return;
        Map<String, List<String>> adj = new HashMap<>();
        for (CharacterMapDefinition cmd : maps) {
            adj.putIfAbsent(cmd.name(), new ArrayList<>());
            if (cmd.useCharacterMaps() != null) {
                adj.get(cmd.name()).addAll(cmd.useCharacterMaps());
            }
        }
        Set<String> visited = new HashSet<>();
        Set<String> recStack = new HashSet<>();
        for (String name : adj.keySet()) {
            if (hasCircularCharMap(name, adj, visited, recStack)) {
                throw new XsltStaticError("XTSE1600", "Circular character-map reference detected involving " + name);
            }
        }
    }

    private boolean hasCircularCharMap(String current, Map<String, List<String>> adj, Set<String> visited, Set<String> recStack) {
        if (recStack.contains(current)) return true;
        if (visited.contains(current)) return false;
        visited.add(current);
        recStack.add(current);
        List<String> neighbors = adj.get(current);
        if (neighbors != null) {
            for (String neighbor : neighbors) {
                if (hasCircularCharMap(neighbor, adj, visited, recStack)) return true;
            }
        }
        recStack.remove(current);
        return false;
    }

    public void validateDuplicateCharacterMaps(List<CharacterMapDefinition> maps) {
        if (maps == null || maps.size() <= 1) return;
        Map<String, List<CharacterMapDefinition>> byName = new HashMap<>();
        for (CharacterMapDefinition cmd : maps) {
            byName.computeIfAbsent(cmd.name(), k -> new ArrayList<>()).add(cmd);
        }
        for (List<CharacterMapDefinition> group : byName.values()) {
            if (group.size() > 1) {
                int maxPrec = group.stream().mapToInt(CharacterMapDefinition::importPrecedence).max().orElse(0);
                long countAtMax = group.stream().filter(m -> m.importPrecedence() == maxPrec).count();
                if (countAtMax > 1) {
                    throw new XsltStaticError("XTSE1580", "Duplicate xsl:character-map declaration with same import precedence: " + group.get(0).name());
                }
            }
        }
    }

    public void validateCharacterMapReferences(List<CharacterMapDefinition> maps, List<OutputDefinition> outputs) {
        if ((maps == null || maps.isEmpty()) && (outputs == null || outputs.isEmpty())) return;
        Set<String> declared = new HashSet<>();
        if (maps != null) {
            for (CharacterMapDefinition cmd : maps) {
                declared.add(cmd.name());
                if (cmd.name().contains("}")) {
                    declared.add(cmd.name().substring(cmd.name().indexOf('}') + 1));
                } else if (cmd.name().contains(":")) {
                    declared.add(cmd.name().substring(cmd.name().indexOf(':') + 1));
                }
            }
            for (CharacterMapDefinition cmd : maps) {
                if (cmd.useCharacterMaps() != null) {
                    for (String use : cmd.useCharacterMaps()) {
                        if (!isCharMapDeclared(use, declared)) {
                            throw new XsltStaticError("XTSE1590", "Unresolved character-map reference in xsl:character-map: " + use);
                        }
                    }
                }
            }
        }
        if (outputs != null) {
            for (OutputDefinition outDef : outputs) {
                if (outDef.useCharacterMaps() != null) {
                    for (String use : outDef.useCharacterMaps()) {
                        if (!isCharMapDeclared(use, declared)) {
                            throw new XsltStaticError("XTSE1590", "Unresolved character-map reference in xsl:output: " + use);
                        }
                    }
                }
            }
        }
    }

    private boolean isCharMapDeclared(String use, Set<String> declared) {
        if (declared.contains(use)) return true;
        String local = use.contains("}") ? use.substring(use.indexOf('}') + 1) : (use.contains(":") ? use.substring(use.indexOf(':') + 1) : use);
        return declared.contains(local);
    }

    public void validateOutputDeclarations(List<OutputDefinition> outputs) {
        if (outputs == null || outputs.isEmpty()) return;
        Map<String, List<OutputDefinition>> grouped = new HashMap<>();
        for (OutputDefinition out : outputs) {
            String key = out.name() != null ? out.name() : "";
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(out);
        }
        for (List<OutputDefinition> list : grouped.values()) {
            validateOutputConflict(list);
        }
    }

    private void validateOutputConflict(List<OutputDefinition> list) {
        if (list.size() < 2) return;
        List<java.util.function.Function<OutputDefinition, String>> getters = List.of(
                OutputDefinition::method, OutputDefinition::byteOrderMark, OutputDefinition::doctypePublic,
                OutputDefinition::doctypeSystem, OutputDefinition::encoding, OutputDefinition::indent,
                OutputDefinition::mediaType, OutputDefinition::omitXmlDeclaration, OutputDefinition::standalone,
                OutputDefinition::version, OutputDefinition::escapeUriAttributes, OutputDefinition::includeContentType,
                OutputDefinition::htmlVersion, OutputDefinition::allowDuplicateNames, OutputDefinition::undeclarePrefixes,
                OutputDefinition::normalizationForm, OutputDefinition::itemSeparator
        );
        for (var getter : getters) {
            int maxPrec = -1;
            for (OutputDefinition d : list) {
                if (getter.apply(d) != null && d.importPrecedence() > maxPrec) {
                    maxPrec = d.importPrecedence();
                }
            }
            if (maxPrec >= 0) {
                String val = null;
                for (OutputDefinition d : list) {
                    if (d.importPrecedence() == maxPrec) {
                        String v = getter.apply(d);
                        if (v != null) {
                            if (val == null) {
                                val = v;
                            } else if (!val.equals(v)) {
                                throw new XsltStaticError("XTSE1560", "Conflicting values for attribute in xsl:output at same import precedence: '" + val + "' vs '" + v + "'");
                            }
                        }
                    }
                }
            }
        }
    }

    public void validateWhitespaceRules(List<WhitespaceRule> rules) {
        for (int i = 0; i < rules.size(); i++) {
            WhitespaceRule r1 = rules.get(i);
            for (int j = i + 1; j < rules.size(); j++) {
                WhitespaceRule r2 = rules.get(j);
                if (r1.importPrecedence() == r2.importPrecedence()
                        && r1.strip() != r2.strip()
                        && java.util.Objects.equals(r1.namespaceUri(), r2.namespaceUri())
                        && java.util.Objects.equals(r1.localName(), r2.localName())) {
                    throw new XsltStaticError("XTSE0270", "Conflicting xsl:strip-space and xsl:preserve-space declarations for "
                            + (r1.localName() == null ? "*" : r1.localName()) + " at import precedence " + r1.importPrecedence());
                }
            }
        }
    }

    public void validateAttributeSetReferences(List<AttributeSetDefinition> attributeSets, List<TemplateRule> templates, List<FunctionDefinition> functions, List<VariableInstruction> variables) {
        if (attributeSets == null) return;
        Set<String> defined = new HashSet<>();
        for (AttributeSetDefinition asd : attributeSets) {
            defined.add(asd.name());
            if (asd.name().contains("}")) {
                defined.add(asd.name().substring(asd.name().indexOf('}') + 1));
            } else if (asd.name().contains(":")) {
                defined.add(asd.name().substring(asd.name().indexOf(':') + 1));
            }
        }
        for (AttributeSetDefinition asd : attributeSets) {
            for (String use : asd.useAttributeSets()) {
                if (!isAttributeSetDefined(use, defined)) {
                    throw new XsltStaticError("XTSE0710", "Attribute set not found: " + use);
                }
            }
        }
        for (TemplateRule tr : templates) {
            validateInstructionsAttributeSets(tr.body(), defined);
        }
        for (FunctionDefinition fd : functions) {
            validateInstructionsAttributeSets(fd.body(), defined);
        }
        for (VariableInstruction vi : variables) {
            validateInstructionsAttributeSets(vi.body(), defined);
        }
    }

    private boolean isAttributeSetDefined(String use, Set<String> defined) {
        if (defined.contains(use)) return true;
        String local = use.contains("}") ? use.substring(use.indexOf('}') + 1) : (use.contains(":") ? use.substring(use.indexOf(':') + 1) : use);
        return defined.contains(local);
    }

    private void validateInstructionsAttributeSets(List<XsltInstruction> insts, Set<String> defined) {
        if (insts == null) return;
        for (XsltInstruction inst : insts) {
            if (inst instanceof ElementInstruction el) {
                if (el.useAttributeSets() != null) {
                    for (String use : el.useAttributeSets()) {
                        if (!isAttributeSetDefined(use, defined)) {
                            throw new XsltStaticError("XTSE0710", "Attribute set not found: " + use);
                        }
                    }
                }
                validateInstructionsAttributeSets(el.children(), defined);
            } else if (inst instanceof LiteralResultElement lre) {
                if (lre.useAttributeSets() != null) {
                    for (String use : lre.useAttributeSets()) {
                        if (!isAttributeSetDefined(use, defined)) {
                            throw new XsltStaticError("XTSE0710", "Attribute set not found: " + use);
                        }
                    }
                }
                validateInstructionsAttributeSets(lre.children(), defined);
            } else if (inst instanceof CopyInstruction cp) {
                if (cp.useAttributeSets() != null) {
                    for (String use : cp.useAttributeSets()) {
                        if (!isAttributeSetDefined(use, defined)) {
                            throw new XsltStaticError("XTSE0710", "Attribute set not found: " + use);
                        }
                    }
                }
                validateInstructionsAttributeSets(cp.children(), defined);
            } else if (inst instanceof IfInstruction ifInst) {
                validateInstructionsAttributeSets(ifInst.body(), defined);
            } else if (inst instanceof ChooseInstruction chooseInst) {
                for (ChooseInstruction.WhenClause wc : chooseInst.whenClauses()) {
                    validateInstructionsAttributeSets(wc.body(), defined);
                }
                validateInstructionsAttributeSets(chooseInst.otherwise(), defined);
            } else if (inst instanceof ForEachInstruction fe) {
                validateInstructionsAttributeSets(fe.body(), defined);
            } else if (inst instanceof ForEachGroupInstruction feg) {
                validateInstructionsAttributeSets(feg.body(), defined);
            } else if (inst instanceof IterateInstruction iter) {
                validateInstructionsAttributeSets(iter.body(), defined);
                if (iter.onCompletion() != null) validateInstructionsAttributeSets(iter.onCompletion().body(), defined);
            } else if (inst instanceof TryCatchInstruction tc) {
                validateInstructionsAttributeSets(tc.tryBody(), defined);
                for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                    validateInstructionsAttributeSets(cc.body(), defined);
                }
            }
        }
    }

    public void validateNoCircularAttributeSets(List<AttributeSetDefinition> attributeSets) {
        Map<String, List<String>> graph = new HashMap<>();
        for (AttributeSetDefinition def : attributeSets) {
            graph.computeIfAbsent(def.name(), k -> new ArrayList<>()).addAll(def.useAttributeSets());
        }

        Set<String> visited = new HashSet<>();
        Set<String> stack = new HashSet<>();

        for (String node : graph.keySet()) {
            if (hasCycle(node, graph, visited, stack)) {
                throw new XsltStaticError("XTDE0640", "XTSE0720: Circular reference in xsl:attribute-set: " + node);
            }
        }
    }

    private boolean hasCycle(String node, Map<String, List<String>> graph, Set<String> visited, Set<String> stack) {
        if (stack.contains(node)) return true;
        if (visited.contains(node)) return false;

        visited.add(node);
        stack.add(node);

        List<String> neighbors = graph.get(node);
        if (neighbors != null) {
            for (String neighbor : neighbors) {
                if (hasCycle(neighbor, graph, visited, stack)) {
                    return true;
                }
            }
        }

        stack.remove(node);
        return false;
    }


    public void validateCallTemplates(List<TemplateRule> templates, List<FunctionDefinition> functions, boolean isPackage) {
        Map<String, TemplateRule> namedTemplates = new HashMap<>();
        Map<String, TemplateRule> allTemplates = new HashMap<>();
        for (TemplateRule tr : templates) {
            if (tr.name() != null) {
                allTemplates.putIfAbsent(tr.name(), tr);
                if ("hidden".equals(tr.visibility())) {
                    continue;
                }
                TemplateRule prev = namedTemplates.get(tr.name());
                if (prev != null && prev.importPrecedence() == tr.importPrecedence()) {
                    if ("private".equals(prev.visibility()) && !"private".equals(tr.visibility())) {
                        namedTemplates.put(tr.name(), tr);
                        continue;
                    }
                    if (!"private".equals(prev.visibility()) && "private".equals(tr.visibility())) {
                        continue;
                    }
                    if ("private".equals(prev.visibility()) && "private".equals(tr.visibility())) {
                        continue;
                    }
                    String errCode = isPackage ? "XTSE3050" : "XTSE0660";
                    throw new XsltStaticError(errCode, "Duplicate named template '" + tr.name() + "' with the same import precedence");
                }
                if (prev == null || tr.importPrecedence() > prev.importPrecedence()) {
                    namedTemplates.put(tr.name(), tr);
                }
            }
        }

        for (TemplateRule tr : templates) {
            boolean isTopLevelRule = tr.declaringStylesheet() == null;
            validateCallTemplatesInInstructions(tr.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, tr.backwardsCompatible());
        }
        if (functions != null) {
            for (FunctionDefinition fn : functions) {
                boolean isTopLevelFn = fn.declaringStylesheet() == null;
                validateCallTemplatesInInstructions(fn.body(), namedTemplates, allTemplates, isPackage, isTopLevelFn, false);
            }
        }
    }

    private void validateCallTemplatesInInstructions(List<XsltInstruction> instructions, Map<String, TemplateRule> namedTemplates, Map<String, TemplateRule> allTemplates, boolean isPackage, boolean isTopLevelRule, boolean backwardsCompatible) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof CallTemplateInstruction call) {
                TemplateRule target = namedTemplates.get(call.name());
                if (target == null) {
                    target = allTemplates.get(call.name());
                }
                if (target == null) {
                    throw new XsltStaticError("XTSE0650", "Named template '" + call.name() + "' does not exist");
                }
                if (isTopLevelRule && "abstract".equals(target.visibility()) && (target.body() == null || target.body().isEmpty())) {
                    throw new XsltStaticError("XTSE3080", "Cannot call abstract template from top-level package: " + call.name());
                }
                Map<String, ParamInstruction> declaredNonTunnelParams = new HashMap<>();
                for (XsltInstruction child : target.body()) {
                    if (child instanceof ParamInstruction p && !p.tunnel()) {
                        declaredNonTunnelParams.put(p.name(), p);
                        if (p.name().contains(":")) {
                            declaredNonTunnelParams.put(p.name().substring(p.name().indexOf(':') + 1), p);
                        } else if (p.name().startsWith("Q{") && p.name().contains("}")) {
                            declaredNonTunnelParams.put(p.name().substring(p.name().indexOf('}') + 1), p);
                        }
                    }
                }
                if (call.withParams() != null) {
                    for (WithParamInstruction wp : call.withParams()) {
                        if (!wp.tunnel()) {
                            ParamInstruction targetParam = declaredNonTunnelParams.get(wp.name());
                            if (targetParam == null && wp.name() != null) {
                                if (wp.name().contains(":")) {
                                    targetParam = declaredNonTunnelParams.get(wp.name().substring(wp.name().indexOf(':') + 1));
                                } else if (wp.name().startsWith("Q{") && wp.name().contains("}")) {
                                    targetParam = declaredNonTunnelParams.get(wp.name().substring(wp.name().indexOf('}') + 1));
                                }
                            }
                            if (targetParam == null) {
                                if (backwardsCompatible || target.backwardsCompatible()) {
                                    continue;
                                }
                                throw new XsltStaticError("XTSE0680", "xsl:call-template to '" + call.name() + "' passes non-tunnel parameter '" + wp.name() + "' which is not declared by the target template");
                            }
                            if (targetParam.asType() != null && wp.selectAst() != null) {
                                Sequence staticVal = LoaderUtils.inferStaticSequence(wp.selectAst());
                                if (staticVal != null) {
                                    if (staticVal.isEmpty()) {
                                        if (!targetParam.asType().allowsEmpty()) {
                                            throw new XsltTypeError("XTTE0590",
                                                    "Static value () of with-param $" + wp.name() + " does not match declared type " + targetParam.asType());
                                        }
                                    } else if (!targetParam.asType().matches(staticVal)) {
                                        try {
                                            TypeValidator.validateAndCoerce(wp.name(), staticVal, targetParam.asType().toString(), "XTTE0590");
                                        } catch (Exception e) {
                                            throw new XsltTypeError("XTTE0590",
                                                    "Static value (" + staticVal + ") of with-param $" + wp.name() + " does not match declared type " + targetParam.asType());
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                for (XsltInstruction child : target.body()) {
                    if (child instanceof ParamInstruction p && !p.tunnel() && p.required()) {
                        boolean supplied = false;
                        if (call.withParams() != null) {
                            for (WithParamInstruction wp : call.withParams()) {
                                if (!wp.tunnel()) {
                                    String wpName = wp.name();
                                    String pName = p.name();
                                    if (wpName.equals(pName)) {
                                        supplied = true;
                                        break;
                                    }
                                    String wpLocal = wpName.contains(":") ? wpName.substring(wpName.indexOf(':') + 1) : (wpName.startsWith("Q{") && wpName.contains("}") ? wpName.substring(wpName.indexOf('}') + 1) : wpName);
                                    String pLocal = pName.contains(":") ? pName.substring(pName.indexOf(':') + 1) : (pName.startsWith("Q{") && pName.contains("}") ? pName.substring(pName.indexOf('}') + 1) : pName);
                                    if (wpLocal.equals(pLocal)) {
                                        supplied = true;
                                        break;
                                    }
                                }
                            }
                        }
                        if (!supplied) {
                            throw new XsltStaticError("XTSE0690", "xsl:call-template to '" + call.name() + "' does not supply required parameter '" + p.name() + "'");
                        }
                    }
                }
            }
            recurseCallTemplatesInInstruction(inst, namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        }
    }

    private void recurseCallTemplatesInInstruction(XsltInstruction inst, Map<String, TemplateRule> namedTemplates, Map<String, TemplateRule> allTemplates, boolean isPackage, boolean isTopLevelRule, boolean backwardsCompatible) {
        if (inst instanceof SequenceInstruction seq) {
            validateCallTemplatesInInstructions(seq.children(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof IfInstruction ifInst) {
            validateCallTemplatesInInstructions(ifInst.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof ChooseInstruction choose) {
            for (ChooseInstruction.WhenClause wc : choose.whenClauses()) {
                validateCallTemplatesInInstructions(wc.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            }
            if (choose.otherwise() != null) {
                validateCallTemplatesInInstructions(choose.otherwise(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            }
        } else if (inst instanceof ForEachInstruction fe) {
            validateCallTemplatesInInstructions(fe.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof ForEachGroupInstruction feg) {
            validateCallTemplatesInInstructions(feg.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof IterateInstruction iter) {
            validateCallTemplatesInInstructions(iter.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            if (iter.onCompletion() != null) {
                validateCallTemplatesInInstructions(iter.onCompletion().body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            }
        } else if (inst instanceof TryCatchInstruction tc) {
            validateCallTemplatesInInstructions(tc.tryBody(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                validateCallTemplatesInInstructions(cc.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            }
        } else if (inst instanceof LiteralResultElement lre) {
            boolean bc = lre.backwardsCompatible() != null ? lre.backwardsCompatible() : backwardsCompatible;
            validateCallTemplatesInInstructions(lre.children(), namedTemplates, allTemplates, isPackage, isTopLevelRule, bc);
        } else if (inst instanceof ElementInstruction elem) {
            validateCallTemplatesInInstructions(elem.children(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof VariableInstruction var) {
            validateCallTemplatesInInstructions(var.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof ParamInstruction param) {
            validateCallTemplatesInInstructions(param.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof WithParamInstruction wp) {
            validateCallTemplatesInInstructions(wp.body(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof FallbackInstruction fb) {
            validateCallTemplatesInInstructions(fb.instructions(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        } else if (inst instanceof ForkInstruction fork) {
            validateCallTemplatesInInstructions(fork.children(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
            validateCallTemplatesInInstructions(fork.fallbacks(), namedTemplates, allTemplates, isPackage, isTopLevelRule, backwardsCompatible);
        }
    }


    private static boolean containsUnquotedBrace(String s) {
        if (s == null) return false;
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inSingle) {
                if (c == '\'') inSingle = false;
            } else if (inDouble) {
                if (c == '"') inDouble = false;
            } else if (c == '\'') {
                inSingle = true;
            } else if (c == '"') {
                inDouble = true;
            } else if (c == '{') {
                if (i > 0 && s.charAt(i - 1) == 'Q') {
                    int close = s.indexOf('}', i);
                    if (close != -1) {
                        i = close;
                        continue;
                    }
                }
                return true;
            } else if (c == '}') {
                return true;
            }
        }
        return false;
    }

    public static void validatePatternStaticWhole(String match, boolean isXslt30, Object unused) {
        validatePatternStaticWhole(match, isXslt30);
    }

    public static void validatePatternStaticWhole(String match, boolean isXslt30) {
        String uncommented = XPathParser.stripComments(match);
        if (containsUnquotedBrace(uncommented)) {
            throw new XsltStaticError("XTSE0340", "Unquoted curly brace in match pattern: " + match);
        }
        String trimmed = uncommented.trim();
        if (trimmed.startsWith("/[") || trimmed.matches("^/\\s*\\[.*")) {
            throw new XsltStaticError("XTSE0340", "/ followed by predicate is not allowed in match patterns: " + match);
        }
        if (trimmed.startsWith("/key(") || trimmed.matches("^/\\s*key\\s*\\(.*")
                || trimmed.startsWith("/id(") || trimmed.matches("^/\\s*id\\s*\\(.*")
                || trimmed.startsWith("/doc(") || trimmed.matches("^/\\s*doc\\s*\\(.*")
                || trimmed.startsWith("/element-with-id(") || trimmed.matches("^/\\s*element-with-id\\s*\\(.*")) {
            throw new XsltStaticError("XTSE0340", "/ followed by function is not allowed in match patterns: " + match);
        }
        String outsidePreds = stripPredicates(trimmed);
        if (outsidePreds.equals("/..") || outsidePreds.startsWith("/../") || outsidePreds.contains("/..") || outsidePreds.contains("..") || outsidePreds.contains("parent::")) {
            throw new XsltStaticError("XTSE0340", "Parent axis '..' is not allowed in match patterns: " + match);
        }
        if (trimmed.matches("^\\(\\s*\\.\\[.*\\)\\s*$")) {
            throw new XsltStaticError("XTSE0340", "Predicate pattern cannot be parenthesized: " + match);
        }
        if (trimmed.contains("|") || trimmed.contains("union")) {
            List<String> branches = LoaderUtils.splitUnionPatterns(match);
            if (branches.size() > 1) {
                for (String b : branches) {
                    String bt = b.trim();
                    if (bt.startsWith(".[") || bt.matches("^\\.\\s*\\[.*")) {
                        throw new XsltStaticError("XTSE0340", "Predicate pattern cannot be combined with union operator: " + match);
                    }
                }
            }
        }
    }

    private static String stripPredicates(String s) {
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\'' && !inDoubleQuote) {
                inSingleQuote = !inSingleQuote;
                if (depth == 0) sb.append('\'');
                continue;
            } else if (ch == '"' && !inSingleQuote) {
                inDoubleQuote = !inDoubleQuote;
                if (depth == 0) sb.append('"');
                continue;
            } else if (!inSingleQuote && !inDoubleQuote) {
                if (ch == '[') { depth++; continue; }
                else if (ch == ']') { depth--; continue; }
            }
            if (depth == 0) {
                if (inSingleQuote || inDoubleQuote) {
                    sb.append(' ');
                } else {
                    sb.append(ch);
                }
            }
        }
        return sb.toString();
    }

    public static void validateMatchPatternAst(XPathNode patternAst, Object unused) {
        validateMatchPatternAst(patternAst);
    }

    public static void validateMatchPatternAst(XPathNode patternAst) {
        validateMatchPatternAst(patternAst, true);
    }

    public static void validateMatchPatternAst(XPathNode patternAst, boolean isXslt30) {
        if (patternAst == null) return;
        if (patternAst instanceof LiteralExpr || patternAst instanceof UnaryExpr
                || patternAst instanceof IfExpr || patternAst instanceof ForExpr || patternAst instanceof LetExpr
                || patternAst instanceof QuantifiedExpr || patternAst instanceof MapConstructorExpr
                || patternAst instanceof ArrayConstructorExpr || patternAst instanceof SequenceConstructorExpr) {
            throw new XsltStaticError("XTSE0340", "Invalid expression in match pattern: " + patternAst);
        }
        if (patternAst instanceof SimpleMapExpr map) {
            validateMatchPatternAst(map.left(), isXslt30);
            validateMatchPatternAst(map.right(), isXslt30);
            return;
        }
        if (patternAst instanceof BinaryExpr bin) {
            boolean allowed = bin.op() == BinaryOp.UNION || (isXslt30 && (bin.op() == BinaryOp.INTERSECT || bin.op() == BinaryOp.EXCEPT));
            if (!allowed) {
                throw new XsltStaticError("XTSE0340", "Operator " + bin.op() + " is not permitted in match pattern: " + patternAst);
            }
            validateMatchPatternAst(bin.left(), isXslt30);
            validateMatchPatternAst(bin.right(), isXslt30);
            return;
        }
        if (patternAst instanceof PathExpr path) {
            if (path.initialExpr() != null) {
                validateMatchPatternAst(path.initialExpr(), isXslt30);
            }
            for (StepExpr step : path.steps()) {
                Axis axis = step.axis();
                if (axis == Axis.PARENT || axis == Axis.ANCESTOR || axis == Axis.ANCESTOR_OR_SELF
                        || axis == Axis.FOLLOWING || axis == Axis.FOLLOWING_SIBLING
                        || axis == Axis.PRECEDING || axis == Axis.PRECEDING_SIBLING) {
                    throw new XsltStaticError("XTSE0340", "Axis " + axis + " is not permitted in match pattern: " + patternAst);
                }
            }
        }
        if (patternAst instanceof StepExpr step) {
            Axis axis = step.axis();
            if (axis == Axis.PARENT || axis == Axis.ANCESTOR || axis == Axis.ANCESTOR_OR_SELF
                    || axis == Axis.FOLLOWING || axis == Axis.FOLLOWING_SIBLING
                    || axis == Axis.PRECEDING || axis == Axis.PRECEDING_SIBLING) {
                throw new XsltStaticError("XTSE0340", "Axis " + axis + " is not permitted in match pattern: " + patternAst);
            }
        }
        FunctionCallExpr fnCall = null;
        if (patternAst instanceof FunctionCallExpr fn) {
            fnCall = fn;
        } else if (patternAst instanceof PathExpr path && path.initialExpr() instanceof FunctionCallExpr fn) {
            fnCall = fn;
        }
        if (fnCall != null) {
            String name = fnCall.localName();
            if (!Set.of("doc", "id", "element-with-id", "key", "root").contains(name)) {
                throw new XsltStaticError("XTSE0340", "Function " + name + "() is not permitted at the start of a pattern");
            }
            if ("key".equals(name) && fnCall.arguments().size() >= 2) {
                XPathNode arg2 = fnCall.arguments().get(1);
                if (!(arg2 instanceof LiteralExpr || arg2 instanceof VariableRefExpr)) {
                    throw new XsltStaticError("XTSE0340", "Second argument of key() in match pattern must be a literal or variable reference: " + patternAst);
                }
            }
            if ("id".equals(name) && !fnCall.arguments().isEmpty()) {
                XPathNode arg1 = fnCall.arguments().get(0);
                if (!(arg1 instanceof LiteralExpr || arg1 instanceof VariableRefExpr)) {
                    throw new XsltStaticError("XTSE0340", "First argument of id() in match pattern must be a literal or variable reference: " + patternAst);
                }
            }
        }
    }

    private static void checkPatternFunctions(XPathNode node, Set<String> visibleFunctions) {
        if (node == null) return;
        if (node instanceof FunctionCallExpr fn) {
            String p = fn.prefix();
            if (p != null && !p.isEmpty()) {
                if (!Set.of("fn", "xs", "math", "map", "array").contains(p)) {
                    String local = fn.localName();
                    String qname = p + ":" + local;
                    boolean found = false;
                    for (String vf : visibleFunctions) {
                        String vLocal = vf.contains("}") ? vf.substring(vf.indexOf("}") + 1) : vf;
                        if (vLocal.contains("#")) {
                            vLocal = vLocal.substring(0, vLocal.indexOf("#"));
                        }
                        if (vLocal.equals(local) || vf.equals(qname) || vf.startsWith(qname + "#")) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        throw new XsltStaticError("XPST0017", "Unknown function in pattern predicate: " + qname);
                    }
                }
            }
            for (XPathNode arg : fn.arguments()) checkPatternFunctions(arg, visibleFunctions);
            return;
        }
        if (node instanceof StepExpr step) {
            for (XPathNode pred : step.predicates()) checkPatternFunctions(pred, visibleFunctions);
            return;
        }
        if (node instanceof FilterExpr filter) {
            checkPatternFunctions(filter.expr(), visibleFunctions);
            for (XPathNode pred : filter.predicates()) checkPatternFunctions(pred, visibleFunctions);
            return;
        }
        if (node instanceof PathExpr path) {
            if (path.initialExpr() != null) checkPatternFunctions(path.initialExpr(), visibleFunctions);
            for (StepExpr s : path.steps()) checkPatternFunctions(s, visibleFunctions);
            return;
        }
        if (node instanceof BinaryExpr bin) {
            checkPatternFunctions(bin.left(), visibleFunctions);
            checkPatternFunctions(bin.right(), visibleFunctions);
            return;
        }
        if (node instanceof UnaryExpr un) {
            checkPatternFunctions(un.operand(), visibleFunctions);
            return;
        }
    }

    public void validatePatternVariables(List<TemplateRule> templates, List<KeyDefinition> keys, List<AccumulatorDefinition> accumulators, List<VariableInstruction> globalVariables, Set<String> visibleFunctions) {
        StaticVariableScope globalScope = new StaticVariableScope();
        if (globalVariables != null) {
            for (VariableInstruction vi : globalVariables) {
                globalScope.declareVariable(vi.name());
            }
        }
        StaticNameResolver.FunctionChecker fnChecker = StaticNameResolver.fromVisibleFunctions(visibleFunctions);
        if (globalVariables != null) {
            for (VariableInstruction vi : globalVariables) {
                if (vi.selectAst() != null) {
                    checkVariableSelfReference(vi.selectAst(), vi.name(), Set.of());
                }
                checkVariableSelfReferenceInInstructions(vi.body(), vi.name());
            }
        }
        Set<String> declaredGlobalNames = new HashSet<>();
        if (globalVariables != null) {
            for (VariableInstruction vi : globalVariables) {
                declaredGlobalNames.add(vi.name());
                int colon = vi.name().indexOf(":");
                if (colon > 0) {
                    declaredGlobalNames.add(vi.name().substring(colon + 1));
                }
            }
        }
        if (templates != null) {
            for (TemplateRule tr : templates) {
                if (tr.patternAst() != null) {
                    checkPatternVariables(tr.patternAst(), declaredGlobalNames, Set.of());
                    StaticContext staticCtx = new StaticContext(tr.baseUri(), tr.defaultCollation(), tr.xpathDefaultNamespace(), null, tr.inScopeNamespaces(), tr.backwardsCompatible());
                    StaticNameResolver resolver = new StaticNameResolver(staticCtx, FunctionRegistry.standard(), fnChecker);
                    XPathNode resolved = resolver.resolve(tr.patternAst(), globalScope);
                    StaticTypeInferencer.inferTypes(resolved);
                }
            }
        }
        if (keys != null) {
            for (KeyDefinition key : keys) {
                if (key.matchAst() != null) {
                    checkPatternVariables(key.matchAst(), declaredGlobalNames, Set.of());
                    StaticNameResolver resolver = new StaticNameResolver(StaticContext.empty(), FunctionRegistry.standard(), fnChecker);
                    XPathNode resolved = resolver.resolve(key.matchAst(), globalScope);
                    StaticTypeInferencer.inferTypes(resolved);
                }
            }
        }
        if (accumulators != null) {
            for (AccumulatorDefinition acc : accumulators) {
                for (AccumulatorRule rule : acc.rules()) {
                    if (rule.matchAst() != null) {
                        checkPatternVariables(rule.matchAst(), declaredGlobalNames, Set.of());
                        StaticNameResolver resolver = new StaticNameResolver(StaticContext.empty(), FunctionRegistry.standard(), fnChecker);
                        XPathNode resolved = resolver.resolve(rule.matchAst(), globalScope);
                        StaticTypeInferencer.inferTypes(resolved);
                    }
                }
            }
        }
    }

    public void validatePatternVariables(List<TemplateRule> templates, List<KeyDefinition> keys, List<VariableInstruction> globalVariables, Set<String> visibleFunctions) {
        validatePatternVariables(templates, keys, null, globalVariables, visibleFunctions);
    }


    public void checkNoPrivateInInstructions(
            List<XsltInstruction> instructions,
            Map<String, String> nsMap,
            Set<String> localTemplates,
            Set<String> localFunctions,
            Set<String> localVariables,
            Set<String> localAttributeSets,
            ParseContext context) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof CallTemplateInstruction ct) {
                int colon = ct.name() != null ? ct.name().indexOf(':') : -1;
                String uri = (colon > 0 && nsMap != null) ? nsMap.get(ct.name().substring(0, colon)) : null;
                String local = colon > 0 ? ct.name().substring(colon + 1) : ct.name();
                String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : null;
                boolean isLocalTpl = localTemplates.contains(ct.name()) || (eq != null && localTemplates.contains(eq)) || (uri == null && localTemplates.contains(local));
                if (!isLocalTpl) {
                    if ((eq != null && context.usedPackagePrivateTemplates().contains(eq)) ||
                        context.usedPackagePrivateTemplates().contains(ct.name()) ||
                        (uri == null && context.usedPackagePrivateTemplates().contains(local))) {
                        throw new XsltStaticError("XTSE0650", "Cannot call private template of used package: " + ct.name());
                    }
                }
                if (ct.withParams() != null) {
                    for (WithParamInstruction wp : ct.withParams()) {
                        checkNoPrivateInXPath(wp.selectAst(), nsMap, localFunctions, localVariables, context);
                    }
                }
            } else if (inst instanceof ValueOfInstruction val) {
                checkNoPrivateInXPath(val.selectAst(), nsMap, localFunctions, localVariables, context);
            } else if (inst instanceof SequenceInstruction seq) {
                checkNoPrivateInXPath(seq.selectAst(), nsMap, localFunctions, localVariables, context);
            } else if (inst instanceof VariableInstruction var) {
                checkNoPrivateInXPath(var.selectAst(), nsMap, localFunctions, localVariables, context);
                checkNoPrivateInInstructions(var.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof IfInstruction ifi) {
                checkNoPrivateInXPath(ifi.testAst(), nsMap, localFunctions, localVariables, context);
                checkNoPrivateInInstructions(ifi.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof ChooseInstruction ch) {
                for (var wc : ch.whenClauses()) {
                    checkNoPrivateInXPath(wc.testAst(), nsMap, localFunctions, localVariables, context);
                    checkNoPrivateInInstructions(wc.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
                }
                checkNoPrivateInInstructions(ch.otherwise(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof ForEachInstruction fe) {
                checkNoPrivateInXPath(fe.selectAst(), nsMap, localFunctions, localVariables, context);
                checkNoPrivateInInstructions(fe.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof ElementInstruction el) {
                if (el.useAttributeSets() != null) {
                    for (String use : el.useAttributeSets()) {
                        int colon = use.indexOf(':');
                        String uri = (colon > 0 && nsMap != null) ? nsMap.get(use.substring(0, colon)) : null;
                        String local = colon > 0 ? use.substring(colon + 1) : use;
                        String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : null;
                        boolean isLocalAs = localAttributeSets.contains(use) || (eq != null && localAttributeSets.contains(eq)) || (uri == null && localAttributeSets.contains(local));
                        if (!isLocalAs) {
                            if ((eq != null && context.usedPackagePrivateAttributeSets().contains(eq)) ||
                                context.usedPackagePrivateAttributeSets().contains(use) ||
                                (uri == null && context.usedPackagePrivateAttributeSets().contains(local))) {
                                throw new XsltStaticError("XTSE0710", "Cannot use private attribute-set of used package: " + use);
                            }
                        }
                    }
                }
                checkNoPrivateInInstructions(el.children(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof LiteralResultElement lre) {
                if (lre.useAttributeSets() != null) {
                    for (String use : lre.useAttributeSets()) {
                        int colon = use.indexOf(':');
                        String uri = (colon > 0 && nsMap != null) ? nsMap.get(use.substring(0, colon)) : null;
                        String local = colon > 0 ? use.substring(colon + 1) : use;
                        String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : null;
                        boolean isLocalAs = localAttributeSets.contains(use) || (eq != null && localAttributeSets.contains(eq)) || (uri == null && localAttributeSets.contains(local));
                        if (!isLocalAs) {
                            if ((eq != null && context.usedPackagePrivateAttributeSets().contains(eq)) ||
                                context.usedPackagePrivateAttributeSets().contains(use) ||
                                (uri == null && context.usedPackagePrivateAttributeSets().contains(local))) {
                                throw new XsltStaticError("XTSE0710", "Cannot use private attribute-set of used package: " + use);
                            }
                        }
                    }
                }
                checkNoPrivateInInstructions(lre.children(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            } else if (inst instanceof CopyInstruction cp) {
                if (cp.useAttributeSets() != null) {
                    for (String use : cp.useAttributeSets()) {
                        int colon = use.indexOf(':');
                        String uri = (colon > 0 && nsMap != null) ? nsMap.get(use.substring(0, colon)) : null;
                        String local = colon > 0 ? use.substring(colon + 1) : use;
                        String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : null;
                        boolean isLocalAs = localAttributeSets.contains(use) || (eq != null && localAttributeSets.contains(eq)) || (uri == null && localAttributeSets.contains(local));
                        if (!isLocalAs) {
                            if ((eq != null && context.usedPackagePrivateAttributeSets().contains(eq)) ||
                                context.usedPackagePrivateAttributeSets().contains(use) ||
                                (uri == null && context.usedPackagePrivateAttributeSets().contains(local))) {
                                throw new XsltStaticError("XTSE0710", "Cannot use private attribute-set of used package: " + use);
                            }
                        }
                    }
                }
                checkNoPrivateInInstructions(cp.children(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets, context);
            }
        }
    }

    private void checkNoPrivateInXPath(
            XPathNode node,
            Map<String, String> nsMap,
            Set<String> localFunctions,
            Set<String> localVariables,
            ParseContext context) {
        if (node == null) return;
        if (node instanceof FunctionCallExpr fn) {
            String uri = (fn.prefix() != null && !fn.prefix().isEmpty() && nsMap != null) ? nsMap.get(fn.prefix()) : null;
            int arity = fn.arguments().size();
            String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + fn.localName() + "#" + arity : null;
            boolean isLocalFn = (eq != null && localFunctions.contains(eq)) || (uri == null && localFunctions.contains(fn.localName() + "#" + arity));
            if (!isLocalFn) {
                if (eq != null && context.usedPackagePrivateFunctions().contains(eq)) {
                    throw new XsltStaticError("XPST0017", "Cannot call private function of used package: " + fn.prefix() + ":" + fn.localName() + "#" + arity);
                }
                if (uri == null && context.usedPackagePrivateFunctions().contains(fn.localName() + "#" + arity)) {
                    throw new XsltStaticError("XPST0017", "Cannot call private function of used package: " + fn.localName() + "#" + arity);
                }
            }
            for (XPathNode arg : fn.arguments()) {
                checkNoPrivateInXPath(arg, nsMap, localFunctions, localVariables, context);
            }
            return;
        }
        if (node instanceof NamedFunctionRefExpr nfr) {
            String fName = nfr.functionName();
            int arity = nfr.arity();
            int colon = fName.indexOf(':');
            String uri = (colon > 0 && nsMap != null) ? nsMap.get(fName.substring(0, colon)) : null;
            String local = colon > 0 ? fName.substring(colon + 1) : fName;
            String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local + "#" + arity : null;
            if (eq != null && context.usedPackagePrivateFunctions().contains(eq)) {
                throw new XsltStaticError("XPST0017", "Cannot reference private function of used package: " + fName + "#" + arity);
            }
            if (uri == null && context.usedPackagePrivateFunctions().contains(local + "#" + arity)) {
                throw new XsltStaticError("XPST0017", "Cannot reference private function of used package: " + local + "#" + arity);
            }
            return;
        }
        if (node instanceof VariableRefExpr vr) {
            String uri = vr.namespaceUri();
            if (uri == null && vr.prefix() != null && !vr.prefix().isEmpty() && nsMap != null) {
                uri = nsMap.get(vr.prefix());
            }
            String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + vr.localName() : null;
            boolean isLocalVar = (eq != null && localVariables.contains(eq)) || (uri == null && localVariables.contains(vr.localName()));
            if (!isLocalVar) {
                if (eq != null && context.usedPackagePrivateVariables().contains(eq)) {
                    throw new StaticError(StaticError.XPST0008, vr.location(), "Cannot reference private variable of used package: " + vr.localName());
                }
                if (uri == null && context.usedPackagePrivateVariables().contains(vr.localName())) {
                    throw new StaticError(StaticError.XPST0008, vr.location(), "Cannot reference private variable of used package: " + vr.localName());
                }
            }
            return;
        }
        if (node instanceof BinaryExpr bin) {
            checkNoPrivateInXPath(bin.left(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(bin.right(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof UnaryExpr un) {
            checkNoPrivateInXPath(un.operand(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof IfExpr ife) {
            checkNoPrivateInXPath(ife.condition(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(ife.thenExpr(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(ife.elseExpr(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof FilterExpr fe) {
            checkNoPrivateInXPath(fe.expr(), nsMap, localFunctions, localVariables, context);
            for (XPathNode p : fe.predicates()) checkNoPrivateInXPath(p, nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof PathExpr pe) {
            if (pe.initialExpr() != null) checkNoPrivateInXPath(pe.initialExpr(), nsMap, localFunctions, localVariables, context);
            for (StepExpr s : pe.steps()) {
                for (XPathNode p : s.predicates()) checkNoPrivateInXPath(p, nsMap, localFunctions, localVariables, context);
            }
            return;
        }
        if (node instanceof ForExpr fe) {
            for (ForExpr.ForBinding b : fe.bindings()) checkNoPrivateInXPath(b.inExpr(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(fe.returnExpr(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof LetExpr le) {
            for (LetExpr.LetBinding b : le.bindings()) checkNoPrivateInXPath(b.assignExpr(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(le.returnExpr(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof QuantifiedExpr qe) {
            for (QuantifiedExpr.QuantBinding b : qe.bindings()) checkNoPrivateInXPath(b.inExpr(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(qe.satisfiesExpr(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof SequenceConstructorExpr sce) {
            for (XPathNode item : sce.items()) checkNoPrivateInXPath(item, nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof ArrayConstructorExpr ace) {
            for (XPathNode item : ace.items()) checkNoPrivateInXPath(item, nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof MapConstructorExpr mce) {
            for (var entry : mce.entries()) {
                checkNoPrivateInXPath(entry.key(), nsMap, localFunctions, localVariables, context);
                checkNoPrivateInXPath(entry.value(), nsMap, localFunctions, localVariables, context);
            }
            return;
        }
        if (node instanceof SimpleMapExpr sme) {
            checkNoPrivateInXPath(sme.left(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(sme.right(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof ArrowExpr ae) {
            checkNoPrivateInXPath(ae.target(), nsMap, localFunctions, localVariables, context);
            checkNoPrivateInXPath(ae.functionCall(), nsMap, localFunctions, localVariables, context);
            return;
        }
        if (node instanceof DynamicFunctionCallExpr dfc) {
            checkNoPrivateInXPath(dfc.functionExpr(), nsMap, localFunctions, localVariables, context);
            for (XPathNode arg : dfc.arguments()) checkNoPrivateInXPath(arg, nsMap, localFunctions, localVariables, context);
            return;
        }
    }

    public static void checkPatternFunctionsOnly(XPathNode node) {
        checkPatternVariables(node, Set.of(), Set.of(), false);
    }

    public static void checkPatternVariables(XPathNode node, Set<String> declaredGlobals, Set<String> localScope) {
        checkPatternVariables(node, declaredGlobals, localScope, true);
    }

    private static void checkPatternVariables(XPathNode node, Set<String> declaredGlobals, Set<String> localScope, boolean checkVariableRefs) {
        if (node == null) return;
        if (node instanceof VariableRefExpr varRef) {
            if (!checkVariableRefs) return;
            String name = varRef.name();
            String local = varRef.localName();
            if (!localScope.contains(name) && !localScope.contains(local) &&
                !declaredGlobals.contains(name) && !declaredGlobals.contains(local)) {
                throw new StaticError(StaticError.XPST0008, varRef.location(), "Variable $" + name + " used in pattern is not declared as a global variable");
            }
            return;
        }
        if (node instanceof ForExpr forExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (ForExpr.ForBinding b : forExpr.bindings()) {
                checkPatternVariables(b.inExpr(), declaredGlobals, currentScope, checkVariableRefs);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkPatternVariables(forExpr.returnExpr(), declaredGlobals, currentScope, checkVariableRefs);
            return;
        }
        if (node instanceof LetExpr letExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (LetExpr.LetBinding b : letExpr.bindings()) {
                checkPatternVariables(b.assignExpr(), declaredGlobals, currentScope, checkVariableRefs);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkPatternVariables(letExpr.returnExpr(), declaredGlobals, currentScope, checkVariableRefs);
            return;
        }
        if (node instanceof QuantifiedExpr quantExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (QuantifiedExpr.QuantBinding b : quantExpr.bindings()) {
                checkPatternVariables(b.inExpr(), declaredGlobals, currentScope, checkVariableRefs);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkPatternVariables(quantExpr.satisfiesExpr(), declaredGlobals, currentScope, checkVariableRefs);
            return;
        }
        if (node instanceof BinaryExpr bin) {
            checkPatternVariables(bin.left(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(bin.right(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof UnaryExpr unary) {
            checkPatternVariables(unary.operand(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof FilterExpr filter) {
            checkPatternVariables(filter.expr(), declaredGlobals, localScope, checkVariableRefs);
            for (XPathNode p : filter.predicates()) {
                checkPatternVariables(p, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof StepExpr step) {
            for (XPathNode p : step.predicates()) {
                checkPatternVariables(p, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof PathExpr path) {
            if (path.initialExpr() != null) {
                checkPatternVariables(path.initialExpr(), declaredGlobals, localScope, checkVariableRefs);
            }
            for (StepExpr s : path.steps()) {
                checkPatternVariables(s, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof FunctionCallExpr fn) {
            String fname = fn.localName();
            if ("current-merge-group".equals(fname)) {
                throw new XsltStaticError("XTSE3470", "current-merge-group() cannot be used within a pattern");
            }
            if ("current-merge-key".equals(fname)) {
                throw new XsltStaticError("XTSE3500", "current-merge-key() cannot be used within a pattern");
            }
            if ("current-group".equals(fname)) {
                throw new XsltStaticError("XTSE1060", "current-group() cannot be used within a pattern");
            }
            if ("current-grouping-key".equals(fname)) {
                throw new XsltStaticError("XTSE1070", "current-grouping-key() cannot be used within a pattern");
            }
            for (XPathNode arg : fn.arguments()) {
                checkPatternVariables(arg, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof IfExpr ifExpr) {
            checkPatternVariables(ifExpr.condition(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(ifExpr.thenExpr(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(ifExpr.elseExpr(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof SequenceConstructorExpr seq) {
            for (XPathNode itm : seq.items()) {
                checkPatternVariables(itm, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof CastExpr c) {
            checkPatternVariables(c.expr(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof CastableExpr c) {
            checkPatternVariables(c.expr(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof TreatExpr t) {
            checkPatternVariables(t.expr(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof InstanceOfExpr inst) {
            checkPatternVariables(inst.expr(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof ArrowExpr arrow) {
            checkPatternVariables(arrow.target(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(arrow.functionCall(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof SimpleMapExpr sm) {
            checkPatternVariables(sm.left(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(sm.right(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof LookupExpr lk) {
            checkPatternVariables(lk.target(), declaredGlobals, localScope, checkVariableRefs);
            checkPatternVariables(lk.keySpecifier(), declaredGlobals, localScope, checkVariableRefs);
            return;
        }
        if (node instanceof MapConstructorExpr map) {
            for (MapEntry entry : map.entries()) {
                checkPatternVariables(entry.key(), declaredGlobals, localScope, checkVariableRefs);
                checkPatternVariables(entry.value(), declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
        if (node instanceof ArrayConstructorExpr arr) {
            for (XPathNode item : arr.items()) {
                checkPatternVariables(item, declaredGlobals, localScope, checkVariableRefs);
            }
            return;
        }
    }


    private static boolean hasConflict(String a, String b, String defaultValue) {
        return a != null && b != null && !a.equals(b);
    }

    public void validateDecimalFormats(List<DecimalFormatDefinition> dfs) {
        if (dfs == null || dfs.isEmpty()) return;
        Map<String, List<DecimalFormatDefinition>> byName = new HashMap<>();
        for (DecimalFormatDefinition df : dfs) {
            String key = df.name() != null ? df.name() : "#default";
            byName.computeIfAbsent(key, k -> new ArrayList<>()).add(df);
        }

        for (List<DecimalFormatDefinition> group : byName.values()) {
            int maxPrec = group.stream().mapToInt(DecimalFormatDefinition::importPrecedence).max().orElse(0);
            List<DecimalFormatDefinition> atMax = group.stream().filter(df -> df.importPrecedence() == maxPrec).toList();
            if (atMax.size() > 1) {
                // Check if any attribute differs at same precedence
                for (int i = 0; i < atMax.size(); i++) {
                    for (int j = i + 1; j < atMax.size(); j++) {
                        DecimalFormatDefinition a = atMax.get(i);
                        DecimalFormatDefinition b = atMax.get(j);
                        if (hasConflict(a.decimalSeparator(), b.decimalSeparator(), ".") ||
                            hasConflict(a.groupingSeparator(), b.groupingSeparator(), ",") ||
                            hasConflict(a.infinity(), b.infinity(), "Infinity") ||
                            hasConflict(a.minusSign(), b.minusSign(), "-") ||
                            hasConflict(a.nan(), b.nan(), "NaN") ||
                            hasConflict(a.percent(), b.percent(), "%") ||
                            hasConflict(a.perMille(), b.perMille(), "‰") ||
                            hasConflict(a.zeroDigit(), b.zeroDigit(), "0") ||
                            hasConflict(a.digit(), b.digit(), "#") ||
                            hasConflict(a.patternSeparator(), b.patternSeparator(), ";") ||
                            hasConflict(a.exponentSeparator(), b.exponentSeparator(), "e")) {
                            throw new XsltStaticError("XTSE1290", "Duplicate xsl:decimal-format declaration with conflicting attributes at same precedence: " + a.name());
                        }
                    }
                }
            }

            // Merge attributes across precedence (highest to lowest) to check overall character conflicts (XTSE1300)
            List<DecimalFormatDefinition> sorted = new ArrayList<>(group);
            sorted.sort((x, y) -> Integer.compare(y.importPrecedence(), x.importPrecedence()));
            String decSep = null, grpSep = null, pct = null, perMille = null;
            String zeroDigit = null, digit = null, patSep = null, expSep = null;
            for (DecimalFormatDefinition df : sorted) {
                if (decSep == null) decSep = df.decimalSeparator();
                if (grpSep == null) grpSep = df.groupingSeparator();
                if (pct == null) pct = df.percent();
                if (perMille == null) perMille = df.perMille();
                if (zeroDigit == null) zeroDigit = df.zeroDigit();
                if (digit == null) digit = df.digit();
                if (patSep == null) patSep = df.patternSeparator();
                if (expSep == null) expSep = df.exponentSeparator();
            }
            String dS = decSep != null ? decSep : ".";
            String gS = grpSep != null ? grpSep : ",";
            String pctS = pct != null ? pct : "%";
            String pmS = perMille != null ? perMille : "‰";
            String zdS = zeroDigit != null ? zeroDigit : "0";
            String digS = digit != null ? digit : "#";
            String pS = patSep != null ? patSep : ";";
            String expS = expSep != null ? expSep : "e";
            String[] chars = new String[]{dS, gS, pctS, pmS, zdS, digS, pS, expS};
            for (int i = 0; i < chars.length; i++) {
                for (int j = i + 1; j < chars.length; j++) {
                    if (chars[i].equals(chars[j])) {
                        throw new XsltStaticError("XTSE1300", "Conflicting decimal-format characters in format '" + group.get(0).name() + "': '" + chars[i] + "'");
                    }
                }
            }
        }
    }



    private static boolean matchesVarName(VariableRefExpr vr, String varName) {
        if (vr == null || varName == null) return false;
        if (varName.equals(vr.name())) return true;
        if (varName.equals(vr.localName()) && (vr.prefix() == null || vr.prefix().isEmpty())) return true;
        if (vr.eqName() != null && varName.equals(vr.eqName())) return true;
        return false;
    }

    private static void checkVariableSelfReferenceInInstructions(List<XsltInstruction> instructions, String varName) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ValueOfInstruction val) {
                checkVariableSelfReference(val.selectAst(), varName, Set.of());
            } else if (inst instanceof SequenceInstruction seq) {
                checkVariableSelfReference(seq.selectAst(), varName, Set.of());
                checkVariableSelfReferenceInInstructions(seq.children(), varName);
            } else if (inst instanceof VariableInstruction var) {
                checkVariableSelfReference(var.selectAst(), varName, Set.of());
                checkVariableSelfReferenceInInstructions(var.body(), varName);
            } else if (inst instanceof IfInstruction ifi) {
                checkVariableSelfReference(ifi.testAst(), varName, Set.of());
                checkVariableSelfReferenceInInstructions(ifi.body(), varName);
            } else if (inst instanceof ChooseInstruction ch) {
                for (var wc : ch.whenClauses()) {
                    checkVariableSelfReference(wc.testAst(), varName, Set.of());
                    checkVariableSelfReferenceInInstructions(wc.body(), varName);
                }
                checkVariableSelfReferenceInInstructions(ch.otherwise(), varName);
            } else if (inst instanceof ForEachInstruction fe) {
                checkVariableSelfReference(fe.selectAst(), varName, Set.of());
                checkVariableSelfReferenceInInstructions(fe.body(), varName);
            }
        }
    }

    private static void checkVariableSelfReference(XPathNode node, String varName, Set<String> localScope) {
        if (node == null) return;
        if (node instanceof VariableRefExpr vr) {
            String name = vr.name();
            String local = vr.localName();
            if (!localScope.contains(name) && !localScope.contains(local)) {
                if (matchesVarName(vr, varName)) {
                    throw new StaticError(StaticError.XPST0008, vr.location(), "Variable $" + name + " is not in scope within its own definition");
                }
            }
            return;
        }
        if (node instanceof ForExpr forExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (ForExpr.ForBinding b : forExpr.bindings()) {
                checkVariableSelfReference(b.inExpr(), varName, currentScope);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkVariableSelfReference(forExpr.returnExpr(), varName, currentScope);
            return;
        }
        if (node instanceof LetExpr letExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (LetExpr.LetBinding b : letExpr.bindings()) {
                checkVariableSelfReference(b.assignExpr(), varName, currentScope);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkVariableSelfReference(letExpr.returnExpr(), varName, currentScope);
            return;
        }
        if (node instanceof QuantifiedExpr quantExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (QuantifiedExpr.QuantBinding b : quantExpr.bindings()) {
                checkVariableSelfReference(b.inExpr(), varName, currentScope);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkVariableSelfReference(quantExpr.satisfiesExpr(), varName, currentScope);
            return;
        }
        if (node instanceof InlineFunctionExpr ife) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (String p : ife.paramNames()) {
                currentScope.add(p);
                int c = p.indexOf(":");
                if (c > 0) currentScope.add(p.substring(c + 1));
            }
            checkVariableSelfReference(ife.body(), varName, currentScope);
            return;
        }
        if (node instanceof BinaryExpr bin) {
            checkVariableSelfReference(bin.left(), varName, localScope);
            checkVariableSelfReference(bin.right(), varName, localScope);
            return;
        }
        if (node instanceof UnaryExpr unary) {
            checkVariableSelfReference(unary.operand(), varName, localScope);
            return;
        }
        if (node instanceof FilterExpr filter) {
            checkVariableSelfReference(filter.expr(), varName, localScope);
            for (XPathNode p : filter.predicates()) {
                checkVariableSelfReference(p, varName, localScope);
            }
            return;
        }
        if (node instanceof StepExpr step) {
            for (XPathNode p : step.predicates()) {
                checkVariableSelfReference(p, varName, localScope);
            }
            return;
        }
        if (node instanceof PathExpr path) {
            if (path.initialExpr() != null) {
                checkVariableSelfReference(path.initialExpr(), varName, localScope);
            }
            for (StepExpr s : path.steps()) {
                checkVariableSelfReference(s, varName, localScope);
            }
            return;
        }
        if (node instanceof FunctionCallExpr fn) {
            for (XPathNode arg : fn.arguments()) {
                checkVariableSelfReference(arg, varName, localScope);
            }
            return;
        }
        if (node instanceof DynamicFunctionCallExpr dfc) {
            checkVariableSelfReference(dfc.functionExpr(), varName, localScope);
            for (XPathNode arg : dfc.arguments()) {
                checkVariableSelfReference(arg, varName, localScope);
            }
            return;
        }
        if (node instanceof IfExpr ifExpr) {
            checkVariableSelfReference(ifExpr.condition(), varName, localScope);
            checkVariableSelfReference(ifExpr.thenExpr(), varName, localScope);
            checkVariableSelfReference(ifExpr.elseExpr(), varName, localScope);
            return;
        }
        if (node instanceof SequenceConstructorExpr seq) {
            for (XPathNode itm : seq.items()) {
                checkVariableSelfReference(itm, varName, localScope);
            }
            return;
        }
        if (node instanceof CastExpr c) {
            checkVariableSelfReference(c.expr(), varName, localScope);
            return;
        }
        if (node instanceof CastableExpr c) {
            checkVariableSelfReference(c.expr(), varName, localScope);
            return;
        }
        if (node instanceof TreatExpr t) {
            checkVariableSelfReference(t.expr(), varName, localScope);
            return;
        }
        if (node instanceof InstanceOfExpr inst) {
            checkVariableSelfReference(inst.expr(), varName, localScope);
            return;
        }
        if (node instanceof ArrowExpr arrow) {
            checkVariableSelfReference(arrow.target(), varName, localScope);
            checkVariableSelfReference(arrow.functionCall(), varName, localScope);
            return;
        }
        if (node instanceof SimpleMapExpr sm) {
            checkVariableSelfReference(sm.left(), varName, localScope);
            checkVariableSelfReference(sm.right(), varName, localScope);
            return;
        }
        if (node instanceof LookupExpr lk) {
            checkVariableSelfReference(lk.target(), varName, localScope);
            checkVariableSelfReference(lk.keySpecifier(), varName, localScope);
            return;
        }
        if (node instanceof MapConstructorExpr map) {
            for (MapEntry entry : map.entries()) {
                checkVariableSelfReference(entry.key(), varName, localScope);
                checkVariableSelfReference(entry.value(), varName, localScope);
            }
            return;
        }
        if (node instanceof ArrayConstructorExpr arr) {
            for (XPathNode item : arr.items()) {
                checkVariableSelfReference(item, varName, localScope);
            }
            return;
        }
    }
}
