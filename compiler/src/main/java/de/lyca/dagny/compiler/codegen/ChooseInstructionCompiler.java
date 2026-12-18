// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class ChooseInstructionCompiler {
    private ChooseInstructionCompiler() {}

    static final int MAX_WHEN_CLAUSES_PER_BLOCK = 16;

    record ChooseContext(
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
    }

    static boolean shouldChunk(ChooseInstruction chooseInst, ChunkManager chunkManager, BytecodeSizeEstimator estimator) {
        if (chunkManager == null || chooseInst == null) return false;
        List<ChooseInstruction.WhenClause> whenClauses = chooseInst.whenClauses();
        if (whenClauses == null || whenClauses.isEmpty()) return false;
        return estimator.estimate(chooseInst) > BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE
                || whenClauses.size() > 20;
    }

    static List<List<ChooseInstruction.WhenClause>> partitionWhenClauses(ChooseInstruction chooseInst, BytecodeSizeEstimator estimator) {
        List<List<ChooseInstruction.WhenClause>> blocks = new ArrayList<>();
        List<ChooseInstruction.WhenClause> currentBlock = new ArrayList<>();
        int currentBytes = 0;

        for (ChooseInstruction.WhenClause clause : chooseInst.whenClauses()) {
            int clauseBytes = 30
                    + BytecodeSizeEstimator.estimateXPath(clause.testAst())
                    + (clause.body() != null ? estimator.estimate(clause.body()) : 0);
            if (!currentBlock.isEmpty() && (currentBlock.size() >= MAX_WHEN_CLAUSES_PER_BLOCK
                    || currentBytes + clauseBytes > BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE)) {
                blocks.add(currentBlock);
                currentBlock = new ArrayList<>();
                currentBytes = 0;
            }
            currentBlock.add(clause);
            currentBytes += clauseBytes;
        }
        if (!currentBlock.isEmpty()) {
            blocks.add(currentBlock);
        }
        return blocks;
    }

    static void compileChoose(CodeBuilder cob, ChooseInstruction chooseInst, ChooseContext ctx) {
        if (chooseInst.whenClauses() == null || chooseInst.whenClauses().isEmpty()) {
            if (chooseInst.otherwise() != null && !chooseInst.otherwise().isEmpty()) {
                emitPushCollation(cob, chooseInst.otherwiseDefaultCollation(), ctx);
                ctx.emitInstructions(cob, chooseInst.otherwise());
                emitPopCollation(cob, chooseInst.otherwiseDefaultCollation(), ctx);
            }
            return;
        }

        BytecodeSizeEstimator estimator = ctx.chunkManager() != null ? ctx.chunkManager().sizeEstimator() : new BytecodeSizeEstimator();
        if (shouldChunk(chooseInst, ctx.chunkManager(), estimator)) {
            List<List<ChooseInstruction.WhenClause>> blocks = partitionWhenClauses(chooseInst, estimator);
            if (blocks.size() > 1 || estimator.estimate(chooseInst) > BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE) {
                compileChunkedChoose(cob, chooseInst, blocks, ctx, estimator);
                return;
            }
        }

        compileInlineChoose(cob, chooseInst, ctx);
    }

    private static void compileInlineChoose(CodeBuilder cob, ChooseInstruction chooseInst, ChooseContext ctx) {
        Label endChoose = cob.newLabel();
        boolean allHandled = false;

        for (ChooseInstruction.WhenClause whenClause : chooseInst.whenClauses()) {
            XPathNode testAst = BytecodeCompiler.resolveAst(whenClause.testAst(), whenClause.test(), ctx.stylesheet());
            String coll = whenClause.defaultCollation();
            if (testAst instanceof LiteralExpr lit) {
                if (XdmCoercion.effectiveBooleanValue(lit.value())) {
                    emitPushCollation(cob, coll, ctx);
                    ctx.emitInstructions(cob, whenClause.body());
                    emitPopCollation(cob, coll, ctx);
                    allHandled = true;
                    break;
                } else {
                    continue;
                }
            }
            Label nextClause = cob.newLabel();
            emitPushCollation(cob, coll, ctx);
            XPathBytecodeCompiler.emitTest(cob, testAst, ctx.constantPool(), 1, 2, 3);
            if (coll != null) {
                Label bodyStart = cob.newLabel();
                cob.ifne(bodyStart);
                emitPopCollation(cob, coll, ctx);
                cob.goto_(nextClause);
                cob.labelBinding(bodyStart);
                ctx.emitInstructions(cob, whenClause.body());
                emitPopCollation(cob, coll, ctx);
            } else {
                cob.ifeq(nextClause);
                ctx.emitInstructions(cob, whenClause.body());
            }
            cob.goto_(endChoose);

            cob.labelBinding(nextClause);
        }

        if (!allHandled && chooseInst.otherwise() != null && !chooseInst.otherwise().isEmpty()) {
            emitPushCollation(cob, chooseInst.otherwiseDefaultCollation(), ctx);
            ctx.emitInstructions(cob, chooseInst.otherwise());
            emitPopCollation(cob, chooseInst.otherwiseDefaultCollation(), ctx);
        }

        cob.labelBinding(endChoose);
    }

    private static void compileChunkedChoose(CodeBuilder cob,
                                             ChooseInstruction chooseInst,
                                             List<List<ChooseInstruction.WhenClause>> blocks,
                                             ChooseContext ctx,
                                             BytecodeSizeEstimator estimator) {
        String nextChunkName = null;
        for (int i = blocks.size() - 1; i >= 0; i--) {
            final List<ChooseInstruction.WhenClause> block = blocks.get(i);
            final String chainNextChunkName = nextChunkName;
            final boolean isLastBlock = (i == blocks.size() - 1);

            ChunkManager.ChunkEmitter emitter = chunkCob -> {
                emitWhenBlock(chunkCob, block,
                        isLastBlock ? chooseInst.otherwise() : null,
                        isLastBlock ? chooseInst.otherwiseDefaultCollation() : null,
                        chainNextChunkName, ctx, estimator);
            };

            nextChunkName = ctx.chunkManager().registerChunk(emitter);
        }

        cob.aload(0); // this
        cob.aload(1); // controller
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.aload(4); // serializer
        cob.invokevirtual(ctx.thisClass(), nextChunkName, ctx.templateType());

        if (InstructionChunker.hasBreak(chooseInst)) {
            cob.aload(1).invokestatic(ctx.cdHelper(), "isIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_boolean, MethodDescriptors.CD_CONTROLLER));
            Label cont = cob.newLabel();
            cob.ifeq(cont);
            cob.return_();
            cob.labelBinding(cont);
        }
    }

    private static void emitWhenBlock(CodeBuilder cob,
                                      List<ChooseInstruction.WhenClause> block,
                                      List<XsltInstruction> otherwise,
                                      String otherwiseDefaultCollation,
                                      String nextChunkName,
                                      ChooseContext ctx,
                                      BytecodeSizeEstimator estimator) {
        Label endBlock = cob.newLabel();

        for (ChooseInstruction.WhenClause whenClause : block) {
            XPathNode testAst = BytecodeCompiler.resolveAst(whenClause.testAst(), whenClause.test(), ctx.stylesheet());
            String coll = whenClause.defaultCollation();
            if (testAst instanceof LiteralExpr lit) {
                if (XdmCoercion.effectiveBooleanValue(lit.value())) {
                    emitPushCollation(cob, coll, ctx);
                    emitPossiblyChunkedBody(cob, whenClause.body(), ctx, estimator);
                    emitPopCollation(cob, coll, ctx);
                    cob.goto_(endBlock);
                    break;
                } else {
                    continue;
                }
            }

            Label nextClause = cob.newLabel();
            emitPushCollation(cob, coll, ctx);
            XPathBytecodeCompiler.emitTest(cob, testAst, ctx.constantPool(), 1, 2, 3);
            if (coll != null) {
                Label bodyStart = cob.newLabel();
                cob.ifne(bodyStart);
                emitPopCollation(cob, coll, ctx);
                cob.goto_(nextClause);
                cob.labelBinding(bodyStart);
                emitPossiblyChunkedBody(cob, whenClause.body(), ctx, estimator);
                emitPopCollation(cob, coll, ctx);
            } else {
                cob.ifeq(nextClause);
                emitPossiblyChunkedBody(cob, whenClause.body(), ctx, estimator);
            }
            cob.goto_(endBlock);

            cob.labelBinding(nextClause);
        }

        if (nextChunkName != null) {
            cob.aload(0); // this
            cob.aload(1); // controller
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.aload(4); // serializer
            cob.invokevirtual(ctx.thisClass(), nextChunkName, ctx.templateType());
        } else if (otherwise != null && !otherwise.isEmpty()) {
            emitPushCollation(cob, otherwiseDefaultCollation, ctx);
            emitPossiblyChunkedBody(cob, otherwise, ctx, estimator);
            emitPopCollation(cob, otherwiseDefaultCollation, ctx);
        }

        cob.labelBinding(endBlock);
    }

    private static void emitPossiblyChunkedBody(CodeBuilder cob, List<XsltInstruction> body,
                                                ChooseContext ctx, BytecodeSizeEstimator estimator) {
        if (body == null || body.isEmpty()) {
            return;
        }
        if (ctx.chunkManager() != null && estimator.estimate(body) > BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE / 2) {
            String bodyChunk = ctx.chunkManager().registerChunk(body);
            cob.aload(0);
            cob.aload(1);
            cob.aload(2);
            cob.iload(3);
            cob.aload(4);
            cob.invokevirtual(ctx.thisClass(), bodyChunk, ctx.templateType());
            return;
        }
        ctx.emitInstructions(cob, body);
    }

    private static void emitPushCollation(CodeBuilder cob, String collation, ChooseContext ctx) {
        if (collation != null) {
            cob.loadConstant(collation);
            cob.invokestatic(ctx.cdHelper(), "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
        }
    }

    private static void emitPopCollation(CodeBuilder cob, String collation, ChooseContext ctx) {
        if (collation != null) {
            cob.invokestatic(ctx.cdHelper(), "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
    }
}
