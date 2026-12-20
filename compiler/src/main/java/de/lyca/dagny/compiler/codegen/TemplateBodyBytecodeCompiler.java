// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Emits template body methods ({@code template_N}), {@code applyTemplatesWithSelect},
 * and indexed body dispatchers ({@code invokeTemplate}, {@code invokeForEachBody},
 * {@code invokeIterateBody}, {@code invokeIterateOnCompletion}).
 */
final class TemplateBodyBytecodeCompiler {

    private TemplateBodyBytecodeCompiler() {}

    static boolean hasPackageComponents(Stylesheet stylesheet) {
        if (stylesheet == null) return false;
        if (stylesheet.templates() != null) {
            for (TemplateRule t : stylesheet.templates()) {
                if (t.declaringStylesheet() != null) return true;
            }
        }
        if (stylesheet.functions() != null) {
            for (FunctionDefinition f : stylesheet.functions()) {
                if (f.declaringStylesheet() != null) return true;
            }
        }
        return false;
    }

    static void emitTemplateMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            String className,
            MethodTypeDesc templateType,
            ClassDesc cdController,
            ClassDesc cdNodeStore,
            ClassDesc cdXmlSerializer,
            ClassDesc cdCharSequence,
            ClassDesc cdHelper,
            ClassDesc cdXPathNode,
            ClassDesc cdAvt,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            Map<Integer, Integer> originalIndexToRank,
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
        boolean stylesheetHasPackages = hasPackageComponents(stylesheet);
        CodegenPoolCache poolCache = constantPool.poolCache();
        java.lang.classfile.constantpool.Utf8Entry templateDescUtf8 =
                (poolCache != null && poolCache.belongsTo(clb.constantPool())) ? poolCache.templateDescUtf8() : null;
        for (int i = 0; i < stylesheet.templates().size(); i++) {
            final int tmplIdx = i;
            TemplateRule rule = stylesheet.templates().get(i);
            boolean trackPackage = rule.declaringStylesheet() != null || stylesheetHasPackages;
            int ruleRank = originalIndexToRank.getOrDefault(i, -1);
            String tmplMethodName = "template_" + i;
            java.util.function.Consumer<java.lang.classfile.CodeBuilder> bodyEmitter = cob -> {
                constantPool.locationTable().enterMethod(tmplMethodName);
                constantPool.locationTable().emit(cob, rule, stylesheet);
                if ("abstract".equals(rule.visibility()) || ("hidden".equals(rule.visibility()) && (rule.body() == null || rule.body().stream().allMatch(c_ -> c_ instanceof ParamInstruction)))) {
                    cob.loadConstant(rule.name() != null ? rule.name() : "");
                    cob.invokestatic(cdHelper, "throwAbstractTemplateError", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    constantPool.locationTable().exitMethod();
                    cob.return_();
                    return;
                }
                cob.aload(1);
                cob.iload(3);
                cob.loadConstant(rule.importPrecedence());
                cob.loadConstant(rule.minImportPrecedence());
                cob.loadConstant(ruleRank);
                cob.loadConstant(rule.declarationId());
                cob.loadConstant(rule.priority());
                XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, rule.asType(), constantPool);
                CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.TR_ENTER_TEMPLATE);
                if (rule.backwardsCompatible()) {
                    cob.iconst_1();
                    CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.TR_PUSH_BC);
                }
                if (rule.contextItemAbsent()) {
                    cob.invokestatic(cdHelper, "enterFocusReset", ConstantDescs.MTD_void);
                    cob.iconst_0();
                    cob.iconst_0();
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));
                    cob.iconst_m1();
                    cob.istore(3);
                }
                if (rule.defaultCollation() != null) {
                    CodegenPoolCache.loadString(cob, constantPool, rule.defaultCollation());
                    CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.TR_PUSH_COLLATION);
                }
                if (trackPackage) {
                    CodegenPoolCache.loadString(cob, constantPool, className);
                    cob.loadConstant(tmplIdx);
                    cob.aload(1);
                    CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.TR_PUSH_TEMPLATE_PKG);
                }
                if (rule.baseUri() != null) {
                    CodegenPoolCache.loadString(cob, constantPool, rule.baseUri());
                    CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.TR_PUSH_BASE_URI);
                }
                int oldTmplSer = -1;
                if (rule.asType() != null) {
                    oldTmplSer = cob.allocateLocal(TypeKind.REFERENCE);
                    cob.aload(4);
                    cob.astore(oldTmplSer);
                    cob.invokestatic(cdHelper, "createTemplateCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer));
                    cob.astore(4);
                }
                boolean needsContextValidation = rule.contextItemAs() != null || "required".equals(rule.contextItemUse());
                boolean hasBody = rule.body() != null && !rule.body().isEmpty();
                if (needsContextValidation || rule.asType() != null || hasBody) {
                    final int finalOldTmplSer = oldTmplSer;
                    cob.trying(tryBlock -> {
                        if (needsContextValidation) {
                            tryBlock.aload(1); // controller
                            tryBlock.aload(2); // store
                            tryBlock.iload(3); // contextNode
                            XPathTypeBytecodeCompiler.emitLoadSequenceType(tryBlock, rule.contextItemAs(), constantPool);
                            CodegenPoolCache.loadString(tryBlock, constantPool, rule.contextItemUse() != null ? rule.contextItemUse() : "required");
                            tryBlock.invokestatic(cdHelper, "validateContextItem", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, MethodDescriptors.CD_SEQUENCE_TYPE, ConstantDescs.CD_String));
                        } else if (rule.asType() == null && !definitelyEmitsBytecode(rule.body())) {
                            tryBlock.nop();
                        }
                        InstructionBytecodeCompiler.emitInstructions(
                                tryBlock, thisClass, rule.body(), cdController, cdNodeStore, cdXmlSerializer,
                                cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                                analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                                stylesheet.defaultMode(), ctx, chunkManager
                        );
                        if (rule.asType() != null) {
                            tryBlock.aload(1);
                            tryBlock.aload(4);
                            tryBlock.invokestatic(cdHelper, "captureTemplateSequence", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdXmlSerializer));
                            tryBlock.aload(finalOldTmplSer);
                            tryBlock.astore(4);
                        }
                    }, catches -> catches.catchingAll(catchBlock -> {
                        int exSlot = catchBlock.allocateLocal(TypeKind.REFERENCE);
                        catchBlock.astore(exSlot);
                        if (rule.baseUri() != null) {
                            CodegenPoolCache.loadString(catchBlock, constantPool, rule.baseUri());
                            CodegenPoolCache.invokeStatic(catchBlock, constantPool, CodegenPoolCache.TR_POP_BASE_URI);
                        }
                        if (rule.defaultCollation() != null) {
                            CodegenPoolCache.invokeStatic(catchBlock, constantPool, CodegenPoolCache.TR_POP_COLLATION);
                        }
                        if (rule.contextItemAbsent()) {
                            catchBlock.invokestatic(cdHelper, "popIteration", ConstantDescs.MTD_void);
                            catchBlock.invokestatic(cdHelper, "exitFocusReset", ConstantDescs.MTD_void);
                        }
                        if (rule.backwardsCompatible()) {
                            CodegenPoolCache.invokeStatic(catchBlock, constantPool, CodegenPoolCache.TR_POP_BC);
                        }
                        if (trackPackage) {
                            catchBlock.aload(1);
                            CodegenPoolCache.invokeStatic(catchBlock, constantPool, CodegenPoolCache.TR_POP_TEMPLATE_PKG);
                        }
                        catchBlock.aload(1);
                        CodegenPoolCache.invokeStatic(catchBlock, constantPool, CodegenPoolCache.TR_ABORT_TEMPLATE);
                        catchBlock.aload(exSlot);
                        catchBlock.athrow();
                    }));
                }
                if (rule.baseUri() != null) {
                    CodegenPoolCache.loadString(cob, constantPool, rule.baseUri());
                    CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.TR_POP_BASE_URI);
                }
                if (rule.defaultCollation() != null) {
                    CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.TR_POP_COLLATION);
                }
                if (rule.contextItemAbsent()) {
                    cob.invokestatic(cdHelper, "popIteration", ConstantDescs.MTD_void);
                    cob.invokestatic(cdHelper, "exitFocusReset", ConstantDescs.MTD_void);
                }
                if (rule.backwardsCompatible()) {
                    CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.TR_POP_BC);
                }
                if (trackPackage) {
                    cob.aload(1);
                    CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.TR_POP_TEMPLATE_PKG);
                }
                cob.aload(1);
                cob.aload(4);
                CodegenPoolCache.invokeStatic(cob, constantPool, CodegenPoolCache.TR_EXIT_TEMPLATE);
                constantPool.locationTable().exitMethod();
                cob.return_();
            };
            if (templateDescUtf8 != null) {
                clb.withMethodBody(clb.constantPool().utf8Entry(tmplMethodName), templateDescUtf8, ClassFile.ACC_PUBLIC, bodyEmitter);
            } else {
                clb.withMethodBody(tmplMethodName, templateType, ClassFile.ACC_PUBLIC, bodyEmitter);
            }
        }
    }

    static void emitApplyTemplatesWithSelect(
            ClassBuilder clb,
            ClassDesc thisClass,
            MethodTypeDesc applyTemplatesSelectType,
            MethodTypeDesc applyTemplatesSelectWithoutCtrlType,
            MethodTypeDesc applyTemplatesType,
            ClassDesc cdStreamingDispatcher,
            ClassDesc cdCompiledStylesheet,
            ClassDesc cdController,
            ClassDesc cdNodeStore,
            ClassDesc cdXPathNode,
            ClassDesc cdHelper
    ) {
        // Synthesize applyTemplatesWithSelect(Controller, NodeStore, int, Object, String, XmlSerializer)V
        clb.withMethodBody("applyTemplatesWithSelect", applyTemplatesSelectType, ClassFile.ACC_PUBLIC, cob -> {
            Label lNonStreamingAts = cob.newLabel();
            cob.aload(1); // controller
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.invokestatic(cdStreamingDispatcher, "isStreaming", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdController, cdNodeStore, ConstantDescs.CD_int));
            cob.ifeq(lNonStreamingAts);

            cob.aload(0); // this
            cob.aload(1); // controller
            cob.aload(4); // select
            cob.aload(5); // mode
            cob.aload(6); // serializer
            cob.invokestatic(cdStreamingDispatcher, "dispatchApplyTemplates", MethodTypeDesc.of(
                    ConstantDescs.CD_void,
                    cdCompiledStylesheet, cdController, ConstantDescs.CD_Object, ConstantDescs.CD_String, MethodDescriptors.CD_XML_SERIALIZER
            ));
            cob.return_();

            cob.labelBinding(lNonStreamingAts);
            cob.aload(1); // controller
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.invokestatic(cdHelper, "resolveStore", MethodTypeDesc.of(cdNodeStore, cdController, cdNodeStore, ConstantDescs.CD_int));
            cob.astore(2); // resolved store
            cob.aload(1); // controller
            cob.iload(3); // contextNode
            cob.invokestatic(cdHelper, "resolveNodeId", MethodTypeDesc.of(ConstantDescs.CD_int, cdController, ConstantDescs.CD_int));
            cob.istore(3); // resolved contextNode

            cob.aload(1); // controller
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.aload(4); // select
            cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdController, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
            cob.astore(7); // nodes array in slot 7

            cob.iconst_0();
            cob.istore(8);

            Label loopCheck = cob.newLabel();
            Label loopBody = cob.newLabel();

            cob.goto_(loopCheck);

            cob.labelBinding(loopBody);
            cob.aload(1); // controller
            cob.iload(8);
            cob.iconst_1();
            cob.iadd();
            cob.aload(7);
            cob.arraylength();
            cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_int));

            cob.aload(0); // this
            cob.aload(1); // controller
            cob.aload(2); // store
            cob.aload(7); // nodes
            cob.iload(8); // i
            cob.iaload(); // nodes[i]
            cob.aload(5); // mode
            cob.aload(6); // serializer
            cob.invokevirtual(thisClass, "applyTemplates", applyTemplatesType);

            cob.aload(1); // controller
            cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));

            cob.iinc(8, 1);

            cob.labelBinding(loopCheck);
            cob.iload(8); // i
            cob.aload(7); // nodes
            cob.arraylength();
            cob.if_icmplt(loopBody);

            cob.return_();
        });

        // Delegating overload: applyTemplatesWithSelect(NodeStore, int, Object, String, XmlSerializer)
        clb.withMethodBody("applyTemplatesWithSelect", applyTemplatesSelectWithoutCtrlType, ClassFile.ACC_PUBLIC, cob -> {
            cob.aload(0);
            cob.aconst_null();
            cob.aload(1);
            cob.iload(2);
            cob.aload(3);
            cob.aload(4);
            cob.aload(5);
            cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
            cob.return_();
        });
    }

    static void emitBodyDispatchers(
            ClassBuilder clb,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
            ClassDesc cdController,
            ClassDesc cdNodeStore,
            ClassDesc cdXmlSerializer,
            List<ForEachInstruction> forEachList,
            List<IterateInstruction> iterateList,
            Stylesheet stylesheet,
            StylesheetConstantPool constantPool
    ) {
        MethodTypeDesc dispatchType = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);
        emitIndexedSwitchDispatcher(clb, thisClass, dispatchType, templateType, "invokeForEachBody", "forEachBody_", forEachList.size(), null);
        emitIndexedSwitchDispatcher(clb, thisClass, dispatchType, templateType, "invokeIterateBody", "iterateBody_", iterateList.size(), null);

        // Synthesize invokeIterateOnCompletion
        clb.withMethodBody("invokeIterateOnCompletion", dispatchType, ClassFile.ACC_PUBLIC, cob -> {
            List<Integer> onCompIndices = new ArrayList<>();
            for (int i = 0; i < iterateList.size(); i++) {
                if (iterateList.get(i).onCompletion() != null) {
                    onCompIndices.add(i);
                }
            }
            if (onCompIndices.isEmpty()) {
                cob.return_();
                return;
            }
            for (int idx : onCompIndices) {
                Label next = cob.newLabel();
                cob.iload(1);
                cob.loadConstant(idx);
                cob.if_icmpne(next);
                cob.aload(0); // this
                cob.aload(2); // controller
                cob.aload(3); // store
                cob.iload(4); // contextNode
                cob.aload(5); // serializer
                cob.invokevirtual(thisClass, "iterateOnCompletion_" + idx, templateType);
                cob.return_();
                cob.labelBinding(next);
            }
            cob.return_();
        });

        emitIndexedSwitchDispatcher(clb, thisClass, dispatchType, templateType, "invokeTemplate", "template_", stylesheet.templates().size(), constantPool);
    }

    private static void emitIndexedSwitchDispatcher(
            ClassBuilder clb,
            ClassDesc thisClass,
            MethodTypeDesc dispatchType,
            MethodTypeDesc templateType,
            String methodName,
            String targetPrefix,
            int count,
            StylesheetConstantPool constantPool
    ) {
        boolean isTemplateTarget = constantPool != null && "template_".equals(targetPrefix);
        PartitionedSwitchEmitter.emit(
                clb,
                thisClass,
                methodName,
                dispatchType,
                count,
                (cob, i) -> {
                    cob.aload(0); // this
                    cob.aload(2); // controller
                    cob.aload(3); // store
                    cob.iload(4); // contextNode
                    cob.aload(5); // serializer
                    if (isTemplateTarget) {
                        CodegenPoolCache.invokeThisTemplate(cob, constantPool, thisClass, i);
                    } else {
                        cob.invokevirtual(thisClass, targetPrefix + i, templateType);
                    }
                    cob.return_();
                },
                cob -> cob.return_());
    }

    private static boolean definitelyEmitsBytecode(List<XsltInstruction> instructions) {
        if (instructions == null || instructions.isEmpty()) {
            return false;
        }
        for (XsltInstruction inst : instructions) {
            if (!(inst instanceof IfInstruction
                    || inst instanceof FallbackInstruction
                    || inst instanceof SourceDocumentInstruction
                    || inst instanceof ForkInstruction)) {
                return true;
            }
        }
        return false;
    }
}
