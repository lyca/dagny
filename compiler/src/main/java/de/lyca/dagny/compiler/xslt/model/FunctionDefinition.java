package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xslt.eval.AstInstructionEvaluator;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TemplateFrame;
import de.lyca.dagny.runtime.transform.TransformFunctionHelper;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import java.util.ArrayList;
import java.util.List;

/**
 * Represents an {@code <xsl:function>} declaration.
 *
 * @param name               The QName of the function (e.g. "f:double", "my:add").
 * @param namespaceUri       The namespace URI of the function name.
 * @param asType             Optional return type declaration (e.g. "xs:integer", "item()*").
 * @param visibility         Optional effective visibility (e.g. "public", "private", "final", "abstract").
 * @param params             The list of parameter declarations.
 * @param body               The body instructions of the function.
 * @param asSequenceType     Parsed SequenceType representation of asType, if present.
 * @param declaredVisibility The visibility attribute as explicitly declared on the function, or null if omitted.
 * @param cached             Whether results of this function should be cached (memoized).
 */
public record FunctionDefinition(
        String name,
        String namespaceUri,
        String asType,
        String visibility,
        List<ParamInstruction> params,
        List<XsltInstruction> body,
        SequenceType asSequenceType,
        String declaredVisibility,
        boolean cached,
        String newEachTime,
        Object declaringStylesheet,
        String streamability
) implements de.lyca.dagny.runtime.transform.FunctionDefinition {
    public FunctionDefinition(String name, String namespaceUri, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType, String declaredVisibility, boolean cached, String newEachTime, Object declaringStylesheet) {
        this(name, namespaceUri, asType, visibility, params, body, asSequenceType, declaredVisibility, cached, newEachTime, declaringStylesheet, "unclassified");
    }
    public FunctionDefinition(String name, String namespaceUri, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType, String declaredVisibility, boolean cached, String newEachTime, String streamability) {
        this(name, namespaceUri, asType, visibility, params, body, asSequenceType, declaredVisibility, cached, newEachTime, null, streamability);
    }
    public FunctionDefinition(String name, String namespaceUri, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType, String declaredVisibility, boolean cached, String newEachTime) {
        this(name, namespaceUri, asType, visibility, params, body, asSequenceType, declaredVisibility, cached, newEachTime, null, "unclassified");
    }
    public FunctionDefinition(String name, String namespaceUri, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType, String declaredVisibility, boolean cached) {
        this(name, namespaceUri, asType, visibility, params, body, asSequenceType, declaredVisibility, cached, "maybe", null);
    }
    public FunctionDefinition(String name, String namespaceUri, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType, String declaredVisibility) {
        this(name, namespaceUri, asType, visibility, params, body, asSequenceType, declaredVisibility, false);
    }

    public FunctionDefinition(String name, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType, String declaredVisibility) {
        this(name, "", asType, visibility, params, body, asSequenceType, declaredVisibility, false);
    }

    public FunctionDefinition(String name, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body, SequenceType asSequenceType) {
        this(name, asType, visibility, params, body, asSequenceType, visibility);
    }

    public FunctionDefinition(String name, String asType, String visibility, List<ParamInstruction> params, List<XsltInstruction> body) {
        this(name, asType, visibility, params, body, (asType != null && !asType.isBlank()) ? SequenceTypeParser.parse(asType.trim()) : null, visibility);
    }

    private record FunctionIdentityKey(FunctionDefinition fn) {
        @Override
        public boolean equals(Object o) {
            return o instanceof FunctionIdentityKey other && this.fn == other.fn;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(fn);
        }
    }

    private record FunctionCacheKey(FunctionIdentityKey fn, List<List<Item>> args) {}

    @Override
    public int arity() {
        return params.size();
    }

    @Override
    public List<SequenceType> parameterTypes() {
        if (params == null) {
            return List.of();
        }
        List<SequenceType> types = new ArrayList<>(params.size());
        for (ParamInstruction p : params) {
            types.add(p.asType() != null ? p.asType() : SequenceType.ANY);
        }
        return types;
    }

    @Override
    public SequenceType returnType() {
        return asSequenceType != null ? asSequenceType : SequenceType.ANY;
    }

    @Override
    public Sequence invoke(NodeStore store, int contextNode, List<Sequence> args, Controller ctrl) {
        if (ctrl == null) {
            ctrl = TransformRuntime.getController();
        }
        if (Boolean.TRUE.equals(ctrl.dynamicEvaluation())) {
            boolean allowed = "public".equals(declaredVisibility) || "final".equals(declaredVisibility);
            if (!allowed) {
                throw new XsltDynamicError("XTDE3160", "Function cannot be called from xsl:evaluate because its visibility is not explicitly public or final: " + name);
            }
        }

        Controller cacheCtrl = ctrl != null ? ctrl : (Controller.CURRENT.isBound() ? Controller.CURRENT.get() : null);
        FunctionCacheKey cacheKey = null;
        if (cached && cacheCtrl != null) {
            List<List<Item>> argItems = new ArrayList<>(args != null ? args.size() : 0);
            if (args != null) {
                for (Sequence arg : args) {
                    List<Item> items = new ArrayList<>(arg.size());
                    for (int j = 0; j < arg.size(); j++) {
                        items.add(arg.itemAt(j));
                    }
                    argItems.add(items);
                }
            }
            cacheKey = new FunctionCacheKey(new FunctionIdentityKey(this), argItems);
            Sequence cachedSeq = cacheCtrl.getCachedFunctionResult(cacheKey);
            if (cachedSeq != null) {
                return cachedSeq;
            }
        }

        boolean prevDynamicEvaluation = ctrl.dynamicEvaluation();
        ctrl.setDynamicEvaluation(false);
        ctrl.pushTemplateFrame(params.size() + 8);
        TransformRuntime.pushTunnelParams();
        TransformRuntime.pushMode("#default");
        ctrl.tunnelStack().peek().clear();
        ctrl.pushMergeContext(Controller.MergeGroup.ABSENT);
        if (declaringStylesheet != null) {
            ctrl.pushPackageStylesheet(declaringStylesheet);
        }
        try {
            for (int i = 0; i < params.size(); i++) {
                ParamInstruction param = params.get(i);
                Sequence val = (args != null && i < args.size()) ? args.get(i) : Sequence.empty();
                if (param.asType() != null) {
                    val = TypeValidator.validateAndCoerceFunctionParam("function " + name + " parameter $" + param.name(), val, param.asType());
                }
                ctrl.currentFrame().setVariable(param.name(), val);
                ctrl.currentFrame().setParam(param.name(), val);
            }

            CaptureSerializer cs = new CaptureSerializer(new java.io.StringWriter(), true);
            CompiledStylesheet compiled = ctrl != null ? ctrl.activeCompiledStylesheet() : null;
            if (compiled == null) {
                compiled = TransformRuntime.getActiveStylesheet();
            }
            Integer fnIdx = null;
            if (ctrl != null && ctrl.getExecutable() != null) {
                fnIdx = ctrl.getExecutable().getFunctionIndex(name, arity());
            } else if (compiled != null) {
                fnIdx = TransformRuntime.getFunctionIndex(compiled.getClass().getName(), name, arity());
            }

            TransformRuntime.enterTemporaryOutputState();
            if (ctrl != null) {
                ctrl.templateFrameStack().push(new TemplateFrame(null, null, true));
            }
            try {
                if (compiled != null && fnIdx != null) {
                    Sequence[] argArray = (args != null && !args.isEmpty())
                            ? args.toArray(Sequence[]::new)
                            : TransformFunctionHelper.EMPTY_ARGS;
                    return compiled.invokeFunction(fnIdx, ctrl, argArray);
                } else {
                    AstInstructionEvaluator.evaluateFunctionInstructions(store, -1, body, cs.getCapturedItems());
                }
            } finally {
                if (ctrl != null) {
                    ctrl.templateFrameStack().pop();
                }
                TransformRuntime.exitTemporaryOutputState();
            }

            Sequence rawResult = cs.getCapturedSequence();
            Sequence result = rawResult;
            if (asSequenceType != null) {
                result = TypeValidator.validateAndCoerceFunctionReturn("function " + name + " return", rawResult, asSequenceType);
            } else if (asType != null && !asType.isBlank()) {
                result = TypeValidator.validateAndCoerceFunctionReturn("function " + name + " return", rawResult, SequenceTypeParser.parse(asType));
            }

            if (cached && cacheKey != null && cacheCtrl != null) {
                cacheCtrl.putCachedFunctionResult(cacheKey, result);
            }
            return result;
        } finally {
            if (declaringStylesheet != null) {
                ctrl.popPackageStylesheet();
            }
            ctrl.popMergeContext();
            ctrl.setDynamicEvaluation(prevDynamicEvaluation);
            ctrl.popFrame();
            TransformRuntime.popTunnelParams();
            TransformRuntime.popMode();
        }
    }
}
