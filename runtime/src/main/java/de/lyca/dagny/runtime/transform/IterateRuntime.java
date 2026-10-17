package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.HashMap;
import java.util.Map;

public final class IterateRuntime {
    private IterateRuntime() {}

    public static void pushIterateScope(Controller ctrl) {
        ctrl.iterateStack().push(new HashMap<String, Sequence>());
    }

    public static void popIterateScope(Controller ctrl) {
        if (!ctrl.iterateStack().isEmpty()) {
            ctrl.iterateStack().pop();
        }
    }

    @SuppressWarnings("unchecked")
    public static void bindIterateParam(Controller ctrl, NodeStore store, int contextNode, String name, Object ast, String asTypeStr) {
        Sequence val = ast != null ? ctrl.evalSequence(store, contextNode, ast) : Sequence.empty();
        if (asTypeStr != null) {
            val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        }
        ctrl.currentFrame().setVariable(name, val);
        Map<String, Sequence> scope = (Map<String, Sequence>) ctrl.iterateStack().peek();
        if (scope != null) scope.put(name, val);
    }

    @SuppressWarnings("unchecked")
    public static void bindIterateParamLiteral(Controller ctrl, String name, String value, String asTypeStr) {
        Sequence val;
        if (value == null && asTypeStr != null) {
            val = Sequence.empty();
        } else {
            val = TransformInstructionHelper.createLiteralValue(ctrl, value, asTypeStr);
        }
        if (asTypeStr != null) {
            val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        }
        ctrl.currentFrame().setVariable(name, val);
        Map<String, Sequence> scope = (Map<String, Sequence>) ctrl.iterateStack().peek();
        if (scope != null) scope.put(name, val);
    }

    @SuppressWarnings("unchecked")
    public static void setNextIterateParam(Controller ctrl, NodeStore store, int contextNode, String name, Object ast, String asTypeStr) {
        Sequence val = ast != null ? ctrl.evalSequence(store, contextNode, ast) : Sequence.empty();
        if (asTypeStr != null) {
            val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        }
        Map<String, Sequence> scope = (Map<String, Sequence>) ctrl.iterateStack().peek();
        if (scope != null) scope.put(name, val);
    }

    @SuppressWarnings("unchecked")
    public static void setNextIterateParamLiteral(Controller ctrl, String name, String value, String asTypeStr) {
        Sequence val;
        if (value == null && asTypeStr != null) {
            val = Sequence.empty();
        } else {
            val = TransformInstructionHelper.createLiteralValue(ctrl, value, asTypeStr);
        }
        if (asTypeStr != null) {
            val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        }
        Map<String, Sequence> scope = (Map<String, Sequence>) ctrl.iterateStack().peek();
        if (scope != null) scope.put(name, val);
    }

    @SuppressWarnings("unchecked")
    public static void advanceIterateParams(Controller ctrl) {
        Map<String, Sequence> scope = (Map<String, Sequence>) ctrl.iterateStack().peek();
        if (scope != null) {
            for (var e : scope.entrySet()) {
                ctrl.currentFrame().setVariable(e.getKey(), e.getValue());
            }
        }
    }

    public static void triggerIterateBreak(Controller ctrl) {
        ctrl.setAttachment("iterateBreak", Boolean.TRUE);
    }

    public static boolean isIterateBreak(Controller ctrl) {
        return Boolean.TRUE.equals(ctrl.getAttachment("iterateBreak"));
    }

    public static void clearIterateBreak(Controller ctrl) {
        ctrl.setAttachment("iterateBreak", null);
    }
}
