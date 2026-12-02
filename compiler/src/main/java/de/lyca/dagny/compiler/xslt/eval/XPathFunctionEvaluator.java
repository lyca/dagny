// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.fn.XPathFunction;
import de.lyca.dagny.runtime.transform.FunctionDefinition;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class XPathFunctionEvaluator {

    private XPathFunctionEvaluator() {}

    static Map<String, String> resolveInScopeNamespaces(Map<String, String> exprNamespaces, DynamicContext ctx) {
        if (exprNamespaces != null && !exprNamespaces.isEmpty()) {
            return exprNamespaces;
        }
        if (ctx != null && ctx.inScopeNamespaces() != null) {
            return ctx.inScopeNamespaces();
        }
        de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = XPathFunctionHelper.getCurrentStylesheet();
        return sheet != null ? sheet.namespaces() : null;
    }

    private static String resolveNamespaceUri(FunctionCallExpr fn) {
        String prefix = fn.prefix();
        String uri = fn.namespaceUri();
        if (uri == null && prefix != null && !prefix.isEmpty()) {
            de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = XPathFunctionHelper.getCurrentStylesheet();
            if (sheet != null && sheet.namespaces() != null) {
                uri = sheet.namespaces().get(prefix);
            }
        }
        return uri;
    }

    static Sequence evalFunction(FunctionCallExpr fn, DynamicContext ctx) {
        for (XPathNode argNode : fn.arguments()) {
            if (argNode instanceof ArgumentPlaceholder) {
                return XPathHofEvaluator.evalPartialStaticFunction(fn, ctx);
            }
        }

        String prefix = fn.prefix();
        String uri = resolveNamespaceUri(fn);
        boolean noOrFnUri = uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri);
        boolean isFn = noOrFnUri && (prefix == null || prefix.isEmpty() || "fn".equals(prefix) || FunctionRegistry.FN_URI.equals(uri));
        boolean isFnOrXpath = isFn || (noOrFnUri && "xpath".equals(prefix));
        boolean isFnOrXsl = isFn || ("xsl".equals(prefix) && (uri == null || uri.isEmpty() || "http://www.w3.org/1999/XSL/Transform".equals(uri)));

        Sequence special = XPathContextFunctionEvaluator.evalContextOrXsltFunction(fn, isFn, isFnOrXpath, isFnOrXsl, ctx);
        if (special != null) {
            return special;
        }

        List<Sequence> argValues = new ArrayList<>(fn.arguments().size());
        for (XPathNode arg : fn.arguments()) {
            argValues.add(XPathEvaluator.eval(arg, ctx));
        }

        return dispatchFunction(prefix, uri, fn.localName(), argValues, ctx, true);
    }

    static Sequence evalArrow(XPathNode target, FunctionCallExpr fn, DynamicContext ctx) {
        Sequence targetSeq = XPathEvaluator.eval(target, ctx);
        List<Sequence> allArgs = new ArrayList<>(fn.arguments().size() + 1);
        allArgs.add(targetSeq);
        for (XPathNode argNode : fn.arguments()) {
            allArgs.add(XPathEvaluator.eval(argNode, ctx));
        }
        String prefix = fn.prefix();
        String uri = resolveNamespaceUri(fn);
        boolean isFnNs = (prefix == null || prefix.isEmpty() || "fn".equals(prefix) || FunctionRegistry.FN_URI.equals(uri))
                && (uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri));
        if (isFnNs && "system-property".equals(fn.localName()) && allArgs.size() == 1) {
            if (ctx.isDynamicEvaluation()) {
                throw new XsltDynamicError("XTDE3160", "fn:system-property() is not allowed in dynamic XPath evaluation");
            }
            return de.lyca.dagny.runtime.transform.ContextFunctionRuntimeHelper.fnSystemProperty(
                    ctx.controller(), allArgs.get(0), resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx));
        }
        if (isFnNs && "function-available".equals(fn.localName()) && (allArgs.size() == 1 || allArgs.size() == 2)) {
            if (ctx.isDynamicEvaluation()) {
                throw new XsltDynamicError("XTDE3160", "fn:function-available() is not allowed in dynamic XPath evaluation");
            }
            return BuiltInFunctions.functionAvailable(allArgs.get(0), allArgs.size() == 2 ? allArgs.get(1) : null,
                    resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx));
        }
        if (isFnNs && "element-available".equals(fn.localName()) && allArgs.size() == 1) {
            if (ctx.isDynamicEvaluation()) {
                throw new XsltDynamicError("XTDE3160", "fn:element-available() is not allowed in dynamic XPath evaluation");
            }
            return BuiltInFunctions.elementAvailable(allArgs.get(0), resolveInScopeNamespaces(fn.inScopeNamespaces(), ctx));
        }
        return dispatchFunction(prefix, uri, fn.localName(), allArgs, ctx, false);
    }

    private static Sequence dispatchFunction(String prefix, String uri, String localName,
                                             List<Sequence> argValues, DynamicContext ctx, boolean throwOnUnknown) {
        XPathFunction func = null;
        if (uri != null) {
            func = XPathEvaluator.FUNCTIONS.lookup(uri, localName, argValues.size());
        }
        if (func == null && (uri == null || uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri))
                && (prefix == null || prefix.isEmpty() || "fn".equals(prefix) || FunctionRegistry.FN_URI.equals(uri))) {
            func = XPathEvaluator.FUNCTIONS.lookup(FunctionRegistry.FN_URI, localName, argValues.size());
        }
        if (func == null && prefix != null && !prefix.isEmpty()) {
            func = XPathEvaluator.FUNCTIONS.lookup(prefix, localName, argValues.size());
        }
        if (func != null) {
            return func.call(argValues.toArray(new Sequence[0]));
        }

        if (uri != null) {
            FunctionDefinition fDef = XPathFunctionHelper.getFunctionByQName(uri, localName, argValues.size());
            if (fDef != null) {
                return XPathFunctionHelper.invokeFunction(fDef, ctx.store(), ctx.contextNode(), argValues, ctx.controller());
            }
        }

        String fullFuncName = (prefix != null && !prefix.isEmpty())
                ? prefix + ":" + localName
                : (uri != null && !uri.isEmpty() ? "Q{" + uri + "}" + localName : localName);
        if (XPathFunctionHelper.hasFunction(fullFuncName, argValues.size())) {
            return XPathFunctionHelper.executeFunction(ctx.store(), ctx.contextNode(), fullFuncName, argValues);
        }
        if (XPathFunctionHelper.hasFunction(localName, argValues.size())) {
            return XPathFunctionHelper.executeFunction(ctx.store(), ctx.contextNode(), localName, argValues);
        }

        if (!throwOnUnknown) {
            return Sequence.empty();
        }

        boolean bc = (ctx.controller() != null && !ctx.controller().backwardsCompatibleStack().isEmpty())
                ? ctx.controller().backwardsCompatibleStack().peek()
                : TransformRuntime.isCurrentBackwardsCompatible();
        if (bc && uri != null && !uri.isEmpty()) {
            throw new XsltDynamicError("XTDE1425", "Extension function not available in backwards-compatible mode: " + fullFuncName);
        }

        throw new XsltStaticError("XPST0017", "Unknown function: " + fullFuncName + "#" + argValues.size());
    }
}
