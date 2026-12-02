// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record ResultDocumentInstruction(
        String hrefAvt,
        String format,
        String method,
        String indent,
        String omitXmlDeclaration,
        String encoding,
        String byteOrderMark,
        String cdataSectionElements,
        String doctypePublic,
        String doctypeSystem,
        String mediaType,
        String standalone,
        String outputVersion,
        String useCharacterMaps,
        java.util.Map<String, String> inScopeNamespaces,
        String htmlVersion,
        String allowDuplicateNames,
        String undeclarePrefixes,
        String normalizationForm,
        String escapeUriAttributes,
        String includeContentType,
        List<XsltInstruction> children,
        AttributeValueTemplate hrefTemplate,
        String itemSeparator,
        String suppressIndentation,
        de.lyca.dagny.runtime.error.SourceLocation location,
        java.util.Map<String, AttributeValueTemplate> optionTemplates,
        String parameterDocument,
        String buildTree,
        String jsonNodeOutputMethod,
        String baseUri
) implements XsltInstruction {
    public ResultDocumentInstruction {
        optionTemplates = optionTemplates != null ? java.util.Map.copyOf(optionTemplates) : java.util.Map.of();
    }

    public ResultDocumentInstruction(
            String hrefAvt,
            String format,
            String method,
            String indent,
            String omitXmlDeclaration,
            String encoding,
            String byteOrderMark,
            String cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String mediaType,
            String standalone,
            String outputVersion,
            String useCharacterMaps,
            java.util.Map<String, String> inScopeNamespaces,
            String htmlVersion,
            String allowDuplicateNames,
            String undeclarePrefixes,
            String normalizationForm,
            String escapeUriAttributes,
            String includeContentType,
            List<XsltInstruction> children,
            AttributeValueTemplate hrefTemplate,
            String itemSeparator,
            String suppressIndentation,
            de.lyca.dagny.runtime.error.SourceLocation location,
            java.util.Map<String, AttributeValueTemplate> optionTemplates
    ) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, byteOrderMark, cdataSectionElements,
                doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps,
                inScopeNamespaces, htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                escapeUriAttributes, includeContentType, children, hrefTemplate, itemSeparator, suppressIndentation,
                location, optionTemplates, null, null, null, null);
    }
    public ResultDocumentInstruction(
            String hrefAvt,
            String format,
            String method,
            String indent,
            String omitXmlDeclaration,
            String encoding,
            String byteOrderMark,
            String cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String mediaType,
            String standalone,
            String outputVersion,
            String useCharacterMaps,
            java.util.Map<String, String> inScopeNamespaces,
            String htmlVersion,
            String allowDuplicateNames,
            String undeclarePrefixes,
            String normalizationForm,
            String escapeUriAttributes,
            String includeContentType,
            List<XsltInstruction> children,
            AttributeValueTemplate hrefTemplate,
            String itemSeparator,
            String suppressIndentation,
            de.lyca.dagny.runtime.error.SourceLocation location
    ) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, inScopeNamespaces, htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm, escapeUriAttributes, includeContentType, children, hrefTemplate, itemSeparator, suppressIndentation, location, java.util.Map.of());
    }
    public ResultDocumentInstruction(
            String hrefAvt,
            String format,
            String method,
            String indent,
            String omitXmlDeclaration,
            String encoding,
            String byteOrderMark,
            String cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String mediaType,
            String standalone,
            String outputVersion,
            String useCharacterMaps,
            java.util.Map<String, String> inScopeNamespaces,
            String htmlVersion,
            String allowDuplicateNames,
            String undeclarePrefixes,
            String normalizationForm,
            String escapeUriAttributes,
            String includeContentType,
            List<XsltInstruction> children,
            AttributeValueTemplate hrefTemplate,
            String itemSeparator,
            String suppressIndentation
    ) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, inScopeNamespaces, htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm, escapeUriAttributes, includeContentType, children, hrefTemplate, itemSeparator, suppressIndentation, de.lyca.dagny.runtime.error.SourceLocation.UNKNOWN);
    }
    public ResultDocumentInstruction(
            String hrefAvt,
            String format,
            String method,
            String indent,
            String omitXmlDeclaration,
            String encoding,
            String byteOrderMark,
            String cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String mediaType,
            String standalone,
            String outputVersion,
            String useCharacterMaps,
            java.util.Map<String, String> inScopeNamespaces,
            String htmlVersion,
            String allowDuplicateNames,
            String undeclarePrefixes,
            String normalizationForm,
            String escapeUriAttributes,
            String includeContentType,
            List<XsltInstruction> children,
            AttributeValueTemplate hrefTemplate
    ) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, inScopeNamespaces, htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm, escapeUriAttributes, includeContentType, children, hrefTemplate, null, null);
    }
    public ResultDocumentInstruction(
            String hrefAvt,
            String format,
            String method,
            String indent,
            String omitXmlDeclaration,
            String encoding,
            String byteOrderMark,
            String cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String mediaType,
            String standalone,
            String outputVersion,
            String useCharacterMaps,
            java.util.Map<String, String> inScopeNamespaces,
            String htmlVersion,
            String allowDuplicateNames,
            String undeclarePrefixes,
            String normalizationForm,
            String escapeUriAttributes,
            String includeContentType,
            List<XsltInstruction> children
    ) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, inScopeNamespaces, htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm, escapeUriAttributes, includeContentType, children, null);
    }

    public ResultDocumentInstruction(
            String hrefAvt,
            String format,
            String method,
            String indent,
            String omitXmlDeclaration,
            String encoding,
            String byteOrderMark,
            String cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String mediaType,
            String standalone,
            String outputVersion,
            String useCharacterMaps,
            java.util.Map<String, String> inScopeNamespaces,
            String htmlVersion,
            String allowDuplicateNames,
            String undeclarePrefixes,
            String normalizationForm,
            List<XsltInstruction> children
    ) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, inScopeNamespaces, htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm, null, null, children, null);
    }

    public ResultDocumentInstruction(
            String hrefAvt,
            String format,
            String method,
            String indent,
            String omitXmlDeclaration,
            String encoding,
            String byteOrderMark,
            String cdataSectionElements,
            String doctypePublic,
            String doctypeSystem,
            String mediaType,
            String standalone,
            String outputVersion,
            String useCharacterMaps,
            java.util.Map<String, String> inScopeNamespaces,
            String htmlVersion,
            String allowDuplicateNames,
            List<XsltInstruction> children
    ) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, inScopeNamespaces, htmlVersion, allowDuplicateNames, null, null, null, null, children, null);
    }

    public ResultDocumentInstruction(String hrefAvt, String format, String method, String indent, String omitXmlDeclaration, String encoding, String byteOrderMark, String cdataSectionElements, String doctypePublic, String doctypeSystem, String mediaType, String standalone, String outputVersion, String useCharacterMaps, java.util.Map<String, String> inScopeNamespaces, List<XsltInstruction> children) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, inScopeNamespaces, null, null, children);
    }

    public ResultDocumentInstruction(String hrefAvt, String format, String method, String indent, String omitXmlDeclaration, String encoding, String byteOrderMark, String cdataSectionElements, String doctypePublic, String doctypeSystem, String mediaType, String standalone, String outputVersion, String useCharacterMaps, List<XsltInstruction> children) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, java.util.Map.of(), null, null, children);
    }

    public ResultDocumentInstruction(String hrefAvt, String format, String method, String indent, String omitXmlDeclaration, String encoding, String byteOrderMark, String cdataSectionElements, String doctypePublic, String doctypeSystem, String mediaType, String standalone, String outputVersion, List<XsltInstruction> children) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, null, java.util.Map.of(), null, null, children);
    }

    public ResultDocumentInstruction(String hrefAvt, String format, String method, String indent, String omitXmlDeclaration, String encoding, List<XsltInstruction> children) {
        this(hrefAvt, format, method, indent, omitXmlDeclaration, encoding, null, null, null, null, null, null, null, null, java.util.Map.of(), null, null, children);
    }

    public ResultDocumentInstruction(String hrefAvt, String format, List<XsltInstruction> children) {
        this(hrefAvt, format, null, null, null, null, null, null, null, null, null, null, null, null, java.util.Map.of(), null, null, children);
    }
}
