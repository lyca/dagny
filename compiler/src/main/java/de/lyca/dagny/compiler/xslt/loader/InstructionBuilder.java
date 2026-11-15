package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;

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

    public List<XsltInstruction> parseInstructionList(FlatNodeStore store, int parent, ParseContext context) {
        Boolean previousExpand = context.expandText();
        Boolean currentExpand = previousExpand;
        String pExpVal = LoaderUtils.extractExpandText(store, parent, context.attributeOverrides());
        if (pExpVal != null) {
            currentExpand = LoaderUtils.parseExpandTextValue(pExpVal);
        }

        String parentNs = LoaderUtils.extractXpathDefaultNamespace(store, parent, context.attributeOverrides());
        String previousNs = context.xpathDefaultNamespace();
        String activeNs = parentNs != null ? (parentNs.isEmpty() ? null : parentNs) : previousNs;

        String instDefMode = null;
        if (LoaderUtils.XSLT_NS.equals(store.getUri(parent))) {
            instDefMode = context.getAttribute(store, parent, "default-mode");
        } else {
            instDefMode = context.getAttribute(store, parent, LoaderUtils.XSLT_NS, "default-mode");
            if (instDefMode == null) {
                instDefMode = context.getAttribute(store, parent, "xsl:default-mode");
            }
        }
        if (instDefMode != null) instDefMode = instDefMode.trim();
        String activeMode = instDefMode != null ? LoaderUtils.resolveModeQName(store, parent, instDefMode, context.defaultMode()) : context.defaultMode();

        Map<String, String> listInScopeNs = store.getInScopeNamespaces(parent);
        Map<String, String> listActiveNamespaces = context.namespaces();
        if (listInScopeNs != null && !listInScopeNs.isEmpty()) {
            listActiveNamespaces = new HashMap<>(context.namespaces() != null ? context.namespaces() : Map.of());
            listActiveNamespaces.putAll(listInScopeNs);
        }

        ParseContext childContext = context
                .withNamespaces(listActiveNamespaces)
                .withExpandText(currentExpand)
                .withXpathDefaultNamespace(activeNs)
                .withDefaultMode(activeMode);

        List<XsltInstruction> instructions = new ArrayList<>();

        boolean allowParam = LoaderUtils.XSLT_NS.equals(store.getUri(parent)) && "template".equals(store.getLocalName(parent));
        boolean seenInstruction = false;
        Set<String> declaredParamNames = new HashSet<>();
        for (int c = store.getFirstChild(parent); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (childContext.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                String uri = store.getUri(c);
                String local = store.getLocalName(c);
                if (LoaderUtils.XSLT_NS.equals(uri) && "text".equals(local)) {
                    seenInstruction = true;
                    outputBuilder.parseTextInto(store, c, instructions, childContext);
                } else if (LoaderUtils.XSLT_NS.equals(uri) && "param".equals(local)) {
                    if (!allowParam || seenInstruction) {
                        throw new XsltStaticError("XTSE0010", "xsl:param is not allowed in this position");
                    }
                    ParamInstruction pi = parseParam(store, c, childContext);
                    String paramKey = (pi.tunnel() ? "tunnel:" : "non-tunnel:") + pi.name();
                    if (!declaredParamNames.add(paramKey)) {
                        throw new XsltStaticError("XTSE0580", LoaderUtils.getSourceLocation(store, c), "Duplicate parameter name: " + pi.name());
                    }
                    instructions.add(pi);
                } else if (LoaderUtils.XSLT_NS.equals(uri) && "context-item".equals(local)) {
                    if (seenInstruction) {
                        throw new XsltStaticError("XTSE0010", "xsl:context-item must precede all instructions");
                    }
                    continue;
                } else if (LoaderUtils.XSLT_NS.equals(uri) && "fallback".equals(local)) {
                    seenInstruction = true;
                    continue;
                } else {
                    seenInstruction = true;
                    instructions.add(parseInstruction(store, c, childContext));
                }
            } else if (kind == NodeKind.TEXT) {
                String val = childContext.getText(store, c);
                if (!val.trim().isEmpty()) {
                    seenInstruction = true;
                }
                outputBuilder.addTextNode(store, c, instructions, childContext);
            }
        }

        for (int i = 0; i < instructions.size(); i++) {
            XsltInstruction inst = instructions.get(i);
            if ((inst instanceof BreakInstruction || inst instanceof NextIterationInstruction) && i < instructions.size() - 1) {
                throw new XsltStaticError("XTSE3120", "xsl:break or xsl:next-iteration must be the last instruction in the sequence constructor");
            }
        }
        return wrapConditionals(instructions);
    }

    private List<XsltInstruction> wrapConditionals(List<XsltInstruction> instructions) {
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

    public XsltInstruction parseInstruction(FlatNodeStore store, int elemId, ParseContext context) {
        String elemNs = LoaderUtils.extractXpathDefaultNamespace(store, elemId, context.attributeOverrides());
        String prevNs = context.xpathDefaultNamespace();
        String activeNs = elemNs != null ? (elemNs.isEmpty() ? null : elemNs) : prevNs;

        String elemVer = LoaderUtils.extractVersion(store, elemId, context.attributeOverrides());
        String activeVer = elemVer != null ? elemVer : context.version();

        Set<String> activeExtPrefixes = LoaderUtils.parseExtensionPrefixes(store, elemId, context.extensionNamespaces());

        Boolean currentExpand = context.expandText();
        String expVal = LoaderUtils.extractExpandText(store, elemId, context.attributeOverrides());
        if (expVal != null) {
            currentExpand = LoaderUtils.parseExpandTextValue(expVal);
        }

        String instXmlBase = context.getAttribute(store, elemId, "http://www.w3.org/XML/1998/namespace", "base");
        if (instXmlBase == null || instXmlBase.isEmpty()) {
            instXmlBase = context.getAttribute(store, elemId, "xml:base");
        }
        String activeBaseUri = context.baseUri();
        if (instXmlBase != null && !instXmlBase.isEmpty()) {
            activeBaseUri = FlatNodeStore.resolveUriString(activeBaseUri, instXmlBase);
        }

        String elemDefMode = LoaderUtils.extractDefaultMode(store, elemId, context.attributeOverrides());
        String activeDefMode = elemDefMode != null ? LoaderUtils.resolveModeQName(store, elemId, elemDefMode, context.defaultMode()) : context.defaultMode();

        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
        Map<String, String> activeNamespaces = context.namespaces();
        if (inScopeNs != null && !inScopeNs.isEmpty()) {
            activeNamespaces = new HashMap<>(context.namespaces() != null ? context.namespaces() : Map.of());
            activeNamespaces.putAll(inScopeNs);
        }

        ParseContext elemContext = context
                .withNamespaces(activeNamespaces)
                .withXpathDefaultNamespace(activeNs)
                .withVersion(activeVer)
                .withExtensionNamespaces(activeExtPrefixes)
                .withExpandText(currentExpand)
                .withBaseUri(activeBaseUri)
                .withDefaultMode(activeDefMode);

        return parseInstructionInternal(store, elemId, elemContext);
    }

    public XsltInstruction parseInstructionInternal(FlatNodeStore store, int elemId, ParseContext context) {
        if (LoaderUtils.XSLT_NS.equals(store.getUri(elemId))) {
            return switch (store.getLocalName(elemId)) {
                case "import" -> throw new XsltStaticError("XTSE0190", "xsl:import must be a top-level element");
                case "apply-templates" -> parseApplyTemplates(store, elemId, context);
                case "apply-imports" -> parseApplyImports(store, elemId, context);
                case "next-match" -> parseNextMatch(store, elemId, context);
                case "value-of" -> outputBuilder.parseValueOf(store, elemId, context);
                case "for-each" -> parseForEach(store, elemId, context);
                case "for-each-group" -> parseForEachGroup(store, elemId, context);
                case "sort" -> throw new XsltStaticError("XTSE0010", "xsl:sort is not allowed in this context");
                case "if" -> parseIf(store, elemId, context);
                case "choose" -> parseChoose(store, elemId, context);
                case "variable" -> parseVariable(store, elemId, context);
                case "param" -> throw new XsltStaticError("XTSE0010", "xsl:param is not allowed in this context");
                case "with-param" -> throw new XsltStaticError("XTSE0010", "xsl:with-param is not allowed in this context");
                case "when", "otherwise" -> throw new XsltStaticError("XTSE0010", "xsl:" + store.getLocalName(elemId) + " is only allowed inside xsl:choose");
                case "call-template" -> parseCallTemplate(store, elemId, context);
                case "sequence" -> outputBuilder.parseSequence(store, elemId, context);
                case "element" -> outputBuilder.parseElement(store, elemId, context);
                case "namespace" -> outputBuilder.parseNamespace(store, elemId, context);
                case "attribute" -> outputBuilder.parseAttribute(store, elemId, context);
                case "text" -> outputBuilder.parseText(store, elemId, context);
                case "copy" -> outputBuilder.parseCopy(store, elemId, context);
                case "copy-of" -> outputBuilder.parseCopyOf(store, elemId, context);
                case "message" -> parseMessage(store, elemId, context);
                case "try" -> parseTry(store, elemId, context);
                case "iterate" -> parseIterate(store, elemId, context);
                case "next-iteration" -> parseNextIteration(store, elemId, context);
                case "break" -> parseBreak(store, elemId, context);
                case "on-completion" -> parseOnCompletion(store, elemId, context);
                case "evaluate" -> parseEvaluate(store, elemId, context);
                case "result-document" -> outputBuilder.parseResultDocument(store, elemId, context);
                case "document" -> outputBuilder.parseDocument(store, elemId, context);
                case "map" -> outputBuilder.parseMap(store, elemId, context);
                case "map-entry" -> outputBuilder.parseMapEntry(store, elemId, context);
                case "comment" -> outputBuilder.parseComment(store, elemId, context);
                case "processing-instruction" -> outputBuilder.parseProcessingInstruction(store, elemId, context);
                case "on-empty" -> outputBuilder.parseOnEmpty(store, elemId, context);
                case "on-non-empty" -> outputBuilder.parseOnNonEmpty(store, elemId, context);
                case "where-populated" -> outputBuilder.parseWherePopulated(store, elemId, context);
                case "assert" -> parseAssert(store, elemId, context);
                case "number" -> outputBuilder.parseNumber(store, elemId, context);
                case "analyze-string" -> outputBuilder.parseAnalyzeString(store, elemId, context);
                case "merge" -> parseMerge(store, elemId, context);
                case "source-document" -> outputBuilder.parseSourceDocument(store, elemId, context);
                case "fork" -> parseFork(store, elemId, context);
                case "perform-sort" -> parsePerformSort(store, elemId, context);
                case "fallback" -> new FallbackInstruction(List.of());
                default -> handleUnknownXsltInstruction(store, elemId, context);
            };
        } else if (store.getUri(elemId) != null && context.extensionNamespaces().contains(store.getUri(elemId))) {
            return handleExtensionInstruction(store, elemId, context);
        } else {
            return outputBuilder.parseLiteralResultElement(store, elemId, context);
        }
    }

    public XsltInstruction handleUnknownXsltInstruction(FlatNodeStore store, int elemId, ParseContext context) {
        String local = store.getLocalName(elemId);
        if ("include".equals(local)) {
            throw new XsltStaticError("XTSE0170", "xsl:include is only allowed as a top-level element");
        }
        if ("import".equals(local)) {
            throw new XsltStaticError("XTSE0190", "xsl:import is only allowed as a top-level element");
        }
        if ("import-schema".equals(local)) {
            throw new XsltStaticError("XTSE0200", "xsl:import-schema is only allowed as a top-level element");
        }
        if (LoaderUtils.isForwardsCompatible(store, elemId, context.version(), context.attributeOverrides())) {
            if (hasFallbackChildren(store, elemId, context)) {
                List<XsltInstruction> fallbacks = extractFallbacks(store, elemId, context);
                return new FallbackInstruction(fallbacks);
            }
            throw new XsltStaticError("XTSE0010", "Unknown XSLT instruction <xsl:" + store.getLocalName(elemId) + "> has no xsl:fallback children");
        }
        throw new XsltStaticError("XTSE0010", "Unsupported XSLT instruction: <xsl:" + store.getLocalName(elemId) + ">");
    }

    public XsltInstruction handleExtensionInstruction(FlatNodeStore store, int elemId, ParseContext context) {
        if (hasFallbackChildren(store, elemId, context)) {
            List<XsltInstruction> fallbacks = extractFallbacks(store, elemId, context);
            return new FallbackInstruction(fallbacks);
        }
        return new UnsupportedInstruction(store.getQName(elemId));
    }

    private boolean hasFallbackChildren(FlatNodeStore store, int elemId, ParseContext context) {
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT &&
                    LoaderUtils.XSLT_NS.equals(store.getUri(c)) &&
                    "fallback".equals(store.getLocalName(c))) {
                return true;
            }
        }
        return false;
    }

    public List<XsltInstruction> extractFallbacks(FlatNodeStore store, int elemId, ParseContext context) {
        List<XsltInstruction> fallbacks = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT &&
                    LoaderUtils.XSLT_NS.equals(store.getUri(c)) &&
                    "fallback".equals(store.getLocalName(c))) {
                fallbacks.addAll(parseInstructionList(store, c, context));
            }
        }
        return fallbacks;
    }

    public AssertInstruction parseAssert(FlatNodeStore store, int elemId, ParseContext context) {
        if (!context.hasAttribute(store, elemId, "test")) {
            throw new XsltStaticError("XTSE0020", "Missing required 'test' attribute on <xsl:assert>");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("test", "error-code", "select"), context.version(), context.attributeOverrides());
        String test = context.getAttribute(store, elemId, "test").trim();
        XPathNode testAst = LoaderUtils.parseXPath(test, context.xpathDefaultNamespace(), context.namespaces());
        String errorCode = context.hasAttribute(store, elemId, "error-code") ? context.getAttribute(store, elemId, "error-code").trim() : null;
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "<xsl:assert> cannot have both 'select' and sequence constructor children");
        }
        AttributeValueTemplate errorCodeTemplate = LoaderUtils.parseAvt(errorCode, context.xpathDefaultNamespace(), context.namespaces());
        return new AssertInstruction(test, testAst, errorCode, select, selectAst, children, errorCodeTemplate);
    }

    public ForkInstruction parseFork(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());

        List<XsltInstruction> fallbacks = extractFallbacks(store, elemId, context);
        List<XsltInstruction> children = parseInstructionList(store, elemId, context);
        return new ForkInstruction(children, fallbacks);
    }

    public MergeInstruction parseMerge(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());

        List<MergeSourceDefinition> sources = new ArrayList<>();
        List<XsltInstruction> actionChildren = new ArrayList<>();
        List<XsltInstruction> fallbacks = null;
        boolean seenAction = false;

        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) != NodeKind.ELEMENT) continue;
            if (LoaderUtils.XSLT_NS.equals(store.getUri(c))) {
                String localName = store.getLocalName(c);
                if ("merge-source".equals(localName)) {
                    if (seenAction) {
                        throw new XsltStaticError("XTSE0010", "xsl:merge-source must appear before xsl:merge-action");
                    }
                    sources.add(parseMergeSource(store, c, context));
                } else if ("merge-action".equals(localName)) {
                    if (seenAction) {
                        throw new XsltStaticError("XTSE0010", "At most one xsl:merge-action allowed in xsl:merge");
                    }
                    seenAction = true;
                    LoaderUtils.validateAllowedAttributes(store, c, Set.of(), context.version(), context.attributeOverrides());
                    actionChildren.addAll(parseInstructionList(store, c, context));
                } else if ("fallback".equals(localName)) {
                    if (!seenAction) {
                        throw new XsltStaticError("XTSE0010", "xsl:fallback can appear only after xsl:merge-action child element in xsl:merge");
                    }
                    if (fallbacks == null) {
                        fallbacks = new ArrayList<>();
                    }
                    fallbacks.addAll(parseInstructionList(store, c, context));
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

    public MergeSourceDefinition parseMergeSource(FlatNodeStore store, int elemId, ParseContext context) {
        context = context.withElementScope(store, elemId);
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "for-each-item", "for-each-source", "for-each-stream", "select", "sort-before-merge", "streamable", "use-accumulators", "validation", "type"), context.version(), context.attributeOverrides());

        String name = context.hasAttribute(store, elemId, "name") ? context.getAttribute(store, elemId, "name").trim() : null;
        if (name != null) {
            if (!LoaderUtils.isValidNCName(name) && !LoaderUtils.isValidQName(name)) {
                throw new XsltStaticError("XTSE0020", "Invalid name attribute on xsl:merge-source: " + name);
            }
        }

        String forEachItem = context.hasAttribute(store, elemId, "for-each-item") ? context.getAttribute(store, elemId, "for-each-item").trim() : null;
        String forEachSource = context.hasAttribute(store, elemId, "for-each-source") ? context.getAttribute(store, elemId, "for-each-source").trim() : (context.hasAttribute(store, elemId, "for-each-stream") ? context.getAttribute(store, elemId, "for-each-stream").trim() : null);
        if (forEachItem != null && forEachSource != null) {
            throw new XsltStaticError("XTSE3195", "Cannot specify both for-each-item and for-each-source on xsl:merge-source");
        }

        if (!context.hasAttribute(store, elemId, "select")) {
            throw new XsltStaticError("XTSE0010", "xsl:merge-source requires a select attribute");
        }
        String select = context.getAttribute(store, elemId, "select").trim();

        String sortBeforeMerge = context.hasAttribute(store, elemId, "sort-before-merge") ? context.getAttribute(store, elemId, "sort-before-merge").trim() : "no";
        if (!Set.of("yes", "no", "true", "false", "1", "0").contains(sortBeforeMerge)) {
            throw new XsltStaticError("XTSE0020", "Invalid sort-before-merge attribute on xsl:merge-source: " + sortBeforeMerge);
        }

        String streamable = context.hasAttribute(store, elemId, "streamable") ? context.getAttribute(store, elemId, "streamable").trim() : "no";
        if (!Set.of("yes", "no", "true", "false", "1", "0").contains(streamable)) {
            throw new XsltStaticError("XTSE0020", "Invalid streamable attribute on xsl:merge-source: " + streamable);
        }

        String validation = context.hasAttribute(store, elemId, "validation") ? context.getAttribute(store, elemId, "validation").trim() : null;
        if (validation != null) {
            LoaderUtils.validateValidationAttribute(validation, "xsl:merge-source");
        }
        String type = context.hasAttribute(store, elemId, "type") ? context.getAttribute(store, elemId, "type").trim() : null;
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:merge-source");
        }
        if (forEachSource == null && (validation != null || type != null)) {
            throw new XsltStaticError("XTSE0020", "The validation and type attributes must be absent if for-each-source is absent on xsl:merge-source");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1650", "[XTSE1660] Basic XSLT processor does not support schema-awareness (type attribute on xsl:merge-source)");
        }

        List<MergeKeyDefinition> mergeKeys = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) != NodeKind.ELEMENT) continue;
            if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "merge-key".equals(store.getLocalName(c))) {
                mergeKeys.add(parseMergeKey(store, c, context));
            } else {
                throw new XsltStaticError("XTSE0010", "Unexpected child element of xsl:merge-source: " + store.getLocalName(c));
            }
        }

        if (mergeKeys.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:merge-source must contain at least one xsl:merge-key");
        }

        String baseUri = store.getBaseUri(elemId);
        if (baseUri == null || baseUri.isEmpty()) {
            baseUri = context.baseUri();
        }
        XPathNode forEachItemAst = (forEachItem != null && !forEachItem.isEmpty()) ? LoaderUtils.parseXPath(forEachItem, context.xpathDefaultNamespace(), context.namespaces()) : null;
        XPathNode forEachSourceAst = (forEachSource != null && !forEachSource.isEmpty()) ? LoaderUtils.parseXPath(forEachSource, context.xpathDefaultNamespace(), context.namespaces()) : null;
        XPathNode selectAst = (select != null && !select.isEmpty()) ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        return new MergeSourceDefinition(name, forEachItem, forEachItemAst, forEachSource, forEachSourceAst, select, selectAst, sortBeforeMerge, streamable, validation, mergeKeys, baseUri);
    }

    public MergeKeyDefinition parseMergeKey(FlatNodeStore store, int elemId, ParseContext context) {
        context = context.withElementScope(store, elemId);
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "lang", "order", "collation", "data-type", "case-order"), context.version(), context.attributeOverrides());

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        List<XsltInstruction> children = parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE3200", "xsl:merge-key cannot have both a select attribute and non-empty content");
        }
        if (select == null && children.isEmpty()) {
            select = ".";
        }

        String lang = context.hasAttribute(store, elemId, "lang") ? context.getAttribute(store, elemId, "lang").trim() : null;
        String order = context.hasAttribute(store, elemId, "order") ? context.getAttribute(store, elemId, "order").trim() : null;
        String collation = context.hasAttribute(store, elemId, "collation") ? context.getAttribute(store, elemId, "collation").trim() : null;
        String dataType = context.hasAttribute(store, elemId, "data-type") ? context.getAttribute(store, elemId, "data-type").trim() : null;

        String caseOrder = context.hasAttribute(store, elemId, "case-order") ? context.getAttribute(store, elemId, "case-order").trim() : null;
        XPathNode selectAst = (select != null && !select.isEmpty()) ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String defaultNs = context.xpathDefaultNamespace();
        Map<String, String> ns = context.namespaces();
        return new MergeKeyDefinition(select, selectAst, lang, order, collation, dataType, caseOrder, children,
                LoaderUtils.parseAvt(lang, defaultNs, ns),
                LoaderUtils.parseAvt(order, defaultNs, ns),
                LoaderUtils.parseAvt(collation, defaultNs, ns),
                LoaderUtils.parseAvt(dataType, defaultNs, ns),
                LoaderUtils.parseAvt(caseOrder, defaultNs, ns));
    }

    public NextMatchInstruction parseNextMatch(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.inFunction()) {
            throw new XsltStaticError("XTSE0010", "xsl:next-match is not allowed within xsl:function");
        }
        List<WithParamInstruction> withParams = new ArrayList<>();
        List<XsltInstruction> fallbacks = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c))) {
                    if ("with-param".equals(store.getLocalName(c))) {
                        addWithParam(withParams, store, c, context);
                    } else if ("fallback".equals(store.getLocalName(c))) {
                        fallbacks.addAll(parseInstructionList(store, c, context));
                    }
                }
            }
        }
        return new NextMatchInstruction(withParams, fallbacks);
    }

    public ApplyImportsInstruction parseApplyImports(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.inFunction()) {
            throw new XsltStaticError("XTSE0010", "xsl:apply-imports is not allowed within xsl:function");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());
        if (context.inOverride()) {
            throw new XsltStaticError("XTSE3460", "xsl:apply-imports is not allowed in a template rule declared within xsl:override");
        }
        List<LoaderUtils.NodeAttribute> attrs = LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides());
        for (LoaderUtils.NodeAttribute attr : attrs) {
            String attrName = attr.qName();
            if ("xmlns".equals(attrName) || attrName.startsWith("xmlns:")) {
                continue;
            }
            if ("select".equals(attr.localName()) || "mode".equals(attr.localName())) {
                throw new XsltStaticError("XTSE0020", "xsl:apply-imports must not have a '" + attr.localName() + "' attribute");
            }
        }

        List<WithParamInstruction> withParams = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "with-param".equals(store.getLocalName(c))) {
                    addWithParam(withParams, store, c, context);
                } else {
                    throw new XsltStaticError("XTSE0010", "xsl:apply-imports allows only xsl:with-param children, but found: " + store.getQName(c));
                }
            }
        }
        return new ApplyImportsInstruction(withParams);
    }

    public ApplyTemplatesInstruction parseApplyTemplates(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "mode"), context.version(), context.attributeOverrides());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String mode = null;
        if (context.hasAttribute(store, elemId, "mode")) {
            mode = context.getAttribute(store, elemId, "mode").trim();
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
            mode = LoaderUtils.resolveModeQName(store, elemId, mode, context.defaultMode());
        } else if (context.hasAttribute(store, elemId, "default-mode")) {
            mode = LoaderUtils.resolveModeQName(store, elemId, context.getAttribute(store, elemId, "default-mode").trim(), context.defaultMode());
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
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "with-param".equals(store.getLocalName(c))) {
                    addWithParam(withParams, store, c, context);
                } else if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "sort".equals(store.getLocalName(c))) {
                    sorts.add(parseSort(store, c, sorts.isEmpty(), context));
                } else {
                    throw new XsltStaticError("XTSE0010", "Only xsl:sort and xsl:with-param allowed inside xsl:apply-templates, found: <" + store.getQName(c) + ">");
                }
            } else if (kind == NodeKind.TEXT) {
                if (!context.getText(store, c).trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed inside xsl:apply-templates");
                }
            }
        }
        boolean backwards = "1.0".equals(context.version());
        return new ApplyTemplatesInstruction(select, selectAst, mode, withParams, sorts, LoaderUtils.getInScopeDefaultCollation(store, elemId), backwards);
    }

    public ParamInstruction parseParam(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "select", "as", "required", "tunnel", "static"), context.version(), context.attributeOverrides());
        String paramNs = LoaderUtils.extractXpathDefaultNamespace(store, elemId, context.attributeOverrides());
        String activeNs = paramNs != null ? (paramNs.isEmpty() ? null : paramNs) : context.xpathDefaultNamespace();

        Boolean currentExpand = context.expandText();
        String expVal = LoaderUtils.extractExpandText(store, elemId, context.attributeOverrides());
        if (expVal != null) {
            currentExpand = LoaderUtils.parseExpandTextValue(expVal);
        }
        Map<String, String> paramInScopeNs = store.getInScopeNamespaces(elemId);
        Map<String, String> paramNamespaces = context.namespaces();
        if (paramInScopeNs != null && !paramInScopeNs.isEmpty()) {
            paramNamespaces = new HashMap<>(context.namespaces() != null ? context.namespaces() : Map.of());
            paramNamespaces.putAll(paramInScopeNs);
        }
        ParseContext paramContext = context
                .withNamespaces(paramNamespaces)
                .withXpathDefaultNamespace(activeNs)
                .withExpandText(currentExpand);

        if (!paramContext.hasAttribute(store, elemId, "name") || paramContext.getAttribute(store, elemId, "name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:param must have a name attribute");
        }
        String name = LoaderUtils.resolveQName(store, elemId, paramContext.getAttribute(store, elemId, "name"));
        if (name != null && name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:param name cannot be in XSLT namespace: " + name);
        }
        String select = paramContext.hasAttribute(store, elemId, "select") ? paramContext.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, paramContext.xpathDefaultNamespace(), paramContext.namespaces()) : null;
        boolean tunnel = false;
        if (paramContext.hasAttribute(store, elemId, "tunnel")) {
            String t = paramContext.getAttribute(store, elemId, "tunnel").trim();
            if (!LoaderUtils.isBooleanLiteral(t)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for tunnel attribute: '" + t + "'");
            }
            tunnel = "yes".equals(t) || "true".equals(t) || "1".equals(t);
        }
        boolean required = false;
        if (paramContext.hasAttribute(store, elemId, "required")) {
            String req = paramContext.getAttribute(store, elemId, "required").trim();
            if (!LoaderUtils.isBooleanLiteral(req)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for required attribute: '" + req + "'");
            }
            required = "yes".equals(req) || "true".equals(req) || "1".equals(req);
        }
        List<XsltInstruction> body = parseInstructionList(store, elemId, paramContext);
        if (select != null && !body.isEmpty()) {
            throw new XsltStaticError("XTSE0620", LoaderUtils.getSourceLocation(store, elemId), "xsl:param cannot have both select attribute and non-empty content");
        }
        if (required && (select != null || !body.isEmpty())) {
            throw new XsltStaticError("XTSE0010", "xsl:param with required='yes' cannot have a select attribute or content");
        }
        if (select == null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : LoaderUtils.parseXPath(select, paramContext.xpathDefaultNamespace(), paramContext.namespaces());
            body = List.of();
        }
        SequenceType asType = paramContext.hasAttribute(store, elemId, "as") ? LoaderUtils.parseSequenceType(paramContext.getAttribute(store, elemId, "as").trim(), store, elemId, paramContext.xpathDefaultNamespace()) : null;
        LoaderUtils.validateStaticSequenceType(name, asType, select, selectAst, body, "XTTE0600");
        return new ParamInstruction(name, select, selectAst, tunnel, required, body, asType);
    }

    public WithParamInstruction parseWithParam(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "select", "as", "tunnel"), context.version(), context.attributeOverrides());
        String withParamNs = LoaderUtils.extractXpathDefaultNamespace(store, elemId, context.attributeOverrides());
        String activeNs = withParamNs != null ? (withParamNs.isEmpty() ? null : withParamNs) : context.xpathDefaultNamespace();

        Boolean currentExpand = context.expandText();
        String expVal = LoaderUtils.extractExpandText(store, elemId, context.attributeOverrides());
        if (expVal != null) {
            currentExpand = LoaderUtils.parseExpandTextValue(expVal);
        }
        Map<String, String> wpInScopeNs = store.getInScopeNamespaces(elemId);
        Map<String, String> wpNamespaces = context.namespaces();
        if (wpInScopeNs != null && !wpInScopeNs.isEmpty()) {
            wpNamespaces = new HashMap<>(context.namespaces() != null ? context.namespaces() : Map.of());
            wpNamespaces.putAll(wpInScopeNs);
        }
        ParseContext withParamContext = context
                .withNamespaces(wpNamespaces)
                .withXpathDefaultNamespace(activeNs)
                .withExpandText(currentExpand);

        if (!withParamContext.hasAttribute(store, elemId, "name") || withParamContext.getAttribute(store, elemId, "name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:with-param must have a name attribute");
        }
        String name = LoaderUtils.resolveQName(store, elemId, withParamContext.getAttribute(store, elemId, "name"));
        if (name != null && name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:with-param name cannot be in XSLT namespace: " + name);
        }
        String select = withParamContext.hasAttribute(store, elemId, "select") ? withParamContext.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, withParamContext.xpathDefaultNamespace(), withParamContext.namespaces()) : null;
        boolean tunnel = false;
        if (withParamContext.hasAttribute(store, elemId, "tunnel")) {
            String t = withParamContext.getAttribute(store, elemId, "tunnel").trim();
            if (!LoaderUtils.isBooleanLiteral(t)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for tunnel attribute: '" + t + "'");
            }
            tunnel = "yes".equals(t) || "true".equals(t) || "1".equals(t);
        }
        List<XsltInstruction> body = parseInstructionList(store, elemId, withParamContext);
        if (select != null && !body.isEmpty()) {
            throw new XsltStaticError("XTSE0620", LoaderUtils.getSourceLocation(store, elemId), "xsl:with-param cannot have both select attribute and non-empty content");
        }
        if (select == null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : LoaderUtils.parseXPath(select, withParamContext.xpathDefaultNamespace(), withParamContext.namespaces());
            body = List.of();
        }
        SequenceType asType = withParamContext.hasAttribute(store, elemId, "as") ? LoaderUtils.parseSequenceType(withParamContext.getAttribute(store, elemId, "as").trim(), store, elemId, withParamContext.xpathDefaultNamespace()) : null;
        LoaderUtils.validateStaticSequenceType(name, asType, select, selectAst, body, "XTTE0590");
        return new WithParamInstruction(name, select, selectAst, tunnel, body, asType);
    }

    public ForEachInstruction parsePerformSort(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());
        String rawSelect = context.getAttribute(store, elemId, "select");
        String select = rawSelect != null ? rawSelect.trim() : "";
        XPathNode selectAst = select.isEmpty() ? null : LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        List<SortInstruction> sorts = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "sort".equals(store.getLocalName(c))) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + store.getLocalName(elemId));
                    }
                    sorts.add(parseSort(store, c, sorts.isEmpty(), context));
                    continue;
                }
                if (rawSelect != null) {
                    if (!(LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "fallback".equals(store.getLocalName(c)))) {
                        throw new XsltStaticError("XTSE1040", LoaderUtils.getSourceLocation(store, elemId), "xsl:perform-sort with select attribute must not contain child elements other than xsl:sort and xsl:fallback");
                    }
                }
                body.add(parseInstruction(store, c, context));
            } else if (kind == NodeKind.TEXT) {
                if (rawSelect != null) {
                    String text = store.getStringValue(c);
                    if (text != null && !text.isBlank()) {
                        throw new XsltStaticError("XTSE1040", LoaderUtils.getSourceLocation(store, elemId), "xsl:perform-sort with select attribute must not contain non-whitespace text");
                    }
                }
                outputBuilder.addTextNode(store, c, body, context);
            }
        }
        if (body.isEmpty()) {
            body.add(new SequenceInstruction(".", LoaderUtils.parseXPath(".", context.xpathDefaultNamespace(), context.namespaces()), List.of()));
        }
        body = wrapConditionals(body);
        return new ForEachInstruction(select, selectAst, sorts, body, context.xpathDefaultNamespace(), LoaderUtils.getInScopeDefaultCollation(store, elemId));
    }

    public ForEachInstruction parseForEach(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());
        String select = context.getAttribute(store, elemId, "select").trim();
        XPathNode selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        List<SortInstruction> sorts = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "sort".equals(store.getLocalName(c))) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + store.getLocalName(elemId));
                    }
                    sorts.add(parseSort(store, c, sorts.isEmpty(), context));
                    continue;
                }
                body.add(parseInstruction(store, c, context));
            } else if (kind == NodeKind.TEXT) {
                outputBuilder.addTextNode(store, c, body, context);
            }
        }
        body = wrapConditionals(body);
        return new ForEachInstruction(select, selectAst, sorts, body, context.xpathDefaultNamespace(), LoaderUtils.getInScopeDefaultCollation(store, elemId));
    }

    public ForEachGroupInstruction parseForEachGroup(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "group-by", "group-adjacent", "group-starting-with", "group-ending-with", "composite", "collation"), context.version(), context.attributeOverrides());

        String select = context.getAttribute(store, elemId, "select").trim();
        if (select.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "xsl:for-each-group must have a non-empty select attribute");
        }
        XPathNode selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        String groupBy = context.hasAttribute(store, elemId, "group-by") ? context.getAttribute(store, elemId, "group-by").trim() : null;
        XPathNode groupByAst = groupBy != null ? LoaderUtils.parseXPath(groupBy, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String groupAdjacent = context.hasAttribute(store, elemId, "group-adjacent") ? context.getAttribute(store, elemId, "group-adjacent").trim() : null;
        XPathNode groupAdjacentAst = groupAdjacent != null ? LoaderUtils.parseXPath(groupAdjacent, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String groupStartingWith = context.hasAttribute(store, elemId, "group-starting-with") ? context.getAttribute(store, elemId, "group-starting-with").trim() : null;
        XPathNode groupStartingWithAst = null;
        if (groupStartingWith != null) {
            try {
                groupStartingWithAst = XPathParser.parse(groupStartingWith, context.xpathDefaultNamespace(), context.namespaces());
            } catch (XsltStaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + groupStartingWith, e);
                }
                throw e;
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + groupStartingWith, e);
            }
        }

        String groupEndingWith = context.hasAttribute(store, elemId, "group-ending-with") ? context.getAttribute(store, elemId, "group-ending-with").trim() : null;
        XPathNode groupEndingWithAst = null;
        if (groupEndingWith != null) {
            try {
                groupEndingWithAst = XPathParser.parse(groupEndingWith, context.xpathDefaultNamespace(), context.namespaces());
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
        if (context.hasAttribute(store, elemId, "composite")) {
            String compVal = context.getAttribute(store, elemId, "composite").trim();
            if ("yes".equals(compVal) || "true".equals(compVal) || "1".equals(compVal)) {
                composite = true;
            } else if ("no".equals(compVal) || "false".equals(compVal) || "0".equals(compVal)) {
                composite = false;
            } else {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for composite attribute: " + compVal);
            }
        }

        if (groupBy == null && groupAdjacent == null) {
            if (context.hasAttribute(store, elemId, "collation") || context.hasAttribute(store, elemId, "composite")) {
                throw new XsltStaticError("XTSE1090", "The collation and composite attributes are only allowed when group-by or group-adjacent is specified");
            }
        }

        String bindGroup = context.hasAttribute(store, elemId, "bind-group") ? context.getAttribute(store, elemId, "bind-group").trim() : null;
        String bindGroupingKey = context.hasAttribute(store, elemId, "bind-grouping-key") ? context.getAttribute(store, elemId, "bind-grouping-key").trim() : null;

        List<SortInstruction> sorts = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "sort".equals(store.getLocalName(c))) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + store.getLocalName(elemId));
                    }
                    sorts.add(parseSort(store, c, sorts.isEmpty(), context));
                    continue;
                }
                body.add(parseInstruction(store, c, context));
            } else if (kind == NodeKind.TEXT) {
                outputBuilder.addTextNode(store, c, body, context);
            }
        }
        body = wrapConditionals(body);
        String collation = context.hasAttribute(store, elemId, "collation") ? context.getAttribute(store, elemId, "collation").trim() : null;
        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(store, elemId);
        AttributeValueTemplate collationTemplate = LoaderUtils.parseAvt(collation, context.xpathDefaultNamespace(), context.namespaces());
        return new ForEachGroupInstruction(
                select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst,
                groupStartingWith, groupStartingWithAst, groupEndingWith, groupEndingWithAst,
                bindGroup, bindGroupingKey, collation, defaultCollation, composite, sorts, body, collationTemplate
        );
    }

    public SortInstruction parseSort(FlatNodeStore store, int elemId, ParseContext context) {
        return parseSort(store, elemId, true, context);
    }

    public SortInstruction parseSort(FlatNodeStore store, int elemId, boolean isFirstSort, ParseContext context) {
        ParseContext sortContext = context.withElementScope(store, elemId);
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "order", "collation", "data-type", "case-order", "lang", "stable"), sortContext.version(), sortContext.attributeOverrides());
        String stable = null;
        if (sortContext.hasAttribute(store, elemId, "stable")) {
            if (!isFirstSort) {
                throw new XsltStaticError("XTSE1017", "stable attribute only allowed on first xsl:sort");
            }
            stable = sortContext.getAttribute(store, elemId, "stable").trim();
            if (!stable.contains("{") && !stable.contains("}")
                    && !"yes".equals(stable) && !"no".equals(stable)
                    && !"true".equals(stable) && !"false".equals(stable)
                    && !"1".equals(stable) && !"0".equals(stable)) {
                throw new XsltStaticError("XTSE0020", "invalid value for stable attribute: " + stable);
            }
        }
        List<XsltInstruction> body = parseInstructionList(store, elemId, sortContext);
        String select = sortContext.hasAttribute(store, elemId, "select") ? sortContext.getAttribute(store, elemId, "select").trim() : null;
        if (select != null && !body.isEmpty()) {
            throw new XsltStaticError("XTSE1015", "xsl:sort must not have both select attribute and a non-empty sequence constructor");
        }
        if (select == null && body.isEmpty()) {
            select = ".";
        }
        XPathNode selectAst = (select != null && !select.isEmpty()) ? LoaderUtils.parseXPath(select, sortContext.xpathDefaultNamespace(), sortContext.namespaces()) : null;
        if (selectAst == null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.selectAst() != null && (seq.children() == null || seq.children().isEmpty())) {
            selectAst = seq.selectAst();
            body = List.of();
        }
        String order = sortContext.hasAttribute(store, elemId, "order") ? sortContext.getAttribute(store, elemId, "order").trim() : "ascending";
        String dataType = sortContext.hasAttribute(store, elemId, "data-type") ? sortContext.getAttribute(store, elemId, "data-type").trim() : null;
        String caseOrder = sortContext.hasAttribute(store, elemId, "case-order") ? sortContext.getAttribute(store, elemId, "case-order").trim() : null;
        String lang = sortContext.hasAttribute(store, elemId, "lang") ? sortContext.getAttribute(store, elemId, "lang").trim() : null;
        String collation = sortContext.hasAttribute(store, elemId, "collation") ? sortContext.getAttribute(store, elemId, "collation").trim() : null;
        String defaultNs = sortContext.xpathDefaultNamespace();
        Map<String, String> sortNs = sortContext.namespaces();
        return new SortInstruction(select, selectAst, order, dataType, caseOrder, lang, collation, stable, body, sortNs, defaultNs,
                LoaderUtils.parseAvt(order, defaultNs, sortNs),
                LoaderUtils.parseAvt(dataType, defaultNs, sortNs),
                LoaderUtils.parseAvt(caseOrder, defaultNs, sortNs),
                LoaderUtils.parseAvt(lang, defaultNs, sortNs),
                LoaderUtils.parseAvt(collation, defaultNs, sortNs),
                LoaderUtils.parseAvt(stable, defaultNs, sortNs));
    }

    public IfInstruction parseIf(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("test"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "test") || context.getAttribute(store, elemId, "test").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:if must have a test attribute");
        }
        String test = context.getAttribute(store, elemId, "test").trim();
        XPathNode testAst = LoaderUtils.parseXPath(test, context.xpathDefaultNamespace(), context.namespaces());
        List<XsltInstruction> body = parseInstructionList(store, elemId, context);
        return new IfInstruction(test, testAst, body);
    }

    public ChooseInstruction parseChoose(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());
        List<ChooseInstruction.WhenClause> whenClauses = new ArrayList<>();
        List<XsltInstruction> otherwise = List.of();
        boolean seenOtherwise = false;

        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (!LoaderUtils.XSLT_NS.equals(store.getUri(c))) {
                    throw new XsltStaticError("XTSE0010", "Element <" + store.getQName(c) + "> is not permitted inside xsl:choose");
                }
                String local = store.getLocalName(c);
                if ("when".equals(local)) {
                    if (seenOtherwise) {
                        throw new XsltStaticError("XTSE0010", "xsl:when cannot follow xsl:otherwise");
                    }
                    ParseContext whenContext = context.withElementScope(store, c);
                    LoaderUtils.validateAllowedAttributes(store, c, Set.of("test"), whenContext.version(), whenContext.attributeOverrides());
                    if (!whenContext.hasAttribute(store, c, "test") || whenContext.getAttribute(store, c, "test").trim().isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:when must have a test attribute");
                    }
                    String test = whenContext.getAttribute(store, c, "test").trim();
                    XPathNode testAst = LoaderUtils.parseXPath(test, whenContext.xpathDefaultNamespace(), whenContext.namespaces());
                    whenClauses.add(new ChooseInstruction.WhenClause(test, testAst, parseInstructionList(store, c, whenContext)));
                } else if ("otherwise".equals(local)) {
                    if (seenOtherwise) {
                        throw new XsltStaticError("XTSE0010", "xsl:choose can have at most one xsl:otherwise");
                    }
                    ParseContext otherwiseContext = context.withElementScope(store, c);
                    LoaderUtils.validateAllowedAttributes(store, c, Set.of(), otherwiseContext.version(), otherwiseContext.attributeOverrides());
                    seenOtherwise = true;
                    otherwise = parseInstructionList(store, c, otherwiseContext);
                } else {
                    throw new XsltStaticError("XTSE0010", "Element <xsl:" + local + "> is not permitted inside xsl:choose");
                }
            } else if (kind == NodeKind.TEXT) {
                if (!context.getText(store, c).trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text is not permitted inside xsl:choose");
                }
            }
        }
        if (whenClauses.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:choose must contain at least one xsl:when clause");
        }
        return new ChooseInstruction(whenClauses, otherwise);
    }

    public CallTemplateInstruction parseCallTemplate(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "name") || context.getAttribute(store, elemId, "name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:call-template must have a name attribute");
        }
        String name = LoaderUtils.resolveQName(store, elemId, context.getAttribute(store, elemId, "name"));
        if (name != null && name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:call-template name cannot be in XSLT namespace: " + name);
        }
        List<WithParamInstruction> withParams = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "with-param".equals(store.getLocalName(c))) {
                    addWithParam(withParams, store, c, context);
                } else {
                    throw new XsltStaticError("XTSE0010", "Only xsl:with-param allowed inside xsl:call-template, found: <" + store.getQName(c) + ">");
                }
            } else if (kind == NodeKind.TEXT) {
                if (!context.getText(store, c).trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed inside xsl:call-template");
                }
            }
        }
        return new CallTemplateInstruction(name, withParams);
    }

    public VariableInstruction parseVariable(FlatNodeStore store, int elemId, ParseContext context) {
        String varXmlBase = context.getAttribute(store, elemId, "http://www.w3.org/XML/1998/namespace", "base");
        if (varXmlBase == null || varXmlBase.isEmpty()) {
            varXmlBase = context.getAttribute(store, elemId, "xml:base");
        }
        String activeBase = context.baseUri();
        if (varXmlBase != null && !varXmlBase.isEmpty()) {
            activeBase = FlatNodeStore.resolveUriString(activeBase, varXmlBase);
        }
        String varNs = LoaderUtils.extractXpathDefaultNamespace(store, elemId, context.attributeOverrides());
        String activeNs = varNs != null ? (varNs.isEmpty() ? null : varNs) : context.xpathDefaultNamespace();

        Boolean currentExpand = context.expandText();
        String expVal = LoaderUtils.extractExpandText(store, elemId, context.attributeOverrides());
        if (expVal != null) {
            currentExpand = LoaderUtils.parseExpandTextValue(expVal);
        }
        Map<String, String> varInScopeNs = store.getInScopeNamespaces(elemId);
        Map<String, String> varNamespaces = context.namespaces();
        if (varInScopeNs != null && !varInScopeNs.isEmpty()) {
            varNamespaces = new HashMap<>(context.namespaces() != null ? context.namespaces() : Map.of());
            varNamespaces.putAll(varInScopeNs);
        }
        ParseContext varContext = context
                .withNamespaces(varNamespaces)
                .withBaseUri(activeBase)
                .withXpathDefaultNamespace(activeNs)
                .withExpandText(currentExpand);
        Set<String> allowed = "param".equals(store.getLocalName(elemId))
                ? Set.of("name", "select", "as", "visibility", "static", "required", "tunnel")
                : Set.of("name", "select", "as", "visibility", "static");
        LoaderUtils.validateAllowedAttributes(store, elemId, allowed, varContext.version(), varContext.attributeOverrides());
        if (!varContext.hasAttribute(store, elemId, "name") || varContext.getAttribute(store, elemId, "name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:" + store.getLocalName(elemId) + " must have a name attribute");
        }
        int parentNode = store.getParent(elemId);
        boolean isTopLevel = parentNode != NodeStore.NULL_NODE && parentNode >= 0 &&
                (LoaderUtils.XSLT_NS.equals(store.getUri(parentNode)) &&
                        Set.of("stylesheet", "transform", "package").contains(store.getLocalName(parentNode)));
        if (isTopLevel && "param".equals(store.getLocalName(elemId)) && varContext.hasAttribute(store, elemId, "tunnel")) {
            throw new XsltStaticError("XTSE0020", "xsl:param as stylesheet parameter cannot have tunnel attribute");
        }
        String name = LoaderUtils.resolveQName(store, elemId, varContext.getAttribute(store, elemId, "name"));
        if (name != null && name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:variable name cannot be in XSLT namespace: " + name);
        }
        String select = varContext.hasAttribute(store, elemId, "select") ? varContext.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, varContext.xpathDefaultNamespace(), varContext.namespaces()) : null;
        List<XsltInstruction> body = parseInstructionList(store, elemId, varContext);
        if (select != null && !body.isEmpty()) {
            throw new XsltStaticError("XTSE0620", LoaderUtils.getSourceLocation(store, elemId), "xsl:" + store.getLocalName(elemId) + " cannot have both select attribute and non-empty content");
        }
        if (select == null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : LoaderUtils.parseXPath(select, varContext.xpathDefaultNamespace(), varContext.namespaces());
            body = List.of();
        }
        boolean isParam = "param".equals(store.getLocalName(elemId)) || "with-param".equals(store.getLocalName(elemId));
        SequenceType asType = varContext.hasAttribute(store, elemId, "as") ? LoaderUtils.parseSequenceType(varContext.getAttribute(store, elemId, "as").trim(), store, elemId, varContext.xpathDefaultNamespace()) : null;
        String asTypeStr = varContext.hasAttribute(store, elemId, "as") ? varContext.getAttribute(store, elemId, "as").trim() : null;
        String visibility = varContext.hasAttribute(store, elemId, "visibility") ? varContext.getAttribute(store, elemId, "visibility").trim() : null;
        if (visibility == null && varContext.isPackage() && isParam && !"with-param".equals(store.getLocalName(elemId))) {
            boolean inOverride = parentNode != NodeStore.NULL_NODE && parentNode >= 0 && "override".equals(store.getLocalName(parentNode));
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
        String elemVer = LoaderUtils.extractVersion(store, elemId, varContext.attributeOverrides());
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
        boolean required = false;
        if (varContext.hasAttribute(store, elemId, "required")) {
            String req = varContext.getAttribute(store, elemId, "required").trim();
            required = "yes".equals(req) || "true".equals(req) || "1".equals(req);
        }
        boolean isStatic = false;
        if (varContext.hasAttribute(store, elemId, "static")) {
            String s = varContext.getAttribute(store, elemId, "static").trim();
            isStatic = "yes".equals(s) || "true".equals(s) || "1".equals(s);
        }
        if (isTopLevel && isParam && required && !isStatic && visibility != null && !"public".equals(visibility) && !"final".equals(visibility) && !"abstract".equals(visibility)) {
            throw new XsltStaticError("XTSE0090", "Required stylesheet/package parameter cannot have visibility '" + visibility + "' (must be public, final, or abstract)");
        }
        return new VariableInstruction(name, select, selectAst, body, asType, visibility, asTypeStr, false, varContext.baseUri(), backwardsCompatible, required, isParam, varContext.namespaces(), varContext.xpathDefaultNamespace());
    }

    public MessageInstruction parseMessage(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "terminate", "error-code"), context.version(), context.attributeOverrides());

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String terminate = context.hasAttribute(store, elemId, "terminate") ? context.getAttribute(store, elemId, "terminate").trim() : "no";
        if (!terminate.contains("{")) {
            if (!("yes".equals(terminate) || "no".equals(terminate) || "true".equals(terminate) || "false".equals(terminate) || "1".equals(terminate) || "0".equals(terminate))) {
                throw new XsltStaticError("XTSE0020", "Invalid static terminate attribute on xsl:message: " + terminate);
            }
        }
        String errorCode = context.hasAttribute(store, elemId, "error-code") ? context.getAttribute(store, elemId, "error-code").trim() : null;
        List<XsltInstruction> children = parseInstructionList(store, elemId, context);
        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
        String defaultNs = context.xpathDefaultNamespace();
        AttributeValueTemplate terminateTemplate = LoaderUtils.parseAvt(terminate, defaultNs, inScopeNs);
        AttributeValueTemplate errorCodeTemplate = LoaderUtils.parseAvt(errorCode, defaultNs, inScopeNs);
        return new MessageInstruction(select, selectAst, terminate, errorCode, children, terminateTemplate, errorCodeTemplate);
    }

    public TryCatchInstruction parseTry(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "rollback-output"), context.version(), context.attributeOverrides());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String rollback = context.hasAttribute(store, elemId, "rollback-output") ? context.getAttribute(store, elemId, "rollback-output").trim() : "yes";

        List<XsltInstruction> tryBody = new ArrayList<>();
        List<TryCatchInstruction.CatchClause> catchClauses = new ArrayList<>();

        boolean inCatch = false;
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "catch".equals(store.getLocalName(c))) {
                    inCatch = true;
                    LoaderUtils.validateAllowedAttributes(store, c, Set.of("errors", "select"), context.version(), context.attributeOverrides());
                    ParseContext catchContext = context.withElementScope(store, c);
                    String errors = catchContext.hasAttribute(store, c, "errors") ? catchContext.getAttribute(store, c, "errors").trim() : "*";
                    String catchSelect = catchContext.hasAttribute(store, c, "select") ? catchContext.getAttribute(store, c, "select").trim() : null;
                    XPathNode catchSelectAst = catchSelect != null ? LoaderUtils.parseXPath(catchSelect, catchContext.xpathDefaultNamespace(), catchContext.namespaces()) : null;
                    List<XsltInstruction> catchBody = parseInstructionList(store, c, catchContext);
                    if (catchSelect != null && !catchBody.isEmpty()) {
                        throw new XsltStaticError("XTSE3150", LoaderUtils.getSourceLocation(store, c), "xsl:catch with select attribute must have empty content");
                    }
                    catchClauses.add(new TryCatchInstruction.CatchClause(errors, catchSelect, catchSelectAst, catchBody));
                } else if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "fallback".equals(store.getLocalName(c))) {
                    // xsl:fallback is permitted inside xsl:try (XSLT 3.0 §19.3)
                } else {
                    if (inCatch) {
                        throw new XsltStaticError("XTSE3140", "Non-catch instruction cannot follow xsl:catch in xsl:try");
                    }
                    if (select != null) {
                        throw new XsltStaticError("XTSE3140", LoaderUtils.getSourceLocation(store, elemId), "xsl:try with select attribute must only contain xsl:catch and xsl:fallback");
                    }
                    tryBody.add(parseInstruction(store, c, context));
                }
            } else if (!inCatch && kind == NodeKind.TEXT) {
                if (select != null) {
                    String t = store.getStringValue(c);
                    if (t != null && !t.isBlank()) {
                        throw new XsltStaticError("XTSE3140", LoaderUtils.getSourceLocation(store, elemId), "xsl:try with select attribute must not contain non-whitespace text");
                    }
                }
                outputBuilder.addTextNode(store, c, tryBody, context);
            }
        }

        if (catchClauses.isEmpty()) {
            throw new XsltStaticError("XTSE3140", "xsl:try must contain at least one xsl:catch clause");
        }

        tryBody = wrapConditionals(tryBody);
        return new TryCatchInstruction(select, selectAst, rollback, tryBody, catchClauses, LoaderUtils.getSourceLocation(store, elemId));
    }

    public IterateInstruction parseIterate(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        if (select == null || select.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:iterate must have a select attribute");
        }

        ParseContext iterContext = context.withInIterate(true);
        List<ParamInstruction> params = new ArrayList<>();
        Set<String> paramNames = new HashSet<>();
        List<XsltInstruction> body = new ArrayList<>();
        OnCompletionInstruction onCompletion = null;

        boolean inBody = false;
        Map<String, SequenceType> iterParams = new LinkedHashMap<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (iterContext.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "param".equals(store.getLocalName(c))) {
                    if (inBody) {
                        throw new XsltStaticError("XTSE0010", "xsl:param must appear before other instructions in xsl:iterate");
                    }
                    ParamInstruction p = parseParam(store, c, iterContext);
                    if (!paramNames.add(p.name())) {
                        throw new XsltStaticError("XTSE0580", "Duplicate param name in xsl:iterate: " + p.name());
                    }
                    if (p.required() || (p.asType() != null && !p.asType().allowsEmpty() && p.select() == null && p.selectAst() == null && (p.body() == null || p.body().isEmpty()))) {
                        throw new XsltStaticError("XTSE3520", "xsl:param within xsl:iterate cannot be mandatory: " + p.name());
                    }
                    params.add(p);
                    iterParams.put(p.name(), p.asType());
                } else {
                    inBody = true;
                }
            } else if (kind == NodeKind.TEXT) {
                String text = iterContext.getText(store, c);
                if (text != null && !text.isBlank()) {
                    inBody = true;
                }
            }
        }

        ParseContext bodyContext = iterContext.pushIterateParams(iterParams);
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (bodyContext.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "param".equals(store.getLocalName(c))) {
                    continue;
                }
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "on-completion".equals(store.getLocalName(c))) {
                    if (onCompletion != null) {
                        throw new XsltStaticError("XTSE0010", "xsl:iterate can contain at most one xsl:on-completion element");
                    }
                    onCompletion = parseOnCompletion(store, c, bodyContext);
                } else {
                    body.add(parseInstruction(store, c, bodyContext));
                }
            } else if (kind == NodeKind.TEXT) {
                String text = bodyContext.getText(store, c);
                if (text != null && !text.isBlank()) {
                    outputBuilder.addTextNode(store, c, body, bodyContext);
                }
            }
        }

        for (int i = 0; i < body.size(); i++) {
            XsltInstruction inst = body.get(i);
            if ((inst instanceof BreakInstruction || inst instanceof NextIterationInstruction) && i < body.size() - 1) {
                throw new XsltStaticError("XTSE3120", "xsl:break or xsl:next-iteration must be the last instruction in the sequence constructor");
            }
        }

        body = wrapConditionals(body);
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, iterContext.xpathDefaultNamespace(), iterContext.namespaces()) : null;
        return new IterateInstruction(select, selectAst, params, body, onCompletion);
    }

    public NextIterationInstruction parseNextIteration(FlatNodeStore store, int elemId, ParseContext context) {
        if (!context.inIterate()) {
            throw new XsltStaticError("XTSE3120", "xsl:next-iteration must be inside xsl:iterate");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());
        List<WithParamInstruction> withParams = new ArrayList<>();
        Set<String> wpNames = new HashSet<>();
        Map<String, SequenceType> enclosingIterParams = context.currentIterateParams();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "with-param".equals(store.getLocalName(c))) {
                    WithParamInstruction wp = parseWithParam(store, c, context);
                    if (!wpNames.add(wp.name())) {
                        throw new XsltStaticError("XTSE0670", "Duplicate with-param name in xsl:next-iteration: " + wp.name());
                    }
                    if (enclosingIterParams != null) {
                        if (!enclosingIterParams.containsKey(wp.name())) {
                            throw new XsltStaticError("XTSE3130", "Parameter " + wp.name() + " in xsl:next-iteration does not match any xsl:param of containing xsl:iterate");
                        }
                        if (wp.asType() == null && enclosingIterParams.get(wp.name()) != null) {
                            wp = new WithParamInstruction(wp.name(), wp.select(), wp.selectAst(), wp.tunnel(), wp.body(), enclosingIterParams.get(wp.name()));
                        }
                    }
                    withParams.add(wp);
                }
            }
        }
        return new NextIterationInstruction(withParams);
    }

    public BreakInstruction parseBreak(FlatNodeStore store, int elemId, ParseContext context) {
        if (!context.inIterate()) {
            throw new XsltStaticError("XTSE3120", "xsl:break must be inside xsl:iterate");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> body = parseInstructionList(store, elemId, context);
        if (select != null && !body.isEmpty()) {
            throw new XsltStaticError("XTSE3125", "xsl:break cannot have both a select attribute and non-empty content");
        }
        return new BreakInstruction(select, selectAst, body);
    }

    public OnCompletionInstruction parseOnCompletion(FlatNodeStore store, int elemId, ParseContext context) {
        context = context.withElementScope(store, elemId);
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> body = parseInstructionList(store, elemId, context);
        if (select != null && !body.isEmpty()) {
            throw new XsltStaticError("XTSE3125", "xsl:on-completion cannot have both a select attribute and non-empty content");
        }
        return new OnCompletionInstruction(select, selectAst, body);
    }

    public EvaluateInstruction parseEvaluate(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("xpath", "context-item", "with-params", "as", "namespace-context", "base-uri", "schema-aware"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "xpath")) {
            throw new XsltStaticError("XTSE3160", "xsl:evaluate must have an 'xpath' attribute");
        }
        String xpath = context.getAttribute(store, elemId, "xpath").trim();
        XPathNode xpathAst = LoaderUtils.parseXPath(xpath, context.xpathDefaultNamespace(), context.namespaces());
        String contextItem = context.hasAttribute(store, elemId, "context-item") ? context.getAttribute(store, elemId, "context-item").trim() : null;
        XPathNode contextItemAst = contextItem != null ? LoaderUtils.parseXPath(contextItem, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String withParamsExpr = context.hasAttribute(store, elemId, "with-params") ? context.getAttribute(store, elemId, "with-params").trim() : null;
        XPathNode withParamsAst = withParamsExpr != null ? LoaderUtils.parseXPath(withParamsExpr, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String as = context.hasAttribute(store, elemId, "as") ? context.getAttribute(store, elemId, "as").trim() : null;
        SequenceType asType = as != null ? LoaderUtils.parseSequenceType(as, store, elemId, context.xpathDefaultNamespace()) : null;
        String namespaceContext = context.hasAttribute(store, elemId, "namespace-context") ? context.getAttribute(store, elemId, "namespace-context").trim() : null;
        XPathNode namespaceContextAst = namespaceContext != null ? LoaderUtils.parseXPath(namespaceContext, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String baseUri = context.hasAttribute(store, elemId, "base-uri") ? context.getAttribute(store, elemId, "base-uri").trim() : null;
        String schemaAware = context.hasAttribute(store, elemId, "schema-aware") ? context.getAttribute(store, elemId, "schema-aware").trim() : null;
        if (schemaAware != null && !schemaAware.contains("{") && !schemaAware.contains("}")) {
            if (!LoaderUtils.isBooleanLiteral(schemaAware)) {
                throw new XsltStaticError("XTSE0020", "Invalid schema-aware attribute on xsl:evaluate: " + schemaAware);
            }
        }

        List<WithParamInstruction> withParams = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "with-param".equals(store.getLocalName(c))) {
                    addWithParam(withParams, store, c, context);
                } else if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "fallback".equals(store.getLocalName(c))) {
                    // xsl:fallback is allowed
                } else {
                    throw new XsltStaticError("XTSE0010", "Unexpected child element in xsl:evaluate: <" + store.getQName(c) + ">");
                }
            }
        }
        Map<String, String> staticNamespaces = store.getInScopeNamespaces(elemId);
        int evalId = LoaderUtils.INSTRUCTION_ID_COUNTER.getAndIncrement();
        String xpathDefaultNs = context.xpathDefaultNamespace();
        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(store, elemId);
        AttributeValueTemplate baseUriTemplate = LoaderUtils.parseAvt(baseUri, xpathDefaultNs, staticNamespaces);
        AttributeValueTemplate schemaAwareTemplate = LoaderUtils.parseAvt(schemaAware, xpathDefaultNs, staticNamespaces);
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
                defaultCollation,
                baseUriTemplate, schemaAwareTemplate
        );
        return inst;
    }

    private void addWithParam(List<WithParamInstruction> withParams, FlatNodeStore store, int c, ParseContext context) {
        WithParamInstruction wp = parseWithParam(store, c, context);
        for (WithParamInstruction existing : withParams) {
            if (existing.name().equals(wp.name()) && existing.tunnel() == wp.tunnel()) {
                throw new XsltStaticError("XTSE0670", LoaderUtils.getSourceLocation(store, c), "Duplicate xsl:with-param name: " + wp.name());
            }
        }
        withParams.add(wp);
    }
}
