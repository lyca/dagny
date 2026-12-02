// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ResultDocumentOptionParser {

    private ResultDocumentOptionParser() {}

    static ResultDocumentInstruction parse(
            FlatNodeStore store,
            int elemId,
            ParseContext context,
            InstructionBuilder instructionBuilder
    ) {
        List<LoaderUtils.NodeAttribute> attrs = LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides());
        for (LoaderUtils.NodeAttribute attr : attrs) {
            String uri = attr.uri();
            String name = attr.localName() != null ? attr.localName() : attr.qName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                if (!LoaderUtils.ALLOWED_RESULT_DOC_ATTRS.contains(name)) {
                    throw new XsltStaticError("XTSE0020", "xsl:result-document must not have a '" + name + "' attribute");
                }
            }
        }

        String href = trimAttr(context, store, elemId, "href");
        String format = trimAttr(context, store, elemId, "format");
        String method = trimAttr(context, store, elemId, "method");
        String indent = trimBoolAttr(context, store, elemId, "indent");
        String omitXmlDecl = trimBoolAttr(context, store, elemId, "omit-xml-declaration");
        String encoding = trimAttr(context, store, elemId, "encoding");
        String byteOrderMark = trimBoolAttr(context, store, elemId, "byte-order-mark");
        String cdataSectionElements = trimAttr(context, store, elemId, "cdata-section-elements");
        String doctypePublic = trimAttr(context, store, elemId, "doctype-public");
        String doctypeSystem = trimAttr(context, store, elemId, "doctype-system");
        String mediaType = trimAttr(context, store, elemId, "media-type");
        String standalone = trimAttr(context, store, elemId, "standalone");
        String outputVersion = trimAttr(context, store, elemId, "output-version");
        String useCharacterMaps = resolveCharMaps(store, elemId, trimAttr(context, store, elemId, "use-character-maps"));
        String undeclarePrefixes = trimBoolAttr(context, store, elemId, "undeclare-prefixes");
        String normalizationForm = trimAttr(context, store, elemId, "normalization-form");
        if (normalizationForm != null && !normalizationForm.contains("{")) {
            if (!"NFC".equalsIgnoreCase(normalizationForm) && !"NFD".equalsIgnoreCase(normalizationForm)
                    && !"NFKC".equalsIgnoreCase(normalizationForm) && !"NFKD".equalsIgnoreCase(normalizationForm)
                    && !"none".equalsIgnoreCase(normalizationForm)) {
                throw new XsltDynamicError("SESU0011", "Unsupported normalization-form: " + normalizationForm);
            }
        }
        String htmlVersion = trimAttr(context, store, elemId, "html-version");
        if (htmlVersion != null && !htmlVersion.contains("{")) {
            try {
                new BigDecimal(htmlVersion);
            } catch (NumberFormatException e) {
                throw new XsltStaticError("XTSE0020", "Invalid html-version: " + htmlVersion);
            }
        }
        String allowDuplicateNames = trimBoolAttr(context, store, elemId, "allow-duplicate-names");
        String escapeUri = trimBoolAttr(context, store, elemId, "escape-uri-attributes");
        String includeContentType = trimBoolAttr(context, store, elemId, "include-content-type");
        if (doctypePublic != null && !doctypePublic.contains("{") && !XmlSerializer.isValidPubid(doctypePublic)) {
            throw new XsltStaticError("XTSE0020", "Invalid doctype-public in xsl:result-document: " + doctypePublic);
        }
        if (cdataSectionElements != null && !cdataSectionElements.contains("{")) {
            for (String s : cdataSectionElements.trim().split("\\s+")) {
                if (!s.isEmpty()) {
                    LoaderUtils.resolveCdataQName(store, elemId, s);
                }
            }
        }
        String itemSeparator = context.getAttribute(store, elemId, "item-separator");
        String suppressIndentation = trimAttr(context, store, elemId, "suppress-indentation");
        String parameterDocument = trimAttr(context, store, elemId, "parameter-document");
        String buildTree = trimBoolAttr(context, store, elemId, "build-tree");
        String jsonNodeOutputMethod = trimAttr(context, store, elemId, "json-node-output-method");

        Map<String, String> inScopeNamespaces = store.getInScopeNamespaces(elemId);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        AttributeValueTemplate hrefTemplate = LoaderUtils.parseAvt(href, context.xpathDefaultNamespace(), inScopeNamespaces);
        Map<String, AttributeValueTemplate> optionTemplates = new LinkedHashMap<>();
        String defaultNs = context.xpathDefaultNamespace();
        addOptionAvt(optionTemplates, "format", format, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "method", method, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "indent", indent, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "omit-xml-declaration", omitXmlDecl, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "encoding", encoding, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "byte-order-mark", byteOrderMark, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "cdata-section-elements", cdataSectionElements, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "doctype-public", doctypePublic, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "doctype-system", doctypeSystem, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "media-type", mediaType, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "standalone", standalone, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "output-version", outputVersion, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "html-version", htmlVersion, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "allow-duplicate-names", allowDuplicateNames, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "undeclare-prefixes", undeclarePrefixes, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "normalization-form", normalizationForm, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "escape-uri-attributes", escapeUri, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "include-content-type", includeContentType, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "item-separator", itemSeparator, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "suppress-indentation", suppressIndentation, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "parameter-document", parameterDocument, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "build-tree", buildTree, defaultNs, inScopeNamespaces);
        addOptionAvt(optionTemplates, "json-node-output-method", jsonNodeOutputMethod, defaultNs, inScopeNamespaces);
        return new ResultDocumentInstruction(
                href, format, method, indent, omitXmlDecl, encoding, byteOrderMark, cdataSectionElements,
                doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps,
                inScopeNamespaces, htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm,
                escapeUri, includeContentType, children, hrefTemplate, itemSeparator, suppressIndentation,
                LoaderUtils.getSourceLocation(store, elemId), optionTemplates,
                parameterDocument, buildTree, jsonNodeOutputMethod, context.baseUri()
        );
    }

    private static String trimAttr(ParseContext context, FlatNodeStore store, int elemId, String name) {
        String val = context.getAttribute(store, elemId, name);
        return val != null ? val.trim() : null;
    }

    private static String trimBoolAttr(ParseContext context, FlatNodeStore store, int elemId, String name) {
        String val = context.getAttribute(store, elemId, name);
        if (val == null) return null;
        val = val.trim();
        if (!val.contains("{")) {
            LoaderUtils.normalizeOutputBoolean(val, name);
        }
        return val;
    }

    private static String resolveCharMaps(FlatNodeStore store, int elemId, String useCharacterMaps) {
        if (useCharacterMaps == null || useCharacterMaps.contains("{")) {
            return useCharacterMaps;
        }
        StringBuilder sb = new StringBuilder();
        for (String s : useCharacterMaps.split("\\s+")) {
            if (!s.isEmpty()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(LoaderUtils.resolveQName(store, elemId, s));
            }
        }
        return sb.toString();
    }

    private static void addOptionAvt(Map<String, AttributeValueTemplate> target, String key, String rawVal, String defaultNs, Map<String, String> inScopeNs) {
        AttributeValueTemplate avt = LoaderUtils.parseAvt(rawVal, defaultNs, inScopeNs);
        if (avt != null) {
            target.put(key, avt);
        }
    }
}
