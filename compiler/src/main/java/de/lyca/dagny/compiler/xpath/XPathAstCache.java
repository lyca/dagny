// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Per-compilation cache for immutable {@link XPathNode} ASTs, keyed by
 * {@code (expr, defaultElementNamespace, namespaces)}.
 *
 * <p>Intended to be bound for the duration of a single {@code XsltLoader.load(...)} call
 * via {@link #CURRENT} and discarded once loading finishes. Not thread-safe across threads;
 * confined to the single compilation thread executing within the {@link ScopedValue} scope.
 */
public final class XPathAstCache {

    public static final ScopedValue<XPathAstCache> CURRENT = ScopedValue.newInstance();

    private final Map<ScopeKey, HashMap<String, XPathNode>> scopes = new HashMap<>(4);

    // 1-entry MRU scope fast-path to avoid ScopeKey allocations across identical scopes
    private boolean hasLastScope;
    private String lastDefaultNs;
    private Map<String, String> lastNamespacesSnapshot;
    private HashMap<String, XPathNode> lastExprMap;

    public XPathAstCache() {}

    XPathNode get(String expr, String defaultElementNamespace, Map<String, String> namespaces) {
        HashMap<String, XPathNode> exprMap = resolveScopeMap(defaultElementNamespace, namespaces, false);
        return exprMap != null ? exprMap.get(expr) : null;
    }

    void put(String expr, String defaultElementNamespace, Map<String, String> namespaces, XPathNode ast) {
        HashMap<String, XPathNode> exprMap = resolveScopeMap(defaultElementNamespace, namespaces, true);
        exprMap.put(expr, ast);
    }

    int size() {
        int total = 0;
        for (HashMap<String, XPathNode> map : scopes.values()) {
            total += map.size();
        }
        return total;
    }

    private HashMap<String, XPathNode> resolveScopeMap(
            String defaultElementNamespace,
            Map<String, String> namespaces,
            boolean createIfAbsent) {
        if (hasLastScope
                && Objects.equals(defaultElementNamespace, lastDefaultNs)
                && namespacesEqual(lastNamespacesSnapshot, namespaces)) {
            return lastExprMap;
        }
        ScopeKey lookupKey = new ScopeKey(defaultElementNamespace, namespaces);
        HashMap<String, XPathNode> existing = scopes.get(lookupKey);
        if (existing != null) {
            updateLastScope(defaultElementNamespace, snapshotNamespaces(namespaces), existing);
            return existing;
        }
        if (!createIfAbsent) {
            return null;
        }
        Map<String, String> snapshot = snapshotNamespaces(namespaces);
        HashMap<String, XPathNode> created = new HashMap<>(64);
        scopes.put(new ScopeKey(defaultElementNamespace, snapshot), created);
        updateLastScope(defaultElementNamespace, snapshot, created);
        return created;
    }

    private void updateLastScope(
            String defaultElementNamespace,
            Map<String, String> namespacesSnapshot,
            HashMap<String, XPathNode> exprMap) {
        this.hasLastScope = true;
        this.lastDefaultNs = defaultElementNamespace;
        this.lastNamespacesSnapshot = namespacesSnapshot;
        this.lastExprMap = exprMap;
    }

    private static boolean namespacesEqual(Map<String, String> a, Map<String, String> b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.size() != b.size()) {
            return false;
        }
        return a.equals(b);
    }

    private static Map<String, String> snapshotNamespaces(Map<String, String> namespaces) {
        if (namespaces == null) {
            return null;
        }
        if (namespaces.isEmpty()) {
            return Map.of();
        }
        return Collections.unmodifiableMap(new HashMap<>(namespaces));
    }

    private static final class ScopeKey {
        private final String defaultElementNamespace;
        private final Map<String, String> namespaces;
        private final int hash;

        ScopeKey(String defaultElementNamespace, Map<String, String> namespaces) {
            this.defaultElementNamespace = defaultElementNamespace;
            this.namespaces = namespaces;
            this.hash = 31 * Objects.hashCode(defaultElementNamespace) + Objects.hashCode(namespaces);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof ScopeKey other)) {
                return false;
            }
            return hash == other.hash
                    && Objects.equals(defaultElementNamespace, other.defaultElementNamespace)
                    && namespacesEqual(namespaces, other.namespaces);
        }
    }
}
