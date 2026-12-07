// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Bytecode compiler for XPath filter expressions ({@link FilterExpr}) and their predicates.
 */
final class XPathFilterBytecodeCompiler {

    private static final ClassDesc CD_PATH_HELPER = XPathPathBytecodeCompiler.CD_PATH_HELPER;
    private static final ClassDesc CD_FILTER_STATE = XPathPathBytecodeCompiler.CD_FILTER_STATE;
    private static final ClassDesc CD_THROWABLE = ClassDesc.of("java.lang.Throwable");

    private XPathFilterBytecodeCompiler() {}

    static boolean isSupportedFilter(FilterExpr filter, boolean requireDirect) {
        if (filter.expr() == null) {
            return false;
        }
        if (!requireDirect) {
            return true;
        }
        if (!XPathBytecodeCompiler.canEmitDirectInternal(filter.expr())) {
            return false;
        }
        if (filter.predicates() != null) {
            for (XPathNode pred : filter.predicates()) {
                if (!XPathAstAnalysis.isLastCall(pred) && !XPathBytecodeCompiler.canEmitDirectInternal(pred)) {
                    return false;
                }
            }
        }
        return true;
    }

    static void emitFilter(CodeBuilder cob, FilterExpr filter, StylesheetConstantPool pool,
                           int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        XPathBytecodeCompiler.emitSubExpr(cob, filter.expr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        if (filter.predicates().isEmpty()) {
            return;
        }
        int fsSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.invokestatic(CD_PATH_HELPER, "beginFilter", MethodTypeDesc.of(CD_FILTER_STATE, XPathBytecodeCompiler.CD_SEQUENCE));
        cob.astore(fsSlot);

        Label emptyResult = cob.newLabel();
        Label done = cob.newLabel();
        cob.aload(fsSlot);
        cob.ifnull(emptyResult);

        for (XPathNode pred : filter.predicates()) {
            emitFilterPredicate(cob, pred, fsSlot, emptyResult, pool, controllerSlot, varCtx);
        }

        cob.aload(fsSlot);
        cob.invokevirtual(CD_FILTER_STATE, "finishFilter", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE));
        cob.goto_(done);

        cob.labelBinding(emptyResult);
        cob.invokestatic(XPathBytecodeCompiler.CD_SEQUENCE, "empty", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE), true);
        cob.labelBinding(done);
    }

    private static void emitFilterPredicate(CodeBuilder cob, XPathNode pred, int fsSlot, Label emptyResult,
                                            StylesheetConstantPool pool, int controllerSlot, PrimitiveVarContext varCtx) {
        if (XPathAstAnalysis.isLastCall(pred)) {
            cob.aload(fsSlot);
            cob.invokevirtual(CD_FILTER_STATE, "applyLast", MethodTypeDesc.of(ConstantDescs.CD_boolean));
            cob.ifeq(emptyResult);
            return;
        }
        Long constPos = XPathAstAnalysis.extractConstantPosition(pred);
        if (constPos != null) {
            cob.aload(fsSlot);
            cob.loadConstant(constPos.longValue());
            cob.invokevirtual(CD_FILTER_STATE, "applyPosition", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_long));
            cob.ifeq(emptyResult);
            return;
        }

        boolean compileNeedsPush = XPathAstAnalysis.needsIterationPush(pred, pool != null);
        int iSlot = cob.allocateLocal(TypeKind.INT);
        int countSlot = cob.allocateLocal(TypeKind.INT);
        int itemStoreSlot = cob.allocateLocal(TypeKind.REFERENCE);
        int itemNodeSlot = cob.allocateLocal(TypeKind.INT);
        int pushedSlot = cob.allocateLocal(TypeKind.INT);
        int resSlot = cob.allocateLocal(TypeKind.REFERENCE);

        cob.aload(fsSlot);
        cob.invokevirtual(CD_FILTER_STATE, "beginPredicate", ConstantDescs.MTD_void);
        cob.aload(fsSlot);
        cob.invokevirtual(CD_FILTER_STATE, "count", MethodTypeDesc.of(ConstantDescs.CD_int));
        cob.istore(countSlot);
        cob.iconst_0();
        cob.istore(iSlot);

        Label loop = cob.newLabel();
        Label loopEnd = cob.newLabel();
        cob.labelBinding(loop);
        cob.iload(iSlot);
        cob.iload(countSlot);
        cob.if_icmpge(loopEnd);

        cob.aload(fsSlot);
        cob.iload(iSlot);
        cob.invokevirtual(CD_FILTER_STATE, "itemStore", MethodTypeDesc.of(XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int));
        cob.astore(itemStoreSlot);

        cob.aload(fsSlot);
        cob.iload(iSlot);
        cob.invokevirtual(CD_FILTER_STATE, "itemNodeId", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
        cob.istore(itemNodeSlot);

        cob.aload(fsSlot);
        cob.aload(controllerSlot);
        cob.iload(iSlot);
        cob.loadConstant(compileNeedsPush ? 1 : 0);
        cob.invokevirtual(CD_FILTER_STATE, "pushIterationIfNeeded",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, XPathBytecodeCompiler.CD_CONTROLLER, ConstantDescs.CD_int, ConstantDescs.CD_boolean));
        cob.istore(pushedSlot);

        cob.trying(tryCob -> {
            XPathBytecodeCompiler.emitSubExpr(tryCob, pred, pool, controllerSlot, itemStoreSlot, itemNodeSlot, varCtx);
            tryCob.astore(resSlot);
            Label skipPopTry = tryCob.newLabel();
            tryCob.iload(pushedSlot);
            tryCob.ifeq(skipPopTry);
            tryCob.aload(controllerSlot);
            tryCob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "popIteration", ConstantDescs.MTD_void);
            tryCob.labelBinding(skipPopTry);
        }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
            int exSlot = catchCob.allocateLocal(TypeKind.REFERENCE);
            catchCob.astore(exSlot);
            Label skipPopCatch = catchCob.newLabel();
            catchCob.iload(pushedSlot);
            catchCob.ifeq(skipPopCatch);
            catchCob.aload(controllerSlot);
            catchCob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "popIteration", ConstantDescs.MTD_void);
            catchCob.labelBinding(skipPopCatch);
            catchCob.aload(exSlot);
            catchCob.athrow();
        }));

        cob.aload(fsSlot);
        cob.aload(resSlot);
        cob.iload(iSlot);
        cob.invokevirtual(CD_FILTER_STATE, "acceptIfMatches",
                MethodTypeDesc.of(ConstantDescs.CD_void, XPathBytecodeCompiler.CD_SEQUENCE, ConstantDescs.CD_int));
        cob.iinc(iSlot, 1);
        cob.goto_(loop);

        cob.labelBinding(loopEnd);
        cob.aload(fsSlot);
        cob.invokevirtual(CD_FILTER_STATE, "endPredicate", MethodTypeDesc.of(ConstantDescs.CD_boolean));
        cob.ifeq(emptyResult);
    }
}
