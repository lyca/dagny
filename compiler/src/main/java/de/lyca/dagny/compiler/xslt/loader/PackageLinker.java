// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.ExposeDeclaration;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.xml.sax.InputSource;

import javax.xml.transform.URIResolver;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PackageLinker {
    private XsltLoader loader;
    private final PackageRegistry packageRegistry;
    private final URIResolver uriResolver;

    public void setLoader(XsltLoader loader) {
        this.loader = loader;
    }

    public PackageLinker(PackageRegistry packageRegistry) {
        this(packageRegistry, null);
    }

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

    public Stylesheet processUsePackage(FlatNodeStore store, int elemId, String defaultMode, int thisPrecedence, int minImportPrecedence,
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
        VersionRanges ranges;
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
            if (context.isExcluded(ch) || store.getNodeKind(ch) != NodeKind.ELEMENT) continue;
            if (LoaderUtils.XSLT_NS.equals(store.getUri(ch))) {
                String chName = store.getLocalName(ch);
                if ("accept".equals(chName)) {
                    accepts.add(PackageOverrideValidator.parseAccept(store, ch, isSecondaryPackage, context));
                } else if ("override".equals(chName)) {
                    collectOverrideElements(store, ch, overrideElems, ovParentMap, context);
                } else {
                    throw new XsltStaticError("XTSE0010", "Invalid child inside xsl:use-package: <xsl:" + chName + ">");
                }
            }
        }

        Stylesheet usedPkg = resolvePackage(pkgName, ranges, baseUri, isSecondaryPackage, packageLoadingStack, staticParameters, uriResolver, streamingFallback);
        Set<String> usedPkgPrivateAsNames = collectPrivateAttributeSetNames(usedPkg);
        String pkgScopePrefix = "##pkg_" + pkgName + "##";

        PackageOverrideValidator.validateExplicitAccepts(accepts, usedPkg);
        PackageOverrideValidator.validateOverrideAcceptConflicts(store, overrideElems, accepts, context);

        // Modes:
        for (ModeDeclaration md : usedPkg.modes()) {
            String vis = md.visibility();
            if (vis == null || "private".equals(vis)) continue;
            String effectiveVis = PackageOverrideValidator.applyAccepts(accepts, "mode", md.name(), 0, vis);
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
        }
        context = context.withDeclaredModeNames(declaredModeNames);

        if (overriddenFuncs == null) overriddenFuncs = new HashSet<>();
        if (overriddenTemplates == null) overriddenTemplates = new HashSet<>();
        if (overriddenVars == null) overriddenVars = new HashSet<>();
        if (overriddenAttrSets == null) overriddenAttrSets = new HashSet<>();

        PackageOverrideValidator.processOverrides(
                store, overrideElems, ovParentMap, usedPkg, defaultMode, thisPrecedence, minImportPrecedence,
                templates, globalVariables, functions, attributeSets, declaredFunctionKeys, declaredModeNames,
                usedPkgPrivateAsNames, pkgScopePrefix, modelBuilder, context,
                overriddenTemplates, overriddenFuncs, overriddenVars, overriddenAttrSets);

        importFunctions(usedPkg, accepts, functions, acceptedFunctions, declaredFunctions, overriddenFuncs, usedPackagePrivates);
        importTemplates(store, elemId, usedPkg, accepts, thisPrecedence, minImportPrecedence, templates,
                acceptedTemplates, declaredTemplates, overriddenTemplates, usedPackagePrivates);
        importGlobalVariables(store, elemId, usedPkg, accepts, globalVariables, acceptedVariables, declaredVariables,
                overriddenVars, usedPackagePrivates);
        importAttributeSets(store, elemId, usedPkg, accepts, thisPrecedence, attributeSets, acceptedAttributeSets,
                declaredAttributeSets, overriddenAttrSets, usedPkgPrivateAsNames, pkgScopePrefix, usedPackagePrivates);
        return usedPkg;
    }

    private static void collectOverrideElements(FlatNodeStore store, int ch, List<Integer> overrideElems,
                                                Map<Integer, Integer> ovParentMap, ParseContext context) {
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
    }

    private static Set<String> collectPrivateAttributeSetNames(Stylesheet usedPkg) {
        Set<String> names = new HashSet<>();
        for (AttributeSetDefinition asd : usedPkg.attributeSets()) {
            if ("private".equals(asd.visibility())) {
                names.add(asd.name());
                String asName = asd.name();
                if (asName.startsWith("Q{") && asName.contains("}")) {
                    names.add(asName.substring(asName.indexOf('}') + 1));
                } else {
                    int colon = asName.indexOf(':');
                    if (colon > 0) names.add(asName.substring(colon + 1));
                }
            }
        }
        return names;
    }

    private void importFunctions(Stylesheet usedPkg, List<AcceptDeclaration> accepts, List<FunctionDefinition> functions,
                                 Set<String> acceptedFunctions, Set<String> declaredFunctions,
                                 Set<String> overriddenFuncs, UsedPackagePrivates usedPackagePrivates) {
        for (FunctionDefinition fd : usedPkg.functions()) {
            int arity = fd.params() != null ? fd.params().size() : 0;
            String key = fd.name() + "#" + arity;
            String eqKey = (fd.namespaceUri() != null && !fd.namespaceUri().isEmpty() ? "Q{" + fd.namespaceUri() + "}" : "")
                    + LoaderUtils.extractLocalName(fd.name()) + "#" + arity;
            if (overriddenFuncs.contains(key) || overriddenFuncs.contains(eqKey)) continue;

            String vis = fd.visibility();
            if ("private".equals(vis)) {
                functions.add(new FunctionDefinition(fd.name(), fd.namespaceUri(), fd.asType(), fd.visibility(),
                        fd.params(), fd.body(), fd.asSequenceType(), fd.declaredVisibility(), fd.cached(),
                        fd.newEachTime(), usedPkg, fd.streamability()));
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
            if ("hidden".equals(vis) || vis == null) continue;
            String funcQName = "Q{" + fd.namespaceUri() + "}" + LoaderUtils.extractLocalName(fd.name());
            String effectiveVis = PackageOverrideValidator.applyAccepts(accepts, "function", funcQName, arity, vis);
            if ("hidden".equals(effectiveVis)) {
                if ("abstract".equals(vis)) {
                    functions.add(new FunctionDefinition(fd.name(), fd.namespaceUri(), fd.asType(), "abstract",
                            fd.params(), fd.body(), fd.asSequenceType(), "abstract", fd.cached(),
                            fd.newEachTime(), fd.declaringStylesheet(), fd.streamability()));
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
            functions.add(new FunctionDefinition(fd.name(), fd.namespaceUri(), fd.asType(), effectiveVis,
                    fd.params(), fd.body(), fd.asSequenceType(), fd.declaredVisibility(), fd.cached(),
                    fd.newEachTime(), usedPkg, fd.streamability()));
        }
    }

    private void importTemplates(FlatNodeStore store, int elemId, Stylesheet usedPkg, List<AcceptDeclaration> accepts,
                                 int thisPrecedence, int minImportPrecedence, List<TemplateRule> templates,
                                 Set<String> acceptedTemplates, Set<String> declaredTemplates,
                                 Set<String> overriddenTemplates, UsedPackagePrivates usedPackagePrivates) {
        for (TemplateRule tr : usedPkg.templates()) {
            if (tr.name() != null && !tr.name().isEmpty()) {
                if (isMaskedTemplate(tr, usedPkg.templates())) continue;
                String trEq = PackageExposeValidator.resolveComponentName(usedPkg.namespaces(), tr.name());
                if (overriddenTemplates.contains(tr.name()) || (trEq != null && overriddenTemplates.contains(trEq))) continue;
                String vis = tr.visibility();
                if ("private".equals(vis)) {
                    templates.add(copyTemplateRule(tr, thisPrecedence - 1, minImportPrecedence, "private", usedPkg));
                    if (usedPackagePrivates != null) {
                        recordUsedPrivateName(store, elemId, tr.name(), usedPackagePrivates.templates());
                    }
                    continue;
                }
                if ("hidden".equals(vis) || vis == null) continue;
                String effectiveVis = PackageOverrideValidator.applyAccepts(accepts, "template", tr.name(), 0, vis);
                if ("hidden".equals(effectiveVis)) {
                    templates.add(copyTemplateRule(tr, thisPrecedence - 1, minImportPrecedence, "hidden", usedPkg));
                    if (usedPackagePrivates != null) {
                        recordUsedPrivateName(store, elemId, tr.name(), usedPackagePrivates.templates());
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
                templates.add(copyTemplateRule(tr, thisPrecedence - 1, minImportPrecedence, effectiveVis, usedPkg));
            } else if (tr.matchPattern() != null) {
                String mode = tr.mode();
                if (mode == null || mode.isEmpty() || "#default".equals(mode) || "#unnamed".equals(mode)) {
                    templates.add(copyTemplateRule(tr, thisPrecedence - 1, minImportPrecedence, "private", usedPkg));
                    continue;
                }
                ModeDeclaration md = findModeInPackage(usedPkg, mode);
                if (md != null && ("public".equals(md.visibility()) || "final".equals(md.visibility()))) {
                    String effectiveVis = PackageOverrideValidator.applyAccepts(accepts, "mode", mode, 0, md.visibility());
                    if (!"hidden".equals(effectiveVis)) {
                        templates.add(copyTemplateRule(tr, thisPrecedence - 1, minImportPrecedence, effectiveVis, usedPkg));
                    }
                }
            }
        }
    }

    private static TemplateRule copyTemplateRule(TemplateRule tr, int precedence, int minImportPrecedence,
                                                 String visibility, Stylesheet declaringStylesheet) {
        return new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(),
                precedence, minImportPrecedence, LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(),
                tr.xpathDefaultNamespace(), visibility, tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(),
                tr.defaultCollation(), tr.baseUri(), tr.backwardsCompatible(), declaringStylesheet,
                tr.explicitPriority(), tr.inScopeNamespaces(), tr.elementDeclarationId());
    }

    private void importGlobalVariables(FlatNodeStore store, int elemId, Stylesheet usedPkg, List<AcceptDeclaration> accepts,
                                       List<VariableInstruction> globalVariables, Set<String> acceptedVariables,
                                       Set<String> declaredVariables, Set<String> overriddenVars,
                                       UsedPackagePrivates usedPackagePrivates) {
        for (VariableInstruction vi : usedPkg.globalVariables()) {
            String viEq = PackageExposeValidator.resolveComponentName(usedPkg.namespaces(), vi.name());
            if (overriddenVars.contains(vi.name()) || (viEq != null && overriddenVars.contains(viEq))) continue;
            String vis = vi.visibility();
            if ("private".equals(vis)) {
                if (declaredVariables.contains(vi.name()) || (viEq != null && declaredVariables.contains(viEq))) {
                    continue;
                }
                globalVariables.add(new VariableInstruction(vi.name(), vi.select(), vi.selectAst(), vi.body(), vi.asType(),
                        vi.visibility(), vi.asTypeStr(), true, vi.baseUri(), vi.backwardsCompatible(),
                        vi.required(), vi.isParam(), vi.inScopeNamespaces(), vi.xpathDefaultNamespace()));
                if (usedPackagePrivates != null) {
                    recordUsedPrivateName(store, elemId, vi.name(), usedPackagePrivates.variables());
                }
                continue;
            }
            if ("hidden".equals(vis) || vis == null) continue;
            String effectiveVis = PackageOverrideValidator.applyAccepts(accepts, "variable", vi.name(), 0, vis);
            if ("hidden".equals(effectiveVis)) {
                if ("abstract".equals(vis)) {
                    globalVariables.add(new VariableInstruction(vi.name(), vi.select(), vi.selectAst(), vi.body(), vi.asType(),
                            "abstract", vi.asTypeStr(), vi.contextItemAbsent(), vi.baseUri(), vi.backwardsCompatible(),
                            vi.required(), vi.isParam(), vi.inScopeNamespaces(), vi.xpathDefaultNamespace()));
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
            globalVariables.add(new VariableInstruction(vi.name(), vi.select(), vi.selectAst(), vi.body(), vi.asType(),
                    effectiveVis, vi.asTypeStr(), true, vi.baseUri(), vi.backwardsCompatible(),
                    vi.required(), vi.isParam(), vi.inScopeNamespaces(), vi.xpathDefaultNamespace()));
        }
    }

    private void importAttributeSets(FlatNodeStore store, int elemId, Stylesheet usedPkg, List<AcceptDeclaration> accepts,
                                     int thisPrecedence, List<AttributeSetDefinition> attributeSets,
                                     Set<String> acceptedAttributeSets, Set<String> declaredAttributeSets,
                                     Set<String> overriddenAttrSets, Set<String> usedPkgPrivateAsNames,
                                     String pkgScopePrefix, UsedPackagePrivates usedPackagePrivates) {
        Set<String> thisPkgAcceptedAttributeSets = new HashSet<>();
        for (AttributeSetDefinition asd : usedPkg.attributeSets()) {
            String asdEq = PackageExposeValidator.resolveComponentName(usedPkg.namespaces(), asd.name());
            if (overriddenAttrSets.contains(asd.name()) || (asdEq != null && overriddenAttrSets.contains(asdEq))) continue;
            String vis = asd.visibility();
            List<String> rewrittenUses = new ArrayList<>();
            if (asd.useAttributeSets() != null) {
                for (String u : asd.useAttributeSets()) {
                    rewrittenUses.add(usedPkgPrivateAsNames.contains(u) ? pkgScopePrefix + u : u);
                }
            }
            if ("private".equals(vis)) {
                attributeSets.add(new AttributeSetDefinition(pkgScopePrefix + asd.name(), rewrittenUses, asd.attributes(),
                        asd.importPrecedence(), asd.visibility(), asd.streamable()));
                if (usedPackagePrivates != null) {
                    recordUsedPrivateName(store, elemId, asd.name(), usedPackagePrivates.attributeSets());
                }
                continue;
            }
            if ("hidden".equals(vis) || vis == null) continue;
            String effectiveVis = PackageOverrideValidator.applyAccepts(accepts, "attribute-set", asd.name(), 0, vis);
            if ("hidden".equals(effectiveVis)) {
                if ("abstract".equals(vis)) {
                    attributeSets.add(new AttributeSetDefinition(asd.name(), rewrittenUses, asd.attributes(),
                            thisPrecedence - 1, "abstract", asd.streamable()));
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
            attributeSets.add(new AttributeSetDefinition(asd.name(), rewrittenUses, asd.attributes(),
                    thisPrecedence - 1, effectiveVis, asd.streamable()));
        }
    }

    private static void recordUsedPrivateName(FlatNodeStore store, int elemId, String name, Set<String> target) {
        if (name == null) return;
        if (name.startsWith("Q{") && name.contains("}")) {
            target.add(name);
            target.add(name.substring(name.indexOf('}') + 1));
        } else {
            int colon = name.indexOf(':');
            if (colon > 0) {
                String pfx = name.substring(0, colon);
                String local = name.substring(colon + 1);
                String uri = LoaderUtils.lookupNamespaceUri(store, elemId, pfx);
                if (uri != null && !uri.isEmpty()) {
                    target.add("Q{" + uri + "}" + local);
                }
                target.add(local);
            } else {
                target.add(name);
            }
        }
    }

    static FunctionDefinition findFunctionInPackage(Stylesheet pkg, String name, int arity) {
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
                if (targetUri.equals(fdUri) && targetLocal.equals(fdLocal)) return fd;
            } else if (matchQNameExact(fd.name(), name)) {
                return fd;
            }
        }
        return null;
    }

    static boolean isMaskedTemplate(TemplateRule rule, List<TemplateRule> allTemplates) {
        if (rule.name() == null || rule.matchPattern() != null) return false;
        for (TemplateRule other : allTemplates) {
            if (other == rule || other.name() == null || other.matchPattern() != null) continue;
            if (matchQNameExact(other.name(), rule.name())) {
                if (other.importPrecedence() > rule.importPrecedence()) return true;
                if (other.importPrecedence() == rule.importPrecedence()
                        && !"private".equals(other.visibility()) && "private".equals(rule.visibility())) {
                    return true;
                }
            }
        }
        return false;
    }

    static TemplateRule findTemplateInPackage(Stylesheet pkg, String name) {
        TemplateRule best = null;
        for (TemplateRule tr : pkg.templates()) {
            if (tr.name() != null && matchQNameExact(tr.name(), name)) {
                if (best == null || tr.importPrecedence() > best.importPrecedence()
                        || (tr.importPrecedence() == best.importPrecedence() && !"private".equals(tr.visibility()) && "private".equals(best.visibility()))) {
                    best = tr;
                }
            }
        }
        return best;
    }

    static VariableInstruction findVariableInPackage(Stylesheet pkg, String name) {
        for (VariableInstruction vi : pkg.globalVariables()) {
            if (matchQNameExact(vi.name(), name)) return vi;
        }
        return null;
    }

    static AttributeSetDefinition findAttributeSetInPackage(Stylesheet pkg, String name) {
        for (AttributeSetDefinition asd : pkg.attributeSets()) {
            if (matchQNameExact(asd.name(), name)) return asd;
        }
        return null;
    }

    static ModeDeclaration findModeInPackage(Stylesheet pkg, String name) {
        for (ModeDeclaration md : pkg.modes()) {
            if (matchQNameExact(md.name(), name)) return md;
        }
        return null;
    }

    static boolean matchQNameExact(String name1, String name2) {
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
            scanDirectoryForPackages(baseUri);
            entry = packageRegistry.find(uri, ranges);
        }
        if (entry == null) {
            throw new XsltStaticError("XTSE3000", "No package matching name '" + uri + "' could be located");
        }
        Set<String> stack = packageLoadingStack != null ? packageLoadingStack : new HashSet<>();
        if (stack.contains(entry.uri())) {
            throw new XsltStaticError("XTSE3005", "Circular package dependency: " + entry.uri());
        }
        if (entry.stylesheet() != null) return entry.stylesheet();

        stack.add(entry.uri());
        try {
            Stylesheet loaded = loadPackageEntry(entry, staticParameters, uriResolver, streamingFallback);
            entry.setStylesheet(loaded);
            return loaded;
        } finally {
            stack.remove(entry.uri());
        }
    }

    private Stylesheet loadPackageEntry(PackageRegistry.Entry entry, Map<String, Sequence> staticParameters,
                                        URIResolver uriResolver, boolean streamingFallback) {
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

    private void scanDirectoryForPackages(String baseUri) {
        try {
            File baseFile = baseUri.startsWith("file:") ? new File(URI.create(baseUri)) : new File(baseUri);
            File dir = baseFile.isDirectory() ? baseFile : baseFile.getParentFile();
            if (dir == null || !dir.isDirectory()) return;
            File[] files = dir.listFiles((d, name) -> name.endsWith(".xsl") || name.endsWith(".xslt"));
            if (files == null) return;
            for (File f : files) quickRegisterPackageFile(f);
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
            Matcher mName = Pattern.compile("name\\s*=\\s*\"([^\"]+)\"").matcher(header);
            if (mName.find()) {
                String pkgName = mName.group(1).trim();
                Matcher mVer = Pattern.compile("package-version\\s*=\\s*\"([^\"]+)\"").matcher(header);
                String pkgVer = mVer.find() ? mVer.group(1).trim() : null;
                packageRegistry.register(pkgName, pkgVer, f, f.toURI().toASCIIString());
            }
        } catch (Exception ignored) {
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
        PackageExposeValidator.validateAndApplyExpose(
                rootNamespaces, exposes, templates, functions, variables, attributeSets, modes,
                isPackage, declaredParamNames, acceptedTemplates, acceptedFunctions,
                acceptedVariables, acceptedAttributeSets, acceptedModeNames, usedPackagePrivates);
    }
}
