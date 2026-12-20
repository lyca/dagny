// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.codegen.InstructionBytecodeCompiler.InstructionContext;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.CommentInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyOfInstruction;
import de.lyca.dagny.compiler.xslt.model.DocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Map;

final class LiteralAndCopyInstructionCompiler {
    private static final ClassDesc CD_SEQUENCE = XPathBytecodeCompiler.CD_SEQUENCE;
    private static final ClassDesc CD_COPY_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime");
    private static final ClassDesc CD_RECORDER = ClassDesc.of("de.lyca.dagny.runtime.serializer.RecordingXmlSerializer");

    private LiteralAndCopyInstructionCompiler() {}

    static void emitDocument(CodeBuilder cob, DocumentInstruction docInst, InstructionContext ctx) {
        int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
        cob.aload(4);
        cob.astore(oldSer);
        cob.invokestatic(ctx.cdHelper(), "createCaptureSerializer", MethodTypeDesc.of(ctx.cdXmlSerializer()));
        cob.astore(4);
        ctx.emitInstructions(cob, docInst.children());
        cob.invokestatic(ctx.cdHelper(), "exitTemporaryOutputState", MethodTypeDesc.of(ConstantDescs.CD_void));
        cob.aload(4);
        cob.aload(oldSer);
        cob.invokestatic(ctx.cdHelper(), "emitCapturedDocument",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdXmlSerializer()));
        cob.aload(oldSer);
        cob.astore(4);
    }

    static void emitSequence(CodeBuilder cob, SequenceInstruction seq, InstructionContext ctx) {
        if (seq.select() != null || seq.selectAst() != null) {
            cob.aload(2); // store
            cob.iload(3); // contextNode
            XPathBytecodeCompiler.emitXPathEvaluation(
                    cob, BytecodeCompiler.resolveAst(seq.selectAst(), seq.select(), ctx.stylesheet()), ctx.constantPool(), 1, 2, 3);
            cob.aload(4); // serializer
            cob.invokestatic(CD_COPY_RUNTIME, "sequence",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_Object, ctx.cdXmlSerializer()));
        }
        if (seq.children() != null && !seq.children().isEmpty()) {
            ctx.emitInstructions(cob, seq.children());
        }
    }

    static void emitLiteralResultElement(CodeBuilder cob, LiteralResultElement elem, InstructionContext ctx) {
        StylesheetConstantPool pool = ctx.constantPool();
        if (elem.backwardsCompatible() != null) {
            cob.loadConstant(elem.backwardsCompatible() ? 1 : 0);
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_PUSH_BC);
        }
        if (elem.baseUri() != null) {
            CodegenPoolCache.loadString(cob, pool, elem.baseUri());
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_PUSH_BASE_URI);
        }
        cob.aload(4);
        CodegenPoolCache.loadString(cob, pool, elem.prefix() != null ? elem.prefix() : "");
        CodegenPoolCache.loadString(cob, pool, elem.localName());
        CodegenPoolCache.loadString(cob, pool, elem.uri() != null ? elem.uri() : "");
        CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.XML_START_ELEMENT);
        if (!elem.inheritNamespaces()) {
            cob.aload(4).iconst_0();
            CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.XML_SET_INHERIT_NS);
        }

        if (elem.uri() != null && !elem.uri().isEmpty() && elem.inScopeNamespaces() == null) {
            cob.aload(4);
            CodegenPoolCache.loadString(cob, pool, elem.prefix() != null ? elem.prefix() : "");
            CodegenPoolCache.loadString(cob, pool, elem.uri());
            CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.XML_NAMESPACE);
        }
        if (elem.inScopeNamespaces() != null) {
            for (Map.Entry<String, String> nsEntry : elem.inScopeNamespaces().entrySet()) {
                String p = nsEntry.getKey();
                String u = nsEntry.getValue();
                if (!"xml".equals(p) && !"xmlns".equals(p)) {
                    cob.aload(4);
                    CodegenPoolCache.loadString(cob, pool, p != null ? p : "");
                    CodegenPoolCache.loadString(cob, pool, u != null ? u : "");
                    CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.XML_NAMESPACE);
                }
            }
        }

        if (elem.useAttributeSets() != null && !elem.useAttributeSets().isEmpty()) {
            ClassDesc tc = ctx.thisClass();
            CodegenPoolCache.loadString(cob, pool, tc.packageName().isEmpty() ? tc.displayName() : tc.packageName() + "." + tc.displayName());
            cob.aload(2);
            cob.iload(3);
            BytecodeCompiler.emitStringArray(cob, elem.useAttributeSets());
            cob.aload(4);
            cob.invokestatic(ctx.cdHelper(), "applyAttributeSets",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), ctx.cdXmlSerializer()));
        }

        for (var attr : elem.attributes().entrySet()) {
            AttributeValueTemplate avt = attr.getValue();
            if (avt == null || !avt.hasExpressions()) {
                cob.aload(4);
                CodegenPoolCache.loadString(cob, pool, attr.getKey());
                AvtBytecodeCompiler.emitAvtEvaluation(cob, avt, null, pool, 1, 2, 3);
                CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.XML_ATTRIBUTE_STRING);
            } else {
                int valSlot = cob.allocateLocal(TypeKind.REFERENCE);
                if (XPathFastPathCompiler.tryEmitFastAvtCharSequence(cob, avt, pool, 1, 2, 3)) {
                    cob.astore(valSlot);
                    cob.aload(4);
                    CodegenPoolCache.loadString(cob, pool, attr.getKey());
                    cob.aload(valSlot);
                    CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.XML_ATTRIBUTE_CHAR_SEQ);
                } else {
                    AvtBytecodeCompiler.emitAvtEvaluation(cob, avt, null, pool, 1, 2, 3);
                    cob.astore(valSlot);
                    cob.aload(4);
                    CodegenPoolCache.loadString(cob, pool, attr.getKey());
                    cob.aload(valSlot);
                    CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.XML_ATTRIBUTE_STRING);
                }
            }
        }

        if (elem.defaultCollation() != null) {
            CodegenPoolCache.loadString(cob, pool, elem.defaultCollation());
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_PUSH_COLLATION);
        }
        ctx.emitInstructions(cob, elem.children());
        if (elem.defaultCollation() != null) {
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_POP_COLLATION);
        }

        cob.aload(4);
        CodegenPoolCache.loadString(cob, pool, elem.prefix() != null ? elem.prefix() : "");
        CodegenPoolCache.loadString(cob, pool, elem.localName());
        CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.XML_END_ELEMENT);
        if (elem.baseUri() != null) {
            CodegenPoolCache.loadString(cob, pool, elem.baseUri());
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_POP_BASE_URI);
        }
        if (elem.backwardsCompatible() != null) {
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_POP_BC);
        }
    }

    static void emitCopy(CodeBuilder cob, CopyInstruction copyInst, InstructionContext ctx) {
        Label skipCopyChildrenLabel = cob.newLabel();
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

            cob.aload(2);
            cob.iload(3);
            XPathNode copySelectAst = BytecodeCompiler.resolveAst(copyInst.selectAst(), copyInst.select(), ctx.stylesheet());
            XPathBytecodeCompiler.emitXPathEvaluation(cob, copySelectAst, ctx.constantPool(), 1, 2, 3);
            cob.loadConstant(copyInst.copyNamespaces() ? 1 : 0);
            cob.aload(4);
            cob.invokestatic(CD_COPY_RUNTIME, "copyStartSelect",
                    MethodTypeDesc.of(cdCopyContext, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_boolean, ctx.cdXmlSerializer()));
            cob.dup();
            cob.astore(copyContextSlot);
            cob.ifnull(skipCopyChildrenLabel);

            cob.aload(copyContextSlot);
            cob.invokevirtual(cdCopyContext, "store", MethodTypeDesc.of(ctx.cdNodeStore()));
            cob.astore(2);
            cob.aload(copyContextSlot);
            cob.invokevirtual(cdCopyContext, "contextNode", MethodTypeDesc.of(ConstantDescs.CD_int));
            cob.istore(3);
        } else {
            cob.aload(2);
            cob.iload(3);
            cob.aconst_null();
            cob.loadConstant(copyInst.copyNamespaces() ? 1 : 0);
            cob.aload(4);
            cob.invokestatic(CD_COPY_RUNTIME, "copyStart",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_boolean, ctx.cdXmlSerializer()));
            cob.ifeq(skipCopyChildrenLabel);
        }

        if (!copyInst.inheritNamespaces()) {
            cob.aload(4).iconst_0().invokevirtual(ctx.cdXmlSerializer(), "setCurrentElementInheritNamespaces", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
        }
        if (copyInst.useAttributeSets() != null && !copyInst.useAttributeSets().isEmpty()) {
            ClassDesc tc = ctx.thisClass();
            cob.loadConstant(tc.packageName().isEmpty() ? tc.displayName() : tc.packageName() + "." + tc.displayName());
            cob.aload(2);
            cob.iload(3);
            BytecodeCompiler.emitStringArray(cob, copyInst.useAttributeSets());
            cob.aload(4);
            cob.invokestatic(ctx.cdHelper(), "applyAttributeSets",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String.arrayType(), ctx.cdXmlSerializer()));
        }

        ctx.emitInstructions(cob, copyInst.children());

        if (copyInst.select() != null || copyInst.selectAst() != null) {
            cob.invokestatic(ctx.cdHelper(), "popIteration", MethodTypeDesc.of(ConstantDescs.CD_void));
            cob.invokestatic(ctx.cdHelper(), "exitFocusReset", MethodTypeDesc.of(ConstantDescs.CD_void));
        }

        cob.aload(2);
        cob.iload(3);
        cob.aload(4);
        cob.invokestatic(CD_COPY_RUNTIME, "copyEnd",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ctx.cdXmlSerializer()));

        if (savedStoreSlot >= 0) {
            cob.aload(savedStoreSlot);
            cob.astore(2);
            cob.iload(savedNodeSlot);
            cob.istore(3);
        }

        cob.labelBinding(skipCopyChildrenLabel);
    }

    static void emitCopyOf(CodeBuilder cob, CopyOfInstruction copyOfInst, InstructionContext ctx) {
        cob.aload(2);
        cob.iload(3);
        XPathNode copyOfSelectAst = BytecodeCompiler.resolveAst(copyOfInst.selectAst(), copyOfInst.select(), ctx.stylesheet());
        XPathBytecodeCompiler.emitXPathEvaluation(cob, copyOfSelectAst, ctx.constantPool(), 1, 2, 3);
        cob.loadConstant(copyOfInst.copyNamespaces() ? 1 : 0);
        cob.loadConstant(copyOfInst.copyAccumulators() ? 1 : 0);
        cob.aload(4);
        cob.invokestatic(CD_COPY_RUNTIME, "copyOf",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_Object, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, ctx.cdXmlSerializer()));
    }

    static void emitValueOf(CodeBuilder cob, ValueOfInstruction val, InstructionContext ctx) {
        StylesheetConstantPool pool = ctx.constantPool();
        if (val.backwardsCompatible() != null) {
            cob.loadConstant(val.backwardsCompatible() ? 1 : 0);
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_PUSH_BC);
        }
        if (val.baseUri() != null) {
            CodegenPoolCache.loadString(cob, pool, val.baseUri());
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_PUSH_BASE_URI);
        }
        if (val.body() != null && !val.body().isEmpty()) {
            int savedSlot = cob.allocateLocal(TypeKind.REFERENCE);
            int recorderSlot = cob.allocateLocal(TypeKind.REFERENCE);
            cob.aload(4);
            cob.astore(savedSlot);

            cob.new_(CD_RECORDER);
            cob.dup();
            cob.iconst_1();
            cob.invokespecial(CD_RECORDER, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
            cob.dup();
            cob.astore(recorderSlot);
            cob.astore(4);

            cob.invokestatic(ctx.cdHelper(), "pushValueOfCaptureFrame", ConstantDescs.MTD_void);
            ctx.emitInstructions(cob, val.body());

            cob.aload(savedSlot);
            cob.astore(4);

            int sepSlot = cob.allocateLocal(TypeKind.REFERENCE);
            AvtBytecodeCompiler.emitAvtEvaluation(cob, val.separatorTemplate(), val.separator() != null ? val.separator() : (val.select() != null ? " " : ""), pool, 1, 2, 3);
            cob.astore(sepSlot);
            cob.aload(sepSlot);
            cob.aload(recorderSlot);
            cob.invokevirtual(CD_RECORDER, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String));
            cob.invokestatic(ctx.cdHelper(), "popValueOfCapture", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            int textSlot = cob.allocateLocal(TypeKind.REFERENCE);
            cob.astore(textSlot);

            cob.aload(4);
            cob.aload(textSlot);
            cob.loadConstant(val.disableOutputEscaping() ? 1 : 0);
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_EMIT_TEXT);
        } else if (val.select() == null && val.selectAst() == null) {
            cob.aload(4);
            CodegenPoolCache.loadString(cob, pool, "");
            cob.loadConstant(val.disableOutputEscaping() ? 1 : 0);
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_EMIT_TEXT);
        } else {
            XPathNode selectAst = BytecodeCompiler.resolveAst(val.selectAst(), val.select() != null ? val.select() : ".", ctx.stylesheet());
            boolean hasDynSep = val.separatorTemplate() != null ? val.separatorTemplate().hasExpressions() : (val.separator() != null && (val.separator().contains("{") || val.separator().contains("}")));
            String staticSep = val.separatorTemplate() != null ? val.separatorTemplate().evaluateStatic() : val.separator();
            if (selectAst instanceof LiteralExpr lit && !val.disableOutputEscaping() && !hasDynSep && (staticSep == null || staticSep.equals(" ")) && val.defaultCollation() == null) {
                cob.aload(4);
                CodegenPoolCache.loadString(cob, pool, lit.value().stringValue());
                cob.iconst_0();
                CodegenPoolCache.invokeVirtual(cob, pool, CodegenPoolCache.XML_CHARACTERS);
            } else if (!hasDynSep && val.defaultCollation() == null
                    && XPathFastPathCompiler.tryEmitFastValueOf(cob, selectAst, val.disableOutputEscaping(), staticSep, pool, 1, 2, 3, 4)) {
                // Fast zero-sequence value-of emitted directly
            } else {
                if (val.defaultCollation() != null) {
                    CodegenPoolCache.loadString(cob, pool, val.defaultCollation());
                    CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_PUSH_COLLATION);
                }
                int sepSlot = cob.allocateLocal(TypeKind.REFERENCE);
                AvtBytecodeCompiler.emitNullableAvtEvaluation(cob, val.separatorTemplate(), val.separator(), pool, 1, 2, 3);
                cob.astore(sepSlot);
                int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
                XPathBytecodeCompiler.emitXPathEvaluation(cob, selectAst, pool, 1, 2, 3);
                cob.astore(seqSlot);

                cob.aload(2);
                cob.iload(3);
                cob.aload(seqSlot);
                cob.loadConstant(val.disableOutputEscaping() ? 1 : 0);
                cob.aload(sepSlot);
                cob.aload(4);
                CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_VALUE_OF_RESOLVED);
                if (val.defaultCollation() != null) {
                    CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_POP_COLLATION);
                }
            }
        }
        if (val.baseUri() != null) {
            CodegenPoolCache.loadString(cob, pool, val.baseUri());
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_POP_BASE_URI);
        }
        if (val.backwardsCompatible() != null) {
            CodegenPoolCache.invokeStatic(cob, pool, CodegenPoolCache.TR_POP_BC);
        }
    }

    static void emitComment(CodeBuilder cob, CommentInstruction commentInst, InstructionContext ctx) {
        if (commentInst.select() != null || commentInst.selectAst() != null) {
            cob.aload(4).aload(2).iload(3).loadConstant("");
            XPathNode commentSelectAst = BytecodeCompiler.resolveAst(commentInst.selectAst(), commentInst.select(), ctx.stylesheet());
            XPathBytecodeCompiler.emitXPathEvaluation(cob, commentSelectAst, ctx.constantPool(), 1, 2, 3);
            cob.invokestatic(ctx.cdHelper(), "comment",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String, ctx.cdXPathNode()));
        } else if (commentInst.children() != null && !commentInst.children().isEmpty()) {
            if (commentInst.children().stream().allMatch(BytecodeCompiler::isTrulyStatic)) {
                StringBuilder sb = new StringBuilder();
                for (XsltInstruction c : commentInst.children()) {
                    if (c instanceof LiteralText lt) sb.append(lt.text());
                    else if (c instanceof TextInstruction ti) sb.append(ti.text());
                }
                cob.aload(4).aload(2).iload(3).loadConstant(sb.toString()).aconst_null();
                cob.invokestatic(ctx.cdHelper(), "comment",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String, ctx.cdXPathNode()));
            } else {
                int savedSlot = cob.allocateLocal(TypeKind.REFERENCE);
                int recorderSlot = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aload(4).astore(savedSlot);

                cob.new_(CD_RECORDER).dup();
                cob.invokespecial(CD_RECORDER, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
                cob.dup().astore(recorderSlot).astore(4);

                ctx.emitInstructions(cob, commentInst.children());

                cob.aload(savedSlot).astore(4);
                cob.aload(4).aload(2).iload(3).aload(recorderSlot).loadConstant(" ");
                cob.invokevirtual(CD_RECORDER, "recordedText", MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String));
                cob.aconst_null();
                cob.invokestatic(ctx.cdHelper(), "comment",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String, ctx.cdXPathNode()));
            }
        } else {
            cob.aload(4).aload(2).iload(3).loadConstant("").aconst_null();
            cob.invokestatic(ctx.cdHelper(), "comment",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdXmlSerializer(), ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_String, ctx.cdXPathNode()));
        }
    }
}
