// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.analyzer.ConstantFolder;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.xml.sax.InputSource;

import javax.xml.transform.URIResolver;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class LoaderUtils {
    private LoaderUtils() {}

    // --- FlatNodeStore Navigation & Attribute Helpers ---

    public record NodeAttribute(String qName, String prefix, String uri, String localName, String value) {}

    public static SourceLocation getSourceLocation(FlatNodeStore store, int nodeId) {
        if (store == null || nodeId < 0) return SourceLocation.UNKNOWN;
        SourceLocation loc = store.getSourceLocation(nodeId);
        return loc != null ? loc : SourceLocation.UNKNOWN;
    }

    public static String getAttribute(FlatNodeStore store, int elemId, String name, Map<Integer, Map<String, String>> overrides) {
        if (overrides != null && !overrides.isEmpty()) {
            Map<String, String> ov = overrides.get(elemId);
            if (ov != null && ov.containsKey(name)) {
                return ov.get(name);
            }
        }
        return getAttribute(store, elemId, name);
    }

    public static String getAttribute(FlatNodeStore store, int elemId, String nsUri, String localName, Map<Integer, Map<String, String>> overrides) {
        if (overrides != null && !overrides.isEmpty()) {
            Map<String, String> ov = overrides.get(elemId);
            if (ov != null && ov.containsKey(localName)) {
                return ov.get(localName);
            }
        }
        return getAttribute(store, elemId, nsUri, localName);
    }

    public static boolean hasAttribute(FlatNodeStore store, int elemId, String name, Map<Integer, Map<String, String>> overrides) {
        if (overrides != null && !overrides.isEmpty()) {
            Map<String, String> ov = overrides.get(elemId);
            if (ov != null && ov.containsKey(name)) {
                return ov.get(name) != null;
            }
        }
        return hasAttribute(store, elemId, name);
    }

    public static boolean hasAttribute(FlatNodeStore store, int elemId, String nsUri, String localName, Map<Integer, Map<String, String>> overrides) {
        if (overrides != null && !overrides.isEmpty()) {
            Map<String, String> ov = overrides.get(elemId);
            if (ov != null && ov.containsKey(localName)) {
                return ov.get(localName) != null;
            }
        }
        return hasAttribute(store, elemId, nsUri, localName);
    }

    public static List<NodeAttribute> getEffectiveAttributes(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> overrides) {
        if (store == null || elemId < 0) return List.of();
        Map<String, String> ov = (overrides != null && !overrides.isEmpty()) ? overrides.get(elemId) : null;
        int firstAttr = store.getFirstAttribute(elemId);
        if (ov == null) {
            if (firstAttr == NodeStore.NULL_NODE) return List.of();
            List<NodeAttribute> result = new ArrayList<>(4);
            for (int a = firstAttr; a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
                String qName = store.getQName(a);
                String local = store.getLocalName(a);
                String val = store.getStringValue(a);
                if (val != null) {
                    String key = qName != null ? qName : local;
                    result.add(new NodeAttribute(key, store.getPrefix(a), store.getUri(a), local, val));
                }
            }
            return result;
        }
        Map<String, NodeAttribute> result = new LinkedHashMap<>();
        for (int a = firstAttr; a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            String qName = store.getQName(a);
            String prefix = store.getPrefix(a);
            String uri = store.getUri(a);
            String local = store.getLocalName(a);
            String val = store.getStringValue(a);
            String key = qName != null ? qName : local;
            if (ov.containsKey(key)) {
                val = ov.get(key);
            } else if (ov.containsKey(local)) {
                val = ov.get(local);
            }
            if (val != null) {
                result.put(key, new NodeAttribute(key, prefix, uri, local, val));
            }
        }
        for (var entry : ov.entrySet()) {
            String k = entry.getKey();
            String v = entry.getValue();
            if (v != null && !result.containsKey(k)) {
                int colon = k.indexOf(':');
                String p = colon > 0 ? k.substring(0, colon) : null;
                String l = colon > 0 ? k.substring(colon + 1) : k;
                String u = p != null ? lookupNamespaceUri(store, elemId, p) : null;
                result.put(k, new NodeAttribute(k, p, u, l, v));
            }
        }
        return new ArrayList<>(result.values());
    }

    public static void validateAllowedAttributes(FlatNodeStore store, int elemId, Set<String> allowedAttrs, String currentVersion, Map<Integer, Map<String, String>> overrides) {
        if (store == null || elemId < 0) return;
        if (overrides != null && !overrides.isEmpty() && overrides.containsKey(elemId)) {
            String elemName = store.getQName(elemId);
            for (NodeAttribute attr : getEffectiveAttributes(store, elemId, overrides)) {
                String name = attr.qName();
                if (name == null) continue;
                if (name.startsWith("xmlns") || "xmlns".equals(name) || name.startsWith("xml:")) {
                    continue;
                }
                String uri = attr.uri();
                String local = attr.localName() != null ? attr.localName() : name;
                if (XSLT_NS.equals(uri) || name.startsWith("xsl:")) {
                    throw new StaticError("XTSE0090", getSourceLocation(store, elemId), "Attribute '" + name + "' in XSLT namespace is not allowed on element <" + elemName + ">");
                }
                if (uri == null || uri.isEmpty()) {
                    String targetLocal = local;
                    if (local.startsWith("_") && !local.startsWith("__")) {
                        targetLocal = local.substring(1);
                    }
                    if (!allowedAttrs.contains(targetLocal) && !STANDARD_ATTRIBUTES.contains(targetLocal)) {
                        if (!isForwardsCompatible(store, elemId, currentVersion)) {
                            throw new StaticError("XTSE0090", getSourceLocation(store, elemId), "Attribute '" + local + "' is not permitted on element <" + elemName + ">");
                        }
                    }
                }
            }
            return;
        }
        validateAllowedAttributes(store, elemId, allowedAttrs, currentVersion);
    }

    public static String extractOwnVersion(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> overrides) {
        if (store == null || elemId < 0 || store.getNodeKind(elemId) != NodeKind.ELEMENT) return null;
        if (overrides == null || overrides.isEmpty()) {
            String xsltVer = null;
            String xslPrefixedVer = null;
            String plainVer = null;
            for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
                String local = store.getLocalName(a);
                if ("version".equals(local)) {
                    String u = store.getUri(a);
                    if (XSLT_NS.equals(u)) {
                        xsltVer = store.getStringValue(a);
                    } else if (u == null || u.isEmpty()) {
                        plainVer = store.getStringValue(a);
                    }
                } else if ("xsl:version".equals(store.getQName(a))) {
                    xslPrefixedVer = store.getStringValue(a);
                }
            }
            if (plainVer != null && XSLT_NS.equals(store.getUri(elemId))) return plainVer.trim();
            if (xsltVer != null) return xsltVer.trim();
            if (xslPrefixedVer != null) return xslPrefixedVer.trim();
            if (plainVer != null) return plainVer.trim();
            return null;
        }
        String elemUri = store.getUri(elemId);
        if (XSLT_NS.equals(elemUri)) {
            String v = getAttribute(store, elemId, "version", overrides);
            if (v != null) return v.trim();
        }
        String v = getAttribute(store, elemId, XSLT_NS, "version", overrides);
        if (v != null) return v.trim();
        v = getAttribute(store, elemId, "xsl:version", overrides);
        if (v != null) return v.trim();
        v = getAttribute(store, elemId, "version", overrides);
        if (v != null) return v.trim();
        return null;
    }

    public static String extractVersion(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> overrides) {
        if (store == null || elemId < 0) return null;
        int curr = elemId;
        while (curr != NodeStore.NULL_NODE && store.getNodeKind(curr) == NodeKind.ELEMENT) {
            String v = extractOwnVersion(store, curr, overrides);
            if (v != null) return v;
            curr = store.getParent(curr);
        }
        return null;
    }

    public static String extractXpathDefaultNamespace(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> overrides) {
        if (store == null || elemId < 0) return null;
        boolean isXslt = XSLT_NS.equals(store.getUri(elemId));
        if (isXslt) {
            String v = getAttribute(store, elemId, "xpath-default-namespace", overrides);
            if (v != null) return v.trim();
        } else {
            String v = getAttribute(store, elemId, XSLT_NS, "xpath-default-namespace", overrides);
            if (v != null) return v.trim();
            v = getAttribute(store, elemId, "xsl:xpath-default-namespace", overrides);
            if (v != null) return v.trim();
        }
        return null;
    }

    public static String extractDefaultMode(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> overrides) {
        if (store == null || elemId < 0) return null;
        boolean isXslt = XSLT_NS.equals(store.getUri(elemId));
        if (isXslt) {
            String v = getAttribute(store, elemId, "default-mode", overrides);
            if (v != null) return v.trim();
        } else {
            String v = getAttribute(store, elemId, XSLT_NS, "default-mode", overrides);
            if (v != null) return v.trim();
            v = getAttribute(store, elemId, "xsl:default-mode", overrides);
            if (v != null) return v.trim();
        }
        return null;
    }

    public static String extractDefaultMode(FlatNodeStore store, int elemId) {
        return extractDefaultMode(store, elemId, null);
    }

    public static String extractExpandText(FlatNodeStore store, int elemId, Map<Integer, Map<String, String>> overrides) {
        if (store == null || elemId < 0) return null;
        boolean isXslt = XSLT_NS.equals(store.getUri(elemId));
        if (isXslt) {
            String v = getAttribute(store, elemId, "expand-text", overrides);
            if (v != null) return v.trim();
        }
        String v = getAttribute(store, elemId, XSLT_NS, "expand-text", overrides);
        if (v != null) return v.trim();
        v = getAttribute(store, elemId, "xsl:expand-text", overrides);
        if (v != null) return v.trim();
        return null;
    }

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
        String targetNs = nsUri != null ? nsUri : "";
        for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            if (Objects.equals(localName, store.getLocalName(a))) {
                String u = store.getUri(a);
                if (targetNs.equals(u != null ? u : "")) {
                    return store.getStringValue(a);
                }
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
        String targetNs = nsUri != null ? nsUri : "";
        for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            if (Objects.equals(localName, store.getLocalName(a))) {
                String u = store.getUri(a);
                if (targetNs.equals(u != null ? u : "")) {
                    return true;
                }
            }
        }
        return false;
    }

    public static String lookupNamespaceUri(FlatNodeStore store, int elemId, String prefix) {
        return LoaderNamespaceQNameHelper.lookupNamespaceUri(store, elemId, prefix);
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
                throw new StaticError("XTSE0090", getSourceLocation(store, elemId), "Attribute '" + name + "' in XSLT namespace is not allowed on element <" + elemName + ">");
            }
            if (uri == null || uri.isEmpty()) {
                String targetLocal = local;
                if (local.startsWith("_") && !local.startsWith("__")) {
                    targetLocal = local.substring(1);
                }
                if (!allowedAttrs.contains(targetLocal) && !STANDARD_ATTRIBUTES.contains(targetLocal)) {
                    if (!isForwardsCompatible(store, elemId, currentVersion)) {
                        throw new StaticError("XTSE0090", getSourceLocation(store, elemId), "Attribute '" + local + "' is not permitted on element <" + elemName + ">");
                    }
                }
            }
        }
    }

    public static boolean isForwardsCompatible(FlatNodeStore store, int elemId, String currentVersion, Map<Integer, Map<String, String>> overrides) {
        String ver = (store != null && elemId >= 0) ? extractVersion(store, elemId, overrides) : null;
        if (ver == null) {
            ver = currentVersion != null ? currentVersion : "3.0";
        }
        try {
            return Double.parseDouble(ver) > 3.0;
        } catch (NumberFormatException e) {
            return false;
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
        return extractXpathDefaultNamespace(store, elemId, null);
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
        return LoaderNamespaceQNameHelper.resolveModeQName(store, elemId, mode, currentDefaultMode);
    }

    public static String resolveQName(FlatNodeStore store, int elemId, String qname) {
        return LoaderNamespaceQNameHelper.resolveQName(store, elemId, qname);
    }

    public static String resolveCdataQName(FlatNodeStore store, int elemId, String qname) {
        return LoaderNamespaceQNameHelper.resolveCdataQName(store, elemId, qname);
    }

    public static Set<String> parseExtensionPrefixes(FlatNodeStore store, int elemId, Set<String> current, Map<Integer, Map<String, String>> overrides) {
        return LoaderNamespaceQNameHelper.parseExtensionPrefixes(store, elemId, current, overrides);
    }

    public static Set<String> parseExtensionPrefixes(FlatNodeStore store, int elemId, Set<String> current) {
        return parseExtensionPrefixes(store, elemId, current, null);
    }

    public static Map<String, String> getInScopeNamespaces(FlatNodeStore store, int elemId) {
        return LoaderNamespaceQNameHelper.getInScopeNamespaces(store, elemId);
    }

    public static Map<String, String> getLocalDeclaredNamespaces(FlatNodeStore store, int elemId) {
        return LoaderNamespaceQNameHelper.getLocalDeclaredNamespaces(store, elemId);
    }

    public static String extractOwnDefaultCollation(FlatNodeStore store, int elemId) {
        if (store == null || elemId < 0 || store.getNodeKind(elemId) != NodeKind.ELEMENT) return null;
        String xsltVal = null;
        String xslPrefixedVal = null;
        String plainVal = null;
        for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            String local = store.getLocalName(a);
            if ("default-collation".equals(local)) {
                String u = store.getUri(a);
                if (XSLT_NS.equals(u)) {
                    xsltVal = store.getStringValue(a);
                } else if (u == null || u.isEmpty()) {
                    plainVal = store.getStringValue(a);
                }
            } else if ("xsl:default-collation".equals(store.getQName(a))) {
                xslPrefixedVal = store.getStringValue(a);
            }
        }
        if (plainVal != null && XSLT_NS.equals(store.getUri(elemId))) {
            String trimmed = plainVal.trim();
            if (!trimmed.isEmpty()) return LoaderPatternAvtHelper.validateCollationList(trimmed);
        }
        String candidate = xsltVal != null ? xsltVal : (xslPrefixedVal != null ? xslPrefixedVal : plainVal);
        if (candidate != null) {
            String trimmed = candidate.trim();
            if (!trimmed.isEmpty()) return LoaderPatternAvtHelper.validateCollationList(trimmed);
        }
        return null;
    }

    public static String getInScopeDefaultCollation(FlatNodeStore store, int elemId) {
        int curr = elemId;
        while (curr != NodeStore.NULL_NODE && curr >= 0) {
            String val = extractOwnDefaultCollation(store, curr);
            if (val != null) return val;
            curr = store.getParent(curr);
        }
        return CollationRegistry.CODEPOINT_URI;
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
        return LoaderNamespaceQNameHelper.parseSequenceType(asStr, store, elemId, defaultNs);
    }

    public static String resolvePrefixForNameTest(FlatNodeStore store, int elemId, String prefix, Map<Integer, Map<String, String>> overrides) {
        return resolvePrefixForNameTest(store, elemId, prefix);
    }

    public static String resolvePrefixForNameTest(FlatNodeStore store, int elemId, String prefix) {
        return LoaderNamespaceQNameHelper.resolvePrefixForNameTest(store, elemId, prefix);
    }

    public static Sequence inferStaticSequence(XPathNode node) {
        return ConstantFolder.evaluateConstant(node);
    }

    public static final AtomicInteger INSTRUCTION_ID_COUNTER = new AtomicInteger();
    public static final AtomicInteger TEMPLATE_DECL_COUNTER = new AtomicInteger();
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

    public static boolean parseExpandTextValue(String val) {
        if ("yes".equals(val) || "true".equals(val) || "1".equals(val)) {
            return true;
        } else if ("no".equals(val) || "false".equals(val) || "0".equals(val)) {
            return false;
        } else {
            throw new StaticError("XTSE0020", "Invalid value for [xsl:]expand-text: " + val);
        }
    }

    public static List<String> splitUnionPatterns(String match) {
        return LoaderPatternAvtHelper.splitUnionPatterns(match);
    }

    public static List<XPathNode> unwrapTopLevelUnion(XPathNode patternAst) {
        return LoaderPatternAvtHelper.unwrapTopLevelUnion(patternAst);
    }

    public static boolean isValidQName(String name) {
        return LoaderNamespaceQNameHelper.isValidQName(name);
    }

    public static boolean isValidURI(String s) {
        return LoaderNamespaceQNameHelper.isValidURI(s);
    }

    public static boolean isValidNCName(String s) {
        return LoaderNamespaceQNameHelper.isValidNCName(s);
    }

    public static boolean isBooleanLiteral(String val) {
        return LoaderNamespaceQNameHelper.isBooleanLiteral(val);
    }

    public static String extractLocalName(String name) {
        return LoaderNamespaceQNameHelper.extractLocalName(name);
    }

    public static InputSource resolveSource(String href, String baseUri, URIResolver uriResolver) throws Exception {
        return ModuleIncludeHelper.resolveSource(href, baseUri, uriResolver);
    }

    public static InputSource resolveSource(String href, String baseUri, URIResolver uriResolver, XmlSecurityPolicy policy) throws Exception {
        return ModuleIncludeHelper.resolveSource(href, baseUri, uriResolver, policy);
    }

    public static boolean parseDisableOutputEscaping(String val) {
        if ("yes".equals(val) || "true".equals(val) || "1".equals(val)) {
            return true;
        } else if ("no".equals(val) || "false".equals(val) || "0".equals(val)) {
            return false;
        } else {
            throw new StaticError("XTSE0020", "Invalid value for disable-output-escaping: " + val);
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
            throw new StaticError("XTSE0020", "Invalid boolean value for " + attrName + ": '" + val + "'");
        }
    }

    public static void validateValidationAttribute(String rawVal, String elemName) {
        if (rawVal == null) return;
        String val = rawVal.trim();
        if ("strict".equals(val)) {
            throw new StaticError("XTSE1660", "Schema-aware validation='" + val + "' on " + elemName + " is not supported");
        } else if (!"preserve".equals(val) && !"strip".equals(val) && !"lax".equals(val)) {
            throw new StaticError("XTSE0020", "Invalid value for validation attribute on " + elemName + ": '" + rawVal + "'");
        }
    }

    public static XPathNode parseXPath(String expr, String defaultNs, Map<String, String> namespaces) {
        return LoaderPatternAvtHelper.parseXPath(expr, defaultNs, namespaces);
    }

    public static AttributeValueTemplate parseAvt(String raw, String defaultNs, Map<String, String> namespaces) {
        return LoaderPatternAvtHelper.parseAvt(raw, defaultNs, namespaces);
    }

    public static boolean isAbsentExpression(String expr) {
        return LoaderPatternAvtHelper.isAbsentExpression(expr);
    }

    public static List<String> parseUseAttributeSets(String raw) {
        if (raw == null) return List.of();
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return List.of();
        return Arrays.stream(LoaderPatternAvtHelper.WHITESPACE_PATTERN.split(trimmed)).filter(str -> !str.isEmpty()).toList();
    }

    public static boolean isValidDecimalLiteral(String s) {
        if (s == null || s.isEmpty()) return false;
        int i = 0;
        int len = s.length();
        char first = s.charAt(0);
        if (first == '+' || first == '-') {
            i = 1;
            if (i == len) return false;
        }
        boolean hasDigits = false;
        boolean seenDot = false;
        for (; i < len; i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                hasDigits = true;
            } else if (c == '.' && !seenDot) {
                seenDot = true;
            } else {
                return false;
            }
        }
        return hasDigits;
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
        throw new StaticError("XTSE0020", "Invalid " + attrName + " value: " + val);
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
        throw new StaticError("XTSE0020", "Invalid standalone value: " + val);
    }

    public static void validateStaticSequenceType(String name, SequenceType asType, String select, XPathNode selectAst, List<XsltInstruction> body, boolean isParam) {
        validateStaticSequenceType(name, asType, select, selectAst, body, isParam ? "XTTE0590" : "XTTE0570");
    }

    public static void validateStaticSequenceType(String name, SequenceType asType, String select, XPathNode selectAst, List<XsltInstruction> body, String errCode) {
        if (asType == null) {
            return;
        }

        if (select == null && (body == null || body.isEmpty())) {
            if ("XTTE0570".equals(errCode) && !asType.allowsEmpty()) {
                throw new TypeError("XTTE0570",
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
                    throw new TypeError(errCode,
                            "Static value () of $" + name + " does not match declared type " + asType);
                }
                if (!asType.matches(staticVal)) {
                    try {
                        TypeValidator.validateAndCoerce(name, staticVal, asType, errCode);
                    } catch (Exception e) {
                        throw new TypeError(errCode,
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

    public static boolean containsUnquotedBrace(String s) {
        return LoaderPatternAvtHelper.containsUnquotedBrace(s);
    }

    public static String evaluateStaticAvt(String avtPattern, Map<String, Sequence> staticVars, String defaultNamespace) {
        return evaluateStaticAvt(avtPattern, null, staticVars, defaultNamespace, null);
    }

    public static String evaluateStaticAvt(String avtPattern, FlatNodeStore store, Map<String, Sequence> staticVars, String defaultNamespace) {
        return evaluateStaticAvt(avtPattern, store, staticVars, defaultNamespace, null);
    }

    public static String evaluateStaticAvt(String avtPattern, FlatNodeStore store, Map<String, Sequence> staticVars, String defaultNamespace, Map<String, String> inScopeNamespaces) {
        return evaluateStaticAvt(avtPattern, store, staticVars, defaultNamespace, inScopeNamespaces, null);
    }

    public static String evaluateStaticAvt(String avtPattern, FlatNodeStore store, Map<String, Sequence> staticVars, String defaultNamespace, Map<String, String> inScopeNamespaces, String baseUri) {
        return LoaderPatternAvtHelper.evaluateStaticAvt(avtPattern, store, staticVars, defaultNamespace, inScopeNamespaces, baseUri);
    }

    public static boolean isXmlSpacePreserve(FlatNodeStore store, int elemId) {
        return LoaderPatternAvtHelper.isXmlSpacePreserve(store, elemId);
    }

    public static void validateExcludeResultPrefixes(FlatNodeStore store, int elemId, String exclVal) {
        LoaderPatternAvtHelper.validateExcludeResultPrefixes(store, elemId, exclVal);
    }

    public static void validateExcludeResultPrefixes(FlatNodeStore store, int elemId, String exclVal, Map<String, String> inScope) {
        LoaderPatternAvtHelper.validateExcludeResultPrefixes(store, elemId, exclVal, inScope);
    }

    public static void validateEmptyElement(FlatNodeStore store, int elemId, String elementName) {
        LoaderPatternAvtHelper.validateEmptyElement(store, elemId, elementName);
    }
}
