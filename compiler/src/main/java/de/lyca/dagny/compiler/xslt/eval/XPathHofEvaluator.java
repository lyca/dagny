// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.FunctionLookupRuntimeHelper;
import de.lyca.dagny.runtime.transform.HofRuntimeHelper;
import de.lyca.dagny.runtime.transform.TransformResourceTracker;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.DynamicCallContext;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Package-private evaluator for XPath 3.1 Higher-Order Function AST nodes
 * (inline functions, named function references, dynamic calls, and partial application).
 */
final class XPathHofEvaluator {

    private XPathHofEvaluator() {}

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
                List<Integer> paramSlots = inlineFn.paramSlots();
                if (paramSlots != null && !paramSlots.isEmpty()) {
                    int maxSlot = -1;
                    for (int s : paramSlots) {
                        if (s > maxSlot) maxSlot = s;
                    }
                    if (maxSlot >= 0) {
                        if (localSlots == null) {
                            localSlots = new Sequence[maxSlot + 1];
                        } else if (maxSlot >= localSlots.length) {
                            localSlots = Arrays.copyOf(localSlots, maxSlot + 1);
                        }
                    }
                }
                for (int i = 0; i < inlineFn.paramNames().size(); i++) {
                    String paramName = inlineFn.paramNames().get(i);
                    Sequence argVal = (args != null && i < args.size()) ? args.get(i) : Sequence.empty();
                    if (inlineFn.paramTypes() != null && i < inlineFn.paramTypes().size()) {
                        SequenceType pt = inlineFn.paramTypes().get(i);
                        if (pt != null) {
                            argVal = TypeValidator.validateAndCoerceFunctionParam("parameter $" + paramName, argVal, pt);
                        }
                    }
                    if (paramSlots != null && i < paramSlots.size()) {
                        int slot = paramSlots.get(i);
                        if (slot >= 0 && localSlots != null) {
                            localSlots[slot] = argVal;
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
                return inlineFn.paramTypes() != null ? inlineFn.paramTypes() : List.of();
            }

            @Override
            public SequenceType returnType() {
                return inlineFn.returnType() != null ? inlineFn.returnType() : SequenceType.ITEM_STAR;
            }

            @Override
            public void collectRetainedNodeStores(Set<NodeStore> out, Set<Object> visited) {
                if (out == null || visited == null) {
                    return;
                }
                if (capturedSlots != null) {
                    for (Sequence slot : capturedSlots) {
                        TransformResourceTracker.collectFromSequence(slot, out, visited);
                    }
                }
                for (Sequence val : capturedVars.values()) {
                    TransformResourceTracker.collectFromSequence(val, out, visited);
                }
            }
        };
    }

    static FunctionItem evalNamedFunctionRef(NamedFunctionRefExpr namedRef, DynamicContext ctx) {
        FunctionLookupRuntimeHelper.FocusSnapshot focus = ctx != null
                ? ctx.toFocusSnapshot()
                : FunctionLookupRuntimeHelper.FocusSnapshot.capture(null, null, NodeStore.NULL_NODE);
        Map<String, String> resolvedNs = XPathFunctionEvaluator.resolveInScopeNamespaces(namedRef.inScopeNamespaces(), ctx);
        return FunctionLookupRuntimeHelper.resolveNamedRef(focus, namedRef.functionName(), namedRef.arity(), resolvedNs);
    }

    static Sequence evalDynamicFunctionCall(DynamicFunctionCallExpr dynCall, DynamicContext ctx) {
        Sequence targetSeq = XPathEvaluator.eval(dynCall.functionExpr(), ctx);
        List<XPathNode> argNodes = dynCall.arguments();
        boolean isPartial = false;
        for (XPathNode argNode : argNodes) {
            if (argNode instanceof ArgumentPlaceholder) {
                isPartial = true;
                break;
            }
        }
        FunctionItem fn = HofRuntimeHelper.requireCallable(targetSeq, argNodes.size(), isPartial);
        Sequence[] args = new Sequence[argNodes.size()];
        for (int i = 0; i < argNodes.size(); i++) {
            XPathNode argNode = argNodes.get(i);
            if (!(argNode instanceof ArgumentPlaceholder)) {
                args[i] = XPathEvaluator.eval(argNode, ctx);
            }
        }
        return isPartial
                ? HofRuntimeHelper.partialApply(fn, args)
                : HofRuntimeHelper.invokeCallable(ctx, fn, args);
    }

    static Sequence evalPartialStaticFunction(FunctionCallExpr fn, DynamicContext ctx) {
        List<XPathNode> argNodes = fn.arguments();
        Sequence[] stagedArgs = new Sequence[argNodes.size()];
        for (int i = 0; i < argNodes.size(); i++) {
            XPathNode argNode = argNodes.get(i);
            stagedArgs[i] = (argNode instanceof ArgumentPlaceholder)
                    ? null
                    : XPathEvaluator.eval(argNode, ctx);
        }
        String fnName;
        if (fn.namespaceUri() != null && !fn.namespaceUri().isEmpty()) {
            fnName = "Q{" + fn.namespaceUri() + "}" + fn.localName();
        } else if (fn.prefix() != null && !fn.prefix().isEmpty()) {
            fnName = fn.prefix() + ":" + fn.localName();
        } else {
            fnName = fn.localName();
        }
        Map<String, String> resolvedNs = XPathFunctionEvaluator.resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx);
        FunctionLookupRuntimeHelper.FocusSnapshot focus = ctx != null
                ? ctx.toFocusSnapshot()
                : FunctionLookupRuntimeHelper.FocusSnapshot.capture(null, null, NodeStore.NULL_NODE);
        return HofRuntimeHelper.partialNamedRef(focus, fnName, stagedArgs, resolvedNs);
    }
}
