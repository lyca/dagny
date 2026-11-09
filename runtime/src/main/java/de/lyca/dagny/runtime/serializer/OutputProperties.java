package de.lyca.dagny.runtime.serializer;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * Immutable properties controlling the serialization of XML, HTML, and text output trees.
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
        Set<String> suppressIndentation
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
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType, htmlVersion, allowDuplicateNames, false, null);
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
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType, null, false, false, null);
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
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps, escapeUriAttributes, isMethodExplicit, true, null, false, false, null);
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
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps, escapeUriAttributes, true, true, null, false, false, null);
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
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version, characterMaps, true, true, true, null, false, false, null);
    }

    public OutputProperties withCharacterMaps(Map<String, String> characterMaps) {
        return new OutputProperties(
                method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation
        );
    }

    public OutputProperties withItemSeparator(String itemSeparator) {
        return new OutputProperties(
                method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation
        );
    }

    public OutputProperties withSuppressIndentation(Set<String> suppressIndentation) {
        return new OutputProperties(
                method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                characterMaps, escapeUriAttributes, isMethodExplicit, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation != null ? suppressIndentation : Set.of()
        );
    }

    public static final OutputProperties DEFAULT = new OutputProperties(
            "xml",
            false,
            Set.of(),
            null,
            null,
            "UTF-8",
            false,
            null,
            false,
            null,
            "1.0",
            Map.of(),
            true,
            false,
            true,
            null,
            false,
            false,
            null
    );

    public OutputProperties {
        if (method == null) method = "xml";
        if (cdataSectionElements == null) cdataSectionElements = Collections.emptySet();
        if (suppressIndentation == null) suppressIndentation = Collections.emptySet();
        if (characterMaps == null) characterMaps = Collections.emptyMap();
        if (encoding == null) encoding = "UTF-8";
        if (doctypePublic != null && doctypePublic.isEmpty()) doctypePublic = null;
        if (doctypeSystem != null && doctypeSystem.isEmpty()) doctypeSystem = null;
    }
}
