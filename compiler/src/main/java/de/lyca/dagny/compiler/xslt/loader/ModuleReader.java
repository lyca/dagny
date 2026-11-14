package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import org.xml.sax.InputSource;

import javax.xml.transform.URIResolver;
import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.util.*;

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

    private final URIResolver uriResolver;
    private final Map<String, Sequence> staticParameters;
    private final Map<String, Sequence> staticVars = new HashMap<>();
    private final NamePool namePool;

    public ModuleReader(URIResolver uriResolver, Map<String, Sequence> staticParameters) {
        this(uriResolver, staticParameters, NamePool.getDefault());
    }

    public ModuleReader(URIResolver uriResolver, Map<String, Sequence> staticParameters, NamePool namePool) {
        this.uriResolver = uriResolver;
        this.staticParameters = staticParameters != null ? new HashMap<>(staticParameters) : new HashMap<>();
        this.staticVars.putAll(this.staticParameters);
        this.namePool = namePool != null ? namePool : NamePool.getDefault();
    }

    public NamePool getNamePool() {
        return this.namePool;
    }

    private FlatNodeStore loadSource(InputSource source, String systemId) throws Exception {
        XmlTreeLoader loader = new XmlTreeLoader(namePool, true).setStripCommentsAndPis(true);
        if (source.getCharacterStream() != null) {
            return loader.load(source.getCharacterStream(), null, systemId, systemId);
        } else if (source.getByteStream() != null) {
            return loader.load(source.getByteStream(), null, systemId);
        } else if (source.getSystemId() != null) {
            String sysId = source.getSystemId();
            if (sysId.startsWith("file:") || sysId.startsWith("http:") || sysId.startsWith("https:")) {
                try {
                    URI uri = new URI(sysId);
                    if ("file".equals(uri.getScheme())) {
                        File f = new File(uri);
                        if (f.exists()) {
                            return loader.load(f.toPath());
                        }
                    }
                    try (InputStream in = uri.toURL().openStream()) {
                        return loader.load(in, null, sysId);
                    }
                } catch (Exception e) {
                    if (e instanceof XsltException) throw e;
                    throw e;
                }
            } else {
                File f = new File(sysId);
                if (f.exists()) {
                    return loader.load(f.toPath());
                }
                try (InputStream in = new URL(sysId).openStream()) {
                    return loader.load(in, null, sysId);
                }
            }
        }
        throw new IllegalArgumentException("InputSource has neither character stream, byte stream, nor systemId");
    }

    public LoadedModule read(InputSource source, String systemId, boolean isImported) throws Exception {
        String canonicalUri = systemId != null && !systemId.isEmpty() ? systemId : (source.getSystemId() != null ? source.getSystemId() : "");

        FlatNodeStore store;
        try {
            store = loadSource(source, canonicalUri);
        } catch (Exception e) {
            if (isImported) {
                throw new XsltStaticError("XTSE0165", "Failed to parse imported stylesheet: " + e.getMessage(), e);
            }
            throw e;
        }

        int rootId = store.getDocumentElement();
        if (rootId == -1) {
            throw new XsltStaticError("XTSE0150", "Stylesheet document has no root element");
        }

        String rootXmlBase = store.getAttribute(rootId, "http://www.w3.org/XML/1998/namespace", "base");
        if (rootXmlBase == null || rootXmlBase.isEmpty()) {
            rootXmlBase = store.getAttribute(rootId, "", "xml:base");
        }
        if (rootXmlBase != null && !rootXmlBase.isEmpty()) {
            canonicalUri = FlatNodeStore.resolveUriString(canonicalUri, rootXmlBase);
        }

        String rootUri = store.getUri(rootId);
        String rootLocal = store.getLocalName(rootId);

        boolean isSimplified = false;
        String version = null;

        if (!LoaderUtils.XSLT_NS.equals(rootUri) ||
                (!"stylesheet".equals(rootLocal) && !"transform".equals(rootLocal) && !"package".equals(rootLocal))) {
            if (isImported) {
                throw new XsltStaticError("XTSE0165", LoaderUtils.getSourceLocation(store, rootId), "Imported document root element must be <xsl:stylesheet> or <xsl:transform>");
            }
            String xslVersion = store.getAttribute(rootId, LoaderUtils.XSLT_NS, "version");
            if (xslVersion == null || xslVersion.isEmpty()) {
                xslVersion = store.getAttribute(rootId, "", "xsl:version");
            }
            if (xslVersion != null && !xslVersion.isEmpty()) {
                isSimplified = true;
                version = xslVersion.trim();
                if (!isValidVersionDecimal(version)) {
                    throw new XsltStaticError("XTSE0110", LoaderUtils.getSourceLocation(store, rootId), "Invalid version attribute value: " + version);
                }
            } else {
                throw new XsltStaticError("XTSE0150", LoaderUtils.getSourceLocation(store, rootId), "Simplified stylesheet module must have an xsl:version attribute");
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
                throw new XsltStaticError("XTSE0010", LoaderUtils.getSourceLocation(store, rootId), "Stylesheet root element must have a 'version' attribute");
            }
            if (version == null || version.isEmpty()) {
                version = "3.0";
            } else {
                if (!isValidVersionDecimal(version)) {
                    if (!store.hasAttribute(rootId, "", "_version")) {
                        throw new XsltStaticError("XTSE0110", LoaderUtils.getSourceLocation(store, rootId), "Invalid version attribute value: " + version);
                    }
                }
            }
        }


        Map<Integer, Map<String, String>> attributeOverrides = new HashMap<>();
        Set<Integer> excludedElements = new HashSet<>();

        preprocessStylesheet(store, rootId, this.staticVars, canonicalUri, isImported, attributeOverrides, excludedElements);

        if (!isSimplified && LoaderUtils.XSLT_NS.equals(rootUri)) {
            String effectiveVersion = getEffectiveAttribute(store, rootId, attributeOverrides, "version");
            if (effectiveVersion != null && !effectiveVersion.isEmpty()) {
                version = effectiveVersion.trim();
                if (!isValidVersionDecimal(version)) {
                    throw new XsltStaticError("XTSE0110", LoaderUtils.getSourceLocation(store, rootId), "Invalid version attribute value: " + version);
                }
            }
        }

        boolean rootExpand = false;
        if (hasEffectiveAttribute(store, rootId, attributeOverrides, "expand-text")) {
            rootExpand = LoaderUtils.parseExpandTextValue(getEffectiveAttribute(store, rootId, attributeOverrides, "expand-text").trim());
        } else if (hasEffectiveAttributeNS(store, rootId, attributeOverrides, LoaderUtils.XSLT_NS, "expand-text")) {
            rootExpand = LoaderUtils.parseExpandTextValue(getEffectiveAttributeNS(store, rootId, attributeOverrides, LoaderUtils.XSLT_NS, "expand-text").trim());
        } else if (hasEffectiveAttribute(store, rootId, attributeOverrides, "xsl:expand-text")) {
            rootExpand = LoaderUtils.parseExpandTextValue(getEffectiveAttribute(store, rootId, attributeOverrides, "xsl:expand-text").trim());
        }

        String rootXpathNs = LoaderUtils.extractXpathDefaultNamespace(store, rootId);
        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(store, rootId);

        Map<String, String> namespaces = store.getInScopeNamespaces(rootId);

        boolean isPackage = "package".equals(rootLocal) && LoaderUtils.XSLT_NS.equals(rootUri);
        if (isImported && isPackage) {
            throw new XsltStaticError("XTSE0165", LoaderUtils.getSourceLocation(store, rootId), "Cannot import a package module (root element is <xsl:package>)");
        }
        if (!isPackage && !isSimplified && hasEffectiveAttribute(store, rootId, attributeOverrides, "package-version")) {
            if (!LoaderUtils.isForwardsCompatible(store, rootId, version)) {
                throw new XsltStaticError("XTSE0090", LoaderUtils.getSourceLocation(store, rootId), "package-version attribute is not allowed on <xsl:" + rootLocal + ">");
            }
        }
        if (isPackage) {
            for (int a = store.getFirstAttribute(rootId); a != -1; a = store.getNextAttribute(a)) {
                String attrName = store.getQName(a);
                String uri = store.getUri(a);
                String local = store.getLocalName(a);
                if (attrName.startsWith("xmlns") || "xmlns".equals(attrName)) continue;
                if (LoaderUtils.XSLT_NS.equals(uri) || attrName.startsWith("xsl:")) {
                    throw new XsltStaticError("XTSE0090", LoaderUtils.getSourceLocation(store, a), "Attribute in XSLT namespace not allowed on xsl:package: " + attrName);
                }
                if (uri == null || uri.isEmpty()) {
                    String targetLocal = local != null ? local : attrName;
                    if (targetLocal.startsWith("_") && !targetLocal.startsWith("__")) {
                        targetLocal = targetLocal.substring(1);
                    }
                    if (!LoaderUtils.ALLOWED_PACKAGE_ATTRS.contains(targetLocal)) {
                        throw new XsltStaticError("XTSE0090", LoaderUtils.getSourceLocation(store, a), "Attribute not allowed on xsl:package: " + attrName);
                    }
                }
            }
            if (hasEffectiveAttribute(store, rootId, attributeOverrides, "name")) {
                String pkgName = getEffectiveAttribute(store, rootId, attributeOverrides, "name");
                if (pkgName != null && !pkgName.isEmpty() && !LoaderUtils.isValidURI(pkgName)) {
                    throw new XsltStaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId), "Invalid URI in package name: " + pkgName);
                }
            }
            if (hasEffectiveAttribute(store, rootId, attributeOverrides, "package-version")) {
                String pv = getEffectiveAttribute(store, rootId, attributeOverrides, "package-version");
                PackageVersion.parse(pv);
            }
        } else if (!isSimplified) {
            LoaderUtils.validateAllowedAttributes(store, rootId, Set.of("id", "version", "default-mode", "default-validation", "default-collation", "input-type-annotations", "extension-element-prefixes", "exclude-result-prefixes", "expand-text", "use-when", "xpath-default-namespace", "declared-modes"), version);
        }
        if (hasEffectiveAttribute(store, rootId, attributeOverrides, "default-validation")) {
            LoaderUtils.validateValidationAttribute(getEffectiveAttribute(store, rootId, attributeOverrides, "default-validation"), isPackage ? "xsl:package" : "xsl:stylesheet");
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

        boolean isDeclaredModesRequired = isPackage;
        if (hasEffectiveAttribute(store, rootId, attributeOverrides, "declared-modes")) {
            String dm = getEffectiveAttribute(store, rootId, attributeOverrides, "declared-modes").trim();
            if (!LoaderUtils.isBooleanLiteral(dm)) {
                throw new XsltStaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId), "Invalid boolean value for declared-modes attribute: '" + dm + "'");
            }
            isDeclaredModesRequired = "yes".equals(dm) || "true".equals(dm) || "1".equals(dm);
        }
        Set<String> declaredModeNames = new HashSet<>();

        String defaultMode = "#default";
        String dmVal = getEffectiveAttribute(store, rootId, attributeOverrides, "default-mode");
        if (dmVal == null) {
            dmVal = getEffectiveAttributeNS(store, rootId, attributeOverrides, LoaderUtils.XSLT_NS, "default-mode");
        }
        if (dmVal != null) {
            defaultMode = dmVal.trim();
            if (defaultMode.isEmpty()) {
                throw new XsltStaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId), "default-mode attribute cannot be empty");
            }
            if ("#current".equals(defaultMode) || "#all".equals(defaultMode)) {
                throw new XsltStaticError("XTSE0550", LoaderUtils.getSourceLocation(store, rootId), "default-mode cannot be " + defaultMode);
            }
            if ("#unnamed".equals(defaultMode)) {
                defaultMode = "#default";
            } else if (!"#default".equals(defaultMode) && !LoaderUtils.isValidQName(defaultMode)) {
                throw new XsltStaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId), "invalid default-mode: " + defaultMode);
            } else if (!"#default".equals(defaultMode)) {
                defaultMode = LoaderUtils.resolveQName(store, rootId, defaultMode);
            }
        }

        List<Integer> importElements = new ArrayList<>();
        List<Integer> otherElements = new ArrayList<>();
        boolean seenNonImport = false;

        if (!isSimplified) {
            for (int child = store.getFirstChild(rootId); child != -1; child = store.getNextSibling(child)) {
                if (excludedElements.contains(child)) continue;
                byte kind = store.getNodeKind(child);
                if (kind == NodeKind.TEXT) {
                    String val = store.getStringValue(child);
                    if (val != null && !val.isEmpty()) {
                        boolean isWs = val.chars().allMatch(c -> c == ' ' || c == '\t' || c == '\r' || c == '\n');
                        if (!isWs || LoaderUtils.isXmlSpacePreserve(store, rootId)) {
                            throw new XsltStaticError("XTSE0120", LoaderUtils.getSourceLocation(store, child),
                                    "Non-whitespace text node is not permitted as a child of xsl:" + rootLocal);
                        }
                    }
                    continue;
                }
                if (kind != NodeKind.ELEMENT) continue;

                if (LoaderUtils.XSLT_NS.equals(store.getUri(child))) {
                    String localName = store.getLocalName(child);
                    if ("import".equals(localName)) {
                        if (seenNonImport && Double.parseDouble(version) < 3.0) {
                            throw new XsltStaticError("XTSE0210", LoaderUtils.getSourceLocation(store, child), "xsl:import must appear before any other declaration besides xsl:import");
                        }
                        importElements.add(child);
                    } else {
                        if (!isStaticVariableOrParam(store, child, attributeOverrides)) {
                            seenNonImport = true;
                        }
                        otherElements.add(child);
                    }
                } else {
                    seenNonImport = true;
                    otherElements.add(child);
                }
            }
        }

        return new LoadedModule(store, rootId, canonicalUri, version, isPackage, defaultMode, rootExpand,
                rootXpathNs, defaultCollation, Collections.unmodifiableMap(namespaces),
                isDeclaredModesRequired, declaredModeNames, importElements, otherElements, attributeOverrides, excludedElements, isSimplified);
    }

    public LoadedModule readIncluded(InputSource source, String systemId, LoadedModule preloadedModule) throws Exception {
        if (preloadedModule != null) {
            return preloadedModule;
        }
        String canonicalUri = systemId != null && !systemId.isEmpty() ? systemId : (source != null && source.getSystemId() != null ? source.getSystemId() : "");
        FlatNodeStore store;
        try {
            store = loadSource(source, canonicalUri);
        } catch (Exception e) {
            throw new XsltStaticError("XTSE0165", "Failed to parse included stylesheet: " + e.getMessage(), e);
        }

        int rootId = store.getDocumentElement();
        if (rootId == -1) {
            throw new XsltStaticError("XTSE0165", "Included document is empty or missing root element");
        }

        String incXmlBase = store.getAttribute(rootId, "http://www.w3.org/XML/1998/namespace", "base");
        if (incXmlBase == null || incXmlBase.isEmpty()) {
            incXmlBase = store.getAttribute(rootId, "", "xml:base");
        }
        if (incXmlBase != null && !incXmlBase.isEmpty()) {
            canonicalUri = FlatNodeStore.resolveUriString(canonicalUri, incXmlBase);
        }

        String rootLocal = store.getLocalName(rootId);
        String rootUri = store.getUri(rootId);
        if ("package".equals(rootLocal) && LoaderUtils.XSLT_NS.equals(rootUri)) {
            throw new XsltStaticError("XTSE0165", LoaderUtils.getSourceLocation(store, rootId), "Cannot include a package module (root element is <xsl:package>)");
        }
        if (!LoaderUtils.XSLT_NS.equals(rootUri) ||
                (!"stylesheet".equals(rootLocal) && !"transform".equals(rootLocal))) {
            throw new XsltStaticError("XTSE0165", LoaderUtils.getSourceLocation(store, rootId), "Root element must be <xsl:stylesheet> or <xsl:transform>");
        }

        LoaderUtils.validateAllowedAttributes(store, rootId, Set.of("id", "version", "default-mode", "default-validation", "default-collation", "input-type-annotations", "extension-element-prefixes", "exclude-result-prefixes", "expand-text", "use-when", "xpath-default-namespace", "declared-modes"), "3.0");
        if (store.hasAttribute(rootId, "", "default-validation")) {
            LoaderUtils.validateValidationAttribute(store.getAttribute(rootId, "", "default-validation"), "xsl:stylesheet");
        }

        String version = store.getAttribute(rootId, "", "version");
        if (version == null || version.isEmpty()) {
            version = store.getAttribute(rootId, "", "_version");
        }
        if (version == null || version.isEmpty()) {
            version = "3.0";
        } else {
            if (!isValidVersionDecimal(version)) {
                if (!store.hasAttribute(rootId, "", "_version")) {
                    throw new XsltStaticError("XTSE0110", LoaderUtils.getSourceLocation(store, rootId), "Invalid version attribute value: " + version);
                }
            }
        }


        Map<Integer, Map<String, String>> attributeOverrides = new HashMap<>();
        Set<Integer> excludedElements = new HashSet<>();
        preprocessStylesheet(store, rootId, this.staticVars, canonicalUri, false, attributeOverrides, excludedElements);

        if (LoaderUtils.XSLT_NS.equals(rootUri)) {
            String effectiveVersion = getEffectiveAttribute(store, rootId, attributeOverrides, "version");
            if (effectiveVersion != null && !effectiveVersion.isEmpty()) {
                version = effectiveVersion.trim();
                if (!isValidVersionDecimal(version)) {
                    throw new XsltStaticError("XTSE0110", LoaderUtils.getSourceLocation(store, rootId), "Invalid version attribute value: " + version);
                }
            }
        }

        boolean rootExpand = false;
        if (hasEffectiveAttribute(store, rootId, attributeOverrides, "expand-text")) {
            rootExpand = LoaderUtils.parseExpandTextValue(getEffectiveAttribute(store, rootId, attributeOverrides, "expand-text").trim());
        }

        String rootXpathNs = LoaderUtils.extractXpathDefaultNamespace(store, rootId);
        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(store, rootId);

        Map<String, String> namespaces = store.getInScopeNamespaces(rootId);

        boolean isPackage = false;
        boolean isDeclaredModesRequired = false;
        if (hasEffectiveAttribute(store, rootId, attributeOverrides, "declared-modes")) {
            String dm = getEffectiveAttribute(store, rootId, attributeOverrides, "declared-modes").trim();
            if (!LoaderUtils.isBooleanLiteral(dm)) {
                throw new XsltStaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId), "Invalid boolean value for declared-modes attribute: '" + dm + "'");
            }
            isDeclaredModesRequired = "yes".equals(dm) || "true".equals(dm) || "1".equals(dm);
        }
        Set<String> declaredModeNames = new HashSet<>();

        String defaultMode = "#default";
        String dmVal = getEffectiveAttribute(store, rootId, attributeOverrides, "default-mode");
        if (dmVal == null) {
            dmVal = getEffectiveAttributeNS(store, rootId, attributeOverrides, LoaderUtils.XSLT_NS, "default-mode");
        }
        if (dmVal != null) {
            defaultMode = dmVal.trim();
            if (defaultMode.isEmpty()) {
                throw new XsltStaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId), "default-mode attribute cannot be empty");
            }
            if ("#current".equals(defaultMode) || "#all".equals(defaultMode)) {
                throw new XsltStaticError("XTSE0550", LoaderUtils.getSourceLocation(store, rootId), "default-mode cannot be " + defaultMode);
            }
            if ("#unnamed".equals(defaultMode)) {
                defaultMode = "#default";
            } else if (!"#default".equals(defaultMode) && !LoaderUtils.isValidQName(defaultMode)) {
                throw new XsltStaticError("XTSE0020", LoaderUtils.getSourceLocation(store, rootId), "invalid default-mode: " + defaultMode);
            }
        }

        List<Integer> importElements = new ArrayList<>();
        List<Integer> otherElements = new ArrayList<>();
        boolean seenNonImport = false;
        double incVerVal = Double.parseDouble(version);

        for (int child = store.getFirstChild(rootId); child != -1; child = store.getNextSibling(child)) {
            if (excludedElements.contains(child)) continue;
            byte kind = store.getNodeKind(child);
            if (kind == NodeKind.TEXT) {
                String val = store.getStringValue(child);
                if (val != null && !val.isEmpty()) {
                    boolean isWs = val.chars().allMatch(c -> c == ' ' || c == '\t' || c == '\r' || c == '\n');
                    if (!isWs || LoaderUtils.isXmlSpacePreserve(store, rootId)) {
                        throw new XsltStaticError("XTSE0120", LoaderUtils.getSourceLocation(store, child),
                                "Non-whitespace text node is not permitted as a child of xsl:" + rootLocal);
                    }
                }
                continue;
            }
            if (kind != NodeKind.ELEMENT) continue;

            if (LoaderUtils.XSLT_NS.equals(store.getUri(child))) {
                String local = store.getLocalName(child);
                if ("import".equals(local)) {
                    if (seenNonImport && incVerVal < 3.0) {
                        throw new XsltStaticError("XTSE0210", LoaderUtils.getSourceLocation(store, child), "xsl:import must appear before any other declaration besides xsl:import");
                    }
                    importElements.add(child);
                } else {
                    if (!isStaticVariableOrParam(store, child, attributeOverrides)) {
                        seenNonImport = true;
                    }
                    otherElements.add(child);
                }
            } else {
                seenNonImport = true;
                otherElements.add(child);
            }
        }

        return new LoadedModule(store, rootId, canonicalUri, version, isPackage, defaultMode, rootExpand,
                rootXpathNs, defaultCollation, Collections.unmodifiableMap(namespaces),
                isDeclaredModesRequired, declaredModeNames, importElements, otherElements, attributeOverrides, excludedElements, false);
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
            boolean isImported,
            Map<Integer, Map<String, String>> attributeOverrides,
            Set<Integer> excludedElements) {
        Set<String> visited = new HashSet<>();
        if (currentUri != null && !currentUri.isEmpty()) {
            visited.add(currentUri);
        }
        preprocessNode(store, rootId, rootId, staticVars, false, visited, isImported, null, currentUri, attributeOverrides, excludedElements);
    }

    private boolean preprocessNode(
            FlatNodeStore store,
            int elemId,
            int rootId,
            Map<String, Sequence> staticVars,
            boolean isTopLevel,
            Set<String> visitedStaticVarModules,
            boolean isImported,
            String xpathDefaultNs,
            String currentBaseUri,
            Map<Integer, Map<String, String>> attributeOverrides,
            Set<Integer> excludedElements) {

        String activeXpathNs = xpathDefaultNs;
        if (hasEffectiveAttribute(store, elemId, attributeOverrides, "xpath-default-namespace")) {
            activeXpathNs = getEffectiveAttribute(store, elemId, attributeOverrides, "xpath-default-namespace").trim();
        }

        String activeBaseUri = currentBaseUri;
        String xmlBase = store.getAttribute(elemId, "http://www.w3.org/XML/1998/namespace", "base");
        if (xmlBase == null || xmlBase.isEmpty()) {
            xmlBase = getEffectiveAttribute(store, elemId, attributeOverrides, "xml:base");
        }
        if (xmlBase != null && !xmlBase.isEmpty()) {
            activeBaseUri = FlatNodeStore.resolveUriString(activeBaseUri, xmlBase);
        }

        // 1. Evaluate use-when first!
        if (elemId != rootId) {
            int parent = store.getParent(elemId);
            if (parent == rootId && LoaderUtils.XSLT_NS.equals(store.getUri(elemId))
                    && !LoaderUtils.KNOWN_TOP_LEVEL_DECLARATIONS.contains(store.getLocalName(elemId)) && LoaderUtils.isForwardsCompatible(store, elemId, null)) {
                excludedElements.add(elemId);
                return false;
            }

            // Expand shadow _use-when before evaluation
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
                String expanded = LoaderUtils.evaluateStaticAvt(shadowUseWhenVal, store, staticVars, activeXpathNs);
                String targetAttr = (LoaderUtils.XSLT_NS.equals(store.getUri(elemId)) || shadowUseWhenPrefix == null || shadowUseWhenPrefix.isEmpty()) ? "use-when" : shadowUseWhenPrefix + ":use-when";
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
                    String u = store.getUri(a);
                    String l = store.getLocalName(a);
                    if (LoaderUtils.XSLT_NS.equals(u) && "use-when".equals(l)) {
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
                boolean keep = evaluateUseWhen(useWhenExpr, store, elemId, staticVars, activeXpathNs);
                if (!keep) {
                    excludedElements.add(elemId);
                    return false;
                } else {
                    if (useWhenAttrTarget != null) {
                        setAttributeOverride(attributeOverrides, elemId, useWhenAttrTarget, null);
                    }
                }
            }

            // If on XSLT element and not excluded, check forbidden xsl:use-when (XTSE0090)
            if (LoaderUtils.XSLT_NS.equals(store.getUri(elemId))) {
                for (int a = store.getFirstAttribute(elemId); a != -1; a = store.getNextAttribute(a)) {
                    String u = store.getUri(a);
                    String l = store.getLocalName(a);
                    String q = store.getQName(a);
                    if ((LoaderUtils.XSLT_NS.equals(u) || q.startsWith("xsl:")) && ("use-when".equals(l) || "_use-when".equals(l) || q.endsWith(":use-when"))) {
                        throw new XsltStaticError("XTSE0090", LoaderUtils.getSourceLocation(store, elemId), "xsl:use-when attribute in XSLT namespace is not allowed on XSLT elements: <xsl:" + store.getLocalName(elemId) + ">");
                    }
                }
            }
        }

        // 2. Preprocess included/imported stylesheet for static variables
        if (LoaderUtils.XSLT_NS.equals(store.getUri(elemId)) && ("include".equals(store.getLocalName(elemId)) || "import".equals(store.getLocalName(elemId)))) {
            if (!isTopLevel && "import".equals(store.getLocalName(elemId))) {
                throw new XsltStaticError("XTSE0190", LoaderUtils.getSourceLocation(store, elemId), "xsl:import must be a top-level element");
            }
            String href = getEffectiveAttribute(store, elemId, attributeOverrides, "href");
            if (href != null && !href.trim().isEmpty()) {
                href = href.trim();
                try {
                    InputSource incSource = LoaderUtils.resolveSource(href, activeBaseUri, uriResolver);
                    String canonicalInc = incSource.getSystemId() != null ? incSource.getSystemId() : href;
                    FlatNodeStore incStore = loadSource(incSource, canonicalInc);
                    int incRoot = incStore.getDocumentElement();
                    boolean hasStaticVar = false;
                    for (int testChild = incStore.getFirstChild(incRoot); testChild != -1; testChild = incStore.getNextSibling(testChild)) {
                        if (incStore.getNodeKind(testChild) == NodeKind.ELEMENT && isStaticVariableOrParam(incStore, testChild, null)) {
                            hasStaticVar = true;
                            break;
                        }
                    }
                    if ("include".equals(store.getLocalName(elemId)) && visitedStaticVarModules.contains(canonicalInc)) {
                        throw new XsltStaticError("XTSE0180", LoaderUtils.getSourceLocation(store, elemId), "Circular xsl:include detected: " + href);
                    }
                    if (!visitedStaticVarModules.add(canonicalInc)) {
                        if (hasStaticVar) {
                            throw new XsltStaticError("XTSE3450", LoaderUtils.getSourceLocation(store, elemId), "The same stylesheet module is imported or included more than once and declares a static variable: " + href);
                        }
                        return true;
                    }
                    boolean isChildImported = isImported || "import".equals(store.getLocalName(elemId));
                    Map<Integer, Map<String, String>> incAttrOverrides = new HashMap<>();
                    Set<Integer> incExcludedElements = new HashSet<>();
                    for (int incChild = incStore.getFirstChild(incRoot); incChild != -1; incChild = incStore.getNextSibling(incChild)) {
                        if (incStore.getNodeKind(incChild) == NodeKind.ELEMENT) {
                            preprocessNode(incStore, incChild, incRoot, staticVars, true, visitedStaticVarModules, isChildImported, activeXpathNs, activeBaseUri, incAttrOverrides, incExcludedElements);
                        }
                    }
                } catch (XsltStaticError e) {
                    if ("XTSE0190".equals(e.getErrorCode()) || "XTSE0180".equals(e.getErrorCode()) || "XTSE3450".equals(e.getErrorCode())) {
                        throw e;
                    }
                } catch (Exception ignored) {
                }
            }
        }

        // 3. Literal result element shadow attribute validation & expansion
        if (!LoaderUtils.XSLT_NS.equals(store.getUri(elemId))) {
            for (int a = store.getFirstAttribute(elemId); a != -1; a = store.getNextAttribute(a)) {
                String local = store.getLocalName(a);
                String prefix = store.getPrefix(a);
                String uri = store.getUri(a);
                if ((LoaderUtils.XSLT_NS.equals(uri) || "xsl".equals(prefix)) && local != null && local.startsWith("_") && !local.startsWith("__")) {
                    throw new XsltStaticError("XTSE0805", LoaderUtils.getSourceLocation(store, elemId), "Shadow attributes in XSLT namespace are not allowed on literal result elements: " + store.getQName(a));
                }
            }
        } else {
            for (int a = store.getFirstAttribute(elemId); a != -1; a = store.getNextAttribute(a)) {
                String name = store.getQName(a);
                String local = store.getLocalName(a);
                String prefix = store.getPrefix(a);
                if ((name != null && name.startsWith("_") && !name.startsWith("__")) ||
                        (local != null && local.startsWith("_") && !local.startsWith("__"))) {
                    String expanded = LoaderUtils.evaluateStaticAvt(store.getStringValue(a), store, staticVars, activeXpathNs);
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

        // 4. Recursively process children first so use-when=false children are stripped
        boolean isChildTopLevel = (elemId == rootId);
        int child = store.getFirstChild(elemId);
        while (child != -1) {
            int next = store.getNextSibling(child);
            if (store.getNodeKind(child) == NodeKind.ELEMENT) {
                preprocessNode(store, child, rootId, staticVars, isChildTopLevel, visitedStaticVarModules, isImported, activeXpathNs, activeBaseUri, attributeOverrides, excludedElements);
            }
            child = next;
        }

        // 5. Static variable and param handling
        if (LoaderUtils.XSLT_NS.equals(store.getUri(elemId)) && ("variable".equals(store.getLocalName(elemId)) || "param".equals(store.getLocalName(elemId)))) {
            boolean staticFlag = false;
            String isStatic = getEffectiveAttribute(store, elemId, attributeOverrides, "static");
            if (isStatic != null) {
                isStatic = isStatic.trim();
                if (!LoaderUtils.isBooleanLiteral(isStatic)) {
                    throw new XsltStaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "Invalid boolean value for static attribute: '" + isStatic + "'");
                }
                staticFlag = "yes".equals(isStatic) || "true".equals(isStatic) || "1".equals(isStatic);
            }
            if (staticFlag) {
                if (!isTopLevel) {
                    throw new XsltStaticError("XTSE0010", LoaderUtils.getSourceLocation(store, elemId), "static='yes' is only allowed on top-level variable or param");
                }
                int c = store.getFirstChild(elemId);
                while (c != -1) {
                    if (!excludedElements.contains(c)) {
                        byte kind = store.getNodeKind(c);
                        if (kind == NodeKind.ELEMENT || (kind == NodeKind.TEXT && !store.getStringValue(c).isBlank())) {
                            if (hasEffectiveAttribute(store, elemId, attributeOverrides, "select")) {
                                throw new XsltStaticError("XTSE0620", LoaderUtils.getSourceLocation(store, elemId), "Static variable or param with select attribute must not contain child content: " + getEffectiveAttribute(store, elemId, attributeOverrides, "name"));
                            }
                            throw new XsltStaticError("XTSE0010", LoaderUtils.getSourceLocation(store, elemId), "Static variable or param must not contain child content: " + getEffectiveAttribute(store, elemId, attributeOverrides, "name"));
                        }
                    }
                    c = store.getNextSibling(c);
                }

                String name = getEffectiveAttribute(store, elemId, attributeOverrides, "name");
                if (name != null) name = name.trim();
                if ("param".equals(store.getLocalName(elemId))) {
                    if (hasEffectiveAttribute(store, elemId, attributeOverrides, "visibility")) {
                        throw new XsltStaticError("XTSE0090", LoaderUtils.getSourceLocation(store, elemId), "visibility attribute is not allowed on xsl:param");
                    }
                    if (hasEffectiveAttribute(store, elemId, attributeOverrides, "tunnel")) {
                        throw new XsltStaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "tunnel attribute is not allowed on static param");
                    }
                    if ("yes".equals(getEffectiveAttribute(store, elemId, attributeOverrides, "required"))) {
                        if (hasEffectiveAttribute(store, elemId, attributeOverrides, "select")) {
                            throw new XsltStaticError("XTSE0010", LoaderUtils.getSourceLocation(store, elemId), "Parameter with required='yes' cannot specify select");
                        }
                        if (!staticParameters.containsKey(name)) {
                            throw new XsltDynamicError("XTDE0050", "Required static parameter $" + name + " was not supplied");
                        }
                    }
                    if (hasEffectiveAttribute(store, elemId, attributeOverrides, "as") && !hasEffectiveAttribute(store, elemId, attributeOverrides, "select")) {
                        String asStr = getEffectiveAttribute(store, elemId, attributeOverrides, "as").trim();
                        SequenceType asType = LoaderUtils.parseSequenceType(asStr, store, elemId, activeXpathNs);
                        if (!asType.allowsEmpty() && !staticParameters.containsKey(name)) {
                            throw new XsltDynamicError("XTDE0700", "Implicitly mandatory static parameter $" + name + " was not supplied");
                        }
                    }
                }

                Sequence val;
                if (staticParameters.containsKey(name)) {
                    val = staticParameters.get(name);
                } else if (hasEffectiveAttribute(store, elemId, attributeOverrides, "select")) {
                    String select = getEffectiveAttribute(store, elemId, attributeOverrides, "select");
                    XPathNode ast = LoaderUtils.parseXPath(select, activeXpathNs, store.getInScopeNamespaces(elemId));
                    val = XPathEvaluator.eval(ast, store, -1, staticVars);
                } else {
                    val = Sequence.empty();
                }

                if (hasEffectiveAttribute(store, elemId, attributeOverrides, "as")) {
                    String asStr = getEffectiveAttribute(store, elemId, attributeOverrides, "as").trim();
                    SequenceType asType = LoaderUtils.parseSequenceType(asStr, store, elemId, activeXpathNs);
                    val = TypeValidator.validateAndCoerce(name, val, asType.toString(), "XTTE0570");
                }

                if (staticVars.containsKey(name)) {
                    Sequence existing = staticVars.get(name);
                    if (!de.lyca.dagny.runtime.xdm.XdmCoercion.effectiveBooleanValue(de.lyca.dagny.runtime.fn.BuiltInFunctions.deepEqual(existing, val))) {
                        if (!isImported) {
                            throw new XsltStaticError("XTSE3450", "Inconsistent static variable values for $" + name + ": " + existing + " vs " + val);
                        }
                    }
                } else {
                    staticVars.put(name, val);
                    staticVars.put("$" + name, val);
                }
            }
        }

        return true;
    }

    private boolean evaluateUseWhen(String expr, FlatNodeStore store, int elemId, Map<String, Sequence> staticVars, String xpathDefaultNs) {
        String trimmed = expr != null ? expr.trim() : "";
        if ("true".equalsIgnoreCase(trimmed) || "1".equals(trimmed)) {
            return true;
        }
        if ("false".equalsIgnoreCase(trimmed) || "0".equals(trimmed)) {
            return false;
        }
        try {
            Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
            XPathNode ast = LoaderUtils.parseXPath(expr, xpathDefaultNs, inScopeNs);
            Sequence result = XPathEvaluator.evalStatic(ast, store, staticVars, inScopeNs);
            return XdmCoercion.effectiveBooleanValue(result);
        } catch (Exception e) {
            SourceLocation elemLoc = LoaderUtils.getSourceLocation(store, elemId);
            if (e instanceof StaticError se) {
                if (!se.location().isKnown() && elemLoc.isKnown()) {
                    throw new XsltStaticError(se.errorCode(), elemLoc, se.getMessage(), se.getCause());
                }
                throw se;
            }
            throw new XsltStaticError("XTSE0550", elemLoc, "Error evaluating use-when expression '" + expr + "': " + e.getMessage(), e);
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
