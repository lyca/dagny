// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.loader.SafeHttpLoader;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.transform.UnparsedTextRuntime;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Loads W3C Serialization 3.1 {@code output:serialization-parameters} XML documents
 * and resolves effective {@link OutputProperties} for {@code xsl:output} and {@code xsl:result-document}.
 */
public final class SerializationParameterParser {

    public static final String SERIALIZATION_NS = "http://www.w3.org/2010/xslt-xquery-serialization";

    public record ParsedParams(
            String method,
            String byteOrderMark,
            Set<String> cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String encoding,
            String indent,
            String mediaType,
            String omitXmlDeclaration,
            String standalone,
            String version,
            Map<String, String> characterMaps,
            String escapeUriAttributes,
            String includeContentType,
            String htmlVersion,
            String allowDuplicateNames,
            String undeclarePrefixes,
            String normalizationForm,
            String itemSeparator,
            Set<String> suppressIndentation,
            String buildTree,
            String jsonNodeOutputMethod
    ) {
        public static final ParsedParams EMPTY = new ParsedParams(
                null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null);
    }

    private SerializationParameterParser() {}

    public static ParsedParams loadParameterDocument(String href, String baseUri, NamePool namePool) {
        Controller ctrl = Controller.current();
        return loadParameterDocument(href, baseUri, namePool, ctrl != null ? ctrl.xmlSecurityPolicy() : XmlSecurityPolicy.DEFAULT);
    }

    public static ParsedParams loadParameterDocument(String href, String baseUri, NamePool namePool, XmlSecurityPolicy securityPolicy) {
        if (href == null || href.isBlank()) {
            return ParsedParams.EMPTY;
        }
        XmlSecurityPolicy policy = Objects.requireNonNullElse(securityPolicy, XmlSecurityPolicy.DEFAULT);
        try {
            URI resolved = null;
            URI hrefUri = URI.create(href.trim());
            if (hrefUri.isAbsolute()) {
                resolved = hrefUri;
            } else if (baseUri != null && !baseUri.isBlank()) {
                resolved = URI.create(baseUri).resolve(hrefUri);
            }
            FlatNodeStore store;
            Controller ctrl = Controller.current();
            XmlTreeLoader loader = new XmlTreeLoader(namePool != null ? namePool : NamePool.getDefault(), policy);
            Controller.ResourceMapping mapped = UnparsedTextRuntime.findResourceMapping(ctrl, resolved != null ? resolved : hrefUri, href);
            if (mapped != null && mapped.filePath() != null) {
                store = loader.load(mapped.filePath(), null);
            } else {
                String scheme = resolved != null ? resolved.getScheme() : null;
                String effectiveScheme = (scheme == null || scheme.isEmpty()) ? "file" : scheme;
                if (!policy.allowsExternalResource(effectiveScheme)) {
                    throw new DynamicError("SEPM0016",
                            "External serialization parameter document access with protocol '" + effectiveScheme + "' is disallowed by security policy: " + href);
                }
                if (resolved != null && "file".equalsIgnoreCase(scheme)) {
                    store = loader.load(Path.of(resolved), null);
                } else if (resolved != null && scheme == null) {
                    store = loader.load(Path.of(resolved.getPath()), null);
                } else if (resolved != null && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
                    try (var is = SafeHttpLoader.openStream(resolved, policy)) {
                        store = loader.load(is, null, resolved.toString());
                    }
                } else if (resolved != null) {
                    throw new DynamicError("SEPM0016", "Unsupported URI scheme for serialization parameter document: " + scheme);
                } else {
                    Path p = Path.of(href.trim());
                    if (!Files.exists(p)) {
                        throw new DynamicError("SEPM0016", "Serialization parameter document not found: " + href);
                    }
                    store = loader.load(p, null);
                }
            }
            return parseStore(store);
        } catch (XPathException e) {
            throw e;
        } catch (Exception e) {
            throw new DynamicError("SEPM0016", "Failed to load serialization parameter document '" + href + "': " + e.getMessage(), e);
        }
    }

    public static ParsedParams parseStore(NodeStore store) {
        int doc = store.getDocumentNode();
        int rootElem = NodeStore.NULL_NODE;
        for (int c = store.getFirstChild(doc); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                rootElem = c;
                break;
            }
        }
        if (rootElem == NodeStore.NULL_NODE || !SERIALIZATION_NS.equals(store.getUri(rootElem))
                || !"serialization-parameters".equals(store.getLocalName(rootElem))) {
            throw new DynamicError("SEPM0017", "Invalid serialization-parameters root element");
        }
        return parseElement(store, rootElem);
    }

    public static ParsedParams parseElement(NodeStore store, int rootElem) {
        String method = null, bom = null, docPub = null, docSys = null, enc = null, indent = null;
        String media = null, omit = null, standalone = null, ver = null, escUri = null, incCt = null;
        String htmlVer = null, allowDup = null, undecl = null, norm = null, itemSep = null;
        String buildTree = null, jsonNodeMethod = null;
        Set<String> cdata = null;
        Set<String> suppressIndent = null;
        Map<String, String> charMaps = null;

        for (int c = store.getFirstChild(rootElem); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (store.getNodeKind(c) != NodeKind.ELEMENT) continue;
            if (!SERIALIZATION_NS.equals(store.getUri(c))) continue;
            String local = store.getLocalName(c);
            String val = store.getAttribute(c, "value");
            switch (local) {
                case "method" -> method = val != null ? val.trim() : null;
                case "byte-order-mark" -> bom = val != null ? val.trim() : null;
                case "doctype-public" -> docPub = val != null ? val.trim() : null;
                case "doctype-system" -> docSys = val != null ? val.trim() : null;
                case "encoding" -> enc = val != null ? val.trim() : null;
                case "indent" -> indent = val != null ? val.trim() : null;
                case "media-type" -> media = val != null ? val.trim() : null;
                case "omit-xml-declaration" -> omit = val != null ? val.trim() : null;
                case "standalone" -> standalone = val != null ? val.trim() : null;
                case "version", "output-version" -> ver = val != null ? val.trim() : null;
                case "escape-uri-attributes" -> escUri = val != null ? val.trim() : null;
                case "include-content-type" -> incCt = val != null ? val.trim() : null;
                case "html-version" -> htmlVer = val != null ? val.trim() : null;
                case "allow-duplicate-names" -> allowDup = val != null ? val.trim() : null;
                case "undeclare-prefixes" -> undecl = val != null ? val.trim() : null;
                case "normalization-form" -> norm = val != null ? val.trim() : null;
                case "item-separator" -> itemSep = val;
                case "build-tree" -> buildTree = val != null ? val.trim() : null;
                case "json-node-output-method" -> jsonNodeMethod = val != null ? val.trim() : null;
                case "cdata-section-elements" -> {
                    if (val != null) {
                        cdata = new HashSet<>();
                        Map<String, String> ns = store.getInScopeNamespaces(c);
                        for (String qn : val.trim().split("\\s+")) {
                            if (!qn.isEmpty()) {
                                cdata.add(resolveQName(qn, ns));
                                if (qn.contains(":")) cdata.add(qn);
                            }
                        }
                    }
                }
                case "suppress-indentation" -> {
                    if (val != null) {
                        suppressIndent = new HashSet<>();
                        Map<String, String> ns = store.getInScopeNamespaces(c);
                        for (String qn : val.trim().split("\\s+")) {
                            if (!qn.isEmpty()) {
                                suppressIndent.add(resolveQName(qn, ns));
                                if (qn.contains(":")) suppressIndent.add(qn);
                            }
                        }
                    }
                }
                case "use-character-maps" -> {
                    if (charMaps == null) charMaps = new LinkedHashMap<>();
                    for (int cm = store.getFirstChild(c); cm != NodeStore.NULL_NODE; cm = store.getNextSibling(cm)) {
                        if (store.getNodeKind(cm) == NodeKind.ELEMENT
                                && SERIALIZATION_NS.equals(store.getUri(cm))
                                && "character-map".equals(store.getLocalName(cm))) {
                            String ch = store.getAttribute(cm, "character");
                            String ms = store.getAttribute(cm, "map-string");
                            if (ch == null || ch.codePointCount(0, ch.length()) != 1 || ms == null) {
                                throw new DynamicError("SEPM0016", "Invalid character-map entry in parameter document");
                            }
                            charMaps.put(ch, ms);
                        }
                    }
                }
                default -> {}
            }
        }
        return new ParsedParams(method, bom, cdata, docPub, docSys, enc, indent, media, omit, standalone, ver,
                charMaps, escUri, incCt, htmlVer, allowDup, undecl, norm, itemSep, suppressIndent, buildTree, jsonNodeMethod);
    }

    public static OutputProperties fromParsedParams(ParsedParams pd) {
        return applyParams(OutputProperties.DEFAULT, pd, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public static OutputProperties resolveResultDocumentProperties(
            Controller ctrl, OutputProperties baseProps, String format, Map<String, String> inScopeNs,
            String method, String indent, String omitXmlDecl, String encoding, String byteOrderMark,
            String cdataElementsStr, String doctypePublic, String doctypeSystem, String mediaType,
            String standalone, String outputVersion, String htmlVersion, String allowDuplicateNames,
            String undeclarePrefixes, String normalizationForm, String escapeUri, String includeContentType,
            String itemSeparator, String suppressIndentationStr,
            String parameterDocument, String buildTreeStr, String jsonNodeOutputMethod, String baseUri
    ) {
        ParsedParams pd = (parameterDocument != null && !parameterDocument.isBlank())
                ? loadParameterDocument(
                        parameterDocument,
                        baseUri,
                        ctrl != null ? ctrl.namePool() : NamePool.getDefault(),
                        ctrl != null ? ctrl.xmlSecurityPolicy() : XmlSecurityPolicy.DEFAULT)
                : ParsedParams.EMPTY;
        return applyParams(baseProps, pd, format, inScopeNs, method, indent, omitXmlDecl, encoding, byteOrderMark,
                cdataElementsStr, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, htmlVersion,
                allowDuplicateNames, undeclarePrefixes, normalizationForm, escapeUri, includeContentType,
                itemSeparator, suppressIndentationStr, buildTreeStr, jsonNodeOutputMethod);
    }

    private static OutputProperties applyParams(
            OutputProperties baseProps, ParsedParams pd, String format, Map<String, String> inScopeNs,
            String method, String indent, String omitXmlDecl, String encoding, String byteOrderMark,
            String cdataElementsStr, String doctypePublic, String doctypeSystem, String mediaType,
            String standalone, String outputVersion, String htmlVersion, String allowDuplicateNames,
            String undeclarePrefixes, String normalizationForm, String escapeUri, String includeContentType,
            String itemSeparator, String suppressIndentationStr,
            String buildTreeStr, String jsonNodeOutputMethod
    ) {
        if (method == null) method = pd.method();
        if (byteOrderMark == null) byteOrderMark = pd.byteOrderMark();
        if (doctypePublic == null) doctypePublic = pd.doctypePublic();
        if (doctypeSystem == null) doctypeSystem = pd.doctypeSystem();
        if (encoding == null) encoding = pd.encoding();
        if (indent == null) indent = pd.indent();
        if (mediaType == null) mediaType = pd.mediaType();
        if (omitXmlDecl == null) omitXmlDecl = pd.omitXmlDeclaration();
        if (standalone == null) standalone = pd.standalone();
        if (outputVersion == null) outputVersion = pd.version();
        if (htmlVersion == null) htmlVersion = pd.htmlVersion();
        if (allowDuplicateNames == null) allowDuplicateNames = pd.allowDuplicateNames();
        if (undeclarePrefixes == null) undeclarePrefixes = pd.undeclarePrefixes();
        if (normalizationForm == null) normalizationForm = pd.normalizationForm();
        if (escapeUri == null) escapeUri = pd.escapeUriAttributes();
        if (includeContentType == null) includeContentType = pd.includeContentType();
        if (itemSeparator == null) itemSeparator = pd.itemSeparator();
        if (buildTreeStr == null) buildTreeStr = pd.buildTree();
        if (jsonNodeOutputMethod == null) jsonNodeOutputMethod = pd.jsonNodeOutputMethod();

        Set<String> cdataElements = new HashSet<>(baseProps.cdataSectionElements());
        if (pd.cdataSectionElements() != null) cdataElements.addAll(pd.cdataSectionElements());
        if (cdataElementsStr != null && !cdataElementsStr.isBlank()) {
            for (String qn : cdataElementsStr.trim().split("\\s+")) {
                if (!qn.isEmpty()) {
                    cdataElements.add(resolveQName(qn, inScopeNs));
                    if (qn.contains(":")) cdataElements.add(qn);
                }
            }
        }

        Set<String> suppressInd = new HashSet<>(baseProps.suppressIndentation());
        if (pd.suppressIndentation() != null) suppressInd.addAll(pd.suppressIndentation());
        if (suppressIndentationStr != null && !suppressIndentationStr.isBlank()) {
            for (String qn : suppressIndentationStr.trim().split("\\s+")) {
                if (!qn.isEmpty()) {
                    suppressInd.add(resolveQName(qn, inScopeNs));
                    if (qn.contains(":")) suppressInd.add(qn);
                }
            }
        }

        Map<String, String> charMaps = new LinkedHashMap<>(baseProps.characterMaps());
        if (pd.characterMaps() != null) charMaps.putAll(pd.characterMaps());

        boolean bom = parseBool(byteOrderMark, "byte-order-mark", baseProps.byteOrderMark());
        boolean ind = parseBool(indent, "indent", baseProps.indent());
        boolean omitDefault = format != null && baseProps.omitXmlDeclaration();
        boolean omit = parseBool(omitXmlDecl, "omit-xml-declaration", omitDefault);
        boolean dup = parseBool(allowDuplicateNames, "allow-duplicate-names", baseProps.allowDuplicateNames());
        boolean undecl = parseBool(undeclarePrefixes, "undeclare-prefixes", baseProps.undeclarePrefixes());
        boolean escUri = parseBool(escapeUri, "escape-uri-attributes", baseProps.escapeUriAttributes());
        boolean incCt = parseBool(includeContentType, "include-content-type", baseProps.includeContentType());
        Boolean effBuildTree = buildTreeStr != null ? Boolean.valueOf(parseBool(buildTreeStr, "build-tree", true)) : baseProps.buildTree();

        if (doctypePublic != null && !OutputProperties.isValidPubid(doctypePublic)) {
            throw new DynamicError("SEPM0016", "Invalid doctype-public in result-document: " + doctypePublic);
        }
        if (htmlVersion != null) {
            htmlVersion = htmlVersion.trim();
            try {
                new BigDecimal(htmlVersion);
            } catch (NumberFormatException e) {
                throw new StaticError("XTSE0020", "Invalid html-version: " + htmlVersion);
            }
        } else {
            htmlVersion = baseProps.htmlVersion();
        }
        if (normalizationForm != null) {
            normalizationForm = normalizationForm.trim();
            if (!"NFC".equalsIgnoreCase(normalizationForm) && !"NFD".equalsIgnoreCase(normalizationForm)
                    && !"NFKC".equalsIgnoreCase(normalizationForm) && !"NFKD".equalsIgnoreCase(normalizationForm)
                    && !"none".equalsIgnoreCase(normalizationForm)) {
                throw new DynamicError("SESU0011", "Unsupported normalization-form: " + normalizationForm);
            }
        } else {
            normalizationForm = baseProps.normalizationForm();
        }

        String effMethod = (method != null && !method.isBlank()) ? method.trim() : baseProps.method();
        String effVersion = outputVersion != null ? outputVersion.trim() : baseProps.version();
        if (undecl && "1.0".equals(effVersion) && "xml".equalsIgnoreCase(effMethod)) {
            throw new DynamicError("SEPM0010", "undeclare-prefixes='yes' cannot be used with version='1.0'");
        }

        return new OutputProperties(
                effMethod, bom, cdataElements,
                doctypePublic != null ? doctypePublic : baseProps.doctypePublic(),
                doctypeSystem != null ? doctypeSystem : baseProps.doctypeSystem(),
                (encoding != null && !encoding.isBlank()) ? encoding.trim() : baseProps.encoding(),
                ind,
                mediaType != null ? mediaType.trim() : baseProps.mediaType(),
                omit,
                standalone != null ? normalizeStandalone(standalone.trim()) : baseProps.standalone(),
                effVersion, charMaps, escUri,
                method != null || baseProps.isMethodExplicit(),
                incCt, htmlVersion, dup, undecl, normalizationForm,
                itemSeparator != null ? itemSeparator : baseProps.itemSeparator(),
                suppressInd, effBuildTree,
                jsonNodeOutputMethod != null ? jsonNodeOutputMethod.trim() : baseProps.jsonNodeOutputMethod()
        );
    }

    private static boolean parseBool(String raw, String attrName, boolean defaultVal) {
        if (raw == null) return defaultVal;
        String v = raw.trim().toLowerCase();
        if ("yes".equals(v) || "true".equals(v) || "1".equals(v)) return true;
        if ("no".equals(v) || "false".equals(v) || "0".equals(v)) return false;
        throw new DynamicError("SEPM0016", "Invalid boolean value for " + attrName + ": " + raw);
    }

    private static String normalizeStandalone(String s) {
        if ("yes".equals(s) || "true".equals(s) || "1".equals(s)) return "yes";
        if ("no".equals(s) || "false".equals(s) || "0".equals(s)) return "no";
        if ("omit".equals(s)) return "omit";
        throw new DynamicError("SEPM0016", "Invalid standalone value: " + s);
    }

    private static String resolveQName(String qname, Map<String, String> inScopeNs) {
        if (qname == null || qname.isEmpty()) {
            throw new DynamicError("SEPM0016", "Empty QName in serialization parameter");
        }
        qname = qname.trim();
        if (qname.startsWith("Q{")) {
            int close = qname.indexOf('}');
            if (close >= 0) {
                String uri = qname.substring(2, close);
                String local = qname.substring(close + 1).trim();
                if (!TypeValidator.isValidNCName(local)) {
                    throw new DynamicError("SEPM0016", "Invalid local name in EQName: '" + local + "'");
                }
                return uri.isEmpty() ? local : "Q{" + uri + "}" + local;
            }
            throw new DynamicError("SEPM0016", "Invalid EQName: '" + qname + "'");
        }
        int colon = qname.indexOf(':');
        if (colon > 0) {
            String pfx = qname.substring(0, colon);
            String loc = qname.substring(colon + 1);
            if (!TypeValidator.isValidNCName(pfx) || !TypeValidator.isValidNCName(loc) || loc.contains(":")) {
                throw new DynamicError("SEPM0016", "Invalid QName: '" + qname + "'");
            }
            String uri = inScopeNs != null ? inScopeNs.get(pfx) : null;
            if (uri == null) {
                throw new DynamicError("SEPM0016", "Undeclared prefix '" + pfx + "' in QName '" + qname + "'");
            }
            return "Q{" + uri + "}" + loc;
        }
        if (colon == 0 || !TypeValidator.isValidNCName(qname)) {
            throw new DynamicError("SEPM0016", "Invalid NCName/QName: '" + qname + "'");
        }
        String defUri = inScopeNs != null ? inScopeNs.get("") : null;
        return (defUri != null && !defUri.isEmpty()) ? "Q{" + defUri + "}" + qname : qname;
    }
}
