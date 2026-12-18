// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MapEntryInstruction;
import de.lyca.dagny.compiler.xslt.model.MapInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Map;

/**
 * Bytecode compiler for {@code xsl:map} and {@code xsl:map-entry} instructions.
 * Generates direct JVM bytecode using {@link java.lang.classfile.CodeBuilder} and {@code MapItem.Builder},
 * eliminating runtime tree-walking and lambda allocation.
 */
final class MapInstructionCompiler {

    private static final ClassDesc cdMapItem = ClassDesc.of("de.lyca.dagny.runtime.xdm.MapItem");
    private static final ClassDesc cdMapItemBuilder = ClassDesc.of("de.lyca.dagny.runtime.xdm.MapItem$Builder");
    private static final ClassDesc cdSequence = ClassDesc.of("de.lyca.dagny.runtime.xdm.Sequence");
    private static final ClassDesc cdTransformInstructionHelper = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformInstructionHelper");
    private static final ClassDesc cdForEachExecutionState = ClassDesc.of("de.lyca.dagny.runtime.transform.ForEachExecutionState");
    private static final ClassDesc cdItem = ClassDesc.of("de.lyca.dagny.runtime.xdm.Item");

    private MapInstructionCompiler() {}

    record MapContext(
            ClassDesc thisClass,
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
            Map<ForEachInstruction, Integer> forEachIndexMap,
            Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap,
            Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType,
            Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap,
            String defaultMode,
            Map<MergeInstruction, Integer> currentMergeIndexMap,
            ChunkManager chunkManager
    ) {
        void emitInstructions(CodeBuilder cob, List<XsltInstruction> instructions) {
            InstructionBytecodeCompiler.emitInstructions(
                    cob, thisClass, instructions, cdController, cdNodeStore, cdXmlSerializer,
                    cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                    analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap,
                    namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager
            );
        }

        MethodTypeDesc mapChunkType() {
            return MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer, cdMapItemBuilder);
        }
    }

    static void compileMapInstruction(CodeBuilder cob, MapInstruction mapInst, MapContext ctx) {
        // Instantiate builder: MapItem.builder()
        cob.invokestatic(cdMapItem, "builder", MethodTypeDesc.of(cdMapItemBuilder));
        int builderSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.astore(builderSlot);

        int savedStore = cob.allocateLocal(TypeKind.REFERENCE);
        int savedNode = cob.allocateLocal(TypeKind.INT);
        cob.aload(2);
        cob.astore(savedStore);
        cob.iload(3);
        cob.istore(savedNode);

        cob.aload(1);
        cob.aload(2);
        cob.iload(3);
        cob.invokestatic(cdTransformInstructionHelper, "resolveStreamedMapStore",
                MethodTypeDesc.of(ctx.cdNodeStore(), ctx.cdController(), ctx.cdNodeStore(), ConstantDescs.CD_int));
        cob.astore(2);

        cob.aload(2);
        cob.aload(savedStore);
        cob.iload(savedNode);
        cob.invokestatic(cdTransformInstructionHelper, "resolveStreamedMapContextNode",
                MethodTypeDesc.of(ConstantDescs.CD_int, ctx.cdNodeStore(), ctx.cdNodeStore(), ConstantDescs.CD_int));
        cob.istore(3);

        // Process children into builder
        if (mapInst.children() != null && !mapInst.children().isEmpty()) {
            compileMapChildren(cob, mapInst.children(), builderSlot, ctx);
        }

        cob.aload(savedStore);
        cob.astore(2);
        cob.iload(savedNode);
        cob.istore(3);

        // Build result: builder.build()
        cob.aload(builderSlot);
        cob.invokevirtual(cdMapItemBuilder, "build", MethodTypeDesc.of(cdMapItem));
        int mapSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.astore(mapSlot);

        // Output to serializer: emitMapItem(serializer, map)
        cob.aload(4); // serializer
        cob.aload(mapSlot);
        cob.invokestatic(cdTransformInstructionHelper, "emitMapItem",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), cdMapItem));
    }

    static void compileMapEntryInstruction(CodeBuilder cob, MapEntryInstruction mapEntry, MapContext ctx) {
        emitEvaluateKey(cob, mapEntry, ctx);
        int keySlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.astore(keySlot);

        emitEvaluateValue(cob, mapEntry, ctx);
        int valSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.astore(valSlot);

        cob.aload(keySlot);
        cob.aload(valSlot);
        cob.invokestatic(cdTransformInstructionHelper, "createMapEntry",
                MethodTypeDesc.of(cdMapItem, cdSequence, cdSequence));
        int mapSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.astore(mapSlot);

        cob.aload(4); // serializer
        cob.aload(mapSlot);
        cob.invokestatic(cdTransformInstructionHelper, "emitMapItem",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), cdMapItem));
    }

    static void compileMapChildren(CodeBuilder cob, List<XsltInstruction> children, int builderSlot, MapContext ctx) {
        if (children == null || children.isEmpty()) return;

        BytecodeSizeEstimator estimator = ctx.chunkManager() != null ? ctx.chunkManager().sizeEstimator() : new BytecodeSizeEstimator();
        if (ctx.chunkManager() != null && children.size() > 1
                && estimator.estimate(children) > BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE) {
            List<List<XsltInstruction>> parts = InstructionChunker.partition(children, BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE, estimator);
            if (parts.size() > 1) {
                MethodTypeDesc mapChunkType = ctx.mapChunkType();
                for (int p = 0; p < parts.size(); p++) {
                    final List<XsltInstruction> part = parts.get(p);
                    if (p > 0) {
                        cob.invokestatic(ctx.cdHelper(), "resetStreamCursorIfStreaming",
                                MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    String chunkName = ctx.chunkManager().registerChunk(mapChunkType, chunkCob -> {
                        compileMapChildrenInline(chunkCob, part, 5, ctx, estimator);
                        chunkCob.return_();
                    });
                    emitMapChunkCall(cob, chunkName, builderSlot, ctx, mapChunkType);
                }
                return;
            }
        }
        compileMapChildrenInline(cob, children, builderSlot, ctx, estimator);
    }

    private static void compileMapChildrenInline(CodeBuilder cob, List<XsltInstruction> children, int builderSlot,
                                                 MapContext ctx, BytecodeSizeEstimator estimator) {
        for (int i = 0; i < children.size(); i++) {
            XsltInstruction child = children.get(i);
            if (i > 0) {
                cob.invokestatic(ctx.cdHelper(), "resetStreamCursorIfStreaming",
                        MethodTypeDesc.of(ConstantDescs.CD_void));
            }
            if (child instanceof MapEntryInstruction entry) {
                emitEvaluateKey(cob, entry, ctx);
                int keySlot = cob.allocateLocal(TypeKind.REFERENCE);
                cob.astore(keySlot);

                emitEvaluateValue(cob, entry, ctx);
                int valSlot = cob.allocateLocal(TypeKind.REFERENCE);
                cob.astore(valSlot);

                cob.aload(builderSlot);
                cob.aload(keySlot);
                cob.aload(valSlot);
                cob.invokestatic(cdTransformInstructionHelper, "addMapEntry",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdMapItemBuilder, cdSequence, cdSequence));

            } else if (child instanceof MapInstruction nestedMap) {
                cob.invokestatic(cdMapItem, "builder", MethodTypeDesc.of(cdMapItemBuilder));
                int nestedBuilderSlot = cob.allocateLocal(TypeKind.REFERENCE);
                cob.astore(nestedBuilderSlot);

                if (nestedMap.children() != null && !nestedMap.children().isEmpty()) {
                    compileMapChildren(cob, nestedMap.children(), nestedBuilderSlot, ctx);
                }

                cob.aload(nestedBuilderSlot);
                cob.invokevirtual(cdMapItemBuilder, "build", MethodTypeDesc.of(cdMapItem));
                int nestedMapSlot = cob.allocateLocal(TypeKind.REFERENCE);
                cob.astore(nestedMapSlot);

                cob.aload(builderSlot);
                cob.aload(nestedMapSlot);
                cob.invokestatic(cdTransformInstructionHelper, "mergeMap",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdMapItemBuilder, cdMapItem));

            } else if (child instanceof SequenceInstruction seq) {
                if (seq.select() != null || seq.selectAst() != null) {
                    XPathNode selectAst = BytecodeCompiler.resolveAst(seq.selectAst(), seq.select(), ctx.stylesheet());
                    XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, ctx.constantPool(), 1, 2, 3);
                    int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    cob.astore(seqSlot);

                    cob.aload(builderSlot);
                    cob.aload(seqSlot);
                    cob.invokestatic(cdTransformInstructionHelper, "mergeSequence",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdMapItemBuilder, cdSequence));
                }
                if (seq.children() != null && !seq.children().isEmpty()) {
                    compileMapChildren(cob, seq.children(), builderSlot, ctx);
                }

            } else if (child instanceof IfInstruction ifInst) {
                XPathNode testAst = BytecodeCompiler.resolveAst(ifInst.testAst(), ifInst.test(), ctx.stylesheet());
                if (testAst instanceof LiteralExpr lit) {
                    if (XdmCoercion.effectiveBooleanValue(lit.value())) {
                        compileMapChildren(cob, ifInst.body(), builderSlot, ctx);
                    }
                    continue;
                }
                Label endIf = cob.newLabel();
                XPathBytecodeCompiler.emitXPathBoolean(cob, testAst, ctx.constantPool(), 1, 2, 3);
                cob.ifeq(endIf);

                compileMapChildren(cob, ifInst.body(), builderSlot, ctx);

                cob.labelBinding(endIf);

            } else if (child instanceof ChooseInstruction choose) {
                compileMapChoose(cob, choose, builderSlot, ctx, estimator);

            } else if (child instanceof ForEachInstruction fe && (fe.sorts() == null || fe.sorts().isEmpty())) {
                XPathNode feSelectAst = BytecodeCompiler.resolveAst(fe.selectAst(), fe.select(), ctx.stylesheet());
                int selectSeqSlot = cob.allocateLocal(TypeKind.REFERENCE);
                if (feSelectAst != null) {
                    XPathBytecodeCompiler.emitXPathEvaluation(cob, feSelectAst, ctx.constantPool(), 1, 2, 3);
                } else {
                    cob.aconst_null();
                }
                cob.astore(selectSeqSlot);
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(selectSeqSlot);
                cob.invokestatic(ctx.cdHelper(), "prepareForEach",
                        MethodTypeDesc.of(cdForEachExecutionState, ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdXPathNode()));
                int stateSlot = cob.allocateLocal(TypeKind.REFERENCE);
                cob.astore(stateSlot);

                Label loopStart = cob.newLabel();
                Label loopEnd = cob.newLabel();
                cob.labelBinding(loopStart);

                cob.aload(stateSlot);
                cob.invokevirtual(cdForEachExecutionState, "advance", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                cob.ifeq(loopEnd);

                cob.aload(1);
                cob.aload(stateSlot);
                cob.invokevirtual(cdForEachExecutionState, "position", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.aload(stateSlot);
                cob.invokevirtual(cdForEachExecutionState, "size", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.aload(stateSlot);
                cob.invokevirtual(cdForEachExecutionState, "currentItem", MethodTypeDesc.of(cdItem));
                cob.invokestatic(ctx.cdHelper(), "pushIteration",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdController(), ConstantDescs.CD_int, ConstantDescs.CD_int, cdItem));
                cob.aload(1).invokestatic(ctx.cdHelper(), "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdController()));

                int savedStore = cob.allocateLocal(TypeKind.REFERENCE);
                int savedNode = cob.allocateLocal(TypeKind.INT);
                cob.aload(2);
                cob.astore(savedStore);
                cob.iload(3);
                cob.istore(savedNode);

                cob.aload(stateSlot);
                cob.invokevirtual(cdForEachExecutionState, "currentStore", MethodTypeDesc.of(ctx.cdNodeStore()));
                cob.astore(2);
                cob.aload(stateSlot);
                cob.invokevirtual(cdForEachExecutionState, "currentNodeId", MethodTypeDesc.of(ConstantDescs.CD_int));
                cob.istore(3);

                compileMapChildren(cob, fe.body(), builderSlot, ctx);

                cob.aload(savedStore);
                cob.astore(2);
                cob.iload(savedNode);
                cob.istore(3);

                cob.aload(1).invokestatic(ctx.cdHelper(), "popScope", MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdController()));
                cob.aload(1).invokestatic(ctx.cdHelper(), "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdController()));

                cob.goto_(loopStart);
                cob.labelBinding(loopEnd);

            } else if (child instanceof VariableInstruction var) {
                ctx.emitInstructions(cob, List.of(var));

            } else if (child instanceof LiteralText lt) {
                if (!lt.text().isBlank()) {
                    cob.loadConstant(lt.text());
                    cob.invokestatic(cdTransformInstructionHelper, "throwInvalidMapText",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }

            } else {
                int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aload(4);
                cob.astore(oldSer);
                cob.loadConstant(1); // hasAsType = true
                cob.invokestatic(ctx.cdHelper(), "createCaptureSerializer",
                        MethodTypeDesc.of(ctx.cdXmlSerializer(), ConstantDescs.CD_boolean));
                cob.astore(4);

                ctx.emitInstructions(cob, List.of(child));

                cob.invokestatic(ctx.cdHelper(), "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(builderSlot);
                cob.aload(4);
                cob.invokestatic(cdTransformInstructionHelper, "captureAndMergeMapItems",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdMapItemBuilder, ctx.cdXmlSerializer()));
                cob.aload(oldSer);
                cob.astore(4);
            }
        }
    }

    private static void compileMapChoose(CodeBuilder cob, ChooseInstruction choose, int builderSlot,
                                         MapContext ctx, BytecodeSizeEstimator estimator) {
        if (choose.whenClauses() == null || choose.whenClauses().isEmpty()) {
            if (choose.otherwise() != null && !choose.otherwise().isEmpty()) {
                compileMapChildren(cob, choose.otherwise(), builderSlot, ctx);
            }
            return;
        }
        if (ChooseInstructionCompiler.shouldChunk(choose, ctx.chunkManager(), estimator)) {
            List<List<ChooseInstruction.WhenClause>> blocks = ChooseInstructionCompiler.partitionWhenClauses(choose, estimator);
            if (blocks.size() > 1 || estimator.estimate(choose) > BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE) {
                MethodTypeDesc mapChunkType = ctx.mapChunkType();
                String nextChunkName = null;
                for (int b = blocks.size() - 1; b >= 0; b--) {
                    final List<ChooseInstruction.WhenClause> block = blocks.get(b);
                    final String chainNextChunkName = nextChunkName;
                    final boolean isLastBlock = (b == blocks.size() - 1);
                    nextChunkName = ctx.chunkManager().registerChunk(mapChunkType, chunkCob -> {
                        emitMapWhenBlock(chunkCob, block,
                                isLastBlock ? choose.otherwise() : null,
                                chainNextChunkName, 5, ctx, mapChunkType);
                        chunkCob.return_();
                    });
                }
                emitMapChunkCall(cob, nextChunkName, builderSlot, ctx, mapChunkType);
                return;
            }
        }
        emitMapWhenBlock(cob, choose.whenClauses(), choose.otherwise(), null, builderSlot, ctx, ctx.mapChunkType());
    }

    private static void emitMapWhenBlock(CodeBuilder cob, List<ChooseInstruction.WhenClause> block,
                                         List<XsltInstruction> otherwise, String nextChunkName,
                                         int builderSlot, MapContext ctx, MethodTypeDesc mapChunkType) {
        Label endChoose = cob.newLabel();
        for (ChooseInstruction.WhenClause wc : block) {
            Label nextWhen = cob.newLabel();
            XPathNode testAst = BytecodeCompiler.resolveAst(wc.testAst(), wc.test(), ctx.stylesheet());
            XPathBytecodeCompiler.emitXPathBoolean(cob, testAst, ctx.constantPool(), 1, 2, 3);
            cob.ifeq(nextWhen);

            compileMapChildren(cob, wc.body(), builderSlot, ctx);
            cob.goto_(endChoose);

            cob.labelBinding(nextWhen);
        }
        if (nextChunkName != null) {
            emitMapChunkCall(cob, nextChunkName, builderSlot, ctx, mapChunkType);
        } else if (otherwise != null && !otherwise.isEmpty()) {
            compileMapChildren(cob, otherwise, builderSlot, ctx);
        }
        cob.labelBinding(endChoose);
    }

    private static void emitMapChunkCall(CodeBuilder cob, String chunkName, int builderSlot,
                                         MapContext ctx, MethodTypeDesc mapChunkType) {
        cob.aload(0);
        cob.aload(1);
        cob.aload(2);
        cob.iload(3);
        cob.aload(4);
        cob.aload(builderSlot);
        cob.invokevirtual(ctx.thisClass(), chunkName, mapChunkType);
    }

    private static void emitEvaluateKey(CodeBuilder cob, MapEntryInstruction entry, MapContext ctx) {
        XPathNode keyAst = BytecodeCompiler.resolveAst(entry.keyAst(), entry.key(), ctx.stylesheet());
        if (keyAst != null) {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, keyAst, ctx.constantPool(), 1, 2, 3);
        } else {
            cob.invokestatic(cdSequence, "empty", MethodTypeDesc.of(cdSequence), true);
        }
    }

    private static void emitEvaluateValue(CodeBuilder cob, MapEntryInstruction entry, MapContext ctx) {
        if (entry.selectAst() != null || entry.select() != null) {
            XPathNode selectAst = BytecodeCompiler.resolveAst(entry.selectAst(), entry.select(), ctx.stylesheet());
            XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, ctx.constantPool(), 1, 2, 3);
        } else if (entry.children() != null && !entry.children().isEmpty()) {
            int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
            cob.aload(4);
            cob.astore(oldSer);
            cob.loadConstant(1); // hasAsType = true for raw item sequence
            cob.invokestatic(ctx.cdHelper(), "createCaptureSerializer",
                    MethodTypeDesc.of(ctx.cdXmlSerializer(), ConstantDescs.CD_boolean));
            cob.astore(4);
            ctx.emitInstructions(cob, entry.children());
            cob.invokestatic(ctx.cdHelper(), "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
            cob.aload(4);
            cob.invokestatic(cdTransformInstructionHelper, "captureSequence",
                    MethodTypeDesc.of(cdSequence, ctx.cdXmlSerializer()));
            cob.aload(oldSer);
            cob.astore(4);
        } else {
            cob.invokestatic(cdSequence, "empty", MethodTypeDesc.of(cdSequence), true);
        }
    }
}
