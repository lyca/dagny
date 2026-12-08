// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.ApplyImportsInstruction;
import de.lyca.dagny.compiler.xslt.model.AssertInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.BreakInstruction;
import de.lyca.dagny.compiler.xslt.model.CallTemplateInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.EvaluateInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.MessageInstruction;
import de.lyca.dagny.compiler.xslt.model.NextIterationInstruction;
import de.lyca.dagny.compiler.xslt.model.NextMatchInstruction;
import de.lyca.dagny.compiler.xslt.model.OnCompletionInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Parses control-flow, iteration, template invocation, exception handling,
 * dynamic evaluation, assertion, and messaging XSLT instructions.
 */
final class ControlFlowInstructionBuilder {
    private final InstructionBuilder instructionBuilder;

    ControlFlowInstructionBuilder(InstructionBuilder instructionBuilder) {
        this.instructionBuilder = instructionBuilder;
    }

    AssertInstruction parseAssert(FlatNodeStore store, int elemId, ParseContext context) {
        if (!context.hasAttribute(store, elemId, "test")) {
            throw new XsltStaticError("XTSE0020", "Missing required 'test' attribute on <xsl:assert>");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("test", "error-code", "select"), context.version(), context.attributeOverrides());
        String test = context.getAttribute(store, elemId, "test").trim();
        XPathNode testAst = LoaderUtils.parseXPath(test, context.xpathDefaultNamespace(), context.namespaces());
        String errorCode = context.hasAttribute(store, elemId, "error-code") ? context.getAttribute(store, elemId, "error-code").trim() : null;
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "<xsl:assert> cannot have both 'select' and sequence constructor children");
        }
        AttributeValueTemplate errorCodeTemplate = LoaderUtils.parseAvt(errorCode, context.xpathDefaultNamespace(), context.namespaces());
        return new AssertInstruction(test, testAst, errorCode, select, selectAst, children, errorCodeTemplate);
    }

    ForkInstruction parseFork(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());

        List<XsltInstruction> fallbacks = instructionBuilder.extractFallbacks(store, elemId, context);
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context.withInIterate(false));
        return new ForkInstruction(children, fallbacks);
    }

    NextMatchInstruction parseNextMatch(FlatNodeStore store, int elemId, ParseContext context) {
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
                        instructionBuilder.addWithParam(withParams, store, c, context);
                    } else if ("fallback".equals(store.getLocalName(c))) {
                        fallbacks.addAll(instructionBuilder.parseInstructionList(store, c, context));
                    }
                }
            }
        }
        return new NextMatchInstruction(withParams, fallbacks);
    }

    ApplyImportsInstruction parseApplyImports(FlatNodeStore store, int elemId, ParseContext context) {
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
                    instructionBuilder.addWithParam(withParams, store, c, context);
                } else {
                    throw new XsltStaticError("XTSE0010", "xsl:apply-imports allows only xsl:with-param children, but found: " + store.getQName(c));
                }
            }
        }
        return new ApplyImportsInstruction(withParams);
    }

    CallTemplateInstruction parseCallTemplate(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("name"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "name") || context.getAttribute(store, elemId, "name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:call-template must have a name attribute");
        }
        String name = LoaderUtils.resolveQName(store, elemId, context.getAttribute(store, elemId, "name"));
        if (name != null && name.startsWith("Q{" + LoaderUtils.XSLT_NS + "}")
                && !("Q{" + LoaderUtils.XSLT_NS + "}initial-template").equals(name)) {
            throw new XsltStaticError("XTSE0080", "xsl:call-template name cannot be in XSLT namespace: " + name);
        }
        List<WithParamInstruction> withParams = new ArrayList<>();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "with-param".equals(store.getLocalName(c))) {
                    instructionBuilder.addWithParam(withParams, store, c, context);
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

    IfInstruction parseIf(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("test"), context.version(), context.attributeOverrides());
        if (!context.hasAttribute(store, elemId, "test") || context.getAttribute(store, elemId, "test").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:if must have a test attribute");
        }
        String test = context.getAttribute(store, elemId, "test").trim();
        XPathNode testAst = LoaderUtils.parseXPath(test, context.xpathDefaultNamespace(), context.namespaces());
        List<XsltInstruction> body = instructionBuilder.parseInstructionList(store, elemId, context);
        Boolean backwardsCompatible = null;
        String elemVer = LoaderUtils.extractVersion(store, elemId, context.attributeOverrides());
        if (elemVer != null && !elemVer.isEmpty()) {
            try {
                backwardsCompatible = Double.parseDouble(elemVer) < 2.0;
            } catch (Exception ignored) {}
        }
        return new IfInstruction(test, testAst, body, backwardsCompatible);
    }

    ChooseInstruction parseChoose(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());
        List<ChooseInstruction.WhenClause> whenClauses = new ArrayList<>();
        List<XsltInstruction> otherwise = List.of();
        String otherwiseDefaultCollation = null;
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
                    whenClauses.add(new ChooseInstruction.WhenClause(test, testAst,
                            instructionBuilder.parseInstructionList(store, c, whenContext), LoaderUtils.getInScopeDefaultCollation(store, c)));
                } else if ("otherwise".equals(local)) {
                    if (seenOtherwise) {
                        throw new XsltStaticError("XTSE0010", "xsl:choose can have at most one xsl:otherwise");
                    }
                    ParseContext otherwiseContext = context.withElementScope(store, c);
                    LoaderUtils.validateAllowedAttributes(store, c, Set.of(), otherwiseContext.version(), otherwiseContext.attributeOverrides());
                    seenOtherwise = true;
                    otherwiseDefaultCollation = LoaderUtils.getInScopeDefaultCollation(store, c);
                    otherwise = instructionBuilder.parseInstructionList(store, c, otherwiseContext);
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
        return new ChooseInstruction(whenClauses, otherwise, otherwiseDefaultCollation);
    }

    MessageInstruction parseMessage(FlatNodeStore store, int elemId, ParseContext context) {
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
        List<XsltInstruction> children = instructionBuilder.parseInstructionList(store, elemId, context);
        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
        String defaultNs = context.xpathDefaultNamespace();
        AttributeValueTemplate terminateTemplate = LoaderUtils.parseAvt(terminate, defaultNs, inScopeNs);
        AttributeValueTemplate errorCodeTemplate = LoaderUtils.parseAvt(errorCode, defaultNs, inScopeNs);
        return new MessageInstruction(select, selectAst, terminate, errorCode, children, terminateTemplate, errorCodeTemplate);
    }

    TryCatchInstruction parseTry(FlatNodeStore store, int elemId, ParseContext context) {
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select", "rollback-output"), context.version(), context.attributeOverrides());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        String rollback = context.hasAttribute(store, elemId, "rollback-output") ? context.getAttribute(store, elemId, "rollback-output").trim() : "yes";

        List<XsltInstruction> tryBody = new ArrayList<>();
        List<TryCatchInstruction.CatchClause> catchClauses = new ArrayList<>();

        int lastTryNodeId = NodeStore.NULL_NODE;
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && ("catch".equals(store.getLocalName(c)) || "fallback".equals(store.getLocalName(c)))) continue;
                lastTryNodeId = c;
            } else if (kind == NodeKind.TEXT) {
                String t = context.getText(store, c);
                if (t != null && !t.isBlank()) lastTryNodeId = c;
            }
        }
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
                    List<XsltInstruction> catchBody = instructionBuilder.parseInstructionList(store, c, catchContext);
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
                    tryBody.add(instructionBuilder.parseInstruction(store, c, context.withInIterate(context.inIterate() && c == lastTryNodeId)));
                }
            } else if (!inCatch && kind == NodeKind.TEXT) {
                if (select != null) {
                    String t = store.getStringValue(c);
                    if (t != null && !t.isBlank()) {
                        throw new XsltStaticError("XTSE3140", LoaderUtils.getSourceLocation(store, elemId), "xsl:try with select attribute must not contain non-whitespace text");
                    }
                }
                int before = tryBody.size();
                instructionBuilder.getOutputBuilder().addTextNode(store, c, tryBody, context);
                context.recordLocations(tryBody, before, LoaderUtils.getSourceLocation(store, c));
            }
        }

        if (catchClauses.isEmpty()) {
            throw new XsltStaticError("XTSE3140", "xsl:try must contain at least one xsl:catch clause");
        }

        if (context.inIterate()) {
            for (int i = 0; i < tryBody.size(); i++) {
                XsltInstruction inst = tryBody.get(i);
                if ((inst instanceof BreakInstruction || inst instanceof NextIterationInstruction) && i < tryBody.size() - 1) {
                    throw new XsltStaticError("XTSE3120", "xsl:break or xsl:next-iteration must be the last instruction in the sequence constructor");
                }
            }
        }
        tryBody = instructionBuilder.wrapConditionals(tryBody, context);
        return new TryCatchInstruction(select, selectAst, rollback, tryBody, catchClauses, LoaderUtils.getSourceLocation(store, elemId));
    }

    IterateInstruction parseIterate(FlatNodeStore store, int elemId, ParseContext context) {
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
                    ParamInstruction p = instructionBuilder.parseParam(store, c, iterContext.withInIterate(false));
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
        int lastBodyNodeId = NodeStore.NULL_NODE;
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (bodyContext.isExcluded(c)) continue;
            byte kind = store.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && Set.of("param", "on-completion", "fallback").contains(store.getLocalName(c))) continue;
                lastBodyNodeId = c;
            } else if (kind == NodeKind.TEXT) {
                String text = bodyContext.getText(store, c);
                if (text != null && !text.isBlank()) lastBodyNodeId = c;
            }
        }
        XsltStaticError deferredTailError = null;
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
                    onCompletion = parseOnCompletion(store, c, bodyContext.withInIterate(false));
                } else {
                    try {
                        body.add(instructionBuilder.parseInstruction(store, c, bodyContext.withInIterate(c == lastBodyNodeId)));
                    } catch (XsltStaticError e) {
                        if ("XTSE3120".equals(e.getErrorCode())) {
                            if (deferredTailError == null) deferredTailError = e;
                        } else {
                            throw e;
                        }
                    }
                }
            } else if (kind == NodeKind.TEXT) {
                String text = bodyContext.getText(store, c);
                if (text != null && !text.isBlank()) {
                    int before = body.size();
                    instructionBuilder.getOutputBuilder().addTextNode(store, c, body, bodyContext);
                    bodyContext.recordLocations(body, before, LoaderUtils.getSourceLocation(store, c));
                }
            }
        }
        if (deferredTailError != null) throw deferredTailError;

        for (int i = 0; i < body.size(); i++) {
            XsltInstruction inst = body.get(i);
            if ((inst instanceof BreakInstruction || inst instanceof NextIterationInstruction) && i < body.size() - 1) {
                throw new XsltStaticError("XTSE3120", "xsl:break or xsl:next-iteration must be the last instruction in the sequence constructor");
            }
        }

        body = instructionBuilder.wrapConditionals(body, bodyContext);
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, iterContext.xpathDefaultNamespace(), iterContext.namespaces()) : null;
        return new IterateInstruction(select, selectAst, params, body, onCompletion);
    }

    NextIterationInstruction parseNextIteration(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.currentIterateParams() == null) {
            throw new XsltStaticError("XTSE0010", "xsl:next-iteration must be inside xsl:iterate");
        }
        if (!context.inIterate()) {
            throw new XsltStaticError("XTSE3120", "xsl:next-iteration must be in tail position within xsl:iterate");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of(), context.version(), context.attributeOverrides());
        List<WithParamInstruction> withParams = new ArrayList<>();
        Set<String> wpNames = new HashSet<>();
        Map<String, SequenceType> enclosingIterParams = context.currentIterateParams();
        for (int c = store.getFirstChild(elemId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (context.isExcluded(c)) continue;
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                if (LoaderUtils.XSLT_NS.equals(store.getUri(c)) && "with-param".equals(store.getLocalName(c))) {
                    WithParamInstruction wp = instructionBuilder.parseWithParam(store, c, context);
                    if (!wpNames.add(wp.name())) {
                        throw new XsltStaticError("XTSE0670", "Duplicate with-param name in xsl:next-iteration: " + wp.name());
                    }
                    if (enclosingIterParams != null) {
                        if (!enclosingIterParams.containsKey(wp.name())) {
                            throw new XsltStaticError("XTSE3130", "Parameter " + wp.name() + " in xsl:next-iteration does not match any xsl:param of containing xsl:iterate");
                        }
                        if (wp.asType() == null && enclosingIterParams.get(wp.name()) != null) {
                            WithParamInstruction origWp = wp;
                            wp = new WithParamInstruction(wp.name(), wp.select(), wp.selectAst(), wp.tunnel(), wp.body(), enclosingIterParams.get(wp.name()));
                            context.copyLocation(origWp, wp);
                        }
                    }
                    withParams.add(wp);
                }
            }
        }
        return new NextIterationInstruction(withParams);
    }

    BreakInstruction parseBreak(FlatNodeStore store, int elemId, ParseContext context) {
        if (context.currentIterateParams() == null) {
            throw new XsltStaticError("XTSE0010", "xsl:break must be inside xsl:iterate");
        }
        if (!context.inIterate()) {
            throw new XsltStaticError("XTSE3120", "xsl:break must be in tail position within xsl:iterate");
        }
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> body = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !body.isEmpty()) {
            throw new XsltStaticError("XTSE3125", "xsl:break cannot have both a select attribute and non-empty content");
        }
        return new BreakInstruction(select, selectAst, body);
    }

    OnCompletionInstruction parseOnCompletion(FlatNodeStore store, int elemId, ParseContext context) {
        context = context.withElementScope(store, elemId);
        LoaderUtils.validateAllowedAttributes(store, elemId, Set.of("select"), context.version(), context.attributeOverrides());
        String select = context.hasAttribute(store, elemId, "select") ? context.getAttribute(store, elemId, "select").trim() : null;
        XPathNode selectAst = select != null ? LoaderUtils.parseXPath(select, context.xpathDefaultNamespace(), context.namespaces()) : null;
        List<XsltInstruction> body = instructionBuilder.parseInstructionList(store, elemId, context);
        if (select != null && !body.isEmpty()) {
            throw new XsltStaticError("XTSE3125", "xsl:on-completion cannot have both a select attribute and non-empty content");
        }
        OnCompletionInstruction result = new OnCompletionInstruction(select, selectAst, body);
        context.recordLocation(result, LoaderUtils.getSourceLocation(store, elemId));
        return result;
    }

    EvaluateInstruction parseEvaluate(FlatNodeStore store, int elemId, ParseContext context) {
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
                    instructionBuilder.addWithParam(withParams, store, c, context);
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
        return new EvaluateInstruction(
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
    }
}
