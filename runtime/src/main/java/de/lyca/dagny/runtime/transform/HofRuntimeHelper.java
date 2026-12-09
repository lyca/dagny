// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.DynamicCallContext;
import de.lyca.dagny.runtime.xdm.FunctionItem;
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

    public record InlineFunctionMeta(
            int fnIndex,
            String[] paramNames,
            int[] paramSlots,
            SequenceType[] paramTypes,
            SequenceType returnType,
            int minSlots
    ) {}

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
        FunctionLookupRuntimeHelper.FocusSnapshot focus =
                FunctionLookupRuntimeHelper.FocusSnapshot.capture(ctrl, store, contextNode);
        return invokeDynamic(focus, targetSeq, args);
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
        Sequence[] capturedSlots = (effCtrl != null && effCtrl.currentFrame() != null)
                ? effCtrl.currentFrame().slotsSnapshot()
                : null;
        Map<String, Sequence> capturedVars = effCtrl != null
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

    private static final class ClosureFunctionItem implements FunctionItem {
        private final CompiledStylesheet stylesheet;
        private final Controller creationController;
        private final InlineFunctionMeta meta;
        private final Sequence[] capturedSlots;
        private final Map<String, Sequence> capturedVars;
        private final List<SequenceType> paramTypesList;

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
        }

        @Override
        public Sequence invoke(List<Sequence> args) {
            return invoke(args, null);
        }

        @Override
        public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
            int expectedArity = meta.paramNames().length;
            int actualArity = args != null ? args.size() : 0;
            if (actualArity != expectedArity) {
                throw new TypeError("XPTY0004",
                        "Inline function expects " + expectedArity + " arguments, got " + actualArity);
            }
            Controller active = Controller.current();
            Controller effCtrl = active != null ? active : (creationController != null ? creationController : new Controller());
            if (!Controller.CURRENT.isBound()) {
                try {
                    return ScopedValue.where(Controller.CURRENT, effCtrl)
                            .call(() -> invokeWithController(effCtrl, args));
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new DynamicError("FOER0000", e.getMessage(), e);
                }
            }
            return invokeWithController(effCtrl, args);
        }

        private Sequence invokeWithController(Controller effCtrl, List<Sequence> args) {
            int expectedArity = meta.paramNames().length;
            Frame closureFrame = Frame.forClosure(effCtrl.globalFrame(), capturedSlots, capturedVars, meta.minSlots());
            for (int i = 0; i < expectedArity; i++) {
                String pName = meta.paramNames()[i];
                Sequence pVal = args.get(i) != null ? args.get(i) : Sequence.empty();
                if (meta.paramTypes() != null && i < meta.paramTypes().length && meta.paramTypes()[i] != null) {
                    pVal = TypeValidator.validateAndCoerceFunctionParam("parameter $" + pName, pVal, meta.paramTypes()[i]);
                }
                int slot = (meta.paramSlots() != null && i < meta.paramSlots().length) ? meta.paramSlots()[i] : -1;
                if (slot >= 0) {
                    closureFrame.setSlot(slot, pVal);
                }
                closureFrame.setVariable(pName, pVal);
                int colon = pName.indexOf(':');
                if (colon > 0) {
                    closureFrame.setVariable(pName.substring(colon + 1), pVal);
                }
            }

            boolean prevDynEval = effCtrl.dynamicEvaluation();
            effCtrl.setDynamicEvaluation(false);
            effCtrl.setTemporaryOutputDepth(effCtrl.temporaryOutputDepth() + 1);
            effCtrl.pushExistingFrame(closureFrame);
            effCtrl.enterFocusReset();
            effCtrl.pushStreamContextBarrier();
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
                effCtrl.popStreamContextBarrier();
                effCtrl.exitFocusReset();
                effCtrl.popFrame();
                if (effCtrl.temporaryOutputDepth() > 0) {
                    effCtrl.setTemporaryOutputDepth(effCtrl.temporaryOutputDepth() - 1);
                }
                effCtrl.setDynamicEvaluation(prevDynEval);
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
