// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.DynamicCallContext;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runtime support for compiled Higher-Order Functions: dynamic function calls,
 * named function references, partial function application, and inline function closures.
 */
public final class HofRuntimeHelper {

    /**
     * Direct {@link Controller}-accepting HOF callback fast-path avoiding per-call
     * {@link ScopedValue} lookups and {@link List} allocations in tight loops.
     */
    public interface ControllerAwareCallable {
        Sequence invoke1(Controller ctrl, Sequence arg0);
        Sequence invoke2(Controller ctrl, Sequence arg0, Sequence arg1);
    }

    public record InlineFunctionMeta(
            int fnIndex,
            String[] paramNames,
            int[] paramSlots,
            SequenceType[] paramTypes,
            SequenceType returnType,
            int minSlots,
            boolean needsNamedVars,
            boolean capturesOuterSlots
    ) {
        public InlineFunctionMeta(
                int fnIndex,
                String[] paramNames,
                int[] paramSlots,
                SequenceType[] paramTypes,
                SequenceType returnType,
                int minSlots) {
            this(fnIndex, paramNames, paramSlots, paramTypes, returnType, minSlots, true, true);
        }
    }

    private HofRuntimeHelper() {}

    public static FunctionItem requireCallable(Sequence targetSeq, int argCount, boolean isPartial) {
        if (targetSeq == null || targetSeq.size() != 1 || !(targetSeq.head() instanceof FunctionItem fn)) {
            throw new TypeError("XPTY0004",
                    (isPartial ? "Expression in partial function application" : "Expression in dynamic function call")
                            + " does not evaluate to a single function item: " + targetSeq);
        }
        if (fn.arity() >= 0 && fn.arity() != argCount) {
            throw new TypeError("XPTY0004",
                    (isPartial ? "Partial function application" : "Dynamic function call")
                            + " argument count " + argCount + " does not match function arity " + fn.arity());
        }
        return fn;
    }

    public static Sequence invokeDynamic(Controller ctrl, NodeStore store, int contextNode,
                                         Sequence targetSeq, Sequence[] args) {
        int argc = args != null ? args.length : 0;
        if (argc == 1) {
            return invokeDynamic1(ctrl, store, contextNode, targetSeq, args[0]);
        }
        if (argc == 2) {
            return invokeDynamic2(ctrl, store, contextNode, targetSeq, args[0], args[1]);
        }
        FunctionLookupRuntimeHelper.FocusSnapshot focus =
                FunctionLookupRuntimeHelper.FocusSnapshot.capture(ctrl, store, contextNode);
        return invokeDynamic(focus, targetSeq, args);
    }

    public static Sequence invokeDynamic1(Controller ctrl, NodeStore store, int contextNode,
                                          Sequence targetSeq, Sequence arg0) {
        if (targetSeq instanceof MapItem map) {
            return map.invoke1(arg0);
        }
        if (targetSeq instanceof ArrayItem arr) {
            return arr.invoke1(arg0);
        }
        if (targetSeq instanceof ClosureFunctionItem closure) {
            return closure.invoke1(ctrl, arg0);
        }
        FunctionItem fn = requireCallable(targetSeq, 1, false);
        if (fn instanceof MapItem map) {
            return map.invoke1(arg0);
        }
        if (fn instanceof ArrayItem arr) {
            return arr.invoke1(arg0);
        }
        if (fn instanceof ClosureFunctionItem closure) {
            return closure.invoke1(ctrl, arg0);
        }
        FunctionLookupRuntimeHelper.FocusSnapshot focus =
                FunctionLookupRuntimeHelper.FocusSnapshot.capture(ctrl, store, contextNode);
        return fn.invoke1(arg0, focus);
    }

    public static Sequence invokeDynamic2(Controller ctrl, NodeStore store, int contextNode,
                                          Sequence targetSeq, Sequence arg0, Sequence arg1) {
        if (targetSeq instanceof ClosureFunctionItem closure) {
            return closure.invoke2(ctrl, arg0, arg1);
        }
        FunctionItem fn = requireCallable(targetSeq, 2, false);
        if (fn instanceof ClosureFunctionItem closure) {
            return closure.invoke2(ctrl, arg0, arg1);
        }
        FunctionLookupRuntimeHelper.FocusSnapshot focus =
                FunctionLookupRuntimeHelper.FocusSnapshot.capture(ctrl, store, contextNode);
        return fn.invoke2(arg0, arg1, focus);
    }

    public static Sequence invokeDynamic(DynamicCallContext callContext, Sequence targetSeq, Sequence[] args) {
        int argc = args != null ? args.length : 0;
        FunctionItem fn = requireCallable(targetSeq, argc, false);
        return invokeCallable(callContext, fn, args);
    }

    public static Sequence invokeCallable(DynamicCallContext callContext, FunctionItem fn, Sequence[] args) {
        int argc = args != null ? args.length : 0;
        List<Sequence> argList = argc == 0 ? List.of() : Arrays.asList(args);
        return fn.invoke(argList, callContext);
    }

    public static Sequence partialDynamic(Sequence targetSeq, Sequence[] stagedArgs) {
        int totalArity = stagedArgs != null ? stagedArgs.length : 0;
        FunctionItem fn = requireCallable(targetSeq, totalArity, true);
        return partialApply(fn, stagedArgs);
    }

    public static Sequence partialNamedRef(Controller ctrl, NodeStore store, int contextNode,
                                           String functionName, Sequence[] stagedArgs, Map<String, String> inScopeNs) {
        return partialNamedRef(FunctionLookupRuntimeHelper.FocusSnapshot.capture(ctrl, store, contextNode),
                functionName, stagedArgs, inScopeNs);
    }

    public static Sequence partialNamedRef(FunctionLookupRuntimeHelper.FocusSnapshot focus,
                                           String functionName, Sequence[] stagedArgs, Map<String, String> inScopeNs) {
        int totalArity = stagedArgs != null ? stagedArgs.length : 0;
        FunctionItem base = FunctionLookupRuntimeHelper.resolveNamedRef(focus, functionName, totalArity, inScopeNs);
        return partialApply(base, stagedArgs);
    }

    public static Sequence resolveNamedFunctionRef(Controller ctrl, NodeStore store, int contextNode,
                                                   String functionName, int arity, Map<String, String> inScopeNs) {
        return FunctionLookupRuntimeHelper.resolveNamedRef(ctrl, store, contextNode, functionName, arity, inScopeNs);
    }

    public static Sequence createInlineClosure(CompiledStylesheet stylesheet, Controller ctrl, InlineFunctionMeta meta) {
        Controller effCtrl = ctrl != null ? ctrl : Controller.current();
        Sequence[] capturedSlots = (meta.capturesOuterSlots() && effCtrl != null && effCtrl.currentFrame() != null)
                ? effCtrl.currentFrame().slotsSnapshot()
                : null;
        Map<String, Sequence> capturedVars = (meta.needsNamedVars() && effCtrl != null)
                ? effCtrl.currentVariables()
                : Collections.emptyMap();
        return new ClosureFunctionItem(stylesheet, effCtrl, meta, capturedSlots, capturedVars);
    }

    public static FunctionItem partialApply(FunctionItem fn, Sequence[] stagedArgs) {
        Sequence[] staged = stagedArgs != null ? stagedArgs.clone() : new Sequence[0];
        int placeholders = 0;
        for (Sequence s : staged) {
            if (s == null) {
                placeholders++;
            }
        }
        List<SequenceType> baseParamTypes = fn.parameterTypes();
        List<SequenceType> remainingParamTypes;
        if (baseParamTypes != null && baseParamTypes.size() == staged.length) {
            List<SequenceType> filtered = new ArrayList<>(placeholders);
            for (int i = 0; i < staged.length; i++) {
                if (staged[i] == null) {
                    filtered.add(baseParamTypes.get(i));
                }
            }
            remainingParamTypes = List.copyOf(filtered);
        } else {
            remainingParamTypes = null;
        }
        int expectedArity = placeholders;
        SequenceType retType = fn.returnType();

        return new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> suppliedArgs) {
                return invoke(suppliedArgs, null);
            }

            @Override
            public Sequence invoke(List<Sequence> suppliedArgs, DynamicCallContext callContext) {
                int suppliedCount = suppliedArgs != null ? suppliedArgs.size() : 0;
                if (suppliedCount != expectedArity) {
                    throw new TypeError("XPTY0004",
                            "Expected " + expectedArity + " arguments for partially applied function, got " + suppliedCount);
                }
                List<Sequence> fullArgs = new ArrayList<>(staged.length);
                int idx = 0;
                for (Sequence s : staged) {
                    fullArgs.add(s == null ? suppliedArgs.get(idx++) : s);
                }
                return fn.invoke(fullArgs, callContext);
            }

            @Override
            public int arity() {
                return expectedArity;
            }

            @Override
            public List<SequenceType> parameterTypes() {
                return remainingParamTypes;
            }

            @Override
            public SequenceType returnType() {
                return retType;
            }

            @Override
            public void collectRetainedNodeStores(Set<NodeStore> out, Set<Object> visited) {
                if (out == null || visited == null) {
                    return;
                }
                if (fn != null) {
                    TransformResourceTracker.collectFromSequence(fn, out, visited);
                }
                for (Sequence s : staged) {
                    if (s != null) {
                        TransformResourceTracker.collectFromSequence(s, out, visited);
                    }
                }
            }
        };
    }

    private static final class ClosureFunctionItem implements FunctionItem, ControllerAwareCallable {
        private final CompiledStylesheet stylesheet;
        private final Controller creationController;
        private final InlineFunctionMeta meta;
        private final Sequence[] capturedSlots;
        private final Map<String, Sequence> capturedVars;
        private final List<SequenceType> paramTypesList;
        private final int arity;
        private final int slot0;
        private final int slot1;
        private final SequenceType paramType0;
        private final SequenceType paramType1;
        private final boolean fastSlotOnly;

        ClosureFunctionItem(CompiledStylesheet stylesheet,
                            Controller creationController,
                            InlineFunctionMeta meta,
                            Sequence[] capturedSlots,
                            Map<String, Sequence> capturedVars) {
            this.stylesheet = stylesheet;
            this.creationController = creationController;
            this.meta = meta;
            this.capturedSlots = capturedSlots;
            this.capturedVars = capturedVars != null ? capturedVars : Collections.emptyMap();
            this.paramTypesList = meta.paramTypes() != null ? List.of(meta.paramTypes()) : null;
            this.arity = meta.paramNames().length;
            this.slot0 = (meta.paramSlots() != null && meta.paramSlots().length > 0) ? meta.paramSlots()[0] : -1;
            this.slot1 = (meta.paramSlots() != null && meta.paramSlots().length > 1) ? meta.paramSlots()[1] : -1;
            this.paramType0 = (meta.paramTypes() != null && meta.paramTypes().length > 0) ? meta.paramTypes()[0] : null;
            this.paramType1 = (meta.paramTypes() != null && meta.paramTypes().length > 1) ? meta.paramTypes()[1] : null;
            this.fastSlotOnly = !meta.needsNamedVars();
        }

        @Override
        public Sequence invoke(List<Sequence> args) {
            return invoke(args, null);
        }

        @Override
        public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
            int actualArity = args != null ? args.size() : 0;
            if (actualArity != arity) {
                throw new TypeError("XPTY0004",
                        "Inline function expects " + arity + " arguments, got " + actualArity);
            }
            if (arity == 1) {
                return invoke1(args.get(0));
            }
            if (arity == 2) {
                return invoke2(args.get(0), args.get(1));
            }
            Controller active = Controller.current();
            if (active != null) {
                return invokeWithController(active, args);
            }
            Controller effCtrl = creationController != null ? creationController : new Controller();
            try {
                return ScopedValue.where(Controller.CURRENT, effCtrl)
                        .call(() -> invokeWithController(effCtrl, args));
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new DynamicError("FOER0000", e.getMessage(), e);
            }
        }

        @Override
        public Sequence invoke1(Sequence arg0) {
            return invoke1(Controller.current(), arg0);
        }

        @Override
        public Sequence invoke1(Sequence arg0, DynamicCallContext callContext) {
            return invoke1(Controller.current(), arg0);
        }

        @Override
        public Sequence invoke1(Controller ctrl, Sequence arg0) {
            if (arity != 1) {
                throw new TypeError("XPTY0004", "Inline function expects " + arity + " arguments, got 1");
            }
            if (ctrl != null) {
                return invoke1WithController(ctrl, arg0);
            }
            Controller active = Controller.current();
            if (active != null) {
                return invoke1WithController(active, arg0);
            }
            Controller effCtrl = creationController != null ? creationController : new Controller();
            try {
                return ScopedValue.where(Controller.CURRENT, effCtrl)
                        .call(() -> invoke1WithController(effCtrl, arg0));
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new DynamicError("FOER0000", e.getMessage(), e);
            }
        }

        @Override
        public Sequence invoke2(Sequence arg0, Sequence arg1) {
            return invoke2(Controller.current(), arg0, arg1);
        }

        @Override
        public Sequence invoke2(Sequence arg0, Sequence arg1, DynamicCallContext callContext) {
            return invoke2(Controller.current(), arg0, arg1);
        }

        @Override
        public Sequence invoke2(Controller ctrl, Sequence arg0, Sequence arg1) {
            if (arity != 2) {
                throw new TypeError("XPTY0004", "Inline function expects " + arity + " arguments, got 2");
            }
            if (ctrl != null) {
                return invoke2WithController(ctrl, arg0, arg1);
            }
            Controller active = Controller.current();
            if (active != null) {
                return invoke2WithController(active, arg0, arg1);
            }
            Controller effCtrl = creationController != null ? creationController : new Controller();
            try {
                return ScopedValue.where(Controller.CURRENT, effCtrl)
                        .call(() -> invoke2WithController(effCtrl, arg0, arg1));
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new DynamicError("FOER0000", e.getMessage(), e);
            }
        }

        private Sequence invoke1WithController(Controller effCtrl, Sequence arg0) {
            Sequence pVal = arg0 != null ? arg0 : Sequence.empty();
            if (paramType0 != null) {
                pVal = TypeValidator.validateAndCoerceFunctionParam("parameter $" + meta.paramNames()[0], pVal, paramType0);
            }
            Frame closureFrame = effCtrl.pushClosureFrame(capturedSlots, capturedVars, meta.minSlots());
            if (slot0 >= 0) {
                closureFrame.setSlot(slot0, pVal);
            }
            if (!fastSlotOnly || slot0 < 0) {
                bindNamedParam(closureFrame, meta.paramNames()[0], pVal);
            }
            return executeInlineBody(effCtrl);
        }

        private Sequence invoke2WithController(Controller effCtrl, Sequence arg0, Sequence arg1) {
            Sequence v0 = arg0 != null ? arg0 : Sequence.empty();
            Sequence v1 = arg1 != null ? arg1 : Sequence.empty();
            if (paramType0 != null) {
                v0 = TypeValidator.validateAndCoerceFunctionParam("parameter $" + meta.paramNames()[0], v0, paramType0);
            }
            if (paramType1 != null) {
                v1 = TypeValidator.validateAndCoerceFunctionParam("parameter $" + meta.paramNames()[1], v1, paramType1);
            }
            Frame closureFrame = effCtrl.pushClosureFrame(capturedSlots, capturedVars, meta.minSlots());
            if (slot0 >= 0) {
                closureFrame.setSlot(slot0, v0);
            }
            if (slot1 >= 0) {
                closureFrame.setSlot(slot1, v1);
            }
            if (!fastSlotOnly || slot0 < 0) {
                bindNamedParam(closureFrame, meta.paramNames()[0], v0);
            }
            if (!fastSlotOnly || slot1 < 0) {
                bindNamedParam(closureFrame, meta.paramNames()[1], v1);
            }
            return executeInlineBody(effCtrl);
        }

        private Sequence invokeWithController(Controller effCtrl, List<Sequence> args) {
            Sequence[] coerced = new Sequence[arity];
            for (int i = 0; i < arity; i++) {
                String pName = meta.paramNames()[i];
                Sequence pVal = args.get(i) != null ? args.get(i) : Sequence.empty();
                if (meta.paramTypes() != null && i < meta.paramTypes().length && meta.paramTypes()[i] != null) {
                    pVal = TypeValidator.validateAndCoerceFunctionParam("parameter $" + pName, pVal, meta.paramTypes()[i]);
                }
                coerced[i] = pVal;
            }
            Frame closureFrame = effCtrl.pushClosureFrame(capturedSlots, capturedVars, meta.minSlots());
            for (int i = 0; i < arity; i++) {
                int slot = (meta.paramSlots() != null && i < meta.paramSlots().length) ? meta.paramSlots()[i] : -1;
                if (slot >= 0) {
                    closureFrame.setSlot(slot, coerced[i]);
                }
                if (!fastSlotOnly || slot < 0) {
                    bindNamedParam(closureFrame, meta.paramNames()[i], coerced[i]);
                }
            }
            return executeInlineBody(effCtrl);
        }

        private static void bindNamedParam(Frame frame, String pName, Sequence pVal) {
            frame.setVariable(pName, pVal);
            int colon = pName.indexOf(':');
            if (colon > 0) {
                frame.setVariable(pName.substring(colon + 1), pVal);
            }
        }

        private Sequence executeInlineBody(Controller effCtrl) {
            boolean prevDynEval = effCtrl.dynamicEvaluation();
            if (prevDynEval) {
                effCtrl.setDynamicEvaluation(false);
            }
            effCtrl.setTemporaryOutputDepth(effCtrl.temporaryOutputDepth() + 1);
            effCtrl.enterFocusReset();
            boolean pushedStreamBarrier = effCtrl.hasStreamContext();
            if (pushedStreamBarrier) {
                effCtrl.pushStreamContextBarrier();
            }
            effCtrl.pushIteration(0, 0, null);
            effCtrl.pushCurrentItemBarrier();
            try {
                Sequence res = stylesheet.invokeInlineFunction(meta.fnIndex(), effCtrl);
                if (meta.returnType() != null) {
                    res = TypeValidator.validateAndCoerceFunctionReturn("inline function return", res, meta.returnType());
                }
                return res;
            } finally {
                effCtrl.popPinnedCurrent();
                effCtrl.popIteration();
                if (pushedStreamBarrier) {
                    effCtrl.popStreamContextBarrier();
                }
                effCtrl.exitFocusReset();
                effCtrl.popTemplateFrame();
                if (effCtrl.temporaryOutputDepth() > 0) {
                    effCtrl.setTemporaryOutputDepth(effCtrl.temporaryOutputDepth() - 1);
                }
                if (prevDynEval) {
                    effCtrl.setDynamicEvaluation(true);
                }
            }
        }

        @Override
        public int arity() {
            return meta.paramNames().length;
        }

        @Override
        public List<SequenceType> parameterTypes() {
            return paramTypesList;
        }

        @Override
        public SequenceType returnType() {
            return meta.returnType() != null ? meta.returnType() : SequenceType.ITEM_STAR;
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
            if (!capturedVars.isEmpty()) {
                for (Sequence val : capturedVars.values()) {
                    TransformResourceTracker.collectFromSequence(val, out, visited);
                }
            }
        }
    }
}
