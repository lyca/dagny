// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.CharacterMapDefinition;
import de.lyca.dagny.compiler.xslt.model.DecimalFormatDefinition;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.ModeDeclaration;
import de.lyca.dagny.compiler.xslt.model.NamespaceAliasDefinition;
import de.lyca.dagny.compiler.xslt.model.OutputDefinition;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.PriorityCalculator;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WhitespaceRule;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

        Set<String> activeExtPrefixes = ModuleIncludeHelper.collectExtensionPrefixes(store, elemId, context.extensionNamespaces(), context.attributeOverrides(), null);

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
        String trimmedMode = modeAttr.trim();
        String[] rawModes = trimmedMode.isEmpty() ? new String[0] : trimmedMode.split("[ \\t\\r\\n\\u00A0\\u2007\\u202F]+");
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
        SequenceType contextItemAs = null;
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
                    LoaderUtils.validateAllowedAttributes(store, c, Set.of("as", "use"), context.version(), context.attributeOverrides());
                    LoaderUtils.validateEmptyElement(store, c, "xsl:context-item");
                    String defaultUse = context.hasAttribute(store, elemId, "name") ? "optional" : "required";
                    String use = context.hasAttribute(store, c, "use") ? context.getAttribute(store, c, "use").trim() : defaultUse;
                    if (!Set.of("required", "optional", "absent").contains(use)) {
                        throw new XsltStaticError("XTSE0020", "Invalid use attribute on xsl:context-item: " + use);
                    }
                    if (!context.hasAttribute(store, elemId, "name") && !"required".equals(use)) {
                        throw new XsltStaticError("XTSE0020", "If the containing xsl:template element has no name attribute then the only permitted value for use is \"required\"");
                    }
                    if ("absent".equals(use) && context.hasAttribute(store, c, "as")) {
                        throw new XsltStaticError("XTSE3088", "as attribute is not allowed when use='absent' on xsl:context-item");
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
                            contextItemAs = LoaderUtils.parseSequenceType(as, store, c, context.xpathDefaultNamespace());
                        } catch (Exception e) {
                            throw new XsltStaticError("XTSE0020", "Invalid sequence type in xsl:context-item/@as: " + as, e);
                        }
                    }
                    contextItemUse = use;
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
        SourceLocation templateLoc = LoaderUtils.getSourceLocation(store, elemId);
        List<TemplateRule> rules = new ArrayList<>();
        if (match == null) {
            for (String mode : modes) {
                TemplateRule rule = new TemplateRule(null, null, 0.0, mode, name, body, importPrecedence, minImportPrecedence, declId, asType, context.xpathDefaultNamespace(), visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, context.baseUri(), backwardsCompatible, null, false, context.namespaces(), declId);
                context.recordLocation(rule, templateLoc);
                rules.add(rule);
            }
            return rules;
        }

        List<String> subPatterns = LoaderUtils.splitUnionPatterns(match);

        boolean hasExplicitPriority = context.hasAttribute(store, elemId, "priority");
        for (String subPattern : subPatterns) {
            XPathNode parsedAst;
            try {
                parsedAst = XPathParser.parse(subPattern, context.xpathDefaultNamespace(), context.namespaces());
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
                    TemplateRule rule = new TemplateRule(subPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, ruleDeclId, asType, context.xpathDefaultNamespace(), visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, context.baseUri(), backwardsCompatible, null, hasExplicitPriority, context.namespaces(), declId);
                    context.recordLocation(rule, templateLoc);
                    rules.add(rule);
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
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name", "as", "visibility", "streamability", "override", "override-extension-function", "new-each-time", "cache"), context.version(), context.attributeOverrides());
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
                    if (context.hasAttribute(store, child, "static") || context.hasAttribute(store, child, "visibility")) {
                        throw new XsltStaticError("XTSE0020", "Attribute not allowed on xsl:param inside xsl:function");
                    }
                    if (context.hasAttribute(store, child, "required")) {
                        if (!LoaderUtils.parseBooleanAttribute(context.getAttribute(store, child, "required").trim(), "required")) {
                            throw new XsltStaticError("XTSE0020", "xsl:param inside xsl:function must not have required='no'");
                        }
                    }
                    if (context.hasAttribute(store, child, "tunnel")) {
                        throw new XsltStaticError("XTSE0020", "xsl:param inside xsl:function must not have tunnel attribute");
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
            } else if (kind == NodeKind.TEXT) {
                int before = body.size();
                instructionBuilder.getOutputBuilder().addTextNode(store, child, body, context);
                context.recordLocations(body, before, LoaderUtils.getSourceLocation(store, child));
            }
        }

        Boolean overrideVal = null;
        if (context.hasAttribute(store, elemId, "override")) {
            String ov = context.getAttribute(store, elemId, "override").trim();
            if (!LoaderUtils.isBooleanLiteral(ov)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for override on xsl:function: " + ov);
            }
            overrideVal = LoaderUtils.parseBooleanAttribute(ov, "override");
        }
        Boolean overrideExtVal = null;
        if (context.hasAttribute(store, elemId, "override-extension-function")) {
            String ovExt = context.getAttribute(store, elemId, "override-extension-function").trim();
            if (!LoaderUtils.isBooleanLiteral(ovExt)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for override-extension-function on xsl:function: " + ovExt);
            }
            overrideExtVal = LoaderUtils.parseBooleanAttribute(ovExt, "override-extension-function");
        }
        if (overrideVal != null && overrideExtVal != null && !overrideVal.equals(overrideExtVal)) {
            throw new XsltStaticError("XTSE0020", "Conflicting override and override-extension-function attributes on xsl:function");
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
        if (!Set.of("yes", "no", "maybe").contains(newEachTime)) {
            throw new XsltStaticError("XTSE0020", "Invalid new-each-time attribute value on xsl:function: " + newEachTime);
        }
        cached = "no".equals(newEachTime) || (cached && !"yes".equals(newEachTime));
        String streamability = "unclassified";
        if (context.hasAttribute(store, elemId, "streamability")) {
            streamability = context.getAttribute(store, elemId, "streamability").trim();
            if (!Set.of("unclassified", "absorbing", "inspection", "filter", "shallow-descent", "deep-descent", "ascent").contains(streamability)) {
                throw new XsltStaticError("XTSE0020", "Invalid streamability attribute value on xsl:function: " + streamability);
            }
            if (!"unclassified".equals(streamability) && params.isEmpty()) {
                throw new XsltStaticError("XTSE3155", "xsl:function with declared streamability cannot have arity zero: " + name);
            }
        }

        FunctionDefinition fn = new FunctionDefinition(name, nsUri != null ? nsUri : "", asTypeStr, visibility, params, body, asType, visibility, cached, newEachTime, streamability);
        context.recordLocation(fn, LoaderUtils.getSourceLocation(store, elemId));
        return fn;
    }

    public KeyDefinition parseKey(FlatNodeStore store, int elemId, ParseContext context) {
        return TopLevelDeclarationBuilder.parseKey(store, elemId, context, instructionBuilder);
    }

    public AccumulatorDefinition parseAccumulator(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context) {
        return TopLevelDeclarationBuilder.parseAccumulator(store, elemId, importPrecedence, context, instructionBuilder);
    }

    public AttributeSetDefinition parseAttributeSet(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context) {
        return TopLevelDeclarationBuilder.parseAttributeSet(store, elemId, importPrecedence, context, instructionBuilder);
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
        if ("html".equalsIgnoreCase(method) && context.hasAttribute(store, elemId, "version") && ver != null
                && !de.lyca.dagny.runtime.serializer.OutputProperties.isSupportedHtmlVersion(ver)) {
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
        String parameterDocument = context.hasAttribute(store, elemId, "parameter-document")
                ? context.getAttribute(store, elemId, "parameter-document").trim() : null;
        String buildTree = context.hasAttribute(store, elemId, "build-tree")
                ? LoaderUtils.normalizeOutputBoolean(context.getAttribute(store, elemId, "build-tree"), "build-tree") : null;
        String jsonNodeMethod = context.hasAttribute(store, elemId, "json-node-output-method")
                ? context.getAttribute(store, elemId, "json-node-output-method").trim() : null;
        if (jsonNodeMethod != null) {
            if (!LoaderUtils.isValidQName(jsonNodeMethod) && !jsonNodeMethod.startsWith("Q{")) {
                throw new XsltStaticError("XTSE1570", LoaderUtils.getSourceLocation(store, elemId),
                        "Invalid QName for json-node-output-method on xsl:output: " + jsonNodeMethod);
            }
            if (jsonNodeMethod.contains(":") && !jsonNodeMethod.startsWith("Q{")) {
                String pfx = jsonNodeMethod.substring(0, jsonNodeMethod.indexOf(':'));
                Map<String, String> inScope = store.getInScopeNamespaces(elemId);
                if (inScope == null || !inScope.containsKey(pfx) || inScope.get(pfx) == null) {
                    throw new XsltStaticError("XTSE1570", LoaderUtils.getSourceLocation(store, elemId),
                            "Prefix '" + pfx + "' in json-node-output-method is not declared: " + jsonNodeMethod);
                }
            }
        }

        return new OutputDefinition(name, method, byteOrderMark, cdata, doctypePublic, doctypeSystem, encoding, indent, mediaType, omitXmlDecl, standalone, ver, charMaps, precedence, escapeUri, includeContentType, htmlVersion, allowDuplicateNames, undecl, nf, itemSeparator, suppressIndentation,
                parameterDocument, buildTree, jsonNodeMethod, context.baseUri());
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
        return TopLevelDeclarationBuilder.parseNamespaceAlias(store, elemId, precedence, context);
    }

    public RawModeDeclaration parseRawMode(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context) {
        return ModeDeclarationBuilder.parseRawMode(store, elemId, importPrecedence, context);
    }

    public static Set<String> resolveUseAccumulators(RawModeDeclaration r) {
        return ModeDeclarationBuilder.resolveUseAccumulators(r);
    }

    public List<ModeDeclaration> mergeModeDeclarations(List<RawModeDeclaration> rawModes, boolean isBc) {
        return ModeDeclarationBuilder.mergeModeDeclarations(rawModes, isBc);
    }

    public static <T> T mergeProperty(String modeName, String propertyName, List<RawModeDeclaration> decls, java.util.function.Function<RawModeDeclaration, T> getter, T defaultValue) {
        return ModeDeclarationBuilder.mergeProperty(modeName, propertyName, decls, getter, defaultValue);
    }

    public ModeDeclaration parseMode(FlatNodeStore store, int elemId, int importPrecedence, ParseContext context) {
        return ModeDeclarationBuilder.parseMode(store, elemId, importPrecedence, context);
    }

    public void parseStripOrPreserveSpace(FlatNodeStore store, int elemId, boolean strip, List<WhitespaceRule> whitespaceRules, int precedence, int declOrder, ParseContext context) {
        TopLevelDeclarationBuilder.parseStripOrPreserveSpace(store, elemId, strip, whitespaceRules, precedence, declOrder, context);
    }

    public VariableInstruction parseVariable(FlatNodeStore store, int elemId, ParseContext context) {
        return instructionBuilder.parseVariable(store, elemId, context);
    }
}
