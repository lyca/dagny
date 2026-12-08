// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MessageInstruction;
import de.lyca.dagny.compiler.xslt.model.NamespaceInstruction;
import de.lyca.dagny.compiler.xslt.model.NumberInstruction;
import de.lyca.dagny.compiler.xslt.model.ProcessingInstructionInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Map;

/**
 * Handles bytecode emission for instructions with Attribute Value Templates (AVTs):
 * xsl:attribute, xsl:element, xsl:namespace, xsl:processing-instruction, xsl:number,
 * xsl:message, and xsl:result-document.
 */
final class InstructionAvtCompiler {

    private InstructionAvtCompiler() {}

    record InstructionAvtContext(
            ClassDesc thisClass,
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
        void emitChildren(CodeBuilder cob, List<XsltInstruction> children) {
            InstructionBytecodeCompiler.emitInstructions(
                    cob, thisClass, children, cdController, cdNodeStore, cdXmlSerializer,
                    cdCharSequence, cdHelper, cdXPathNode, cdAvt, constantPool, stylesheet,
                    forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                    analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode,
                    currentMergeIndexMap, chunkManager
            );
        }
    }

    private static int emitAvtToSlot(CodeBuilder cob, AttributeValueTemplate avt, String rawFallback, InstructionAvtContext ctx) {
        int slot = cob.allocateLocal(TypeKind.REFERENCE);
        AvtBytecodeCompiler.emitAvtEvaluation(cob, avt, rawFallback, ctx.constantPool(), 1, 2, 3);
        cob.astore(slot);
        return slot;
    }

    private static int emitNullableAvtToSlot(CodeBuilder cob, AttributeValueTemplate avt, String rawFallback, InstructionAvtContext ctx) {
        int slot = cob.allocateLocal(TypeKind.REFERENCE);
        AvtBytecodeCompiler.emitNullableAvtEvaluation(cob, avt, rawFallback, ctx.constantPool(), 1, 2, 3);
        cob.astore(slot);
        return slot;
    }

    static void emitAttribute(CodeBuilder cob, AttributeInstruction attr, InstructionAvtContext ctx) {
        int nameSlot = emitAvtToSlot(cob, attr.nameTemplate(), attr.nameAvt(), ctx);
        int nsSlot = emitNullableAvtToSlot(cob, attr.namespaceTemplate(), attr.namespaceAvt(), ctx);
        String className = ctx.thisClass().packageName().isEmpty() ? ctx.thisClass().displayName() : ctx.thisClass().packageName() + "." + ctx.thisClass().displayName();

        int valSlot = cob.allocateLocal(TypeKind.REFERENCE);
        if (attr.select() == null && attr.children() != null && !attr.children().isEmpty()) {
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

            ctx.emitChildren(cob, attr.children());
            cob.aload(savedSlot);
            cob.astore(4);

            int sepSlot = emitAvtToSlot(cob, attr.separatorTemplate(), attr.separator() != null ? attr.separator() : "", ctx);
            cob.aload(recorderSlot);
            cob.aload(sepSlot);
            cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
            cob.astore(valSlot);
        } else {
            String selectVal = attr.select();
            if ((selectVal != null && !selectVal.isEmpty()) || attr.selectAst() != null) {
                XPathNode selectAst = BytecodeCompiler.resolveAst(attr.selectAst(), selectVal, ctx.stylesheet());
                int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
                XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, ctx.constantPool(), 1, 2, 3);
                cob.astore(seqSlot);
                int sepSlot = emitAvtToSlot(cob, attr.separatorTemplate(), attr.separator() != null ? attr.separator() : " ", ctx);
                cob.aload(seqSlot);
                cob.aload(sepSlot);
                cob.invokestatic(ctx.cdHelper(), "constructSimpleContent",
                        MethodTypeDesc.of(ConstantDescs.CD_String, XPathBytecodeCompiler.CD_SEQUENCE, ConstantDescs.CD_String));
                cob.astore(valSlot);
            } else {
                cob.loadConstant("");
                cob.astore(valSlot);
            }
        }
        cob.aload(4);
        cob.aload(2);
        cob.iload(3);
        cob.loadConstant(className);
        cob.loadConstant(attr.id());
        cob.aload(nameSlot);
        cob.aload(nsSlot);
        cob.aload(valSlot);
        cob.invokestatic(ctx.cdHelper(), "attributeDynamicResolved",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int,
                        ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
    }

    static void emitElement(CodeBuilder cob, ElementInstruction dynElem, InstructionAvtContext ctx) {
        int nameSlot = emitAvtToSlot(cob, dynElem.nameTemplate(), dynElem.nameAvt(), ctx);
        int nsSlot = emitNullableAvtToSlot(cob, dynElem.namespaceTemplate(), dynElem.namespaceAvt(), ctx);
        cob.aload(4); // serializer
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.loadConstant(ctx.thisClass().packageName().isEmpty() ? ctx.thisClass().displayName() : ctx.thisClass().packageName() + "." + ctx.thisClass().displayName());
        cob.loadConstant(dynElem.id());
        cob.aload(nameSlot);
        cob.aload(nsSlot);
        cob.invokestatic(ctx.cdHelper(), "startElementDynamicResolved",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int,
                        ConstantDescs.CD_String, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
        if (!dynElem.inheritNamespaces()) {
            cob.aload(4).iconst_0().invokevirtual(ctx.cdXmlSerializer(), "setCurrentElementInheritNamespaces", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
        }

        if (dynElem.useAttributeSets() != null && !dynElem.useAttributeSets().isEmpty()) {
            cob.loadConstant(ctx.thisClass().packageName().isEmpty() ? ctx.thisClass().displayName() : ctx.thisClass().packageName() + "." + ctx.thisClass().displayName());
            cob.aload(2); // store
            cob.iload(3); // contextNode
            BytecodeCompiler.emitStringArray(cob, dynElem.useAttributeSets());
            cob.aload(4); // serializer
            cob.invokestatic(ctx.cdHelper(), "applyAttributeSets",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), ctx.cdXmlSerializer()));
        }

        ctx.emitChildren(cob, dynElem.children());

        cob.aload(4); // serializer
        cob.invokevirtual(ctx.cdXmlSerializer(), "endElement", MethodTypeDesc.of(ConstantDescs.CD_void));
    }

    static void emitNamespace(CodeBuilder cob, NamespaceInstruction nsInst, InstructionAvtContext ctx) {
        int prefixSlot = emitAvtToSlot(cob, nsInst.nameTemplate(), nsInst.nameAvt(), ctx);
        String selectExpr = nsInst.select();
        XPathNode selectAst = nsInst.selectAst();
        if (selectExpr != null || selectAst != null) {
            XPathNode resolved = BytecodeCompiler.resolveAst(selectAst, selectExpr, ctx.stylesheet());
            int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitXPathEvaluation(cob, resolved, ctx.constantPool(), 1, 2, 3);
            cob.astore(seqSlot);
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.aload(prefixSlot);
            cob.aload(seqSlot);
            cob.loadConstant("");
        } else if (nsInst.children() != null && !nsInst.children().isEmpty()) {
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

            ctx.emitChildren(cob, nsInst.children());

            cob.aload(savedSlot);
            cob.astore(4);

            int textSlot = cob.allocateLocal(TypeKind.REFERENCE);
            cob.aload(recorderSlot);
            cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
            cob.astore(textSlot);
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.aload(prefixSlot);
            cob.aconst_null();
            cob.aload(textSlot);
        } else {
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.aload(prefixSlot);
            cob.aconst_null();
            cob.loadConstant("");
        }
        cob.aload(4); // serializer
        cob.invokestatic(ctx.cdHelper(), "emitNamespaceResolved",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String, ctx.cdXPathNode(), ConstantDescs.CD_String, ctx.cdXmlSerializer()));
    }

    static void emitProcessingInstruction(CodeBuilder cob, ProcessingInstructionInstruction piInst, InstructionAvtContext ctx) {
        int targetSlot = emitAvtToSlot(cob, piInst.nameTemplate(), piInst.nameAvt(), ctx);
        MethodTypeDesc piResolvedDesc = MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String, ctx.cdXPathNode());
        if (piInst.select() != null || piInst.selectAst() != null) {
            XPathNode piSelect = BytecodeCompiler.resolveAst(piInst.selectAst(), piInst.select(), ctx.stylesheet());
            int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitXPathEvaluation(cob, piSelect, ctx.constantPool(), 1, 2, 3);
            cob.astore(seqSlot);
            cob.aload(4); // serializer
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.aload(targetSlot);
            cob.loadConstant("");
            cob.aload(seqSlot);
            cob.invokestatic(ctx.cdHelper(), "processingInstructionResolved", piResolvedDesc);
        } else if (piInst.children() != null && !piInst.children().isEmpty()) {
            boolean allStatic = piInst.children().stream().allMatch(BytecodeCompiler::isTrulyStatic);
            if (allStatic) {
                StringBuilder sb = new StringBuilder();
                for (XsltInstruction c : piInst.children()) {
                    if (c instanceof LiteralText lt) sb.append(lt.text());
                    else if (c instanceof TextInstruction ti) sb.append(ti.text());
                }
                cob.aload(4); // serializer
                cob.aload(2); // store
                cob.iload(3); // contextNode
                cob.aload(targetSlot);
                cob.loadConstant(sb.toString());
                cob.aconst_null();
                cob.invokestatic(ctx.cdHelper(), "processingInstructionResolved", piResolvedDesc);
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

                ctx.emitChildren(cob, piInst.children());

                cob.aload(savedSlot);
                cob.astore(4);

                cob.aload(4);
                cob.aload(2);
                cob.iload(3);
                cob.aload(targetSlot);
                cob.aload(recorderSlot);
                cob.loadConstant(" ");
                cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.aconst_null();
                cob.invokestatic(ctx.cdHelper(), "processingInstructionResolved", piResolvedDesc);
            }
        } else {
            cob.aload(4);
            cob.aload(2);
            cob.iload(3);
            cob.aload(targetSlot);
            cob.loadConstant("");
            cob.aconst_null();
            cob.invokestatic(ctx.cdHelper(), "processingInstructionResolved", piResolvedDesc);
        }
    }

    static void emitNumber(CodeBuilder cob, NumberInstruction num, InstructionAvtContext ctx, ClassDesc cdFormatRuntime) {
        int valueSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathNode valueAst = BytecodeCompiler.resolveAst(num.valueAst(), num.value(), ctx.stylesheet());
        if (valueAst != null) {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, valueAst, ctx.constantPool(), 1, 2, 3);
        } else {
            cob.aconst_null();
        }
        cob.astore(valueSlot);

        int selectSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathNode selectAst = BytecodeCompiler.resolveAst(num.selectAst(), num.select(), ctx.stylesheet());
        if (selectAst != null) {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, ctx.constantPool(), 1, 2, 3);
        } else {
            cob.aconst_null();
        }
        cob.astore(selectSlot);

        int formatSlot = emitAvtToSlot(cob, num.formatTemplate(), num.formatAvt() != null ? num.formatAvt() : "1", ctx);
        int langSlot = emitNullableAvtToSlot(cob, num.langTemplate(), num.langAvt(), ctx);
        int letterValueSlot = emitNullableAvtToSlot(cob, num.letterValueTemplate(), num.letterValueAvt(), ctx);
        int ordinalSlot = emitNullableAvtToSlot(cob, num.ordinalTemplate(), num.ordinalAvt(), ctx);
        int startAtSlot = emitNullableAvtToSlot(cob, num.startAtTemplate(), num.startAtAvt(), ctx);
        int groupSepSlot = emitNullableAvtToSlot(cob, num.groupingSeparatorTemplate(), num.groupingSeparatorAvt(), ctx);
        int groupSizeSlot = emitNullableAvtToSlot(cob, num.groupingSizeTemplate(), num.groupingSizeAvt(), ctx);

        cob.aload(4); // serializer
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.aload(valueSlot);
        cob.aload(selectSlot);
        cob.loadConstant(num.level() != null ? num.level() : "single");
        AuxExprPatternBytecodeCompiler.emitCompiledPatternRef(cob, ctx.constantPool(), num, 0,
                BytecodeCompiler.resolvePatternAst(num.countAst(), num.count(), null, ctx.stylesheet()), ctx.cdXPathNode());
        AuxExprPatternBytecodeCompiler.emitCompiledPatternRef(cob, ctx.constantPool(), num, 1,
                BytecodeCompiler.resolvePatternAst(num.fromAst(), num.from(), null, ctx.stylesheet()), ctx.cdXPathNode());
        cob.aload(formatSlot);
        cob.aload(langSlot);
        cob.aload(letterValueSlot);
        cob.aload(ordinalSlot);
        cob.aload(startAtSlot);
        cob.aload(groupSepSlot);
        cob.aload(groupSizeSlot);
        cob.loadConstant(num.backwardsCompatible() ? 1 : 0);
        cob.invokestatic(cdFormatRuntime, "executeNumberResolved",
                MethodTypeDesc.of(ConstantDescs.CD_void,
                        ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int,
                        ctx.cdXPathNode(), ctx.cdXPathNode(), ConstantDescs.CD_String,
                        ctx.cdXPathNode(), ctx.cdXPathNode(),
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_boolean));
    }

    static void emitMessage(CodeBuilder cob, MessageInstruction msg, InstructionAvtContext ctx) {
        cob.invokestatic(ctx.cdHelper(), "enterMessage", MethodTypeDesc.of(ConstantDescs.CD_void));

        cob.trying(tryBlock -> {
            boolean hasSelect = msg.select() != null || msg.selectAst() != null;
            boolean hasBody = msg.body() != null && !msg.body().isEmpty();
            int msgContentSlot = tryBlock.allocateLocal(TypeKind.REFERENCE);

            if (hasSelect || hasBody) {
                int savedSerSlot = tryBlock.allocateLocal(TypeKind.REFERENCE);
                tryBlock.aload(4);
                tryBlock.astore(savedSerSlot);

                tryBlock.trying(contentTry -> {
                    int selectStrSlot = contentTry.allocateLocal(TypeKind.REFERENCE);
                    int bodyStrSlot = contentTry.allocateLocal(TypeKind.REFERENCE);
                    // Evaluate select string
                    if (hasSelect) {
                        contentTry.aload(2); // store
                        contentTry.iload(3); // contextNode
                        XPathNode msgSelect = BytecodeCompiler.resolveAst(msg.selectAst(), msg.select(), ctx.stylesheet());
                        XPathBytecodeCompiler.emitXPathEvaluation(contentTry, msgSelect, ctx.constantPool(), 1, 2, 3);
                        contentTry.invokestatic(ctx.cdHelper(), "evaluateMessage",
                                MethodTypeDesc.of(ConstantDescs.CD_String, ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdXPathNode()));
                    } else {
                        contentTry.aconst_null();
                    }
                    contentTry.astore(selectStrSlot);

                    // Evaluate body string
                    if (hasBody) {
                        boolean simpleText = msg.body().stream().allMatch(child ->
                                BytecodeCompiler.isTrulyStatic(child) || child instanceof ValueOfInstruction);
                        if (simpleText) {
                            contentTry.new_(ClassDesc.of("java.lang.StringBuilder"));
                            contentTry.dup();
                            contentTry.invokespecial(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.INIT_NAME, MethodTypeDesc.of(ConstantDescs.CD_void));
                            for (XsltInstruction child : msg.body()) {
                                if (child instanceof LiteralText lt) {
                                    contentTry.loadConstant(lt.text());
                                    contentTry.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                                            MethodTypeDesc.of(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.CD_String));
                                } else if (child instanceof TextInstruction ti) {
                                    contentTry.loadConstant(ti.text());
                                    contentTry.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                                            MethodTypeDesc.of(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.CD_String));
                                } else if (child instanceof ValueOfInstruction val) {
                                    contentTry.aload(2); // store
                                    contentTry.iload(3); // contextNode
                                    XPathNode valSelect = BytecodeCompiler.resolveAst(val.selectAst(), val.select() != null ? val.select() : ".", ctx.stylesheet());
                                    XPathBytecodeCompiler.emitXPathEvaluation(contentTry, valSelect, ctx.constantPool(), 1, 2, 3);
                                    contentTry.invokestatic(ctx.cdHelper(), "evaluateMessage",
                                            MethodTypeDesc.of(ConstantDescs.CD_String, ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdXPathNode()));
                                    contentTry.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "append",
                                            MethodTypeDesc.of(ClassDesc.of("java.lang.StringBuilder"), ConstantDescs.CD_String));
                                }
                            }
                            contentTry.invokevirtual(ClassDesc.of("java.lang.StringBuilder"), "toString",
                                    MethodTypeDesc.of(ConstantDescs.CD_String));
                        } else {
                            int recorderSlot = contentTry.allocateLocal(TypeKind.REFERENCE);

                            ClassDesc cdRecorder = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");
                            contentTry.new_(cdRecorder);
                            contentTry.dup();
                            contentTry.invokespecial(cdRecorder, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                            contentTry.dup();
                            contentTry.astore(recorderSlot);
                            contentTry.astore(4);

                            ctx.emitChildren(contentTry, msg.body());

                            contentTry.aload(savedSerSlot);
                            contentTry.astore(4);

                            contentTry.aload(recorderSlot);
                            contentTry.invokevirtual(cdRecorder, "recordedMessageContent", MethodTypeDesc.of(ConstantDescs.CD_String));
                        }
                    } else {
                        contentTry.aconst_null();
                    }
                    contentTry.astore(bodyStrSlot);

                    contentTry.aload(selectStrSlot);
                    contentTry.aload(bodyStrSlot);
                    contentTry.invokestatic(ctx.cdHelper(), "combineMessage",
                            MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
                    contentTry.astore(msgContentSlot);
                }, contentCatches -> contentCatches.catching(ClassDesc.of("de.lyca.dagny.runtime.error.XPathException"), contentCatch -> {
                    contentCatch.pop();
                    contentCatch.aload(savedSerSlot);
                    contentCatch.astore(4);
                    contentCatch.loadConstant("");
                    contentCatch.astore(msgContentSlot);
                }));
            } else {
                tryBlock.loadConstant("");
                tryBlock.astore(msgContentSlot);
            }
            int termSlot = emitAvtToSlot(tryBlock, msg.terminateTemplate(), msg.terminateAvt() != null ? msg.terminateAvt() : "no", ctx);
            int errCodeSlot = emitNullableAvtToSlot(tryBlock, msg.errorCodeTemplate(), msg.errorCodeAvt(), ctx);
            tryBlock.aload(msgContentSlot);
            tryBlock.aload(termSlot);
            tryBlock.aload(errCodeSlot);
            tryBlock.invokestatic(ctx.cdHelper(), "emitMessage",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
        }, catches -> catches.catchingAll(catchBlock -> {
            int exSlot = catchBlock.allocateLocal(TypeKind.REFERENCE);
            catchBlock.astore(exSlot);
            catchBlock.invokestatic(ctx.cdHelper(), "exitMessage", MethodTypeDesc.of(ConstantDescs.CD_void));
            catchBlock.aload(exSlot);
            catchBlock.athrow();
        }));
        cob.invokestatic(ctx.cdHelper(), "exitMessage", MethodTypeDesc.of(ConstantDescs.CD_void));
    }

    private static int emitRdOption(CodeBuilder cob, ResultDocumentInstruction rd, String key, String raw, InstructionAvtContext ctx) {
        AttributeValueTemplate tpl = rd.optionTemplates() != null ? rd.optionTemplates().get(key) : null;
        return emitNullableAvtToSlot(cob, tpl, raw, ctx);
    }

    static void emitResultDocument(CodeBuilder cob, ResultDocumentInstruction rd, InstructionAvtContext ctx, ClassDesc cdDocumentRuntime) {
        int hrefSlot = emitAvtToSlot(cob, rd.hrefTemplate(), rd.hrefAvt() != null ? rd.hrefAvt() : "", ctx);
        int formatSlot = emitRdOption(cob, rd, "format", rd.format(), ctx);
        int methodSlot = emitRdOption(cob, rd, "method", rd.method(), ctx);
        int indentSlot = emitRdOption(cob, rd, "indent", rd.indent(), ctx);
        int omitXmlSlot = emitRdOption(cob, rd, "omit-xml-declaration", rd.omitXmlDeclaration(), ctx);
        int encSlot = emitRdOption(cob, rd, "encoding", rd.encoding(), ctx);
        int bomSlot = emitRdOption(cob, rd, "byte-order-mark", rd.byteOrderMark(), ctx);
        int cdataSlot = emitRdOption(cob, rd, "cdata-section-elements", rd.cdataSectionElements(), ctx);
        int docPubSlot = emitRdOption(cob, rd, "doctype-public", rd.doctypePublic(), ctx);
        int docSysSlot = emitRdOption(cob, rd, "doctype-system", rd.doctypeSystem(), ctx);
        int mediaSlot = emitRdOption(cob, rd, "media-type", rd.mediaType(), ctx);
        int standaloneSlot = emitRdOption(cob, rd, "standalone", rd.standalone(), ctx);
        int outVerSlot = emitRdOption(cob, rd, "output-version", rd.outputVersion(), ctx);
        int htmlVerSlot = emitRdOption(cob, rd, "html-version", rd.htmlVersion(), ctx);
        int allowDupSlot = emitRdOption(cob, rd, "allow-duplicate-names", rd.allowDuplicateNames(), ctx);
        int undeclSlot = emitRdOption(cob, rd, "undeclare-prefixes", rd.undeclarePrefixes(), ctx);
        int normSlot = emitRdOption(cob, rd, "normalization-form", rd.normalizationForm(), ctx);
        int escUriSlot = emitRdOption(cob, rd, "escape-uri-attributes", rd.escapeUriAttributes(), ctx);
        int incCtSlot = emitRdOption(cob, rd, "include-content-type", rd.includeContentType(), ctx);
        int itemSepSlot = emitRdOption(cob, rd, "item-separator", rd.itemSeparator(), ctx);
        int suppIndSlot = emitRdOption(cob, rd, "suppress-indentation", rd.suppressIndentation(), ctx);
        int paramDocSlot = emitRdOption(cob, rd, "parameter-document", rd.parameterDocument(), ctx);
        int buildTreeSlot = emitRdOption(cob, rd, "build-tree", rd.buildTree(), ctx);
        int jsonNodeMethodSlot = emitRdOption(cob, rd, "json-node-output-method", rd.jsonNodeOutputMethod(), ctx);

        cob.aload(1); // controller
        cob.aload(4); // current serializer
        cob.aload(hrefSlot);
        cob.aload(formatSlot); cob.aload(methodSlot); cob.aload(indentSlot); cob.aload(omitXmlSlot);
        cob.aload(encSlot); cob.aload(bomSlot); cob.aload(cdataSlot); cob.aload(docPubSlot);
        cob.aload(docSysSlot); cob.aload(mediaSlot); cob.aload(standaloneSlot); cob.aload(outVerSlot);
        if (rd.useCharacterMaps() != null) cob.loadConstant(rd.useCharacterMaps()); else cob.aconst_null();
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
        cob.aload(htmlVerSlot); cob.aload(allowDupSlot); cob.aload(undeclSlot); cob.aload(normSlot);
        cob.aload(escUriSlot); cob.aload(incCtSlot); cob.aload(itemSepSlot); cob.aload(suppIndSlot);
        cob.iconst_4();
        cob.anewarray(ConstantDescs.CD_String);
        cob.dup(); cob.iconst_0(); cob.aload(paramDocSlot); cob.aastore();
        cob.dup(); cob.iconst_1(); cob.aload(buildTreeSlot); cob.aastore();
        cob.dup(); cob.iconst_2(); cob.aload(jsonNodeMethodSlot); cob.aastore();
        cob.dup(); cob.iconst_3();
        if (rd.baseUri() != null) cob.loadConstant(rd.baseUri()); else cob.aconst_null();
        cob.aastore();

        cob.invokestatic(cdDocumentRuntime, "pushResultDocumentResolved",
                MethodTypeDesc.of(ctx.cdXmlSerializer(), ctx.cdController(), ctx.cdXmlSerializer(),
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String.arrayType()));
        cob.astore(4); // replace slot 4 with target serializer

        if (rd.children() != null && !rd.children().isEmpty()) {
            ctx.emitChildren(cob, rd.children());
        }

        // Close result document and restore previous serializer
        cob.aload(1); // controller
        cob.aload(4); // target serializer to close
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.aconst_null();
        cob.invokestatic(cdDocumentRuntime, "popResultDocument",
                MethodTypeDesc.of(ctx.cdXmlSerializer(), ctx.cdController(), ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt()));
        cob.astore(4); // restore previous serializer in slot 4
    }
}
