// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeKeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parses iteration-with-sort, grouping, and merge XSLT instructions
 * ({@code xsl:for-each}, {@code xsl:for-each-group}, {@code xsl:perform-sort},
 * {@code xsl:sort}, and {@code xsl:merge} / {@code xsl:merge-source} / {@code xsl:merge-key}).
 */
final class GroupingAndMergeInstructionBuilder {
    private final InstructionBuilder instructionBuilder;

    GroupingAndMergeInstructionBuilder(InstructionBuilder instructionBuilder) {
        this.instructionBuilder = instructionBuilder;
    }

    ForEachInstruction parsePerformSort(FlatNodeStore store, int elemId, ParseContext context) {
        context = context.withInIterate(false);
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
                    body.removeIf(inst -> inst instanceof LiteralText lt && lt.text().trim().isEmpty());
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
                body.add(instructionBuilder.parseInstruction(store, c, context));
            } else if (kind == NodeKind.TEXT) {
                if (rawSelect != null) {
                    String text = store.getStringValue(c);
                    if (text != null && !text.isBlank()) {
                        throw new XsltStaticError("XTSE1040", LoaderUtils.getSourceLocation(store, elemId), "xsl:perform-sort with select attribute must not contain non-whitespace text");
                    }
                }
                int before = body.size();
                instructionBuilder.getOutputBuilder().addTextNode(store, c, body, context);
                context.recordLocations(body, before, LoaderUtils.getSourceLocation(store, c));
            }
        }
        body = instructionBuilder.wrapConditionals(body, context);
        return new ForEachInstruction(select, selectAst, sorts, body, context.xpathDefaultNamespace(), LoaderUtils.getInScopeDefaultCollation(store, elemId), true);
    }

    ForEachInstruction parseForEach(FlatNodeStore store, int elemId, ParseContext context) {
        context = context.withInIterate(false);
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());
        String selectRaw = context.getAttribute(store, elemId, "select");
        if (selectRaw == null) {
            throw new XsltStaticError("XTSE0010", "xsl:for-each must have a select attribute");
        }
        String select = selectRaw.trim();
        XPathNode selectAst = LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces());
        List<SortInstruction> sorts = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "sort".equals(store.getLocalName(c))) {
                    body.removeIf(inst -> inst instanceof LiteralText lt && lt.text().trim().isEmpty());
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + store.getLocalName(elemId));
                    }
                    sorts.add(parseSort(store, c, sorts.isEmpty(), context));
                    continue;
                }
                body.add(instructionBuilder.parseInstruction(store, c, context));
            } else if (kind == NodeKind.TEXT) {
                int before = body.size();
                instructionBuilder.getOutputBuilder().addTextNode(store, c, body, context);
                context.recordLocations(body, before, LoaderUtils.getSourceLocation(store, c));
            }
        }
        body = instructionBuilder.wrapConditionals(body, context);
        return new ForEachInstruction(select, selectAst, sorts, body, context.xpathDefaultNamespace(), LoaderUtils.getInScopeDefaultCollation(store, elemId), false);
    }

    ForEachGroupInstruction parseForEachGroup(FlatNodeStore store, int elemId, ParseContext context) {
        context = context.withInIterate(false);
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "group-by", "group-adjacent", "group-starting-with", "group-ending-with", "composite", "collation"), context.version(), context.attributeOverrides());

        String selectRaw = context.getAttribute(store, elemId, "select");
        if (selectRaw == null) {
            throw new XsltStaticError("XTSE0010", "xsl:for-each-group must have a select attribute");
        }
        String select = selectRaw.trim();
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
                    body.removeIf(inst -> inst instanceof LiteralText lt && lt.text().trim().isEmpty());
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + store.getLocalName(elemId));
                    }
                    sorts.add(parseSort(store, c, sorts.isEmpty(), context));
                    continue;
                }
                body.add(instructionBuilder.parseInstruction(store, c, context));
            } else if (kind == NodeKind.TEXT) {
                int before = body.size();
                instructionBuilder.getOutputBuilder().addTextNode(store, c, body, context);
                context.recordLocations(body, before, LoaderUtils.getSourceLocation(store, c));
            }
        }
        body = instructionBuilder.wrapConditionals(body, context);
        String collation = context.hasAttribute(store, elemId, "collation") ? context.getAttribute(store, elemId, "collation").trim() : null;
        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(store, elemId);
        AttributeValueTemplate collationTemplate = LoaderUtils.parseAvt(collation, context.xpathDefaultNamespace(), context.namespaces());
        return new ForEachGroupInstruction(
                select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst,
                groupStartingWith, groupStartingWithAst, groupEndingWith, groupEndingWithAst,
                bindGroup, bindGroupingKey, collation, defaultCollation, composite, sorts, body, collationTemplate
        );
    }

    SortInstruction parseSort(FlatNodeStore store, int elemId, boolean isFirstSort, ParseContext context) {
        ParseContext sortContext = context.withElementScope(store, elemId).withInIterate(false);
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
        List<XsltInstruction> body = instructionBuilder.parseInstructionList(store, elemId, sortContext);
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
        if (lang != null && !lang.isEmpty() && !lang.contains("{") && !lang.contains("}") && !lang.matches("^[a-zA-Z]{1,8}(-[a-zA-Z0-9]{1,8})*$")) {
            throw new XsltStaticError("XTSE0020", "Invalid lang attribute on xsl:sort: " + lang);
        }
        String collation = sortContext.hasAttribute(store, elemId, "collation") ? sortContext.getAttribute(store, elemId, "collation").trim() : null;
        String defaultNs = sortContext.xpathDefaultNamespace();
        Map<String, String> sortNs = sortContext.namespaces();
        SortInstruction result = new SortInstruction(select, selectAst, order, dataType, caseOrder, lang, collation, stable, body, sortNs, defaultNs,
                LoaderUtils.parseAvt(order, defaultNs, sortNs),
                LoaderUtils.parseAvt(dataType, defaultNs, sortNs),
                LoaderUtils.parseAvt(caseOrder, defaultNs, sortNs),
                LoaderUtils.parseAvt(lang, defaultNs, sortNs),
                LoaderUtils.parseAvt(collation, defaultNs, sortNs),
                LoaderUtils.parseAvt(stable, defaultNs, sortNs));
        sortContext.recordLocation(result, LoaderUtils.getSourceLocation(store, elemId));
        return result;
    }

    MergeInstruction parseMerge(FlatNodeStore store, int elemId, ParseContext context) {
        context = context.withInIterate(false);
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
                    actionChildren.addAll(instructionBuilder.parseInstructionList(store, c, context));
                } else if ("fallback".equals(localName)) {
                    if (!seenAction) {
                        throw new XsltStaticError("XTSE0010", "xsl:fallback can appear only after xsl:merge-action child element in xsl:merge");
                    }
                    if (fallbacks == null) {
                        fallbacks = new ArrayList<>();
                    }
                    fallbacks.addAll(instructionBuilder.parseInstructionList(store, c, context));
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

    MergeSourceDefinition parseMergeSource(FlatNodeStore store, int elemId, ParseContext context) {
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

        String useAccumulators = context.hasAttribute(store, elemId, "use-accumulators")
                ? context.getAttribute(store, elemId, "use-accumulators").trim()
                : null;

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
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:merge-source)");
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
        return new MergeSourceDefinition(name, forEachItem, forEachItemAst, forEachSource, forEachSourceAst, select, selectAst, sortBeforeMerge, streamable, validation, mergeKeys, baseUri, useAccumulators);
    }

    MergeKeyDefinition parseMergeKey(FlatNodeStore store, int elemId, ParseContext context) {
        context = context.withElementScope(store, elemId).withInIterate(false);
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "lang", "order", "collation", "data-type", "case-order"), context.version(), context.attributeOverrides());

        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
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
}
