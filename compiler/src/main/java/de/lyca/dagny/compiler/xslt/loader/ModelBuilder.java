package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.compiler.xpath.analyzer.StaticNameResolver;
import de.lyca.dagny.compiler.xpath.analyzer.StaticTypeInferencer;
import de.lyca.dagny.compiler.xpath.analyzer.StaticVariableScope;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.*;

public class ModelBuilder {
    private final InstructionBuilder instructionBuilder;

    public ModelBuilder(InstructionBuilder instructionBuilder) {
        this.instructionBuilder = instructionBuilder;
    }

    public InstructionBuilder getInstructionBuilder() {
        return instructionBuilder;
    }

    public List<TemplateRule> parseTemplate(FlatNodeStore store, int elemId, String defaultMode, int importPrecedence, int minImportPrecedence, ParseContext context) {
        String tmplNs = LoaderUtils.extractXpathDefaultNamespace(store, elemId, context.attributeOverrides());
        String prevNs = context.xpathDefaultNamespace();
        String activeNs = tmplNs != null ? (tmplNs.isEmpty() ? null : tmplNs) : prevNs;

        String tmplVer = LoaderUtils.extractVersion(store, elemId, context.attributeOverrides());
        String activeVer = tmplVer != null ? tmplVer : context.version();

        Set<String> activeExtPrefixes = LoaderUtils.parseExtensionPrefixes(store, elemId, context.extensionNamespaces(), context.attributeOverrides());

        String instXmlBase = context.getAttribute(store, elemId, "xml:base");
        if (instXmlBase == null || instXmlBase.isEmpty()) {
            instXmlBase = context.getAttribute(store, elemId, "base");
        }
        String activeBaseUri = context.baseUri();
        if (instXmlBase != null && !instXmlBase.isEmpty()) {
            activeBaseUri = FlatNodeStore.resolveUriString(activeBaseUri, instXmlBase);
        }

        Boolean currentExpand = context.expandText();
        String expVal = LoaderUtils.extractExpandText(store, elemId, context.attributeOverrides());
        if (expVal != null) {
            currentExpand = LoaderUtils.parseExpandTextValue(expVal);
        }

        ParseContext childContext = context
                .withXpathDefaultNamespace(activeNs)
                .withVersion(activeVer)
                .withExtensionNamespaces(activeExtPrefixes)
                .withExpandText(currentExpand)
                .withBaseUri(activeBaseUri);

        return parseTemplateInternal(store, elemId, defaultMode, importPrecedence, minImportPrecedence, childContext);
    }

    public List<TemplateRule> parseTemplateInternal(FlatNodeStore store, int elemId, String defaultMode, int importPrecedence, int minImportPrecedence, ParseContext context) {
        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
        if (inScopeNs != null && !inScopeNs.isEmpty()) {
            Map<String, String> activeNamespaces = new HashMap<>(context.namespaces() != null ? context.namespaces() : Map.of());
            activeNamespaces.putAll(inScopeNs);
            context = context.withNamespaces(activeNamespaces);
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("match", "name", "priority", "mode", "as", "visibility", "default-mode", "default-validation", "default-collation"), context.version(), context.attributeOverrides());
        if (context.hasAttribute(store, elemId, "default-validation")) {
            LoaderUtils.validateValidationAttribute(context.getAttribute(store, elemId, "default-validation"), "xsl:template");
        }
        if (!context.hasAttribute(store, elemId, "name") && !context.hasAttribute(store, elemId, "match")) {
            throw new XsltStaticError("XTSE0500", "xsl:template must have a match or name attribute");
        }
        if (!context.hasAttribute(store, elemId, "match")) {
            if (context.hasAttribute(store, elemId, "mode")) {
                throw new XsltStaticError("XTSE0500", "xsl:template without match attribute cannot have mode attribute");
            }
            if (context.hasAttribute(store, elemId, "priority")) {
                throw new XsltStaticError("XTSE0500", "xsl:template without match attribute cannot have priority attribute");
            }
        }
        if (!context.hasAttribute(store, elemId, "name") && context.hasAttribute(store, elemId, "visibility")) {
            throw new XsltStaticError("XTSE0500", "visibility attribute on xsl:template is only allowed when name is specified");
        }
        String visibility = null;
        if (context.hasAttribute(store, elemId, "visibility")) {
            visibility = context.getAttribute(store, elemId, "visibility").trim();
            if (!LoaderUtils.VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "Invalid visibility value on xsl:template: " + visibility);
            }
        }
        boolean isXslt30 = true;
        if (context.version() != null) {
            try {
                isXslt30 = Double.parseDouble(context.version()) >= 3.0;
            } catch (Exception ignored) {}
        }
        String match = context.hasAttribute(store, elemId, "match") ? context.getAttribute(store, elemId, "match").trim() : null;
        if (match != null) {
            StaticChecker.validatePatternStaticWhole(match, isXslt30);
        }
        String name = context.hasAttribute(store, elemId, "name") ? LoaderUtils.resolveQName(store, elemId, context.getAttribute(store, elemId, "name")) : null;
        if (name != null && name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}") && !name.equals("Q{" + LoaderUtils.XSLT_NS + "}initial-template")) {
            throw new XsltStaticError("XTSE0080", "xsl:template name cannot be in XSLT namespace: " + name);
        }
        String effectiveDefaultMode = context.hasAttribute(store, elemId, "default-mode")
                ? LoaderUtils.resolveModeQName(store, elemId, context.getAttribute(store, elemId, "default-mode").trim(), defaultMode)
                : defaultMode;
        String modeAttr = context.hasAttribute(store, elemId, "mode") ? context.getAttribute(store, elemId, "mode").trim() : effectiveDefaultMode;
        if (context.hasAttribute(store, elemId, "mode") && modeAttr.isEmpty()) {
            throw new XsltStaticError("XTSE0550", "mode attribute on xsl:template cannot be empty");
        }
        // Normalize any whitespace chars (tabs, newlines, carriage returns) to space
        String trimmedMode = modeAttr.trim();
        String[] rawModes = trimmedMode.isEmpty() ? new String[0] : trimmedMode.split("[ \t\r\n\u00A0\u2007\u202F]+");
        Set<String> seen = new HashSet<>();
        List<String> modes = new ArrayList<>();
        boolean hasAll = false;
        for (String m : rawModes) {
            if ("#current".equals(m)) {
                throw new XsltStaticError("XTSE0550", "#current cannot be used in xsl:template mode attribute");
            }
            if ("#all".equals(m)) {
                hasAll = true;
            }
            if (!seen.add(m)) {
                throw new XsltStaticError("XTSE0550", "duplicate token '" + m + "' in mode attribute");
            }
            if (!"#all".equals(m) && !"#default".equals(m) && !"#unnamed".equals(m)) {
                if (!LoaderUtils.isValidQName(m)) {
                    throw new XsltStaticError("XTSE0550", "Invalid mode token: " + m);
                }
            }
            String resolved;
            if ("#all".equals(m)) {
                resolved = "#all";
            } else if ("#unnamed".equals(m)) {
                resolved = "#default";
            } else if ("#default".equals(m)) {
                resolved = defaultMode;
            } else {
                resolved = LoaderUtils.resolveModeQName(store, elemId, m, context.defaultMode());
            }
            modes.add(resolved);
        }
        if (hasAll && modes.size() > 1) {
            throw new XsltStaticError("XTSE0550", "#all cannot appear together with any other mode");
        }

        boolean checkDeclaredModes = context.declaredModesRequired();
        Set<String> declaredNames = context.declaredModeNames() != null ? context.declaredModeNames() : Set.of();
        if (match != null && checkDeclaredModes) {
            for (String m : modes) {
                if (!"#all".equals(m) && !declaredNames.contains(m)) {
                    throw new XsltStaticError("XTSE3085", "Mode '" + m + "' used on xsl:template is not declared");
                }
            }
        }

        int declId = LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet();
        int contextItemCount = 0;
        boolean contextItemAbsent = false;
        String contextItemUse = null;
        String contextItemAs = null;
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) != NodeKind.ELEMENT) continue;
            if (LoaderUtils.XSLT_NS.equals(store.getUri(c))) {
                String cName = store.getLocalName(c);
                if ("context-item".equals(cName)) {
                    contextItemCount++;
                    if (contextItemCount > 1) {
                        throw new XsltStaticError("XTSE0010", "Only one xsl:context-item declaration allowed in xsl:template");
                    }
                    String defaultUse = context.hasAttribute(store, elemId, "name") ? "optional" : "required";
                    String use = context.hasAttribute(store, c, "use") ? context.getAttribute(store, c, "use").trim() : defaultUse;
                    if (!Set.of("required", "optional", "absent").contains(use)) {
                        throw new XsltStaticError("XTSE0020", "Invalid use attribute on xsl:context-item: " + use);
                    }
                    if (!context.hasAttribute(store, elemId, "name") && !"required".equals(use)) {
                        throw new XsltStaticError("XTSE0020", "If the containing xsl:template element has no name attribute then the only permitted value for use is \"required\"");
                    }
                    String as = context.getAttribute(store, c, "as");
                    if (as != null) as = as.trim();
                    if (context.hasAttribute(store, c, "as")) {
                        if (as.isEmpty()) {
                            throw new XsltStaticError("XTSE0020", "as attribute on xsl:context-item cannot be empty");
                        }
                        if (as.endsWith("?") || as.endsWith("*") || as.endsWith("+")) {
                            throw new XsltStaticError("XTSE0020", "Occurrence indicator not allowed in xsl:context-item/@as: " + as);
                        }
                        try {
                            LoaderUtils.parseSequenceType(as, store, c, context.xpathDefaultNamespace());
                        } catch (Exception e) {
                            throw new XsltStaticError("XTSE0020", "Invalid sequence type in xsl:context-item/@as: " + as, e);
                        }
                    }
                    if ("absent".equals(use) && context.hasAttribute(store, c, "as")) {
                        throw new XsltStaticError("XTSE3089", "as attribute is not allowed when use absent on xsl:global-context-item");
                    }
                    contextItemUse = use;
                    if (context.hasAttribute(store, c, "as")) {
                        contextItemAs = as;
                    }
                    if ("absent".equals(use)) {
                        contextItemAbsent = true;
                    }
                }
            }
        }

        SequenceType asType = null;
        if (context.hasAttribute(store, elemId, "as")) {
            String asStr = context.getAttribute(store, elemId, "as").trim();
            if (asStr.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "The 'as' attribute on xsl:template must not be empty");
            }
            try {
                asType = LoaderUtils.parseSequenceType(asStr, store, elemId, context.xpathDefaultNamespace());
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0020", "Invalid sequence type in 'as' attribute of xsl:template: " + asStr, e);
            }
        }

        List<XsltInstruction> body;
        ParseContext childCtx = context.withTemplateDepth(context.templateDepth() + 1).withDefaultMode(effectiveDefaultMode);
        body = instructionBuilder.parseInstructionList(store, elemId, childCtx);

        String defaultCollation = LoaderUtils.getInScopeDefaultCollation(store, elemId);
        boolean backwardsCompatible = false;
        try {
            backwardsCompatible = Double.parseDouble(context.version()) < 2.0;
        } catch (Exception ignored) {}
        List<TemplateRule> rules = new ArrayList<>();
        if (match == null) {
            for (String mode : modes) {
                rules.add(new TemplateRule(null, null, 0.0, mode, name, body, importPrecedence, minImportPrecedence, declId, asType, context.xpathDefaultNamespace(), visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, context.baseUri(), backwardsCompatible));
            }
            return rules;
        }

        List<String> subPatterns = LoaderUtils.splitUnionPatterns(match);

        boolean hasExplicitPriority = context.hasAttribute(store, elemId, "priority");
        for (String subPattern : subPatterns) {
            XPathNode parsedAst;
            try {
                parsedAst = XPathParser.parse(subPattern, context.xpathDefaultNamespace(), store.getInScopeNamespaces(elemId));
            } catch (XsltStaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + subPattern, e);
                }
                throw e;
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + subPattern, e);
            }
            StaticChecker.validateMatchPatternAst(parsedAst, isXslt30);
            for (XPathNode patternAst : LoaderUtils.unwrapTopLevelUnion(parsedAst)) {
                double priority;
                if (hasExplicitPriority) {
                    String pStr = context.getAttribute(store, elemId, "priority").trim();
                    if (pStr.indexOf('e') >= 0 || pStr.indexOf('E') >= 0 || !pStr.matches("^[+-]?(\\d+(\\.\\d*)?|\\.\\d+)$")) {
                        throw new XsltStaticError("XTSE0530", LoaderUtils.getSourceLocation(store, elemId), "Invalid decimal value for priority attribute: " + pStr);
                    }
                    priority = Double.parseDouble(pStr);
                } else {
                    priority = PriorityCalculator.calculateDefaultPriority(patternAst);
                }
                int ruleDeclId = hasExplicitPriority ? declId : LoaderUtils.TEMPLATE_DECL_COUNTER.incrementAndGet();
                for (String mode : modes) {
                    rules.add(new TemplateRule(subPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, ruleDeclId, asType, context.xpathDefaultNamespace(), visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, context.baseUri(), backwardsCompatible));
                }
            }
        }
        return rules;
    }

    public FunctionDefinition parseFunction(FlatNodeStore store, int elemId, ParseContext context) {
        Boolean prevExpand = context.expandText();
        Boolean currentExpand = prevExpand;
        String expVal = LoaderUtils.extractExpandText(store, elemId, context.attributeOverrides());
        if (expVal != null) {
            currentExpand = LoaderUtils.parseExpandTextValue(expVal);
        }
        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
        Map<String, String> activeNamespaces = context.namespaces();
        if (inScopeNs != null && !inScopeNs.isEmpty()) {
            activeNamespaces = new HashMap<>(context.namespaces() != null ? context.namespaces() : Map.of());
            activeNamespaces.putAll(inScopeNs);
        }
        ParseContext childContext = context.withExpandText(currentExpand).withNamespaces(activeNamespaces).withInFunction(true);
        return parseFunctionInternal(store, elemId, childContext);
    }

    public FunctionDefinition parseFunctionInternal(FlatNodeStore store, int elemId, ParseContext context) {
        if (!context.hasAttribute(store, elemId, "name") || context.getAttribute(store, elemId, "name").isBlank()) {
            throw new XsltStaticError("XTSE0010", "xsl:function must have a 'name' attribute");
        }
        String name = context.getAttribute(store, elemId, "name").trim();
        if (name.contains("#")) {
            name = name.substring(0, name.indexOf("#"));
        }
        String resolved = LoaderUtils.resolveQName(store, elemId, name);
        String nsUri;
        String local;
        if (resolved.startsWith("Q{")) {
            int close = resolved.indexOf("}");
            nsUri = resolved.substring(2, close);
            local = resolved.substring(close + 1);
        } else {
            throw new XsltStaticError("XTSE0740", "The name of an xsl:function must have a namespace prefix: " + name);
        }

        if (LoaderUtils.XSLT_NS.equals(nsUri)
                || "http://www.w3.org/2001/XMLSchema".equals(nsUri)
                || "http://www.w3.org/2005/xpath-functions".equals(nsUri)
                || "http://www.w3.org/2005/xpath-functions/math".equals(nsUri)
                || "http://www.w3.org/2005/xpath-functions/map".equals(nsUri)
                || "http://www.w3.org/2005/xpath-functions/array".equals(nsUri)) {
            throw new XsltStaticError("XTSE0080", "The name of an xsl:function cannot be in a reserved namespace: " + name);
        }
        String asTypeStr = context.hasAttribute(store, elemId, "as") ? context.getAttribute(store, elemId, "as").trim() : null;
        SequenceType asType = asTypeStr != null ? LoaderUtils.parseSequenceType(asTypeStr, store, elemId, context.xpathDefaultNamespace()) : null;
        String visibility = context.hasAttribute(store, elemId, "visibility") ? context.getAttribute(store, elemId, "visibility").trim() : null;
        if (visibility != null && !LoaderUtils.VALID_VISIBILITY.contains(visibility)) {
            throw new XsltStaticError("XTSE0020", "Invalid visibility on xsl:function: " + visibility);
        }

        List<ParamInstruction> params = new ArrayList<>();
        Set<String> paramNames = new HashSet<>();
        List<XsltInstruction> body = new ArrayList<>();

        for (int child = store.getFirstChild(elemId); child != NodeStore.NULL_NODE; child = store.getNextSibling(child)) {
            if (context.isExcluded(child)) continue;
            int kind = store.getNodeKind(child);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(child)) && "param".equals(store.getLocalName(child))) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:param inside xsl:function must precede all other content");
                    }
                    if (context.hasAttribute(store, child, "select")) {
                        throw new XsltStaticError("XTSE0760", "xsl:param inside xsl:function must not have a select attribute: " + context.getAttribute(store, child, "name"));
                    }
                    if (context.hasAttribute(store, child, "tunnel")) {
                        throw new XsltStaticError("XTSE0020", "xsl:param inside xsl:function must not have tunnel attribute (XTSE0760)");
                    }
                    String paramName = context.getAttribute(store, child, "name").trim();
                    if (!paramNames.add(paramName)) {
                        throw new XsltStaticError("XTSE0580", "Duplicate parameter name in xsl:function: " + paramName);
                    }
                    ParamInstruction pi = instructionBuilder.parseParam(store, child, context);
                    if (pi.body() != null && !pi.body().isEmpty()) {
                        throw new XsltStaticError("XTSE0760", "xsl:param inside xsl:function must not have a body: " + paramName);
                    }
                    params.add(pi);
                } else {
                    body.add(instructionBuilder.parseInstruction(store, child, context));
                }
            } else if (kind == NodeKind.TEXT ) {
                instructionBuilder.getOutputBuilder().addTextNode(store, child, body, context);
            }
        }

        boolean cached = false;
        if (context.hasAttribute(store, elemId, "cache")) {
            String c = context.getAttribute(store, elemId, "cache").trim();
            if ("yes".equals(c) || "true".equals(c) || "1".equals(c)) {
                cached = true;
            } else if ("no".equals(c) || "false".equals(c) || "0".equals(c)) {
                cached = false;
            } else {
                throw new XsltStaticError("XTSE0020", "Invalid cache attribute value on xsl:function: " + c);
            }
        }
        String newEachTime = context.hasAttribute(store, elemId, "new-each-time") ? context.getAttribute(store, elemId, "new-each-time").trim() : "maybe";
        String streamability = "unclassified";
        if (context.hasAttribute(store, elemId, "streamability")) {
            streamability = context.getAttribute(store, elemId, "streamability").trim();
            if (!java.util.Set.of("unclassified", "absorbing", "inspection", "filter", "shallow-descent", "deep-descent", "ascent").contains(streamability)) {
                throw new XsltStaticError("XTSE0020", "Invalid streamability attribute value on xsl:function: " + streamability);
            }
            if (!"unclassified".equals(streamability) && params.isEmpty()) {
                throw new XsltStaticError("XTSE3155", "xsl:function with declared streamability cannot have arity zero: " + name);
            }
        }

        return new FunctionDefinition(name, nsUri != null ? nsUri : "", asTypeStr, visibility, params, body, asType, visibility, cached, newEachTime, streamability);
    }

    public KeyDefinition parseKey(FlatNodeStore store, int elemId, ParseContext context) {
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
        Map<String, String> keyNs = store.getInScopeNamespaces(elemId);
        XPathNode matchAst = LoaderUtils.parseXPath(match, context.xpathDefaultNamespace(), keyNs);
        XPathNode useAst = !use.isEmpty() ? LoaderUtils.parseXPath(use, context.xpathDefaultNamespace(), keyNs) : null;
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

    public AccumulatorDefinition parseAccumulator(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context) {
        for (LoaderUtils.NodeAttribute attr : LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides())) {
            String aname = attr.qName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (aname.contains(":")) {
                    String prefix = aname.substring(0, aname.indexOf(':'));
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
        XPathNode initAst = LoaderUtils.parseXPath(initialValue, context.xpathDefaultNamespace(), store.getInScopeNamespaces(elemId));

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

                String select = context.hasAttribute(store, rChild, "select") ? context.getAttribute(store, rChild, "select").trim() : null;
                XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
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
                    body = instructionBuilder.parseInstructionList(store, rChild, context);
                }

                for (String subPattern : LoaderUtils.splitUnionPatterns(match)) {
                    XPathNode parsedAst = XPathParser.parse(subPattern, context.xpathDefaultNamespace(), store.getInScopeNamespaces(rChild));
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

    public AttributeSetDefinition parseAttributeSet(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context) {
        ParseContext childCtx = context.withTemplateDepth(context.templateDepth() + 1);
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
                    attributes.add(instructionBuilder.getOutputBuilder().parseAttribute(store, child, childCtx));
                } else {
                    throw new XsltStaticError("XTSE0010", "Only xsl:attribute is allowed inside xsl:attribute-set, found: <" + store.getQName(child) + ">");
                }
            } else if (kind == NodeKind.TEXT ) {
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

    public DecimalFormatDefinition parseDecimalFormat(FlatNodeStore store, int elemId, int precedence, ParseContext context) {
        String name = context.hasAttribute(store, elemId, "name") ? context.getAttribute(store, elemId, "name").trim() : null;
        if (name != null) {
            if (name.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "name attribute on xsl:decimal-format cannot be empty");
            }
            name = LoaderUtils.resolveQName(store, elemId, name);
        }

        String decSep = getSingleCharAttr(store, elemId, "decimal-separator", context);
        String grpSep = getSingleCharAttr(store, elemId, "grouping-separator", context);
        String inf = context.hasAttribute(store, elemId, "infinity") ? context.getAttribute(store, elemId, "infinity") : null;
        String minus = getSingleCharAttr(store, elemId, "minus-sign", context);
        String nan = context.hasAttribute(store, elemId, "NaN") ? context.getAttribute(store, elemId, "NaN") : null;
        String pct = getSingleCharAttr(store, elemId, "percent", context);
        String perMille = getSingleCharAttr(store, elemId, "per-mille", context);
        String zeroDigit = getSingleCharAttr(store, elemId, "zero-digit", context);
        String digit = getSingleCharAttr(store, elemId, "digit", context);
        String patSep = getSingleCharAttr(store, elemId, "pattern-separator", context);
        String expSep = context.hasAttribute(store, elemId, "exponent-separator") ? context.getAttribute(store, elemId, "exponent-separator") : null;

        if (zeroDigit != null) {
            int cp = zeroDigit.codePointAt(0);
            if (Character.isDigit(cp)) {
                if (Character.getNumericValue(cp) != 0) {
                    throw new XsltStaticError("XTSE1295", "zero-digit attribute must have digit value 0");
                }
            } else {
                throw new XsltStaticError("XTSE1295", "zero-digit attribute must be a Unicode digit");
            }
        }

        // Check character conflicts between explicitly specified characters on this declaration (XTSE1300)
        List<String> explicitChars = new ArrayList<>();
        if (decSep != null) explicitChars.add(decSep);
        if (grpSep != null) explicitChars.add(grpSep);
        if (pct != null) explicitChars.add(pct);
        if (perMille != null) explicitChars.add(perMille);
        if (zeroDigit != null) explicitChars.add(zeroDigit);
        if (digit != null) explicitChars.add(digit);
        if (patSep != null) explicitChars.add(patSep);
        boolean is30 = true;
        try {
            is30 = Double.parseDouble(context.version()) >= 3.0;
        } catch (Exception ignored) {}
        if (is30 && expSep != null) explicitChars.add(expSep);
        for (int i = 0; i < explicitChars.size(); i++) {
            for (int j = i + 1; j < explicitChars.size(); j++) {
                if (explicitChars.get(i).equals(explicitChars.get(j))) {
                    throw new XsltStaticError("XTSE1300", "Conflicting decimal-format characters: '" + explicitChars.get(i) + "'");
                }
            }
        }

        return new DecimalFormatDefinition(
                name, decSep, grpSep, inf, minus, nan, pct, perMille, zeroDigit, digit, patSep, expSep, precedence
        );
    }

    public static String getSingleCharAttr(FlatNodeStore store, int elemId, String attrName, ParseContext context) {
        if (!context.hasAttribute(store, elemId, attrName)) return null;
        String val = context.getAttribute(store, elemId, attrName);
        if (val.codePointCount(0, val.length()) != 1) {
            throw new XsltStaticError("XTSE0020", "Attribute '" + attrName + "' on xsl:decimal-format must be a single character");
        }
        return val;
    }

    public OutputDefinition parseOutput(FlatNodeStore store, int elemId, int precedence, ParseContext context) {
        LoaderUtils.validateEmptyElement(store, elemId, "xsl:output");
        String name = context.hasAttribute(store, elemId, "name") ? context.getAttribute(store, elemId, "name").trim() : null;
        if (name != null && !name.isEmpty()) {
            if (name.contains(":") && !name.startsWith("Q{")) {
                String pfx = name.substring(0, name.indexOf(":"));
                String loc = name.substring(name.indexOf(":") + 1);
                String uri = store.getInScopeNamespaces(elemId).get(pfx);
                if (uri != null) {
                    name = "Q{" + uri + "}" + loc;
                }
            }
        }
        String method = context.hasAttribute(store, elemId, "method") ? context.getAttribute(store, elemId, "method").trim() : null;
        if (method != null) {
            if (!LoaderUtils.isValidQName(method) && !method.startsWith("Q{")) {
                throw new XsltStaticError("XTSE1570", LoaderUtils.getSourceLocation(store, elemId), "Invalid QName for method attribute on xsl:output: " + method);
            }
            if (method.contains(":") && !method.startsWith("Q{")) {
                String pfx = method.substring(0, method.indexOf(':'));
                Map<String, String> inScope = store.getInScopeNamespaces(elemId);
                if (inScope == null || !inScope.containsKey(pfx) || inScope.get(pfx) == null) {
                    throw new XsltStaticError("XTSE1570", LoaderUtils.getSourceLocation(store, elemId), "Prefix '" + pfx + "' in method attribute is not declared: " + method);
                }
            }
        }
        String byteOrderMark = context.hasAttribute(store, elemId, "byte-order-mark") ? context.getAttribute(store, elemId, "byte-order-mark").trim() : null;
        Set<String> cdata = new HashSet<>();
        if (context.hasAttribute(store, elemId, "cdata-section-elements")) {
            for (String s : context.getAttribute(store, elemId, "cdata-section-elements").trim().split("\\s+")) {
                if (!s.isEmpty()) {
                    String resolved = LoaderUtils.resolveCdataQName(store, elemId, s);
                    cdata.add(resolved);
                    if (s.contains(":")) {
                        cdata.add(s);
                    }
                }
            }
        }
        String doctypePublic = context.hasAttribute(store, elemId, "doctype-public") ? context.getAttribute(store, elemId, "doctype-public").trim() : null;
        String doctypeSystem = context.hasAttribute(store, elemId, "doctype-system") ? context.getAttribute(store, elemId, "doctype-system").trim() : null;
        String encoding = context.hasAttribute(store, elemId, "encoding") ? context.getAttribute(store, elemId, "encoding").trim() : null;
        String indent = context.hasAttribute(store, elemId, "indent") ? context.getAttribute(store, elemId, "indent").trim() : null;
        String mediaType = context.hasAttribute(store, elemId, "media-type") ? context.getAttribute(store, elemId, "media-type").trim() : null;
        String omitXmlDecl = context.hasAttribute(store, elemId, "omit-xml-declaration") ? context.getAttribute(store, elemId, "omit-xml-declaration").trim() : null;
        String standalone = context.hasAttribute(store, elemId, "standalone") ? context.getAttribute(store, elemId, "standalone").trim() : null;
        String ver = context.hasAttribute(store, elemId, "version") ? context.getAttribute(store, elemId, "version").trim() : null;
        List<String> charMaps = new ArrayList<>();
        if (context.hasAttribute(store, elemId, "use-character-maps")) {
            for (String s : context.getAttribute(store, elemId, "use-character-maps").trim().split("\\s+")) {
                if (!s.isEmpty()) charMaps.add(LoaderUtils.resolveQName(store, elemId, s));
            }
        }
        String escapeUri = context.hasAttribute(store, elemId, "escape-uri-attributes") ? context.getAttribute(store, elemId, "escape-uri-attributes").trim() : null;
        String includeContentType = context.hasAttribute(store, elemId, "include-content-type") ? context.getAttribute(store, elemId, "include-content-type").trim() : null;
        String htmlVersion = context.hasAttribute(store, elemId, "html-version") ? context.getAttribute(store, elemId, "html-version").trim() : null;
        if (htmlVersion != null) {
            try {
                new java.math.BigDecimal(htmlVersion);
            } catch (NumberFormatException e) {
                throw new XsltStaticError("XTSE0020", "Invalid html-version: " + htmlVersion);
            }
        }
        String allowDuplicateNames = context.hasAttribute(store, elemId, "allow-duplicate-names") ? context.getAttribute(store, elemId, "allow-duplicate-names").trim() : null;
        allowDuplicateNames = LoaderUtils.normalizeOutputBoolean(allowDuplicateNames, "allow-duplicate-names");

        byteOrderMark = LoaderUtils.normalizeOutputBoolean(byteOrderMark, "byte-order-mark");
        escapeUri = LoaderUtils.normalizeOutputBoolean(escapeUri, "escape-uri-attributes");
        includeContentType = LoaderUtils.normalizeOutputBoolean(includeContentType, "include-content-type");
        indent = LoaderUtils.normalizeOutputBoolean(indent, "indent");
        omitXmlDecl = LoaderUtils.normalizeOutputBoolean(omitXmlDecl, "omit-xml-declaration");
        standalone = LoaderUtils.normalizeOutputStandalone(standalone);

        if (doctypePublic != null && !de.lyca.dagny.runtime.serializer.XmlSerializer.isValidPubid(doctypePublic)) {
            throw new XsltStaticError("XTSE0020", "Invalid doctype-public in xsl:output: " + doctypePublic);
        }

        String undecl = null;
        if (context.hasAttribute(store, elemId, "undeclare-prefixes")) {
            undecl = LoaderUtils.normalizeOutputBoolean(context.getAttribute(store, elemId, "undeclare-prefixes"), "undeclare-prefixes");
            if ("yes".equals(undecl) && "1.0".equals(ver)) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SEPM0010", "undeclare-prefixes='yes' cannot be used with version='1.0'");
            }
        }
        String nf = null;
        if (context.hasAttribute(store, elemId, "normalization-form")) {
            nf = context.getAttribute(store, elemId, "normalization-form").trim();
            if (!"NFC".equalsIgnoreCase(nf) && !"NFD".equalsIgnoreCase(nf) && !"NFKC".equalsIgnoreCase(nf) && !"NFKD".equalsIgnoreCase(nf) && !"none".equalsIgnoreCase(nf)) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SESU0011", "Unsupported normalization-form: " + nf);
            }
        }
        if ("html".equalsIgnoreCase(method) && context.hasAttribute(store, elemId, "version") && ver != null && !"4.0".equals(ver) && !"4.01".equals(ver) && !"5.0".equals(ver) && !"5".equals(ver)) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("SESU0013", "Unsupported HTML version: " + ver);
        }

        String itemSeparator = context.hasAttribute(store, elemId, "item-separator") ? context.getAttribute(store, elemId, "item-separator") : null;
        Set<String> suppressIndentation = new HashSet<>();
        if (context.hasAttribute(store, elemId, "suppress-indentation")) {
            for (String s : context.getAttribute(store, elemId, "suppress-indentation").trim().split("\\s+")) {
                if (!s.isEmpty()) {
                    suppressIndentation.add(LoaderUtils.resolveQName(store, elemId, s));
                }
            }
        }

        return new OutputDefinition(name, method, byteOrderMark, cdata, doctypePublic, doctypeSystem, encoding, indent, mediaType, omitXmlDecl, standalone, ver, charMaps, precedence, escapeUri, includeContentType, htmlVersion, allowDuplicateNames, undecl, nf, itemSeparator, suppressIndentation);
    }

    public CharacterMapDefinition parseCharacterMap(FlatNodeStore store, int elemId, int precedence, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "use-character-maps"), context.version(), context.attributeOverrides());
        String rawName = context.getAttribute(store, elemId, "name");
        rawName = rawName != null ? rawName.trim() : "";
        if (rawName.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "Missing name attribute on xsl:character-map");
        }
        String name = LoaderUtils.resolveQName(store, elemId, rawName);
        if (name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:character-map name cannot be in XSLT namespace: " + rawName);
        }
        List<String> useCharMaps = new ArrayList<>();
        if (context.hasAttribute(store, elemId, "use-character-maps")) {
            for (String s : context.getAttribute(store, elemId, "use-character-maps").trim().split("\\s+")) {
                if (!s.isEmpty()) useCharMaps.add(LoaderUtils.resolveQName(store, elemId, s));
            }
        }
        Map<String, String> mappings = new LinkedHashMap<>();
        for (int child = store.getFirstChild(elemId); child != NodeStore.NULL_NODE; child = store.getNextSibling(child)) {
            if (context.isExcluded(child)) continue;
            if (store.getNodeKind(child) == NodeKind.TEXT) {
                String text = context.getText(store, child);
                if (text != null && !text.isBlank()) {
                    throw new XsltStaticError("XTSE0120", LoaderUtils.getSourceLocation(store, child), "Non-whitespace text not allowed inside xsl:character-map");
                }
                continue;
            }
            if (store.getNodeKind(child) == NodeKind.ELEMENT) {
                if (!LoaderUtils.XSLT_NS.equals(store.getUri(child)) || !"output-character".equals(store.getLocalName(child))) {
                    throw new XsltStaticError("XTSE0010", LoaderUtils.getSourceLocation(store, child), "Element <" + store.getQName(child) + "> not allowed inside xsl:character-map");
                }
                LoaderUtils.validateAllowedAttributes(store, child, Set.of("character", "string"), context.version(), context.attributeOverrides());
                String character = context.getAttribute(store, child, "character");
                String string = context.getAttribute(store, child, "string");
                if (character == null) {
                    throw new XsltStaticError("XTSE0010", "Missing character attribute on xsl:output-character");
                }
                if (string == null) {
                    throw new XsltStaticError("XTSE0010", "Missing string attribute on xsl:output-character");
                }
                if (character.isEmpty() || character.codePointCount(0, character.length()) != 1) {
                    throw new XsltStaticError("XTSE0020", "character attribute on xsl:output-character must be exactly one character");
                }
                mappings.put(character, string);
            }
        }
        return new CharacterMapDefinition(name, useCharMaps, mappings, precedence);
    }

    public NamespaceAliasDefinition parseNamespaceAlias(FlatNodeStore store, int elemId, int precedence, ParseContext context) {
        LoaderUtils.validateEmptyElement(store, elemId, "xsl:namespace-alias");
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

    private void validateNamespaceAliasPrefix(FlatNodeStore store, int elemId, String prefix, Map<String, String> inScope, String attrName) {
        if ("#default".equals(prefix)) {
            String defNs = inScope != null ? inScope.get("") : null;
            if (defNs == null || defNs.isEmpty()) {
                throw new XsltStaticError("XTSE0812", LoaderUtils.getSourceLocation(store, elemId), "#default specified for " + attrName + " but no default namespace in scope");
            }
        } else if (!"xml".equals(prefix)) {
            if (prefix.isEmpty() || !LoaderUtils.isValidNCName(prefix) || inScope == null || !inScope.containsKey(prefix) || inScope.get(prefix) == null) {
                throw new XsltStaticError("XTSE0812", LoaderUtils.getSourceLocation(store, elemId), "Prefix '" + prefix + "' specified for " + attrName + " is not declared in scope");
            }
        }
    }

    public RawModeDeclaration parseRawMode(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context) {
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                throw new XsltStaticError("XTSE0010", "xsl:mode element must be empty, found: <" + store.getQName(c) + ">");
            }
        }

        for (LoaderUtils.NodeAttribute attr : LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides())) {
            String aname = attr.qName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"streamable".equals(aname) && !"on-no-match".equals(aname)
                        && !"on-multiple-match".equals(aname) && !"warning-on-no-match".equals(aname)
                        && !"warning-on-multiple-match".equals(aname) && !"typed".equals(aname)
                        && !"visibility".equals(aname) && !"use-accumulators".equals(aname) && !LoaderUtils.STANDARD_ATTRIBUTES.contains(aname)) {
                    if (!LoaderUtils.isForwardsCompatible(store, elemId, context.version(), context.attributeOverrides())) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:mode>");
                    }
                }
            }
        }

        String name = "#default";
        if (context.hasAttribute(store, elemId, "name")) {
            name = context.getAttribute(store, elemId, "name").trim();
            if (name.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "mode name on xsl:mode cannot be empty");
            }
            if ("#unnamed".equals(name)) {
                throw new XsltStaticError("XTSE0020", "#unnamed is not allowed as name on xsl:mode");
            } else if ("#default".equals(name)) {
                name = "#default";
            } else if ("#current".equals(name) || "#all".equals(name)) {
                throw new XsltStaticError("XTSE0550", "" + name + " cannot be used in xsl:mode name attribute");
            } else if (!LoaderUtils.isValidQName(name)) {
                throw new XsltStaticError("XTSE0550", "Invalid mode name: " + name);
            } else {
                name = LoaderUtils.resolveQName(store, elemId, name);
            }
        }

        String onNoMatch = null;
        if (context.hasAttribute(store, elemId, "on-no-match")) {
            onNoMatch = context.getAttribute(store, elemId, "on-no-match").trim();
            if (!LoaderUtils.VALID_ON_NO_MATCH.contains(onNoMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-no-match value: " + onNoMatch);
            }
        }

        String onMultipleMatch = null;
        if (context.hasAttribute(store, elemId, "on-multiple-match")) {
            onMultipleMatch = context.getAttribute(store, elemId, "on-multiple-match").trim();
            if (!LoaderUtils.VALID_ON_MULTIPLE_MATCH.contains(onMultipleMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-multiple-match value: " + onMultipleMatch);
            }
        }

        Boolean warningOnNoMatch = null;
        if (context.hasAttribute(store, elemId, "warning-on-no-match")) {
            String s = context.getAttribute(store, elemId, "warning-on-no-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-no-match value: " + s);
            }
            warningOnNoMatch = "yes".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
        }

        Boolean warningOnMultipleMatch = null;
        if (context.hasAttribute(store, elemId, "warning-on-multiple-match")) {
            String s = context.getAttribute(store, elemId, "warning-on-multiple-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-multiple-match value: " + s);
            }
            warningOnMultipleMatch = "yes".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
        }

        Boolean streamable = null;
        if (context.hasAttribute(store, elemId, "streamable")) {
            String s = context.getAttribute(store, elemId, "streamable").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid streamable value: " + s);
            }
            streamable = "yes".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
        }

        String visibility = null;
        if (context.hasAttribute(store, elemId, "visibility")) {
            visibility = context.getAttribute(store, elemId, "visibility").trim();
            if (!LoaderUtils.VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "invalid visibility value: " + visibility);
            }
            if ("abstract".equals(visibility)) {
                throw new XsltStaticError("XTSE0020", "xsl:mode cannot have visibility='abstract'");
            }
            if ("#default".equals(name) && !"private".equals(visibility)) {
                throw new XsltStaticError("XTSE0020", "unnamed mode can only have visibility='private'");
            }
        }

        String typed = null;
        if (context.hasAttribute(store, elemId, "typed")) {
            typed = context.getAttribute(store, elemId, "typed").trim();
            if (!Set.of("yes", "no", "true", "false", "1", "0", "strict", "lax", "unspecified").contains(typed)) {
                throw new XsltStaticError("XTSE0020", "invalid typed value on xsl:mode: " + typed);
            }
        }

        String useAccumulators = context.hasAttribute(store, elemId, "use-accumulators") ? context.getAttribute(store, elemId, "use-accumulators").trim() : null;
        return new RawModeDeclaration(name, importPrecedence, onNoMatch, onMultipleMatch,
                warningOnNoMatch, warningOnMultipleMatch, streamable, visibility, useAccumulators, typed, store.getInScopeNamespaces(elemId));
    }

    public static Set<String> resolveUseAccumulators(RawModeDeclaration r) {
        if (r.useAccumulators() == null) return null;
        String val = r.useAccumulators().trim();
        if (val.isEmpty()) return Set.of();
        if ("#all".equals(val)) return Set.of("#all");
        Set<String> set = new HashSet<>();
        for (String token : val.split("\s+")) {
            if (token.isEmpty()) continue;
            if ("#all".equals(token)) {
                set.add("#all");
            } else if (token.startsWith("Q{")) {
                set.add(token);
            } else if (token.contains(":")) {
                int colon = token.indexOf(':');
                String pfx = token.substring(0, colon);
                String loc = token.substring(colon + 1);
                String uri = r.inScopeNamespaces() != null ? r.inScopeNamespaces().get(pfx) : null;
                if (uri != null) {
                    set.add("Q{" + uri + "}" + loc);
                } else {
                    set.add(token);
                }
            } else {
                set.add(token);
            }
        }
        return set;
    }

    public List<ModeDeclaration> mergeModeDeclarations(List<RawModeDeclaration> rawModes, boolean isBc) {
        if (rawModes.isEmpty()) {
            return List.of();
        }

        Map<String, List<RawModeDeclaration>> grouped = new LinkedHashMap<>();
        for (RawModeDeclaration r : rawModes) {
            String norm = (r.name() == null || r.name().isEmpty() || "#unnamed".equals(r.name())) ? "#default" : r.name();
            grouped.computeIfAbsent(norm, k -> new ArrayList<>()).add(r);
        }

        List<ModeDeclaration> merged = new ArrayList<>();
        for (Map.Entry<String, List<RawModeDeclaration>> entry : grouped.entrySet()) {
            String modeName = entry.getKey();
            List<RawModeDeclaration> decls = entry.getValue();

            String effOnNoMatch = mergeProperty(
                    modeName, "on-no-match", decls,
                    RawModeDeclaration::onNoMatch, "text-only-copy"
            );

            String effOnMultipleMatch = mergeProperty(
                    modeName, "on-multiple-match", decls,
                    RawModeDeclaration::onMultipleMatch, null
            );
            if (effOnMultipleMatch == null) {
                effOnMultipleMatch = "use-last";
            }

            Boolean effWarningOnNoMatch = mergeProperty(
                    modeName, "warning-on-no-match", decls,
                    RawModeDeclaration::warningOnNoMatch, Boolean.FALSE
            );

            Boolean effWarningOnMultipleMatch = mergeProperty(
                    modeName, "warning-on-multiple-match", decls,
                    RawModeDeclaration::warningOnMultipleMatch, Boolean.TRUE
            );

            Boolean effStreamable = mergeProperty(
                    modeName, "streamable", decls,
                    RawModeDeclaration::streamable, Boolean.FALSE
            );

            String effVisibility = mergeProperty(
                    modeName, "visibility", decls,
                    RawModeDeclaration::visibility, "#default".equals(modeName) ? "private" : null
            );

            String effTyped = mergeProperty(
                    modeName, "typed", decls,
                    RawModeDeclaration::typed, "unspecified"
            );

            Set<String> effUseAccumulators = mergeProperty(
                    modeName, "use-accumulators", decls,
                    ModelBuilder::resolveUseAccumulators, Set.of()
            );

            merged.add(new ModeDeclaration(
                    modeName, effOnNoMatch, effOnMultipleMatch,
                    effWarningOnNoMatch, effWarningOnMultipleMatch,
                    effStreamable, effVisibility,
                    effTyped, effUseAccumulators
            ));
        }

        return merged;
    }

    public static <T> T mergeProperty(String modeName, String propertyName, List<RawModeDeclaration> decls, java.util.function.Function<RawModeDeclaration, T> getter, T defaultValue) {
        List<RawModeDeclaration> specified = decls.stream()
                .filter(d -> getter.apply(d) != null)
                .toList();
        if (specified.isEmpty()) {
            return defaultValue;
        }

        int maxPrec = specified.stream()
                .mapToInt(RawModeDeclaration::importPrecedence)
                .max()
                .orElse(0);

        List<T> atMaxPrec = specified.stream()
                .filter(d -> d.importPrecedence() == maxPrec)
                .map(getter)
                .distinct()
                .toList();

        if (atMaxPrec.size() > 1) {
            throw new XsltStaticError("XTSE0545",
                    "Conflicting values for '" + propertyName + "' attribute in xsl:mode declarations for mode '"
                            + modeName + "' at import precedence " + maxPrec + ": " + atMaxPrec);
        }

        return atMaxPrec.get(0);
    }

    public ModeDeclaration parseMode(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context) {
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                throw new XsltStaticError("XTSE0010", "xsl:mode element must be empty, found: <" + store.getQName(c) + ">");
            }
        }
        String name = "#default";
        if (context.hasAttribute(store, elemId, "name")) {
            name = context.getAttribute(store, elemId, "name").trim();
            if (name.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "mode name on xsl:mode cannot be empty");
            }
            if ("#unnamed".equals(name) || "#default".equals(name)) {
                name = "#default";
            } else if ("#current".equals(name) || "#all".equals(name)) {
                throw new XsltStaticError("XTSE0550", "" + name + " cannot be used in xsl:mode name attribute");
            } else if (!LoaderUtils.isValidQName(name)) {
                throw new XsltStaticError("XTSE0550", "Invalid mode name: " + name);
            } else {
                name = LoaderUtils.resolveQName(store, elemId, name);
            }
        }

        String onNoMatch = "text-only-copy";
        if (context.hasAttribute(store, elemId, "on-no-match")) {
            onNoMatch = context.getAttribute(store, elemId, "on-no-match").trim();
            if (!LoaderUtils.VALID_ON_NO_MATCH.contains(onNoMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-no-match value: " + onNoMatch);
            }
        }

        String onMultipleMatch = "use-last";
        if (context.hasAttribute(store, elemId, "on-multiple-match")) {
            onMultipleMatch = context.getAttribute(store, elemId, "on-multiple-match").trim();
            if (!LoaderUtils.VALID_ON_MULTIPLE_MATCH.contains(onMultipleMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-multiple-match value: " + onMultipleMatch);
            }
        } else if (context.hasAttribute(store, elemId, "warning-on-multiple-match")) {
            onMultipleMatch = "use-last";
        }

        if (context.hasAttribute(store, elemId, "streamable")) {
            String s = context.getAttribute(store, elemId, "streamable").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid streamable value: " + s);
            }
        }
        if (context.hasAttribute(store, elemId, "warning-on-no-match")) {
            String s = context.getAttribute(store, elemId, "warning-on-no-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-no-match value: " + s);
            }
        }
        if (context.hasAttribute(store, elemId, "warning-on-multiple-match")) {
            String s = context.getAttribute(store, elemId, "warning-on-multiple-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-multiple-match value: " + s);
            }
        }

        boolean warningOnNoMatch = "yes".equalsIgnoreCase(context.getAttribute(store, elemId, "warning-on-no-match"));
        boolean warningOnMultipleMatch = !"no".equalsIgnoreCase(context.getAttribute(store, elemId, "warning-on-multiple-match"));
        boolean streamable = "yes".equalsIgnoreCase(context.getAttribute(store, elemId, "streamable"));

        String visibility = "private";
        if (context.hasAttribute(store, elemId, "visibility")) {
            visibility = context.getAttribute(store, elemId, "visibility").trim();
            if (!LoaderUtils.VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "invalid visibility value: " + visibility);
            }
            if ("abstract".equals(visibility)) {
                throw new XsltStaticError("XTSE0020", "xsl:mode cannot have visibility='abstract'");
            }
            if ("#default".equals(name) && !"private".equals(visibility)) {
                throw new XsltStaticError("XTSE0020", "unnamed mode can only have visibility='private'");
            }
        }

        return new ModeDeclaration(name, onNoMatch, onMultipleMatch, warningOnNoMatch, warningOnMultipleMatch, streamable, visibility);
    }

    public void parseStripOrPreserveSpace(FlatNodeStore store, int elemId, boolean strip, List<WhitespaceRule> whitespaceRules, int precedence, int declOrder, ParseContext context) {
        LoaderUtils.validateEmptyElement(store, elemId, "xsl:" + store.getLocalName(elemId));
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("elements"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "elements")) {
            throw new XsltStaticError("XTSE0010", "Missing required attribute 'elements' on <xsl:" + store.getLocalName(elemId) + ">");
        }
        String elementsAttr = context.getAttribute(store, elemId, "elements").trim();
        if (elementsAttr.isEmpty()) {
            return;
        }

        for (LoaderUtils.NodeAttribute attr : LoaderUtils.getEffectiveAttributes(store, elemId, context.attributeOverrides())) {
            String name = attr.qName();
            if (!"elements".equals(name) && !name.startsWith("xmlns") && !name.startsWith("xml:") && !LoaderUtils.STANDARD_ATTRIBUTES.contains(name)) {
                if (!LoaderUtils.isForwardsCompatible(store, elemId, context.version(), context.attributeOverrides())) {
                    throw new XsltStaticError("XTSE0090", "Attribute '" + name + "' not allowed on <xsl:" + store.getLocalName(elemId) + ">");
                }
            }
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

    public VariableInstruction parseVariable(FlatNodeStore store, int elemId, ParseContext context) {
        return instructionBuilder.parseVariable(store, elemId, context);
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
