// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.AbstractVariableSequence;
import de.lyca.dagny.runtime.xdm.ErrorSequence;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Runtime support for bytecode-compiled {@code <xsl:function>} execution, memoization,
 * barrier frames, parameter binding, sequence capture, and direct named-variable lookup.
 */
public final class TransformFunctionHelper {

    public static final Sequence[] EMPTY_ARGS = new Sequence[0];

    private record CachedFunctionKey(int fnIndex, List<List<Item>> args) {}

    private TransformFunctionHelper() {}

    public static String extractLocal(String name) {
        if (name == null) {
            return "";
        }
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close >= 0) {
                return name.substring(close + 1);
            }
        }
        int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    public static Controller ensureController(Controller ctrl) {
        return ctrl != null ? ctrl : TransformRuntime.getController();
    }

    public static void checkDynamicFunctionVisibility(Controller ctrl, String fnName) {
        if (ctrl != null && Boolean.TRUE.equals(ctrl.dynamicEvaluation())) {
            throw new XsltDynamicError("XTDE3160",
                    "Function cannot be called from xsl:evaluate because its visibility is not explicitly public or final: " + fnName);
        }
    }

    public static Object buildCacheKey(int fnIndex, Sequence[] args) {
        int len = args != null ? args.length : 0;
        List<List<Item>> argItems = new ArrayList<>(len);
        for (int i = 0; i < len; i++) {
            Sequence arg = args[i];
            if (arg == null || arg.isEmpty()) {
                argItems.add(List.of());
            } else {
                int sz = arg.size();
                List<Item> items = new ArrayList<>(sz);
                for (int j = 0; j < sz; j++) {
                    items.add(arg.itemAt(j));
                }
                argItems.add(items);
            }
        }
        return new CachedFunctionKey(fnIndex, argItems);
    }

    public static boolean enterFunction(Controller ctrl, int fnIdx, int frameCapacity, boolean hasPackage) {
        boolean prevDynamicEvaluation = ctrl.dynamicEvaluation();
        ctrl.setDynamicEvaluation(false);
        ctrl.setTemporaryOutputDepth(ctrl.temporaryOutputDepth() + 1);
        ctrl.pushTemplateFrame(frameCapacity);
        ctrl.tunnelStack().push(new HashMap<>());
        ctrl.pushMode("#default");
        ctrl.pushMergeContext(Controller.MergeGroup.ABSENT);
        ctrl.pushGroupingContext(Controller.GroupingContext.ABSENT);
        ctrl.pushRegexGroups(new String[0]);
        if (hasPackage) {
            Object pkg = ctrl.getExecutable() != null ? ctrl.getExecutable().getFunctionPackage(fnIdx) : null;
            ctrl.pushPackageStylesheet(pkg);
        }
        ctrl.enterFocusReset();
        ctrl.pushStreamContextBarrier();
        ctrl.pushIteration(0, 0, null);
        ctrl.pushCurrentItemBarrier();
        return prevDynamicEvaluation;
    }

    public static void exitFunction(Controller ctrl, boolean prevDynamicEvaluation, boolean hasPackage) {
        ctrl.popPinnedCurrent();
        ctrl.popIteration();
        ctrl.popStreamContextBarrier();
        ctrl.exitFocusReset();
        if (hasPackage) {
            ctrl.popPackageStylesheet();
        }
        ctrl.popRegexGroups();
        ctrl.popMergeContext();
        ctrl.popGroupingContext();
        if (ctrl.temporaryOutputDepth() > 0) {
            ctrl.setTemporaryOutputDepth(ctrl.temporaryOutputDepth() - 1);
        }
        ctrl.setDynamicEvaluation(prevDynamicEvaluation);
        ctrl.popFrame();
        if (!ctrl.tunnelStack().isEmpty()) {
            ctrl.tunnelStack().pop();
        }
        ctrl.popMode();
    }

    public static void bindFunctionParam(Controller ctrl, Sequence[] args, int index, String paramName, String errDesc, SequenceType asType) {
        bindFunctionParam(ctrl, args, index, -1, paramName, errDesc, asType, true);
    }

    public static void bindFunctionParam(Controller ctrl, Sequence[] args, int index, int slotIndex) {
        Sequence val = (args != null && index < args.length && args[index] != null) ? args[index] : Sequence.empty();
        ctrl.bindVariable(slotIndex, val);
    }

    public static void bindFunctionParam(Controller ctrl, Sequence[] args, int index, int slotIndex, String paramName, String errDesc, SequenceType asType, boolean bindNameFallback) {
        Sequence val = (args != null && index < args.length && args[index] != null) ? args[index] : Sequence.empty();
        if (asType != null) {
            val = TypeValidator.validateAndCoerceFunctionParam(errDesc, val, asType);
        }
        Frame frame = ctrl.currentFrame();
        if (slotIndex >= 0) {
            frame.setSlot(slotIndex, val);
        }
        if (slotIndex < 0 || bindNameFallback) {
            frame.setVariable(paramName, val);
            frame.setParam(paramName, val);
        }
    }

    public static CaptureSerializer createFunctionSequenceCollector(Controller ctrl) {
        ctrl.templateFrameStack().push(new TemplateFrame(null, null, true));
        return new CaptureSerializer(true);
    }

    public static Sequence finishFunctionSequenceCollector(Controller ctrl, XmlSerializer serializer) {
        try {
            if (serializer instanceof CaptureSerializer cs) {
                return cs.getCapturedSequence();
            }
            return Sequence.empty();
        } finally {
            abortFunctionSequenceCollector(ctrl);
        }
    }

    public static void abortFunctionSequenceCollector(Controller ctrl) {
        if (ctrl != null && !ctrl.templateFrameStack().isEmpty()) {
            ctrl.templateFrameStack().pop();
        }
    }

    public static Sequence lookupNamedVariable(Controller ctrl, String eqName, String varName, String clark, String localName, boolean hasUri) {
        Controller c = ensureController(ctrl);
        if (c == null) {
            return null;
        }
        if ((varName != null && c.currentlyEvaluatingVariables().contains(varName))
                || (localName != null && c.currentlyEvaluatingVariables().contains(localName))) {
            throw new XsltDynamicError("XTDE0640", "Circular dependency detected for variable: " + varName);
        }
        if (Boolean.TRUE.equals(c.dynamicEvaluation())) {
            return null;
        }
        Frame frame = c.currentFrame();
        if (frame == null) {
            return null;
        }
        Sequence val = null;
        if (eqName != null) {
            val = frame.getVariable(eqName);
        }
        if (val == null && varName != null) {
            val = frame.getVariable(varName);
        }
        if (val == null && clark != null) {
            val = frame.getVariable(clark);
        }
        if (val == null && !hasUri && localName != null) {
            val = frame.getVariable(localName);
        }
        if (val != null) {
            if (val instanceof ErrorSequence es) {
                throw es.error();
            }
            if (val instanceof AbstractVariableSequence avs) {
                throw new XsltDynamicError("XTDE3052", "Cannot evaluate abstract variable: " + avs.name());
            }
            return val;
        }
        if ((varName != null && frame.hasVariable(varName))
                || (eqName != null && frame.hasVariable(eqName))
                || (clark != null && frame.hasVariable(clark))
                || (localName != null && frame.hasVariable(localName))) {
            return Sequence.empty();
        }
        return null;
    }
}
