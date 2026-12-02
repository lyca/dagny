// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.function.BiFunction;

import static de.lyca.dagny.runtime.transform.TransformRuntime.getController;
import static de.lyca.dagny.runtime.transform.TypeValidator.validateAndCoerce;

public final class ParamAndVariableHelper {

    private ParamAndVariableHelper() {}

    public static final Controller.VariableBinder VARIABLE_BINDER = new Controller.VariableBinder() {
        @Override
        public void bindVariable(Controller ctrl, NodeStore store, int contextNode, String name, Object ast, String asTypeStr) {
            if (!shouldEvaluateVariable(ctrl, name)) {
                return;
            }
            try {
                Sequence val = (ast != null)
                        ? ctrl.evalSequence(store, contextNode, ast)
                        : (asTypeStr != null ? Sequence.empty() : StringValue.EMPTY);
                bindEvaluatedVariable(ctrl, name, val, asTypeStr);
            } catch (Throwable t) {
                handleVariableEvaluationError(ctrl, name, t);
            } finally {
                finishVariableEvaluation(ctrl, name);
            }
        }

        @Override
        public void bindVariableLiteral(Controller ctrl, String name, String text, String asTypeStr) {
            bindVariableLiteral(ctrl, -1, name, text, asTypeStr);
        }

        @Override
        public void bindVariableLiteral(Controller ctrl, int slotIndex, String name, String text, String asTypeStr) {
            boolean isGlobal = slotIndex < 0 && ctrl.currentFrame() == ctrl.globalFrame();
            if (isGlobal && ctrl.globalFrame().getVariable(name) != null) {
                return;
            }
            Sequence captured = ctrl.lastCapturedSequence();
            ctrl.setLastCapturedSequence(null);
            try {
                Sequence val;
                if (captured != null) {
                    val = captured;
                } else {
                    val = TransformCaptureParamHelper.createLiteralValue(ctrl, text, asTypeStr);
                }
                if (asTypeStr != null) {
                    val = validateAndCoerce(name, val, asTypeStr, "XTTE0570");
                }
                bindSlotOrName(ctrl, slotIndex, name, val);
            } catch (XsltDynamicError e) {
                boolean declaredOutsideTry = isGlobal || ctrl.tryScopeStack().isEmpty();
                if (declaredOutsideTry) {
                    e.setCatchable(false);
                }
                TransformRuntime.ErrorSequence errSeq = new TransformRuntime.ErrorSequence(name, e);
                bindSlotOrName(ctrl, slotIndex, name, errSeq);
            }
        }
    };

    private static void bindSlotOrName(Controller ctrl, int slotIndex, String name, Sequence val) {
        if (slotIndex >= 0) {
            ctrl.currentFrame().setSlot(slotIndex, val);
        } else {
            ctrl.currentFrame().setVariable(name, val);
        }
    }

    public static boolean shouldEvaluateVariable(Controller ctrl, String name) {
        boolean isGlobal = ctrl.currentFrame() == ctrl.globalFrame();
        if (isGlobal) {
            if (ctrl.globalFrame().getVariable(name) != null) {
                return false;
            }
            if (!ctrl.currentlyEvaluatingVariables().add(name)) {
                throw new XsltDynamicError("XTDE0640", "Circular variable dependency: $" + name);
            }
        }
        return true;
    }

    public static void bindEvaluatedVariable(Controller ctrl, String name, Sequence val, String asTypeStr) {
        bindEvaluatedVariable(ctrl, -1, name, val, asTypeStr);
    }

    public static void bindEvaluatedVariable(Controller ctrl, int slotIndex, String name, Sequence val, String asTypeStr) {
        if (val == null) {
            val = (asTypeStr != null) ? Sequence.empty() : StringValue.EMPTY;
        }
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0570");
        }
        bindSlotOrName(ctrl, slotIndex, name, val);
    }

    public static void handleVariableEvaluationError(Controller ctrl, String name, Throwable t) {
        handleVariableEvaluationError(ctrl, -1, name, t);
    }

    public static void handleVariableEvaluationError(Controller ctrl, int slotIndex, String name, Throwable t) {
        boolean isGlobal = slotIndex < 0 && ctrl.currentFrame() == ctrl.globalFrame();
        try {
            if (t instanceof Error err) {
                throw err;
            }
            if (t instanceof XsltException e) {
                if (("XTDE0640".equals(e.errorCode()) && isGlobal)
                        || e instanceof de.lyca.dagny.runtime.error.StaticError
                        || (e.errorCode() != null && (e.errorCode().startsWith("XPST") || e.errorCode().startsWith("XTSE")))) {
                    throw e;
                }
                boolean declaredOutsideTry = isGlobal || ctrl.tryScopeStack().isEmpty();
                if (declaredOutsideTry) {
                    e.setCatchable(false);
                }
                XsltDynamicError xde = (e instanceof XsltDynamicError err) ? err : new XsltDynamicError(e.errorCode(), e.getMessage(), e);
                if (declaredOutsideTry) {
                    xde.setCatchable(false);
                }
                bindSlotOrName(ctrl, slotIndex, name, new TransformRuntime.ErrorSequence(name, xde));
            } else {
                boolean declaredOutsideTry = isGlobal || ctrl.tryScopeStack().isEmpty();
                XsltDynamicError de = new XsltDynamicError("FOER0000", t.getMessage(), t);
                if (declaredOutsideTry) {
                    de.setCatchable(false);
                }
                bindSlotOrName(ctrl, slotIndex, name, new TransformRuntime.ErrorSequence(name, de));
            }
        } finally {
            if (isGlobal) {
                ctrl.currentlyEvaluatingVariables().remove(name);
            }
        }
    }

    public static void finishVariableEvaluation(Controller ctrl, String name) {
        if (ctrl.currentFrame() == ctrl.globalFrame()) {
            ctrl.currentlyEvaluatingVariables().remove(name);
        }
    }

    public static void passParam(NodeStore store, int contextNode, String name, Object selectAst, String asTypeStr) {
        Sequence val = selectAst != null ? getController().evalSequence(store, contextNode, selectAst) : Sequence.empty();
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr);
        }
        getController().pendingParamsStack().peek().put(name, val);
    }

    public static void passParamLiteral(String name, String text, String asTypeStr) {
        Sequence val = TransformCaptureParamHelper.createLiteralValue(getController(), text, asTypeStr);
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr);
        }
        getController().pendingParamsStack().peek().put(name, val);
    }

    public static void passParamValue(String name, Sequence val, String asTypeStr) {
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr);
        }
        getController().pendingParamsStack().peek().put(name, val);
    }

    public static void passParamBody(NodeStore store, int contextNode, String name, BiFunction<NodeStore, Integer, Sequence> producer, String asTypeStr) {
        Sequence val = producer != null ? producer.apply(store, contextNode) : Sequence.empty();
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        }
        getController().pendingParamsStack().peek().put(name, val);
    }

    public static void pushTunnelParams() {
        Deque<Map<String, Sequence>> stack = getController().tunnelStack();
        Map<String, Sequence> current = stack.isEmpty() ? Collections.emptyMap() : stack.peek();
        stack.push(new HashMap<>(current));
    }

    public static void popTunnelParams() {
        Deque<Map<String, Sequence>> stack = getController().tunnelStack();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    public static void passTunnelParam(NodeStore store, int contextNode, String name, Object selectAst, String asTypeStr) {
        Sequence val = selectAst != null ? getController().evalSequence(store, contextNode, selectAst) : Sequence.empty();
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr);
        }
        getController().tunnelStack().peek().put(name, val);
    }

    public static void passTunnelParamLiteral(String name, String text, String asTypeStr) {
        Sequence val = TransformCaptureParamHelper.createLiteralValue(getController(), text, asTypeStr);
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr);
        }
        getController().tunnelStack().peek().put(name, val);
    }

    public static void passTunnelParamValue(String name, Sequence val, String asTypeStr) {
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr);
        }
        getController().tunnelStack().peek().put(name, val);
    }

    public static void passTunnelParamBody(NodeStore store, int contextNode, String name, BiFunction<NodeStore, Integer, Sequence> producer, String asTypeStr) {
        Sequence val = producer != null ? producer.apply(store, contextNode) : Sequence.empty();
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        }
        getController().tunnelStack().peek().put(name, val);
    }

    public static void bindTunnelParam(NodeStore store, int contextNode, String name, Object defaultSelectAst, String asTypeStr) {
        Controller ctrl = getController();
        Sequence val = ctrl.tunnelStack().peek().get(name);
        boolean supplied = val != null;
        if (!supplied) {
            val = defaultSelectAst != null ? ctrl.evalSequence(store, contextNode, defaultSelectAst) : Sequence.empty();
        }
        if (asTypeStr != null) {
            String errCode = (!supplied && defaultSelectAst == null) ? "XTDE0700" : "XTTE0590";
            val = validateAndCoerce(name, val, asTypeStr, errCode);
        }
        ctrl.currentFrame().setVariable(name, val);
    }

    public static void bindTunnelParamLiteral(String name, String text, String asTypeStr) {
        Controller ctrl = getController();
        Sequence val = ctrl.tunnelStack().peek().get(name);
        boolean supplied = val != null;
        if (!supplied) {
            Sequence captured = ctrl.lastCapturedSequence();
            ctrl.setLastCapturedSequence(null);
            val = captured != null ? captured : TransformCaptureParamHelper.createLiteralValue(ctrl, text, asTypeStr);
        }
        if (asTypeStr != null) {
            String errCode = (!supplied && (text == null || text.isEmpty())) ? "XTDE0700" : "XTTE0590";
            val = validateAndCoerce(name, val, asTypeStr, errCode);
        }
        ctrl.currentFrame().setVariable(name, val);
    }

    public static boolean isParamBound(String name) {
        return getController().currentFrame().getParam(name) != null;
    }

    public static boolean isTunnelParamBound(String name) {
        Controller ctrl = getController();
        if (ctrl.tunnelStack().peek().containsKey(name)) return true;
        return ctrl.currentFrame() != null && ctrl.currentFrame().getTunnelParam(name) != null;
    }

    public static void checkRequiredParam(String name) {
        if (!isParamBound(name)) {
            throw new XsltDynamicError("XTDE0700", "Missing required parameter: " + name);
        }
    }

    public static void checkRequiredTunnelParam(String name) {
        if (!isTunnelParamBound(name)) {
            throw new XsltDynamicError("XTDE0700", "Missing required tunnel parameter: " + name);
        }
    }

    public static void startEvaluatingVariable(String name) {
        if (!getController().currentlyEvaluatingVariables().add(name)) {
            throw new XsltDynamicError("XTDE0640", "Circular variable dependency: $" + name);
        }
    }

    public static void finishEvaluatingVariable(String name) {
        getController().currentlyEvaluatingVariables().remove(name);
    }

    public static boolean isVariableEvaluating(String name) {
        Controller ctrl = Controller.current();
        return ctrl != null && ctrl.currentlyEvaluatingVariables().contains(name);
    }

    public static String currentlyEvaluatingVariable() {
        LinkedHashSet<String> vars = getController().currentlyEvaluatingVariables();
        return vars.isEmpty() ? null : vars.getLast();
    }
}
