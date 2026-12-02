// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.ContextFunctionRuntimeHelper;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.FunctionLookupRuntimeHelper;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.List;
import java.util.Map;

/**
 * Package-private evaluator for context-dependent and XSLT-specific functions,
 * delegating execution to {@link ContextFunctionRuntimeHelper} and {@link FunctionLookupRuntimeHelper}.
 */
final class XPathContextFunctionEvaluator {

    private XPathContextFunctionEvaluator() {}

    static Sequence evalContextOrXsltFunction(FunctionCallExpr fn, boolean isFn, boolean isFnOrXpath,
                                            boolean isFnOrXsl, DynamicContext ctx) {
        String name = fn.localName();
        int arity = fn.arguments().size();

        if (arity == 0) {
            switch (name) {
                case "name", "local-name", "namespace-uri", "string", "data", "number",
                     "position", "last", "copy-of", "snapshot", "has-children",
                     "generate-id", "string-length", "normalize-space", "node-name":
                    if (isFn) return FunctionLookupRuntimeHelper.evalContextDependent(name, List.of(), ctx.toFocusSnapshot(), null);
                    break;
                case "root":
                    if (isFn) {
                        return FunctionLookupRuntimeHelper.evalContextDependent(name, List.of(), ctx.toFocusSnapshot(), null);
                    }
                    break;
                case "path":
                    if (isFn) {
                        return FunctionLookupRuntimeHelper.evalContextDependent(name, List.of(), ctx.toFocusSnapshot(), null);
                    }
                    break;
                case "document-uri", "nilled":
                    if (isFnOrXpath) {
                        return FunctionLookupRuntimeHelper.evalContextDependent(name, List.of(), ctx.toFocusSnapshot(), null);
                    }
                    break;
                case "base-uri":
                    if (isFn) {
                        return FunctionLookupRuntimeHelper.evalContextDependent(name, List.of(), ctx.toFocusSnapshot(), null);
                    }
                    break;
                case "static-base-uri":
                    if (isFn) {
                        if (ctx.baseUri() != null && !ctx.baseUri().isEmpty()) {
                            return AnyUriValue.of(ctx.baseUri());
                        }
                        return ContextFunctionRuntimeHelper.fnStaticBaseUri(ctx.controller());
                    }
                    break;
                case "default-collation":
                    if (isFn) {
                        if (ctx != null && ctx.defaultCollation() != null && !ctx.defaultCollation().isBlank()) {
                            return StringValue.of(ctx.defaultCollation());
                        }
                        return ContextFunctionRuntimeHelper.fnDefaultCollation(ctx != null ? ctx.controller() : null);
                    }
                    break;
                case "default-language":
                    if (isFn) {
                        return ContextFunctionRuntimeHelper.fnDefaultLanguage(ctx != null ? ctx.controller() : null);
                    }
                    break;
                case "current":
                    if (isFnOrXsl) {
                        return evalCurrent(ctx);
                    }
                    break;
                default:
                    break;
            }
        }

        return switch (name) {
            case "doc" -> isFn ? evalDoc(fn, ctx, false) : null;
            case "doc-available" -> isFn ? evalDoc(fn, ctx, true) : null;
            case "document" -> isFn ? evalDocument(fn, ctx) : null;
            case "current-output-uri", "current-result-document" -> isFn ? evalCurrentOutputUri(name, arity, ctx) : null;
            case "serialize" -> (isFn && arity > 0) ? evalSerialize(fn, ctx) : null;
            case "accumulator-before", "accumulator-after" -> isFn ? evalAccumulator(fn, name, ctx) : null;
            case "document-uri", "nilled", "root" -> {
                if ((isFnOrXpath && !"root".equals(name)) || (isFn && "root".equals(name))) {
                    if (arity > 1) {
                        throw new XsltStaticError("XPST0017", "fn:" + name + "() takes 0 or 1 arguments");
                    }
                }
                yield null;
            }
            case "unparsed-entity-uri" -> isFnOrXpath ? evalUnparsedEntity(fn, ctx, false) : null;
            case "unparsed-entity-public-id" -> isFnOrXpath ? evalUnparsedEntity(fn, ctx, true) : null;
            case "regex-group" -> isFn ? evalRegexGroup(fn, ctx) : null;
            case "current" -> {
                if (isFnOrXsl && arity != 0) {
                    throw new XsltStaticError("XPST0017", "current() takes 0 arguments");
                }
                yield null;
            }
            case "function-lookup" -> (isFn && arity == 2)
                    ? evalFunctionLookup(evalArg(fn, 0, ctx), evalArg(fn, 1, ctx), ctx) : null;
            case "lang" -> (isFn && (arity == 1 || arity == 2)) ? evalLang(fn, ctx) : null;
            case "resolve-uri" -> (isFn && arity == 1) ? evalResolveUri1(fn, ctx) : null;
            case "unparsed-text" -> isFn ? evalTextDoc(fn, ctx, 0) : null;
            case "unparsed-text-lines" -> isFn ? evalTextDoc(fn, ctx, 1) : null;
            case "unparsed-text-available" -> isFn ? evalTextDoc(fn, ctx, 2) : null;
            case "json-doc" -> isFn ? evalTextDoc(fn, ctx, 3) : null;
            case "stream-available" -> isFn ? evalStreamAvailable(fn, ctx) : null;
            case "transform" -> {
                if (!isFn || arity != 1) yield null;
                Sequence arg0 = evalArg(fn, 0, ctx);
                if (arg0 == null || arg0.isEmpty()) throw new de.lyca.dagny.runtime.error.XsltTypeError("XPTY0004", "Options parameter for fn:transform cannot be empty");
                yield de.lyca.dagny.compiler.codegen.TransformFunctionRuntime.transform(ctx.controller(), arg0.head(), ctx.baseUri());
            }
            case "key" -> isFn ? evalKey(fn, ctx) : null;
            case "id" -> isFn ? evalIdLookup(fn, ctx, 0) : null;
            case "idref" -> isFn ? evalIdLookup(fn, ctx, 1) : null;
            case "element-with-id" -> isFn ? evalIdLookup(fn, ctx, 2) : null;
            case "current-group" -> (isFn && arity == 0) ? evalCurrentGroup(ctx, false) : null;
            case "current-grouping-key" -> (isFn && arity == 0) ? evalCurrentGroup(ctx, true) : null;
            case "current-merge-group" -> (isFn && (arity == 0 || arity == 1)) ? evalCurrentMergeGroup(fn, ctx) : null;
            case "current-merge-key" -> (isFn && arity == 0) ? evalCurrentMergeKey(ctx) : null;
            case "system-property" -> {
                if (!isFn || arity != 1) yield null;
                if (ctx.isDynamicEvaluation()) yield throwDynamicForbidden("fn:system-property()");
                yield ContextFunctionRuntimeHelper.fnSystemProperty(ctx.controller(), evalArg(fn, 0, ctx),
                        XPathFunctionEvaluator.resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx));
            }
            case "function-available" -> (isFn && (arity == 1 || arity == 2)) ? evalFunctionAvailable(fn, ctx) : null;
            case "element-available" -> {
                if (!isFn) yield null;
                if (ctx.isDynamicEvaluation()) yield throwDynamicForbidden("fn:element-available()");
                yield arity == 1 ? ContextFunctionRuntimeHelper.fnElementAvailable(ctx.controller(), evalArg(fn, 0, ctx),
                        XPathFunctionEvaluator.resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx)) : null;
            }
            case "type-available" -> {
                if (!isFn) yield null;
                if (ctx.isDynamicEvaluation()) yield throwDynamicForbidden("fn:type-available()");
                yield arity == 1 ? ContextFunctionRuntimeHelper.fnTypeAvailable(ctx.controller(), evalArg(fn, 0, ctx),
                        XPathFunctionEvaluator.resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx)) : null;
            }
            default -> null;
        };
    }

    private static Sequence evalArg(FunctionCallExpr fn, int idx, DynamicContext ctx) {
        return XPathEvaluator.eval(fn.arguments().get(idx), ctx);
    }

    private static Sequence throwDynamicForbidden(String fnName) {
        throw new XsltDynamicError("XTDE3160", fnName + " is not allowed in dynamic XPath evaluation");
    }

    private static NodeItem requireFocusNode(DynamicContext ctx, String fnName, String absentCode) {
        if (ctx.isFocusAbsent()) {
            throw new XsltDynamicError(absentCode, "Context item is absent for " + fnName);
        }
        Item ci = ctx.contextItem();
        if (ci instanceof NodeItem ni) return ni;
        if (ci instanceof StreamedNodeItem sni) return sni.snapshot();
        if (ci != null) {
            throw new XsltDynamicError("XPTY0004", "Context item for " + fnName + " is not a node");
        }
        if (ctx.contextNode() >= 0 && ctx.store() != null) {
            return NodeItem.of(ctx.store(), ctx.contextNode());
        }
        throw new XsltDynamicError(absentCode, "Context item is absent for " + fnName);
    }

    private static Sequence evalCurrent(DynamicContext ctx) {
        if (ctx.isStaticContext()) {
            throw new XsltStaticError("XPST0017", "fn:current() is not allowed in a static expression");
        }
        if (ctx.isDynamicEvaluation()) {
            throwDynamicForbidden("fn:current()");
        }
        if (ctx.isFocusAbsent()) {
            throw new XsltDynamicError("XTDE1360", "Context item is absent for fn:current()");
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

    private static Sequence evalDoc(FunctionCallExpr fn, DynamicContext ctx, boolean availableOnly) {
        if (fn.arguments().size() != 1) {
            throw new XsltStaticError("XPST0017", (availableOnly ? "doc-available()" : "doc()") + " takes exactly 1 argument");
        }
        Sequence arg = evalArg(fn, 0, ctx);
        return availableOnly
                ? ContextFunctionRuntimeHelper.fnDocAvailable(ctx.controller(), ctx.store(), arg)
                : ContextFunctionRuntimeHelper.fnDoc(ctx.controller(), ctx.store(), arg);
    }

    private static Sequence evalDocument(FunctionCallExpr fn, DynamicContext ctx) {
        if (ctx.isDynamicEvaluation()) {
            throwDynamicForbidden("document()");
        }
        int arity = fn.arguments().size();
        if (arity == 0 || arity > 2) {
            throw new XsltStaticError("XPST0017", "fn:document() takes 1 or 2 arguments");
        }
        Sequence uriSeq = evalArg(fn, 0, ctx);
        Sequence baseSeq = arity == 2 ? evalArg(fn, 1, ctx) : null;
        return ContextFunctionRuntimeHelper.fnDocument(ctx.controller(), ctx.store(), uriSeq, baseSeq, arity == 2, ctx.baseUri());
    }

    private static Sequence evalCurrentOutputUri(String name, int arity, DynamicContext ctx) {
        if (ctx.isStaticContext()) {
            throw new XsltStaticError("XPST0017", "fn:" + name + "() is not allowed in a static expression");
        }
        if (arity != 0) {
            throw new XsltStaticError("XPST0017", "fn:" + name + "() takes 0 arguments");
        }
        if (ctx.isDynamicEvaluation()) {
            throwDynamicForbidden("fn:" + name + "()");
        }
        if (ctx.insideFunctionItem()) {
            return Sequence.empty();
        }
        return ContextFunctionRuntimeHelper.fnCurrentOutputUri(ctx.controller());
    }

    private static Sequence evalSerialize(FunctionCallExpr fn, DynamicContext ctx) {
        int arity = fn.arguments().size();
        Sequence arg0 = evalArg(fn, 0, ctx);
        if (arity == 1) {
            return ContextFunctionRuntimeHelper.fnSerialize1(arg0);
        }
        if (arity == 2) {
            return ContextFunctionRuntimeHelper.fnSerialize2(arg0, evalArg(fn, 1, ctx));
        }
        throw new XsltStaticError("XPST0017", "fn:serialize() takes 1 or 2 arguments");
    }

    private static Sequence evalAccumulator(FunctionCallExpr fn, String name, DynamicContext ctx) {
        if (ctx.isDynamicEvaluation()) {
            throwDynamicForbidden("fn:" + name + "()");
        }
        if (fn.arguments().size() != 1) {
            throw new XsltStaticError("XPST0017", name + "() takes exactly 1 argument");
        }
        if (ctx.isFocusAbsent()) {
            throw new XsltDynamicError("XTTE3360", "Context item is absent for " + name + "()");
        }
        boolean isAfter = "accumulator-after".equals(name);
        Sequence nameSeq = evalArg(fn, 0, ctx);
        if (ctx.controller() != null && ctx.controller().hasStreamContext()) {
            return isAfter
                    ? ContextFunctionRuntimeHelper.fnAccumulatorAfter(ctx.controller(), null, NodeStore.NULL_NODE, nameSeq)
                    : ContextFunctionRuntimeHelper.fnAccumulatorBefore(ctx.controller(), null, NodeStore.NULL_NODE, nameSeq);
        }
        if (ctx.contextItem() instanceof StreamedNodeItem) {
            if (nameSeq == null || nameSeq.isEmpty()) {
                throw new XsltDynamicError("XTDE3340", "Accumulator name cannot be empty sequence");
            }
            return Sequence.empty();
        }
        NodeStore store = ctx.store();
        int nodeId = ctx.contextNode();
        if (ctx.contextItem() instanceof NodeItem ni) {
            store = ni.nodeStore();
            nodeId = ni.nodeId();
        } else if (ctx.contextItem() != null || nodeId < 0 || store == null) {
            throw new XsltDynamicError("XTTE3360", "Context item is not a node for " + name + "()");
        }
        return isAfter
                ? ContextFunctionRuntimeHelper.fnAccumulatorAfter(ctx.controller(), store, nodeId, nameSeq)
                : ContextFunctionRuntimeHelper.fnAccumulatorBefore(ctx.controller(), store, nodeId, nameSeq);
    }

    private static Sequence evalUnparsedEntity(FunctionCallExpr fn, DynamicContext ctx, boolean publicId) {
        String fnLabel = publicId ? "fn:unparsed-entity-public-id()" : "fn:unparsed-entity-uri()";
        if (ctx.isDynamicEvaluation()) {
            throwDynamicForbidden(fnLabel);
        }
        int arity = fn.arguments().size();
        if (arity == 1) {
            String errCode = publicId ? "XTDE1380" : "XTDE1370";
            if (ctx.isFocusAbsent()) {
                throw new XsltDynamicError(errCode, "Context item is absent for " + fnLabel);
            }
            Item ci = ctx.contextItem();
            if (ci instanceof StreamedNodeItem sni) {
                Sequence nameSeq = evalArg(fn, 0, ctx);
                return publicId
                        ? BuiltInFunctions.unparsedEntityPublicId(nameSeq, Sequence.of(sni))
                        : BuiltInFunctions.unparsedEntityUri(nameSeq, Sequence.of(sni));
            }
            NodeItem ni = requireFocusNode(ctx, fnLabel, errCode);
            Sequence nameSeq = evalArg(fn, 0, ctx);
            return publicId
                    ? ContextFunctionRuntimeHelper.fnUnparsedEntityPublicId1(ctx.controller(), ni.nodeStore(), ni.nodeId(), nameSeq)
                    : ContextFunctionRuntimeHelper.fnUnparsedEntityUri1(ctx.controller(), ni.nodeStore(), ni.nodeId(), nameSeq);
        }
        if (arity == 2) {
            Sequence nameSeq = evalArg(fn, 0, ctx);
            Sequence nodeSeq = evalArg(fn, 1, ctx);
            return publicId
                    ? ContextFunctionRuntimeHelper.fnUnparsedEntityPublicId2(ctx.controller(), nameSeq, nodeSeq)
                    : ContextFunctionRuntimeHelper.fnUnparsedEntityUri2(ctx.controller(), nameSeq, nodeSeq);
        }
        throw new XsltStaticError("XPST0017", fnLabel + " takes 1 or 2 arguments");
    }

    private static Sequence evalRegexGroup(FunctionCallExpr fn, DynamicContext ctx) {
        if (ctx.isStaticContext()) {
            throw new XsltStaticError("XPST0017", "fn:regex-group() is not allowed in a static expression");
        }
        if (ctx.isDynamicEvaluation()) {
            throwDynamicForbidden("fn:regex-group()");
        }
        if (fn.arguments().size() != 1) {
            throw new XsltStaticError("XPST0017", "fn:regex-group() takes exactly 1 argument");
        }
        return ContextFunctionRuntimeHelper.fnRegexGroup(ctx.controller(), evalArg(fn, 0, ctx));
    }

    private static Sequence evalLang(FunctionCallExpr fn, DynamicContext ctx) {
        if (fn.arguments().size() == 1) {
            NodeItem ni = requireFocusNode(ctx, "fn:lang()", "XPDY0002");
            return ContextFunctionRuntimeHelper.fnLang1(ctx.controller(), ni.nodeStore(), ni.nodeId(), evalArg(fn, 0, ctx));
        }
        return ContextFunctionRuntimeHelper.fnLang2(evalArg(fn, 0, ctx), evalArg(fn, 1, ctx));
    }

    private static Sequence evalResolveUri1(FunctionCallExpr fn, DynamicContext ctx) {
        Sequence relSeq = evalArg(fn, 0, ctx);
        if (ctx.baseUri() != null) {
            return BuiltInFunctions.resolveUri(relSeq, StringValue.of(ctx.baseUri()));
        }
        return ContextFunctionRuntimeHelper.fnResolveUri1(ctx.controller(), relSeq);
    }

    private static Sequence evalTextDoc(FunctionCallExpr fn, DynamicContext ctx, int kind) {
        int arity = fn.arguments().size();
        if (arity == 0 || arity > 2) {
            throw new XsltStaticError("XPST0017", "fn:" + fn.localName() + "() takes 1 or 2 arguments");
        }
        Sequence hrefSeq = evalArg(fn, 0, ctx);
        if (arity == 1) {
            return switch (kind) {
                case 0 -> ContextFunctionRuntimeHelper.fnUnparsedText1(ctx.controller(), hrefSeq);
                case 1 -> ContextFunctionRuntimeHelper.fnUnparsedTextLines1(ctx.controller(), hrefSeq);
                case 2 -> ContextFunctionRuntimeHelper.fnUnparsedTextAvailable1(ctx.controller(), hrefSeq);
                default -> ContextFunctionRuntimeHelper.fnJsonDoc1(ctx.controller(), hrefSeq);
            };
        }
        Sequence arg1 = evalArg(fn, 1, ctx);
        return switch (kind) {
            case 0 -> ContextFunctionRuntimeHelper.fnUnparsedText2(ctx.controller(), hrefSeq, arg1);
            case 1 -> ContextFunctionRuntimeHelper.fnUnparsedTextLines2(ctx.controller(), hrefSeq, arg1);
            case 2 -> ContextFunctionRuntimeHelper.fnUnparsedTextAvailable2(ctx.controller(), hrefSeq, arg1);
            default -> ContextFunctionRuntimeHelper.fnJsonDoc2(ctx.controller(), hrefSeq, arg1);
        };
    }

    private static Sequence evalStreamAvailable(FunctionCallExpr fn, DynamicContext ctx) {
        if (fn.arguments().size() != 1) {
            throw new XsltStaticError("XPST0017", "fn:stream-available() takes 1 argument");
        }
        return ContextFunctionRuntimeHelper.fnStreamAvailable(ctx.controller(), evalArg(fn, 0, ctx));
    }

    private static Sequence evalKey(FunctionCallExpr fn, DynamicContext ctx) {
        int arity = fn.arguments().size();
        if (arity < 2 || arity > 3) {
            throw new XsltStaticError("XPST0017", "key() expects 2 or 3 arguments");
        }
        if (arity == 2 && ctx.isDynamicEvaluation()) {
            throwDynamicForbidden("2-argument key()");
        }
        Sequence keyName = evalArg(fn, 0, ctx);
        Sequence keyValue = evalArg(fn, 1, ctx);
        Map<String, String> nsMap = XPathFunctionEvaluator.resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx);
        if (arity == 3) {
            return ContextFunctionRuntimeHelper.fnKey3(ctx.controller(), ctx.store(), ctx.contextNode(),
                    keyName, keyValue, evalArg(fn, 2, ctx), nsMap);
        }
        NodeItem ni = requireFocusNode(ctx, "key()", "XTDE1270");
        return ContextFunctionRuntimeHelper.fnKey2(ctx.controller(), ni.nodeStore(), ni.nodeId(), keyName, keyValue, nsMap);
    }

    private static Sequence evalIdLookup(FunctionCallExpr fn, DynamicContext ctx, int kind) {
        String label = fn.localName() + "()";
        int arity = fn.arguments().size();
        if (arity < 1 || arity > 2) {
            throw new XsltStaticError("XPST0017", label + " expects 1 or 2 arguments");
        }
        Sequence refs = evalArg(fn, 0, ctx);
        if (arity == 2) {
            Sequence top = evalArg(fn, 1, ctx);
            return switch (kind) {
                case 0 -> ContextFunctionRuntimeHelper.fnId2(ctx.controller(), ctx.store(), ctx.contextNode(), refs, top);
                case 1 -> ContextFunctionRuntimeHelper.fnIdref2(ctx.controller(), ctx.store(), ctx.contextNode(), refs, top);
                default -> ContextFunctionRuntimeHelper.fnElementWithId2(ctx.controller(), ctx.store(), ctx.contextNode(), refs, top);
            };
        }
        NodeItem ni = requireFocusNode(ctx, label, "XPDY0002");
        return switch (kind) {
            case 0 -> ContextFunctionRuntimeHelper.fnId1(ctx.controller(), ni.nodeStore(), ni.nodeId(), refs);
            case 1 -> ContextFunctionRuntimeHelper.fnIdref1(ctx.controller(), ni.nodeStore(), ni.nodeId(), refs);
            default -> ContextFunctionRuntimeHelper.fnElementWithId1(ctx.controller(), ni.nodeStore(), ni.nodeId(), refs);
        };
    }

    private static Sequence evalCurrentGroup(DynamicContext ctx, boolean groupingKey) {
        if (ctx.isDynamicEvaluation()) {
            throwDynamicForbidden(groupingKey ? "fn:current-grouping-key()" : "fn:current-group()");
        }
        return groupingKey
                ? ContextFunctionRuntimeHelper.fnCurrentGroupingKey(ctx.controller())
                : ContextFunctionRuntimeHelper.fnCurrentGroup(ctx.controller(), ctx.store());
    }

    private static Sequence evalCurrentMergeGroup(FunctionCallExpr fn, DynamicContext ctx) {
        if (ctx.isDynamicEvaluation()) {
            throwDynamicForbidden("fn:current-merge-group()");
        }
        return fn.arguments().isEmpty()
                ? ContextFunctionRuntimeHelper.fnCurrentMergeGroup0(ctx.controller())
                : ContextFunctionRuntimeHelper.fnCurrentMergeGroup1(ctx.controller(), evalArg(fn, 0, ctx));
    }

    private static Sequence evalCurrentMergeKey(DynamicContext ctx) {
        if (ctx.isDynamicEvaluation()) {
            throwDynamicForbidden("fn:current-merge-key()");
        }
        return ContextFunctionRuntimeHelper.fnCurrentMergeKey(ctx.controller());
    }

    private static Sequence evalFunctionAvailable(FunctionCallExpr fn, DynamicContext ctx) {
        if (ctx.isDynamicEvaluation()) {
            throwDynamicForbidden("fn:function-available()");
        }
        Sequence nameArg = evalArg(fn, 0, ctx);
        Sequence arityArg = fn.arguments().size() == 2 ? evalArg(fn, 1, ctx) : null;
        return ContextFunctionRuntimeHelper.fnFunctionAvailable2(ctx.controller(), nameArg, arityArg,
                XPathFunctionEvaluator.resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx));
    }

    static Sequence evalFunctionLookup(Sequence qnameArg, Sequence arityArg, DynamicContext ctx) {
        FunctionLookupRuntimeHelper.FocusSnapshot focus = ctx != null ? ctx.toFocusSnapshot() : null;
        return FunctionLookupRuntimeHelper.lookup(focus, qnameArg, arityArg,
                XPathFunctionEvaluator.resolveInScopeNamespaces(null, ctx));
    }
}
