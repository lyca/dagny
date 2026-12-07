// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.XsCastHelper;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Bytecode compiler for XPath 3.1 type expressions: {@link InstanceOfExpr},
 * {@link TreatExpr}, {@link CastExpr}, and {@link CastableExpr}.
 */
final class XPathTypeBytecodeCompiler {

    private static final MethodTypeDesc MTD_MATCHES_SEQUENCE_TYPE = MethodTypeDesc.of(
            ConstantDescs.CD_boolean,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_SEQUENCE_TYPE);

    private static final MethodTypeDesc MTD_TREAT_AS = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_SEQUENCE_TYPE);

    private static final MethodTypeDesc MTD_CAST_AS = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_SEQUENCE,
            ConstantDescs.CD_String,
            ConstantDescs.CD_boolean);

    private static final MethodTypeDesc MTD_CASTABLE_AS = MethodTypeDesc.of(
            ConstantDescs.CD_boolean,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_SEQUENCE,
            ConstantDescs.CD_String,
            ConstantDescs.CD_boolean);

    private static final MethodTypeDesc MTD_CAST_ATOMIC_TYPE = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_ATOMIC_TYPE,
            ConstantDescs.CD_boolean);

    private static final MethodTypeDesc MTD_CASTABLE_ATOMIC_TYPE = MethodTypeDesc.of(
            ConstantDescs.CD_boolean,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_ATOMIC_TYPE,
            ConstantDescs.CD_boolean);

    private static final MethodTypeDesc MTD_CAST_ATOMIC_ITEM_TYPE = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_ATOMIC_ITEM_TYPE,
            ConstantDescs.CD_boolean);

    private static final MethodTypeDesc MTD_CASTABLE_ATOMIC_ITEM_TYPE = MethodTypeDesc.of(
            ConstantDescs.CD_boolean,
            MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_SEQUENCE,
            MethodDescriptors.CD_ATOMIC_ITEM_TYPE,
            ConstantDescs.CD_boolean);

    private XPathTypeBytecodeCompiler() {}

    static boolean isSupportedInstanceOf(InstanceOfExpr expr, boolean requireDirect) {
        return expr != null && expr.expr() != null && expr.sequenceType() != null
                && (!requireDirect || XPathBytecodeCompiler.canEmitDirectInternal(expr.expr()));
    }

    static boolean isSupportedTreat(TreatExpr expr, boolean requireDirect) {
        return expr != null && expr.expr() != null && expr.sequenceType() != null
                && (!requireDirect || XPathBytecodeCompiler.canEmitDirectInternal(expr.expr()));
    }

    static boolean isSupportedCast(CastExpr expr, boolean requireDirect) {
        return expr != null && expr.expr() != null && expr.singleType() != null
                && (!requireDirect || XPathBytecodeCompiler.canEmitDirectInternal(expr.expr()));
    }

    static boolean isSupportedCastable(CastableExpr expr, boolean requireDirect) {
        return expr != null && expr.expr() != null && expr.singleType() != null
                && (!requireDirect || XPathBytecodeCompiler.canEmitDirectInternal(expr.expr()));
    }

    static void emitInstanceOf(CodeBuilder cob, InstanceOfExpr expr, StylesheetConstantPool pool,
                               int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        emitInstanceOfTest(cob, expr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
    }

    static void emitInstanceOfTest(CodeBuilder cob, InstanceOfExpr expr, StylesheetConstantPool pool,
                                   int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, expr.expr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(seqSlot);
        cob.aload(controllerSlot);
        cob.aload(seqSlot);
        emitLoadSequenceType(cob, expr.sequenceType(), pool);
        cob.invokestatic(MethodDescriptors.CD_TYPE_VALIDATOR, "matchesSequenceType", MTD_MATCHES_SEQUENCE_TYPE);
    }

    static void emitTreat(CodeBuilder cob, TreatExpr expr, StylesheetConstantPool pool,
                          int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, expr.expr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(seqSlot);
        cob.aload(controllerSlot);
        cob.aload(seqSlot);
        emitLoadSequenceType(cob, expr.sequenceType(), pool);
        cob.invokestatic(MethodDescriptors.CD_TYPE_VALIDATOR, "treatAs", MTD_TREAT_AS);
    }

    static void emitCast(CodeBuilder cob, CastExpr expr, StylesheetConstantPool pool,
                         int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, expr.expr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(seqSlot);
        cob.aload(controllerSlot);
        cob.aload(seqSlot);
        String targetType = expr.singleType().targetType();
        String clean = XsCastHelper.stripXsPrefix(targetType);
        AtomicType primitive = XsCastHelper.toPrimitiveAtomicType(clean);
        if (primitive != null) {
            emitLoadAtomicType(cob, primitive, pool);
            if (expr.singleType().allowsEmpty()) cob.iconst_1(); else cob.iconst_0();
            cob.invokestatic(MethodDescriptors.CD_TYPE_VALIDATOR, "castToAtomicType", MTD_CAST_ATOMIC_TYPE);
            return;
        }
        AtomicItemType derived = AtomicItemType.fromSchemaTypeName(clean);
        if (derived != null && derived != AtomicItemType.ANY_ATOMIC_TYPE && derived != AtomicItemType.NOTATION) {
            emitLoadAtomicItemType(cob, derived, pool);
            if (expr.singleType().allowsEmpty()) cob.iconst_1(); else cob.iconst_0();
            cob.invokestatic(MethodDescriptors.CD_TYPE_VALIDATOR, "castToAtomicItemType", MTD_CAST_ATOMIC_ITEM_TYPE);
            return;
        }
        cob.loadConstant(targetType);
        if (expr.singleType().allowsEmpty()) cob.iconst_1(); else cob.iconst_0();
        cob.invokestatic(MethodDescriptors.CD_TYPE_VALIDATOR, "castAs", MTD_CAST_AS);
    }

    static void emitCastable(CodeBuilder cob, CastableExpr expr, StylesheetConstantPool pool,
                             int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        emitCastableTest(cob, expr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
    }

    static void emitCastableTest(CodeBuilder cob, CastableExpr expr, StylesheetConstantPool pool,
                                 int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, expr.expr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(seqSlot);
        cob.aload(controllerSlot);
        cob.aload(seqSlot);
        String targetType = expr.singleType().targetType();
        String clean = XsCastHelper.stripXsPrefix(targetType);
        AtomicType primitive = XsCastHelper.toPrimitiveAtomicType(clean);
        if (primitive != null) {
            emitLoadAtomicType(cob, primitive, pool);
            if (expr.singleType().allowsEmpty()) cob.iconst_1(); else cob.iconst_0();
            cob.invokestatic(MethodDescriptors.CD_TYPE_VALIDATOR, "castableAsAtomicType", MTD_CASTABLE_ATOMIC_TYPE);
            return;
        }
        AtomicItemType derived = AtomicItemType.fromSchemaTypeName(clean);
        if (derived != null && derived != AtomicItemType.ANY_ATOMIC_TYPE && derived != AtomicItemType.NOTATION) {
            emitLoadAtomicItemType(cob, derived, pool);
            if (expr.singleType().allowsEmpty()) cob.iconst_1(); else cob.iconst_0();
            cob.invokestatic(MethodDescriptors.CD_TYPE_VALIDATOR, "castableAsAtomicItemType", MTD_CASTABLE_ATOMIC_ITEM_TYPE);
            return;
        }
        cob.loadConstant(targetType);
        if (expr.singleType().allowsEmpty()) cob.iconst_1(); else cob.iconst_0();
        cob.invokestatic(MethodDescriptors.CD_TYPE_VALIDATOR, "castableAs", MTD_CASTABLE_AS);
    }

    static void emitLoadSequenceType(CodeBuilder cob, SequenceType sequenceType, StylesheetConstantPool pool) {
        if (sequenceType == null) {
            cob.aconst_null();
            return;
        }
        if (pool != null) {
            int idx = pool.registerObject(sequenceType);
            BytecodeCompiler.emitLoadConstant(cob, idx, MethodDescriptors.CD_SEQUENCE_TYPE);
        } else {
            cob.loadConstant(sequenceType.toString());
            cob.invokestatic(MethodDescriptors.CD_TYPE_VALIDATOR, "parseSequenceType",
                    MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE_TYPE, ConstantDescs.CD_String));
        }
    }

    static void emitLoadAtomicType(CodeBuilder cob, AtomicType atomicType, StylesheetConstantPool pool) {
        if (pool != null) {
            int idx = pool.registerObject(atomicType);
            BytecodeCompiler.emitLoadConstant(cob, idx, MethodDescriptors.CD_ATOMIC_TYPE);
        } else {
            cob.getstatic(MethodDescriptors.CD_ATOMIC_TYPE, atomicType.name(), MethodDescriptors.CD_ATOMIC_TYPE);
        }
    }

    static void emitLoadAtomicItemType(CodeBuilder cob, AtomicItemType atomicItemType, StylesheetConstantPool pool) {
        if (pool != null) {
            int idx = pool.registerObject(atomicItemType);
            BytecodeCompiler.emitLoadConstant(cob, idx, MethodDescriptors.CD_ATOMIC_ITEM_TYPE);
        } else {
            cob.getstatic(MethodDescriptors.CD_ATOMIC_ITEM_TYPE, atomicItemType.name(), MethodDescriptors.CD_ATOMIC_ITEM_TYPE);
        }
    }
}
