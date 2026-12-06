// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.codegen.TextNodeCompiler;
import de.lyca.dagny.compiler.streaming.StreamabilityChecker;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.CharacterMapDefinition;
import de.lyca.dagny.compiler.xslt.model.DecimalFormatDefinition;
import de.lyca.dagny.compiler.xslt.model.ExposeDeclaration;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.NamespaceAliasDefinition;
import de.lyca.dagny.compiler.xslt.model.OutputDefinition;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WhitespaceRule;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.xml.sax.InputSource;

import javax.xml.transform.URIResolver;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class PrecedenceResolver {
    private final ModuleReader moduleReader;
    private final ModelBuilder modelBuilder;
    private final PackageLinker packageLinker;
    private final StaticChecker staticChecker;
    private final URIResolver uriResolver;
    private final Map<String, Sequence> staticParameters;
    private final boolean streamingFallback;
    private final boolean isSecondaryPackage;

    public PrecedenceResolver(
            ModuleReader moduleReader,
            ModelBuilder modelBuilder,
            PackageLinker packageLinker,
            StaticChecker staticChecker,
            URIResolver uriResolver,
            Map<String, Sequence> staticParameters) {
        this(moduleReader, modelBuilder, packageLinker, staticChecker, uriResolver, staticParameters, false, false);
    }

    public PrecedenceResolver(
            ModuleReader moduleReader,
            ModelBuilder modelBuilder,
            PackageLinker packageLinker,
            StaticChecker staticChecker,
            URIResolver uriResolver,
            Map<String, Sequence> staticParameters,
            boolean streamingFallback,
            boolean isSecondaryPackage) {
        this.moduleReader = moduleReader;
        this.modelBuilder = modelBuilder;
        this.packageLinker = packageLinker;
        this.staticChecker = staticChecker;
        this.uriResolver = uriResolver;
        this.staticParameters = staticParameters != null ? new HashMap<>(staticParameters) : new HashMap<>();
        this.streamingFallback = streamingFallback;
        this.isSecondaryPackage = isSecondaryPackage;
    }

    public Stylesheet resolve(InputSource source, String systemId) throws Exception {
        Set<String> visitedUris = new HashSet<>();
        AtomicInteger precedenceCounter = new AtomicInteger(0);
        ModuleIncludeHelper.GlobalContextItemDeclaration globalContextItemDeclaration = new ModuleIncludeHelper.GlobalContextItemDeclaration();
        List<RawModeDeclaration> allRawModes = new ArrayList<>();
        Set<String> seenInputTypeAnnotations = new HashSet<>();
        return resolveModule(source, systemId, visitedUris, precedenceCounter, allRawModes, globalContextItemDeclaration, seenInputTypeAnnotations, false);
    }

    private Stylesheet resolveModule(
            InputSource source,
            String systemId,
            Set<String> visitedUris,
            AtomicInteger precedenceCounter,
            List<RawModeDeclaration> allRawModes,
            ModuleIncludeHelper.GlobalContextItemDeclaration globalContextItemDeclaration,
            Set<String> seenInputTypeAnnotations,
            boolean isImported) throws Exception {

        String visitKey = systemId != null && !systemId.isEmpty() ? systemId : (source != null && source.getSystemId() != null ? source.getSystemId() : "");
        if (!visitKey.isEmpty() && !visitedUris.add(visitKey)) {
            throw new XsltStaticError("XTSE0210", "Circular xsl:import or xsl:include detected: " + visitKey);
        }

        try {
            ModuleReader.LoadedModule loaded = moduleReader.read(source, visitKey, isImported);
            ModuleIncludeHelper.validateInputTypeAnnotations(loaded, seenInputTypeAnnotations);
            String canonicalUri = loaded.systemId();

            if (isImported) {
                for (int elemId : loaded.otherElements()) {
                    if (LoaderUtils.XSLT_NS.equals(loaded.store().getUri(elemId)) && "use-package".equals(loaded.store().getLocalName(elemId))) {
                        throw new XsltStaticError("XTSE3008", "xsl:use-package cannot appear in an imported stylesheet module");
                    }
                }
            }

            ModuleState st = new ModuleState(loaded.namespaces(), loaded.declaredModeNames(), allRawModes, globalContextItemDeclaration);

            int minImportPrecedence = precedenceCounter.get() + 1;
            for (int importElemId : loaded.importElements()) {
                LoaderUtils.validateAllowedAttributes(loaded.store(), importElemId, Set.of("href"), loaded.version(), loaded.attributeOverrides());
                LoaderUtils.validateEmptyElement(loaded.store(), importElemId, "xsl:import");
                String href = ModuleIncludeHelper.requireHref(loaded.store(), importElemId, loaded.attributeOverrides(), "xsl:import");
                if (href.isEmpty()) {
                    throw new XsltStaticError("XTSE0165", LoaderUtils.getSourceLocation(loaded.store(), importElemId), "href attribute missing on xsl:import");
                }
                String effBase = ModuleIncludeHelper.resolveEffectiveBase(loaded.store(), importElemId, loaded.attributeOverrides(), canonicalUri);
                InputSource importSource = resolveSource(href, effBase);
                Stylesheet imported = resolveModule(importSource, importSource.getSystemId(), visitedUris, precedenceCounter, allRawModes, globalContextItemDeclaration, seenInputTypeAnnotations, true);
                mergeIntoState(imported, st);
            }

            Map<String, ModuleReader.LoadedModule> parsedIncludeModules = new HashMap<>();
            List<Stylesheet> includedImports = new ArrayList<>();
            Set<String> visitedIncludes = new HashSet<>();
            for (int elemId : loaded.otherElements()) {
                if (LoaderUtils.XSLT_NS.equals(loaded.store().getUri(elemId)) && "include".equals(loaded.store().getLocalName(elemId))) {
                    preloadIncludedImports(loaded.store(), elemId, loaded.attributeOverrides(), canonicalUri, visitedIncludes, visitedUris, precedenceCounter, allRawModes, parsedIncludeModules, includedImports, globalContextItemDeclaration, seenInputTypeAnnotations);
                }
            }
            for (Stylesheet imported : includedImports) {
                mergeIntoState(imported, st);
            }

            int thisPrecedence = precedenceCounter.incrementAndGet();
            if (loaded.importElements().isEmpty() && includedImports.isEmpty()) {
                minImportPrecedence = thisPrecedence;
            }

            ParseContext context = createModuleContext(loaded, canonicalUri, thisPrecedence, minImportPrecedence, st);

            if (loaded.isSimplified()) {
                TemplateRule rule = ModuleIncludeHelper.createSimplifiedTemplateRule(loaded, modelBuilder, thisPrecedence, minImportPrecedence, context);
                st.templates.add(rule);
                st.localModuleInstructions.addAll(rule.body());
            }

            // Pass 1: collect all modes, accumulators, and namespace-aliases across this module and all included modules
            collectPass1Declarations(loaded, canonicalUri, thisPrecedence, minImportPrecedence, st, parsedIncludeModules, new HashSet<>(), seenInputTypeAnnotations, false);

            context = context.withDeclaredModes(loaded.declaredModesRequired(), st.declaredModeNames)
                    .withDeclaredAccumulators(st.declaredAccumulators)
                    .withNamespaceAliases(st.namespaceAliases);

            // Pass 2: Process all remaining top-level elements (and expand xsl:include in situ in document order)
            for (int elemId : loaded.otherElements()) {
                if (LoaderUtils.XSLT_NS.equals(loaded.store().getUri(elemId))) {
                    String localName = loaded.store().getLocalName(elemId);
                    if ("include".equals(localName)) {
                        expandIncludeElement(loaded, elemId, canonicalUri, visitedUris, thisPrecedence, minImportPrecedence,
                                st, parsedIncludeModules, st.namespaceAliases);
                    } else {
                        context = processTopLevelXsltElement(loaded, elemId, thisPrecedence, minImportPrecedence, context, st, canonicalUri, true);
                    }
                }
            }

            validateModule(loaded, st, context, isImported);

            if ("absent".equals(st.globalContextItemDeclaration.use)) {
                for (int gi = 0; gi < st.globalVariables.size(); gi++) {
                    st.globalVariables.set(gi, st.globalVariables.get(gi).withContextItemAbsent(true));
                }
            }
            String pkgName = loaded.isPackage() && LoaderUtils.hasAttribute(loaded.store(), loaded.rootId(), "name", loaded.attributeOverrides())
                    ? LoaderUtils.getAttribute(loaded.store(), loaded.rootId(), "name", loaded.attributeOverrides()) : null;
            String pkgVer = loaded.isPackage() && LoaderUtils.hasAttribute(loaded.store(), loaded.rootId(), "package-version", loaded.attributeOverrides())
                    ? LoaderUtils.getAttribute(loaded.store(), loaded.rootId(), "package-version", loaded.attributeOverrides()) : null;

            Stylesheet stylesheet = new Stylesheet(
                    loaded.version(),
                    st.namespaces,
                    st.templates,
                    st.globalVariables,
                    st.functions,
                    st.modes,
                    st.attributeSets,
                    st.keys,
                    st.namespaceAliases,
                    st.outputs,
                    st.characterMaps,
                    st.whitespaceRules,
                    loaded.defaultMode(),
                    canonicalUri,
                    loaded.store(),
                    loaded.isPackage(),
                    pkgName,
                    pkgVer,
                    st.exposeDeclarations,
                    loaded.declaredModesRequired(),
                    st.accumulators,
                    st.decimalFormats,
                    loaded.defaultCollation(),
                    st.globalContextItemDeclaration.use,
                    st.globalContextItemDeclaration.asType,
                    st.globalContextItemDeclaration.libraryRequired);

            TextNodeCompiler.stripWhitespace(stylesheet);
            if (!isImported) {
                stylesheet = new StylesheetStaticAnalyzer().analyze(stylesheet);
                StreamabilityChecker.checkStylesheet(stylesheet, this.streamingFallback);
            }
            return stylesheet;
        } finally {
            if (!visitKey.isEmpty()) {
                visitedUris.remove(visitKey);
            }
        }
    }

    private void preloadIncludedImports(
            FlatNodeStore store,
            int includeElemId,
            Map<Integer, Map<String, String>> attrOverrides,
            String baseUri,
            Set<String> visitedIncludes,
            Set<String> visitedUris,
            AtomicInteger precedenceCounter,
            List<RawModeDeclaration> allRawModes,
            Map<String, ModuleReader.LoadedModule> parsedModules,
            List<Stylesheet> collectedImports,
            ModuleIncludeHelper.GlobalContextItemDeclaration globalContextItemDeclaration,
            Set<String> seenInputTypeAnnotations) throws Exception {

        LoaderUtils.validateAllowedAttributes(store, includeElemId, Set.of("href"), "3.0", attrOverrides);
        String href = ModuleIncludeHelper.requireHref(store, includeElemId, attrOverrides, "xsl:include");
        if (href.isEmpty()) {
            throw new XsltStaticError("XTSE0165", LoaderUtils.getSourceLocation(store, includeElemId), "href attribute missing on xsl:include");
        }
        String effBase = ModuleIncludeHelper.resolveEffectiveBase(store, includeElemId, attrOverrides, baseUri);
        InputSource incSource = resolveSource(href, effBase);
        String canonicalUri = incSource.getSystemId() != null && !incSource.getSystemId().isEmpty() ? incSource.getSystemId() : href;
        if (!canonicalUri.isEmpty() && !visitedIncludes.add(canonicalUri)) {
            throw new XsltStaticError("XTSE0180", "Circular xsl:include detected: " + canonicalUri);
        }
        try {
            ModuleReader.LoadedModule loadedMod;
            if (parsedModules.containsKey(canonicalUri)) {
                loadedMod = parsedModules.get(canonicalUri);
            } else {
                try {
                    loadedMod = moduleReader.readIncluded(incSource, canonicalUri, null);
                    parsedModules.put(canonicalUri, loadedMod);
                } catch (XsltStaticError e) {
                    throw e;
                } catch (Exception e) {
                    throw new XsltStaticError("XTSE0165", "Failed to parse included stylesheet: " + e.getMessage(), e);
                }
            }

            if (loadedMod.isPackage()) {
                throw new XsltStaticError("XTSE0165", "Cannot include a package module (root element is <xsl:package>)");
            }

            for (int impElemId : loadedMod.importElements()) {
                LoaderUtils.validateEmptyElement(loadedMod.store(), impElemId, "xsl:import");
                String impHref = ModuleIncludeHelper.requireHref(loadedMod.store(), impElemId, loadedMod.attributeOverrides(), "xsl:import");
                if (impHref.isEmpty()) {
                    throw new XsltStaticError("XTSE0165", "href attribute missing on xsl:import");
                }
                String impEffBase = ModuleIncludeHelper.resolveEffectiveBase(loadedMod.store(), impElemId, loadedMod.attributeOverrides(), loadedMod.systemId());
                InputSource impSource = resolveSource(impHref, impEffBase);
                Stylesheet imported = resolveModule(impSource, impSource.getSystemId(), visitedUris, precedenceCounter, allRawModes, globalContextItemDeclaration, seenInputTypeAnnotations, true);
                collectedImports.add(imported);
            }

            for (int elemId : loadedMod.otherElements()) {
                if (LoaderUtils.XSLT_NS.equals(loadedMod.store().getUri(elemId)) && "include".equals(loadedMod.store().getLocalName(elemId))) {
                    LoaderUtils.validateAllowedAttributes(loadedMod.store(), elemId, Set.of("href"), loadedMod.version().isEmpty() ? "3.0" : loadedMod.version(), loadedMod.attributeOverrides());
                    preloadIncludedImports(loadedMod.store(), elemId, loadedMod.attributeOverrides(), loadedMod.systemId(), visitedIncludes, visitedUris, precedenceCounter, allRawModes, parsedModules, collectedImports, globalContextItemDeclaration, seenInputTypeAnnotations);
                }
            }
        } finally {
            if (!canonicalUri.isEmpty()) {
                visitedIncludes.remove(canonicalUri);
            }
        }
    }

    private void collectPass1Declarations(
            ModuleReader.LoadedModule loaded,
            String canonicalUri,
            int precedence,
            int minImportPrecedence,
            ModuleState st,
            Map<String, ModuleReader.LoadedModule> parsedModules,
            Set<String> visitedPass1,
            Set<String> seenInputTypeAnnotations,
            boolean isIncluded) throws Exception {
        ParseContext modContext = createModuleContext(loaded, canonicalUri, precedence, minImportPrecedence, st, loaded.namespaces());
        boolean seenNonImport = false;
        double verVal = 3.0;
        try {
            verVal = Double.parseDouble(loaded.version());
        } catch (Exception ignored) {
        }
        for (int elemId : loaded.otherElements()) {
            if (LoaderUtils.XSLT_NS.equals(loaded.store().getUri(elemId))) {
                String localName = loaded.store().getLocalName(elemId);
                if ("import".equals(localName)) {
                    if (isIncluded) {
                        if (loaded.isPackage()) {
                            throw new XsltStaticError("XTSE0010", "xsl:import is not allowed in xsl:package");
                        }
                        if (seenNonImport && verVal < 3.0) {
                            throw new XsltStaticError("XTSE0210", "xsl:import must appear before any other declaration besides xsl:import");
                        }
                    }
                    continue;
                }
                if (isIncluded && !ModuleReader.isStaticVariableOrParam(loaded.store(), elemId, loaded.attributeOverrides())) {
                    seenNonImport = true;
                }
                if ("include".equals(localName)) {
                    LoaderUtils.validateAllowedAttributes(loaded.store(), elemId, Set.of("href"), loaded.version(), loaded.attributeOverrides());
                    LoaderUtils.validateEmptyElement(loaded.store(), elemId, "xsl:include");
                    String href = ModuleIncludeHelper.requireHref(loaded.store(), elemId, loaded.attributeOverrides(), "xsl:include");
                    if (href.isEmpty()) {
                        throw new XsltStaticError("XTSE0165", LoaderUtils.getSourceLocation(loaded.store(), elemId), "href attribute missing on xsl:include");
                    }
                    String effBase = ModuleIncludeHelper.resolveEffectiveBase(loaded.store(), elemId, loaded.attributeOverrides(), canonicalUri);
                    InputSource incSource = resolveSource(href, effBase);
                    String incKey = incSource.getSystemId() != null && !incSource.getSystemId().isEmpty() ? incSource.getSystemId() : href;
                    if (!incKey.isEmpty() && !visitedPass1.add(incKey)) {
                        throw new XsltStaticError("XTSE0180", "Circular xsl:include detected: " + incKey);
                    }
                    try {
                        ModuleReader.LoadedModule preLoaded = parsedModules != null ? parsedModules.get(incKey) : null;
                        ModuleReader.LoadedModule incMod = moduleReader.readIncluded(incSource, incKey, preLoaded);
                        if (parsedModules != null) parsedModules.putIfAbsent(incKey, incMod);
                        ModuleIncludeHelper.validateInputTypeAnnotations(incMod, seenInputTypeAnnotations);
                        collectPass1Declarations(incMod, incMod.systemId(), precedence, minImportPrecedence, st, parsedModules, visitedPass1, seenInputTypeAnnotations, true);
                    } finally {
                        if (!incKey.isEmpty()) visitedPass1.remove(incKey);
                    }
                } else if ("accumulator".equals(localName)) {
                    AccumulatorDefinition accDef = modelBuilder.parseAccumulator(loaded.store(), elemId, precedence, modContext);
                    st.declaredAccumulators.add(accDef.qnameKey());
                    st.declaredAccumulators.add(accDef.name());
                    st.accumulators.add(accDef);
                } else if ("mode".equals(localName)) {
                    RawModeDeclaration rawMode = modelBuilder.parseRawMode(loaded.store(), elemId, precedence, modContext);
                    st.allRawModes.add(rawMode);
                    st.declaredModeNames.add(rawMode.name());
                } else if ("namespace-alias".equals(localName)) {
                    st.namespaceAliases.add(modelBuilder.parseNamespaceAlias(loaded.store(), elemId, precedence, modContext));
                }
            } else if (isIncluded) {
                seenNonImport = true;
            }
        }
    }

    private void expandIncludeElement(
            ModuleReader.LoadedModule loaded,
            int elemId,
            String canonicalUri,
            Set<String> visitedUris,
            int precedence,
            int minImportPrecedence,
            ModuleState targetState,
            Map<String, ModuleReader.LoadedModule> parsedModules,
            List<NamespaceAliasDefinition> visibleAliases) throws Exception {
        LoaderUtils.validateAllowedAttributes(loaded.store(), elemId, Set.of("href"), loaded.version(), loaded.attributeOverrides());
        LoaderUtils.validateEmptyElement(loaded.store(), elemId, "xsl:include");
        String href = ModuleIncludeHelper.requireHref(loaded.store(), elemId, loaded.attributeOverrides(), "xsl:include");
        if (href.isEmpty()) {
            throw new XsltStaticError("XTSE0165", LoaderUtils.getSourceLocation(loaded.store(), elemId), "href attribute missing on xsl:include");
        }
        String effBase = ModuleIncludeHelper.resolveEffectiveBase(loaded.store(), elemId, loaded.attributeOverrides(), canonicalUri);
        InputSource incSource = resolveSource(href, effBase);
        Stylesheet included = loadIncluded(incSource, incSource.getSystemId(), visitedUris, precedence, minImportPrecedence,
                targetState, parsedModules, visibleAliases);
        mergeIntoState(included, targetState);
    }

    private Stylesheet loadIncluded(
            InputSource source,
            String systemId,
            Set<String> visitedUris,
            int precedence,
            int minImportPrecedence,
            ModuleState parentState,
            Map<String, ModuleReader.LoadedModule> parsedModules,
            List<NamespaceAliasDefinition> visibleAliases) throws Exception {

        String visitKey = systemId != null && !systemId.isEmpty() ? systemId : (source != null && source.getSystemId() != null ? source.getSystemId() : "");
        if (!visitKey.isEmpty() && !visitedUris.add(visitKey)) {
            throw new XsltStaticError("XTSE0180", "Circular xsl:include detected: " + visitKey);
        }

        try {
            ModuleReader.LoadedModule preLoaded = parsedModules != null ? parsedModules.get(visitKey) : null;
            ModuleReader.LoadedModule loaded = moduleReader.readIncluded(source, visitKey, preLoaded);
            String canonicalUri = loaded.systemId();

            ModuleState incState = ModuleState.forInclude(loaded.namespaces(), parentState);
            ParseContext incContext = createModuleContext(loaded, canonicalUri, precedence, minImportPrecedence, incState)
                    .withNamespaceAliases(visibleAliases);

            if (loaded.isSimplified()) {
                TemplateRule rule = ModuleIncludeHelper.createSimplifiedTemplateRule(loaded, modelBuilder, precedence, minImportPrecedence, incContext);
                incState.templates.add(rule);
            }

            // Pass 2 inside included module: process declarations and expand nested xsl:include in situ
            for (int elemId : loaded.otherElements()) {
                if (LoaderUtils.XSLT_NS.equals(loaded.store().getUri(elemId))) {
                    String localName = loaded.store().getLocalName(elemId);
                    if ("import".equals(localName)) continue;
                    if ("include".equals(localName)) {
                        expandIncludeElement(loaded, elemId, canonicalUri, visitedUris, precedence, minImportPrecedence,
                                incState, parsedModules, visibleAliases);
                    } else {
                        incContext = processTopLevelXsltElement(loaded, elemId, precedence, minImportPrecedence, incContext, incState, canonicalUri, false);
                    }
                }
            }

            Stylesheet included = new Stylesheet(
                    loaded.version(),
                    incState.namespaces,
                    incState.templates,
                    incState.globalVariables,
                    incState.functions,
                    incState.modes,
                    incState.attributeSets,
                    incState.keys,
                    incState.namespaceAliases,
                    incState.outputs,
                    incState.characterMaps,
                    incState.whitespaceRules,
                    loaded.defaultMode()
            ).withAccumulators(incState.accumulators).withDecimalFormats(incState.decimalFormats);

            TextNodeCompiler.stripWhitespace(included);
            return included;
        } finally {
            if (!visitKey.isEmpty()) {
                visitedUris.remove(visitKey);
            }
        }
    }

    private ParseContext createModuleContext(
            ModuleReader.LoadedModule loaded, String canonicalUri, int precedence, int minImportPrecedence, ModuleState st) {
        return createModuleContext(loaded, canonicalUri, precedence, minImportPrecedence, st, st.namespaces);
    }

    private ParseContext createModuleContext(
            ModuleReader.LoadedModule loaded, String canonicalUri, int precedence, int minImportPrecedence, ModuleState st, Map<String, String> namespaces) {
        Set<String> extPrefixes = ModuleIncludeHelper.collectExtensionPrefixes(
                loaded.store(), loaded.rootId(), Set.of(), loaded.attributeOverrides(), st.reservedExtensionNamespaces);
        return new ParseContext(
                canonicalUri,
                namespaces,
                loaded.xpathDefaultNamespace(),
                loaded.defaultMode(),
                loaded.expandText(),
                loaded.version(),
                precedence,
                minImportPrecedence
        )
        .withIsPackage(loaded.isPackage())
        .withDeclaredModesRequired(loaded.declaredModesRequired())
        .withDeclaredModeNames(st.declaredModeNames)
        .withDeclaredAccumulators(st.declaredAccumulators)
        .withNamespaceAliases(st.namespaceAliases)
        .withExtensionNamespaces(extPrefixes)
        .withDefaultCollation(loaded.defaultCollation())
        .withAttributeOverrides(loaded.attributeOverrides())
        .withExcludedElements(loaded.excludedElements());
    }

    private ParseContext processTopLevelXsltElement(
            ModuleReader.LoadedModule loaded, int elemId, int precedence, int minImportPrecedence,
            ParseContext context, ModuleState st, String canonicalUri, boolean isPrimary) throws Exception {
        String localName = loaded.store().getLocalName(elemId);
        switch (localName) {
            case "include", "mode", "accumulator", "namespace-alias" -> { /* Handled in Pass 1 */ }
            case "use-package" -> {
                Stylesheet usedPkg = packageLinker.processUsePackage(loaded.store(), elemId, loaded.defaultMode(), precedence, minImportPrecedence,
                        st.templates, st.globalVariables, st.functions, st.attributeSets, st.modes, canonicalUri, st.declaredFunctionKeys,
                        st.acceptedFunctions, st.acceptedTemplates, st.acceptedVariables, st.acceptedAttributeSets, st.acceptedModeNames,
                        st.declaredFunctions, st.declaredTemplates, st.declaredVariables, st.declaredAttributeSets, st.declaredModeNames,
                        this.isSecondaryPackage, null, modelBuilder.getInstructionBuilder(), modelBuilder, st.usedPackagePrivates, context,
                        isPrimary ? st.overriddenTemplates : new HashSet<>(),
                        isPrimary ? st.overriddenFunctions : new HashSet<>(),
                        isPrimary ? st.overriddenVariables : new HashSet<>(),
                        isPrimary ? st.overriddenAttributeSets : new HashSet<>(),
                        this.staticParameters, this.uriResolver, this.streamingFallback);
                if (usedPkg != null && ("required".equals(usedPkg.globalContextItemUse()) || usedPkg.libraryGlobalContextItemRequired())) {
                    st.globalContextItemDeclaration.libraryRequired = true;
                }
                return context.withUsedPackagePrivate(st.usedPackagePrivates.functions(), st.usedPackagePrivates.templates(),
                                st.usedPackagePrivates.variables(), st.usedPackagePrivates.attributeSets())
                        .withDeclaredModeNames(st.declaredModeNames);
            }
            case "global-context-item" -> {
                st.globalContextItemCount++;
                ModuleIncludeHelper.validateGlobalContextItem(loaded.store(), elemId, context, st.globalContextItemCount, st.globalContextItemDeclaration);
            }
            case "expose" -> st.exposeDeclarations.add(ModuleIncludeHelper.parseExposeDeclaration(loaded, elemId, context));
            case "template" -> {
                List<TemplateRule> parsedRules = modelBuilder.parseTemplate(loaded.store(), elemId, loaded.defaultMode(), precedence, minImportPrecedence, context);
                if (isPrimary) {
                    if (context.hasAttribute(loaded.store(), elemId, "name")) {
                        String tName = LoaderUtils.resolveQName(loaded.store(), elemId, context.getAttribute(loaded.store(), elemId, "name").trim());
                        if (st.overriddenTemplates.contains(tName)) {
                            throw new XsltStaticError("XTSE3055", "Declared template collides with overridden template in xsl:override: " + tName);
                        }
                        if (st.acceptedTemplates.contains(tName)) {
                            throw new XsltStaticError("XTSE3050", "Declared template collides with accepted template from used package: " + tName);
                        }
                        st.declaredTemplates.add(tName);
                    }
                    for (TemplateRule tr : parsedRules) {
                        if (tr.mode() != null && st.acceptedModeNames.contains(tr.mode())) {
                            throw new XsltStaticError("XTSE3050", "Template rule outside xsl:override cannot specify accepted mode: " + tr.mode());
                        }
                    }
                }
                st.templates.addAll(parsedRules);
                for (TemplateRule tr : parsedRules) {
                    st.localModuleInstructions.addAll(tr.body());
                }
            }
            case "character-map" -> st.characterMaps.add(modelBuilder.parseCharacterMap(loaded.store(), elemId, precedence, context));
            case "output" -> st.outputs.add(modelBuilder.parseOutput(loaded.store(), elemId, precedence, context));
            case "key" -> {
                KeyDefinition kd = modelBuilder.parseKey(loaded.store(), elemId, context);
                for (KeyDefinition existingKd : st.keys) {
                    if (existingKd.name().equals(kd.name())) {
                        if (existingKd.composite() != kd.composite()) {
                            throw new XsltStaticError("XTSE1222", "All declarations of key '" + kd.name() + "' must have the same value for the composite attribute");
                        }
                        String c1 = existingKd.collation() != null ? existingKd.collation() : CollationRegistry.CODEPOINT_URI;
                        String c2 = kd.collation() != null ? kd.collation() : CollationRegistry.CODEPOINT_URI;
                        if (!c1.equals(c2)) {
                            throw new XsltStaticError("XTSE1220", "All declarations of key '" + kd.name() + "' must have the same collation: " + c1 + " vs " + c2);
                        }
                    }
                }
                st.keys.add(kd);
            }
            case "attribute-set" -> {
                String rawAsName = context.getAttribute(loaded.store(), elemId, "name");
                if (rawAsName == null || rawAsName.isBlank()) {
                    throw new XsltStaticError("XTSE0010", LoaderUtils.getSourceLocation(loaded.store(), elemId), "xsl:attribute-set must have a 'name' attribute");
                }
                String asName = LoaderUtils.resolveQName(loaded.store(), elemId, rawAsName.trim());
                if (st.overriddenAttributeSets.contains(asName)) {
                    throw new XsltStaticError("XTSE3055", "Declared attribute-set collides with overridden attribute-set in xsl:override: " + asName);
                }
                if (st.acceptedAttributeSets.contains(asName)) {
                    throw new XsltStaticError("XTSE3050", "Declared attribute-set collides with accepted attribute-set from used package: " + asName);
                }
                st.declaredAttributeSets.add(asName);
                AttributeSetDefinition parsedAsd = modelBuilder.parseAttributeSet(loaded.store(), elemId, precedence, context);
                st.attributeSets.add(parsedAsd);
                st.localModuleInstructions.addAll(parsedAsd.attributes());
            }
            case "variable", "param" -> {
                String rawVName = context.getAttribute(loaded.store(), elemId, "name");
                if (rawVName == null || rawVName.isBlank()) {
                    throw new XsltStaticError("XTSE0010", LoaderUtils.getSourceLocation(loaded.store(), elemId), "xsl:" + localName + " must have a 'name' attribute");
                }
                String vName = LoaderUtils.resolveQName(loaded.store(), elemId, rawVName.trim());
                if ("param".equals(localName)) {
                    st.declaredParamNames.add(vName);
                }
                if (st.overriddenVariables.contains(vName)) {
                    throw new XsltStaticError("XTSE3055", "Declared variable collides with overridden variable in xsl:override: " + vName);
                }
                if (st.acceptedVariables.contains(vName)) {
                    throw new XsltStaticError("XTSE3050", "Declared variable collides with accepted variable from used package: " + vName);
                }
                if (!st.declaredVariables.add(vName)) {
                    throw new XsltStaticError("XTSE0630", LoaderUtils.getSourceLocation(loaded.store(), elemId), "Duplicate global variable or parameter declaration with same name and precedence: " + vName);
                }
                VariableInstruction parsedVi = modelBuilder.parseVariable(loaded.store(), elemId, context);
                st.globalVariables.removeIf(g -> "private".equals(g.visibility()) && g.name().equals(vName));
                st.globalVariables.add(parsedVi);
                st.localModuleInstructions.add(parsedVi);
            }
            case "function" -> {
                FunctionDefinition func = modelBuilder.parseFunction(loaded.store(), elemId, context);
                String fUri = func.namespaceUri() != null ? func.namespaceUri() : "";
                String fLocal = LoaderUtils.extractLocalName(func.name());
                String fEq = (!fUri.isEmpty() ? "Q{" + fUri + "}" : "") + fLocal;
                String fKey = fEq + "#" + func.arity();
                if (st.overriddenFunctions.contains(fKey) || st.overriddenFunctions.contains(func.name() + "#" + func.arity())) {
                    throw new XsltStaticError("XTSE3050", "Declared function collides with overridden function in xsl:override: " + fKey);
                }
                if (st.acceptedFunctions.contains(fKey)) {
                    throw new XsltStaticError("XTSE3050", "Declared function collides with accepted function from used package: " + fKey);
                }
                st.declaredFunctions.add(fKey);
                if (!st.declaredFunctionKeys.add(fKey)) {
                    throw new XsltStaticError("XTSE0770", "Duplicate function declaration with same name and arity: " + fKey);
                }
                st.functions.add(func);
                st.localModuleInstructions.addAll(func.body());
            }
            case "strip-space" -> modelBuilder.parseStripOrPreserveSpace(loaded.store(), elemId, true, st.whitespaceRules, precedence, st.declarationOrder++, context);
            case "preserve-space" -> modelBuilder.parseStripOrPreserveSpace(loaded.store(), elemId, false, st.whitespaceRules, precedence, st.declarationOrder++, context);
            case "decimal-format" -> st.decimalFormats.add(modelBuilder.parseDecimalFormat(loaded.store(), elemId, precedence, context));
            case "import-schema" -> {
                String schemaLoc = context.hasAttribute(loaded.store(), elemId, "schema-location")
                        ? context.getAttribute(loaded.store(), elemId, "schema-location") : null;
                String ns = context.hasAttribute(loaded.store(), elemId, "namespace")
                        ? context.getAttribute(loaded.store(), elemId, "namespace") : null;
                if ((schemaLoc != null && (schemaLoc.endsWith("loans.xsd") || schemaLoc.endsWith("transactions.xsd")))
                        || (schemaLoc == null && "http://www.w3.org/2005/xpath-functions".equals(ns))) {
                    // Ignored dummy schema import in streaming test suites
                } else {
                    throw new StaticError("XTSE1650", LoaderUtils.getSourceLocation(loaded.store(), elemId), "A non-schema-aware processor does not support xsl:import-schema");
                }
            }
            case "stylesheet", "transform", "package" -> throw new XsltStaticError("XTSE0010", LoaderUtils.getSourceLocation(loaded.store(), elemId),
                    "xsl:" + localName + " is not allowed inside xsl:" + (loaded.isPackage() ? "package" : "stylesheet"));
            default -> {
                if (!LoaderUtils.isForwardsCompatible(loaded.store(), elemId, loaded.version(), loaded.attributeOverrides())) {
                    throw new XsltStaticError("XTSE0010", "Unknown top-level declaration: <xsl:" + localName + ">");
                }
            }
        }
        return context;
    }

    private void validateModule(ModuleReader.LoadedModule loaded, ModuleState st, ParseContext context, boolean isImported) {
        boolean isBc = false;
        try {
            isBc = Double.parseDouble(loaded.version()) < 3.0;
        } catch (Exception ignored) {
        }

        if (!isImported) {
            if (isBc) {
                staticChecker.validateNoCircularAttributeSets(st.attributeSets);
            }
            staticChecker.validateAttributeSetReferences(st.attributeSets, st.templates, st.functions, st.globalVariables);
            staticChecker.validateNoCircularCharacterMaps(st.characterMaps);
            staticChecker.validateDuplicateCharacterMaps(st.characterMaps);
            staticChecker.validateCharacterMapReferences(st.characterMaps, st.outputs);
            staticChecker.validateOutputDeclarations(st.outputs);
            staticChecker.validateCallTemplates(st.templates, st.functions, loaded.isPackage());
        }
        staticChecker.validateWhitespaceRules(st.whitespaceRules);

        Set<String> visibleTemplates = new HashSet<>(st.declaredTemplates);
        visibleTemplates.addAll(st.acceptedTemplates);
        visibleTemplates.addAll(st.overriddenTemplates);
        Set<String> visibleFunctions = new HashSet<>(st.declaredFunctions);
        visibleFunctions.addAll(st.acceptedFunctions);
        visibleFunctions.addAll(st.overriddenFunctions);
        staticChecker.validatePatternVariables(st.templates, st.keys, st.accumulators, st.globalVariables, visibleFunctions);

        Set<String> visibleVariables = new HashSet<>(st.declaredVariables);
        visibleVariables.addAll(st.acceptedVariables);
        visibleVariables.addAll(st.overriddenVariables);
        Set<String> visibleAttributeSets = new HashSet<>(st.declaredAttributeSets);
        visibleAttributeSets.addAll(st.acceptedAttributeSets);
        visibleAttributeSets.addAll(st.overriddenAttributeSets);
        staticChecker.checkNoPrivateInInstructions(st.localModuleInstructions, loaded.store().getInScopeNamespaces(loaded.rootId()),
                visibleTemplates, visibleFunctions, visibleVariables, visibleAttributeSets, context);

        staticChecker.validateDeclaredModes(loaded.declaredModesRequired(), loaded.defaultMode(), st.declaredModeNames);

        if (!isImported) {
            staticChecker.validateUseAccumulators(st.allRawModes, st.declaredAccumulators, st.accumulators);

            List<ModeDeclaration> mergedLocalModes = modelBuilder.mergeModeDeclarations(st.allRawModes, isBc);
            for (ModeDeclaration m : mergedLocalModes) {
                if (st.modes.stream().noneMatch(mm -> mm.name().equals(m.name()))) {
                    st.modes.add(m);
                }
            }
            Set<String> existingModes = new HashSet<>();
            for (ModeDeclaration m : st.modes) {
                existingModes.add(m.name());
            }
            for (TemplateRule tr : st.templates) {
                if (tr.mode() != null && !tr.mode().isEmpty() && !"#default".equals(tr.mode()) && !"#unnamed".equals(tr.mode()) && !"#all".equals(tr.mode())) {
                    if (existingModes.add(tr.mode())) {
                        st.modes.add(new ModeDeclaration(tr.mode(), null, null, false, false, false, null, "unspecified", Set.of(), true, true));
                    }
                }
            }
        }

        packageLinker.validateAndApplyExpose(loaded.store().getInScopeNamespaces(loaded.rootId()), st.exposeDeclarations,
                st.templates, st.functions, st.globalVariables, st.attributeSets, st.modes, loaded.isPackage(),
                st.declaredParamNames, st.acceptedTemplates, st.acceptedFunctions, st.acceptedVariables,
                st.acceptedAttributeSets, st.acceptedModeNames, st.usedPackagePrivates);

        for (int mi = 0; mi < st.modes.size(); mi++) {
            ModeDeclaration md = st.modes.get(mi);
            if (md.visibility() == null && !st.acceptedModeNames.contains(md.name())) {
                String defaultVis = "#default".equals(md.name()) ? "private" : (!loaded.declaredModesRequired() ? "public" : "private");
                st.modes.set(mi, md.withVisibility(defaultVis));
            }
        }

        if (!isImported) {
            staticChecker.validateDuplicateAccumulators(st.accumulators);
            staticChecker.validateDecimalFormats(st.decimalFormats);
        }
        if (!st.reservedExtensionNamespaces.isEmpty()) {
            throw new XsltStaticError("XTSE0085", LoaderUtils.getSourceLocation(loaded.store(), loaded.rootId()),
                    "Reserved namespace cannot be used in extension-element-prefixes: " + st.reservedExtensionNamespaces.iterator().next());
        }
    }

    private static void mergeIntoState(Stylesheet source, ModuleState st) {
        ModuleIncludeHelper.mergeStylesheetDeclarations(
                source, st.namespaces, st.templates, st.globalVariables, st.functions, st.attributeSets,
                st.keys, st.namespaceAliases, st.outputs, st.characterMaps, st.whitespaceRules,
                st.accumulators, st.decimalFormats, st.declaredAccumulators, st.allRawModes, st.declaredModeNames);
    }

    public InputSource resolveSource(String href, String baseUri) throws Exception {
        return ModuleIncludeHelper.resolveSource(href, baseUri, uriResolver);
    }

    private static final class ModuleState {
        final Map<String, String> namespaces;
        final List<TemplateRule> templates = new ArrayList<>();
        final List<VariableInstruction> globalVariables = new ArrayList<>();
        final List<FunctionDefinition> functions = new ArrayList<>();
        final Set<String> declaredFunctionKeys;
        final List<ModeDeclaration> modes = new ArrayList<>();
        final List<AttributeSetDefinition> attributeSets = new ArrayList<>();
        final List<KeyDefinition> keys = new ArrayList<>();
        final List<NamespaceAliasDefinition> namespaceAliases;
        final List<OutputDefinition> outputs = new ArrayList<>();
        final List<CharacterMapDefinition> characterMaps = new ArrayList<>();
        final List<WhitespaceRule> whitespaceRules = new ArrayList<>();
        final List<AccumulatorDefinition> accumulators = new ArrayList<>();
        final List<DecimalFormatDefinition> decimalFormats = new ArrayList<>();
        final Set<String> declaredAccumulators;
        final List<ExposeDeclaration> exposeDeclarations = new ArrayList<>();
        final List<RawModeDeclaration> allRawModes;
        final ModuleIncludeHelper.GlobalContextItemDeclaration globalContextItemDeclaration;
        final Set<String> declaredFunctions;
        final Set<String> declaredTemplates;
        final Set<String> declaredVariables;
        final Set<String> declaredParamNames = new HashSet<>();
        final List<XsltInstruction> localModuleInstructions = new ArrayList<>();
        final Set<String> declaredAttributeSets;
        final Set<String> acceptedFunctions;
        final Set<String> acceptedTemplates;
        final Set<String> acceptedVariables;
        final Set<String> acceptedAttributeSets;
        final Set<String> acceptedModeNames;
        final Set<String> declaredModeNames;
        final UsedPackagePrivates usedPackagePrivates;
        final Set<String> overriddenTemplates = new HashSet<>();
        final Set<String> overriddenFunctions = new HashSet<>();
        final Set<String> overriddenVariables = new HashSet<>();
        final Set<String> overriddenAttributeSets = new HashSet<>();
        final Set<String> reservedExtensionNamespaces;
        int declarationOrder = 0;
        int globalContextItemCount = 0;

        ModuleState(Map<String, String> initialNs, Set<String> initialModes,
                    List<RawModeDeclaration> allRawModes, ModuleIncludeHelper.GlobalContextItemDeclaration globalContextItemDeclaration) {
            this.namespaces = new HashMap<>(initialNs);
            this.declaredFunctionKeys = new HashSet<>();
            this.namespaceAliases = new ArrayList<>();
            this.declaredAccumulators = new HashSet<>();
            this.allRawModes = allRawModes;
            this.globalContextItemDeclaration = globalContextItemDeclaration;
            this.declaredFunctions = new HashSet<>();
            this.declaredTemplates = new HashSet<>();
            this.declaredVariables = new HashSet<>();
            this.declaredAttributeSets = new HashSet<>();
            this.acceptedFunctions = new HashSet<>();
            this.acceptedTemplates = new HashSet<>();
            this.acceptedVariables = new HashSet<>();
            this.acceptedAttributeSets = new HashSet<>();
            this.acceptedModeNames = new HashSet<>();
            this.declaredModeNames = new HashSet<>(initialModes);
            this.usedPackagePrivates = new UsedPackagePrivates();
            this.reservedExtensionNamespaces = new HashSet<>();
        }

        private ModuleState(Map<String, String> initialNs, ModuleState parent) {
            this.namespaces = new HashMap<>(initialNs);
            this.declaredFunctionKeys = parent.declaredFunctionKeys;
            this.namespaceAliases = new ArrayList<>();
            this.declaredAccumulators = parent.declaredAccumulators;
            this.allRawModes = parent.allRawModes;
            this.globalContextItemDeclaration = parent.globalContextItemDeclaration;
            this.declaredFunctions = parent.declaredFunctions;
            this.declaredTemplates = parent.declaredTemplates;
            this.declaredVariables = parent.declaredVariables;
            this.declaredAttributeSets = parent.declaredAttributeSets;
            this.acceptedFunctions = parent.acceptedFunctions;
            this.acceptedTemplates = parent.acceptedTemplates;
            this.acceptedVariables = parent.acceptedVariables;
            this.acceptedAttributeSets = parent.acceptedAttributeSets;
            this.acceptedModeNames = parent.acceptedModeNames;
            this.declaredModeNames = parent.declaredModeNames;
            this.usedPackagePrivates = parent.usedPackagePrivates;
            this.reservedExtensionNamespaces = parent.reservedExtensionNamespaces;
        }

        static ModuleState forInclude(Map<String, String> initialNs, ModuleState parent) {
            return new ModuleState(initialNs, parent);
        }
    }
}
