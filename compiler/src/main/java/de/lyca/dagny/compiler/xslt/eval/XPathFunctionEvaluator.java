package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.runtime.transform.FunctionDefinition;
import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.collation.CollationContext;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.fn.XPathFunction;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DocumentRuntime;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;

import java.io.StringWriter;
import java.util.*;

final class XPathFunctionEvaluator {
        
    private XPathFunctionEvaluator() {}

    static FunctionItem evalInlineFunction(InlineFunctionExpr inlineFn, DynamicContext ctx) {
        Map<String, Sequence> capturedVars = new HashMap<>(ctx.vars());
        if (ctx.controller() != null) {
            for (Map.Entry<String, Sequence> e : ctx.controller().currentVariables().entrySet()) {
                capturedVars.putIfAbsent(e.getKey(), e.getValue());
            }
        }
        Sequence[] frameSlots = (ctx.controller() != null && ctx.controller().currentFrame() != null)
                ? ctx.controller().currentFrame().slotsSnapshot()
                : null;
        Sequence[] capturedSlots;
        if (ctx.slots() == null) {
            capturedSlots = frameSlots;
        } else if (frameSlots == null) {
            capturedSlots = ctx.slots().clone();
        } else {
            capturedSlots = Arrays.copyOf(frameSlots, Math.max(ctx.slots().length, frameSlots.length));
            for (int i = 0; i < ctx.slots().length; i++) {
                if (ctx.slots()[i] != null) capturedSlots[i] = ctx.slots()[i];
            }
        }
        return new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                return invoke(args, null);
            }

            @Override
            public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                Map<String, Sequence> localVars = new HashMap<>(capturedVars);
                Sequence[] localSlots = capturedSlots != null ? capturedSlots.clone() : null;
                for (int i = 0; i < inlineFn.paramNames().size(); i++) {
                    String paramName = inlineFn.paramNames().get(i);
                    Sequence argVal = (args != null && i < args.size()) ? args.get(i) : Sequence.empty();
                    if (inlineFn.paramTypes() != null && i < inlineFn.paramTypes().size()) {
                        SequenceType pt = inlineFn.paramTypes().get(i);
                        if (pt != null) {
                            argVal = TypeValidator.validateAndCoerceFunctionParam("parameter $" + paramName, argVal, pt);
                        }
                    }
                    localVars.put(paramName, argVal);
                    int colon = paramName.indexOf(':');
                    if (colon > 0) {
                        localVars.put(paramName.substring(colon + 1), argVal);
                    }
                }
                DynamicContext baseCtx = (callContext instanceof DynamicContext dc) ? dc : ctx;
                DynamicContext innerCtx = baseCtx.forFunctionBody(localVars, localSlots).withInsideFunctionItem(true).withoutFocus();
                Sequence res = XPathEvaluator.eval(inlineFn.body(), innerCtx);
                if (inlineFn.returnType() != null) {
                    res = TypeValidator.validateAndCoerceFunctionReturn("inline function return", res, inlineFn.returnType());
                }
                return res;
            }

            @Override
            public int arity() {
                return inlineFn.paramNames().size();
            }

            @Override
            public List<SequenceType> parameterTypes() {
                return inlineFn.paramTypes();
            }

            @Override
            public SequenceType returnType() {
                return inlineFn.returnType() != null ? inlineFn.returnType() : SequenceType.ITEM_STAR;
            }
        };
    }

    static FunctionItem evalNamedFunctionRef(NamedFunctionRefExpr namedRef, DynamicContext ctx) {
        return XPathContextFunctionEvaluator.evalNamedFunctionRef(namedRef, ctx);
    }

    static Sequence evalDynamicFunctionCall(DynamicFunctionCallExpr dynCall, DynamicContext ctx) {
        Sequence targetSeq = XPathEvaluator.eval(dynCall.functionExpr(), ctx);
        if (!(targetSeq.head() instanceof FunctionItem fnItem)) {
            throw new XsltTypeError("XPTY0004", "Expression in dynamic function call does not evaluate to a function item: " + targetSeq);
        }

        if (fnItem.arity() != dynCall.arguments().size()) {
            throw new XsltTypeError("XPTY0004", "Dynamic function call argument count " + dynCall.arguments().size() + " does not match function arity " + fnItem.arity());
        }

        boolean isPartial = false;
        for (XPathNode argNode : dynCall.arguments()) {
            if (argNode instanceof ArgumentPlaceholder) {
                isPartial = true;
                break;
            }
        }

        if (isPartial) {
            List<Object> stagedArgs = new ArrayList<>();
            for (XPathNode argNode : dynCall.arguments()) {
                if (argNode instanceof ArgumentPlaceholder) {
                    stagedArgs.add(ArgumentPlaceholder.INSTANCE);
                } else {
                    stagedArgs.add(XPathEvaluator.eval(argNode, ctx));
                }
            }
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> suppliedArgs) {
                    return invoke(suppliedArgs, null);
                }

                @Override
                public Sequence invoke(List<Sequence> suppliedArgs, DynamicCallContext callContext) {
                    List<Sequence> fullArgs = new ArrayList<>();
                    int suppliedIdx = 0;
                    for (Object staged : stagedArgs) {
                        if (staged instanceof ArgumentPlaceholder) {
                            Sequence s = (suppliedArgs != null && suppliedIdx < suppliedArgs.size()) ? suppliedArgs.get(suppliedIdx++) : Sequence.empty();
                            fullArgs.add(s);
                        } else {
                            fullArgs.add((Sequence) staged);
                        }
                    }
                    return fnItem.invoke(fullArgs, callContext);
                }

                @Override
                public int arity() {
                    int count = 0;
                    for (Object staged : stagedArgs) {
                        if (staged instanceof ArgumentPlaceholder) count++;
                    }
                    return count;
                }
            };
        }

        List<Sequence> evalArgs = new ArrayList<>();
        for (XPathNode argNode : dynCall.arguments()) {
            evalArgs.add(XPathEvaluator.eval(argNode, ctx));
        }
        return fnItem.invoke(evalArgs, ctx);
    }
    static Map<String, String> resolveInScopeNamespaces(Map<String, String> exprNamespaces, DynamicContext ctx) {
        if (exprNamespaces != null && !exprNamespaces.isEmpty()) {
            return exprNamespaces;
        }
        if (ctx != null && ctx.inScopeNamespaces() != null) {
            return ctx.inScopeNamespaces();
        }
        de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = AstInstructionEvaluator.getCurrentStylesheet();
        return sheet != null ? sheet.namespaces() : null;
    }

    static Sequence evalFunction(FunctionCallExpr fn, DynamicContext ctx) {
        String name = fn.localName();

        boolean isPartial = false;
        for (XPathNode argNode : fn.arguments()) {
            if (argNode instanceof ArgumentPlaceholder) {
                isPartial = true;
                break;
            }
        }

        if (isPartial) {
            List<Object> stagedArgs = new ArrayList<>();
            for (XPathNode argNode : fn.arguments()) {
                if (argNode instanceof ArgumentPlaceholder) {
                    stagedArgs.add(ArgumentPlaceholder.INSTANCE);
                } else {
                    stagedArgs.add(XPathEvaluator.eval(argNode, ctx));
                }
            }
            int totalArity = fn.arguments().size();
            String uri = fn.namespaceUri();
            if (uri == null && fn.prefix() != null && !fn.prefix().isEmpty()) {
                de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = AstInstructionEvaluator.getCurrentStylesheet();
                if (sheet != null && sheet.namespaces() != null) {
                    uri = sheet.namespaces().get(fn.prefix());
                }
            }
            if (uri == null) {
                if ("xsl".equals(fn.prefix())) uri = "http://www.w3.org/1999/XSL/Transform";
                else if ("fn".equals(fn.prefix()) || "xpath".equals(fn.prefix())) uri = FunctionRegistry.FN_URI;
                else if ("math".equals(fn.prefix())) uri = FunctionRegistry.MATH_URI;
                else if ("map".equals(fn.prefix())) uri = FunctionRegistry.MAP_URI;
                else if ("array".equals(fn.prefix())) uri = FunctionRegistry.ARRAY_URI;
                else if ("xs".equals(fn.prefix())) uri = FunctionRegistry.XS_URI;
            }
            boolean isContextDep = XPathContextFunctionEvaluator.isContextDependentFunction(uri, fn.localName(), totalArity);
            XPathFunction builtin = uri != null ? XPathEvaluator.FUNCTIONS.lookup(uri, fn.localName(), totalArity) : null;
            if (builtin == null && fn.prefix() != null && !fn.prefix().isEmpty()) {
                builtin = XPathEvaluator.FUNCTIONS.lookup(fn.prefix(), fn.localName(), totalArity);
            }
            if (builtin == null && (uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri))
                    && (fn.prefix() == null || fn.prefix().isEmpty() || "fn".equals(fn.prefix()) || "xpath".equals(fn.prefix()))) {
                builtin = XPathEvaluator.FUNCTIONS.lookup(FunctionRegistry.FN_URI, fn.localName(), totalArity);
            }
            FunctionDefinition fDef = uri != null ? AstInstructionEvaluator.getFunctionByQName(uri, fn.localName(), totalArity) : null;
            String fullName = fn.prefix() != null && !fn.prefix().isEmpty() ? fn.prefix() + ":" + fn.localName()
                    : (uri != null && !uri.isEmpty() ? "Q{" + uri + "}" + fn.localName() : fn.localName());
            if (fDef == null && AstInstructionEvaluator.hasFunction(fullName, totalArity)) {
                fDef = AstInstructionEvaluator.getFunction(fullName, totalArity);
            }
            if (fDef == null && AstInstructionEvaluator.hasFunction(fn.localName(), totalArity)) {
                fDef = AstInstructionEvaluator.getFunction(fn.localName(), totalArity);
            }
            if (!isContextDep && builtin == null && fDef == null) {
                throw new XsltStaticError("XPST0017", "Cannot find function " + fullName + "#" + totalArity);
            }
            final XPathFunction finalBuiltin = builtin;
            final FunctionDefinition finalFDef = fDef;
            final String finalFullName = fullName;
            final String finalUri = uri;
            final String finalLocal = fn.localName();
            final boolean finalIsContextDep = isContextDep;
            final boolean isFnNsPartial = (fn.prefix() == null || fn.prefix().isEmpty() || "fn".equals(fn.prefix()) || "xpath".equals(fn.prefix()) || FunctionRegistry.FN_URI.equals(uri))
                    && (uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri));
            final Map<String, String> finalResolvedNs = resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx);
            final boolean isSysPropPartial = isFnNsPartial && "system-property".equals(finalLocal) && totalArity == 1;
            final boolean isFnAvailPartial = isFnNsPartial && "function-available".equals(finalLocal) && (totalArity == 1 || totalArity == 2);
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> suppliedArgs) {
                    return invoke(suppliedArgs, null);
                }

                @Override
                public Sequence invoke(List<Sequence> suppliedArgs, DynamicCallContext callContext) {
                    List<Sequence> fullArgs = new ArrayList<>();
                    int suppliedIdx = 0;
                    for (Object staged : stagedArgs) {
                        if (staged instanceof ArgumentPlaceholder) {
                            Sequence s = (suppliedArgs != null && suppliedIdx < suppliedArgs.size()) ? suppliedArgs.get(suppliedIdx++) : Sequence.empty();
                            fullArgs.add(s);
                        } else {
                            fullArgs.add((Sequence) staged);
                        }
                    }
                    DynamicContext effCtx = (callContext instanceof DynamicContext dc) ? dc : ctx.withoutFocus();
                    if (isSysPropPartial) {
                        return BuiltInFunctions.systemProperty(!fullArgs.isEmpty() ? fullArgs.get(0) : Sequence.empty(), finalResolvedNs);
                    }
                    if (isFnAvailPartial) {
                        if (effCtx != null && effCtx.isDynamicEvaluation()) {
                            throw new XsltDynamicError("XTDE3160", "fn:function-available() is not allowed in dynamic XPath evaluation");
                        }
                        Sequence nameArg = !fullArgs.isEmpty() ? fullArgs.get(0) : Sequence.empty();
                        Sequence arityArg = fullArgs.size() >= 2 ? fullArgs.get(1) : null;
                        return BuiltInFunctions.functionAvailable(nameArg, arityArg, finalResolvedNs);
                    }
                    if (finalIsContextDep) {
                        return XPathContextFunctionEvaluator.evalContextDependentFunction(finalUri, finalLocal, totalArity, fullArgs, effCtx);
                    }
                    if (finalBuiltin != null) {
                        return finalBuiltin.call(fullArgs.toArray(Sequence[]::new));
                    }
                    if (finalFDef != null) {
                        return AstInstructionEvaluator.invokeFunction(finalFDef, effCtx.store(), effCtx.contextNode(), fullArgs, effCtx.controller());
                    }
                    return AstInstructionEvaluator.executeFunction(effCtx.store(), effCtx.contextNode(), finalFullName, fullArgs);
                }

                @Override
                public int arity() {
                    int count = 0;
                    for (Object staged : stagedArgs) {
                        if (staged instanceof ArgumentPlaceholder) count++;
                    }
                    return count;
                }
            };
        }

        String prefix = fn.prefix();
        String uri = fn.namespaceUri();
        if (uri == null && prefix != null && !prefix.isEmpty()) {
            de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = AstInstructionEvaluator.getCurrentStylesheet();
            if (sheet != null && sheet.namespaces() != null) {
                uri = sheet.namespaces().get(prefix);
            }
        }
        boolean noOrFnUri = uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri);
        boolean isFn = noOrFnUri && (prefix == null || prefix.isEmpty() || "fn".equals(prefix) || FunctionRegistry.FN_URI.equals(uri));
        boolean isFnOrXpath = isFn || (noOrFnUri && "xpath".equals(prefix));
        boolean isFnOrXsl = isFn || ("xsl".equals(prefix) && (uri == null || uri.isEmpty() || "http://www.w3.org/1999/XSL/Transform".equals(uri)));
        int arity = fn.arguments().size();

        switch (name) {
            case "doc":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "doc() takes exactly 1 argument");
                    }
                    Sequence arg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (arg == null || arg.isEmpty()) {
                        return Sequence.empty();
                    }
                    String href = arg.head().stringValue();
                    return TransformRuntime.doc(href, ctx.store());
                }
                break;
            case "doc-available":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "doc-available() takes exactly 1 argument");
                    }
                    Sequence arg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (arg == null || arg.isEmpty()) {
                        return BooleanValue.FALSE;
                    }
                    String href = arg.head().stringValue();
                    try {
                        Sequence s = TransformRuntime.doc(href, ctx.store());
                        return (s != null && !s.isEmpty()) ? BooleanValue.TRUE : BooleanValue.FALSE;
                    } catch (Exception e) {
                        return BooleanValue.FALSE;
                    }
                }
                break;
            case "document":
                if (isFn) {
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "document() is not available in xsl:evaluate");
                    }
                    if (arity == 0 || arity > 2) {
                        throw new XsltStaticError("XPST0017", "fn:document() takes 1 or 2 arguments");
                    }
                    Sequence uriSeq = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (uriSeq == null || uriSeq.isEmpty()) return Sequence.empty();

                    String baseUriStr = null;
                    if (arity == 2) {
                        Sequence baseSeq = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                        if (baseSeq == null || baseSeq.isEmpty()) {
                            throw new XsltTypeError("XPTY0004", "Second argument to document() cannot be empty");
                        }
                        if (!(baseSeq.head() instanceof NodeItem ni)) {
                            throw new XsltTypeError("XPTY0004", "Second argument to document() must be a node");
                        }
                        baseUriStr = ni.nodeStore().getBaseUri(ni.nodeId());
                        if (baseUriStr == null || baseUriStr.isEmpty()) {
                            baseUriStr = ni.nodeStore().getDocumentUri();
                        }
                    }

                    List<NodeItem> docs = new ArrayList<>();
                    Set<String> seenKeys = new HashSet<>();
                    var it = uriSeq.iterate();
                    while (it.hasNext()) {
                        Item item = it.next();
                        String itemBaseUri = baseUriStr;
                        if (arity == 1) {
                            if (item instanceof NodeItem ni) {
                                itemBaseUri = ni.nodeStore().getBaseUri(ni.nodeId());
                                if (itemBaseUri == null || itemBaseUri.isEmpty()) {
                                    itemBaseUri = ni.nodeStore().getDocumentUri();
                                }
                            } else {
                                itemBaseUri = ctx.baseUri() != null ? ctx.baseUri() : TransformRuntime.currentBaseUri();
                            }
                        }
                        String uriStr = item.stringValue();
                        if ((itemBaseUri == null || itemBaseUri.isEmpty()) && isRelativeUri(uriStr)) {
                            throw new XsltDynamicError("XTDE1162", "No base URI available for document(): " + uriStr);
                        }
                        Sequence docSeq = DocumentRuntime.doc(ctx.controller(), uriStr, ctx.store(), itemBaseUri);
                        if (docSeq != null && !docSeq.isEmpty() && docSeq.head() instanceof NodeItem docNode) {
                            String docUri = docNode.nodeStore().getDocumentUri();
                            String key = docUri != null ? docUri : ("doc@" + System.identityHashCode(docNode.nodeStore()));
                            if (seenKeys.add(key)) {
                                docs.add(docNode);
                            }
                        }
                    }
                    if (docs.isEmpty()) return Sequence.empty();
                    if (docs.size() == 1) return docs.get(0);
                    return Sequence.of(docs.toArray(new Item[0]));
                }
                break;
            case "current-output-uri":
            case "current-result-document":
                if (isFn) {
                    if (ctx.isStaticContext()) {
                        throw new XsltStaticError("XPST0017", "fn:" + name + "() is not allowed in a static expression");
                    }
                    if (arity != 0) {
                        throw new XsltStaticError("XPST0017", "fn:" + name + "() takes 0 arguments");
                    }
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:" + name + "() is not allowed in dynamic XPath evaluation");
                    }
                    if (ctx.insideFunctionItem()) {
                        return Sequence.empty();
                    }
                    if (ctx.controller() != null) {
                        return ctx.controller().currentOutputUri();
                    }
                    return TransformRuntime.currentResultDocument();
                }
                break;
            case "escape-html-uri":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "fn:escape-html-uri() takes exactly 1 argument");
                    }
                    return BuiltInFunctions.escapeHtmlUri(XPathEvaluator.eval(fn.arguments().get(0), ctx));
                }
                break;
            case "encode-for-uri":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "fn:encode-for-uri() takes exactly 1 argument");
                    }
                    return BuiltInFunctions.encodeForUri(XPathEvaluator.eval(fn.arguments().get(0), ctx));
                }
                break;
            case "iri-to-uri":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "fn:iri-to-uri() takes exactly 1 argument");
                    }
                    return BuiltInFunctions.iriToUri(XPathEvaluator.eval(fn.arguments().get(0), ctx));
                }
                break;
            case "serialize":
                if (isFn && arity > 0) {
                    Sequence arg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (arg == null || arg.isEmpty()) return StringValue.EMPTY;
                    Item item = arg.head();
                    if (item instanceof NodeItem ni) {
                        java.io.StringWriter sw = new java.io.StringWriter();
                        de.lyca.dagny.runtime.serializer.XmlSerializer ser = new de.lyca.dagny.runtime.serializer.XmlSerializer(sw);
                        CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), ser);
                        return StringValue.of(sw.toString());
                    }
                    if (item instanceof MapItem || item instanceof ArrayItem) {
                        return StringValue.of(serializeToJson(item));
                    }
                    return StringValue.of(item.stringValue());
                }
                break;
            case "accumulator-before":
            case "accumulator-after":
                if (isFn) {
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:" + name + "() is not allowed in dynamic XPath evaluation");
                    }
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", name + "() takes exactly 1 argument");
                    }
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XTTE3360", "Context item is absent for " + name + "()");
                    }
                    Sequence nameSeq = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (nameSeq == null || nameSeq.isEmpty()) {
                        throw new XsltDynamicError("XTDE3340", "Accumulator name cannot be empty sequence");
                    }
                    String accName = nameSeq.head().stringValue();
                    boolean isAfter = "accumulator-after".equals(name);
                    if (ctx.controller() != null && ctx.controller().hasStreamContext()) {
                        return ctx.controller().streamContext().getAccumulatorValue(accName, isAfter);
                    }
                    if (ctx.contextItem() instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem) {
                        return ctx.controller() != null && ctx.controller().hasStreamContext() ? ctx.controller().streamContext().getAccumulatorValue(accName, isAfter) : Sequence.empty();
                    }
                    NodeStore currStore = ctx.store();
                    int currNode = ctx.contextNode();
                    if (ctx.contextItem() instanceof NodeItem ni) {
                        currStore = ni.nodeStore();
                        currNode = ni.nodeId();
                    } else if (ctx.contextItem() != null) {
                        throw new XsltDynamicError("XTTE3360", "Context item is not a node for " + name + "()");
                    } else if (currNode < 0 || currStore == null) {
                        throw new XsltDynamicError("XTTE3360", "Context item is not a node for " + name + "()");
                    }
                    if (currStore != null && currNode >= 0) {
                        byte kind = currStore.getNodeKind(currNode);
                        if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.NAMESPACE) {
                            throw new XsltDynamicError("XTTE3360", "Context item must not be an attribute or namespace node for " + name + "()");
                        }
                    }
                    return TransformRuntime.getAccumulatorValue(currStore, currNode, accName, isAfter);
                }
                break;
            case "string":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:string()");
                    }
                    if (ctx.contextItem() != null) {
                        return StringValue.of(ctx.contextItem().stringValue());
                    }
                    if (ctx.contextNode() < 0) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:string()");
                    }
                    return StringValue.of(ctx.store().getRawValue(ctx.contextNode()).toString());
                }
                break;
            case "data":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:data()");
                    }
                    if (ctx.contextItem() != null) {
                        return XdmCoercion.atomize(ctx.contextItem());
                    }
                    if (ctx.contextNode() < 0) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:data()");
                    }
                    return XdmCoercion.atomize(NodeItem.of(ctx.store(), ctx.contextNode()));
                }
                break;
            case "number":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:number()");
                    }
                    if (ctx.contextItem() == null && (ctx.contextNode() < 0 || ctx.store() == null)) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:number()");
                    }
                    Sequence target = ctx.contextItem() != null
                            ? Sequence.of(ctx.contextItem())
                            : Sequence.of(NodeItem.of(ctx.store(), ctx.contextNode()));
                    return BuiltInFunctions.number(target);
                }
                break;
            case "position":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:position()");
                    }
                    if (ctx.isExplicitPosition() || ctx.position() > 1 || ctx.size() > 1) {
                        return IntegerValue.of(ctx.position());
                    }
                    int curPos = TransformRuntime.currentPosition();
                    if (curPos > 0) return IntegerValue.of(curPos);
                    if (ctx.contextNode() < 0 && ctx.contextItem() == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:position()");
                    }
                    return IntegerValue.of(curPos > 0 ? curPos : ctx.position());
                }
                break;
            case "name":
            case "local-name":
            case "namespace-uri":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:" + name + "()");
                    }
                    Item ci = ctx.contextItem();
                    if (ci != null) {
                        if (ci instanceof de.lyca.dagny.runtime.xdm.XdmNode xn) {
                            if ("name".equals(name)) {
                                return StringValue.of(xn.qName());
                            } else if ("local-name".equals(name)) {
                                return StringValue.of(xn.localName());
                            } else {
                                return StringValue.of(xn.uri());
                            }
                        }
                        throw new XsltDynamicError("XPTY0004", "Context item for fn:" + name + "() is not a node");
                    }
                    int node = ctx.contextNode();
                    NodeStore store = ctx.store();
                    if (node < 0 || store == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:" + name + "()");
                    }
                    if (node >= 1_000_000_000) {
                        store = TransformRuntime.resolveStore(store, node);
                        node = TransformRuntime.resolveNodeId(node);
                    }
                    Sequence nodeSeq = Sequence.of(NodeItem.of(store, node));
                    if ("name".equals(name)) {
                        return BuiltInFunctions.name(nodeSeq);
                    } else if ("local-name".equals(name)) {
                        return BuiltInFunctions.localName(nodeSeq);
                    } else {
                        return BuiltInFunctions.namespaceUri(nodeSeq);
                    }
                } else if (arity == 1 && isFn) {
                    Sequence arg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if ("name".equals(name)) {
                        return BuiltInFunctions.name(arg);
                    } else if ("local-name".equals(name)) {
                        return BuiltInFunctions.localName(arg);
                    } else {
                        return BuiltInFunctions.namespaceUri(arg);
                    }
                }
                break;
            case "document-uri":
                if (isFnOrXpath) {
                    if (arity == 0) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:document-uri()");
                        }
                        Item ci = ctx.contextItem() != null ? ctx.contextItem() : (ctx.store() != null && ctx.contextNode() >= 0 ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                        if (ci == null) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:document-uri()");
                        }
                        if (!(ci instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
                            throw new XsltDynamicError("XPTY0004", "Context item for fn:document-uri() is not a node");
                        }
                        return BuiltInFunctions.documentUri(Sequence.of(ci));
                    } else if (arity == 1) {
                        return BuiltInFunctions.documentUri(XPathEvaluator.eval(fn.arguments().get(0), ctx));
                    } else {
                        throw new XsltStaticError("XPST0017", "fn:document-uri() takes 0 or 1 arguments");
                    }
                }
                break;
            case "nilled":
                if (isFnOrXpath) {
                    if (arity == 0) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:nilled()");
                        }
                        int node = ctx.contextNode();
                        NodeStore store = ctx.store();
                        if (ctx.contextItem() instanceof NodeItem ni) {
                            store = ni.nodeStore();
                            node = ni.nodeId();
                        } else if (ctx.contextItem() != null) {
                            throw new XsltDynamicError("XPTY0004", "Context item is not a node for fn:nilled()");
                        }
                        if (node < 0 || store == null) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:nilled()");
                        }
                        if (node >= 1_000_000_000) {
                            store = TransformRuntime.resolveStore(store, node);
                            node = TransformRuntime.resolveNodeId(node);
                        }
                        return BuiltInFunctions.nilled(Sequence.of(NodeItem.of(store, node)));
                    } else if (arity == 1) {
                        return BuiltInFunctions.nilled(XPathEvaluator.eval(fn.arguments().get(0), ctx));
                    } else {
                        throw new XsltStaticError("XPST0017", "fn:nilled() takes 0 or 1 arguments");
                    }
                }
                break;
            case "unparsed-entity-uri":
                if (isFnOrXpath) {
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:unparsed-entity-uri() is not allowed in dynamic XPath evaluation");
                    }
                    if (arity == 1) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XTDE1370", "Context item is absent for fn:unparsed-entity-uri()");
                        }
                        Item node = ctx.contextItem() != null ? ctx.contextItem() : (ctx.store() != null && ctx.contextNode() >= 0 ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                        if (node == null) {
                            throw new XsltDynamicError("XTDE1370", "Context item is absent for fn:unparsed-entity-uri()");
                        }
                        if (!(node instanceof NodeItem) && !(node instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem)) {
                            throw new XsltDynamicError("XPTY0004", "Context item for fn:unparsed-entity-uri() must be a node");
                        }
                        return BuiltInFunctions.unparsedEntityUri(XPathEvaluator.eval(fn.arguments().get(0), ctx), Sequence.of(node));
                    } else if (arity == 2) {
                        return BuiltInFunctions.unparsedEntityUri(XPathEvaluator.eval(fn.arguments().get(0), ctx), XPathEvaluator.eval(fn.arguments().get(1), ctx));
                    } else {
                        throw new XsltStaticError("XPST0017", "fn:unparsed-entity-uri() takes 1 or 2 arguments");
                    }
                }
                break;
            case "unparsed-entity-public-id":
                if (isFnOrXpath) {
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:unparsed-entity-public-id() is not allowed in dynamic XPath evaluation");
                    }
                    if (arity == 1) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XTDE1380", "Context item is absent for fn:unparsed-entity-public-id()");
                        }
                        Item node = ctx.contextItem() != null ? ctx.contextItem() : (ctx.store() != null && ctx.contextNode() >= 0 ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                        if (node == null) {
                            throw new XsltDynamicError("XTDE1380", "Context item is absent for fn:unparsed-entity-public-id()");
                        }
                        if (!(node instanceof NodeItem) && !(node instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem)) {
                            throw new XsltDynamicError("XPTY0004", "Context item for fn:unparsed-entity-public-id() must be a node");
                        }
                        return BuiltInFunctions.unparsedEntityPublicId(XPathEvaluator.eval(fn.arguments().get(0), ctx), Sequence.of(node));
                    } else if (arity == 2) {
                        return BuiltInFunctions.unparsedEntityPublicId(XPathEvaluator.eval(fn.arguments().get(0), ctx), XPathEvaluator.eval(fn.arguments().get(1), ctx));
                    } else {
                        throw new XsltStaticError("XPST0017", "fn:unparsed-entity-public-id() takes 1 or 2 arguments");
                    }
                }
                break;
            case "root":
                if (isFn) {
                    return evalRoot(fn, ctx);
                }
                break;
            case "regex-group":
                if (isFn) {
                    if (ctx.isStaticContext()) {
                        throw new XsltStaticError("XPST0017", "fn:regex-group() is not allowed in a static expression");
                    }
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:regex-group() is not allowed in dynamic XPath evaluation");
                    }
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "fn:regex-group() takes exactly 1 argument");
                    }
                    Sequence arg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (arg == null || arg.isEmpty()) {
                        return StringValue.EMPTY;
                    }
                    double d;
                    try {
                        d = Double.parseDouble(arg.head().stringValue().trim());
                    } catch (NumberFormatException e) {
                        d = 0;
                    }
                    int groupNum = (int) Math.round(d);
                    if (ctx.controller() != null) {
                        return StringValue.of(ctx.controller().regexGroup(groupNum));
                    }
                    return StringValue.of(TransformRuntime.regexGroup(groupNum));
                }
                break;
            case "last":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:last()");
                    }
                    if (ctx.isExplicitPosition() || ctx.size() > 1) {
                        return IntegerValue.of(ctx.size());
                    }
                    int curSize = TransformRuntime.currentSize();
                    if (curSize > 0) return IntegerValue.of(curSize);
                    if (ctx.contextNode() < 0 && ctx.contextItem() == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:last()");
                    }
                    return IntegerValue.of(curSize > 0 ? curSize : ctx.size());
                }
                break;
            case "current":
                if (isFnOrXsl) {
                    if (ctx.isStaticContext()) {
                        throw new XsltStaticError("XPST0017", "fn:current() is not allowed in a static expression");
                    }
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:current() is not allowed in dynamic XPath evaluation");
                    }
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XTDE1360", "Context item is absent for fn:current()");
                    }
                    if (arity != 0) {
                        throw new XsltStaticError("XPST0017", "current() takes 0 arguments");
                    }
                    Controller c = ctx.controller() != null ? ctx.controller() : Controller.current();
                    if (c != null) {
                        if (c.hasPinnedCurrentBarrier()) {
                            throw new XsltDynamicError("XTDE1360", "Context item is absent for fn:current()");
                        }
                        Item pinned = c.pinnedCurrentItem();
                        if (pinned != null) {
                            return pinned;
                        }
                    }
                    if (ctx.currentItem() != null) {
                        return ctx.currentItem();
                    }
                    if (ctx.currentNode() != NodeStore.NULL_NODE && ctx.store() != null) {
                        return NodeItem.of(ctx.store(), ctx.currentNode());
                    }
                    throw new XsltDynamicError("XTDE1360", "Context item is absent for fn:current()");
                }
                break;
            case "function-lookup":
                if (isFn && arity == 2) {
                    Sequence qnameArg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    Sequence arityArg = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                    return evalFunctionLookup(qnameArg, arityArg, ctx);
                }
                break;
            case "lang":
                if (isFn) {
                    if (arity == 1) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:lang()");
                        }
                        int currNode = ctx.contextNode();
                        NodeStore currStore = ctx.store();
                        if (ctx.contextItem() != null) {
                            if (ctx.contextItem() instanceof NodeItem ni) {
                                currNode = ni.nodeId();
                                currStore = ni.nodeStore();
                            } else {
                                throw new XsltDynamicError("XPTY0004", "Context item for fn:lang() is not a node");
                            }
                        } else if (currNode < 0 || currStore == null) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:lang()");
                        }
                        Sequence testArg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                        return BuiltInFunctions.langNode(testArg, currStore, currNode);
                    } else if (arity == 2) {
                        Sequence testArg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                        Sequence nodeArg = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                        if (nodeArg.isEmpty() || !(nodeArg.head() instanceof NodeItem ni)) {
                            return BooleanValue.FALSE;
                        }
                        return BuiltInFunctions.langNode(testArg, ni.nodeStore(), ni.nodeId());
                    }
                }
                break;
            case "static-base-uri":
                if (isFn && arity == 0) {
                    if (ctx.baseUri() != null && !ctx.baseUri().isEmpty()) {
                        return AnyUriValue.of(ctx.baseUri());
                    }
                    String bu = TransformRuntime.currentBaseUri();
                    return (bu != null && !bu.isEmpty()) ? AnyUriValue.of(bu) : Sequence.empty();
                }
                break;
            case "base-uri":
                if (isFn) {
                    if (arity == 0) {
                        if (ctx.isFocusAbsent()) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:base-uri()");
                        }
                        Item ci = ctx.contextItem() != null ? ctx.contextItem() : (ctx.store() != null && ctx.contextNode() >= 0 ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                        if (ci == null) {
                            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:base-uri()");
                        }
                        if (!(ci instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
                            throw new XsltDynamicError("XPTY0004", "Context item for fn:base-uri() is not a node");
                        }
                        return BuiltInFunctions.baseUri(Sequence.of(ci));
                    } else if (arity == 1) {
                        return BuiltInFunctions.baseUri(XPathEvaluator.eval(fn.arguments().get(0), ctx));
                    }
                }
                break;
            case "path":
                if (isFn) {
                    return XPathNodePathEvaluator.evalPathFunction(fn, ctx);
                }
                break;
            case "unparsed-text":
                if (isFn) {
                    if (arity == 0 || arity > 2) {
                        throw new XsltStaticError("XPST0017", "fn:unparsed-text() takes 1 or 2 arguments");
                    }
                    Sequence hrefSeq = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    String encoding = null;
                    if (arity == 2) {
                        Sequence encSeq = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                        if (encSeq != null && !encSeq.isEmpty()) {
                            encoding = encSeq.head().stringValue();
                        }
                    }
                    return TransformRuntime.unparsedText(href, encoding);
                }
                break;
            case "unparsed-text-lines":
                if (isFn) {
                    if (arity == 0 || arity > 2) {
                        throw new XsltStaticError("XPST0017", "fn:unparsed-text-lines() takes 1 or 2 arguments");
                    }
                    Sequence hrefSeq = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    String encoding = null;
                    if (arity == 2) {
                        Sequence encSeq = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                        if (encSeq != null && !encSeq.isEmpty()) {
                            encoding = encSeq.head().stringValue();
                        }
                    }
                    return TransformRuntime.unparsedTextLines(href, encoding);
                }
                break;
            case "unparsed-text-available":
                if (isFn) {
                    if (arity == 0 || arity > 2) {
                        throw new XsltStaticError("XPST0017", "fn:unparsed-text-available() takes 1 or 2 arguments");
                    }
                    Sequence hrefSeq = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return BooleanValue.FALSE;
                    String href = hrefSeq.head().stringValue();
                    String encoding = null;
                    if (arity == 2) {
                        Sequence encSeq = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                        if (encSeq != null && !encSeq.isEmpty()) {
                            encoding = encSeq.head().stringValue();
                        }
                    }
                    return TransformRuntime.unparsedTextAvailable(href, encoding);
                }
                break;
            case "key":
                if (arity < 2 || arity > 3) {
                    throw new XsltStaticError("XPST0017", "key() expects 2 or 3 arguments");
                }
                if (arity == 2 && ctx.isDynamicEvaluation()) {
                    throw new XsltDynamicError("XTDE3160", "2-argument key() is not allowed in dynamic XPath evaluation");
                }
                Sequence keyName = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                Sequence keyValue = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                Sequence top;
                NodeStore keyStore = ctx.store();
                int keyNode = ctx.contextNode();
                if (arity == 3) {
                    top = XPathEvaluator.eval(fn.arguments().get(2), ctx);
                } else {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XTDE1270", "Context item is absent for key()");
                    }
                    if (ctx.contextItem() != null) {
                        if (ctx.contextItem() instanceof NodeItem ni) {
                            keyStore = ni.nodeStore();
                            keyNode = ni.nodeId();
                        } else {
                            throw new XsltDynamicError("XPTY0004", "Context item for key() is not a node");
                        }
                    } else if (keyNode < 0 || keyStore == null) {
                        throw new XsltDynamicError("XTDE1270", "Context item is absent for key()");
                    }
                    top = null;
                }
                return TransformRuntime.lookupKey(keyStore, keyNode, keyName, keyValue, top);
            case "id":
                if (arity < 1 || arity > 2) {
                    throw new XsltStaticError("XPST0017", "id() expects 1 or 2 arguments");
                }
                Sequence idRefs = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                Sequence topId;
                NodeStore idStore = ctx.store();
                int idNode = ctx.contextNode();
                if (arity == 2) {
                    topId = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                } else {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for id()");
                    }
                    if (ctx.contextItem() != null) {
                        if (ctx.contextItem() instanceof NodeItem ni) {
                            idStore = ni.nodeStore();
                            idNode = ni.nodeId();
                        } else {
                            throw new XsltDynamicError("XPTY0004", "Context item for id() is not a node");
                        }
                    } else if (idNode < 0 || idStore == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for id()");
                    }
                    topId = null;
                }
                return TransformRuntime.lookupId(idStore, idNode, idRefs, topId);
            case "idref":
                if (arity < 1 || arity > 2) {
                    throw new XsltStaticError("XPST0017", "idref() expects 1 or 2 arguments");
                }
                Sequence idRefs2 = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                Sequence topIdRef;
                NodeStore idrefStore = ctx.store();
                int idrefNode = ctx.contextNode();
                if (arity == 2) {
                    topIdRef = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                } else {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for idref()");
                    }
                    if (ctx.contextItem() != null) {
                        if (ctx.contextItem() instanceof NodeItem ni) {
                            idrefStore = ni.nodeStore();
                            idrefNode = ni.nodeId();
                        } else {
                            throw new XsltDynamicError("XPTY0004", "Context item for idref() is not a node");
                        }
                    } else if (idrefNode < 0 || idrefStore == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for idref()");
                    }
                    topIdRef = null;
                }
                return TransformRuntime.lookupIdref(idrefStore, idrefNode, idRefs2, topIdRef);
            case "element-with-id":
                if (arity < 1 || arity > 2) {
                    throw new XsltStaticError("XPST0017", "element-with-id() expects 1 or 2 arguments");
                }
                Sequence idRefs3 = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                Sequence topElemId;
                NodeStore elemIdStore = ctx.store();
                int elemIdNode = ctx.contextNode();
                if (arity == 2) {
                    topElemId = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                } else {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for element-with-id()");
                    }
                    if (ctx.contextItem() != null) {
                        if (ctx.contextItem() instanceof NodeItem ni) {
                            elemIdStore = ni.nodeStore();
                            elemIdNode = ni.nodeId();
                        } else {
                            throw new XsltDynamicError("XPTY0004", "Context item for element-with-id() is not a node");
                        }
                    } else if (elemIdNode < 0 || elemIdStore == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for element-with-id()");
                    }
                    topElemId = null;
                }
                return TransformRuntime.lookupElementWithId(elemIdStore, elemIdNode, idRefs3, topElemId);
            case "current-group":
                if (arity == 0) {
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:current-group() is not allowed in dynamic XPath evaluation");
                    }
                    return TransformRuntime.getCurrentGroup(ctx.store());
                }
                break;
            case "current-grouping-key":
                if (arity == 0) {
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:current-grouping-key() is not allowed in dynamic XPath evaluation");
                    }
                    return TransformRuntime.getCurrentGroupingKey();
                }
                break;
            case "current-merge-group":
                if (arity == 0 || arity == 1) {
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:current-merge-group() is not allowed in dynamic XPath evaluation");
                    }
                    if (arity == 0) {
                        return BuiltInFunctions.currentMergeGroup();
                    }
                    Sequence srcSeq = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    return BuiltInFunctions.currentMergeGroup(srcSeq);
                }
                break;
            case "current-merge-key":
                if (arity == 0) {
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:current-merge-key() is not allowed in dynamic XPath evaluation");
                    }
                    return BuiltInFunctions.currentMergeKey();
                }
                break;
            case "system-property":
                if (isFn && arity == 1) {
                    Sequence propArg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    return BuiltInFunctions.systemProperty(propArg, resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx));
                }
                break;
            case "function-available":
                if (isFn) {
                    if (ctx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:function-available() is not allowed in dynamic XPath evaluation");
                    }
                    if (arity == 1 || arity == 2) {
                        Sequence nameArg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                        Sequence arityArg = arity == 2 ? XPathEvaluator.eval(fn.arguments().get(1), ctx) : null;
                        return BuiltInFunctions.functionAvailable(nameArg, arityArg, resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx));
                    }
                }
                break;
            case "element-available":
            case "type-available":
                if (isFn && ctx.isDynamicEvaluation()) {
                    throw new XsltDynamicError("XTDE3160", "fn:" + name + "() is not allowed in dynamic XPath evaluation");
                }
                break;
            case "resolve-uri":
                if (isFn) {
                    if (arity == 1) {
                        Sequence relSeq = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                        String base = ctx.baseUri() != null ? ctx.baseUri() : TransformRuntime.currentBaseUri();
                        if (base == null) {
                            throw new XsltDynamicError("FONS0005", "Base URI is absent in static context");
                        }
                        return BuiltInFunctions.resolveUri(relSeq, StringValue.of(base));
                    } else if (arity == 2) {
                        Sequence relSeq = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                        Sequence baseSeq = XPathEvaluator.eval(fn.arguments().get(1), ctx);
                        return BuiltInFunctions.resolveUri(relSeq, baseSeq);
                    }
                }
                break;
            case "json-doc":
                if (isFn) {
                    if (arity == 0 || arity > 2) {
                        throw new XsltStaticError("XPST0017", "fn:json-doc() takes 1 or 2 arguments");
                    }
                    Sequence hrefSeq = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    Sequence optionsSeq = arity == 2 ? XPathEvaluator.eval(fn.arguments().get(1), ctx) : Sequence.empty();
                    Sequence textSeq = TransformRuntime.unparsedText(href, null);
                    if (textSeq.isEmpty()) return Sequence.empty();
                    return BuiltInFunctions.parseJson(textSeq, optionsSeq);
                }
                break;
            case "stream-available":
                if (isFn) {
                    if (arity != 1) {
                        throw new XsltStaticError("XPST0017", "fn:stream-available() takes 1 argument");
                    }
                    Sequence hrefSeq = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    if (hrefSeq.isEmpty()) return BooleanValue.FALSE;
                    String href = hrefSeq.head().stringValue();
                    return TransformRuntime.unparsedTextAvailable(href, null);
                }
                break;
            case "copy-of":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:copy-of()");
                    }
                    if (ctx.contextItem() != null) {
                        return BuiltInFunctions.copyOf(ctx.contextItem());
                    }
                    if (ctx.contextNode() < 0 || ctx.store() == null) {
                        if (ctx.controller() != null && ctx.controller().hasStreamContext() && ctx.controller().currentStreamedNode() != null) {
                            return BuiltInFunctions.copyOf(ctx.controller().currentStreamedNode());
                        }
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:copy-of()");
                    }
                    return BuiltInFunctions.copyOf(NodeItem.of(ctx.store(), ctx.contextNode()));
                }
                break;
            case "snapshot":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:snapshot()");
                    }
                    if (ctx.contextItem() != null) {
                        return BuiltInFunctions.snapshot(ctx.contextItem());
                    }
                    if (ctx.contextNode() < 0 || ctx.store() == null) {
                        if (ctx.controller() != null && ctx.controller().hasStreamContext() && ctx.controller().currentStreamedNode() != null) {
                            return BuiltInFunctions.snapshot(ctx.controller().currentStreamedNode());
                        }
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:snapshot()");
                    }
                    return BuiltInFunctions.snapshot(NodeItem.of(ctx.store(), ctx.contextNode()));
                }
                break;
            case "has-children":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:has-children()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : (ctx.contextNode() >= 0 && ctx.store() != null ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                    if (ci == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:has-children()");
                    }
                    if (!(ci instanceof NodeItem || ci instanceof StreamedNodeItem)) {
                        throw new XsltDynamicError("XPTY0004", "Context item for fn:has-children() is not a node");
                    }
                    return BuiltInFunctions.hasChildren(ci);
                }
                break;
            case "generate-id":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:generate-id()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : (ctx.contextNode() >= 0 && ctx.store() != null ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                    if (ci == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:generate-id()");
                    }
                    if (!(ci instanceof NodeItem || ci instanceof StreamedNodeItem)) {
                        throw new XsltDynamicError("XPTY0004", "Context item for fn:generate-id() is not a node");
                    }
                    return BuiltInFunctions.generateId(ci);
                }
                break;
            case "string-length":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:string-length()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : (ctx.contextNode() >= 0 && ctx.store() != null ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                    if (ci == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:string-length()");
                    }
                    String s = ci.stringValue(); return IntegerValue.of(s.codePointCount(0, s.length()));
                }
                break;
            case "normalize-space":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:normalize-space()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : (ctx.contextNode() >= 0 && ctx.store() != null ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                    if (ci == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:normalize-space()");
                    }
                    return BuiltInFunctions.normalizeSpace(StringValue.of(ci.stringValue()));
                }
                break;
            case "node-name":
                if (arity == 0) {
                    if (ctx.isFocusAbsent()) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:node-name()");
                    }
                    Item ci = ctx.contextItem() != null ? ctx.contextItem() : (ctx.store() != null && ctx.contextNode() >= 0 ? NodeItem.of(ctx.store(), ctx.contextNode()) : null);
                    if (ci == null) {
                        throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:node-name()");
                    }
                    if (!(ci instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
                        throw new XsltDynamicError("XPTY0004", "Context item for fn:node-name() must be a node");
                    }
                    return BuiltInFunctions.nodeName(ci);
                } else if (arity == 1 && isFn) {
                    Sequence arg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
                    return BuiltInFunctions.nodeName(arg);
                }
                break;
            case "default-collation":
                if (arity == 0) {
                    if (ctx != null && ctx.defaultCollation() != null && !ctx.defaultCollation().isBlank()) {
                        return StringValue.of(ctx.defaultCollation());
                    }
                    return StringValue.of(CollationContext.getDefaultCollation());
                }
                break;
            default:
                break;
        }

        List<Sequence> argValues = new ArrayList<>();
        for (XPathNode arg : fn.arguments()) {
            argValues.add(XPathEvaluator.eval(arg, ctx));
        }



        XPathFunction func = null;
        if (uri != null) {
            func = XPathEvaluator.FUNCTIONS.lookup(uri, fn.localName(), argValues.size());
        }
        if (func == null && (uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri)) && (fn.prefix() == null || fn.prefix().isEmpty() || "fn".equals(fn.prefix()))) {
            func = XPathEvaluator.FUNCTIONS.lookup(FunctionRegistry.FN_URI, fn.localName(), argValues.size());
        }
        if (func == null && fn.prefix() != null && !fn.prefix().isEmpty()) {
            func = XPathEvaluator.FUNCTIONS.lookup(fn.prefix(), fn.localName(), argValues.size());
        }
        if (func != null) {
            return func.call(argValues.toArray(new Sequence[0]));
        }

        // Check user stylesheet function by QName (URI + local)
        if (uri != null) {
            FunctionDefinition fDef = AstInstructionEvaluator.getFunctionByQName(uri, fn.localName(), argValues.size());
            if (fDef != null) {
                return AstInstructionEvaluator.invokeFunction(fDef, ctx.store(), ctx.contextNode(), argValues, ctx.controller());
            }
        }

        String fullFuncName = (fn.prefix() != null && !fn.prefix().isEmpty())
                ? fn.prefix() + ":" + fn.localName()
                : (uri != null && !uri.isEmpty() ? "Q{" + uri + "}" + fn.localName() : fn.localName());
        if (AstInstructionEvaluator.hasFunction(fullFuncName, argValues.size())) {
            return AstInstructionEvaluator.executeFunction(ctx.store(), ctx.contextNode(), fullFuncName, argValues);
        }
        if (AstInstructionEvaluator.hasFunction(fn.localName(), argValues.size())) {
            return AstInstructionEvaluator.executeFunction(ctx.store(), ctx.contextNode(), fn.localName(), argValues);
        }

        boolean bc = false;
        if (ctx.controller() != null && !ctx.controller().backwardsCompatibleStack().isEmpty()) {
            bc = ctx.controller().backwardsCompatibleStack().peek();
        } else {
            bc = TransformRuntime.isCurrentBackwardsCompatible();
        }
        if (bc && uri != null && !uri.isEmpty()) {
            throw new XsltDynamicError("XTDE1425", "Extension function not available in backwards-compatible mode: " + fullFuncName);
        }

        throw new XsltStaticError("XPST0017", "Unknown function: " + fullFuncName + "#" + argValues.size());
    }


    static Sequence evalRoot(FunctionCallExpr fn, DynamicContext ctx) {
        if (fn.arguments().size() > 1) {
            throw new XsltStaticError("XPST0017", "fn:root() takes at most 1 argument, but " + fn.arguments().size() + " provided");
        }
        int targetNode;
        NodeStore targetStore;
        if (fn.arguments().isEmpty()) {
            if (ctx.isFocusAbsent()) {
                throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:root()");
            }
            if (ctx.contextItem() != null) {
                if (ctx.contextItem() instanceof NodeItem ni) {
                    targetNode = ni.nodeId();
                    targetStore = ni.nodeStore();
                } else if (ctx.contextItem() instanceof StreamedNodeItem sni) {
                    return new StreamedNodeItem(sni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", "");
                } else {
                    throw new XsltDynamicError("XPTY0004", "Context item for fn:root() is not a node: " + ctx.contextItem());
                }
            } else if (ctx.contextNode() != NodeStore.NULL_NODE && ctx.store() != null) {
                targetNode = ctx.contextNode();
                targetStore = ctx.store();
            } else {
                throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:root()");
            }
        } else {
            Sequence arg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
            if (arg == null || arg.isEmpty()) {
                return Sequence.empty();
            }
            Item item = arg.head();
            if (item instanceof NodeItem ni) {
                targetNode = ni.nodeId();
                targetStore = ni.nodeStore();
            } else if (item instanceof StreamedNodeItem sni) {
                return new StreamedNodeItem(sni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", "");
            } else {
                throw new XsltDynamicError("XPTY0004", "Argument to fn:root() is not a node: " + item);
            }
        }

        return NodeItem.of(targetStore, getRootNode(targetStore, targetNode));
    }

    static int getRootNode(NodeStore store, int nodeId) {
        int curr = nodeId;
        while (true) {
            int parent = store.getParent(curr);
            if (parent == NodeStore.NULL_NODE || parent < 0 || parent == curr) {
                break;
            }
            curr = parent;
        }
        return curr;
    }

    private static String serializeToJson(Item item) {
        StringBuilder sb = new StringBuilder();
        serializeItemToJson(item, sb);
        return sb.toString();
    }

    private static void serializeItemToJson(Item item, StringBuilder sb) {
        if (item == null) {
            sb.append("null");
            return;
        }
        if (item instanceof MapItem mi) {
            sb.append("{");
            boolean first = true;
            for (Map.Entry<Item, Sequence> entry : mi.asMap().entrySet()) {
                if (!first) sb.append(",");
                first = false;
                escapeJsonString(entry.getKey().stringValue(), sb);
                sb.append(":");
                Sequence val = entry.getValue();
                if (val == null || val.isEmpty()) {
                    sb.append("null");
                } else if (val.size() == 1) {
                    serializeItemToJson(val.head(), sb);
                } else {
                    sb.append("[");
                    for (int i = 0; i < val.size(); i++) {
                        if (i > 0) sb.append(",");
                        serializeItemToJson(val.itemAt(i), sb);
                    }
                    sb.append("]");
                }
            }
            sb.append("}");
        } else if (item instanceof ArrayItem ai) {
            sb.append("[");
            for (int i = 1; i <= ai.arrayLength(); i++) {
                if (i > 1) sb.append(",");
                Sequence member = ai.get(i);
                if (member == null || member.isEmpty()) {
                    sb.append("null");
                } else if (member.size() == 1) {
                    serializeItemToJson(member.head(), sb);
                } else {
                    sb.append("[");
                    for (int j = 0; j < member.size(); j++) {
                        if (j > 0) sb.append(",");
                        serializeItemToJson(member.itemAt(j), sb);
                    }
                    sb.append("]");
                }
            }
            sb.append("]");
        } else if (item instanceof BooleanValue bv) {
            sb.append(bv.asBoolean() ? "true" : "false");
        } else if (item instanceof IntegerItem || item instanceof DoubleValue || item instanceof DecimalValue || item instanceof FloatValue) {
            sb.append(item.stringValue());
        } else {
            escapeJsonString(item.stringValue(), sb);
        }
    }

    private static void escapeJsonString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    private static Sequence evalFunctionLookup(Sequence qnameArg, Sequence arityArg, DynamicContext ctx) {
        return XPathContextFunctionEvaluator.evalFunctionLookup(qnameArg, arityArg, ctx);
    }
    private static boolean isRelativeUri(String uriStr) {
        if (uriStr == null || uriStr.isEmpty()) return true;
        try {
            java.net.URI u = new java.net.URI(uriStr);
            return !u.isAbsolute();
        } catch (Exception e) {
            return true;
        }
    }

}
