package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.*;

final class InstructionBytecodeCompiler {
    private static final ClassDesc cdSequence = XPathBytecodeCompiler.CD_SEQUENCE;
    private InstructionBytecodeCompiler() {}


    static void emitInstructions(CodeBuilder cob, ClassDesc thisClass, List<XsltInstruction> instructions,
                                  ClassDesc cdController, ClassDesc cdNodeStore, ClassDesc cdXmlSerializer,
                                  ClassDesc cdCharSequence, ClassDesc cdHelper,
                                  ClassDesc cdXPathNode, ClassDesc cdAvt,
                                  StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                  Map<ForEachInstruction, Integer> forEachIndexMap,
                                  Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
                                  Map<IterateInstruction, Integer> iterateIndexMap,
                                  Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
                                  MethodTypeDesc analyzeStringType,
                                  Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
                                  Map<String, String> namedTemplateMethodMap,
                                  String defaultMode,
                                  Map<MergeInstruction, Integer> currentMergeIndexMap) {
        emitInstructions(cob, thisClass, instructions, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode,
                currentMergeIndexMap, null);
    }

    static void emitInstructions(CodeBuilder cob, ClassDesc thisClass, List<XsltInstruction> instructions,
                                  ClassDesc cdController, ClassDesc cdNodeStore, ClassDesc cdXmlSerializer,
                                  ClassDesc cdCharSequence, ClassDesc cdHelper,
                                  ClassDesc cdXPathNode, ClassDesc cdAvt,
                                  StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                  Map<ForEachInstruction, Integer> forEachIndexMap,
                                  Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
                                  Map<IterateInstruction, Integer> iterateIndexMap,
                                  Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
                                  MethodTypeDesc analyzeStringType,
                                  Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
                                  Map<String, String> namedTemplateMethodMap,
                                  String defaultMode,
                                  Map<MergeInstruction, Integer> currentMergeIndexMap,
                                  ChunkManager chunkManager) {
        if (instructions == null || instructions.isEmpty()) return;

        MethodTypeDesc templateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);
        WithParamCompiler.WithParamContext withParamCtx = new WithParamCompiler.WithParamContext(
                thisClass, templateType, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                defaultMode, currentMergeIndexMap, chunkManager);

        BytecodeSizeEstimator estimator = chunkManager != null ? chunkManager.sizeEstimator() : new BytecodeSizeEstimator();
        if (chunkManager != null && instructions.size() > 1 && estimator.estimate(instructions) > BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE) {
            List<List<XsltInstruction>> partitions = InstructionChunker.partition(instructions, BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE, estimator);
            if (partitions.size() > 1) {
                for (List<XsltInstruction> part : partitions) {
                    emitChunkCall(cob, thisClass, templateType, cdHelper, chunkManager, part);
                }
                return;
            }
        }
        MethodTypeDesc applyTemplatesType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer);
        MethodTypeDesc applyTemplatesSelectType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdXPathNode, ConstantDescs.CD_String, cdXmlSerializer
        );
        MethodTypeDesc applyTemplatesSelectAndSortType = MethodTypeDesc.of(
                ConstantDescs.CD_void,
                cdController,
                cdNodeStore,
                ConstantDescs.CD_int,
                cdXPathNode,
                cdXPathNode.arrayType(),
                ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String.arrayType(),
                ConstantDescs.CD_String,
                ConstantDescs.CD_String,
                cdXmlSerializer
        );
        MethodTypeDesc forEachType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdXPathNode, cdXmlSerializer
        );
        ClassDesc cdMergePreparer = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime$MergePreparer");
        MethodTypeDesc mergeType = MethodTypeDesc.of(
                ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdMergePreparer, cdXmlSerializer
        );
        ClassDesc cdBiFunction = ClassDesc.of("java.util.function.BiFunction");
        ClassDesc cdDynamicEvaluator = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime$DynamicEvaluator");
        ClassDesc cdCopyRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime");
        ClassDesc cdDocumentRuntime = ClassDesc.of("de.lyca.dagny.runtime.transform.DocumentRuntime");
        ClassDesc cdFormatRuntime = ClassDesc.of("de.lyca.dagny.runtime.format.FormatRuntime");
        InstructionAvtCompiler.InstructionAvtContext avtCtx = new InstructionAvtCompiler.InstructionAvtContext(
                thisClass, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager
        );

        for (XsltInstruction inst : instructions) {
            if (inst.location() != null && inst.location().line() > 0) {
                cob.lineNumber(inst.location().line());
                if (inst.location().moduleUri() != null) {
                    cob.loadConstant(inst.location().moduleUri());
                } else {
                    cob.aconst_null();
                }
                cob.loadConstant(inst.location().line());
                cob.loadConstant(inst.location().column());
                cob.invokestatic(cdHelper, "setCurrentLocation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_int));
            }
            if (inst instanceof VariableInstruction var) {
                if (var.backwardsCompatible()) {
                    cob.iconst_1();
                    cob.invokestatic(cdHelper, "setInstructionBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                }
                if (var.baseUri() != null) {
                    cob.loadConstant(var.baseUri());
                    cob.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (var.select() != null || var.selectAst() != null) {
                    XPathNode selectAst = BytecodeCompiler.resolveAst(var.selectAst(), var.select(), var.xpathDefaultNamespace(), var.inScopeNamespaces(), stylesheet);
                    emitVariableBinding(cob, cdController, cdHelper, constantPool, var, selectAst, 3);
                } else {
                    boolean allText = var.asType() == null && (var.body() == null || var.body().stream().allMatch(BytecodeCompiler::isTrulyStatic));
                    if (allText) {
                        StringBuilder sb = new StringBuilder();
                        if (var.body() != null) {
                            boolean allPureText = var.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                            for (XsltInstruction child : var.body()) {
                                if (allPureText) {
                                    if (child instanceof LiteralText lt) sb.append(lt.text());
                                    else if (child instanceof TextInstruction ti) sb.append(ti.text());
                                } else {
                                    StaticContentSerializer.serializeStaticContent(child, sb);
                                }
                            }
                        }
                        cob.aload(1); // controller
                        if (var.slotIndex() >= 0) {
                            cob.loadConstant(var.slotIndex());
                        }
                        cob.loadConstant(var.name());
                        cob.loadConstant(sb.toString());
                        if (var.slotIndex() >= 0) {
                            if (var.asType() != null) {
                                cob.loadConstant(var.asType().toString());
                                cob.invokevirtual(cdController, "bindVariableLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokevirtual(cdController, "bindVariableLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        } else {
                            if (var.asType() != null) {
                                cob.loadConstant(var.asType().toString());
                                cob.invokevirtual(cdController, "bindVariableLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokevirtual(cdController, "bindVariableLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        }
                    } else {
                        int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                        cob.aload(4);
                        cob.astore(oldSer);
                        cob.loadConstant(var.asType() != null ? 1 : 0);
                        cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                        cob.astore(4);
                        cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        emitInstructions(cob, thisClass, var.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                        cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        if (var.slotIndex() >= 0) {
                            cob.loadConstant(var.slotIndex());
                        }
                        cob.loadConstant(var.name());
                        cob.aload(4);
                        if (var.asType() != null) {
                            cob.loadConstant(var.asType().toString());
                        } else {
                            cob.aconst_null();
                        }
                        if (var.slotIndex() >= 0) {
                            cob.invokestatic(cdHelper, "bindCapturedVariable",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindCapturedVariable",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_String));
                        }
                        cob.aload(oldSer);
                        cob.astore(4);
                    }
                }
                if (var.baseUri() != null) {
                    cob.loadConstant(var.baseUri());
                    cob.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (var.backwardsCompatible()) {
                    cob.invokestatic(cdHelper, "clearInstructionBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof ParamInstruction param) {
                if (param.tunnel()) {
                    if (param.required()) {
                        cob.loadConstant(param.name());
                        cob.invokestatic(cdHelper, "checkRequiredTunnelParam",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(param.name());
                        cob.aconst_null();
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                        }
                    } else
                    if (param.select() != null || param.selectAst() != null) {
                        Label tunnelBound = cob.newLabel();
                        Label doneTunnel = cob.newLabel();
                        cob.loadConstant(param.name());
                        cob.invokestatic(cdHelper, "isTunnelParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
                        cob.ifne(tunnelBound);

                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(param.name());
                        XPathNode paramSelectAst = BytecodeCompiler.resolveAst(param.selectAst(), param.select(), stylesheet);
                        XPathBytecodeCompiler.emitXPathEvaluation(cob, paramSelectAst, constantPool, 1, 2, 3);
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                        }
                        cob.goto_(doneTunnel);

                        cob.labelBinding(tunnelBound);
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(param.name());
                        cob.aconst_null();
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                        }
                        cob.labelBinding(doneTunnel);
                    } else if (param.body() == null || param.body().isEmpty()) {
                        if (param.asType() != null) {
                            cob.aload(2); // store
                            cob.iload(3); // contextNode
                            cob.loadConstant(param.name());
                            cob.aconst_null();
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.loadConstant(param.name());
                            cob.loadConstant("");
                            cob.invokestatic(cdHelper, "bindTunnelParamLiteral",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    } else {
                        boolean allText = param.asType() == null && param.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
                        if (allText) {
                            StringBuilder sb = new StringBuilder();
                            boolean allPureText = param.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                            for (XsltInstruction child : param.body()) {
                                if (allPureText) {
                                    if (child instanceof LiteralText lt) sb.append(lt.text());
                                    else if (child instanceof TextInstruction ti) sb.append(ti.text());
                                } else {
                                    StaticContentSerializer.serializeStaticContent(child, sb);
                                }
                            }
                            cob.loadConstant(param.name());
                            cob.loadConstant(sb.toString());
                            cob.invokestatic(cdHelper, "bindTunnelParamLiteral",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            Label tunnelBound = cob.newLabel();
                            Label doneTunnel = cob.newLabel();
                            cob.loadConstant(param.name());
                            cob.invokestatic(cdHelper, "isTunnelParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
                            cob.ifne(tunnelBound);

                            int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                            cob.aload(4);
                            cob.astore(oldSer);
                            cob.loadConstant(param.asType() != null ? 1 : 0);
                            cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                            cob.astore(4);
                            emitInstructions(cob, thisClass, param.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                            cob.loadConstant(param.name());
                            cob.aload(4);
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                            } else {
                                cob.aconst_null();
                            }
                            cob.invokestatic(cdHelper, "bindCapturedTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_String));
                            cob.aload(oldSer);
                            cob.astore(4);
                            cob.goto_(doneTunnel);

                            cob.labelBinding(tunnelBound);
                            cob.aload(2); // store
                            cob.iload(3); // contextNode
                            cob.loadConstant(param.name());
                            cob.aconst_null();
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                                cob.invokestatic(cdHelper, "bindTunnelParam",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "bindTunnelParam",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                            }
                            cob.labelBinding(doneTunnel);
                        }
                    }
                } else {
                    if (param.required()) {
                        cob.loadConstant(param.name());
                        cob.invokestatic(cdHelper, "checkRequiredParam",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        if (param.slotIndex() >= 0) {
                            emitBindParamCall(cob, cdHelper, cdNodeStore, cdXPathNode, constantPool, param, null);
                        }
                    } else
                    if (param.select() != null || param.selectAst() != null) {
                        Label paramBound = cob.newLabel();
                        Label doneParam = cob.newLabel();
                        cob.loadConstant(param.name());
                        cob.invokestatic(cdHelper, "isParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
                        cob.ifne(paramBound);

                        XPathNode paramSelectAst = BytecodeCompiler.resolveAst(param.selectAst(), param.select(), stylesheet);
                        emitBindParamCall(cob, cdHelper, cdNodeStore, cdXPathNode, constantPool, param, paramSelectAst);
                        cob.goto_(doneParam);

                        cob.labelBinding(paramBound);
                        emitBindParamCall(cob, cdHelper, cdNodeStore, cdXPathNode, constantPool, param, null);
                        cob.labelBinding(doneParam);
                    } else {
                        boolean allText = (param.body() == null || param.body().isEmpty()) || (param.asType() == null && param.body().stream().allMatch(BytecodeCompiler::isTrulyStatic));
                        if (allText) {
                            StringBuilder sb = new StringBuilder();
                            if (param.body() != null) {
                                boolean allPureText = param.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                                for (XsltInstruction child : param.body()) {
                                    if (allPureText) {
                                        if (child instanceof LiteralText lt) sb.append(lt.text());
                                        else if (child instanceof TextInstruction ti) sb.append(ti.text());
                                    } else {
                                        StaticContentSerializer.serializeStaticContent(child, sb);
                                    }
                                }
                            }
                            if (param.slotIndex() >= 0) {
                                cob.loadConstant(param.slotIndex());
                            }
                            cob.loadConstant(param.name());
                            cob.loadConstant(sb.toString());
                            if (param.slotIndex() >= 0) {
                                if (param.asType() != null) {
                                    cob.loadConstant(param.asType().toString());
                                    cob.invokestatic(cdHelper, "bindParamLiteral",
                                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                                } else {
                                    cob.invokestatic(cdHelper, "bindParamLiteral",
                                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                                }
                            } else {
                                if (param.asType() != null) {
                                    cob.loadConstant(param.asType().toString());
                                    cob.invokestatic(cdHelper, "bindParamLiteral",
                                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                                } else {
                                    cob.invokestatic(cdHelper, "bindParamLiteral",
                                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                                }
                            }
                        } else {
                            Label paramBound = cob.newLabel();
                            Label doneParam = cob.newLabel();
                            cob.loadConstant(param.name());
                            cob.invokestatic(cdHelper, "isParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
                            cob.ifne(paramBound);

                            int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                            cob.aload(4);
                            cob.astore(oldSer);
                            cob.loadConstant(param.asType() != null ? 1 : 0);
                            cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                            cob.astore(4);
                            emitInstructions(cob, thisClass, param.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                            emitBindCapturedParamCall(cob, cdHelper, cdXmlSerializer, param, true);
                            cob.aload(oldSer);
                            cob.astore(4);
                            cob.goto_(doneParam);

                            cob.labelBinding(paramBound);
                            emitBindCapturedParamCall(cob, cdHelper, cdXmlSerializer, param, false);
                            cob.labelBinding(doneParam);
                        }
                    }
                }

            } else if (inst instanceof CallTemplateInstruction call) {
                String targetMethod = namedTemplateMethodMap.get(call.name());
                if (targetMethod != null) {
                    List<WithParamInstruction> nonTunnel = call.withParams() != null
                            ? call.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                            : List.of();
                    List<WithParamInstruction> tunnel = call.withParams() != null
                            ? call.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                            : List.of();

                    if (!nonTunnel.isEmpty()) {
                        cob.invokestatic(cdHelper, "pushPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                        for (WithParamInstruction wp : nonTunnel) {
                            WithParamCompiler.emitPassParam(cob, wp, withParamCtx);
                        }
                    }

                    if (!tunnel.isEmpty()) {
                        cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                        for (WithParamInstruction wp : tunnel) {
                            WithParamCompiler.emitPassTunnelParam(cob, wp, withParamCtx);
                        }
                    }

                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, targetMethod, templateType);

                    if (!tunnel.isEmpty()) {
                        cob.invokestatic(cdHelper, "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    if (!nonTunnel.isEmpty()) {
                        cob.invokestatic(cdHelper, "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                }

            } else if (inst instanceof DocumentInstruction docInst) {
                int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aload(4); // serializer
                cob.astore(oldSer);
                cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer));
                cob.astore(4);
                emitInstructions(cob, thisClass, docInst.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(4); // captureSerializer
                cob.aload(oldSer); // real serializer
                cob.invokestatic(cdHelper, "emitCapturedDocument", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdXmlSerializer));
                cob.aload(oldSer);
                cob.astore(4);
            } else if (inst instanceof MapInstruction mapInst) {
                MapInstructionCompiler.compileMapInstruction(cob, mapInst, new MapInstructionCompiler.MapContext(
                        thisClass, templateType, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                        cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                        analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                        defaultMode, currentMergeIndexMap, chunkManager
                ));
            } else if (inst instanceof MapEntryInstruction mapEntry) {
                MapInstructionCompiler.compileMapEntryInstruction(cob, mapEntry, new MapInstructionCompiler.MapContext(
                        thisClass, templateType, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                        cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                        analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                        defaultMode, currentMergeIndexMap, chunkManager
                ));
            } else if (inst instanceof SequenceInstruction seq) {
                if (seq.select() != null || seq.selectAst() != null) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    XPathBytecodeCompiler.emitXPathEvaluation(cob, BytecodeCompiler.resolveAst(seq.selectAst(), seq.select(), stylesheet), constantPool, 1, 2, 3);
                    cob.aload(4); // serializer
                    cob.invokestatic(cdCopyRuntime, "sequence",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                }
                if (seq.children() != null && !seq.children().isEmpty()) {
                    emitInstructions(cob, thisClass, seq.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                }

            } else if (inst instanceof LiteralResultElement elem) {
                if (elem.backwardsCompatible() != null) {
                    cob.loadConstant(elem.backwardsCompatible() ? 1 : 0);
                    cob.invokestatic(cdHelper, "pushBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                }
                if (elem.baseUri() != null) {
                    cob.loadConstant(elem.baseUri());
                    cob.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                cob.aload(4);
                cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                cob.loadConstant(elem.localName());
                cob.loadConstant(elem.uri() != null ? elem.uri() : "");
                cob.invokevirtual(cdXmlSerializer, "startElement",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                if (elem.uri() != null && !elem.uri().isEmpty()) {
                    if (elem.inScopeNamespaces() == null) {
                        cob.aload(4);
                        cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                        cob.loadConstant(elem.uri());
                        cob.invokevirtual(cdXmlSerializer, "namespace",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    }
                }
                if (elem.inScopeNamespaces() != null) {
                    for (Map.Entry<String, String> nsEntry : elem.inScopeNamespaces().entrySet()) {
                        String p = nsEntry.getKey();
                        String u = nsEntry.getValue();
                        if (!"xml".equals(p) && !"xmlns".equals(p)) {
                            cob.aload(4);
                            cob.loadConstant(p != null ? p : "");
                            cob.loadConstant(u != null ? u : "");
                            cob.invokevirtual(cdXmlSerializer, "namespace",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    }
                }

                if (elem.useAttributeSets() != null && !elem.useAttributeSets().isEmpty()) {
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    BytecodeCompiler.emitStringArray(cob, elem.useAttributeSets());
                    cob.aload(4); // serializer
                    cob.invokestatic(cdHelper, "applyAttributeSets",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), cdXmlSerializer));
                }

                for (var attr : elem.attributes().entrySet()) {
                    AttributeValueTemplate avt = attr.getValue();
                    if (avt == null || !avt.hasExpressions()) {
                        cob.aload(4);
                        cob.loadConstant(attr.getKey());
                        AvtBytecodeCompiler.emitAvtEvaluation(cob, avt, null, constantPool, 1, 2, 3);
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    } else {
                        int valSlot = cob.allocateLocal(TypeKind.REFERENCE);
                        AvtBytecodeCompiler.emitAvtEvaluation(cob, avt, null, constantPool, 1, 2, 3);
                        cob.astore(valSlot);
                        cob.aload(4); // serializer
                        cob.loadConstant(attr.getKey());
                        cob.aload(valSlot);
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    }
                }

                if (elem.defaultCollation() != null) {
                    cob.loadConstant(elem.defaultCollation());
                    cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                emitInstructions(cob, thisClass, elem.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                if (elem.defaultCollation() != null) {
                    cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

                cob.aload(4);
                cob.loadConstant(elem.prefix() != null ? elem.prefix() : "");
                cob.loadConstant(elem.localName());
                cob.invokevirtual(cdXmlSerializer, "endElement",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                if (elem.baseUri() != null) {
                    cob.loadConstant(elem.baseUri());
                    cob.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (elem.backwardsCompatible() != null) {
                    cob.invokestatic(cdHelper, "popBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof LiteralText text) {
                TextNodeCompiler.compileLiteralText(cob, text);

            } else if (inst instanceof TextInstruction textInst) {
                TextNodeCompiler.compileTextInstruction(cob, textInst, constantPool, cdHelper, cdNodeStore, cdXmlSerializer, cdAvt, cdCharSequence);

            } else if (inst instanceof NamespaceInstruction nsInst) {
                InstructionAvtCompiler.emitNamespace(cob, nsInst, avtCtx);

            } else if (inst instanceof ResultDocumentInstruction rd) {
                InstructionAvtCompiler.emitResultDocument(cob, rd, avtCtx, cdDocumentRuntime);

            } else if (inst instanceof AttributeInstruction attr) {
                InstructionAvtCompiler.emitAttribute(cob, attr, avtCtx);

            } else if (inst instanceof ElementInstruction dynElem) {
                InstructionAvtCompiler.emitElement(cob, dynElem, avtCtx);

            } else if (inst instanceof CopyInstruction copyInst) {
                var skipCopyChildrenLabel = cob.newLabel();
                int savedStoreSlot = -1;
                int savedNodeSlot = -1;
                if (copyInst.select() != null || copyInst.selectAst() != null) {
                    ClassDesc cdCopyContext = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime$CopyContext");
                    savedStoreSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    savedNodeSlot = cob.allocateLocal(TypeKind.INT);
                    int copyContextSlot = cob.allocateLocal(TypeKind.REFERENCE);

                    cob.aload(2);
                    cob.astore(savedStoreSlot);
                    cob.iload(3);
                    cob.istore(savedNodeSlot);

                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    XPathNode copySelectAst = BytecodeCompiler.resolveAst(copyInst.selectAst(), copyInst.select(), stylesheet);
                    XPathBytecodeCompiler.emitXPathEvaluation(cob, copySelectAst, constantPool, 1, 2, 3);
                    cob.loadConstant(copyInst.copyNamespaces() ? 1 : 0);
                    cob.aload(4); // serializer
                    cob.invokestatic(cdCopyRuntime, "copyStartSelect",
                            MethodTypeDesc.of(cdCopyContext, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_boolean, cdXmlSerializer));
                    cob.dup();
                    cob.astore(copyContextSlot);
                    cob.ifnull(skipCopyChildrenLabel);

                    cob.aload(copyContextSlot);
                    cob.invokevirtual(cdCopyContext, "store", MethodTypeDesc.of(cdNodeStore));
                    cob.astore(2);
                    cob.aload(copyContextSlot);
                    cob.invokevirtual(cdCopyContext, "contextNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                    cob.istore(3);
                } else {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aconst_null();
                    cob.loadConstant(copyInst.copyNamespaces() ? 1 : 0);
                    cob.aload(4); // serializer
                    cob.invokestatic(cdCopyRuntime, "copyStart",
                            MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_boolean, cdXmlSerializer));
                    cob.ifeq(skipCopyChildrenLabel);
                }

                if (copyInst.useAttributeSets() != null && !copyInst.useAttributeSets().isEmpty()) {
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    BytecodeCompiler.emitStringArray(cob, copyInst.useAttributeSets());
                    cob.aload(4); // serializer
                    cob.invokestatic(cdHelper, "applyAttributeSets",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), cdXmlSerializer));
                }

                emitInstructions(cob, thisClass, copyInst.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);

                if (copyInst.select() != null || copyInst.selectAst() != null) {
                    cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(4); // serializer
                cob.invokestatic(cdCopyRuntime, "copyEnd",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer));

                if (savedStoreSlot >= 0) {
                    cob.aload(savedStoreSlot);
                    cob.astore(2);
                    cob.iload(savedNodeSlot);
                    cob.istore(3);
                }

                cob.labelBinding(skipCopyChildrenLabel);

            } else if (inst instanceof CopyOfInstruction copyOfInst) {
                cob.aload(2); // store
                cob.iload(3); // contextNode
                XPathNode copyOfSelectAst = BytecodeCompiler.resolveAst(copyOfInst.selectAst(), copyOfInst.select(), stylesheet);
                XPathBytecodeCompiler.emitXPathEvaluation(cob, copyOfSelectAst, constantPool, 1, 2, 3);
                cob.loadConstant(copyOfInst.copyNamespaces() ? 1 : 0);
                cob.loadConstant(copyOfInst.copyAccumulators() ? 1 : 0);
                cob.aload(4); // serializer
                cob.invokestatic(cdCopyRuntime, "copyOf",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, cdXmlSerializer));

            } else if (inst instanceof ValueOfInstruction val) {
                if (val.backwardsCompatible() != null) {
                    cob.loadConstant(val.backwardsCompatible() ? 1 : 0);
                    cob.invokestatic(cdHelper, "pushBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                }
                if (val.baseUri() != null) {
                    cob.loadConstant(val.baseUri());
                    cob.invokestatic(cdHelper, "pushBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (val.body() != null && !val.body().isEmpty()) {
                    int savedSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    int recorderSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    // Save real serializer to savedSlot
                    cob.aload(4);
                    cob.astore(savedSlot);

                    // Create RecordingXmlSerializer in slot 4 and recorderSlot
                    ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                    cob.new_(cdRecorder);
                    cob.dup();
                    cob.iconst_1();
                    cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                    cob.dup();
                    cob.astore(recorderSlot);
                    cob.astore(4);

                    cob.invokestatic(cdHelper, "pushValueOfCaptureFrame", MethodTypeDesc.of(ConstantDescs.CD_void));
                    // Emit val.body() into slot 4 (recorder)
                    emitInstructions(cob, thisClass, val.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);

                    // Restore real serializer
                    cob.aload(savedSlot);
                    cob.astore(4);

                    int sepSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    AvtBytecodeCompiler.emitAvtEvaluation(cob, val.separatorTemplate(), val.separator() != null ? val.separator() : (val.select() != null ? " " : ""), constantPool, 1, 2, 3);
                    cob.astore(sepSlot);
                    cob.aload(sepSlot);
                    cob.aload(recorderSlot);
                    cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                    cob.invokestatic(cdHelper, "popValueOfCapture", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    int textSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    cob.astore(textSlot);

                    cob.aload(4);
                    cob.aload(textSlot);
                    if (val.disableOutputEscaping()) {
                        cob.iconst_1();
                    } else {
                        cob.iconst_0();
                    }
                    cob.invokestatic(cdHelper, "emitText", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdCharSequence, ConstantDescs.CD_boolean));
                } else {
                    XPathNode selectAst = BytecodeCompiler.resolveAst(val.selectAst(), val.select() != null ? val.select() : ".", stylesheet);
                    boolean hasDynSep = val.separatorTemplate() != null ? val.separatorTemplate().hasExpressions() : (val.separator() != null && (val.separator().contains("{") || val.separator().contains("}")));
                    String staticSep = val.separatorTemplate() != null ? val.separatorTemplate().evaluateStatic() : val.separator();
                    if (selectAst instanceof LiteralExpr lit && !val.disableOutputEscaping() && !hasDynSep && (staticSep == null || staticSep.equals(" ")) && val.defaultCollation() == null) {
                        String strVal = lit.value().stringValue();
                        cob.aload(4); // serializer
                        cob.loadConstant(strVal);
                        cob.iconst_0();
                        cob.invokevirtual(cdXmlSerializer, "characters",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                    } else {
                        if (val.defaultCollation() != null) {
                            cob.loadConstant(val.defaultCollation());
                            cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                        }
                        int sepSlot = cob.allocateLocal(TypeKind.REFERENCE);
                        AvtBytecodeCompiler.emitNullableAvtEvaluation(cob, val.separatorTemplate(), val.separator(), constantPool, 1, 2, 3);
                        cob.astore(sepSlot);
                        int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
                        XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, constantPool, 1, 2, 3);
                        cob.astore(seqSlot);

                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.aload(seqSlot);
                        if (val.disableOutputEscaping()) cob.iconst_1(); else cob.iconst_0();
                        cob.aload(sepSlot);
                        cob.aload(4); // serializer
                        cob.invokestatic(cdHelper, "valueOfResolved",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdSequence, ConstantDescs.CD_boolean, ConstantDescs.CD_String, cdXmlSerializer));
                        if (val.defaultCollation() != null) {
                            cob.invokestatic(cdHelper, "popDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void));
                        }
                    }
                }
                if (val.baseUri() != null) {
                    cob.loadConstant(val.baseUri());
                    cob.invokestatic(cdHelper, "popBaseUri", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                if (val.backwardsCompatible() != null) {
                    cob.invokestatic(cdHelper, "popBackwardsCompatible", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof EvaluateInstruction evalInst) {
                TransformRuntime.DynamicEvaluator evaluator = (store, contextNode, serializer) ->
                        de.lyca.dagny.compiler.xslt.eval.AstDynamicEvaluator.evaluateDynamic(store, contextNode, evalInst, serializer);
                int idx = constantPool.registerObject(evaluator);
                cob.aload(2); // store
                cob.iload(3); // contextNode
                BytecodeCompiler.emitLoadConstant(cob, idx, cdDynamicEvaluator);
                cob.aload(4); // serializer
                cob.invokestatic(cdHelper, "evaluateDynamic",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdDynamicEvaluator, cdXmlSerializer));

            } else if (inst instanceof ApplyImportsInstruction applyImports) {
                List<WithParamInstruction> nonTunnel = applyImports.withParams() != null
                        ? applyImports.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                        : List.of();
                List<WithParamInstruction> tunnel = applyImports.withParams() != null
                        ? applyImports.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                        : List.of();

                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : nonTunnel) {
                        WithParamCompiler.emitPassParam(cob, wp, withParamCtx);
                    }
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        WithParamCompiler.emitPassTunnelParam(cob, wp, withParamCtx);
                    }
                }

                cob.aload(1); // controller
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "validateApplyImportsContext",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int));

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "applyImports", applyTemplatesType);

                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof NextMatchInstruction nextMatch) {
                List<WithParamInstruction> nonTunnel = nextMatch.withParams() != null
                        ? nextMatch.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                        : List.of();
                List<WithParamInstruction> tunnel = nextMatch.withParams() != null
                        ? nextMatch.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                        : List.of();

                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : nonTunnel) {
                        WithParamCompiler.emitPassParam(cob, wp, withParamCtx);
                    }
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        WithParamCompiler.emitPassTunnelParam(cob, wp, withParamCtx);
                    }
                }

                cob.aload(1); // controller
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "validateNextMatchContext",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int));

                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "nextMatch", applyTemplatesType);

                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof ApplyTemplatesInstruction apply) {
                List<WithParamInstruction> nonTunnel = apply.withParams() != null
                        ? apply.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                        : List.of();
                List<WithParamInstruction> tunnel = apply.withParams() != null
                        ? apply.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                        : List.of();

                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : nonTunnel) {
                        WithParamCompiler.emitPassParam(cob, wp, withParamCtx);
                    }
                }

                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        WithParamCompiler.emitPassTunnelParam(cob, wp, withParamCtx);
                    }
                }

                if (apply.sorts() != null && !apply.sorts().isEmpty()) {
                    XPathNode applySelectAst = BytecodeCompiler.resolveAst(apply.selectAst(), apply.select(), stylesheet);
                    int selectSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    emitSelectWithStreamingCheck(cob, applySelectAst, constantPool, cdController, cdNodeStore, cdXPathNode, true);
                    cob.astore(selectSlot);

                    int ordersSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    AvtBytecodeCompiler.emitAvtArray(cob, apply.sorts(), SortInstruction::orderTemplate, SortInstruction::order, "", false, constantPool, 1, 2, 3);
                    cob.astore(ordersSlot);
                    int dataTypesSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    AvtBytecodeCompiler.emitAvtArray(cob, apply.sorts(), SortInstruction::dataTypeTemplate, SortInstruction::dataType, null, true, constantPool, 1, 2, 3);
                    cob.astore(dataTypesSlot);
                    int langsSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    AvtBytecodeCompiler.emitAvtArray(cob, apply.sorts(), SortInstruction::langTemplate, SortInstruction::lang, "", false, constantPool, 1, 2, 3);
                    cob.astore(langsSlot);
                    int caseOrdersSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    AvtBytecodeCompiler.emitAvtArray(cob, apply.sorts(), SortInstruction::caseOrderTemplate, SortInstruction::caseOrder, "", false, constantPool, 1, 2, 3);
                    cob.astore(caseOrdersSlot);
                    int collationsSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    AvtBytecodeCompiler.emitAvtArray(cob, apply.sorts(), SortInstruction::collationTemplate, SortInstruction::collation, "", false, constantPool, 1, 2, 3);
                    cob.astore(collationsSlot);

                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(selectSlot);
                    BytecodeCompiler.emitSortSelectArray(cob, constantPool, apply.sorts(), stylesheet, cdXPathNode);
                    cob.aload(ordersSlot);
                    cob.aload(dataTypesSlot);
                    cob.aload(langsSlot);
                    cob.aload(caseOrdersSlot);
                    cob.aload(collationsSlot);
                    if (apply.defaultCollation() != null) cob.ldc(apply.defaultCollation()); else cob.aconst_null();

                    if ("#current".equals(apply.mode())) {
                        cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                    } else if ("#unnamed".equals(apply.mode())) {
                        cob.loadConstant("#default");
                    } else if (apply.mode() != null) {
                        cob.loadConstant(apply.mode());
                    } else {
                        cob.loadConstant(defaultMode);
                    }

                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "applyTemplatesWithSelectAndSort", applyTemplatesSelectAndSortType);
                } else {
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    XPathNode applySelectAst = BytecodeCompiler.resolveAst(apply.selectAst(), apply.select(), stylesheet);
                    emitSelectWithStreamingCheck(cob, applySelectAst, constantPool, cdController, cdNodeStore, cdXPathNode, true);

                    if ("#current".equals(apply.mode())) {
                        cob.invokestatic(cdHelper, "getCurrentMode", MethodTypeDesc.of(ConstantDescs.CD_String));
                    } else if ("#unnamed".equals(apply.mode())) {
                        cob.loadConstant("#default");
                    } else if (apply.mode() != null) {
                        cob.loadConstant(apply.mode());
                    } else {
                        cob.loadConstant(defaultMode);
                    }

                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "applyTemplatesWithSelect", applyTemplatesSelectType);
                }

                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }
                if (!nonTunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "popPendingParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                }

            } else if (inst instanceof ForEachInstruction fe) {
                int feIdx = forEachIndexMap.get(fe);
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                XPathNode feSelectAst = BytecodeCompiler.resolveAst(fe.selectAst(), fe.select(), stylesheet);
                emitSelectWithStreamingCheck(cob, feSelectAst, constantPool, cdController, cdNodeStore, cdXPathNode, BytecodeCompiler.isStreamableExpr(feSelectAst));
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "forEach_" + feIdx, forEachType);

            } else if (inst instanceof ForEachGroupInstruction feg) {
                int fegIdx = forEachGroupIndexMap.get(feg);
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                XPathNode fegSelectAst = BytecodeCompiler.resolveAst(feg.selectAst(), feg.select(), stylesheet);
                XPathBytecodeCompiler.emitXPathEvaluation(cob, fegSelectAst, constantPool, 1, 2, 3);
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "forEachGroup_" + fegIdx, forEachType);

            } else if (inst instanceof IfInstruction ifInst) {
                XPathNode testAst = BytecodeCompiler.resolveAst(ifInst.testAst(), ifInst.test(), stylesheet);
                if (testAst instanceof LiteralExpr lit) {
                    if (XdmCoercion.effectiveBooleanValue(lit.value())) {
                        emitInstructions(cob, thisClass, ifInst.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                    }
                    continue;
                }
                Label endIf = cob.newLabel();
                XPathBytecodeCompiler.emitXPathBoolean(cob, testAst, constantPool, 1, 2, 3);
                cob.ifeq(endIf);

                emitInstructions(cob, thisClass, ifInst.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);

                cob.labelBinding(endIf);

            } else if (inst instanceof ChooseInstruction chooseInst) {
                ChooseInstructionCompiler.compileChoose(cob, chooseInst, new ChooseInstructionCompiler.ChooseContext(
                        thisClass, templateType, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                        cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                        analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                        defaultMode, currentMergeIndexMap, chunkManager
                ));

            } else if (inst instanceof CommentInstruction commentInst) {
                if (commentInst.select() != null || commentInst.selectAst() != null) {
                    cob.aload(4); // serializer
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant("");
                    XPathNode commentSelectAst = BytecodeCompiler.resolveAst(commentInst.selectAst(), commentInst.select(), stylesheet);
                    XPathBytecodeCompiler.emitXPathEvaluation(cob, commentSelectAst, constantPool, 1, 2, 3);
                    cob.invokestatic(cdHelper, "comment",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                } else if (commentInst.children() != null && !commentInst.children().isEmpty()) {
                    boolean allStatic = commentInst.children().stream().allMatch(BytecodeCompiler::isTrulyStatic);
                    if (allStatic) {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction c : commentInst.children()) {
                            if (c instanceof LiteralText lt) sb.append(lt.text());
                            else if (c instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        cob.aload(4); // serializer
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(sb.toString());
                        cob.aconst_null();
                        cob.invokestatic(cdHelper, "comment",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                    } else {
                        int savedSlot = cob.allocateLocal(TypeKind.REFERENCE);
                        int recorderSlot = cob.allocateLocal(TypeKind.REFERENCE);
                        cob.aload(4);
                        cob.astore(savedSlot);

                        ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                        cob.new_(cdRecorder);
                        cob.dup();
                        cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.dup();
                        cob.astore(recorderSlot);
                        cob.astore(4);

                        emitInstructions(cob, thisClass, commentInst.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);

                        cob.aload(savedSlot);
                        cob.astore(4);

                        cob.aload(4);
                        cob.aload(2);
                        cob.iload(3);
                        cob.aload(recorderSlot);
                        cob.loadConstant(" ");
                        cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                        cob.aconst_null();
                        cob.invokestatic(cdHelper, "comment",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                    }
                } else {
                    cob.aload(4);
                    cob.aload(2);
                    cob.iload(3);
                    cob.loadConstant("");
                    cob.aconst_null();
                    cob.invokestatic(cdHelper, "comment",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                }

            } else if (inst instanceof ProcessingInstructionInstruction piInst) {
                InstructionAvtCompiler.emitProcessingInstruction(cob, piInst, avtCtx);

            } else if (inst instanceof WherePopulatedInstruction wp) {
                int savedSlot = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aload(4);
                cob.astore(savedSlot);

                ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");

                for (XsltInstruction child : wp.children()) {
                    cob.new_(cdRecorder);
                    cob.dup();
                    cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.astore(4);

                    emitInstructions(cob, thisClass, List.of(child), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);

                    Label skipLabel = cob.newLabel();
                    cob.aload(4);
                    cob.invokevirtual(cdRecorder, "isPopulated", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                    cob.ifeq(skipLabel);

                    cob.aload(4);
                    cob.aload(savedSlot);
                    cob.invokevirtual(cdRecorder, "replay", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer));

                    cob.labelBinding(skipLabel);
                }

                cob.aload(savedSlot);
                cob.astore(4);

            } else if (inst instanceof NumberInstruction num) {
                InstructionAvtCompiler.emitNumber(cob, num, avtCtx, cdFormatRuntime);
            } else if (inst instanceof AssertInstruction assertInst) {
                String staticVal = "";
                String selectVal = assertInst.select();
                XPathNode selectAst = assertInst.selectAst();
                if (assertInst.children() != null) {
                    for (XsltInstruction c : assertInst.children()) {
                        if (c instanceof ValueOfInstruction voi) {
                            selectVal = voi.select();
                            selectAst = voi.selectAst();
                            break;
                        } else if (c instanceof LiteralText lt) {
                            staticVal += lt.text();
                        } else if (c instanceof TextInstruction ti) {
                            staticVal += ti.text();
                        }
                    }
                }
                Label endAssert = cob.newLabel();
                cob.invokestatic(cdHelper, "areAssertionsEnabled", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                cob.ifeq(endAssert);

                XPathNode testAst = BytecodeCompiler.resolveAst(assertInst.testAst(), assertInst.test(), stylesheet);
                XPathBytecodeCompiler.emitXPathBoolean(cob, testAst, constantPool, 1, 2, 3);
                cob.ifne(endAssert);

                int msgSlot = cob.allocateLocal(TypeKind.REFERENCE);
                XPathNode resolvedSelect = BytecodeCompiler.resolveAst(selectAst, selectVal, stylesheet);
                if (resolvedSelect != null) {
                    cob.trying(tryBlock -> {
                        XPathBytecodeCompiler.emitXPathEvaluation(tryBlock, resolvedSelect, constantPool, 1, 2, 3);
                        tryBlock.invokestatic(cdHelper, "formatSequence",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdSequence));
                        tryBlock.astore(msgSlot);
                    }, catches -> catches.catching(ClassDesc.of("java.lang.Exception"), catchBlock -> {
                        catchBlock.pop();
                        catchBlock.loadConstant("Assertion failed");
                        catchBlock.astore(msgSlot);
                    }));
                } else if (!staticVal.isBlank()) {
                    cob.loadConstant(staticVal);
                    cob.astore(msgSlot);
                } else {
                    cob.loadConstant("Assertion failed");
                    cob.astore(msgSlot);
                }
                int errCodeSlot = cob.allocateLocal(TypeKind.REFERENCE);
                AvtBytecodeCompiler.emitNullableAvtEvaluation(cob, assertInst.errorCodeTemplate(), assertInst.errorCodeAvt(), constantPool, 1, 2, 3);
                cob.astore(errCodeSlot);
                cob.iconst_0(); // testResult = false
                cob.aload(msgSlot);
                cob.aload(errCodeSlot);
                cob.invokestatic(cdHelper, "executeAssert", MethodTypeDesc.of(
                        ConstantDescs.CD_void,
                        ConstantDescs.CD_boolean,
                        ConstantDescs.CD_String,
                        ConstantDescs.CD_String
                ));
                cob.labelBinding(endAssert);

            } else if (inst instanceof ConditionalSequenceInstruction condSeq) {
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

                // Save real serializer to savedSlot
                cob.aload(4);
                cob.astore(savedSlot);

                ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                for (int i = 0; i < numChunks; i++) {
                    cob.new_(cdRecorder);
                    cob.dup();
                    cob.aload(savedSlot);
                    cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer));
                    cob.dup();
                    cob.astore(chunkSlots[i]);
                    cob.astore(4);

                    emitInstructions(cob, thisClass, regularChunks.get(i), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                }

                Label emptyLabel = cob.newLabel();
                Label hasContentLabel = cob.newLabel();
                Label endLabel = cob.newLabel();

                if (numChunks == 0) {
                    cob.goto_(emptyLabel);
                } else {
                    for (int i = 0; i < numChunks; i++) {
                        cob.aload(chunkSlots[i]);
                        cob.invokevirtual(cdRecorder, "hasContent", MethodTypeDesc.of(ConstantDescs.CD_boolean));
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
                            emitInstructions(cob, thisClass, List.of(new SequenceInstruction(onne.select(), onne.selectAst(), List.of())), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                        } else {
                            emitInstructions(cob, thisClass, onne.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                        }
                    } else {
                        if (!inChunk) {
                            int cSlot = chunkSlots[chunkIndex++];
                            cob.aload(cSlot); // recorder
                            cob.aload(savedSlot); // real serializer
                            cob.invokevirtual(cdRecorder, "replay", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer));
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
                emitInstructions(cob, thisClass, execList, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);

                cob.labelBinding(endLabel);
                cob.aload(savedSlot);
                cob.astore(4);

            } else if (inst instanceof MessageInstruction msg) {
                InstructionAvtCompiler.emitMessage(cob, msg, avtCtx);

            } else if (inst instanceof AnalyzeStringInstruction asi) {
                int asiIdx = analyzeStringIndexMap.get(asi);
                XPathNode asiSelectAst = BytecodeCompiler.resolveAst(asi.selectAst(), asi.select(), stylesheet);
                int selectSlot = cob.allocateLocal(TypeKind.REFERENCE);
                XPathBytecodeCompiler.emitXPathEvaluation(cob, asiSelectAst, constantPool, 1, 2, 3);
                cob.astore(selectSlot);
                int regexSlot = cob.allocateLocal(TypeKind.REFERENCE);
                AvtBytecodeCompiler.emitAvtEvaluation(cob, asi.regexTemplate(), asi.regexAvt(), constantPool, 1, 2, 3);
                cob.astore(regexSlot);
                int flagsSlot = cob.allocateLocal(TypeKind.REFERENCE);
                AvtBytecodeCompiler.emitAvtEvaluation(cob, asi.flagsTemplate(), asi.flagsAvt(), constantPool, 1, 2, 3);
                cob.astore(flagsSlot);
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(selectSlot);
                cob.aload(regexSlot);
                cob.aload(flagsSlot);
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "analyzeString_" + asiIdx, analyzeStringType);

            } else if (inst instanceof TryCatchInstruction tc) {
                int origSerializerSlot = cob.allocateLocal(TypeKind.REFERENCE);
                int trySelectSlot = cob.allocateLocal(TypeKind.REFERENCE);
                int throwableSlot = cob.allocateLocal(TypeKind.REFERENCE);
                int errorCodeSlot = cob.allocateLocal(TypeKind.REFERENCE);
                int catchSelectSlot = cob.allocateLocal(TypeKind.REFERENCE);

                boolean rollbackOutput = tc.rollbackOutput() == null
                        || (!"no".equalsIgnoreCase(tc.rollbackOutput())
                        && !"false".equalsIgnoreCase(tc.rollbackOutput())
                        && !"0".equals(tc.rollbackOutput()));

                // Save original serializer before try block so it is visible in exception handler frame
                cob.aload(4);
                cob.astore(origSerializerSlot);

                // enterTryScope(origSerializer, rollbackOutput) -> returns try serializer
                cob.aload(origSerializerSlot);
                cob.loadConstant(rollbackOutput ? 1 : 0);
                cob.invokestatic(cdHelper, "enterTryScope",
                        MethodTypeDesc.of(cdXmlSerializer, cdXmlSerializer, ConstantDescs.CD_boolean));
                cob.astore(4); // Replace slot 4 with try serializer

                cob.trying(tryBlock -> {
                    if (tc.select() != null || tc.selectAst() != null) {
                        tryBlock.aload(2); // store
                        tryBlock.iload(3); // contextNode
                        XPathNode tcSelectAst = BytecodeCompiler.resolveAst(tc.selectAst(), tc.select(), stylesheet);
                        XPathBytecodeCompiler.emitXPathEvaluation(tryBlock, tcSelectAst, constantPool, 1, 2, 3);
                        tryBlock.aload(4);
                        tryBlock.invokestatic(cdCopyRuntime, "sequence",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                    }

                    if (tc.tryBody() != null && !tc.tryBody().isEmpty()) {
                        emitInstructions(tryBlock, thisClass, tc.tryBody(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                    } else if (tc.select() == null && tc.selectAst() == null) {
                        tryBlock.nop();
                    }

                    // commitTryScope flushes buffered output (if rollbackOutput) and returns original serializer
                    tryBlock.invokestatic(cdHelper, "commitTryScope",
                            MethodTypeDesc.of(cdXmlSerializer));
                    tryBlock.astore(4); // restore original serializer in slot 4

                }, catches -> catches.catching(ClassDesc.of("java.lang.Throwable"), catchBlock -> {
                    // Throwable on stack
                    catchBlock.astore(throwableSlot);

                    // rollbackTryScope unwinds stacks, discards buffer & staged secondary docs, pushes catch scope, and returns original serializer
                    catchBlock.aload(throwableSlot).invokestatic(cdHelper, "rollbackTryScope",
                            MethodTypeDesc.of(cdXmlSerializer, ClassDesc.of("java.lang.Throwable"))).astore(4);

                    catchBlock.aload(throwableSlot);
                    catchBlock.invokestatic(cdHelper, "isCatchable",
                            MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("java.lang.Throwable")));
                    Label catchableLabel = catchBlock.newLabel();
                    catchBlock.ifne(catchableLabel);

                    catchBlock.aload(1);
                    catchBlock.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    catchBlock.aload(throwableSlot);
                    catchBlock.athrow();

                    catchBlock.labelBinding(catchableLabel);

                    // Bind error variables (:code, :description, etc.)
                    catchBlock.aload(throwableSlot).invokestatic(cdHelper, "bindErrorVariables",
                            MethodTypeDesc.of(ConstantDescs.CD_String, ClassDesc.of("java.lang.Throwable"))).astore(errorCodeSlot);

                    Label endCatchBlock = catchBlock.newLabel();

                    for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                        Label nextCatch = catchBlock.newLabel();
                        catchBlock.aload(errorCodeSlot);
                        catchBlock.loadConstant(cc.errors());
                        catchBlock.invokestatic(cdHelper, "matchesErrorCode",
                                MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        catchBlock.ifeq(nextCatch);

                        // Matched!
                        if (cc.select() != null || cc.selectAst() != null) {
                            catchBlock.aload(2); // store
                            catchBlock.iload(3); // contextNode
                            XPathNode ccSelectAst = BytecodeCompiler.resolveAst(cc.selectAst(), cc.select(), stylesheet);
                            XPathBytecodeCompiler.emitXPathEvaluation(catchBlock, ccSelectAst, constantPool, 1, 2, 3);
                            catchBlock.aload(4);
                            catchBlock.invokestatic(cdCopyRuntime, "sequence",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                        }

                        if (cc.body() != null && !cc.body().isEmpty()) {
                            emitInstructions(catchBlock, thisClass, cc.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                        }

                        catchBlock.aload(1);
                        catchBlock.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                        catchBlock.goto_(endCatchBlock);
                        catchBlock.labelBinding(nextCatch);
                    }

                    // If no catch clause matched, pop scope and rethrow
                    catchBlock.aload(1);
                    catchBlock.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    catchBlock.aload(throwableSlot);
                    catchBlock.athrow();

                    catchBlock.labelBinding(endCatchBlock);
                }));

            } else if (inst instanceof IterateInstruction iter) {
                int iterIdx = iterateIndexMap.get(iter);
                cob.aload(0).aload(1).aload(2).iload(3);
                XPathNode iterSelectAst = BytecodeCompiler.resolveAst(iter.selectAst(), iter.select(), stylesheet);
                emitSelectWithStreamingCheck(cob, iterSelectAst, constantPool, cdController, cdNodeStore, cdXPathNode, BytecodeCompiler.isStreamableExpr(iterSelectAst));
                cob.aload(4).invokevirtual(thisClass, "iterate_" + iterIdx, forEachType);

            } else if (inst instanceof NextIterationInstruction nextIter) {
                for (WithParamInstruction wp : nextIter.withParams()) {
                    if (wp.select() != null || wp.selectAst() != null) {
                        cob.aload(2).iload(3);
                        if (wp.slotIndex() >= 0) {
                            cob.loadConstant(wp.slotIndex());
                        }
                        cob.loadConstant(wp.name());
                        XPathNode wpSelectAst = BytecodeCompiler.resolveAst(wp.selectAst(), wp.select(), stylesheet);
                        XPathBytecodeCompiler.emitXPathEvaluation(cob, wpSelectAst, constantPool, 1, 2, 3);
                        if (wp.slotIndex() >= 0) {
                            if (wp.asType() != null) {
                                cob.loadConstant(wp.asType().toString()).invokestatic(cdHelper, "setNextIterateParam",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "setNextIterateParam",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                            }
                        } else {
                            if (wp.asType() != null) {
                                cob.loadConstant(wp.asType().toString()).invokestatic(cdHelper, "setNextIterateParam",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "setNextIterateParam",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                            }
                        }
                    } else {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : wp.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        if (wp.slotIndex() >= 0) {
                            cob.loadConstant(wp.slotIndex());
                        }
                        cob.loadConstant(wp.name());
                        if (wp.body().isEmpty() && wp.asType() != null) cob.aconst_null(); else cob.loadConstant(sb.toString());
                        if (wp.slotIndex() >= 0) {
                            if (wp.asType() != null) {
                                cob.loadConstant(wp.asType().toString()).invokestatic(cdHelper, "setNextIterateParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "setNextIterateParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        } else {
                            if (wp.asType() != null) {
                                cob.loadConstant(wp.asType().toString()).invokestatic(cdHelper, "setNextIterateParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "setNextIterateParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        }
                    }
                }

            } else if (inst instanceof BreakInstruction brk) {
                if (brk.select() != null || brk.selectAst() != null) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    XPathNode brkSelectAst = BytecodeCompiler.resolveAst(brk.selectAst(), brk.select(), stylesheet);
                    XPathBytecodeCompiler.emitXPathEvaluation(cob, brkSelectAst, constantPool, 1, 2, 3);
                    cob.aload(4); // serializer
                    cob.invokestatic(cdCopyRuntime, "sequence",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                }
                if (brk.body() != null && !brk.body().isEmpty()) {
                    emitInstructions(cob, thisClass, brk.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                }
                cob.invokestatic(cdHelper, "triggerIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.return_();

            } else if (inst instanceof ForkInstruction fork) {
                if (fork.children() != null && !fork.children().isEmpty()) {
                    List<XsltInstruction> children = fork.children();
                    for (int i = 0; i < children.size(); i++) {
                        if (i > 0) {
                            cob.invokestatic(cdHelper, "resetStreamCursorIfStreaming", MethodTypeDesc.of(ConstantDescs.CD_void));
                        }
                        emitInstructions(cob, thisClass, List.of(children.get(i)), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                    }
                }

            } else if (inst instanceof FallbackInstruction fb) {
                emitInstructions(cob, thisClass, fb.instructions(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);

            } else if (inst instanceof SourceDocumentInstruction sdi) {
                Integer sdiIdx = sourceDocumentIndexMap.get(sdi);
                if (sdiIdx != null) {
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.aload(4); // serializer
                    cob.invokevirtual(thisClass, "sourceDocument_" + sdiIdx, templateType);
                } else if (sdi.fallbacks() != null && !sdi.fallbacks().isEmpty()) {
                    emitInstructions(cob, thisClass, sdi.fallbacks(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
                }
            } else if (inst instanceof MergeInstruction mi) {
                int miIdx = currentMergeIndexMap.get(mi);
                TransformRuntime.MergePreparer preparer = (store, contextNode) -> MergePreparer.prepareMerge(store, contextNode, mi);
                int idx = constantPool.registerObject(preparer);
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                BytecodeCompiler.emitLoadConstant(cob, idx, cdMergePreparer);
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "merge_" + miIdx, mergeType);
            } else if (inst instanceof UnsupportedInstruction ui) {
                cob.loadConstant(ui.name());
                cob.invokestatic(cdHelper, "raiseUnsupportedInstruction", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
            }
        }
    }


    private static void emitChunkCall(CodeBuilder cob, ClassDesc thisClass, MethodTypeDesc templateType,
                                      ClassDesc cdHelper, ChunkManager chunkManager, List<XsltInstruction> part) {
        String chunkName = chunkManager.registerChunk(part);
        cob.aload(0); // this
        cob.aload(1); // controller
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.aload(4); // serializer
        cob.invokevirtual(thisClass, chunkName, templateType);

        if (InstructionChunker.hasBreak(part)) {
            cob.invokestatic(cdHelper, "isIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_boolean));
            Label cont = cob.newLabel();
            cob.ifeq(cont);
            cob.return_();
            cob.labelBinding(cont);
        }
    }

    private static void emitBindParamCall(CodeBuilder cob, ClassDesc cdHelper, ClassDesc cdNodeStore,
                                          ClassDesc cdXPathNode, StylesheetConstantPool constantPool,
                                          ParamInstruction param, XPathNode selectAst) {
        cob.aload(2); // store
        cob.iload(3); // contextNode
        if (param.slotIndex() >= 0) {
            cob.loadConstant(param.slotIndex());
        }
        cob.loadConstant(param.name());
        if (selectAst != null) {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, constantPool, 1, 2, 3);
        } else {
            cob.aconst_null();
        }
        if (param.slotIndex() >= 0) {
            if (param.asType() != null) {
                cob.loadConstant(param.asType().toString());
                cob.invokestatic(cdHelper, "bindParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "bindParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
            }
        } else {
            if (param.asType() != null) {
                cob.loadConstant(param.asType().toString());
                cob.invokestatic(cdHelper, "bindParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "bindParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
            }
        }
    }

    private static void emitBindCapturedParamCall(CodeBuilder cob, ClassDesc cdHelper, ClassDesc cdXmlSerializer,
                                                  ParamInstruction param, boolean loadSerializer) {
        if (param.slotIndex() >= 0) {
            cob.loadConstant(param.slotIndex());
        }
        cob.loadConstant(param.name());
        if (loadSerializer) {
            cob.aload(4);
        } else {
            cob.aconst_null();
        }
        if (param.asType() != null) {
            cob.loadConstant(param.asType().toString());
        } else {
            cob.aconst_null();
        }
        if (param.slotIndex() >= 0) {
            cob.invokestatic(cdHelper, "bindCapturedParam",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_String));
        } else {
            cob.invokestatic(cdHelper, "bindCapturedParam",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_String));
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
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_int, ConstantDescs.CD_String, cdSequence, ConstantDescs.CD_String));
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
                    MethodTypeDesc.of(ConstantDescs.CD_void, cdController, ConstantDescs.CD_String, cdSequence, ConstantDescs.CD_String));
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
            tryBlock.invokestatic(cdSequence, "empty", MethodTypeDesc.of(cdSequence), true);
        } else {
            tryBlock.loadConstant("");
            tryBlock.invokestatic(XPathBytecodeCompiler.CD_STRING_VALUE, "of",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_STRING_VALUE, ConstantDescs.CD_String));
        }
        if (var.asType() != null) {
            tryBlock.loadConstant(var.asType().toString());
        } else {
            tryBlock.aconst_null();
        }
    }

    private static void emitSelectWithStreamingCheck(CodeBuilder cob, XPathNode selectAst,
                                                     StylesheetConstantPool constantPool,
                                                     ClassDesc cdController, ClassDesc cdNodeStore,
                                                     ClassDesc cdXPathNode, boolean checkStreaming) {
        if (selectAst == null) {
            cob.aconst_null();
            return;
        }
        if (!checkStreaming) {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, constantPool, 1, 2, 3);
            return;
        }
        ClassDesc cdStreamingDispatcher = ClassDesc.of("de.lyca.dagny.runtime.streaming.StreamingTemplateDispatcher");
        Label lStreaming = cob.newLabel();
        Label lDone = cob.newLabel();
        cob.aload(1); // controller
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.invokestatic(cdStreamingDispatcher, "isStreaming",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, cdController, cdNodeStore, ConstantDescs.CD_int));
        cob.ifne(lStreaming);
        XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, constantPool, 1, 2, 3);
        cob.goto_(lDone);
        cob.labelBinding(lStreaming);
        BytecodeCompiler.emitXPathNode(cob, constantPool, selectAst, cdXPathNode);
        cob.labelBinding(lDone);
    }
}
