// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DocumentRuntime;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.locks.ReentrantLock;

public final class CollationRegistry {
    public static final int MAX_DYNAMIC_CACHE_ENTRIES = 1024;

    public static final String CODEPOINT_URI = CodepointCollation.URI;
    public static final String HTML_ASCII_URI = HtmlAsciiCaseInsensitiveCollation.URI;
    public static final String UCA_BASE_URI = "http://www.w3.org/2013/collation/UCA";
    public static final String UCA_2005_BASE_URI = "http://www.w3.org/2005/xpath-functions/collation/UCA";

    public static final ScopedValue<CollationResolver> CURRENT_RESOLVER = ScopedValue.newInstance();

    private static final Map<String, Collation> BUILTIN_COLLATIONS = Map.of(
            CODEPOINT_URI, CodepointCollation.INSTANCE,
            HTML_ASCII_URI, HtmlAsciiCaseInsensitiveCollation.INSTANCE,
            UCA_BASE_URI, new UcaCollation(UCA_BASE_URI),
            UCA_2005_BASE_URI, new UcaCollation(UCA_2005_BASE_URI)
    );

    private static final ConcurrentHashMap<String, Collation> DYNAMIC_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentLinkedQueue<String> DYNAMIC_EVICTION_QUEUE = new ConcurrentLinkedQueue<>();
    private static final ReentrantLock EVICTION_LOCK = new ReentrantLock();

    private CollationRegistry() {}

    static int dynamicCacheSize() {
        return DYNAMIC_CACHE.size();
    }

    static void clearDynamicCache() {
        EVICTION_LOCK.lock();
        try {
            DYNAMIC_CACHE.clear();
            DYNAMIC_EVICTION_QUEUE.clear();
        } finally {
            EVICTION_LOCK.unlock();
        }
    }

    private static CollationResolver activeResolver() {
        Controller ctrl = Controller.current();
        if (ctrl != null && ctrl.collationResolver() != null) {
            return ctrl.collationResolver();
        }
        return CURRENT_RESOLVER.isBound() ? CURRENT_RESOLVER.get() : null;
    }

    private static Collation lookupCached(String uri) {
        Collation builtin = BUILTIN_COLLATIONS.get(uri);
        if (builtin != null) return builtin;
        return DYNAMIC_CACHE.get(uri);
    }

    private static Collation cacheDynamic(String uri, Collation col) {
        EVICTION_LOCK.lock();
        try {
            Collation existing = DYNAMIC_CACHE.get(uri);
            if (existing != null) {
                return existing;
            }
            if (DYNAMIC_CACHE.size() >= MAX_DYNAMIC_CACHE_ENTRIES) {
                String oldest = DYNAMIC_EVICTION_QUEUE.poll();
                if (oldest != null) {
                    DYNAMIC_CACHE.remove(oldest);
                }
            }
            DYNAMIC_CACHE.put(uri, col);
            DYNAMIC_EVICTION_QUEUE.offer(uri);
            return col;
        } finally {
            EVICTION_LOCK.unlock();
        }
    }

    public static boolean isUcaUri(String uri) {
        return uri.equals(UCA_BASE_URI)
                || uri.startsWith(UCA_BASE_URI + "?")
                || uri.equals(UCA_2005_BASE_URI)
                || uri.startsWith(UCA_2005_BASE_URI + "?");
    }

    public static boolean isRecognized(String uri) {
        return isRecognized(uri, activeResolver());
    }

    public static boolean isRecognized(String uri, CollationResolver resolver) {
        if (uri == null || uri.isBlank()) return true;
        uri = uri.trim();
        if (uri.equals(CODEPOINT_URI) || uri.equals(HTML_ASCII_URI)) {
            return true;
        }
        if (isUcaUri(uri)) {
            return true;
        }
        if (resolver != null) {
            try {
                return resolver.resolve(new URI(uri)) != null;
            } catch (URISyntaxException | IllegalArgumentException ignored) {
                return false;
            }
        }
        return false;
    }

    public static Collation getCollation(String uri) {
        return getCollation(uri, activeResolver());
    }

    public static Collation getCollation(String uri, CollationResolver resolver) {
        if (uri == null || uri.isBlank() || uri.equals(CODEPOINT_URI)) {
            return CodepointCollation.INSTANCE;
        }
        uri = uri.trim();
        Collation cached = lookupCached(uri);
        if (cached != null) return cached;

        URI parsed;
        try {
            parsed = new URI(uri);
            if (!parsed.isAbsolute()) {
                String base = DocumentRuntime.currentBaseUri(Controller.current());
                if (base != null && !base.isEmpty()) {
                    URI resolved = new URI(base).resolve(parsed);
                    uri = resolved.toString();
                    parsed = resolved;
                    cached = lookupCached(uri);
                    if (cached != null) return cached;
                }
            }
        } catch (URISyntaxException | IllegalArgumentException e) {
            throw new XsltDynamicError("FOCH0002", "Unsupported collation URI: " + uri, e);
        }

        if (uri.equals(HTML_ASCII_URI)) {
            return HtmlAsciiCaseInsensitiveCollation.INSTANCE;
        }

        if (isUcaUri(uri)) {
            return cacheDynamic(uri, new UcaCollation(uri));
        }

        if (resolver != null) {
            Collation custom = resolver.resolve(parsed);
            if (custom != null) {
                return custom;
            }
        }

        throw new XsltDynamicError("FOCH0002", "Unsupported collation: " + uri);
    }

    public static Collation createSortCollation(String collationUri, String lang, String caseOrder, String defaultCollation) {
        if (collationUri != null && !collationUri.isBlank()) {
            return getCollation(collationUri);
        }
        if ((lang != null && !lang.isBlank()) || (caseOrder != null && !caseOrder.isBlank())) {
            StringBuilder sb = new StringBuilder("http://www.w3.org/2013/collation/UCA?");
            if (lang != null && !lang.isBlank()) {
                sb.append("lang=").append(lang).append(";");
            }
            if (caseOrder != null && !caseOrder.isBlank()) {
                sb.append("caseFirst=").append(caseOrder.contains("upper") ? "upper" : "lower").append(";");
            }
            return getCollation(sb.toString());
        }
        if (defaultCollation != null && !defaultCollation.isBlank()) {
            return getCollation(defaultCollation);
        }
        return CodepointCollation.INSTANCE;
    }

    public static String resolveFirstRecognized(String defaultCollationAttribute) {
        return resolveFirstRecognized(defaultCollationAttribute, activeResolver());
    }

    public static String resolveFirstRecognized(String defaultCollationAttribute, CollationResolver resolver) {
        if (defaultCollationAttribute == null || defaultCollationAttribute.isBlank()) {
            return CODEPOINT_URI;
        }
        String[] parts = defaultCollationAttribute.trim().split("\\s+");
        for (String part : parts) {
            if (isRecognized(part, resolver)) {
                return part;
            }
        }
        throw new XsltStaticError("XTSE0125", "None of the collations in default-collation is recognized: " + defaultCollationAttribute);
    }
}
