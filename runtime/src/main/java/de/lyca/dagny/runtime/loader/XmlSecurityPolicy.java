// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.loader;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Immutable XML security policy governing DTD/entity resolution, entity expansion limits,
 * external stylesheet protocol restrictions, and external runtime resource protocol restrictions
 * across XML parsing, XSLT compilation, and XPath/XSLT execution.
 */
public record XmlSecurityPolicy(
        boolean secureProcessing,
        Set<String> allowedExternalDtdProtocols,
        Set<String> allowedExternalStylesheetProtocols,
        Set<String> allowedExternalResourceProtocols,
        int maxEntityCount,
        int maxEntityDepth,
        int maxAttributeSize
) {

    public static final int DEFAULT_MAX_ENTITY_COUNT = 10_000;
    public static final int DEFAULT_MAX_ENTITY_DEPTH = 64;
    public static final int DEFAULT_MAX_ATTRIBUTE_SIZE = Integer.MAX_VALUE;

    public static final int SECURE_MAX_ENTITY_COUNT = 1_000;
    public static final int SECURE_MAX_ENTITY_DEPTH = 16;
    public static final int SECURE_MAX_ATTRIBUTE_SIZE = 10 * 1024 * 1024;

    public static final Set<String> ALLOW_ALL_PROTOCOLS = Set.of("all");

    /**
     * Default policy: enforces Billion Laughs entity expansion limits and blocks non-local
     * external DTD/entity protocols (such as {@code http}/{@code https}) while permitting
     * local {@code file} DTDs, external stylesheet loading, and external runtime resource loading
     * for W3C/QT3/JAXP compatibility.
     */
    public static final XmlSecurityPolicy DEFAULT = new XmlSecurityPolicy(
            false,
            Set.of("file"),
            ALLOW_ALL_PROTOCOLS,
            ALLOW_ALL_PROTOCOLS,
            DEFAULT_MAX_ENTITY_COUNT,
            DEFAULT_MAX_ENTITY_DEPTH,
            DEFAULT_MAX_ATTRIBUTE_SIZE
    );

    /**
     * Strict policy activated by {@code XMLConstants.FEATURE_SECURE_PROCESSING}:
     * blocks all external DTDs/entities (including {@code file://}), all external
     * stylesheet inclusions/imports, and all external runtime resource reads,
     * with tight entity expansion and attribute size bounds.
     */
    public static final XmlSecurityPolicy STRICT_SECURE = new XmlSecurityPolicy(
            true,
            Set.of(),
            Set.of(),
            Set.of(),
            SECURE_MAX_ENTITY_COUNT,
            SECURE_MAX_ENTITY_DEPTH,
            SECURE_MAX_ATTRIBUTE_SIZE
    );

    public XmlSecurityPolicy {
        allowedExternalDtdProtocols = normalizeProtocolSet(allowedExternalDtdProtocols);
        allowedExternalStylesheetProtocols = normalizeProtocolSet(allowedExternalStylesheetProtocols);
        allowedExternalResourceProtocols = normalizeProtocolSet(allowedExternalResourceProtocols);
        if (maxEntityCount <= 0) {
            throw new IllegalArgumentException("maxEntityCount must be positive: " + maxEntityCount);
        }
        if (maxEntityDepth <= 0) {
            throw new IllegalArgumentException("maxEntityDepth must be positive: " + maxEntityDepth);
        }
        if (maxAttributeSize <= 0) {
            throw new IllegalArgumentException("maxAttributeSize must be positive: " + maxAttributeSize);
        }
    }

    /**
     * Parses a JAXP {@code ACCESS_EXTERNAL_*} comma-separated protocol list string.
     * {@code null} or blank returns an empty set (deny all). {@code "all"} returns {@link #ALLOW_ALL_PROTOCOLS}.
     */
    public static Set<String> parseProtocolList(String protocols) {
        if (protocols == null || protocols.isBlank()) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (String token : protocols.split(",")) {
            String normalized = token.trim().toLowerCase(Locale.ROOT);
            if (!normalized.isEmpty()) {
                if ("all".equals(normalized)) {
                    return ALLOW_ALL_PROTOCOLS;
                }
                result.add(normalized);
            }
        }
        return Set.copyOf(result);
    }

    /**
     * Formats a protocol set back into a JAXP {@code ACCESS_EXTERNAL_*} property string.
     */
    public static String formatProtocolList(Set<String> protocols) {
        if (protocols == null || protocols.isEmpty()) {
            return "";
        }
        if (protocols.contains("all")) {
            return "all";
        }
        StringJoiner joiner = new StringJoiner(",");
        protocols.stream().sorted().forEach(joiner::add);
        return joiner.toString();
    }

    private static Set<String> normalizeProtocolSet(Set<String> protocols) {
        Objects.requireNonNull(protocols, "protocols must not be null");
        if (protocols.isEmpty()) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>(protocols.size());
        for (String p : protocols) {
            if (p != null) {
                String token = p.trim().toLowerCase(Locale.ROOT);
                if (!token.isEmpty()) {
                    if ("all".equals(token)) {
                        return ALLOW_ALL_PROTOCOLS;
                    }
                    normalized.add(token);
                }
            }
        }
        return Set.copyOf(normalized);
    }

    public boolean allowsAnyExternalDtd() {
        return !allowedExternalDtdProtocols.isEmpty();
    }

    public boolean allowsAnyExternalStylesheet() {
        return !allowedExternalStylesheetProtocols.isEmpty();
    }

    public boolean allowsAnyExternalResource() {
        return !allowedExternalResourceProtocols.isEmpty();
    }

    public boolean allowsExternalDtd(String scheme) {
        return allowsScheme(allowedExternalDtdProtocols, scheme);
    }

    public boolean allowsExternalStylesheet(String scheme) {
        return allowsScheme(allowedExternalStylesheetProtocols, scheme);
    }

    public boolean allowsExternalResource(String scheme) {
        return allowsScheme(allowedExternalResourceProtocols, scheme);
    }

    public String accessExternalDtd() {
        return formatProtocolList(allowedExternalDtdProtocols);
    }

    public String accessExternalStylesheet() {
        return formatProtocolList(allowedExternalStylesheetProtocols);
    }

    public String accessExternalResources() {
        return formatProtocolList(allowedExternalResourceProtocols);
    }

    public XmlSecurityPolicy withAllowedExternalDtd(String protocols) {
        return new XmlSecurityPolicy(
                secureProcessing,
                parseProtocolList(protocols),
                allowedExternalStylesheetProtocols,
                allowedExternalResourceProtocols,
                maxEntityCount,
                maxEntityDepth,
                maxAttributeSize
        );
    }

    public XmlSecurityPolicy withAllowedExternalStylesheet(String protocols) {
        return new XmlSecurityPolicy(
                secureProcessing,
                allowedExternalDtdProtocols,
                parseProtocolList(protocols),
                allowedExternalResourceProtocols,
                maxEntityCount,
                maxEntityDepth,
                maxAttributeSize
        );
    }

    public XmlSecurityPolicy withAllowedExternalResources(String protocols) {
        return new XmlSecurityPolicy(
                secureProcessing,
                allowedExternalDtdProtocols,
                allowedExternalStylesheetProtocols,
                parseProtocolList(protocols),
                maxEntityCount,
                maxEntityDepth,
                maxAttributeSize
        );
    }

    private static boolean allowsScheme(Set<String> allowed, String scheme) {
        if (allowed.isEmpty()) {
            return false;
        }
        if (allowed.contains("all")) {
            return true;
        }
        if (scheme == null || scheme.isEmpty()) {
            return false;
        }
        return allowed.contains(scheme.toLowerCase(Locale.ROOT));
    }
}
