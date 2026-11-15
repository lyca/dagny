package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.*;

public class OutputInstructionBuilder {
    private final InstructionBuilder instructionBuilder;

    public OutputInstructionBuilder(InstructionBuilder instructionBuilder) {
        this.instructionBuilder = instructionBuilder;
    }

    public InstructionBuilder getInstructionBuilder() {
        return instructionBuilder;
    }

    public void expandTvtInto(FlatNodeStore store, int nodeId, String raw, List<XsltInstruction> instructions, boolean doe, ParseContext context) {
        if (raw == null || raw.isEmpty()) return;
        int len = raw.length();
        int i = 0;
        StringBuilder currentText = new StringBuilder();
        boolean preserveSpace = (store != null && nodeId != NodeStore.NULL_NODE) && LoaderUtils.isPreserveSpace(store, nodeId);

        while (i < len) {
            char c = raw.charAt(i);
            if (c == '{') {
                if (i + 1 < len && raw.charAt(i + 1) == '{') {
                    currentText.append('{');
                    i += 2;
                } else {
                    if (!currentText.isEmpty()) {
                        instructions.add(doe ? new TextInstruction(currentText.toString(), true)
                                             : new LiteralText(currentText.toString(), preserveSpace));
                        currentText.setLength(0);
                    }
                    int depth = 1;
                    int close = -1;
                    boolean inSingleQuote = false;
                    boolean inDoubleQuote = false;
                    int commentDepth = 0;
                    for (int j = i + 1; j < len; j++) {
                        char ch = raw.charAt(j);
                        char next = (j + 1 < len) ? raw.charAt(j + 1) : '\0';

                        if (commentDepth > 0) {
                            if (ch == '(' && next == ':') {
                                commentDepth++;
                                j++;
                            } else if (ch == ':' && next == ')') {
                                commentDepth--;
                                j++;
                            }
                            continue;
                        }

                        if (inSingleQuote) {
                            if (ch == '\'') {
                                if (next == '\'') {
                                    j++;
                                } else {
                                    inSingleQuote = false;
                                }
                            }
                        } else if (inDoubleQuote) {
                            if (ch == '"') {
                                if (next == '"') {
                                    j++;
                                } else {
                                    inDoubleQuote = false;
                                }
                            }
                        } else if (ch == '\'') {
                            inSingleQuote = true;
                        } else if (ch == '"') {
                            inDoubleQuote = true;
                        } else if (ch == '(' && next == ':') {
                            commentDepth++;
                            j++;
                        } else if (ch == '{') {
                            depth++;
                        } else if (ch == '}') {
                            depth--;
                            if (depth == 0) {
                                close = j;
                                break;
                            }
                        }
                    }
                    if (close == -1 || commentDepth > 0) {
                        if (store != null && nodeId != NodeStore.NULL_NODE) {
                            for (int sib = store.getNextSibling(nodeId); sib != NodeStore.NULL_NODE; sib = store.getNextSibling(sib)) {
                                if (context.isExcluded(sib)) continue;
                                if (store.getNodeKind(sib) == NodeKind.ELEMENT) {
                                    throw new XsltStaticError("XTSE0350", "Elements are not allowed inside text value templates: " + raw);
                                }
                            }
                        }
                        throw new XsltStaticError("XTSE0350", "Unclosed '{' in text value template: " + raw);
                    }

                    String expr = raw.substring(i + 1, close).trim();
                    if (LoaderUtils.isAbsentExpression(expr)) {
                        // Empty or comment-only TVT expression evaluates to empty sequence (produces no text)
                    } else {
                        XPathNode ast;
                        try {
                            ast = LoaderUtils.parseXPath(expr, context.xpathDefaultNamespace(), context.namespaces());
                        } catch (Exception e) {
                            throw new XsltStaticError("XTSE0350", "Invalid XPath expression in text value template: " + expr, e);
                        }
                        instructions.add(new ValueOfInstruction(expr, ast, doe, " ", List.of(), null, context.baseUri()));
                    }
                    i = close + 1;
                }
            } else if (c == '}') {
                if (i + 1 < len && raw.charAt(i + 1) == '}') {
                    currentText.append('}');
                    i += 2;
                } else {
                    throw new XsltStaticError("XTSE0370", "Unmatched '}' in text value template: " + raw);
                }
            } else {
                currentText.append(c);
                i++;
            }
        }
        if (!currentText.isEmpty()) {
            instructions.add(doe ? new TextInstruction(currentText.toString(), true)
                                 : new LiteralText(currentText.toString(), preserveSpace));
        }
    }

    public void addTextNode(FlatNodeStore store, int nodeId, List<XsltInstruction> instructions, ParseContext context) {
        String text = context.getText(store, nodeId);
        if (!text.isBlank() || LoaderUtils.isPreserveSpace(store, nodeId)) {
            if (store.getNodeKind(nodeId) == NodeKind.TEXT && !store.isCdata(nodeId) && Boolean.TRUE.equals(context.expandText())) {
                AttributeValueTemplate avt = AttributeValueTemplate.parse(text, context.xpathDefaultNamespace(), store.getInScopeNamespaces(nodeId));
                if (avt.hasExpressions()) {
                    instructions.add(new TextInstruction(text, false, avt));
                } else {
                    instructions.add(new LiteralText(avt.evaluateStatic(), LoaderUtils.isPreserveSpace(store, nodeId)));
                }
            } else {
                instructions.add(new LiteralText(text, LoaderUtils.isPreserveSpace(store, nodeId)));
            }
        }
    }

    public void parseTextInto(FlatNodeStore store, int elemId, List<XsltInstruction> instructions, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("disable-output-escaping"), context.version(), context.attributeOverrides());
        StringBuilder sb = new StringBuilder();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                throw new XsltStaticError("XTSE0010", "Element <" + store.getQName(c) + "> is not permitted inside xsl:text");
            } else if (store.getNodeKind(c) == NodeKind.TEXT) {
                sb.append(context.getText(store, c));
            }
        }
        boolean doe = false;
        if (context.hasAttribute(store, elemId, "disable-output-escaping")) {
            String val = context.getAttribute(store, elemId, "disable-output-escaping").trim();
            doe = LoaderUtils.parseDisableOutputEscaping(val);
        }

        boolean expandText = Boolean.TRUE.equals(context.expandText());
        String expVal = LoaderUtils.extractExpandText(store, elemId, context.attributeOverrides());
        if (expVal != null) {
            expandText = LoaderUtils.parseExpandTextValue(expVal);
        }

        String content = sb.toString();
        if (expandText) {
            AttributeValueTemplate avt = AttributeValueTemplate.parse(content, context.xpathDefaultNamespace(), store.getInScopeNamespaces(elemId));
            instructions.add(new TextInstruction(content, doe, avt));
        } else {
            instructions.add(new TextInstruction(content, doe));
        }
    }

    public ResultDocumentInstruction parseResultDocument(FlatNodeStore store, int elemId, ParseContext context) {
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

        String href = context.getAttribute(store, elemId, "href");
        if (href != null) href = href.trim();
        String format = context.getAttribute(store, elemId, "format");
        if (format != null) format = format.trim();
        String method = context.getAttribute(store, elemId, "method");
        if (method != null) method = method.trim();
        String indent = context.getAttribute(store, elemId, "indent");
        if (indent != null) indent = indent.trim();
        String omitXmlDecl = context.getAttribute(store, elemId, "omit-xml-declaration");
        if (omitXmlDecl != null) omitXmlDecl = omitXmlDecl.trim();
        String encoding = context.getAttribute(store, elemId, "encoding");
        if (encoding != null) encoding = encoding.trim();
        String byteOrderMark = context.getAttribute(store, elemId, "byte-order-mark");
        if (byteOrderMark != null) byteOrderMark = byteOrderMark.trim();
        String cdataSectionElements = context.getAttribute(store, elemId, "cdata-section-elements");
        if (cdataSectionElements != null) cdataSectionElements = cdataSectionElements.trim();
        String doctypePublic = context.getAttribute(store, elemId, "doctype-public");
        if (doctypePublic != null) doctypePublic = doctypePublic.trim();
        String doctypeSystem = context.getAttribute(store, elemId, "doctype-system");
        if (doctypeSystem != null) doctypeSystem = doctypeSystem.trim();
        String mediaType = context.getAttribute(store, elemId, "media-type");
        if (mediaType != null) mediaType = mediaType.trim();
        String standalone = context.getAttribute(store, elemId, "standalone");
        if (standalone != null) standalone = standalone.trim();
        String outputVersion = context.getAttribute(store, elemId, "output-version");
        if (outputVersion != null) outputVersion = outputVersion.trim();
        String useCharacterMaps = context.getAttribute(store, elemId, "use-character-maps");
        if (useCharacterMaps != null) useCharacterMaps = useCharacterMaps.trim();
        if (useCharacterMaps != null && !useCharacterMaps.contains("{")) {
            StringBuilder sb = new StringBuilder();
            for (String s : useCharacterMaps.split("\\s+")) {
                if (!s.isEmpty()) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(LoaderUtils.resolveQName(store, elemId, s));
                }
            }
            useCharacterMaps = sb.toString();
        }
        String undeclarePrefixes = context.getAttribute(store, elemId, "undeclare-prefixes");
        if (undeclarePrefixes != null) undeclarePrefixes = undeclarePrefixes.trim();
        if (undeclarePrefixes != null && !undeclarePrefixes.contains("{")) {
            LoaderUtils.normalizeOutputBoolean(undeclarePrefixes, "undeclare-prefixes");
        }
        String normalizationForm = context.getAttribute(store, elemId, "normalization-form");
        if (normalizationForm != null) normalizationForm = normalizationForm.trim();
        if (normalizationForm != null && !normalizationForm.contains("{")) {
            if (!"NFC".equalsIgnoreCase(normalizationForm) && !"NFD".equalsIgnoreCase(normalizationForm) && !"NFKC".equalsIgnoreCase(normalizationForm) && !"NFKD".equalsIgnoreCase(normalizationForm) && !"none".equalsIgnoreCase(normalizationForm)) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SESU0011", "Unsupported normalization-form: " + normalizationForm);
            }
        }
        String htmlVersion = context.getAttribute(store, elemId, "html-version");
        if (htmlVersion != null) htmlVersion = htmlVersion.trim();
        if (htmlVersion != null && !htmlVersion.contains("{")) {
            try {
                new java.math.BigDecimal(htmlVersion);
            } catch (NumberFormatException e) {
                throw new XsltStaticError("XTSE0020", "Invalid html-version: " + htmlVersion);
            }
        }
        String allowDuplicateNames = context.getAttribute(store, elemId, "allow-duplicate-names");
        if (allowDuplicateNames != null) allowDuplicateNames = allowDuplicateNames.trim();
        if (allowDuplicateNames != null && !allowDuplicateNames.contains("{")) {
            LoaderUtils.normalizeOutputBoolean(allowDuplicateNames, "allow-duplicate-names");
        }
        if (indent != null && !indent.contains("{")) {
            LoaderUtils.normalizeOutputBoolean(indent, "indent");
        }
        if (omitXmlDecl != null && !omitXmlDecl.contains("{")) {
            LoaderUtils.normalizeOutputBoolean(omitXmlDecl, "omit-xml-declaration");
        }
        if (byteOrderMark != null && !byteOrderMark.contains("{")) {
            LoaderUtils.normalizeOutputBoolean(byteOrderMark, "byte-order-mark");
        }
        String escapeUri = null;
        if (context.hasAttribute(store, elemId, "escape-uri-attributes")) {
            escapeUri = context.getAttribute(store, elemId, "escape-uri-attributes").trim();
            if (!escapeUri.contains("{")) {
                LoaderUtils.normalizeOutputBoolean(escapeUri, "escape-uri-attributes");
            }
        }
        String includeContentType = null;
        if (context.hasAttribute(store, elemId, "include-content-type")) {
            includeContentType = context.getAttribute(store, elemId, "include-content-type").trim();
            if (!includeContentType.contains("{")) {
                LoaderUtils.normalizeOutputBoolean(includeContentType, "include-content-type");
            }
        }
        if (doctypePublic != null && !doctypePublic.contains("{")) {
            if (!de.lyca.dagny.runtime.serializer.XmlSerializer.isValidPubid(doctypePublic)) {
                throw new XsltStaticError("XTSE0020", "Invalid doctype-public in xsl:result-document: " + doctypePublic);
            }
        }
        if (cdataSectionElements != null && !cdataSectionElements.contains("{")) {
            for (String s : cdataSectionElements.trim().split("\s+")) {
                if (!s.isEmpty()) {
                    LoaderUtils.resolveCdataQName(store, elemId, s);
                }
            }
        }
        String itemSeparator = context.getAttribute(store, elemId, "item-separator");
        if (itemSeparator != null) itemSeparator = itemSeparator.trim();
        String suppressIndentation = context.getAttribute(store, elemId, "suppress-indentation");
        if (suppressIndentation != null) suppressIndentation = suppressIndentation.trim();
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
        return new ResultDocumentInstruction(href, format, method, indent, omitXmlDecl, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, inScopeNamespaces, htmlVersion, allowDuplicateNames, undeclarePrefixes, normalizationForm, escapeUri, includeContentType, children, hrefTemplate, itemSeparator, suppressIndentation, LoaderUtils.getSourceLocation(store, elemId), optionTemplates);
    }

    private static void addOptionAvt(Map<String, AttributeValueTemplate> target, String key, String rawVal, String defaultNs, Map<String, String> inScopeNs) {
        AttributeValueTemplate avt = LoaderUtils.parseAvt(rawVal, defaultNs, inScopeNs);
        if (avt != null) {
            target.put(key, avt);
        }
    }

    public SequenceInstruction parseSequence(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());
        String select = context.getAttribute(store, elemId, "select");
        if (select != null) select = select.trim();
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), store.getInScopeNamespaces(elemId)) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE3185", "xsl:sequence cannot have both a select attribute and non-empty content");
        }
        return new SequenceInstruction(select, selectAst, children, LoaderUtils.getSourceLocation(store, elemId));
    }

    public CopyInstruction parseCopy(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "use-attribute-sets", "copy-namespaces", "inherit-namespaces", "validation", "type"), context.version(), context.attributeOverrides());
        boolean copyNamespaces = true;
        boolean inheritNamespaces = true;
        boolean copyAccumulators = false;
        String validation = null;
        String type = null;

        List<LoaderUtils.NodeAttribute> attrs = LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides());
        for (LoaderUtils.NodeAttribute attr : attrs) {
            String uri = attr.uri();
            String name = attr.localName() != null ? attr.localName() : attr.qName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                switch (name) {
                    case "copy-namespaces" -> copyNamespaces = LoaderUtils.parseBooleanAttribute(attr.value().trim(), "copy-namespaces");
                    case "inherit-namespaces" -> inheritNamespaces = LoaderUtils.parseBooleanAttribute(attr.value().trim(), "inherit-namespaces");
                    case "copy-accumulators" -> copyAccumulators = LoaderUtils.parseBooleanAttribute(attr.value().trim(), "copy-accumulators");
                    case "validation" -> {
                        validation = attr.value().trim();
                        LoaderUtils.validateValidationAttribute(validation, "xsl:copy");
                    }
                    case "type" -> type = attr.value().trim();
                }
            }
        }
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:copy");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:copy)");
        }

        String select = context.getAttribute(store, elemId, "select");
        if (select != null) select = select.trim();
        if (select == null && isInsideFunction(store, elemId) && !isInsideFocusSettingInstruction(store, elemId)) {
            throw new XsltTypeError("XTTE0945", "xsl:copy without select inside xsl:function has no context item");
        }
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String useAttrSetsStr = context.getAttribute(store, elemId, "use-attribute-sets");
        List<String> useAttributeSets = LoaderUtils.parseUseAttributeSets(useAttrSetsStr);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        return new CopyInstruction(select, selectAst, copyNamespaces, inheritNamespaces, copyAccumulators, useAttributeSets, children);
    }

    public static boolean isInsideFunction(FlatNodeStore store, int elemId) {
        int curr = store != null ? store.getParent(elemId) : NodeStore.NULL_NODE;
        while (curr != NodeStore.NULL_NODE && curr >= 0) {
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                String uri = store.getUri(curr);
                String local = store.getLocalName(curr);
                if (LoaderUtils.XSLT_NS.equals(uri) && "function".equals(local)) {
                    return true;
                }
            }
            curr = store.getParent(curr);
        }
        return false;
    }

    public static boolean isInsideFocusSettingInstruction(FlatNodeStore store, int elemId) {
        int curr = store != null ? store.getParent(elemId) : NodeStore.NULL_NODE;
        while (curr != NodeStore.NULL_NODE && curr >= 0) {
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                String uri = store.getUri(curr);
                String local = store.getLocalName(curr);
                if (LoaderUtils.XSLT_NS.equals(uri)) {
                    if ("for-each".equals(local) || "for-each-group".equals(local) || "iterate".equals(local)) {
                        return true;
                    }
                    if ("function".equals(local)) {
                        return false;
                    }
                }
            }
            curr = store.getParent(curr);
        }
        return false;
    }

    public CopyOfInstruction parseCopyOf(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "copy-namespaces", "copy-accumulators", "validation", "type"), context.version(), context.attributeOverrides());
        boolean copyNamespaces = true;
        boolean copyAccumulators = false;
        String validation = null;
        String type = null;

        List<LoaderUtils.NodeAttribute> attrs = LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides());
        for (LoaderUtils.NodeAttribute attr : attrs) {
            String uri = attr.uri();
            String name = attr.localName() != null ? attr.localName() : attr.qName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                switch (name) {
                    case "copy-namespaces" -> copyNamespaces = LoaderUtils.parseBooleanAttribute(attr.value().trim(), "copy-namespaces");
                    case "copy-accumulators" -> copyAccumulators = LoaderUtils.parseBooleanAttribute(attr.value().trim(), "copy-accumulators");
                    case "validation" -> {
                        validation = attr.value().trim();
                        LoaderUtils.validateValidationAttribute(validation, "xsl:copy-of");
                    }
                    case "type" -> type = attr.value().trim();
                }
            }
        }
        if (!context.hasAttribute(store, elemId, "select")) {
            throw new XsltStaticError("XTSE0010", "xsl:copy-of requires a select attribute");
        }
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:copy-of");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:copy-of)");
        }

        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (!children.isEmpty()) {
            throw new XsltStaticError("XTSE0260", "xsl:copy-of element must be empty");
        }

        String select = context.getAttribute(store, elemId, "select").trim();
        XPathNode selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        return new CopyOfInstruction(select, selectAst, copyNamespaces, copyAccumulators);
    }

    private NamespaceAliasDefinition findApplicableAlias(ParseContext context, String prefix, String uri) {
        if (context == null || context.namespaceAliases() == null || context.namespaceAliases().isEmpty()) {
            return null;
        }
        NamespaceAliasDefinition best = null;
        for (NamespaceAliasDefinition alias : context.namespaceAliases()) {
            boolean match = (prefix != null && !prefix.isEmpty() && prefix.equals(alias.stylesheetPrefix()))
                    || (uri != null && !uri.isEmpty() && uri.equals(alias.stylesheetUri()));
            if (match) {
                if (best == null || alias.importPrecedence() > best.importPrecedence()) {
                    best = alias;
                } else if (alias.importPrecedence() == best.importPrecedence()) {
                    if (!Objects.equals(alias.resultUri(), best.resultUri())) {
                        throw new XsltStaticError("XTSE0810", "Conflicting namespace-alias declarations with same import precedence");
                    }
                }
            }
        }
        return best;
    }

    public Map<String, String> getLiteralResultNamespaces(FlatNodeStore store, int elemId, ParseContext context) {
        Map<String, String> nsMap = store.getInScopeNamespaces(elemId);
        Set<String> excludedPrefixes = new HashSet<>();

        int curr = elemId;
        while (curr != NodeStore.NULL_NODE && curr >= 0) {
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                String excl = null;
                if (LoaderUtils.XSLT_NS.equals(store.getUri(curr))) {
                    excl = context.getAttribute(store, curr, "exclude-result-prefixes");
                } else {
                    excl = context.getAttribute(store, curr, LoaderUtils.XSLT_NS, "exclude-result-prefixes");
                    if (excl == null) {
                        excl = context.getAttribute(store, curr, "xsl:exclude-result-prefixes");
                    }
                }
                if (excl != null) {
                    LoaderUtils.validateExcludeResultPrefixes(store, curr, excl);
                    for (String p : excl.trim().split("\\s+")) {
                        if ("#all".equals(p)) {
                            Map<String, String> currInScope = store.getInScopeNamespaces(curr);
                            if (currInScope != null) {
                                for (String prefix : currInScope.keySet()) {
                                    if (!prefix.isEmpty()) {
                                        excludedPrefixes.add(prefix);
                                    }
                                }
                            }
                        } else if ("#default".equals(p)) {
                            excludedPrefixes.add("");
                        } else if (!p.isEmpty()) {
                            excludedPrefixes.add(p);
                        }
                    }
                }
                String ext = null;
                if (LoaderUtils.XSLT_NS.equals(store.getUri(curr))) {
                    ext = context.getAttribute(store, curr, "extension-element-prefixes");
                } else {
                    ext = context.getAttribute(store, curr, LoaderUtils.XSLT_NS, "extension-element-prefixes");
                    if (ext == null) {
                        ext = context.getAttribute(store, curr, "xsl:extension-element-prefixes");
                    }
                }
                if (ext != null) {
                    for (String p : ext.trim().split("\\s+")) {
                        if ("#default".equals(p)) {
                            excludedPrefixes.add("");
                        } else if (!p.isEmpty()) {
                            excludedPrefixes.add(p);
                        }
                    }
                }
            }
            curr = store.getParent(curr);
        }

        Map<String, String> result = new HashMap<>();
        String elemPrefix = store.getPrefix(elemId) != null ? store.getPrefix(elemId) : "";
        Set<String> usedPrefixes = new HashSet<>();
        usedPrefixes.add(elemPrefix);
        List<LoaderUtils.NodeAttribute> attrs = LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides());
        for (LoaderUtils.NodeAttribute attr : attrs) {
            if (attr.prefix() != null && !attr.prefix().isEmpty() && !"xmlns".equals(attr.prefix())) {
                usedPrefixes.add(attr.prefix());
            }
        }
        for (var entry : nsMap.entrySet()) {
            String p = entry.getKey();
            String u = entry.getValue();

            NamespaceAliasDefinition alias = findApplicableAlias(context, p, u);
            if (alias != null) {
                String resPrefix = alias.resultPrefix() != null ? alias.resultPrefix() : "";
                String resUri = alias.resultUri() != null ? alias.resultUri() : "";
                result.put(resPrefix, resUri);
                continue;
            }

            if (LoaderUtils.XSLT_NS.equals(u)) {
                continue;
            }
            if (excludedPrefixes.contains(p) && !usedPrefixes.contains(p)) {
                continue;
            }
            result.put(p, u);
        }
        return result;
    }

    public NumberInstruction parseNumber(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("value", "select", "level", "count", "from", "format", "lang", "letter-value", "ordinal", "start-at", "grouping-separator", "grouping-size"), context.version(), context.attributeOverrides());

        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                throw new XsltStaticError("XTSE0010", "<xsl:number> must not contain child elements");
            } else if (kind == NodeKind.TEXT) {
                if (!context.getText(store, c).isBlank()) {
                    throw new XsltStaticError("XTSE0010", "<xsl:number> must not contain text content");
                }
            }
        }

        String value = context.hasAttribute(store, elemId, "value") ? context.getAttribute(store, elemId, "value").trim() : null;
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        String level = context.hasAttribute(store, elemId, "level") ? context.getAttribute(store, elemId, "level").trim() : "single";
        String count = context.hasAttribute(store, elemId, "count") ? context.getAttribute(store, elemId, "count").trim() : null;
        String from = context.hasAttribute(store, elemId, "from") ? context.getAttribute(store, elemId, "from").trim() : null;

        if (value != null) {
            if (select != null || context.hasAttribute(store, elemId, "level") || count != null || from != null) {
                throw new XsltStaticError("XTSE0975", "If 'value' is present on <xsl:number>, none of 'select', 'level', 'count', or 'from' may be specified");
            }
        }

        if (context.hasAttribute(store, elemId, "level") && !("single".equals(level) || "multiple".equals(level) || "any".equals(level))) {
            throw new XsltStaticError("XTSE0020", "Invalid 'level' attribute on <xsl:number>: " + level);
        }

        String format = context.hasAttribute(store, elemId, "format") ? context.getAttribute(store, elemId, "format") : "1";
        String lang = context.hasAttribute(store, elemId, "lang") ? context.getAttribute(store, elemId, "lang").trim() : null;
        String letterValue = context.hasAttribute(store, elemId, "letter-value") ? context.getAttribute(store, elemId, "letter-value").trim() : null;
        String ordinal = context.hasAttribute(store, elemId, "ordinal") ? context.getAttribute(store, elemId, "ordinal").trim() : null;
        String startAt = context.hasAttribute(store, elemId, "start-at") ? context.getAttribute(store, elemId, "start-at").trim() : null;
        String groupingSeparator = context.hasAttribute(store, elemId, "grouping-separator") ? context.getAttribute(store, elemId, "grouping-separator") : null;
        String groupingSize = context.hasAttribute(store, elemId, "grouping-size") ? context.getAttribute(store, elemId, "grouping-size").trim() : null;

        if (startAt != null && !startAt.contains("{")) {
            if (startAt.isBlank()) {
                throw new XsltStaticError("XTSE0020", "Attribute 'start-at' on <xsl:number> must not be empty");
            }
            String[] tokens = startAt.trim().split("\\s+");
            for (String tok : tokens) {
                if (!tok.matches("^[+-]?\\d+$")) {
                    throw new XsltStaticError("XTSE0020", "Attribute 'start-at' on <xsl:number> must be a whitespace-separated list of integers: " + startAt);
                }
            }
        }

        if (lang != null && !lang.contains("{")) {
            if (!lang.isEmpty() && !lang.matches("^[a-zA-Z]{1,8}(-[a-zA-Z0-9]{1,8})*$")) {
                throw new XsltStaticError("XTSE0020", "Attribute 'lang' on <xsl:number> must be a valid language code: " + lang);
            }
        }

        boolean backwardsCompatible = false;
        try {
            backwardsCompatible = Double.parseDouble(context.version()) < 2.0;
        } catch (Exception ignored) {}

        boolean isXslt30 = true;
        if (context.version() != null) {
            try {
                isXslt30 = Double.parseDouble(context.version()) >= 3.0;
            } catch (Exception ignored) {}
        }
        XPathNode countAst = null;
        if (count != null) {
            StaticChecker.validatePatternStaticWhole(count, isXslt30);
            try {
                countAst = XPathParser.parse(count, context.xpathDefaultNamespace(), store.getInScopeNamespaces(elemId));
            } catch (XsltStaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax in count attribute: " + count, e);
                }
                throw e;
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax in count attribute: " + count, e);
            }
            StaticChecker.validateMatchPatternAst(countAst, isXslt30);
            StaticChecker.checkPatternFunctionsOnly(countAst);
        }
        XPathNode fromAst = null;
        if (from != null) {
            StaticChecker.validatePatternStaticWhole(from, isXslt30);
            try {
                fromAst = XPathParser.parse(from, context.xpathDefaultNamespace(), store.getInScopeNamespaces(elemId));
            } catch (XsltStaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax in from attribute: " + from, e);
                }
                throw e;
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax in from attribute: " + from, e);
            }
            StaticChecker.validateMatchPatternAst(fromAst, isXslt30);
            StaticChecker.checkPatternFunctionsOnly(fromAst);
        }
        XPathNode valueAst = value != null ? LoaderUtils.parseXPath(value, context.xpathDefaultNamespace(), context.namespaces()) : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
        String defaultNs = context.xpathDefaultNamespace();
        AttributeValueTemplate formatTemplate = LoaderUtils.parseAvt(format, defaultNs, inScopeNs);
        AttributeValueTemplate langTemplate = LoaderUtils.parseAvt(lang, defaultNs, inScopeNs);
        AttributeValueTemplate letterValueTemplate = LoaderUtils.parseAvt(letterValue, defaultNs, inScopeNs);
        AttributeValueTemplate ordinalTemplate = LoaderUtils.parseAvt(ordinal, defaultNs, inScopeNs);
        AttributeValueTemplate startAtTemplate = LoaderUtils.parseAvt(startAt, defaultNs, inScopeNs);
        AttributeValueTemplate groupingSeparatorTemplate = LoaderUtils.parseAvt(groupingSeparator, defaultNs, inScopeNs);
        AttributeValueTemplate groupingSizeTemplate = LoaderUtils.parseAvt(groupingSize, defaultNs, inScopeNs);
        return new NumberInstruction(value, valueAst, select, selectAst, level, count, countAst, from, fromAst,
                format, lang, letterValue, ordinal, startAt, groupingSeparator, groupingSize, backwardsCompatible,
                formatTemplate, langTemplate, letterValueTemplate, ordinalTemplate, startAtTemplate, groupingSeparatorTemplate, groupingSizeTemplate);
    }

    public WherePopulatedInstruction parseWherePopulated(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        return new WherePopulatedInstruction(children);
    }

    public SourceDocumentInstruction parseSourceDocument(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("href", "streamable", "use-accumulators", "validation", "type"), context.version(), context.attributeOverrides());

        if (!context.hasAttribute(store, elemId, "href")) {
            throw new XsltStaticError("XTSE0010", "xsl:source-document requires an href attribute");
        }
        String href = context.getAttribute(store, elemId, "href").trim();

        String streamable = context.hasAttribute(store, elemId, "streamable") ? context.getAttribute(store, elemId, "streamable").trim() : "no";
        if (!Set.of("yes", "no", "true", "false", "1", "0").contains(streamable)) {
            throw new XsltStaticError("XTSE0020", "Invalid boolean value for streamable on xsl:source-document: " + streamable);
        }

        String validation = context.hasAttribute(store, elemId, "validation") ? context.getAttribute(store, elemId, "validation").trim() : null;
        if (validation != null) {
            LoaderUtils.validateValidationAttribute(validation, "xsl:source-document");
        }
        String type = context.hasAttribute(store, elemId, "type") ? context.getAttribute(store, elemId, "type").trim() : null;
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:source-document");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:source-document)");
        }

        String useAccumulators = context.hasAttribute(store, elemId, "use-accumulators") ? context.getAttribute(store, elemId, "use-accumulators").trim() : null;
        if (useAccumulators != null && !useAccumulators.isEmpty()) {
            Set<String> decAccs = context.declaredAccumulators() != null ? context.declaredAccumulators() : Set.of();
            Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
            for (String token : useAccumulators.split("\\s+")) {
                if (token.isEmpty() || "#all".equals(token) || "#none".equals(token)) continue;
                String qnameKey;
                if (token.startsWith("Q{")) {
                    qnameKey = token;
                } else if (token.contains(":")) {
                    String p = token.substring(0, token.indexOf(':'));
                    String l = token.substring(token.indexOf(':') + 1);
                    String u = inScopeNs.get(p);
                    if (u == null) {
                        throw new XsltStaticError("XTSE0280", "Undeclared prefix in use-accumulators: " + p);
                    }
                    qnameKey = "Q{" + u + "}" + l;
                } else {
                    qnameKey = token;
                }
                if (!decAccs.contains(qnameKey) && !decAccs.contains(token)) {
                    throw new XsltStaticError("XTSE0130", "Accumulator '" + token + "' in use-accumulators is not declared");
                }
            }
        }
        String baseUri = store.getBaseUri(elemId);
        if (baseUri == null || baseUri.isEmpty()) {
            baseUri = context.baseUri();
        }
        List<XsltInstruction> fallbacks = instructionBuilder.extractFallbacks(store, elemId, context);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);

        AttributeValueTemplate hrefTemplate = LoaderUtils.parseAvt(href, context.xpathDefaultNamespace(), context.namespaces());
        return new SourceDocumentInstruction(href, baseUri, streamable, useAccumulators, validation, type, children, fallbacks, hrefTemplate);
    }

    public OnEmptyInstruction parseOnEmpty(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.insideConditionalConstructor()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-empty cannot be contained within another xsl:on-empty or xsl:on-non-empty instruction");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        ParseContext condCtx = context.withInsideConditionalConstructor(true);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, condCtx);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-empty cannot have both a select attribute and non-empty content");
        }
        return new OnEmptyInstruction(select, selectAst, children);
    }

    public OnNonEmptyInstruction parseOnNonEmpty(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.insideConditionalConstructor()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-non-empty cannot be contained within another xsl:on-empty or xsl:on-non-empty instruction");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        ParseContext condCtx = context.withInsideConditionalConstructor(true);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, condCtx);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-non-empty cannot have both a select attribute and non-empty content");
        }
        return new OnNonEmptyInstruction(select, selectAst, children);
    }

    public CommentInstruction parseComment(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0940", "xsl:comment cannot have both a select attribute and non-empty content");
        }
        return new CommentInstruction(select, selectAst, children);
    }

    public ProcessingInstructionInstruction parseProcessingInstruction(FlatNodeStore store, int elemId, ParseContext context) {
        if (!context.hasAttribute(store, elemId, "name")) {
            throw new XsltStaticError("XTSE0020", "Missing required attribute 'name' on <xsl:processing-instruction>");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "select"), context.version(), context.attributeOverrides());

        String rawName = context.getAttribute(store, elemId, "name");
        String name = rawName != null ? rawName.trim() : "";
        if (!name.contains("{")) {
            if (!LoaderUtils.isValidNCName(name) || "xml".equalsIgnoreCase(name)) {
                throw new XsltDynamicError("XTDE0890", "Invalid processing instruction name: " + name);
            }
        }

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0880", "xsl:processing-instruction cannot have both a select attribute and non-empty content");
        }
        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
        AttributeValueTemplate nameTemplate = LoaderUtils.parseAvt(name, context.xpathDefaultNamespace(), inScopeNs);
        return new ProcessingInstructionInstruction(name, select, selectAst, children, nameTemplate);
    }

    public ElementInstruction parseElement(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.hasAttribute(store, elemId, "type")) {
            throw new XsltStaticError("XTSE1660", "Schema-aware type attribute is not supported: " + context.getAttribute(store, elemId, "type"));
        }
        if (context.hasAttribute(store, elemId, "validation")) {
            LoaderUtils.validateValidationAttribute(context.getAttribute(store, elemId, "validation"), "xsl:element");
        }
        if (!context.hasAttribute(store, elemId, "name")) {
            throw new XsltStaticError("XTSE0020", "Missing required attribute 'name' on <xsl:element>");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "namespace", "inherit-namespaces", "use-attribute-sets", "type", "validation"), context.version(), context.attributeOverrides());

        if (context.hasAttribute(store, elemId, "inherit-namespaces")) {
            String inh = context.getAttribute(store, elemId, "inherit-namespaces").trim();
            if (!"yes".equals(inh) && !"no".equals(inh) && !"true".equals(inh) && !"false".equals(inh) && !"1".equals(inh) && !"0".equals(inh)) {
                throw new XsltStaticError("XTSE0020", "Invalid value for inherit-namespaces: " + inh);
            }
        }

        String name = context.getAttribute(store, elemId, "name").trim();
        String ns = context.hasAttribute(store, elemId, "namespace") ? context.getAttribute(store, elemId, "namespace").trim() : null;

        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
        String defaultNs = context.xpathDefaultNamespace();

        if (!name.contains("{")) {
            if (!LoaderUtils.isValidQName(name)) {
                throw new XsltDynamicError("XTDE0820", "Invalid QName in xsl:element name: " + name);
            }
            if (name.startsWith("xmlns:")) {
                throw new XsltDynamicError("XTDE0830", "xsl:element name cannot start with 'xmlns:'");
            }
            if (name.contains(":") && ns == null) {
                String prefix = name.substring(0, name.indexOf(':'));
                if (!inScopeNs.containsKey(prefix)) {
                    throw new XsltDynamicError("XTDE0830", "Undeclared prefix in xsl:element name: " + prefix);
                }
            }
        }

        List<String> useAttributeSets = LoaderUtils.parseUseAttributeSets(context.getAttribute(store, elemId, "use-attribute-sets"));
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        AttributeValueTemplate nameTemplate = LoaderUtils.parseAvt(name, defaultNs, inScopeNs);
        AttributeValueTemplate nsTemplate = LoaderUtils.parseAvt(ns, defaultNs, inScopeNs);
        return new ElementInstruction(LoaderUtils.INSTRUCTION_ID_COUNTER.getAndIncrement(), name, ns, inScopeNs, defaultNs, useAttributeSets, children, nameTemplate, nsTemplate);
    }

    public AttributeInstruction parseAttribute(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.hasAttribute(store, elemId, "type")) {
            throw new XsltStaticError("XTSE1660", "Schema-aware type attribute is not supported: " + context.getAttribute(store, elemId, "type"));
        }
        if (context.hasAttribute(store, elemId, "validation")) {
            LoaderUtils.validateValidationAttribute(context.getAttribute(store, elemId, "validation"), "xsl:attribute");
        }
        if (!context.hasAttribute(store, elemId, "name")) {
            throw new XsltStaticError("XTSE0020", "Missing required attribute 'name' on <xsl:attribute>");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "namespace", "select", "separator", "type", "validation"), context.version(), context.attributeOverrides());

        String name = context.getAttribute(store, elemId, "name").trim();
        String ns = context.hasAttribute(store, elemId, "namespace") ? context.getAttribute(store, elemId, "namespace").trim() : null;
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;

        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);

        if (!name.contains("{")) {
            if (!LoaderUtils.isValidQName(name)) {
                throw new XsltDynamicError("XTDE0850", "Invalid QName in xsl:attribute name: " + name);
            }
            if (name.equals("xmlns") || name.startsWith("xmlns:")) {
                throw new XsltDynamicError("XTDE0855", "xsl:attribute name cannot be 'xmlns' or start with 'xmlns:'");
            }
            if (name.contains(":") && ns == null) {
                String prefix = name.substring(0, name.indexOf(':'));
                if (!"xml".equals(prefix) && !inScopeNs.containsKey(prefix)) {
                    throw new XsltDynamicError("XTDE0860", "Undeclared prefix in xsl:attribute name: " + prefix);
                }
            }
        }

        String separator = context.hasAttribute(store, elemId, "separator") ? context.getAttribute(store, elemId, "separator") : (select != null ? " " : "");
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        AttributeValueTemplate nameTemplate = LoaderUtils.parseAvt(name, context.xpathDefaultNamespace(), inScopeNs);
        AttributeValueTemplate nsTemplate = LoaderUtils.parseAvt(ns, context.xpathDefaultNamespace(), inScopeNs);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0840", LoaderUtils.getSourceLocation(store, elemId), "xsl:attribute cannot have both select attribute and non-empty content");
        }
        AttributeValueTemplate separatorTemplate = LoaderUtils.parseAvt(separator, context.xpathDefaultNamespace(), inScopeNs);
        return new AttributeInstruction(LoaderUtils.INSTRUCTION_ID_COUNTER.getAndIncrement(), name, ns, inScopeNs, select, selectAst, children, separator, nameTemplate, nsTemplate, separatorTemplate);
    }

    public XsltInstruction parseText(FlatNodeStore store, int elemId, ParseContext context) {
        List<XsltInstruction> list = new ArrayList<>();
        parseTextInto(store, elemId, list, context);
        if (list.isEmpty()) return new TextInstruction("", false);
        if (list.size() == 1) return list.get(0);
        return new SequenceInstruction(null, null, list);
    }

    public ValueOfInstruction parseValueOf(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "separator", "disable-output-escaping"), context.version(), context.attributeOverrides());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        boolean doe = false;
        if (context.hasAttribute(store, elemId, "disable-output-escaping")) {
            String val = context.getAttribute(store, elemId, "disable-output-escaping").trim();
            doe = LoaderUtils.parseDisableOutputEscaping(val);
        }
        String separator = context.hasAttribute(store, elemId, "separator") ? context.getAttribute(store, elemId, "separator") : (select != null ? " " : "");

        List<XsltInstruction> body = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                body.add(instructionBuilder.parseInstruction(store, c, context));
            } else if (kind == NodeKind.TEXT) {
                addTextNode(store, c, body, context);
            }
        }
        if (select != null && !body.isEmpty()) {
            boolean onlyFallback = true;
            for (XsltInstruction childInst : body) {
                if (!(childInst instanceof FallbackInstruction)) {
                    onlyFallback = false;
                    break;
                }
            }
            if (!onlyFallback) {
                throw new XsltStaticError("XTSE0870", "xsl:value-of cannot have both a select attribute and non-fallback children");
            }
        }

        Boolean backwardsCompatible = null;
        if (context.hasAttribute(store, elemId, "version")) {
            String elemVer = context.getAttribute(store, elemId, "version").trim();
            try {
                backwardsCompatible = Double.parseDouble(elemVer) < 2.0;
            } catch (Exception ignored) {}
        }
        AttributeValueTemplate separatorTemplate = LoaderUtils.parseAvt(separator, context.xpathDefaultNamespace(), context.namespaces());
        return new ValueOfInstruction(select, selectAst, doe, separator, body, LoaderUtils.getInScopeDefaultCollation(store, elemId), context.baseUri(), backwardsCompatible, separatorTemplate);
    }

    public LiteralResultElement parseLiteralResultElement(FlatNodeStore store, int elemId, ParseContext context) {
        String prefix = store.getPrefix(elemId);
        String localName = store.getLocalName(elemId);
        String uri = store.getUri(elemId);

        NamespaceAliasDefinition elemAlias = findApplicableAlias(context, prefix, uri);
        if (elemAlias != null) {
            prefix = elemAlias.resultPrefix().isEmpty() ? null : elemAlias.resultPrefix();
            uri = elemAlias.resultUri();
        }

        List<String> useAttributeSets = List.of();
        Map<String, AttributeValueTemplate> attributes = new LinkedHashMap<>();
        List<LoaderUtils.NodeAttribute> attrs = LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides());
        for (LoaderUtils.NodeAttribute attr : attrs) {
            if (attr.qName().startsWith("xmlns")) {
                continue;
            }
            if (LoaderUtils.XSLT_NS.equals(attr.uri()) || attr.qName().startsWith("xsl:")) {
                String local = attr.localName() != null ? attr.localName() :
                        (attr.qName().startsWith("xsl:") ? attr.qName().substring(4) : attr.qName());
                if ("use-attribute-sets".equals(local)) {
                    useAttributeSets = LoaderUtils.parseUseAttributeSets(attr.value());
                    continue;
                }
                if ("default-validation".equals(local) || "validation".equals(local)) {
                    LoaderUtils.validateValidationAttribute(attr.value(), "xsl:" + local);
                    continue;
                }
                if ("type".equals(local)) {
                    throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (xsl:type on literal result element)");
                }
                if ("inherit-namespaces".equals(local)) {
                    LoaderUtils.parseBooleanAttribute(attr.value().trim(), "xsl:inherit-namespaces");
                    continue;
                }
                if ("exclude-result-prefixes".equals(local)) {
                    LoaderUtils.validateExcludeResultPrefixes(store, elemId, attr.value());
                    continue;
                }
                if ("expand-text".equals(local) || "xpath-default-namespace".equals(local) ||
                        "default-mode".equals(local) || "default-collation".equals(local) ||
                        "version".equals(local) ||
                        "extension-element-prefixes".equals(local) || "use-when".equals(local) ||
                        "on-empty".equals(local)) {
                    continue;
                }
                if (LoaderUtils.isForwardsCompatible(store, elemId, context.version(), context.attributeOverrides())) {
                    continue;
                }
                throw new XsltStaticError("XTSE0805", "Unknown XSLT attribute on literal result element: " + attr.qName());
            }
            String attrName = attr.qName();
            String attrPrefix = attr.prefix();
            String attrUri = attr.uri();
            NamespaceAliasDefinition attrAlias = findApplicableAlias(context, attrPrefix, attrUri);
            if (attrAlias != null) {
                String local = attr.localName() != null ? attr.localName() : attrName;
                attrName = attrAlias.resultPrefix().isEmpty() ? local : attrAlias.resultPrefix() + ":" + local;
            }
            attributes.put(attrName, AttributeValueTemplate.parse(attr.value(), context.xpathDefaultNamespace(), store.getInScopeNamespaces(elemId)));
        }

        Map<String, String> inScopeNs = getLiteralResultNamespaces(store, elemId, context);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        Boolean backwardsCompatible = null;
        String elemVer = LoaderUtils.extractVersion(store, elemId, context.attributeOverrides());
        if (elemVer != null && !elemVer.isEmpty()) {
            try {
                backwardsCompatible = Double.parseDouble(elemVer) < 2.0;
            } catch (Exception ignored) {}
        }
        return new LiteralResultElement(prefix, localName, uri, useAttributeSets, attributes, inScopeNs, children, LoaderUtils.getInScopeDefaultCollation(store, elemId), context.baseUri(), backwardsCompatible);
    }

    public NamespaceInstruction parseNamespace(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "select"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "name")) {
            throw new XsltStaticError("XTSE0020", "Missing name attribute on xsl:namespace");
        }
        String name = context.getAttribute(store, elemId, "name").trim();
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0910", "xsl:namespace cannot have both a select attribute and non-fallback children");
        }
        if (!name.contains("{")) {
            if ("xmlns".equals(name) || (!name.isEmpty() && !LoaderUtils.isValidNCName(name))) {
                throw new XsltDynamicError("XTDE0920", "Invalid namespace name: " + name);
            }
        }
        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
        XPathNode selectAst = (select != null && !select.isEmpty()) ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), inScopeNs) : null;
        AttributeValueTemplate nameTemplate = LoaderUtils.parseAvt(name, context.xpathDefaultNamespace(), inScopeNs);
        return new NamespaceInstruction(name, select, selectAst, children, nameTemplate);
    }

    public DocumentInstruction parseDocument(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("validation", "type"), context.version(), context.attributeOverrides());
        String validation = context.hasAttribute(store, elemId, "validation") ? context.getAttribute(store, elemId, "validation").trim() : null;
        if (validation != null) {
            LoaderUtils.validateValidationAttribute(validation, "xsl:document");
        }
        String type = context.hasAttribute(store, elemId, "type") ? context.getAttribute(store, elemId, "type").trim() : null;
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:document");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:document)");
        }
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        return new DocumentInstruction(validation, type, children);
    }

    public MapInstruction parseMap(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        return new MapInstruction(children);
    }

    public MapEntryInstruction parseMapEntry(FlatNodeStore store, int elemId, ParseContext context) {
        if (!context.hasAttribute(store, elemId, "key")) {
            throw new XsltStaticError("XTSE0020", "xsl:map-entry must have a key attribute");
        }
        String key = context.getAttribute(store, elemId, "key").trim();
        if (key.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "key attribute on xsl:map-entry cannot be empty");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("key", "select"), context.version(), context.attributeOverrides());
        XPathNode keyAst = LoaderUtils.parseXPath(key, context.xpathDefaultNamespace(), context.namespaces());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE3280", "xsl:map-entry cannot have both select attribute and sequence constructor content");
        }
        return new MapEntryInstruction(key, keyAst, select, selectAst, children);
    }

    public AnalyzeStringInstruction parseAnalyzeString(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "regex", "flags"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "select")) {
            throw new XsltStaticError("XTSE0020", "xsl:analyze-string requires a select attribute");
        }
        String select = context.getAttribute(store, elemId, "select").trim();
        if (select.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "xsl:analyze-string requires a select attribute");
        }
        if (!context.hasAttribute(store, elemId, "regex")) {
            throw new XsltStaticError("XTSE0020", "xsl:analyze-string requires a regex attribute");
        }
        String regex = context.getAttribute(store, elemId, "regex");
        String flags = context.hasAttribute(store, elemId, "flags") ? context.getAttribute(store, elemId, "flags") : null;
        XPathNode selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());

        List<XsltInstruction> matching = null;
        List<XsltInstruction> nonMatching = null;
        List<XsltInstruction> fallbacks = new ArrayList<>();

        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                String uri = store.getUri(c);
                String local = store.getLocalName(c);

                if (LoaderUtils.XSLT_NS.equals(uri)) {
                    if ("matching-substring".equals(local)) {
                        if (matching != null) {
                            throw new XsltStaticError("XTSE0010", "xsl:analyze-string can have at most one xsl:matching-substring");
                        }
                        if (nonMatching != null) {
                            throw new XsltStaticError("XTSE0010", "xsl:matching-substring must precede xsl:non-matching-substring");
                        }
                        if (!fallbacks.isEmpty()) {
                            throw new XsltStaticError("XTSE0010", "xsl:matching-substring cannot appear after xsl:fallback");
                        }
                        matching = instructionBuilder.parseInstructionList(store, c, context);
                    } else if ("non-matching-substring".equals(local)) {
                        if (nonMatching != null) {
                            throw new XsltStaticError("XTSE0010", "xsl:analyze-string can have at most one xsl:non-matching-substring");
                        }
                        if (!fallbacks.isEmpty()) {
                            throw new XsltStaticError("XTSE0010", "xsl:non-matching-substring cannot appear after xsl:fallback");
                        }
                        nonMatching = instructionBuilder.parseInstructionList(store, c, context);
                    } else if ("fallback".equals(local)) {
                        fallbacks.add(new FallbackInstruction(instructionBuilder.parseInstructionList(store, c, context)));
                    } else {
                        throw new XsltStaticError("XTSE0010", "Invalid child element of xsl:analyze-string: " + local);
                    }
                } else {
                    throw new XsltStaticError("XTSE0010", "Invalid child element of xsl:analyze-string: " + store.getQName(c));
                }
            } else if (kind == NodeKind.TEXT) {
                String textVal = context.getText(store, c);
                if (textVal != null && !textVal.isBlank()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed in xsl:analyze-string");
                }
            }
        }

        if (matching == null && nonMatching == null) {
            throw new XsltStaticError("XTSE1130", "xsl:analyze-string must have at least one xsl:matching-substring or xsl:non-matching-substring");
        }

        AttributeValueTemplate regexTemplate = LoaderUtils.parseAvt(regex, context.xpathDefaultNamespace(), context.namespaces());
        AttributeValueTemplate flagsTemplate = LoaderUtils.parseAvt(flags, context.xpathDefaultNamespace(), context.namespaces());
        return new AnalyzeStringInstruction(select, selectAst, regex, flags,
                matching != null ? matching : List.of(),
                nonMatching != null ? nonMatching : List.of(),
                fallbacks,
                regexTemplate, flagsTemplate);
    }
}
