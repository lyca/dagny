// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.loader.SafeHttpLoader;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import org.xml.sax.InputSource;

import javax.xml.transform.URIResolver;
import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ModuleReader {

    public record LoadedModule(
            FlatNodeStore store,
            int rootId,
            String systemId,
            String version,
            boolean isPackage,
            String defaultMode,
            boolean expandText,
            String xpathDefaultNamespace,
            String defaultCollation,
            Map<String, String> namespaces,
            boolean declaredModesRequired,
            Set<String> declaredModeNames,
            List<Integer> importElements,
            List<Integer> otherElements,
            Map<Integer, Map<String, String>> attributeOverrides,
            Set<Integer> excludedElements,
            boolean isSimplified
    ) {
    }

    private record StaticVarMeta(boolean isParam, int moduleId) {}

    private final URIResolver uriResolver;
    private final Map<String, Sequence> staticParameters;
    private final Map<String, Sequence> staticVars = new HashMap<>();
    private final Map<String, StaticVarMeta> staticVarMeta = new HashMap<>();
    private final NamePool namePool;
    private final XmlSecurityPolicy securityPolicy;
    private int nextModuleId = 1;

    public ModuleReader(URIResolver uriResolver, Map<String, Sequence> staticParameters) {
        this(uriResolver, staticParameters, NamePool.getDefault());
    }

    public ModuleReader(URIResolver uriResolver, Map<String, Sequence> staticParameters, NamePool namePool) {
        this(uriResolver, staticParameters, namePool, XmlSecurityPolicy.DEFAULT);
    }

    public ModuleReader(URIResolver uriResolver, Map<String, Sequence> staticParameters, NamePool namePool, XmlSecurityPolicy securityPolicy) {
        this.uriResolver = uriResolver;
        this.staticParameters = staticParameters != null ? new HashMap<>(staticParameters) : new HashMap<>();
        this.staticVars.putAll(this.staticParameters);
        for (String k : this.staticParameters.keySet()) {
            this.staticVarMeta.put(k, new StaticVarMeta(true, -1));
        }
        this.namePool = namePool != null ? namePool : NamePool.getDefault();
        this.securityPolicy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
    }

    public NamePool getNamePool() {
        return this.namePool;
    }

    private FlatNodeStore loadSource(InputSource source, String systemId, boolean isSecondary) throws Exception {
        XmlTreeLoader loader = new XmlTreeLoader(namePool, true, securityPolicy).setStripCommentsAndPis(true);
        String cleanSystemId = ModuleIncludeHelper.stripFragment(systemId);
        if (source.getCharacterStream() != null) {
            return loader.load(source.getCharacterStream(), null, cleanSystemId, cleanSystemId);
        } else if (source.getByteStream() != null) {
            return loader.load(source.getByteStream(), null, cleanSystemId);
        } else if (source.getSystemId() != null) {
            String sysId = ModuleIncludeHelper.stripFragment(source.getSystemId());
            URI uri = sysId.startsWith("file:") || sysId.startsWith("http:") || sysId.startsWith("https:")
                    ? new URI(sysId) : null;
            if (uri == null) {
                File f = new File(sysId);
                if (f.exists()) {
                    if (isSecondary && !securityPolicy.allowsExternalStylesheet("file")) {
                        throw new StaticError("XTSE0165", "External stylesheet access disallowed: " + sysId);
                    }
                    return loader.load(f.toPath());
                }
                uri = new URI(sysId);
            }
            String scheme = uri.getScheme() != null ? uri.getScheme() : "file";
            if ((isSecondary || "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && !securityPolicy.allowsExternalStylesheet(scheme)) {
                throw new StaticError("XTSE0165", "External stylesheet access with protocol '" + scheme + "' disallowed: " + sysId);
            }
            if ("file".equalsIgnoreCase(scheme)) {
                return loader.load(new File(uri).toPath());
            } else if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                try (InputStream in = SafeHttpLoader.openStream(uri, securityPolicy, securityPolicy::allowsExternalStylesheet)) {
                    return loader.load(in, null, sysId);
                }
            }
            throw new StaticError("XTSE0165", "Unsupported URI scheme for stylesheet: " + scheme);
        }
        throw new IllegalArgumentException("InputSource has neither character stream, byte stream, nor systemId");
    }

    public LoadedModule read(InputSource source, String systemId, boolean isImported) throws Exception {
        return readInternal(source, systemId, isImported, false);
    }

    public LoadedModule readIncluded(InputSource source, String systemId, LoadedModule preloadedModule) throws Exception {
        if (preloadedModule != null) {
            return preloadedModule;
        }
        return readInternal(source, systemId, false, true);
    }

    private LoadedModule readInternal(InputSource source, String systemId, boolean isImported, boolean isIncluded) throws Exception {
        String rawSystemId = systemId != null && !systemId.isEmpty()
                ? systemId
                : (source != null && source.getSystemId() != null ? source.getSystemId() : "");
        boolean isSecondary = isImported || isIncluded;

        FlatNodeStore store;
        try {
            store = loadSource(source, rawSystemId, isSecondary);
        } catch (Exception e) {
            if (isSecondary) {
                throw new StaticError("XTSE0165",
                        "Failed to parse " + (isIncluded ? "included" : "imported") + " stylesheet: " + e.getMessage(), e);
            }
            throw e;
        }

        int rootId = ModuleIncludeHelper.resolveTargetRoot(store, rawSystemId, isSecondary ? "XTSE0165" : "XTSE0150");
        if (rootId == -1) {
            throw new StaticError(isSecondary ? "XTSE0165" : "XTSE0150", "Stylesheet document has no root element");
        }

        String storeBase = ModuleIncludeHelper.stripFragment(store.getBaseUri(rootId));
        String canonicalUri = (storeBase != null && !storeBase.isEmpty())
                ? storeBase
                : ModuleIncludeHelper.stripFragment(rawSystemId);
        String rootXmlBase = store.getAttribute(rootId, "http://www.w3.org/XML/1998/namespace", "base");
        if (rootXmlBase == null || rootXmlBase.isEmpty()) {
            rootXmlBase = store.getAttribute(rootId, "", "xml:base");
        }
        if (rootXmlBase != null && !rootXmlBase.isEmpty() && (storeBase == null || storeBase.isEmpty())) {
            canonicalUri = FlatNodeStore.resolveUriString(canonicalUri, rootXmlBase);
        }

        String rootUri = store.getUri(rootId);
        String rootLocal = store.getLocalName(rootId);

        boolean isSimplified = false;
        String version;

        if (!LoaderUtils.XSLT_NS.equals(rootUri) ||
                (!"stylesheet".equals(rootLocal) && !"transform".equals(rootLocal) && !"package".equals(rootLocal))) {
            String xslVersion = store.getAttribute(rootId, LoaderUtils.XSLT_NS, "version");
            if (xslVersion == null || xslVersion.isEmpty()) {
                xslVersion = store.getAttribute(rootId, "", "xsl:version");
            }
            if (xslVersion != null && !xslVersion.isEmpty()) {
                isSimplified = true;
                version = xslVersion.trim();
                if (!isValidVersionDecimal(version)) {
                    throw new StaticError("XTSE0110", LoaderUtils.getSourceLocation(store, rootId), "Invalid version attribute value: " + version);
                }
            } else {
                String errCode = isSecondary ? "XTSE0165" : "XTSE0150";
                throw new StaticError(errCode, LoaderUtils.getSourceLocation(store, rootId),
                        "Simplified stylesheet module must have an xsl:version attribute");
            }
        } else {
            version = store.getAttribute(rootId, "", "version");
            if (version == null || version.isEmpty()) {
                version = store.getAttribute(rootId, LoaderUtils.XSLT_NS, "version");
            }
            if (version == null || version.isEmpty()) {
                version = store.getAttribute(rootId, "", "xsl:version");
            }
            if (version == null || version.isEmpty()) {
                version = store.getAttribute(rootId, "", "_version");
            }
            if ((version == null || version.isEmpty()) && LoaderUtils.XSLT_NS.equals(rootUri)) {
                throw new StaticError("XTSE0010", LoaderUtils.getSourceLocation(store, rootId), "Stylesheet root element must have a 'version' attribute");
            }
            if (version == null || version.isEmpty()) {
                version = "3.0";
            } else if (!isValidVersionDecimal(version) && !store.hasAttribute(rootId, "", "_version")) {
                throw new StaticError("XTSE0110", LoaderUtils.getSourceLocation(store, rootId), "Invalid version attribute value: " + version);
            }
        }

        Map<Integer, Map<String, String>> attributeOverrides = new HashMap<>();
        Set<Integer> excludedElements = new HashSet<>();

        preprocessStylesheet(store, rootId, this.staticVars, canonicalUri, isSecondary, attributeOverrides, excludedElements);

        if (!isSimplified && LoaderUtils.XSLT_NS.equals(rootUri)) {
            String effectiveVersion = getEffectiveAttribute(store, rootId, attributeOverrides, "version");
            if (effectiveVersion != null && !effectiveVersion.isEmpty()) {
                version = effectiveVersion.trim();
                if (!isValidVersionDecimal(version)) {
                    throw new StaticError("XTSE0110", LoaderUtils.getSourceLocation(store, rootId), "Invalid version attribute value: " + version);
                }
            }
        }

        boolean rootExpand = resolveRootExpandText(store, rootId, attributeOverrides);
        String rootXpathNs = LoaderUtils.extractXpathDefaultNamespace(store, rootId);
        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(store, rootId);
        Map<String, String> namespaces = store.getInScopeNamespaces(rootId);

        boolean isPackage = "package".equals(rootLocal) && LoaderUtils.XSLT_NS.equals(rootUri);
        if (isSecondary && isPackage) {
            throw new StaticError("XTSE0165", LoaderUtils.getSourceLocation(store, rootId),
                    "Cannot " + (isIncluded ? "include" : "import") + " a package module (root element is <xsl:package>)");
        }
        if (!isPackage && !isSimplified && hasEffectiveAttribute(store, rootId, attributeOverrides, "package-version")) {
            if (!LoaderUtils.isForwardsCompatible(store, rootId, version)) {
                throw new StaticError("XTSE0090", LoaderUtils.getSourceLocation(store, rootId),
                        "package-version attribute is not allowed on <xsl:" + rootLocal + ">");
            }
        }
        validateRootElementAttributes(store, rootId, rootLocal, version, isPackage, isSimplified, attributeOverrides);

        boolean isDeclaredModesRequired = isPackage;
        if (hasEffectiveAttribute(store, rootId, attributeOverrides, "declared-modes")) {
            String dm = getEffectiveAttribute(store, rootId, attributeOverrides, "declared-modes").trim();
            if (!LoaderUtils.isBooleanLiteral(dm)) {
                throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId),
                        "Invalid boolean value for declared-modes attribute: '" + dm + "'");
            }
            isDeclaredModesRequired = "yes".equals(dm) || "true".equals(dm) || "1".equals(dm);
        }
        Set<String> declaredModeNames = new HashSet<>();
        String defaultMode = parseDefaultMode(store, rootId, attributeOverrides, isIncluded);

        List<Integer> importElements = new ArrayList<>();
        List<Integer> otherElements = new ArrayList<>();
        collectTopLevelElements(store, rootId, rootLocal, version, isSimplified, attributeOverrides, excludedElements, importElements, otherElements);

        return new LoadedModule(store, rootId, canonicalUri, version, isPackage, defaultMode, rootExpand,
                rootXpathNs, defaultCollation, Collections.unmodifiableMap(namespaces),
                isDeclaredModesRequired, declaredModeNames, importElements, otherElements, attributeOverrides, excludedElements, isSimplified);
    }

    private static boolean resolveRootExpandText(FlatNodeStore store, int rootId, Map<Integer, Map<String, String>> attributeOverrides) {
        if (hasEffectiveAttribute(store, rootId, attributeOverrides, "expand-text")) {
            return LoaderUtils.parseExpandTextValue(getEffectiveAttribute(store, rootId, attributeOverrides, "expand-text").trim());
        }
        if (hasEffectiveAttributeNS(store, rootId, attributeOverrides, LoaderUtils.XSLT_NS, "expand-text")) {
            return LoaderUtils.parseExpandTextValue(getEffectiveAttributeNS(store, rootId, attributeOverrides, LoaderUtils.XSLT_NS, "expand-text").trim());
        }
        if (hasEffectiveAttribute(store, rootId, attributeOverrides, "xsl:expand-text")) {
            return LoaderUtils.parseExpandTextValue(getEffectiveAttribute(store, rootId, attributeOverrides, "xsl:expand-text").trim());
        }
        return false;
    }

    private static void validateRootElementAttributes(
            FlatNodeStore store, int rootId, String rootLocal, String version,
            boolean isPackage, boolean isSimplified, Map<Integer, Map<String, String>> attributeOverrides) {
        if (isPackage) {
            for (int a = store.getFirstAttribute(rootId); a != -1; a = store.getNextAttribute(a)) {
                String attrName = store.getQName(a);
                String uri = store.getUri(a);
                String local = store.getLocalName(a);
                if (attrName.startsWith("xmlns") || "xmlns".equals(attrName)) continue;
                if (LoaderUtils.XSLT_NS.equals(uri) || attrName.startsWith("xsl:")) {
                    throw new StaticError("XTSE0090", LoaderUtils.getSourceLocation(store, a), "Attribute in XSLT namespace not allowed on xsl:package: " + attrName);
                }
                if (uri == null || uri.isEmpty()) {
                    String targetLocal = local != null ? local : attrName;
                    if (targetLocal.startsWith("_") && !targetLocal.startsWith("__")) {
                        targetLocal = targetLocal.substring(1);
                    }
                    if (!LoaderUtils.ALLOWED_PACKAGE_ATTRS.contains(targetLocal)) {
                        throw new StaticError("XTSE0090", LoaderUtils.getSourceLocation(store, a), "Attribute not allowed on xsl:package: " + attrName);
                    }
                }
            }
            if (hasEffectiveAttribute(store, rootId, attributeOverrides, "name")) {
                String pkgName = getEffectiveAttribute(store, rootId, attributeOverrides, "name");
                if (pkgName != null && !pkgName.isEmpty() && !LoaderUtils.isValidURI(pkgName)) {
                    throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId), "Invalid URI in package name: " + pkgName);
                }
            }
            if (hasEffectiveAttribute(store, rootId, attributeOverrides, "package-version")) {
                PackageVersion.parse(getEffectiveAttribute(store, rootId, attributeOverrides, "package-version"));
            }
        } else if (!isSimplified) {
            LoaderUtils.validateAllowedAttributes(store, rootId,
                    Set.of("id", "version", "default-mode", "default-validation", "default-collation",
                            "input-type-annotations", "extension-element-prefixes", "exclude-result-prefixes",
                            "expand-text", "use-when", "xpath-default-namespace", "declared-modes"),
                    version);
        }
        if (hasEffectiveAttribute(store, rootId, attributeOverrides, "default-validation")) {
            LoaderUtils.validateValidationAttribute(getEffectiveAttribute(store, rootId, attributeOverrides, "default-validation"),
                    isPackage ? "xsl:package" : "xsl:stylesheet");
        }
        if (hasEffectiveAttribute(store, rootId, attributeOverrides, "exclude-result-prefixes")) {
            LoaderUtils.validateExcludeResultPrefixes(store, rootId, getEffectiveAttribute(store, rootId, attributeOverrides, "exclude-result-prefixes"));
        }
        if (isSimplified) {
            String excl = getEffectiveAttributeNS(store, rootId, attributeOverrides, LoaderUtils.XSLT_NS, "exclude-result-prefixes");
            if (excl == null) {
                excl = getEffectiveAttribute(store, rootId, attributeOverrides, "xsl:exclude-result-prefixes");
            }
            if (excl != null) {
                LoaderUtils.validateExcludeResultPrefixes(store, rootId, excl);
            }
        }
    }

    private static String parseDefaultMode(FlatNodeStore store, int rootId, Map<Integer, Map<String, String>> attributeOverrides, boolean isIncluded) {
        String defaultMode = "#default";
        String dmVal = getEffectiveAttribute(store, rootId, attributeOverrides, "default-mode");
        if (dmVal == null) {
            dmVal = getEffectiveAttributeNS(store, rootId, attributeOverrides, LoaderUtils.XSLT_NS, "default-mode");
        }
        if (dmVal != null) {
            defaultMode = dmVal.trim();
            if (defaultMode.isEmpty()) {
                throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId), "default-mode attribute cannot be empty");
            }
            if ("#current".equals(defaultMode) || "#all".equals(defaultMode)) {
                throw new StaticError("XTSE0550", LoaderUtils.getSourceLocation(store, rootId), "default-mode cannot be " + defaultMode);
            }
            if ("#unnamed".equals(defaultMode)) {
                defaultMode = "#default";
            } else if (!"#default".equals(defaultMode) && !LoaderUtils.isValidQName(defaultMode)) {
                throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId), "invalid default-mode: " + defaultMode);
            } else if (!"#default".equals(defaultMode) && !isIncluded) {
                defaultMode = LoaderUtils.resolveQName(store, rootId, defaultMode);
            } else if (!"#default".equals(defaultMode) && defaultMode.contains(":") && !defaultMode.startsWith("Q{")) {
                defaultMode = LoaderUtils.resolveQName(store, rootId, defaultMode);
            }
        }
        return defaultMode;
    }

    private static void collectTopLevelElements(
            FlatNodeStore store, int rootId, String rootLocal, String version, boolean isSimplified,
            Map<Integer, Map<String, String>> attributeOverrides, Set<Integer> excludedElements,
            List<Integer> importElements, List<Integer> otherElements) {
        if (isSimplified || excludedElements.contains(rootId)) return;
        boolean seenNonImport = false;
        double verVal = Double.parseDouble(version);
        for (int child = store.getFirstChild(rootId); child != -1; child = store.getNextSibling(child)) {
            if (excludedElements.contains(child)) continue;
            byte kind = store.getNodeKind(child);
            if (kind == NodeKind.TEXT) {
                String val = store.getStringValue(child);
                if (val != null && !val.isEmpty()) {
                    boolean isWs = val.chars().allMatch(c -> c == ' ' || c == '\t' || c == '\r' || c == '\n');
                    if (!isWs) {
                        throw new StaticError("XTSE0120", LoaderUtils.getSourceLocation(store, child),
                                "Non-whitespace text node is not permitted as a child of xsl:" + rootLocal);
                    }
                }
                continue;
            }
            if (kind != NodeKind.ELEMENT) continue;
            if (LoaderUtils.XSLT_NS.equals(store.getUri(child))) {
                String localName = store.getLocalName(child);
                if ("import".equals(localName)) {
                    if (seenNonImport && verVal < 3.0) {
                        throw new StaticError("XTSE0210", LoaderUtils.getSourceLocation(store, child),
                                "xsl:import must appear before any other declaration besides xsl:import");
                    }
                    importElements.add(child);
                } else {
                    if (!isStaticVariableOrParam(store, child, attributeOverrides)) {
                        seenNonImport = true;
                    }
                    otherElements.add(child);
                }
            } else {
                String childUri = store.getUri(child);
                if (childUri == null || childUri.isEmpty()) {
                    throw new StaticError("XTSE0130", LoaderUtils.getSourceLocation(store, child),
                            "Top-level element <" + store.getQName(child) + "> must be in a non-null namespace");
                }
                seenNonImport = true;
                otherElements.add(child);
            }
        }
    }

    public static boolean isStaticVariableOrParam(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> attributeOverrides) {
        if (!LoaderUtils.XSLT_NS.equals(store.getUri(elemId))) return false;
        String local = store.getLocalName(elemId);
        if (!"variable".equals(local) && !"param".equals(local)) return false;
        String st = getEffectiveAttribute(store, elemId, attributeOverrides, "static");
        if (st == null) return false;
        st = st.trim();
        return "yes".equals(st) || "true".equals(st) || "1".equals(st);
    }

    private void preprocessStylesheet(
            FlatNodeStore store,
            int rootId,
            Map<String, Sequence> staticVars,
            String currentUri,
            boolean isSecondaryRead,
            Map<Integer, Map<String, String>> attributeOverrides,
            Set<Integer> excludedElements) {
        Set<String> activeIncludeStack = new HashSet<>();
        Set<String> visitedStaticVarModules = new HashSet<>();
        if (currentUri != null && !currentUri.isEmpty()) {
            activeIncludeStack.add(currentUri);
            visitedStaticVarModules.add(currentUri);
        }
        preprocessNode(store, rootId, rootId, staticVars, false, activeIncludeStack, visitedStaticVarModules, isSecondaryRead,
                0, new HashSet<>(), null, currentUri, attributeOverrides, excludedElements);
    }

    private boolean preprocessNode(
            FlatNodeStore store,
            int elemId,
            int rootId,
            Map<String, Sequence> staticVars,
            boolean isTopLevel,
            Set<String> activeIncludeStack,
            Set<String> visitedStaticVarModules,
            boolean isSecondaryRead,
            int currentModuleId,
            Set<Integer> ancestorModuleIds,
            String xpathDefaultNs,
            String currentBaseUri,
            Map<Integer, Map<String, String>> attributeOverrides,
            Set<Integer> excludedElements) {

        String activeXpathNs = xpathDefaultNs;
        if (hasEffectiveAttribute(store, elemId, attributeOverrides, "xpath-default-namespace")) {
            activeXpathNs = getEffectiveAttribute(store, elemId, attributeOverrides, "xpath-default-namespace").trim();
        }
        String activeBaseUri = ModuleIncludeHelper.resolveEffectiveBase(store, elemId, attributeOverrides, currentBaseUri);

        if (elemId != rootId) {
            int parent = store.getParent(elemId);
            if (parent == rootId && LoaderUtils.XSLT_NS.equals(store.getUri(elemId))
                    && !LoaderUtils.KNOWN_TOP_LEVEL_DECLARATIONS.contains(store.getLocalName(elemId))
                    && LoaderUtils.isForwardsCompatible(store, elemId, null)) {
                excludedElements.add(elemId);
                return false;
            }
        }
        if (!evaluateAndFilterUseWhen(store, elemId, staticVars, activeXpathNs, activeBaseUri, attributeOverrides, excludedElements)) {
            return false;
        }

        if (LoaderUtils.XSLT_NS.equals(store.getUri(elemId))
                && ("include".equals(store.getLocalName(elemId)) || "import".equals(store.getLocalName(elemId)))) {
            if (!isTopLevel && "import".equals(store.getLocalName(elemId))) {
                throw new StaticError("XTSE0190", LoaderUtils.getSourceLocation(store, elemId), "xsl:import must be a top-level element");
            }
            String href = getEffectiveAttribute(store, elemId, attributeOverrides, "href");
            if (href != null && !href.trim().isEmpty()) {
                preprocessIncludeOrImport(store, elemId, href.trim(), activeBaseUri, activeXpathNs, staticVars,
                        activeIncludeStack, visitedStaticVarModules, isSecondaryRead, currentModuleId, ancestorModuleIds);
            }
        }

        expandShadowAttributes(store, elemId, staticVars, activeXpathNs, activeBaseUri, attributeOverrides);
        activeBaseUri = ModuleIncludeHelper.resolveEffectiveBase(store, elemId, attributeOverrides, currentBaseUri);

        boolean isChildTopLevel = (elemId == rootId);
        int child = store.getFirstChild(elemId);
        while (child != -1) {
            int next = store.getNextSibling(child);
            if (store.getNodeKind(child) == NodeKind.ELEMENT) {
                preprocessNode(store, child, rootId, staticVars, isChildTopLevel, activeIncludeStack, visitedStaticVarModules,
                        isSecondaryRead, currentModuleId, ancestorModuleIds, activeXpathNs, activeBaseUri, attributeOverrides, excludedElements);
            }
            child = next;
        }

        evaluateStaticVariableOrParam(store, elemId, isTopLevel, isSecondaryRead, currentModuleId, ancestorModuleIds, activeXpathNs, activeBaseUri, staticVars, attributeOverrides, excludedElements);
        return true;
    }

    private void preprocessIncludeOrImport(
            FlatNodeStore store, int elemId, String href, String activeBaseUri, String activeXpathNs,
            Map<String, Sequence> staticVars, Set<String> activeIncludeStack,
            Set<String> visitedStaticVarModules, boolean isSecondaryRead, int currentModuleId, Set<Integer> ancestorModuleIds) {
        try {
            InputSource incSource = ModuleIncludeHelper.resolveSource(href, activeBaseUri, uriResolver, securityPolicy);
            String canonicalInc = incSource.getSystemId() != null && !incSource.getSystemId().isEmpty() ? incSource.getSystemId() : href;
            FlatNodeStore incStore = loadSource(incSource, canonicalInc, true);
            int incRoot = ModuleIncludeHelper.resolveTargetRoot(incStore, canonicalInc, "XTSE0165");
            boolean isInc = "include".equals(store.getLocalName(elemId));
            if (isInc && activeIncludeStack.contains(canonicalInc)) {
                throw new StaticError("XTSE0180", LoaderUtils.getSourceLocation(store, elemId), "Circular xsl:include detected: " + href);
            }
            boolean hasStaticVar = false;
            for (int testChild = incStore.getFirstChild(incRoot); testChild != -1; testChild = incStore.getNextSibling(testChild)) {
                if (incStore.getNodeKind(testChild) == NodeKind.ELEMENT && isStaticVariableOrParam(incStore, testChild, null)) {
                    hasStaticVar = true;
                    break;
                }
            }
            if (!visitedStaticVarModules.add(canonicalInc) && !hasStaticVar) {
                return;
            }
            int childModuleId = isInc ? currentModuleId : nextModuleId++;
            Set<Integer> childAncestors = isInc ? ancestorModuleIds : new HashSet<>(ancestorModuleIds);
            if (!isInc) childAncestors.add(currentModuleId);
            Map<Integer, Map<String, String>> incAttrOverrides = new HashMap<>();
            Set<Integer> incExcludedElements = new HashSet<>();
            String incBaseUri = ModuleIncludeHelper.resolveEffectiveBase(incStore, incRoot, incAttrOverrides, ModuleIncludeHelper.stripFragment(canonicalInc));
            if (isInc) {
                activeIncludeStack.add(canonicalInc);
            }
            try {
                preprocessNode(incStore, incRoot, incRoot, staticVars, false, activeIncludeStack, visitedStaticVarModules,
                        isSecondaryRead, childModuleId, childAncestors, activeXpathNs, incBaseUri, incAttrOverrides, incExcludedElements);
            } finally {
                if (isInc) {
                    activeIncludeStack.remove(canonicalInc);
                }
            }
        } catch (StaticError e) {
            if ("XTSE0190".equals(e.getErrorCode()) || "XTSE0180".equals(e.getErrorCode()) || "XTSE3450".equals(e.getErrorCode())) {
                throw e;
            }
        } catch (Exception ignored) {
        }
    }

    private boolean evaluateAndFilterUseWhen(
            FlatNodeStore store, int elemId, Map<String, Sequence> staticVars, String activeXpathNs,
            String activeBaseUri, Map<Integer, Map<String, String>> attributeOverrides, Set<Integer> excludedElements) {
        String shadowUseWhenVal = null;
        String shadowUseWhenPrefix = null;
        String shadowUseWhenName = null;

        for (int a = store.getFirstAttribute(elemId); a != -1; a = store.getNextAttribute(a)) {
            String aname = store.getQName(a);
            String alocal = store.getLocalName(a);
            if ("_use-when".equals(aname) || (alocal != null && "_use-when".equals(alocal))) {
                shadowUseWhenVal = store.getStringValue(a);
                shadowUseWhenPrefix = store.getPrefix(a);
                shadowUseWhenName = aname;
                break;
            }
        }

        if (shadowUseWhenVal != null) {
            String expanded = LoaderUtils.evaluateStaticAvt(shadowUseWhenVal, store, staticVars, activeXpathNs, store.getInScopeNamespaces(elemId), activeBaseUri);
            String targetAttr = (LoaderUtils.XSLT_NS.equals(store.getUri(elemId)) || shadowUseWhenPrefix == null || shadowUseWhenPrefix.isEmpty())
                    ? "use-when" : shadowUseWhenPrefix + ":use-when";
            setAttributeOverride(attributeOverrides, elemId, targetAttr, expanded);
            setAttributeOverride(attributeOverrides, elemId, shadowUseWhenName, null);
            setAttributeOverride(attributeOverrides, elemId, "_use-when", null);
        }

        String useWhenExpr = null;
        String useWhenAttrTarget = null;
        if (LoaderUtils.XSLT_NS.equals(store.getUri(elemId))) {
            if (hasEffectiveAttribute(store, elemId, attributeOverrides, "use-when")) {
                useWhenAttrTarget = "use-when";
                useWhenExpr = getEffectiveAttribute(store, elemId, attributeOverrides, "use-when");
            }
        } else {
            for (int a = store.getFirstAttribute(elemId); a != -1; a = store.getNextAttribute(a)) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(a)) && "use-when".equals(store.getLocalName(a))) {
                    useWhenAttrTarget = store.getQName(a);
                    useWhenExpr = store.getStringValue(a);
                    if (attributeOverrides.containsKey(elemId)) {
                        Map<String, String> ov = attributeOverrides.get(elemId);
                        if (ov.containsKey(useWhenAttrTarget)) {
                            useWhenExpr = ov.get(useWhenAttrTarget);
                        }
                    }
                    break;
                }
            }
        }

        if (useWhenExpr != null && !useWhenExpr.isBlank()) {
            boolean keep = evaluateUseWhen(useWhenExpr, store, elemId, staticVars, activeXpathNs, activeBaseUri);
            if (!keep) {
                excludedElements.add(elemId);
                return false;
            } else if (useWhenAttrTarget != null) {
                setAttributeOverride(attributeOverrides, elemId, useWhenAttrTarget, null);
            }
        }

        if (LoaderUtils.XSLT_NS.equals(store.getUri(elemId))) {
            for (int a = store.getFirstAttribute(elemId); a != -1; a = store.getNextAttribute(a)) {
                String u = store.getUri(a);
                String l = store.getLocalName(a);
                String q = store.getQName(a);
                if ((LoaderUtils.XSLT_NS.equals(u) || q.startsWith("xsl:")) && ("use-when".equals(l) || "_use-when".equals(l) || q.endsWith(":use-when"))) {
                    throw new StaticError("XTSE0090", LoaderUtils.getSourceLocation(store, elemId),
                            "xsl:use-when attribute in XSLT namespace is not allowed on XSLT elements: <xsl:" + store.getLocalName(elemId) + ">");
                }
            }
        }
        return true;
    }

    private static void expandShadowAttributes(
            FlatNodeStore store, int elemId, Map<String, Sequence> staticVars, String activeXpathNs,
            String activeBaseUri, Map<Integer, Map<String, String>> attributeOverrides) {
        if (!LoaderUtils.XSLT_NS.equals(store.getUri(elemId))) {
            for (int a = store.getFirstAttribute(elemId); a != -1; a = store.getNextAttribute(a)) {
                String local = store.getLocalName(a);
                String prefix = store.getPrefix(a);
                String uri = store.getUri(a);
                if ((LoaderUtils.XSLT_NS.equals(uri) || "xsl".equals(prefix)) && local != null && local.startsWith("_") && !local.startsWith("__")) {
                    throw new StaticError("XTSE0805", LoaderUtils.getSourceLocation(store, elemId),
                            "Shadow attributes in XSLT namespace are not allowed on literal result elements: " + store.getQName(a));
                }
            }
        } else {
            for (int a = store.getFirstAttribute(elemId); a != -1; a = store.getNextAttribute(a)) {
                String name = store.getQName(a);
                String local = store.getLocalName(a);
                String prefix = store.getPrefix(a);
                if ((name != null && name.startsWith("_") && !name.startsWith("__"))
                        || (local != null && local.startsWith("_") && !local.startsWith("__"))) {
                    String expanded = LoaderUtils.evaluateStaticAvt(store.getStringValue(a), store, staticVars, activeXpathNs, store.getInScopeNamespaces(elemId), activeBaseUri);
                    String target;
                    if (prefix != null && !prefix.isEmpty()) {
                        target = prefix + ":" + (local != null && local.startsWith("_") ? local.substring(1) : local);
                    } else {
                        target = name != null && name.startsWith("_") ? name.substring(1) : (local != null && local.startsWith("_") ? local.substring(1) : local);
                    }
                    setAttributeOverride(attributeOverrides, elemId, target, expanded);
                    setAttributeOverride(attributeOverrides, elemId, name, null);
                    if (local != null && !local.equals(name)) {
                        setAttributeOverride(attributeOverrides, elemId, local, null);
                    }
                }
            }
        }
    }

    private void evaluateStaticVariableOrParam(
            FlatNodeStore store, int elemId, boolean isTopLevel, boolean isSecondaryRead, int currentModuleId,
            Set<Integer> ancestorModuleIds, String activeXpathNs, String activeBaseUri,
            Map<String, Sequence> staticVars, Map<Integer, Map<String, String>> attributeOverrides, Set<Integer> excludedElements) {
        if (!LoaderUtils.XSLT_NS.equals(store.getUri(elemId))
                || (!"variable".equals(store.getLocalName(elemId)) && !"param".equals(store.getLocalName(elemId)))) {
            return;
        }
        boolean staticFlag = false;
        String isStatic = getEffectiveAttribute(store, elemId, attributeOverrides, "static");
        if (isStatic != null) {
            isStatic = isStatic.trim();
            if (!LoaderUtils.isBooleanLiteral(isStatic)) {
                throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "Invalid boolean value for static attribute: '" + isStatic + "'");
            }
            staticFlag = "yes".equals(isStatic) || "true".equals(isStatic) || "1".equals(isStatic);
        }
        if (!staticFlag) return;
        if (!isTopLevel) {
            throw new StaticError("param".equals(store.getLocalName(elemId)) ? "XTSE0020" : "XTSE0010", LoaderUtils.getSourceLocation(store, elemId), "static='yes' is only allowed on top-level variable or param");
        }
        int c = store.getFirstChild(elemId);
        while (c != -1) {
            if (!excludedElements.contains(c)) {
                byte kind = store.getNodeKind(c);
                if (kind == NodeKind.ELEMENT || (kind == NodeKind.TEXT && !store.getStringValue(c).isBlank())) {
                    if (hasEffectiveAttribute(store, elemId, attributeOverrides, "select")) {
                        throw new StaticError("XTSE0620", LoaderUtils.getSourceLocation(store, elemId),
                                "Static variable or param with select attribute must not contain child content: " + getEffectiveAttribute(store, elemId, attributeOverrides, "name"));
                    }
                    throw new StaticError("XTSE0010", LoaderUtils.getSourceLocation(store, elemId),
                            "Static variable or param must not contain child content: " + getEffectiveAttribute(store, elemId, attributeOverrides, "name"));
                }
            }
            c = store.getNextSibling(c);
        }

        String name = getEffectiveAttribute(store, elemId, attributeOverrides, "name");
        if (name != null) name = name.trim();
        boolean isParam = "param".equals(store.getLocalName(elemId));
        if (hasEffectiveAttribute(store, elemId, attributeOverrides, "visibility") && !LoaderUtils.isForwardsCompatible(store, elemId, null, attributeOverrides)) {
            throw new StaticError("XTSE0090", LoaderUtils.getSourceLocation(store, elemId), "visibility attribute is not allowed on static variable or param");
        }
        if (isParam) {
            if (hasEffectiveAttribute(store, elemId, attributeOverrides, "tunnel")) {
                if (LoaderUtils.parseBooleanAttribute(getEffectiveAttribute(store, elemId, attributeOverrides, "tunnel"), "tunnel")) {
                    throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "tunnel attribute is not allowed on static param");
                }
            }
            if ("yes".equals(getEffectiveAttribute(store, elemId, attributeOverrides, "required"))) {
                if (hasEffectiveAttribute(store, elemId, attributeOverrides, "select")) {
                    throw new StaticError("XTSE0010", LoaderUtils.getSourceLocation(store, elemId), "Parameter with required='yes' cannot specify select");
                }
                if (!staticParameters.containsKey(name)) {
                    throw new DynamicError("XTDE0050", "Required static parameter $" + name + " was not supplied");
                }
            }
            if (hasEffectiveAttribute(store, elemId, attributeOverrides, "as") && !hasEffectiveAttribute(store, elemId, attributeOverrides, "select")) {
                String asStr = getEffectiveAttribute(store, elemId, attributeOverrides, "as").trim();
                SequenceType asType = LoaderUtils.parseSequenceType(asStr, store, elemId, activeXpathNs);
                if (!asType.allowsEmpty() && !staticParameters.containsKey(name)) {
                    throw new DynamicError("XTDE0700", "Implicitly mandatory static parameter $" + name + " was not supplied");
                }
            }
        }

        Sequence val;
        if (staticParameters.containsKey(name)) {
            val = staticParameters.get(name);
        } else if (hasEffectiveAttribute(store, elemId, attributeOverrides, "select")) {
            String select = getEffectiveAttribute(store, elemId, attributeOverrides, "select");
            XPathNode ast = LoaderUtils.parseXPath(select, activeXpathNs, store.getInScopeNamespaces(elemId));
            val = XPathEvaluator.evalStatic(ast, store, staticVars, store.getInScopeNamespaces(elemId), activeBaseUri);
        } else {
            val = Sequence.empty();
        }

        if (hasEffectiveAttribute(store, elemId, attributeOverrides, "as")) {
            String asStr = getEffectiveAttribute(store, elemId, attributeOverrides, "as").trim();
            SequenceType asType = LoaderUtils.parseSequenceType(asStr, store, elemId, activeXpathNs);
            String errCode = !isParam ? "XTTE0570" : (staticParameters.containsKey(name) ? "XTTE0590" : "XTDE0050");
            val = TypeValidator.validateAndCoerce(name, val, asType, errCode);
        }

        if (staticVars.containsKey(name)) {
            if (isSecondaryRead) return;
            StaticVarMeta meta = staticVarMeta.get(name);
            if (meta != null && (meta.moduleId() == -1 || ancestorModuleIds.contains(meta.moduleId()))) {
                return;
            }
            Sequence existing = staticVars.get(name);
            if ((meta != null && meta.isParam() != isParam)
                    || !XdmCoercion.effectiveBooleanValue(de.lyca.dagny.runtime.fn.BuiltInFunctions.deepEqual(existing, val))) {
                throw new StaticError("XTSE3450", "Inconsistent static variable values for $" + name + ": " + existing + " vs " + val);
            }
        } else {
            staticVars.put(name, val);
            staticVars.put("$" + name, val);
            staticVarMeta.put(name, new StaticVarMeta(isParam, currentModuleId));
        }
    }

    private boolean evaluateUseWhen(String expr, FlatNodeStore store, int elemId, Map<String, Sequence> staticVars, String xpathDefaultNs, String activeBaseUri) {
        String trimmed = expr != null ? expr.trim() : "";
        if ("true".equalsIgnoreCase(trimmed) || "1".equals(trimmed)) return true;
        if ("false".equalsIgnoreCase(trimmed) || "0".equals(trimmed)) return false;
        try {
            Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
            XPathNode ast = LoaderUtils.parseXPath(expr, xpathDefaultNs, inScopeNs);
            Sequence result = XPathEvaluator.evalStatic(ast, store, staticVars, inScopeNs, activeBaseUri);
            return XdmCoercion.effectiveBooleanValue(result);
        } catch (Exception e) {
            SourceLocation elemLoc = LoaderUtils.getSourceLocation(store, elemId);
            if (e instanceof StaticError se) {
                if (!se.location().isKnown() && elemLoc.isKnown()) {
                    throw new StaticError(se.errorCode(), elemLoc, se.getMessage(), se.getCause());
                }
                throw se;
            }
            if (e instanceof XPathException xe) {
                SourceLocation loc = xe.location().isKnown() ? xe.location() : elemLoc;
                throw new StaticError(xe.code(), loc, xe.getMessage(), xe.errorObject(), xe);
            }
            throw new StaticError("XTSE0550", elemLoc, "Error evaluating use-when expression '" + expr + "': " + e.getMessage(), e);
        }
    }

    private static String getEffectiveAttribute(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> attributeOverrides, String name) {
        if (attributeOverrides != null) {
            Map<String, String> ov = attributeOverrides.get(elemId);
            if (ov != null && ov.containsKey(name)) {
                return ov.get(name);
            }
        }
        return LoaderUtils.getAttribute(store, elemId, name);
    }

    private static String getEffectiveAttributeNS(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> attributeOverrides, String uri, String local) {
        if (attributeOverrides != null) {
            Map<String, String> ov = attributeOverrides.get(elemId);
            if (ov != null && ov.containsKey(local)) {
                return ov.get(local);
            }
        }
        return LoaderUtils.getAttribute(store, elemId, uri, local);
    }

    private static boolean hasEffectiveAttribute(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> attributeOverrides, String name) {
        if (attributeOverrides != null) {
            Map<String, String> ov = attributeOverrides.get(elemId);
            if (ov != null && ov.containsKey(name)) {
                return ov.get(name) != null;
            }
        }
        return LoaderUtils.hasAttribute(store, elemId, name);
    }

    private static boolean hasEffectiveAttributeNS(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> attributeOverrides, String uri, String local) {
        if (attributeOverrides != null) {
            Map<String, String> ov = attributeOverrides.get(elemId);
            if (ov != null && ov.containsKey(local)) {
                return ov.get(local) != null;
            }
        }
        return LoaderUtils.hasAttribute(store, elemId, uri, local);
    }

    private static void setAttributeOverride(Map<Integer, Map<String, String>> attributeOverrides, int elemId, String name, String value) {
        attributeOverrides.computeIfAbsent(elemId, k -> new HashMap<>()).put(name, value);
    }

    private static boolean isValidVersionDecimal(String version) {
        if (version == null) return false;
        return version.trim().matches("^[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)$");
    }
}
