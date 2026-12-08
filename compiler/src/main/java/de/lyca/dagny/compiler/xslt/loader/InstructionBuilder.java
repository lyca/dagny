// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.ApplyImportsInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AssertInstruction;
import de.lyca.dagny.compiler.xslt.model.BreakInstruction;
import de.lyca.dagny.compiler.xslt.model.CallTemplateInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.ConditionalSequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.EvaluateInstruction;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeKeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.MessageInstruction;
import de.lyca.dagny.compiler.xslt.model.NextIterationInstruction;
import de.lyca.dagny.compiler.xslt.model.NextMatchInstruction;
import de.lyca.dagny.compiler.xslt.model.OnCompletionInstruction;
import de.lyca.dagny.compiler.xslt.model.OnEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.UnsupportedInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class InstructionBuilder {
    private final OutputInstructionBuilder outputBuilder;
    private final ControlFlowInstructionBuilder controlFlowBuilder;
    private final GroupingAndMergeInstructionBuilder groupingMergeBuilder;

    public InstructionBuilder() {
        this.outputBuilder = new OutputInstructionBuilder(this);
        this.controlFlowBuilder = new ControlFlowInstructionBuilder(this);
        this.groupingMergeBuilder = new GroupingAndMergeInstructionBuilder(this);
    }

    public InstructionBuilder(OutputInstructionBuilder outputBuilder) {
        this.outputBuilder = outputBuilder != null ? outputBuilder : new OutputInstructionBuilder(this);
        this.controlFlowBuilder = new ControlFlowInstructionBuilder(this);
        this.groupingMergeBuilder = new GroupingAndMergeInstructionBuilder(this);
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

        boolean preserveIterate = context.inIterate() && parent >= 0
                && LoaderUtils.XSLT_NS.equals(store.getUri(parent))
                && Set.of("if", "when", "otherwise", "try", "catch", "where-populated",
                        "on-empty", "on-non-empty", "sequence", "fallback").contains(store.getLocalName(parent));
        ParseContext childContext = context
                .withNamespaces(listActiveNamespaces)
                .withExpandText(currentExpand)
                .withXpathDefaultNamespace(activeNs)
                .withDefaultMode(activeMode)
                .withInIterate(preserveIterate);

        List<XsltInstruction> instructions = new ArrayList<>();

        boolean allowParam = LoaderUtils.XSLT_NS.equals(store.getUri(parent)) && "template".equals(store.getLocalName(parent));
        boolean seenInstruction = false;
        boolean seenParam = false;
        Set<String> declaredParamNames = new HashSet<>();
        int lastTailNodeId = NodeStore.NULL_NODE;
        if (preserveIterate) {
            for (int c = store.getFirstChild(parent); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                if (childContext.isExcluded(c)) continue;
                byte kind = store.getNodeKind(c);
                if (kind == NodeKind.ELEMENT) {
                    if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && Set.of("param", "context-item", "fallback").contains(store.getLocalName(c))) continue;
                    lastTailNodeId = c;
                } else if (kind == NodeKind.TEXT) {
                    String val = childContext.getText(store, c);
                    if (!val.trim().isEmpty()) lastTailNodeId = c;
                }
            }
        }
        for (int c = store.getFirstChild(parent); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (childContext.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT && LoaderUtils.XSLT_NS.equals(store.getUri(c))) {
                switch (store.getLocalName(c)) {
                    case "import" -> throw new XsltStaticError("XTSE0190", "xsl:import must be a top-level element");
                    case "include" -> throw new XsltStaticError("XTSE0170", "xsl:include is only allowed as a top-level element");
                    case "import-schema" -> throw new XsltStaticError("XTSE0200", "xsl:import-schema is only allowed as a top-level element");
                    case "sort" -> throw new XsltStaticError("XTSE0010", "xsl:sort is not allowed in this context");
                    case "with-param" -> throw new XsltStaticError("XTSE0010", "xsl:with-param is not allowed in this context");
                    case "when", "otherwise" -> throw new XsltStaticError("XTSE0010", "xsl:" + store.getLocalName(c) + " is only allowed inside xsl:choose");
                    case "on-completion" -> throw new XsltStaticError("XTSE0010", "xsl:on-completion is only allowed as a child of xsl:iterate");
                }
            }
        }
        for (int c = store.getFirstChild(parent); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (childContext.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                String uri = store.getUri(c);
                String local = store.getLocalName(c);
                if (LoaderUtils.XSLT_NS.equals(uri) && "text".equals(local)) {
                    seenInstruction = true;
                    int before = instructions.size();
                    outputBuilder.parseTextInto(store, c, instructions, childContext);
                    childContext.recordLocations(instructions, before, LoaderUtils.getSourceLocation(store, c));
                } else if (LoaderUtils.XSLT_NS.equals(uri) && "param".equals(local)) {
                    if (!allowParam || seenInstruction) {
                        throw new XsltStaticError("XTSE0010", "xsl:param is not allowed in this position");
                    }
                    seenParam = true;
                    instructions.removeIf(inst -> inst instanceof LiteralText lt && lt.text().trim().isEmpty());
                    ParamInstruction pi = parseParam(store, c, childContext);
                    String paramKey = (pi.tunnel() ? "tunnel:" : "non-tunnel:") + pi.name();
                    if (!declaredParamNames.add(paramKey)) {
                        throw new XsltStaticError("XTSE0580", LoaderUtils.getSourceLocation(store, c), "Duplicate parameter name: " + pi.name());
                    }
                    instructions.add(pi);
                } else if (LoaderUtils.XSLT_NS.equals(uri) && "context-item".equals(local)) {
                    if (!allowParam || seenInstruction || seenParam) {
                        throw new XsltStaticError("XTSE0010", "xsl:context-item must appear first in xsl:template");
                    }
                    instructions.removeIf(inst -> inst instanceof LiteralText lt && lt.text().trim().isEmpty());
                    continue;
                } else if (LoaderUtils.XSLT_NS.equals(uri) && "fallback".equals(local)) {
                    seenInstruction = true;
                    continue;
                } else {
                    seenInstruction = true;
                    instructions.add(parseInstruction(store, c, childContext.withInIterate(preserveIterate && c == lastTailNodeId)));
                }
            } else if (kind == NodeKind.TEXT) {
                String val = childContext.getText(store, c);
                if (!val.trim().isEmpty()) {
                    seenInstruction = true;
                }
                int before = instructions.size();
                outputBuilder.addTextNode(store, c, instructions, childContext);
                childContext.recordLocations(instructions, before, LoaderUtils.getSourceLocation(store, c));
            }
        }

        for (int i = 0; i < instructions.size(); i++) {
            XsltInstruction inst = instructions.get(i);
            if ((inst instanceof BreakInstruction || inst instanceof NextIterationInstruction) && i < instructions.size() - 1) {
                throw new XsltStaticError("XTSE3120", "xsl:break or xsl:next-iteration must be the last instruction in the sequence constructor");
            }
        }
        return wrapConditionals(instructions, childContext);
    }

    List<XsltInstruction> wrapConditionals(List<XsltInstruction> instructions) {
        return wrapConditionals(instructions, null);
    }

    List<XsltInstruction> wrapConditionals(List<XsltInstruction> instructions, ParseContext context) {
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
            ConditionalSequenceInstruction cond = new ConditionalSequenceInstruction(instructions);
            if (context != null && !instructions.isEmpty()) {
                context.copyLocation(instructions.getFirst(), cond);
            }
            wrapped.add(cond);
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

        Set<String> activeExtPrefixes = ModuleIncludeHelper.collectExtensionPrefixes(store, elemId, context.extensionNamespaces(), context.attributeOverrides(), null);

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

        XsltInstruction inst = parseInstructionInternal(store, elemId, elemContext);
        SourceLocation loc = LoaderUtils.getSourceLocation(store, elemId);
        elemContext.recordLocation(inst, loc);
        if (inst instanceof SequenceInstruction si) {
            elemContext.recordLocations(si.children(), 0, loc);
        }
        return inst;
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
                case "on-completion" -> throw new XsltStaticError("XTSE0010", "xsl:on-completion is only allowed as a child of xsl:iterate");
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
        if (LoaderUtils.RESERVED_EXTENSION_NAMESPACES.contains(store.getUri(elemId))) {
            throw new XsltStaticError("XTSE0800", LoaderUtils.getSourceLocation(store, elemId),
                    "Reserved namespace cannot be used for an extension instruction: " + store.getUri(elemId));
        }
        if ("http://exslt.org/common".equals(store.getUri(elemId)) && "document".equals(store.getLocalName(elemId))) {
            return outputBuilder.parseResultDocument(store, elemId, context);
        }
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
        return controlFlowBuilder.parseAssert(store, elemId, context);
    }

    public ForkInstruction parseFork(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseFork(store, elemId, context);
    }

    public MergeInstruction parseMerge(FlatNodeStore store, int elemId, ParseContext context) {
        return groupingMergeBuilder.parseMerge(store, elemId, context);
    }

    public MergeSourceDefinition parseMergeSource(FlatNodeStore store, int elemId, ParseContext context) {
        return groupingMergeBuilder.parseMergeSource(store, elemId, context);
    }

    public MergeKeyDefinition parseMergeKey(FlatNodeStore store, int elemId, ParseContext context) {
        return groupingMergeBuilder.parseMergeKey(store, elemId, context);
    }

    public NextMatchInstruction parseNextMatch(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseNextMatch(store, elemId, context);
    }

    public ApplyImportsInstruction parseApplyImports(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseApplyImports(store, elemId, context);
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
        } else if (context.defaultMode() != null) {
            mode = context.defaultMode();
        }
        boolean checkApplyModes = context.declaredModesRequired();
        Set<String> declaredApplyNames = context.declaredModeNames() != null ? context.declaredModeNames() : Set.of();
        String currentDefMode = context.defaultMode() != null ? context.defaultMode() : "#default";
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
        if (context.hasAttribute(store, elemId, "static")) {
            String st = context.getAttribute(store, elemId, "static").trim();
            if ("yes".equals(st) || "true".equals(st) || "1".equals(st)) {
                throw new XsltStaticError("XTSE0020", "static='yes' is only allowed on top-level xsl:param");
            }
        }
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
                .withExpandText(currentExpand)
                .withInIterate(false);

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
        SequenceType asType = paramContext.hasAttribute(store, elemId, "as") ? LoaderUtils.parseSequenceType(paramContext.getAttribute(store, elemId, "as").trim(), store, elemId, paramContext.xpathDefaultNamespace()) : null;
        if (select == null && asType != null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : LoaderUtils.parseXPath(select, paramContext.xpathDefaultNamespace(), paramContext.namespaces());
            body = List.of();
        }
        LoaderUtils.validateStaticSequenceType(name, asType, select, selectAst, body, "XTTE0600");
        ParamInstruction result = new ParamInstruction(name, select, selectAst, tunnel, required, body, asType);
        paramContext.recordLocation(result, LoaderUtils.getSourceLocation(store, elemId));
        return result;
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
                .withExpandText(currentExpand)
                .withInIterate(false);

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
        SequenceType asType = withParamContext.hasAttribute(store, elemId, "as") ? LoaderUtils.parseSequenceType(withParamContext.getAttribute(store, elemId, "as").trim(), store, elemId, withParamContext.xpathDefaultNamespace()) : null;
        if (select == null && asType != null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : LoaderUtils.parseXPath(select, withParamContext.xpathDefaultNamespace(), withParamContext.namespaces());
            body = List.of();
        }
        LoaderUtils.validateStaticSequenceType(name, asType, select, selectAst, body, "XTTE0590");
        WithParamInstruction result = new WithParamInstruction(name, select, selectAst, tunnel, body, asType);
        withParamContext.recordLocation(result, LoaderUtils.getSourceLocation(store, elemId));
        return result;
    }

    public ForEachInstruction parsePerformSort(FlatNodeStore store, int elemId, ParseContext context) {
        return groupingMergeBuilder.parsePerformSort(store, elemId, context);
    }

    public ForEachInstruction parseForEach(FlatNodeStore store, int elemId, ParseContext context) {
        return groupingMergeBuilder.parseForEach(store, elemId, context);
    }

    public ForEachGroupInstruction parseForEachGroup(FlatNodeStore store, int elemId, ParseContext context) {
        return groupingMergeBuilder.parseForEachGroup(store, elemId, context);
    }

    public SortInstruction parseSort(FlatNodeStore store, int elemId, ParseContext context) {
        return groupingMergeBuilder.parseSort(store, elemId, true, context);
    }

    public SortInstruction parseSort(FlatNodeStore store, int elemId, boolean isFirstSort, ParseContext context) {
        return groupingMergeBuilder.parseSort(store, elemId, isFirstSort, context);
    }

    public IfInstruction parseIf(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseIf(store, elemId, context);
    }

    public ChooseInstruction parseChoose(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseChoose(store, elemId, context);
    }

    public CallTemplateInstruction parseCallTemplate(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseCallTemplate(store, elemId, context);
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
                .withExpandText(currentExpand)
                .withInIterate(false);
        Set<String> allowed = "param".equals(store.getLocalName(elemId))
                ? Set.of("name", "select", "as", "static", "required", "tunnel")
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
            if (LoaderUtils.parseBooleanAttribute(varContext.getAttribute(store, elemId, "tunnel"), "tunnel")) {
                throw new XsltStaticError("XTSE0020", "xsl:param as stylesheet parameter cannot have tunnel attribute");
            }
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
        boolean isParam = "param".equals(store.getLocalName(elemId)) || "with-param".equals(store.getLocalName(elemId));
        SequenceType asType = varContext.hasAttribute(store, elemId, "as") ? LoaderUtils.parseSequenceType(varContext.getAttribute(store, elemId, "as").trim(), store, elemId, varContext.xpathDefaultNamespace()) : null;
        if (select == null && asType != null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : LoaderUtils.parseXPath(select, varContext.xpathDefaultNamespace(), varContext.namespaces());
            body = List.of();
        }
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
        VariableInstruction result = new VariableInstruction(name, select, selectAst, body, asType, visibility, asTypeStr, false, varContext.baseUri(), backwardsCompatible, required, isParam, varContext.namespaces(), varContext.xpathDefaultNamespace());
        varContext.recordLocation(result, LoaderUtils.getSourceLocation(store, elemId));
        return result;
    }

    public MessageInstruction parseMessage(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseMessage(store, elemId, context);
    }

    public TryCatchInstruction parseTry(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseTry(store, elemId, context);
    }

    public IterateInstruction parseIterate(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseIterate(store, elemId, context);
    }

    public NextIterationInstruction parseNextIteration(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseNextIteration(store, elemId, context);
    }

    public BreakInstruction parseBreak(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseBreak(store, elemId, context);
    }

    public OnCompletionInstruction parseOnCompletion(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseOnCompletion(store, elemId, context);
    }

    public EvaluateInstruction parseEvaluate(FlatNodeStore store, int elemId, ParseContext context) {
        return controlFlowBuilder.parseEvaluate(store, elemId, context);
    }

    void addWithParam(List<WithParamInstruction> withParams, FlatNodeStore store, int c, ParseContext context) {
        WithParamInstruction wp = parseWithParam(store, c, context);
        for (WithParamInstruction existing : withParams) {
            if (existing.name().equals(wp.name()) && existing.tunnel() == wp.tunnel()) {
                throw new XsltStaticError("XTSE0670", LoaderUtils.getSourceLocation(store, c), "Duplicate xsl:with-param name: " + wp.name());
            }
        }
        withParams.add(wp);
    }
}
