package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Map;

import static de.lyca.dagny.compiler.codegen.InstructionBytecodeCompiler.emitInstructions;

/**
 * Bytecode compiler for {@link SourceDocumentInstruction} (both streaming and full-tree modes).
 */
final class SourceDocumentInstructionCompiler {

    private SourceDocumentInstructionCompiler() {}

    static void emitSourceDocumentMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
            List<SourceDocumentInstruction> sourceDocumentList,
            ClassDesc cdController,
            ClassDesc cdNodeStore,
            ClassDesc cdXmlSerializer,
            ClassDesc cdCharSequence,
            ClassDesc cdHelper,
            ClassDesc cdXPathNode,
            ClassDesc cdAvt,
            ClassDesc cdDocumentRuntime,
            ClassDesc cdStreamingSourceRuntime,
            ClassDesc cdStaxStreamCursor,
            ClassDesc cdStreamContext,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            Map<ForEachInstruction, Integer> forEachIndexMap,
            Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap,
            Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType,
            Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap,
            Map<MergeInstruction, Integer> currentMergeIndexMap
    ) {
        emitSourceDocumentMethods(clb, thisClass, templateType, sourceDocumentList,
                cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                cdXPathNode, cdAvt, cdDocumentRuntime, cdStreamingSourceRuntime,
                cdStaxStreamCursor, cdStreamContext, constantPool, stylesheet,
                forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, currentMergeIndexMap, null);
    }

    static void emitSourceDocumentMethods(
            ClassBuilder clb,
            ClassDesc thisClass,
            MethodTypeDesc templateType,
            List<SourceDocumentInstruction> sourceDocumentList,
            ClassDesc cdController,
            ClassDesc cdNodeStore,
            ClassDesc cdXmlSerializer,
            ClassDesc cdCharSequence,
            ClassDesc cdHelper,
            ClassDesc cdXPathNode,
            ClassDesc cdAvt,
            ClassDesc cdDocumentRuntime,
            ClassDesc cdStreamingSourceRuntime,
            ClassDesc cdStaxStreamCursor,
            ClassDesc cdStreamContext,
            StylesheetConstantPool constantPool,
            Stylesheet stylesheet,
            Map<ForEachInstruction, Integer> forEachIndexMap,
            Map<ForEachGroupInstruction, Integer> forEachGroupIndexMap,
            Map<IterateInstruction, Integer> iterateIndexMap,
            Map<AnalyzeStringInstruction, Integer> analyzeStringIndexMap,
            MethodTypeDesc analyzeStringType,
            Map<SourceDocumentInstruction, Integer> sourceDocumentIndexMap,
            Map<String, String> namedTemplateMethodMap,
            Map<MergeInstruction, Integer> currentMergeIndexMap,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < sourceDocumentList.size(); i++) {
            final int sdiIdx = i;
            SourceDocumentInstruction sdi = sourceDocumentList.get(i);
            boolean isStreamable = sdi.streamable() != null &&
                    ("yes".equalsIgnoreCase(sdi.streamable()) || "true".equalsIgnoreCase(sdi.streamable()) || "1".equals(sdi.streamable()));

            if (isStreamable) {
                clb.withMethodBody("sourceDocument_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(sdi.hrefAvt() != null ? sdi.hrefAvt() : "");
                    cob.loadConstant(sdi.baseUri() != null ? sdi.baseUri() : "");
                    cob.invokestatic(cdStreamingSourceRuntime, "openCursor",
                            MethodTypeDesc.of(cdStaxStreamCursor, cdController, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    cob.astore(5); // cursor in slot 5

                    cob.aload(1); // controller
                    cob.aload(5); // cursor
                    cob.loadConstant(sdi.useAccumulators() != null ? sdi.useAccumulators() : "#all");
                    cob.invokestatic(cdStreamingSourceRuntime, "enterStream",
                            MethodTypeDesc.of(cdStreamContext, cdController, cdStaxStreamCursor, ConstantDescs.CD_String));
                    cob.pop();

                    if (sdi.children() != null && !sdi.children().isEmpty()) {
                        cob.trying(tryBlock -> {
                            tryBlock.iconst_1();
                            tryBlock.iconst_1();
                            tryBlock.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                            tryBlock.aload(0); // this
                            tryBlock.aload(1); // controller
                            tryBlock.aconst_null(); // store = null
                            tryBlock.iconst_m1(); // contextNode = -1
                            tryBlock.aload(4); // serializer
                            tryBlock.invokevirtual(thisClass, "sourceDocumentStreamingBody_" + sdiIdx, templateType);

                            tryBlock.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));
                        }, catches -> catches.catching(ClassDesc.of("java.lang.Throwable"), catchBlock -> {
                            catchBlock.astore(6); // Throwable
                            catchBlock.aload(1); // controller
                            catchBlock.aload(5); // cursor
                            catchBlock.invokestatic(cdStreamingSourceRuntime, "exitStream",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdStaxStreamCursor));
                            catchBlock.aload(6);
                            catchBlock.athrow();
                        }));
                    }

                    cob.aload(1); // controller
                    cob.aload(5); // cursor
                    cob.invokestatic(cdStreamingSourceRuntime, "exitStream",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdStaxStreamCursor));

                    cob.return_();
                });

                clb.withMethodBody("sourceDocumentStreamingBody_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, sdi.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                            forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), currentMergeIndexMap, chunkManager, false);
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });
            } else {
                clb.withMethodBody("sourceDocument_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.aload(2); // store
                    cob.iload(3); // contextNode
                    cob.loadConstant(sdi.hrefAvt() != null ? sdi.hrefAvt() : "");
                    cob.loadConstant(sdi.baseUri() != null ? sdi.baseUri() : "");
                    cob.invokestatic(cdDocumentRuntime, "loadSourceDocument",
                            MethodTypeDesc.of(cdNodeStore, cdNodeStore, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    cob.astore(5); // loadedStore in slot 5

                    if (sdi.children() != null && !sdi.children().isEmpty()) {
                        cob.aload(5);
                        cob.invokeinterface(cdNodeStore, "getDocumentNode", MethodTypeDesc.of(ConstantDescs.CD_int));
                        cob.istore(6); // docNode in slot 6

                        cob.iconst_1();
                        cob.iconst_1();
                        cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(5); // loadedStore
                        cob.iload(6); // docNode
                        cob.aload(4); // serializer
                        cob.invokevirtual(thisClass, "sourceDocumentBody_" + sdiIdx, templateType);

                        cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    cob.return_();
                });

                clb.withMethodBody("sourceDocumentBody_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, sdi.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                            forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), currentMergeIndexMap, chunkManager, false);
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.return_();
                });
            }
        }
    }
}
