// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Validates and processes {@code <xsl:accept>} and {@code <xsl:override>} declarations
 * on {@code <xsl:use-package>} (component visibility, signature matching,
 * enforcing XTSE3025–XTSE3085 and XTSE3440).
 */
final class PackageOverrideValidator {
    private PackageOverrideValidator() {}

    static AcceptDeclaration parseAccept(FlatNodeStore store, int ch, boolean isSecondaryPackage, ParseContext context) {
        String comp = context.getAttribute(store, ch, "component");
        comp = comp != null ? comp.trim() : "";
        if (comp.startsWith("function#")) {
            comp = "function";
        }
        if (!Set.of("template", "function", "variable", "attribute-set", "mode", "*").contains(comp)) {
            throw new XsltStaticError("XTSE0020", "Invalid component in xsl:accept: " + comp);
        }
        String vis = context.getAttribute(store, ch, "visibility");
        vis = vis != null ? vis.trim() : "";
        if ("abstract".equals(vis) && !isSecondaryPackage) {
            throw new XsltStaticError("XTSE3080", "visibility='abstract' not allowed on xsl:accept in executable package");
        }
        if (!Set.of("public", "private", "final", "abstract", "hidden").contains(vis)) {
            throw new XsltStaticError("XTSE0020", "Invalid visibility in xsl:accept: " + vis);
        }
        String names = context.getAttribute(store, ch, "names");
        names = names != null ? names.trim() : "";
        if (names.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "names attribute missing or empty in xsl:accept");
        }
        if ("*".equals(comp) && !names.equals("*") && !names.contains(":*") && !names.contains("*")) {
            throw new XsltStaticError("XTSE3032", "xsl:accept component=* requires wildcard in names attribute");
        }
        List<String> resolvedTokens = new ArrayList<>();
        for (String tok : names.split("\\s+")) {
            if (!tok.isEmpty()) {
                resolvedTokens.add(resolveAcceptToken(store, ch, tok));
            }
        }
        return new AcceptDeclaration(comp, String.join(" ", resolvedTokens), vis);
    }

    static void validateExplicitAccepts(List<AcceptDeclaration> accepts, Stylesheet usedPkg) {
        for (AcceptDeclaration acc : accepts) {
            for (String tok : acc.names().split("\\s+")) {
                if (tok.isEmpty() || getTokenPriority(tok) < 0.0) continue;
                String comp = acc.component();
                if ("variable".equals(comp) || "*".equals(comp)) {
                    VariableInstruction vi = PackageLinker.findVariableInPackage(usedPkg, tok);
                    if ("variable".equals(comp)) {
                        checkAcceptedComponent(vi != null, vi != null ? vi.visibility() : null, tok);
                    }
                }
                if ("function".equals(comp) || "*".equals(comp)) {
                    int arity = -1;
                    String fName = tok;
                    if (tok.contains("#")) {
                        fName = tok.substring(0, tok.indexOf('#'));
                        arity = Integer.parseInt(tok.substring(tok.indexOf('#') + 1));
                    }
                    FunctionDefinition fd = PackageLinker.findFunctionInPackage(usedPkg, fName, arity);
                    if ("function".equals(comp)) {
                        checkAcceptedComponent(fd != null, fd != null ? fd.visibility() : null, tok);
                    }
                }
                if ("template".equals(comp) || "*".equals(comp)) {
                    TemplateRule tr = PackageLinker.findTemplateInPackage(usedPkg, tok);
                    if ("template".equals(comp)) {
                        checkAcceptedComponent(tr != null, tr != null ? tr.visibility() : null, tok);
                    }
                }
                if ("attribute-set".equals(comp) || "*".equals(comp)) {
                    AttributeSetDefinition asd = PackageLinker.findAttributeSetInPackage(usedPkg, tok);
                    if ("attribute-set".equals(comp)) {
                        checkAcceptedComponent(asd != null, asd != null ? asd.visibility() : null, tok);
                    }
                }
            }
        }
    }

    private static void checkAcceptedComponent(boolean found, String visibility, String tok) {
        if (!found) {
            throw new XsltStaticError("XTSE3030", "Component '" + tok + "' named in xsl:accept was not found in used package");
        }
        if ("private".equals(visibility) || "hidden".equals(visibility)) {
            throw new XsltStaticError("XTSE3040", "Component '" + tok + "' named in xsl:accept is private in used package");
        }
    }

    static void validateOverrideAcceptConflicts(FlatNodeStore store, List<Integer> overrideElems,
                                                List<AcceptDeclaration> accepts, ParseContext context) {
        for (int ovEl : overrideElems) {
            String ovLocal = store.getLocalName(ovEl);
            String rawName = context.getAttribute(store, ovEl, "name");
            rawName = rawName != null ? rawName.trim() : "";
            String ovComp = switch (ovLocal) {
                case "function", "template", "variable", "attribute-set" -> ovLocal;
                default -> "";
            };
            int arity = "function".equals(ovLocal) ? countFunctionParams(store, ovEl, context) : 0;
            String qname = LoaderUtils.resolveQName(store, ovEl, rawName);
            for (AcceptDeclaration ad : accepts) {
                if ((ad.matches(ovComp, qname, arity) && ad.getPriority(ovComp, qname, arity) >= 0.0)
                        || (ad.matches(ovComp, rawName, arity) && ad.getPriority(ovComp, rawName, arity) >= 0.0)) {
                    throw new XsltStaticError("XTSE3051", "Component overridden in xsl:override cannot be explicitly named in xsl:accept: " + rawName);
                }
            }
        }
    }

    static String applyAccepts(List<AcceptDeclaration> accepts, String compType, String qname, int arity, String origVis) {
        double bestPriority = Double.NEGATIVE_INFINITY;
        String lastVis = null;
        Set<String> explicitVis = new LinkedHashSet<>();

        for (AcceptDeclaration ad : accepts) {
            if (ad.matches(compType, qname, arity)) {
                double prio = ad.getPriority(compType, qname, arity);
                if ("abstract".equals(origVis) && ("public".equals(ad.visibility()) || "final".equals(ad.visibility()))) {
                    if (prio < 0.0) continue;
                    throw new XsltStaticError("XTSE3040", "Cannot accept abstract component " + qname + " as " + ad.visibility());
                }
                if (prio > bestPriority) {
                    bestPriority = prio;
                    lastVis = ad.visibility();
                    if (prio == 0.0) {
                        explicitVis.clear();
                        explicitVis.add(ad.visibility());
                    }
                } else if (prio == bestPriority) {
                    lastVis = ad.visibility();
                    if (prio == 0.0) explicitVis.add(ad.visibility());
                }
            }
        }

        if (explicitVis.size() > 1) {
            throw new XsltStaticError("XTSE3025", "Conflicting accept visibility for " + compType + " " + qname + ": " + explicitVis);
        }

        String effectiveVis = lastVis != null ? lastVis : ("abstract".equals(origVis) ? "abstract" : "private");
        if ("public".equals(effectiveVis) && "final".equals(origVis)) {
            if (bestPriority < 0.0) {
                effectiveVis = "final";
            } else {
                throw new XsltStaticError("XTSE3040", "Cannot widen visibility of final " + compType + " to public: " + qname);
            }
        }
        return effectiveVis != null ? effectiveVis : "private";
    }

    static void processOverrides(
            FlatNodeStore store, List<Integer> overrideElems, Map<Integer, Integer> ovParentMap,
            Stylesheet usedPkg, String defaultMode, int thisPrecedence, int minImportPrecedence,
            List<TemplateRule> templates, List<VariableInstruction> globalVariables,
            List<FunctionDefinition> functions, List<AttributeSetDefinition> attributeSets,
            Set<String> declaredFunctionKeys, Set<String> declaredModeNames,
            Set<String> usedPkgPrivateAsNames, String pkgScopePrefix,
            ModelBuilder modelBuilder, ParseContext context,
            Set<String> overriddenTemplates, Set<String> overriddenFuncs,
            Set<String> overriddenVars, Set<String> overriddenAttrSets) {

        for (int ovEl : overrideElems) {
            String ovLocal = store.getLocalName(ovEl);
            int parentOverride = ovParentMap.getOrDefault(ovEl, NodeStore.NULL_NODE);
            String ovDefMode = parentOverride != NodeStore.NULL_NODE && context.hasAttribute(store, parentOverride, "default-mode")
                    ? LoaderUtils.resolveModeQName(store, parentOverride, context.getAttribute(store, parentOverride, "default-mode").trim(), defaultMode)
                    : null;
            String effMode = ovDefMode != null ? ovDefMode : defaultMode;

            if ("function".equals(ovLocal)) {
                overrideFunction(store, ovEl, usedPkg, functions, declaredFunctionKeys, modelBuilder, context, overriddenFuncs);
            } else if ("template".equals(ovLocal)) {
                overrideTemplate(store, ovEl, usedPkg, effMode, thisPrecedence, minImportPrecedence, templates,
                        declaredModeNames, modelBuilder, context, overriddenTemplates);
            } else if ("variable".equals(ovLocal) || "param".equals(ovLocal)) {
                overrideVariable(store, ovEl, usedPkg, globalVariables, modelBuilder, context, overriddenVars);
            } else if ("attribute-set".equals(ovLocal)) {
                overrideAttributeSet(store, ovEl, usedPkg, thisPrecedence, minImportPrecedence, attributeSets,
                        usedPkgPrivateAsNames, pkgScopePrefix, modelBuilder, context, overriddenAttrSets);
            }
        }
    }

    private static void overrideFunction(FlatNodeStore store, int ovEl, Stylesheet usedPkg,
                                         List<FunctionDefinition> functions, Set<String> declaredFunctionKeys,
                                         ModelBuilder modelBuilder, ParseContext context, Set<String> overriddenFuncs) {
        String fName = context.getAttribute(store, ovEl, "name").trim();
        int arity = countFunctionParams(store, ovEl, context);
        String key = fName + "#" + arity;
        String eqName = LoaderUtils.resolveQName(store, ovEl, fName);
        String eqKey = eqName + "#" + arity;
        if (overriddenFuncs.contains(key) || overriddenFuncs.contains(eqKey)) {
            throw new XsltStaticError("XTSE0770", "Duplicate override for function " + key);
        }
        overriddenFuncs.add(key);
        overriddenFuncs.add(eqKey);
        FunctionDefinition target = PackageLinker.findFunctionInPackage(usedPkg, eqName, arity);
        if (target == null) {
            throw new XsltStaticError("XTSE3058", "Overriding function not found in used package: " + key);
        }
        overriddenFuncs.add(target.name() + "#" + arity);
        if (target.namespaceUri() != null && !target.namespaceUri().isEmpty()) {
            overriddenFuncs.add("Q{" + target.namespaceUri() + "}" + LoaderUtils.extractLocalName(target.name()) + "#" + arity);
        }
        checkOverrideTargetVisibility(target.visibility(), "function", key);

        String ovNewEachTime = context.hasAttribute(store, ovEl, "new-each-time") ? context.getAttribute(store, ovEl, "new-each-time").trim() : "maybe";
        if (!Objects.equals(target.newEachTime(), ovNewEachTime)) {
            throw new XsltStaticError("XTSE3070", "Overriding function new-each-time does not match overridden function: " + key);
        }
        String cacheAttr = context.getAttribute(store, ovEl, "cache");
        boolean ovCached = cacheAttr != null && ("yes".equals(cacheAttr.trim()) || "true".equals(cacheAttr.trim()));
        if (target.cached() != ovCached) {
            throw new XsltStaticError("XTSE3070", "Overriding function cache does not match overridden function: " + key);
        }

        String origName = fName + "_original_";
        ParseContext rewritten = PackageOriginalRewriter.rewriteIfContainsOriginal(store, ovEl, origName, context);
        if (!"abstract".equals(target.visibility()) && rewritten != null) {
            FunctionDefinition origFunc = new FunctionDefinition(origName, target.namespaceUri(), target.asType(), target.visibility(),
                    target.params(), target.body(), target.asSequenceType(), target.declaredVisibility(),
                    target.cached(), target.newEachTime(), target.declaringStylesheet(), target.streamability());
            context.copyLocation(target, origFunc);
            functions.add(origFunc);
        }
        FunctionDefinition ovFunc = modelBuilder.parseFunction(store, ovEl, rewritten != null ? rewritten : context);
        if (!declaredFunctionKeys.add(key)) {
            throw new XsltStaticError("XTSE0770", "Duplicate function declaration: " + key);
        }
        if (target.asType() != null && ovFunc.asType() != null && !target.asType().equals(ovFunc.asType())) {
            throw new XsltStaticError("XTSE3070", "Overriding function return type does not match overridden function: " + key);
        }
        if (target.params() != null && ovFunc.params() != null) {
            for (int p = 0; p < Math.min(target.params().size(), ovFunc.params().size()); p++) {
                SequenceType tType = target.params().get(p).asType();
                SequenceType oType = ovFunc.params().get(p).asType();
                if (tType != null && oType != null && !Objects.equals(tType, oType)) {
                    throw new XsltStaticError("XTSE3070", "Overriding function param type does not match overridden function: " + key);
                }
            }
        }
        functions.add(ovFunc);
    }

    private static void overrideTemplate(FlatNodeStore store, int ovEl, Stylesheet usedPkg, String effMode,
                                         int thisPrecedence, int minImportPrecedence, List<TemplateRule> templates,
                                         Set<String> declaredModeNames, ModelBuilder modelBuilder,
                                         ParseContext context, Set<String> overriddenTemplates) {
        String tName = context.hasAttribute(store, ovEl, "name") ? context.getAttribute(store, ovEl, "name").trim() : "";
        if (!tName.isEmpty()) {
            String tEq = LoaderUtils.resolveQName(store, ovEl, tName);
            if (overriddenTemplates.contains(tName) || overriddenTemplates.contains(tEq)) {
                throw new XsltStaticError("XTSE0660", "Duplicate override for template " + tName);
            }
            overriddenTemplates.add(tName);
            overriddenTemplates.add(tEq);
            TemplateRule target = PackageLinker.findTemplateInPackage(usedPkg, tEq);
            if (target == null) {
                throw new XsltStaticError("XTSE3058", "Overriding template not found in used package: " + tName);
            }
            if (target.name() != null) {
                overriddenTemplates.add(target.name());
                String targetEq = PackageExposeValidator.resolveComponentName(usedPkg.namespaces(), target.name());
                if (targetEq != null) overriddenTemplates.add(targetEq);
            }
            checkOverrideTargetVisibility(target.visibility(), "template", tName);

            String origName = tName + "_original_";
            ParseContext rewritten = PackageOriginalRewriter.rewriteIfContainsOriginal(store, ovEl, origName, context);
            if (!"abstract".equals(target.visibility()) && rewritten != null) {
                TemplateRule origTmpl = new TemplateRule(target.matchPattern(), target.patternAst(), target.priority(), target.mode(),
                        origName, target.body(), thisPrecedence, minImportPrecedence, LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet(),
                        target.asType(), target.xpathDefaultNamespace(), target.visibility(), target.contextItemAbsent(),
                        target.contextItemUse(), target.contextItemAs(), target.defaultCollation(), target.baseUri(),
                        target.backwardsCompatible(), target.declaringStylesheet(), target.explicitPriority());
                context.copyLocation(target, origTmpl);
                templates.add(origTmpl);
            }
            ParseContext ovContext = (rewritten != null ? rewritten : context)
                    .withInOverride(true).withDefaultMode(effMode).withPrecedence(thisPrecedence, minImportPrecedence);
            List<TemplateRule> ovTemplates = modelBuilder.parseTemplate(store, ovEl, effMode, thisPrecedence, minImportPrecedence, ovContext);
            if (!ovTemplates.isEmpty()) {
                validateTemplateOverrideSignature(target, ovTemplates.get(0), tName);
            }
            templates.addAll(ovTemplates);
        } else {
            String modeAttr = context.hasAttribute(store, ovEl, "mode") ? context.getAttribute(store, ovEl, "mode").trim() : null;
            if (modeAttr == null || modeAttr.isEmpty()) {
                if (effMode == null || effMode.isEmpty() || "#unnamed".equals(effMode) || "#default".equals(effMode)) {
                    throw new XsltStaticError("XTSE3440", "Cannot override unnamed or default mode in xsl:override");
                }
            } else {
                for (String mTok : modeAttr.split("\\s+")) {
                    if ("#unnamed".equals(mTok) || "#default".equals(mTok) || "#all".equals(mTok)) {
                        throw new XsltStaticError("XTSE3440", "Cannot override unnamed, default, or #all mode in xsl:override");
                    }
                    String resM = LoaderUtils.resolveModeQName(store, ovEl, mTok, effMode);
                    ModeDeclaration targetMode = PackageLinker.findModeInPackage(usedPkg, resM);
                    if (targetMode == null) {
                        throw new XsltStaticError("XTSE3058", "Mode '" + resM + "' not found in used package");
                    }
                    checkOverrideTargetVisibility(targetMode.visibility(), "mode", "'" + resM + "'");
                    declaredModeNames.add(resM);
                    declaredModeNames.add(targetMode.name());
                }
            }
            templates.addAll(modelBuilder.parseTemplate(store, ovEl, effMode, thisPrecedence, minImportPrecedence,
                    context.withInOverride(true).withDefaultMode(effMode).withPrecedence(thisPrecedence, minImportPrecedence).withDeclaredModeNames(declaredModeNames)));
        }
    }

    private static void validateTemplateOverrideSignature(TemplateRule target, TemplateRule ovTmpl, String tName) {
        SequenceType targetAs = target.asType() != null ? target.asType() : SequenceType.ANY;
        SequenceType ovAs = ovTmpl.asType() != null ? ovTmpl.asType() : SequenceType.ANY;
        if (!Objects.equals(targetAs, ovAs)) {
            throw new XsltStaticError("XTSE3070", "Return type of overriding template does not match overridden template: " + tName);
        }
        if (!Objects.equals(target.contextItemUse(), ovTmpl.contextItemUse())
                || !Objects.equals(target.contextItemAs(), ovTmpl.contextItemAs())) {
            throw new XsltStaticError("XTSE3070", "Context item declaration in overriding template does not match overridden template: " + tName);
        }
        List<ParamInstruction> targetParams = target.body() != null
                ? target.body().stream().filter(i -> i instanceof ParamInstruction).map(i -> (ParamInstruction) i).toList() : List.of();
        List<ParamInstruction> ovParams = ovTmpl.body() != null
                ? ovTmpl.body().stream().filter(i -> i instanceof ParamInstruction).map(i -> (ParamInstruction) i).toList() : List.of();
        Map<String, ParamInstruction> ovParamMap = new HashMap<>();
        for (ParamInstruction p : ovParams) ovParamMap.put(p.name(), p);

        for (ParamInstruction tp : targetParams) {
            ParamInstruction op = ovParamMap.get(tp.name());
            if (op == null) {
                if (!tp.tunnel()) {
                    throw new XsltStaticError("XTSE3070", "Non-tunnel param '" + tp.name() + "' in overridden template missing from overriding template: " + tName);
                }
            } else {
                if (tp.tunnel() != op.tunnel()) {
                    throw new XsltStaticError("XTSE3070", "Param tunnel mismatch for '" + tp.name() + "' in overriding template: " + tName);
                }
                if (!Objects.equals(tp.asType(), op.asType())) {
                    throw new XsltStaticError("XTSE3070", "Param type mismatch for '" + tp.name() + "' in overriding template: " + tName);
                }
            }
        }
        for (ParamInstruction op : ovParams) {
            ParamInstruction tp = targetParams.stream().filter(p -> p.name().equals(op.name())).findFirst().orElse(null);
            if (tp != null && tp.tunnel() != op.tunnel()) {
                throw new XsltStaticError("XTSE3070", "Param tunnel mismatch for '" + op.name() + "' in overriding template: " + tName);
            }
        }
    }

    private static void overrideVariable(FlatNodeStore store, int ovEl, Stylesheet usedPkg,
                                         List<VariableInstruction> globalVariables, ModelBuilder modelBuilder,
                                         ParseContext context, Set<String> overriddenVars) {
        String vName = context.getAttribute(store, ovEl, "name").trim();
        String vEq = LoaderUtils.resolveQName(store, ovEl, vName);
        if (overriddenVars.contains(vName) || overriddenVars.contains(vEq)) {
            throw new XsltStaticError("XTSE0580", "Duplicate override for variable " + vName);
        }
        overriddenVars.add(vName);
        overriddenVars.add(vEq);
        VariableInstruction target = PackageLinker.findVariableInPackage(usedPkg, vEq);
        if (target == null) {
            throw new XsltStaticError("XTSE3058", "Overriding variable not found in used package: " + vName);
        }
        overriddenVars.add(target.name());
        String tEq = PackageExposeValidator.resolveComponentName(usedPkg.namespaces(), target.name());
        if (tEq != null) overriddenVars.add(tEq);
        checkOverrideTargetVisibility(target.visibility(), "variable", vName);

        String origName = vName + "_original_";
        ParseContext rewritten = PackageOriginalRewriter.rewriteIfContainsOriginal(store, ovEl, origName, context);
        if (!"abstract".equals(target.visibility()) && rewritten != null) {
            VariableInstruction origVar = new VariableInstruction(origName, target.select(), target.selectAst(), target.body(),
                    target.asType(), target.visibility(), target.asTypeStr(), target.contextItemAbsent(),
                    target.baseUri(), target.backwardsCompatible(), target.required(), target.isParam(),
                    target.inScopeNamespaces(), target.xpathDefaultNamespace());
            context.copyLocation(target, origVar);
            globalVariables.add(origVar);
        }
        VariableInstruction ovVar = modelBuilder.parseVariable(store, ovEl, rewritten != null ? rewritten : context);
        if (target.asType() != null || ovVar.asType() != null) {
            if (target.asType() == null || ovVar.asType() == null || !Objects.equals(target.asType(), ovVar.asType())) {
                throw new XsltStaticError("XTSE3070", "Overriding variable type does not match overridden variable: " + vName);
            }
        }
        if (target.asTypeStr() != null || ovVar.asTypeStr() != null) {
            if (target.asTypeStr() == null || ovVar.asTypeStr() == null
                    || !LoaderUtils.resolveQName(store, ovEl, target.asTypeStr().trim())
                    .equals(LoaderUtils.resolveQName(store, ovEl, ovVar.asTypeStr().trim()))) {
                throw new XsltStaticError("XTSE3070", "Overriding variable declared type does not match overridden variable: " + vName);
            }
        }
        globalVariables.add(ovVar);
    }

    private static void overrideAttributeSet(FlatNodeStore store, int ovEl, Stylesheet usedPkg,
                                             int thisPrecedence, int minImportPrecedence,
                                             List<AttributeSetDefinition> attributeSets,
                                             Set<String> usedPkgPrivateAsNames, String pkgScopePrefix,
                                             ModelBuilder modelBuilder, ParseContext context, Set<String> overriddenAttrSets) {
        String asName = context.getAttribute(store, ovEl, "name").trim();
        String asEq = LoaderUtils.resolveQName(store, ovEl, asName);
        if (overriddenAttrSets.contains(asName) || overriddenAttrSets.contains(asEq)) {
            throw new XsltStaticError("XTSE3051", "Duplicate override for attribute-set " + asName);
        }
        overriddenAttrSets.add(asName);
        overriddenAttrSets.add(asEq);
        AttributeSetDefinition target = PackageLinker.findAttributeSetInPackage(usedPkg, asEq);
        if (target == null) {
            throw new XsltStaticError("XTSE3058", "Overriding attribute-set not found in used package: " + asName);
        }
        if (target.name() != null) {
            overriddenAttrSets.add(target.name());
            String targetEq = PackageExposeValidator.resolveComponentName(usedPkg.namespaces(), target.name());
            if (targetEq != null) overriddenAttrSets.add(targetEq);
        }
        checkOverrideTargetVisibility(target.visibility(), "attribute-set", asName);

        String origName = asName + "_original_";
        ParseContext rewritten = PackageOriginalRewriter.rewriteIfContainsOriginal(store, ovEl, origName, context);
        if (!"abstract".equals(target.visibility()) && rewritten != null) {
            List<String> targetUses = new ArrayList<>();
            if (target.useAttributeSets() != null) {
                for (String u : target.useAttributeSets()) {
                    targetUses.add(usedPkgPrivateAsNames.contains(u) ? pkgScopePrefix + u : u);
                }
            }
            attributeSets.add(new AttributeSetDefinition(origName, targetUses, target.attributes(), thisPrecedence, target.visibility(), target.streamable()));
        }
        ParseContext ovContext = (rewritten != null ? rewritten : context).withPrecedence(thisPrecedence, minImportPrecedence);
        attributeSets.add(modelBuilder.parseAttributeSet(store, ovEl, thisPrecedence, ovContext));
    }

    private static void checkOverrideTargetVisibility(String visibility, String kind, String name) {
        if ("final".equals(visibility) || "private".equals(visibility)) {
            throw new XsltStaticError("XTSE3060", "Cannot override " + visibility + " " + kind + ": " + name);
        }
    }

    private static int countFunctionParams(FlatNodeStore store, int ovEl, ParseContext context) {
        int arity = 0;
        for (int ch = store.getFirstChild(ovEl); ch != NodeStore.NULL_NODE; ch = store.getNextSibling(ch)) {
            if (context.isExcluded(ch)) continue;
            if (store.getNodeKind(ch) == NodeKind.ELEMENT && LoaderUtils.XSLT_NS.equals(store.getUri(ch)) && "param".equals(store.getLocalName(ch))) {
                arity++;
            }
        }
        return arity;
    }

    static double getTokenPriority(String tok) {
        if ("*".equals(tok)) return -0.5;
        if (tok.endsWith(":*") || tok.startsWith("*:")) return -0.25;
        if (tok.startsWith("Q{") && tok.endsWith("}*")) return -0.25;
        return 0.0;
    }

    private static String resolveAcceptToken(FlatNodeStore store, int elemId, String tok) {
        if ("*".equals(tok) || tok.startsWith("*:")) return tok;
        if (tok.endsWith(":*")) {
            String prefix = tok.substring(0, tok.indexOf(':'));
            String uri = store.getInScopeNamespaces(elemId).get(prefix);
            if (uri != null) return "Q{" + uri + "}*";
            throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accept names: " + prefix);
        }
        if (tok.contains("#")) {
            int hash = tok.indexOf('#');
            String fn = tok.substring(0, hash);
            String arity = tok.substring(hash + 1);
            if (fn.contains(":")) {
                String prefix = fn.substring(0, fn.indexOf(':'));
                String local = fn.substring(fn.indexOf(':') + 1);
                String uri = store.getInScopeNamespaces(elemId).get(prefix);
                if (uri != null) return "Q{" + uri + "}" + local + "#" + arity;
                throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accept names: " + prefix);
            }
            return tok;
        }
        if (tok.contains(":")) {
            String prefix = tok.substring(0, tok.indexOf(':'));
            String local = tok.substring(tok.indexOf(':') + 1);
            String uri = store.getInScopeNamespaces(elemId).get(prefix);
            if (uri != null) return "Q{" + uri + "}" + local;
            throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accept names: " + prefix);
        }
        return tok;
    }
}
