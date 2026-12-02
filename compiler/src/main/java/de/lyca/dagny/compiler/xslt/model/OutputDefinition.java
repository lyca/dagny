// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;
import java.util.Set;

public record OutputDefinition(
        String name,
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
        List<String> useCharacterMaps,
        int importPrecedence,
        String escapeUriAttributes,
        String includeContentType,
        String htmlVersion,
        String allowDuplicateNames,
        String undeclarePrefixes,
        String normalizationForm,
        String itemSeparator,
        Set<String> suppressIndentation
        , String parameterDocument,
        String buildTree,
        String jsonNodeOutputMethod,
        String baseUri
) {
    public OutputDefinition(
            String name,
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
            List<String> useCharacterMaps,
            int importPrecedence,
            String escapeUriAttributes,
            String includeContentType,
            String htmlVersion,
            String allowDuplicateNames,
            String undeclarePrefixes,
            String normalizationForm,
            String itemSeparator,
            Set<String> suppressIndentation
    ) {
        this(name, method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                useCharacterMaps, importPrecedence, escapeUriAttributes, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                itemSeparator, suppressIndentation, null, null, null, null);
    }
    public OutputDefinition(
            String name,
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
            List<String> useCharacterMaps,
            int importPrecedence,
            String escapeUriAttributes,
            String includeContentType,
            String htmlVersion,
            String allowDuplicateNames,
            String undeclarePrefixes,
            String normalizationForm
    ) {
        this(name, method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                useCharacterMaps, importPrecedence, escapeUriAttributes, includeContentType,
                htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm, null, Set.of());
    }
    public OutputDefinition(
            String name,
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
            List<String> useCharacterMaps,
            int importPrecedence,
            String escapeUriAttributes,
            String includeContentType,
            String htmlVersion,
            String allowDuplicateNames
    ) {
        this(name, method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                useCharacterMaps, importPrecedence, escapeUriAttributes, includeContentType, htmlVersion, allowDuplicateNames, null, null);
    }

    public OutputDefinition(
            String name,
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
            List<String> useCharacterMaps,
            int importPrecedence,
            String escapeUriAttributes,
            String includeContentType
    ) {
        this(name, method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                useCharacterMaps, importPrecedence, escapeUriAttributes, includeContentType, null, null, null, null);
    }

    public OutputDefinition(
            String name,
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
            List<String> useCharacterMaps,
            int importPrecedence,
            String escapeUriAttributes
    ) {
        this(name, method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                useCharacterMaps, importPrecedence, escapeUriAttributes, null, null, null, null, null);
    }

    public OutputDefinition(
            String name,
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
            List<String> useCharacterMaps,
            int importPrecedence
    ) {
        this(name, method, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                useCharacterMaps, importPrecedence, null, null, null, null, null, null);
    }

    public static OutputDefinition defaultDefinition() {
        return new OutputDefinition(
                null, "xml", "no", Set.of(), null, null, "UTF-8", "no", null, "yes", null, "1.0", List.of(), 0, null, null, null, null, null, null, null, Set.of()
        );
    }
}
