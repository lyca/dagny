// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.EvaluateInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Compiles {@code <xsl:function>} declarations and inline XPath function expressions
 * into direct {@code Sequence}-returning JVM bytecode methods
 * ({@code public Sequence function_N(Controller, Sequence[])} and {@code invokeFunction}/{@code invokeInlineFunction}).
 */
final class FunctionBytecodeCompiler {

    private FunctionBytecodeCompiler() {}

    static void emitFunctionMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            ClassDesc cdCharSequence,
            ClassDesc cdHelper,
            ClassDesc cdXPathNode,
            ClassDesc cdAvt,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            Map<ForEachInstruction, Integer> forEachIndexMap,
            Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap,
            Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType,
            Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap,
            CompilationContext ctx,
            ChunkManager chunkManager
    ) {
        boolean stylesheetHasPackages = TemplateBodyBytecodeCompiler.hasPackageComponents(stylesheet);
        List<FunctionDefinition> functions = stylesheet.functions();
        for (int i = 0; i < functions.size(); i++) {
            final int fnIdx = i;
            final FunctionDefinition fn = functions.get(i);
            final boolean isSingleSelectSequence = isSingleSelectSequenceBody(fn.body());
            final boolean hasBodyInstructions = fn.body() != null && !fn.body().isEmpty();

            if (!"abstract".equals(fn.visibility()) && hasBodyInstructions && !isSingleSelectSequence) {
                clb.withMethodBody("functionBody_" + fnIdx, MethodDescriptors.MTD_TEMPLATE, ClassFile.ACC_PRIVATE, cob -> {
                    InstructionBytecodeCompiler.emitInstructions(
                            cob, thisClass, fn.body(),
                            MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_NODE_STORE,
                            MethodDescriptors.CD_XML_SERIALIZER, cdCharSequence, cdHelper,
                            cdXPathNode, cdAvt, constantPool, stylesheet,
                            forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                            analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                            namedTemplateMethodMap, stylesheet.defaultMode(), ctx.mergeIndexMap(), chunkManager
                    );
                    cob.return_();
                });
            }

            clb.withMethodBody("function_" + fnIdx, MethodDescriptors.MTD_FUNCTION, ClassFile.ACC_PUBLIC, cob ->
                    emitFunctionMethodBody(cob, thisClass, cdHelper, constantPool, stylesheet, fn, fnIdx, isSingleSelectSequence, stylesheetHasPackages));
        }
    }

    static void emitInvokeFunctionMethod(ClassBuilder clb, ClassDesc thisClass, Stylesheet stylesheet) {
        clb.withMethodBody("invokeFunction", MethodDescriptors.MTD_INVOKE_FUNCTION, ClassFile.ACC_PUBLIC, cob -> {
            int count = stylesheet.functions().size();
            if (count == 0) {
                cob.invokestatic(MethodDescriptors.CD_SEQUENCE, "empty", MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE), true);
                cob.areturn();
                return;
            }
            Label defLabel = cob.newLabel();
            List<SwitchCase> cases = new ArrayList<>(count);
            Map<Integer, Label> caseLabels = new HashMap<>();
            for (int i = 0; i < count; i++) {
                Label l = cob.newLabel();
                caseLabels.put(i, l);
                cases.add(SwitchCase.of(i, l));
            }
            cob.iload(1); // index
            cob.tableswitch(0, count - 1, defLabel, cases);
            for (int i = 0; i < count; i++) {
                cob.labelBinding(caseLabels.get(i));
                cob.aload(0); // this
                cob.aload(2); // controller
                cob.aload(3); // args (Sequence[])
                cob.invokevirtual(thisClass, "function_" + i, MethodDescriptors.MTD_FUNCTION);
                cob.areturn();
            }
            cob.labelBinding(defLabel);
            cob.invokestatic(MethodDescriptors.CD_SEQUENCE, "empty", MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE), true);
            cob.areturn();
        });
    }

    static int emitPendingInlineFunctions(ClassBuilder clb, StylesheetConstantPool constantPool, int processedInline) {
        while (processedInline < constantPool.inlineFunctionCount()) {
            int fnIdx = processedInline++;
            InlineFunctionExpr ife = constantPool.inlineFunctionAt(fnIdx);
            clb.withMethodBody("inlineFn_" + fnIdx, MethodDescriptors.MTD_INLINE_FUNCTION, ClassFile.ACC_PRIVATE, cob -> {
                int storeSlot = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aconst_null();
                cob.astore(storeSlot);
                int contextNodeSlot = cob.allocateLocal(TypeKind.INT);
                cob.iconst_m1();
                cob.istore(contextNodeSlot);
                XPathBytecodeCompiler.emitXPathEvaluation(cob, ife.body(), constantPool, 1, storeSlot, contextNodeSlot);
                cob.areturn();
            });
        }
        return processedInline;
    }

    static int emitPendingXPathChunks(ClassBuilder clb, StylesheetConstantPool constantPool, int processedXPathChunks) {
        while (processedXPathChunks < constantPool.xpathChunkCount()) {
            StylesheetConstantPool.XPathChunkMethod chunk = constantPool.xpathChunkAt(processedXPathChunks++);
            clb.withMethodBody(chunk.name(), MethodDescriptors.MTD_XPATH_CHUNK, ClassFile.ACC_PRIVATE, cob -> {
                chunk.emitter().emit(cob, 1, 2, 3);
                cob.areturn();
            });
        }
        return processedXPathChunks;
    }

    static void emitInvokeInlineFunctionMethod(ClassBuilder clb, ClassDesc thisClass, StylesheetConstantPool constantPool) {
        clb.withMethodBody("invokeInlineFunction", MethodDescriptors.MTD_INVOKE_INLINE_FUNCTION, ClassFile.ACC_PUBLIC, cob -> {
            int count = constantPool.inlineFunctionCount();
            if (count == 0) {
                cob.invokestatic(MethodDescriptors.CD_SEQUENCE, "empty", MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE), true);
                cob.areturn();
                return;
            }
            Label defLabel = cob.newLabel();
            List<SwitchCase> cases = new ArrayList<>(count);
            Map<Integer, Label> caseLabels = new HashMap<>();
            for (int i = 0; i < count; i++) {
                Label l = cob.newLabel();
                caseLabels.put(i, l);
                cases.add(SwitchCase.of(i, l));
            }
            cob.iload(1); // index
            cob.tableswitch(0, count - 1, defLabel, cases);
            for (int i = 0; i < count; i++) {
                cob.labelBinding(caseLabels.get(i));
                cob.aload(0); // this
                cob.aload(2); // controller
                cob.invokevirtual(thisClass, "inlineFn_" + i, MethodDescriptors.MTD_INLINE_FUNCTION);
                cob.areturn();
            }
            cob.labelBinding(defLabel);
            cob.invokestatic(MethodDescriptors.CD_SEQUENCE, "empty", MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE), true);
            cob.areturn();
        });
    }

    private static void emitFunctionMethodBody(
            CodeBuilder cob,
            ClassDesc thisClass,
            ClassDesc cdHelper,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            FunctionDefinition fn,
            int fnIdx,
            boolean isSingleSelectSequence,
            boolean stylesheetHasPackages
    ) {
        String fnName = fn.name() != null ? fn.name() : "";
        if ("abstract".equals(fn.visibility())) {
            cob.loadConstant(fnName);
            cob.invokestatic(cdHelper, "throwAbstractFunctionError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
            cob.invokestatic(MethodDescriptors.CD_SEQUENCE, "empty", MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE), true);
            cob.areturn();
            return;
        }

        cob.aload(1);
        cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "ensureController",
                MethodTypeDesc.of(MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_CONTROLLER));
        cob.astore(1);

        boolean allowDynamicEval = "public".equals(fn.declaredVisibility()) || "final".equals(fn.declaredVisibility());
        if (!allowDynamicEval) {
            cob.aload(1);
            cob.loadConstant(fnName);
            cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "checkDynamicFunctionVisibility",
                    MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, ConstantDescs.CD_String));
        }

        int cacheKeySlot = -1;
        if (fn.cached()) {
            cacheKeySlot = cob.allocateLocal(TypeKind.REFERENCE);
            cob.loadConstant(fnIdx);
            cob.aload(2);
            cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "buildCacheKey",
                    MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_int, MethodDescriptors.CD_SEQUENCE_ARRAY));
            cob.astore(cacheKeySlot);

            Label cacheMissLabel = cob.newLabel();
            cob.aload(1);
            cob.aload(cacheKeySlot);
            cob.invokevirtual(MethodDescriptors.CD_CONTROLLER, "getCachedFunctionResult",
                    MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE, ConstantDescs.CD_Object));
            cob.dup();
            cob.ifnull(cacheMissLabel);
            cob.areturn();
            cob.labelBinding(cacheMissLabel);
            cob.pop();
        }

        boolean hasPackage = fn.declaringStylesheet() != null || stylesheetHasPackages;
        int paramCount = fn.params() != null ? fn.params().size() : 0;
        int prevDynEvalSlot = cob.allocateLocal(TypeKind.INT);
        int resultSlot = cob.allocateLocal(TypeKind.REFERENCE);

        cob.aload(1);
        cob.loadConstant(fnIdx);
        cob.loadConstant(paramCount + 8);
        cob.loadConstant(hasPackage ? 1 : 0);
        cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "enterFunction",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, MethodDescriptors.CD_CONTROLLER, ConstantDescs.CD_int,
                        ConstantDescs.CD_int, ConstantDescs.CD_boolean));
        cob.istore(prevDynEvalSlot);

        SequenceType returnType = resolveReturnType(fn);

        cob.trying(tryBlock -> {
            emitParameterBindings(tryBlock, constantPool, fn, fnName);

            if (fn.body() == null || fn.body().isEmpty()) {
                tryBlock.invokestatic(MethodDescriptors.CD_SEQUENCE, "empty", MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE), true);
            } else if (isSingleSelectSequence) {
                SequenceInstruction seqInst = (SequenceInstruction) fn.body().get(0);
                int nullStoreSlot = tryBlock.allocateLocal(TypeKind.REFERENCE);
                int absentNodeSlot = tryBlock.allocateLocal(TypeKind.INT);
                tryBlock.aconst_null();
                tryBlock.astore(nullStoreSlot);
                tryBlock.iconst_m1();
                tryBlock.istore(absentNodeSlot);
                XPathNode selectAst = BytecodeCompiler.resolveAst(seqInst.selectAst(), seqInst.select(), stylesheet);
                XPathBytecodeCompiler.emitXPathEvaluation(tryBlock, selectAst, constantPool, 1, nullStoreSlot, absentNodeSlot);
            } else {
                emitCollectedBodyCall(tryBlock, thisClass, fnIdx);
            }

            if (returnType != null) {
                int rawSlot = tryBlock.allocateLocal(TypeKind.REFERENCE);
                int retStIdx = constantPool.registerObject(returnType);
                tryBlock.astore(rawSlot);
                tryBlock.loadConstant("function " + fnName + " return");
                tryBlock.aload(rawSlot);
                BytecodeCompiler.emitLoadConstant(tryBlock, retStIdx, MethodDescriptors.CD_SEQUENCE_TYPE);
                tryBlock.invokestatic(MethodDescriptors.CD_TYPE_VALIDATOR, "validateAndCoerceFunctionReturn",
                        MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE, ConstantDescs.CD_String,
                                MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_SEQUENCE_TYPE));
            }
            tryBlock.astore(resultSlot);

            tryBlock.aload(1);
            tryBlock.iload(prevDynEvalSlot);
            tryBlock.loadConstant(hasPackage ? 1 : 0);
            tryBlock.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "exitFunction",
                    MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean));
        }, catches -> catches.catchingAll(catchBlock -> {
            int exSlot = catchBlock.allocateLocal(TypeKind.REFERENCE);
            catchBlock.astore(exSlot);
            catchBlock.aload(1);
            catchBlock.iload(prevDynEvalSlot);
            catchBlock.loadConstant(hasPackage ? 1 : 0);
            catchBlock.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "exitFunction",
                    MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean));
            catchBlock.aload(exSlot);
            catchBlock.athrow();
        }));

        if (fn.cached()) {
            cob.aload(1);
            cob.aload(cacheKeySlot);
            cob.aload(resultSlot);
            cob.invokevirtual(MethodDescriptors.CD_CONTROLLER, "putCachedFunctionResult",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, MethodDescriptors.CD_SEQUENCE));
        }

        cob.aload(resultSlot);
        cob.areturn();
    }

    private static void emitParameterBindings(CodeBuilder tryBlock, StylesheetConstantPool constantPool, FunctionDefinition fn, String fnName) {
        List<ParamInstruction> params = fn.params();
        if (params == null || params.isEmpty()) {
            return;
        }
        boolean hasEvaluate = containsEvaluate(fn.body());
        for (int i = 0; i < params.size(); i++) {
            ParamInstruction param = params.get(i);
            int slotIndex = param.slotIndex();
            if (slotIndex >= 0 && param.asType() == null && !hasEvaluate) {
                tryBlock.aload(1);
                tryBlock.aload(2);
                tryBlock.loadConstant(i);
                tryBlock.loadConstant(slotIndex);
                tryBlock.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "bindFunctionParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_SEQUENCE_ARRAY,
                                ConstantDescs.CD_int, ConstantDescs.CD_int));
                continue;
            }
            tryBlock.aload(1);
            tryBlock.aload(2);
            tryBlock.loadConstant(i);
            tryBlock.loadConstant(slotIndex);
            tryBlock.loadConstant(param.name());
            tryBlock.loadConstant("function " + fnName + " parameter $" + param.name());
            if (param.asType() != null) {
                int stIdx = constantPool.registerObject(param.asType());
                BytecodeCompiler.emitLoadConstant(tryBlock, stIdx, MethodDescriptors.CD_SEQUENCE_TYPE);
            } else {
                tryBlock.aconst_null();
            }
            tryBlock.loadConstant(hasEvaluate ? 1 : 0);
            tryBlock.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "bindFunctionParam",
                    MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_SEQUENCE_ARRAY,
                            ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String,
                            MethodDescriptors.CD_SEQUENCE_TYPE, ConstantDescs.CD_boolean));
        }
    }

    private static boolean containsEvaluate(List<XsltInstruction> instructions) {
        if (instructions == null || instructions.isEmpty()) {
            return false;
        }
        for (XsltInstruction inst : instructions) {
            if (inst instanceof EvaluateInstruction) {
                return true;
            }
            final boolean[] found = new boolean[1];
            DynamicContextRegistrar.visitChildren(inst, childList -> {
                if (!found[0] && containsEvaluate(childList)) {
                    found[0] = true;
                }
            });
            if (found[0]) {
                return true;
            }
        }
        return false;
    }

    private static void emitCollectedBodyCall(CodeBuilder tryBlock, ClassDesc thisClass, int fnIdx) {
        int csSlot = tryBlock.allocateLocal(TypeKind.REFERENCE);
        tryBlock.aload(1);
        tryBlock.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "createFunctionSequenceCollector",
                MethodTypeDesc.of(MethodDescriptors.CD_CAPTURE_SERIALIZER, MethodDescriptors.CD_CONTROLLER));
        tryBlock.astore(csSlot);

        tryBlock.trying(bodyTry -> {
            bodyTry.aload(0);
            bodyTry.aload(1);
            bodyTry.aload(1);
            bodyTry.invokevirtual(MethodDescriptors.CD_CONTROLLER, "initialDocument",
                    MethodTypeDesc.of(MethodDescriptors.CD_NODE_STORE));
            bodyTry.iconst_m1();
            bodyTry.aload(csSlot);
            bodyTry.invokevirtual(thisClass, "functionBody_" + fnIdx, MethodDescriptors.MTD_TEMPLATE);
        }, bodyCatches -> bodyCatches.catchingAll(bodyCatch -> {
            int bodyExSlot = bodyCatch.allocateLocal(TypeKind.REFERENCE);
            bodyCatch.astore(bodyExSlot);
            bodyCatch.aload(1);
            bodyCatch.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "abortFunctionSequenceCollector",
                    MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER));
            bodyCatch.aload(bodyExSlot);
            bodyCatch.athrow();
        }));

        tryBlock.aload(1);
        tryBlock.aload(csSlot);
        tryBlock.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "finishFunctionSequenceCollector",
                MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_XML_SERIALIZER));
    }

    private static boolean isSingleSelectSequenceBody(List<XsltInstruction> body) {
        if (body == null || body.size() != 1) {
            return false;
        }
        return body.get(0) instanceof SequenceInstruction seq
                && (seq.select() != null || seq.selectAst() != null)
                && (seq.children() == null || seq.children().isEmpty());
    }

    private static SequenceType resolveReturnType(FunctionDefinition fn) {
        if (fn.asSequenceType() != null) {
            return fn.asSequenceType();
        }
        if (fn.asType() != null && !fn.asType().isBlank()) {
            return SequenceTypeParser.parse(fn.asType().trim());
        }
        return null;
    }
}
