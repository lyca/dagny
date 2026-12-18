// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.NamespaceAliasDefinition;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class LiteralAndTvtParser {

    private LiteralAndTvtParser() {
    }

    static void expandTvtInto(FlatNodeStore store, int nodeId, String raw, List<XsltInstruction> instructions,
            boolean doe, ParseContext context) {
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
                                    throw new StaticError("XTSE0350", "Elements are not allowed inside text value templates: " + raw);
                                }
                            }
                        }
                        throw new StaticError("XTSE0350", "Unclosed '{' in text value template: " + raw);
                    }

                    String expr = raw.substring(i + 1, close).trim();
                    if (LoaderUtils.isAbsentExpression(expr)) {
                        // Empty or comment-only TVT expression evaluates to empty sequence (produces no text)
                    } else {
                        XPathNode ast;
                        try {
                            ast = LoaderUtils.parseXPath(expr, context.xpathDefaultNamespace(), context.namespaces());
                        } catch (Exception e) {
                            throw new StaticError("XTSE0350", "Invalid XPath expression in text value template: " + expr, e);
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
                    throw new StaticError("XTSE0370", "Unmatched '}' in text value template: " + raw);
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

    static void addTextNode(FlatNodeStore store, int nodeId, List<XsltInstruction> instructions, ParseContext context) {
        String text = context.getText(store, nodeId);
        if (!text.isBlank() || LoaderUtils.isPreserveSpace(store, nodeId)) {
            if (store.getNodeKind(nodeId) == NodeKind.TEXT && !store.isCdata(nodeId) && Boolean.TRUE.equals(context.expandText())) {
                AttributeValueTemplate avt = AttributeValueTemplate.parse(text, context.xpathDefaultNamespace(), context.resolveInScopeNamespaces(store, nodeId));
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

    static NamespaceAliasDefinition findApplicableAlias(ParseContext context, String prefix, String uri) {
        if (context == null || context.namespaceAliases() == null || context.namespaceAliases().isEmpty()) {
            return null;
        }
        NamespaceAliasDefinition best = null;
        for (NamespaceAliasDefinition alias : context.namespaceAliases()) {
            String normUri = uri != null ? uri : "";
            String aliasUri = alias.stylesheetUri() != null ? alias.stylesheetUri() : "";
            boolean match = Objects.equals(normUri, aliasUri);
            if (match) {
                if (best == null || alias.importPrecedence() > best.importPrecedence()) {
                    best = alias;
                } else if (alias.importPrecedence() == best.importPrecedence()) {
                    if (!Objects.equals(alias.resultUri(), best.resultUri())) {
                        throw new StaticError("XTSE0810", "Conflicting namespace-alias declarations with same import precedence");
                    }
                }
            }
        }
        return best;
    }

    static Set<String> collectElementExcludedPrefixes(
            FlatNodeStore store, int elemId, ParseContext context, Map<String, String> elemInScopeNs) {
        if (store == null || elemId < 0 || store.getNodeKind(elemId) != NodeKind.ELEMENT) {
            return Set.of();
        }
        String excl;
        String ext;
        if (LoaderUtils.XSLT_NS.equals(store.getUri(elemId))) {
            excl = context.getAttribute(store, elemId, "exclude-result-prefixes");
            ext = context.getAttribute(store, elemId, "extension-element-prefixes");
        } else {
            excl = context.getAttribute(store, elemId, LoaderUtils.XSLT_NS, "exclude-result-prefixes");
            if (excl == null) {
                excl = context.getAttribute(store, elemId, "xsl:exclude-result-prefixes");
            }
            ext = context.getAttribute(store, elemId, LoaderUtils.XSLT_NS, "extension-element-prefixes");
            if (ext == null) {
                ext = context.getAttribute(store, elemId, "xsl:extension-element-prefixes");
            }
        }
        if (excl == null && ext == null) {
            return Set.of();
        }
        Set<String> excluded = new HashSet<>();
        addExcludedPrefixes(store, elemId, excl, ext, elemInScopeNs, excluded);
        return excluded.isEmpty() ? Set.of() : Set.copyOf(excluded);
    }

    private static void addExcludedPrefixes(
            FlatNodeStore store, int elemId, String excl, String ext,
            Map<String, String> currInScope, Set<String> excludedPrefixes) {
        if (excl != null) {
            Map<String, String> resolvedInScope = currInScope != null ? currInScope : store.getInScopeNamespaces(elemId);
            LoaderUtils.validateExcludeResultPrefixes(store, elemId, excl, resolvedInScope);
            for (String p : LoaderPatternAvtHelper.WHITESPACE_PATTERN.split(excl.trim())) {
                if ("#all".equals(p)) {
                    if (resolvedInScope != null) {
                        for (String prefix : resolvedInScope.keySet()) {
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
        if (ext != null) {
            for (String p : LoaderPatternAvtHelper.WHITESPACE_PATTERN.split(ext.trim())) {
                if ("#default".equals(p)) {
                    excludedPrefixes.add("");
                } else if (!p.isEmpty()) {
                    excludedPrefixes.add(p);
                }
            }
        }
    }

    static Map<String, String> getLiteralResultNamespaces(FlatNodeStore store, int elemId, ParseContext context) {
        return getLiteralResultNamespaces(store, elemId, context, context.resolveInScopeNamespaces(store, elemId), null, true);
    }

    static Map<String, String> getLiteralResultNamespaces(
            FlatNodeStore store, int elemId, ParseContext context,
            Map<String, String> nsMap, List<LoaderUtils.NodeAttribute> elemAttrs, boolean mutableResult) {
        ParseContext.InheritedScope inherited = context != null ? context.inheritedScope() : ParseContext.InheritedScope.NONE;
        int stopNode = (inherited.store() == store) ? inherited.excludedPrefixesNodeId() : NodeStore.NULL_NODE;
        Set<String> baseExcluded = (stopNode >= 0) ? inherited.excludedPrefixes() : Set.of();
        Set<String> excludedPrefixes = null;

        int curr = elemId;
        while (curr != NodeStore.NULL_NODE && curr >= 0) {
            if (curr == stopNode) {
                break;
            }
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                String excl = null;
                String ext = null;
                if (curr == elemId && elemAttrs != null) {
                    for (LoaderUtils.NodeAttribute attr : elemAttrs) {
                        if (LoaderUtils.XSLT_NS.equals(attr.uri()) || attr.qName().startsWith("xsl:")) {
                            String local = attr.localName() != null ? attr.localName()
                                    : (attr.qName().startsWith("xsl:") ? attr.qName().substring(4) : attr.qName());
                            if ("exclude-result-prefixes".equals(local)) {
                                excl = attr.value();
                            } else if ("extension-element-prefixes".equals(local)) {
                                ext = attr.value();
                            }
                        }
                    }
                } else if (LoaderUtils.XSLT_NS.equals(store.getUri(curr))) {
                    excl = context.getAttribute(store, curr, "exclude-result-prefixes");
                    ext = context.getAttribute(store, curr, "extension-element-prefixes");
                } else {
                    excl = context.getAttribute(store, curr, LoaderUtils.XSLT_NS, "exclude-result-prefixes");
                    if (excl == null) {
                        excl = context.getAttribute(store, curr, "xsl:exclude-result-prefixes");
                    }
                    ext = context.getAttribute(store, curr, LoaderUtils.XSLT_NS, "extension-element-prefixes");
                    if (ext == null) {
                        ext = context.getAttribute(store, curr, "xsl:extension-element-prefixes");
                    }
                }
                if (excl != null || ext != null) {
                    if (excludedPrefixes == null) {
                        excludedPrefixes = new HashSet<>(baseExcluded);
                    }
                    Map<String, String> currNs = (curr == elemId) ? nsMap : context.resolveInScopeNamespaces(store, curr);
                    addExcludedPrefixes(store, curr, excl, ext, currNs, excludedPrefixes);
                }
            }
            curr = store.getParent(curr);
        }
        Set<String> effectiveExcluded = excludedPrefixes != null ? excludedPrefixes : baseExcluded;

        Set<String> aliasTargetUris = null;
        boolean hasAliases = context != null && context.namespaceAliases() != null && !context.namespaceAliases().isEmpty();
        if (hasAliases) {
            aliasTargetUris = new HashSet<>();
            for (NamespaceAliasDefinition alias : context.namespaceAliases()) {
                NamespaceAliasDefinition active = findApplicableAlias(context, null, alias.stylesheetUri());
                if (active != null && active.resultUri() != null && !active.resultUri().isEmpty()) {
                    aliasTargetUris.add(active.resultUri());
                }
            }
        }
        Set<String> usedPrefixes = null;
        List<LoaderUtils.NodeAttribute> attrs = elemAttrs != null
                ? elemAttrs
                : LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides());
        for (LoaderUtils.NodeAttribute attr : attrs) {
            if (attr.prefix() != null && !attr.prefix().isEmpty() && !"xmlns".equals(attr.prefix())) {
                if (usedPrefixes == null) {
                    usedPrefixes = new HashSet<>(4);
                }
                usedPrefixes.add(attr.prefix());
            }
        }
        Map<String, String> result = null;
        for (var entry : nsMap.entrySet()) {
            String p = entry.getKey();
            String u = entry.getValue();

            NamespaceAliasDefinition alias = hasAliases ? findApplicableAlias(context, p, u) : null;
            if (alias != null) {
                String resPrefix = alias.resultPrefix() != null ? alias.resultPrefix() : "";
                String resUri = alias.resultUri() != null ? alias.resultUri() : "";
                if (result == null) result = new HashMap<>(4);
                result.put(resPrefix, resUri);
                continue;
            }

            boolean isAliasTarget = aliasTargetUris != null && aliasTargetUris.contains(u);
            if (LoaderUtils.XSLT_NS.equals(u) && !isAliasTarget) {
                continue;
            }
            if (effectiveExcluded.contains(p) && (usedPrefixes == null || !usedPrefixes.contains(p)) && !isAliasTarget) {
                continue;
            }
            if (result == null) result = new HashMap<>(4);
            result.put(p, u);
        }
        if (result == null) {
            return mutableResult ? new HashMap<>(2) : Map.of();
        }
        return result;
    }

    static LiteralResultElement parseLiteralResultElement(FlatNodeStore store, int elemId, ParseContext context,
            InstructionBuilder instructionBuilder) {
        String prefix = store.getPrefix(elemId);
        String localName = store.getLocalName(elemId);
        String uri = store.getUri(elemId);

        NamespaceAliasDefinition elemAlias = findApplicableAlias(context, prefix, uri);
        if (elemAlias != null) {
            prefix = elemAlias.resultPrefix().isEmpty() ? null : elemAlias.resultPrefix();
            uri = elemAlias.resultUri();
        }

        List<String> useAttributeSets = List.of();
        List<LoaderUtils.NodeAttribute> attrs = LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides());
        Map<String, AttributeValueTemplate> attributes = attrs.isEmpty() ? Map.of() : new LinkedHashMap<>();
        List<NamespaceAliasDefinition> attrAliases = null;
        Map<String, String> elemInScopeNs = context.resolveInScopeNamespaces(store, elemId);
        boolean inheritNamespaces = true;
        boolean hasXslVersionAttr = false;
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
                    throw new StaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (xsl:type on literal result element)");
                }
                if ("inherit-namespaces".equals(local)) {
                    inheritNamespaces = LoaderUtils.parseBooleanAttribute(attr.value().trim(), "xsl:inherit-namespaces");
                    continue;
                }
                if ("exclude-result-prefixes".equals(local)) {
                    LoaderUtils.validateExcludeResultPrefixes(store, elemId, attr.value(), elemInScopeNs);
                    continue;
                }
                if ("version".equals(local)) {
                    hasXslVersionAttr = true;
                    continue;
                }
                if ("expand-text".equals(local) || "xpath-default-namespace".equals(local) ||
                        "default-mode".equals(local) || "default-collation".equals(local) ||
                        "extension-element-prefixes".equals(local) || "use-when".equals(local) ||
                        "on-empty".equals(local)) {
                    continue;
                }
                if (LoaderUtils.isForwardsCompatible(store, elemId, context.version(), context.attributeOverrides())) {
                    continue;
                }
                throw new StaticError("XTSE0805", "Unknown XSLT attribute on literal result element: " + attr.qName());
            }
            String attrName = attr.qName();
            String attrPrefix = attr.prefix();
            String attrUri = attr.uri();
            NamespaceAliasDefinition attrAlias = (attrUri != null && !attrUri.isEmpty()) ? findApplicableAlias(context, attrPrefix, attrUri) : null;
            if (attrAlias != null) {
                String local = attr.localName() != null ? attr.localName() : attrName;
                attrName = attrAlias.resultPrefix().isEmpty() ? local : attrAlias.resultPrefix() + ":" + local;
                if (attrAliases == null) attrAliases = new ArrayList<>(2);
                attrAliases.add(attrAlias);
            }
            attributes.put(attrName, AttributeValueTemplate.parse(attr.value(), context.xpathDefaultNamespace(), elemInScopeNs));
        }

        boolean needsAliasNs = (elemAlias != null && uri != null && !uri.isEmpty()) || (attrAliases != null && !attrAliases.isEmpty());
        Map<String, String> inScopeNs = getLiteralResultNamespaces(store, elemId, context, elemInScopeNs, attrs, needsAliasNs);
        if (elemAlias != null && uri != null && !uri.isEmpty()) {
            inScopeNs.put(prefix != null ? prefix : "", uri);
        }
        if (attrAliases != null) {
            for (NamespaceAliasDefinition attrAlias : attrAliases) {
                if (attrAlias.resultUri() != null && !attrAlias.resultUri().isEmpty()) {
                    String ap = attrAlias.resultPrefix() != null ? attrAlias.resultPrefix() : "";
                    inScopeNs.put(ap, attrAlias.resultUri());
                }
            }
        }
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        Boolean backwardsCompatible = null;
        String elemVer = context.version();
        if (elemVer != null && !elemVer.isEmpty()) {
            try {
                boolean bc = Double.parseDouble(elemVer) < 2.0;
                if (bc || hasXslVersionAttr) {
                    backwardsCompatible = bc;
                }
            } catch (Exception ignored) {}
        }
        return new LiteralResultElement(prefix, localName, uri, useAttributeSets, attributes, inScopeNs, children,
                context.resolveDefaultCollation(store, elemId), context.baseUri(), backwardsCompatible, inheritNamespaces);
    }
}
