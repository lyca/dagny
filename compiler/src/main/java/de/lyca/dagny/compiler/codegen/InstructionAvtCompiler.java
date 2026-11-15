package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.*;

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

    static void emitLoadAvtOrConstant(CodeBuilder cob, StylesheetConstantPool constantPool,
                                      AttributeValueTemplate avt, String rawString, ClassDesc cdAvt) {
        if (avt != null) {
            BytecodeCompiler.emitLoadConstant(cob, constantPool.registerAvt(avt), cdAvt);
        } else if (rawString != null) {
            cob.loadConstant(rawString);
        } else {
            cob.aconst_null();
        }
    }

    static void emitAttribute(CodeBuilder cob, AttributeInstruction attr, InstructionAvtContext ctx) {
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

            ctx.emitChildren(cob, attr.children());
            // Restore real serializer
            cob.aload(savedSlot);
            cob.astore(4);

            // Pass arguments to attributeDynamic
            cob.aload(4); // serializer
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.loadConstant(ctx.thisClass().packageName().isEmpty() ? ctx.thisClass().displayName() : ctx.thisClass().packageName() + "." + ctx.thisClass().displayName());
            cob.loadConstant(attr.id());
            emitLoadAvtOrConstant(cob, ctx.constantPool(), attr.nameTemplate(), attr.nameAvt(), ctx.cdAvt());
            emitLoadAvtOrConstant(cob, ctx.constantPool(), attr.namespaceTemplate(), attr.namespaceAvt(), ctx.cdAvt());

            // Load recordedText as value
            if (attr.separatorTemplate() != null && attr.separatorTemplate().hasExpressions()) {
                cob.aload(2);
                cob.iload(3);
                BytecodeCompiler.emitLoadConstant(cob, ctx.constantPool().registerAvt(attr.separatorTemplate()), ctx.cdAvt());
                cob.invokestatic(ctx.cdHelper(), "evaluateAvt", MethodTypeDesc.of(ConstantDescs.CD_String, ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt()));
            } else {
                String sepVal = attr.separatorTemplate() != null ? attr.separatorTemplate().evaluateStatic() : attr.separator();
                cob.loadConstant(sepVal != null ? sepVal : "");
            }
            cob.aload(recorderSlot);
            cob.swap();
            cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));

            cob.invokestatic(ctx.cdHelper(), "attributeDynamic",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int,
                            ConstantDescs.CD_String, ConstantDescs.CD_int, ctx.cdAvt(), ctx.cdAvt(), ConstantDescs.CD_String));
        } else {
            cob.aload(4); // serializer
            cob.aload(2); // store
            cob.iload(3); // contextNode
            cob.loadConstant(ctx.thisClass().packageName().isEmpty() ? ctx.thisClass().displayName() : ctx.thisClass().packageName() + "." + ctx.thisClass().displayName());
            cob.loadConstant(attr.id());
            emitLoadAvtOrConstant(cob, ctx.constantPool(), attr.nameTemplate(), attr.nameAvt(), ctx.cdAvt());
            emitLoadAvtOrConstant(cob, ctx.constantPool(), attr.namespaceTemplate(), attr.namespaceAvt(), ctx.cdAvt());

            String selectVal = attr.select();
            if ((selectVal != null && !selectVal.isEmpty()) || attr.selectAst() != null) {
                cob.aload(2); // store
                cob.iload(3); // contextNode
                XPathNode selectAst = BytecodeCompiler.resolveAst(attr.selectAst(), selectVal, ctx.stylesheet());
                XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, ctx.constantPool(), 1, 2, 3);
                if (attr.separatorTemplate() != null && attr.separatorTemplate().hasExpressions()) {
                    cob.aload(2);
                    cob.iload(3);
                    BytecodeCompiler.emitLoadConstant(cob, ctx.constantPool().registerAvt(attr.separatorTemplate()), ctx.cdAvt());
                    cob.invokestatic(ctx.cdHelper(), "evaluateAvt", MethodTypeDesc.of(ConstantDescs.CD_String, ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt()));
                } else {
                    String sepVal = attr.separatorTemplate() != null ? attr.separatorTemplate().evaluateStatic() : attr.separator();
                    cob.loadConstant(sepVal != null ? sepVal : " ");
                }
                cob.invokestatic(ctx.cdHelper(), "evaluateString",
                        MethodTypeDesc.of(ConstantDescs.CD_String, ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdXPathNode(), ConstantDescs.CD_String));
            } else {
                cob.loadConstant("");
            }

            cob.invokestatic(ctx.cdHelper(), "attributeDynamic",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int,
                            ConstantDescs.CD_String, ConstantDescs.CD_int, ctx.cdAvt(), ctx.cdAvt(), ConstantDescs.CD_String));
        }
    }

    static void emitElement(CodeBuilder cob, ElementInstruction dynElem, InstructionAvtContext ctx) {
        cob.aload(4); // serializer
        cob.aload(2); // store
        cob.iload(3); // contextNode
        cob.loadConstant(ctx.thisClass().packageName().isEmpty() ? ctx.thisClass().displayName() : ctx.thisClass().packageName() + "." + ctx.thisClass().displayName());
        cob.loadConstant(dynElem.id());
        emitLoadAvtOrConstant(cob, ctx.constantPool(), dynElem.nameTemplate(), dynElem.nameAvt(), ctx.cdAvt());
        emitLoadAvtOrConstant(cob, ctx.constantPool(), dynElem.namespaceTemplate(), dynElem.namespaceAvt(), ctx.cdAvt());
        cob.invokestatic(ctx.cdHelper(), "startElementDynamic",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int,
                        ConstantDescs.CD_String, ConstantDescs.CD_int, ctx.cdAvt(), ctx.cdAvt()));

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
        cob.aload(2); // store
        cob.iload(3); // contextNode
        emitLoadAvtOrConstant(cob, ctx.constantPool(), nsInst.nameTemplate(), nsInst.nameAvt(), ctx.cdAvt());
        String selectExpr = nsInst.select();
        XPathNode selectAst = nsInst.selectAst();
        if (selectExpr != null || selectAst != null) {
            XPathNode resolved = BytecodeCompiler.resolveAst(selectAst, selectExpr, ctx.stylesheet());
            XPathBytecodeCompiler.emitXPathEvaluation(cob, resolved, ctx.constantPool(), 1, 2, 3);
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

            ctx.emitChildren(cob, nsInst.children());

            cob.aload(savedSlot);
            cob.astore(4);

            cob.aload(recorderSlot);
            cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
        } else {
            cob.aconst_null();
            cob.loadConstant("");
        }
        cob.aload(4); // serializer
        cob.invokestatic(ctx.cdHelper(), "emitNamespace",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt(), ctx.cdXPathNode(), ConstantDescs.CD_String, ctx.cdXmlSerializer()));
    }

    static void emitProcessingInstruction(CodeBuilder cob, ProcessingInstructionInstruction piInst, InstructionAvtContext ctx) {
        if (piInst.select() != null || piInst.selectAst() != null) {
            cob.aload(4); // serializer
            cob.aload(2); // store
            cob.iload(3); // contextNode
            emitLoadAvtOrConstant(cob, ctx.constantPool(), piInst.nameTemplate(), piInst.nameAvt(), ctx.cdAvt());
            cob.loadConstant("");
            XPathNode piSelect = BytecodeCompiler.resolveAst(piInst.selectAst(), piInst.select(), ctx.stylesheet());
            XPathBytecodeCompiler.emitXPathEvaluation(cob, piSelect, ctx.constantPool(), 1, 2, 3);
            cob.invokestatic(ctx.cdHelper(), "processingInstruction",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt(), ConstantDescs.CD_String, ctx.cdXPathNode()));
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
                emitLoadAvtOrConstant(cob, ctx.constantPool(), piInst.nameTemplate(), piInst.nameAvt(), ctx.cdAvt());
                cob.loadConstant(sb.toString());
                cob.aconst_null();
                cob.invokestatic(ctx.cdHelper(), "processingInstruction",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt(), ConstantDescs.CD_String, ctx.cdXPathNode()));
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
                emitLoadAvtOrConstant(cob, ctx.constantPool(), piInst.nameTemplate(), piInst.nameAvt(), ctx.cdAvt());
                cob.aload(recorderSlot);
                cob.loadConstant(" ");
                cob.invokevirtual(cdRecorder, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.aconst_null();
                cob.invokestatic(ctx.cdHelper(), "processingInstruction",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt(), ConstantDescs.CD_String, ctx.cdXPathNode()));
            }
        } else {
            cob.aload(4);
            cob.aload(2);
            cob.iload(3);
            emitLoadAvtOrConstant(cob, ctx.constantPool(), piInst.nameTemplate(), piInst.nameAvt(), ctx.cdAvt());
            cob.loadConstant("");
            cob.aconst_null();
            cob.invokestatic(ctx.cdHelper(), "processingInstruction",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt(), ConstantDescs.CD_String, ctx.cdXPathNode()));
        }
    }

    static void emitNumber(CodeBuilder cob, NumberInstruction num, InstructionAvtContext ctx, ClassDesc cdFormatRuntime) {
        cob.aload(4); // serializer
        cob.aload(2); // store
        cob.iload(3); // contextNode
        XPathNode valueAst = BytecodeCompiler.resolveAst(num.valueAst(), num.value(), ctx.stylesheet());
        if (valueAst != null) {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, valueAst, ctx.constantPool(), 1, 2, 3);
        } else {
            cob.aconst_null();
        }
        XPathNode selectAst = BytecodeCompiler.resolveAst(num.selectAst(), num.select(), ctx.stylesheet());
        if (selectAst != null) {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, ctx.constantPool(), 1, 2, 3);
        } else {
            cob.aconst_null();
        }
        cob.loadConstant(num.level() != null ? num.level() : "single");
        BytecodeCompiler.emitPatternNode(cob, ctx.constantPool(), BytecodeCompiler.resolvePatternAst(num.countAst(), num.count(), null, ctx.stylesheet()), ctx.cdXPathNode());
        BytecodeCompiler.emitPatternNode(cob, ctx.constantPool(), BytecodeCompiler.resolvePatternAst(num.fromAst(), num.from(), null, ctx.stylesheet()), ctx.cdXPathNode());
        emitLoadAvtOrConstant(cob, ctx.constantPool(), num.formatTemplate(), num.formatAvt() != null ? num.formatAvt() : "1", ctx.cdAvt());
        emitLoadAvtOrConstant(cob, ctx.constantPool(), num.langTemplate(), num.langAvt(), ctx.cdAvt());
        emitLoadAvtOrConstant(cob, ctx.constantPool(), num.letterValueTemplate(), num.letterValueAvt(), ctx.cdAvt());
        emitLoadAvtOrConstant(cob, ctx.constantPool(), num.ordinalTemplate(), num.ordinalAvt(), ctx.cdAvt());
        emitLoadAvtOrConstant(cob, ctx.constantPool(), num.startAtTemplate(), num.startAtAvt(), ctx.cdAvt());
        emitLoadAvtOrConstant(cob, ctx.constantPool(), num.groupingSeparatorTemplate(), num.groupingSeparatorAvt(), ctx.cdAvt());
        emitLoadAvtOrConstant(cob, ctx.constantPool(), num.groupingSizeTemplate(), num.groupingSizeAvt(), ctx.cdAvt());
        cob.loadConstant(num.backwardsCompatible() ? 1 : 0);
        cob.invokestatic(cdFormatRuntime, "executeNumber",
                MethodTypeDesc.of(ConstantDescs.CD_void,
                        ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int,
                        ctx.cdXPathNode(), ctx.cdXPathNode(), ConstantDescs.CD_String,
                        ctx.cdXPathNode(), ctx.cdXPathNode(),
                        ctx.cdAvt(), ctx.cdAvt(), ctx.cdAvt(),
                        ctx.cdAvt(), ctx.cdAvt(),
                        ctx.cdAvt(), ctx.cdAvt(),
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
                }, contentCatches -> contentCatches.catching(ClassDesc.of("de.lyca.dagny.runtime.error.XsltException"), contentCatch -> {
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
            tryBlock.aload(msgContentSlot);

            // Evaluate terminate AVT
            if (msg.terminateTemplate() != null && msg.terminateTemplate().hasExpressions()) {
                tryBlock.aload(2); // store
                tryBlock.iload(3); // contextNode
                BytecodeCompiler.emitLoadConstant(tryBlock, ctx.constantPool().registerAvt(msg.terminateTemplate()), ctx.cdAvt());
                tryBlock.invokestatic(ctx.cdHelper(), "evaluateAvt",
                        MethodTypeDesc.of(ConstantDescs.CD_String, ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt()));
            } else {
                String term = msg.terminateTemplate() != null ? msg.terminateTemplate().evaluateStatic() : msg.terminateAvt();
                tryBlock.loadConstant(term != null ? term : "no");
            }

            // Evaluate error-code AVT
            if (msg.errorCodeTemplate() != null && msg.errorCodeTemplate().hasExpressions()) {
                tryBlock.aload(2); // store
                tryBlock.iload(3); // contextNode
                BytecodeCompiler.emitLoadConstant(tryBlock, ctx.constantPool().registerAvt(msg.errorCodeTemplate()), ctx.cdAvt());
                tryBlock.invokestatic(ctx.cdHelper(), "evaluateAvt",
                        MethodTypeDesc.of(ConstantDescs.CD_String, ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt()));
            } else if (msg.errorCodeAvt() != null) {
                String err = msg.errorCodeTemplate() != null ? msg.errorCodeTemplate().evaluateStatic() : msg.errorCodeAvt();
                tryBlock.loadConstant(err != null ? err : "");
            } else {
                tryBlock.aconst_null();
            }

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

    static void emitResultDocument(CodeBuilder cob, ResultDocumentInstruction rd, InstructionAvtContext ctx, ClassDesc cdDocumentRuntime) {
        cob.aload(4); // current serializer
        cob.aload(2); // store
        cob.iload(3); // contextNode
        emitLoadAvtOrConstant(cob, ctx.constantPool(), rd.hrefTemplate(), rd.hrefAvt() != null ? rd.hrefAvt() : "", ctx.cdAvt());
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
        if (rd.itemSeparator() != null) cob.loadConstant(rd.itemSeparator()); else cob.aconst_null();
        if (rd.suppressIndentation() != null) cob.loadConstant(rd.suppressIndentation()); else cob.aconst_null();

        cob.invokestatic(cdDocumentRuntime, "pushResultDocument",
                MethodTypeDesc.of(ctx.cdXmlSerializer(), ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int,
                        ctx.cdAvt(), ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String));
        cob.astore(4); // replace slot 4 with target serializer

        if (rd.children() != null && !rd.children().isEmpty()) {
            ctx.emitChildren(cob, rd.children());
        }

        // Close result document and restore previous serializer
        cob.aload(4); // target serializer to close
        cob.aload(2); // store
        cob.iload(3); // contextNode
        emitLoadAvtOrConstant(cob, ctx.constantPool(), rd.hrefTemplate(), rd.hrefAvt() != null ? rd.hrefAvt() : "", ctx.cdAvt());
        cob.invokestatic(cdDocumentRuntime, "popResultDocument",
                MethodTypeDesc.of(ctx.cdXmlSerializer(), ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdAvt()));
        cob.astore(4); // restore previous serializer in slot 4
    }
}
