// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AccumulatorRule;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.NamespaceAliasDefinition;
import de.lyca.dagny.compiler.xslt.model.PriorityCalculator;
import de.lyca.dagny.compiler.xslt.model.WhitespaceRule;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parses top-level XSLT declarations: {@code xsl:key}, {@code xsl:accumulator},
 * {@code xsl:attribute-set}, {@code xsl:namespace-alias}, and
 * {@code xsl:strip-space}/{@code xsl:preserve-space}.
 */
final class TopLevelDeclarationBuilder {

    private TopLevelDeclarationBuilder() {}

    static KeyDefinition parseKey(FlatNodeStore store, int elemId, ParseContext context, InstructionBuilder instructionBuilder) {
        context = context.withElementScope(store, elemId);
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "match", "use", "composite", "collation"), context.version(), context.attributeOverrides());
        String rawName = context.getAttribute(store, elemId, "name");
        rawName = rawName != null ? rawName.trim() : "";
        if (rawName.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "Missing name attribute on xsl:key");
        }
        String name = LoaderUtils.resolveQName(store, elemId, rawName);
        if (name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:key name cannot be in XSLT namespace: " + name);
        }
        String match = context.getAttribute(store, elemId, "match");
        match = match != null ? match.trim() : "";
        if (match.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "Missing match attribute on xsl:key");
        }
        if (LoaderUtils.containsUnquotedBrace(match)) {
            throw new XsltStaticError("XTSE0340", "Unquoted curly brace in key match pattern: " + match);
        }
        String use = context.getAttribute(store, elemId, "use");
        use = use != null ? use.trim() : "";
        List<XsltInstruction> body = new ArrayList<>();
        boolean hasNonWhitespaceText = false;
        for (int child = store.getFirstChild(elemId); child != NodeStore.NULL_NODE; child = store.getNextSibling(child)) {
            if (context.isExcluded(child)) continue;
            if (store.getNodeKind(child) == NodeKind.ELEMENT) {
                body.add(instructionBuilder.parseInstruction(store, child, context));
            } else if (store.getNodeKind(child) == NodeKind.TEXT) {
                String t = store.getStringValue(child);
                if (t != null && !t.trim().isEmpty()) {
                    hasNonWhitespaceText = true;
                }
            }
        }
        boolean hasContent = !body.isEmpty() || hasNonWhitespaceText;
        if (use.isEmpty() && !hasContent) {
            throw new XsltStaticError("XTSE1205", "Missing use attribute or content on xsl:key");
        }
        if (!use.isEmpty() && hasContent) {
            throw new XsltStaticError("XTSE1205", "xsl:key cannot have both use attribute and content");
        }
        XPathNode matchAst = LoaderUtils.parseXPath(match, context.xpathDefaultNamespace(), context.namespaces());
        XPathNode useAst = !use.isEmpty() ? LoaderUtils.parseXPath(use, context.xpathDefaultNamespace(), context.namespaces()) : null;
        boolean composite = false;
        if (context.hasAttribute(store, elemId, "composite")) {
            String compVal = context.getAttribute(store, elemId, "composite").trim();
            composite = LoaderUtils.parseBooleanAttribute(compVal, "composite");
        }
        String collation = context.hasAttribute(store, elemId, "collation") ? context.getAttribute(store, elemId, "collation").trim() : LoaderUtils.getInScopeDefaultCollation(store, elemId);
        if (collation != null && !CollationRegistry.isRecognized(collation)) {
            throw new XsltStaticError("XTSE1210", "Unrecognized collation on xsl:key: " + collation);
        }
        return new KeyDefinition(name, match, matchAst, use, useAst, composite, collation, !body.isEmpty(), body);
    }

    static AccumulatorDefinition parseAccumulator(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context, InstructionBuilder instructionBuilder) {
        context = context.withElementScope(store, elemId);
        for (LoaderUtils.NodeAttribute attr : LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides())) {
            String aname = attr.qName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (aname.contains(":")) {
                    String uri = attr.uri();
                    if (uri != null && !LoaderUtils.XSLT_NS.equals(uri)) {
                        continue;
                    }
                }
                if (!Set.of("name", "initial-value", "as", "streamable").contains(aname) && !aname.startsWith("_")) {
                    if (!LoaderUtils.isForwardsCompatible(store, elemId, context.version(), context.attributeOverrides())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:accumulator>");
                    }
                }
            }
        }
        if (!context.hasAttribute(store, elemId, "name")) {
            throw new XsltStaticError("XTSE0010", "xsl:accumulator requires a name attribute");
        }
        String aName = context.getAttribute(store, elemId, "name").trim();
        if (!LoaderUtils.isValidQName(aName)) {
            throw new XsltStaticError("XTSE0020", "Invalid QName for xsl:accumulator name: " + aName);
        }
        if (!context.hasAttribute(store, elemId, "initial-value")) {
            throw new XsltStaticError("XTSE0010", "xsl:accumulator requires an initial-value attribute");
        }
        String initialValue = context.getAttribute(store, elemId, "initial-value").trim();

        boolean streamable = false;
        if (context.hasAttribute(store, elemId, "streamable")) {
            String str = context.getAttribute(store, elemId, "streamable").trim();
            if (!Set.of("yes", "no", "true", "false", "1", "0").contains(str)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for streamable on xsl:accumulator: " + str);
            }
            streamable = "yes".equals(str) || "true".equals(str) || "1".equals(str);
        }

        String qnameKey;
        if (aName.startsWith("Q{")) {
            qnameKey = aName;
        } else if (aName.contains(":")) {
            String prefix = aName.substring(0, aName.indexOf(":"));
            String local = aName.substring(aName.indexOf(":") + 1);
            String uri = store.getInScopeNamespaces(elemId).get(prefix);
            if (uri == null) {
                throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accumulator name: " + prefix);
            }
            qnameKey = "Q{" + uri + "}" + local;
        } else {
            qnameKey = aName;
        }

        String asType = context.hasAttribute(store, elemId, "as") ? context.getAttribute(store, elemId, "as").trim() : null;
        SequenceType asSeqType = asType != null ? LoaderUtils.parseSequenceType(asType, store, elemId, context.xpathDefaultNamespace()) : null;
        XPathNode initAst = LoaderUtils.parseXPath(initialValue, context.xpathDefaultNamespace(), context.namespaces());

        List<AccumulatorRule> rules = new ArrayList<>();
        for (int rChild = store.getFirstChild(elemId); rChild != NodeStore.NULL_NODE; rChild = store.getNextSibling(rChild)) {
            if (context.isExcluded(rChild)) continue;
            if (store.getNodeKind(rChild) != NodeKind.ELEMENT) continue;
            if (LoaderUtils.XSLT_NS.equals(store.getUri(rChild)) && "accumulator-rule".equals(store.getLocalName(rChild))) {
                for (LoaderUtils.NodeAttribute raAttr : LoaderUtils.getEffectiveAttributes(store, rChild, context.attributeOverrides())) {
                    String raName = raAttr.qName();
                    if (!raName.startsWith("xmlns") && !raName.startsWith("xml:")) {
                        if (raName.contains(":")) {
                            String uri = raAttr.uri();
                            if (uri != null && !LoaderUtils.XSLT_NS.equals(uri)) {
                                continue;
                            }
                        }
                        if (!Set.of("match", "phase", "select").contains(raName) && !raName.startsWith("_")
                                && !LoaderUtils.STANDARD_ATTRIBUTES.contains(raName)) {
                            if (!LoaderUtils.isForwardsCompatible(store, rChild, context.version(), context.attributeOverrides())) {
                                throw new XsltStaticError("XTSE0090", "Attribute '" + raName + "' not allowed on <xsl:accumulator-rule>");
                            }
                        }
                    }
                }
                if (!context.hasAttribute(store, rChild, "match")) {
                    throw new XsltStaticError("XTSE0010", "xsl:accumulator-rule requires a match attribute");
                }
                String match = context.getAttribute(store, rChild, "match").trim();
                String phase = "start-tag";
                if (context.hasAttribute(store, rChild, "phase")) {
                    String p = context.getAttribute(store, rChild, "phase").trim();
                    if ("start".equals(p) || "start-tag".equals(p)) {
                        phase = "start-tag";
                    } else if ("end".equals(p) || "end-tag".equals(p)) {
                        phase = "end-tag";
                    } else {
                        throw new XsltStaticError("XTSE0020", "Invalid phase on xsl:accumulator-rule: " + p);
                    }
                }

                ParseContext ruleContext = context.withElementScope(store, rChild);
                String select = context.hasAttribute(store, rChild, "select") ? context.getAttribute(store, rChild, "select").trim() : null;
                XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, ruleContext.xpathDefaultNamespace(), ruleContext.namespaces()) : null;
                List<XsltInstruction> body = null;

                boolean hasChildren = false;
                for (int bc = store.getFirstChild(rChild); bc != NodeStore.NULL_NODE; bc = store.getNextSibling(bc)) {
                    if (context.isExcluded(bc)) continue;
                    if (store.getNodeKind(bc) == NodeKind.ELEMENT) {
                        hasChildren = true;
                        break;
                    }
                }
                if (select != null && hasChildren) {
                    throw new XsltStaticError("XTSE0010", "xsl:accumulator-rule cannot have both a select attribute and child instructions");
                }
                if (select == null && hasChildren) {
                    body = instructionBuilder.parseInstructionList(store, rChild, ruleContext);
                }

                for (String subPattern : LoaderUtils.splitUnionPatterns(match)) {
                    XPathNode parsedAst = XPathParser.parse(subPattern, ruleContext.xpathDefaultNamespace(), ruleContext.namespaces());
                    checkNoVariableNamed(parsedAst, "value", "Variable $value cannot be referenced in accumulator-rule match pattern");
                    for (XPathNode branchAst : LoaderUtils.unwrapTopLevelUnion(parsedAst)) {
                        double priority = PriorityCalculator.calculateDefaultPriority(branchAst);
                        rules.add(new AccumulatorRule(subPattern, branchAst, phase, select, selectAst, body, priority));
                    }
                }
            } else {
                throw new XsltStaticError("XTSE0010", "Unexpected child element in xsl:accumulator: " + store.getLocalName(rChild));
            }
        }

        if (rules.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:accumulator must have at least one xsl:accumulator-rule");
        }

        return new AccumulatorDefinition(aName, qnameKey, asType, asSeqType, initialValue, initAst, streamable, rules, importPrecedence);
    }

    static AttributeSetDefinition parseAttributeSet(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context, InstructionBuilder instructionBuilder) {
        String activeBase = ModuleIncludeHelper.resolveEffectiveBase(store, elemId, context.attributeOverrides(), context.baseUri());
        ParseContext childCtx = context.withTemplateDepth(context.templateDepth() + 1).withBaseUri(activeBase);
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "use-attribute-sets", "visibility", "streamable"), context.version(), context.attributeOverrides());
        String rawName = context.getAttribute(store, elemId, "name");
        rawName = rawName != null ? rawName.trim() : "";
        if (rawName.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "name attribute missing on xsl:attribute-set");
        }
        String name = LoaderUtils.resolveQName(store, elemId, rawName);
        List<String> useAttributeSets = LoaderUtils.parseUseAttributeSets(context.getAttribute(store, elemId, "use-attribute-sets"));
        List<AttributeInstruction> attributes = new ArrayList<>();
        for (int child = store.getFirstChild(elemId); child != NodeStore.NULL_NODE; child = store.getNextSibling(child)) {
            if (context.isExcluded(child)) continue;
            int kind = store.getNodeKind(child);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(child)) && "attribute".equals(store.getLocalName(child))) {
                    AttributeInstruction attr = instructionBuilder.getOutputBuilder().parseAttribute(store, child, childCtx);
                    childCtx.recordLocation(attr, LoaderUtils.getSourceLocation(store, child));
                    attributes.add(attr);
                } else {
                    throw new XsltStaticError("XTSE0010", "Only xsl:attribute is allowed inside xsl:attribute-set, found: <" + store.getQName(child) + ">");
                }
            } else if (kind == NodeKind.TEXT) {
                String text = context.getText(store, child);
                if (text != null && !text.trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text is not allowed inside xsl:attribute-set");
                }
            }
        }
        String visibility = context.hasAttribute(store, elemId, "visibility") ? context.getAttribute(store, elemId, "visibility").trim() : null;
        if (visibility != null) {
            if (!LoaderUtils.VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "Invalid visibility on xsl:attribute-set: " + visibility);
            }
            if ("abstract".equals(visibility)) {
                if (!context.isPackage()) {
                    throw new XsltStaticError("XTSE0020", "xsl:attribute-set visibility='abstract' only allowed in xsl:package");
                }
                if (!attributes.isEmpty() || !useAttributeSets.isEmpty()) {
                    throw new XsltStaticError("XTSE3025", "abstract xsl:attribute-set cannot have content or use-attribute-sets");
                }
            }
        }
        boolean streamable = false;
        if (context.hasAttribute(store, elemId, "streamable")) {
            String s = context.getAttribute(store, elemId, "streamable").trim();
            if ("yes".equals(s) || "true".equals(s) || "1".equals(s)) {
                streamable = true;
            } else if ("no".equals(s) || "false".equals(s) || "0".equals(s)) {
                streamable = false;
            } else {
                throw new XsltStaticError("XTSE0020", "Invalid streamable attribute on xsl:attribute-set: " + s);
            }
        }
        return new AttributeSetDefinition(name, useAttributeSets, attributes, importPrecedence, visibility, streamable);
    }

    static NamespaceAliasDefinition parseNamespaceAlias(FlatNodeStore store, int elemId, int precedence, ParseContext context) {
        LoaderUtils.validateEmptyElement(store, elemId, "xsl:namespace-alias");
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("stylesheet-prefix", "result-prefix"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "stylesheet-prefix") || !context.hasAttribute(store, elemId, "result-prefix")) {
            throw new XsltStaticError("XTSE0010", LoaderUtils.getSourceLocation(store, elemId), "xsl:namespace-alias requires stylesheet-prefix and result-prefix attributes");
        }
        String stylesheetPrefix = context.getAttribute(store, elemId, "stylesheet-prefix");
        stylesheetPrefix = stylesheetPrefix != null ? stylesheetPrefix.trim() : "";
        String resultPrefix = context.getAttribute(store, elemId, "result-prefix");
        resultPrefix = resultPrefix != null ? resultPrefix.trim() : "";

        Map<String, String> inScope = store.getInScopeNamespaces(elemId);
        validateNamespaceAliasPrefix(store, elemId, stylesheetPrefix, inScope, "stylesheet-prefix");
        validateNamespaceAliasPrefix(store, elemId, resultPrefix, inScope, "result-prefix");

        if ("#default".equals(stylesheetPrefix)) stylesheetPrefix = "";
        if ("#default".equals(resultPrefix)) resultPrefix = "";

        String stylesheetUri = inScope != null ? inScope.get(stylesheetPrefix.isEmpty() ? "" : stylesheetPrefix) : null;
        String resultUri = inScope != null ? inScope.get(resultPrefix.isEmpty() ? "" : resultPrefix) : null;
        if ("xml".equals(stylesheetPrefix) && stylesheetUri == null) stylesheetUri = "http://www.w3.org/XML/1998/namespace";
        if ("xml".equals(resultPrefix) && resultUri == null) resultUri = "http://www.w3.org/XML/1998/namespace";
        return new NamespaceAliasDefinition(stylesheetPrefix, resultPrefix, stylesheetUri, resultUri, precedence);
    }

    private static void validateNamespaceAliasPrefix(FlatNodeStore store, int elemId, String prefix, Map<String, String> inScope, String attrName) {
        if ("#default".equals(prefix) || "xml".equals(prefix)) {
            return;
        }
        if (prefix.isEmpty() || !LoaderUtils.isValidNCName(prefix) || inScope == null || !inScope.containsKey(prefix) || inScope.get(prefix) == null) {
            throw new XsltStaticError("XTSE0812", LoaderUtils.getSourceLocation(store, elemId), "Prefix '" + prefix + "' specified for " + attrName + " is not declared in scope");
        }
    }

    static void parseStripOrPreserveSpace(FlatNodeStore store, int elemId, boolean strip, List<WhitespaceRule> whitespaceRules, int precedence, int declOrder, ParseContext context) {
        context = context.withElementScope(store, elemId);
        LoaderUtils.validateEmptyElement(store, elemId, "xsl:" + store.getLocalName(elemId));
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("elements"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "elements")) {
            throw new XsltStaticError("XTSE0010", "Missing required attribute 'elements' on <xsl:" + store.getLocalName(elemId) + ">");
        }
        String elementsAttr = context.getAttribute(store, elemId, "elements").trim();
        if (elementsAttr.isEmpty()) {
            return;
        }

        String[] tokens = elementsAttr.split("\\s+");
        String defaultNs = context.xpathDefaultNamespace();
        for (String token : tokens) {
            token = token.trim();
            if (token.isEmpty()) continue;

            String nsUri;
            String local;
            double priority;

            if ("*".equals(token)) {
                nsUri = null;
                local = null;
                priority = -0.5;
            } else if (token.startsWith("*:") && token.length() > 2) {
                nsUri = null;
                local = token.substring(2);
                priority = -0.25;
            } else if (token.startsWith("Q{")) {
                int closeBrace = token.indexOf("}");
                if (closeBrace < 0) {
                    throw new XsltStaticError("XTSE0280", "Malformed URI qualified name in elements: " + token);
                }
                String uri = token.substring(2, closeBrace);
                String rest = token.substring(closeBrace + 1);
                if ("*".equals(rest)) {
                    nsUri = uri;
                    local = null;
                    priority = -0.25;
                } else {
                    nsUri = uri;
                    local = rest;
                    priority = 0.0;
                }
            } else if (token.contains(":")) {
                int colon = token.indexOf(":");
                String prefix = token.substring(0, colon);
                String rest = token.substring(colon + 1);
                String uri = LoaderUtils.resolvePrefixForNameTest(store, elemId, prefix, context.attributeOverrides());
                if (uri == null) {
                    throw new XsltStaticError("XTSE0280", "Undeclared prefix in NameTest: " + prefix);
                }
                if ("*".equals(rest)) {
                    nsUri = uri;
                    local = null;
                    priority = -0.25;
                } else {
                    nsUri = uri;
                    local = rest;
                    priority = 0.0;
                }
            } else {
                nsUri = defaultNs != null ? defaultNs : "";
                local = token;
                priority = 0.0;
            }

            whitespaceRules.add(new WhitespaceRule(strip, nsUri, local, priority, precedence, declOrder));
        }
    }

    private static void checkNoVariableNamed(XPathNode node, String varName, String message) {
        if (node == null) return;
        if (node instanceof VariableRefExpr vr) {
            String name = vr.qname() != null ? vr.qname().localName() : null;
            if (varName.equals(name)) {
                throw new StaticError(StaticError.XPST0008, vr.location(), message);
            }
            return;
        }
        if (node instanceof StepExpr s) {
            for (XPathNode p : s.predicates()) checkNoVariableNamed(p, varName, message);
        } else if (node instanceof PathExpr p) {
            if (p.initialExpr() != null) checkNoVariableNamed(p.initialExpr(), varName, message);
            for (StepExpr s : p.steps()) checkNoVariableNamed(s, varName, message);
        } else if (node instanceof FilterExpr f) {
            checkNoVariableNamed(f.expr(), varName, message);
            for (XPathNode p : f.predicates()) checkNoVariableNamed(p, varName, message);
        } else if (node instanceof BinaryExpr b) {
            checkNoVariableNamed(b.left(), varName, message);
            checkNoVariableNamed(b.right(), varName, message);
        } else if (node instanceof UnaryExpr u) {
            checkNoVariableNamed(u.operand(), varName, message);
        } else if (node instanceof FunctionCallExpr fn) {
            for (XPathNode a : fn.arguments()) checkNoVariableNamed(a, varName, message);
        } else if (node instanceof IfExpr ife) {
            checkNoVariableNamed(ife.condition(), varName, message);
            checkNoVariableNamed(ife.thenExpr(), varName, message);
            checkNoVariableNamed(ife.elseExpr(), varName, message);
        }
    }
}
