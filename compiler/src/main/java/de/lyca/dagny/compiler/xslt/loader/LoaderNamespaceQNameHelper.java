// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;

import java.net.URI;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

final class LoaderNamespaceQNameHelper {

    private LoaderNamespaceQNameHelper() {}

    static String lookupNamespaceUri(FlatNodeStore store, int elemId, String prefix) {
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

    static String resolveModeQName(FlatNodeStore store, int elemId, String mode, String currentDefaultMode) {
        if (mode == null || mode.isEmpty()) return mode;
        mode = mode.trim();
        if ("#unnamed".equals(mode)) return "#unnamed";
        if ("#default".equals(mode)) {
            return currentDefaultMode != null ? currentDefaultMode : "#default";
        }
        if ("#all".equals(mode) || "#current".equals(mode)) return mode;
        return resolveQName(store, elemId, mode);
    }

    static String resolveQName(FlatNodeStore store, int elemId, String qname) {
        if (qname == null || qname.isEmpty()) return qname;
        qname = qname.trim();
        if (qname.startsWith("Q{")) {
            int close = qname.indexOf('}');
            if (close >= 0) {
                String uri = qname.substring(2, close);
                String local = qname.substring(close + 1).trim();
                if (!isValidNCName(local)) {
                    throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "Invalid local name in EQName: '" + local + "'");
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
                throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "Invalid QName: '" + qname + "'");
            }
            String uri = (store != null && elemId >= 0) ? lookupNamespaceUri(store, elemId, prefix) : null;
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            } else {
                throw new StaticError("XTSE0280", LoaderUtils.getSourceLocation(store, elemId), "Undeclared prefix '" + prefix + "' in QName '" + qname + "'");
            }
        }
        if (colon == 0 || !isValidNCName(qname)) {
            throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "Invalid NCName/QName: '" + qname + "'");
        }
        return qname;
    }

    static String resolveCdataQName(FlatNodeStore store, int elemId, String qname) {
        if (qname == null || qname.isEmpty()) return qname;
        qname = qname.trim();
        if (qname.startsWith("Q{")) {
            int close = qname.indexOf('}');
            if (close >= 0) {
                String uri = qname.substring(2, close);
                String local = qname.substring(close + 1).trim();
                if (!isValidNCName(local)) {
                    throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "Invalid local name in EQName: '" + local + "'");
                }
                if (uri.isEmpty()) {
                    return local;
                }
                return "Q{" + uri + "}" + local;
            }
            throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "Invalid EQName: '" + qname + "'");
        }
        int colon = qname.indexOf(':');
        if (colon > 0) {
            String prefix = qname.substring(0, colon);
            String local = qname.substring(colon + 1);
            if (!isValidNCName(prefix) || !isValidNCName(local) || local.contains(":")) {
                throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "Invalid QName: '" + qname + "'");
            }
            String uri = (store != null && elemId >= 0) ? lookupNamespaceUri(store, elemId, prefix) : null;
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            } else {
                throw new StaticError("XTSE0280", LoaderUtils.getSourceLocation(store, elemId), "Undeclared prefix '" + prefix + "' in QName '" + qname + "'");
            }
        }
        if (colon == 0 || !isValidNCName(qname)) {
            throw new StaticError("XTSE0020", LoaderUtils.getSourceLocation(store, elemId), "Invalid NCName/QName: '" + qname + "'");
        }
        String defaultNs = (store != null && elemId >= 0) ? lookupNamespaceUri(store, elemId, "") : null;
        if (defaultNs != null && !defaultNs.isEmpty()) {
            return "Q{" + defaultNs + "}" + qname;
        }
        return qname;
    }

    static Set<String> parseExtensionPrefixes(FlatNodeStore store, int elemId, Set<String> current, Map<Integer, Map<String, String>> overrides) {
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
        String[] prefixes = extPrefixes.trim().split("\\s+");
        for (String prefix : prefixes) {
            String uri;
            if ("#default".equals(prefix)) {
                uri = lookupNamespaceUri(store, elemId, "");
            } else {
                uri = lookupNamespaceUri(store, elemId, prefix);
            }
            if (uri == null) {
                throw new StaticError("XTSE1430", LoaderUtils.getSourceLocation(store, elemId), "Undeclared prefix in extension-element-prefixes: " + prefix);
            }
            if (LoaderUtils.RESERVED_EXTENSION_NAMESPACES.contains(uri)) {
                throw new StaticError("XTSE0800", LoaderUtils.getSourceLocation(store, elemId), "Reserved namespace cannot be used as an extension namespace: " + uri);
            }
            next.add(uri);
        }
        return Collections.unmodifiableSet(next);
    }

    static Map<String, String> getInScopeNamespaces(FlatNodeStore store, int elemId) {
        return (store != null && elemId >= 0) ? store.getInScopeNamespaces(elemId) : Map.of();
    }

    static Map<String, String> getLocalDeclaredNamespaces(FlatNodeStore store, int elemId) {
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

    static SequenceType parseSequenceType(String asStr, FlatNodeStore store, int elemId, String defaultNs) {
        if (asStr == null || asStr.isBlank()) {
            return null;
        }
        Function<String, String> resolver = prefix -> {
            if (prefix == null || prefix.isEmpty()) {
                return defaultNs;
            }
            return (store != null && elemId >= 0) ? lookupNamespaceUri(store, elemId, prefix) : null;
        };
        return SequenceTypeParser.parse(asStr, resolver);
    }

    static String resolvePrefixForNameTest(FlatNodeStore store, int elemId, String prefix) {
        if ("#default".equals(prefix)) {
            return null;
        }
        String uri = (store != null && elemId >= 0) ? lookupNamespaceUri(store, elemId, prefix) : null;
        if (uri == null) {
            throw new StaticError("XTSE0280", LoaderUtils.getSourceLocation(store, elemId), "Undeclared prefix in strip-space/preserve-space: " + prefix);
        }
        return uri;
    }

    static boolean isValidQName(String name) {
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

    static boolean isValidURI(String s) {
        try {
            new URI(s);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isValidNCName(String s) {
        if (s.isEmpty() || (!Character.isLetter(s.charAt(0)) && s.charAt(0) != '_')) return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '-' && c != '_') return false;
        }
        return true;
    }

    static boolean isBooleanLiteral(String val) {
        return "yes".equals(val) || "no".equals(val) || "true".equals(val) || "false".equals(val) || "1".equals(val) || "0".equals(val);
    }

    static String extractLocalName(String name) {
        if (name == null) return null;
        if (name.contains("}")) {
            return name.substring(name.indexOf('}') + 1);
        }
        if (name.contains(":")) {
            return name.substring(name.indexOf(':') + 1);
        }
        return name;
    }
}
