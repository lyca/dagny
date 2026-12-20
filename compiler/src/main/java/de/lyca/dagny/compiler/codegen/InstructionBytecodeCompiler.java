// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyImportsInstruction;
import de.lyca.dagny.compiler.xslt.model.ApplyTemplatesInstruction;
import de.lyca.dagny.compiler.xslt.model.AssertInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.BreakInstruction;
import de.lyca.dagny.compiler.xslt.model.CallTemplateInstruction;
import de.lyca.dagny.compiler.xslt.model.ChooseInstruction;
import de.lyca.dagny.compiler.xslt.model.CommentInstruction;
import de.lyca.dagny.compiler.xslt.model.ConditionalSequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyInstruction;
import de.lyca.dagny.compiler.xslt.model.CopyOfInstruction;
import de.lyca.dagny.compiler.xslt.model.DocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.ElementInstruction;
import de.lyca.dagny.compiler.xslt.model.EvaluateInstruction;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.MapEntryInstruction;
import de.lyca.dagny.compiler.xslt.model.MapInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MessageInstruction;
import de.lyca.dagny.compiler.xslt.model.NamespaceInstruction;
import de.lyca.dagny.compiler.xslt.model.NextIterationInstruction;
import de.lyca.dagny.compiler.xslt.model.NextMatchInstruction;
import de.lyca.dagny.compiler.xslt.model.NumberInstruction;
import de.lyca.dagny.compiler.xslt.model.OnCompletionInstruction;
import de.lyca.dagny.compiler.xslt.model.OnEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.ProcessingInstructionInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.TryCatchInstruction;
import de.lyca.dagny.compiler.xslt.model.UnsupportedInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.WithParamInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.transform.TransformRuntime;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class InstructionBytecodeCompiler {
    private static final ClassDesc CD_SEQUENCE = XPathBytecodeCompiler.CD_SEQUENCE;
    private static final ClassDesc CD_DYNAMIC_EVALUATOR = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime$DynamicEvaluator");
    private static final ClassDesc CD_COPY_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.transform.CopyRuntime");
    private static final ClassDesc CD_DOCUMENT_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.transform.DocumentRuntime");
    private static final ClassDesc CD_FORMAT_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.format.FormatRuntime");

    private InstructionBytecodeCompiler() {}

    record InstructionContext(
            ClassDesc thisClass,
            MethodTypeDesc templateType,
            MethodTypeDesc applyTemplatesType,
            MethodTypeDesc applyTemplatesSelectType,
            MethodTypeDesc applyTemplatesSelectAndSortType,
            MethodTypeDesc forEachType,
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
            ChunkManager chunkManager,
            WithParamCompiler.WithParamContext withParamContext,
            InstructionAvtCompiler.InstructionAvtContext avtContext,
            ChooseInstructionCompiler.ChooseContext chooseContext,
            MapInstructionCompiler.MapContext mapContext
    ) {
        void emitInstructions(CodeBuilder cob, List<XsltInstruction> instructions) {
            InstructionBytecodeCompiler.emitInstructions(cob, instructions, this);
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
                                 CompilationContext compilationContext,
                                 ChunkManager chunkManager) {
        if (instructions == null || instructions.isEmpty()) return;
        InstructionContext ctx = compilationContext != null ? compilationContext.instructionContext() : null;
        if (ctx == null
                || !java.util.Objects.equals(ctx.defaultMode(), defaultMode)
                || ctx.chunkManager() != chunkManager
                || !ctx.thisClass().equals(thisClass)) {
            ctx = createContext(thisClass, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                    cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                    analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                    defaultMode, compilationContext != null ? compilationContext.mergeIndexMap() : Map.of(), chunkManager);
            if (compilationContext != null && java.util.Objects.equals(defaultMode, stylesheet.defaultMode())) {
                compilationContext.setInstructionContext(ctx);
            }
        }
        emitInstructions(cob, instructions, ctx);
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
        InstructionContext ctx = createContext(thisClass, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                defaultMode, currentMergeIndexMap, chunkManager);
        emitInstructions(cob, instructions, ctx);
    }

    private static InstructionContext createContext(
            ClassDesc thisClass,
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
            ChunkManager chunkManager
    ) {
        MethodTypeDesc templateType = MethodDescriptors.MTD_TEMPLATE;
        WithParamCompiler.WithParamContext withParamCtx = new WithParamCompiler.WithParamContext(
                thisClass, templateType, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                defaultMode, currentMergeIndexMap, chunkManager);
        InstructionAvtCompiler.InstructionAvtContext avtCtx = new InstructionAvtCompiler.InstructionAvtContext(
                thisClass, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap, analyzeStringIndexMap,
                analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap, defaultMode, currentMergeIndexMap, chunkManager);
        ChooseInstructionCompiler.ChooseContext chooseCtx = new ChooseInstructionCompiler.ChooseContext(
                thisClass, templateType, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                defaultMode, currentMergeIndexMap, chunkManager);
        MapInstructionCompiler.MapContext mapCtx = new MapInstructionCompiler.MapContext(
                thisClass, templateType, cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper,
                cdXPathNode, cdAvt, constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                defaultMode, currentMergeIndexMap, chunkManager);

        return new InstructionContext(
                thisClass,
                templateType,
                MethodDescriptors.MTD_APPLY_TEMPLATES,
                MethodDescriptors.MTD_APPLY_TEMPLATES_SELECT,
                MethodDescriptors.MTD_APPLY_TEMPLATES_SELECT_AND_SORT,
                MethodDescriptors.MTD_FOR_EACH,
                cdController, cdNodeStore, cdXmlSerializer, cdCharSequence, cdHelper, cdXPathNode, cdAvt,
                constantPool, stylesheet, forEachIndexMap, forEachGroupIndexMap, iterateIndexMap,
                analyzeStringIndexMap, analyzeStringType, sourceDocumentIndexMap, namedTemplateMethodMap,
                defaultMode, currentMergeIndexMap, chunkManager, withParamCtx, avtCtx, chooseCtx, mapCtx);
    }

    static void emitInstructions(CodeBuilder cob, List<XsltInstruction> instructions, InstructionContext ctx) {
        if (instructions == null || instructions.isEmpty()) return;

        BytecodeSizeEstimator estimator = ctx.chunkManager() != null ? ctx.chunkManager().sizeEstimator() : new BytecodeSizeEstimator();
        if (ctx.chunkManager() != null && instructions.size() > 1 && estimator.estimate(instructions) > BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE) {
            List<List<XsltInstruction>> partitions = InstructionChunker.partition(instructions, BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE, estimator);
            if (partitions.size() > 1) {
                for (List<XsltInstruction> part : partitions) {
                    emitChunkCall(cob, ctx.thisClass(), ctx.templateType(), ctx.cdHelper(), ctx.chunkManager(), part);
                }
                return;
            }
        }

        for (XsltInstruction inst : instructions) {
            emitLocationMetadata(cob, inst, ctx);
            switch (inst) {
                case VariableInstruction var -> VariableBytecodeCompiler.emitVariable(cob, var, ctx);
                case ParamInstruction param -> VariableBytecodeCompiler.emitParam(cob, param, ctx);
                case CallTemplateInstruction call -> TemplateCallBytecodeCompiler.emitCallTemplate(cob, call, ctx);
                case ApplyImportsInstruction applyImports -> TemplateCallBytecodeCompiler.emitApplyImports(cob, applyImports, ctx);
                case NextMatchInstruction nextMatch -> TemplateCallBytecodeCompiler.emitNextMatch(cob, nextMatch, ctx);
                case ApplyTemplatesInstruction apply -> TemplateCallBytecodeCompiler.emitApplyTemplates(cob, apply, ctx);
                case IfInstruction ifInst -> TryAndConditionalBytecodeCompiler.emitIf(cob, ifInst, ctx);
                case ChooseInstruction chooseInst -> TryAndConditionalBytecodeCompiler.emitChoose(cob, chooseInst, ctx);
                case WherePopulatedInstruction wp -> TryAndConditionalBytecodeCompiler.emitWherePopulated(cob, wp, ctx);
                case ConditionalSequenceInstruction condSeq -> TryAndConditionalBytecodeCompiler.emitConditionalSequence(cob, condSeq, ctx);
                case TryCatchInstruction tc -> TryAndConditionalBytecodeCompiler.emitTryCatch(cob, tc, ctx);
                case DocumentInstruction docInst -> LiteralAndCopyInstructionCompiler.emitDocument(cob, docInst, ctx);
                case MapInstruction mapInst -> MapInstructionCompiler.compileMapInstruction(cob, mapInst, ctx.mapContext());
                case MapEntryInstruction mapEntry -> MapInstructionCompiler.compileMapEntryInstruction(cob, mapEntry, ctx.mapContext());
                case SequenceInstruction seq -> LiteralAndCopyInstructionCompiler.emitSequence(cob, seq, ctx);
                case LiteralResultElement elem -> LiteralAndCopyInstructionCompiler.emitLiteralResultElement(cob, elem, ctx);
                case LiteralText text -> TextNodeCompiler.compileLiteralText(cob, text, ctx.constantPool());
                case TextInstruction textInst -> TextNodeCompiler.compileTextInstruction(
                        cob, textInst, ctx.constantPool(), ctx.cdHelper(), ctx.cdNodeStore(), ctx.cdXmlSerializer(), ctx.cdAvt(), ctx.cdCharSequence());
                case NamespaceInstruction nsInst -> InstructionAvtCompiler.emitNamespace(cob, nsInst, ctx.avtContext());
                case ResultDocumentInstruction rd -> InstructionAvtCompiler.emitResultDocument(cob, rd, ctx.avtContext(), CD_DOCUMENT_RUNTIME);
                case AttributeInstruction attr -> InstructionAvtCompiler.emitAttribute(cob, attr, ctx.avtContext());
                case ElementInstruction dynElem -> InstructionAvtCompiler.emitElement(cob, dynElem, ctx.avtContext());
                case CopyInstruction copyInst -> LiteralAndCopyInstructionCompiler.emitCopy(cob, copyInst, ctx);
                case CopyOfInstruction copyOfInst -> LiteralAndCopyInstructionCompiler.emitCopyOf(cob, copyOfInst, ctx);
                case ValueOfInstruction val -> LiteralAndCopyInstructionCompiler.emitValueOf(cob, val, ctx);
                case EvaluateInstruction evalInst -> emitEvaluate(cob, evalInst, ctx);
                case ForEachInstruction fe -> emitForEach(cob, fe, ctx);
                case ForEachGroupInstruction feg -> emitForEachGroup(cob, feg, ctx);
                case CommentInstruction commentInst -> LiteralAndCopyInstructionCompiler.emitComment(cob, commentInst, ctx);
                case ProcessingInstructionInstruction piInst -> InstructionAvtCompiler.emitProcessingInstruction(cob, piInst, ctx.avtContext());
                case NumberInstruction num -> InstructionAvtCompiler.emitNumber(cob, num, ctx.avtContext(), CD_FORMAT_RUNTIME);
                case AssertInstruction assertInst -> emitAssert(cob, assertInst, ctx);
                case MessageInstruction msg -> InstructionAvtCompiler.emitMessage(cob, msg, ctx.avtContext());
                case AnalyzeStringInstruction asi -> emitAnalyzeString(cob, asi, ctx);
                case IterateInstruction iter -> emitIterate(cob, iter, ctx);
                case NextIterationInstruction nextIter -> emitNextIteration(cob, nextIter, ctx);
                case BreakInstruction brk -> emitBreak(cob, brk, ctx);
                case ForkInstruction fork -> FlowInstructionCompiler.compileFork(cob, fork, ctx);
                case FallbackInstruction fb -> emitInstructions(cob, fb.instructions(), ctx);
                case SourceDocumentInstruction sdi -> emitSourceDocument(cob, sdi, ctx);
                case MergeInstruction mi -> emitMerge(cob, mi, ctx);
                case UnsupportedInstruction ui -> {
                    cob.loadConstant(ui.name());
                    cob.invokestatic(ctx.cdHelper(), "raiseUnsupportedInstruction", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
                case SortInstruction _, WithParamInstruction _, OnCompletionInstruction _, OnEmptyInstruction _, OnNonEmptyInstruction _ -> {}
            }
        }
    }

    private static void emitLocationMetadata(CodeBuilder cob, XsltInstruction inst, InstructionContext ctx) {
        ctx.constantPool().locationTable().emit(cob, inst, ctx.stylesheet());
    }

    private static void emitEvaluate(CodeBuilder cob, EvaluateInstruction evalInst, InstructionContext ctx) {
        TransformRuntime.DynamicEvaluator evaluator = (store, contextNode, serializer) ->
                de.lyca.dagny.compiler.xslt.eval.AstDynamicEvaluator.evaluateDynamic(store, contextNode, evalInst, serializer);
        int idx = ctx.constantPool().registerObject(evaluator);
        cob.aload(2);
        cob.iload(3);
        BytecodeCompiler.emitLoadConstant(cob, idx, CD_DYNAMIC_EVALUATOR);
        cob.aload(4);
        cob.invokestatic(ctx.cdHelper(), "evaluateDynamic",
                MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, CD_DYNAMIC_EVALUATOR, ctx.cdXmlSerializer()));
    }

    private static void emitForEach(CodeBuilder cob, ForEachInstruction fe, InstructionContext ctx) {
        int feIdx = ctx.forEachIndexMap().get(fe);
        cob.aload(0).aload(1).aload(2).iload(3);
        XPathNode feSelectAst = BytecodeCompiler.resolveAst(fe.selectAst(), fe.select(), ctx.stylesheet());
        emitSelectWithStreamingCheck(cob, feSelectAst, ctx.constantPool(), ctx.cdController(), ctx.cdNodeStore(), ctx.cdXPathNode(), BytecodeCompiler.isStreamableExpr(feSelectAst));
        cob.aload(4).invokevirtual(ctx.thisClass(), "forEach_" + feIdx, ctx.forEachType());
    }

    private static void emitForEachGroup(CodeBuilder cob, ForEachGroupInstruction feg, InstructionContext ctx) {
        int fegIdx = ctx.forEachGroupIndexMap().get(feg);
        cob.aload(0).aload(1).aload(2).iload(3);
        XPathNode fegSelectAst = BytecodeCompiler.resolveAst(feg.selectAst(), feg.select(), ctx.stylesheet());
        XPathBytecodeCompiler.emitXPathEvaluation(cob, fegSelectAst, ctx.constantPool(), 1, 2, 3);
        cob.aload(4).invokevirtual(ctx.thisClass(), "forEachGroup_" + fegIdx, ctx.forEachType());
    }

    private static void emitAssert(CodeBuilder cob, AssertInstruction assertInst, InstructionContext ctx) {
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
        cob.invokestatic(ctx.cdHelper(), "areAssertionsEnabled", MethodTypeDesc.of(ConstantDescs.CD_boolean));
        cob.ifeq(endAssert);

        XPathNode testAst = BytecodeCompiler.resolveAst(assertInst.testAst(), assertInst.test(), ctx.stylesheet());
        XPathBytecodeCompiler.emitXPathBoolean(cob, testAst, ctx.constantPool(), 1, 2, 3);
        cob.ifne(endAssert);

        int msgSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathNode resolvedSelect = BytecodeCompiler.resolveAst(selectAst, selectVal, ctx.stylesheet());
        if (resolvedSelect != null) {
            cob.trying(tryBlock -> {
                XPathBytecodeCompiler.emitXPathEvaluation(tryBlock, resolvedSelect, ctx.constantPool(), 1, 2, 3);
                tryBlock.invokestatic(ctx.cdHelper(), "formatSequence", MethodTypeDesc.of(ConstantDescs.CD_String, CD_SEQUENCE));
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
        AvtBytecodeCompiler.emitNullableAvtEvaluation(cob, assertInst.errorCodeTemplate(), assertInst.errorCodeAvt(), ctx.constantPool(), 1, 2, 3);
        cob.astore(errCodeSlot);
        cob.iconst_0();
        cob.aload(msgSlot);
        cob.aload(errCodeSlot);
        cob.invokestatic(ctx.cdHelper(), "executeAssert",
                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean, ConstantDescs.CD_String, ConstantDescs.CD_String));
        cob.labelBinding(endAssert);
    }

    private static void emitAnalyzeString(CodeBuilder cob, AnalyzeStringInstruction asi, InstructionContext ctx) {
        int asiIdx = ctx.analyzeStringIndexMap().get(asi);
        XPathNode asiSelectAst = BytecodeCompiler.resolveAst(asi.selectAst(), asi.select(), ctx.stylesheet());
        int selectSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitXPathEvaluation(cob, asiSelectAst, ctx.constantPool(), 1, 2, 3);
        cob.astore(selectSlot);
        int regexSlot = cob.allocateLocal(TypeKind.REFERENCE);
        AvtBytecodeCompiler.emitAvtEvaluation(cob, asi.regexTemplate(), asi.regexAvt(), ctx.constantPool(), 1, 2, 3);
        cob.astore(regexSlot);
        int flagsSlot = cob.allocateLocal(TypeKind.REFERENCE);
        AvtBytecodeCompiler.emitAvtEvaluation(cob, asi.flagsTemplate(), asi.flagsAvt(), ctx.constantPool(), 1, 2, 3);
        cob.astore(flagsSlot);
        cob.aload(0).aload(1).aload(2).iload(3)
                .aload(selectSlot).aload(regexSlot).aload(flagsSlot).aload(4)
                .invokevirtual(ctx.thisClass(), "analyzeString_" + asiIdx, ctx.analyzeStringType());
    }

    private static void emitIterate(CodeBuilder cob, IterateInstruction iter, InstructionContext ctx) {
        int iterIdx = ctx.iterateIndexMap().get(iter);
        cob.aload(0).aload(1).aload(2).iload(3);
        XPathNode iterSelectAst = BytecodeCompiler.resolveAst(iter.selectAst(), iter.select(), ctx.stylesheet());
        emitSelectWithStreamingCheck(cob, iterSelectAst, ctx.constantPool(), ctx.cdController(), ctx.cdNodeStore(), ctx.cdXPathNode(), BytecodeCompiler.isStreamableExpr(iterSelectAst));
        cob.aload(4).invokevirtual(ctx.thisClass(), "iterate_" + iterIdx, ctx.forEachType());
    }

    private static void emitNextIteration(CodeBuilder cob, NextIterationInstruction nextIter, InstructionContext ctx) {
        for (WithParamInstruction wp : nextIter.withParams()) {
            boolean hasSelect = wp.select() != null || wp.selectAst() != null;
            boolean hasBody = wp.body() != null && !wp.body().isEmpty();
            if (!hasSelect && hasBody && (wp.asType() != null || !wp.body().stream().allMatch(BytecodeCompiler::isTrulyStatic))) {
                int oldSer = cob.allocateLocal(TypeKind.REFERENCE);
                int capSer = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aload(4);
                cob.astore(oldSer);
                cob.loadConstant(wp.asType() != null ? 1 : 0);
                cob.invokestatic(ctx.cdHelper(), "createCaptureSerializer",
                        MethodTypeDesc.of(ctx.cdXmlSerializer(), ConstantDescs.CD_boolean));
                cob.dup();
                cob.astore(capSer);
                cob.astore(4);
                ctx.emitInstructions(cob, wp.body());
                cob.aload(oldSer);
                cob.astore(4);
                List<ClassDesc> capParams = new ArrayList<>(5);
                cob.aload(1);
                capParams.add(ctx.cdController());
                if (wp.slotIndex() >= 0) { cob.loadConstant(wp.slotIndex()); capParams.add(ConstantDescs.CD_int); }
                cob.loadConstant(wp.name());
                capParams.add(ConstantDescs.CD_String);
                cob.aload(capSer);
                capParams.add(ctx.cdXmlSerializer());
                XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, wp.asType(), ctx.constantPool());
                capParams.add(MethodDescriptors.CD_SEQUENCE_TYPE);
                cob.invokestatic(ctx.cdHelper(), "setNextIterateParamCaptured", MethodTypeDesc.of(ConstantDescs.CD_void, capParams));
                continue;
            }
            List<ClassDesc> params = new ArrayList<>(7);
            cob.aload(1);
            params.add(ctx.cdController());
            if (hasSelect) {
                cob.aload(2).iload(3);
                params.add(ctx.cdNodeStore());
                params.add(ConstantDescs.CD_int);
            }
            if (wp.slotIndex() >= 0) {
                cob.loadConstant(wp.slotIndex());
                params.add(ConstantDescs.CD_int);
            }
            cob.loadConstant(wp.name());
            params.add(ConstantDescs.CD_String);
            if (hasSelect) {
                XPathNode wpSelectAst = BytecodeCompiler.resolveAst(wp.selectAst(), wp.select(), ctx.stylesheet());
                XPathBytecodeCompiler.emitXPathEvaluation(cob, wpSelectAst, ctx.constantPool(), 1, 2, 3);
                params.add(ctx.cdXPathNode());
            } else {
                StringBuilder sb = new StringBuilder();
                for (XsltInstruction child : wp.body()) {
                    if (child instanceof LiteralText lt) sb.append(lt.text());
                    else if (child instanceof TextInstruction ti) sb.append(ti.text());
                }
                if (wp.body().isEmpty() && wp.asType() != null) cob.aconst_null(); else cob.loadConstant(sb.toString());
                params.add(ConstantDescs.CD_String);
            }
            if (wp.asType() != null) {
                XPathTypeBytecodeCompiler.emitLoadSequenceType(cob, wp.asType(), ctx.constantPool());
                params.add(MethodDescriptors.CD_SEQUENCE_TYPE);
            }
            String method = hasSelect ? "setNextIterateParam" : "setNextIterateParamLiteral";
            cob.invokestatic(ctx.cdHelper(), method, MethodTypeDesc.of(ConstantDescs.CD_void, params));
        }
    }

    private static void emitBreak(CodeBuilder cob, BreakInstruction brk, InstructionContext ctx) {
        if (brk.select() != null || brk.selectAst() != null) {
            cob.aload(2).iload(3);
            XPathNode brkSelectAst = BytecodeCompiler.resolveAst(brk.selectAst(), brk.select(), ctx.stylesheet());
            XPathBytecodeCompiler.emitXPathEvaluation(cob, brkSelectAst, ctx.constantPool(), 1, 2, 3);
            cob.aload(4);
            cob.invokestatic(CD_COPY_RUNTIME, "sequence",
                    MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdNodeStore(), ConstantDescs.CD_int, ConstantDescs.CD_Object, ctx.cdXmlSerializer()));
        }
        if (brk.body() != null && !brk.body().isEmpty()) {
            ctx.emitInstructions(cob, brk.body());
        }
        cob.aload(1).invokestatic(ctx.cdHelper(), "triggerIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_void, ctx.cdController()));
        cob.return_();
    }

    private static void emitSourceDocument(CodeBuilder cob, SourceDocumentInstruction sdi, InstructionContext ctx) {
        Integer sdiIdx = ctx.sourceDocumentIndexMap().get(sdi);
        if (sdiIdx != null) {
            cob.aload(0).aload(1).aload(2).iload(3).aload(4)
                    .invokevirtual(ctx.thisClass(), "sourceDocument_" + sdiIdx, ctx.templateType());
        } else if (sdi.fallbacks() != null && !sdi.fallbacks().isEmpty()) {
            ctx.emitInstructions(cob, sdi.fallbacks());
        }
    }

    private static void emitMerge(CodeBuilder cob, MergeInstruction mi, InstructionContext ctx) {
        int miIdx = ctx.currentMergeIndexMap().get(mi);
        cob.aload(0).aload(1).aload(2).iload(3).aload(4)
                .invokevirtual(ctx.thisClass(), "merge_" + miIdx, ctx.templateType());
    }

    private static void emitChunkCall(CodeBuilder cob, ClassDesc thisClass, MethodTypeDesc templateType,
                                      ClassDesc cdHelper, ChunkManager chunkManager, List<XsltInstruction> part) {
        String chunkName = chunkManager.registerChunk(part);
        cob.aload(0).aload(1).aload(2).iload(3).aload(4)
                .invokevirtual(thisClass, chunkName, templateType);

        if (InstructionChunker.hasBreak(part)) {
            cob.aload(1).invokestatic(cdHelper, "isIterateBreak", MethodTypeDesc.of(ConstantDescs.CD_boolean, MethodDescriptors.CD_CONTROLLER));
            Label cont = cob.newLabel();
            cob.ifeq(cont);
            cob.return_();
            cob.labelBinding(cont);
        }
    }

    static void emitSelectWithStreamingCheck(CodeBuilder cob, XPathNode selectAst,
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
        cob.aload(1).aload(2).iload(3);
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
