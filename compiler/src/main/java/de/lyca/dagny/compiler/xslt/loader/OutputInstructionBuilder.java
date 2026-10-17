package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.*;


import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.w3c.dom.Attr;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.*;

public class OutputInstructionBuilder {
    private final InstructionBuilder instructionBuilder;

    public OutputInstructionBuilder(InstructionBuilder instructionBuilder) {
        this.instructionBuilder = instructionBuilder;
    }

    public InstructionBuilder getInstructionBuilder() {
        return instructionBuilder;
    }

public void expandTvtInto(Node node, String raw, List<XsltInstruction> instructions, boolean doe, ParseContext context) {
        if (raw == null || raw.isEmpty()) return;
        int len = raw.length();
        int i = 0;
        StringBuilder currentText = new StringBuilder();

        while (i < len) {
            char c = raw.charAt(i);
            if (c == '{') {
                if (i + 1 < len && raw.charAt(i + 1) == '{') {
                    currentText.append('{');
                    i += 2;
                } else {
                    if (!currentText.isEmpty()) {
                        instructions.add(doe ? new TextInstruction(currentText.toString(), true)
                                             : new LiteralText(currentText.toString(), LoaderUtils.isPreserveSpace(node)));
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
                        if (node != null) {
                            Node sib = node.getNextSibling();
                            while (sib != null) {
                                if (sib.getNodeType() == Node.ELEMENT_NODE) {
                                    throw new XsltStaticError("XTSE0350", "Elements are not allowed inside text value templates: " + raw);
                                }
                                sib = sib.getNextSibling();
                            }
                        }
                        throw new XsltStaticError("XTSE0020", "Unclosed '{' in text value template: " + raw);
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
                    throw new XsltStaticError("XTSE0020", "Unmatched '}' in text value template: " + raw);
                }
            } else {
                currentText.append(c);
                i++;
            }
        }
        if (!currentText.isEmpty()) {
            instructions.add(doe ? new TextInstruction(currentText.toString(), true)
                                 : new LiteralText(currentText.toString(), LoaderUtils.isPreserveSpace(node)));
        }
    }

public void addTextNode(Node node, List<XsltInstruction> instructions, ParseContext context) {
        String text = node.getNodeValue();
        if (!text.isBlank() || LoaderUtils.isPreserveSpace(node)) {
            if (node.getNodeType() == Node.TEXT_NODE && Boolean.TRUE.equals(context.expandText())) {
                expandTvtInto(node, text, instructions, false, context);
            } else {
                instructions.add(new LiteralText(text));
            }
        }
    }

public void parseTextInto(Element elem, List<XsltInstruction> instructions, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(elem, Set.of("disable-output-escaping"), context.version());
        NodeList textChildren = elem.getChildNodes();
        for (int i = 0; i < textChildren.getLength(); i++) {
            if (textChildren.item(i).getNodeType() == Node.ELEMENT_NODE) {
                throw new XsltStaticError("XTSE0010", "Element <" + textChildren.item(i).getNodeName() + "> is not permitted inside xsl:text");
            }
        }
        boolean doe = false;
        if (elem.hasAttribute("disable-output-escaping")) {
            String val = elem.getAttribute("disable-output-escaping").trim();
            doe = LoaderUtils.parseDisableOutputEscaping(val);
        }

        boolean expandText = Boolean.TRUE.equals(context.expandText());
        if (elem.hasAttribute("expand-text")) {
            String val = elem.getAttribute("expand-text").trim();
            expandText = LoaderUtils.parseExpandTextValue(val);
        } else if (elem.hasAttributeNS(LoaderUtils.XSLT_NS, "expand-text")) {
            String val = elem.getAttributeNS(LoaderUtils.XSLT_NS, "expand-text").trim();
            expandText = LoaderUtils.parseExpandTextValue(val);
        } else if (elem.hasAttribute("xsl:expand-text")) {
            String val = elem.getAttribute("xsl:expand-text").trim();
            expandText = LoaderUtils.parseExpandTextValue(val);
        }

        String content = elem.getTextContent();
        if (expandText) {
            expandTvtInto(elem, content, instructions, doe, context);
        } else {
            instructions.add(new TextInstruction(content, doe));
        }
    }

public ResultDocumentInstruction parseResultDocument(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                if (!LoaderUtils.ALLOWED_RESULT_DOC_ATTRS.contains(name)) {
                    throw new XsltStaticError("XTSE0020", "xsl:result-document must not have a '" + name + "' attribute");
                }
            }
        }

        String href = elem.hasAttribute("href") ? elem.getAttribute("href").trim() : null;
        String format = elem.hasAttribute("format") ? elem.getAttribute("format").trim() : null;
        String method = elem.hasAttribute("method") ? elem.getAttribute("method").trim() : null;
        String indent = elem.hasAttribute("indent") ? elem.getAttribute("indent").trim() : null;
        String omitXmlDecl = elem.hasAttribute("omit-xml-declaration") ? elem.getAttribute("omit-xml-declaration").trim() : null;
        String encoding = elem.hasAttribute("encoding") ? elem.getAttribute("encoding").trim() : null;
        String byteOrderMark = elem.hasAttribute("byte-order-mark") ? elem.getAttribute("byte-order-mark").trim() : null;
        String cdataSectionElements = elem.hasAttribute("cdata-section-elements") ? elem.getAttribute("cdata-section-elements").trim() : null;
        String doctypePublic = elem.hasAttribute("doctype-public") ? elem.getAttribute("doctype-public").trim() : null;
        String doctypeSystem = elem.hasAttribute("doctype-system") ? elem.getAttribute("doctype-system").trim() : null;
        String mediaType = elem.hasAttribute("media-type") ? elem.getAttribute("media-type").trim() : null;
        String standalone = elem.hasAttribute("standalone") ? elem.getAttribute("standalone").trim() : null;
        String outputVersion = elem.hasAttribute("output-version") ? elem.getAttribute("output-version").trim() : null;
        String useCharacterMaps = elem.hasAttribute("use-character-maps") ? elem.getAttribute("use-character-maps").trim() : null;
        String htmlVersion = elem.hasAttribute("html-version") ? elem.getAttribute("html-version").trim() : null;
        if (htmlVersion != null && !htmlVersion.contains("{")) {
            try {
                new java.math.BigDecimal(htmlVersion);
            } catch (NumberFormatException e) {
                throw new XsltStaticError("XTSE0020", "Invalid html-version: " + htmlVersion);
            }
        }
        String allowDuplicateNames = elem.hasAttribute("allow-duplicate-names") ? elem.getAttribute("allow-duplicate-names").trim() : null;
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
        if (elem.hasAttribute("escape-uri-attributes")) {
            String eua = elem.getAttribute("escape-uri-attributes").trim();
            if (!eua.contains("{")) {
                LoaderUtils.normalizeOutputBoolean(eua, "escape-uri-attributes");
            }
        }
        if (elem.hasAttribute("include-content-type")) {
            String ict = elem.getAttribute("include-content-type").trim();
            if (!ict.contains("{")) {
                LoaderUtils.normalizeOutputBoolean(ict, "include-content-type");
            }
        }
        if (doctypePublic != null && !doctypePublic.contains("{")) {
            if (!de.lyca.dagny.runtime.serializer.XmlSerializer.isValidPubid(doctypePublic)) {
                throw new XsltStaticError("XTSE0020", "Invalid doctype-public in xsl:result-document: " + doctypePublic);
            }
        }
        Map<String, String> inScopeNamespaces = LoaderUtils.getInScopeNamespaces(elem);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        return new ResultDocumentInstruction(href, format, method, indent, omitXmlDecl, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, inScopeNamespaces, htmlVersion, allowDuplicateNames, children);
    }

public SequenceInstruction parseSequence(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                if (!"select".equals(name)) {
                    throw new XsltStaticError("XTSE0020", "xsl:sequence must not have a '" + name + "' attribute");
                }
            }
        }
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem)) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE3185", "xsl:sequence cannot have both a select attribute and non-empty content");
        }
        return new SequenceInstruction(select, selectAst, children);
    }

public CopyInstruction parseCopy(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        boolean copyNamespaces = true;
        boolean inheritNamespaces = true;
        String validation = null;
        String type = null;

        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                switch (name) {
                    case "select", "use-attribute-sets" -> {}
                    case "copy-namespaces" -> {
                        copyNamespaces = LoaderUtils.parseBooleanAttribute(attr.getNodeValue().trim(), "copy-namespaces");
                    }
                    case "inherit-namespaces" -> {
                        inheritNamespaces = LoaderUtils.parseBooleanAttribute(attr.getNodeValue().trim(), "inherit-namespaces");
                    }
                    case "validation" -> {
                        validation = attr.getNodeValue().trim();
                        LoaderUtils.validateValidationAttribute(validation, "xsl:copy");
                    }
                    case "type" -> {
                        type = attr.getNodeValue().trim();
                    }
                    default -> {
                        if (!LoaderUtils.STANDARD_ATTRIBUTES.contains(name) && !LoaderUtils.isForwardsCompatible(elem, context.version())) {
                            throw new XsltStaticError("XTSE0090", "Attribute '" + name + "' not allowed on <xsl:copy>");
                        }
                    }
                }
            }
        }
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:copy");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:copy)");
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        if (select == null && isInsideFunction(elem) && !isInsideFocusSettingInstruction(elem)) {
            throw new XsltTypeError("XTTE0945", "xsl:copy without select inside xsl:function has no context item");
        }
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<String> useAttributeSets = LoaderUtils.parseUseAttributeSets(elem.getAttribute("use-attribute-sets"));
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        return new CopyInstruction(select, selectAst, copyNamespaces, inheritNamespaces, useAttributeSets, children);
    }

public static boolean isInsideFunction(Node node) {
        Node curr = node != null ? node.getParentNode() : null;
        while (curr != null) {
            if (curr.getNodeType() == Node.ELEMENT_NODE) {
                String uri = curr.getNamespaceURI();
                String local = curr.getLocalName() != null ? curr.getLocalName() : curr.getNodeName();
                if (LoaderUtils.XSLT_NS.equals(uri) && "function".equals(local)) {
                    return true;
                }
            }
            curr = curr.getParentNode();
        }
        return false;
    }

public static boolean isInsideFocusSettingInstruction(Node node) {
        Node curr = node != null ? node.getParentNode() : null;
        while (curr != null) {
            if (curr.getNodeType() == Node.ELEMENT_NODE) {
                String uri = curr.getNamespaceURI();
                String local = curr.getLocalName() != null ? curr.getLocalName() : curr.getNodeName();
                if (LoaderUtils.XSLT_NS.equals(uri)) {
                    if ("for-each".equals(local) || "for-each-group".equals(local) || "iterate".equals(local)) {
                        return true;
                    }
                    if ("function".equals(local)) {
                        return false;
                    }
                }
            }
            curr = curr.getParentNode();
        }
        return false;
    }

public CopyOfInstruction parseCopyOf(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        boolean copyNamespaces = true;
        String validation = null;
        String type = null;

        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                switch (name) {
                    case "select" -> {}
                    case "copy-namespaces" -> {
                        copyNamespaces = LoaderUtils.parseBooleanAttribute(attr.getNodeValue().trim(), "copy-namespaces");
                    }
                    case "copy-accumulators" -> {
                        LoaderUtils.parseBooleanAttribute(attr.getNodeValue().trim(), "copy-accumulators");
                    }
                    case "validation" -> {
                        validation = attr.getNodeValue().trim();
                        LoaderUtils.validateValidationAttribute(validation, "xsl:copy-of");
                    }
                    case "type" -> {
                        type = attr.getNodeValue().trim();
                    }
                    default -> {
                        if (!LoaderUtils.STANDARD_ATTRIBUTES.contains(name) && !LoaderUtils.isForwardsCompatible(elem, context.version())) {
                            throw new XsltStaticError("XTSE0090", "Attribute '" + name + "' not allowed on <xsl:copy-of>");
                        }
                    }
                }
            }
        }
        if (!elem.hasAttribute("select")) {
            throw new XsltStaticError("XTSE0010", "xsl:copy-of requires a select attribute");
        }
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:copy-of");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:copy-of)");
        }

        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        if (!children.isEmpty()) {
            throw new XsltStaticError("XTSE0260", "xsl:copy-of element must be empty");
        }

        String select = elem.getAttribute("select").trim();
        XPathNode selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        return new CopyOfInstruction(select, selectAst, copyNamespaces);
    }

public Map<String, String> getLiteralResultNamespaces(Element elem) {
        return getLiteralResultNamespaces(elem, null);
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

    public Map<String, String> getLiteralResultNamespaces(Element elem, ParseContext context) {
        Map<String, String> nsMap = LoaderUtils.getInScopeNamespaces(elem);
        Set<String> excludedPrefixes = new HashSet<>();
        boolean excludeAll = false;

        Node curr = elem;
        while (curr instanceof Element e) {
            String excl = null;
            if (LoaderUtils.XSLT_NS.equals(e.getNamespaceURI())) {
                if (e.hasAttribute("exclude-result-prefixes")) {
                    excl = e.getAttribute("exclude-result-prefixes");
                }
            } else {
                if (e.hasAttributeNS(LoaderUtils.XSLT_NS, "exclude-result-prefixes")) {
                    excl = e.getAttributeNS(LoaderUtils.XSLT_NS, "exclude-result-prefixes");
                } else if (e.hasAttribute("xsl:exclude-result-prefixes")) {
                    excl = e.getAttribute("xsl:exclude-result-prefixes");
                }
            }
            if (excl != null) {
                for (String p : excl.trim().split("\s+")) {
                    if ("#all".equals(p)) {
                        excludeAll = true;
                    } else if ("#default".equals(p)) {
                        excludedPrefixes.add("");
                    } else if (!p.isEmpty()) {
                        excludedPrefixes.add(p);
                    }
                }
            }
            curr = curr.getParentNode();
        }

        Map<String, String> result = new HashMap<>();
        String elemPrefix = elem.getPrefix() != null ? elem.getPrefix() : "";
        Set<String> usedPrefixes = new HashSet<>();
        usedPrefixes.add(elemPrefix);
        NamedNodeMap attrs = elem.getAttributes();
        if (attrs != null) {
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                if (attr.getPrefix() != null && !attr.getPrefix().isEmpty() && !"xmlns".equals(attr.getPrefix())) {
                    usedPrefixes.add(attr.getPrefix());
                }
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
            if (excludeAll && !usedPrefixes.contains(p)) {
                continue;
            }
            if (excludedPrefixes.contains(p) && !usedPrefixes.contains(p)) {
                continue;
            }
            result.put(p, u);
        }
        return result;
    }

public NumberInstruction parseNumber(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"value".equals(aname) && !"select".equals(aname) && !"level".equals(aname)
                        && !"count".equals(aname) && !"from".equals(aname) && !"format".equals(aname)
                        && !"lang".equals(aname) && !"letter-value".equals(aname) && !"ordinal".equals(aname)
                        && !"start-at".equals(aname) && !"grouping-separator".equals(aname) && !"grouping-size".equals(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:number>");
                    }
                }
            }
        }

        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                throw new XsltStaticError("XTSE0010", "<xsl:number> must not contain child elements");
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                if (!child.getNodeValue().isBlank()) {
                    throw new XsltStaticError("XTSE0010", "<xsl:number> must not contain text content");
                }
            }
        }

        String value = elem.hasAttribute("value") ? elem.getAttribute("value").trim() : null;
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        String level = elem.hasAttribute("level") ? elem.getAttribute("level").trim() : "single";
        String count = elem.hasAttribute("count") ? elem.getAttribute("count").trim() : null;
        String from = elem.hasAttribute("from") ? elem.getAttribute("from").trim() : null;

        if (value != null) {
            if (select != null || elem.hasAttribute("level") || count != null || from != null) {
                throw new XsltStaticError("XTSE0975", "If 'value' is present on <xsl:number>, none of 'select', 'level', 'count', or 'from' may be specified");
            }
        }

        if (elem.hasAttribute("level") && !("single".equals(level) || "multiple".equals(level) || "any".equals(level))) {
            throw new XsltStaticError("XTSE0020", "Invalid 'level' attribute on <xsl:number>: " + level);
        }

        String format = elem.hasAttribute("format") ? elem.getAttribute("format") : "1";
        String lang = elem.hasAttribute("lang") ? elem.getAttribute("lang").trim() : null;
        String letterValue = elem.hasAttribute("letter-value") ? elem.getAttribute("letter-value").trim() : null;
        String ordinal = elem.hasAttribute("ordinal") ? elem.getAttribute("ordinal").trim() : null;
        String startAt = elem.hasAttribute("start-at") ? elem.getAttribute("start-at").trim() : null;
        String groupingSeparator = elem.hasAttribute("grouping-separator") ? elem.getAttribute("grouping-separator").trim() : null;
        String groupingSize = elem.hasAttribute("grouping-size") ? elem.getAttribute("grouping-size").trim() : null;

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

        XPathNode countAst = null;
        if (count != null) {
            try {
                countAst = XPathParser.parse(count, context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem));
                StaticChecker.checkPatternVariables(countAst, Set.of(), Set.of());
            } catch (XsltStaticError e) {
                throw e;
            } catch (Exception ignored) {}
        }
        XPathNode fromAst = null;
        if (from != null) {
            try {
                fromAst = XPathParser.parse(from, context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem));
                StaticChecker.checkPatternVariables(fromAst, Set.of(), Set.of());
            } catch (XsltStaticError e) {
                throw e;
            } catch (Exception ignored) {}
        }
        XPathNode valueAst = value != null ? LoaderUtils.parseXPath(value, context.xpathDefaultNamespace(), context.namespaces()) : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        return new NumberInstruction(value, valueAst, select, selectAst, level, count, countAst, from, fromAst, format, lang, letterValue, ordinal, startAt, groupingSeparator, groupingSize, backwardsCompatible);
    }

public WherePopulatedInstruction parseWherePopulated(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                    throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:where-populated>");
                }
            }
        }
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        return new WherePopulatedInstruction(children);
    }

public SourceDocumentInstruction parseSourceDocument(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!Set.of("href", "streamable", "use-accumulators", "validation", "type", "version").contains(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:source-document>");
                    }
                }
            }
        }

        if (!elem.hasAttribute("href")) {
            throw new XsltStaticError("XTSE0010", "xsl:source-document requires an href attribute");
        }
        String href = elem.getAttribute("href").trim();

        String streamable = elem.hasAttribute("streamable") ? elem.getAttribute("streamable").trim() : "no";
        if (!Set.of("yes", "no", "true", "false", "1", "0").contains(streamable)) {
            throw new XsltStaticError("XTSE0020", "Invalid boolean value for streamable on xsl:source-document: " + streamable);
        }

        String validation = elem.hasAttribute("validation") ? elem.getAttribute("validation").trim() : null;
        if (validation != null) {
            LoaderUtils.validateValidationAttribute(validation, "xsl:source-document");
        }
        String type = elem.hasAttribute("type") ? elem.getAttribute("type").trim() : null;
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:source-document");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:source-document)");
        }

        String useAccumulators = elem.hasAttribute("use-accumulators") ? elem.getAttribute("use-accumulators").trim() : null;
        if (useAccumulators != null && !useAccumulators.isEmpty()) {
            Map<String, Element> decAccs = !(context.declaredAccumulators() == null) ? context.declaredAccumulators() : Map.of();
            for (String token : useAccumulators.split("\\s+")) {
                if (token.isEmpty() || "#all".equals(token) || "#none".equals(token)) continue;
                String qnameKey;
                if (token.startsWith("Q{")) {
                    qnameKey = token;
                } else if (token.contains(":")) {
                    String p = token.substring(0, token.indexOf(':'));
                    String l = token.substring(token.indexOf(':') + 1);
                    String u = elem.lookupNamespaceURI(p);
                    if (u == null) {
                        throw new XsltStaticError("XTSE0280", "Undeclared prefix in use-accumulators: " + p);
                    }
                    qnameKey = "Q{" + u + "}" + l;
                } else {
                    qnameKey = token;
                }
                if (!decAccs.containsKey(qnameKey) && !decAccs.containsKey(token)) {
                    throw new XsltStaticError("XTSE0130", "Accumulator '" + token + "' in use-accumulators is not declared");
                }
            }
        }
        String baseUri = elem.getBaseURI();
        if (baseUri == null || baseUri.isEmpty()) {
            baseUri = context.baseUri();
        }
        List<XsltInstruction> fallbacks = instructionBuilder.extractFallbacks(elem, context);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);

        return new SourceDocumentInstruction(href, baseUri, streamable, useAccumulators, validation, type, children, fallbacks);
    }

public OnEmptyInstruction parseOnEmpty(Element elem, ParseContext context) {
        if (context.insideConditionalConstructor()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-empty cannot be contained within another xsl:on-empty or xsl:on-non-empty instruction");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"select".equals(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:on-empty>");
                    }
                }
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        ParseContext condCtx = context.withInsideConditionalConstructor(true);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, condCtx);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-empty cannot have both a select attribute and non-empty content");
        }
        return new OnEmptyInstruction(select, selectAst, children);
    }

public OnNonEmptyInstruction parseOnNonEmpty(Element elem, ParseContext context) {
        if (context.insideConditionalConstructor()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-non-empty cannot be contained within another xsl:on-empty or xsl:on-non-empty instruction");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"select".equals(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:on-non-empty>");
                    }
                }
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        ParseContext condCtx = context.withInsideConditionalConstructor(true);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, condCtx);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-non-empty cannot have both a select attribute and non-empty content");
        }
        return new OnNonEmptyInstruction(select, selectAst, children);
    }

public CommentInstruction parseComment(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"select".equals(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:comment>");
                    }
                }
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:comment cannot have both a select attribute and non-empty content");
        }
        return new CommentInstruction(select, selectAst, children);
    }

public ProcessingInstructionInstruction parseProcessingInstruction(Element elem, ParseContext context) {
        if (!elem.hasAttribute("name")) {
            throw new XsltStaticError("XTSE0020", "Missing required attribute 'name' on <xsl:processing-instruction>");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"select".equals(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:processing-instruction>");
                    }
                }
            }
        }

        String rawName = elem.getAttribute("name");
        String name = rawName.contains("{") ? rawName : LoaderUtils.resolveQName(elem, rawName);
        if (!name.contains("{")) {
            if (!LoaderUtils.isValidNCName(name) || "xml".equalsIgnoreCase(name)) {
                throw new XsltDynamicError("XTDE0890", "Invalid processing instruction name: " + name);
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:processing-instruction cannot have both a select attribute and non-empty content");
        }
        return new ProcessingInstructionInstruction(name, select, selectAst, children);
    }

public ElementInstruction parseElement(Element elem, ParseContext context) {
        if (!elem.hasAttribute("name")) {
            throw new XsltStaticError("XTSE0020", "Missing required attribute 'name' on <xsl:element>");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"namespace".equals(aname) && !"inherit-namespaces".equals(aname)
                        && !"use-attribute-sets".equals(aname) && !"type".equals(aname) && !"validation".equals(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:element>");
                    }
                }
            }
        }

        if (elem.hasAttribute("inherit-namespaces")) {
            String inh = elem.getAttribute("inherit-namespaces").trim();
            if (!"yes".equals(inh) && !"no".equals(inh) && !"true".equals(inh) && !"false".equals(inh) && !"1".equals(inh) && !"0".equals(inh)) {
                throw new XsltStaticError("XTSE0020", "Invalid value for inherit-namespaces: " + inh);
            }
        }

        String name = elem.getAttribute("name").trim();
        if (name.contains("#")) {
            name = name.substring(0, name.indexOf('#'));
        }
        String ns = elem.hasAttribute("namespace") ? elem.getAttribute("namespace").trim() : null;

        Map<String, String> inScopeNs = LoaderUtils.getInScopeNamespaces(elem);
        String defaultNs = context.xpathDefaultNamespace();

        if (!name.contains("{")) {
            if (!LoaderUtils.isValidQName(name)) {
                throw new XsltDynamicError("XTDE0820", "Invalid QName in xsl:element name: " + name);
            }
            if (name.equals("xmlns") || name.startsWith("xmlns:")) {
                throw new XsltDynamicError("XTDE0830", "xsl:element name cannot be 'xmlns' or start with 'xmlns:'");
            }
            if (name.contains(":") && ns == null) {
                String prefix = name.substring(0, name.indexOf(':'));
                if (!inScopeNs.containsKey(prefix)) {
                    throw new XsltDynamicError("XTDE0830", "Undeclared prefix in xsl:element name: " + prefix);
                }
            }
        }

        List<String> useAttributeSets = LoaderUtils.parseUseAttributeSets(elem.getAttribute("use-attribute-sets"));
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        return new ElementInstruction(LoaderUtils.INSTRUCTION_ID_COUNTER.getAndIncrement(), name, ns, inScopeNs, defaultNs, useAttributeSets, children);
    }

public AttributeInstruction parseAttribute(Element elem, ParseContext context) {
        if (!elem.hasAttribute("name")) {
            throw new XsltStaticError("XTSE0020", "Missing required attribute 'name' on <xsl:attribute>");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"namespace".equals(aname) && !"select".equals(aname)
                        && !"separator".equals(aname) && !"type".equals(aname) && !"validation".equals(aname)
                        && !LoaderUtils.STANDARD_ATTRIBUTES.contains(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(elem, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:attribute>");
                    }
                }
            }
        }

        String name = elem.getAttribute("name").trim();
        String ns = elem.hasAttribute("namespace") ? elem.getAttribute("namespace").trim() : null;
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;

        Map<String, String> inScopeNs = LoaderUtils.getInScopeNamespaces(elem);

        if (!name.contains("{")) {
            if (!LoaderUtils.isValidQName(name)) {
                throw new XsltDynamicError("XTDE0850", "Invalid QName in xsl:attribute name: " + name);
            }
            if (name.equals("xmlns") || name.startsWith("xmlns:")) {
                throw new XsltDynamicError("XTDE0850", "xsl:attribute name cannot be 'xmlns' or start with 'xmlns:'");
            }
            if (name.contains(":") && ns == null) {
                String prefix = name.substring(0, name.indexOf(':'));
                if (!"xml".equals(prefix) && !inScopeNs.containsKey(prefix)) {
                    throw new XsltDynamicError("XTDE0860", "Undeclared prefix in xsl:attribute name: " + prefix);
                }
            }
        }

        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        return new AttributeInstruction(LoaderUtils.INSTRUCTION_ID_COUNTER.getAndIncrement(), name, ns, inScopeNs, select, selectAst, children);
    }

public XsltInstruction parseText(Element elem, ParseContext context) {
        List<XsltInstruction> list = new ArrayList<>();
        parseTextInto(elem, list, context);
        if (list.isEmpty()) return new TextInstruction("", false);
        if (list.size() == 1) return list.get(0);
        return new SequenceInstruction(null, null, list);
    }

public ValueOfInstruction parseValueOf(Element elem, ParseContext context) {
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        boolean doe = false;
        if (elem.hasAttribute("disable-output-escaping")) {
            String val = elem.getAttribute("disable-output-escaping").trim();
            doe = LoaderUtils.parseDisableOutputEscaping(val);
        }
        String separator = elem.hasAttribute("separator") ? elem.getAttribute("separator") : (select != null ? " " : "");

        List<XsltInstruction> body = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                body.add(instructionBuilder.parseInstruction(childElem, context));
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                addTextNode(child, body, context);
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

        return new ValueOfInstruction(select, selectAst, doe, separator, body, LoaderUtils.getInScopeDefaultCollation(elem), context.baseUri());
    }

public LiteralResultElement parseLiteralResultElement(Element elem, ParseContext context) {
        String prefix = elem.getPrefix();
        String localName = elem.getLocalName();
        String uri = elem.getNamespaceURI();

        NamespaceAliasDefinition elemAlias = findApplicableAlias(context, prefix, uri);
        if (elemAlias != null) {
            prefix = elemAlias.resultPrefix().isEmpty() ? null : elemAlias.resultPrefix();
            uri = elemAlias.resultUri();
        }

        List<String> useAttributeSets = List.of();
        Map<String, AttributeValueTemplate> attributes = new LinkedHashMap<>();
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            if (attr.getNodeName().startsWith("xmlns")) {
                continue;
            }
            if (LoaderUtils.XSLT_NS.equals(attr.getNamespaceURI()) || attr.getNodeName().startsWith("xsl:")) {
                String local = attr.getLocalName() != null ? attr.getLocalName() :
                        (attr.getNodeName().startsWith("xsl:") ? attr.getNodeName().substring(4) : attr.getNodeName());
                if ("use-attribute-sets".equals(local)) {
                    useAttributeSets = LoaderUtils.parseUseAttributeSets(attr.getNodeValue());
                    continue;
                }
                if ("default-validation".equals(local) || "validation".equals(local)) {
                    LoaderUtils.validateValidationAttribute(attr.getNodeValue(), "xsl:" + local);
                    continue;
                }
                if ("type".equals(local)) {
                    throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (xsl:type on literal result element)");
                }
                if ("inherit-namespaces".equals(local)) {
                    LoaderUtils.parseBooleanAttribute(attr.getNodeValue().trim(), "xsl:inherit-namespaces");
                    continue;
                }
                if ("expand-text".equals(local) || "xpath-default-namespace".equals(local) ||
                        "default-mode".equals(local) || "default-collation".equals(local) ||
                        "version".equals(local) || "exclude-result-prefixes".equals(local) ||
                        "extension-element-prefixes".equals(local) || "use-when".equals(local) ||
                        "on-empty".equals(local)) {
                    continue;
                }
                if (LoaderUtils.isForwardsCompatible(elem, context.version())) {
                    continue;
                }
                throw new XsltStaticError("XTSE0805", "Unknown XSLT attribute on literal result element: " + attr.getNodeName());
            }
            String attrName = attr.getNodeName();
            String attrPrefix = attr.getPrefix();
            String attrUri = attr.getNamespaceURI();
            NamespaceAliasDefinition attrAlias = findApplicableAlias(context, attrPrefix, attrUri);
            if (attrAlias != null) {
                String local = attr.getLocalName() != null ? attr.getLocalName() : attrName;
                attrName = attrAlias.resultPrefix().isEmpty() ? local : attrAlias.resultPrefix() + ":" + local;
            }
            attributes.put(attrName, AttributeValueTemplate.parse(attr.getNodeValue(), context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem)));
        }

        Map<String, String> inScopeNs = getLiteralResultNamespaces(elem, context);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        Boolean backwardsCompatible = null;
        String elemVer = LoaderUtils.extractVersion(elem);
        if (elemVer != null && !elemVer.isEmpty()) {
            try {
                backwardsCompatible = Double.parseDouble(elemVer) < 2.0;
            } catch (Exception ignored) {}
        }
        return new LiteralResultElement(prefix, localName, uri, useAttributeSets, attributes, inScopeNs, children, LoaderUtils.getInScopeDefaultCollation(elem), context.baseUri(), backwardsCompatible);
    }

public NamespaceInstruction parseNamespace(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"select".equals(aname) && !LoaderUtils.STANDARD_ATTRIBUTES.contains(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(elem, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:namespace>");
                    }
                }
            }
        }
        if (!elem.hasAttribute("name")) {
            throw new XsltStaticError("XTSE0020", "Missing name attribute on xsl:namespace");
        }
        String name = elem.getAttribute("name").trim();
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0910", "xsl:namespace cannot have both a select attribute and non-fallback children");
        }
        if (!name.contains("{")) {
            if ("xmlns".equals(name) || (!name.isEmpty() && !LoaderUtils.isValidNCName(name))) {
                throw new XsltDynamicError("XTDE0920", "Invalid namespace name: " + name);
            }
        }
        XPathNode selectAst = (select != null && !select.isEmpty()) ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem)) : null;
        return new NamespaceInstruction(name, select, selectAst, children);
    }

public DocumentInstruction parseDocument(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        String validation = null;
        String type = null;
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                switch (name) {
                    case "validation" -> {
                        validation = attr.getNodeValue().trim();
                        LoaderUtils.validateValidationAttribute(validation, "xsl:document");
                    }
                    case "type" -> {
                        type = attr.getNodeValue().trim();
                    }
                    default -> throw new XsltStaticError("XTSE0020", "xsl:document must not have a '" + name + "' attribute");
                }
            }
        }
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:document");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:document)");
        }
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        return new DocumentInstruction(validation, type, children);
    }

public MapInstruction parseMap(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                throw new XsltStaticError("XTSE0020", "xsl:map must not have a '" + name + "' attribute");
            }
        }
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        return new MapInstruction(children);
    }

public MapEntryInstruction parseMapEntry(Element elem, ParseContext context) {
        if (!elem.hasAttribute("key")) {
            throw new XsltStaticError("XTSE0020", "xsl:map-entry must have a key attribute");
        }
        String key = elem.getAttribute("key").trim();
        if (key.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "key attribute on xsl:map-entry cannot be empty");
        }
        XPathNode keyAst = LoaderUtils.parseXPath(key, context.xpathDefaultNamespace(), context.namespaces());
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(elem, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE3280", "xsl:map-entry cannot have both select attribute and sequence constructor content");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                if (!"key".equals(name) && !"select".equals(name)) {
                    throw new XsltStaticError("XTSE0020", "xsl:map-entry must not have a '" + name + "' attribute");
                }
            }
        }
        return new MapEntryInstruction(key, keyAst, select, selectAst, children);
    }

public AnalyzeStringInstruction parseAnalyzeString(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        String select = null;
        XPathNode selectAst = null;
        String regex = null;
        String flags = null;

        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                switch (name) {
                    case "select" -> {
                        select = attr.getNodeValue().trim();
                        selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
                    }
                    case "regex" -> regex = attr.getNodeValue();
                    case "flags" -> flags = attr.getNodeValue();
                    default -> throw new XsltStaticError("XTSE0020", "xsl:analyze-string must not have a '" + name + "' attribute");
                }
            }
        }

        if (select == null || select.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "xsl:analyze-string requires a select attribute");
        }
        if (regex == null) {
            throw new XsltStaticError("XTSE0020", "xsl:analyze-string requires a regex attribute");
        }

        List<XsltInstruction> matching = null;
        List<XsltInstruction> nonMatching = null;
        List<XsltInstruction> fallbacks = new ArrayList<>();

        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                String uri = childElem.getNamespaceURI();
                String local = childElem.getLocalName() != null ? childElem.getLocalName() : childElem.getNodeName();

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
                        matching = instructionBuilder.parseInstructionList(childElem, context);
                    } else if ("non-matching-substring".equals(local)) {
                        if (nonMatching != null) {
                            throw new XsltStaticError("XTSE0010", "xsl:analyze-string can have at most one xsl:non-matching-substring");
                        }
                        if (!fallbacks.isEmpty()) {
                            throw new XsltStaticError("XTSE0010", "xsl:non-matching-substring cannot appear after xsl:fallback");
                        }
                        nonMatching = instructionBuilder.parseInstructionList(childElem, context);
                    } else if ("fallback".equals(local)) {
                        fallbacks.add(new FallbackInstruction(instructionBuilder.parseInstructionList(childElem, context)));
                    } else {
                        throw new XsltStaticError("XTSE0010", "Invalid child element of xsl:analyze-string: " + local);
                    }
                } else {
                    throw new XsltStaticError("XTSE0010", "Invalid child element of xsl:analyze-string: " + childElem.getTagName());
                }
            } else if (child.getNodeType() == Node.TEXT_NODE) {
                String textVal = child.getNodeValue();
                if (textVal != null && !textVal.isBlank()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed in xsl:analyze-string");
                }
            }
        }

        if (matching == null && nonMatching == null) {
            throw new XsltStaticError("XTSE1130", "xsl:analyze-string must have at least one xsl:matching-substring or xsl:non-matching-substring");
        }

        return new AnalyzeStringInstruction(select, selectAst, regex, flags,
                matching != null ? matching : List.of(),
                nonMatching != null ? nonMatching : List.of(),
                fallbacks);
    }
}
