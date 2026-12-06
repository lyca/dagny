// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.type.SequenceType;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

/**
 * Bytecode compiler for local {@code xsl:variable} and {@code xsl:param} bindings,
 * including tunnel parameters, static text optimization, and capture serialization.
 */
final class VariableBytecodeCompiler {
    private static final ClassDesc CD_SEQUENCE = XPathBytecodeCompiler.CD_SEQUENCE;

    private VariableBytecodeCompiler() {}

    static void emitVariable(CodeBuilder cob, VariableInstruction var, InstructionBytecodeCompiler.InstructionContext ctx) {
        if (var.backwardsCompatible()) {
            cob.iconst_1();
            cob.invokestatic(ctx.cdHelper(), "setInstructionBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
        }
        if (var.baseUri() != null) {
            cob.loadConstant(var.baseUri());
            cob.invokestatic(ctx.cdHelper(), "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
        }
        if (var.select() != null || var.selectAst() != null) {
            XPathNode selectAst = BytecodeCompiler.resolveAst(var.selectAst(), var.select(), var.xpathDefaultNamespace(), var.inScopeNamespaces(), ctx.stylesheet());
            emitVariableBinding(cob, ctx.cdController(), ctx.cdHelper(), ctx.constantPool(), var, selectAst, 3);
        } else {
            boolean allText = var.asType() == null && (var.body() == null || var.body().stream().allMatch(BytecodeCompiler::isTrulyStatic));
            if (allText) {
                cob.aload(1); // controller
                emitBindLiteral(cob, ctx.cdController(), "bindVariableLiteral", true,
                        var.slotIndex(), var.name(), serializeStaticText(var.body()),
                        var.asType(), ctx.constantPool());
            } else {
                int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aload(4);
                cob.astore(oldSer);
                cob.loadConstant(var.asType() != null ? 1 : 0);
                cob.invokestatic(ctx.cdHelper(), "createCaptureSerializer", MethodTypeDesc.of(ctx.cdXmlSerializer(), ConstantDescs.CD_boolean));
                cob.astore(4);
                cob.invokestatic(ctx.cdHelper(), "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                ctx.emitInstructions(cob, var.body());
                cob.invokestatic(ctx.cdHelper(), "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                if (var.slotIndex() >= 0) {
                    cob.loadConstant(var.slotIndex());
                }
                cob.loadConstant(var.name());
                cob.aload(4);
                XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, var.asType(), ctx.constantPool());
                if (var.slotIndex() >= 0) {
                    cob.invokestatic(ctx.cdHelper(), "bindCapturedVariable",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ctx.cdXmlSerializer(), MethodDescriptors.CD_SEQUENCE_TYPE));
                } else {
                    cob.invokestatic(ctx.cdHelper(), "bindCapturedVariable",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ctx.cdXmlSerializer(), MethodDescriptors.CD_SEQUENCE_TYPE));
                }
                cob.aload(oldSer);
                cob.astore(4);
            }
        }
        if (var.baseUri() != null) {
            cob.loadConstant(var.baseUri());
            cob.invokestatic(ctx.cdHelper(), "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
        }
        if (var.backwardsCompatible()) {
            cob.invokestatic(ctx.cdHelper(), "clearInstructionBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
        }
    }

    static void emitParam(CodeBuilder cob, ParamInstruction param, InstructionBytecodeCompiler.InstructionContext ctx) {
        if (param.tunnel()) {
            emitTunnelParam(cob, param, ctx);
        } else {
            emitNonTunnelParam(cob, param, ctx);
        }
    }

    private static void emitTunnelParam(CodeBuilder cob, ParamInstruction param, InstructionBytecodeCompiler.InstructionContext ctx) {
        if (param.required()) {
            cob.loadConstant(param.name());
            cob.invokestatic(ctx.cdHelper(), "checkRequiredTunnelParam", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
            emitBindTunnelParamCall(cob, param, null, ctx);
        } else if (param.select() != null || param.selectAst() != null) {
            Label tunnelBound = cob.newLabel();
            Label doneTunnel = cob.newLabel();
            cob.loadConstant(param.name());
            cob.invokestatic(ctx.cdHelper(), "isTunnelParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
            cob.ifne(tunnelBound);

            XPathNode paramSelectAst = BytecodeCompiler.resolveAst(param.selectAst(), param.select(), ctx.stylesheet());
            emitBindTunnelParamCall(cob, param, paramSelectAst, ctx);
            cob.goto_(doneTunnel);

            cob.labelBinding(tunnelBound);
            emitBindTunnelParamCall(cob, param, null, ctx);
            cob.labelBinding(doneTunnel);
        } else if (param.body() == null || param.body().isEmpty()) {
            if (param.asType() != null) {
                emitBindTunnelParamCall(cob, param, null, ctx);
            } else {
                cob.loadConstant(param.name());
                cob.loadConstant("");
                cob.invokestatic(ctx.cdHelper(), "bindTunnelParamLiteral",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
        } else {
            boolean allText = param.asType() == null && param.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
            if (allText) {
                cob.loadConstant(param.name());
                cob.loadConstant(serializeStaticText(param.body()));
                cob.invokestatic(ctx.cdHelper(), "bindTunnelParamLiteral",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else {
                Label tunnelBound = cob.newLabel();
                Label doneTunnel = cob.newLabel();
                cob.loadConstant(param.name());
                cob.invokestatic(ctx.cdHelper(), "isTunnelParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
                cob.ifne(tunnelBound);

                int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aload(4);
                cob.astore(oldSer);
                cob.loadConstant(param.asType() != null ? 1 : 0);
                cob.invokestatic(ctx.cdHelper(), "createCaptureSerializer", MethodTypeDesc.of(ctx.cdXmlSerializer(), ConstantDescs.CD_boolean));
                cob.astore(4);
                ctx.emitInstructions(cob, param.body());
                cob.loadConstant(param.name());
                cob.aload(4);
                XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, param.asType(), ctx.constantPool());
                cob.invokestatic(ctx.cdHelper(), "bindCapturedTunnelParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ctx.cdXmlSerializer(), MethodDescriptors.CD_SEQUENCE_TYPE));
                cob.aload(oldSer);
                cob.astore(4);
                cob.goto_(doneTunnel);

                cob.labelBinding(tunnelBound);
                emitBindTunnelParamCall(cob, param, null, ctx);
                cob.labelBinding(doneTunnel);
            }
        }
    }

    private static void emitNonTunnelParam(CodeBuilder cob, ParamInstruction param, InstructionBytecodeCompiler.InstructionContext ctx) {
        if (param.required()) {
            cob.loadConstant(param.name());
            cob.invokestatic(ctx.cdHelper(), "checkRequiredParam", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
            if (param.slotIndex() >= 0) {
                emitBindParamCall(cob, ctx.cdHelper(), ctx.cdNodeStore(), ctx.cdXPathNode(), ctx.constantPool(), param, null);
            }
        } else if (param.select() != null || param.selectAst() != null) {
            Label paramBound = cob.newLabel();
            Label doneParam = cob.newLabel();
            cob.loadConstant(param.name());
            cob.invokestatic(ctx.cdHelper(), "isParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
            cob.ifne(paramBound);

            XPathNode paramSelectAst = BytecodeCompiler.resolveAst(param.selectAst(), param.select(), ctx.stylesheet());
            emitBindParamCall(cob, ctx.cdHelper(), ctx.cdNodeStore(), ctx.cdXPathNode(), ctx.constantPool(), param, paramSelectAst);
            cob.goto_(doneParam);

            cob.labelBinding(paramBound);
            emitBindParamCall(cob, ctx.cdHelper(), ctx.cdNodeStore(), ctx.cdXPathNode(), ctx.constantPool(), param, null);
            cob.labelBinding(doneParam);
        } else {
            boolean allText = (param.body() == null || param.body().isEmpty())
                    || (param.asType() == null && param.body().stream().allMatch(BytecodeCompiler::isTrulyStatic));
            if (allText) {
                emitBindLiteral(cob, ctx.cdHelper(), "bindParamLiteral", false,
                        param.slotIndex(), param.name(), serializeStaticText(param.body()),
                        param.asType(), ctx.constantPool());
            } else {
                Label paramBound = cob.newLabel();
                Label doneParam = cob.newLabel();
                cob.loadConstant(param.name());
                cob.invokestatic(ctx.cdHelper(), "isParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
                cob.ifne(paramBound);

                int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aload(4);
                cob.astore(oldSer);
                cob.loadConstant(param.asType() != null ? 1 : 0);
                cob.invokestatic(ctx.cdHelper(), "createCaptureSerializer", MethodTypeDesc.of(ctx.cdXmlSerializer(), ConstantDescs.CD_boolean));
                cob.astore(4);
                ctx.emitInstructions(cob, param.body());
                emitBindCapturedParamCall(cob, ctx.cdHelper(), ctx.cdXmlSerializer(), ctx.constantPool(), param, true);
                cob.aload(oldSer);
                cob.astore(4);
                cob.goto_(doneParam);

                cob.labelBinding(paramBound);
                emitBindCapturedParamCall(cob, ctx.cdHelper(), ctx.cdXmlSerializer(), ctx.constantPool(), param, false);
                cob.labelBinding(doneParam);
            }
        }
    }

    private static void emitBindTunnelParamCall(CodeBuilder cob, ParamInstruction param, XPathNode selectAst,
                                                InstructionBytecodeCompiler.InstructionContext ctx) {
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.loadConstant(param.name());
        if (selectAst != null) {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, ctx.constantPool(), 1, 2, 3);
        } else {
            cob.aconst_null();
        }
        if (param.asType() != null) {
            XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, param.asType(), ctx.constantPool());
            cob.invokestatic(ctx.cdHelper(), "bindTunnelParam",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String, ctx.cdXPathNode(), MethodDescriptors.CD_SEQUENCE_TYPE));
        } else {
            cob.invokestatic(ctx.cdHelper(), "bindTunnelParam",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String, ctx.cdXPathNode()));
        }
    }

    private static void emitBindLiteral(CodeBuilder cob, ClassDesc owner, String methodName, boolean virtual,
                                        int slotIndex, String name, String literal, SequenceType asType,
                                        StylesheetConstantPool constantPool) {
        List<ClassDesc> params = new ArrayList<>(4);
        if (slotIndex >= 0) {
            cob.loadConstant(slotIndex);
            params.add(ConstantDescs.CD_int);
        }
        cob.loadConstant(name);
        params.add(ConstantDescs.CD_String);
        cob.loadConstant(literal);
        params.add(ConstantDescs.CD_String);
        if (asType != null) {
            XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, asType, constantPool);
            params.add(MethodDescriptors.CD_SEQUENCE_TYPE);
        }
        MethodTypeDesc desc = MethodTypeDesc.of(ConstantDescs.CD_void, params);
        if (virtual) cob.invokevirtual(owner, methodName, desc);
        else cob.invokestatic(owner, methodName, desc);
    }

    private static void emitBindParamCall(CodeBuilder cob, ClassDesc cdHelper, ClassDesc cdNodeStore,
                                          ClassDesc cdXPathNode, StylesheetConstantPool constantPool,
                                          ParamInstruction param, XPathNode selectAst) {
        cob.aload(2); // store
        cob.iload(3); // contextNode
        List<ClassDesc> params = new ArrayList<>(6);
        params.add(cdNodeStore);
        params.add(ConstantDescs.CD_int);
        if (param.slotIndex() >= 0) {
            cob.loadConstant(param.slotIndex());
            params.add(ConstantDescs.CD_int);
        }
        cob.loadConstant(param.name());
        params.add(ConstantDescs.CD_String);
        if (selectAst != null) {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, constantPool, 1, 2, 3);
        } else {
            cob.aconst_null();
        }
        params.add(cdXPathNode);
        if (param.asType() != null) {
            XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, param.asType(), constantPool);
            params.add(MethodDescriptors.CD_SEQUENCE_TYPE);
        }
        cob.invokestatic(cdHelper, "bindParam", MethodTypeDesc.of(ConstantDescs.CD_void, params));
    }

    private static void emitBindCapturedParamCall(CodeBuilder cob, ClassDesc cdHelper, ClassDesc cdXmlSerializer,
                                                  StylesheetConstantPool constantPool, ParamInstruction param, boolean loadSerializer) {
        if (param.slotIndex() >= 0) {
            cob.loadConstant(param.slotIndex());
        }
        cob.loadConstant(param.name());
        if (loadSerializer) cob.aload(4); else cob.aconst_null();
        XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, param.asType(), constantPool);
        if (param.slotIndex() >= 0) {
            cob.invokestatic(cdHelper, "bindCapturedParam",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer, MethodDescriptors.CD_SEQUENCE_TYPE));
        } else {
            cob.invokestatic(cdHelper, "bindCapturedParam",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdXmlSerializer, MethodDescriptors.CD_SEQUENCE_TYPE));
        }
    }

    static void emitVariableBinding(CodeBuilder cob, ClassDesc cdController, ClassDesc cdHelper,
                                    StylesheetConstantPool constantPool, VariableInstruction var,
                                    XPathNode selectAst, int contextNodeSlot) {
        if (var.slotIndex() >= 0) {
            cob.trying(tryBlock -> {
                tryBlock.aload(1); // controller
                tryBlock.loadConstant(var.slotIndex());
                tryBlock.loadConstant(var.name());
                emitVariableSelectOrDefault(tryBlock, constantPool, var, selectAst, contextNodeSlot);
                tryBlock.invokestatic(cdHelper, "bindEvaluatedVariable",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_String, CD_SEQUENCE, MethodDescriptors.CD_SEQUENCE_TYPE));
            }, catches -> catches.catching(ClassDesc.of("java.lang.Throwable"), catchBlock -> {
                int exSlot = catchBlock.allocateLocal(TypeKind.REFERENCE);
                catchBlock.astore(exSlot);
                catchBlock.aload(1); // controller
                catchBlock.loadConstant(var.slotIndex());
                catchBlock.loadConstant(var.name());
                catchBlock.aload(exSlot);
                catchBlock.invokestatic(cdHelper, "handleVariableEvaluationError",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_String, ClassDesc.of("java.lang.Throwable")));
            }));
            return;
        }
        Label skipVar = cob.newLabel();
        cob.aload(1); // controller
        cob.loadConstant(var.name());
        cob.invokestatic(cdHelper, "shouldEvaluateVariable",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, cdController, ConstantDescs.CD_String));
        cob.ifeq(skipVar);

        cob.trying(tryBlock -> {
            tryBlock.aload(1); // controller
            tryBlock.loadConstant(var.name());
            emitVariableSelectOrDefault(tryBlock, constantPool, var, selectAst, contextNodeSlot);
            tryBlock.invokestatic(cdHelper, "bindEvaluatedVariable",
                    MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_String, CD_SEQUENCE, MethodDescriptors.CD_SEQUENCE_TYPE));
        }, catches -> catches.catching(ClassDesc.of("java.lang.Throwable"), catchBlock -> {
            int exSlot = catchBlock.allocateLocal(TypeKind.REFERENCE);
            catchBlock.astore(exSlot);
            catchBlock.aload(1); // controller
            catchBlock.loadConstant(var.name());
            catchBlock.aload(exSlot);
            catchBlock.invokestatic(cdHelper, "handleVariableEvaluationError",
                    MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_String, ClassDesc.of("java.lang.Throwable")));
        }));

        cob.aload(1); // controller
        cob.loadConstant(var.name());
        cob.invokestatic(cdHelper, "finishVariableEvaluation",
                MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_String));
        cob.labelBinding(skipVar);
    }

    private static void emitVariableSelectOrDefault(CodeBuilder tryBlock, StylesheetConstantPool constantPool,
                                                    VariableInstruction var, XPathNode selectAst, int contextNodeSlot) {
        if (selectAst != null) {
            XPathBytecodeCompiler.emitXPathEvaluation(tryBlock, selectAst, constantPool, 1, 2, contextNodeSlot);
        } else if (var.asType() != null) {
            tryBlock.invokestatic(CD_SEQUENCE, "empty", MethodTypeDesc.of(CD_SEQUENCE), true);
        } else {
            tryBlock.loadConstant("");
            tryBlock.invokestatic(XPathBytecodeCompiler.CD_STRING_VALUE, "of",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_STRING_VALUE, ConstantDescs.CD_String));
        }
        XPathTypeBytecodeCompiler.emitLoadSequenceType(tryBlock, var.asType(), constantPool);
    }

    private static String serializeStaticText(List<XsltInstruction> body) {
        StringBuilder sb = new StringBuilder();
        if (body != null) {
            boolean allPureText = body.stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
            for (XsltInstruction child : body) {
                if (allPureText) {
                    if (child instanceof LiteralText lt) sb.append(lt.text());
                    else if (child instanceof TextInstruction ti) sb.append(ti.text());
                } else {
                    StaticContentSerializer.serializeStaticContent(child, sb);
                }
            }
        }
        return sb.toString();
    }
}
