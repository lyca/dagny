package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.AstInstructionEvaluator;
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
import java.util.function.BiFunction;

final class InstructionBytecodeCompiler {
    private InstructionBytecodeCompiler() {}

    private static void emitPassParam(CodeBuilder cob, ClassDesc cdNodeStore, ClassDesc cdHelper,
                                      ClassDesc cdXPathNode, StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                      WithParamInstruction wp) {
        if (wp.select() != null || wp.selectAst() != null) {
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.loadConstant(wp.name());
            BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(wp.selectAst(), wp.select(), stylesheet), cdXPathNode);
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(cdHelper, "passParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "passParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
            }
        } else if (wp.body() != null && !wp.body().isEmpty() && wp.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction)) {
            StringBuilder sb = new StringBuilder();
            for (XsltInstruction child : wp.body()) {
                if (child instanceof LiteralText lt) sb.append(lt.text());
                else if (child instanceof TextInstruction ti) sb.append(ti.text());
            }
            cob.loadConstant(wp.name());
            cob.loadConstant(sb.toString());
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(cdHelper, "passParamLiteral",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "passParamLiteral",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
        } else {
            BiFunction<NodeStore, Integer, Sequence> producer = (store, contextNode) -> evalWithParamBody(store, contextNode, wp.body());
            int idx = constantPool.registerObject(producer);
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.loadConstant(wp.name());
            ClassDesc cdBiFunction = ClassDesc.of("java.util.function.BiFunction");
            BytecodeCompiler.emitLoadConstant(cob, idx, cdBiFunction);
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
            } else {
                cob.aconst_null();
            }
            cob.invokestatic(cdHelper, "passParamBody",
                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdBiFunction, ConstantDescs.CD_String));
        }
    }

    private static void emitPassTunnelParam(CodeBuilder cob, ClassDesc cdNodeStore, ClassDesc cdHelper,
                                            ClassDesc cdXPathNode, StylesheetConstantPool constantPool, Stylesheet stylesheet,
                                            WithParamInstruction wp) {
        if (wp.select() != null || wp.selectAst() != null) {
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.loadConstant(wp.name());
            BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(wp.selectAst(), wp.select(), stylesheet), cdXPathNode);
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(cdHelper, "passTunnelParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "passTunnelParam",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
            }
        } else if (wp.body() != null && !wp.body().isEmpty() && wp.body().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction)) {
            StringBuilder sb = new StringBuilder();
            for (XsltInstruction child : wp.body()) {
                if (child instanceof LiteralText lt) sb.append(lt.text());
                else if (child instanceof TextInstruction ti) sb.append(ti.text());
            }
            cob.loadConstant(wp.name());
            cob.loadConstant(sb.toString());
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
                cob.invokestatic(cdHelper, "passTunnelParamLiteral",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(cdHelper, "passTunnelParamLiteral",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
        } else {
            BiFunction<NodeStore, Integer, Sequence> producer = (store, contextNode) -> evalWithParamBody(store, contextNode, wp.body());
            int idx = constantPool.registerObject(producer);
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.loadConstant(wp.name());
            ClassDesc cdBiFunction = ClassDesc.of("java.util.function.BiFunction");
            BytecodeCompiler.emitLoadConstant(cob, idx, cdBiFunction);
            if (wp.asType() != null) {
                cob.loadConstant(wp.asType().toString());
            } else {
                cob.aconst_null();
            }
            cob.invokestatic(cdHelper, "passTunnelParamBody",
                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdBiFunction, ConstantDescs.CD_String));
        }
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
                                  Map<MergeInstruction, Integer> currentMergeIndexMap) {
        emitInstructions(cob, thisClass, instructions, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode,
                currentMergeIndexMap, null, false);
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
                                  ChunkManager chunkManager,
                                  boolean isChunkMethod) {
        if (instructions == null || instructions.isEmpty()) return;

        MethodTypeDesc templateType = MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_int, cdXmlSerializer);

        if (chunkManager != null && BytecodeSizeEstimator.estimate(instructions) > BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE) {
            if (instructions.size() > 1) {
                List<List<XsltInstruction>> partitions = InstructionChunker.partition(instructions, BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE);
                if (partitions.size() > 1) {
                    for (List<XsltInstruction> part : partitions) {
                        emitChunkCall(cob, thisClass, templateType, cdHelper, chunkManager, part);
                    }
                    return;
                }
            } else if (!isChunkMethod) {
                emitChunkCall(cob, thisClass, templateType, cdHelper, chunkManager, instructions);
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

        for (XsltInstruction inst : instructions) {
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
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(var.name());
                    BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(var.selectAst(), var.select(), stylesheet), cdXPathNode);
                    if (var.asType() != null) {
                        cob.loadConstant(var.asType().toString());
                        cob.invokevirtual(cdController, "bindVariable",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_Object, ConstantDescs.CD_String));
                    } else {
                        cob.invokevirtual(cdController, "bindVariable",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_Object));
                    }
                } else {
                    boolean allText = var.body() == null || var.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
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
                        cob.loadConstant(var.name());
                        cob.loadConstant(sb.toString());
                        if (var.asType() != null) {
                            cob.loadConstant(var.asType().toString());
                            cob.invokevirtual(cdController, "bindVariableLiteral",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            cob.invokevirtual(cdController, "bindVariableLiteral",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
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
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                        cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.loadConstant(var.name());
                        cob.aload(4);
                        if (var.asType() != null) {
                            cob.loadConstant(var.asType().toString());
                        } else {
                            cob.aconst_null();
                        }
                        cob.invokestatic(cdHelper, "bindCapturedVariable",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_String));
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
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(param.name());
                        BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(param.selectAst(), param.select(), stylesheet), cdXPathNode);
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindTunnelParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                        }
                    } else {
                        boolean allText = param.body() == null || param.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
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
                            cob.loadConstant(param.name());
                            cob.loadConstant(sb.toString());
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                                cob.invokestatic(cdHelper, "bindTunnelParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "bindTunnelParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        } else {
                            Label skipTunnelDefault = cob.newLabel();
                            cob.loadConstant(param.name());
                            cob.invokestatic(cdHelper, "isTunnelParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
                            cob.ifne(skipTunnelDefault);

                            int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                            cob.aload(4);
                            cob.astore(oldSer);
                            cob.loadConstant(param.asType() != null ? 1 : 0);
                            cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                            cob.astore(4);
                            emitInstructions(cob, thisClass, param.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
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
                            cob.labelBinding(skipTunnelDefault);
                        }
                    }
                } else {
                    if (param.required()) {
                        cob.loadConstant(param.name());
                        cob.invokestatic(cdHelper, "checkRequiredParam",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                    } else
                    if (param.select() != null || param.selectAst() != null) {
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(param.name());
                        BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(param.selectAst(), param.select(), stylesheet), cdXPathNode);
                        if (param.asType() != null) {
                            cob.loadConstant(param.asType().toString());
                            cob.invokestatic(cdHelper, "bindParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "bindParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                        }
                    } else {
                        boolean allText = param.body() == null || param.body().stream().allMatch(BytecodeCompiler::isTrulyStatic);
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
                            cob.loadConstant(param.name());
                            cob.loadConstant(sb.toString());
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                                cob.invokestatic(cdHelper, "bindParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            } else {
                                cob.invokestatic(cdHelper, "bindParamLiteral",
                                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                            }
                        } else {
                            Label skipNonTunnelDefault = cob.newLabel();
                            cob.loadConstant(param.name());
                            cob.invokestatic(cdHelper, "isParamBound", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_String));
                            cob.ifne(skipNonTunnelDefault);

                            int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                            cob.aload(4);
                            cob.astore(oldSer);
                            cob.loadConstant(param.asType() != null ? 1 : 0);
                            cob.invokestatic(cdHelper, "createCaptureSerializer", MethodTypeDesc.of(cdXmlSerializer, ConstantDescs.CD_boolean));
                            cob.astore(4);
                            emitInstructions(cob, thisClass, param.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                            cob.loadConstant(param.name());
                            cob.aload(4);
                            if (param.asType() != null) {
                                cob.loadConstant(param.asType().toString());
                            } else {
                                cob.aconst_null();
                            }
                            cob.invokestatic(cdHelper, "bindCapturedParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdXmlSerializer, ConstantDescs.CD_String));
                            cob.aload(oldSer);
                            cob.astore(4);
                            cob.labelBinding(skipNonTunnelDefault);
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
                            emitPassParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                        }
                    }

                    if (!tunnel.isEmpty()) {
                        cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                        for (WithParamInstruction wp : tunnel) {
                            emitPassTunnelParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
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
                cob.invokestatic(cdHelper, "enterTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                emitInstructions(cob, thisClass, docInst.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                cob.invokestatic(cdHelper, "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.aload(4); // captureSerializer
                cob.aload(oldSer); // real serializer
                cob.invokestatic(cdHelper, "emitCapturedDocument", MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdXmlSerializer));
                cob.aload(oldSer);
                cob.astore(4);
            } else if (inst instanceof MapInstruction mapInst) {
                BiFunction<NodeStore, Integer, Sequence> producer = (store, contextNode) ->
                        Sequence.of(AstInstructionEvaluator.evaluateMapInstruction(store, contextNode, mapInst));
                int idx = constantPool.registerObject(producer);
                cob.aload(2); // store
                cob.iload(3); // contextNode
                BytecodeCompiler.emitLoadConstant(cob, idx, cdBiFunction);
                cob.aload(4); // serializer
                cob.invokestatic(cdHelper, "evaluateMap",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdBiFunction, cdXmlSerializer));
            } else if (inst instanceof MapEntryInstruction mapEntry) {
                BiFunction<NodeStore, Integer, Sequence> producer = (store, contextNode) ->
                        Sequence.of(AstInstructionEvaluator.evaluateMapEntryInstruction(store, contextNode, mapEntry));
                int idx = constantPool.registerObject(producer);
                cob.aload(2); // store
                cob.iload(3); // contextNode
                BytecodeCompiler.emitLoadConstant(cob, idx, cdBiFunction);
                cob.aload(4); // serializer
                cob.invokestatic(cdHelper, "emitMapEntry",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdBiFunction, cdXmlSerializer));
            } else if (inst instanceof SequenceInstruction seq) {
                if (seq.select() != null || seq.selectAst() != null) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(seq.selectAst(), seq.select(), stylesheet), cdXPathNode);
                    cob.aload(4); // serializer
                    cob.invokestatic(cdCopyRuntime, "sequence",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                }
                if (seq.children() != null && !seq.children().isEmpty()) {
                    emitInstructions(cob, thisClass, seq.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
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
                    if (!avt.hasExpressions()) {
                        StringBuilder sb = new StringBuilder();
                        for (var part : avt.parts()) {
                            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                                sb.append(lit.text());
                            }
                        }
                        cob.aload(4);
                        cob.loadConstant(attr.getKey());
                        cob.loadConstant(sb.toString());
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    } else {
                        cob.aload(4); // serializer
                        cob.loadConstant(attr.getKey());
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        BytecodeCompiler.emitLoadConstant(cob, constantPool.registerAvt(avt), cdAvt);
                        cob.invokestatic(cdHelper, "evaluateAvt",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdAvt));
                        cob.invokevirtual(cdXmlSerializer, "attribute",
                                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    }
                }

                if (elem.defaultCollation() != null) {
                    cob.loadConstant(elem.defaultCollation());
                    cob.invokestatic(cdHelper, "pushDefaultCollation", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                emitInstructions(cob, thisClass, elem.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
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
                TextNodeCompiler.compileTextInstruction(cob, textInst);

            } else if (inst instanceof NamespaceInstruction nsInst) {
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(nsInst.nameAvt());
                String selectExpr = nsInst.select();
                XPathNode selectAst = nsInst.selectAst();
                if (selectExpr != null || selectAst != null) {
                    BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(selectAst, selectExpr, stylesheet), cdXPathNode);
                    cob.loadConstant("");
                } else if (nsInst.children() != null && !nsInst.children().isEmpty()) {
                    cob.aconst_null();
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

                    emitInstructions(cob, thisClass, nsInst.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                            forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

                    cob.aload(savedSlot);
                    cob.astore(4);

                    cob.aload(recorderSlot);
                    cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                } else {
                    cob.aconst_null();
                    cob.loadConstant("");
                }
                cob.aload(4); // serializer
                cob.invokestatic(cdHelper, "emitNamespace",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String, cdXmlSerializer));

            } else if (inst instanceof ResultDocumentInstruction rd) {
                cob.aload(4); // current serializer
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(rd.hrefAvt() != null ? rd.hrefAvt() : "");
                if (rd.format() != null) cob.loadConstant(rd.format()); else cob.aconst_null();
                if (rd.method() != null) cob.loadConstant(rd.method()); else cob.aconst_null();
                if (rd.indent() != null) cob.loadConstant(rd.indent()); else cob.aconst_null();
                if (rd.omitXmlDeclaration() != null) cob.loadConstant(rd.omitXmlDeclaration()); else cob.aconst_null();
                if (rd.encoding() != null) cob.loadConstant(rd.encoding()); else cob.aconst_null();
                if (rd.byteOrderMark() != null) cob.loadConstant(rd.byteOrderMark()); else cob.aconst_null();
                if (rd.cdataSectionElements() != null) cob.loadConstant(rd.cdataSectionElements()); else cob.aconst_null();
                if (rd.doctypePublic() != null) cob.loadConstant(rd.doctypePublic()); else cob.aconst_null();
                if (rd.doctypeSystem() != null) cob.loadConstant(rd.doctypeSystem()); else cob.aconst_null();
                if (rd.mediaType() != null) cob.loadConstant(rd.mediaType()); else cob.aconst_null();
                if (rd.standalone() != null) cob.loadConstant(rd.standalone()); else cob.aconst_null();
                if (rd.outputVersion() != null) cob.loadConstant(rd.outputVersion()); else cob.aconst_null();
                if (rd.useCharacterMaps() != null) cob.loadConstant(rd.useCharacterMaps()); else cob.aconst_null();

                // Serialize in-scope namespaces into prefix=uri pairs separated by space
                if (rd.inScopeNamespaces() != null && !rd.inScopeNamespaces().isEmpty()) {
                    StringBuilder nsSb = new StringBuilder();
                    for (var entry : rd.inScopeNamespaces().entrySet()) {
                        if (!nsSb.isEmpty()) nsSb.append(' ');
                        nsSb.append(entry.getKey()).append('=').append(entry.getValue());
                    }
                    cob.loadConstant(nsSb.toString());
                } else {
                    cob.aconst_null();
                }

                if (rd.htmlVersion() != null) cob.loadConstant(rd.htmlVersion()); else cob.aconst_null();
                if (rd.allowDuplicateNames() != null) cob.loadConstant(rd.allowDuplicateNames()); else cob.aconst_null();
                if (rd.undeclarePrefixes() != null) cob.loadConstant(rd.undeclarePrefixes()); else cob.aconst_null();
                if (rd.normalizationForm() != null) cob.loadConstant(rd.normalizationForm()); else cob.aconst_null();
                if (rd.escapeUriAttributes() != null) cob.loadConstant(rd.escapeUriAttributes()); else cob.aconst_null();
                if (rd.includeContentType() != null) cob.loadConstant(rd.includeContentType()); else cob.aconst_null();

                cob.invokestatic(cdDocumentRuntime, "pushResultDocument",
                        MethodTypeDesc.of(cdXmlSerializer, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.astore(4); // replace slot 3 with target serializer

                if (rd.children() != null && !rd.children().isEmpty()) {
                    emitInstructions(cob, thisClass, rd.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                }

                // Close result document and restore previous serializer
                cob.aload(4); // target serializer to close
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(rd.hrefAvt() != null ? rd.hrefAvt() : "");
                cob.invokestatic(cdDocumentRuntime, "popResultDocument",
                        MethodTypeDesc.of(cdXmlSerializer, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                cob.astore(4); // restore previous serializer in slot 3

            } else if (inst instanceof AttributeInstruction attr) {
                if (attr.select() == null && attr.children() != null && !attr.children().isEmpty()) {
                    int savedSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    int recorderSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    // Save real serializer to savedSlot
                    cob.aload(4);
                    cob.astore(savedSlot);

                    // Create RecordingXmlSerializer in slot 4 and recorderSlot
                    ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                    cob.new_(cdRecorder);
                    cob.dup();
                    cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.dup();
                    cob.astore(recorderSlot);
                    cob.astore(4);

                    ClassDesc cdStringValue = ClassDesc.of("de.lyca.dagny.runtime.xdm.StringValue");
                    ClassDesc cdItem = ClassDesc.of("de.lyca.dagny.runtime.xdm.Item");
                    cob.invokestatic(cdHelper, "pushValueOfCaptureFrame", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, attr.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                    // Restore real serializer
                    cob.aload(savedSlot);
                    cob.astore(4);

                    // Pass arguments to attributeDynamic
                    cob.aload(4); // serializer
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.loadConstant(attr.id());
                    cob.loadConstant(attr.nameAvt());
                    if (attr.namespaceAvt() != null) {
                        cob.loadConstant(attr.namespaceAvt());
                    } else {
                        cob.aconst_null();
                    }

                    // Load recordedText as value
                    String sepVal1 = attr.separator() != null ? attr.separator() : " ";
                    if (sepVal1.contains("{")) {
                        cob.aload(2);
                        cob.iload(3);
                        cob.loadConstant(sepVal1);
                        cob.invokestatic(cdHelper, "evaluateAvt", MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                    } else {
                        cob.loadConstant(sepVal1);
                    }
                    cob.aload(recorderSlot);
                    cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                    cob.invokestatic(cdHelper, "popValueOfCapture", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                    cob.invokestatic(cdHelper, "attributeDynamic",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                    ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                } else {
                    cob.aload(4); // serializer
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.loadConstant(attr.id());
                    cob.loadConstant(attr.nameAvt());
                    if (attr.namespaceAvt() != null) {
                        cob.loadConstant(attr.namespaceAvt());
                    } else {
                        cob.aconst_null();
                    }

                    String selectVal = attr.select();
                    if ((selectVal != null && !selectVal.isEmpty()) || attr.selectAst() != null) {
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(attr.selectAst(), selectVal, stylesheet), cdXPathNode);
                        String sepVal2 = attr.separator() != null ? attr.separator() : " ";
                        if (sepVal2.contains("{")) {
                            cob.aload(2);
                            cob.iload(3);
                            cob.loadConstant(sepVal2);
                            cob.invokestatic(cdHelper, "evaluateAvt", MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                        } else {
                            cob.loadConstant(sepVal2);
                        }
                        cob.invokestatic(cdHelper, "evaluateString",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdXPathNode, ConstantDescs.CD_String));
                    } else {
                        cob.loadConstant("");
                    }

                    cob.invokestatic(cdHelper, "attributeDynamic",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                    ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                }

            } else if (inst instanceof ElementInstruction dynElem) {
                cob.aload(4); // serializer
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                cob.loadConstant(dynElem.id());
                cob.loadConstant(dynElem.nameAvt());
                if (dynElem.namespaceAvt() != null) {
                    cob.loadConstant(dynElem.namespaceAvt());
                } else {
                    cob.aconst_null();
                }
                cob.invokestatic(cdHelper, "startElementDynamic",
                        MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));

                if (dynElem.useAttributeSets() != null && !dynElem.useAttributeSets().isEmpty()) {
                    cob.loadConstant(thisClass.packageName().isEmpty() ? thisClass.displayName() : thisClass.packageName() + "." + thisClass.displayName());
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    BytecodeCompiler.emitStringArray(cob, dynElem.useAttributeSets());
                    cob.aload(4); // serializer
                    cob.invokestatic(cdHelper, "applyAttributeSets",
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), cdXmlSerializer));
                }

                emitInstructions(cob, thisClass, dynElem.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

                cob.aload(4); // serializer
                cob.invokevirtual(cdXmlSerializer, "endElement", MethodTypeDesc.of(ConstantDescs.CD_void));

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
                    BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(copyInst.selectAst(), copyInst.select(), stylesheet), cdXPathNode);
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

                emitInstructions(cob, thisClass, copyInst.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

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
                BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(copyOfInst.selectAst(), copyOfInst.select(), stylesheet), cdXPathNode);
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
                    cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.dup();
                    cob.astore(recorderSlot);
                    cob.astore(4);

                    cob.invokestatic(cdHelper, "pushValueOfCaptureFrame", MethodTypeDesc.of(ConstantDescs.CD_void));
                    // Emit val.body() into slot 4 (recorder)
                    emitInstructions(cob, thisClass, val.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

                    // Restore real serializer
                    cob.aload(savedSlot);
                    cob.astore(4);

                    cob.loadConstant(val.separator() != null ? val.separator() : (val.select() != null ? " " : ""));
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
                    if (selectAst instanceof LiteralExpr lit && !val.disableOutputEscaping() && (val.separator() == null || val.separator().equals(" ")) && val.defaultCollation() == null) {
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
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        BytecodeCompiler.emitXPathNode(cob, constantPool, selectAst, cdXPathNode);
                        if (val.disableOutputEscaping()) {
                            cob.iconst_1();
                        } else {
                            cob.iconst_0();
                        }
                        cob.loadConstant(val.separator() != null ? val.separator() : " ");
                        cob.aload(4); // serializer
                        cob.invokestatic(cdHelper, "valueOf",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, cdXPathNode, ConstantDescs.CD_boolean, ConstantDescs.CD_String, cdXmlSerializer));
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
                        AstInstructionEvaluator.evaluateDynamic(store, contextNode, evalInst, serializer);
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
                        emitPassParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                    }
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        emitPassTunnelParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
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
                        emitPassParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                    }
                }
                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        emitPassTunnelParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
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
                        emitPassParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                    }
                }

                if (!tunnel.isEmpty()) {
                    cob.invokestatic(cdHelper, "pushTunnelParams", MethodTypeDesc.of(ConstantDescs.CD_void));
                    for (WithParamInstruction wp : tunnel) {
                        emitPassTunnelParam(cob, cdNodeStore, cdHelper, cdXPathNode, constantPool, stylesheet, wp);
                    }
                }

                if (apply.sorts() != null && !apply.sorts().isEmpty()) {
                    cob.aload(0); // this
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(apply.selectAst(), apply.select(), stylesheet), cdXPathNode);

                    BytecodeCompiler.emitXPathNodeArray(cob, constantPool, apply.sorts().stream().map(s -> BytecodeCompiler.resolveAst(s.selectAst(), s.select(), stylesheet)).toArray(XPathNode[]::new), cdXPathNode);
                    BytecodeCompiler.emitStringArray(cob, apply.sorts().stream().map(SortInstruction::order).toList());
                    BytecodeCompiler.emitStringArray(cob, apply.sorts().stream().map(SortInstruction::dataType).toList());
                    BytecodeCompiler.emitStringArray(cob, apply.sorts().stream().map(SortInstruction::lang).toList());
                    BytecodeCompiler.emitStringArray(cob, apply.sorts().stream().map(SortInstruction::caseOrder).toList());
                    BytecodeCompiler.emitStringArray(cob, apply.sorts().stream().map(SortInstruction::collation).toList());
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
                    BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(apply.selectAst(), apply.select(), stylesheet), cdXPathNode);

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
                BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(fe.selectAst(), fe.select(), stylesheet), cdXPathNode);
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "forEach_" + feIdx, forEachType);

            } else if (inst instanceof ForEachGroupInstruction feg) {
                int fegIdx = forEachGroupIndexMap.get(feg);
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(feg.selectAst(), feg.select(), stylesheet), cdXPathNode);
                cob.aload(4); // serializer
                cob.invokevirtual(thisClass, "forEachGroup_" + fegIdx, forEachType);

            } else if (inst instanceof IfInstruction ifInst) {
                XPathNode testAst = BytecodeCompiler.resolveAst(ifInst.testAst(), ifInst.test(), stylesheet);
                if (testAst instanceof LiteralExpr lit) {
                    if (XdmCoercion.effectiveBooleanValue(lit.value())) {
                        emitInstructions(cob, thisClass, ifInst.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                    }
                    continue;
                }
                Label endIf = cob.newLabel();
                cob.aload(2); // store
                cob.iload(3); // contextNode
                BytecodeCompiler.emitXPathNode(cob, constantPool, testAst, cdXPathNode);
                cob.invokestatic(cdHelper, "test",
                        MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                cob.ifeq(endIf);

                emitInstructions(cob, thisClass, ifInst.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

                cob.labelBinding(endIf);

            } else if (inst instanceof ChooseInstruction chooseInst) {
                Label endChoose = cob.newLabel();
                boolean allHandled = false;

                for (ChooseInstruction.WhenClause whenClause : chooseInst.whenClauses()) {
                    XPathNode testAst = BytecodeCompiler.resolveAst(whenClause.testAst(), whenClause.test(), stylesheet);
                    if (testAst instanceof LiteralExpr lit) {
                        if (XdmCoercion.effectiveBooleanValue(lit.value())) {
                            emitInstructions(cob, thisClass, whenClause.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                            allHandled = true;
                            break;
                        } else {
                            continue;
                        }
                    }
                    Label nextClause = cob.newLabel();
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    BytecodeCompiler.emitXPathNode(cob, constantPool, testAst, cdXPathNode);
                    cob.invokestatic(cdHelper, "test",
                            MethodTypeDesc.of(ConstantDescs.CD_boolean, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                    cob.ifeq(nextClause);

                    emitInstructions(cob, thisClass, whenClause.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                    cob.goto_(endChoose);

                    cob.labelBinding(nextClause);
                }

                if (!allHandled && chooseInst.otherwise() != null && !chooseInst.otherwise().isEmpty()) {
                    emitInstructions(cob, thisClass, chooseInst.otherwise(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                }

                cob.labelBinding(endChoose);

            } else if (inst instanceof CommentInstruction commentInst) {
                if (commentInst.select() != null || commentInst.selectAst() != null) {
                    cob.aload(4); // serializer
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant("");
                    BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(commentInst.selectAst(), commentInst.select(), stylesheet), cdXPathNode);
                    cob.invokestatic(cdHelper, "comment",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                } else if (commentInst.children() != null && !commentInst.children().isEmpty()) {
                    boolean allStatic = commentInst.children().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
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
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

                        cob.aload(savedSlot);
                        cob.astore(4);

                        cob.aload(4);
                        cob.aload(2);
                        cob.iload(3);
                        cob.aload(recorderSlot);
                        cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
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
                if (piInst.select() != null || piInst.selectAst() != null) {
                    cob.aload(4); // serializer
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(piInst.nameAvt());
                    cob.loadConstant("");
                    BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(piInst.selectAst(), piInst.select(), stylesheet), cdXPathNode);
                    cob.invokestatic(cdHelper, "processingInstruction",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXPathNode));
                } else if (piInst.children() != null && !piInst.children().isEmpty()) {
                    boolean allStatic = piInst.children().stream().allMatch(c -> c instanceof LiteralText || c instanceof TextInstruction);
                    if (allStatic) {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction c : piInst.children()) {
                            if (c instanceof LiteralText lt) sb.append(lt.text());
                            else if (c instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        cob.aload(4); // serializer
                        cob.aload(2); // store
                        cob.iload(3); // contextNode
                        cob.loadConstant(piInst.nameAvt());
                        cob.loadConstant(sb.toString());
                        cob.aconst_null();
                        cob.invokestatic(cdHelper, "processingInstruction",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXPathNode));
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

                        emitInstructions(cob, thisClass, piInst.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

                        cob.aload(savedSlot);
                        cob.astore(4);

                        cob.aload(4);
                        cob.aload(2);
                        cob.iload(3);
                        cob.loadConstant(piInst.nameAvt());
                        cob.aload(recorderSlot);
                        cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
                        cob.aconst_null();
                        cob.invokestatic(cdHelper, "processingInstruction",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXPathNode));
                    }
                } else {
                    cob.aload(4);
                    cob.aload(2);
                    cob.iload(3);
                    cob.loadConstant(piInst.nameAvt());
                    cob.loadConstant("");
                    cob.aconst_null();
                    cob.invokestatic(cdHelper, "processingInstruction",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, cdXPathNode));
                }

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

                    emitInstructions(cob, thisClass, List.of(child), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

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
                cob.aload(4); // serializer
                cob.aload(2); // store
                cob.iload(3); // contextNode
                BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(num.valueAst(), num.value(), stylesheet), cdXPathNode);
                BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(num.selectAst(), num.select(), stylesheet), cdXPathNode);
                cob.loadConstant(num.level() != null ? num.level() : "single");
                BytecodeCompiler.emitPatternNode(cob, constantPool, BytecodeCompiler.resolvePatternAst(num.countAst(), num.count(), null, stylesheet), cdXPathNode);
                BytecodeCompiler.emitPatternNode(cob, constantPool, BytecodeCompiler.resolvePatternAst(num.fromAst(), num.from(), null, stylesheet), cdXPathNode);
                cob.loadConstant(num.formatAvt() != null ? num.formatAvt() : "1");
                if (num.langAvt() != null) {
                    cob.loadConstant(num.langAvt());
                } else {
                    cob.aconst_null();
                }
                if (num.letterValueAvt() != null) {
                    cob.loadConstant(num.letterValueAvt());
                } else {
                    cob.aconst_null();
                }
                if (num.ordinalAvt() != null) {
                    cob.loadConstant(num.ordinalAvt());
                } else {
                    cob.aconst_null();
                }
                if (num.startAtAvt() != null) {
                    cob.loadConstant(num.startAtAvt());
                } else {
                    cob.aconst_null();
                }
                if (num.groupingSeparatorAvt() != null) {
                    cob.loadConstant(num.groupingSeparatorAvt());
                } else {
                    cob.aconst_null();
                }
                if (num.groupingSizeAvt() != null) {
                    cob.loadConstant(num.groupingSizeAvt());
                } else {
                    cob.aconst_null();
                }
                cob.loadConstant(num.backwardsCompatible() ? 1 : 0);
                cob.invokestatic(cdFormatRuntime, "executeNumber",
                        MethodTypeDesc.of(ConstantDescs.CD_void,
                                cdXmlSerializer, cdNodeStore, ConstantDescs.CD_int,
                                ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_String,
                                ConstantDescs.CD_Object, ConstantDescs.CD_Object,
                                ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_String, ConstantDescs.CD_String,
                                ConstantDescs.CD_boolean));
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
                cob.aload(2); // store
                cob.iload(3); // contextNode
                BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(assertInst.testAst(), assertInst.test(), stylesheet), cdXPathNode);
                if (assertInst.errorCodeAvt() != null) {
                    cob.loadConstant(assertInst.errorCodeAvt());
                } else {
                    cob.aconst_null();
                }
                cob.loadConstant(staticVal);
                BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(selectAst, selectVal, stylesheet), cdXPathNode);
                cob.invokestatic(cdHelper, "executeAssert", MethodTypeDesc.of(
                        ConstantDescs.CD_void,
                        cdNodeStore,
                        ConstantDescs.CD_int,
                        cdXPathNode,
                        ConstantDescs.CD_String,
                        ConstantDescs.CD_String,
                        cdXPathNode
                ));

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
                    cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.dup();
                    cob.astore(chunkSlots[i]);
                    cob.astore(4);

                    emitInstructions(cob, thisClass, regularChunks.get(i), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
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
                            emitInstructions(cob, thisClass, List.of(new SequenceInstruction(onne.select(), onne.selectAst(), List.of())), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                        } else {
                            emitInstructions(cob, thisClass, onne.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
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
                emitInstructions(cob, thisClass, execList, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

                cob.labelBinding(endLabel);
                cob.aload(savedSlot);
                cob.astore(4);

            } else if (inst instanceof MessageInstruction msg) {
                cob.invokestatic(cdHelper, "enterMessage", MethodTypeDesc.of(ConstantDescs.CD_void));

                // Evaluate select string
                if (msg.select() != null || msg.selectAst() != null) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(msg.selectAst(), msg.select(), stylesheet), cdXPathNode);
                    cob.invokestatic(cdHelper, "evaluateMessage",
                            MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                } else {
                    cob.aconst_null();
                }

                // Evaluate body string
                if (msg.body() != null && !msg.body().isEmpty()) {
                    boolean simpleText = msg.body().stream().allMatch(child ->
                            child instanceof LiteralText || child instanceof TextInstruction || child instanceof ValueOfInstruction);
                    if (simpleText) {
                        cob.new_(ClassDesc.of("java.lang.StringBuilder"));
                        cob.dup();
                        cob.invokespecial(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void));
                        for (XsltInstruction child : msg.body()) {
                            if (child instanceof LiteralText lt) {
                                cob.loadConstant(lt.text());
                                cob.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                                        MethodTypeDesc.of(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.CD_String));
                            } else if (child instanceof TextInstruction ti) {
                                cob.loadConstant(ti.text());
                                cob.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                                        MethodTypeDesc.of(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.CD_String));
                            } else if (child instanceof ValueOfInstruction val) {
                                cob.aload(2); // store
                                cob.iload(3); // contextNode
                                BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(val.selectAst(), val.select() != null ? val.select() : ".", stylesheet), cdXPathNode);
                                cob.invokestatic(cdHelper, "evaluateMessage",
                                        MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                                cob.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                                        MethodTypeDesc.of(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.CD_String));
                            }
                        }
                        cob.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "toString",
                                MethodTypeDesc.of(ConstantDescs.CD_String));
                    } else {
                        int savedSer = cob.allocateLocal(TypeKind.REFERENCE);
                        int recorderSlot = cob.allocateLocal(TypeKind.REFERENCE);
                        cob.aload(4);
                        cob.astore(savedSer);

                        ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                        cob.new_(cdRecorder);
                        cob.dup();
                        cob.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                        cob.dup();
                        cob.astore(recorderSlot);
                        cob.astore(4);

                        emitInstructions(cob, thisClass, msg.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

                        cob.aload(savedSer);
                        cob.astore(4);

                        cob.aload(recorderSlot);
                        cob.invokevirtual(cdRecorder, "recordedMessageContent", MethodTypeDesc.of(ConstantDescs.CD_String));
                    }
                } else {
                    cob.aconst_null();
                }

                cob.invokestatic(cdHelper, "combineMessage",
                        MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                // Evaluate terminate AVT
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.loadConstant(msg.terminateAvt() != null ? msg.terminateAvt() : "no");
                cob.invokestatic(cdHelper, "evaluateAvt",
                        MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));

                // Evaluate error-code AVT
                if (msg.errorCodeAvt() != null) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(msg.errorCodeAvt());
                    cob.invokestatic(cdHelper, "evaluateAvt",
                            MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String));
                } else {
                    cob.aconst_null();
                }

                // Emit message
                cob.invokestatic(cdHelper, "emitMessage",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));

                cob.invokestatic(cdHelper, "exitMessage", MethodTypeDesc.of(ConstantDescs.CD_void));

            } else if (inst instanceof AnalyzeStringInstruction asi) {
                int asiIdx = analyzeStringIndexMap.get(asi);
                cob.aload(0); // this
                cob.aload(1); // controller
                cob.aload(2); // store
                cob.iload(3); // contextNode
                BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(asi.selectAst(), asi.select(), stylesheet), cdXPathNode);
                cob.loadConstant(asi.regexAvt() != null ? asi.regexAvt() : "");
                cob.loadConstant(asi.flagsAvt() != null ? asi.flagsAvt() : "");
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
                        BytecodeCompiler.emitXPathNode(tryBlock, constantPool, BytecodeCompiler.resolveAst(tc.selectAst(), tc.select(), stylesheet), cdXPathNode);
                        tryBlock.invokestatic(cdHelper, "evaluateString",
                                MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                        tryBlock.astore(trySelectSlot);
                        tryBlock.aload(4);
                        tryBlock.aload(trySelectSlot);
                        tryBlock.iconst_0();
                        tryBlock.invokevirtual(cdXmlSerializer, "characters",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                    }

                    if (tc.tryBody() != null && !tc.tryBody().isEmpty()) {
                        emitInstructions(tryBlock, thisClass, tc.tryBody(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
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
                            BytecodeCompiler.emitXPathNode(catchBlock, constantPool, BytecodeCompiler.resolveAst(cc.selectAst(), cc.select(), stylesheet), cdXPathNode);
                            catchBlock.invokestatic(cdHelper, "evaluateString",
                                    MethodTypeDesc.of(ConstantDescs.CD_String, cdNodeStore, ConstantDescs.CD_int, cdXPathNode));
                            catchBlock.astore(catchSelectSlot);
                            catchBlock.aload(4);
                            catchBlock.aload(catchSelectSlot);
                            catchBlock.iconst_0();
                            catchBlock.invokevirtual(cdXmlSerializer, "characters",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdCharSequence, ConstantDescs.CD_boolean));
                        }

                        if (cc.body() != null && !cc.body().isEmpty()) {
                            emitInstructions(catchBlock, thisClass, cc.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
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
                BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(iter.selectAst(), iter.select(), stylesheet), cdXPathNode);
                cob.aload(4).invokevirtual(thisClass, "iterate_" + iterIdx, forEachType);

            } else if (inst instanceof NextIterationInstruction nextIter) {
                for (WithParamInstruction wp : nextIter.withParams()) {
                    if (wp.select() != null || wp.selectAst() != null) {
                        cob.aload(2).iload(3).loadConstant(wp.name());
                        BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(wp.selectAst(), wp.select(), stylesheet), cdXPathNode);
                        if (wp.asType() != null) {
                            cob.loadConstant(wp.asType().toString()).invokestatic(cdHelper, "setNextIterateParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "setNextIterateParam",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, cdXPathNode));
                        }
                    } else {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : wp.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        cob.loadConstant(wp.name());
                        if (wp.body().isEmpty() && wp.asType() != null) cob.aconst_null(); else cob.loadConstant(sb.toString());
                        if (wp.asType() != null) {
                            cob.loadConstant(wp.asType().toString()).invokestatic(cdHelper, "setNextIterateParamLiteral",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        } else {
                            cob.invokestatic(cdHelper, "setNextIterateParamLiteral",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String));
                        }
                    }
                }

            } else if (inst instanceof BreakInstruction brk) {
                if (brk.select() != null || brk.selectAst() != null) {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    BytecodeCompiler.emitXPathNode(cob, constantPool, BytecodeCompiler.resolveAst(brk.selectAst(), brk.select(), stylesheet), cdXPathNode);
                    cob.aload(4); // serializer
                    cob.invokestatic(cdCopyRuntime, "sequence",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_Object, cdXmlSerializer));
                }
                if (brk.body() != null && !brk.body().isEmpty()) {
                    emitInstructions(cob, thisClass, brk.body(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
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
                        emitInstructions(cob, thisClass, List.of(children.get(i)), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
                    }
                }

            } else if (inst instanceof FallbackInstruction fb) {
                emitInstructions(cob, thisClass, fb.instructions(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);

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
                    emitInstructions(cob, thisClass, sdi.fallbacks(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager, false);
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

    private static Sequence evalWithParamBody(NodeStore store, int contextNode, List<XsltInstruction> body) {
        if (body != null) {
            CaptureSerializer cs = new CaptureSerializer(new java.io.StringWriter(), true);
            TransformRuntime.enterTemporaryOutputState();
            try {
                AstInstructionEvaluator.evaluateFunctionInstructions(store, contextNode, body, cs.getCapturedItems());
            } finally {
                TransformRuntime.exitTemporaryOutputState();
            }
            return cs.toRawSequence();
        }
        return Sequence.empty();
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
}
