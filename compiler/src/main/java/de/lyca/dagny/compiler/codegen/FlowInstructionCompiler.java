// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeKeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.transform.MergePreparer;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.emitSortSelectArray;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.isStreamableExpr;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.resolveAst;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.resolvePatternAst;
import static de.lyca.dagny.compiler.codegen.InstructionBytecodeCompiler.emitInstructions;

/**
 * Compiles bytecode methods for flow and iterative XSLT instructions:
 * for-each, for-each-group, iterate, analyze-string, and merge.
 */
final class FlowInstructionCompiler {

    private static final ClassDesc cdSegment = ClassDesc.of("de.lyca.dagny.runtime.grouping.AnalyzeStringSegment");
    private static final ClassDesc cdGroupState = ClassDesc.of("de.lyca.dagny.runtime.grouping.GroupExecutionState");
    private static final ClassDesc cdGroupingRuntime = ClassDesc.of("de.lyca.dagny.runtime.grouping.GroupingRuntime");
    private static final ClassDesc cdIterateExecutionState = ClassDesc.of("de.lyca.dagny.runtime.transform.IterateRuntime$IterateExecutionState");
    private static final ClassDesc cdCopyRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime");
    private static final ClassDesc cdMergeState = ClassDesc.of("de.lyca.dagny.runtime.transform.MergeExecutionState");
    private static final ClassDesc cdMergePreparerUtil = ClassDesc.of("de.lyca.dagny.runtime.transform.MergePreparer");
    private static final ClassDesc cdMergePlan = ClassDesc.of("de.lyca.dagny.runtime.transform.MergePreparer$MergePlan");

    private FlowInstructionCompiler() {}

    static void emitFlowMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
            MethodTypeDesc forEachType,
            MethodTypeDesc analyzeStringType,
            ClassDesc cdStreamingDispatcher,
            ClassDesc cdCompiledStylesheet,
            ClassDesc cdController,
            ClassDesc cdNodeStore,
            ClassDesc cdXmlSerializer,
            ClassDesc cdCharSequence,
            ClassDesc cdHelper,
            ClassDesc cdXPathNode,
            ClassDesc cdAvt,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            List<ForEachInstruction> forEachList,
            List<ForEachGroupInstruction> forEachGroupList,
            List<IterateInstruction> iterateList,
            List<AnalyzeStringInstruction> analyzeStringList,
            List<MergeInstruction> mergeList,
            Map<ForEachInstruction, Integer> forEachIndexMap,
            Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap,
            Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap,
            CompilationContext ctx,
            ChunkManager chunkManager
    ) {
        PerformSortCompiler.emitForEachMethods(clb, thisClass, templateType, forEachType, cdStreamingDispatcher, cdCompiledStylesheet,
                cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                constantPool, stylesheet, forEachList, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                ctx, chunkManager);

        emitForEachGroupMethods(clb, thisClass, templateType, forEachType, cdController, cdNodeStore, cdXmlSerializer,
                cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachGroupList,
                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                sourceDocumentIndexMap, namedTemplateMethodMap, ctx, chunkManager);

        emitIterateMethods(clb, thisClass, templateType, forEachType, cdStreamingDispatcher, cdCompiledStylesheet,
                cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                constantPool, stylesheet, iterateList, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                ctx, chunkManager);

        emitAnalyzeStringMethods(clb, thisClass, templateType, analyzeStringType, cdController, cdNodeStore,
                cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                analyzeStringList, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                sourceDocumentIndexMap, namedTemplateMethodMap, ctx, chunkManager);

        emitMergeMethods(clb, thisClass, templateType, cdCompiledStylesheet, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence,
                cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, mergeList, forEachIndexMap,
                forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                sourceDocumentIndexMap, namedTemplateMethodMap, ctx, chunkManager);
    }

    private static void emitForEachGroupMethods(
            ClassBuilder clb, ClassDesc thisClass, MethodTypeDesc templateType, MethodTypeDesc forEachType,
            ClassDesc cdController, ClassDesc cdNodeStore, ClassDesc cdXmlSerializer, ClassDesc cdCharSequence,
            ClassDesc cdHelper, ClassDesc cdXPathNode, ClassDesc cdAvt, StylesheetConstantPool constantPool,
            Stylesheet stylesheet, List<ForEachGroupInstruction> forEachGroupList,
            Map<ForEachInstruction, Integer> forEachIndexMap, Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap, Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType, Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap, CompilationContext ctx,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < forEachGroupList.size(); i++) {
            ForEachGroupInstruction feg = forEachGroupList.get(i);
            final int fegIdx = i;

            clb.withMethodBody("forEachGroup_" + fegIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                constantPool.locationTable().enterMethod("forEachGroup_" + fegIdx);
                constantPool.locationTable().emit(cob, feg, stylesheet);
                int collationSlot = cob.allocateLocal(TypeKind.REFERENCE);
                AvtBytecodeCompiler.emitNullableAvtEvaluation(cob, feg.collationTemplate(), feg.collation(), constantPool, 1, 2, 3);
                cob.astore(collationSlot);
                int sortOrdersSlot = cob.allocateLocal(TypeKind.REFERENCE);
                int sortDataTypesSlot = cob.allocateLocal(TypeKind.REFERENCE);
                if (feg.sorts() != null && !feg.sorts().isEmpty()) {
                    AvtBytecodeCompiler.emitAvtArray(cob, feg.sorts(), SortInstruction::orderTemplate, SortInstruction::order, "", false, constantPool, 1, 2, 3);
                    cob.astore(sortOrdersSlot);
                    AvtBytecodeCompiler.emitAvtArray(cob, feg.sorts(), SortInstruction::dataTypeTemplate, SortInstruction::dataType, null, true, constantPool, 1, 2, 3);
                    cob.astore(sortDataTypesSlot);
                } else {
                    cob.aconst_null();
                    cob.astore(sortOrdersSlot);
                    cob.aconst_null();
                    cob.astore(sortDataTypesSlot);
                }

                cob.aload(1).aload(2); // controller, store
                cob.iload(3); // contextNode
                cob.aload(4); // select
                AuxExprPatternBytecodeCompiler.emitCompiledXPathRef(cob, constantPool, feg, 0,
                        resolveAst(feg.groupByAst(), feg.groupBy(), stylesheet), cdXPathNode);
                AuxExprPatternBytecodeCompiler.emitCompiledXPathRef(cob, constantPool, feg, 1,
                        resolveAst(feg.groupAdjacentAst(), feg.groupAdjacent(), stylesheet), cdXPathNode);
                AuxExprPatternBytecodeCompiler.emitCompiledPatternRef(cob, constantPool, feg, 0,
                        resolvePatternAst(feg.groupStartingWithAst(), feg.groupStartingWith(), null, stylesheet), cdXPathNode);
                AuxExprPatternBytecodeCompiler.emitCompiledPatternRef(cob, constantPool, feg, 1,
                        resolvePatternAst(feg.groupEndingWithAst(), feg.groupEndingWith(), null, stylesheet), cdXPathNode);
                cob.aload(collationSlot);
                if (feg.defaultCollation() != null) cob.ldc(feg.defaultCollation()); else cob.aconst_null();
                cob.loadConstant(feg.composite() ? 1 : 0);
                if (feg.sorts() != null && !feg.sorts().isEmpty()) {
                    emitSortSelectArray(cob, constantPool, feg.sorts(), stylesheet, cdXPathNode);
                } else {
                    cob.aconst_null();
                }
                cob.aload(sortOrdersSlot);
                cob.aload(sortDataTypesSlot);

                cob.invokestatic(cdGroupingRuntime, "prepareForEachGroupResolved", MethodTypeDesc.of(
                        cdGroupState, cdController, cdNodeStore, ConstantDescs.CD_int,
                        ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_Object,
                        ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_boolean, ConstantDescs.CD_Object.arrayType(),
                        ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType()
                ));
                int stateSlot = cob.allocateLocal(TypeKind.REFERENCE);
                int gSlot = cob.allocateLocal(TypeKind.INT);
                cob.astore(stateSlot);

                cob.iconst_0();
                cob.istore(gSlot);

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);
                cob.aload(stateSlot);
                cob.iload(gSlot);
                if (feg.bindGroup() != null) cob.ldc(feg.bindGroup()); else cob.aconst_null();
                if (feg.bindGroupingKey() != null) cob.ldc(feg.bindGroupingKey()); else cob.aconst_null();
                cob.invokevirtual(cdGroupState, "enterGroup", MethodTypeDesc.of(
                        ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String
                ));

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.aload(stateSlot); // state
                cob.iload(gSlot); // g
                cob.invokevirtual(cdGroupState, "getGroupInitialNode", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                cob.aload(5); // serializer
                cob.invokevirtual(thisClass, "forEachGroupBody_" + fegIdx, templateType);

                cob.aload(stateSlot);
                cob.invokevirtual(cdGroupState, "exitGroup", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.iinc(gSlot, 1);

                cob.labelBinding(loopCheck);
                cob.iload(gSlot);
                cob.aload(stateSlot);
                cob.invokevirtual(cdGroupState, "groupCount", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.if_icmplt(loopBody);

                constantPool.locationTable().exitMethod();
                cob.return_();
            });

            clb.withMethodBody("forEachGroupBody_" + fegIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                constantPool.locationTable().enterMethod("forEachGroupBody_" + fegIdx);
                constantPool.locationTable().emit(cob, feg, stylesheet);
                cob.aload(1).invokestatic(cdHelper, "enterFocusEstablished", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                cob.aload(1).invokestatic(cdHelper, "enterTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                cob.aload(1).invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                emitInstructions(cob, thisClass, feg.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence,
                        cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap,
                        iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                        namedTemplateMethodMap, stylesheet.defaultMode(), ctx.mergeIndexMap(), chunkManager);
                cob.aload(1).invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(1).invokestatic(cdHelper, "exitTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                cob.aload(1).invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                constantPool.locationTable().exitMethod();
                cob.return_();
            });
        }
    }

    private static void emitIterateMethods(
            ClassBuilder clb, ClassDesc thisClass, MethodTypeDesc templateType, MethodTypeDesc forEachType,
            ClassDesc cdStreamingDispatcher, ClassDesc cdCompiledStylesheet, ClassDesc cdController,
            ClassDesc cdNodeStore, ClassDesc cdXmlSerializer, ClassDesc cdCharSequence, ClassDesc cdHelper,
            ClassDesc cdXPathNode, ClassDesc cdAvt, StylesheetConstantPool constantPool, Stylesheet stylesheet,
            List<IterateInstruction> iterateList,
            Map<ForEachInstruction, Integer> forEachIndexMap, Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap, Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType, Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap, CompilationContext ctx,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < iterateList.size(); i++) {
            IterateInstruction iter = iterateList.get(i);
            final int iterIdx = i;

            clb.withMethodBody("iterate_" + iterIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                constantPool.locationTable().enterMethod("iterate_" + iterIdx);
                constantPool.locationTable().emit(cob, iter, stylesheet);
                cob.aload(1).invokestatic(cdHelper, "pushIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));

                for (ParamInstruction param : iter.params()) {
                    constantPool.locationTable().emit(cob, param, stylesheet);
                    if (param.select() != null || param.selectAst() != null) {
                        cob.aload(1).aload(2).iload(3); // controller, store, contextNode
                        if (param.slotIndex() >= 0) {
                            cob.loadConstant(param.slotIndex());
                        }
                        cob.loadConstant(param.name());
                        XPathNode paramSelectAst = resolveAst(param.selectAst(), param.select(), stylesheet);
                        XPathBytecodeCompiler.emitXPathEvaluation(cob, paramSelectAst, constantPool, 1, 2, 3);
                        if (param.slotIndex() >= 0) {
                            if (param.asType() != null) {
                                XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, param.asType(), constantPool);
                                cob.invokestatic(cdHelper, "bindIterateParam", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, MethodDescriptors.CD_SEQUENCE_TYPE));
                            } else {
                                cob.invokestatic(cdHelper, "bindIterateParam", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                            }
                        } else {
                            if (param.asType() != null) {
                                XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, param.asType(), constantPool);
                                cob.invokestatic(cdHelper, "bindIterateParam", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, MethodDescriptors.CD_SEQUENCE_TYPE));
                            } else {
                                cob.invokestatic(cdHelper, "bindIterateParam", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                            }
                        }
                    } else {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : param.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        cob.aload(1);
                        if (param.slotIndex() >= 0) {
                            cob.loadConstant(param.slotIndex());
                        }
                        cob.loadConstant(param.name());
                        if (param.body().isEmpty() && param.asType() != null) {
                            cob.aconst_null();
                        } else {
                            cob.loadConstant(sb.toString());
                        }
                        if (param.slotIndex() >= 0) {
                            if (param.asType() != null) {
                                XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, param.asType(), constantPool);
                                cob.invokestatic(cdHelper, "bindIterateParamLiteral", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, MethodDescriptors.CD_SEQUENCE_TYPE));
                            } else {
                                cob.invokestatic(cdHelper, "bindIterateParamLiteral", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        } else {
                            if (param.asType() != null) {
                                XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, param.asType(), constantPool);
                                cob.invokestatic(cdHelper, "bindIterateParamLiteral", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_String, ConstantDescs.CD_String, MethodDescriptors.CD_SEQUENCE_TYPE));
                            } else {
                                cob.invokestatic(cdHelper, "bindIterateParamLiteral", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        }
                    }
                }
                constantPool.locationTable().emit(cob, iter, stylesheet);

                Label lNonStreamingIter = cob.newLabel();
                boolean streamableSelect = isStreamableExpr(iter.selectAst());
                if (streamableSelect) {
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.invokestatic(cdStreamingDispatcher, "isStreaming", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdController, cdNodeStore, ConstantDescs.CD_int));
                    cob.ifeq(lNonStreamingIter);

                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.loadConstant(iterIdx);
                    cob.aload(4); // select
                    cob.aload(5); // serializer
                    cob.loadConstant(iter.onCompletion() != null ? 1 : 0);
                    cob.invokestatic(cdStreamingDispatcher, "runStreamingIterate", MethodTypeDesc.of(
                            ConstantDescs.CD_void,
                            cdCompiledStylesheet, cdController, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer, ConstantDescs.CD_boolean
                    ));
                    cob.aload(1).invokestatic(cdHelper, "popIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    cob.return_();

                    cob.labelBinding(lNonStreamingIter);
                }
                cob.aload(1).aload(2).iload(3).aload(4); // controller, store, contextNode, select
                cob.invokestatic(cdHelper, "prepareIterate", MethodTypeDesc.of(cdIterateExecutionState, cdController, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                cob.astore(6); // IterateExecutionState in slot 6

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();
                Label loopBreak = cob.newLabel();
                Label loopEnd = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);
                cob.aload(1);
                cob.aload(6).invokevirtual(cdIterateExecutionState, "position", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.aload(6).invokevirtual(cdIterateExecutionState, "size", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_int));

                cob.aload(0).aload(1).aload(2); // this, controller, store
                cob.aload(6).invokevirtual(cdIterateExecutionState, "currentContextNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.aload(5); // serializer
                cob.invokevirtual(thisClass, "iterateBody_" + iterIdx, templateType);

                cob.aload(1).invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));

                cob.aload(1).invokestatic(cdHelper, "isIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdController));
                cob.ifne(loopBreak);

                cob.aload(1).invokestatic(cdHelper, "advanceIterateParams", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));

                cob.labelBinding(loopCheck);
                cob.aload(6); // state
                cob.invokevirtual(cdIterateExecutionState, "advance", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                cob.ifne(loopBody);

                cob.aload(6); // state
                cob.invokevirtual(cdIterateExecutionState, "close", MethodTypeDesc.of(ConstantDescs.CD_void));

                if (iter.onCompletion() != null) {
                    cob.aload(0).aload(1).aload(2).loadConstant(-1).aload(5);
                    cob.invokevirtual(thisClass, "iterateOnCompletion_" + iterIdx, templateType);
                }
                cob.goto_(loopEnd);

                cob.labelBinding(loopBreak);
                cob.aload(6).invokevirtual(cdIterateExecutionState, "close", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(1).invokestatic(cdHelper, "clearIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));

                cob.labelBinding(loopEnd);
                cob.aload(1).invokestatic(cdHelper, "popIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                constantPool.locationTable().exitMethod();
                cob.return_();
            });

            if (InstructionChunker.hasBreak(iter.body())) {
                clb.withMethodBody("iterateBodyRaw_" + iterIdx, templateType, ClassFile.ACC_PRIVATE, cob -> {
                    constantPool.locationTable().enterMethod("iterateBodyRaw_" + iterIdx);
                    constantPool.locationTable().emit(cob, iter, stylesheet);
                    emitInstructions(cob, thisClass, iter.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence,
                            cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap,
                            iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                            namedTemplateMethodMap, stylesheet.defaultMode(), ctx.mergeIndexMap(), chunkManager);
                    constantPool.locationTable().exitMethod();
                    cob.return_();
                });
                clb.withMethodBody("iterateBody_" + iterIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(1).invokestatic(cdHelper, "enterIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    cob.trying(tryBlock -> {
                        tryBlock.aload(0).aload(1).aload(2).iload(3).aload(4);
                        tryBlock.invokevirtual(thisClass, "iterateBodyRaw_" + iterIdx, templateType);
                        tryBlock.aload(1).invokestatic(cdHelper, "exitIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    }, catches -> catches.catchingAll(catchBlock -> {
                        int exSlot = catchBlock.allocateLocal(TypeKind.REFERENCE);
                        catchBlock.astore(exSlot);
                        catchBlock.aload(1).invokestatic(cdHelper, "exitIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                        catchBlock.aload(exSlot);
                        catchBlock.athrow();
                    }));
                    cob.return_();
                });
            } else {
                clb.withMethodBody("iterateBody_" + iterIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    constantPool.locationTable().enterMethod("iterateBody_" + iterIdx);
                    constantPool.locationTable().emit(cob, iter, stylesheet);
                    cob.aload(1).invokestatic(cdHelper, "enterIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    emitInstructions(cob, thisClass, iter.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence,
                            cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap,
                            iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                            namedTemplateMethodMap, stylesheet.defaultMode(), ctx.mergeIndexMap(), chunkManager);
                    cob.aload(1).invokestatic(cdHelper, "exitIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    constantPool.locationTable().exitMethod();
                    cob.return_();
                });
            }

            if (iter.onCompletion() != null) {
                clb.withMethodBody("iterateOnCompletion_" + iterIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    constantPool.locationTable().enterMethod("iterateOnCompletion_" + iterIdx);
                    constantPool.locationTable().emit(cob, iter.onCompletion(), stylesheet);
                    cob.aload(1).invokestatic(cdHelper, "enterIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    cob.aload(1).invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    cob.aload(1).iconst_0().iconst_0();
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_int));
                    if (iter.onCompletion().select() != null || iter.onCompletion().selectAst() != null) {
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        XPathNode compSelectAst = resolveAst(iter.onCompletion().selectAst(), iter.onCompletion().select(), stylesheet);
                        XPathBytecodeCompiler.emitXPathEvaluation(cob, compSelectAst, constantPool, 1, 2, 3);
                        cob.aload(4); // serializer
                        cob.invokestatic(cdCopyRuntime, "sequence",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                    }
                    if (iter.onCompletion().body() != null && !iter.onCompletion().body().isEmpty()) {
                        emitInstructions(cob, thisClass, iter.onCompletion().body(), cdController, cdNodeStore, cdXmlSerializer,
                                cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap,
                                forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                                sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(),
                                ctx.mergeIndexMap(), chunkManager);
                    }
                    cob.aload(1).invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    cob.aload(1).invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    cob.aload(1).invokestatic(cdHelper, "exitIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                    constantPool.locationTable().exitMethod();
                    cob.return_();
                });
            }
        }
    }

    private static void emitAnalyzeStringMethods(
            ClassBuilder clb, ClassDesc thisClass, MethodTypeDesc templateType, MethodTypeDesc analyzeStringType,
            ClassDesc cdController, ClassDesc cdNodeStore, ClassDesc cdXmlSerializer, ClassDesc cdCharSequence,
            ClassDesc cdHelper, ClassDesc cdXPathNode, ClassDesc cdAvt, StylesheetConstantPool constantPool,
            Stylesheet stylesheet, List<AnalyzeStringInstruction> analyzeStringList,
            Map<ForEachInstruction, Integer> forEachIndexMap, Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap, Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap, CompilationContext ctx,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < analyzeStringList.size(); i++) {
            final int asiIdx = i;
            AnalyzeStringInstruction asi = analyzeStringList.get(i);

            if (asi.matchingSubstring() != null && !asi.matchingSubstring().isEmpty()) {
                clb.withMethodBody("analyzeStringMatching_" + asiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    constantPool.locationTable().enterMethod("analyzeStringMatching_" + asiIdx);
                    constantPool.locationTable().emit(cob, asi, stylesheet);
                    emitInstructions(cob, thisClass, asi.matchingSubstring(), cdController, cdNodeStore, cdXmlSerializer,
                            cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap,
                            forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(),
                            ctx.mergeIndexMap(), chunkManager);
                    constantPool.locationTable().exitMethod();
                    cob.return_();
                });
            }
            if (asi.nonMatchingSubstring() != null && !asi.nonMatchingSubstring().isEmpty()) {
                clb.withMethodBody("analyzeStringNonMatching_" + asiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    constantPool.locationTable().enterMethod("analyzeStringNonMatching_" + asiIdx);
                    constantPool.locationTable().emit(cob, asi, stylesheet);
                    emitInstructions(cob, thisClass, asi.nonMatchingSubstring(), cdController, cdNodeStore, cdXmlSerializer,
                            cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap,
                            forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(),
                            ctx.mergeIndexMap(), chunkManager);
                    constantPool.locationTable().exitMethod();
                    cob.return_();
                });
            }
            clb.withMethodBody("analyzeString_" + asiIdx, analyzeStringType, ClassFile.ACC_PUBLIC, cob -> {
                constantPool.locationTable().enterMethod("analyzeString_" + asiIdx);
                constantPool.locationTable().emit(cob, asi, stylesheet);
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(4); // select
                cob.aload(5); // regex
                cob.aload(6); // flags
                cob.invokestatic(cdGroupingRuntime, "prepareAnalyzeStringSegmentsResolved", MethodTypeDesc.of(
                        ClassDesc.of("java.util.List"), cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_String, ConstantDescs.CD_String
                ));
                cob.astore(8); // segments list in slot 8

                cob.aload(8);
                cob.invokeinterface(ClassDesc.of("java.util.List"), "size", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.istore(9); // totalSegments in slot 9

                cob.iconst_0();
                cob.istore(10); // s = 0 in slot 10

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();

                cob.goto_(loopCheck);
                cob.labelBinding(loopBody);

                cob.aload(8);
                cob.iload(10);
                cob.invokeinterface(ClassDesc.of("java.util.List"), "get", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_int));
                cob.checkcast(cdSegment);
                cob.astore(11); // segment in slot 11

                cob.aload(11);
                cob.invokevirtual(cdSegment, "synthId", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.istore(12); // synthId in slot 12

                cob.aload(1).iload(10).iconst_1().iadd().iload(9);
                cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_int));

                cob.aload(1);
                cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.aload(11);
                cob.invokevirtual(cdSegment, "groups", MethodTypeDesc.of(ConstantDescs.CD_String.arrayType()));
                cob.invokestatic(cdHelper, "pushRegexGroups", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String.arrayType()));

                Label isNonMatch = cob.newLabel();
                Label endBranch = cob.newLabel();

                cob.aload(11);
                cob.invokevirtual(cdSegment, "isMatch", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                cob.ifeq(isNonMatch);

                if (asi.matchingSubstring() != null && !asi.matchingSubstring().isEmpty()) {
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(12); // synthId (contextNode)
                    cob.aload(7); // serializer
                    cob.invokevirtual(thisClass, "analyzeStringMatching_" + asiIdx, templateType);
                }
                cob.goto_(endBranch);

                cob.labelBinding(isNonMatch);
                if (asi.nonMatchingSubstring() != null && !asi.nonMatchingSubstring().isEmpty()) {
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(12); // synthId (contextNode)
                    cob.aload(7); // serializer
                    cob.invokevirtual(thisClass, "analyzeStringNonMatching_" + asiIdx, templateType);
                }

                cob.labelBinding(endBranch);
                cob.invokestatic(cdHelper, "popRegexGroups", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(1).invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(1).invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));

                cob.iinc(10, 1); // s++

                cob.labelBinding(loopCheck);
                cob.iload(10);
                cob.iload(9);
                cob.if_icmplt(loopBody);

                constantPool.locationTable().exitMethod();
                cob.return_();
            });
        }
    }

    private static void emitMergeMethods(
            ClassBuilder clb, ClassDesc thisClass, MethodTypeDesc templateType,
            ClassDesc cdCompiledStylesheet,
            ClassDesc cdController, ClassDesc cdNodeStore, ClassDesc cdXmlSerializer, ClassDesc cdCharSequence,
            ClassDesc cdHelper, ClassDesc cdXPathNode, ClassDesc cdAvt, StylesheetConstantPool constantPool,
            Stylesheet stylesheet, List<MergeInstruction> mergeList,
            Map<ForEachInstruction, Integer> forEachIndexMap, Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap, Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType, Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap, CompilationContext ctx,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < mergeList.size(); i++) {
            MergeInstruction mi = mergeList.get(i);
            final int miIdx = i;
            List<MergeSourceDefinition> sources = mi.sources() != null ? mi.sources() : List.of();
            MergePreparer.SourcePlan[] sourcePlans = new MergePreparer.SourcePlan[sources.size()];
            List<MergeKeyDefinition> allKeys = new ArrayList<>();
            for (int s = 0; s < sources.size(); s++) {
                MergeSourceDefinition src = sources.get(s);
                List<MergeKeyDefinition> keys = src.mergeKeys() != null ? src.mergeKeys() : List.of();
                allKeys.addAll(keys);
                MergePreparer.KeyPlan[] keyPlans = new MergePreparer.KeyPlan[keys.size()];
                for (int k = 0; k < keys.size(); k++) {
                    MergeKeyDefinition mk = keys.get(k);
                    int mkSelectIdx = constantPool.compiledXPathIndex(mk, 0);
                    int mkBodyIdx = (mk.children() != null && !mk.children().isEmpty()) ? constantPool.compiledBodyIndex(mk) : -1;
                    keyPlans[k] = new MergePreparer.KeyPlan(mkSelectIdx, mkBodyIdx);
                }
                boolean sortBeforeMerge = "yes".equalsIgnoreCase(src.sortBeforeMerge())
                        || "true".equalsIgnoreCase(src.sortBeforeMerge())
                        || "1".equals(src.sortBeforeMerge());
                boolean isStreamable = "yes".equalsIgnoreCase(src.streamable())
                        || "true".equalsIgnoreCase(src.streamable())
                        || "1".equals(src.streamable());
                sourcePlans[s] = new MergePreparer.SourcePlan(
                        src.name(),
                        sortBeforeMerge,
                        isStreamable,
                        src.baseUri(),
                        src.useAccumulators(),
                        constantPool.compiledXPathIndex(src, 0),
                        constantPool.compiledXPathIndex(src, 1),
                        constantPool.compiledXPathIndex(src, 2),
                        keyPlans
                );
            }
            int mergePlanIdx = constantPool.registerObject(new MergePreparer.MergePlan(stylesheet.defaultCollation(), sourcePlans));

            clb.withMethodBody("merge_" + miIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                constantPool.locationTable().enterMethod("merge_" + miIdx);
                constantPool.locationTable().emit(cob, mi, stylesheet);
                int ordersSlot = cob.allocateLocal(TypeKind.REFERENCE);
                AvtBytecodeCompiler.emitAvtArray(cob, allKeys, MergeKeyDefinition::orderTemplate, MergeKeyDefinition::order, "ascending", false, constantPool, 1, 2, 3);
                cob.astore(ordersSlot);
                int langsSlot = cob.allocateLocal(TypeKind.REFERENCE);
                AvtBytecodeCompiler.emitAvtArray(cob, allKeys, MergeKeyDefinition::langTemplate, MergeKeyDefinition::lang, "", false, constantPool, 1, 2, 3);
                cob.astore(langsSlot);
                int caseOrdersSlot = cob.allocateLocal(TypeKind.REFERENCE);
                AvtBytecodeCompiler.emitAvtArray(cob, allKeys, MergeKeyDefinition::caseOrderTemplate, MergeKeyDefinition::caseOrder, "", false, constantPool, 1, 2, 3);
                cob.astore(caseOrdersSlot);
                int dataTypesSlot = cob.allocateLocal(TypeKind.REFERENCE);
                AvtBytecodeCompiler.emitAvtArray(cob, allKeys, MergeKeyDefinition::dataTypeTemplate, MergeKeyDefinition::dataType, "text", false, constantPool, 1, 2, 3);
                cob.astore(dataTypesSlot);
                int collationsSlot = cob.allocateLocal(TypeKind.REFERENCE);
                AvtBytecodeCompiler.emitAvtArray(cob, allKeys, MergeKeyDefinition::collationTemplate, MergeKeyDefinition::collation, null, false, constantPool, 1, 2, 3);
                cob.astore(collationsSlot);

                cob.aload(1); // controller
                cob.aload(0); // compiled stylesheet (this)
                cob.aload(2); // store
                cob.iload(3); // contextNode
                BytecodeCompiler.emitLoadConstant(cob, mergePlanIdx, cdMergePlan);
                cob.aload(ordersSlot);
                cob.aload(langsSlot);
                cob.aload(caseOrdersSlot);
                cob.aload(dataTypesSlot);
                cob.aload(collationsSlot);
                cob.invokestatic(cdMergePreparerUtil, "prepareMerge", MethodTypeDesc.of(
                        cdMergeState,
                        cdController,
                        cdCompiledStylesheet,
                        cdNodeStore,
                        ConstantDescs.CD_int,
                        cdMergePlan,
                        ConstantDescs.CD_String.arrayType(),
                        ConstantDescs.CD_String.arrayType(),
                        ConstantDescs.CD_String.arrayType(),
                        ConstantDescs.CD_String.arrayType(),
                        ConstantDescs.CD_String.arrayType()
                ));
                int stateSlot = cob.allocateLocal(TypeKind.REFERENCE);
                int gSlot = cob.allocateLocal(TypeKind.INT);
                cob.astore(stateSlot);

                cob.iconst_0();
                cob.istore(gSlot);

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);

                cob.aload(stateSlot);
                cob.iload(gSlot);
                cob.invokevirtual(cdMergeState, "enterGroup", MethodTypeDesc.of(
                        ConstantDescs.CD_void, ConstantDescs.CD_int
                ));

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(stateSlot); // state
                cob.iload(gSlot); // g
                cob.invokevirtual(cdMergeState, "getGroupInitialStore", MethodTypeDesc.of(cdNodeStore, ConstantDescs.CD_int));
                cob.aload(stateSlot); // state
                cob.iload(gSlot); // g
                cob.invokevirtual(cdMergeState, "getGroupInitialNode", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "mergeAction_" + miIdx, templateType);

                cob.aload(stateSlot);
                cob.invokevirtual(cdMergeState, "exitGroup", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.iinc(gSlot, 1);

                cob.labelBinding(loopCheck);
                cob.iload(gSlot);
                cob.aload(stateSlot);
                cob.invokevirtual(cdMergeState, "groupCount", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.if_icmplt(loopBody);

                constantPool.locationTable().exitMethod();
                cob.return_();
            });

            clb.withMethodBody("mergeAction_" + miIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                constantPool.locationTable().enterMethod("mergeAction_" + miIdx);
                constantPool.locationTable().emit(cob, mi, stylesheet);
                cob.aload(1).invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                cob.aload(1).invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                emitInstructions(cob, thisClass, mi.actionChildren(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                        forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                        sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), ctx.mergeIndexMap(), chunkManager);
                cob.aload(1).invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(1).invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                constantPool.locationTable().exitMethod();
                cob.return_();
            });
        }
    }

    static void compileFork(CodeBuilder cob, ForkInstruction fork, InstructionBytecodeCompiler.InstructionContext ctx) {
        if (fork.children() == null || fork.children().isEmpty()) {
            return;
        }
        int savedStore = cob.allocateLocal(TypeKind.REFERENCE);
        int savedNode = cob.allocateLocal(TypeKind.INT);
        int matSlot = cob.allocateLocal(TypeKind.REFERENCE);
        ClassDesc cdNodeItem = ClassDesc.of("de.lyca.dagny.runtime.xdm.NodeItem");
        ClassDesc cdTransformInstructionHelper = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformInstructionHelper");

        cob.aload(2);
        cob.astore(savedStore);
        cob.iload(3);
        cob.istore(savedNode);

        cob.aload(1);
        cob.aload(2);
        cob.iload(3);
        cob.invokestatic(cdTransformInstructionHelper, "resolveStreamedForkItem",
                MethodTypeDesc.of(cdNodeItem, ctx.cdController(), ctx.cdNodeStore(), ConstantDescs.CD_int));
        cob.dup();
        cob.astore(matSlot);

        Label notMaterialized = cob.newLabel();
        cob.ifnull(notMaterialized);
        cob.aload(matSlot);
        cob.invokevirtual(cdNodeItem, "nodeStore", MethodTypeDesc.of(ctx.cdNodeStore()));
        cob.astore(2);
        cob.aload(matSlot);
        cob.invokevirtual(cdNodeItem, "nodeId", MethodTypeDesc.of(ConstantDescs.CD_int));
        cob.istore(3);
        cob.labelBinding(notMaterialized);

        List<XsltInstruction> children = fork.children();
        for (int i = 0; i < children.size(); i++) {
            if (i > 0) {
                Label skipReset = cob.newLabel();
                cob.aload(matSlot);
                cob.ifnonnull(skipReset);
                cob.invokestatic(ctx.cdHelper(), "resetStreamCursorIfStreaming", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.labelBinding(skipReset);
            }
            emitInstructions(cob, List.of(children.get(i)), ctx);
        }

        cob.aload(savedStore);
        cob.astore(2);
        cob.iload(savedNode);
        cob.istore(3);
    }
}
