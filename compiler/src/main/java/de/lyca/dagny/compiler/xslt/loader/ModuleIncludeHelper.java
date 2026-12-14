// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.CharacterMapDefinition;
import de.lyca.dagny.compiler.xslt.model.DecimalFormatDefinition;
import de.lyca.dagny.compiler.xslt.model.ExposeDeclaration;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.NamespaceAliasDefinition;
import de.lyca.dagny.compiler.xslt.model.OutputDefinition;
import de.lyca.dagny.compiler.xslt.model.PriorityCalculator;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WhitespaceRule;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.loader.SafeHttpLoader;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import org.xml.sax.InputSource;

import de.lyca.dagny.jaxp.xpath.DagnyDomBridge;
import de.lyca.dagny.runtime.nodestore.NamePool;
import javax.xml.transform.Source;
import javax.xml.transform.URIResolver;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamSource;
import java.io.File;
import java.io.FileInputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Helper utilities for stylesheet module URI/fragment resolution, base-URI computation,
 * metadata collection, and top-level declaration merging.
 */
final class ModuleIncludeHelper {

    static final class GlobalContextItemDeclaration {
        boolean declared;
        String use;
        SequenceType asType;
        boolean libraryRequired;
    }

    private ModuleIncludeHelper() {}

    static String stripFragment(String uri) {
        if (uri == null) return null;
        int hash = uri.indexOf('#');
        return hash >= 0 ? uri.substring(0, hash) : uri;
    }

    static InputSource resolveSource(String href, String baseUri, URIResolver uriResolver) throws Exception {
        return resolveSource(href, baseUri, uriResolver, XmlSecurityPolicy.DEFAULT);
    }

    static InputSource resolveSource(String href, String baseUri, URIResolver uriResolver, XmlSecurityPolicy securityPolicy) throws Exception {
        XmlSecurityPolicy policy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
        String origHref = href != null ? href : "";
        if (uriResolver != null) {
            Source source = uriResolver.resolve(origHref, baseUri);
            if (source != null) {
                if (source instanceof StreamSource ss) {
                    if (ss.getReader() != null) {
                        InputSource is = new InputSource(ss.getReader());
                        is.setSystemId(ss.getSystemId() != null ? ss.getSystemId() : origHref);
                        return is;
                    }
                    if (ss.getInputStream() != null) {
                        InputSource is = new InputSource(ss.getInputStream());
                        is.setSystemId(ss.getSystemId() != null ? ss.getSystemId() : origHref);
                        return is;
                    }
                } else if (source instanceof DOMSource ds && ds.getNode() != null) {
                    InputSource is = DagnyDomBridge.toInputSource(ds, NamePool.getDefault().createChildPool());
                    if (is.getSystemId() == null) {
                        is.setSystemId(origHref);
                    }
                    return is;
                }
                if (source.getSystemId() != null) {
                    origHref = source.getSystemId();
                }
            }
        }

        int hash = origHref.indexOf('#');
        String hrefNoFrag = hash >= 0 ? origHref.substring(0, hash) : origHref;
        String fragment = hash >= 0 ? origHref.substring(hash) : "";
        String cleanBase = stripFragment(baseUri);

        if (cleanBase != null && !cleanBase.isEmpty()) {
            try {
                URI base = new URI(cleanBase);
                URI resolved = hrefNoFrag.isEmpty() ? base : base.resolve(hrefNoFrag);
                URI resolvedNoFrag = resolved.getFragment() != null
                        ? new URI(resolved.getScheme(), resolved.getSchemeSpecificPart(), null)
                        : resolved;
                String scheme = resolvedNoFrag.getScheme() != null && !resolvedNoFrag.getScheme().isEmpty() ? resolvedNoFrag.getScheme() : "file";
                if (!policy.allowsExternalStylesheet(scheme)) {
                    throw new StaticError("XTSE0165",
                            "External stylesheet access with protocol '" + scheme + "' is disallowed by security policy: " + resolvedNoFrag);
                }
                if ("file".equalsIgnoreCase(resolvedNoFrag.getScheme())) {
                    File file = new File(resolvedNoFrag);
                    if (file.exists()) {
                        InputSource is = new InputSource(new FileInputStream(file));
                        is.setSystemId(resolvedNoFrag.toString() + fragment);
                        return is;
                    }
                } else if ("http".equalsIgnoreCase(resolvedNoFrag.getScheme()) || "https".equalsIgnoreCase(resolvedNoFrag.getScheme())) {
                    InputSource is = new InputSource(SafeHttpLoader.openStream(resolvedNoFrag, policy, policy::allowsExternalStylesheet));
                    is.setSystemId(resolvedNoFrag.toString() + fragment);
                    return is;
                } else if (resolvedNoFrag.getScheme() == null) {
                    File file = new File(resolvedNoFrag.getPath());
                    if (file.exists()) {
                        InputSource is = new InputSource(new FileInputStream(file));
                        is.setSystemId(file.toURI().toString() + fragment);
                        return is;
                    }
                } else {
                    throw new StaticError("XTSE0165", "Unsupported URI scheme for stylesheet module: " + resolvedNoFrag.getScheme());
                }
            } catch (StaticError e) {
                throw e;
            } catch (Exception ignored) {
            }
        }

        if (!hrefNoFrag.isEmpty()) {
            String scheme = extractStylesheetScheme(hrefNoFrag);
            if (!policy.allowsExternalStylesheet(scheme)) {
                throw new StaticError("XTSE0165",
                        "External stylesheet access with protocol '" + scheme + "' is disallowed by security policy: " + origHref);
            }
            File file = new File(hrefNoFrag);
            if (file.exists()) {
                InputSource is = new InputSource(new FileInputStream(file));
                is.setSystemId(file.toURI().toString() + fragment);
                return is;
            }

            try {
                URI uri = new URI(hrefNoFrag);
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    File f = new File(uri);
                    if (f.exists()) {
                        InputSource is = new InputSource(new FileInputStream(f));
                        is.setSystemId(uri.toString() + fragment);
                        return is;
                    }
                } else if ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) {
                    InputSource is = new InputSource(SafeHttpLoader.openStream(uri, policy, policy::allowsExternalStylesheet));
                    is.setSystemId(uri.toString() + fragment);
                    return is;
                }
            } catch (StaticError e) {
                throw e;
            } catch (Exception e) {
                throw new StaticError("XTSE0165",
                        "Cannot resolve stylesheet module: " + origHref + (baseUri != null ? " (baseUri: " + baseUri + ")" : ""), e);
            }
        }
        throw new StaticError("XTSE0165",
                "Cannot resolve stylesheet module: " + origHref + (baseUri != null ? " (baseUri: " + baseUri + ")" : ""));
    }

    private static String extractStylesheetScheme(String hrefNoFrag) {
        try {
            URI uri = new URI(hrefNoFrag);
            String scheme = uri.getScheme();
            if (scheme != null && !scheme.isEmpty()) {
                return scheme;
            }
        } catch (Exception ignored) {
        }
        return "file";
    }

    static int resolveTargetRoot(FlatNodeStore store, String systemId, String notFoundErrCode) {
        if (systemId != null) {
            int hash = systemId.indexOf('#');
            if (hash >= 0) {
                String frag = systemId.substring(hash + 1).trim();
                if (!frag.isEmpty()) {
                    int nodeCount = store.nodeCount();
                    for (int id = 0; id < nodeCount; id++) {
                        if (store.getNodeKind(id) != NodeKind.ELEMENT) continue;
                        String idVal = store.getAttribute(id, "http://www.w3.org/XML/1998/namespace", "id");
                        if (idVal == null) {
                            idVal = store.getAttribute(id, "", "xml:id");
                        }
                        if (idVal == null) {
                            idVal = store.getAttribute(id, "", "id");
                        }
                        if (idVal != null && idVal.trim().equals(frag)) {
                            return id;
                        }
                    }
                    throw new StaticError(notFoundErrCode,
                            "Embedded stylesheet module fragment '#" + frag + "' not found in " + systemId);
                }
            }
        }
        return store.getDocumentElement();
    }

    static String resolveEffectiveBase(FlatNodeStore store, int elemId,
                                       Map<Integer, Map<String, String>> attrOverrides, String fallbackBaseUri) {
        String cleanFallback = stripFragment(fallbackBaseUri);
        if (attrOverrides != null && attrOverrides.containsKey(elemId)) {
            Map<String, String> ov = attrOverrides.get(elemId);
            if (ov.containsKey("xml:base") || ov.containsKey("base")) {
                String baseAttr = ov.containsKey("xml:base") ? ov.get("xml:base") : ov.get("base");
                int parent = store.getParent(elemId);
                String parentBase = parent != NodeStore.NULL_NODE ? stripFragment(store.getBaseUri(parent)) : null;
                if (parentBase == null || parentBase.isEmpty()) {
                    parentBase = cleanFallback;
                }
                return (baseAttr != null && !baseAttr.isEmpty())
                        ? FlatNodeStore.resolveUriString(parentBase, baseAttr)
                        : parentBase;
            }
        }
        String storeBase = stripFragment(store.getBaseUri(elemId));
        if (storeBase != null && !storeBase.isEmpty()) {
            return storeBase;
        }
        String elemBase = LoaderUtils.getAttribute(store, elemId, "http://www.w3.org/XML/1998/namespace", "base", attrOverrides);
        if (elemBase == null || elemBase.isEmpty()) {
            elemBase = LoaderUtils.getAttribute(store, elemId, "xml:base", attrOverrides);
        }
        return (elemBase != null && !elemBase.isEmpty())
                ? FlatNodeStore.resolveUriString(cleanFallback, elemBase)
                : cleanFallback;
    }

    static void mergeStylesheetDeclarations(
            Stylesheet source,
            Map<String, String> namespaces,
            List<TemplateRule> templates,
            List<VariableInstruction> globalVariables,
            List<FunctionDefinition> functions,
            List<AttributeSetDefinition> attributeSets,
            List<KeyDefinition> keys,
            List<NamespaceAliasDefinition> namespaceAliases,
            List<OutputDefinition> outputs,
            List<CharacterMapDefinition> characterMaps,
            List<WhitespaceRule> whitespaceRules,
            List<AccumulatorDefinition> accumulators,
            List<DecimalFormatDefinition> decimalFormats,
            Set<String> declaredAccumulators,
            List<RawModeDeclaration> allRawModes,
            Set<String> declaredModeNames
    ) {
        namespaces.putAll(source.namespaces());
        templates.addAll(source.templates());
        globalVariables.addAll(source.globalVariables());
        functions.addAll(source.functions());
        attributeSets.addAll(source.attributeSets());
        keys.addAll(source.keys());
        namespaceAliases.addAll(source.namespaceAliases());
        outputs.addAll(source.outputs());
        characterMaps.addAll(source.characterMaps());
        whitespaceRules.addAll(source.whitespaceRules());
        accumulators.addAll(source.accumulators());
        decimalFormats.addAll(source.decimalFormats());
        for (AccumulatorDefinition ad : source.accumulators()) {
            declaredAccumulators.add(ad.qnameKey());
            declaredAccumulators.add(ad.name());
        }
        for (RawModeDeclaration rmd : allRawModes) {
            declaredModeNames.add(rmd.name());
        }
    }

    static TemplateRule createSimplifiedTemplateRule(
            ModuleReader.LoadedModule loaded,
            ModelBuilder modelBuilder,
            int thisPrecedence,
            int minImportPrecedence,
            ParseContext context
    ) {
        XPathNode patternAst = XPathParser.parse("/", loaded.xpathDefaultNamespace(), loaded.namespaces());
        double priority = PriorityCalculator.calculateDefaultPriority(patternAst);
        XsltInstruction lreInst = modelBuilder.getInstructionBuilder().parseInstruction(loaded.store(), loaded.rootId(), context);
        List<XsltInstruction> body = List.of(lreInst);
        int ruleDeclId = LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet();
        boolean backwardsCompatible = false;
        try {
            backwardsCompatible = Double.parseDouble(loaded.version()) < 2.0;
        } catch (Exception ignored) {
        }
        TemplateRule rule = new TemplateRule("/", patternAst, priority, loaded.defaultMode(), null, body,
                thisPrecedence, minImportPrecedence, ruleDeclId, null, context.xpathDefaultNamespace(),
                null, false, null, null, loaded.defaultCollation(), context.baseUri(),
                backwardsCompatible, null, false, context.namespaces());
        context.recordLocation(rule, LoaderUtils.getSourceLocation(loaded.store(), loaded.rootId()));
        return rule;
    }

    static void validateGlobalContextItem(
            FlatNodeStore store,
            int elemId,
            ParseContext context,
            int countInModule,
            GlobalContextItemDeclaration globalContextItemDeclaration
    ) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("use", "as"), context.version(), context.attributeOverrides());
        LoaderUtils.validateEmptyElement(store, elemId, "xsl:global-context-item");
        if (countInModule > 1) {
            throw new StaticError("XTSE3087", "More than one xsl:global-context-item declaration in stylesheet module");
        }
        String use = context.hasAttribute(store, elemId, "use") ? context.getAttribute(store, elemId, "use").trim() : "optional";
        if (use.isEmpty() || !Set.of("required", "optional", "absent").contains(use)) {
            throw new StaticError("XTSE0020", "Invalid use attribute on xsl:global-context-item: " + use);
        }
        String as = context.hasAttribute(store, elemId, "as") ? context.getAttribute(store, elemId, "as").trim() : "";
        if ("absent".equals(use) && context.hasAttribute(store, elemId, "as")) {
            throw new StaticError("XTSE3089", "as attribute is not allowed when use absent on xsl:global-context-item");
        }
        if (context.hasAttribute(store, elemId, "as") && as.isEmpty()) {
            throw new StaticError("XTSE0020", "as attribute on xsl:global-context-item cannot be empty");
        }
        SequenceType parsedAs = null;
        if (!as.isEmpty()) {
            if (as.endsWith("?") || as.endsWith("*") || as.endsWith("+")) {
                throw new StaticError("XTSE0020", "Occurrence indicator not allowed on xsl:global-context-item/@as: " + as);
            }
            parsedAs = LoaderUtils.parseSequenceType(as, store, elemId, context.xpathDefaultNamespace());
        }
        if (globalContextItemDeclaration.declared) {
            if (!Objects.equals(globalContextItemDeclaration.use, use)
                    || !Objects.equals(globalContextItemDeclaration.asType, parsedAs)) {
                throw new StaticError("XTSE3087", "Inconsistent xsl:global-context-item declarations across modules");
            }
        } else {
            globalContextItemDeclaration.declared = true;
            globalContextItemDeclaration.use = use;
            globalContextItemDeclaration.asType = parsedAs;
        }
    }

    static ExposeDeclaration parseExposeDeclaration(ModuleReader.LoadedModule loaded, int elemId, ParseContext context) {
        if (!loaded.isPackage()) {
            throw new StaticError("XTSE0010", "xsl:expose is only allowed within xsl:package");
        }
        for (LoaderUtils.NodeAttribute at : LoaderUtils.getEffectiveAttributes(loaded.store(), elemId, loaded.attributeOverrides())) {
            String atName = at.qName();
            if (!atName.startsWith("xmlns") && !atName.startsWith("xml:")) {
                if (!"component".equals(atName) && !"names".equals(atName) && !"visibility".equals(atName)
                        && !"version".equals(atName)
                        && !LoaderUtils.isForwardsCompatible(loaded.store(), elemId, loaded.version(), loaded.attributeOverrides())) {
                    throw new StaticError("XTSE0090", "Attribute '" + atName + "' not allowed on xsl:expose");
                }
            }
        }
        if (!context.hasAttribute(loaded.store(), elemId, "component")) {
            throw new StaticError("XTSE0020", "xsl:expose requires component attribute");
        }
        String comp = context.getAttribute(loaded.store(), elemId, "component").trim();
        if (!Set.of("template", "function", "variable", "attribute-set", "mode", "*").contains(comp)) {
            throw new StaticError("XTSE0020", "Invalid component in xsl:expose: " + comp);
        }
        if (!context.hasAttribute(loaded.store(), elemId, "visibility")) {
            throw new StaticError("XTSE0020", "xsl:expose requires visibility attribute");
        }
        String vis = context.getAttribute(loaded.store(), elemId, "visibility").trim();
        if (!Set.of("public", "private", "final", "abstract").contains(vis)) {
            throw new StaticError("XTSE0020", "Invalid visibility in xsl:expose: " + vis);
        }
        if ("mode".equals(comp) && "abstract".equals(vis)) {
            throw new StaticError("XTSE3025", "component '" + comp + "' cannot have visibility='abstract' in xsl:expose");
        }
        if ("mode".equals(comp) && !Set.of("public", "private", "final").contains(vis)) {
            throw new StaticError("XTSE0020", "xsl:mode cannot have visibility='" + vis + "' in xsl:expose");
        }
        if (!context.hasAttribute(loaded.store(), elemId, "names")) {
            throw new StaticError("XTSE0020", "names attribute missing in xsl:expose");
        }
        String namesStr = context.getAttribute(loaded.store(), elemId, "names").trim();
        if (namesStr.isEmpty()) {
            throw new StaticError("XTSE0020", "names attribute missing or empty in xsl:expose");
        }
        if (namesStr.contains("#unnamed")) {
            throw new StaticError("XTSE0020", "Invalid name in xsl:expose: #unnamed");
        }
        String[] rawTokens = namesStr.split("[ \t\r\n]+");
        List<String> tokens = new ArrayList<>();
        for (String tok : rawTokens) {
            if (tok.isEmpty()) continue;
            if ("*".equals(comp) && !tok.contains("*")) {
                throw new StaticError("XTSE3022", "xsl:expose with component='*' requires wildcard in each token of names attribute: " + tok);
            }
            if (tok.contains(":")) {
                String prefix = tok.substring(0, tok.indexOf(':'));
                if (!"*".equals(prefix) && !tok.startsWith("Q{")) {
                    String uri = loaded.store().getInScopeNamespaces(elemId).get(prefix);
                    if (uri == null) {
                        throw new StaticError("XTSE0020", "Undeclared prefix in xsl:expose names: " + prefix);
                    }
                }
            }
            if ("template".equals(comp) && tok.contains("#")) {
                throw new StaticError("XTSE3020", "Template name in xsl:expose must not specify arity: " + tok);
            }
            if (!"function".equals(comp) && !"*".equals(comp) && tok.contains("#")) {
                throw new StaticError("XTSE3020", "Arity is not allowed for component '" + comp + "': " + tok);
            }
            tokens.add(tok);
        }
        return new ExposeDeclaration(comp, tokens, vis);
    }

    static String requireHref(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> attrOverrides, String elemLabel) {
        if (!LoaderUtils.hasAttribute(store, elemId, "href", attrOverrides)) {
            throw new StaticError("XTSE0010", LoaderUtils.getSourceLocation(store, elemId), "href attribute missing on " + elemLabel);
        }
        String href = LoaderUtils.getAttribute(store, elemId, "href", attrOverrides);
        return href != null ? href.trim() : "";
    }

    static Set<String> collectExtensionPrefixes(
            FlatNodeStore store,
            int elemId,
            Set<String> current,
            Map<Integer, Map<String, String>> overrides,
            Set<String> reservedOut) {
        if (store == null || elemId < 0) return current;
        String extPrefixes = LoaderUtils.getAttribute(store, elemId, "extension-element-prefixes", overrides);
        if (extPrefixes == null) {
            extPrefixes = LoaderUtils.getAttribute(store, elemId, LoaderUtils.XSLT_NS, "extension-element-prefixes", overrides);
        }
        if (extPrefixes == null) {
            extPrefixes = LoaderUtils.getAttribute(store, elemId, "xsl:extension-element-prefixes", overrides);
        }
        if (extPrefixes == null || extPrefixes.isBlank()) {
            return current;
        }
        Set<String> next = new HashSet<>(current);
        for (String prefix : extPrefixes.trim().split("\\s+")) {
            String uri = "#default".equals(prefix)
                    ? LoaderUtils.lookupNamespaceUri(store, elemId, "")
                    : LoaderUtils.lookupNamespaceUri(store, elemId, prefix);
            if (uri == null) {
                throw new StaticError("XTSE1430", LoaderUtils.getSourceLocation(store, elemId),
                        "Undeclared prefix in extension-element-prefixes: " + prefix);
            }
            if (reservedOut != null && LoaderUtils.RESERVED_EXTENSION_NAMESPACES.contains(uri)) {
                reservedOut.add(uri);
            }
            next.add(uri);
        }
        return Collections.unmodifiableSet(next);
    }

    static void validateInputTypeAnnotations(ModuleReader.LoadedModule loaded, Set<String> seenModes) {
        if (loaded == null || loaded.isSimplified()) return;
        String val = LoaderUtils.getAttribute(loaded.store(), loaded.rootId(), "input-type-annotations", loaded.attributeOverrides());
        if (val == null) return;
        String trimmed = val.trim();
        if (!"strip".equals(trimmed) && !"preserve".equals(trimmed) && !"unspecified".equals(trimmed)) {
            throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(loaded.store(), loaded.rootId()),
                    "Invalid input-type-annotations attribute value: " + trimmed);
        }
        if ("strip".equals(trimmed) || "preserve".equals(trimmed)) {
            seenModes.add(trimmed);
            if (seenModes.contains("strip") && seenModes.contains("preserve")) {
                throw new StaticError("XTSE0265", LoaderUtils.getSourceLocation(loaded.store(), loaded.rootId()),
                        "Conflicting input-type-annotations ('strip' and 'preserve') across stylesheet modules");
            }
        }
    }
}
