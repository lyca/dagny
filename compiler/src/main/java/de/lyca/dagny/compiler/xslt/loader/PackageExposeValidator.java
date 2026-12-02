// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.ExposeDeclaration;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.runtime.error.XsltStaticError;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates and applies {@code <xsl:expose>} declarations on package components
 * (visibility resolution and XTSE3010/XTSE3020/XTSE3025 enforcement).
 */
final class PackageExposeValidator {
    private PackageExposeValidator() {}

    static void validateAndApplyExpose(
            Map<String, String> rootNamespaces,
            List<ExposeDeclaration> exposes,
            List<TemplateRule> templates,
            List<FunctionDefinition> functions,
            List<VariableInstruction> variables,
            List<AttributeSetDefinition> attributeSets,
            List<ModeDeclaration> modes,
            boolean isPackage,
            Set<String> declaredParamNames,
            Set<String> acceptedTemplates,
            Set<String> acceptedFunctions,
            Set<String> acceptedVariables,
            Set<String> acceptedAttributeSets,
            Set<String> acceptedModeNames,
            UsedPackagePrivates usedPackagePrivates
    ) {
        applyVisibilityToTemplates(rootNamespaces, exposes, templates, isPackage, acceptedTemplates, usedPackagePrivates);
        applyVisibilityToFunctions(rootNamespaces, exposes, functions, isPackage, acceptedFunctions);
        applyVisibilityToVariables(rootNamespaces, exposes, variables, isPackage, declaredParamNames, acceptedVariables);
        applyVisibilityToAttributeSets(rootNamespaces, exposes, attributeSets, isPackage, acceptedAttributeSets);
        applyVisibilityToModes(rootNamespaces, exposes, modes, isPackage, acceptedModeNames);
        validateExplicitExposeTokens(rootNamespaces, exposes, templates, functions, variables, attributeSets, modes,
                declaredParamNames, acceptedTemplates, acceptedFunctions, acceptedVariables, acceptedAttributeSets,
                acceptedModeNames, usedPackagePrivates);
    }

    private static void applyVisibilityToTemplates(
            Map<String, String> rootNamespaces, List<ExposeDeclaration> exposes, List<TemplateRule> templates,
            boolean isPackage, Set<String> acceptedTemplates, UsedPackagePrivates usedPackagePrivates) {
        for (int i = 0; i < templates.size(); i++) {
            TemplateRule rule = templates.get(i);
            if (rule.name() == null || rule.matchPattern() != null || acceptedTemplates.contains(rule.name())) continue;
            if (usedPackagePrivates != null && (usedPackagePrivates.templates().contains(rule.name())
                    || usedPackagePrivates.templates().contains(LoaderUtils.extractLocalName(rule.name())))) continue;
            if (PackageLinker.isMaskedTemplate(rule, templates)) continue;

            String effVis = resolveEffectiveVisibility("template", rule.name(), 0, rule.visibility(), exposes, rootNamespaces, isPackage);
            if (!effVis.equals(rule.visibility())) {
                templates.set(i, new TemplateRule(
                        rule.matchPattern(), rule.patternAst(), rule.priority(), rule.mode(),
                        rule.name(), rule.body(), rule.importPrecedence(), rule.minImportPrecedence(), rule.declarationId(), rule.asType(),
                        rule.xpathDefaultNamespace(), effVis, rule.contextItemAbsent(), rule.contextItemUse(), rule.contextItemAs(),
                        rule.defaultCollation(), rule.baseUri(), rule.backwardsCompatible(), rule.declaringStylesheet(),
                        rule.explicitPriority(), rule.inScopeNamespaces(), rule.elementDeclarationId()
                ));
            }
        }
    }

    private static void applyVisibilityToFunctions(
            Map<String, String> rootNamespaces, List<ExposeDeclaration> exposes, List<FunctionDefinition> functions,
            boolean isPackage, Set<String> acceptedFunctions) {
        for (int i = 0; i < functions.size(); i++) {
            FunctionDefinition func = functions.get(i);
            String fUri = func.namespaceUri() != null ? func.namespaceUri() : "";
            String fLocal = LoaderUtils.extractLocalName(func.name());
            String fKey = (!fUri.isEmpty() ? "Q{" + fUri + "}" : "") + fLocal + "#" + func.arity();
            if (acceptedFunctions.contains(fKey) || acceptedFunctions.contains(func.name() + "#" + func.arity())) continue;

            String effVis = resolveEffectiveVisibility("function", func.name(), func.arity(), func.declaredVisibility(), exposes, rootNamespaces, isPackage);
            if (!effVis.equals(func.visibility())) {
                functions.set(i, new FunctionDefinition(
                        func.name(), func.namespaceUri(), func.asType(), effVis, func.params(), func.body(),
                        func.asSequenceType(), func.declaredVisibility(), func.cached(), func.newEachTime(),
                        func.declaringStylesheet(), func.streamability()
                ));
            }
        }
    }

    private static void applyVisibilityToVariables(
            Map<String, String> rootNamespaces, List<ExposeDeclaration> exposes, List<VariableInstruction> variables,
            boolean isPackage, Set<String> declaredParamNames, Set<String> acceptedVariables) {
        for (int i = 0; i < variables.size(); i++) {
            VariableInstruction v = variables.get(i);
            if (declaredParamNames.contains(v.name()) || acceptedVariables.contains(v.name())) continue;

            String effVis = resolveEffectiveVisibility("variable", v.name(), 0, v.visibility(), exposes, rootNamespaces, isPackage);
            if (!effVis.equals(v.visibility())) {
                variables.set(i, new VariableInstruction(
                        v.name(), v.select(), v.selectAst(), v.body(), v.asType(), effVis, v.asTypeStr(),
                        v.contextItemAbsent(), v.baseUri(), v.backwardsCompatible(), v.required(), v.isParam(),
                        v.inScopeNamespaces(), v.xpathDefaultNamespace()
                ));
            }
        }
    }

    private static void applyVisibilityToAttributeSets(
            Map<String, String> rootNamespaces, List<ExposeDeclaration> exposes, List<AttributeSetDefinition> attributeSets,
            boolean isPackage, Set<String> acceptedAttributeSets) {
        for (int i = 0; i < attributeSets.size(); i++) {
            AttributeSetDefinition as = attributeSets.get(i);
            if (acceptedAttributeSets.contains(as.name())) continue;

            String effVis = resolveEffectiveVisibility("attribute-set", as.name(), 0, as.visibility(), exposes, rootNamespaces, isPackage);
            if (!effVis.equals(as.visibility())) {
                attributeSets.set(i, new AttributeSetDefinition(
                        as.name(), as.useAttributeSets(), as.attributes(), as.importPrecedence(), effVis, as.streamable()
                ));
            }
        }
    }

    private static void applyVisibilityToModes(
            Map<String, String> rootNamespaces, List<ExposeDeclaration> exposes, List<ModeDeclaration> modes,
            boolean isPackage, Set<String> acceptedModeNames) {
        for (int i = 0; i < modes.size(); i++) {
            ModeDeclaration m = modes.get(i);
            if (acceptedModeNames.contains(m.name())) continue;
            String norm = (m.name() == null || m.name().isEmpty() || "#unnamed".equals(m.name())) ? "#default" : m.name();
            if ("#default".equals(norm)) continue;

            String effVis = resolveEffectiveVisibility("mode", m.name(), 0, m.visibility(), exposes, rootNamespaces, isPackage);
            boolean wasMatchedByExpose = exposes.stream().anyMatch(e -> ("*".equals(e.component()) || "mode".equals(e.component()))
                    && e.names().stream().anyMatch(tok -> matchesToken("mode", m.name(), 0, tok, rootNamespaces)));
            boolean eligible = m.isImplicit()
                    ? (!wasMatchedByExpose || !"private".equals(effVis))
                    : !"private".equals(effVis);
            modes.set(i, m.withVisibility(effVis, eligible));
        }
    }

    private static void validateExplicitExposeTokens(
            Map<String, String> rootNamespaces, List<ExposeDeclaration> exposes,
            List<TemplateRule> templates, List<FunctionDefinition> functions,
            List<VariableInstruction> variables, List<AttributeSetDefinition> attributeSets, List<ModeDeclaration> modes,
            Set<String> declaredParamNames, Set<String> acceptedTemplates, Set<String> acceptedFunctions,
            Set<String> acceptedVariables, Set<String> acceptedAttributeSets, Set<String> acceptedModeNames,
            UsedPackagePrivates usedPackagePrivates) {
        for (ExposeDeclaration exp : exposes) {
            String comp = exp.component();
            for (String tok : exp.names()) {
                if (tok.contains("*")) continue;
                if ("function".equals(comp) && !tok.contains("#")) {
                    throw new XsltStaticError("XTSE3020", "Function name in xsl:expose must specify arity: " + tok);
                }
                boolean found = false;
                if ("template".equals(comp) || "*".equals(comp)) {
                    String resolvedName = resolveComponentName(rootNamespaces, tok);
                    for (TemplateRule t : templates) {
                        if (t.name() != null && t.matchPattern() == null && !acceptedTemplates.contains(t.name())) {
                            boolean isPrivateUsed = usedPackagePrivates != null && (usedPackagePrivates.templates().contains(t.name())
                                    || usedPackagePrivates.templates().contains(LoaderUtils.extractLocalName(t.name())));
                            if (!isPrivateUsed && !PackageLinker.isMaskedTemplate(t, templates)
                                    && componentNameMatches(t.name(), resolvedName, tok)) {
                                found = true;
                                break;
                            }
                        }
                    }
                }
                if (!found && ("function".equals(comp) || "*".equals(comp))) {
                    int hash = tok.indexOf('#');
                    if (hash > 0) {
                        String fName = tok.substring(0, hash);
                        int arity = Integer.parseInt(tok.substring(hash + 1));
                        String resolvedFName = resolveComponentName(rootNamespaces, fName);
                        for (FunctionDefinition f : functions) {
                            String ffUri = f.namespaceUri() != null ? f.namespaceUri() : "";
                            String ffLocal = f.name().contains(":") ? f.name().substring(f.name().indexOf(':') + 1) : f.name();
                            String ffKey = (!ffUri.isEmpty() ? "Q{" + ffUri + "}" : "") + ffLocal + "#" + f.arity();
                            if (f.arity() == arity && !acceptedFunctions.contains(ffKey)
                                    && !acceptedFunctions.contains(f.name() + "#" + f.arity())
                                    && componentNameMatches(f.name(), resolvedFName, fName)) {
                                found = true;
                                break;
                            }
                        }
                    }
                }
                if (!found && ("variable".equals(comp) || "*".equals(comp))) {
                    String resolvedName = resolveComponentName(rootNamespaces, tok);
                    for (VariableInstruction v : variables) {
                        if (!declaredParamNames.contains(v.name()) && !acceptedVariables.contains(v.name())
                                && componentNameMatches(v.name(), resolvedName, tok)) {
                            found = true;
                            break;
                        }
                    }
                }
                if (!found && ("attribute-set".equals(comp) || "*".equals(comp))) {
                    String resolvedName = resolveComponentName(rootNamespaces, tok);
                    for (AttributeSetDefinition a : attributeSets) {
                        if (!acceptedAttributeSets.contains(a.name()) && componentNameMatches(a.name(), resolvedName, tok)) {
                            found = true;
                            break;
                        }
                    }
                }
                if (!found && ("mode".equals(comp) || "*".equals(comp))) {
                    String resolvedName = resolveComponentName(rootNamespaces, tok);
                    for (ModeDeclaration m : modes) {
                        if (!acceptedModeNames.contains(m.name()) && componentNameMatches(m.name(), resolvedName, tok)) {
                            found = true;
                            break;
                        }
                    }
                }
                if (!found) {
                    throw new XsltStaticError("XTSE3020", "No declaration of " + comp + " named '" + tok + "' found in package for xsl:expose");
                }
            }
        }
    }

    private static String resolveEffectiveVisibility(
            String compKind, String compName, int arity, String declaredVis,
            List<ExposeDeclaration> exposes, Map<String, String> rootNamespaces, boolean isPackage) {
        double bestExplicitPriority = Double.NEGATIVE_INFINITY;
        String explicitExposeVis = null;
        double bestWildcardPriority = Double.NEGATIVE_INFINITY;
        String wildcardExposeVis = null;

        for (ExposeDeclaration exp : exposes) {
            if (!exp.component().equals("*") && !exp.component().equals(compKind)) continue;
            for (String tok : exp.names()) {
                if (matchesToken(compKind, compName, arity, tok, rootNamespaces)) {
                    if (!tok.contains("*")) {
                        double prio = exp.component().equals("*") ? 0.0 : 0.05;
                        if (prio >= bestExplicitPriority) {
                            bestExplicitPriority = prio;
                            explicitExposeVis = exp.visibility();
                        }
                    } else {
                        double prio = PackageOverrideValidator.getTokenPriority(tok) + (exp.component().equals("*") ? 0.0 : 0.05);
                        if (prio >= bestWildcardPriority) {
                            bestWildcardPriority = prio;
                            wildcardExposeVis = exp.visibility();
                        }
                    }
                    break;
                }
            }
        }

        if (explicitExposeVis != null) {
            if (declaredVis != null) {
                if ("abstract".equals(declaredVis) && !"abstract".equals(explicitExposeVis)) {
                    throw new XsltStaticError("XTSE3010", "Cannot change visibility of abstract " + compKind + " '" + compName + "' to " + explicitExposeVis);
                }
                if ("public".equals(declaredVis) && "abstract".equals(explicitExposeVis)) {
                    throw new XsltStaticError("XTSE3010", "Cannot change visibility of public " + compKind + " '" + compName + "' to abstract");
                }
                if ("private".equals(declaredVis) && !"private".equals(explicitExposeVis) && !"hidden".equals(explicitExposeVis)) {
                    throw new XsltStaticError("XTSE3010", "Cannot increase visibility of private " + compKind + " '" + compName + "' to " + explicitExposeVis);
                }
                if ("final".equals(declaredVis) && !"final".equals(explicitExposeVis) && !"hidden".equals(explicitExposeVis) && !"private".equals(explicitExposeVis)) {
                    throw new XsltStaticError("XTSE3010", "Cannot increase visibility of final " + compKind + " '" + compName + "' to " + explicitExposeVis);
                }
            }
            if ("abstract".equals(explicitExposeVis)) {
                if ("mode".equals(compKind)) {
                    throw new XsltStaticError("XTSE3025", "xsl:mode cannot be exposed as abstract: " + compName);
                }
                if ("attribute-set".equals(compKind)) {
                    throw new XsltStaticError("XTSE3025", "xsl:attribute-set cannot be exposed as abstract: " + compName);
                }
                if (!"abstract".equals(declaredVis)) {
                    throw new XsltStaticError("XTSE3025", "Cannot expose component as abstract when it was not declared abstract: " + compName);
                }
            }
            return explicitExposeVis;
        }
        if (declaredVis != null) return declaredVis;
        if (wildcardExposeVis != null) {
            if ("abstract".equals(wildcardExposeVis)) {
                throw new XsltStaticError("XTSE3025", "Cannot expose component as abstract using wildcard match: " + compName);
            }
            return wildcardExposeVis;
        }
        return isPackage ? "private" : "public";
    }

    private static boolean matchesToken(String compKind, String compName, int arity, String tok, Map<String, String> rootNamespaces) {
        if ("*".equals(tok)) return true;
        if (tok.endsWith(":*")) {
            String prefix = tok.substring(0, tok.length() - 2);
            String uri = rootNamespaces.get(prefix);
            if (uri != null) {
                String prefixEQ = "Q{" + uri + "}";
                return compName.startsWith(prefixEQ) || compName.startsWith(prefix + ":");
            }
            return false;
        }
        if (tok.startsWith("*:")) {
            return tok.substring(2).equals(LoaderUtils.extractLocalName(compName));
        }
        if (tok.startsWith("Q{") && tok.endsWith("}*")) {
            String uri = tok.substring(2, tok.length() - 2);
            if (uri.isEmpty()) return !compName.startsWith("Q{") && !compName.contains(":");
            return compName.startsWith("Q{" + uri + "}");
        }
        if ("function".equals(compKind)) {
            int hash = tok.indexOf('#');
            if (hash > 0) {
                int expectedArity = Integer.parseInt(tok.substring(hash + 1));
                if (expectedArity != arity) return false;
                String namePart = tok.substring(0, hash);
                return componentNameMatches(compName, resolveComponentName(rootNamespaces, namePart), namePart);
            }
        }
        return componentNameMatches(compName, resolveComponentName(rootNamespaces, tok), tok);
    }

    private static boolean componentNameMatches(String compName, String resolvedName, String originalTok) {
        if (compName.equals(resolvedName) || compName.equals(originalTok)) return true;
        if (compName.startsWith("Q{") && resolvedName.startsWith("Q{")) return compName.equals(resolvedName);
        return LoaderUtils.extractLocalName(compName).equals(LoaderUtils.extractLocalName(originalTok));
    }

    static String resolveComponentName(Map<String, String> rootNamespaces, String name) {
        if (name == null || name.startsWith("Q{")) return name;
        int colon = name.indexOf(':');
        if (colon > 0) {
            String prefix = name.substring(0, colon);
            String local = name.substring(colon + 1);
            String uri = rootNamespaces != null ? rootNamespaces.get(prefix) : null;
            if (uri != null) return "Q{" + uri + "}" + local;
        }
        return name;
    }
}
