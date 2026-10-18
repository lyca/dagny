package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.type.SequenceType;
import org.w3c.dom.Attr;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

import javax.xml.transform.Source;
import javax.xml.transform.URIResolver;
import javax.xml.transform.stream.StreamSource;
import java.io.File;
import java.io.FileInputStream;
import java.net.URI;
import java.net.URL;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public final class LoaderUtils {
    private LoaderUtils() {}

    // --- FlatNodeStore Navigation & Attribute Helpers ---

    public static String getAttribute(FlatNodeStore store, int elemId, String name) {
        if (store == null || elemId < 0) return null;
        for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            String qName = store.getQName(a);
            if (name.equals(qName)) {
                return store.getStringValue(a);
            }
        }
        return null;
    }

    public static String getAttribute(FlatNodeStore store, int elemId, String nsUri, String localName) {
        if (store == null || elemId < 0) return null;
        for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            String u = store.getUri(a);
            String l = store.getLocalName(a);
            if (Objects.equals(nsUri, u != null ? u : "") && Objects.equals(localName, l)) {
                return store.getStringValue(a);
            }
        }
        return null;
    }

    public static boolean hasAttribute(FlatNodeStore store, int elemId, String name) {
        if (store == null || elemId < 0) return false;
        for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            String qName = store.getQName(a);
            if (name.equals(qName)) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasAttribute(FlatNodeStore store, int elemId, String nsUri, String localName) {
        if (store == null || elemId < 0) return false;
        for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            String u = store.getUri(a);
            String l = store.getLocalName(a);
            if (Objects.equals(nsUri, u != null ? u : "") && Objects.equals(localName, l)) {
                return true;
            }
        }
        return false;
    }

    public static String lookupNamespaceUri(FlatNodeStore store, int elemId, String prefix) {
        if (store == null || elemId < 0) return null;
        if ("xml".equals(prefix)) {
            return "http://www.w3.org/XML/1998/namespace";
        }
        if ("xmlns".equals(prefix)) {
            return null;
        }
        String p = prefix != null ? prefix : "";
        int targetPCode = store.getNamePool().allocatePrefixCode(p);
        if (targetPCode == -1 && !p.isEmpty()) {
            return null;
        }
        int curr = elemId;
        int[] nsDeclCount = store.getNsDeclCount();
        int[] nsDeclStart = store.getNsDeclStart();
        int[] nsPrefixCodes = store.getNsPrefixCodes();
        int[] nsUriCodes = store.getNsUriCodes();
        NamePool pool = store.getNamePool();

        while (curr != NodeStore.NULL_NODE) {
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                int count = (nsDeclCount != null && curr < nsDeclCount.length) ? nsDeclCount[curr] : 0;
                if (count > 0) {
                    int start = nsDeclStart[curr];
                    int end = start + count;
                    for (int i = start; i < end; i++) {
                        if (nsPrefixCodes[i] == targetPCode) {
                            int uCode = nsUriCodes[i];
                            if (uCode == NamePool.URI_NONE) {
                                return null;
                            }
                            String uri = pool.getUriByCode(uCode);
                            return (uri != null && !uri.isEmpty()) ? uri : null;
                        }
                    }
                }
            }
            curr = store.getParent(curr);
        }
        return null;
    }

    public static void validateAllowedAttributes(FlatNodeStore store, int elemId, Set<String> allowedAttrs, String currentVersion) {
        if (store == null || elemId < 0) return;
        String elemName = store.getQName(elemId);
        for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            String name = store.getQName(a);
            if (name == null) continue;
            if (name.startsWith("xmlns") || "xmlns".equals(name)) {
                continue;
            }
            if (name.startsWith("xml:")) {
                continue;
            }
            String uri = store.getUri(a);
            String local = store.getLocalName(a) != null ? store.getLocalName(a) : name;
            if (XSLT_NS.equals(uri) || name.startsWith("xsl:")) {
                throw new XsltStaticError("XTSE0090", "Attribute '" + name + "' in XSLT namespace is not allowed on element <" + elemName + ">");
            }
            if (uri == null || uri.isEmpty()) {
                if (!allowedAttrs.contains(local) && !STANDARD_ATTRIBUTES.contains(local)) {
                    if (!isForwardsCompatible(store, elemId, currentVersion)) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + local + "' is not permitted on element <" + elemName + ">");
                    }
                }
            }
        }
    }

    public static boolean isForwardsCompatible(FlatNodeStore store, int elemId, String currentVersion) {
        String ver = (store != null && elemId >= 0) ? extractVersion(store, elemId) : null;
        if (ver == null) {
            ver = currentVersion != null ? currentVersion : "3.0";
        }
        try {
            return Double.parseDouble(ver) > 3.0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public static String extractVersion(FlatNodeStore store, int elemId) {
        if (store == null || elemId < 0) return null;
        int curr = elemId;
        while (curr != NodeStore.NULL_NODE && store.getNodeKind(curr) == NodeKind.ELEMENT) {
            String elemUri = store.getUri(curr);
            if (XSLT_NS.equals(elemUri)) {
                String v = getAttribute(store, curr, "version");
                if (v != null) return v.trim();
            }
            String v = getAttribute(store, curr, XSLT_NS, "version");
            if (v != null) return v.trim();
            v = getAttribute(store, curr, "xsl:version");
            if (v != null) return v.trim();
            v = getAttribute(store, curr, "version");
            if (v != null) return v.trim();

            curr = store.getParent(curr);
        }
        return null;
    }

    public static String extractXpathDefaultNamespace(FlatNodeStore store, int elemId) {
        if (store == null || elemId < 0) return null;
        boolean isXslt = XSLT_NS.equals(store.getUri(elemId));
        if (isXslt) {
            String v = getAttribute(store, elemId, "xpath-default-namespace");
            if (v != null) return v.trim();
        } else {
            String v = getAttribute(store, elemId, XSLT_NS, "xpath-default-namespace");
            if (v != null) return v.trim();
            v = getAttribute(store, elemId, "xsl:xpath-default-namespace");
            if (v != null) return v.trim();
            v = getAttribute(store, elemId, "xpath-default-namespace");
            if (v != null) return v.trim();
        }
        return null;
    }

    public static String extractExpandText(FlatNodeStore store, int elemId) {
        if (store == null || elemId < 0) return null;
        boolean isXslt = XSLT_NS.equals(store.getUri(elemId));
        if (isXslt) {
            String v = getAttribute(store, elemId, "expand-text");
            if (v != null) return v.trim();
        }
        String v = getAttribute(store, elemId, XSLT_NS, "expand-text");
        if (v != null) return v.trim();
        v = getAttribute(store, elemId, "xsl:expand-text");
        if (v != null) return v.trim();
        return null;
    }

    public static boolean getInScopeExpandText(FlatNodeStore store, int elemId) {
        int curr = elemId;
        while (curr != NodeStore.NULL_NODE && curr >= 0) {
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                String exp = extractExpandText(store, curr);
                if (exp != null) {
                    return parseExpandTextValue(exp);
                }
            }
            curr = store.getParent(curr);
        }
        return false;
    }

    public static String resolveModeQName(FlatNodeStore store, int elemId, String mode, String currentDefaultMode) {
        if (mode == null || mode.isEmpty()) return mode;
        mode = mode.trim();
        if ("#unnamed".equals(mode)) return "#unnamed";
        if ("#default".equals(mode)) {
            return currentDefaultMode != null ? currentDefaultMode : "#default";
        }
        if ("#all".equals(mode) || "#current".equals(mode)) return mode;
        return resolveQName(store, elemId, mode);
    }

    public static String resolveQName(FlatNodeStore store, int elemId, String qname) {
        if (qname == null || qname.isEmpty()) return qname;
        qname = qname.trim();
        if (qname.startsWith("Q{")) {
            int close = qname.indexOf('}');
            if (close >= 0) {
                String uri = qname.substring(2, close);
                String local = qname.substring(close + 1).trim();
                if (!isValidNCName(local)) {
                    throw new XsltStaticError("XTSE0020", "Invalid local name in EQName: '" + local + "'");
                }
                if (uri.isEmpty()) {
                    return local;
                }
                return "Q{" + uri + "}" + local;
            }
            return qname;
        }
        int colon = qname.indexOf(':');
        if (colon > 0) {
            String prefix = qname.substring(0, colon);
            String local = qname.substring(colon + 1);
            if (!isValidNCName(prefix) || !isValidNCName(local) || local.contains(":")) {
                throw new XsltStaticError("XTSE0020", "Invalid QName: '" + qname + "'");
            }
            String uri = (store != null && elemId >= 0) ? lookupNamespaceUri(store, elemId, prefix) : null;
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            } else {
                throw new XsltStaticError("XTSE0280", "Undeclared prefix '" + prefix + "' in QName '" + qname + "'");
            }
        }
        if (colon == 0 || !isValidNCName(qname)) {
            throw new XsltStaticError("XTSE0020", "Invalid NCName/QName: '" + qname + "'");
        }
        return qname;
    }

    public static Set<String> parseExtensionPrefixes(FlatNodeStore store, int elemId, Set<String> current) {
        if (store == null || elemId < 0) return current;
        String extPrefixes = getAttribute(store, elemId, "extension-element-prefixes");
        if (extPrefixes == null) {
            extPrefixes = getAttribute(store, elemId, XSLT_NS, "extension-element-prefixes");
        }
        if (extPrefixes == null) {
            extPrefixes = getAttribute(store, elemId, "xsl:extension-element-prefixes");
        }

        if (extPrefixes == null || extPrefixes.isBlank()) {
            return current;
        }

        Set<String> next = new HashSet<>(current);
        String[] prefixes = extPrefixes.trim().split("\s+");
        for (String prefix : prefixes) {
            String uri;
            if ("#default".equals(prefix)) {
                uri = lookupNamespaceUri(store, elemId, "");
            } else {
                uri = lookupNamespaceUri(store, elemId, prefix);
            }
            if (uri == null) {
                throw new XsltStaticError("XTSE0020", "Undeclared prefix in extension-element-prefixes: " + prefix);
            }
            if (RESERVED_EXTENSION_NAMESPACES.contains(uri)) {
                throw new XsltStaticError("XTSE0800", "Reserved namespace cannot be used as an extension namespace: " + uri);
            }
            next.add(uri);
        }
        return Collections.unmodifiableSet(next);
    }

    public static Map<String, String> getInScopeNamespaces(FlatNodeStore store, int elemId) {
        return (store != null && elemId >= 0) ? store.getInScopeNamespaces(elemId) : Map.of();
    }

    public static Map<String, String> getLocalDeclaredNamespaces(FlatNodeStore store, int elemId) {
        if (store == null || elemId < 0) return Map.of();
        int count = store.getNsDeclCount(elemId);
        if (count <= 0) return Map.of();
        int start = store.getNsDeclStart(elemId);
        int[] prefixCodes = store.getNsPrefixCodes();
        int[] uriCodes = store.getNsUriCodes();
        NamePool pool = store.getNamePool();
        Map<String, String> map = new HashMap<>();
        for (int i = start; i < start + count; i++) {
            String prefix = pool.getPrefixByCode(prefixCodes[i]);
            String uri = pool.getUriByCode(uriCodes[i]);
            map.put(prefix != null ? prefix : "", uri != null ? uri : "");
        }
        return map;
    }

    public static String getInScopeDefaultCollation(FlatNodeStore store, int elemId) {
        int curr = elemId;
        while (curr != NodeStore.NULL_NODE && curr >= 0) {
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                boolean isXslt = XSLT_NS.equals(store.getUri(curr));
                if (isXslt) {
                    String val = getAttribute(store, curr, "default-collation");
                    if (val != null) {
                        val = val.trim();
                        if (!val.isEmpty()) return validateCollationList(val);
                    }
                }
                String val = getAttribute(store, curr, XSLT_NS, "default-collation");
                if (val == null) {
                    val = getAttribute(store, curr, "xsl:default-collation");
                }
                if (val == null) {
                    val = getAttribute(store, curr, "default-collation");
                }
                if (val != null) {
                    val = val.trim();
                    if (!val.isEmpty()) return validateCollationList(val);
                }
            }
            curr = store.getParent(curr);
        }
        return de.lyca.dagny.runtime.collation.CollationRegistry.CODEPOINT_URI;
    }

    public static boolean isPreserveSpace(FlatNodeStore store, int nodeId) {
        int curr = nodeId;
        while (curr != NodeStore.NULL_NODE && curr >= 0) {
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                String space = getAttribute(store, curr, "xml:space");
                if (space == null) {
                    space = getAttribute(store, curr, "http://www.w3.org/XML/1998/namespace", "space");
                }
                if (space != null) {
                    return "preserve".equals(space.trim());
                }
            }
            curr = store.getParent(curr);
        }
        return false;
    }

    public static SequenceType parseSequenceType(String asStr, FlatNodeStore store, int elemId, String defaultNs) {
        if (asStr == null || asStr.isBlank()) {
            return null;
        }
        java.util.function.Function<String, String> resolver = prefix -> {
            if (prefix == null || prefix.isEmpty()) {
                return defaultNs;
            }
            return (store != null && elemId >= 0) ? lookupNamespaceUri(store, elemId, prefix) : null;
        };
        return SequenceTypeParser.parse(asStr, resolver);
    }

    public static String resolvePrefixForNameTest(FlatNodeStore store, int elemId, String prefix) {
        if ("#default".equals(prefix)) {
            return null;
        }
        String uri = (store != null && elemId >= 0) ? lookupNamespaceUri(store, elemId, prefix) : null;
        if (uri == null) {
            throw new XsltStaticError("XTSE0280", "Undeclared prefix in strip-space/preserve-space: " + prefix);
        }
        return uri;
    }


    // imports

    public static Sequence inferStaticSequence(XPathNode node) {
        return de.lyca.dagny.compiler.xpath.analyzer.ConstantFolder.evaluateConstant(node);
    }

    public static final java.util.concurrent.atomic.AtomicInteger INSTRUCTION_ID_COUNTER = new java.util.concurrent.atomic.AtomicInteger();
    public static final java.util.concurrent.atomic.AtomicInteger TEMPLATE_DECL_COUNTER = new java.util.concurrent.atomic.AtomicInteger();
    public static final String XSLT_NS = "http://www.w3.org/1999/XSL/Transform";

    public static final Set<String> ALLOWED_PACKAGE_ATTRS = Set.of(
            "id", "name", "package-version", "version", "input-type-annotations",
            "declared-modes", "default-mode", "default-validation", "default-collation",
            "extension-element-prefixes", "exclude-result-prefixes", "expand-text",
            "use-when", "xpath-default-namespace"
    );

    public static final Set<String> STANDARD_ATTRIBUTES = Set.of(
            "default-collation", "default-mode", "default-validation",
            "exclude-result-prefixes", "expand-text", "extension-element-prefixes",
            "use-when", "version", "xpath-default-namespace"
    );

    public static final Set<String> RESERVED_EXTENSION_NAMESPACES = Set.of(
            XSLT_NS,
            "http://www.w3.org/2001/XMLSchema",
            "http://www.w3.org/2005/xpath-functions",
            "http://www.w3.org/2005/xpath-functions/math",
            "http://www.w3.org/2005/xpath-functions/map",
            "http://www.w3.org/2005/xpath-functions/array",
            "http://www.w3.org/XML/1998/namespace"
    );

    public static final Set<String> KNOWN_TOP_LEVEL_DECLARATIONS = Set.of(
            "import", "include", "use-package", "template", "variable", "param",
            "function", "mode", "attribute-set", "key", "output", "character-map",
            "strip-space", "preserve-space", "accumulator", "decimal-format",
            "import-schema", "expose"
    );

    public static final Set<String> VALID_ON_NO_MATCH = Set.of(
            "shallow-copy", "deep-copy", "text-only-copy", "shallow-skip", "deep-skip", "fail"
    );

    public static final Set<String> VALID_ON_MULTIPLE_MATCH = Set.of(
            "error", "fail", "use-last"
    );

    public static final Set<String> VALID_VISIBILITY = Set.of(
            "public", "private", "final", "abstract"
    );

    public static void validateAllowedAttributes(Element elem, Set<String> allowedAttrs, String currentVersion) {
        NamedNodeMap attrs = elem.getAttributes();
        if (attrs == null) return;
        for (int i = 0; i < attrs.getLength(); i++) {
            Attr attr = (Attr) attrs.item(i);
            String name = attr.getName();
            if (name.startsWith("xmlns") || "xmlns".equals(name)) {
                continue;
            }
            if (name.startsWith("xml:")) {
                continue;
            }
            String uri = attr.getNamespaceURI();
            String local = attr.getLocalName() != null ? attr.getLocalName() : name;
            if (XSLT_NS.equals(uri) || name.startsWith("xsl:")) {
                throw new XsltStaticError("XTSE0090", "Attribute '" + name + "' in XSLT namespace is not allowed on element <" + elem.getNodeName() + ">");
            }
            if (uri == null || uri.isEmpty()) {
                if (!allowedAttrs.contains(local) && !STANDARD_ATTRIBUTES.contains(local)) {
                    if (!isForwardsCompatible(elem, currentVersion)) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + local + "' is not permitted on element <" + elem.getNodeName() + ">");
                    }
                }
            }
        }
    }

    public static boolean isForwardsCompatible(Element elem, String currentVersion) {
        String ver = elem != null ? extractVersion(elem) : null;
        if (ver == null) {
            ver = currentVersion != null ? currentVersion : "3.0";
        }
        try {
            return Double.parseDouble(ver) > 3.0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public static String extractVersion(Element elem) {
        Node curr = elem;
        while (curr != null && curr.getNodeType() == Node.ELEMENT_NODE) {
            Element el = (Element) curr;
            if (XSLT_NS.equals(el.getNamespaceURI())) {
                if (el.hasAttribute("version")) {
                    return el.getAttribute("version").trim();
                }
            }
            if (el.hasAttributeNS(XSLT_NS, "version")) {
                return el.getAttributeNS(XSLT_NS, "version").trim();
            } else if (el.hasAttribute("xsl:version")) {
                return el.getAttribute("xsl:version").trim();
            } else if (el.hasAttribute("version")) {
                return el.getAttribute("version").trim();
            }
            curr = curr.getParentNode();
        }
        return null;
    }

    public static String extractXpathDefaultNamespace(Element elem) {
        if (elem == null) return null;
        boolean isXslt = XSLT_NS.equals(elem.getNamespaceURI());
        if (isXslt) {
            if (elem.hasAttribute("xpath-default-namespace")) {
                return elem.getAttribute("xpath-default-namespace").trim();
            }
        } else {
            if (elem.hasAttributeNS(XSLT_NS, "xpath-default-namespace")) {
                return elem.getAttributeNS(XSLT_NS, "xpath-default-namespace").trim();
            } else if (elem.hasAttribute("xsl:xpath-default-namespace")) {
                return elem.getAttribute("xsl:xpath-default-namespace").trim();
            } else if (elem.hasAttribute("xpath-default-namespace")) {
                return elem.getAttribute("xpath-default-namespace").trim();
            }
        }
        return null;
    }

    public static String extractExpandText(Element elem) {
        if (elem == null) return null;
        boolean isXslt = XSLT_NS.equals(elem.getNamespaceURI());
        if (isXslt) {
            if (elem.hasAttribute("expand-text")) {
                return elem.getAttribute("expand-text").trim();
            }
        }
        if (elem.hasAttributeNS(XSLT_NS, "expand-text")) {
            return elem.getAttributeNS(XSLT_NS, "expand-text").trim();
        }
        if (elem.hasAttribute("xsl:expand-text")) {
            return elem.getAttribute("xsl:expand-text").trim();
        }
        return null;
    }

    public static boolean getInScopeExpandText(Element elem) {
        Node curr = elem;
        while (curr != null) {
            if (curr instanceof Element el) {
                String exp = extractExpandText(el);
                if (exp != null) {
                    return parseExpandTextValue(exp);
                }
            }
            curr = curr.getParentNode();
        }
        return false;
    }

    public static boolean parseExpandTextValue(String val) {
        if ("yes".equals(val) || "true".equals(val) || "1".equals(val)) {
            return true;
        } else if ("no".equals(val) || "false".equals(val) || "0".equals(val)) {
            return false;
        } else {
            throw new XsltStaticError("XTSE0020", "Invalid value for [xsl:]expand-text: " + val);
        }
    }

    public static String resolveModeQName(Element elem, String mode, String currentDefaultMode) {
        if (mode == null || mode.isEmpty()) return mode;
        mode = mode.trim();
        if ("#unnamed".equals(mode)) return "#unnamed";
        if ("#default".equals(mode)) {
            return currentDefaultMode != null ? currentDefaultMode : "#default";
        }
        if ("#all".equals(mode) || "#current".equals(mode)) return mode;
        return resolveQName(elem, mode);
    }

    public static String resolveQName(Element elem, String qname) {
        if (qname == null || qname.isEmpty()) return qname;
        qname = qname.trim();
        if (qname.startsWith("Q{")) {
            int close = qname.indexOf('}');
            if (close >= 0) {
                String uri = qname.substring(2, close);
                String local = qname.substring(close + 1).trim();
                if (!isValidNCName(local)) {
                    throw new XsltStaticError("XTSE0020", "Invalid local name in EQName: '" + local + "'");
                }
                if (uri.isEmpty()) {
                    return local;
                }
                return "Q{" + uri + "}" + local;
            }
            return qname;
        }
        int colon = qname.indexOf(':');
        if (colon > 0) {
            String prefix = qname.substring(0, colon);
            String local = qname.substring(colon + 1);
            if (!isValidNCName(prefix) || !isValidNCName(local) || local.contains(":")) {
                throw new XsltStaticError("XTSE0020", "Invalid QName: '" + qname + "'");
            }
            String uri = elem != null ? elem.lookupNamespaceURI(prefix) : null;
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            } else {
                throw new XsltStaticError("XTSE0280", "Undeclared prefix '" + prefix + "' in QName '" + qname + "'");
            }
        }
        if (colon == 0 || !isValidNCName(qname)) {
            throw new XsltStaticError("XTSE0020", "Invalid NCName/QName: '" + qname + "'");
        }
        return qname;
    }

    public static List<String> splitUnionPatterns(String match) {
        List<String> result = new ArrayList<>();
        int bracketDepth = 0;
        int parenDepth = 0;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        int start = 0;

        for (int i = 0; i < match.length(); i++) {
            char c = match.charAt(i);
            if (c == '\'' && !inDoubleQuote) inSingleQuote = !inSingleQuote;
            else if (c == '"' && !inSingleQuote) inDoubleQuote = !inDoubleQuote;
            else if (!inSingleQuote && !inDoubleQuote) {
                if (c == '[') bracketDepth++;
                else if (c == ']') bracketDepth--;
                else if (c == '(') parenDepth++;
                else if (c == ')') parenDepth--;
                else if (c == '|' && bracketDepth == 0 && parenDepth == 0) {
                    result.add(match.substring(start, i).trim());
                    start = i + 1;
                }
            }
        }
        result.add(match.substring(start).trim());
        return result;
    }

    public static boolean isValidQName(String name) {
        if (name == null || name.isEmpty()) return false;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close < 2) return false;
            String local = name.substring(close + 1);
            return isValidNCName(local);
        }
        String[] parts = name.split(":", -1);
        if (parts.length > 2) return false;
        for (String part : parts) {
            if (part.isEmpty() || !isValidNCName(part)) return false;
        }
        return true;
    }

    public static boolean isValidURI(String s) {
        try {
            new java.net.URI(s);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isValidNCName(String s) {
        if (s.isEmpty() || (!Character.isLetter(s.charAt(0)) && s.charAt(0) != '_')) return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '-' && c != '_') return false;
        }
        return true;
    }

    public static boolean isBooleanLiteral(String val) {
        return "yes".equals(val) || "no".equals(val) || "true".equals(val) || "false".equals(val) || "1".equals(val) || "0".equals(val);
    }

    public static String extractLocalName(String name) {
        if (name == null) return null;
        if (name.contains("}")) {
            return name.substring(name.indexOf('}') + 1);
        }
        if (name.contains(":")) {
            return name.substring(name.indexOf(':') + 1);
        }
        return name;
    }

    public static Set<String> parseExtensionPrefixes(Element elem, Set<String> current) {
        String extPrefixes = null;
        if (elem.hasAttribute("extension-element-prefixes")) {
            extPrefixes = elem.getAttribute("extension-element-prefixes");
        } else if (elem.hasAttributeNS(XSLT_NS, "extension-element-prefixes")) {
            extPrefixes = elem.getAttributeNS(XSLT_NS, "extension-element-prefixes");
        } else if (elem.hasAttribute("xsl:extension-element-prefixes")) {
            extPrefixes = elem.getAttribute("xsl:extension-element-prefixes");
        }

        if (extPrefixes == null || extPrefixes.isBlank()) {
            return current;
        }

        Set<String> next = new HashSet<>(current);
        String[] prefixes = extPrefixes.trim().split("\\s+");
        for (String prefix : prefixes) {
            String uri;
            if ("#default".equals(prefix)) {
                uri = elem.lookupNamespaceURI(null);
            } else {
                uri = elem.lookupNamespaceURI(prefix);
            }
            if (uri == null) {
                throw new XsltStaticError("XTSE0020", "Undeclared prefix in extension-element-prefixes: " + prefix);
            }
            if (RESERVED_EXTENSION_NAMESPACES.contains(uri)) {
                throw new XsltStaticError("XTSE0800", "Reserved namespace cannot be used as an extension namespace: " + uri);
            }
            next.add(uri);
        }
        return Collections.unmodifiableSet(next);
    }

    public static Map<String, String> getInScopeNamespaces(Element elem) {
        if (elem instanceof StylesheetElement se) {
            return se.store().getInScopeNamespaces(se.nodeId());
        }
        Map<String, String> ns = new HashMap<>();
        Node current = elem;
        while (current != null) {
            if (current instanceof Element el) {
                NamedNodeMap attrs = el.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    Node attr = attrs.item(i);
                    String name = attr.getNodeName();
                    if (name.startsWith("xmlns:")) {
                        String prefix = name.substring(6);
                        ns.putIfAbsent(prefix, attr.getNodeValue());
                    } else if ("xmlns".equals(name)) {
                        ns.putIfAbsent("", attr.getNodeValue());
                    }
                }
            }
            current = current.getParentNode();
        }
        return ns;
    }

    public static Map<String, String> collectInScopeNamespaces(Element elem) {
        if (elem instanceof StylesheetElement se) {
            return se.store().getInScopeNamespaces(se.nodeId());
        }
        Map<String, String> map = new HashMap<>();
        Node curr = elem;
        while (curr instanceof Element el) {
            NamedNodeMap attrs = el.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Node a = attrs.item(i);
                if ("xmlns".equals(a.getNodeName())) {
                    map.putIfAbsent("", a.getNodeValue());
                } else if (a.getNodeName().startsWith("xmlns:")) {
                    map.putIfAbsent(a.getNodeName().substring(6), a.getNodeValue());
                }
            }
            curr = curr.getParentNode();
        }
        return map;
    }

    public static Map<String, String> getLocalDeclaredNamespaces(Element elem) {
        if (elem instanceof StylesheetElement se) {
            return getLocalDeclaredNamespaces(se.store(), se.nodeId());
        }
        Map<String, String> ns = new HashMap<>();
        NamedNodeMap attrs = elem.getAttributes();
        if (attrs == null) return ns;
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String name = attr.getNodeName();
            if (name.startsWith("xmlns:")) {
                ns.put(name.substring(6), attr.getNodeValue());
            } else if ("xmlns".equals(name)) {
                ns.put("", attr.getNodeValue());
            }
        }
        return ns;
    }

    public static InputSource resolveSource(String href, String baseUri, URIResolver uriResolver) throws Exception {
        if (uriResolver != null) {
            Source source = uriResolver.resolve(href, baseUri);
            if (source != null) {
                if (source instanceof StreamSource ss) {
                    if (ss.getReader() != null) {
                        InputSource is = new InputSource(ss.getReader());
                        is.setSystemId(ss.getSystemId() != null ? ss.getSystemId() : href);
                        return is;
                    }
                    if (ss.getInputStream() != null) {
                        InputSource is = new InputSource(ss.getInputStream());
                        is.setSystemId(ss.getSystemId() != null ? ss.getSystemId() : href);
                        return is;
                    }
                }
                if (source.getSystemId() != null) {
                    href = source.getSystemId();
                }
            }
        }

        if (baseUri != null && !baseUri.isEmpty()) {
            try {
                URI base = new URI(baseUri);
                URI resolved = base.resolve(href);
                if ("file".equals(resolved.getScheme())) {
                    File file = new File(resolved);
                    if (file.exists()) {
                        InputSource is = new InputSource(new FileInputStream(file));
                        is.setSystemId(resolved.toString());
                        return is;
                    }
                }
                URL url = resolved.toURL();
                InputSource is = new InputSource(url.openStream());
                is.setSystemId(url.toString());
                return is;
            } catch (Exception ignored) {}
        }

        File file = new File(href);
        if (file.exists()) {
            InputSource is = new InputSource(new FileInputStream(file));
            is.setSystemId(file.toURI().toString());
            return is;
        }

        try {
            URL url = new URL(href);
            InputSource is = new InputSource(url.openStream());
            is.setSystemId(url.toString());
            return is;
        } catch (Exception e) {
            throw new XsltStaticError("XTSE0165", "Cannot resolve stylesheet module: " + href + (baseUri != null ? " (baseUri: " + baseUri + ")" : ""), e);
        }
    }

    public static boolean isPreserveSpace(Node node) {
        Node curr = node;
        while (curr != null) {
            if (curr instanceof Element el) {
                if (el.hasAttribute("xml:space")) {
                    return "preserve".equals(el.getAttribute("xml:space"));
                }
            }
            curr = curr.getParentNode();
        }
        return false;
    }

    public static boolean parseDisableOutputEscaping(String val) {
        if ("yes".equals(val) || "true".equals(val) || "1".equals(val)) {
            return true;
        } else if ("no".equals(val) || "false".equals(val) || "0".equals(val)) {
            return false;
        } else {
            throw new XsltStaticError("XTSE0020", "Invalid value for disable-output-escaping: " + val);
        }
    }

    public static boolean parseBooleanAttribute(String val, String attrName) {
        if (val == null) return false;
        String trimmed = val.trim();
        if ("yes".equals(trimmed) || "true".equals(trimmed) || "1".equals(trimmed)) {
            return true;
        } else if ("no".equals(trimmed) || "false".equals(trimmed) || "0".equals(trimmed)) {
            return false;
        } else {
            throw new XsltStaticError("XTSE0020", "Invalid boolean value for " + attrName + ": '" + val + "'");
        }
    }

    public static void validateValidationAttribute(String rawVal, String elemName) {
        if (rawVal == null) return;
        String val = rawVal.trim();
        if ("strict".equals(val)) {
            throw new XsltStaticError("XTSE1660", "Schema-aware validation='" + val + "' on " + elemName + " is not supported");
        } else if (!"preserve".equals(val) && !"strip".equals(val) && !"lax".equals(val)) {
            throw new XsltStaticError("XTSE0020", "Invalid value for validation attribute on " + elemName + ": '" + rawVal + "'");
        }
    }

    public static XPathNode parseXPath(String expr, String defaultNs, Map<String, String> namespaces) {
        if (expr == null || expr.trim().isEmpty()) return null;
        return XPathParser.parse(expr, defaultNs, namespaces);
    }

    public static SequenceType parseSequenceType(String asStr, Element elem, String defaultNs) {
        if (asStr == null || asStr.isBlank()) {
            return null;
        }
        java.util.function.Function<String, String> resolver = prefix -> {
            if (prefix == null || prefix.isEmpty()) {
                return defaultNs;
            }
            return elem != null ? elem.lookupNamespaceURI(prefix) : null;
        };
        return SequenceTypeParser.parse(asStr, resolver);
    }

    public static boolean isAbsentExpression(String expr) {
        if (expr == null || expr.isEmpty()) return true;
        int len = expr.length();
        int commentDepth = 0;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        for (int i = 0; i < len; i++) {
            char ch = expr.charAt(i);
            char next = (i + 1 < len) ? expr.charAt(i + 1) : '\0';

            if (commentDepth > 0) {
                if (ch == '(' && next == ':') {
                    commentDepth++;
                    i++;
                } else if (ch == ':' && next == ')') {
                    commentDepth--;
                    i++;
                }
                continue;
            }

            if (inSingleQuote) {
                if (ch == '\'') {
                    if (next == '\'') i++;
                    else inSingleQuote = false;
                }
                return false;
            } else if (inDoubleQuote) {
                if (ch == '"') {
                    if (next == '"') i++;
                    else inDoubleQuote = false;
                }
                return false;
            } else if (ch == '\'') {
                inSingleQuote = true;
                return false;
            } else if (ch == '"') {
                inDoubleQuote = true;
                return false;
            } else if (ch == '(' && next == ':') {
                commentDepth++;
                i++;
            } else if (!Character.isWhitespace(ch)) {
                return false;
            }
        }
        return true;
    }

    public static void stripCommentsAndPIs(Node node) {
        Node child = node.getFirstChild();
        while (child != null) {
            Node next = child.getNextSibling();
            short type = child.getNodeType();
            if (type == Node.COMMENT_NODE || type == Node.PROCESSING_INSTRUCTION_NODE) {
                node.removeChild(child);
            } else if (type == Node.ELEMENT_NODE) {
                stripCommentsAndPIs(child);
            }
            child = next;
        }
    }

    public static String getInScopeDefaultCollation(Element elem) {
        Node curr = elem;
        while (curr != null) {
            if (curr instanceof Element el) {
                if (XSLT_NS.equals(el.getNamespaceURI()) && el.hasAttribute("default-collation")) {
                    String val = el.getAttribute("default-collation").trim();
                    if (!val.isEmpty()) return validateCollationList(val);
                } else if (el.hasAttributeNS(XSLT_NS, "default-collation")) {
                    String val = el.getAttributeNS(XSLT_NS, "default-collation").trim();
                    if (!val.isEmpty()) return validateCollationList(val);
                } else if (el.hasAttribute("xsl:default-collation")) {
                    String val = el.getAttribute("xsl:default-collation").trim();
                    if (!val.isEmpty()) return validateCollationList(val);
                } else if (el.hasAttribute("default-collation")) {
                    String val = el.getAttribute("default-collation").trim();
                    if (!val.isEmpty()) return validateCollationList(val);
                }
            }
            curr = curr.getParentNode();
        }
        return de.lyca.dagny.runtime.collation.CollationRegistry.CODEPOINT_URI;
    }

    private static String validateCollationList(String collationList) {
        String[] tokens = collationList.split("\\s+");
        for (String tok : tokens) {
            if (!isValidURI(tok)) {
                throw new XsltStaticError("XTSE0020", "Invalid URI in default-collation: " + tok);
            }
        }
        return de.lyca.dagny.runtime.collation.CollationRegistry.resolveFirstRecognized(collationList);
    }

    public static List<String> parseUseAttributeSets(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return List.of();
        }
        return Arrays.stream(raw.trim().split("\\s+")).filter(str -> !str.isEmpty()).toList();
    }

    public static String normalizeOutputBoolean(String val, String attrName) {
        if (val == null) return null;
        String trimmed = val.trim();
        if ("yes".equals(trimmed) || "true".equals(trimmed) || "1".equals(trimmed)) {
            return "yes";
        }
        if ("no".equals(trimmed) || "false".equals(trimmed) || "0".equals(trimmed)) {
            return "no";
        }
        throw new XsltStaticError("XTSE0020", "Invalid " + attrName + " value: " + val);
    }

    public static String normalizeOutputStandalone(String val) {
        if (val == null) return null;
        String trimmed = val.trim();
        if ("omit".equals(trimmed)) return "omit";
        if ("yes".equals(trimmed) || "true".equals(trimmed) || "1".equals(trimmed)) {
            return "yes";
        }
        if ("no".equals(trimmed) || "false".equals(trimmed) || "0".equals(trimmed)) {
            return "no";
        }
        throw new XsltStaticError("XTSE0020", "Invalid standalone value: " + val);
    }

    public static void validateStaticSequenceType(String name, SequenceType asType, String select, XPathNode selectAst, List<XsltInstruction> body, boolean isParam) {
        if (asType == null) {
            return;
        }

        if (select == null && (body == null || body.isEmpty())) {
            if (!isParam && !asType.allowsEmpty()) {
                throw new XsltTypeError("XTTE0570",
                        "Default value () of variable $" + name + " does not match declared type " + asType);
            }
            return;
        }

        if (selectAst != null) {
            Sequence staticVal = inferStaticSequence(selectAst);
            if (staticVal != null) {
                if (staticVal.isEmpty()) {
                    if (asType.allowsEmpty()) {
                        return;
                    }
                    String errCode = isParam ? "XTTE0590" : "XTTE0570";
                    throw new XsltTypeError(errCode,
                            "Static value () of " + (isParam ? "param $" : "variable $") + name + " does not match declared type " + asType);
                }
                if (!asType.matches(staticVal)) {
                    String errCode = isParam ? "XTTE0590" : "XTTE0570";
                    try {
                        TypeValidator.validateAndCoerce(name, staticVal, asType.toString(), errCode);
                    } catch (Exception e) {
                        throw new XsltTypeError(errCode,
                                "Static value (" + staticVal + ") of $" + name + " does not match declared type " + asType);
                    }
                }
            }
        }
    }

    public static final Set<String> ALLOWED_RESULT_DOC_ATTRS = Set.of(
            "href", "format", "validation", "type", "method", "byte-order-mark",
            "cdata-section-elements", "doctype-public", "doctype-system", "encoding",
            "escape-uri-attributes", "html-version", "include-content-type", "indent",
            "item-separator", "media-type", "normalization-form", "omit-xml-declaration",
            "standalone", "suppress-indentation", "undeclare-prefixes", "use-character-maps",
            "output-version", "build-tree", "json-node-output-method", "allow-duplicate-names", "parameter-document",
            // Standard XSLT attributes
            "default-collation", "default-mode", "default-validation", "error-code",
            "exclude-result-prefixes", "expand-text", "extension-element-prefixes",
            "use-when", "version", "xpath-default-namespace"
    );

    public static String resolvePrefixForNameTest(Element elem, String prefix) {
        if ("#default".equals(prefix)) {
            return null;
        }
        String uri = elem.lookupNamespaceURI(prefix);
        if (uri == null) {
            throw new XsltStaticError("XTSE0280", "Undeclared prefix in strip-space/preserve-space: " + prefix);
        }
        return uri;
    }

    public static boolean containsUnquotedBrace(String s) {
        if (s == null) return false;
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (!inSingle && !inDouble && (c == '{' || c == '}')) return true;
        }
        return false;
    }

    public static String evaluateStaticAvt(String avtPattern, Map<String, Sequence> staticVars, NodeStore dummyStore, String defaultNamespace) {
        if (avtPattern == null || !avtPattern.contains("{")) {
            return avtPattern != null ? avtPattern : "";
        }
        AttributeValueTemplate avt = AttributeValueTemplate.parse(avtPattern, defaultNamespace);
        StringBuilder sb = new StringBuilder();
        for (var part : avt.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                sb.append(lit.text());
            } else if (part instanceof AttributeValueTemplate.ExpressionPart exp) {
                if (exp.ast() == null || exp.expr().isEmpty()) {
                    continue;
                }
                try {
                    Sequence res = XPathEvaluator.evalStatic(exp.ast(), staticVars);
                    res = XdmCoercion.atomize(res);
                    var it = res.iterate();
                    boolean first = true;
                    while (it.hasNext()) {
                        if (!first) sb.append(' ');
                        sb.append(it.next().stringValue());
                        first = false;
                    }
                } catch (Exception e) {
                    if (e instanceof XsltException xe) throw xe;
                    throw new XsltStaticError("XTSE0350", "Error evaluating shadow attribute AVT '{" + exp.expr() + "}': " + e.getMessage(), e);
                }
            }
        }
        return sb.toString();
    }
}
