package de.lyca.dagny.compiler.xslt.loader;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.error.*;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import org.w3c.dom.*;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.URIResolver;
import java.io.*;
import java.util.*;

public final class ModuleReader {
    public record LoadedModule(
            Document document,
            Element root,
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
            List<Element> importElements,
            List<Element> otherElements,
            FlatNodeStore dummyStore
    ) {}

    private final URIResolver uriResolver;
    private final Map<String, Sequence> staticParameters;
    private final NamePool namePool;

    public ModuleReader(URIResolver uriResolver, Map<String, Sequence> staticParameters) {
        this(uriResolver, staticParameters, NamePool.getDefault());
    }

    public ModuleReader(URIResolver uriResolver, Map<String, Sequence> staticParameters, NamePool namePool) {
        this.uriResolver = uriResolver;
        this.staticParameters = staticParameters != null ? new HashMap<>(staticParameters) : new HashMap<>();
        this.namePool = namePool != null ? namePool : NamePool.getDefault();
    }

    public NamePool getNamePool() {
        return this.namePool;
    }

    public LoadedModule read(InputSource source, String systemId, boolean isImported) throws Exception {
        String canonicalUri = systemId != null && !systemId.isEmpty() ? systemId : (source.getSystemId() != null ? source.getSystemId() : "");

        Document doc;
        try {
            doc = parseDocumentWithLocation(source, canonicalUri);
            LoaderUtils.stripCommentsAndPIs(doc);
            doc.normalize();
        } catch (Exception e) {
            if (isImported) {
                throw new XsltStaticError("XTSE0165", "Failed to parse imported stylesheet: " + e.getMessage(), e);
            }
            throw e;
        }

        Element root = doc.getDocumentElement();
        String rootXmlBase = root.getAttributeNS("http://www.w3.org/XML/1998/namespace", "base");
        if (rootXmlBase == null || rootXmlBase.isEmpty()) {
            rootXmlBase = root.getAttribute("xml:base");
        }
        if (rootXmlBase != null && !rootXmlBase.isEmpty()) {
            canonicalUri = FlatNodeStore.resolveUriString(canonicalUri, rootXmlBase);
        }

        if (!LoaderUtils.XSLT_NS.equals(root.getNamespaceURI()) ||
                (!"stylesheet".equals(root.getLocalName()) && !"transform".equals(root.getLocalName()) && !"package".equals(root.getLocalName()))) {
            if (isImported) {
                throw new XsltStaticError("XTSE0165", "Imported document root element must be <xsl:stylesheet> or <xsl:transform>");
            }
            String xslVersion = root.getAttributeNS(LoaderUtils.XSLT_NS, "version");
            if (xslVersion.isEmpty()) {
                xslVersion = root.getAttribute("xsl:version");
            }
            if (!xslVersion.isEmpty()) {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                DocumentBuilder builder = factory.newDocumentBuilder();
                Document newDoc = builder.newDocument();
                Element newRoot = newDoc.createElementNS(LoaderUtils.XSLT_NS, "xsl:stylesheet");
                newRoot.setAttribute("version", xslVersion);
                if (root.hasAttributeNS(LoaderUtils.XSLT_NS, "expand-text")) {
                    newRoot.setAttribute("expand-text", root.getAttributeNS(LoaderUtils.XSLT_NS, "expand-text"));
                } else if (root.hasAttribute("xsl:expand-text")) {
                    newRoot.setAttribute("expand-text", root.getAttribute("xsl:expand-text"));
                } else if (root.hasAttribute("expand-text")) {
                    newRoot.setAttribute("expand-text", root.getAttribute("expand-text"));
                }
                Element tmpl = newDoc.createElementNS(LoaderUtils.XSLT_NS, "xsl:template");
                tmpl.setAttribute("match", "/");
                Node importedRoot = newDoc.importNode(root, true);
                tmpl.appendChild(importedRoot);
                newRoot.appendChild(tmpl);
                newDoc.appendChild(newRoot);
                doc = newDoc;
                root = newRoot;
            } else {
                throw new XsltStaticError("XTSE0150", "Simplified stylesheet module must have an xsl:version attribute");
            }
        }

        String version = root.getAttribute("version");
        if (version.isEmpty()) {
            version = root.getAttributeNS(LoaderUtils.XSLT_NS, "version");
        }
        if (version.isEmpty()) {
            version = root.getAttribute("xsl:version");
        }
        if (version.isEmpty() && LoaderUtils.XSLT_NS.equals(root.getNamespaceURI())) {
            throw new XsltStaticError("XTSE0010", "Stylesheet root element must have a 'version' attribute");
        }
        if (version.isEmpty()) {
            version = "3.0";
        } else {
            try {
                Double.parseDouble(version);
            } catch (NumberFormatException e) {
                throw new XsltStaticError("XTSE0110", "Invalid version attribute value: " + version);
            }
        }

        Map<String, Sequence> staticVars = new HashMap<>(staticParameters);
        FlatNodeStore dummyStore = loadDomToStore(root.getOwnerDocument(), namePool);
        TransformRuntime.setCurrentStylesheetStore(dummyStore);
        preprocessStylesheet(root, staticVars, dummyStore, canonicalUri);

        boolean rootExpand = false;
        if (root.hasAttribute("expand-text")) {
            rootExpand = LoaderUtils.parseExpandTextValue(root.getAttribute("expand-text").trim());
        } else if (root.hasAttributeNS(LoaderUtils.XSLT_NS, "expand-text")) {
            rootExpand = LoaderUtils.parseExpandTextValue(root.getAttributeNS(LoaderUtils.XSLT_NS, "expand-text").trim());
        } else if (root.hasAttribute("xsl:expand-text")) {
            rootExpand = LoaderUtils.parseExpandTextValue(root.getAttribute("xsl:expand-text").trim());
        }

        String rootXpathNs = LoaderUtils.extractXpathDefaultNamespace(root);
        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(root);

        Map<String, String> namespaces = new HashMap<>();
        NamedNodeMap rootAttrs = root.getAttributes();
        for (int i = 0; i < rootAttrs.getLength(); i++) {
            Node attr = rootAttrs.item(i);
            if (attr.getNodeName().startsWith("xmlns:")) {
                namespaces.put(attr.getLocalName(), attr.getNodeValue());
            } else if ("xmlns".equals(attr.getNodeName())) {
                namespaces.put("", attr.getNodeValue());
            }
        }

        boolean isPackage = "package".equals(root.getLocalName());
        if (isImported && isPackage) {
            throw new XsltStaticError("XTSE0165", "Cannot import a package module (root element is <xsl:package>)");
        }
        if (!isPackage && root.hasAttribute("package-version")) {
            if (!LoaderUtils.isForwardsCompatible(root, version)) {
                throw new XsltStaticError("XTSE0090", "package-version attribute is not allowed on <xsl:" + root.getLocalName() + ">");
            }
        }
        if (isPackage) {
            NamedNodeMap pkgAttrs = root.getAttributes();
            for (int i = 0; i < pkgAttrs.getLength(); i++) {
                Node attr = pkgAttrs.item(i);
                String attrName = attr.getNodeName();
                String uri = attr.getNamespaceURI();
                String local = attr.getLocalName();
                if (attrName.startsWith("xmlns") || "xmlns".equals(attrName)) continue;
                if (LoaderUtils.XSLT_NS.equals(uri) || attrName.startsWith("xsl:")) {
                    throw new XsltStaticError("XTSE0090", "Attribute in XSLT namespace not allowed on xsl:package: " + attrName);
                }
                if (uri == null || uri.isEmpty()) {
                    if (!LoaderUtils.ALLOWED_PACKAGE_ATTRS.contains(local != null ? local : attrName)) {
                        throw new XsltStaticError("XTSE0090", "Attribute not allowed on xsl:package: " + attrName);
                    }
                }
            }
            if (root.hasAttribute("name")) {
                String pkgName = root.getAttribute("name");
                if (!pkgName.isEmpty() && !LoaderUtils.isValidURI(pkgName)) {
                    throw new XsltStaticError("XTSE0020", "Invalid URI in package name: " + pkgName);
                }
            }
            if (root.hasAttribute("package-version")) {
                String pv = root.getAttribute("package-version");
                PackageVersion.parse(pv);
            }
        } else {
            LoaderUtils.validateAllowedAttributes(root, Set.of("id", "version", "default-mode", "default-validation", "default-collation", "input-type-annotations", "extension-element-prefixes", "exclude-result-prefixes", "expand-text", "use-when", "xpath-default-namespace", "declared-modes"), version);
        }

        boolean isDeclaredModesRequired = isPackage;
        if (root.hasAttribute("declared-modes")) {
            String dm = root.getAttribute("declared-modes").trim();
            if (!LoaderUtils.isBooleanLiteral(dm)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for declared-modes attribute: '" + dm + "'");
            }
            isDeclaredModesRequired = "yes".equals(dm) || "true".equals(dm) || "1".equals(dm);
        }
        Set<String> declaredModeNames = new HashSet<>();

        String defaultMode = root.hasAttribute("default-mode")
                ? root.getAttribute("default-mode").trim()
                : (root.hasAttributeNS(LoaderUtils.XSLT_NS, "default-mode")
                        ? root.getAttributeNS(LoaderUtils.XSLT_NS, "default-mode").trim()
                        : "#default");
        if (root.hasAttribute("default-mode") || root.hasAttributeNS(LoaderUtils.XSLT_NS, "default-mode")) {
            if (defaultMode.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "default-mode attribute cannot be empty");
            }
            if ("#current".equals(defaultMode) || "#all".equals(defaultMode)) {
                throw new XsltStaticError("XTSE0550", "default-mode cannot be " + defaultMode);
            }
            if ("#unnamed".equals(defaultMode)) {
                defaultMode = "#default";
            } else if (!"#default".equals(defaultMode) && !LoaderUtils.isValidQName(defaultMode)) {
                throw new XsltStaticError("XTSE0020", "invalid default-mode: " + defaultMode);
            } else if (!"#default".equals(defaultMode)) {
                defaultMode = LoaderUtils.resolveQName(root, defaultMode);
            }
        }

        List<Element> importElements = new ArrayList<>();
        List<Element> otherElements = new ArrayList<>();
        boolean seenNonImport = false;

        NodeList children = root.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element elem = (Element) child;
            if (LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI())) {
                String localName = elem.getLocalName();
                if ("import".equals(localName)) {
                    if (seenNonImport && Double.parseDouble(version) < 3.0) {
                        throw new XsltStaticError("XTSE0210", "xsl:import must appear before any other declaration besides xsl:import");
                    }
                    importElements.add(elem);
                } else {
                    if (!isStaticVariableOrParam(elem)) {
                        seenNonImport = true;
                    }
                    otherElements.add(elem);
                }
            } else {
                seenNonImport = true;
                otherElements.add(elem);
            }
        }

        return new LoadedModule(doc, root, canonicalUri, version, isPackage, defaultMode, rootExpand,
                rootXpathNs, defaultCollation, Collections.unmodifiableMap(namespaces),
                isDeclaredModesRequired, declaredModeNames, importElements, otherElements, dummyStore);
    }

    public LoadedModule readIncluded(InputSource source, String systemId, Document preloadedDoc) throws Exception {
        String canonicalUri = systemId != null && !systemId.isEmpty() ? systemId : (source != null && source.getSystemId() != null ? source.getSystemId() : "");
        Document doc;
        if (preloadedDoc != null) {
            doc = preloadedDoc;
        } else {
            try {
                doc = parseDocumentWithLocation(source, canonicalUri);
                LoaderUtils.stripCommentsAndPIs(doc);
                doc.normalize();
                Map<String, Sequence> staticVars = new HashMap<>(staticParameters);
                FlatNodeStore dummyStore = loadDomToStore(doc, namePool);
                TransformRuntime.setCurrentStylesheetStore(dummyStore);
                preprocessStylesheet(doc.getDocumentElement(), staticVars, dummyStore, canonicalUri);
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0165", "Failed to parse included stylesheet: " + e.getMessage(), e);
            }
        }

        Element root = doc.getDocumentElement();
        String incXmlBase = root.getAttributeNS("http://www.w3.org/XML/1998/namespace", "base");
        if (incXmlBase == null || incXmlBase.isEmpty()) {
            incXmlBase = root.getAttribute("xml:base");
        }
        if (incXmlBase != null && !incXmlBase.isEmpty()) {
            canonicalUri = FlatNodeStore.resolveUriString(canonicalUri, incXmlBase);
        }

        if ("package".equals(root.getLocalName())) {
            throw new XsltStaticError("XTSE0165", "Cannot include a package module (root element is <xsl:package>)");
        }
        if (!LoaderUtils.XSLT_NS.equals(root.getNamespaceURI()) ||
                (!"stylesheet".equals(root.getLocalName()) && !"transform".equals(root.getLocalName()))) {
            throw new XsltStaticError("XTSE0165", "Root element must be <xsl:stylesheet> or <xsl:transform>");
        }
        LoaderUtils.validateAllowedAttributes(root, Set.of("id", "version", "default-mode", "default-validation", "default-collation", "input-type-annotations", "extension-element-prefixes", "exclude-result-prefixes", "expand-text", "use-when", "xpath-default-namespace", "declared-modes"), "3.0");

        String version = root.getAttribute("version");
        if (version.isEmpty()) {
            version = "3.0";
        } else {
            try {
                Double.parseDouble(version);
            } catch (NumberFormatException e) {
                throw new XsltStaticError("XTSE0110", "Invalid version attribute value: " + version);
            }
        }

        boolean rootExpand = false;
        if (root.hasAttribute("expand-text")) {
            rootExpand = LoaderUtils.parseExpandTextValue(root.getAttribute("expand-text").trim());
        }

        String rootXpathNs = LoaderUtils.extractXpathDefaultNamespace(root);
        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(root);

        Map<String, String> namespaces = new HashMap<>();
        NamedNodeMap rootAttrs = root.getAttributes();
        for (int i = 0; i < rootAttrs.getLength(); i++) {
            Node attr = rootAttrs.item(i);
            if (attr.getNodeName().startsWith("xmlns:")) {
                namespaces.put(attr.getLocalName(), attr.getNodeValue());
            } else if ("xmlns".equals(attr.getNodeName())) {
                namespaces.put("", attr.getNodeValue());
            }
        }

        boolean isPackage = false;
        boolean isDeclaredModesRequired = false;
        if (root.hasAttribute("declared-modes")) {
            String dm = root.getAttribute("declared-modes").trim();
            if (!LoaderUtils.isBooleanLiteral(dm)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for declared-modes attribute: '" + dm + "'");
            }
            isDeclaredModesRequired = "yes".equals(dm) || "true".equals(dm) || "1".equals(dm);
        }
        Set<String> declaredModeNames = new HashSet<>();

        String defaultMode = root.hasAttribute("default-mode")
                ? root.getAttribute("default-mode").trim()
                : (root.hasAttributeNS(LoaderUtils.XSLT_NS, "default-mode")
                        ? root.getAttributeNS(LoaderUtils.XSLT_NS, "default-mode").trim()
                        : "#default");
        if (root.hasAttribute("default-mode") || root.hasAttributeNS(LoaderUtils.XSLT_NS, "default-mode")) {
            if (defaultMode.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "default-mode attribute cannot be empty");
            }
            if ("#current".equals(defaultMode) || "#all".equals(defaultMode)) {
                throw new XsltStaticError("XTSE0550", "default-mode cannot be " + defaultMode);
            }
            if ("#unnamed".equals(defaultMode)) {
                defaultMode = "#default";
            } else if (!"#default".equals(defaultMode) && !LoaderUtils.isValidQName(defaultMode)) {
                throw new XsltStaticError("XTSE0020", "invalid default-mode: " + defaultMode);
            }
        }

        List<Element> importElements = new ArrayList<>();
        List<Element> otherElements = new ArrayList<>();
        boolean seenNonImport = false;
        NodeList children = root.getChildNodes();
        double incVerVal = Double.parseDouble(version);
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) continue;
            Element elem = (Element) child;
            if (LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI())) {
                String local = elem.getLocalName();
                if ("import".equals(local)) {
                    if (seenNonImport && incVerVal < 3.0) {
                        throw new XsltStaticError("XTSE0210", "xsl:import must appear before any other declaration besides xsl:import");
                    }
                    importElements.add(elem);
                } else {
                    if (!isStaticVariableOrParam(elem)) {
                        seenNonImport = true;
                    }
                    otherElements.add(elem);
                }
            } else {
                seenNonImport = true;
                otherElements.add(elem);
            }
        }

        FlatNodeStore dummyStore = loadDomToStore(doc, namePool);
        return new LoadedModule(doc, root, canonicalUri, version, isPackage, defaultMode, rootExpand, rootXpathNs, defaultCollation, Collections.unmodifiableMap(namespaces), isDeclaredModesRequired, declaredModeNames, importElements, otherElements, dummyStore);
    }

    public Document parseIncludeDoc(InputSource source, String canonicalUri) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document doc = builder.parse(source);
        LoaderUtils.stripCommentsAndPIs(doc);
        doc.normalize();
        try {
            Map<String, Sequence> staticVars = staticParameters.isEmpty() ? Collections.emptyMap() : staticParameters;
            preprocessNode(doc.getDocumentElement(), staticVars, new de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder(namePool).build(), false, new HashSet<>(), false, null, canonicalUri);
        } catch (Exception ignored) {}
        return doc;
    }

    public static boolean isStaticVariableOrParam(Element elem) {
        if (!LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI())) return false;
        String local = elem.getLocalName();
        if (!"variable".equals(local) && !"param".equals(local)) return false;
        String st = elem.getAttribute("static").trim();
        return "yes".equals(st) || "true".equals(st) || "1".equals(st);
    }

    public Document parseXmlDocument(InputSource source) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document doc = builder.parse(source);
        LoaderUtils.stripCommentsAndPIs(doc);
        doc.normalize();
        return doc;
    }

    public static FlatNodeStore loadDomToStore(Document doc) {
        return loadDomToStore(doc, NamePool.getDefault());
    }

    public static FlatNodeStore loadDomToStore(Document doc, NamePool namePool) {
        NamePool pool = namePool != null ? namePool : NamePool.getDefault();
        if (doc == null) return FlatNodeStore.builder(pool).build();
        try {
            org.w3c.dom.ls.DOMImplementationLS lsImpl = (org.w3c.dom.ls.DOMImplementationLS) doc.getImplementation().getFeature("LS", "3.0");
            if (lsImpl != null) {
                org.w3c.dom.ls.LSSerializer serializer = lsImpl.createLSSerializer();
                serializer.getDomConfig().setParameter("xml-declaration", false);
                String xml = serializer.writeToString(doc);
                return new XmlTreeLoader(pool).load(new StringReader(xml));
            }
        } catch (Exception ignored) {
        }
        return FlatNodeStore.builder(pool).build();
    }

    private void preprocessStylesheet(Element root, Map<String, Sequence> staticVars, NodeStore dummyStore, String currentUri) {
        Set<String> visited = new HashSet<>();
        if (currentUri != null && !currentUri.isEmpty()) {
            visited.add(currentUri);
        }
        preprocessNode(root, staticVars, dummyStore, false, visited, false, null, currentUri);
    }

    private boolean preprocessNode(Element elem, Map<String, Sequence> staticVars, NodeStore dummyStore,
                                   boolean isTopLevel, Set<String> visitedStaticVarModules, boolean isImported,
                                   String xpathDefaultNs, String currentBaseUri) {
        String activeXpathNs = xpathDefaultNs;
        if (elem.hasAttribute("xpath-default-namespace")) {
            activeXpathNs = elem.getAttribute("xpath-default-namespace").trim();
        }

        String activeBaseUri = currentBaseUri;
        String xmlBase = elem.getAttributeNS("http://www.w3.org/XML/1998/namespace", "base");
        if (xmlBase == null || xmlBase.isEmpty()) {
            xmlBase = elem.getAttribute("xml:base");
        }
        if (xmlBase != null && !xmlBase.isEmpty()) {
            activeBaseUri = FlatNodeStore.resolveUriString(activeBaseUri, xmlBase);
        }

        // 1. Evaluate use-when first!
        if (elem.getParentNode() != null && elem.getParentNode().getNodeType() == Node.ELEMENT_NODE) {
            Element parent = (Element) elem.getParentNode();
            if (parent.getParentNode() instanceof Document && LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI())
                    && !LoaderUtils.KNOWN_TOP_LEVEL_DECLARATIONS.contains(elem.getLocalName()) && LoaderUtils.isForwardsCompatible(elem, null)) {
                elem.getParentNode().removeChild(elem);
                return false;
            }
            // Expand shadow _use-when before evaluation
            NamedNodeMap currentAttrs = elem.getAttributes();
            Attr shadowUseWhen = null;
            for (int i = 0; i < currentAttrs.getLength(); i++) {
                Attr a = (Attr) currentAttrs.item(i);
                String aname = a.getName();
                String alocal = a.getLocalName();
                if ("_use-when".equals(aname) || (alocal != null && "_use-when".equals(alocal))) {
                    shadowUseWhen = a;
                    break;
                }
            }
            if (shadowUseWhen != null) {
                String expanded = LoaderUtils.evaluateStaticAvt(shadowUseWhen.getValue(), staticVars, dummyStore, activeXpathNs);
                String targetAttr = (LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI()) || shadowUseWhen.getPrefix() == null) ? "use-when" : shadowUseWhen.getPrefix() + ":use-when";
                elem.setAttribute(targetAttr, expanded);
                elem.removeAttributeNode(shadowUseWhen);
            }

            String useWhenExpr = null;
            Attr useWhenAttr = null;

            if (LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI())) {
                if (elem.hasAttribute("use-when")) {
                    useWhenAttr = elem.getAttributeNode("use-when");
                    useWhenExpr = useWhenAttr.getValue();
                }
            } else {
                if (elem.hasAttributeNS(LoaderUtils.XSLT_NS, "use-when")) {
                    useWhenAttr = elem.getAttributeNodeNS(LoaderUtils.XSLT_NS, "use-when");
                    useWhenExpr = useWhenAttr.getValue();
                } else if (elem.hasAttribute("xsl:use-when")) {
                    useWhenAttr = elem.getAttributeNode("xsl:use-when");
                    useWhenExpr = useWhenAttr.getValue();
                }
            }

            if (useWhenExpr != null && !useWhenExpr.isBlank()) {
                boolean keep = evaluateUseWhen(useWhenExpr, elem, staticVars, dummyStore, activeXpathNs);
                if (!keep) {
                    elem.getParentNode().removeChild(elem);
                    return false;
                } else {
                    elem.removeAttributeNode(useWhenAttr);
                }
            }

            // If kept, check forbidden xsl:use-when on XSLT elements (XTSE0090)
            if (LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI())) {
                if (elem.hasAttributeNS(LoaderUtils.XSLT_NS, "use-when") || elem.hasAttribute("xsl:use-when")) {
                    throw new XsltStaticError("XTSE0090", "xsl:use-when attribute in XSLT namespace is not allowed on XSLT elements: <xsl:" + elem.getLocalName() + ">");
                }
            }
        }

        // 2. Preprocess included/imported stylesheet for static variables
        if (LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI()) && ("include".equals(elem.getLocalName()) || "import".equals(elem.getLocalName()))) {
            if (!isTopLevel && "import".equals(elem.getLocalName())) {
                throw new XsltStaticError("XTSE0190", "xsl:import must be a top-level element");
            }
            String href = elem.getAttribute("href").trim();
            if (!href.isEmpty()) {
                try {
                    InputSource incSource = LoaderUtils.resolveSource(href, activeBaseUri, uriResolver);
                    String canonicalInc = incSource.getSystemId() != null ? incSource.getSystemId() : href;
                    Document incDoc = parseXmlDocument(incSource);
                    Element incRoot = incDoc.getDocumentElement();
                    boolean hasStaticVar = false;
                    Node testChild = incRoot.getFirstChild();
                    while (testChild != null) {
                        if (testChild.getNodeType() == Node.ELEMENT_NODE && isStaticVariableOrParam((Element) testChild)) {
                            hasStaticVar = true;
                            break;
                        }
                        testChild = testChild.getNextSibling();
                    }
                    if ("include".equals(elem.getLocalName()) && visitedStaticVarModules.contains(canonicalInc)) {
                        throw new XsltStaticError("XTSE0180", "Circular xsl:include detected: " + href);
                    }
                    if (!visitedStaticVarModules.add(canonicalInc)) {
                        if (hasStaticVar) {
                            throw new XsltStaticError("XTSE3450", "The same stylesheet module is imported or included more than once and declares a static variable: " + href);
                        }
                        return true;
                    }
                    boolean isChildImported = isImported || "import".equals(elem.getLocalName());
                    Node incChild = incRoot.getFirstChild();
                    while (incChild != null) {
                        Node nextInc = incChild.getNextSibling();
                        if (incChild.getNodeType() == Node.ELEMENT_NODE) {
                            preprocessNode((Element) incChild, staticVars, dummyStore, true, visitedStaticVarModules, isChildImported, activeXpathNs, activeBaseUri);
                        }
                        incChild = nextInc;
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
        if (!LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI())) {
            NamedNodeMap attrs = elem.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Attr attr = (Attr) attrs.item(i);
                String local = attr.getLocalName();
                String prefix = attr.getPrefix();
                if ((LoaderUtils.XSLT_NS.equals(attr.getNamespaceURI()) || "xsl".equals(prefix)) && local != null && local.startsWith("_") && !local.startsWith("__")) {
                    throw new XsltStaticError("XTSE0805", "Shadow attributes in XSLT namespace are not allowed on literal result elements: " + attr.getName());
                }
            }
        } else {
            List<Attr> shadowAttrs = new ArrayList<>();
            NamedNodeMap attrs = elem.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Attr attr = (Attr) attrs.item(i);
                String name = attr.getName();
                String local = attr.getLocalName();
                if ((name.startsWith("_") && !name.startsWith("__")) || (local != null && local.startsWith("_") && !local.startsWith("__"))) {
                    shadowAttrs.add(attr);
                }
            }
            for (Attr shadow : shadowAttrs) {
                String expanded = LoaderUtils.evaluateStaticAvt(shadow.getValue(), staticVars, dummyStore, activeXpathNs);
                String prefix = shadow.getPrefix();
                String target;
                if (prefix != null && !prefix.isEmpty()) {
                    target = prefix + ":" + shadow.getLocalName().substring(1);
                } else {
                    target = shadow.getName().startsWith("_") ? shadow.getName().substring(1) : shadow.getLocalName().substring(1);
                }
                elem.setAttribute(target, expanded);
                elem.removeAttributeNode(shadow);
            }
        }

        // 4. Recursively process children first so use-when=false children are stripped
        Node child = elem.getFirstChild();
        boolean isChildTopLevel = (elem.getParentNode() == null || elem.getParentNode().getNodeType() != Node.ELEMENT_NODE);
        while (child != null) {
            Node next = child.getNextSibling();
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                preprocessNode((Element) child, staticVars, dummyStore, isChildTopLevel, visitedStaticVarModules, isImported, activeXpathNs, activeBaseUri);
            }
            child = next;
        }

        // 5. Static variable and param handling
        if (LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI()) && ("variable".equals(elem.getLocalName()) || "param".equals(elem.getLocalName()))) {
            boolean staticFlag = false;
            if (elem.hasAttribute("static")) {
                String isStatic = elem.getAttribute("static").trim();
                if (!LoaderUtils.isBooleanLiteral(isStatic)) {
                    throw new XsltStaticError("XTSE0020", "Invalid boolean value for static attribute: '" + isStatic + "'");
                }
                staticFlag = "yes".equals(isStatic) || "true".equals(isStatic) || "1".equals(isStatic);
            }
            if (staticFlag) {
                if (!isTopLevel) {
                    throw new XsltStaticError("XTSE0010", "static='yes' is only allowed on top-level variable or param");
                }
                Node c = elem.getFirstChild();
                while (c != null) {
                    if (c.getNodeType() == Node.ELEMENT_NODE || (c.getNodeType() == Node.TEXT_NODE && !c.getTextContent().isBlank())) {
                        if (elem.hasAttribute("select")) {
                            throw new XsltStaticError("XTSE0620", "Static variable or param with select attribute must not contain child content: " + elem.getAttribute("name"));
                        }
                        throw new XsltStaticError("XTSE0010", "Static variable or param must not contain child content: " + elem.getAttribute("name"));
                    }
                    c = c.getNextSibling();
                }

                String name = elem.getAttribute("name").trim();
                if ("param".equals(elem.getLocalName())) {
                    if (elem.hasAttribute("visibility")) {
                        throw new XsltStaticError("XTSE0090", "visibility attribute is not allowed on xsl:param");
                    }
                    if (elem.hasAttribute("tunnel")) {
                        throw new XsltStaticError("XTSE0020", "tunnel attribute is not allowed on static param");
                    }
                    if ("yes".equals(elem.getAttribute("required"))) {
                        if (elem.hasAttribute("select")) {
                            throw new XsltStaticError("XTSE0010", "Parameter with required='yes' cannot specify select");
                        }
                        if (!staticParameters.containsKey(name)) {
                            throw new XsltDynamicError("XTDE0050", "Required static parameter $" + name + " was not supplied");
                        }
                    }
                    if (elem.hasAttribute("as") && !elem.hasAttribute("select")) {
                        SequenceType asType = LoaderUtils.parseSequenceType(elem.getAttribute("as").trim(), elem, activeXpathNs);
                        if (!asType.allowsEmpty() && !staticParameters.containsKey(name)) {
                            throw new XsltDynamicError("XTDE0700", "Implicitly mandatory static parameter $" + name + " was not supplied");
                        }
                    }
                }

                Sequence val;
                if (staticParameters.containsKey(name)) {
                    val = staticParameters.get(name);
                } else if (elem.hasAttribute("select")) {
                    String select = elem.getAttribute("select");
                    XPathNode ast = LoaderUtils.parseXPath(select, activeXpathNs, LoaderUtils.getInScopeNamespaces(elem));
                    val = XPathEvaluator.eval(ast, dummyStore, -1, staticVars);
                } else {
                    val = Sequence.empty();
                }

                if (elem.hasAttribute("as")) {
                    SequenceType asType = LoaderUtils.parseSequenceType(elem.getAttribute("as").trim(), elem, activeXpathNs);
                    val = TypeValidator.validateAndCoerce(name, val, asType.toString(), "XTTE0570");
                }

                if (!isImported || !staticVars.containsKey(name)) {
                    staticVars.put(name, val);
                    staticVars.put("$" + name, val);
                }
            }
        }

        return true;
    }

    private boolean evaluateUseWhen(String expr, Element elem, Map<String, Sequence> staticVars, NodeStore dummyStore, String xpathDefaultNs) {
        String trimmed = expr != null ? expr.trim() : "";
        if ("true".equalsIgnoreCase(trimmed) || "1".equals(trimmed)) {
            return true;
        }
        if ("false".equalsIgnoreCase(trimmed) || "0".equals(trimmed)) {
            return false;
        }
        try {
            XPathNode ast = LoaderUtils.parseXPath(expr, xpathDefaultNs, LoaderUtils.getInScopeNamespaces(elem));
            Sequence result = XPathEvaluator.evalStatic(ast, staticVars);
            return XdmCoercion.effectiveBooleanValue(result);
        } catch (Exception e) {
            if (e instanceof XsltException xe && xe.errorCode() != null) {
                throw xe;
            }
            throw new XsltStaticError("XTSE0550", "Error evaluating use-when expression '" + expr + "': " + e.getMessage(), e);
        }
    }

    private static List<Element> collectElementsPreOrder(Element root) {
        List<Element> list = new ArrayList<>();
        collectElements(root, list);
        return list;
    }

    private static void collectElements(Element elem, List<Element> list) {
        list.add(elem);
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element child) {
                collectElements(child, list);
            }
        }
    }

    private static void attachSourceLocations(Document doc, byte[] bytes, String charContent, String systemId) {
        if (doc == null || doc.getDocumentElement() == null) return;
        try {
            javax.xml.stream.XMLInputFactory xif = javax.xml.stream.XMLInputFactory.newInstance();
            javax.xml.stream.XMLStreamReader reader;
            if (charContent != null) {
                reader = xif.createXMLStreamReader(new StringReader(charContent));
            } else if (bytes != null) {
                reader = xif.createXMLStreamReader(new ByteArrayInputStream(bytes));
            } else {
                return;
            }

            List<Element> elements = collectElementsPreOrder(doc.getDocumentElement());
            int idx = 0;
            int count = elements.size();

            while (reader.hasNext() && idx < count) {
                int event = reader.next();
                if (event == javax.xml.stream.XMLStreamConstants.START_ELEMENT) {
                    javax.xml.stream.Location loc = reader.getLocation();
                    Element elem = elements.get(idx++);
                    if (loc != null) {
                        elem.setUserData(SourceLocation.USER_DATA_KEY,
                                SourceLocation.of(systemId, loc.getLineNumber(), loc.getColumnNumber()), null);
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    public static Document parseDocumentWithLocation(InputSource source, String systemId) throws Exception {
        byte[] bytes = null;
        String charContent = null;
        if (source.getCharacterStream() != null) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            Reader r = source.getCharacterStream();
            while ((n = r.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
            charContent = sb.toString();
        } else if (source.getByteStream() != null) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            InputStream is = source.getByteStream();
            while ((n = is.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            bytes = baos.toByteArray();
        }

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        InputSource is;
        if (charContent != null) {
            is = new InputSource(new StringReader(charContent));
        } else if (bytes != null) {
            is = new InputSource(new ByteArrayInputStream(bytes));
        } else {
            is = source;
        }
        if (systemId != null) is.setSystemId(systemId);
        Document doc = builder.parse(is);

        attachSourceLocations(doc, bytes, charContent, systemId);
        return doc;
    }
}
