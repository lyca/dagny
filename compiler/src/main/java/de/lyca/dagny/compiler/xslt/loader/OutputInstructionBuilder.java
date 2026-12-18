// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.CommentInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyOfInstruction;
import de.lyca.dagny.compiler.xslt.model.DocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.MapEntryInstruction;
import de.lyca.dagny.compiler.xslt.model.MapInstruction;
import de.lyca.dagny.compiler.xslt.model.NamespaceInstruction;
import de.lyca.dagny.compiler.xslt.model.NumberInstruction;
import de.lyca.dagny.compiler.xslt.model.OnEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.ProcessingInstructionInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class OutputInstructionBuilder {
    private final InstructionBuilder instructionBuilder;

    public OutputInstructionBuilder(InstructionBuilder instructionBuilder) {
        this.instructionBuilder = instructionBuilder;
    }

    public InstructionBuilder getInstructionBuilder() {
        return instructionBuilder;
    }

    public void expandTvtInto(FlatNodeStore store, int nodeId, String raw, List<XsltInstruction> instructions, boolean doe, ParseContext context) {
        LiteralAndTvtParser.expandTvtInto(store, nodeId, raw, instructions, doe, context);
    }

    public void addTextNode(FlatNodeStore store, int nodeId, List<XsltInstruction> instructions, ParseContext context) {
        LiteralAndTvtParser.addTextNode(store, nodeId, instructions, context);
    }

    public void parseTextInto(FlatNodeStore store, int elemId, List<XsltInstruction> instructions, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("disable-output-escaping"), context.version(), context.attributeOverrides());
        StringBuilder sb = new StringBuilder();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                throw new StaticError("XTSE0010", "Element <" + store.getQName(c) + "> is not permitted inside xsl:text");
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
            AttributeValueTemplate avt = AttributeValueTemplate.parse(content, context.xpathDefaultNamespace(), context.resolveInScopeNamespaces(store, elemId));
            instructions.add(new TextInstruction(content, doe, avt));
        } else {
            instructions.add(new TextInstruction(content, doe));
        }
    }

    public ResultDocumentInstruction parseResultDocument(FlatNodeStore store, int elemId, ParseContext context) {
        return ResultDocumentOptionParser.parse(store, elemId, context, instructionBuilder);
    }

    public SequenceInstruction parseSequence(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());
        String select = context.getAttribute(store, elemId, "select");
        if (select != null) select = select.trim();
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.resolveInScopeNamespaces(store, elemId)) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new StaticError("XTSE3185", "xsl:sequence cannot have both a select attribute and non-empty content");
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
            throw new StaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:copy");
        }
        if (type != null) {
            throw new StaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:copy)");
        }

        String select = context.getAttribute(store, elemId, "select");
        if (select != null) select = select.trim();
        if (select == null && isInsideFunction(store, elemId) && !isInsideFocusSettingInstruction(store, elemId)) {
            throw new TypeError("XTTE0945", "xsl:copy without select inside xsl:function has no context item");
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
            throw new StaticError("XTSE0010", "xsl:copy-of requires a select attribute");
        }
        if (type != null && validation != null) {
            throw new StaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:copy-of");
        }
        if (type != null) {
            throw new StaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:copy-of)");
        }

        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (!children.isEmpty()) {
            throw new StaticError("XTSE0260", "xsl:copy-of element must be empty");
        }

        String select = context.getAttribute(store, elemId, "select").trim();
        XPathNode selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        return new CopyOfInstruction(select, selectAst, copyNamespaces, copyAccumulators);
    }

    public Map<String, String> getLiteralResultNamespaces(FlatNodeStore store, int elemId, ParseContext context) {
        return LiteralAndTvtParser.getLiteralResultNamespaces(store, elemId, context);
    }

    public NumberInstruction parseNumber(FlatNodeStore store, int elemId, ParseContext context) {
        return SimpleOutputInstructionParser.parseNumber(store, elemId, context);
    }

    public WherePopulatedInstruction parseWherePopulated(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        return new WherePopulatedInstruction(children);
    }

    public SourceDocumentInstruction parseSourceDocument(FlatNodeStore store, int elemId, ParseContext context) {
        return SimpleOutputInstructionParser.parseSourceDocument(store, elemId, context, instructionBuilder);
    }

    public OnEmptyInstruction parseOnEmpty(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.insideConditionalConstructor()) {
            throw new StaticError("XTSE0010", "xsl:on-empty cannot be contained within another xsl:on-empty or xsl:on-non-empty instruction");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        ParseContext condCtx = context.withInsideConditionalConstructor(true);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, condCtx);
        if (select != null && !children.isEmpty()) {
            throw new StaticError("XTSE0010", "xsl:on-empty cannot have both a select attribute and non-empty content");
        }
        return new OnEmptyInstruction(select, selectAst, children);
    }

    public OnNonEmptyInstruction parseOnNonEmpty(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.insideConditionalConstructor()) {
            throw new StaticError("XTSE0010", "xsl:on-non-empty cannot be contained within another xsl:on-empty or xsl:on-non-empty instruction");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        ParseContext condCtx = context.withInsideConditionalConstructor(true);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, condCtx);
        if (select != null && !children.isEmpty()) {
            throw new StaticError("XTSE0010", "xsl:on-non-empty cannot have both a select attribute and non-empty content");
        }
        return new OnNonEmptyInstruction(select, selectAst, children);
    }

    public CommentInstruction parseComment(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new StaticError("XTSE0940", "xsl:comment cannot have both a select attribute and non-empty content");
        }
        return new CommentInstruction(select, selectAst, children);
    }

    public ProcessingInstructionInstruction parseProcessingInstruction(FlatNodeStore store, int elemId, ParseContext context) {
        if (!context.hasAttribute(store, elemId, "name")) {
            throw new StaticError("XTSE0020", "Missing required attribute 'name' on <xsl:processing-instruction>");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "select"), context.version(), context.attributeOverrides());

        String rawName = context.getAttribute(store, elemId, "name");
        String name = rawName != null ? rawName.trim() : "";
        if (!name.contains("{")) {
            if (!LoaderUtils.isValidNCName(name) || "xml".equalsIgnoreCase(name)) {
                throw new DynamicError("XTDE0890", "Invalid processing instruction name: " + name);
            }
        }

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new StaticError("XTSE0880", "xsl:processing-instruction cannot have both a select attribute and non-empty content");
        }
        Map<String, String> inScopeNs = context.resolveInScopeNamespaces(store, elemId);
        AttributeValueTemplate nameTemplate = LoaderUtils.parseAvt(name, context.xpathDefaultNamespace(), inScopeNs);
        return new ProcessingInstructionInstruction(name, select, selectAst, children, nameTemplate);
    }

    public ElementInstruction parseElement(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.hasAttribute(store, elemId, "type")) {
            throw new StaticError("XTSE1660", "Schema-aware type attribute is not supported: " + context.getAttribute(store, elemId, "type"));
        }
        if (context.hasAttribute(store, elemId, "validation")) {
            LoaderUtils.validateValidationAttribute(context.getAttribute(store, elemId, "validation"), "xsl:element");
        }
        if (!context.hasAttribute(store, elemId, "name")) {
            throw new StaticError("XTSE0020", "Missing required attribute 'name' on <xsl:element>");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "namespace", "inherit-namespaces", "use-attribute-sets", "type", "validation"), context.version(), context.attributeOverrides());

        boolean inheritNamespaces = true;
        if (context.hasAttribute(store, elemId, "inherit-namespaces")) {
            String inh = context.getAttribute(store, elemId, "inherit-namespaces").trim();
            if ("no".equals(inh) || "false".equals(inh) || "0".equals(inh)) inheritNamespaces = false;
            else if (!"yes".equals(inh) && !"true".equals(inh) && !"1".equals(inh)) throw new StaticError("XTSE0020", "Invalid value for inherit-namespaces: " + inh);
        }

        String name = context.getAttribute(store, elemId, "name").trim();
        String ns = context.hasAttribute(store, elemId, "namespace") ? context.getAttribute(store, elemId, "namespace").trim() : null;

        Map<String, String> inScopeNs = context.resolveInScopeNamespaces(store, elemId);
        String defaultNs = context.xpathDefaultNamespace();

        if (!name.contains("{")) {
            if (!LoaderUtils.isValidQName(name)) {
                throw new DynamicError("XTDE0820", "Invalid QName in xsl:element name: " + name);
            }
            if (name.startsWith("xmlns:")) {
                throw new DynamicError("XTDE0830", "xsl:element name cannot start with 'xmlns:'");
            }
            if (name.contains(":") && ns == null) {
                String prefix = name.substring(0, name.indexOf(':'));
                if (!inScopeNs.containsKey(prefix)) {
                    throw new DynamicError("XTDE0830", "Undeclared prefix in xsl:element name: " + prefix);
                }
            }
        }

        List<String> useAttributeSets = LoaderUtils.parseUseAttributeSets(context.getAttribute(store, elemId, "use-attribute-sets"));
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        AttributeValueTemplate nameTemplate = LoaderUtils.parseAvt(name, defaultNs, inScopeNs);
        AttributeValueTemplate nsTemplate = LoaderUtils.parseAvt(ns, defaultNs, inScopeNs);
        return new ElementInstruction(LoaderUtils.INSTRUCTION_ID_COUNTER.getAndIncrement(), name, ns, inScopeNs, defaultNs, useAttributeSets, children, nameTemplate, nsTemplate, inheritNamespaces);
    }

    public AttributeInstruction parseAttribute(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.hasAttribute(store, elemId, "type")) {
            throw new StaticError("XTSE1660", "Schema-aware type attribute is not supported: " + context.getAttribute(store, elemId, "type"));
        }
        if (context.hasAttribute(store, elemId, "validation")) {
            LoaderUtils.validateValidationAttribute(context.getAttribute(store, elemId, "validation"), "xsl:attribute");
        }
        if (!context.hasAttribute(store, elemId, "name")) {
            throw new StaticError("XTSE0010", "Missing required attribute 'name' on <xsl:attribute>");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "namespace", "select", "separator", "type", "validation"), context.version(), context.attributeOverrides());

        String name = context.getAttribute(store, elemId, "name").trim();
        String ns = context.hasAttribute(store, elemId, "namespace") ? context.getAttribute(store, elemId, "namespace").trim() : null;
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;

        Map<String, String> inScopeNs = context.resolveInScopeNamespaces(store, elemId);

        if (!name.contains("{")) {
            if (!LoaderUtils.isValidQName(name)) {
                throw new DynamicError("XTDE0850", "Invalid QName in xsl:attribute name: " + name);
            }
            boolean hasNonEmptyNs = ns != null && !ns.isEmpty();
            if (name.equals("xmlns") || (name.startsWith("xmlns:") && !hasNonEmptyNs)) {
                throw new DynamicError("XTDE0855", "xsl:attribute name cannot be 'xmlns' or start with 'xmlns:'");
            }
            if (name.contains(":") && ns == null) {
                String prefix = name.substring(0, name.indexOf(':'));
                if (!"xml".equals(prefix) && !inScopeNs.containsKey(prefix)) {
                    throw new DynamicError("XTDE0860", "Undeclared prefix in xsl:attribute name: " + prefix);
                }
            }
        }

        String activeBase = ModuleIncludeHelper.resolveEffectiveBase(store, elemId, context.attributeOverrides(), context.baseUri());
        ParseContext attrCtx = context.withBaseUri(activeBase);
        String separator = context.hasAttribute(store, elemId, "separator") ? context.getAttribute(store, elemId, "separator") : (select != null ? " " : "");
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, attrCtx.xpathDefaultNamespace(), attrCtx.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, attrCtx);
        AttributeValueTemplate nameTemplate = LoaderUtils.parseAvt(name, attrCtx.xpathDefaultNamespace(), inScopeNs);
        AttributeValueTemplate nsTemplate = LoaderUtils.parseAvt(ns, attrCtx.xpathDefaultNamespace(), inScopeNs);
        if (select != null && !children.isEmpty()) {
            throw new StaticError("XTSE0840", LoaderUtils.getSourceLocation(store, elemId), "xsl:attribute cannot have both select attribute and non-empty content");
        }
        AttributeValueTemplate separatorTemplate = LoaderUtils.parseAvt(separator, attrCtx.xpathDefaultNamespace(), inScopeNs);
        return new AttributeInstruction(LoaderUtils.INSTRUCTION_ID_COUNTER.getAndIncrement(), name, ns, inScopeNs, select, selectAst, children, separator, nameTemplate, nsTemplate, separatorTemplate, attrCtx.baseUri());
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
        String separator = context.hasAttribute(store, elemId, "separator") ? context.getAttribute(store, elemId, "separator") : null;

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
                throw new StaticError("XTSE0870", "xsl:value-of cannot have both a select attribute and non-fallback children");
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
        return new ValueOfInstruction(select, selectAst, doe, separator, body, context.resolveDefaultCollation(store, elemId), context.baseUri(), backwardsCompatible, separatorTemplate);
    }

    public LiteralResultElement parseLiteralResultElement(FlatNodeStore store, int elemId, ParseContext context) {
        return LiteralAndTvtParser.parseLiteralResultElement(store, elemId, context, instructionBuilder);
    }

    public NamespaceInstruction parseNamespace(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "select"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "name")) {
            throw new StaticError("XTSE0020", "Missing name attribute on xsl:namespace");
        }
        String name = context.getAttribute(store, elemId, "name").trim();
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new StaticError("XTSE0910", "xsl:namespace cannot have both a select attribute and non-fallback children");
        }
        if (!name.contains("{")) {
            if ("xmlns".equals(name) || (!name.isEmpty() && !LoaderUtils.isValidNCName(name))) {
                throw new DynamicError("XTDE0920", "Invalid namespace name: " + name);
            }
        }
        Map<String, String> inScopeNs = context.resolveInScopeNamespaces(store, elemId);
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
            throw new StaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:document");
        }
        if (type != null) {
            throw new StaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:document)");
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
            throw new StaticError("XTSE0020", "xsl:map-entry must have a key attribute");
        }
        String key = context.getAttribute(store, elemId, "key").trim();
        if (key.isEmpty()) {
            throw new StaticError("XTSE0020", "key attribute on xsl:map-entry cannot be empty");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("key", "select"), context.version(), context.attributeOverrides());
        XPathNode keyAst = LoaderUtils.parseXPath(key, context.xpathDefaultNamespace(), context.namespaces());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new StaticError("XTSE3280", "xsl:map-entry cannot have both select attribute and sequence constructor content");
        }
        return new MapEntryInstruction(key, keyAst, select, selectAst, children);
    }

    public AnalyzeStringInstruction parseAnalyzeString(FlatNodeStore store, int elemId, ParseContext context) {
        return SimpleOutputInstructionParser.parseAnalyzeString(store, elemId, context, instructionBuilder);
    }
}
