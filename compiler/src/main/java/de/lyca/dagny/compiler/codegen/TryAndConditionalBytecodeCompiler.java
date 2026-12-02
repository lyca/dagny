// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.ConditionalSequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.OnEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

/**
 * Bytecode compiler for error handling and conditional control-flow instructions:
 * {@code xsl:try}/{@code xsl:catch}, {@code xsl:if}, {@code xsl:choose},
 * {@code xsl:where-populated}, {@code xsl:on-empty}, and {@code xsl:on-non-empty}.
 */
final class TryAndConditionalBytecodeCompiler {
    private static final ClassDesc CD_RECORDER = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
    private static final ClassDesc CD_COPY_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime");

    private TryAndConditionalBytecodeCompiler() {}

    static void emitIf(CodeBuilder cob, IfInstruction ifInst, InstructionBytecodeCompiler.InstructionContext ctx) {
        XPathNode testAst = BytecodeCompiler.resolveAst(ifInst.testAst(), ifInst.test(), ctx.stylesheet());
        if (ifInst.backwardsCompatible() != null) {
            cob.loadConstant(ifInst.backwardsCompatible() ? 1 : 0);
            cob.invokestatic(ctx.cdHelper(), "pushBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
        }
        if (testAst instanceof LiteralExpr lit) {
            if (XdmCoercion.effectiveBooleanValue(lit.value())) {
                ctx.emitInstructions(cob, ifInst.body());
            }
            if (ifInst.backwardsCompatible() != null) {
                cob.invokestatic(ctx.cdHelper(), "popBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
            }
            return;
        }
        Label endIf = cob.newLabel();
        XPathBytecodeCompiler.emitXPathBoolean(cob, testAst, ctx.constantPool(), 1, 2, 3);
        cob.ifeq(endIf);
        ctx.emitInstructions(cob, ifInst.body());
        cob.labelBinding(endIf);
        if (ifInst.backwardsCompatible() != null) {
            cob.invokestatic(ctx.cdHelper(), "popBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
    }

    static void emitChoose(CodeBuilder cob, ChooseInstruction chooseInst, InstructionBytecodeCompiler.InstructionContext ctx) {
        ChooseInstructionCompiler.compileChoose(cob, chooseInst, ctx.chooseContext());
    }

    static void emitWherePopulated(CodeBuilder cob, WherePopulatedInstruction wp, InstructionBytecodeCompiler.InstructionContext ctx) {
        int savedSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.aload(4);
        cob.astore(savedSlot);

        for (XsltInstruction child : wp.children()) {
            cob.new_(CD_RECORDER);
            cob.dup();
            cob.invokespecial(CD_RECORDER, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
            cob.astore(4);

            ctx.emitInstructions(cob, List.of(child));

            Label skipLabel = cob.newLabel();
            cob.aload(4);
            cob.invokevirtual(CD_RECORDER, "isPopulated", MethodTypeDesc.of(ConstantDescs.CD_boolean));
            cob.ifeq(skipLabel);

            cob.aload(4);
            cob.aload(savedSlot);
            cob.invokevirtual(CD_RECORDER, "replayPopulated", MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer()));

            cob.labelBinding(skipLabel);
        }

        cob.aload(savedSlot);
        cob.astore(4);
    }

    static void emitConditionalSequence(CodeBuilder cob, ConditionalSequenceInstruction condSeq, InstructionBytecodeCompiler.InstructionContext ctx) {
        int savedSlot = cob.allocateLocal(TypeKind.REFERENCE);
        List<List<XsltInstruction>> regularChunks = new ArrayList<>();
        List<XsltInstruction> currentChunk = new ArrayList<>();
        List<XsltInstruction> onEmptyInsts = new ArrayList<>();
        for (XsltInstruction child : condSeq.instructions()) {
            if (child instanceof OnEmptyInstruction) {
                onEmptyInsts.add(child);
            } else if (child instanceof OnNonEmptyInstruction) {
                if (!currentChunk.isEmpty()) {
                    regularChunks.add(List.copyOf(currentChunk));
                    currentChunk.clear();
                }
            } else {
                currentChunk.add(child);
            }
        }
        if (!currentChunk.isEmpty()) {
            regularChunks.add(List.copyOf(currentChunk));
            currentChunk.clear();
        }

        int numChunks = regularChunks.size();
        int[] chunkSlots = new int[numChunks];
        for (int i = 0; i < numChunks; i++) {
            chunkSlots[i] = cob.allocateLocal(TypeKind.REFERENCE);
        }

        cob.aload(4);
        cob.astore(savedSlot);

        for (int i = 0; i < numChunks; i++) {
            cob.new_(CD_RECORDER);
            cob.dup();
            cob.aload(savedSlot);
            cob.invokespecial(CD_RECORDER, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer()));
            cob.dup();
            cob.astore(chunkSlots[i]);
            cob.astore(4);

            ctx.emitInstructions(cob, regularChunks.get(i));
        }

        Label emptyLabel = cob.newLabel();
        Label hasContentLabel = cob.newLabel();
        Label endLabel = cob.newLabel();

        if (numChunks == 0) {
            cob.goto_(emptyLabel);
        } else {
            for (int i = 0; i < numChunks; i++) {
                cob.aload(chunkSlots[i]);
                cob.invokevirtual(CD_RECORDER, "hasContent", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                cob.ifne(hasContentLabel);
            }
            cob.goto_(emptyLabel);
        }

        // Non-empty case:
        cob.labelBinding(hasContentLabel);
        cob.aload(savedSlot);
        cob.astore(4);

        int chunkIndex = 0;
        boolean inChunk = false;
        for (XsltInstruction child : condSeq.instructions()) {
            if (child instanceof OnEmptyInstruction) {
                // Ignored in non-empty branch
            } else if (child instanceof OnNonEmptyInstruction onne) {
                inChunk = false;
                if (onne.select() != null || onne.selectAst() != null) {
                    ctx.emitInstructions(cob, List.of(new SequenceInstruction(onne.select(), onne.selectAst(), List.of())));
                } else {
                    ctx.emitInstructions(cob, onne.children());
                }
            } else {
                if (!inChunk) {
                    int cSlot = chunkSlots[chunkIndex++];
                    cob.aload(cSlot);
                    cob.aload(savedSlot);
                    cob.invokevirtual(CD_RECORDER, "replay", MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer()));
                    inChunk = true;
                }
            }
        }
        cob.goto_(endLabel);

        // Empty case:
        cob.labelBinding(emptyLabel);
        cob.aload(savedSlot);
        cob.astore(4);

        List<XsltInstruction> execList = new ArrayList<>();
        for (XsltInstruction child : onEmptyInsts) {
            if (child instanceof OnEmptyInstruction one) {
                if (one.select() != null || one.selectAst() != null) {
                    execList.add(new SequenceInstruction(one.select(), one.selectAst(), List.of()));
                } else {
                    execList.addAll(one.children());
                }
            }
        }
        ctx.emitInstructions(cob, execList);

        cob.labelBinding(endLabel);
        cob.aload(savedSlot);
        cob.astore(4);
    }

    static void emitTryCatch(CodeBuilder cob, TryCatchInstruction tc, InstructionBytecodeCompiler.InstructionContext ctx) {
        int origSerializerSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.allocateLocal(TypeKind.REFERENCE); // trySelectSlot (preserved slot layout)
        int throwableSlot = cob.allocateLocal(TypeKind.REFERENCE);
        int errorCodeSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.allocateLocal(TypeKind.REFERENCE); // catchSelectSlot (preserved slot layout)

        boolean rollbackOutput = tc.rollbackOutput() == null
                || (!"no".equalsIgnoreCase(tc.rollbackOutput())
                && !"false".equalsIgnoreCase(tc.rollbackOutput())
                && !"0".equals(tc.rollbackOutput()));

        cob.aload(4);
        cob.astore(origSerializerSlot);

        cob.aload(origSerializerSlot);
        cob.loadConstant(rollbackOutput ? 1 : 0);
        cob.invokestatic(ctx.cdHelper(), "enterTryScope",
                MethodTypeDesc.of(ctx.cdXmlSerializer(), ctx.cdXmlSerializer(), ConstantDescs.CD_boolean));
        cob.astore(4);

        cob.trying(tryBlock -> {
            if (tc.select() != null || tc.selectAst() != null) {
                tryBlock.aload(2); // store
                tryBlock.iload(3); // contextNode
                XPathNode tcSelectAst = BytecodeCompiler.resolveAst(tc.selectAst(), tc.select(), ctx.stylesheet());
                XPathBytecodeCompiler.emitXPathEvaluation(tryBlock, tcSelectAst, ctx.constantPool(), 1, 2, 3);
                tryBlock.aload(4);
                tryBlock.invokestatic(CD_COPY_RUNTIME, "sequence",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_Object, ctx.cdXmlSerializer()));
            }

            if (tc.tryBody() != null && !tc.tryBody().isEmpty()) {
                ctx.emitInstructions(tryBlock, tc.tryBody());
            } else if (tc.select() == null && tc.selectAst() == null) {
                tryBlock.nop();
            }

            tryBlock.invokestatic(ctx.cdHelper(), "commitTryScope", MethodTypeDesc.of(ctx.cdXmlSerializer()));
            tryBlock.astore(4);
        }, catches -> catches.catching(ClassDesc.of("java.lang.Throwable"), catchBlock -> {
            catchBlock.astore(throwableSlot);
            catchBlock.aload(throwableSlot).invokestatic(ctx.cdHelper(), "rollbackTryScope",
                    MethodTypeDesc.of(ctx.cdXmlSerializer(), ClassDesc.of("java.lang.Throwable"))).astore(4);

            catchBlock.aload(throwableSlot);
            catchBlock.invokestatic(ctx.cdHelper(), "isCatchable",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("java.lang.Throwable")));
            Label catchableLabel = catchBlock.newLabel();
            catchBlock.ifne(catchableLabel);

            catchBlock.aload(1);
            catchBlock.invokevirtual(ctx.cdController(), "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
            catchBlock.aload(throwableSlot);
            catchBlock.athrow();

            catchBlock.labelBinding(catchableLabel);

            catchBlock.aload(throwableSlot).invokestatic(ctx.cdHelper(), "bindErrorVariables",
                    MethodTypeDesc.of(ConstantDescs.CD_String, ClassDesc.of("java.lang.Throwable"))).astore(errorCodeSlot);

            Label endCatchBlock = catchBlock.newLabel();
            for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                Label nextCatch = catchBlock.newLabel();
                catchBlock.aload(errorCodeSlot);
                catchBlock.loadConstant(cc.errors());
                catchBlock.invokestatic(ctx.cdHelper(), "matchesErrorCode",
                        MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String, ConstantDescs.CD_String));
                catchBlock.ifeq(nextCatch);

                if (cc.select() != null || cc.selectAst() != null) {
                    catchBlock.aload(2); // store
                    catchBlock.iload(3); // contextNode
                    XPathNode ccSelectAst = BytecodeCompiler.resolveAst(cc.selectAst(), cc.select(), ctx.stylesheet());
                    XPathBytecodeCompiler.emitXPathEvaluation(catchBlock, ccSelectAst, ctx.constantPool(), 1, 2, 3);
                    catchBlock.aload(4);
                    catchBlock.invokestatic(CD_COPY_RUNTIME, "sequence",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_Object, ctx.cdXmlSerializer()));
                }

                if (cc.body() != null && !cc.body().isEmpty()) {
                    ctx.emitInstructions(catchBlock, cc.body());
                }

                catchBlock.aload(1);
                catchBlock.invokevirtual(ctx.cdController(), "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                catchBlock.goto_(endCatchBlock);
                catchBlock.labelBinding(nextCatch);
            }

            catchBlock.aload(1);
            catchBlock.invokevirtual(ctx.cdController(), "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
            catchBlock.aload(throwableSlot);
            catchBlock.athrow();

            catchBlock.labelBinding(endCatchBlock);
        }));
    }
}
