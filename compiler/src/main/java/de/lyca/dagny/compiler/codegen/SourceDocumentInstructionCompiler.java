// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;

import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassFile;
import java.lang.classfile.TypeKind;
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

    private static final ClassDesc CD_FRAGMENT_HELPER =
            ClassDesc.of("de.lyca.dagny.runtime.transform.SourceDocumentFragmentHelper");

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
            CompilationContext ctx,
            ChunkManager chunkManager
    ) {
        for (int i = 0; i < sourceDocumentList.size(); i++) {
            final int sdiIdx = i;
            SourceDocumentInstruction sdi = sourceDocumentList.get(i);
            boolean isStreamable = sdi.streamable() != null &&
                    ("yes".equalsIgnoreCase(sdi.streamable()) || "true".equalsIgnoreCase(sdi.streamable()) || "1".equals(sdi.streamable()));

            if (isStreamable) {
                clb.withMethodBody("sourceDocument_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    constantPool.locationTable().enterMethod("sourceDocument_" + sdiIdx);
                    constantPool.locationTable().emit(cob, sdi, stylesheet);
                    int hrefSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    int cursorSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    AvtBytecodeCompiler.emitAvtEvaluation(cob, sdi.hrefTemplate(), sdi.hrefAvt(), constantPool, 1, 2, 3);
                    cob.astore(hrefSlot);
                    cob.aload(hrefSlot);
                    cob.loadConstant(sdi.baseUri() != null ? sdi.baseUri() : "");
                    cob.aload(1); // controller
                    cob.invokestatic(cdStreamingSourceRuntime, "openCursor",
                            MethodTypeDesc.of(cdStaxStreamCursor, ConstantDescs.CD_String, ConstantDescs.CD_String, cdController));
                    cob.astore(cursorSlot);

                    cob.aload(1); // controller
                    cob.aload(cursorSlot); // cursor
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
                            int exSlot = catchBlock.allocateLocal(TypeKind.REFERENCE);
                            catchBlock.astore(exSlot);
                            catchBlock.aload(1); // controller
                            catchBlock.aload(cursorSlot); // cursor
                            catchBlock.invokestatic(cdStreamingSourceRuntime, "exitStream",
                                    MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdStaxStreamCursor));
                            catchBlock.aload(exSlot);
                            catchBlock.athrow();
                        }));
                    }

                    cob.aload(1); // controller
                    cob.aload(cursorSlot); // cursor
                    cob.invokestatic(cdStreamingSourceRuntime, "exitStream",
                                MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdStaxStreamCursor));

                    constantPool.locationTable().exitMethod();
                    cob.return_();
                });

                clb.withMethodBody("sourceDocumentStreamingBody_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    constantPool.locationTable().enterMethod("sourceDocumentStreamingBody_" + sdiIdx);
                    constantPool.locationTable().emit(cob, sdi, stylesheet);
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, sdi.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                            forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), ctx.mergeIndexMap(), chunkManager);
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    constantPool.locationTable().exitMethod();
                    cob.return_();
                });
            } else {
                clb.withMethodBody("sourceDocument_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    constantPool.locationTable().enterMethod("sourceDocument_" + sdiIdx);
                    constantPool.locationTable().emit(cob, sdi, stylesheet);
                    int hrefSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    int loadedStoreSlot = cob.allocateLocal(TypeKind.REFERENCE);
                    int docNodeSlot = cob.allocateLocal(TypeKind.INT);
                    AvtBytecodeCompiler.emitAvtEvaluation(cob, sdi.hrefTemplate(), sdi.hrefAvt(), constantPool, 1, 2, 3);
                    cob.astore(hrefSlot);
                    cob.aload(1); // controller
                    cob.aload(2); // store
                    cob.aload(hrefSlot);
                    cob.loadConstant(sdi.baseUri() != null ? sdi.baseUri() : "");
                    cob.invokestatic(CD_FRAGMENT_HELPER, "loadSourceDocumentResolved",
                            MethodTypeDesc.of(cdNodeStore, cdController, cdNodeStore, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    cob.astore(loadedStoreSlot);

                    cob.aload(1); // controller
                    cob.aload(loadedStoreSlot); // loadedStore
                    cob.loadConstant(sdi.useAccumulators() != null ? sdi.useAccumulators() : "");
                    cob.invokestatic(CD_FRAGMENT_HELPER, "applyUseAccumulators",
                            MethodTypeDesc.of(ConstantDescs.CD_void, cdController, cdNodeStore, ConstantDescs.CD_String));

                    if (sdi.children() != null && !sdi.children().isEmpty()) {
                        cob.aload(loadedStoreSlot);
                        cob.aload(hrefSlot);
                        cob.invokestatic(CD_FRAGMENT_HELPER, "resolveStartNode",
                                MethodTypeDesc.of(ConstantDescs.CD_int, cdNodeStore, ConstantDescs.CD_String));
                        cob.istore(docNodeSlot);

                        cob.iconst_1();
                        cob.iconst_1();
                        cob.invokestatic(cdHelper, "pushIteration", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, ConstantDescs.CD_int));

                        cob.aload(0); // this
                        cob.aload(1); // controller
                        cob.aload(loadedStoreSlot);
                        cob.iload(docNodeSlot);
                        cob.aload(4); // serializer
                        cob.invokevirtual(thisClass, "sourceDocumentBody_" + sdiIdx, templateType);

                        cob.invokestatic(cdHelper, "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));
                    }
                    constantPool.locationTable().exitMethod();
                    cob.return_();
                });

                clb.withMethodBody("sourceDocumentBody_" + sdiIdx, templateType, ClassFile.ACC_PUBLIC, cob -> {
                    constantPool.locationTable().enterMethod("sourceDocumentBody_" + sdiIdx);
                    constantPool.locationTable().emit(cob, sdi, stylesheet);
                    cob.invokestatic(cdHelper, "enterFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.aload(1);
                    cob.invokevirtual(cdController, "pushScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    emitInstructions(cob, thisClass, sdi.children(), cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                            forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap, analyzeStringType,
                            sourceDocumentIndexMap, namedTemplateMethodMap, stylesheet.defaultMode(), ctx.mergeIndexMap(), chunkManager);
                    cob.aload(1);
                    cob.invokevirtual(cdController, "popScope", MethodTypeDesc.of(ConstantDescs.CD_void));
                    cob.invokestatic(cdHelper, "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
                    constantPool.locationTable().exitMethod();
                    cob.return_();
                });
            }
        }
    }
}
