package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.*;


import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.compiler.xslt.eval.AstInstructionEvaluator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.*;

public class InstructionBuilder {
    private final OutputInstructionBuilder outputBuilder;

    public InstructionBuilder() {
        this.outputBuilder = new OutputInstructionBuilder(this);
    }

    public InstructionBuilder(OutputInstructionBuilder outputBuilder) {
        this.outputBuilder = outputBuilder != null ? outputBuilder : new OutputInstructionBuilder(this);
    }

    public OutputInstructionBuilder getOutputBuilder() {
        return outputBuilder;
    }


    public List<XsltInstruction> parseInstructionList(Element parent, ParseContext context) {
        Boolean previousExpand = context.expandText();
        Boolean currentExpand = previousExpand;
        String pExpVal = LoaderUtils.extractExpandText(parent);
        if (pExpVal != null) {
            currentExpand = LoaderUtils.parseExpandTextValue(pExpVal);
        }

        String parentNs = LoaderUtils.extractXpathDefaultNamespace(parent);
        String previousNs = context.xpathDefaultNamespace();
        String activeNs = parentNs != null ? (parentNs.isEmpty() ? null : parentNs) : previousNs;

        String instDefMode = null;
        if (LoaderUtils.XSLT_NS.equals(parent.getNamespaceURI())) {
            if (parent.hasAttribute("default-mode")) {
                instDefMode = parent.getAttribute("default-mode").trim();
            }
        } else {
            if (parent.hasAttributeNS(LoaderUtils.XSLT_NS, "default-mode")) {
                instDefMode = parent.getAttributeNS(LoaderUtils.XSLT_NS, "default-mode").trim();
            } else if (parent.hasAttribute("xsl:default-mode")) {
                instDefMode = parent.getAttribute("xsl:default-mode").trim();
            }
        }
        String activeMode = instDefMode != null ? LoaderUtils.resolveModeQName(parent, instDefMode, context.defaultMode()) : context.defaultMode();

        ParseContext childContext = context
                .withExpandText(currentExpand)
                .withXpathDefaultNamespace(activeNs)
                .withDefaultMode(activeMode);

        List<XsltInstruction> instructions = new ArrayList<>();
        NodeList children = parent.getChildNodes();

        boolean allowParam = LoaderUtils.XSLT_NS.equals(parent.getNamespaceURI()) && "template".equals(parent.getLocalName());
        boolean seenInstruction = false;
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) node;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "text".equals(childElem.getLocalName())) {
                    seenInstruction = true;
                    outputBuilder.parseTextInto(childElem, instructions, childContext);
                } else if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "param".equals(childElem.getLocalName())) {
                    if (!allowParam || seenInstruction) {
                        throw new XsltStaticError("XTSE0010", "xsl:param is not allowed in this position");
                    }
                    instructions.add(parseParam(childElem, childContext));
                } else if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "context-item".equals(childElem.getLocalName())) {
                    if (seenInstruction) {
                        throw new XsltStaticError("XTSE0010", "xsl:context-item must precede all instructions");
                    }
                    continue;
                } else if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "fallback".equals(childElem.getLocalName())) {
                    seenInstruction = true;
                    continue;
                } else {
                    seenInstruction = true;
                    instructions.add(parseInstruction(childElem, childContext));
                }
            } else if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
                if (!node.getTextContent().trim().isEmpty()) {
                    seenInstruction = true;
                }
                outputBuilder.addTextNode(node, instructions, childContext);
            }
        }

        boolean seenOnEmpty = false;
        boolean hasConditional = false;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof OnEmptyInstruction) {
                seenOnEmpty = true;
                hasConditional = true;
            } else if (inst instanceof OnNonEmptyInstruction) {
                if (seenOnEmpty) {
                    throw new XsltStaticError("XTSE0010", "xsl:on-empty must not be followed by xsl:on-non-empty");
                }
                hasConditional = true;
            } else {
                if (seenOnEmpty) {
                    throw new XsltStaticError("XTSE0010", "xsl:on-empty must not be followed by any other instruction");
                }
            }
        }
        if (hasConditional) {
            List<XsltInstruction> wrapped = new ArrayList<>();
            wrapped.add(new ConditionalSequenceInstruction(instructions));
            return wrapped;
        }
        return instructions;
    }

    public XsltInstruction parseInstruction(Element elem, ParseContext context) {
        String elemNs = LoaderUtils.extractXpathDefaultNamespace(elem);
        String prevNs = context.xpathDefaultNamespace();
        String activeNs = elemNs != null ? (elemNs.isEmpty() ? null : elemNs) : prevNs;

        String elemVer = LoaderUtils.extractVersion(elem);
        String activeVer = elemVer != null ? elemVer : context.version();

        Set<String> activeExtPrefixes = LoaderUtils.parseExtensionPrefixes(elem, context.extensionNamespaces());

        Boolean currentExpand = context.expandText();
        String expVal = LoaderUtils.extractExpandText(elem);
        if (expVal != null) {
            currentExpand = LoaderUtils.parseExpandTextValue(expVal);
        }

        String instXmlBase = elem.getAttributeNS("http://www.w3.org/XML/1998/namespace", "base");
        if (instXmlBase == null || instXmlBase.isEmpty()) {
            instXmlBase = elem.getAttribute("xml:base");
        }
        String activeBaseUri = context.baseUri();
        if (instXmlBase != null && !instXmlBase.isEmpty()) {
            activeBaseUri = de.lyca.dagny.runtime.nodestore.FlatNodeStore.resolveUriString(activeBaseUri, instXmlBase);
        }

        ParseContext elemContext = context
                .withXpathDefaultNamespace(activeNs)
                .withVersion(activeVer)
                .withExtensionNamespaces(activeExtPrefixes)
                .withExpandText(currentExpand)
                .withBaseUri(activeBaseUri);

        return parseInstructionInternal(elem, elemContext);
    }

    public XsltInstruction parseInstructionInternal(Element elem, ParseContext context) {
        if (LoaderUtils.XSLT_NS.equals(elem.getNamespaceURI())) {
            return switch (elem.getLocalName()) {
                case "import" -> throw new XsltStaticError("XTSE0190", "xsl:import must be a top-level element");
                case "apply-templates" -> parseApplyTemplates(elem, context);
                case "apply-imports" -> parseApplyImports(elem, context);
                case "next-match" -> parseNextMatch(elem, context);
                case "value-of" -> outputBuilder.parseValueOf(elem, context);
                case "for-each" -> parseForEach(elem, context);
                case "for-each-group" -> parseForEachGroup(elem, context);
                case "sort" -> throw new XsltStaticError("XTSE0010", "xsl:sort is not allowed in this context");
                case "if" -> parseIf(elem, context);
                case "choose" -> parseChoose(elem, context);
                case "variable" -> parseVariable(elem, context);
                case "param" -> throw new XsltStaticError("XTSE0010", "xsl:param is not allowed in this context");
                case "with-param" -> throw new XsltStaticError("XTSE0010", "xsl:with-param is not allowed in this context");
                case "when", "otherwise" -> throw new XsltStaticError("XTSE0010", "xsl:" + elem.getLocalName() + " is only allowed inside xsl:choose");
                case "call-template" -> parseCallTemplate(elem, context);
                case "sequence" -> outputBuilder.parseSequence(elem, context);
                case "element" -> outputBuilder.parseElement(elem, context);
                case "namespace" -> outputBuilder.parseNamespace(elem, context);
                case "attribute" -> outputBuilder.parseAttribute(elem, context);
                case "text" -> outputBuilder.parseText(elem, context);
                case "copy" -> outputBuilder.parseCopy(elem, context);
                case "copy-of" -> outputBuilder.parseCopyOf(elem, context);
                case "message" -> parseMessage(elem, context);
                case "try" -> parseTry(elem, context);
                case "iterate" -> parseIterate(elem, context);
                case "next-iteration" -> parseNextIteration(elem, context);
                case "break" -> parseBreak(elem, context);
                case "on-completion" -> parseOnCompletion(elem, context);
                case "evaluate" -> parseEvaluate(elem, context);
                case "result-document" -> outputBuilder.parseResultDocument(elem, context);
                case "document" -> outputBuilder.parseDocument(elem, context);
                case "map" -> outputBuilder.parseMap(elem, context);
                case "map-entry" -> outputBuilder.parseMapEntry(elem, context);
                case "comment" -> outputBuilder.parseComment(elem, context);
                case "processing-instruction" -> outputBuilder.parseProcessingInstruction(elem, context);
                case "on-empty" -> outputBuilder.parseOnEmpty(elem, context);
                case "on-non-empty" -> outputBuilder.parseOnNonEmpty(elem, context);
                case "where-populated" -> outputBuilder.parseWherePopulated(elem, context);
                case "assert" -> parseAssert(elem, context);
                case "number" -> outputBuilder.parseNumber(elem, context);
                case "analyze-string" -> outputBuilder.parseAnalyzeString(elem, context);
                case "merge" -> parseMerge(elem, context);
                case "source-document" -> outputBuilder.parseSourceDocument(elem, context);
                case "fork" -> parseFork(elem, context);
                case "perform-sort" -> parsePerformSort(elem, context);
                case "fallback" -> new FallbackInstruction(List.of());
                default -> handleUnknownXsltInstruction(elem, context);
            };
        } else if (elem.getNamespaceURI() != null && context.extensionNamespaces().contains(elem.getNamespaceURI())) {
            return handleExtensionInstruction(elem, context);
        } else {
            return outputBuilder.parseLiteralResultElement(elem, context);
        }
    }

    public XsltInstruction handleUnknownXsltInstruction(Element elem, ParseContext context) {
        if (LoaderUtils.isForwardsCompatible(elem, context.version())) {
            if (hasFallbackChildren(elem)) {
                List<XsltInstruction> fallbacks = extractFallbacks(elem, context);
                return new FallbackInstruction(fallbacks);
            }
            throw new XsltStaticError("XTSE0010", "Unknown XSLT instruction <xsl:" + elem.getLocalName() + "> has no xsl:fallback children");
        }
        throw new XsltStaticError("XTSE0010", "Unsupported XSLT instruction: <xsl:" + elem.getLocalName() + ">");
    }

    public XsltInstruction handleExtensionInstruction(Element elem, ParseContext context) {
        if (hasFallbackChildren(elem)) {
            List<XsltInstruction> fallbacks = extractFallbacks(elem, context);
            return new FallbackInstruction(fallbacks);
        }
        return new UnsupportedInstruction(elem.getNodeName());
    }

    private boolean hasFallbackChildren(Element elem) {
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE &&
                    LoaderUtils.XSLT_NS.equals(node.getNamespaceURI()) &&
                    "fallback".equals(node.getLocalName())) {
                return true;
            }
        }
        return false;
    }

    public List<XsltInstruction> extractFallbacks(Element elem, ParseContext context) {
        List<XsltInstruction> fallbacks = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE &&
                    LoaderUtils.XSLT_NS.equals(node.getNamespaceURI()) &&
                    "fallback".equals(node.getLocalName())) {
                fallbacks.addAll(parseInstructionList((Element) node, context));
            }
        }
        return fallbacks;
    }


public AssertInstruction parseAssert(Element elem, ParseContext context) {
        if (!elem.hasAttribute("test")) {
            throw new XsltStaticError("XTSE0020", "Missing required 'test' attribute on <xsl:assert>");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"test".equals(aname) && !"error-code".equals(aname) && !"select".equals(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:assert>");
                    }
                }
            }
        }
        String test = elem.getAttribute("test").trim();
        XPathNode testAst = LoaderUtils.parseXPath(test, context.xpathDefaultNamespace(), context.namespaces());
        String errorCode = elem.hasAttribute("error-code") ? elem.getAttribute("error-code").trim() : null;
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = parseInstructionList(elem, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "<xsl:assert> cannot have both 'select' and sequence constructor children");
        }
        return new AssertInstruction(test, testAst, errorCode, select, selectAst, children);
    }

public ForkInstruction parseFork(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!Set.of("version", "exclude-result-prefixes", "extension-element-prefixes",
                        "xpath-default-namespace", "default-collation", "default-mode", "use-when").contains(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:fork>");
                    }
                }
            }
        }

        List<XsltInstruction> fallbacks = extractFallbacks(elem, context);
        List<XsltInstruction> children = parseInstructionList(elem, context);
        return new ForkInstruction(children, fallbacks);
    }

public MergeInstruction parseMerge(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                    throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:merge>");
                }
            }
        }

        List<MergeSourceDefinition> sources = new ArrayList<>();
        List<XsltInstruction> actionChildren = new ArrayList<>();
        List<XsltInstruction> fallbacks = null;
        boolean seenAction = false;

        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) continue;
            Element childElem = (Element) child;
            if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI())) {
                String localName = childElem.getLocalName();
                if ("merge-source".equals(localName)) {
                    if (seenAction) {
                        throw new XsltStaticError("XTSE0010", "xsl:merge-source must appear before xsl:merge-action");
                    }
                    sources.add(parseMergeSource(childElem, context));
                } else if ("merge-action".equals(localName)) {
                    if (seenAction) {
                        throw new XsltStaticError("XTSE0010", "At most one xsl:merge-action allowed in xsl:merge");
                    }
                    seenAction = true;
                    NamedNodeMap aAttrs = childElem.getAttributes();
                    for (int a = 0; a < aAttrs.getLength(); a++) {
                        Node attr = aAttrs.item(a);
                        String aname = attr.getNodeName();
                        if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                            if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                                throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:merge-action>");
                            }
                        }
                    }
                    actionChildren.addAll(parseInstructionList(childElem, context));
                } else if ("fallback".equals(localName)) {
                    if (!seenAction) {
                        throw new XsltStaticError("XTSE0010", "xsl:fallback can appear only after xsl:merge-action child element in xsl:merge");
                    }
                    if (fallbacks == null) {
                        fallbacks = new ArrayList<>();
                    }
                    fallbacks.addAll(parseInstructionList(childElem, context));
                } else {
                    throw new XsltStaticError("XTSE0010", "Unexpected child element of xsl:merge: " + localName);
                }
            } else {
                throw new XsltStaticError("XTSE0010", "Unexpected child element in xsl:merge");
            }
        }

        if (sources.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:merge must contain at least one xsl:merge-source");
        }
        if (!seenAction) {
            throw new XsltStaticError("XTSE0010", "xsl:merge must contain an xsl:merge-action element");
        }

        // Validate consistency across merge sources
        Set<String> seenNames = new HashSet<>();
        for (MergeSourceDefinition src : sources) {
            if (src.name() != null && !src.name().isEmpty()) {
                if (!seenNames.add(src.name())) {
                    throw new XsltStaticError("XTSE3190", "Duplicate xsl:merge-source name: " + src.name());
                }
            }
        }
        int firstSourceKeyCount = sources.get(0).mergeKeys().size();
        for (MergeSourceDefinition src : sources) {
            if (src.mergeKeys().size() != firstSourceKeyCount) {
                throw new XsltStaticError("XTSE2200", "All xsl:merge-source elements within xsl:merge must have the same number of merge keys");
            }
        }

        return new MergeInstruction(sources, actionChildren, fallbacks);
    }

public MergeSourceDefinition parseMergeSource(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!Set.of("name", "for-each-item", "for-each-source", "for-each-stream", "select", "sort-before-merge", "streamable", "use-accumulators", "validation", "type").contains(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:merge-source>");
                    }
                }
            }
        }

        String name = elem.hasAttribute("name") ? elem.getAttribute("name").trim() : null;
        if (name != null) {
            if (!LoaderUtils.isValidNCName(name) && !LoaderUtils.isValidQName(name)) {
                throw new XsltStaticError("XTSE0020", "Invalid name attribute on xsl:merge-source: " + name);
            }
        }

        String forEachItem = elem.hasAttribute("for-each-item") ? elem.getAttribute("for-each-item").trim() : null;
        String forEachSource = elem.hasAttribute("for-each-source") ? elem.getAttribute("for-each-source").trim() : (elem.hasAttribute("for-each-stream") ? elem.getAttribute("for-each-stream").trim() : null);
        if (forEachItem != null && forEachSource != null) {
            throw new XsltStaticError("XTSE3195", "Cannot specify both for-each-item and for-each-source on xsl:merge-source");
        }

        if (!elem.hasAttribute("select")) {
            throw new XsltStaticError("XTSE0010", "xsl:merge-source requires a select attribute");
        }
        String select = elem.getAttribute("select").trim();

        String sortBeforeMerge = elem.hasAttribute("sort-before-merge") ? elem.getAttribute("sort-before-merge").trim() : "no";
        if (!Set.of("yes", "no", "true", "false", "1", "0").contains(sortBeforeMerge)) {
            throw new XsltStaticError("XTSE0020", "Invalid sort-before-merge attribute on xsl:merge-source: " + sortBeforeMerge);
        }

        String streamable = elem.hasAttribute("streamable") ? elem.getAttribute("streamable").trim() : "no";
        if (!Set.of("yes", "no", "true", "false", "1", "0").contains(streamable)) {
            throw new XsltStaticError("XTSE0020", "Invalid streamable attribute on xsl:merge-source: " + streamable);
        }


        String validation = elem.hasAttribute("validation") ? elem.getAttribute("validation").trim() : null;
        if (validation != null) {
            LoaderUtils.validateValidationAttribute(validation, "xsl:merge-source");
        }
        String type = elem.hasAttribute("type") ? elem.getAttribute("type").trim() : null;
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:merge-source");
        }
        if (forEachSource == null && (validation != null || type != null)) {
            throw new XsltStaticError("XTSE0020", "The validation and type attributes must be absent if for-each-source is absent on xsl:merge-source");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:merge-source)");
        }

        List<MergeKeyDefinition> mergeKeys = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) continue;
            Element childElem = (Element) child;
            if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "merge-key".equals(childElem.getLocalName())) {
                mergeKeys.add(parseMergeKey(childElem, context));
            } else {
                throw new XsltStaticError("XTSE0010", "Unexpected child element of xsl:merge-source: " + childElem.getLocalName());
            }
        }

        if (mergeKeys.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:merge-source must contain at least one xsl:merge-key");
        }

        String baseUri = elem.getBaseURI();
        if (baseUri == null || baseUri.isEmpty()) {
            baseUri = context.baseUri();
        }
        XPathNode forEachItemAst = (forEachItem != null && !forEachItem.isEmpty()) ? LoaderUtils.parseXPath(forEachItem, context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem)) : null;
        XPathNode forEachSourceAst = (forEachSource != null && !forEachSource.isEmpty()) ? LoaderUtils.parseXPath(forEachSource, context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem)) : null;
        XPathNode selectAst = (select != null && !select.isEmpty()) ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem)) : null;
        return new MergeSourceDefinition(name, forEachItem, forEachItemAst, forEachSource, forEachSourceAst, select, selectAst, sortBeforeMerge, streamable, validation, mergeKeys, baseUri);
    }

public MergeKeyDefinition parseMergeKey(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!Set.of("select", "lang", "order", "collation", "data-type", "case-order").contains(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:merge-key>");
                    }
                }
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        List<XsltInstruction> children = parseInstructionList(elem, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE3200", "xsl:merge-key cannot have both a select attribute and non-empty content");
        }
        if (select == null && children.isEmpty()) {
            select = ".";
        }

        String lang = elem.hasAttribute("lang") ? elem.getAttribute("lang").trim() : null;
        String order = elem.hasAttribute("order") ? elem.getAttribute("order").trim() : null;
        String collation = elem.hasAttribute("collation") ? elem.getAttribute("collation").trim() : null;
        String dataType = elem.hasAttribute("data-type") ? elem.getAttribute("data-type").trim() : null;

        String caseOrder = elem.hasAttribute("case-order") ? elem.getAttribute("case-order").trim() : null;
        XPathNode selectAst = (select != null && !select.isEmpty()) ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem)) : null;
        return new MergeKeyDefinition(select, selectAst, lang, order, collation, dataType, caseOrder, children);
    }

public NextMatchInstruction parseNextMatch(Element elem, ParseContext context) {
        if (context.templateDepth() <= 0) {
            throw new XsltStaticError("XTSE0010", "xsl:next-match is only allowed within an xsl:template or xsl:attribute-set");
        }
        List<WithParamInstruction> withParams = new ArrayList<>();
        List<XsltInstruction> fallbacks = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI())) {
                    if ("with-param".equals(childElem.getLocalName())) {
                        withParams.add(parseWithParam(childElem, context));
                    } else if ("fallback".equals(childElem.getLocalName())) {
                        fallbacks.addAll(parseInstructionList(childElem, context));
                    }
                }
            }
        }
        return new NextMatchInstruction(withParams, fallbacks);
    }

public ApplyImportsInstruction parseApplyImports(Element elem, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(elem, Set.of(), context.version());
        if (context.templateDepth() <= 0) {
            throw new XsltStaticError("XTSE0010", "xsl:apply-imports is only allowed within an xsl:template or xsl:attribute-set");
        }
        org.w3c.dom.NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String attrName = attr.getNodeName();
            if ("xmlns".equals(attrName) || attrName.startsWith("xmlns:")) {
                continue;
            }
            if ("select".equals(attr.getLocalName()) || "mode".equals(attr.getLocalName())) {
                throw new XsltStaticError("XTSE0020", "xsl:apply-imports must not have a '" + attr.getLocalName() + "' attribute");
            }
        }

        List<WithParamInstruction> withParams = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "with-param".equals(childElem.getLocalName())) {
                    withParams.add(parseWithParam(childElem, context));
                } else {
                    throw new XsltStaticError("XTSE0010", "xsl:apply-imports allows only xsl:with-param children, but found: " + childElem.getTagName());
                }
            }
        }
        return new ApplyImportsInstruction(withParams);
    }

public ApplyTemplatesInstruction parseApplyTemplates(Element elem, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(elem, Set.of("select", "mode"), context.version());
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String mode = null;
        if (elem.hasAttribute("mode")) {
            mode = elem.getAttribute("mode").trim();
            if (mode.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "mode attribute on xsl:apply-templates cannot be empty");
            }
            if ("#all".equals(mode)) {
                throw new XsltStaticError("XTSE0550", "#all is not allowed in xsl:apply-templates mode attribute");
            }
            if (!"#current".equals(mode) && !"#default".equals(mode) && !"#unnamed".equals(mode)) {
                if (!mode.startsWith("Q{") && (mode.contains("{") || mode.contains("}"))) {
                    throw new XsltStaticError("XTSE0020", "AVT is not allowed in xsl:apply-templates mode attribute: " + mode);
                }
                if (!LoaderUtils.isValidQName(mode)) {
                    throw new XsltStaticError("XTSE0550", "Invalid mode attribute on xsl:apply-templates: " + mode);
                }
            }
            mode = LoaderUtils.resolveModeQName(elem, mode, context.defaultMode());
        } else if (elem.hasAttribute("default-mode")) {
            mode = LoaderUtils.resolveModeQName(elem, elem.getAttribute("default-mode").trim(), context.defaultMode());
        } else if (!(context.defaultMode() == null)) {
            mode = context.defaultMode();
        }
        boolean checkApplyModes = !false && context.declaredModesRequired();
        Set<String> declaredApplyNames = !(context.declaredModeNames() == null) ? context.declaredModeNames() : Set.of();
        String currentDefMode = !(context.defaultMode() == null) ? context.defaultMode() : "#default";
        if (checkApplyModes) {
            String effectiveMode = mode != null ? mode : currentDefMode;
            String lookupMode = "#unnamed".equals(effectiveMode) ? "#default" : effectiveMode;
            if (!"#current".equals(effectiveMode) && !declaredApplyNames.contains(lookupMode) && !declaredApplyNames.contains(effectiveMode)) {
                throw new XsltStaticError("XTSE3085", "Mode '" + effectiveMode + "' used on xsl:apply-templates is not declared");
            }
        }
        List<WithParamInstruction> withParams = new ArrayList<>();
        List<SortInstruction> sorts = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "with-param".equals(childElem.getLocalName())) {
                    withParams.add(parseWithParam(childElem, context));
                } else if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "sort".equals(childElem.getLocalName())) {
                    sorts.add(parseSort(childElem, sorts.isEmpty(), context));
                } else {
                    throw new XsltStaticError("XTSE0010", "Only xsl:sort and xsl:with-param allowed inside xsl:apply-templates, found: <" + childElem.getNodeName() + ">");
                }
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                if (!child.getTextContent().trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed inside xsl:apply-templates");
                }
            }
        }
        return new ApplyTemplatesInstruction(select, selectAst, mode, withParams, sorts, LoaderUtils.getInScopeDefaultCollation(elem));
    }

public ParamInstruction parseParam(Element elem, ParseContext context) {
        if (!elem.hasAttribute("name") || elem.getAttribute("name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:param must have a name attribute");
        }
        String name = LoaderUtils.resolveQName(elem, elem.getAttribute("name"));
        if (name != null && name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:param name cannot be in XSLT namespace: " + name);
        }
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        boolean tunnel = false;
        if (elem.hasAttribute("tunnel")) {
            String t = elem.getAttribute("tunnel").trim();
            if (!LoaderUtils.isBooleanLiteral(t)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for tunnel attribute: '" + t + "'");
            }
            tunnel = "yes".equals(t) || "true".equals(t) || "1".equals(t);
        }
        boolean required = false;
        if (elem.hasAttribute("required")) {
            String req = elem.getAttribute("required").trim();
            if (!LoaderUtils.isBooleanLiteral(req)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for required attribute: '" + req + "'");
            }
            required = "yes".equals(req) || "true".equals(req) || "1".equals(req);
        }
        List<XsltInstruction> body = parseInstructionList(elem, context);
        if (required && (select != null || !body.isEmpty())) {
            throw new XsltStaticError("XTSE0010", "xsl:param with required='yes' cannot have a select attribute or content");
        }
        if (select == null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
            body = List.of();
        }
        SequenceType asType = elem.hasAttribute("as") ? LoaderUtils.parseSequenceType(elem.getAttribute("as").trim(), elem, context.xpathDefaultNamespace()) : null;
        LoaderUtils.validateStaticSequenceType(name, asType, select, selectAst, body, true);
        return new ParamInstruction(name, select, selectAst, tunnel, required, body, asType);
    }

public WithParamInstruction parseWithParam(Element elem, ParseContext context) {
        if (!elem.hasAttribute("name") || elem.getAttribute("name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:with-param must have a name attribute");
        }
        String name = LoaderUtils.resolveQName(elem, elem.getAttribute("name"));
        if (name != null && name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:with-param name cannot be in XSLT namespace: " + name);
        }
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        boolean tunnel = false;
        if (elem.hasAttribute("tunnel")) {
            String t = elem.getAttribute("tunnel").trim();
            if (!LoaderUtils.isBooleanLiteral(t)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for tunnel attribute: '" + t + "'");
            }
            tunnel = "yes".equals(t) || "true".equals(t) || "1".equals(t);
        }
        List<XsltInstruction> body = parseInstructionList(elem, context);
        if (select == null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
            body = List.of();
        }
        boolean isParam = "param".equals(elem.getLocalName()) || "with-param".equals(elem.getLocalName());
        SequenceType asType = elem.hasAttribute("as") ? LoaderUtils.parseSequenceType(elem.getAttribute("as").trim(), elem, context.xpathDefaultNamespace()) : null;
        LoaderUtils.validateStaticSequenceType(name, asType, select, selectAst, body, isParam);
        return new WithParamInstruction(name, select, selectAst, tunnel, body, asType);
    }

public ForEachInstruction parsePerformSort(Element elem, ParseContext context) {
        String select = elem.getAttribute("select").trim();
        XPathNode selectAst = select.isEmpty() ? null : LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        List<SortInstruction> sorts = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "sort".equals(childElem.getLocalName())) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + elem.getLocalName());
                    }
                    sorts.add(parseSort(childElem, sorts.isEmpty(), context));
                    continue;
                }
                body.add(parseInstruction(childElem, context));
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                outputBuilder.addTextNode(child, body, context);
            }
        }
        if (body.isEmpty()) {
            body.add(new SequenceInstruction(".", LoaderUtils.parseXPath(".", context.xpathDefaultNamespace(), context.namespaces()), List.of()));
        }
        return new ForEachInstruction(select, selectAst, sorts, body, context.xpathDefaultNamespace(), LoaderUtils.getInScopeDefaultCollation(elem));
    }

public ForEachInstruction parseForEach(Element elem, ParseContext context) {
        String select = elem.getAttribute("select").trim();
        XPathNode selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        List<SortInstruction> sorts = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "sort".equals(childElem.getLocalName())) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + elem.getLocalName());
                    }
                    sorts.add(parseSort(childElem, sorts.isEmpty(), context));
                    continue;
                }
                body.add(parseInstruction(childElem, context));
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                outputBuilder.addTextNode(child, body, context);
            }
        }
        return new ForEachInstruction(select, selectAst, sorts, body, context.xpathDefaultNamespace(), LoaderUtils.getInScopeDefaultCollation(elem));
    }

public ForEachGroupInstruction parseForEachGroup(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String local = attr.getLocalName();
            String qname = attr.getNodeName();
            if (qname.startsWith("xmlns") || qname.startsWith("xml:")) {
                continue;
            }
            if (uri == null || uri.isEmpty() || LoaderUtils.XSLT_NS.equals(uri)) {
                String aname = local != null ? local : qname;
                if (!Set.of("select", "group-by", "group-adjacent", "group-starting-with", "group-ending-with",
                        "composite", "collation", "version", "use-when", "default-collation", "default-mode",
                        "xpath-default-namespace", "expand-text").contains(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(elem, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:for-each-group>");
                    }
                }
            }
        }

        String select = elem.getAttribute("select").trim();
        if (select.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "xsl:for-each-group must have a non-empty select attribute");
        }
        XPathNode selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        String groupBy = elem.hasAttribute("group-by") ? elem.getAttribute("group-by").trim() : null;
        XPathNode groupByAst = groupBy != null ? LoaderUtils.parseXPath(groupBy, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String groupAdjacent = elem.hasAttribute("group-adjacent") ? elem.getAttribute("group-adjacent").trim() : null;
        XPathNode groupAdjacentAst = groupAdjacent != null ? LoaderUtils.parseXPath(groupAdjacent, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String groupStartingWith = elem.hasAttribute("group-starting-with") ? elem.getAttribute("group-starting-with").trim() : null;
        XPathNode groupStartingWithAst = null;
        if (groupStartingWith != null) {
            try {
                groupStartingWithAst = XPathParser.parse(groupStartingWith, context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem));
            } catch (XsltStaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + groupStartingWith, e);
                }
                throw e;
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + groupStartingWith, e);
            }
            
        }

        String groupEndingWith = elem.hasAttribute("group-ending-with") ? elem.getAttribute("group-ending-with").trim() : null;
        XPathNode groupEndingWithAst = null;
        if (groupEndingWith != null) {
            try {
                groupEndingWithAst = XPathParser.parse(groupEndingWith, context.xpathDefaultNamespace(), LoaderUtils.getInScopeNamespaces(elem));
            } catch (XsltStaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + groupEndingWith, e);
                }
                throw e;
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + groupEndingWith, e);
            }
            
        }

        int groupAttrCount = (groupBy != null ? 1 : 0) + (groupAdjacent != null ? 1 : 0)
                + (groupStartingWith != null ? 1 : 0) + (groupEndingWith != null ? 1 : 0);
        if (groupAttrCount != 1) {
            throw new XsltStaticError("XTSE1080", "xsl:for-each-group must have exactly one of group-by, group-adjacent, group-starting-with, group-ending-with");
        }

        boolean composite = false;
        if (elem.hasAttribute("composite")) {
            String compVal = elem.getAttribute("composite").trim();
            if ("yes".equals(compVal) || "true".equals(compVal) || "1".equals(compVal)) {
                composite = true;
            } else if ("no".equals(compVal) || "false".equals(compVal) || "0".equals(compVal)) {
                composite = false;
            } else {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for composite attribute: " + compVal);
            }
        }

        if (groupBy == null && groupAdjacent == null) {
            if (elem.hasAttribute("collation") || elem.hasAttribute("composite")) {
                throw new XsltStaticError("XTSE1090", "The collation and composite attributes are only allowed when group-by or group-adjacent is specified");
            }
        }

        String bindGroup = elem.hasAttribute("bind-group") ? elem.getAttribute("bind-group").trim() : null;
        String bindGroupingKey = elem.hasAttribute("bind-grouping-key") ? elem.getAttribute("bind-grouping-key").trim() : null;

        List<SortInstruction> sorts = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "sort".equals(childElem.getLocalName())) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + elem.getLocalName());
                    }
                    sorts.add(parseSort(childElem, sorts.isEmpty(), context));
                    continue;
                }
                body.add(parseInstruction(childElem, context));
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                outputBuilder.addTextNode(child, body, context);
            }
        }
        String collation = elem.hasAttribute("collation") ? elem.getAttribute("collation").trim() : null;
        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(elem);
        return new ForEachGroupInstruction(
                select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst,
                groupStartingWith, groupStartingWithAst, groupEndingWith, groupEndingWithAst,
                bindGroup, bindGroupingKey, collation, defaultCollation, composite, sorts, body
        );
    }

public SortInstruction parseSort(Element elem, ParseContext context) {
        return parseSort(elem, true, context);
    }

public SortInstruction parseSort(Element elem, boolean isFirstSort, ParseContext context) {
        if (elem.hasAttribute("stable")) {
            if (!isFirstSort) {
                throw new XsltStaticError("XTSE1017", "stable attribute only allowed on first xsl:sort");
            }
            String stable = elem.getAttribute("stable").trim();
            if (!"yes".equals(stable) && !"no".equals(stable) && !"true".equals(stable) && !"false".equals(stable) && !"1".equals(stable) && !"0".equals(stable)) {
                throw new XsltStaticError("XTSE0020", "invalid value for stable attribute: " + stable);
            }
        }
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : ".";
        XPathNode selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        String order = elem.hasAttribute("order") ? elem.getAttribute("order").trim() : "ascending";
        String dataType = elem.hasAttribute("data-type") ? elem.getAttribute("data-type").trim() : "text";
        String caseOrder = elem.hasAttribute("case-order") ? elem.getAttribute("case-order").trim() : null;
        String lang = elem.hasAttribute("lang") ? elem.getAttribute("lang").trim() : null;
        String collation = elem.hasAttribute("collation") ? elem.getAttribute("collation").trim() : null;
        return new SortInstruction(select, selectAst, order, dataType, caseOrder, lang, collation);
    }

public IfInstruction parseIf(Element elem, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(elem, Set.of("test"), context.version());
        if (!elem.hasAttribute("test") || elem.getAttribute("test").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:if must have a test attribute");
        }
        String test = elem.getAttribute("test").trim();
        XPathNode testAst = LoaderUtils.parseXPath(test, context.xpathDefaultNamespace(), context.namespaces());
        List<XsltInstruction> body = parseInstructionList(elem, context);
        return new IfInstruction(test, testAst, body);
    }

public ChooseInstruction parseChoose(Element elem, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(elem, Set.of(), context.version());
        List<ChooseInstruction.WhenClause> whenClauses = new ArrayList<>();
        List<XsltInstruction> otherwise = List.of();
        boolean seenOtherwise = false;

        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (!LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI())) {
                    throw new XsltStaticError("XTSE0010", "Element <" + childElem.getNodeName() + "> is not permitted inside xsl:choose");
                }
                String local = childElem.getLocalName();
                if ("when".equals(local)) {
                    if (seenOtherwise) {
                        throw new XsltStaticError("XTSE0010", "xsl:when cannot follow xsl:otherwise");
                    }
                    LoaderUtils.validateAllowedAttributes(childElem, Set.of("test"), context.version());
                    if (!childElem.hasAttribute("test") || childElem.getAttribute("test").trim().isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:when must have a test attribute");
                    }
                    String test = childElem.getAttribute("test").trim();
                    XPathNode testAst = LoaderUtils.parseXPath(test, context.xpathDefaultNamespace(), context.namespaces());
                    whenClauses.add(new ChooseInstruction.WhenClause(test, testAst, parseInstructionList(childElem, context)));
                } else if ("otherwise".equals(local)) {
                    if (seenOtherwise) {
                        throw new XsltStaticError("XTSE0010", "xsl:choose can have at most one xsl:otherwise");
                    }
                    LoaderUtils.validateAllowedAttributes(childElem, Set.of(), context.version());
                    seenOtherwise = true;
                    otherwise = parseInstructionList(childElem, context);
                } else {
                    throw new XsltStaticError("XTSE0010", "Element <xsl:" + local + "> is not permitted inside xsl:choose");
                }
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                if (!child.getTextContent().trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text is not permitted inside xsl:choose");
                }
            }
        }
        if (whenClauses.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:choose must contain at least one xsl:when clause");
        }
        return new ChooseInstruction(whenClauses, otherwise);
    }

public CallTemplateInstruction parseCallTemplate(Element elem, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(elem, Set.of("name"), context.version());
        if (!elem.hasAttribute("name") || elem.getAttribute("name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:call-template must have a name attribute");
        }
        String name = LoaderUtils.resolveQName(elem, elem.getAttribute("name"));
        if (name != null && name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:call-template name cannot be in XSLT namespace: " + name);
        }
        List<WithParamInstruction> withParams = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                if (LoaderUtils.XSLT_NS.equals(child.getNamespaceURI()) && "with-param".equals(child.getLocalName())) {
                    withParams.add(parseWithParam((Element) child, context));
                } else {
                    throw new XsltStaticError("XTSE0010", "Only xsl:with-param allowed inside xsl:call-template, found: <" + child.getNodeName() + ">");
                }
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                if (!child.getTextContent().trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed inside xsl:call-template");
                }
            }
        }
        return new CallTemplateInstruction(name, withParams);
    }

public VariableInstruction parseVariable(Element elem, ParseContext context) {
        String varXmlBase = elem.getAttributeNS("http://www.w3.org/XML/1998/namespace", "base");
        if (varXmlBase == null || varXmlBase.isEmpty()) {
            varXmlBase = elem.getAttribute("xml:base");
        }
        String activeBase = context.baseUri();
        if (varXmlBase != null && !varXmlBase.isEmpty()) {
            activeBase = de.lyca.dagny.runtime.nodestore.FlatNodeStore.resolveUriString(activeBase, varXmlBase);
        }
        ParseContext varContext = context.withBaseUri(activeBase);
            if (!elem.hasAttribute("name") || elem.getAttribute("name").trim().isEmpty()) {
                throw new XsltStaticError("XTSE0010", "xsl:" + elem.getLocalName() + " must have a name attribute");
            }
            Node parentNode = elem.getParentNode();
            boolean isTopLevel = parentNode != null &&
                    (LoaderUtils.XSLT_NS.equals(parentNode.getNamespaceURI()) &&
                            Set.of("stylesheet", "transform", "package").contains(parentNode.getLocalName()));
            if (isTopLevel && "param".equals(elem.getLocalName()) && elem.hasAttribute("tunnel")) {
                throw new XsltStaticError("XTSE0020", "xsl:param as stylesheet parameter cannot have tunnel attribute");
            }
            String name = LoaderUtils.resolveQName(elem, elem.getAttribute("name"));
        if (name != null && name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:variable name cannot be in XSLT namespace: " + name);
        }
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, varContext.xpathDefaultNamespace(), varContext.namespaces()) : null;
        List<XsltInstruction> body = parseInstructionList(elem, varContext);
        if (select == null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : LoaderUtils.parseXPath(select, varContext.xpathDefaultNamespace(), varContext.namespaces());
            body = List.of();
        }
        boolean isParam = "param".equals(elem.getLocalName()) || "with-param".equals(elem.getLocalName());
        SequenceType asType = elem.hasAttribute("as") ? LoaderUtils.parseSequenceType(elem.getAttribute("as").trim(), elem, varContext.xpathDefaultNamespace()) : null;
        String asTypeStr = elem.hasAttribute("as") ? elem.getAttribute("as").trim() : null;
        String visibility = elem.hasAttribute("visibility") ? elem.getAttribute("visibility").trim() : null;
        if (visibility == null && varContext.isPackage() && isParam && !"with-param".equals(elem.getLocalName())) {
            parentNode = elem.getParentNode();
            boolean inOverride = parentNode != null && "override".equals(parentNode.getLocalName());
            if (!inOverride) {
                visibility = "public";
            }
        }
        if (visibility != null) {
            if (!LoaderUtils.VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "Invalid visibility on variable: " + visibility);
            }
            if ("abstract".equals(visibility)) {
                if (!varContext.isPackage()) {
                    throw new XsltStaticError("XTSE0020", "visibility='abstract' on variable only allowed at package level");
                }
                if (select != null || (body != null && !body.isEmpty())) {
                    throw new XsltStaticError("XTSE3025", "abstract variable must not have select or body");
                }
            }
        }
        if (!"abstract".equals(visibility)) {
            LoaderUtils.validateStaticSequenceType(name, asType, select, selectAst, body, isParam);
        }
        String elemVer = LoaderUtils.extractVersion(elem);
        boolean backwardsCompatible = false;
        if (elemVer != null && !elemVer.isEmpty()) {
            try {
                backwardsCompatible = Double.parseDouble(elemVer) < 2.0;
            } catch (Exception ignored) {}
        } else {
            try {
                backwardsCompatible = Double.parseDouble(varContext.version()) < 2.0;
            } catch (Exception ignored) {}
        }
        return new VariableInstruction(name, select, selectAst, body, asType, visibility, asTypeStr, false, varContext.baseUri(), backwardsCompatible);
    }

public MessageInstruction parseMessage(Element elem, ParseContext context) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"select".equals(aname) && !"terminate".equals(aname) && !"error-code".equals(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(null, context.version())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:message>");
                    }
                }
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String terminate = elem.hasAttribute("terminate") ? elem.getAttribute("terminate").trim() : "no";
        if (!terminate.contains("{")) {
            if (!("yes".equals(terminate) || "no".equals(terminate) || "true".equals(terminate) || "false".equals(terminate) || "1".equals(terminate) || "0".equals(terminate))) {
                throw new XsltStaticError("XTSE0020", "Invalid static terminate attribute on xsl:message: " + terminate);
            }
        }
        String errorCode = elem.hasAttribute("error-code") ? elem.getAttribute("error-code").trim() : null;
        List<XsltInstruction> children = parseInstructionList(elem, context);
        return new MessageInstruction(select, selectAst, terminate, errorCode, children);
    }

public TryCatchInstruction parseTry(Element elem, ParseContext context) {
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String rollback = elem.hasAttribute("rollback-output") ? elem.getAttribute("rollback-output").trim() : "yes";

        List<XsltInstruction> tryBody = new ArrayList<>();
        List<TryCatchInstruction.CatchClause> catchClauses = new ArrayList<>();

        NodeList children = elem.getChildNodes();
        boolean inCatch = false;
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "catch".equals(childElem.getLocalName())) {
                    inCatch = true;
                    String errors = childElem.hasAttribute("errors") ? childElem.getAttribute("errors").trim() : "*";
                    String catchSelect = childElem.hasAttribute("select") ? childElem.getAttribute("select").trim() : null;
                    XPathNode catchSelectAst = catchSelect != null ? LoaderUtils.parseXPath(catchSelect, context.xpathDefaultNamespace(), context.namespaces()) : null;
                    List<XsltInstruction> catchBody = parseInstructionList(childElem, context);
                    catchClauses.add(new TryCatchInstruction.CatchClause(errors, catchSelect, catchSelectAst, catchBody));
                } else if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "fallback".equals(childElem.getLocalName())) {
                    // xsl:fallback is permitted inside xsl:try (XSLT 3.0 §19.3)
                } else {
                    if (inCatch) {
                        throw new XsltStaticError("XTSE3140", "Non-catch instruction cannot follow xsl:catch in xsl:try");
                    }
                    tryBody.add(parseInstruction(childElem, context));
                }
            } else if (!inCatch && (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE)) {
                outputBuilder.addTextNode(child, tryBody, context);
            }
        }

        if (catchClauses.isEmpty()) {
            throw new XsltStaticError("XTSE3140", "xsl:try must contain at least one xsl:catch clause");
        }

        return new TryCatchInstruction(select, selectAst, rollback, tryBody, catchClauses);
    }

public IterateInstruction parseIterate(Element elem, ParseContext context) {
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        if (select == null || select.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:iterate must have a select attribute");
        }

        List<ParamInstruction> params = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        OnCompletionInstruction onCompletion = null;

        NodeList children = elem.getChildNodes();
        boolean inBody = false;
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "param".equals(childElem.getLocalName())) {
                    if (inBody) {
                        throw new XsltStaticError("XTSE0010", "xsl:param must appear before other instructions in xsl:iterate");
                    }
                    params.add(parseParam(childElem, context));
                } else if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "on-completion".equals(childElem.getLocalName())) {
                    if (onCompletion != null) {
                        throw new XsltStaticError("XTSE0010", "xsl:iterate can contain at most one xsl:on-completion element");
                    }
                    onCompletion = parseOnCompletion(childElem, context);
                    inBody = true;
                } else {
                    inBody = true;
                    body.add(parseInstruction(childElem, context));
                }
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                String text = child.getNodeValue();
                if (text != null && !text.isBlank()) {
                    inBody = true;
                    outputBuilder.addTextNode(child, body, context);
                }
            }
        }

        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        return new IterateInstruction(select, selectAst, params, body, onCompletion);
    }

public NextIterationInstruction parseNextIteration(Element elem, ParseContext context) {
        List<WithParamInstruction> withParams = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "with-param".equals(childElem.getLocalName())) {
                    withParams.add(parseWithParam(childElem, context));
                }
            }
        }
        return new NextIterationInstruction(withParams);
    }

public BreakInstruction parseBreak(Element elem, ParseContext context) {
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> body = parseInstructionList(elem, context);
        return new BreakInstruction(select, selectAst, body);
    }

public OnCompletionInstruction parseOnCompletion(Element elem, ParseContext context) {
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> body = parseInstructionList(elem, context);
        return new OnCompletionInstruction(select, selectAst, body);
    }

public EvaluateInstruction parseEvaluate(Element elem, ParseContext context) {
        if (!elem.hasAttribute("xpath")) {
            throw new XsltStaticError("XTSE3160", "xsl:evaluate must have an 'xpath' attribute");
        }
        String xpath = elem.getAttribute("xpath").trim();
        XPathNode xpathAst = LoaderUtils.parseXPath(xpath, context.xpathDefaultNamespace(), context.namespaces());
        String contextItem = elem.hasAttribute("context-item") ? elem.getAttribute("context-item").trim() : null;
        XPathNode contextItemAst = contextItem != null ? LoaderUtils.parseXPath(contextItem, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String withParamsExpr = elem.hasAttribute("with-params") ? elem.getAttribute("with-params").trim() : null;
        XPathNode withParamsAst = withParamsExpr != null ? LoaderUtils.parseXPath(withParamsExpr, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String as = elem.hasAttribute("as") ? elem.getAttribute("as").trim() : null;
        SequenceType asType = as != null ? LoaderUtils.parseSequenceType(as, elem, context.xpathDefaultNamespace()) : null;
        String namespaceContext = elem.hasAttribute("namespace-context") ? elem.getAttribute("namespace-context").trim() : null;
        XPathNode namespaceContextAst = namespaceContext != null ? LoaderUtils.parseXPath(namespaceContext, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String baseUri = elem.hasAttribute("base-uri") ? elem.getAttribute("base-uri").trim() : null;
        String schemaAware = elem.hasAttribute("schema-aware") ? elem.getAttribute("schema-aware").trim() : null;

        List<WithParamInstruction> withParams = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "with-param".equals(childElem.getLocalName())) {
                    withParams.add(parseWithParam(childElem, context));
                } else if (LoaderUtils.XSLT_NS.equals(childElem.getNamespaceURI()) && "fallback".equals(childElem.getLocalName())) {
                    // xsl:fallback is allowed
                } else {
                    throw new XsltStaticError("XTSE0010", "Unexpected child element in xsl:evaluate: <" + childElem.getNodeName() + ">");
                }
            }
        }
        Map<String, String> staticNamespaces = LoaderUtils.collectInScopeNamespaces(elem);
        int evalId = LoaderUtils.INSTRUCTION_ID_COUNTER.getAndIncrement();
        String xpathDefaultNs = context.xpathDefaultNamespace();
        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(elem);
        EvaluateInstruction inst = new EvaluateInstruction(
                evalId,
                xpath, xpathAst,
                contextItem, contextItemAst,
                withParamsExpr, withParamsAst,
                as, asType,
                namespaceContext, namespaceContextAst,
                baseUri,
                schemaAware,
                withParams,
                staticNamespaces,
                xpathDefaultNs,
                defaultCollation
        );
        AstInstructionEvaluator.registerEvaluateInstruction(evalId, inst);
        return inst;
    }
}
