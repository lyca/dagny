package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Map;

import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.emitNullableStringArray;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.emitPatternNode;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.emitSortSelectArray;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.emitStringArray;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.emitXPathNode;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.emitXPathNodeArray;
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
    private static final ClassDesc cdForEachExecutionState = ClassDesc.of("de.lyca.dagny.runtime.transform.ForEachExecutionState");
    private static final ClassDesc cdItem = ClassDesc.of("de.lyca.dagny.runtime.xdm.Item");
    private static final ClassDesc cdCopyRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime");
    private static final ClassDesc cdMergeState = ClassDesc.of("de.lyca.dagny.runtime.transform.MergeExecutionState");
    private static final ClassDesc cdMergePreparer = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime$MergePreparer");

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
            Map<MergeInstruction, Integer> currentMergeIndexMap,
            ChunkManager chunkManager
    ) {
        emitForEachMethods(clb, thisClass, templateType, forEachType, cdStreamingDispatcher, cdCompiledStylesheet,
                cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                constantPool, stylesheet, forEachList, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                currentMergeIndexMap, chunkManager);

        emitForEachGroupMethods(clb, thisClass, templateType, forEachType, cdController, cdNodeStore, cdXmlSerializer,
                cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachGroupList,
                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                sourceDocumentIndexMap, namedTemplateMethodMap, currentMergeIndexMap, chunkManager);

        emitIterateMethods(clb, thisClass, templateType, forEachType, cdStreamingDispatcher, cdCompiledStylesheet,
                cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                constantPool, stylesheet, iterateList, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                currentMergeIndexMap, chunkManager);

        emitAnalyzeStringMethods(clb, thisClass, templateType, analyzeStringType, cdController, cdNodeStore,
                cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                analyzeStringList, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                sourceDocumentIndexMap, namedTemplateMethodMap, currentMergeIndexMap, chunkManager);

        emitMergeMethods(clb, thisClass, templateType, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence,
                cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, mergeList, forEachIndexMap,
                forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                sourceDocumentIndexMap, namedTemplateMethodMap, currentMergeIndexMap, chunkManager);
    }

    private static void emitForEachMethods(
            ClassBuilder clb, ClassDesc thisClass, MethodTypeDesc templateType, MethodTypeDesc forEachType,
            ClassDesc cdStreamingDispatcher, ClassDesc cdCompiledStylesheet, ClassDesc cdController,
            ClassDesc cdNodeStore, ClassDesc cdXmlSerializer, ClassDesc cdCharSequence, ClassDesc cdHelper,
            ClassDesc cdXPathNode, ClassDesc cdAvt, StylesheetConstantPool constantPool, Stylesheet stylesheet,
            List<ForEachInstruction> forEachList,
            Map<ForEachInstruction, Integer> forEachIndexMap, Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap, Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType, Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap, Map<MergeInstruction, Integer> currentMergeIndexMap,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < forEachList.size(); i++) {
            ForEachInstruction fe = forEachList.get(i);
            final int feIdx = i;

            clb.withMethodBody("forEach_" + feIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                Label lNonStreaming = cob.newLabel();
                boolean streamableSelect = isStreamableExpr(fe.selectAst());
                if (streamableSelect) {
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.invokestatic(cdStreamingDispatcher, "isStreaming", MethodTypeDesc.of(ConstantDescs.CD_boolean, cdController, cdNodeStore, ConstantDescs.CD_int));
                    cob.ifeq(lNonStreaming);

                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.loadConstant(feIdx);
                    cob.aload(4); // select
                    cob.aload(5); // serializer
                    cob.invokestatic(cdStreamingDispatcher, "runStreamingForEach", MethodTypeDesc.of(
                            ConstantDescs.CD_void,
                            cdCompiledStylesheet, cdController, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer
                    ));
                    cob.return_();

                    cob.labelBinding(lNonStreaming);
                }
                if (fe.defaultCollation() != null) {
                    cob.loadConstant(fe.defaultCollation());
                    cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (fe.sorts() != null && !fe.sorts().isEmpty()) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // select
                    cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    cob.astore(6); // nodes array in slot 6

                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(6); // nodes
                    emitSortSelectArray(cob, constantPool, fe.sorts(), stylesheet, cdXPathNode);
                    emitStringArray(cob, fe.sorts().stream().map(SortInstruction::order).toList());
                    emitNullableStringArray(cob, fe.sorts().stream().map(SortInstruction::dataType).toList());
                    emitStringArray(cob, fe.sorts().stream().map(SortInstruction::lang).toList());
                    emitStringArray(cob, fe.sorts().stream().map(SortInstruction::caseOrder).toList());
                    emitStringArray(cob, fe.sorts().stream().map(SortInstruction::collation).toList());
                    if (fe.defaultCollation() != null) cob.ldc(fe.defaultCollation()); else cob.aconst_null();
                    cob.invokestatic(cdHelper, "sortNodes", MethodTypeDesc.of(
                            ConstantDescs.CD_int.arrayType(),
                            cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int.arrayType(),
                            ConstantDescs.CD_Object.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                            ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                            ConstantDescs.CD_String
                    ));
                    cob.astore(6); // sorted nodes in slot 6

                    cob.iconst_0();
                    cob.istore(7);

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);
                    cob.iload(7);
                    cob.iconst_1();
                    cob.iadd();
                    cob.aload(6);
                    cob.arraylength();
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.aload(6); // nodes
                    cob.iload(7); // j
                    cob.iaload(); // nodes[j]
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "forEachBody_" + feIdx, templateType);

                    cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                    cob.iinc(7, 1);

                    cob.labelBinding(loopCheck);
                    cob.iload(7); // j
                    cob.aload(6); // nodes
                    cob.arraylength();
                    cob.if_icmplt(loopBody);
                } else {
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // select
                    cob.invokestatic(cdHelper, "prepareForEach", MethodTypeDesc.of(cdForEachExecutionState, cdController, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    cob.astore(6); // state in slot 6

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);
                    cob.aload(6);
                    cob.invokevirtual(cdForEachExecutionState, "position", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.aload(6);
                    cob.invokevirtual(cdForEachExecutionState, "size", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.aload(6);
                    cob.invokevirtual(cdForEachExecutionState, "currentItem", MethodTypeDesc.of(cdItem));
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int, cdItem));

                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(6); // state
                    cob.invokevirtual(cdForEachExecutionState, "currentStore", MethodTypeDesc.of(cdNodeStore));
                    cob.aload(6); // state
                    cob.invokevirtual(cdForEachExecutionState, "currentNodeId", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "forEachBody_" + feIdx, templateType);

                    cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                    cob.labelBinding(loopCheck);
                    cob.aload(6); // state
                    cob.invokevirtual(cdForEachExecutionState, "advance", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifne(loopBody);
                }

                if (fe.defaultCollation() != null) {
                    cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                cob.return_();
            });

            clb.withMethodBody("forEachBody_" + feIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                cob.invokestatic(cdHelper, "enterFocusEstablished", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.invokestatic(cdHelper, "enterTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(1);
                cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                if (fe.defaultCollation() != null) {
                    cob.loadConstant(fe.defaultCollation());
                    cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                emitInstructions(cob, thisClass, fe.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence,
                        cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap,
                        iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                        namedTemplateMethodMap, stylesheet.defaultMode(), currentMergeIndexMap, chunkManager);
                if (fe.defaultCollation() != null) {
                    cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                cob.aload(1);
                cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.invokestatic(cdHelper, "exitTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();
            });
        }
    }

    private static void emitForEachGroupMethods(
            ClassBuilder clb, ClassDesc thisClass, MethodTypeDesc templateType, MethodTypeDesc forEachType,
            ClassDesc cdController, ClassDesc cdNodeStore, ClassDesc cdXmlSerializer, ClassDesc cdCharSequence,
            ClassDesc cdHelper, ClassDesc cdXPathNode, ClassDesc cdAvt, StylesheetConstantPool constantPool,
            Stylesheet stylesheet, List<ForEachGroupInstruction> forEachGroupList,
            Map<ForEachInstruction, Integer> forEachIndexMap, Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap, Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType, Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap, Map<MergeInstruction, Integer> currentMergeIndexMap,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < forEachGroupList.size(); i++) {
            ForEachGroupInstruction feg = forEachGroupList.get(i);
            final int fegIdx = i;

            clb.withMethodBody("forEachGroup_" + fegIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(4); // select
                emitXPathNode(cob, constantPool, resolveAst(feg.groupByAst(), feg.groupBy(), stylesheet), cdXPathNode);
                emitXPathNode(cob, constantPool, resolveAst(feg.groupAdjacentAst(), feg.groupAdjacent(), stylesheet), cdXPathNode);
                emitPatternNode(cob, constantPool, resolvePatternAst(feg.groupStartingWithAst(), feg.groupStartingWith(), null, stylesheet), cdXPathNode);
                emitPatternNode(cob, constantPool, resolvePatternAst(feg.groupEndingWithAst(), feg.groupEndingWith(), null, stylesheet), cdXPathNode);
                if (feg.collation() != null) cob.ldc(feg.collation()); else cob.aconst_null();
                if (feg.defaultCollation() != null) cob.ldc(feg.defaultCollation()); else cob.aconst_null();
                cob.loadConstant(feg.composite() ? 1 : 0);

                if (feg.sorts() != null && !feg.sorts().isEmpty()) {
                    emitSortSelectArray(cob, constantPool, feg.sorts(), stylesheet, cdXPathNode);
                    emitStringArray(cob, feg.sorts().stream().map(SortInstruction::order).toList());
                    emitNullableStringArray(cob, feg.sorts().stream().map(SortInstruction::dataType).toList());
                } else {
                    cob.aconst_null();
                    cob.aconst_null();
                    cob.aconst_null();
                }

                cob.invokestatic(cdGroupingRuntime, "prepareForEachGroup", MethodTypeDesc.of(
                        cdGroupState,
                        cdNodeStore,
                        ConstantDescs.CD_int,
                        ConstantDescs.CD_Object,
                        ConstantDescs.CD_Object,
                        ConstantDescs.CD_Object,
                        ConstantDescs.CD_Object,
                        ConstantDescs.CD_Object,
                        ConstantDescs.CD_String,
                        ConstantDescs.CD_String,
                        ConstantDescs.CD_boolean,
                        ConstantDescs.CD_Object.arrayType(),
                        ConstantDescs.CD_String.arrayType(),
                        ConstantDescs.CD_String.arrayType()
                ));
                cob.astore(6); // GroupExecutionState in slot 6

                cob.iconst_0();
                cob.istore(7);

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);
                cob.aload(6);
                cob.iload(7);
                if (feg.bindGroup() != null) cob.ldc(feg.bindGroup()); else cob.aconst_null();
                if (feg.bindGroupingKey() != null) cob.ldc(feg.bindGroupingKey()); else cob.aconst_null();
                cob.invokevirtual(cdGroupState, "enterGroup", MethodTypeDesc.of(
                        ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String
                ));

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.aload(6); // state
                cob.iload(7); // g
                cob.invokevirtual(cdGroupState, "getGroupInitialNode", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                cob.aload(5); // serializer
                cob.invokevirtual(thisClass, "forEachGroupBody_" + fegIdx, templateType);

                cob.aload(6);
                cob.invokevirtual(cdGroupState, "exitGroup", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.iinc(7, 1);

                cob.labelBinding(loopCheck);
                cob.iload(7);
                cob.aload(6);
                cob.invokevirtual(cdGroupState, "groupCount", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.if_icmplt(loopBody);

                cob.return_();
            });

            clb.withMethodBody("forEachGroupBody_" + fegIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                cob.invokestatic(cdHelper, "enterFocusEstablished", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.invokestatic(cdHelper, "enterTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(1);
                cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                emitInstructions(cob, thisClass, feg.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence,
                        cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap,
                        iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                        namedTemplateMethodMap, stylesheet.defaultMode(), currentMergeIndexMap, chunkManager);
                cob.aload(1);
                cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.invokestatic(cdHelper, "exitTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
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
            Map<String, String> namedTemplateMethodMap, Map<MergeInstruction, Integer> currentMergeIndexMap,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < iterateList.size(); i++) {
            IterateInstruction iter = iterateList.get(i);
            final int iterIdx = i;

            clb.withMethodBody("iterate_" + iterIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                cob.invokestatic(cdHelper, "pushIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void));

                for (ParamInstruction param : iter.params()) {
                    if (param.select() != null || param.selectAst() != null) {
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(param.name());
                        emitXPathNode(cob, constantPool, resolveAst(param.selectAst(), param.select(), stylesheet), cdXPathNode);
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindIterateParam", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindIterateParam", MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                        }
                    } else {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : param.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        cob.loadConstant(param.name());
                        if (param.body().isEmpty() && param.asType() != null) {
                            cob.aconst_null();
                        } else {
                            cob.loadConstant(sb.toString());
                        }
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindIterateParamLiteral", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindIterateParamLiteral", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    }
                }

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
                    cob.invokestatic(cdHelper, "popIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();

                    cob.labelBinding(lNonStreamingIter);
                }
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(4); // select
                cob.invokestatic(cdHelper, "prepareIterate", MethodTypeDesc.of(cdIterateExecutionState, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                cob.astore(6); // IterateExecutionState in slot 6

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();
                Label loopBreak = cob.newLabel();
                Label loopEnd = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);
                cob.aload(6);
                cob.invokevirtual(cdIterateExecutionState, "position", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.aload(6);
                cob.invokevirtual(cdIterateExecutionState, "size", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.aload(6); // state
                cob.invokevirtual(cdIterateExecutionState, "currentContextNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.aload(5); // serializer
                cob.invokevirtual(thisClass, "iterateBody_" + iterIdx, templateType);

                cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.invokestatic(cdHelper, "isIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                cob.ifne(loopBreak);

                cob.invokestatic(cdHelper, "advanceIterateParams", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.labelBinding(loopCheck);
                cob.aload(6); // state
                cob.invokevirtual(cdIterateExecutionState, "advance", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                cob.ifne(loopBody);

                cob.aload(6); // state
                cob.invokevirtual(cdIterateExecutionState, "close", MethodTypeDesc.of(ConstantDescs.CD_void));

                if (iter.onCompletion() != null) {
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.loadConstant(-1); // context item is undefined in on-completion
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "iterateOnCompletion_" + iterIdx, templateType);
                }
                cob.goto_(loopEnd);

                cob.labelBinding(loopBreak);
                cob.aload(6); // state
                cob.invokevirtual(cdIterateExecutionState, "close", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.invokestatic(cdHelper, "clearIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.labelBinding(loopEnd);
                cob.invokestatic(cdHelper, "popIterateScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();
            });

            clb.withMethodBody("iterateBody_" + iterIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                cob.invokestatic(cdHelper, "enterIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                emitInstructions(cob, thisClass, iter.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence,
                        cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap,
                        iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                        namedTemplateMethodMap, stylesheet.defaultMode(), currentMergeIndexMap, chunkManager);
                cob.invokestatic(cdHelper, "exitIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();
            });

            if (iter.onCompletion() != null) {
                clb.withMethodBody("iterateOnCompletion_" + iterIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
                    if (iter.onCompletion().select() != null || iter.onCompletion().selectAst() != null) {
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        emitXPathNode(cob, constantPool, resolveAst(iter.onCompletion().selectAst(), iter.onCompletion().select(), stylesheet), cdXPathNode);
                        cob.aload(4); // serializer
                        cob.invokestatic(cdCopyRuntime, "sequence",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                    }
                    if (iter.onCompletion().body() != null && !iter.onCompletion().body().isEmpty()) {
                        emitInstructions(cob, thisClass, iter.onCompletion().body(), cdController, cdNodeStore, cdXmlSerializer,
                                cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap,
                                forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                                sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(),
                                currentMergeIndexMap, chunkManager);
                    }
                    cob.invokestatic(cdHelper, "exitIterateBody", MethodTypeDesc.of(ConstantDescs.CD_void));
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
            Map<String, String> namedTemplateMethodMap, Map<MergeInstruction, Integer> currentMergeIndexMap,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < analyzeStringList.size(); i++) {
            final int asiIdx = i;
            AnalyzeStringInstruction asi = analyzeStringList.get(i);

            if (asi.matchingSubstring() != null && !asi.matchingSubstring().isEmpty()) {
                clb.withMethodBody("analyzeStringMatching_" + asiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    emitInstructions(cob, thisClass, asi.matchingSubstring(), cdController, cdNodeStore, cdXmlSerializer,
                            cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap,
                            forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(),
                            currentMergeIndexMap, chunkManager);
                    cob.return_();
                });
            }

            if (asi.nonMatchingSubstring() != null && !asi.nonMatchingSubstring().isEmpty()) {
                clb.withMethodBody("analyzeStringNonMatching_" + asiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    emitInstructions(cob, thisClass, asi.nonMatchingSubstring(), cdController, cdNodeStore, cdXmlSerializer,
                            cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap,
                            forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(),
                            currentMergeIndexMap, chunkManager);
                    cob.return_();
                });
            }

            clb.withMethodBody("analyzeString_" + asiIdx, analyzeStringType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(4); // select
                cob.aload(5); // regex
                cob.aload(6); // flags
                cob.invokestatic(cdGroupingRuntime, "prepareAnalyzeStringSegments", MethodTypeDesc.of(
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

                cob.iload(10);
                cob.iconst_1();
                cob.iadd();
                cob.iload(9);
                cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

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
                cob.aload(1);
                cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.iinc(10, 1); // s++

                cob.labelBinding(loopCheck);
                cob.iload(10);
                cob.iload(9);
                cob.if_icmplt(loopBody);

                cob.return_();
            });
        }
    }

    private static void emitMergeMethods(
            ClassBuilder clb, ClassDesc thisClass, MethodTypeDesc templateType,
            ClassDesc cdController, ClassDesc cdNodeStore, ClassDesc cdXmlSerializer, ClassDesc cdCharSequence,
            ClassDesc cdHelper, ClassDesc cdXPathNode, ClassDesc cdAvt, StylesheetConstantPool constantPool,
            Stylesheet stylesheet, List<MergeInstruction> mergeList,
            Map<ForEachInstruction, Integer> forEachIndexMap, Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap, Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType, Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap, Map<MergeInstruction, Integer> currentMergeIndexMap,
            ChunkManager chunkManager
    ) {
        MethodTypeDesc mergeType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdMergePreparer, cdXmlSerializer);

        for (int i = 0; i < mergeList.size(); i++) {
            MergeInstruction mi = mergeList.get(i);
            final int miIdx = i;

            clb.withMethodBody("merge_" + miIdx, mergeType, ClassFile.ACC_PUBLIC, cob -> {
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(4); // preparer
                cob.invokestatic(cdHelper, "prepareMerge", MethodTypeDesc.of(
                        cdMergeState, cdNodeStore, ConstantDescs.CD_int, cdMergePreparer
                ));
                cob.astore(6); // state in slot 6

                cob.iconst_0();
                cob.istore(7);

                Label loopCheck = cob.newLabel();
                Label loopBody = cob.newLabel();

                cob.goto_(loopCheck);

                cob.labelBinding(loopBody);

                cob.aload(6);
                cob.iload(7);
                cob.invokevirtual(cdMergeState, "enterGroup", MethodTypeDesc.of(
                        ConstantDescs.CD_void, ConstantDescs.CD_int
                ));

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(6); // state
                cob.iload(7); // g
                cob.invokevirtual(cdMergeState, "getGroupInitialStore", MethodTypeDesc.of(cdNodeStore, ConstantDescs.CD_int));
                cob.aload(6); // state
                cob.iload(7); // g
                cob.invokevirtual(cdMergeState, "getGroupInitialNode", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
                cob.aload(5); // serializer
                cob.invokevirtual(thisClass, "mergeAction_" + miIdx, templateType);

                cob.aload(6);
                cob.invokevirtual(cdMergeState, "exitGroup", MethodTypeDesc.of(ConstantDescs.CD_void));

                cob.iinc(7, 1);

                cob.labelBinding(loopCheck);
                cob.iload(7);
                cob.aload(6);
                cob.invokevirtual(cdMergeState, "groupCount", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.if_icmplt(loopBody);

                cob.return_();
            });

            clb.withMethodBody("mergeAction_" + miIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(1);
                cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                emitInstructions(cob, thisClass, mi.actionChildren(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                        forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                        sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), currentMergeIndexMap, chunkManager);
                cob.aload(1);
                cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();
            });
        }
    }
}
