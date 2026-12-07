// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;

/**
 * Bytecode compiler for XPath 3.1 map constructors ({@link MapConstructorExpr}),
 * array constructors ({@link ArrayConstructorExpr}), lookup expressions ({@link LookupExpr}),
 * and simple map ({@link SimpleMapExpr}) expressions.
 */
final class XPathMapArrayBytecodeCompiler {

    private static final ClassDesc CD_MAP_ARRAY_HELPER =
            ClassDesc.of("de.lyca.dagny.runtime.transform.MapArrayRuntimeHelper");
    private static final ClassDesc CD_SIMPLE_MAP_STATE =
            ClassDesc.of("de.lyca.dagny.runtime.transform.MapArrayRuntimeHelper$SimpleMapState");
    private static final ClassDesc CD_MAP_ITEM =
            ClassDesc.of("de.lyca.dagny.runtime.xdm.MapItem");
    private static final ClassDesc CD_MAP_BUILDER =
            ClassDesc.of("de.lyca.dagny.runtime.xdm.MapItem$Builder");
    private static final ClassDesc CD_ARRAY_ITEM =
            ClassDesc.of("de.lyca.dagny.runtime.xdm.ArrayItem");
    private static final ClassDesc CD_THROWABLE =
            ClassDesc.of("java.lang.Throwable");

    private XPathMapArrayBytecodeCompiler() {}

    static boolean isSupportedMapConstructor(MapConstructorExpr mce, boolean requireDirect) {
        if (mce == null || mce.entries() == null
                || mce.entries().size() > XPathCoreBytecodeHelper.MAX_INLINE_CONSTRUCTOR_ELEMENTS) {
            return false;
        }
        if (!requireDirect) {
            return true;
        }
        for (MapEntry entry : mce.entries()) {
            if (!XPathBytecodeCompiler.canEmitDirectInternal(entry.key())
                    || !XPathBytecodeCompiler.canEmitDirectInternal(entry.value())) {
                return false;
            }
        }
        return true;
    }

    static boolean isSupportedArrayConstructor(ArrayConstructorExpr ace, boolean requireDirect) {
        if (ace == null || ace.items() == null
                || ace.items().size() > XPathCoreBytecodeHelper.MAX_INLINE_CONSTRUCTOR_ELEMENTS) {
            return false;
        }
        if (!requireDirect) {
            return true;
        }
        return XPathCoreBytecodeHelper.allArgsSupported(ace.items());
    }

    static boolean isSupportedLookup(LookupExpr lke, boolean requireDirect) {
        if (lke == null) {
            return false;
        }
        if (!requireDirect) {
            return true;
        }
        if (!XPathBytecodeCompiler.canEmitDirectInternal(lke.target())) {
            return false;
        }
        XPathNode keySpec = lke.keySpecifier();
        return keySpec instanceof WildcardExpr || XPathBytecodeCompiler.canEmitDirectInternal(keySpec);
    }

    static boolean isSupportedSimpleMap(SimpleMapExpr sme, boolean requireDirect) {
        if (sme == null) {
            return false;
        }
        if (!requireDirect) {
            return true;
        }
        return XPathBytecodeCompiler.canEmitDirectInternal(sme.left())
                && XPathBytecodeCompiler.canEmitDirectInternal(sme.right());
    }

    static void emitMapConstructor(CodeBuilder cob, MapConstructorExpr mce, StylesheetConstantPool pool,
                                   int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        List<MapEntry> entries = mce.entries();
        if (entries.isEmpty()) {
            cob.getstatic(CD_MAP_ITEM, "EMPTY", CD_MAP_ITEM);
            return;
        }
        int builderSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.invokestatic(CD_MAP_ITEM, "builder", MethodTypeDesc.of(CD_MAP_BUILDER));
        cob.astore(builderSlot);

        int keySlot = cob.allocateLocal(TypeKind.REFERENCE);
        int valSlot = cob.allocateLocal(TypeKind.REFERENCE);
        for (MapEntry entry : entries) {
            XPathBytecodeCompiler.emitSubExpr(cob, entry.key(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(keySlot);
            XPathBytecodeCompiler.emitSubExpr(cob, entry.value(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(valSlot);

            cob.aload(builderSlot);
            cob.aload(keySlot);
            cob.aload(valSlot);
            cob.invokestatic(CD_MAP_ARRAY_HELPER, "putMapConstructorEntry",
                    MethodTypeDesc.of(ConstantDescs.CD_void, CD_MAP_BUILDER,
                            XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE));
        }

        cob.aload(builderSlot);
        cob.invokevirtual(CD_MAP_BUILDER, "build", MethodTypeDesc.of(CD_MAP_ITEM));
    }

    static void emitArrayConstructor(CodeBuilder cob, ArrayConstructorExpr ace, StylesheetConstantPool pool,
                                     int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        List<XPathNode> items = ace.items();
        if (items.isEmpty()) {
            cob.getstatic(CD_ARRAY_ITEM, "EMPTY", CD_ARRAY_ITEM);
            return;
        }
        if (ace.isCurly()) {
            if (items.size() == 1) {
                XPathBytecodeCompiler.emitSubExpr(cob, items.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            } else {
                XPathFlworBytecodeCompiler.emitSequenceConstructor(
                        cob, new SequenceConstructorExpr(items), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            }
            cob.invokestatic(CD_ARRAY_ITEM, "ofItems",
                    MethodTypeDesc.of(CD_ARRAY_ITEM, XPathBytecodeCompiler.CD_SEQUENCE));
            return;
        }
        int count = items.size();
        int arrSlot = cob.allocateLocal(TypeKind.REFERENCE);
        int elemSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.loadConstant(count);
        cob.anewarray(XPathBytecodeCompiler.CD_SEQUENCE);
        cob.astore(arrSlot);
        for (int i = 0; i < count; i++) {
            XPathBytecodeCompiler.emitSubExpr(cob, items.get(i), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(elemSlot);
            cob.aload(arrSlot);
            cob.loadConstant(i);
            cob.aload(elemSlot);
            cob.aastore();
        }
        cob.aload(arrSlot);
        cob.invokestatic(CD_MAP_ARRAY_HELPER, "createSquareArray",
                MethodTypeDesc.of(CD_ARRAY_ITEM, MethodDescriptors.CD_SEQUENCE_ARRAY));
    }

    static void emitLookup(CodeBuilder cob, LookupExpr lke, StylesheetConstantPool pool,
                           int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int targetSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, lke.target(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(targetSlot);

        Label emptyLabel = cob.newLabel();
        Label doneLabel = cob.newLabel();

        cob.aload(targetSlot);
        cob.ifnull(emptyLabel);
        cob.aload(targetSlot);
        cob.invokeinterface(XPathBytecodeCompiler.CD_SEQUENCE, "isEmpty", MethodTypeDesc.of(ConstantDescs.CD_boolean));
        cob.ifne(emptyLabel);

        XPathNode keySpec = lke.keySpecifier();
        boolean isWildcard = keySpec instanceof WildcardExpr;
        if (isWildcard) {
            cob.aload(targetSlot);
            cob.aconst_null();
            cob.iconst_1();
        } else {
            int keySlot = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitSubExpr(cob, keySpec, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(keySlot);
            cob.aload(targetSlot);
            cob.aload(keySlot);
            cob.iconst_0();
        }
        cob.invokestatic(CD_MAP_ARRAY_HELPER, "lookup",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE,
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE, ConstantDescs.CD_boolean));
        cob.goto_(doneLabel);

        cob.labelBinding(emptyLabel);
        cob.invokestatic(XPathBytecodeCompiler.CD_SEQUENCE, "empty",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE), true);
        cob.labelBinding(doneLabel);
    }

    static void emitSimpleMap(CodeBuilder cob, SimpleMapExpr sme, StylesheetConstantPool pool,
                              int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int stateSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, sme.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.loadConstant(sme.isSlash() ? 1 : 0);
        cob.invokestatic(CD_MAP_ARRAY_HELPER, "beginSimpleMap",
                MethodTypeDesc.of(CD_SIMPLE_MAP_STATE, XPathBytecodeCompiler.CD_SEQUENCE, ConstantDescs.CD_boolean));
        cob.astore(stateSlot);

        Label emptyLabel = cob.newLabel();
        Label doneLabel = cob.newLabel();
        cob.aload(stateSlot);
        cob.ifnull(emptyLabel);

        boolean compileNeedsPush = XPathAstAnalysis.needsIterationPush(sme.right(), pool != null);
        int iSlot = cob.allocateLocal(TypeKind.INT);
        int countSlot = cob.allocateLocal(TypeKind.INT);
        int itemStoreSlot = cob.allocateLocal(TypeKind.REFERENCE);
        int itemNodeSlot = cob.allocateLocal(TypeKind.INT);
        int pushedSlot = cob.allocateLocal(TypeKind.INT);
        int resSlot = cob.allocateLocal(TypeKind.REFERENCE);

        cob.aload(stateSlot);
        cob.invokevirtual(CD_SIMPLE_MAP_STATE, "count", MethodTypeDesc.of(ConstantDescs.CD_int));
        cob.istore(countSlot);
        cob.iconst_0();
        cob.istore(iSlot);

        Label loop = cob.newLabel();
        Label loopEnd = cob.newLabel();
        cob.labelBinding(loop);
        cob.iload(iSlot);
        cob.iload(countSlot);
        cob.if_icmpge(loopEnd);

        cob.aload(stateSlot);
        cob.iload(iSlot);
        cob.aload(storeSlot);
        cob.invokevirtual(CD_SIMPLE_MAP_STATE, "itemStore",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int, XPathBytecodeCompiler.CD_NODE_STORE));
        cob.astore(itemStoreSlot);

        cob.aload(stateSlot);
        cob.iload(iSlot);
        cob.invokevirtual(CD_SIMPLE_MAP_STATE, "itemNodeId", MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int));
        cob.istore(itemNodeSlot);

        cob.aload(stateSlot);
        cob.aload(controllerSlot);
        cob.iload(iSlot);
        cob.loadConstant(compileNeedsPush ? 1 : 0);
        cob.invokevirtual(CD_SIMPLE_MAP_STATE, "pushIterationIfNeeded",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, XPathBytecodeCompiler.CD_CONTROLLER,
                        ConstantDescs.CD_int, ConstantDescs.CD_boolean));
        cob.istore(pushedSlot);

        cob.trying(tryCob -> {
            XPathBytecodeCompiler.emitSubExpr(tryCob, sme.right(), pool, controllerSlot, itemStoreSlot, itemNodeSlot, varCtx);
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

        cob.aload(stateSlot);
        cob.aload(resSlot);
        cob.invokevirtual(CD_SIMPLE_MAP_STATE, "accept",
                MethodTypeDesc.of(ConstantDescs.CD_void, XPathBytecodeCompiler.CD_SEQUENCE));
        cob.iinc(iSlot, 1);
        cob.goto_(loop);

        cob.labelBinding(loopEnd);
        cob.aload(stateSlot);
        cob.invokevirtual(CD_SIMPLE_MAP_STATE, "finish", MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE));
        cob.goto_(doneLabel);

        cob.labelBinding(emptyLabel);
        cob.invokestatic(XPathBytecodeCompiler.CD_SEQUENCE, "empty",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE), true);
        cob.labelBinding(doneLabel);
    }
}
