package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.xml.sax.InputSource;

import javax.xml.transform.URIResolver;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import de.lyca.dagny.runtime.error.XsltException;

import java.nio.charset.StandardCharsets;
import java.util.*;

public final class PackageLinker {
    private XsltLoader loader;

    public void setLoader(XsltLoader loader) {
        this.loader = loader;
    }

    public PackageLinker(PackageRegistry packageRegistry) {
        this(packageRegistry, null);
    }

    private final PackageRegistry packageRegistry;
    private final URIResolver uriResolver;

    public PackageLinker(PackageRegistry packageRegistry, URIResolver uriResolver) {
        this.packageRegistry = packageRegistry != null ? packageRegistry : new PackageRegistry();
        this.uriResolver = uriResolver;
    }

    public PackageRegistry getPackageRegistry() {
        return packageRegistry;
    }

    public void registerPackage(String uri, String version, Object source, String systemId) {
        packageRegistry.register(uri, version, source, systemId);
    }

    public void processUsePackage(FlatNodeStore store, int elemId, String defaultMode, int thisPrecedence, int minImportPrecedence,
                                  List<TemplateRule> templates, List<VariableInstruction> globalVariables,
                                  List<FunctionDefinition> functions, List<AttributeSetDefinition> attributeSets,
                                  List<ModeDeclaration> modes, String baseUri, Set<String> declaredFunctionKeys,
                                  Set<String> acceptedFunctions, Set<String> acceptedTemplates,
                                  Set<String> acceptedVariables, Set<String> acceptedAttributeSets,
                                  Set<String> acceptedModeNames, Set<String> declaredFunctions,
                                  Set<String> declaredTemplates, Set<String> declaredVariables,
                                  Set<String> declaredAttributeSets, Set<String> declaredModeNames,
                                  boolean isSecondaryPackage, Set<String> packageLoadingStack,
                                  InstructionBuilder instructionBuilder, ModelBuilder modelBuilder,
                                  UsedPackagePrivates usedPackagePrivates,
                                  ParseContext context) {
        processUsePackage(store, elemId, defaultMode, thisPrecedence, minImportPrecedence,
                templates, globalVariables, functions, attributeSets, modes, baseUri, declaredFunctionKeys,
                acceptedFunctions, acceptedTemplates, acceptedVariables, acceptedAttributeSets,
                acceptedModeNames, declaredFunctions, declaredTemplates, declaredVariables,
                declaredAttributeSets, declaredModeNames, isSecondaryPackage, packageLoadingStack,
                instructionBuilder, modelBuilder, usedPackagePrivates, context,
                new HashSet<>(), new HashSet<>(), new HashSet<>(), new HashSet<>());
    }

    public void processUsePackage(FlatNodeStore store, int elemId, String defaultMode, int thisPrecedence, int minImportPrecedence,
                                  List<TemplateRule> templates, List<VariableInstruction> globalVariables,
                                  List<FunctionDefinition> functions, List<AttributeSetDefinition> attributeSets,
                                  List<ModeDeclaration> modes, String baseUri, Set<String> declaredFunctionKeys,
                                  Set<String> acceptedFunctions, Set<String> acceptedTemplates,
                                  Set<String> acceptedVariables, Set<String> acceptedAttributeSets,
                                  Set<String> acceptedModeNames, Set<String> declaredFunctions,
                                  Set<String> declaredTemplates, Set<String> declaredVariables,
                                  Set<String> declaredAttributeSets, Set<String> declaredModeNames,
                                  boolean isSecondaryPackage, Set<String> packageLoadingStack,
                                  InstructionBuilder instructionBuilder, ModelBuilder modelBuilder,
                                  UsedPackagePrivates usedPackagePrivates,
                                  ParseContext context,
                                  Set<String> overriddenTemplates,
                                  Set<String> overriddenFuncs,
                                  Set<String> overriddenVars,
                                  Set<String> overriddenAttrSets) {
        processUsePackage(store, elemId, defaultMode, thisPrecedence, minImportPrecedence,
                templates, globalVariables, functions, attributeSets, modes, baseUri, declaredFunctionKeys,
                acceptedFunctions, acceptedTemplates, acceptedVariables, acceptedAttributeSets,
                acceptedModeNames, declaredFunctions, declaredTemplates, declaredVariables,
                declaredAttributeSets, declaredModeNames, isSecondaryPackage, packageLoadingStack,
                instructionBuilder, modelBuilder, usedPackagePrivates, context,
                overriddenTemplates, overriddenFuncs, overriddenVars, overriddenAttrSets,
                Map.of(), this.uriResolver, false);
    }

    public void processUsePackage(FlatNodeStore store, int elemId, String defaultMode, int thisPrecedence, int minImportPrecedence,
                                  List<TemplateRule> templates, List<VariableInstruction> globalVariables,
                                  List<FunctionDefinition> functions, List<AttributeSetDefinition> attributeSets,
                                  List<ModeDeclaration> modes, String baseUri, Set<String> declaredFunctionKeys,
                                  Set<String> acceptedFunctions, Set<String> acceptedTemplates,
                                  Set<String> acceptedVariables, Set<String> acceptedAttributeSets,
                                  Set<String> acceptedModeNames, Set<String> declaredFunctions,
                                  Set<String> declaredTemplates, Set<String> declaredVariables,
                                  Set<String> declaredAttributeSets, Set<String> declaredModeNames,
                                  boolean isSecondaryPackage, Set<String> packageLoadingStack,
                                  InstructionBuilder instructionBuilder, ModelBuilder modelBuilder,
                                  UsedPackagePrivates usedPackagePrivates,
                                  ParseContext context,
                                  Set<String> overriddenTemplates,
                                  Set<String> overriddenFuncs,
                                  Set<String> overriddenVars,
                                  Set<String> overriddenAttrSets,
                                  Map<String, Sequence> staticParameters,
                                  URIResolver uriResolver,
                                  boolean streamingFallback) {
        if (!context.hasAttribute(store, elemId, "name") || context.getAttribute(store, elemId, "name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:use-package must have a non-empty name attribute");
        }
        String pkgName = context.getAttribute(store, elemId, "name").trim();
        VersionRanges ranges = null;
        if (context.hasAttribute(store, elemId, "package-version")) {
            String pv = context.getAttribute(store, elemId, "package-version").trim();
            if (pv.isEmpty()) {
                throw new XsltStaticError("XTSE3000", "package-version on xsl:use-package cannot be empty");
            }
            ranges = VersionRanges.parse(pv);
        } else {
            ranges = new VersionRanges(List.of(new VersionRanges.AnyRange()));
        }

        List<AcceptDeclaration> accepts = new ArrayList<>();
        List<Integer> overrideElems = new ArrayList<>();
        Map<Integer, Integer> ovParentMap = new HashMap<>();

        for (int ch = store.getFirstChild(elemId); ch != NodeStore.NULL_NODE; ch = store.getNextSibling(ch)) {
            if (context.isExcluded(ch)) continue;
            if (store.getNodeKind(ch) != NodeKind.ELEMENT) continue;
            if (LoaderUtils.XSLT_NS.equals(store.getUri(ch))) {
                String chName = store.getLocalName(ch);
                if ("accept".equals(chName)) {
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
                    String[] rawTokens = names.split("\\s+");
                    List<String> resolvedTokens = new ArrayList<>();
                    for (String tok : rawTokens) {
                        if (!tok.isEmpty()) {
                            resolvedTokens.add(resolveAcceptToken(store, ch, tok));
                        }
                    }
                    String resolvedNames = String.join(" ", resolvedTokens);
                    accepts.add(new AcceptDeclaration(comp, resolvedNames, vis));
                } else if ("override".equals(chName)) {
                    for (int ovNode = store.getFirstChild(ch); ovNode != NodeStore.NULL_NODE; ovNode = store.getNextSibling(ovNode)) {
                        if (context.isExcluded(ovNode)) continue;
                        int kind = store.getNodeKind(ovNode);
                        if (kind == NodeKind.TEXT) {
                            String val = context.getText(store, ovNode);
                            if (val != null && !val.trim().isEmpty()) {
                                throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed inside xsl:override: " + val);
                            }
                            continue;
                        }
                        if (kind != NodeKind.ELEMENT) continue;
                        if (LoaderUtils.XSLT_NS.equals(store.getUri(ovNode))) {
                            String ovLocal = store.getLocalName(ovNode);
                            if (Set.of("function", "template", "variable", "param", "attribute-set").contains(ovLocal)) {
                                overrideElems.add(ovNode);
                                ovParentMap.put(ovNode, ch);
                            } else {
                                throw new XsltStaticError("XTSE0010", "Invalid child inside xsl:override: <xsl:" + ovLocal + ">");
                            }
                        } else {
                            throw new XsltStaticError("XTSE0010", "Literal result element not allowed inside xsl:override: " + store.getQName(ovNode));
                        }
                    }
                } else {
                    throw new XsltStaticError("XTSE0010", "Invalid child inside xsl:use-package: <xsl:" + chName + ">");
                }
            }
        }

        // Resolve used package
        Stylesheet usedPkg = resolvePackage(pkgName, ranges, baseUri, isSecondaryPackage, packageLoadingStack, staticParameters, uriResolver, streamingFallback);

        Set<String> usedPkgPrivateAsNames = new HashSet<>();
        for (AttributeSetDefinition asd : usedPkg.attributeSets()) {
            if ("private".equals(asd.visibility())) {
                usedPkgPrivateAsNames.add(asd.name());
                String asName = asd.name();
                if (asName.startsWith("Q{") && asName.contains("}")) {
                    usedPkgPrivateAsNames.add(asName.substring(asName.indexOf('}') + 1));
                } else {
                    int colon = asName.indexOf(':');
                    if (colon > 0) {
                        usedPkgPrivateAsNames.add(asName.substring(colon + 1));
                    }
                }
            }
        }
        String pkgScopePrefix = "##pkg_" + pkgName + "##";

        // Validate explicit names in xsl:accept (XTSE3030 / XTSE3040)
        for (AcceptDeclaration acc : accepts) {
            String[] tokens = acc.names().split("\\s+");
            for (String tok : tokens) {
                if (tok.isEmpty() || getTokenPriority(tok) < 0.0) continue;
                String comp = acc.component();
                if ("variable".equals(comp) || "*".equals(comp)) {
                    VariableInstruction vi = findVariableInPackage(usedPkg, tok);
                    if ("variable".equals(comp)) {
                        if (vi == null) throw new XsltStaticError("XTSE3030", "Component '" + tok + "' named in xsl:accept was not found in used package");
                        if ("private".equals(vi.visibility()) || "hidden".equals(vi.visibility())) {
                            throw new XsltStaticError("XTSE3040", "Component '" + tok + "' named in xsl:accept is private in used package");
                        }
                    }
                }
                if ("function".equals(comp) || "*".equals(comp)) {
                    int arity = -1;
                    String fName = tok;
                    if (tok.contains("#")) {
                        fName = tok.substring(0, tok.indexOf('#'));
                        arity = Integer.parseInt(tok.substring(tok.indexOf('#') + 1));
                    }
                    FunctionDefinition fd = findFunctionInPackage(usedPkg, fName, arity);
                    if ("function".equals(comp)) {
                        if (fd == null) throw new XsltStaticError("XTSE3030", "Component '" + tok + "' named in xsl:accept was not found in used package");
                        if ("private".equals(fd.visibility()) || "hidden".equals(fd.visibility())) {
                            throw new XsltStaticError("XTSE3040", "Component '" + tok + "' named in xsl:accept is private in used package");
                        }
                    }
                }
                if ("template".equals(comp) || "*".equals(comp)) {
                    TemplateRule tr = findTemplateInPackage(usedPkg, tok);
                    if ("template".equals(comp)) {
                        if (tr == null) throw new XsltStaticError("XTSE3030", "Component '" + tok + "' named in xsl:accept was not found in used package");
                        if ("private".equals(tr.visibility()) || "hidden".equals(tr.visibility())) {
                            throw new XsltStaticError("XTSE3040", "Component '" + tok + "' named in xsl:accept is private in used package");
                        }
                    }
                }
                if ("attribute-set".equals(comp) || "*".equals(comp)) {
                    AttributeSetDefinition asd = findAttributeSetInPackage(usedPkg, tok);
                    if ("attribute-set".equals(comp)) {
                        if (asd == null) throw new XsltStaticError("XTSE3030", "Component '" + tok + "' named in xsl:accept was not found in used package");
                        if ("private".equals(asd.visibility()) || "hidden".equals(asd.visibility())) {
                            throw new XsltStaticError("XTSE3040", "Component '" + tok + "' named in xsl:accept is private in used package");
                        }
                    }
                }
            }
        }

        // Check XTSE3051: explicit accept matching override
        for (int ovEl : overrideElems) {
            String ovLocal = store.getLocalName(ovEl);
            String rawName = context.getAttribute(store, ovEl, "name");
            rawName = rawName != null ? rawName.trim() : "";
            String ovComp = switch (ovLocal) {
                case "function" -> "function";
                case "template" -> "template";
                case "variable" -> "variable";
                case "attribute-set" -> "attribute-set";
                default -> "";
            };
            int arity = 0;
            if ("function".equals(ovLocal)) {
                for (int ch = store.getFirstChild(ovEl); ch != NodeStore.NULL_NODE; ch = store.getNextSibling(ch)) {
                    if (context.isExcluded(ch)) continue;
                    if (store.getNodeKind(ch) == NodeKind.ELEMENT && LoaderUtils.XSLT_NS.equals(store.getUri(ch)) && "param".equals(store.getLocalName(ch))) {
                        arity++;
                    }
                }
            }
            String qname = LoaderUtils.resolveQName(store, ovEl, rawName);
            for (AcceptDeclaration ad : accepts) {
                if ((ad.matches(ovComp, qname, arity) && ad.getPriority(ovComp, qname, arity) >= 0.0)
                        || (ad.matches(ovComp, rawName, arity) && ad.getPriority(ovComp, rawName, arity) >= 0.0)) {
                    throw new XsltStaticError("XTSE3051", "Component overridden in xsl:override cannot be explicitly named in xsl:accept: " + rawName);
                }
            }
        }

        // Modes:
        for (ModeDeclaration md : usedPkg.modes()) {
            String vis = md.visibility();
            if (vis == null || "private".equals(vis)) continue;
            String effectiveVis = applyAccepts(accepts, "mode", md.name(), 0, vis);
            if ("hidden".equals(effectiveVis)) continue;
            String mEq = md.name();
            if (declaredModeNames.contains(mEq)) {
                throw new XsltStaticError("XTSE3050", "Accepted mode collides with declared mode: " + mEq);
            }
            if (!acceptedModeNames.add(mEq)) {
                throw new XsltStaticError("XTSE3050", "Duplicate accepted mode from used package: " + mEq);
            }
            modes.add(md.withVisibility(effectiveVis));
            declaredModeNames.add(mEq);
            declaredModeNames.add(md.name());
        }
        context = context.withDeclaredModeNames(declaredModeNames);

        // Process overrides
        if (overriddenFuncs == null) overriddenFuncs = new HashSet<>();
        if (overriddenTemplates == null) overriddenTemplates = new HashSet<>();
        if (overriddenVars == null) overriddenVars = new HashSet<>();
        if (overriddenAttrSets == null) overriddenAttrSets = new HashSet<>();

        for (int ovEl : overrideElems) {
            String ovLocal = store.getLocalName(ovEl);
            int parentOverride = ovParentMap.getOrDefault(ovEl, NodeStore.NULL_NODE);
            String ovDefMode = parentOverride != NodeStore.NULL_NODE && context.hasAttribute(store, parentOverride, "default-mode")
                    ? LoaderUtils.resolveModeQName(store, parentOverride, context.getAttribute(store, parentOverride, "default-mode").trim(), defaultMode)
                    : null;
            String effMode = ovDefMode != null ? ovDefMode : defaultMode;

            if ("function".equals(ovLocal)) {
                String fName = context.getAttribute(store, ovEl, "name").trim();
                int arity = 0;
                for (int ch = store.getFirstChild(ovEl); ch != NodeStore.NULL_NODE; ch = store.getNextSibling(ch)) {
                    if (context.isExcluded(ch)) continue;
                    if (store.getNodeKind(ch) == NodeKind.ELEMENT && LoaderUtils.XSLT_NS.equals(store.getUri(ch)) && "param".equals(store.getLocalName(ch))) {
                        arity++;
                    }
                }
                String key = fName + "#" + arity;
                String eqName = LoaderUtils.resolveQName(store, ovEl, fName);
                String eqKey = eqName + "#" + arity;
                if (overriddenFuncs.contains(key) || overriddenFuncs.contains(eqKey)) {
                    throw new XsltStaticError("XTSE0770", "Duplicate override for function " + key);
                }
                overriddenFuncs.add(key);
                overriddenFuncs.add(eqKey);
                FunctionDefinition target = findFunctionInPackage(usedPkg, eqName, arity);
                if (target == null) {
                    throw new XsltStaticError("XTSE3058", "Overriding function not found in used package: " + key);
                }
                overriddenFuncs.add(target.name() + "#" + arity);
                if (target.namespaceUri() != null && !target.namespaceUri().isEmpty()) {
                    overriddenFuncs.add("Q{" + target.namespaceUri() + "}" + LoaderUtils.extractLocalName(target.name()) + "#" + arity);
                }
                if ("final".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override final function: " + key);
                }
                if ("private".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override private function: " + key);
                }
                String ovNewEachTime = context.hasAttribute(store, ovEl, "new-each-time") ? context.getAttribute(store, ovEl, "new-each-time").trim() : "maybe";
                if (!java.util.Objects.equals(target.newEachTime(), ovNewEachTime)) {
                    throw new XsltStaticError("XTSE3070", "Overriding function new-each-time does not match overridden function: " + key);
                }
                boolean ovCached = "yes".equals(context.getAttribute(store, ovEl, "cache") != null ? context.getAttribute(store, ovEl, "cache").trim() : null) || "true".equals(context.getAttribute(store, ovEl, "cache") != null ? context.getAttribute(store, ovEl, "cache").trim() : null);
                if (target.cached() != ovCached) {
                    throw new XsltStaticError("XTSE3070", "Overriding function cache does not match overridden function: " + key);
                }

                String origName = fName + "_original_";
                boolean hasOrig = containsOriginal(store, ovEl, context);
                ParseContext ovContext = context;
                if (hasOrig) {
                    Map<Integer, Map<String, String>> attrOverrides = context.attributeOverrides() != null ? new HashMap<>(context.attributeOverrides()) : new HashMap<>();
                    Map<Integer, String> textOverrides = context.textOverrides() != null ? new HashMap<>(context.textOverrides()) : new HashMap<>();
                    rewriteOriginalInElement(store, ovEl, origName, attrOverrides, textOverrides, context);
                    ovContext = context.withAttributeOverrides(attrOverrides).withTextOverrides(textOverrides);
                }
                if (!"abstract".equals(target.visibility()) && hasOrig) {
                    FunctionDefinition origCopy = new FunctionDefinition(origName, target.namespaceUri(), target.asType(), target.visibility(), target.params(), target.body(), target.asSequenceType(), target.declaredVisibility(), target.cached(), target.newEachTime(), target.declaringStylesheet(), target.streamability());
                    functions.add(origCopy);
                }
                FunctionDefinition ovFunc = modelBuilder.parseFunction(store, ovEl, ovContext);
                if (!declaredFunctionKeys.add(key)) {
                    throw new XsltStaticError("XTSE0770", "Duplicate function declaration: " + key);
                }
                if (target.asType() != null && ovFunc.asType() != null && !target.asType().equals(ovFunc.asType())) {
                    throw new XsltStaticError("XTSE3070", "Overriding function return type does not match overridden function: " + key);
                }
                if (target.params() != null && ovFunc.params() != null) {
                    for (int p = 0; p < Math.min(target.params().size(), ovFunc.params().size()); p++) {
                        de.lyca.dagny.runtime.type.SequenceType tType = target.params().get(p).asType();
                        de.lyca.dagny.runtime.type.SequenceType oType = ovFunc.params().get(p).asType();
                        if (tType != null && oType != null && !java.util.Objects.equals(tType, oType)) {
                            throw new XsltStaticError("XTSE3070", "Overriding function param type does not match overridden function: " + key);
                        }
                    }
                }
                functions.add(ovFunc);
            } else if ("template".equals(ovLocal)) {
                String tName = context.hasAttribute(store, ovEl, "name") ? context.getAttribute(store, ovEl, "name").trim() : "";
                if (!tName.isEmpty()) {
                    String tEq = LoaderUtils.resolveQName(store, ovEl, tName);
                    if (overriddenTemplates.contains(tName) || overriddenTemplates.contains(tEq)) {
                        throw new XsltStaticError("XTSE0660", "Duplicate override for template " + tName);
                    }
                    overriddenTemplates.add(tName);
                    overriddenTemplates.add(tEq);
                    TemplateRule target = findTemplateInPackage(usedPkg, tEq);
                    if (target == null) {
                        throw new XsltStaticError("XTSE3058", "Overriding template not found in used package: " + tName);
                    }
                    if (target.name() != null) {
                        overriddenTemplates.add(target.name());
                        String targetEq = resolveComponentName(usedPkg.namespaces(), target.name());
                        if (targetEq != null) overriddenTemplates.add(targetEq);
                    }
                    if ("final".equals(target.visibility())) {
                        throw new XsltStaticError("XTSE3060", "Cannot override final template: " + tName);
                    }
                    if ("private".equals(target.visibility())) {
                        throw new XsltStaticError("XTSE3060", "Cannot override private template: " + tName);
                    }
                    String origName = tName + "_original_";
                    boolean hasOrig = containsOriginal(store, ovEl, context);
                    ParseContext ovContext = context;
                    if (hasOrig) {
                        Map<Integer, Map<String, String>> attrOverrides = context.attributeOverrides() != null ? new HashMap<>(context.attributeOverrides()) : new HashMap<>();
                        Map<Integer, String> textOverrides = context.textOverrides() != null ? new HashMap<>(context.textOverrides()) : new HashMap<>();
                        rewriteOriginalInElement(store, ovEl, origName, attrOverrides, textOverrides, context);
                        ovContext = context.withAttributeOverrides(attrOverrides).withTextOverrides(textOverrides);
                    }
                    if (!"abstract".equals(target.visibility()) && hasOrig) {
                        TemplateRule origCopy = new TemplateRule(target.matchPattern(), target.patternAst(), target.priority(), target.mode(), origName, target.body(), thisPrecedence, minImportPrecedence, LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet(), target.asType(), target.xpathDefaultNamespace(), target.visibility(), target.contextItemAbsent(), target.contextItemUse(), target.contextItemAs(), target.defaultCollation(), target.baseUri(), target.backwardsCompatible(), target.declaringStylesheet(), target.explicitPriority());
                        templates.add(origCopy);
                    }

                    List<TemplateRule> ovTemplates = modelBuilder.parseTemplate(store, ovEl, effMode, thisPrecedence, minImportPrecedence, ovContext.withInOverride(true).withDefaultMode(effMode).withPrecedence(thisPrecedence, minImportPrecedence));
                    if (!ovTemplates.isEmpty()) {
                        TemplateRule ovTmpl = ovTemplates.get(0);
                        if (!java.util.Objects.equals(target.contextItemUse(), ovTmpl.contextItemUse()) ||
                                !java.util.Objects.equals(target.contextItemAs(), ovTmpl.contextItemAs())) {
                            throw new XsltStaticError("XTSE3070", "Context item declaration in overriding template does not match overridden template: " + tName);
                        }
                        List<ParamInstruction> targetParams = target.body() != null ? target.body().stream().filter(i -> i instanceof ParamInstruction).map(i -> (ParamInstruction) i).toList() : List.of();
                        List<ParamInstruction> ovParams = ovTmpl.body() != null ? ovTmpl.body().stream().filter(i -> i instanceof ParamInstruction).map(i -> (ParamInstruction) i).toList() : List.of();
                        Map<String, ParamInstruction> ovParamMap = new HashMap<>();
                        for (ParamInstruction p : ovParams) {
                            ovParamMap.put(p.name(), p);
                        }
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
                                if (!java.util.Objects.equals(tp.asType(), op.asType())) {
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
                            ModeDeclaration targetMode = findModeInPackage(usedPkg, resM);
                            if (targetMode == null) {
                                throw new XsltStaticError("XTSE3058", "Mode '" + resM + "' not found in used package");
                            }
                            if ("final".equals(targetMode.visibility())) {
                                throw new XsltStaticError("XTSE3060", "Cannot override final mode '" + resM + "'");
                            }
                            if ("private".equals(targetMode.visibility())) {
                                throw new XsltStaticError("XTSE3060", "Cannot override private mode '" + resM + "'");
                            }
                            declaredModeNames.add(resM);
                            declaredModeNames.add(targetMode.name());
                        }
                    }
                    
                    List<TemplateRule> ovTemplates = modelBuilder.parseTemplate(store, ovEl, effMode, thisPrecedence, minImportPrecedence, context.withInOverride(true).withDefaultMode(effMode).withPrecedence(thisPrecedence, minImportPrecedence).withDeclaredModeNames(declaredModeNames));
                    templates.addAll(ovTemplates);
                }
            } else if ("variable".equals(ovLocal) || "param".equals(ovLocal)) {
                String vName = context.getAttribute(store, ovEl, "name").trim();
                String vEq = LoaderUtils.resolveQName(store, ovEl, vName);
                if (overriddenVars.contains(vName) || overriddenVars.contains(vEq)) {
                    throw new XsltStaticError("XTSE0580", "Duplicate override for variable " + vName);
                }
                overriddenVars.add(vName);
                overriddenVars.add(vEq);
                VariableInstruction target = findVariableInPackage(usedPkg, vEq);
                if (target == null) {
                    throw new XsltStaticError("XTSE3058", "Overriding variable not found in used package: " + vName);
                }
                overriddenVars.add(target.name());
                String tEq = resolveComponentName(usedPkg.namespaces(), target.name());
                if (tEq != null) overriddenVars.add(tEq);
                if ("final".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override final variable: " + vName);
                }
                if ("private".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override private variable: " + vName);
                }
                String origName = vName + "_original_";
                boolean hasOrig = containsOriginal(store, ovEl, context);
                ParseContext ovContext = context;
                if (hasOrig) {
                    Map<Integer, Map<String, String>> attrOverrides = context.attributeOverrides() != null ? new HashMap<>(context.attributeOverrides()) : new HashMap<>();
                    Map<Integer, String> textOverrides = context.textOverrides() != null ? new HashMap<>(context.textOverrides()) : new HashMap<>();
                    rewriteOriginalInElement(store, ovEl, origName, attrOverrides, textOverrides, context);
                    ovContext = context.withAttributeOverrides(attrOverrides).withTextOverrides(textOverrides);
                }
                if (!"abstract".equals(target.visibility()) && hasOrig) {
                    VariableInstruction origCopy = new VariableInstruction(origName, target.select(), target.selectAst(), target.body(), target.asType(), target.visibility(), target.asTypeStr(), target.contextItemAbsent(), target.baseUri(), target.backwardsCompatible(), target.required(), target.isParam(), target.inScopeNamespaces(), target.xpathDefaultNamespace());
                    globalVariables.add(origCopy);
                }

                VariableInstruction ovVar = modelBuilder.parseVariable(store, ovEl, ovContext);
                if (target.asType() != null || ovVar.asType() != null) {
                    if (target.asType() == null || ovVar.asType() == null || !java.util.Objects.equals(target.asType(), ovVar.asType())) {
                        throw new XsltStaticError("XTSE3070", "Overriding variable type does not match overridden variable: " + vName);
                    }
                }
                if (target.asTypeStr() != null || ovVar.asTypeStr() != null) {
                    if (target.asTypeStr() == null || ovVar.asTypeStr() == null) {
                        throw new XsltStaticError("XTSE3070", "Overriding variable declared type does not match overridden variable: " + vName);
                    }
                    String tType = LoaderUtils.resolveQName(store, ovEl, target.asTypeStr().trim());
                    String oType = LoaderUtils.resolveQName(store, ovEl, ovVar.asTypeStr().trim());
                    if (!tType.equals(oType)) {
                        throw new XsltStaticError("XTSE3070", "Overriding variable declared type does not match overridden variable: " + vName);
                    }
                }
                globalVariables.add(ovVar);
            } else if ("attribute-set".equals(ovLocal)) {
                String asName = context.getAttribute(store, ovEl, "name").trim();
                String asEq = LoaderUtils.resolveQName(store, ovEl, asName);
                if (overriddenAttrSets.contains(asName) || overriddenAttrSets.contains(asEq)) {
                    throw new XsltStaticError("XTSE3051", "Duplicate override for attribute-set " + asName);
                }
                overriddenAttrSets.add(asName);
                overriddenAttrSets.add(asEq);
                AttributeSetDefinition target = findAttributeSetInPackage(usedPkg, asEq);
                if (target == null) {
                    throw new XsltStaticError("XTSE3058", "Overriding attribute-set not found in used package: " + asName);
                }
                if (target.name() != null) {
                    overriddenAttrSets.add(target.name());
                    String targetEq = resolveComponentName(usedPkg.namespaces(), target.name());
                    if (targetEq != null) overriddenAttrSets.add(targetEq);
                }
                if ("final".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override final attribute-set: " + asName);
                }
                if ("private".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override private attribute-set: " + asName);
                }
                String origName = asName + "_original_";
                boolean hasOrig = containsOriginal(store, ovEl, context);
                ParseContext ovContext = context;
                if (hasOrig) {
                    Map<Integer, Map<String, String>> attrOverrides = context.attributeOverrides() != null ? new HashMap<>(context.attributeOverrides()) : new HashMap<>();
                    Map<Integer, String> textOverrides = context.textOverrides() != null ? new HashMap<>(context.textOverrides()) : new HashMap<>();
                    rewriteOriginalInElement(store, ovEl, origName, attrOverrides, textOverrides, context);
                    ovContext = context.withAttributeOverrides(attrOverrides).withTextOverrides(textOverrides);
                }
                if (!"abstract".equals(target.visibility()) && hasOrig) {
                    List<String> targetUses = new ArrayList<>();
                    if (target.useAttributeSets() != null) {
                        for (String u : target.useAttributeSets()) {
                            if (usedPkgPrivateAsNames.contains(u)) {
                                targetUses.add(pkgScopePrefix + u);
                            } else {
                                targetUses.add(u);
                            }
                        }
                    }
                    AttributeSetDefinition origCopy = new AttributeSetDefinition(origName, targetUses, target.attributes(), thisPrecedence, target.visibility(), target.streamable());
                    attributeSets.add(origCopy);
                }
                AttributeSetDefinition ovAs = modelBuilder.parseAttributeSet(store, ovEl, thisPrecedence, ovContext.withPrecedence(thisPrecedence, minImportPrecedence));
                attributeSets.add(ovAs);
            }
        }

        // Import non-overridden components from usedPkg
        // Functions:
        for (FunctionDefinition fd : usedPkg.functions()) {
            int arity = fd.params() != null ? fd.params().size() : 0;
            String key = fd.name() + "#" + arity;
            String eqKey = (fd.namespaceUri() != null && !fd.namespaceUri().isEmpty() ? "Q{" + fd.namespaceUri() + "}" : "") + LoaderUtils.extractLocalName(fd.name()) + "#" + arity;
            if (overriddenFuncs.contains(key) || overriddenFuncs.contains(eqKey)) continue;
            String vis = fd.visibility();
            if ("private".equals(vis)) {
                functions.add(new FunctionDefinition(fd.name(), fd.namespaceUri(), fd.asType(), fd.visibility(), fd.params(), fd.body(), fd.asSequenceType(), fd.declaredVisibility(), fd.cached(), fd.newEachTime(), usedPkg, fd.streamability()));
                if (usedPackagePrivates != null) {
                    String local = LoaderUtils.extractLocalName(fd.name());
                    if (fd.namespaceUri() != null && !fd.namespaceUri().isEmpty()) {
                        usedPackagePrivates.functions().add("Q{" + fd.namespaceUri() + "}" + local + "#" + arity);
                    } else {
                        usedPackagePrivates.functions().add(local + "#" + arity);
                    }
                }
                continue;
            }
            if ("hidden".equals(vis)) {
                continue;
            }
            if (vis == null) continue;
            String funcQName = "Q{" + fd.namespaceUri() + "}" + LoaderUtils.extractLocalName(fd.name());
            String effectiveVis = applyAccepts(accepts, "function", funcQName, arity, vis);
            if ("hidden".equals(effectiveVis)) {
                if ("abstract".equals(vis)) {
                    functions.add(new FunctionDefinition(fd.name(), fd.namespaceUri(), fd.asType(), "abstract", fd.params(), fd.body(), fd.asSequenceType(), "abstract", fd.cached(), fd.newEachTime(), fd.declaringStylesheet(), fd.streamability()));
                }
                continue;
            }
            String fKey = funcQName + "#" + arity;
            if (declaredFunctions.contains(fKey)) {
                throw new XsltStaticError("XTSE3050", "Accepted function collides with declared function: " + fKey);
            }
            if (!acceptedFunctions.add(fKey)) {
                throw new XsltStaticError("XTSE3050", "Duplicate accepted function from used package: " + fKey);
            }
            functions.add(new FunctionDefinition(fd.name(), fd.namespaceUri(), fd.asType(), effectiveVis, fd.params(), fd.body(), fd.asSequenceType(), fd.declaredVisibility(), fd.cached(), fd.newEachTime(), usedPkg, fd.streamability()));
        }

        // Templates:
        for (TemplateRule tr : usedPkg.templates()) {
            if (tr.name() != null && !tr.name().isEmpty()) {
                if (isMaskedTemplate(tr, usedPkg.templates())) continue;
                String trEq = resolveComponentName(usedPkg.namespaces(), tr.name());
                if (overriddenTemplates.contains(tr.name()) || (trEq != null && overriddenTemplates.contains(trEq))) continue;
                String vis = tr.visibility();
                if ("private".equals(vis)) {
                    templates.add(new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(), thisPrecedence - 1, minImportPrecedence, LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(), tr.xpathDefaultNamespace(), "private", tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(), tr.defaultCollation(), tr.baseUri(), tr.backwardsCompatible(), usedPkg, tr.explicitPriority(), tr.inScopeNamespaces()));
                    if (tr.name() != null && usedPackagePrivates != null) {
                        if (tr.name().startsWith("Q{") && tr.name().contains("}")) {
                            usedPackagePrivates.templates().add(tr.name());
                            usedPackagePrivates.templates().add(tr.name().substring(tr.name().indexOf('}') + 1));
                        } else {
                            int colon = tr.name().indexOf(':');
                            if (colon > 0) {
                                String pfx = tr.name().substring(0, colon);
                                String local = tr.name().substring(colon + 1);
                                String uri = LoaderUtils.lookupNamespaceUri(store, elemId, pfx);
                                if (uri != null && !uri.isEmpty()) {
                                    usedPackagePrivates.templates().add("Q{" + uri + "}" + local);
                                }
                                usedPackagePrivates.templates().add(local);
                            } else {
                                usedPackagePrivates.templates().add(tr.name());
                            }
                        }
                    }
                    continue;
                }
                if ("hidden".equals(vis)) {
                    continue;
                }
                if (vis == null) continue;
                String effectiveVis = applyAccepts(accepts, "template", tr.name(), 0, vis);
                if ("hidden".equals(effectiveVis)) {
                    templates.add(new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(), thisPrecedence - 1, minImportPrecedence, LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(), tr.xpathDefaultNamespace(), "hidden", tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(), tr.defaultCollation(), tr.baseUri(), tr.backwardsCompatible(), usedPkg, tr.explicitPriority(), tr.inScopeNamespaces()));
                    if (tr.name() != null && usedPackagePrivates != null) {
                        if (tr.name().startsWith("Q{") && tr.name().contains("}")) {
                            usedPackagePrivates.templates().add(tr.name());
                            usedPackagePrivates.templates().add(tr.name().substring(tr.name().indexOf("}") + 1));
                        } else {
                            int colon = tr.name().indexOf(":");
                            if (colon > 0) {
                                String pfx = tr.name().substring(0, colon);
                                String local = tr.name().substring(colon + 1);
                                String uri = LoaderUtils.lookupNamespaceUri(store, elemId, pfx);
                                if (uri != null && !uri.isEmpty()) {
                                    usedPackagePrivates.templates().add("Q{" + uri + "}" + local);
                                }
                                usedPackagePrivates.templates().add(local);
                            } else {
                                usedPackagePrivates.templates().add(tr.name());
                            }
                        }
                    }
                    continue;
                }
                String tEq = tr.name();
                if (declaredTemplates.contains(tEq)) {
                    throw new XsltStaticError("XTSE3050", "Accepted template collides with declared template: " + tEq);
                }
                if (!acceptedTemplates.add(tEq)) {
                    throw new XsltStaticError("XTSE3050", "Duplicate accepted template from used package: " + tEq);
                }
                templates.add(new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(), thisPrecedence - 1, minImportPrecedence, LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(), tr.xpathDefaultNamespace(), effectiveVis, tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(), tr.defaultCollation(), tr.baseUri(), tr.backwardsCompatible(), usedPkg, tr.explicitPriority(), tr.inScopeNamespaces()));
            } else if (tr.matchPattern() != null) {
                String mode = tr.mode();
                if (mode == null || mode.isEmpty() || "#default".equals(mode) || "#unnamed".equals(mode)) {
                    templates.add(new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(), thisPrecedence - 1, minImportPrecedence, LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(), tr.xpathDefaultNamespace(), "private", tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(), tr.defaultCollation(), tr.baseUri(), tr.backwardsCompatible(), usedPkg, tr.explicitPriority(), tr.inScopeNamespaces()));
                    continue;
                }
                ModeDeclaration md = findModeInPackage(usedPkg, mode);
                if (md != null && ("public".equals(md.visibility()) || "final".equals(md.visibility()))) {
                    String effectiveVis = applyAccepts(accepts, "mode", mode, 0, md.visibility());
                    if (!"hidden".equals(effectiveVis)) {
                        templates.add(new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(), thisPrecedence - 1, minImportPrecedence, LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(), tr.xpathDefaultNamespace(), effectiveVis, tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(), tr.defaultCollation(), tr.baseUri(), tr.backwardsCompatible(), usedPkg, tr.explicitPriority(), tr.inScopeNamespaces()));
                    }
                }
            }
        }

        // Global variables:
        for (VariableInstruction vi : usedPkg.globalVariables()) {
            String viEq = resolveComponentName(usedPkg.namespaces(), vi.name());
            if (overriddenVars.contains(vi.name()) || (viEq != null && overriddenVars.contains(viEq))) continue;
            String vis = vi.visibility();
            if ("private".equals(vis)) {
                globalVariables.add(new VariableInstruction(vi.name(), vi.select(), vi.selectAst(), vi.body(), vi.asType(), vi.visibility(), vi.asTypeStr(), true, vi.baseUri(), vi.backwardsCompatible(), vi.required(), vi.isParam(), vi.inScopeNamespaces(), vi.xpathDefaultNamespace()));
                if (usedPackagePrivates != null) {
                    String vName = vi.name();
                    if (vName.startsWith("Q{") && vName.contains("}")) {
                        usedPackagePrivates.variables().add(vName);
                        usedPackagePrivates.variables().add(vName.substring(vName.indexOf('}') + 1));
                    } else {
                        int colon = vName.indexOf(':');
                        if (colon > 0) {
                            String pfx = vName.substring(0, colon);
                            String local = vName.substring(colon + 1);
                            String uri = LoaderUtils.lookupNamespaceUri(store, elemId, pfx);
                            if (uri != null && !uri.isEmpty()) {
                                usedPackagePrivates.variables().add("Q{" + uri + "}" + local);
                            }
                            usedPackagePrivates.variables().add(local);
                        } else {
                            usedPackagePrivates.variables().add(vName);
                        }
                    }
                }
                continue;
            }
            if ("hidden".equals(vis)) {
                continue;
            }
            if (vis == null) continue;
            String effectiveVis = applyAccepts(accepts, "variable", vi.name(), 0, vis);
            if ("hidden".equals(effectiveVis)) {
                if ("abstract".equals(vis)) {
                    globalVariables.add(new VariableInstruction(vi.name(), vi.select(), vi.selectAst(), vi.body(), vi.asType(), "abstract", vi.asTypeStr(), vi.contextItemAbsent(), vi.baseUri(), vi.backwardsCompatible(), vi.required(), vi.isParam(), vi.inScopeNamespaces(), vi.xpathDefaultNamespace()));
                }
                continue;
            }
            String vEq = vi.name();
            if (declaredVariables.contains(vEq)) {
                throw new XsltStaticError("XTSE3050", "Accepted variable collides with declared variable: " + vEq);
            }
            if (!acceptedVariables.add(vEq)) {
                throw new XsltStaticError("XTSE3050", "Duplicate accepted variable from used package: " + vEq);
            }
            globalVariables.add(new VariableInstruction(vi.name(), vi.select(), vi.selectAst(), vi.body(), vi.asType(), effectiveVis, vi.asTypeStr(), true, vi.baseUri(), vi.backwardsCompatible(), vi.required(), vi.isParam(), vi.inScopeNamespaces(), vi.xpathDefaultNamespace()));
        }

        // Attribute sets:
        Set<String> thisPkgAcceptedAttributeSets = new HashSet<>();
        for (AttributeSetDefinition asd : usedPkg.attributeSets()) {
            String asdEq = resolveComponentName(usedPkg.namespaces(), asd.name());
            if (overriddenAttrSets.contains(asd.name()) || (asdEq != null && overriddenAttrSets.contains(asdEq))) continue;
            String vis = asd.visibility();
            List<String> rewrittenUses = new ArrayList<>();
            if (asd.useAttributeSets() != null) {
                for (String u : asd.useAttributeSets()) {
                    if (usedPkgPrivateAsNames.contains(u)) {
                        rewrittenUses.add(pkgScopePrefix + u);
                    } else {
                        rewrittenUses.add(u);
                    }
                }
            }
            if ("private".equals(vis)) {
                attributeSets.add(new AttributeSetDefinition(pkgScopePrefix + asd.name(), rewrittenUses, asd.attributes(), asd.importPrecedence(), asd.visibility(), asd.streamable()));
                if (usedPackagePrivates != null) {
                    String asName = asd.name();
                    if (asName.startsWith("Q{") && asName.contains("}")) {
                        usedPackagePrivates.attributeSets().add(asName);
                        usedPackagePrivates.attributeSets().add(asName.substring(asName.indexOf('}') + 1));
                    } else {
                        int colon = asName.indexOf(':');
                        if (colon > 0) {
                            String pfx = asName.substring(0, colon);
                            String local = asName.substring(colon + 1);
                            String uri = LoaderUtils.lookupNamespaceUri(store, elemId, pfx);
                            if (uri != null && !uri.isEmpty()) {
                                usedPackagePrivates.attributeSets().add("Q{" + uri + "}" + local);
                            }
                            usedPackagePrivates.attributeSets().add(local);
                        } else {
                            usedPackagePrivates.attributeSets().add(asName);
                        }
                    }
                }
                continue;
            }
            if ("hidden".equals(vis)) {
                continue;
            }
            if (vis == null) continue;
            String effectiveVis = applyAccepts(accepts, "attribute-set", asd.name(), 0, vis);
            if ("hidden".equals(effectiveVis)) {
                if ("abstract".equals(vis)) {
                    attributeSets.add(new AttributeSetDefinition(asd.name(), rewrittenUses, asd.attributes(), thisPrecedence - 1, "abstract", asd.streamable()));
                }
                continue;
            }
            String asEq = asd.name();
            if (declaredAttributeSets.contains(asEq)) {
                throw new XsltStaticError("XTSE3050", "Accepted attribute-set collides with declared attribute-set: " + asEq);
            }
            if (!thisPkgAcceptedAttributeSets.contains(asEq)) {
                if (!acceptedAttributeSets.add(asEq)) {
                    throw new XsltStaticError("XTSE3050", "Duplicate accepted attribute-set from used package: " + asEq);
                }
                thisPkgAcceptedAttributeSets.add(asEq);
            }
            attributeSets.add(new AttributeSetDefinition(asd.name(), rewrittenUses, asd.attributes(), thisPrecedence - 1, effectiveVis, asd.streamable()));
        }


    }



    private static double getTokenPriority(String tok) {
        if ("*".equals(tok)) {
            return -0.5;
        }
        if (tok.endsWith(":*") || tok.startsWith("*:")) {
            return -0.25;
        }
        if (tok.startsWith("Q{") && tok.endsWith("}*")) {
            return -0.25;
        }
        return 0.0;
    }

    private String resolveAcceptToken(FlatNodeStore store, int elemId, String tok) {
        if ("*".equals(tok)) return "*";
        if (tok.endsWith(":*")) {
            String prefix = tok.substring(0, tok.indexOf(':'));
            String uri = store.getInScopeNamespaces(elemId).get(prefix);
            if (uri != null) {
                return "Q{" + uri + "}*";
            }
            throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accept names: " + prefix);
        }
        if (tok.startsWith("*:")) {
            return tok;
        }
        if (tok.contains("#")) {
            int hash = tok.indexOf('#');
            String fn = tok.substring(0, hash);
            String arity = tok.substring(hash + 1);
            if (fn.contains(":")) {
                String prefix = fn.substring(0, fn.indexOf(':'));
                String local = fn.substring(fn.indexOf(':') + 1);
                String uri = store.getInScopeNamespaces(elemId).get(prefix);
                if (uri != null) {
                    return "Q{" + uri + "}" + local + "#" + arity;
                }
                throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accept names: " + prefix);
            }
            return tok;
        }
        if (tok.contains(":")) {
            String prefix = tok.substring(0, tok.indexOf(':'));
            String local = tok.substring(tok.indexOf(':') + 1);
            String uri = store.getInScopeNamespaces(elemId).get(prefix);
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            }
            throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accept names: " + prefix);
        }
        return tok;
    }

    private String applyAccepts(List<AcceptDeclaration> accepts, String compType, String qname, int arity, String origVis) {
        double bestPriority = Double.NEGATIVE_INFINITY;
        String lastVis = null;
        Set<String> explicitVis = new LinkedHashSet<>();

        for (AcceptDeclaration ad : accepts) {
            if (ad.matches(compType, qname, arity)) {
                double prio = ad.getPriority(compType, qname, arity);
                if ("abstract".equals(origVis) && ("public".equals(ad.visibility()) || "final".equals(ad.visibility()))) {
                    if (prio < 0.0) {
                        continue; // Wildcard: treated as non-match
                    } else {
                        throw new XsltStaticError("XTSE3040", "Cannot accept abstract component " + qname + " as " + ad.visibility());
                    }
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
                    if (prio == 0.0) {
                        explicitVis.add(ad.visibility());
                    }
                }
            }
        }

        if (explicitVis.size() > 1) {
            throw new XsltStaticError("XTSE3025", "Conflicting accept visibility for " + compType + " " + qname + ": " + explicitVis);
        }

        String effectiveVis = lastVis != null ? lastVis : ("abstract".equals(origVis) ? "abstract" : "private");
        if (effectiveVis != null && "public".equals(effectiveVis) && "final".equals(origVis)) {
            if (bestPriority < 0.0) {
                effectiveVis = "final";
            } else {
                throw new XsltStaticError("XTSE3040", "Cannot widen visibility of final " + compType + " to public: " + qname);
            }
        }
        if (effectiveVis == null) {
            effectiveVis = "private";
        }
        return effectiveVis;
    }

    private static boolean containsOriginal(FlatNodeStore store, int node, ParseContext context) {
        int kind = store.getNodeKind(node);
        if (kind == NodeKind.ELEMENT) {
            for (LoaderUtils.NodeAttribute attr : LoaderUtils.getEffectiveAttributes(store, node, context.attributeOverrides())) {
                String val = attr.value();
                if (val != null && (val.contains("original") || val.contains("xsl:original"))) return true;
            }
            for (int ch = store.getFirstChild(node); ch != NodeStore.NULL_NODE; ch = store.getNextSibling(ch)) {
                if (context.isExcluded(ch)) continue;
                if (containsOriginal(store, ch, context)) return true;
            }
        } else if (kind == NodeKind.TEXT) {
            String val = context.getText(store, node);
            if (val != null && val.contains("original")) return true;
        }
        return false;
    }

    private void rewriteOriginalInElement(FlatNodeStore store, int elemId, String origName,
                                          Map<Integer, Map<String, String>> attrOverrides,
                                          Map<Integer, String> textOverrides,
                                          ParseContext context) {
        for (LoaderUtils.NodeAttribute attr : LoaderUtils.getEffectiveAttributes(store, elemId, attrOverrides)) {
            String val = attr.value();
            if (val != null && val.contains("original")) {
                attrOverrides.computeIfAbsent(elemId, k -> new HashMap<>()).put(attr.qName(), rewriteOriginalString(val, origName));
            }
        }
        for (int ch = store.getFirstChild(elemId); ch != NodeStore.NULL_NODE; ch = store.getNextSibling(ch)) {
            if (context.isExcluded(ch)) continue;
            int kind = store.getNodeKind(ch);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(ch)) && "call-template".equals(store.getLocalName(ch))) {
                    String ctName = attrOverrides.containsKey(ch) && attrOverrides.get(ch).containsKey("name")
                            ? attrOverrides.get(ch).get("name")
                            : context.getAttribute(store, ch, "name");
                    if (ctName != null) {
                        ctName = ctName.trim();
                        if ("xsl:original".equals(ctName) || ctName.endsWith(":original")) {
                            attrOverrides.computeIfAbsent(ch, k -> new HashMap<>()).put("name", origName);
                        }
                    }
                }
                rewriteOriginalInElement(store, ch, origName, attrOverrides, textOverrides, context);
            } else if (kind == NodeKind.TEXT) {
                String val = textOverrides.getOrDefault(ch, context.getText(store, ch));
                if (val != null && val.contains("original")) {
                    textOverrides.put(ch, rewriteOriginalString(val, origName));
                }
            }
        }
    }

    private static String rewriteOriginalString(String str, String origName) {
        return str.replaceAll("\\$([a-zA-Z0-9_-]+:)?original\\b", "\\$" + java.util.regex.Matcher.quoteReplacement(origName))
                  .replaceAll("(?<![a-zA-Z0-9_$-])([a-zA-Z0-9_-]+:)?original(?=\\s*[(#])", java.util.regex.Matcher.quoteReplacement(origName))
                  .replaceAll("(?<![a-zA-Z0-9_$-])([a-zA-Z0-9_-]+:)?original\\b", java.util.regex.Matcher.quoteReplacement(origName));
    }

    private FunctionDefinition findFunctionInPackage(Stylesheet pkg, String name, int arity) {
        String targetUri = "";
        String targetLocal = name;
        if (name.startsWith("Q{") && name.contains("}")) {
            targetUri = name.substring(2, name.indexOf('}'));
            targetLocal = name.substring(name.indexOf('}') + 1);
        }

        for (FunctionDefinition fd : pkg.functions()) {
            int fArity = fd.params() != null ? fd.params().size() : 0;
            if (arity != -1 && fArity != arity) continue;

            String fdUri = fd.namespaceUri() != null ? fd.namespaceUri() : "";
            String fdLocal = LoaderUtils.extractLocalName(fd.name());

            if (!targetUri.isEmpty()) {
                if (targetUri.equals(fdUri) && targetLocal.equals(fdLocal)) {
                    return fd;
                }
            } else {
                if (matchQNameExact(fd.name(), name)) {
                    return fd;
                }
            }
        }
        return null;
    }

    private boolean isMaskedTemplate(TemplateRule rule, List<TemplateRule> allTemplates) {
        if (rule.name() == null || rule.matchPattern() != null) {
            return false;
        }
        for (TemplateRule other : allTemplates) {
            if (other == rule || other.name() == null || other.matchPattern() != null) {
                continue;
            }
            if (matchQNameExact(other.name(), rule.name())) {
                if (other.importPrecedence() > rule.importPrecedence()) {
                    return true;
                }
                if (other.importPrecedence() == rule.importPrecedence() &&
                        !"private".equals(other.visibility()) && "private".equals(rule.visibility())) {
                    return true;
                }
            }
        }
        return false;
    }

    private TemplateRule findTemplateInPackage(Stylesheet pkg, String name) {
        TemplateRule best = null;
        for (TemplateRule tr : pkg.templates()) {
            if (tr.name() != null && matchQNameExact(tr.name(), name)) {
                if (best == null || tr.importPrecedence() > best.importPrecedence() ||
                        (tr.importPrecedence() == best.importPrecedence() && !"private".equals(tr.visibility()) && "private".equals(best.visibility()))) {
                    best = tr;
                }
            }
        }
        return best;
    }

    private VariableInstruction findVariableInPackage(Stylesheet pkg, String name) {
        for (VariableInstruction vi : pkg.globalVariables()) {
            if (matchQNameExact(vi.name(), name)) {
                return vi;
            }
        }
        return null;
    }

    private AttributeSetDefinition findAttributeSetInPackage(Stylesheet pkg, String name) {
        for (AttributeSetDefinition asd : pkg.attributeSets()) {
            if (matchQNameExact(asd.name(), name)) {
                return asd;
            }
        }
        return null;
    }

    private ModeDeclaration findModeInPackage(Stylesheet pkg, String name) {
        for (ModeDeclaration md : pkg.modes()) {
            if (matchQNameExact(md.name(), name)) {
                return md;
            }
        }
        return null;
    }

    private boolean matchQNameExact(String name1, String name2) {
        if (name1 == null || name2 == null) return false;
        if (name1.equals(name2)) return true;

        String uri1 = "", local1 = name1;
        if (name1.startsWith("Q{") && name1.contains("}")) {
            uri1 = name1.substring(2, name1.indexOf('}'));
            local1 = name1.substring(name1.indexOf('}') + 1);
        }
        String uri2 = "", local2 = name2;
        if (name2.startsWith("Q{") && name2.contains("}")) {
            uri2 = name2.substring(2, name2.indexOf('}'));
            local2 = name2.substring(name2.indexOf('}') + 1);
        }

        if (!uri1.isEmpty() || !uri2.isEmpty()) {
            return uri1.equals(uri2) && local1.equals(local2);
        }

        String pureLocal1 = local1.contains(":") ? local1.substring(local1.indexOf(':') + 1) : local1;
        String pureLocal2 = local2.contains(":") ? local2.substring(local2.indexOf(':') + 1) : local2;
        return pureLocal1.equals(pureLocal2);
    }

    public Stylesheet resolvePackage(String uri, VersionRanges ranges, String baseUri, boolean isSecondaryPackage, Set<String> packageLoadingStack) {
        return resolvePackage(uri, ranges, baseUri, isSecondaryPackage, packageLoadingStack, Map.of(), this.uriResolver, false);
    }

    public Stylesheet resolvePackage(String uri, VersionRanges ranges, String baseUri, boolean isSecondaryPackage, Set<String> packageLoadingStack,
                                     Map<String, Sequence> staticParameters, URIResolver uriResolver, boolean streamingFallback) {
        PackageRegistry.Entry entry = packageRegistry.find(uri, ranges);
        if (entry == null && baseUri != null) {
            Set<String> s = packageLoadingStack != null ? packageLoadingStack : new HashSet<>();
            scanDirectoryForPackages(baseUri, s);
            entry = packageRegistry.find(uri, ranges);
        }
        if (entry == null) {
            throw new XsltStaticError("XTSE3000", "No package matching name '" + uri + "' could be located");
        }

        Set<String> stack = packageLoadingStack != null ? packageLoadingStack : new HashSet<>();
        if (stack.contains(entry.uri())) {
            throw new XsltStaticError("XTSE3005", "Circular package dependency: " + entry.uri());
        }

        if (entry.stylesheet() != null) {
            return entry.stylesheet();
        }

        stack.add(entry.uri());
        try {
            Stylesheet loaded = loadPackageEntry(entry, stack, staticParameters, uriResolver, streamingFallback);
            entry.setStylesheet(loaded);
            return loaded;
        } finally {
            stack.remove(entry.uri());
        }
    }

    private Stylesheet loadPackageEntry(PackageRegistry.Entry entry, Set<String> packageLoadingStack,
                                        Map<String, Sequence> staticParameters, URIResolver uriResolver, boolean streamingFallback) {
        try {
            if (entry.source() instanceof File f) {
                try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
                    String sysId = f.toURI().toASCIIString();
                    InputSource is = new InputSource(r);
                    is.setSystemId(sysId);
                    return loader.load(is, sysId, staticParameters, uriResolver, streamingFallback, true);
                }
            } else if (entry.source() instanceof String xml) {
                InputSource is = new InputSource(new StringReader(xml));
                is.setSystemId(entry.systemId());
                return loader.load(is, entry.systemId(), staticParameters, uriResolver, streamingFallback, true);
            } else if (entry.source() instanceof Reader r) {
                InputSource is = new InputSource(r);
                is.setSystemId(entry.systemId());
                return loader.load(is, entry.systemId(), staticParameters, uriResolver, streamingFallback, true);
            } else if (entry.source() instanceof InputStream in) {
                InputSource is = new InputSource(in);
                is.setSystemId(entry.systemId());
                return loader.load(is, entry.systemId(), staticParameters, uriResolver, streamingFallback, true);
            }
            throw new XsltStaticError("XTSE3000", "Cannot load package: " + entry.uri());
        } catch (XsltException e) {
            throw e;
        } catch (Exception e) {
            throw new XsltStaticError("XTSE3000", "Failed to load package " + entry.uri() + ": " + e.getMessage(), e);
        }
    }

    private void scanDirectoryForPackages(String baseUri, Set<String> stack) {
        try {
            File baseFile = null;
            if (baseUri.startsWith("file:")) {
                baseFile = new File(URI.create(baseUri));
            } else {
                baseFile = new File(baseUri);
            }
            File dir = baseFile.isDirectory() ? baseFile : baseFile.getParentFile();
            if (dir == null || !dir.isDirectory()) return;

            File[] files = dir.listFiles((d, name) -> name.endsWith(".xsl") || name.endsWith(".xslt"));
            if (files == null) return;

            for (File f : files) {
                quickRegisterPackageFile(f);
            }
        } catch (Exception ignored) {
        }
    }

    private void quickRegisterPackageFile(File f) {
        try {
            byte[] bytes = new byte[2048];
            int read;
            try (FileInputStream fis = new FileInputStream(f)) {
                read = fis.read(bytes);
            }
            if (read <= 0) return;
            String header = new String(bytes, 0, read, StandardCharsets.UTF_8);
            if (!header.contains("<xsl:package") && !header.contains("<package")) return;

            java.util.regex.Matcher mName = java.util.regex.Pattern.compile("name\\s*=\\s*\"([^\"]+)\"").matcher(header);
            if (mName.find()) {
                String pkgName = mName.group(1).trim();
                java.util.regex.Matcher mVer = java.util.regex.Pattern.compile("package-version\\s*=\\s*\"([^\"]+)\"").matcher(header);
                String pkgVer = mVer.find() ? mVer.group(1).trim() : null;
                packageRegistry.register(pkgName, pkgVer, f, f.toURI().toASCIIString());
            }
        } catch (Exception ignored) {
        }
    }

    private static void validatePackageVersion(String v) {
        if (v == null || v.isEmpty()) {
            throw new XsltStaticError("XTSE3000", "Empty package-version attribute");
        }
        // W3C syntax: Integer ("." Integer)* ("-" NamePart)?
        // Where NamePart matches NCNameChar* without characters with surrogate / private use
        int dash = v.indexOf('-');
        String numPart = dash >= 0 ? v.substring(0, dash) : v;
        String namePart = dash >= 0 ? v.substring(dash + 1) : null;

        String[] parts = numPart.split("\\.", -1);
        for (String p : parts) {
            if (p.isEmpty()) {
                throw new XsltStaticError("XTSE3000", "Invalid integer component in package-version: " + v);
            }
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c < '0' || c > '9') {
                    throw new XsltStaticError("XTSE3000", "Invalid integer component in package-version: " + v);
                }
            }
        }
        if (namePart != null) {
            if (namePart.isEmpty()) {
                throw new XsltStaticError("XTSE3000", "Empty name part in package-version: " + v);
            }
            for (int i = 0; i < namePart.length(); i++) {
                int cp = namePart.codePointAt(i);
                if (Character.isSupplementaryCodePoint(cp)) {
                    i++;
                }
                // Disallow private use characters, surrogates, or invalid XML NameChar
                if ((cp >= 0xE000 && cp <= 0xF8FF) || (cp >= 0xF0000 && cp <= 0xFFFFD) || (cp >= 0x100000 && cp <= 0x10FFFD)) {
                    throw new XsltStaticError("XTSE3000", "Disallowed character in package-version name part: " + v);
                }
            }
        }
    }



    public void validateAndApplyExpose(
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
        // 1. First apply and validate visibility on all declared components.
        // This ensures XTSE3010 and XTSE3025 errors take precedence over unreferenced expose tokens.
        for (int i = 0; i < templates.size(); i++) {
            TemplateRule rule = templates.get(i);
            if (rule.name() == null || rule.matchPattern() != null || acceptedTemplates.contains(rule.name())) {
                continue;
            }
            if (usedPackagePrivates != null && (usedPackagePrivates.templates().contains(rule.name()) || usedPackagePrivates.templates().contains(LoaderUtils.extractLocalName(rule.name())))) {
                continue;
            }
            
            if (isMaskedTemplate(rule, templates)) {
                continue;
            }
            String effVis = resolveEffectiveVisibility("template", rule.name(), 0, rule.visibility(), exposes, rootNamespaces, isPackage);
            if (!effVis.equals(rule.visibility())) {
                templates.set(i, new TemplateRule(
                        rule.matchPattern(), rule.patternAst(), rule.priority(), rule.mode(),
                        rule.name(), rule.body(), rule.importPrecedence(), rule.minImportPrecedence(), rule.declarationId(), rule.asType(),
                        rule.xpathDefaultNamespace(), effVis, rule.contextItemAbsent(), rule.contextItemUse(), rule.contextItemAs(), rule.defaultCollation(), rule.baseUri(),
                        rule.backwardsCompatible(), rule.declaringStylesheet(), rule.explicitPriority(), rule.inScopeNamespaces()
                ));
            }
        }

        for (int i = 0; i < functions.size(); i++) {
            FunctionDefinition func = functions.get(i);
            String fUri = func.namespaceUri() != null ? func.namespaceUri() : "";
            String fLocal = LoaderUtils.extractLocalName(func.name());
            String fKey = (!fUri.isEmpty() ? "Q{" + fUri + "}" : "") + fLocal + "#" + func.arity();
            if (acceptedFunctions.contains(fKey) || acceptedFunctions.contains(func.name() + "#" + func.arity())) {
                continue;
            }
            String effVis = resolveEffectiveVisibility("function", func.name(), func.arity(), func.declaredVisibility(), exposes, rootNamespaces, isPackage);
            if (!effVis.equals(func.visibility())) {
                functions.set(i, new FunctionDefinition(
                        func.name(), func.namespaceUri(), func.asType(), effVis, func.params(), func.body(), func.asSequenceType(), func.declaredVisibility(), func.cached(), func.newEachTime(), func.declaringStylesheet(), func.streamability()
                ));
            }
        }

        for (int i = 0; i < variables.size(); i++) {
            VariableInstruction v = variables.get(i);
            if (declaredParamNames.contains(v.name()) || acceptedVariables.contains(v.name())) {
                continue;
            }
            String effVis = resolveEffectiveVisibility("variable", v.name(), 0, v.visibility(), exposes, rootNamespaces, isPackage);
            if (!effVis.equals(v.visibility())) {
                variables.set(i, new VariableInstruction(
                        v.name(), v.select(), v.selectAst(), v.body(), v.asType(), effVis, v.asTypeStr(), v.contextItemAbsent(), v.baseUri(), v.backwardsCompatible(), v.required(), v.isParam(), v.inScopeNamespaces(), v.xpathDefaultNamespace()
                ));
            }
        }

        for (int i = 0; i < attributeSets.size(); i++) {
            AttributeSetDefinition as = attributeSets.get(i);
            if (acceptedAttributeSets.contains(as.name())) {
                continue;
            }
            String effVis = resolveEffectiveVisibility("attribute-set", as.name(), 0, as.visibility(), exposes, rootNamespaces, isPackage);
            if (!effVis.equals(as.visibility())) {
                attributeSets.set(i, new AttributeSetDefinition(
                        as.name(), as.useAttributeSets(), as.attributes(), as.importPrecedence(), effVis, as.streamable()
                ));
            }
        }

        for (int i = 0; i < modes.size(); i++) {
            ModeDeclaration m = modes.get(i);
            if (acceptedModeNames.contains(m.name())) {
                continue;
            }
            String norm = (m.name() == null || m.name().isEmpty() || "#unnamed".equals(m.name())) ? "#default" : m.name();
            if ("#default".equals(norm)) {
                continue;
            }
            String effVis = resolveEffectiveVisibility("mode", m.name(), 0, m.visibility(), exposes, rootNamespaces, isPackage);
            boolean wasMatchedByExpose = exposes.stream().anyMatch(e -> ("*".equals(e.component()) || "mode".equals(e.component())) && e.names().stream().anyMatch(tok -> matchesToken("mode", m.name(), 0, tok, rootNamespaces)));
            boolean eligible;
            if (m.isImplicit()) {
                if (wasMatchedByExpose) {
                    eligible = !"private".equals(effVis);
                } else {
                    eligible = true;
                }
            } else {
                eligible = !"private".equals(effVis);
            }
            modes.set(i, m.withVisibility(effVis, eligible));
        }

        // 2. Validate that every explicit token in xsl:expose declarations matches a declared component in the package
        for (ExposeDeclaration exp : exposes) {
            String comp = exp.component();
            for (String tok : exp.names()) {
                if (tok.contains("*")) {
                    continue;
                }
                if ("function".equals(comp) && !tok.contains("#")) {
                    throw new XsltStaticError("XTSE3020", "Function name in xsl:expose must specify arity: " + tok);
                }
                boolean found = false;
                if ("template".equals(comp) || "*".equals(comp)) {
                    String resolvedName = resolveComponentName(rootNamespaces, tok);
                    for (TemplateRule t : templates) {
                        if (t.name() != null && t.matchPattern() == null && !acceptedTemplates.contains(t.name())) {
                            boolean isPrivateUsed = usedPackagePrivates != null && (usedPackagePrivates.templates().contains(t.name()) || usedPackagePrivates.templates().contains(LoaderUtils.extractLocalName(t.name())));
                            if (!isPrivateUsed && !isMaskedTemplate(t, templates)) {
                                if (componentNameMatches(t.name(), resolvedName, tok)) {
                                    found = true;
                                    break;
                                }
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
                        if (f.arity() == arity && !acceptedFunctions.contains(ffKey) && !acceptedFunctions.contains(f.name() + "#" + f.arity()) && componentNameMatches(f.name(), resolvedFName, fName)) {
                                found = true;
                                break;
                            }
                        }
                    }
                }
                if (!found && ("variable".equals(comp) || "*".equals(comp))) {
                    String resolvedName = resolveComponentName(rootNamespaces, tok);
                    for (VariableInstruction v : variables) {
                        if (!declaredParamNames.contains(v.name()) && !acceptedVariables.contains(v.name()) && componentNameMatches(v.name(), resolvedName, tok)) {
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

    private static boolean isExplicitToken(String tok) {
        return !tok.contains("*");
    }

    private String resolveEffectiveVisibility(
            String compKind,
            String compName,
            int arity,
            String declaredVis,
            List<ExposeDeclaration> exposes,
            Map<String, String> rootNamespaces,
            boolean isPackage
    ) {
        double bestExplicitPriority = Double.NEGATIVE_INFINITY;
        String explicitExposeVis = null;
        ExposeDeclaration explicitExp = null;
        String explicitTok = null;

        double bestWildcardPriority = Double.NEGATIVE_INFINITY;
        String wildcardExposeVis = null;
        ExposeDeclaration wildcardExp = null;
        String wildcardTok = null;

        for (ExposeDeclaration exp : exposes) {
            if (!exp.component().equals("*") && !exp.component().equals(compKind)) {
                continue;
            }
            for (String tok : exp.names()) {
                if (matchesToken(compKind, compName, arity, tok, rootNamespaces)) {
                    if (isExplicitToken(tok)) {
                        double prio = 0.0 + (exp.component().equals("*") ? 0.0 : 0.05);
                        if (prio >= bestExplicitPriority) {
                            bestExplicitPriority = prio;
                            explicitExposeVis = exp.visibility();
                            explicitExp = exp;
                            explicitTok = tok;
                        }
                    } else {
                        double prio = getTokenPriority(tok) + (exp.component().equals("*") ? 0.0 : 0.05);
                        if (prio >= bestWildcardPriority) {
                            bestWildcardPriority = prio;
                            wildcardExposeVis = exp.visibility();
                            wildcardExp = exp;
                            wildcardTok = tok;
                        }
                    }
                    break;
                }
            }
        }

        // Rule 2: Explicit match in xsl:expose
        if (explicitExposeVis != null) {
            // Check XTSE3025:
            if ("abstract".equals(explicitExposeVis)) {
                if ("mode".equals(compKind)) {
                    throw new XsltStaticError("XTSE3025", "xsl:mode cannot be exposed as abstract: " + compName);
                }
                if ("attribute-set".equals(compKind)) {
                    throw new XsltStaticError("XTSE3025", "xsl:attribute-set cannot be exposed as abstract: " + compName);
                }
                if (declaredVis == null || !"abstract".equals(declaredVis)) {
                    throw new XsltStaticError("XTSE3025", "Cannot expose component as abstract when it was not declared abstract: " + compName);
                }
            }

            // Check XTSE3010: explicit exposed visibility vs declared visibility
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
            return explicitExposeVis;
        }

        // Rule 3: Component's Declared Visibility Attribute
        if (declaredVis != null) {
            return declaredVis;
        }

        // Rules 4 & 5: Wildcard match in xsl:expose
        if (wildcardExposeVis != null) {
            if ("abstract".equals(wildcardExposeVis)) {
                throw new XsltStaticError("XTSE3025", "Cannot expose component as abstract using wildcard match: " + compName);
            }
            return wildcardExposeVis;
        }

        // Rule 6: Default fallback
        return isPackage ? "private" : "public";
    }
    private boolean matchesToken(String compKind, String compName, int arity, String tok, Map<String, String> rootNamespaces) {
        if ("*".equals(tok)) {
            return true;
        }
        if (tok.endsWith(":*")) {
            String prefix = tok.substring(0, tok.length() - 2);
            String uri = rootNamespaces.get(prefix != null ? prefix : "");
            if (uri != null) {
                String prefixEQ = "Q{" + uri + "}";
                if (compName.startsWith(prefixEQ) || compName.startsWith(prefix + ":")) {
                    return true;
                }
            }
            return false;
        }
        if (tok.startsWith("*:")) {
            String local = tok.substring(2);
            String compLocal = LoaderUtils.extractLocalName(compName);
            return local.equals(compLocal);
        }
        if (tok.startsWith("Q{") && tok.endsWith("}*")) {
            String uri = tok.substring(2, tok.length() - 2);
            if (uri.isEmpty()) {
                return !compName.startsWith("Q{") && !compName.contains(":");
            }
            String prefixEQ = "Q{" + uri + "}";
            return compName.startsWith(prefixEQ);
        }
        if ("function".equals(compKind)) {
            int hash = tok.indexOf('#');
            if (hash > 0) {
                int expectedArity = Integer.parseInt(tok.substring(hash + 1));
                if (expectedArity != arity) {
                    return false;
                }
                String namePart = tok.substring(0, hash);
                String resolved = resolveComponentName(rootNamespaces, namePart);
                return componentNameMatches(compName, resolved, namePart);
            }
            String resolved = resolveComponentName(rootNamespaces, tok);
            return componentNameMatches(compName, resolved, tok);
        }
        String resolved = resolveComponentName(rootNamespaces, tok);
        return componentNameMatches(compName, resolved, tok);
    }

    private boolean componentNameMatches(String compName, String resolvedName, String originalTok) {
        if (compName.equals(resolvedName) || compName.equals(originalTok)) {
            return true;
        }
        if (compName.startsWith("Q{") && resolvedName.startsWith("Q{")) {
            return compName.equals(resolvedName);
        }
        String compLocal = LoaderUtils.extractLocalName(compName);
        String tokLocal = LoaderUtils.extractLocalName(originalTok);
        return compLocal.equals(tokLocal);
    }

    private static String extractLocalName(String name) {
        if (name == null) return "";
        int rbrace = name.indexOf('}');
        if (rbrace >= 0) {
            return name.substring(rbrace + 1);
        }
        int colon = name.indexOf(':');
        if (colon >= 0) {
            return name.substring(colon + 1);
        }
        return name;
    }

    private String resolveComponentName(Map<String, String> rootNamespaces, String name) {
        if (name == null) {
            return null;
        }
        if (name.startsWith("Q{")) {
            return name;
        }
        int colon = name.indexOf(':');
        if (colon > 0) {
            String prefix = name.substring(0, colon);
            String local = name.substring(colon + 1);
            String uri = rootNamespaces != null ? rootNamespaces.get(prefix != null ? prefix : "") : null;
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            }
        }
        return name;
    }



}
