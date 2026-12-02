// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.CharacterMapDefinition;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.DecimalFormatDefinition;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.OutputDefinition;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WhitespaceRule;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.XsltStaticError;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Static validation rules for XSLT top-level declarations (modes, accumulators,
 * character-maps, outputs, whitespace rules, attribute-sets, and decimal-formats).
 */
final class DeclarationStaticChecker {

    private DeclarationStaticChecker() {}

    static void validateDeclaredModes(boolean isDeclaredModesRequired, String defaultMode, Set<String> declaredModeNames) {
        if (isDeclaredModesRequired && defaultMode != null && !"#default".equals(defaultMode)) {
            if (!declaredModeNames.contains(defaultMode)) {
                throw new XsltStaticError("XTSE3085", "Default mode '" + defaultMode + "' is not declared in an xsl:mode declaration");
            }
        }
    }

    static void validateUseAccumulators(List<RawModeDeclaration> allRawModes, Set<String> declaredAccumulators, List<AccumulatorDefinition> accumulators) {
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

    static void validateDuplicateAccumulators(List<AccumulatorDefinition> accumulators) {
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

    static void validateNoCircularCharacterMaps(List<CharacterMapDefinition> maps) {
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

    private static boolean hasCircularCharMap(String current, Map<String, List<String>> adj, Set<String> visited, Set<String> recStack) {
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

    static void validateDuplicateCharacterMaps(List<CharacterMapDefinition> maps) {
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

    static void validateCharacterMapReferences(List<CharacterMapDefinition> maps, List<OutputDefinition> outputs) {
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

    private static boolean isCharMapDeclared(String use, Set<String> declared) {
        if (declared.contains(use)) return true;
        String local = use.contains("}") ? use.substring(use.indexOf('}') + 1) : (use.contains(":") ? use.substring(use.indexOf(':') + 1) : use);
        return declared.contains(local);
    }

    static void validateOutputDeclarations(List<OutputDefinition> outputs) {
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

    private static void validateOutputConflict(List<OutputDefinition> list) {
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

    static void validateWhitespaceRules(List<WhitespaceRule> rules) {
        for (int i = 0; i < rules.size(); i++) {
            WhitespaceRule r1 = rules.get(i);
            for (int j = i + 1; j < rules.size(); j++) {
                WhitespaceRule r2 = rules.get(j);
                if (r1.importPrecedence() == r2.importPrecedence()
                        && r1.strip() != r2.strip()
                        && Objects.equals(r1.namespaceUri(), r2.namespaceUri())
                        && Objects.equals(r1.localName(), r2.localName())) {
                    throw new XsltStaticError("XTSE0270", "Conflicting xsl:strip-space and xsl:preserve-space declarations for "
                            + (r1.localName() == null ? "*" : r1.localName()) + " at import precedence " + r1.importPrecedence());
                }
            }
        }
    }

    static void validateAttributeSetReferences(List<AttributeSetDefinition> attributeSets, List<TemplateRule> templates, List<FunctionDefinition> functions, List<VariableInstruction> variables) {
        if (attributeSets == null) return;
        Set<String> defined = new HashSet<>();
        Map<String, Boolean> streamableByName = new HashMap<>();
        for (AttributeSetDefinition asd : attributeSets) {
            defined.add(asd.name());
            streamableByName.merge(asd.name(), asd.streamable(), Boolean::logicalAnd);
            if (asd.name().contains("}")) {
                String local = asd.name().substring(asd.name().indexOf('}') + 1);
                defined.add(local);
                streamableByName.putIfAbsent(local, asd.streamable());
            } else if (asd.name().contains(":")) {
                String local = asd.name().substring(asd.name().indexOf(':') + 1);
                defined.add(local);
                streamableByName.putIfAbsent(local, asd.streamable());
            }
        }
        for (AttributeSetDefinition asd : attributeSets) {
            for (String use : asd.useAttributeSets()) {
                if (!isAttributeSetDefined(use, defined)) {
                    throw new XsltStaticError("XTSE0710", "Attribute set not found: " + use);
                }
                if (asd.streamable()) {
                    String local = use.contains("}") ? use.substring(use.indexOf('}') + 1) : (use.contains(":") ? use.substring(use.indexOf(':') + 1) : use);
                    Boolean targetStreamable = streamableByName.containsKey(use) ? streamableByName.get(use) : streamableByName.get(local);
                    if (Boolean.FALSE.equals(targetStreamable)) {
                        throw new XsltStaticError("XTSE0730", "Streamable attribute set '" + asd.name() + "' cannot reference non-streamable attribute set '" + use + "'");
                    }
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

    private static boolean isAttributeSetDefined(String use, Set<String> defined) {
        if (defined.contains(use)) return true;
        String local = use.contains("}") ? use.substring(use.indexOf('}') + 1) : (use.contains(":") ? use.substring(use.indexOf(':') + 1) : use);
        return defined.contains(local);
    }

    private static void validateInstructionsAttributeSets(List<XsltInstruction> insts, Set<String> defined) {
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

    static void validateNoCircularAttributeSets(List<AttributeSetDefinition> attributeSets) {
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

    private static boolean hasCycle(String node, Map<String, List<String>> graph, Set<String> visited, Set<String> stack) {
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

    private static boolean hasConflict(String a, String b, String defaultValue) {
        return a != null && b != null && !a.equals(b);
    }

    static void validateDecimalFormats(List<DecimalFormatDefinition> dfs) {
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
}
