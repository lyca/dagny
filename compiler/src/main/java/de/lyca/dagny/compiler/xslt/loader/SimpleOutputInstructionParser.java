// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.NumberInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class SimpleOutputInstructionParser {

    private SimpleOutputInstructionParser() {
    }

    static NumberInstruction parseNumber(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("value", "select", "level", "count", "from", "format", "lang", "letter-value", "ordinal", "start-at", "grouping-separator", "grouping-size"), context.version(), context.attributeOverrides());

        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                throw new StaticError("XTSE0010", "<xsl:number> must not contain child elements");
            } else if (kind == NodeKind.TEXT) {
                if (!context.getText(store, c).isBlank()) {
                    throw new StaticError("XTSE0010", "<xsl:number> must not contain text content");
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
                throw new StaticError("XTSE0975", "If 'value' is present on <xsl:number>, none of 'select', 'level', 'count', or 'from' may be specified");
            }
        }

        if (context.hasAttribute(store, elemId, "level") && !("single".equals(level) || "multiple".equals(level) || "any".equals(level))) {
            throw new StaticError("XTSE0020", "Invalid 'level' attribute on <xsl:number>: " + level);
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
                throw new StaticError("XTSE0020", "Attribute 'start-at' on <xsl:number> must not be empty");
            }
            String[] tokens = startAt.trim().split("\\s+");
            for (String tok : tokens) {
                if (!tok.matches("^[+-]?\\d+$")) {
                    throw new StaticError("XTSE0020", "Attribute 'start-at' on <xsl:number> must be a whitespace-separated list of integers: " + startAt);
                }
            }
        }

        if (lang != null && !lang.contains("{")) {
            if (!lang.isEmpty() && !lang.matches("^[a-zA-Z]{1,8}(-[a-zA-Z0-9]{1,8})*$")) {
                throw new StaticError("XTSE0020", "Attribute 'lang' on <xsl:number> must be a valid language code: " + lang);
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
                countAst = XPathParser.parse(count, context.xpathDefaultNamespace(), context.resolveInScopeNamespaces(store, elemId));
            } catch (StaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new StaticError("XTSE0340", "Invalid match pattern syntax in count attribute: " + count, e);
                }
                throw e;
            } catch (Exception e) {
                throw new StaticError("XTSE0340", "Invalid match pattern syntax in count attribute: " + count, e);
            }
            StaticChecker.validateMatchPatternAst(countAst, isXslt30);
            StaticChecker.checkPatternFunctionsOnly(countAst);
        }
        XPathNode fromAst = null;
        if (from != null) {
            StaticChecker.validatePatternStaticWhole(from, isXslt30);
            try {
                fromAst = XPathParser.parse(from, context.xpathDefaultNamespace(), context.resolveInScopeNamespaces(store, elemId));
            } catch (StaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new StaticError("XTSE0340", "Invalid match pattern syntax in from attribute: " + from, e);
                }
                throw e;
            } catch (Exception e) {
                throw new StaticError("XTSE0340", "Invalid match pattern syntax in from attribute: " + from, e);
            }
            StaticChecker.validateMatchPatternAst(fromAst, isXslt30);
            StaticChecker.checkPatternFunctionsOnly(fromAst);
        }
        XPathNode valueAst = value != null ? LoaderUtils.parseXPath(value, context.xpathDefaultNamespace(), context.namespaces()) : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        Map<String, String> inScopeNs = context.resolveInScopeNamespaces(store, elemId);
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

    static SourceDocumentInstruction parseSourceDocument(FlatNodeStore store, int elemId, ParseContext context,
            InstructionBuilder instructionBuilder) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("href", "streamable", "use-accumulators", "validation", "type"), context.version(), context.attributeOverrides());

        if (!context.hasAttribute(store, elemId, "href")) {
            throw new StaticError("XTSE0010", "xsl:source-document requires an href attribute");
        }
        String href = context.getAttribute(store, elemId, "href").trim();

        String streamable = context.hasAttribute(store, elemId, "streamable") ? context.getAttribute(store, elemId, "streamable").trim() : "no";
        if (!Set.of("yes", "no", "true", "false", "1", "0").contains(streamable)) {
            throw new StaticError("XTSE0020", "Invalid boolean value for streamable on xsl:source-document: " + streamable);
        }

        String validation = context.hasAttribute(store, elemId, "validation") ? context.getAttribute(store, elemId, "validation").trim() : null;
        if (validation != null) {
            LoaderUtils.validateValidationAttribute(validation, "xsl:source-document");
        }
        String type = context.hasAttribute(store, elemId, "type") ? context.getAttribute(store, elemId, "type").trim() : null;
        if (type != null && validation != null) {
            throw new StaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:source-document");
        }
        if (type != null) {
            throw new StaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:source-document)");
        }

        String useAccumulators = context.hasAttribute(store, elemId, "use-accumulators") ? context.getAttribute(store, elemId, "use-accumulators").trim() : null;
        if (useAccumulators != null && !useAccumulators.isEmpty()) {
            Set<String> decAccs = context.declaredAccumulators() != null ? context.declaredAccumulators() : Set.of();
            Map<String, String> inScopeNs = context.resolveInScopeNamespaces(store, elemId);
            for (String token : LoaderPatternAvtHelper.WHITESPACE_PATTERN.split(useAccumulators)) {
                if (token.isEmpty() || "#all".equals(token) || "#none".equals(token)) continue;
                String qnameKey;
                if (token.startsWith("Q{")) {
                    qnameKey = token;
                } else if (token.contains(":")) {
                    String p = token.substring(0, token.indexOf(':'));
                    String l = token.substring(token.indexOf(':') + 1);
                    String u = inScopeNs.get(p);
                    if (u == null) {
                        throw new StaticError("XTSE0280", "Undeclared prefix in use-accumulators: " + p);
                    }
                    qnameKey = "Q{" + u + "}" + l;
                } else {
                    qnameKey = token;
                }
                if (!decAccs.contains(qnameKey) && !decAccs.contains(token)) {
                    throw new StaticError("XTSE0130", "Accumulator '" + token + "' in use-accumulators is not declared");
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

    static AnalyzeStringInstruction parseAnalyzeString(FlatNodeStore store, int elemId, ParseContext context,
            InstructionBuilder instructionBuilder) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "regex", "flags"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "select")) {
            throw new StaticError("XTSE0020", "xsl:analyze-string requires a select attribute");
        }
        String select = context.getAttribute(store, elemId, "select").trim();
        if (select.isEmpty()) {
            throw new StaticError("XTSE0020", "xsl:analyze-string requires a select attribute");
        }
        if (!context.hasAttribute(store, elemId, "regex")) {
            throw new StaticError("XTSE0020", "xsl:analyze-string requires a regex attribute");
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
                            throw new StaticError("XTSE0010", "xsl:analyze-string can have at most one xsl:matching-substring");
                        }
                        if (nonMatching != null) {
                            throw new StaticError("XTSE0010", "xsl:matching-substring must precede xsl:non-matching-substring");
                        }
                        if (!fallbacks.isEmpty()) {
                            throw new StaticError("XTSE0010", "xsl:matching-substring cannot appear after xsl:fallback");
                        }
                        matching = instructionBuilder.parseInstructionList(store, c, context);
                    } else if ("non-matching-substring".equals(local)) {
                        if (nonMatching != null) {
                            throw new StaticError("XTSE0010", "xsl:analyze-string can have at most one xsl:non-matching-substring");
                        }
                        if (!fallbacks.isEmpty()) {
                            throw new StaticError("XTSE0010", "xsl:non-matching-substring cannot appear after xsl:fallback");
                        }
                        nonMatching = instructionBuilder.parseInstructionList(store, c, context);
                    } else if ("fallback".equals(local)) {
                        fallbacks.add(new FallbackInstruction(instructionBuilder.parseInstructionList(store, c, context)));
                    } else {
                        throw new StaticError("XTSE0010", "Invalid child element of xsl:analyze-string: " + local);
                    }
                } else {
                    throw new StaticError("XTSE0010", "Invalid child element of xsl:analyze-string: " + store.getQName(c));
                }
            } else if (kind == NodeKind.TEXT) {
                String textVal = context.getText(store, c);
                if (textVal != null && !textVal.isBlank()) {
                    throw new StaticError("XTSE0010", "Non-whitespace text not allowed in xsl:analyze-string");
                }
            }
        }

        if (matching == null && nonMatching == null) {
            throw new StaticError("XTSE1130", "xsl:analyze-string must have at least one xsl:matching-substring or xsl:non-matching-substring");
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
