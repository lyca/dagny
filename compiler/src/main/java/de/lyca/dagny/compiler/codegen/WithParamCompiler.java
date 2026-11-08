package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Map;

/**
 * Bytecode compiler for {@code xsl:with-param} instructions.
 * Generates direct JVM bytecode for parameter passing, compiling complex sequence constructor bodies
 * into bytecode using {@code CaptureSerializer} instead of falling back to the AST evaluator.
 */
final class WithParamCompiler {

    private static final ClassDesc cdSequence = ClassDesc.of("de.lyca.dagny.runtime.xdm.Sequence");

    private WithParamCompiler() {}

    record WithParamContext(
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
            InstructionBytecodeCompiler.emitInstructions(cob, thisClass, instructions, cdController, cdNodeStore,
                    cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                    sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
        }
    }

    static void emitPassParam(CodeBuilder cob, WithParamInstruction wp, WithParamContext ctx) {
        emitPassParamInternal(cob, wp, ctx, false);
    }

    static void emitPassTunnelParam(CodeBuilder cob, WithParamInstruction wp, WithParamContext ctx) {
        emitPassParamInternal(cob, wp, ctx, true);
    }

    private static void emitPassParamInternal(CodeBuilder cob, WithParamInstruction wp, WithParamContext ctx, boolean tunnel) {
        String methodName = tunnel ? "passTunnelParam" : "passParam";
        String methodLiteralName = tunnel ? "passTunnelParamLiteral" : "passParamLiteral";
        String methodCapturedName = tunnel ? "passCapturedTunnelParam" : "passCapturedParam";

        if (wp.select() != null || wp.selectAst() != null) {
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.loadConstant(wp.name());
            BytecodeCompiler.emitXPathNode(cob, ctx.constantPool(), BytecodeCompiler.resolveAst(wp.selectAst(), wp.select(), ctx.stylesheet()), ctx.cdXPathNode());
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(ctx.cdHelper(), methodName,
                        MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String, ctx.cdXPathNode(), ConstantDescs.CD_String));
            } else {
                cob.invokestatic(ctx.cdHelper(), methodName,
                        MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String, ctx.cdXPathNode()));
            }
        } else if (wp.asType() == null && wp.body() != null && !wp.body().isEmpty() && wp.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction)) {
            StringBuilder sb = new StringBuilder();
            for (XsltInstruction child : wp.body()) {
                if (child instanceof LiteralText lt) sb.append(lt.text());
                else if (child instanceof TextInstruction ti) sb.append(ti.text());
            }
            cob.loadConstant(wp.name());
            cob.loadConstant(sb.toString());
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(ctx.cdHelper(), methodLiteralName,
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(ctx.cdHelper(), methodLiteralName,
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
        } else if (wp.body() == null || wp.body().isEmpty()) {
            if (wp.asType() != null) {
                String methodValueName = tunnel ? "passTunnelParamValue" : "passParamValue";
                cob.loadConstant(wp.name());
                cob.invokestatic(cdSequence, "empty", MethodTypeDesc.of(cdSequence), true);
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(ctx.cdHelper(), methodValueName,
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdSequence, ConstantDescs.CD_String));
            } else {
                cob.loadConstant(wp.name());
                cob.loadConstant("");
                cob.invokestatic(ctx.cdHelper(), methodLiteralName,
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
        } else {
            int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
            cob.aload(4);
            cob.astore(oldSer);
            cob.loadConstant(wp.asType() != null ? 1 : 0);
            cob.invokestatic(ctx.cdHelper(), "createCaptureSerializer",
                    MethodTypeDesc.of(ctx.cdXmlSerializer(), ConstantDescs.CD_boolean));
            cob.astore(4);
            cob.invokestatic(ctx.cdHelper(), "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));

            ctx.emitInstructions(cob, wp.body());

            cob.invokestatic(ctx.cdHelper(), "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
            cob.loadConstant(wp.name());
            cob.aload(4);
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
            } else {
                cob.aconst_null();
            }
            cob.invokestatic(ctx.cdHelper(), methodCapturedName,
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ctx.cdXmlSerializer(), ConstantDescs.CD_String));
            cob.aload(oldSer);
            cob.astore(4);
        }
    }
}
