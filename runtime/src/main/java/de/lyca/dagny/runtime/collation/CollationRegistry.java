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

public final class CollationRegistry {
    private static final Map<String, Collation> CACHE = new ConcurrentHashMap<>();

    public static final String CODEPOINT_URI = CodepointCollation.URI;
    public static final String HTML_ASCII_URI = HtmlAsciiCaseInsensitiveCollation.URI;
    public static final String UCA_BASE_URI = "http://www.w3.org/2013/collation/UCA";
    public static final String UCA_2005_BASE_URI = "http://www.w3.org/2005/xpath-functions/collation/UCA";
    public static final String QT_FOTS_CASEBLIND_URI = "http://www.w3.org/2010/09/qt-fots-catalog/collation/caseblind";

    static {
        CACHE.put(CODEPOINT_URI, CodepointCollation.INSTANCE);
        CACHE.put(HTML_ASCII_URI, HtmlAsciiCaseInsensitiveCollation.INSTANCE);
        CACHE.put(UCA_BASE_URI, new UcaCollation(UCA_BASE_URI));
        CACHE.put(UCA_2005_BASE_URI, new UcaCollation(UCA_2005_BASE_URI));
        CACHE.put(QT_FOTS_CASEBLIND_URI, new UcaCollation(UCA_BASE_URI + "?strength=secondary"));
    }

    private CollationRegistry() {}

    public static boolean isUcaUri(String uri) {
        return uri.equals(UCA_BASE_URI)
                || uri.startsWith(UCA_BASE_URI + "?")
                || uri.equals(UCA_2005_BASE_URI)
                || uri.startsWith(UCA_2005_BASE_URI + "?");
    }

    public static boolean isRecognized(String uri) {
        if (uri == null || uri.isBlank()) return true;
        uri = uri.trim();
        if (uri.equals(CODEPOINT_URI) || uri.equals(HTML_ASCII_URI) || uri.equals(QT_FOTS_CASEBLIND_URI)) {
            return true;
        }
        return isUcaUri(uri);
    }

    public static Collation getCollation(String uri) {
        if (uri == null || uri.isBlank() || uri.equals(CODEPOINT_URI)) {
            return CodepointCollation.INSTANCE;
        }
        uri = uri.trim();
        Collation cached = CACHE.get(uri);
        if (cached != null) return cached;

        try {
            URI parsed = new URI(uri);
            if (!parsed.isAbsolute()) {
                String base = DocumentRuntime.currentBaseUri(Controller.current());
                if (base != null && !base.isEmpty()) {
                    uri = new URI(base).resolve(parsed).toString();
                    cached = CACHE.get(uri);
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
            Collation col = new UcaCollation(uri);
            CACHE.put(uri, col);
            return col;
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
        if (defaultCollationAttribute == null || defaultCollationAttribute.isBlank()) {
            return CODEPOINT_URI;
        }
        String[] parts = defaultCollationAttribute.trim().split("\\s+");
        for (String part : parts) {
            if (isRecognized(part)) {
                return part;
            }
        }
        throw new XsltStaticError("XTSE0125", "None of the collations in default-collation is recognized: " + defaultCollationAttribute);
    }
}
