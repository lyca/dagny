// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Map;

import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.emitSortSelectArray;
import static de.lyca.dagny.compiler.codegen.BytecodeCompiler.isStreamableExpr;
import static de.lyca.dagny.compiler.codegen.InstructionBytecodeCompiler.emitInstructions;

/**
 * Compiles bytecode methods for {@code xsl:for-each} and {@code xsl:perform-sort}.
 */
final class PerformSortCompiler {

    private static final ClassDesc cdForEachExecutionState = ClassDesc.of("de.lyca.dagny.runtime.transform.ForEachExecutionState");
    private static final ClassDesc cdItem = ClassDesc.of("de.lyca.dagny.runtime.xdm.Item");

    private PerformSortCompiler() {}

    static void emitForEachMethods(
            ClassBuilder clb, ClassDesc thisClass, MethodTypeDesc templateType, MethodTypeDesc forEachType,
            ClassDesc cdStreamingDispatcher, ClassDesc cdCompiledStylesheet, ClassDesc cdController,
            ClassDesc cdNodeStore, ClassDesc cdXmlSerializer, ClassDesc cdCharSequence, ClassDesc cdHelper,
            ClassDesc cdXPathNode, ClassDesc cdAvt, StylesheetConstantPool constantPool, Stylesheet stylesheet,
            List<ForEachInstruction> forEachList,
            Map<ForEachInstruction, Integer> forEachIndexMap, Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap, Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType, Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap, CompilationContext ctx,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < forEachList.size(); i++) {
            ForEachInstruction fe = forEachList.get(i);
            final int feIdx = i;

            clb.withMethodBody("forEach_" + feIdx, forEachType, ClassFile.ACC_PUBLIC, cob -> {
                constantPool.locationTable().enterMethod("forEach_" + feIdx);
                constantPool.locationTable().emit(cob, fe, stylesheet);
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
                    constantPool.locationTable().emit(cob, fe, stylesheet);
                    cob.return_();

                    cob.labelBinding(lNonStreaming);
                }
                if (fe.defaultCollation() != null) {
                    cob.loadConstant(fe.defaultCollation());
                    cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (fe.isPerformSort()) {
                    emitPerformSortBody(cob, thisClass, templateType, cdNodeStore, cdXmlSerializer, cdHelper, cdXPathNode, constantPool, stylesheet, fe, feIdx);
                } else if (fe.sorts() != null && !fe.sorts().isEmpty()) {
                    int nodesSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    int jSlot = cob.allocateLocal(TypeKind.INT);
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // select
                    cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    cob.astore(nodesSlot);

                    emitSortNodes(cob, nodesSlot, fe, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet);

                    cob.iconst_0();
                    cob.istore(jSlot);

                    Label loopCheck = cob.newLabel();
                    Label loopBody = cob.newLabel();

                    cob.goto_(loopCheck);

                    cob.labelBinding(loopBody);
                    cob.aload(1);
                    cob.iload(jSlot);
                    cob.iconst_1();
                    cob.iadd();
                    cob.aload(nodesSlot);
                    cob.arraylength();
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_int));

                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.aload(nodesSlot);
                    cob.iload(jSlot); // j
                    cob.iaload(); // nodes[j]
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "forEachBody_" + feIdx, templateType);

                    cob.aload(1).invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));

                    cob.iinc(jSlot, 1);

                    cob.labelBinding(loopCheck);
                    cob.iload(jSlot); // j
                    cob.aload(nodesSlot);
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
                    cob.aload(1);
                    cob.aload(6);
                    cob.invokevirtual(cdForEachExecutionState, "position", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.aload(6);
                    cob.invokevirtual(cdForEachExecutionState, "size", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.aload(6);
                    cob.invokevirtual(cdForEachExecutionState, "currentItem", MethodTypeDesc.of(cdItem));
                    cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_int, cdItem));

                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(6); // state
                    cob.invokevirtual(cdForEachExecutionState, "currentStore", MethodTypeDesc.of(cdNodeStore));
                    cob.aload(6); // state
                    cob.invokevirtual(cdForEachExecutionState, "currentNodeId", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.aload(5); // serializer
                    cob.invokevirtual(thisClass, "forEachBody_" + feIdx, templateType);

                    cob.aload(1).invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));

                    cob.labelBinding(loopCheck);
                    cob.aload(6); // state
                    cob.invokevirtual(cdForEachExecutionState, "advance", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifne(loopBody);
                }

                if (fe.defaultCollation() != null) {
                    cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                constantPool.locationTable().exitMethod();
                cob.return_();
            });

            clb.withMethodBody("forEachBody_" + feIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                constantPool.locationTable().enterMethod("forEachBody_" + feIdx);
                constantPool.locationTable().emit(cob, fe, stylesheet);
                cob.aload(1).invokestatic(cdHelper, "enterFocusEstablished", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                cob.aload(1).invokestatic(cdHelper, "enterTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                cob.aload(1);
                cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                if (fe.defaultCollation() != null) {
                    cob.loadConstant(fe.defaultCollation());
                    cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                emitInstructions(cob, thisClass, fe.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence,
                        cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap,
                        iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                        namedTemplateMethodMap, stylesheet.defaultMode(), ctx.mergeIndexMap(), chunkManager);
                if (fe.defaultCollation() != null) {
                    cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                cob.aload(1);
                cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(1).invokestatic(cdHelper, "exitTemplateRuleAbsent", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                cob.aload(1).invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void, cdController));
                constantPool.locationTable().exitMethod();
                cob.return_();
            });
        }
    }

    private static void emitPerformSortBody(
            CodeBuilder cob, ClassDesc thisClass, MethodTypeDesc templateType,
            ClassDesc cdNodeStore, ClassDesc cdXmlSerializer, ClassDesc cdHelper, ClassDesc cdXPathNode,
            StylesheetConstantPool constantPool, Stylesheet stylesheet, ForEachInstruction fe, int feIdx) {
        int nodesSlot = cob.allocateLocal(TypeKind.REFERENCE);
        if (fe.selectAst() == null && (fe.select() == null || fe.select().isEmpty())) {
            int capSerSlot = cob.allocateLocal(TypeKind.REFERENCE);
            cob.invokestatic(cdHelper, "beginPerformSortCapture", MethodTypeDesc.of(cdXmlSerializer));
            cob.astore(capSerSlot);
            if (fe.body() != null && !fe.body().isEmpty()) {
                cob.aload(0);
                cob.aload(1);
                cob.aload(2);
                cob.iload(3);
                cob.aload(capSerSlot);
                cob.invokevirtual(thisClass, "forEachBody_" + feIdx, templateType);
            }
            cob.aload(capSerSlot);
            cob.aload(2);
            cob.invokestatic(cdHelper, "finishPerformSortCapture", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdXmlSerializer, cdNodeStore));
            cob.astore(nodesSlot);
        } else {
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.aload(4); // select
            cob.invokestatic(cdHelper, "selectNodes", MethodTypeDesc.of(ConstantDescs.CD_int.arrayType(), cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
            cob.astore(nodesSlot);
        }
        if (fe.sorts() != null && !fe.sorts().isEmpty()) {
            emitSortNodes(cob, nodesSlot, fe, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet);
        }
        cob.aload(nodesSlot);
        cob.aload(2);
        cob.aload(5);
        cob.invokestatic(cdHelper, "emitSortedItems", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int.arrayType(), cdNodeStore, cdXmlSerializer));
    }

    private static void emitSortNodes(
            CodeBuilder cob, int nodesSlot, ForEachInstruction fe,
            ClassDesc cdNodeStore, ClassDesc cdHelper, ClassDesc cdXPathNode,
            StylesheetConstantPool constantPool, Stylesheet stylesheet) {
        int ordersSlot = cob.allocateLocal(TypeKind.REFERENCE);
        AvtBytecodeCompiler.emitAvtArray(cob, fe.sorts(), SortInstruction::orderTemplate, SortInstruction::order, "", false, constantPool, 1, 2, 3);
        cob.astore(ordersSlot);
        int dataTypesSlot = cob.allocateLocal(TypeKind.REFERENCE);
        AvtBytecodeCompiler.emitAvtArray(cob, fe.sorts(), SortInstruction::dataTypeTemplate, SortInstruction::dataType, null, true, constantPool, 1, 2, 3);
        cob.astore(dataTypesSlot);
        int langsSlot = cob.allocateLocal(TypeKind.REFERENCE);
        AvtBytecodeCompiler.emitAvtArray(cob, fe.sorts(), SortInstruction::langTemplate, SortInstruction::lang, "", false, constantPool, 1, 2, 3);
        cob.astore(langsSlot);
        int caseOrdersSlot = cob.allocateLocal(TypeKind.REFERENCE);
        AvtBytecodeCompiler.emitAvtArray(cob, fe.sorts(), SortInstruction::caseOrderTemplate, SortInstruction::caseOrder, "", false, constantPool, 1, 2, 3);
        cob.astore(caseOrdersSlot);
        int collationsSlot = cob.allocateLocal(TypeKind.REFERENCE);
        AvtBytecodeCompiler.emitAvtArray(cob, fe.sorts(), SortInstruction::collationTemplate, SortInstruction::collation, "", false, constantPool, 1, 2, 3);
        cob.astore(collationsSlot);

        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.aload(nodesSlot);
        emitSortSelectArray(cob, constantPool, fe.sorts(), stylesheet, cdXPathNode);
        cob.aload(ordersSlot);
        cob.aload(dataTypesSlot);
        cob.aload(langsSlot);
        cob.aload(caseOrdersSlot);
        cob.aload(collationsSlot);
        if (fe.defaultCollation() != null) cob.ldc(fe.defaultCollation()); else cob.aconst_null();
        cob.invokestatic(cdHelper, "sortNodesResolved", MethodTypeDesc.of(
                ConstantDescs.CD_int.arrayType(),
                cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int.arrayType(),
                ConstantDescs.CD_Object.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String
        ));
        cob.astore(nodesSlot);
    }
}
