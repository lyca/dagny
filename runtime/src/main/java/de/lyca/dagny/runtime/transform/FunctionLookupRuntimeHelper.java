// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.accumulator.AccumulatorRuntime;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.fn.BuiltinFunctionSignatures;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.fn.FunctionIntrospectionHelper;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.fn.NodePathFunctions;
import de.lyca.dagny.runtime.fn.XPathFunction;
import de.lyca.dagny.runtime.key.KeyRuntime;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.DynamicCallContext;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Shared runtime resolution for {@code fn:function-lookup} and named function references
 * ({@code name#arity}).
 */
public final class FunctionLookupRuntimeHelper {

    public static final String XSL_URI = "http://www.w3.org/1999/XSL/Transform";
    private static final FunctionRegistry STANDARD_FUNCTIONS = FunctionRegistry.standardShared();

    public interface FocusContextAdapter extends DynamicCallContext {
        FocusSnapshot toFocusSnapshot();
    }

    /**
     * Immutable focus snapshot captured at lookup or call site for dynamic invocation.
     */
    public record FocusSnapshot(
            Controller controller,
            NodeStore store,
            int contextNode,
            Item contextItem,
            int position,
            int size,
            boolean explicitPosition,
            boolean focusAbsent,
            boolean dynamicEvaluation,
            String baseUri,
            Item currentItem,
            int currentNode
    ) implements DynamicCallContext {

        public FocusSnapshot withoutFocus() {
            return new FocusSnapshot(controller, null, NodeStore.NULL_NODE, null, 0, 0, false,
                    true, dynamicEvaluation, baseUri, null, NodeStore.NULL_NODE);
        }

        public static FocusSnapshot capture(Controller ctrl, NodeStore store, int contextNode) {
            Controller eff = ctrl != null ? ctrl : Controller.current();
            Item ci = ContextFunctionRuntimeHelper.resolveFocusItemOrNull(eff, store, contextNode);
            int curPos = eff != null ? eff.currentPosition() : 0;
            int curSize = eff != null ? eff.currentSize() : 0;
            boolean expPos = curPos > 0 || curSize > 0;
            int pos = curPos > 0 ? curPos : 1;
            int sz = curSize > 0 ? curSize : 1;
            boolean absent = ci == null;
            boolean dynEval = eff != null && eff.dynamicEvaluation();
            String bu = DocumentRuntime.currentBaseUri(eff);
            Item pinned = (eff != null && !eff.hasPinnedCurrentBarrier()) ? eff.pinnedCurrentItem() : null;
            Item curItem = pinned != null ? pinned : ci;
            int curNode = (curItem instanceof NodeItem ni) ? ni.nodeId() : contextNode;
            return new FocusSnapshot(eff, store, contextNode, ci, pos, sz, expPos, absent, dynEval, bu, curItem, curNode);
        }
    }

    private FunctionLookupRuntimeHelper() {}

    public static Sequence lookup(Controller ctrl, NodeStore store, int contextNode,
                                  Sequence qnameArg, Sequence arityArg, Map<String, String> inScopeNs) {
        return lookup(FocusSnapshot.capture(ctrl, store, contextNode), qnameArg, arityArg, inScopeNs);
    }

    public static Sequence lookup(FocusSnapshot focus, Sequence qnameArg, Sequence arityArg,
                                  Map<String, String> inScopeNs) {
        Sequence qAtom = qnameArg != null ? XdmCoercion.atomize(qnameArg) : Sequence.empty();
        if (qAtom.size() != 1 || !(qAtom.head() instanceof QNameValue qnv)) {
            throw new TypeError("XPTY0004", "First argument to fn:function-lookup() must be a single xs:QName");
        }
        Sequence aAtom = arityArg != null ? XdmCoercion.atomize(arityArg) : Sequence.empty();
        if (aAtom.size() != 1) {
            throw new TypeError("XPTY0004", "Second argument to fn:function-lookup() must be a single xs:integer");
        }
        long arityLong;
        Item aItem = aAtom.head();
        if (aItem instanceof IntegerValue iv) {
            arityLong = iv.asLong();
        } else if (aItem instanceof IntegerItem ii) {
            BigInteger bi = ii.asBigInteger();
            if (bi.signum() < 0 || bi.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) {
                return Sequence.empty();
            }
            arityLong = bi.longValue();
        } else if (aItem instanceof UntypedAtomic ua) {
            try {
                arityLong = Long.parseLong(ua.stringValue().trim());
            } catch (NumberFormatException e) {
                throw new TypeError("XPTY0004", "Second argument to fn:function-lookup() must be xs:integer: " + ua);
            }
        } else {
            throw new TypeError("XPTY0004", "Second argument to fn:function-lookup() must be xs:integer, found: " + aItem);
        }
        if (arityLong < 0 || arityLong > Integer.MAX_VALUE) {
            return Sequence.empty();
        }
        int arity = (int) arityLong;
        String prefix = qnv.prefix() != null ? qnv.prefix() : "";
        String uri = qnv.namespaceUri() != null ? qnv.namespaceUri() : "";
        String local = qnv.localName();
        if (XSL_URI.equals(uri) && "original".equals(local)) {
            return Sequence.empty();
        }
        if (!uri.isEmpty()) {
            if (focus != null && focus.dynamicEvaluation() && "document".equals(local)
                    && FunctionRegistry.FN_URI.equals(uri)) {
                return namedItem("fn", FunctionRegistry.FN_URI, "document", 1,
                        (args, cc) -> { throw new DynamicError("XTDE3160", "Dynamic call to fn:document() not allowed in xsl:evaluate"); });
            }
            if (isContextDependentFunction(uri, local, arity)) {
                String finalPrefix = !prefix.isEmpty() ? prefix : "fn";
                return namedItem(finalPrefix, uri, local, arity, focus,
                        (args, cc) -> evalContextDependent(local, args, focus, inScopeNs));
            }

            FunctionItem extra = resolveExtraFnFunction(uri, prefix, local, arity, inScopeNs, focus, true);
            if (extra != null) {
                return extra;
            }

            String lookupUri = canonicalStandardUri(uri, prefix);
            XPathFunction builtin = STANDARD_FUNCTIONS.lookup(lookupUri, local, arity);
            if (builtin != null) {
                String finalPrefix = !prefix.isEmpty() ? prefix : "fn";
                Controller effCtrl = focus != null ? focus.controller() : null;
                return wrapBuiltin(finalPrefix, lookupUri, local, arity, builtin, effCtrl);
            }
        }

        FunctionDefinition fDef = findUserFunction(focus != null ? focus.controller() : Controller.current(), uri, local, null, arity, true);
        if (fDef != null) {
            return wrapUserFunction(fDef, prefix, arity, focus);
        }
        return Sequence.empty();
    }

    public static FunctionItem resolveNamedRef(Controller ctrl, NodeStore store, int contextNode,
                                               String functionName, int arity, Map<String, String> inScopeNs) {
        return resolveNamedRef(FocusSnapshot.capture(ctrl, store, contextNode), functionName, arity, inScopeNs);
    }

    public static FunctionItem resolveNamedRef(FocusSnapshot focus, String functionName, int arity,
                                               Map<String, String> inScopeNs) {
        String prefix = null;
        String local = functionName;
        String uri = null;
        boolean explicitEmptyUri = false;
        if (functionName.startsWith("Q{")) {
            int close = functionName.indexOf('}');
            if (close != -1) {
                uri = functionName.substring(2, close);
                local = functionName.substring(close + 1);
                explicitEmptyUri = uri.isEmpty();
            }
        } else {
            int colon = functionName.indexOf(':');
            if (colon > 0) {
                prefix = functionName.substring(0, colon);
                local = functionName.substring(colon + 1);
                uri = resolvePrefix(prefix, inScopeNs, focus != null ? focus.controller() : null);
            }
        }
        if (uri == null) {
            uri = resolveStandardPrefix(prefix);
        }
        String fPrefix = prefix != null && !prefix.isEmpty() ? prefix : (uri != null && !uri.isEmpty() ? "" : "fn");
        boolean isFnNs = !explicitEmptyUri && (FunctionRegistry.FN_URI.equals(uri)
                || ((uri == null || uri.isEmpty()) && (prefix == null || prefix.isEmpty() || "fn".equals(prefix))));
        boolean isFnOrXpathNs = !explicitEmptyUri && (FunctionRegistry.FN_URI.equals(uri)
                || ((uri == null || uri.isEmpty()) && (prefix == null || prefix.isEmpty() || "fn".equals(prefix) || "xpath".equals(prefix))));

        if (isFnNs && "current".equals(local) && arity == 0) {
            return namedItem("fn", FunctionRegistry.FN_URI, "current", 0, (args, cc) -> {
                throw new DynamicError("XTDE1360", "A dynamic call on current() is not permitted");
            });
        }
        if (isFnNs && "current-group".equals(local) && arity == 0) {
            return namedItem("fn", FunctionRegistry.FN_URI, "current-group", 0, (args, cc) -> {
                throw new DynamicError("XTDE1061", "A dynamic call on current-group() is not permitted");
            });
        }
        if (isFnNs && "current-grouping-key".equals(local) && arity == 0) {
            return namedItem("fn", FunctionRegistry.FN_URI, "current-grouping-key", 0, (args, cc) -> {
                throw new DynamicError("XTDE1071", "A dynamic call on current-grouping-key() is not permitted");
            });
        }
        if (isFnNs && "current-output-uri".equals(local) && arity == 0) {
            return namedItem("fn", FunctionRegistry.FN_URI, "current-output-uri", 0, (args, cc) -> Sequence.empty());
        }
        if (isFnNs && "regex-group".equals(local) && arity == 1) {
            return namedItem("fn", FunctionRegistry.FN_URI, "regex-group", 1, (args, cc) -> StringValue.EMPTY);
        }

        if (!explicitEmptyUri && isContextDependentFunction(uri, local, arity)) {
            String finalUri = (uri != null && !uri.isEmpty()) ? uri : FunctionRegistry.FN_URI;
            String finalLocal = local;
            return namedItem(fPrefix, finalUri, finalLocal, arity, focus,
                    (args, cc) -> evalContextDependent(finalLocal, args, resolveEffectiveFocusForContextDependent(cc, focus), inScopeNs));
        }

        if (!explicitEmptyUri) {
            String effUri = isFnOrXpathNs ? FunctionRegistry.FN_URI : uri;
            FunctionItem extra = resolveExtraFnFunction(effUri, prefix, local, arity, inScopeNs, focus, false);
            if (extra != null) {
                return extra;
            }

            XPathFunction builtin = uri != null ? STANDARD_FUNCTIONS.lookup(uri, local, arity) : null;
            if (builtin == null && prefix != null && !prefix.isEmpty()) {
                builtin = STANDARD_FUNCTIONS.lookup(prefix, local, arity);
            }
            if (builtin == null && isFnOrXpathNs) {
                builtin = STANDARD_FUNCTIONS.lookup(FunctionRegistry.FN_URI, local, arity);
            }
            if (builtin != null) {
                String bUri = (uri != null && !uri.isEmpty()) ? uri : canonicalStandardUri(uri, prefix);
                Controller effCtrl = focus != null ? focus.controller() : null;
                return wrapBuiltin(fPrefix, bUri, local, arity, builtin, effCtrl);
            }
        }

        Controller effCtrl = focus != null ? focus.controller() : Controller.current();
        FunctionDefinition fDef = findUserFunction(effCtrl, uri, local, functionName, arity);
        if (fDef == null) {
            throw new StaticError("XPST0017", "Unknown function: " + functionName + "#" + arity);
        }
        return wrapUserFunction(fDef, fPrefix, arity, focus);
    }

    public static boolean isContextDependentFunction(String uri, String local, int arity) {
        boolean isFn = uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri);
        boolean isFnOrXsl = isFn || XSL_URI.equals(uri);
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
            return isFnOrXsl && ("copy-of".equals(local) || "snapshot".equals(local));
        }
        if (arity == 1 && isFnOrXsl) {
            return switch (local) {
                case "lang", "id", "idref", "element-with-id",
                     "accumulator-before", "accumulator-after",
                     "unparsed-entity-uri", "unparsed-entity-public-id" -> true;
                default -> false;
            };
        }
        return arity == 2 && isFnOrXsl && "key".equals(local);
    }

    public static Sequence evalContextDependent(String local, List<Sequence> args, FocusSnapshot eff, Map<String, String> inScopeNs) {
        if (eff == null || eff.focusAbsent()) {
            String code = switch (local) {
                case "key" -> "XTDE1270";
                case "accumulator-before", "accumulator-after" -> "XTTE3360";
                case "unparsed-entity-uri" -> "XTDE1370";
                case "unparsed-entity-public-id" -> "XTDE1380";
                default -> "XPDY0002";
            };
            if ("XTTE3360".equals(code)) {
                throw new TypeError(code, "Context item is absent for " + local + "()");
            }
            throw new DynamicError(code, "Context item is absent for " + local + "()");
        }
        Controller ctrl = eff.controller();
        Item ci = eff.contextItem();
        if (ci == null && eff.contextNode() >= 0 && eff.store() != null) {
            ci = NodeItem.of(eff.store(), eff.contextNode());
        }
        switch (local) {
            case "position" -> {
                if (eff.explicitPosition() || eff.position() > 1 || eff.size() > 1) {
                    return IntegerValue.of(eff.position());
                }
                int curPos = ctrl != null ? ctrl.currentPosition() : 0;
                if (curPos > 0) return IntegerValue.of(curPos);
                if (ci == null && eff.contextNode() < 0) {
                    throw new DynamicError("XPDY0002", "Context item is absent for fn:position()");
                }
                return IntegerValue.of(eff.position());
            }
            case "last" -> {
                if (eff.explicitPosition() || eff.size() > 1) {
                    return IntegerValue.of(eff.size());
                }
                int curSize = ctrl != null ? ctrl.currentSize() : 0;
                if (curSize > 0) return IntegerValue.of(curSize);
                if (ci == null && eff.contextNode() < 0) {
                    throw new DynamicError("XPDY0002", "Context item is absent for fn:last()");
                }
                return IntegerValue.of(eff.size());
            }
            case "string" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:string()");
                return StringValue.of(ci.stringValue());
            }
            case "data" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:data()");
                return XdmCoercion.atomize(ci);
            }
            case "number" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:number()");
                return BuiltInFunctions.number(ci);
            }
            case "string-length" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:string-length()");
                String s = ci.stringValue();
                return IntegerValue.of(s.codePointCount(0, s.length()));
            }
            case "normalize-space" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:normalize-space()");
                return BuiltInFunctions.normalizeSpace(StringValue.of(ci.stringValue()));
            }
            case "name", "local-name", "namespace-uri", "node-name", "base-uri", "document-uri", "nilled" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:" + local + "()");
                if (!(ci instanceof XdmNode xn)) {
                    throw new TypeError("XPTY0004", "Context item for fn:" + local + "() is not a node");
                }
                return switch (local) {
                    case "name" -> StringValue.of(xn.qName());
                    case "local-name" -> StringValue.of(xn.localName());
                    case "namespace-uri" -> AnyUriValue.of(xn.uri());
                    case "node-name" -> BuiltInFunctions.nodeName(xn);
                    case "base-uri" -> BuiltInFunctions.baseUri(xn);
                    case "document-uri" -> BuiltInFunctions.documentUri(xn);
                    case "nilled" -> BuiltInFunctions.nilled(xn);
                    default -> throw new IllegalStateException();
                };
            }
            case "root" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:root()");
                if (!(ci instanceof NodeItem || ci instanceof StreamedNodeItem)) {
                    throw new TypeError("XPTY0004", "Context item for fn:root() is not a node");
                }
                return BuiltInFunctions.root(ci);
            }
            case "path" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:path()");
                if (!(ci instanceof NodeItem || ci instanceof StreamedNodeItem)) {
                    throw new TypeError("XPTY0004", "Context item for fn:path() is not a node");
                }
                return NodePathFunctions.path(ci);
            }
            case "has-children" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:has-children()");
                if (!(ci instanceof NodeItem || ci instanceof StreamedNodeItem)) {
                    throw new TypeError("XPTY0004", "Context item for fn:has-children() is not a node");
                }
                return BuiltInFunctions.hasChildren(ci);
            }
            case "generate-id" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:generate-id()");
                if (!(ci instanceof NodeItem || ci instanceof StreamedNodeItem)) {
                    throw new TypeError("XPTY0004", "Context item for fn:generate-id() is not a node");
                }
                return BuiltInFunctions.generateId(ci);
            }
            case "copy-of" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:copy-of()");
                return BuiltInFunctions.copyOf(ci);
            }
            case "snapshot" -> {
                if (ci == null) throw new DynamicError("XPDY0002", "Context item is absent for fn:snapshot()");
                return BuiltInFunctions.snapshot(ci);
            }
            case "lang" -> {
                NodeItem ni = requireFocusNodeItem(ci, "fn:lang()", "XPDY0002");
                return BuiltInFunctions.langNode(argAt(args, 0), ni.nodeStore(), ni.nodeId());
            }
            case "id" -> {
                NodeItem ni = requireFocusNodeItem(ci, "id()", "XPDY0002");
                return KeyRuntime.lookupId(ctrl, ni.nodeStore(), ni.nodeId(), argAt(args, 0), null);
            }
            case "idref" -> {
                NodeItem ni = requireFocusNodeItem(ci, "idref()", "XPDY0002");
                return KeyRuntime.lookupIdref(ctrl, ni.nodeStore(), ni.nodeId(), argAt(args, 0), null);
            }
            case "element-with-id" -> {
                NodeItem ni = requireFocusNodeItem(ci, "element-with-id()", "XPDY0002");
                return KeyRuntime.lookupElementWithId(ctrl, ni.nodeStore(), ni.nodeId(), argAt(args, 0), null);
            }
            case "unparsed-entity-uri", "unparsed-entity-public-id" -> {
                if (eff.dynamicEvaluation()) {
                    throw new DynamicError("XTDE3160", "fn:" + local + "() is not allowed in dynamic XPath evaluation");
                }
                String errCode = "unparsed-entity-uri".equals(local) ? "XTDE1370" : "XTDE1380";
                if (!(ci instanceof NodeItem || ci instanceof StreamedNodeItem)) {
                    throw new DynamicError(errCode, "Context item for fn:" + local + "() is not a node");
                }
                return "unparsed-entity-uri".equals(local)
                        ? BuiltInFunctions.unparsedEntityUri(argAt(args, 0), ci)
                        : BuiltInFunctions.unparsedEntityPublicId(argAt(args, 0), ci);
            }
            case "key" -> {
                if (eff.dynamicEvaluation()) {
                    throw new DynamicError("XTDE3160", "2-argument key() is not allowed in dynamic XPath evaluation");
                }
                if (ci == null) throw new DynamicError("XTDE1270", "Context item is absent for key()");
                if (!(ci instanceof NodeItem ni)) {
                    throw new DynamicError("XTDE1270", "Context item for key() is not a node");
                }
                return KeyRuntime.lookupKey(ctrl, ni.nodeStore(), ni.nodeId(), argAt(args, 0), argAt(args, 1), null, inScopeNs);
            }
            case "accumulator-before", "accumulator-after" -> {
                if (eff.dynamicEvaluation()) {
                    throw new DynamicError("XTDE3160", "fn:" + local + "() is not allowed in dynamic XPath evaluation");
                }
                boolean isAfter = "accumulator-after".equals(local);
                Sequence arg0 = args != null && !args.isEmpty() ? args.get(0) : null;
                if (arg0 == null || arg0.isEmpty()) {
                    throw new DynamicError("XTDE3340", "Accumulator name cannot be empty sequence");
                }
                String accName = arg0.head().stringValue();
                if (ci instanceof StreamedNodeItem) {
                    return ctrl != null && ctrl.hasStreamContext()
                            ? ctrl.streamContext().getAccumulatorValue(accName, isAfter)
                            : Sequence.empty();
                }
                if (!(ci instanceof NodeItem ni)) {
                    if (ctrl != null && ctrl.hasStreamContext()) {
                        return ctrl.streamContext().getAccumulatorValue(accName, isAfter);
                    }
                    throw new TypeError("XTTE3360", "Context item is not a node for " + local + "()");
                }
                if (isAfter && eff.contextNode() >= 0 && eff.currentNode() >= 0 && eff.contextNode() != eff.currentNode()) {
                    throw new DynamicError("XTDE3350", "accumulator-after cannot be called dynamically on parent/ancestor node: " + accName);
                }
                return AccumulatorRuntime.getAccumulatorValue(ctrl, ni.nodeStore(), ni.nodeId(), accName, isAfter);
            }
            default -> throw new StaticError("XPST0017", "Unknown context-dependent function: " + local);
        }
    }

    private static FunctionItem resolveExtraFnFunction(String uri, String prefix, String local, int arity,
                                                       Map<String, String> inScopeNs, FocusSnapshot focus, boolean isLookup) {
        boolean isFn = uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri);
        if (!isFn) {
            return null;
        }
        Controller effCtrl = focus != null ? focus.controller() : null;
        return switch (local) {
            case "system-property" -> arity == 1 ? namedItem("fn", FunctionRegistry.FN_URI, local, 1,
                    (args, cc) -> {
                        if (focus != null && focus.dynamicEvaluation()) {
                            throw new DynamicError("XTDE3160", "fn:system-property() is not allowed in dynamic XPath evaluation");
                        }
                        return FunctionIntrospectionHelper.systemProperty(argAt(args, 0), inScopeNs, effCtrl);
                    }) : null;
            case "function-available" -> (arity == 1 || arity == 2) ? namedItem("fn", FunctionRegistry.FN_URI, local, arity,
                    (args, cc) -> {
                        if (focus != null && focus.dynamicEvaluation()) {
                            throw new DynamicError("XTDE3160", "fn:function-available() is not allowed in dynamic XPath evaluation");
                        }
                        Sequence arityArg = arity == 2 && args != null && args.size() >= 2 ? args.get(1) : null;
                        return BuiltInFunctions.functionAvailable(argAt(args, 0), arityArg, inScopeNs);
                    }) : null;
            case "concat" -> arity >= 2 ? namedItem("fn", FunctionRegistry.FN_URI, local, arity,
                    (args, cc) -> BuiltInFunctions.concat(args != null ? args.toArray(Sequence[]::new) : new Sequence[0])) : null;
            case "function-lookup" -> arity == 2 ? namedItem("fn", FunctionRegistry.FN_URI, local, 2, focus,
                    (args, cc) -> {
                        FocusSnapshot eff = isLookup ? ((cc instanceof FocusSnapshot fs) ? fs : focus) : focusFromCallContext(cc, focus);
                        return lookup(eff, argAt(args, 0), argAt(args, 1), inScopeNs);
                    }) : null;
            case "unparsed-text" -> (arity == 1 || arity == 2) ? namedItem("fn", FunctionRegistry.FN_URI, local, arity,
                    (args, cc) -> arity == 1
                            ? ContextFunctionRuntimeHelper.fnUnparsedText1(effCtrl, argAt(args, 0))
                            : ContextFunctionRuntimeHelper.fnUnparsedText2(effCtrl, argAt(args, 0), argAt(args, 1))) : null;
            case "unparsed-text-lines" -> (arity == 1 || arity == 2) ? namedItem("fn", FunctionRegistry.FN_URI, local, arity,
                    (args, cc) -> arity == 1
                            ? ContextFunctionRuntimeHelper.fnUnparsedTextLines1(effCtrl, argAt(args, 0))
                            : ContextFunctionRuntimeHelper.fnUnparsedTextLines2(effCtrl, argAt(args, 0), argAt(args, 1))) : null;
            case "unparsed-text-available" -> (arity == 1 || arity == 2) ? namedItem("fn", FunctionRegistry.FN_URI, local, arity,
                    (args, cc) -> arity == 1
                            ? ContextFunctionRuntimeHelper.fnUnparsedTextAvailable1(effCtrl, argAt(args, 0))
                            : ContextFunctionRuntimeHelper.fnUnparsedTextAvailable2(effCtrl, argAt(args, 0), argAt(args, 1))) : null;
            case "json-doc" -> (arity == 1 || arity == 2) ? namedItem("fn", FunctionRegistry.FN_URI, local, arity,
                    (args, cc) -> arity == 1
                            ? ContextFunctionRuntimeHelper.fnJsonDoc1(effCtrl, argAt(args, 0))
                            : ContextFunctionRuntimeHelper.fnJsonDoc2(effCtrl, argAt(args, 0), argAt(args, 1))) : null;
            case "serialize" -> (arity == 1 || arity == 2) ? namedItem("fn", FunctionRegistry.FN_URI, local, arity,
                    (args, cc) -> arity == 1
                            ? ContextFunctionRuntimeHelper.fnSerialize1(argAt(args, 0))
                            : ContextFunctionRuntimeHelper.fnSerialize2(argAt(args, 0), argAt(args, 1))) : null;
            case "stream-available" -> arity == 1 ? namedItem("fn", FunctionRegistry.FN_URI, local, 1,
                    (args, cc) -> ContextFunctionRuntimeHelper.fnStreamAvailable(effCtrl, argAt(args, 0))) : null;
            case "doc" -> arity == 1 ? namedItem("fn", FunctionRegistry.FN_URI, local, 1,
                    (args, cc) -> ContextFunctionRuntimeHelper.fnDoc(effCtrl, null, argAt(args, 0))) : null;
            case "doc-available" -> arity == 1 ? namedItem("fn", FunctionRegistry.FN_URI, local, 1,
                    (args, cc) -> ContextFunctionRuntimeHelper.fnDocAvailable(effCtrl, null, argAt(args, 0))) : null;
            case "document" -> (arity == 1 || arity == 2) ? namedItem("fn", FunctionRegistry.FN_URI, local, arity,
                    (args, cc) -> {
                        if (focus != null && focus.dynamicEvaluation()) {
                            throw new DynamicError("XTDE3160", "document() is not allowed in dynamic XPath evaluation");
                        }
                        return arity == 1
                                ? ContextFunctionRuntimeHelper.fnDocument1(effCtrl, null, argAt(args, 0))
                                : ContextFunctionRuntimeHelper.fnDocument2(effCtrl, null, argAt(args, 0), argAt(args, 1));
                    }) : null;
            case "base-uri" -> (!isLookup && arity == 1) ? namedItem("fn", FunctionRegistry.FN_URI, local, 1,
                    (args, cc) -> BuiltInFunctions.baseUri(argAt(args, 0))) : null;
            case "static-base-uri" -> (!isLookup && arity == 0) ? namedItem("fn", FunctionRegistry.FN_URI, local, 0,
                    (args, cc) -> {
                        String bu = focus != null && focus.baseUri() != null ? focus.baseUri() : DocumentRuntime.currentBaseUri(effCtrl);
                        return (bu != null && !bu.isEmpty()) ? de.lyca.dagny.runtime.xdm.AnyUriValue.of(bu) : Sequence.empty();
                    }) : null;
            case "node-name" -> (!isLookup && arity == 1) ? namedItem("fn", FunctionRegistry.FN_URI, local, 1,
                    (args, cc) -> BuiltInFunctions.nodeName(argAt(args, 0))) : null;
            case "document-uri" -> (!isLookup && arity == 1) ? namedItem("fn", FunctionRegistry.FN_URI, local, 1,
                    (args, cc) -> BuiltInFunctions.documentUri(argAt(args, 0))) : null;
            case "nilled" -> (!isLookup && arity == 1) ? namedItem("fn", FunctionRegistry.FN_URI, local, 1,
                    (args, cc) -> BuiltInFunctions.nilled(argAt(args, 0))) : null;
            case "root" -> (!isLookup && arity == 1) ? namedItem("fn", FunctionRegistry.FN_URI, local, 1,
                    (args, cc) -> BuiltInFunctions.root(argAt(args, 0))) : null;
            case "path" -> (!isLookup && arity == 1) ? namedItem("fn", FunctionRegistry.FN_URI, local, 1,
                    (args, cc) -> NodePathFunctions.path(argAt(args, 0))) : null;
            default -> null;
        };
    }

    private static FocusSnapshot focusFromCallContext(DynamicCallContext cc, FocusSnapshot fallback) {
        if (cc instanceof FocusSnapshot fs) {
            return fs;
        }
        if (cc instanceof FocusContextAdapter adapter) {
            return adapter.toFocusSnapshot();
        }
        Controller ctrl = fallback != null ? fallback.controller() : Controller.current();
        if (ctrl == null) {
            return fallback != null ? fallback.withoutFocus() : null;
        }
        return FocusSnapshot.capture(ctrl, null, NodeStore.NULL_NODE);
    }

    private static FocusSnapshot resolveEffectiveFocusForContextDependent(DynamicCallContext cc, FocusSnapshot captured) {
        if (captured != null && !captured.focusAbsent()) {
            if (captured.store() != null && captured.contextNode() == captured.store().getDocumentNode()) {
                FocusSnapshot callSite = null;
                if (cc instanceof FocusSnapshot fs) {
                    callSite = fs;
                } else if (cc instanceof FocusContextAdapter adapter) {
                    callSite = adapter.toFocusSnapshot();
                }
                if (callSite != null && !callSite.focusAbsent()
                        && callSite.store() == captured.store()
                        && callSite.contextNode() >= 0
                        && callSite.contextNode() != captured.contextNode()) {
                    int curNode = callSite.currentNode();
                    if (curNode == callSite.contextNode()) {
                        int parent = callSite.store().getParent(callSite.contextNode());
                        if (parent >= 0 && parent != captured.contextNode()) {
                            curNode = parent;
                        }
                    }
                    return new FocusSnapshot(callSite.controller(), callSite.store(), callSite.contextNode(),
                            callSite.contextItem(), callSite.position(), callSite.size(),
                            callSite.explicitPosition(), false, callSite.dynamicEvaluation(),
                            callSite.baseUri(), callSite.currentItem(), curNode);
                }
            }
            return captured;
        }
        return focusFromCallContext(cc, captured);
    }

    private static NodeItem requireFocusNodeItem(Item ci, String fnName, String absentCode) {
        if (ci == null) throw new DynamicError(absentCode, "Context item is absent for " + fnName);
        if (ci instanceof NodeItem ni) return ni;
        if (ci instanceof StreamedNodeItem sni) return sni.snapshot();
        throw new TypeError("XPTY0004", "Context item for " + fnName + " is not a node");
    }

    private static Sequence argAt(List<Sequence> args, int idx) {
        return (args != null && idx < args.size() && args.get(idx) != null) ? args.get(idx) : Sequence.empty();
    }

    private static String resolvePrefix(String prefix, Map<String, String> inScopeNs, Controller ctrl) {
        String uri = inScopeNs != null ? inScopeNs.get(prefix) : null;
        if (uri == null && ctrl != null && ctrl.stylesheetNamespaces() != null) {
            uri = ctrl.stylesheetNamespaces().get(prefix);
        }
        return uri != null ? uri : resolveStandardPrefix(prefix);
    }

    private static String resolveStandardPrefix(String prefix) {
        if (prefix == null) return null;
        return switch (prefix) {
            case "xsl" -> XSL_URI;
            case "fn", "xpath" -> FunctionRegistry.FN_URI;
            case "math" -> FunctionRegistry.MATH_URI;
            case "map" -> FunctionRegistry.MAP_URI;
            case "array" -> FunctionRegistry.ARRAY_URI;
            case "xs" -> FunctionRegistry.XS_URI;
            default -> null;
        };
    }

    private static String canonicalStandardUri(String uri, String prefix) {
        if (uri == null || uri.isEmpty()) {
            String std = resolveStandardPrefix(prefix);
            return std != null ? std : FunctionRegistry.FN_URI;
        }
        if ("math".equals(prefix) || FunctionRegistry.MATH_URI.equals(uri)) return FunctionRegistry.MATH_URI;
        if ("map".equals(prefix) || FunctionRegistry.MAP_URI.equals(uri)) return FunctionRegistry.MAP_URI;
        if ("array".equals(prefix) || FunctionRegistry.ARRAY_URI.equals(uri)) return FunctionRegistry.ARRAY_URI;
        if ("xs".equals(prefix) || FunctionRegistry.XS_URI.equals(uri)) return FunctionRegistry.XS_URI;
        return uri;
    }

    public static FunctionDefinition findUserFunction(Controller ctrl, String uri, String local, String rawName, int arity) {
        return findUserFunction(ctrl, uri, local, rawName, arity, false);
    }

    private static FunctionDefinition findUserFunction(Controller ctrl, String uri, String local, String rawName, int arity, boolean enforcePackageVisibility) {
        if (ctrl == null || local == null) {
            return null;
        }
        String effUri = uri != null ? uri : "";
        FunctionDefinition f = ctrl.activeFunctions().get("Q{" + effUri + "}" + local + "#" + arity);
        if (f != null) return (!enforcePackageVisibility || isFunctionVisibleInPackage(ctrl, f)) ? f : null;
        f = ctrl.activeFunctions().get(local + "#" + arity);
        if (f != null) {
            String fUri = f.namespaceUri() != null ? f.namespaceUri() : "";
            if (effUri.equals(fUri)) return (!enforcePackageVisibility || isFunctionVisibleInPackage(ctrl, f)) ? f : null;
        }
        if (rawName != null) {
            f = ctrl.activeFunctions().get(rawName + "#" + arity);
            if (f != null) return f;
            if (rawName.startsWith("Q{") && rawName.contains("}")) {
                f = ctrl.activeFunctions().get(rawName.substring(rawName.indexOf('}') + 1) + "#" + arity);
                if (f != null) return f;
            } else if (rawName.contains(":")) {
                f = ctrl.activeFunctions().get(rawName.substring(rawName.indexOf(':') + 1) + "#" + arity);
                if (f != null) return f;
            }
        }
        return null;
    }

    private static boolean isFunctionVisibleInPackage(Controller ctrl, FunctionDefinition f) {
        if (f instanceof ExecutableFunction ef && ctrl.exec() != null) {
            Object fnPkg = ctrl.exec().getFunctionPackage(ef.index());
            Object callerPkg = ctrl.currentPackageStylesheet();
            if (fnPkg != null && !Objects.equals(callerPkg, fnPkg)) {
                String vis = f.visibility();
                String declVis = f.declaredVisibility();
                if ("hidden".equals(vis) || "abstract".equals(vis)) return false;
                if ("private".equals(vis) && "private".equals(declVis)) return false;
            }
        }
        return true;
    }

    @FunctionalInterface
    private interface ContextAwareFn {
        Sequence call(List<Sequence> args, DynamicCallContext callContext);
    }

    private static void collectFromFocusSnapshot(FocusSnapshot focus, Set<NodeStore> out, Set<Object> visited) {
        if (focus == null || out == null || visited == null) {
            return;
        }
        if (focus.store() != null) {
            out.add(focus.store());
        }
        if (focus.contextItem() != null) {
            TransformResourceTracker.collectFromSequence(focus.contextItem(), out, visited);
        }
        if (focus.currentItem() != null) {
            TransformResourceTracker.collectFromSequence(focus.currentItem(), out, visited);
        }
    }

    private static FunctionItem namedItem(String prefix, String uri, String local, int arity, ContextAwareFn body) {
        return namedItem(prefix, uri, local, arity, null, body);
    }

    private static FunctionItem namedItem(String prefix, String uri, String local, int arity,
                                          FocusSnapshot capturedFocus, ContextAwareFn body) {
        BuiltinFunctionSignatures.Signature sig = BuiltinFunctionSignatures.lookup(uri, local, arity);
        return new FunctionItem() {
            @Override public Sequence invoke(List<Sequence> args) { return invoke(args, null); }
            @Override public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) { return body.call(args, callContext); }
            @Override public int arity() { return arity; }
            @Override public QNameValue functionName() { return QNameValue.of(prefix, uri, local); }
            @Override public List<SequenceType> parameterTypes() { return sig != null ? sig.paramTypes() : null; }
            @Override public SequenceType returnType() { return sig != null ? sig.returnType() : null; }
            @Override
            public void collectRetainedNodeStores(Set<NodeStore> out, Set<Object> visited) {
                collectFromFocusSnapshot(capturedFocus, out, visited);
            }
        };
    }

    private static FunctionItem wrapBuiltin(String prefix, String uri, String local, int arity, XPathFunction builtin, Controller ctrl) {
        return namedItem(prefix, uri, local, arity, (args, cc) -> {
            if (args != null && args.size() != arity) {
                throw new TypeError("XPTY0004", "Expected " + arity + " arguments, got " + args.size());
            }
            return callWithCtrl(ctrl, builtin, args != null ? args.toArray(Sequence[]::new) : new Sequence[0]);
        });
    }

    private static Sequence callWithCtrl(Controller ctrl, XPathFunction builtin, Sequence[] argArray) {
        if (!Controller.CURRENT.isBound() && ctrl != null) {
            try {
                return ScopedValue.where(Controller.CURRENT, ctrl).call(() -> builtin.call(argArray));
            } catch (RuntimeException e) { throw e; }
            catch (Exception e) { throw new DynamicError("FOER0000", e.getMessage(), e); }
        }
        return builtin.call(argArray);
    }

    private static FunctionItem wrapUserFunction(FunctionDefinition fDef, String prefix, int arity, FocusSnapshot focus) {
        String fName = fDef.name();
        String fPrefix = (prefix != null && !prefix.isEmpty()) ? prefix
                : (fName.contains(":") ? fName.substring(0, fName.indexOf(':')) : "");
        String fNs = fDef.namespaceUri() != null ? fDef.namespaceUri() : "";
        String fLocal = TransformFunctionHelper.extractLocal(fName);
        return new FunctionItem() {
            @Override public Sequence invoke(List<Sequence> args) { return invoke(args, null); }
            @Override public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                if ("abstract".equals(fDef.visibility())) {
                    throw new DynamicError("XTDE3052", "Cannot invoke abstract function: " + fName + "#" + arity);
                }
                Controller eff = focus != null && focus.controller() != null ? focus.controller() : Controller.current();
                if (eff != null) eff.pushCurrentItemBarrier();
                try {
                    return fDef.invoke(null, NodeStore.NULL_NODE, args, eff);
                } finally {
                    if (eff != null) eff.popPinnedCurrent();
                }
            }
            @Override public int arity() { return arity; }
            @Override public QNameValue functionName() { return QNameValue.of(fPrefix, fNs, fLocal); }
            @Override public List<SequenceType> parameterTypes() { return fDef.parameterTypes(); }
            @Override public SequenceType returnType() { return fDef.returnType() != null ? fDef.returnType() : SequenceType.ANY; }
        };
    }
}
