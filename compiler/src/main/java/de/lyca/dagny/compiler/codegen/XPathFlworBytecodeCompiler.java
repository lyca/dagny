// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

/**
 * Bytecode compiler for XPath 3.1 FLWOR expressions ({@link LetExpr} and {@link ForExpr})
 * and chunked sequence constructors.
 */
final class XPathFlworBytecodeCompiler {

    private static final ClassDesc CD_THROWABLE = ClassDesc.of("java.lang.Throwable");
    private static final ClassDesc CD_SEQ_BUILDER = ClassDesc.of("de.lyca.dagny.runtime.xdm.Sequence$Builder");
    private static final ClassDesc CD_SEQ_ITERATOR = ClassDesc.of("de.lyca.dagny.runtime.xdm.SequenceIterator");
    private static final ClassDesc CD_ITEM = ClassDesc.of("de.lyca.dagny.runtime.xdm.Item");
    private static final int MAX_SEQUENCE_ITEMS_PER_CHUNK = 48;
    private static final int MAX_SEQUENCE_BYTES_PER_CHUNK = 3_500;

    private static final MethodTypeDesc MTD_LOOKUP_VAR =
            MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_BIND_VAR =
            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, XPathBytecodeCompiler.CD_SEQUENCE);

    private XPathFlworBytecodeCompiler() {}

    static boolean isSupportedLet(LetExpr let, boolean requireDirect) {
        if (let == null || let.bindings().isEmpty() || let.returnExpr() == null) {
            return false;
        }
        for (LetExpr.LetBinding binding : let.bindings()) {
            if (binding.slotIndex() < 0 || binding.assignExpr() == null) {
                return false;
            }
            if (requireDirect && !XPathBytecodeCompiler.canEmitDirectInternal(binding.assignExpr())) {
                return false;
            }
        }
        return !requireDirect || XPathBytecodeCompiler.canEmitDirectInternal(let.returnExpr());
    }

    static boolean isSupportedFor(ForExpr forExpr, boolean requireDirect) {
        if (forExpr == null || forExpr.bindings().isEmpty() || forExpr.returnExpr() == null) {
            return false;
        }
        for (ForExpr.ForBinding binding : forExpr.bindings()) {
            if (binding.slotIndex() < 0 || binding.inExpr() == null) {
                return false;
            }
            if (requireDirect && !XPathBytecodeCompiler.canEmitDirectInternal(binding.inExpr())) {
                return false;
            }
        }
        return !requireDirect || XPathBytecodeCompiler.canEmitDirectInternal(forExpr.returnExpr());
    }

    static void emitLet(CodeBuilder cob, LetExpr let, StylesheetConstantPool pool,
                        int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitLet(cob, let, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitLet(CodeBuilder cob, LetExpr let, StylesheetConstantPool pool,
                        int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        emitLetStep(cob, let.bindings(), 0, let.returnExpr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
    }

    private static void emitLetStep(CodeBuilder cob, List<LetExpr.LetBinding> bindings, int index,
                                    XPathNode returnExpr, StylesheetConstantPool pool,
                                    int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (index >= bindings.size()) {
            XPathBytecodeCompiler.emitSubExpr(cob, returnExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        LetExpr.LetBinding binding = bindings.get(index);
        int varSlotIndex = binding.slotIndex();
        XPathNode assignExpr = binding.assignExpr();

        if (XPathPrimitiveBytecodeCompiler.canEmitLong(assignExpr, pool, varCtx)) {
            XPathPrimitiveBytecodeCompiler.LongBounds bounds =
                    XPathPrimitiveBytecodeCompiler.longBounds(assignExpr, pool, varCtx);
            int valLongSlot = cob.allocateLocal(TypeKind.LONG);
            XPathPrimitiveBytecodeCompiler.emitLong(cob, assignExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.lstore(valLongSlot);
            PrimitiveVarContext innerCtx = PrimitiveVarContext.bindLong(varCtx, varSlotIndex, bounds, valLongSlot);
            if (canElideLetScope(bindings, index + 1, returnExpr, pool)) {
                emitLetStep(cob, bindings, index + 1, returnExpr, pool, controllerSlot, storeSlot, contextNodeSlot, innerCtx);
                return;
            }
            int prevSlot = cob.allocateLocal(TypeKind.REFERENCE);
            cob.aload(controllerSlot);
            cob.loadConstant(varSlotIndex);
            cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "lookupVariable", MTD_LOOKUP_VAR);
            cob.astore(prevSlot);

            cob.aload(controllerSlot);
            cob.loadConstant(varSlotIndex);
            cob.lload(valLongSlot);
            cob.invokestatic(XPathBytecodeCompiler.CD_INTEGER_VALUE, "of",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_INTEGER_VALUE, ConstantDescs.CD_long));
            cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "bindVariable", MTD_BIND_VAR);
            emitLetTryRestore(cob, bindings, index, returnExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varSlotIndex, prevSlot, innerCtx);
            return;
        }

        if (XPathPrimitiveBytecodeCompiler.canEmitDouble(assignExpr, pool, varCtx)) {
            int valDoubleSlot = cob.allocateLocal(TypeKind.DOUBLE);
            XPathPrimitiveBytecodeCompiler.emitDouble(cob, assignExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.dstore(valDoubleSlot);
            PrimitiveVarContext innerCtx = PrimitiveVarContext.bindDouble(varCtx, varSlotIndex, valDoubleSlot);
            if (canElideLetScope(bindings, index + 1, returnExpr, pool)) {
                emitLetStep(cob, bindings, index + 1, returnExpr, pool, controllerSlot, storeSlot, contextNodeSlot, innerCtx);
                return;
            }
            int prevSlot = cob.allocateLocal(TypeKind.REFERENCE);
            cob.aload(controllerSlot);
            cob.loadConstant(varSlotIndex);
            cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "lookupVariable", MTD_LOOKUP_VAR);
            cob.astore(prevSlot);

            cob.aload(controllerSlot);
            cob.loadConstant(varSlotIndex);
            cob.dload(valDoubleSlot);
            cob.invokestatic(XPathBytecodeCompiler.CD_DOUBLE_VALUE, "of",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_DOUBLE_VALUE, ConstantDescs.CD_double));
            cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "bindVariable", MTD_BIND_VAR);
            emitLetTryRestore(cob, bindings, index, returnExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varSlotIndex, prevSlot, innerCtx);
            return;
        }

        int valSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, assignExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(valSlot);

        int prevSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.aload(controllerSlot);
        cob.loadConstant(varSlotIndex);
        cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "lookupVariable", MTD_LOOKUP_VAR);
        cob.astore(prevSlot);

        cob.aload(controllerSlot);
        cob.loadConstant(varSlotIndex);
        cob.aload(valSlot);
        cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "bindVariable", MTD_BIND_VAR);

        emitLetTryRestore(cob, bindings, index, returnExpr, pool, controllerSlot, storeSlot, contextNodeSlot,
                varSlotIndex, prevSlot, PrimitiveVarContext.without(varCtx, varSlotIndex));
    }

    private static void emitLetTryRestore(CodeBuilder cob, List<LetExpr.LetBinding> bindings, int index, XPathNode returnExpr,
                                          StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot,
                                          int varSlotIndex, int prevSlot, PrimitiveVarContext innerCtx) {
        int resSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.trying(tryCob -> {
            emitLetStep(tryCob, bindings, index + 1, returnExpr, pool, controllerSlot, storeSlot, contextNodeSlot, innerCtx);
            tryCob.astore(resSlot);
            restoreVariableSlot(tryCob, controllerSlot, varSlotIndex, prevSlot);
        }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
            int exSlot = catchCob.allocateLocal(TypeKind.REFERENCE);
            catchCob.astore(exSlot);
            restoreVariableSlot(catchCob, controllerSlot, varSlotIndex, prevSlot);
            catchCob.aload(exSlot);
            catchCob.athrow();
        }));
        cob.aload(resSlot);
    }

    static void emitFor(CodeBuilder cob, ForExpr forExpr, StylesheetConstantPool pool,
                        int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitFor(cob, forExpr, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitFor(CodeBuilder cob, ForExpr forExpr, StylesheetConstantPool pool,
                        int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int builderSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.invokestatic(XPathBytecodeCompiler.CD_SEQUENCE, "builder", MethodTypeDesc.of(CD_SEQ_BUILDER), true);
        cob.astore(builderSlot);

        emitForLoop(cob, forExpr.bindings(), 0, forExpr.returnExpr(), builderSlot,
                pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);

        cob.aload(builderSlot);
        cob.invokevirtual(CD_SEQ_BUILDER, "build", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE));
    }

    private static void emitForLoop(CodeBuilder cob, List<ForExpr.ForBinding> bindings, int index,
                                    XPathNode returnExpr, int builderSlot, StylesheetConstantPool pool,
                                    int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (index >= bindings.size()) {
            int retSlot = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitSubExpr(cob, returnExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(retSlot);
            cob.aload(builderSlot);
            cob.aload(retSlot);
            cob.invokevirtual(CD_SEQ_BUILDER, "addSequence",
                    MethodTypeDesc.of(CD_SEQ_BUILDER, XPathBytecodeCompiler.CD_SEQUENCE));
            cob.pop();
            return;
        }
        ForExpr.ForBinding binding = bindings.get(index);
        int varSlotIndex = binding.slotIndex();
        XPathNode rangeCandidate = unwrapSingleItem(binding.inExpr());
        if (rangeCandidate instanceof BinaryExpr bin && bin.op() == BinaryOp.TO
                && XPathPrimitiveBytecodeCompiler.canEmitLong(bin.left(), pool, varCtx)
                && XPathPrimitiveBytecodeCompiler.canEmitLong(bin.right(), pool, varCtx)) {
            XPathPrimitiveBytecodeCompiler.LongBounds startBounds =
                    XPathPrimitiveBytecodeCompiler.longBounds(bin.left(), pool, varCtx);
            XPathPrimitiveBytecodeCompiler.LongBounds endBounds =
                    XPathPrimitiveBytecodeCompiler.longBounds(bin.right(), pool, varCtx);
            XPathPrimitiveBytecodeCompiler.LongBounds loopVarBounds =
                    (startBounds != null && endBounds != null && startBounds.min() <= endBounds.max())
                            ? new XPathPrimitiveBytecodeCompiler.LongBounds(startBounds.min(), endBounds.max())
                            : null;

            int curSlot = cob.allocateLocal(TypeKind.LONG);
            int endSlot = cob.allocateLocal(TypeKind.LONG);
            XPathPrimitiveBytecodeCompiler.emitLong(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.lstore(curSlot);
            XPathPrimitiveBytecodeCompiler.emitLong(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.lstore(endSlot);

            Label skipLoop = cob.newLabel();
            cob.lload(curSlot);
            cob.lload(endSlot);
            cob.lcmp();
            cob.ifgt(skipLoop);

            boolean elideBind = loopVarBounds != null && canElideForScope(bindings, index + 1, returnExpr, pool);
            PrimitiveVarContext innerCtx = loopVarBounds != null
                    ? PrimitiveVarContext.bindLong(varCtx, varSlotIndex, loopVarBounds, curSlot)
                    : PrimitiveVarContext.without(varCtx, varSlotIndex);

            if (elideBind) {
                Label loopStart = cob.newLabel();
                Label loopEnd = cob.newLabel();
                cob.labelBinding(loopStart);
                emitForLoop(cob, bindings, index + 1, returnExpr, builderSlot,
                        pool, controllerSlot, storeSlot, contextNodeSlot, innerCtx);
                emitRangeStepAndBranch(cob, curSlot, endSlot, loopStart, loopEnd);
                cob.labelBinding(loopEnd);
            } else {
                int prevSlot = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aload(controllerSlot);
                cob.loadConstant(varSlotIndex);
                cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "lookupVariable", MTD_LOOKUP_VAR);
                cob.astore(prevSlot);

                cob.trying(tryCob -> {
                    Label loopStart = tryCob.newLabel();
                    Label loopEnd = tryCob.newLabel();
                    tryCob.labelBinding(loopStart);
                    tryCob.aload(controllerSlot);
                    tryCob.loadConstant(varSlotIndex);
                    tryCob.lload(curSlot);
                    tryCob.invokestatic(XPathBytecodeCompiler.CD_INTEGER_VALUE, "of",
                            MethodTypeDesc.of(XPathBytecodeCompiler.CD_INTEGER_VALUE, ConstantDescs.CD_long));
                    tryCob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "bindVariable", MTD_BIND_VAR);

                    emitForLoop(tryCob, bindings, index + 1, returnExpr, builderSlot,
                            pool, controllerSlot, storeSlot, contextNodeSlot, innerCtx);
                    emitRangeStepAndBranch(tryCob, curSlot, endSlot, loopStart, loopEnd);
                    tryCob.labelBinding(loopEnd);
                    restoreVariableSlot(tryCob, controllerSlot, varSlotIndex, prevSlot);
                }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
                    int exSlot = catchCob.allocateLocal(TypeKind.REFERENCE);
                    catchCob.astore(exSlot);
                    restoreVariableSlot(catchCob, controllerSlot, varSlotIndex, prevSlot);
                    catchCob.aload(exSlot);
                    catchCob.athrow();
                }));
            }
            cob.labelBinding(skipLoop);
            return;
        }

        int inSeqSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, binding.inExpr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(inSeqSlot);

        Label skipLoop = cob.newLabel();
        cob.aload(inSeqSlot);
        cob.ifnull(skipLoop);
        cob.aload(inSeqSlot);
        cob.invokeinterface(XPathBytecodeCompiler.CD_SEQUENCE, "isEmpty", MethodTypeDesc.of(ConstantDescs.CD_boolean));
        cob.ifne(skipLoop);

        int prevSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.aload(controllerSlot);
        cob.loadConstant(varSlotIndex);
        cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "lookupVariable", MTD_LOOKUP_VAR);
        cob.astore(prevSlot);

        PrimitiveVarContext innerCtx = PrimitiveVarContext.without(varCtx, varSlotIndex);
        cob.trying(tryCob -> {
            int iterSlot = tryCob.allocateLocal(TypeKind.REFERENCE);
            tryCob.aload(inSeqSlot);
            tryCob.invokeinterface(XPathBytecodeCompiler.CD_SEQUENCE, "iterate", MethodTypeDesc.of(CD_SEQ_ITERATOR));
            tryCob.astore(iterSlot);

            Label loopStart = tryCob.newLabel();
            Label loopEnd = tryCob.newLabel();
            tryCob.labelBinding(loopStart);
            tryCob.aload(iterSlot);
            tryCob.invokeinterface(CD_SEQ_ITERATOR, "hasNext", MethodTypeDesc.of(ConstantDescs.CD_boolean));
            tryCob.ifeq(loopEnd);

            int itemSlot = tryCob.allocateLocal(TypeKind.REFERENCE);
            tryCob.aload(iterSlot);
            tryCob.invokeinterface(CD_SEQ_ITERATOR, "next", MethodTypeDesc.of(CD_ITEM));
            tryCob.astore(itemSlot);

            tryCob.aload(controllerSlot);
            tryCob.loadConstant(varSlotIndex);
            tryCob.aload(itemSlot);
            tryCob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "bindVariable", MTD_BIND_VAR);

            emitForLoop(tryCob, bindings, index + 1, returnExpr, builderSlot,
                    pool, controllerSlot, storeSlot, contextNodeSlot, innerCtx);
            tryCob.goto_(loopStart);

            tryCob.labelBinding(loopEnd);
            restoreVariableSlot(tryCob, controllerSlot, varSlotIndex, prevSlot);
        }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
            int exSlot = catchCob.allocateLocal(TypeKind.REFERENCE);
            catchCob.astore(exSlot);
            restoreVariableSlot(catchCob, controllerSlot, varSlotIndex, prevSlot);
            catchCob.aload(exSlot);
            catchCob.athrow();
        }));
        cob.labelBinding(skipLoop);
    }

    private static void emitRangeStepAndBranch(CodeBuilder cob, int curSlot, int endSlot, Label loopStart, Label loopEnd) {
        cob.lload(curSlot);
        cob.lload(endSlot);
        cob.lcmp();
        cob.ifeq(loopEnd);
        cob.lload(curSlot);
        cob.lconst_1();
        cob.ladd();
        cob.lstore(curSlot);
        cob.goto_(loopStart);
    }

    private static XPathNode unwrapSingleItem(XPathNode node) {
        XPathNode cur = node;
        while (cur instanceof SequenceConstructorExpr sce && sce.items() != null && sce.items().size() == 1) {
            cur = sce.items().get(0);
        }
        return cur;
    }

    private static boolean canElideNodeScope(XPathNode node, StylesheetConstantPool pool) {
        if (node == null) {
            return true;
        }
        if (pool != null && XPathAstAnalysis.exceedsLimit(
                node, XPathBytecodeCompiler.XPATH_OUTLINE_BYTE_THRESHOLD, XPathBytecodeCompiler.XPATH_OUTLINE_DEPTH_THRESHOLD)) {
            return false;
        }
        return XPathBytecodeCompiler.canEmitDirectInternal(node)
                && !XPathAstAnalysis.containsInlineFunction(node)
                && (pool == null || !XPathAstAnalysis.needsStreamingGuard(node));
    }

    private static boolean canElideLetScope(List<LetExpr.LetBinding> bindings, int nextIndex, XPathNode returnExpr, StylesheetConstantPool pool) {
        for (int i = nextIndex; i < bindings.size(); i++) {
            if (!canElideNodeScope(bindings.get(i).assignExpr(), pool)) {
                return false;
            }
        }
        return canElideNodeScope(returnExpr, pool);
    }

    private static boolean canElideForScope(List<ForExpr.ForBinding> bindings, int nextIndex, XPathNode returnExpr, StylesheetConstantPool pool) {
        for (int i = nextIndex; i < bindings.size(); i++) {
            if (!canElideNodeScope(bindings.get(i).inExpr(), pool)) {
                return false;
            }
        }
        return canElideNodeScope(returnExpr, pool);
    }

    private static boolean canElideQuantifiedScope(List<QuantifiedExpr.QuantBinding> bindings, int nextIndex, XPathNode satisfiesExpr, StylesheetConstantPool pool) {
        for (int i = nextIndex; i < bindings.size(); i++) {
            if (!canElideNodeScope(bindings.get(i).inExpr(), pool)) {
                return false;
            }
        }
        return canElideNodeScope(satisfiesExpr, pool);
    }

    private static void restoreVariableSlot(CodeBuilder cob, int controllerSlot, int varSlotIndex, int prevSlot) {
        cob.aload(controllerSlot);
        cob.loadConstant(varSlotIndex);
        cob.aload(prevSlot);
        cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "bindVariable", MTD_BIND_VAR);
    }

    static boolean isSupportedQuantified(QuantifiedExpr q, boolean requireDirect) {
        if (q == null || q.bindings().isEmpty() || q.satisfiesExpr() == null) {
            return false;
        }
        for (QuantifiedExpr.QuantBinding binding : q.bindings()) {
            if (binding.slotIndex() < 0 || binding.inExpr() == null) {
                return false;
            }
            if (requireDirect && !XPathBytecodeCompiler.canEmitDirectInternal(binding.inExpr())) {
                return false;
            }
        }
        return !requireDirect || XPathBytecodeCompiler.canEmitDirectInternal(q.satisfiesExpr());
    }

    static void emitQuantified(CodeBuilder cob, QuantifiedExpr q, StylesheetConstantPool pool,
                               int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitQuantified(cob, q, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitQuantified(CodeBuilder cob, QuantifiedExpr q, StylesheetConstantPool pool,
                               int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        emitQuantifiedTest(cob, q, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
    }

    static void emitQuantifiedTest(CodeBuilder cob, QuantifiedExpr q, StylesheetConstantPool pool,
                                   int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitQuantifiedTest(cob, q, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitQuantifiedTest(CodeBuilder cob, QuantifiedExpr q, StylesheetConstantPool pool,
                                   int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        emitQuantifiedLoop(cob, q.isEvery(), q.bindings(), 0, q.satisfiesExpr(),
                pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
    }

    private static void emitQuantifiedLoop(CodeBuilder cob, boolean isEvery, List<QuantifiedExpr.QuantBinding> bindings,
                                           int index, XPathNode satisfiesExpr, StylesheetConstantPool pool,
                                           int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (index >= bindings.size()) {
            XPathBytecodeCompiler.emitTest(cob, satisfiesExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        QuantifiedExpr.QuantBinding binding = bindings.get(index);
        int varSlotIndex = binding.slotIndex();
        int resultSlot = cob.allocateLocal(TypeKind.INT);
        if (isEvery) cob.iconst_1(); else cob.iconst_0();
        cob.istore(resultSlot);

        XPathNode rangeCandidate = unwrapSingleItem(binding.inExpr());
        if (rangeCandidate instanceof BinaryExpr bin && bin.op() == BinaryOp.TO
                && XPathPrimitiveBytecodeCompiler.canEmitLong(bin.left(), pool, varCtx)
                && XPathPrimitiveBytecodeCompiler.canEmitLong(bin.right(), pool, varCtx)) {
            XPathPrimitiveBytecodeCompiler.LongBounds startBounds =
                    XPathPrimitiveBytecodeCompiler.longBounds(bin.left(), pool, varCtx);
            XPathPrimitiveBytecodeCompiler.LongBounds endBounds =
                    XPathPrimitiveBytecodeCompiler.longBounds(bin.right(), pool, varCtx);
            XPathPrimitiveBytecodeCompiler.LongBounds loopVarBounds =
                    (startBounds != null && endBounds != null && startBounds.min() <= endBounds.max())
                            ? new XPathPrimitiveBytecodeCompiler.LongBounds(startBounds.min(), endBounds.max())
                            : null;

            int curSlot = cob.allocateLocal(TypeKind.LONG);
            int endSlot = cob.allocateLocal(TypeKind.LONG);
            XPathPrimitiveBytecodeCompiler.emitLong(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.lstore(curSlot);
            XPathPrimitiveBytecodeCompiler.emitLong(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.lstore(endSlot);

            Label skipLoop = cob.newLabel();
            cob.lload(curSlot);
            cob.lload(endSlot);
            cob.lcmp();
            cob.ifgt(skipLoop);

            boolean elideBind = loopVarBounds != null && canElideQuantifiedScope(bindings, index + 1, satisfiesExpr, pool);
            PrimitiveVarContext innerCtx = loopVarBounds != null
                    ? PrimitiveVarContext.bindLong(varCtx, varSlotIndex, loopVarBounds, curSlot)
                    : PrimitiveVarContext.without(varCtx, varSlotIndex);

            if (elideBind) {
                Label loopStart = cob.newLabel();
                Label loopEnd = cob.newLabel();
                cob.labelBinding(loopStart);
                emitQuantifiedLoop(cob, isEvery, bindings, index + 1, satisfiesExpr,
                        pool, controllerSlot, storeSlot, contextNodeSlot, innerCtx);
                Label continueLoop = cob.newLabel();
                if (isEvery) {
                    cob.ifne(continueLoop);
                    cob.iconst_0();
                } else {
                    cob.ifeq(continueLoop);
                    cob.iconst_1();
                }
                cob.istore(resultSlot);
                cob.goto_(loopEnd);
                cob.labelBinding(continueLoop);
                emitRangeStepAndBranch(cob, curSlot, endSlot, loopStart, loopEnd);
                cob.labelBinding(loopEnd);
            } else {
                int prevSlot = cob.allocateLocal(TypeKind.REFERENCE);
                cob.aload(controllerSlot);
                cob.loadConstant(varSlotIndex);
                cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "lookupVariable", MTD_LOOKUP_VAR);
                cob.astore(prevSlot);

                cob.trying(tryCob -> {
                    Label loopStart = tryCob.newLabel();
                    Label loopEnd = tryCob.newLabel();
                    tryCob.labelBinding(loopStart);
                    tryCob.aload(controllerSlot);
                    tryCob.loadConstant(varSlotIndex);
                    tryCob.lload(curSlot);
                    tryCob.invokestatic(XPathBytecodeCompiler.CD_INTEGER_VALUE, "of",
                            MethodTypeDesc.of(XPathBytecodeCompiler.CD_INTEGER_VALUE, ConstantDescs.CD_long));
                    tryCob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "bindVariable", MTD_BIND_VAR);

                    emitQuantifiedLoop(tryCob, isEvery, bindings, index + 1, satisfiesExpr,
                            pool, controllerSlot, storeSlot, contextNodeSlot, innerCtx);
                    Label continueLoop = tryCob.newLabel();
                    if (isEvery) {
                        tryCob.ifne(continueLoop);
                        tryCob.iconst_0();
                    } else {
                        tryCob.ifeq(continueLoop);
                        tryCob.iconst_1();
                    }
                    tryCob.istore(resultSlot);
                    tryCob.goto_(loopEnd);
                    tryCob.labelBinding(continueLoop);
                    emitRangeStepAndBranch(tryCob, curSlot, endSlot, loopStart, loopEnd);
                    tryCob.labelBinding(loopEnd);
                    restoreVariableSlot(tryCob, controllerSlot, varSlotIndex, prevSlot);
                }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
                    int exSlot = catchCob.allocateLocal(TypeKind.REFERENCE);
                    catchCob.astore(exSlot);
                    restoreVariableSlot(catchCob, controllerSlot, varSlotIndex, prevSlot);
                    catchCob.aload(exSlot);
                    catchCob.athrow();
                }));
            }
            cob.labelBinding(skipLoop);
            cob.iload(resultSlot);
            return;
        }

        int inSeqSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, binding.inExpr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(inSeqSlot);

        Label skipLoop = cob.newLabel();
        cob.aload(inSeqSlot);
        cob.ifnull(skipLoop);
        cob.aload(inSeqSlot);
        cob.invokeinterface(XPathBytecodeCompiler.CD_SEQUENCE, "isEmpty", MethodTypeDesc.of(ConstantDescs.CD_boolean));
        cob.ifne(skipLoop);

        int prevSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.aload(controllerSlot);
        cob.loadConstant(varSlotIndex);
        cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "lookupVariable", MTD_LOOKUP_VAR);
        cob.astore(prevSlot);

        PrimitiveVarContext innerCtx = PrimitiveVarContext.without(varCtx, varSlotIndex);
        cob.trying(tryCob -> {
            int iterSlot = tryCob.allocateLocal(TypeKind.REFERENCE);
            tryCob.aload(inSeqSlot);
            tryCob.invokeinterface(XPathBytecodeCompiler.CD_SEQUENCE, "iterate", MethodTypeDesc.of(CD_SEQ_ITERATOR));
            tryCob.astore(iterSlot);

            Label loopStart = tryCob.newLabel();
            Label loopEnd = tryCob.newLabel();
            tryCob.labelBinding(loopStart);
            tryCob.aload(iterSlot);
            tryCob.invokeinterface(CD_SEQ_ITERATOR, "hasNext", MethodTypeDesc.of(ConstantDescs.CD_boolean));
            tryCob.ifeq(loopEnd);

            int itemSlot = tryCob.allocateLocal(TypeKind.REFERENCE);
            tryCob.aload(iterSlot);
            tryCob.invokeinterface(CD_SEQ_ITERATOR, "next", MethodTypeDesc.of(CD_ITEM));
            tryCob.astore(itemSlot);

            tryCob.aload(controllerSlot);
            tryCob.loadConstant(varSlotIndex);
            tryCob.aload(itemSlot);
            tryCob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "bindVariable", MTD_BIND_VAR);

            emitQuantifiedLoop(tryCob, isEvery, bindings, index + 1, satisfiesExpr,
                    pool, controllerSlot, storeSlot, contextNodeSlot, innerCtx);
            Label continueLoop = tryCob.newLabel();
            if (isEvery) {
                tryCob.ifne(continueLoop);
                tryCob.iconst_0();
            } else {
                tryCob.ifeq(continueLoop);
                tryCob.iconst_1();
            }
            tryCob.istore(resultSlot);
            tryCob.goto_(loopEnd);
            tryCob.labelBinding(continueLoop);
            tryCob.goto_(loopStart);

            tryCob.labelBinding(loopEnd);
            restoreVariableSlot(tryCob, controllerSlot, varSlotIndex, prevSlot);
        }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
            int exSlot = catchCob.allocateLocal(TypeKind.REFERENCE);
            catchCob.astore(exSlot);
            restoreVariableSlot(catchCob, controllerSlot, varSlotIndex, prevSlot);
            catchCob.aload(exSlot);
            catchCob.athrow();
        }));
        cob.labelBinding(skipLoop);
        cob.iload(resultSlot);
    }

    static boolean isSupportedSequenceConstructor(SequenceConstructorExpr seq, boolean requireDirect) {
        if (seq == null || seq.items() == null
                || seq.items().size() > XPathCoreBytecodeHelper.MAX_INLINE_CONSTRUCTOR_ELEMENTS) {
            return false;
        }
        return !requireDirect || XPathCoreBytecodeHelper.allArgsSupported(seq.items());
    }

    static void emitSequenceConstructor(CodeBuilder cob, SequenceConstructorExpr seq, StylesheetConstantPool pool,
                                        int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitSequenceConstructor(cob, seq, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitSequenceConstructor(CodeBuilder cob, SequenceConstructorExpr seq, StylesheetConstantPool pool,
                                        int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        List<XPathNode> items = seq.items();
        if (items.isEmpty()) {
            cob.invokestatic(XPathBytecodeCompiler.CD_SEQUENCE, "empty",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE), true);
            return;
        }
        if (items.size() == 1) {
            XPathBytecodeCompiler.emitSubExpr(cob, items.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (pool != null && pool.hasXPathOutliningSupport()
                && (items.size() > MAX_SEQUENCE_ITEMS_PER_CHUNK
                || XPathAstAnalysis.exceedsLimit(seq, MAX_SEQUENCE_BYTES_PER_CHUNK, 48))) {
            emitChunkedSequenceItems(cob, items, pool, controllerSlot, storeSlot, contextNodeSlot);
            return;
        }
        emitInlineSequenceItems(cob, items, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
    }

    private static void emitChunkedSequenceItems(CodeBuilder cob, List<XPathNode> items, StylesheetConstantPool pool,
                                                 int controllerSlot, int storeSlot, int contextNodeSlot) {
        List<List<XPathNode>> groups = partitionItems(items);
        if (groups.size() == 1) {
            emitInlineSequenceItems(cob, groups.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
            return;
        }
        if (groups.size() > MAX_SEQUENCE_ITEMS_PER_CHUNK) {
            int builderSlot = cob.allocateLocal(TypeKind.REFERENCE);
            int partSlot = cob.allocateLocal(TypeKind.REFERENCE);
            cob.invokestatic(XPathBytecodeCompiler.CD_SEQUENCE, "builder", MethodTypeDesc.of(CD_SEQ_BUILDER), true);
            cob.astore(builderSlot);

            for (int start = 0; start < groups.size(); start += MAX_SEQUENCE_ITEMS_PER_CHUNK) {
                int end = Math.min(start + MAX_SEQUENCE_ITEMS_PER_CHUNK, groups.size());
                List<List<XPathNode>> superGroup = groups.subList(start, end);
                String superChunk = pool.registerXPathChunk((chunkCob, cs, ss, cns) ->
                        emitGroupBatch(chunkCob, superGroup, pool, cs, ss, cns));
                cob.aload(0);
                cob.aload(controllerSlot);
                cob.aload(storeSlot);
                cob.iload(contextNodeSlot);
                cob.invokevirtual(pool.ownerClass(), superChunk, MethodDescriptors.MTD_XPATH_CHUNK);
                cob.astore(partSlot);
                cob.aload(builderSlot);
                cob.aload(partSlot);
                cob.invokevirtual(CD_SEQ_BUILDER, "addSequence", MethodTypeDesc.of(CD_SEQ_BUILDER, XPathBytecodeCompiler.CD_SEQUENCE));
                cob.pop();
            }

            cob.aload(builderSlot);
            cob.invokevirtual(CD_SEQ_BUILDER, "build", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE));
            return;
        }
        emitGroupBatch(cob, groups, pool, controllerSlot, storeSlot, contextNodeSlot);
    }

    private static void emitGroupBatch(CodeBuilder cob, List<List<XPathNode>> groups, StylesheetConstantPool pool,
                                       int controllerSlot, int storeSlot, int contextNodeSlot) {
        int builderSlot = cob.allocateLocal(TypeKind.REFERENCE);
        int partSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.invokestatic(XPathBytecodeCompiler.CD_SEQUENCE, "builder", MethodTypeDesc.of(CD_SEQ_BUILDER), true);
        cob.astore(builderSlot);

        for (List<XPathNode> group : groups) {
            if (group.size() == 1) {
                XPathBytecodeCompiler.emitSubExpr(cob, group.get(0), pool, controllerSlot, storeSlot, contextNodeSlot);
            } else {
                String chunkName = pool.registerXPathChunk((chunkCob, cs, ss, cns) ->
                        emitInlineSequenceItems(chunkCob, group, pool, cs, ss, cns, PrimitiveVarContext.EMPTY));
                cob.aload(0);
                cob.aload(controllerSlot);
                cob.aload(storeSlot);
                cob.iload(contextNodeSlot);
                cob.invokevirtual(pool.ownerClass(), chunkName, MethodDescriptors.MTD_XPATH_CHUNK);
            }
            cob.astore(partSlot);
            cob.aload(builderSlot);
            cob.aload(partSlot);
            cob.invokevirtual(CD_SEQ_BUILDER, "addSequence", MethodTypeDesc.of(CD_SEQ_BUILDER, XPathBytecodeCompiler.CD_SEQUENCE));
            cob.pop();
        }

        cob.aload(builderSlot);
        cob.invokevirtual(CD_SEQ_BUILDER, "build", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE));
    }

    private static List<List<XPathNode>> partitionItems(List<XPathNode> items) {
        List<List<XPathNode>> groups = new ArrayList<>();
        List<XPathNode> current = new ArrayList<>();
        int currentBytes = 20;
        for (XPathNode item : items) {
            int itemBytes = 10 + XPathAstAnalysis.estimateBytecodeSize(item);
            if (!current.isEmpty() && (current.size() >= MAX_SEQUENCE_ITEMS_PER_CHUNK
                    || currentBytes + itemBytes > MAX_SEQUENCE_BYTES_PER_CHUNK)) {
                groups.add(current);
                current = new ArrayList<>();
                currentBytes = 20;
            }
            current.add(item);
            currentBytes += itemBytes;
        }
        if (!current.isEmpty()) {
            groups.add(current);
        }
        return groups;
    }

    private static void emitInlineSequenceItems(CodeBuilder cob, List<XPathNode> items, StylesheetConstantPool pool,
                                                int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (items.size() == 2) {
            int s0 = cob.allocateLocal(TypeKind.REFERENCE);
            int s1 = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitSubExpr(cob, items.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(s0);
            XPathBytecodeCompiler.emitSubExpr(cob, items.get(1), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(s1);
            cob.aload(s0);
            cob.aload(s1);
            cob.invokestatic(XPathBytecodeCompiler.CD_SEQUENCE, "concat",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE), true);
            return;
        }
        int builderSlot = cob.allocateLocal(TypeKind.REFERENCE);
        int itemSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.invokestatic(XPathBytecodeCompiler.CD_SEQUENCE, "builder", MethodTypeDesc.of(CD_SEQ_BUILDER), true);
        cob.astore(builderSlot);
        for (XPathNode item : items) {
            XPathBytecodeCompiler.emitSubExpr(cob, item, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(itemSlot);
            cob.aload(builderSlot);
            cob.aload(itemSlot);
            cob.invokevirtual(CD_SEQ_BUILDER, "addSequence", MethodTypeDesc.of(CD_SEQ_BUILDER, XPathBytecodeCompiler.CD_SEQUENCE));
            cob.pop();
        }
        cob.aload(builderSlot);
        cob.invokevirtual(CD_SEQ_BUILDER, "build", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE));
    }
}
