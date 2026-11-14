package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.fn.XPathFunction;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class XPathContextFunctionEvaluator {

    private XPathContextFunctionEvaluator() {}

    static boolean isContextDependentFunction(String uri, String local, int arity) {
        boolean isFn = uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri);
        boolean isFnOrXsl = isFn || "http://www.w3.org/1999/XSL/Transform".equals(uri);
        if (arity == 0) {
            if (isFn) {
                return switch (local) {
                    case "name", "local-name", "namespace-uri", "node-name",
                         "string", "data", "number", "string-length", "normalize-space",
                         "root", "path", "base-uri", "document-uri", "nilled",
                         "has-children", "generate-id", "position", "last" -> true;
                    default -> false;
                };
            }
            if (isFnOrXsl) {
                return switch (local) {
                    case "copy-of", "snapshot" -> true;
                    default -> false;
                };
            }
        } else if (arity == 1) {
            if (isFn || isFnOrXsl) {
                return switch (local) {
                    case "lang", "id", "idref", "element-with-id",
                         "accumulator-before", "accumulator-after" -> true;
                    default -> false;
                };
            }
        } else if (arity == 2) {
            if (isFnOrXsl && "key".equals(local)) {
                return true;
            }
        }
        return false;
    }

    static Item getContextItemOrNode(DynamicContext ctx) {
        if (ctx.contextItem() != null) return ctx.contextItem();
        if (ctx.contextNode() >= 0 && ctx.store() != null) return NodeItem.of(ctx.store(), ctx.contextNode());
        return null;
    }

    static Sequence evalNameLocalNameOrNamespaceUri(String name, DynamicContext ctx) {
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
                if (!(ci instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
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
                String s = ci.stringValue(); return IntegerValue.of(s.codePointCount(0, s.length()));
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
                if (!(ci instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
                    throw new XsltDynamicError("XPTY0004", "Context item for fn:base-uri() is not a node");
                }
                return BuiltInFunctions.baseUri(Sequence.of(ci));
            }
            case "document-uri": {
                Item ci = getContextItemOrNode(effCtx);
                if (ci == null) {
                    throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:document-uri()");
                }
                if (!(ci instanceof de.lyca.dagny.runtime.xdm.XdmNode)) {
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
                Sequence keyName = (args != null && args.size() > 0) ? args.get(0) : Sequence.empty();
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
                    return effCtx.controller() != null && effCtx.controller().hasStreamContext() ?
                            effCtx.controller().streamContext().getAccumulatorValue(accName, isAfter) : Sequence.empty();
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
        String name = namedRef.functionName();
        int arity = namedRef.arity();
        String prefix = null;
        String local = name;
        String uri = null;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                uri = name.substring(2, close);
                local = name.substring(close + 1);
            }
        } else {
            int colon = name.indexOf(':');
            if (colon > 0) {
                prefix = name.substring(0, colon);
                local = name.substring(colon + 1);
                if (namedRef.inScopeNamespaces() != null) {
                    uri = namedRef.inScopeNamespaces().get(prefix);
                }
                if (uri == null && ctx != null && ctx.inScopeNamespaces() != null) {
                    uri = ctx.inScopeNamespaces().get(prefix);
                }
                if (uri == null) {
                    de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = AstInstructionEvaluator.getCurrentStylesheet();
                    if (sheet != null && sheet.namespaces() != null) {
                        uri = sheet.namespaces().get(prefix);
                    }
                }
            }
        }
        if (uri == null) {
            if ("xsl".equals(prefix)) uri = "http://www.w3.org/1999/XSL/Transform";
            else if ("fn".equals(prefix) || "xpath".equals(prefix)) uri = FunctionRegistry.FN_URI;
            else if ("math".equals(prefix)) uri = FunctionRegistry.MATH_URI;
            else if ("map".equals(prefix)) uri = FunctionRegistry.MAP_URI;
            else if ("array".equals(prefix)) uri = FunctionRegistry.ARRAY_URI;
            else if ("xs".equals(prefix)) uri = FunctionRegistry.XS_URI;
        }
        final String fPrefix = prefix != null && !prefix.isEmpty() ? prefix : (uri != null && !uri.isEmpty() ? "" : "fn");
        final String fLocal = local;
        final String fUri = uri;

        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "current".equals(local) && arity == 0) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    throw new XsltDynamicError("XTDE1360", "A dynamic call on current() is not permitted");
                }

                @Override
                public int arity() {
                    return 0;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "current");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "current-group".equals(local) && arity == 0) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    throw new XsltDynamicError("XTDE1061", "A dynamic call on current-group() is not permitted");
                }

                @Override
                public int arity() {
                    return 0;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "current-group");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "current-grouping-key".equals(local) && arity == 0) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    throw new XsltDynamicError("XTDE1071", "A dynamic call on current-grouping-key() is not permitted");
                }

                @Override
                public int arity() {
                    return 0;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "current-grouping-key");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "current-output-uri".equals(local) && arity == 0) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return Sequence.empty();
                }

                @Override
                public int arity() {
                    return 0;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "current-output-uri");
                }
            };
        }

        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "regex-group".equals(local) && arity == 1) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return StringValue.EMPTY;
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "regex-group");
                }
            };
        }

        if (isContextDependentFunction(uri, local, arity)) {
            final String finalUri = (uri != null && !uri.isEmpty()) ? uri : FunctionRegistry.FN_URI;
            final String finalPrefix = fPrefix;
            final String finalLocal = fLocal;
            final int finalArity = arity;
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return invoke(args, null);
                }

                @Override
                public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                    DynamicContext effCtx = (callContext instanceof DynamicContext dc) ? dc : ctx.withoutFocus();
                    return evalContextDependentFunction(finalUri, finalLocal, finalArity, args, effCtx);
                }

                @Override
                public int arity() {
                    return finalArity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of(finalPrefix, finalUri, finalLocal);
                }
            };
        }

        boolean isFnRef = FunctionRegistry.FN_URI.equals(uri)
                || ((uri == null || uri.isEmpty()) && (prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)));
        if (isFnRef && "system-property".equals(local) && arity == 1) {
            final Map<String, String> resolvedNs = XPathFunctionEvaluator.resolveInScopeNamespaces(namedRef.inScopeNamespaces(), ctx);
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return BuiltInFunctions.systemProperty(args != null && !args.isEmpty() ? args.get(0) : Sequence.empty(), resolvedNs);
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "system-property");
                }
            };
        }
        if (isFnRef && "function-available".equals(local) && (arity == 1 || arity == 2)) {
            final Map<String, String> resolvedNs = XPathFunctionEvaluator.resolveInScopeNamespaces(namedRef.inScopeNamespaces(), ctx);
            final int finalArity = arity;
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return invoke(args, null);
                }

                @Override
                public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                    DynamicContext effCtx = (callContext instanceof DynamicContext dc) ? dc : ctx;
                    if (effCtx != null && effCtx.isDynamicEvaluation()) {
                        throw new XsltDynamicError("XTDE3160", "fn:function-available() is not allowed in dynamic XPath evaluation");
                    }
                    Sequence nameArg = args != null && !args.isEmpty() ? args.get(0) : Sequence.empty();
                    Sequence arityArg = finalArity == 2 && args != null && args.size() >= 2 ? args.get(1) : null;
                    return BuiltInFunctions.functionAvailable(nameArg, arityArg, resolvedNs);
                }

                @Override
                public int arity() {
                    return finalArity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "function-available");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)) && "base-uri".equals(local) && arity == 1) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return BuiltInFunctions.baseUri(args != null && !args.isEmpty() ? args.get(0) : Sequence.empty());
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "base-uri");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)) && "static-base-uri".equals(local) && arity == 0) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return XPathFunctionEvaluator.evalFunction(new FunctionCallExpr(fPrefix, fLocal, List.of()), ctx);
                }

                @Override
                public int arity() {
                    return 0;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "static-base-uri");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)) && "node-name".equals(local) && arity == 1) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return BuiltInFunctions.nodeName(args != null && !args.isEmpty() ? args.get(0) : Sequence.empty());
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "node-name");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)) && "document-uri".equals(local) && arity == 1) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return BuiltInFunctions.documentUri(args != null && !args.isEmpty() ? args.get(0) : Sequence.empty());
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "document-uri");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix)) && "nilled".equals(local) && arity == 1) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return BuiltInFunctions.nilled(args != null && !args.isEmpty() ? args.get(0) : Sequence.empty());
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "nilled");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "root".equals(local) && arity == 1) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    Sequence arg = (args != null && !args.isEmpty()) ? args.get(0) : Sequence.empty();
                    if (arg == null || arg.isEmpty()) return Sequence.empty();
                    Item item = arg.head();
                    if (item instanceof NodeItem ni) {
                        return NodeItem.of(ni.nodeStore(), XPathFunctionEvaluator.getRootNode(ni.nodeStore(), ni.nodeId()));
                    } else if (item instanceof StreamedNodeItem sni) {
                        return new StreamedNodeItem(sni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", "");
                    }
                    throw new XsltDynamicError("XPTY0004", "Argument to fn:root() is not a node: " + item);
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "root");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "path".equals(local) && arity == 1) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    Sequence arg = (args != null && !args.isEmpty()) ? args.get(0) : Sequence.empty();
                    if (arg == null || arg.isEmpty()) return Sequence.empty();
                    Item item = arg.head();
                    if (!(item instanceof NodeItem ni)) {
                        throw new XsltDynamicError("XPTY0004", "Argument to fn:path() is not a node: " + item);
                    }
                    return XPathNodePathEvaluator.evalPathForNode(ni.nodeStore(), ni.nodeId());
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "path");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "unparsed-text".equals(local) && (arity == 1 || arity == 2)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) return Sequence.empty();
                    Sequence hrefSeq = args.get(0);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    String enc = null;
                    if (args.size() > 1 && args.get(1) != null && !args.get(1).isEmpty()) {
                        enc = args.get(1).head().stringValue();
                    }
                    return TransformRuntime.unparsedText(href, enc);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "unparsed-text");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "unparsed-text-lines".equals(local) && (arity == 1 || arity == 2)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) return Sequence.empty();
                    Sequence hrefSeq = args.get(0);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    String enc = null;
                    if (args.size() > 1 && args.get(1) != null && !args.get(1).isEmpty()) {
                        enc = args.get(1).head().stringValue();
                    }
                    return TransformRuntime.unparsedTextLines(href, enc);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "unparsed-text-lines");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "unparsed-text-available".equals(local) && (arity == 1 || arity == 2)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) return BooleanValue.FALSE;
                    Sequence hrefSeq = args.get(0);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return BooleanValue.FALSE;
                    String href = hrefSeq.head().stringValue();
                    String enc = null;
                    if (args.size() > 1 && args.get(1) != null && !args.get(1).isEmpty()) {
                        enc = args.get(1).head().stringValue();
                    }
                    return TransformRuntime.unparsedTextAvailable(href, enc);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "unparsed-text-available");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "json-doc".equals(local) && (arity == 1 || arity == 2)) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) return Sequence.empty();
                    Sequence hrefSeq = args.get(0);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                    String href = hrefSeq.head().stringValue();
                    Sequence options = args.size() > 1 ? args.get(1) : Sequence.empty();
                    Sequence textSeq = TransformRuntime.unparsedText(href, null);
                    if (textSeq.isEmpty()) return Sequence.empty();
                    return BuiltInFunctions.parseJson(textSeq, options);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "json-doc");
                }
            };
        }
        if ((prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && "stream-available".equals(local) && arity == 1) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    if (args == null || args.isEmpty()) return BooleanValue.FALSE;
                    Sequence hrefSeq = args.get(0);
                    if (hrefSeq == null || hrefSeq.isEmpty()) return BooleanValue.FALSE;
                    String href = hrefSeq.head().stringValue();
                    return TransformRuntime.unparsedTextAvailable(href, null);
                }

                @Override
                public int arity() {
                    return 1;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "stream-available");
                }
            };
        }
        if ("concat".equals(local) && (prefix == null || prefix.isEmpty() || "fn".equals(prefix)) && arity >= 2) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return BuiltInFunctions.concat(args != null ? args.toArray(Sequence[]::new) : new Sequence[0]);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of("fn", FunctionRegistry.FN_URI, "concat");
                }
            };
        }
        XPathFunction builtin = uri != null ? XPathEvaluator.FUNCTIONS.lookup(uri, local, arity) : null;
        if (builtin == null) {
            builtin = XPathEvaluator.FUNCTIONS.lookup(prefix, local, arity);
        }
        if (builtin == null && (prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix))) {
            builtin = XPathEvaluator.FUNCTIONS.lookup(FunctionRegistry.FN_URI, local, arity);
        }
        if (builtin != null) {
            final XPathFunction finalBuiltin = builtin;
            String bUri = "http://www.w3.org/2005/xpath-functions";
            if ("math".equals(prefix)) bUri = "http://www.w3.org/2005/xpath-functions/math";
            else if ("map".equals(prefix)) bUri = "http://www.w3.org/2005/xpath-functions/map";
            else if ("array".equals(prefix)) bUri = "http://www.w3.org/2005/xpath-functions/array";
            else if ("xs".equals(prefix)) bUri = "http://www.w3.org/2001/XMLSchema";
            final String finalUri = bUri;

            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return invoke(args, null);
                }

                @Override
                public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                    if (args != null && args.size() != arity) {
                        throw new XsltDynamicError("XPTY0004", "Expected " + arity + " arguments, got " + args.size());
                    }
                    Sequence[] argArray = args != null ? args.toArray(Sequence[]::new) : new Sequence[0];
                    return finalBuiltin.call(argArray);
                }

                @Override
                public int arity() {
                    return arity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of(fPrefix, finalUri, fLocal);
                }
            };
        }

        FunctionDefinition fDef = null;
        if (uri != null) {
            fDef = AstInstructionEvaluator.getFunctionByQName(uri, local, arity);
        }
        if (fDef == null && AstInstructionEvaluator.hasFunction(name, arity)) {
            fDef = AstInstructionEvaluator.getFunction(name, arity);
        }
        if (fDef == null && (uri == null || uri.isEmpty()) && (prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "math".equals(prefix) || "map".equals(prefix) || "array".equals(prefix) || "xs".equals(prefix))) {
            throw new XsltStaticError("XPST0017", "Unknown function: " + name + "#" + arity);
        }
        if (fDef == null) {
            throw new XsltStaticError("XPST0017", "Unknown function: " + name + "#" + arity);
        }

        final FunctionDefinition finalFDef = fDef;
        return new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                return invoke(args, null);
            }

            @Override
            public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                DynamicContext effCtx = ((callContext instanceof DynamicContext dc) ? dc : ctx).withoutFocus();
                return AstInstructionEvaluator.executeFunction(effCtx.store(), effCtx.contextNode(), finalFDef.name(), args);
            }

            @Override
            public int arity() {
                return arity;
            }

            @Override
            public QNameValue functionName() {
                String ns = finalFDef.namespaceUri() != null ? finalFDef.namespaceUri() : (fUri != null ? fUri : "");
                return QNameValue.of(fPrefix, ns, fLocal);
            }

            @Override
            public List<SequenceType> parameterTypes() {
                if (finalFDef != null && finalFDef.params() != null) {
                    List<SequenceType> types = new ArrayList<>();
                    for (ParamInstruction p : finalFDef.params()) {
                        types.add(p.asType() != null ? p.asType() : SequenceType.ANY);
                    }
                    return types;
                }
                return null;
            }

            @Override
            public SequenceType returnType() {
                return finalFDef != null && finalFDef.asSequenceType() != null ? finalFDef.asSequenceType() : SequenceType.ANY;
            }
        };
    }

    static Sequence evalFunctionLookup(Sequence qnameArg, Sequence arityArg, DynamicContext ctx) {
        if (qnameArg == null || qnameArg.isEmpty() || arityArg == null || arityArg.isEmpty()) {
            return Sequence.empty();
        }
        String prefix = "";
        String uri = "";
        String local = "";
        if (qnameArg.head() instanceof QNameValue qnv) {
            prefix = qnv.prefix();
            uri = qnv.namespaceUri();
            local = qnv.localName();
        } else {
            String s = qnameArg.head().stringValue().trim();
            if (s.startsWith("Q{") && s.contains("}")) {
                int c = s.indexOf('}');
                uri = s.substring(2, c);
                local = s.substring(c + 1);
            } else if (s.contains(":")) {
                int c = s.indexOf(':');
                prefix = s.substring(0, c);
                local = s.substring(c + 1);
                uri = switch (prefix) {
                    case "fn" -> FunctionRegistry.FN_URI;
                    case "xs" -> FunctionRegistry.XS_URI;
                    case "math" -> FunctionRegistry.MATH_URI;
                    case "map" -> FunctionRegistry.MAP_URI;
                    case "array" -> FunctionRegistry.ARRAY_URI;
                    case "xsl" -> "http://www.w3.org/1999/XSL/Transform";
                    default -> "";
                };
            } else {
                local = s;
                uri = FunctionRegistry.FN_URI;
            }
        }
        if (uri.isEmpty() && prefix != null && !prefix.isEmpty()) {
            uri = switch (prefix) {
                case "fn" -> FunctionRegistry.FN_URI;
                case "xs" -> FunctionRegistry.XS_URI;
                case "math" -> FunctionRegistry.MATH_URI;
                case "map" -> FunctionRegistry.MAP_URI;
                case "array" -> FunctionRegistry.ARRAY_URI;
                case "xsl" -> "http://www.w3.org/1999/XSL/Transform";
                default -> "";
            };
        }
        int arity = (int) BuiltInFunctions.toDouble(arityArg);
        if (arity < 0) {
            return Sequence.empty();
        }
        if ("http://www.w3.org/1999/XSL/Transform".equals(uri) && "original".equals(local)) {
            return Sequence.empty();
        }
        if (ctx.isDynamicEvaluation() && "document".equals(local) &&
                (uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri))) {
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    throw new XsltDynamicError("XTDE3160", "Dynamic call to fn:document() not allowed in xsl:evaluate");
                }
                @Override
                public int arity() { return 1; }
            };
        }

        if (isContextDependentFunction(uri, local, arity)) {
            final DynamicContext lookupCtx = ctx;
            final String finalUri = !uri.isEmpty() ? uri : FunctionRegistry.FN_URI;
            final String finalPrefix = (prefix != null && !prefix.isEmpty()) ? prefix : "fn";
            final String finalLocal = local;
            final int finalArity = arity;
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return invoke(args, null);
                }

                @Override
                public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                    return evalContextDependentFunction(finalUri, finalLocal, finalArity, args, lookupCtx);
                }

                @Override
                public int arity() {
                    return finalArity;
                }

                @Override
                public QNameValue functionName() {
                    return QNameValue.of(finalPrefix, finalUri, finalLocal);
                }
            };
        }

        // 1. Check built-in functions
        if (uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri)) {
            if ("system-property".equals(local) && arity == 1) {
                final Map<String, String> resolvedNs = XPathFunctionEvaluator.resolveInScopeNamespaces(null, ctx);
                return new FunctionItem() {
                    @Override
                    public Sequence invoke(List<Sequence> args) {
                        return BuiltInFunctions.systemProperty(args != null && !args.isEmpty() ? args.get(0) : Sequence.empty(), resolvedNs);
                    }
                    @Override
                    public int arity() { return 1; }
                    @Override
                    public QNameValue functionName() {
                        return QNameValue.of("fn", FunctionRegistry.FN_URI, "system-property");
                    }
                };
            }
            if ("function-available".equals(local) && (arity == 1 || arity == 2)) {
                final Map<String, String> resolvedNs = XPathFunctionEvaluator.resolveInScopeNamespaces(null, ctx);
                final int finalArity = arity;
                return new FunctionItem() {
                    @Override
                    public Sequence invoke(List<Sequence> args) {
                        return invoke(args, null);
                    }
                    @Override
                    public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                        DynamicContext effCtx = (callContext instanceof DynamicContext dc) ? dc : ctx;
                        if (effCtx != null && effCtx.isDynamicEvaluation()) {
                            throw new XsltDynamicError("XTDE3160", "fn:function-available() is not allowed in dynamic XPath evaluation");
                        }
                        Sequence nameArg = args != null && !args.isEmpty() ? args.get(0) : Sequence.empty();
                        Sequence arityArg = finalArity == 2 && args != null && args.size() >= 2 ? args.get(1) : null;
                        return BuiltInFunctions.functionAvailable(nameArg, arityArg, resolvedNs);
                    }
                    @Override
                    public int arity() { return finalArity; }
                    @Override
                    public QNameValue functionName() {
                        return QNameValue.of("fn", FunctionRegistry.FN_URI, "function-available");
                    }
                };
            }
            if ("concat".equals(local) && arity >= 2) {
                final int finalArity = arity;
                return new FunctionItem() {
                    @Override
                    public Sequence invoke(List<Sequence> args) {
                        return BuiltInFunctions.concat(args != null ? args.toArray(Sequence[]::new) : new Sequence[0]);
                    }
                    @Override
                    public int arity() { return finalArity; }
                    @Override
                    public QNameValue functionName() {
                        return QNameValue.of("fn", FunctionRegistry.FN_URI, "concat");
                    }
                };
            }
            if ("unparsed-text".equals(local) && (arity == 1 || arity == 2)) {
                final int finalArity = arity;
                return new FunctionItem() {
                    @Override
                    public Sequence invoke(List<Sequence> args) {
                        if (args == null || args.isEmpty()) return Sequence.empty();
                        Sequence hrefSeq = args.get(0);
                        if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                        String href = hrefSeq.head().stringValue();
                        String enc = null;
                        if (args.size() > 1 && args.get(1) != null && !args.get(1).isEmpty()) {
                            enc = args.get(1).head().stringValue();
                        }
                        return TransformRuntime.unparsedText(href, enc);
                    }
                    @Override
                    public int arity() { return finalArity; }
                    @Override
                    public QNameValue functionName() {
                        return QNameValue.of("fn", FunctionRegistry.FN_URI, "unparsed-text");
                    }
                };
            }
            if ("unparsed-text-lines".equals(local) && (arity == 1 || arity == 2)) {
                final int finalArity = arity;
                return new FunctionItem() {
                    @Override
                    public Sequence invoke(List<Sequence> args) {
                        if (args == null || args.isEmpty()) return Sequence.empty();
                        Sequence hrefSeq = args.get(0);
                        if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                        String href = hrefSeq.head().stringValue();
                        String enc = null;
                        if (args.size() > 1 && args.get(1) != null && !args.get(1).isEmpty()) {
                            enc = args.get(1).head().stringValue();
                        }
                        return TransformRuntime.unparsedTextLines(href, enc);
                    }
                    @Override
                    public int arity() { return finalArity; }
                    @Override
                    public QNameValue functionName() {
                        return QNameValue.of("fn", FunctionRegistry.FN_URI, "unparsed-text-lines");
                    }
                };
            }
            if ("unparsed-text-available".equals(local) && (arity == 1 || arity == 2)) {
                final int finalArity = arity;
                return new FunctionItem() {
                    @Override
                    public Sequence invoke(List<Sequence> args) {
                        if (args == null || args.isEmpty()) return BooleanValue.FALSE;
                        Sequence hrefSeq = args.get(0);
                        if (hrefSeq == null || hrefSeq.isEmpty()) return BooleanValue.FALSE;
                        String href = hrefSeq.head().stringValue();
                        String enc = null;
                        if (args.size() > 1 && args.get(1) != null && !args.get(1).isEmpty()) {
                            enc = args.get(1).head().stringValue();
                        }
                        return TransformRuntime.unparsedTextAvailable(href, enc);
                    }
                    @Override
                    public int arity() { return finalArity; }
                    @Override
                    public QNameValue functionName() {
                        return QNameValue.of("fn", FunctionRegistry.FN_URI, "unparsed-text-available");
                    }
                };
            }
            if ("json-doc".equals(local) && (arity == 1 || arity == 2)) {
                final int finalArity = arity;
                return new FunctionItem() {
                    @Override
                    public Sequence invoke(List<Sequence> args) {
                        if (args == null || args.isEmpty()) return Sequence.empty();
                        Sequence hrefSeq = args.get(0);
                        if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
                        String href = hrefSeq.head().stringValue();
                        Sequence options = args.size() > 1 ? args.get(1) : Sequence.empty();
                        Sequence textSeq = TransformRuntime.unparsedText(href, null);
                        if (textSeq.isEmpty()) return Sequence.empty();
                        return BuiltInFunctions.parseJson(textSeq, options);
                    }
                    @Override
                    public int arity() { return finalArity; }
                    @Override
                    public QNameValue functionName() {
                        return QNameValue.of("fn", FunctionRegistry.FN_URI, "json-doc");
                    }
                };
            }
            if ("stream-available".equals(local) && arity == 1) {
                return new FunctionItem() {
                    @Override
                    public Sequence invoke(List<Sequence> args) {
                        if (args == null || args.isEmpty()) return BooleanValue.FALSE;
                        Sequence hrefSeq = args.get(0);
                        if (hrefSeq == null || hrefSeq.isEmpty()) return BooleanValue.FALSE;
                        String href = hrefSeq.head().stringValue();
                        return TransformRuntime.unparsedTextAvailable(href, null);
                    }
                    @Override
                    public int arity() { return 1; }
                    @Override
                    public QNameValue functionName() {
                        return QNameValue.of("fn", FunctionRegistry.FN_URI, "stream-available");
                    }
                };
            }
        }

        String lookupUri = uri;
        if (lookupUri.isEmpty() || "fn".equals(prefix)) lookupUri = FunctionRegistry.FN_URI;
        else if ("math".equals(prefix) || FunctionRegistry.MATH_URI.equals(lookupUri)) lookupUri = FunctionRegistry.MATH_URI;
        else if ("map".equals(prefix) || FunctionRegistry.MAP_URI.equals(lookupUri)) lookupUri = FunctionRegistry.MAP_URI;
        else if ("array".equals(prefix) || FunctionRegistry.ARRAY_URI.equals(lookupUri)) lookupUri = FunctionRegistry.ARRAY_URI;
        else if ("xs".equals(prefix) || FunctionRegistry.XS_URI.equals(lookupUri)) lookupUri = FunctionRegistry.XS_URI;

        XPathFunction builtin = XPathEvaluator.FUNCTIONS.lookup(lookupUri, local, arity);
        if (builtin != null) {
            final String finalUri = lookupUri;
            final String finalPrefix = (prefix != null && !prefix.isEmpty()) ? prefix : "fn";
            final String finalLocal = local;
            final int finalArity = arity;
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return invoke(args, null);
                }

                @Override
                public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                    if (args != null && args.size() != finalArity) {
                        throw new XsltDynamicError("XPTY0004", "Expected " + finalArity + " arguments, got " + args.size());
                    }
                    Sequence[] argArray = args != null ? args.toArray(Sequence[]::new) : new Sequence[0];
                    return builtin.call(argArray);
                }
                @Override
                public int arity() { return finalArity; }
                @Override
                public QNameValue functionName() {
                    return QNameValue.of(finalPrefix, finalUri, finalLocal);
                }
            };
        }

        // 2. Check user stylesheet function
        FunctionDefinition fDef = AstInstructionEvaluator.getFunctionByQName(uri, local, arity);
        if (fDef != null) {
            final String fName = fDef.name();
            final String fPrefix = fName.contains(":") ? fName.substring(0, fName.indexOf(':')) : "";
            final String fLocal = local;
            final String fNs = fDef.namespaceUri() != null ? fDef.namespaceUri() : "";
            final int finalArity = arity;
            return new FunctionItem() {
                @Override
                public Sequence invoke(List<Sequence> args) {
                    return invoke(args, null);
                }

                @Override
                public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                    if ("abstract".equals(fDef.visibility())) {
                        throw new XsltDynamicError("XTDE3052", "Cannot invoke abstract function: " + fName + "#" + finalArity);
                    }
                    DynamicContext effCtx = ((callContext instanceof DynamicContext dc) ? dc : ctx).withoutFocus();
                    return AstInstructionEvaluator.executeFunction(effCtx.store(), effCtx.contextNode(), fName, args);
                }
                @Override
                public int arity() { return finalArity; }
                @Override
                public QNameValue functionName() {
                    return QNameValue.of(fPrefix, fNs, fLocal);
                }
                @Override
                public List<SequenceType> parameterTypes() {
                    if (fDef.params() != null) {
                        List<SequenceType> types = new ArrayList<>();
                        for (ParamInstruction p : fDef.params()) {
                            types.add(p.asType() != null ? p.asType() : SequenceType.ANY);
                        }
                        return types;
                    }
                    return null;
                }
                @Override
                public SequenceType returnType() {
                    return fDef.asSequenceType() != null ? fDef.asSequenceType() : SequenceType.ANY;
                }
            };
        }

        return Sequence.empty();
    }
}
