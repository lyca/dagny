// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.ApplyImportsInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.CallTemplateInstruction;
import de.lyca.dagny.compiler.xslt.model.NextMatchInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;

/**
 * Bytecode compiler for template dispatch instructions:
 * {@code xsl:call-template}, {@code xsl:apply-templates}, {@code xsl:next-match}, and {@code xsl:apply-imports}.
 */
final class TemplateCallBytecodeCompiler {
    private TemplateCallBytecodeCompiler() {}

    static void emitCallTemplate(CodeBuilder cob, CallTemplateInstruction call, InstructionBytecodeCompiler.InstructionContext ctx) {
        String targetMethod = ctx.namedTemplateMethodMap().get(call.name());
        if (targetMethod == null) {
            return;
        }
        List<WithParamInstruction> nonTunnel = filterNonTunnel(call.withParams());
        List<WithParamInstruction> tunnel = filterTunnel(call.withParams());
        pushWithParams(cob, nonTunnel, tunnel, ctx);

        cob.aload(0); // this
        cob.aload(1); // controller
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.aload(4); // serializer
        cob.invokevirtual(ctx.thisClass(), targetMethod, ctx.templateType());

        if (!tunnel.isEmpty()) {
            cob.invokestatic(ctx.cdHelper(), "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
        if (!nonTunnel.isEmpty()) {
            cob.invokestatic(ctx.cdHelper(), "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
    }

    static void emitApplyImports(CodeBuilder cob, ApplyImportsInstruction applyImports, InstructionBytecodeCompiler.InstructionContext ctx) {
        emitMatchFallbackDispatch(cob, applyImports.withParams(), "validateApplyImportsContext", "applyImports", ctx);
    }

    static void emitNextMatch(CodeBuilder cob, NextMatchInstruction nextMatch, InstructionBytecodeCompiler.InstructionContext ctx) {
        emitMatchFallbackDispatch(cob, nextMatch.withParams(), "validateNextMatchContext", "nextMatch", ctx);
    }

    private static void emitMatchFallbackDispatch(CodeBuilder cob, List<WithParamInstruction> withParams,
                                                  String validateMethod, String targetMethod,
                                                  InstructionBytecodeCompiler.InstructionContext ctx) {
        List<WithParamInstruction> nonTunnel = filterNonTunnel(withParams);
        List<WithParamInstruction> tunnel = filterTunnel(withParams);
        pushWithParams(cob, nonTunnel, tunnel, ctx);

        cob.aload(1); // controller
        cob.iload(3); // contextNode
        cob.invokestatic(ctx.cdHelper(), validateMethod,
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdController(), ConstantDescs.CD_int));

        cob.aload(0); // this
        cob.aload(1); // controller
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.aload(1); // controller
        cob.invokestatic(ctx.cdHelper(), "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String, ctx.cdController()));
        cob.aload(4); // serializer
        cob.invokevirtual(ctx.thisClass(), targetMethod, ctx.applyTemplatesType());

        popWithParams(cob, nonTunnel, tunnel, ctx);
    }

    static void emitApplyTemplates(CodeBuilder cob, ApplyTemplatesInstruction apply, InstructionBytecodeCompiler.InstructionContext ctx) {
        List<WithParamInstruction> nonTunnel = filterNonTunnel(apply.withParams());
        List<WithParamInstruction> tunnel = filterTunnel(apply.withParams());
        pushWithParams(cob, nonTunnel, tunnel, ctx);

        if (apply.sorts() != null && !apply.sorts().isEmpty()) {
            XPathNode applySelectAst = BytecodeCompiler.resolveAst(apply.selectAst(), apply.select(), ctx.stylesheet());
            int selectSlot = cob.allocateLocal(TypeKind.REFERENCE);
            InstructionBytecodeCompiler.emitSelectWithStreamingCheck(
                    cob, applySelectAst, ctx.constantPool(), ctx.cdController(), ctx.cdNodeStore(), ctx.cdXPathNode(), true);
            cob.astore(selectSlot);

            int ordersSlot = cob.allocateLocal(TypeKind.REFERENCE);
            AvtBytecodeCompiler.emitAvtArray(cob, apply.sorts(), SortInstruction::orderTemplate, SortInstruction::order, "", false, ctx.constantPool(), 1, 2, 3);
            cob.astore(ordersSlot);
            int dataTypesSlot = cob.allocateLocal(TypeKind.REFERENCE);
            AvtBytecodeCompiler.emitAvtArray(cob, apply.sorts(), SortInstruction::dataTypeTemplate, SortInstruction::dataType, null, true, ctx.constantPool(), 1, 2, 3);
            cob.astore(dataTypesSlot);
            int langsSlot = cob.allocateLocal(TypeKind.REFERENCE);
            AvtBytecodeCompiler.emitAvtArray(cob, apply.sorts(), SortInstruction::langTemplate, SortInstruction::lang, "", false, ctx.constantPool(), 1, 2, 3);
            cob.astore(langsSlot);
            int caseOrdersSlot = cob.allocateLocal(TypeKind.REFERENCE);
            AvtBytecodeCompiler.emitAvtArray(cob, apply.sorts(), SortInstruction::caseOrderTemplate, SortInstruction::caseOrder, "", false, ctx.constantPool(), 1, 2, 3);
            cob.astore(caseOrdersSlot);
            int collationsSlot = cob.allocateLocal(TypeKind.REFERENCE);
            AvtBytecodeCompiler.emitAvtArray(cob, apply.sorts(), SortInstruction::collationTemplate, SortInstruction::collation, "", false, ctx.constantPool(), 1, 2, 3);
            cob.astore(collationsSlot);

            cob.aload(0); // this
            cob.aload(1); // controller
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.aload(selectSlot);
            BytecodeCompiler.emitSortSelectArray(cob, ctx.constantPool(), apply.sorts(), ctx.stylesheet(), ctx.cdXPathNode());
            cob.aload(ordersSlot);
            cob.aload(dataTypesSlot);
            cob.aload(langsSlot);
            cob.aload(caseOrdersSlot);
            cob.aload(collationsSlot);
            if (apply.defaultCollation() != null) cob.ldc(apply.defaultCollation()); else cob.aconst_null();
            emitModeResolution(cob, apply.mode(), ctx);
            cob.aload(4); // serializer
            cob.invokevirtual(ctx.thisClass(), "applyTemplatesWithSelectAndSort", ctx.applyTemplatesSelectAndSortType());
        } else {
            cob.aload(0); // this
            cob.aload(1); // controller
            cob.aload(2); // store
            cob.iload(3); // contextNode
            XPathNode applySelectAst = BytecodeCompiler.resolveAst(apply.selectAst(), apply.select(), ctx.stylesheet());
            InstructionBytecodeCompiler.emitSelectWithStreamingCheck(
                    cob, applySelectAst, ctx.constantPool(), ctx.cdController(), ctx.cdNodeStore(), ctx.cdXPathNode(), true);
            emitModeResolution(cob, apply.mode(), ctx);
            cob.aload(4); // serializer
            cob.invokevirtual(ctx.thisClass(), "applyTemplatesWithSelect", ctx.applyTemplatesSelectType());
        }

        if (!tunnel.isEmpty()) {
            cob.invokestatic(ctx.cdHelper(), "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
        if (!nonTunnel.isEmpty()) {
            cob.invokestatic(ctx.cdHelper(), "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
    }

    private static void emitModeResolution(CodeBuilder cob, String mode, InstructionBytecodeCompiler.InstructionContext ctx) {
        if ("#current".equals(mode)) {
            cob.aload(1); // controller
        cob.invokestatic(ctx.cdHelper(), "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String, ctx.cdController()));
        } else if ("#unnamed".equals(mode)) {
            cob.loadConstant("#default");
        } else if (mode != null) {
            cob.loadConstant(mode);
        } else {
            cob.loadConstant(ctx.defaultMode());
        }
    }

    private static List<WithParamInstruction> filterNonTunnel(List<WithParamInstruction> withParams) {
        return withParams != null ? withParams.stream().filter(wp -> !wp.tunnel()).toList() : List.of();
    }

    private static List<WithParamInstruction> filterTunnel(List<WithParamInstruction> withParams) {
        return withParams != null ? withParams.stream().filter(WithParamInstruction::tunnel).toList() : List.of();
    }

    private static void pushWithParams(CodeBuilder cob, List<WithParamInstruction> nonTunnel, List<WithParamInstruction> tunnel,
                                       InstructionBytecodeCompiler.InstructionContext ctx) {
        WithParamCompiler.WithParamContext wpCtx = ctx.withParamContext();
        if (!nonTunnel.isEmpty()) {
            cob.invokestatic(ctx.cdHelper(), "pushPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
            for (WithParamInstruction wp : nonTunnel) {
                WithParamCompiler.emitPassParam(cob, wp, wpCtx);
            }
        }
        if (!tunnel.isEmpty()) {
            cob.invokestatic(ctx.cdHelper(), "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
            for (WithParamInstruction wp : tunnel) {
                WithParamCompiler.emitPassTunnelParam(cob, wp, wpCtx);
            }
        }
    }

    private static void popWithParams(CodeBuilder cob, List<WithParamInstruction> nonTunnel, List<WithParamInstruction> tunnel,
                                      InstructionBytecodeCompiler.InstructionContext ctx) {
        if (!nonTunnel.isEmpty()) {
            cob.invokestatic(ctx.cdHelper(), "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
        if (!tunnel.isEmpty()) {
            cob.invokestatic(ctx.cdHelper(), "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
    }
}
