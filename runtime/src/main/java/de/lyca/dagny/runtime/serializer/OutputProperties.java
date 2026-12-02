// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * Immutable properties controlling the serialization of XML, HTML, XHTML, text, JSON, and adaptive output.
 */
public record OutputProperties(
        String method,
        boolean byteOrderMark,
        Set<String> cdataSectionElements,
        String doctypePublic,
        String doctypeSystem,
        String encoding,
        boolean indent,
        String mediaType,
        boolean omitXmlDeclaration,
        String standalone,
        String version,
        Map<String, String> characterMaps,
        boolean escapeUriAttributes,
        boolean isMethodExplicit,
        boolean includeContentType,
        String htmlVersion,
        boolean allowDuplicateNames,
        boolean undeclarePrefixes,
        String normalizationForm,
        String itemSeparator,
        Set<String> suppressIndentation,
        Boolean buildTree,
        String jsonNodeOutputMethod
) {
    public OutputProperties(
            String method,
            boolean byteOrderMark,
            Set<String> cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String encoding,
            boolean indent,
            String mediaType,
            boolean omitXmlDeclaration,
            String standalone,
            String version,
            Map<String, String> characterMaps,
            boolean escapeUriAttributes,
            boolean isMethodExplicit,
            boolean includeContentType,
            String htmlVersion,
            boolean allowDuplicateNames,
            boolean undeclarePrefixes,
            String normalizationForm,
            String itemSeparator,
            Set<String> suppressIndentation
    ) {
        this(method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps,
                escapeUriAttributes, isMethodExplicit, includeContentType, htmlVersion,
                allowDuplicateNames, undeclarePrefixes, normalizationForm, itemSeparator,
                suppressIndentation, null, null);
    }

    public OutputProperties(
            String method,
            boolean byteOrderMark,
            Set<String> cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String encoding,
            boolean indent,
            String mediaType,
            boolean omitXmlDeclaration,
            String standalone,
            String version,
            Map<String, String> characterMaps,
            boolean escapeUriAttributes,
            boolean isMethodExplicit,
            boolean includeContentType,
            String htmlVersion,
            boolean allowDuplicateNames,
            boolean undeclarePrefixes,
            String normalizationForm
    ) {
        this(method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps,
                escapeUriAttributes, isMethodExplicit, includeContentType, htmlVersion,
                allowDuplicateNames, undeclarePrefixes, normalizationForm, null, Set.of());
    }

    public OutputProperties(
            String method,
            boolean byteOrderMark,
            Set<String> cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String encoding,
            boolean indent,
            String mediaType,
            boolean omitXmlDeclaration,
            String standalone,
            String version,
            Map<String, String> characterMaps,
            boolean escapeUriAttributes,
            boolean isMethodExplicit,
            boolean includeContentType,
            String htmlVersion,
            boolean allowDuplicateNames
    ) {
        this(method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps,
                escapeUriAttributes, isMethodExplicit, includeContentType, htmlVersion,
                allowDuplicateNames, false, null);
    }

    public OutputProperties(
            String method,
            boolean byteOrderMark,
            Set<String> cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String encoding,
            boolean indent,
            String mediaType,
            boolean omitXmlDeclaration,
            String standalone,
            String version,
            Map<String, String> characterMaps,
            boolean escapeUriAttributes,
            boolean isMethodExplicit,
            boolean includeContentType
    ) {
        this(method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps,
                escapeUriAttributes, isMethodExplicit, includeContentType, null, false, false, null);
    }

    public OutputProperties(
            String method,
            boolean byteOrderMark,
            Set<String> cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String encoding,
            boolean indent,
            String mediaType,
            boolean omitXmlDeclaration,
            String standalone,
            String version,
            Map<String, String> characterMaps,
            boolean escapeUriAttributes,
            boolean isMethodExplicit
    ) {
        this(method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps,
                escapeUriAttributes, isMethodExplicit, true, null, false, false, null);
    }

    public OutputProperties(
            String method,
            boolean byteOrderMark,
            Set<String> cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String encoding,
            boolean indent,
            String mediaType,
            boolean omitXmlDeclaration,
            String standalone,
            String version,
            Map<String, String> characterMaps,
            boolean escapeUriAttributes
    ) {
        this(method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps,
                escapeUriAttributes, true, true, null, false, false, null);
    }

    public OutputProperties(
            String method,
            boolean byteOrderMark,
            Set<String> cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String encoding,
            boolean indent,
            String mediaType,
            boolean omitXmlDeclaration,
            String standalone,
            String version,
            Map<String, String> characterMaps
    ) {
        this(method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps,
                true, true, true, null, false, false, null);
    }

    public boolean effectiveBuildTree() {
        return buildTree == null || buildTree;
    }

    public String effectiveJsonNodeOutputMethod() {
        return (jsonNodeOutputMethod != null && !jsonNodeOutputMethod.isEmpty()) ? jsonNodeOutputMethod : "xml";
    }

    public OutputProperties withOmitXmlDeclarationForCapture() {
        return new OutputProperties(
                method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, true, "omit", version,
                characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation, buildTree, jsonNodeOutputMethod
        );
    }

    public OutputProperties withOmitXmlDeclaration(boolean omitXmlDeclaration) {
        return new OutputProperties(
                method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation, buildTree, jsonNodeOutputMethod
        );
    }

    public OutputProperties withMethod(String newMethod) {
        return new OutputProperties(
                newMethod, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                characterMaps, escapeUriAttributes, true, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation, buildTree, jsonNodeOutputMethod
        );
    }

    public OutputProperties withCharacterMaps(Map<String, String> characterMaps) {
        return new OutputProperties(
                method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation, buildTree, jsonNodeOutputMethod
        );
    }

    public OutputProperties withItemSeparator(String itemSeparator) {
        return new OutputProperties(
                method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation, buildTree, jsonNodeOutputMethod
        );
    }

    public OutputProperties withSuppressIndentation(Set<String> suppressIndentation) {
        return new OutputProperties(
                method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation != null ? suppressIndentation : Set.of(),
                buildTree, jsonNodeOutputMethod
        );
    }

    public OutputProperties withBuildTree(Boolean buildTree) {
        return new OutputProperties(
                method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation, buildTree, jsonNodeOutputMethod
        );
    }

    public OutputProperties withJsonNodeOutputMethod(String jsonNodeOutputMethod) {
        return new OutputProperties(
                method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation, buildTree, jsonNodeOutputMethod
        );
    }

    public void validate() {
        if (undeclarePrefixes && "1.0".equals(version) && "xml".equalsIgnoreCase(method)) {
            throw new XsltDynamicError("SEPM0010", "undeclare-prefixes='yes' cannot be used with version='1.0'");
        }
        if (normalizationForm != null && !normalizationForm.isEmpty()) {
            String nf = normalizationForm.trim();
            if (!"NFC".equalsIgnoreCase(nf) && !"NFD".equalsIgnoreCase(nf)
                    && !"NFKC".equalsIgnoreCase(nf) && !"NFKD".equalsIgnoreCase(nf) && !"none".equalsIgnoreCase(nf)) {
                throw new XsltDynamicError("SESU0011", "Unsupported normalization-form: " + nf);
            }
        }
        if (doctypePublic != null && !isValidPubid(doctypePublic)) {
            throw new XsltDynamicError("SEPM0016", "Invalid doctype-public: " + doctypePublic);
        }
        if (("xml".equalsIgnoreCase(method) || "xhtml".equalsIgnoreCase(method)) && omitXmlDeclaration) {
            if (standalone != null && !"omit".equalsIgnoreCase(standalone)) {
                throw new XsltDynamicError("SEPM0009", "omit-xml-declaration='yes' cannot be combined with standalone='" + standalone + "'");
            }
            if (version != null && !"1.0".equals(version) && doctypeSystem != null && !doctypeSystem.isEmpty()) {
                throw new XsltDynamicError("SEPM0009", "omit-xml-declaration='yes' cannot be combined with version!=1.0 and doctype-system");
            }
        }
        if (encoding != null && !encoding.isEmpty()) {
            try {
                Charset.forName(encoding);
            } catch (Exception e) {
                throw new XsltDynamicError("SESU0007", "Unsupported encoding: " + encoding);
            }
        }
        if ("html".equalsIgnoreCase(method)) {
            if (doctypeSystem != null && !doctypeSystem.isEmpty() && (doctypePublic == null || doctypePublic.isEmpty())
                    && !HtmlSerializationSupport.isHtml5(this)) {
                throw new XsltDynamicError("SESU0013", "doctype-system cannot be specified in HTML output method without doctype-public");
            }
            if (version != null && !version.isEmpty() && !isSupportedHtmlVersion(version)) {
                throw new XsltDynamicError("SESU0013", "Unsupported HTML version: " + version);
            }
        }
    }

    public static boolean isSupportedHtmlVersion(String version) {
        if (version == null || version.isEmpty()) return true;
        try {
            BigDecimal bd = new BigDecimal(version.trim());
            int major = bd.intValue();
            return bd.compareTo(BigDecimal.ONE) == 0 || major == 4 || major == 5;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public static boolean isValidPubid(String s) {
        if (s == null) return true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) continue;
            if (c == ' ' || c == '\r' || c == '\n') continue;
            if ("-'()+,./:=?;!*#@$_%".indexOf(c) >= 0) continue;
            return false;
        }
        return true;
    }

    public static final OutputProperties DEFAULT = new OutputProperties(
            "xml", false, Set.of(), null, null, "UTF-8", false, null, false, null,
            "1.0", Map.of(), true, false, true, null, false, false, null
    );

    public OutputProperties {
        method = (method == null || method.trim().isEmpty()) ? "xml" : method.trim();
        if (cdataSectionElements == null) cdataSectionElements = Collections.emptySet();
        if (suppressIndentation == null) suppressIndentation = Collections.emptySet();
        if (characterMaps == null) characterMaps = Collections.emptyMap();
        if (encoding == null) encoding = "UTF-8";
        if (doctypePublic != null && doctypePublic.isEmpty()) doctypePublic = null;
        if (doctypeSystem != null && doctypeSystem.isEmpty()) doctypeSystem = null;
    }
}
