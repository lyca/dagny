// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.FunctionDefinition;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;

/**
 * Resolves and dispatches stylesheet context and user-defined XSLT functions during XPath evaluation.
 */
public final class XPathFunctionHelper {

    private XPathFunctionHelper() {}

    public static Stylesheet getCurrentStylesheet() {
        Controller ctrl = Controller.current();
        if (ctrl != null) {
            if (ctrl.getExecutable() != null && ctrl.getExecutable().stylesheet() instanceof Stylesheet ss) {
                return ss;
            }
            Object att = ctrl.getAttachment("stylesheet");
            if (att instanceof Stylesheet ss) {
                return ss;
            }
        }
        return null;
    }

    public static boolean hasFunction(String name, int arity) {
        Controller ctrl = Controller.current();
        if (ctrl == null || !ctrl.hasActiveFunctions()) return false;
        if (ctrl.activeFunctions().containsKey(name + "#" + arity)) return true;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                return ctrl.activeFunctions().containsKey(name.substring(close + 1) + "#" + arity);
            }
        } else if (name.contains(":")) {
            return ctrl.activeFunctions().containsKey(name.substring(name.indexOf(':') + 1) + "#" + arity);
        }
        return false;
    }

    public static FunctionDefinition getFunction(String name, int arity) {
        Controller ctrl = Controller.current();
        if (ctrl == null || !ctrl.hasActiveFunctions()) return null;
        FunctionDefinition f = ctrl.activeFunctions().get(name + "#" + arity);
        if (f != null) return f;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                return ctrl.activeFunctions().get(name.substring(close + 1) + "#" + arity);
            }
        } else if (name.contains(":")) {
            return ctrl.activeFunctions().get(name.substring(name.indexOf(':') + 1) + "#" + arity);
        }
        return null;
    }

    public static FunctionDefinition getFunctionByQName(String uri, String local, int arity) {
        return TransformRuntime.getFunctionByQName(uri, local, arity);
    }

    public static Sequence invokeFunction(FunctionDefinition func, NodeStore store, int contextNode, List<Sequence> args, Controller ctrl) {
        if (func == null) {
            return Sequence.empty();
        }
        if ("abstract".equals(func.visibility())) {
            throw new DynamicError("XTDE3052", "Cannot invoke abstract function: " + func.name() + "#" + func.arity());
        }
        Controller eff = ctrl != null ? ctrl : Controller.current();
        if (eff != null) eff.pushCurrentItemBarrier();
        try {
            return func.invoke(store, contextNode, args, eff);
        } finally {
            if (eff != null) eff.popPinnedCurrent();
        }
    }

    public static Sequence executeFunction(NodeStore store, int contextNode, String name, List<Sequence> args) {
        return TransformRuntime.executeFunction(store, contextNode, name, args);
    }
}
