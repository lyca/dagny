package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.FunctionLookupRuntimeHelper;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.*;

import java.util.List;
import java.util.Map;

final class XPathContextFunctionEvaluator {

    private XPathContextFunctionEvaluator() {}

    static boolean isContextDependentFunction(String uri, String local, int arity) {
        return FunctionLookupRuntimeHelper.isContextDependentFunction(uri, local, arity);
    }

    static Item getContextItemOrNode(DynamicContext ctx) {
        if (ctx.contextItem() != null) return ctx.contextItem();
        if (ctx.contextNode() >= 0 && ctx.store() != null) return NodeItem.of(ctx.store(), ctx.contextNode());
        return null;
    }

    static Sequence evalNameLocalNameOrNamespaceUri(String name, DynamicContext ctx) {
        Item ci = ctx.contextItem();
        if (ci != null) {
            if (ci instanceof XdmNode xn) {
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
    }

    static Sequence evalContextDependentFunction(String uri, String local, int arity, List<Sequence> args, DynamicContext effCtx) {
        if (effCtx == null || effCtx.isFocusAbsent()) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for " + local + "()");
        }
        switch (local) {
            case "name":
            case "local-name":
            case "namespace-uri":
                return evalNameLocalNameOrNamespaceUri(local, effCtx);
            case "node-name": {
                Item ci = getContextItemOrNode(effCtx);
                if (ci == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:node-name()");
                }
                if (!(ci instanceof XdmNode)) {
                    throw new XsltDynamicError("XPTY0004", "Context item for fn:node-name() must be a node");
                }
                return BuiltInFunctions.nodeName(ci);
            }
            case "string": {
                if (effCtx.contextItem() != null) {
                    return StringValue.of(effCtx.contextItem().stringValue());
                }
                if (effCtx.contextNode() < 0 || effCtx.store() == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:string()");
                }
                return StringValue.of(effCtx.store().getRawValue(effCtx.contextNode()).toString());
            }
            case "data": {
                if (effCtx.contextItem() != null) {
                    return XdmCoercion.atomize(effCtx.contextItem());
                }
                if (effCtx.contextNode() < 0 || effCtx.store() == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:data()");
                }
                return XdmCoercion.atomize(NodeItem.of(effCtx.store(), effCtx.contextNode()));
            }
            case "number": {
                if (effCtx.contextItem() == null && (effCtx.contextNode() < 0 || effCtx.store() == null)) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:number()");
                }
                Sequence target = effCtx.contextItem() != null
                        ? Sequence.of(effCtx.contextItem())
                        : Sequence.of(NodeItem.of(effCtx.store(), effCtx.contextNode()));
                return BuiltInFunctions.number(target);
            }
            case "string-length": {
                Item ci = getContextItemOrNode(effCtx);
                if (ci == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:string-length()");
                }
                String s = ci.stringValue();
                return IntegerValue.of(s.codePointCount(0, s.length()));
            }
            case "normalize-space": {
                Item ci = getContextItemOrNode(effCtx);
                if (ci == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:normalize-space()");
                }
                return BuiltInFunctions.normalizeSpace(StringValue.of(ci.stringValue()));
            }
            case "root":
                return XPathFunctionEvaluator.evalRoot(new FunctionCallExpr(null, "root", List.of()), effCtx);
            case "path":
                return XPathNodePathEvaluator.evalPathFunction(new FunctionCallExpr(null, "path", List.of()), effCtx);
            case "base-uri": {
                Item ci = getContextItemOrNode(effCtx);
                if (ci == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:base-uri()");
                }
                if (!(ci instanceof XdmNode)) {
                    throw new XsltDynamicError("XPTY0004", "Context item for fn:base-uri() is not a node");
                }
                return BuiltInFunctions.baseUri(Sequence.of(ci));
            }
            case "document-uri": {
                Item ci = getContextItemOrNode(effCtx);
                if (ci == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:document-uri()");
                }
                if (!(ci instanceof XdmNode)) {
                    throw new XsltDynamicError("XPTY0004", "Context item for fn:document-uri() is not a node");
                }
                return BuiltInFunctions.documentUri(Sequence.of(ci));
            }
            case "nilled": {
                int node = effCtx.contextNode();
                NodeStore store = effCtx.store();
                if (effCtx.contextItem() instanceof NodeItem ni) {
                    store = ni.nodeStore();
                    node = ni.nodeId();
                } else if (effCtx.contextItem() != null) {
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
            }
            case "has-children": {
                Item ci = getContextItemOrNode(effCtx);
                if (ci == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:has-children()");
                }
                if (!(ci instanceof NodeItem || ci instanceof StreamedNodeItem)) {
                    throw new XsltDynamicError("XPTY0004", "Context item for fn:has-children() is not a node");
                }
                return BuiltInFunctions.hasChildren(ci);
            }
            case "generate-id": {
                Item ci = getContextItemOrNode(effCtx);
                if (ci == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:generate-id()");
                }
                if (!(ci instanceof NodeItem || ci instanceof StreamedNodeItem)) {
                    throw new XsltDynamicError("XPTY0004", "Context item for fn:generate-id() is not a node");
                }
                return BuiltInFunctions.generateId(ci);
            }
            case "position": {
                if (effCtx.isExplicitPosition() || effCtx.position() > 1 || effCtx.size() > 1) {
                    return IntegerValue.of(effCtx.position());
                }
                int curPos = TransformRuntime.currentPosition();
                if (curPos > 0) return IntegerValue.of(curPos);
                if (effCtx.contextNode() < 0 && effCtx.contextItem() == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:position()");
                }
                return IntegerValue.of(curPos > 0 ? curPos : effCtx.position());
            }
            case "last": {
                if (effCtx.isExplicitPosition() || effCtx.size() > 1) {
                    return IntegerValue.of(effCtx.size());
                }
                int curSize = TransformRuntime.currentSize();
                if (curSize > 0) return IntegerValue.of(curSize);
                if (effCtx.contextNode() < 0 && effCtx.contextItem() == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:last()");
                }
                return IntegerValue.of(curSize > 0 ? curSize : effCtx.size());
            }
            case "copy-of": {
                if (effCtx.contextItem() != null) {
                    return BuiltInFunctions.copyOf(effCtx.contextItem());
                }
                if (effCtx.contextNode() < 0 || effCtx.store() == null) {
                    if (effCtx.controller() != null && effCtx.controller().hasStreamContext() && effCtx.controller().currentStreamedNode() != null) {
                        return BuiltInFunctions.copyOf(effCtx.controller().currentStreamedNode());
                    }
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:copy-of()");
                }
                return BuiltInFunctions.copyOf(NodeItem.of(effCtx.store(), effCtx.contextNode()));
            }
            case "snapshot": {
                if (effCtx.contextItem() != null) {
                    return BuiltInFunctions.snapshot(effCtx.contextItem());
                }
                if (effCtx.contextNode() < 0 || effCtx.store() == null) {
                    if (effCtx.controller() != null && effCtx.controller().hasStreamContext() && effCtx.controller().currentStreamedNode() != null) {
                        return BuiltInFunctions.snapshot(effCtx.controller().currentStreamedNode());
                    }
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:snapshot()");
                }
                return BuiltInFunctions.snapshot(NodeItem.of(effCtx.store(), effCtx.contextNode()));
            }
            case "lang": {
                int currNode = effCtx.contextNode();
                NodeStore currStore = effCtx.store();
                if (effCtx.contextItem() != null) {
                    if (effCtx.contextItem() instanceof NodeItem ni) {
                        currNode = ni.nodeId();
                        currStore = ni.nodeStore();
                    } else {
                        throw new XsltDynamicError("XPTY0004", "Context item for fn:lang() is not a node");
                    }
                } else if (currNode < 0 || currStore == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:lang()");
                }
                Sequence testArg = (args != null && !args.isEmpty()) ? args.get(0) : Sequence.empty();
                return BuiltInFunctions.langNode(testArg, currStore, currNode);
            }
            case "id": {
                NodeStore idStore = effCtx.store();
                int idNode = effCtx.contextNode();
                if (effCtx.contextItem() != null) {
                    if (effCtx.contextItem() instanceof NodeItem ni) {
                        idStore = ni.nodeStore();
                        idNode = ni.nodeId();
                    } else {
                        throw new XsltDynamicError("XPTY0004", "Context item for id() is not a node");
                    }
                } else if (idNode < 0 || idStore == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for id()");
                }
                Sequence idRefs = (args != null && !args.isEmpty()) ? args.get(0) : Sequence.empty();
                return TransformRuntime.lookupId(idStore, idNode, idRefs, null);
            }
            case "idref": {
                NodeStore idrefStore = effCtx.store();
                int idrefNode = effCtx.contextNode();
                if (effCtx.contextItem() != null) {
                    if (effCtx.contextItem() instanceof NodeItem ni) {
                        idrefStore = ni.nodeStore();
                        idrefNode = ni.nodeId();
                    } else {
                        throw new XsltDynamicError("XPTY0004", "Context item for idref() is not a node");
                    }
                } else if (idrefNode < 0 || idrefStore == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for idref()");
                }
                Sequence idRefs = (args != null && !args.isEmpty()) ? args.get(0) : Sequence.empty();
                return TransformRuntime.lookupIdref(idrefStore, idrefNode, idRefs, null);
            }
            case "element-with-id": {
                NodeStore elemIdStore = effCtx.store();
                int elemIdNode = effCtx.contextNode();
                if (effCtx.contextItem() != null) {
                    if (effCtx.contextItem() instanceof NodeItem ni) {
                        elemIdStore = ni.nodeStore();
                        elemIdNode = ni.nodeId();
                    } else {
                        throw new XsltDynamicError("XPTY0004", "Context item for element-with-id() is not a node");
                    }
                } else if (elemIdNode < 0 || elemIdStore == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for element-with-id()");
                }
                Sequence idRefs = (args != null && !args.isEmpty()) ? args.get(0) : Sequence.empty();
                return TransformRuntime.lookupElementWithId(elemIdStore, elemIdNode, idRefs, null);
            }
            case "key": {
                if (effCtx.isDynamicEvaluation()) {
                    throw new XsltDynamicError("XTDE3160", "2-argument key() is not allowed in dynamic XPath evaluation");
                }
                NodeStore keyStore = effCtx.store();
                int keyNode = effCtx.contextNode();
                if (effCtx.contextItem() != null) {
                    if (effCtx.contextItem() instanceof NodeItem ni) {
                        keyStore = ni.nodeStore();
                        keyNode = ni.nodeId();
                    } else {
                        throw new XsltDynamicError("XTDE1270", "Context item for key() is not a node");
                    }
                } else if (keyNode < 0 || keyStore == null) {
                    throw new XsltDynamicError("XTDE1270", "Context item is absent for key()");
                }
                Sequence keyName = (args != null && !args.isEmpty()) ? args.get(0) : Sequence.empty();
                Sequence keyValue = (args != null && args.size() > 1) ? args.get(1) : Sequence.empty();
                return TransformRuntime.lookupKey(keyStore, keyNode, keyName, keyValue, null);
            }
            case "accumulator-before":
            case "accumulator-after": {
                if (effCtx.isDynamicEvaluation()) {
                    throw new XsltDynamicError("XTDE3160", "fn:" + local + "() is not allowed in dynamic XPath evaluation");
                }
                boolean isAfter = "accumulator-after".equals(local);
                Sequence arg0 = (args != null && !args.isEmpty()) ? args.get(0) : null;
                if (arg0 == null || arg0.isEmpty()) {
                    throw new XsltDynamicError("XTDE3340", "Accumulator name cannot be empty sequence");
                }
                String accName = arg0.head().stringValue();
                if (effCtx.contextItem() instanceof StreamedNodeItem || (effCtx.controller() != null && effCtx.controller().hasStreamContext())) {
                    return effCtx.controller() != null && effCtx.controller().hasStreamContext()
                            ? effCtx.controller().streamContext().getAccumulatorValue(accName, isAfter)
                            : Sequence.empty();
                }
                NodeStore currStore = effCtx.store();
                int currNode = effCtx.contextNode();
                if (effCtx.contextItem() != null) {
                    if (effCtx.contextItem() instanceof NodeItem ni) {
                        currStore = ni.nodeStore();
                        currNode = ni.nodeId();
                    } else {
                        throw new XsltDynamicError("XTTE3360", "Context item is not a node for " + local + "()");
                    }
                } else if (currNode < 0 || currStore == null) {
                    throw new XsltDynamicError("XTTE3360", "Context item is not a node for " + local + "()");
                }
                if (isAfter && effCtx.contextNode() >= 0 && effCtx.currentNode() >= 0 && effCtx.contextNode() != effCtx.currentNode()) {
                    throw new XsltDynamicError("XTDE3350", "accumulator-after cannot be called dynamically on parent/ancestor node: " + accName);
                }
                return TransformRuntime.getAccumulatorValue(currStore, currNode, accName, isAfter);
            }
            default:
                throw new XsltDynamicError("XPST0017", "Unknown context-dependent function: " + local + "#" + arity);
        }
    }

    static FunctionItem evalNamedFunctionRef(NamedFunctionRefExpr namedRef, DynamicContext ctx) {
        FunctionLookupRuntimeHelper.FocusSnapshot focus = ctx != null
                ? ctx.toFocusSnapshot()
                : FunctionLookupRuntimeHelper.FocusSnapshot.capture(null, null, NodeStore.NULL_NODE);
        Map<String, String> resolvedNs = XPathFunctionEvaluator.resolveInScopeNamespaces(namedRef.inScopeNamespaces(), ctx);
        return FunctionLookupRuntimeHelper.resolveNamedRef(focus, namedRef.functionName(), namedRef.arity(), resolvedNs);
    }

    static Sequence evalFunctionLookup(Sequence qnameArg, Sequence arityArg, DynamicContext ctx) {
        FunctionLookupRuntimeHelper.FocusSnapshot focus = ctx != null ? ctx.toFocusSnapshot() : null;
        return FunctionLookupRuntimeHelper.lookup(focus, qnameArg, arityArg,
                XPathFunctionEvaluator.resolveInScopeNamespaces(null, ctx));
    }
}
