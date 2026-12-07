// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Shared low-level bytecode emission helpers for literals, named variable lookups,
 * short-circuit boolean binary operators, and outlined binary-spine chunking
 * used by {@link XPathBytecodeCompiler}.
 */
final class XPathCoreBytecodeHelper {

    static final int MAX_INLINE_CONSTRUCTOR_ELEMENTS = 250;
    private static final int MAX_BINARY_SPINE_OPS_PER_CHUNK = 40;
    private static final int MAX_BINARY_SPINE_BYTES_PER_CHUNK = 3_500;

    private XPathCoreBytecodeHelper() {}

    static boolean isSupportedLiteral(AtomicItem val) {
        return val instanceof StringValue
                || val instanceof IntegerValue
                || val instanceof BigIntegerValue
                || val instanceof DoubleValue
                || val instanceof BooleanValue
                || val instanceof DecimalValue
                || val instanceof FloatValue;
    }

    static boolean emitLiteral(CodeBuilder cob, AtomicItem val) {
        if (val instanceof StringValue sv) {
            cob.loadConstant(sv.value());
            if (sv.schemaTypeName() != null) {
                cob.loadConstant(sv.schemaTypeName());
                cob.invokestatic(XPathBytecodeCompiler.CD_STRING_VALUE, "of",
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_STRING_VALUE,
                                ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(XPathBytecodeCompiler.CD_STRING_VALUE, "of",
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_STRING_VALUE, ConstantDescs.CD_String));
            }
            return true;
        }
        if (val instanceof IntegerValue iv) {
            cob.loadConstant(iv.asLong());
            if (iv.schemaTypeName() != null) {
                cob.loadConstant(iv.schemaTypeName());
                cob.invokestatic(XPathBytecodeCompiler.CD_INTEGER_VALUE, "of",
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_INTEGER_VALUE,
                                ConstantDescs.CD_long, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(XPathBytecodeCompiler.CD_INTEGER_VALUE, "of",
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_INTEGER_VALUE, ConstantDescs.CD_long));
            }
            return true;
        }
        if (val instanceof BigIntegerValue bv) {
            cob.loadConstant(bv.stringValue());
            if (bv.schemaTypeName() != null) {
                cob.loadConstant(bv.schemaTypeName());
                cob.invokestatic(XPathBytecodeCompiler.CD_BIG_INTEGER_VALUE, "of",
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_BIG_INTEGER_VALUE,
                                ConstantDescs.CD_String, ConstantDescs.CD_String));
            } else {
                cob.invokestatic(XPathBytecodeCompiler.CD_BIG_INTEGER_VALUE, "of",
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_BIG_INTEGER_VALUE, ConstantDescs.CD_String));
            }
            return true;
        }
        if (val instanceof DoubleValue dv) {
            cob.loadConstant(dv.asDouble());
            cob.invokestatic(XPathBytecodeCompiler.CD_DOUBLE_VALUE, "of",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_DOUBLE_VALUE, ConstantDescs.CD_double));
            return true;
        }
        if (val instanceof BooleanValue bv) {
            if (bv.asBoolean()) cob.iconst_1(); else cob.iconst_0();
            cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
            return true;
        }
        if (val instanceof DecimalValue dv) {
            cob.loadConstant(dv.stringValue());
            cob.invokestatic(XPathBytecodeCompiler.CD_DECIMAL_VALUE, "of",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_DECIMAL_VALUE, ConstantDescs.CD_String));
            return true;
        }
        if (val instanceof FloatValue fv) {
            cob.loadConstant(fv.asFloat());
            cob.invokestatic(XPathBytecodeCompiler.CD_FLOAT_VALUE, "of",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_FLOAT_VALUE, ConstantDescs.CD_float));
            return true;
        }
        return false;
    }

    static void emitNamedVariableLookup(CodeBuilder cob, VariableRefExpr vr, StylesheetConstantPool pool,
                                        int controllerSlot, int storeSlot, int contextNodeSlot) {
        StructuredQName qname = vr.qname();
        String localName = qname.localName();
        String varName = qname.prefix().isEmpty() ? localName : qname.prefix() + ":" + localName;
        String eqName = qname.eqName();
        String clark = !qname.prefix().isEmpty() && !qname.uri().isEmpty()
                ? "Q{" + qname.uri() + "}" + localName
                : null;
        boolean hasUri = !qname.uri().isEmpty();

        Label done = cob.newLabel();
        cob.aload(controllerSlot);
        if (eqName != null) cob.loadConstant(eqName); else cob.aconst_null();
        cob.loadConstant(varName);
        if (clark != null) cob.loadConstant(clark); else cob.aconst_null();
        cob.loadConstant(localName);
        cob.loadConstant(hasUri ? 1 : 0);
        cob.invokestatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "lookupNamedVariable",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        ConstantDescs.CD_String, ConstantDescs.CD_String,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_boolean));
        cob.dup();
        cob.ifnonnull(done);
        cob.pop();
        XPathBytecodeCompiler.emitInterpreterFallback(cob, vr, pool, controllerSlot, storeSlot, contextNodeSlot);
        cob.labelBinding(done);
    }

    static void emitBooleanBinary(CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool,
                                  int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (bin.op() == BinaryOp.AND) {
            Label falseLabel = cob.newLabel();
            Label endLabel = cob.newLabel();
            XPathBytecodeCompiler.emitTest(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.ifeq(falseLabel);
            XPathBytecodeCompiler.emitTest(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.goto_(endLabel);
            cob.labelBinding(falseLabel);
            cob.iconst_0();
            cob.labelBinding(endLabel);
        } else {
            Label trueLabel = cob.newLabel();
            Label endLabel = cob.newLabel();
            XPathBytecodeCompiler.emitTest(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.ifne(trueLabel);
            XPathBytecodeCompiler.emitTest(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.goto_(endLabel);
            cob.labelBinding(trueLabel);
            cob.iconst_1();
            cob.labelBinding(endLabel);
        }
    }

    static boolean tryEmitChunkedBinarySpine(CodeBuilder cob, BinaryExpr root, StylesheetConstantPool pool,
                                             int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (pool == null || !pool.hasXPathOutliningSupport()) {
            return false;
        }
        List<BinaryExpr> spine = new ArrayList<>();
        XPathNode cur = root;
        while (cur instanceof BinaryExpr bin && XPathBytecodeCompiler.isSupportedBinaryOp(bin.op())) {
            spine.add(bin);
            cur = bin.left();
        }
        if (spine.size() < 2) {
            return false;
        }
        Collections.reverse(spine); // index 0 = deepest left binary node

        List<List<BinaryExpr>> slices = partitionBinarySpine(spine);
        if (slices.size() <= 1) {
            return false;
        }

        String prevChunkName = null;
        for (int i = 0; i < slices.size() - 1; i++) {
            final List<BinaryExpr> slice = slices.get(i);
            final boolean isFirst = (i == 0);
            final String priorChunk = prevChunkName;
            prevChunkName = pool.registerXPathChunk((chunkCob, cs, ss, cns) ->
                    emitBinarySlice(chunkCob, slice, isFirst, priorChunk, pool, cs, ss, cns));
        }

        emitBinarySlice(cob, slices.get(slices.size() - 1), false, prevChunkName,
                pool, controllerSlot, storeSlot, contextNodeSlot);
        return true;
    }

    private static List<List<BinaryExpr>> partitionBinarySpine(List<BinaryExpr> spine) {
        List<List<BinaryExpr>> slices = new ArrayList<>();
        List<BinaryExpr> current = new ArrayList<>();
        int currentBytes = XPathAstAnalysis.estimateBytecodeSize(spine.get(0).left());

        for (BinaryExpr step : spine) {
            int stepBytes = 35 + XPathAstAnalysis.estimateBytecodeSize(step.right());
            if (!current.isEmpty() && (current.size() >= MAX_BINARY_SPINE_OPS_PER_CHUNK
                    || currentBytes + stepBytes > MAX_BINARY_SPINE_BYTES_PER_CHUNK)) {
                slices.add(current);
                current = new ArrayList<>();
                currentBytes = 20;
            }
            current.add(step);
            currentBytes += stepBytes;
        }
        if (!current.isEmpty()) {
            slices.add(current);
        }
        return slices;
    }

    private static void emitBinarySlice(CodeBuilder cob, List<BinaryExpr> slice, boolean isFirst,
                                        String priorChunkName, StylesheetConstantPool pool,
                                        int controllerSlot, int storeSlot, int contextNodeSlot) {
        int accSlot = cob.allocateLocal(TypeKind.REFERENCE);
        int rightSlot = cob.allocateLocal(TypeKind.REFERENCE);
        if (isFirst) {
            XPathBytecodeCompiler.emitSubExpr(cob, slice.get(0).left(), pool, controllerSlot, storeSlot, contextNodeSlot);
        } else {
            cob.aload(0);
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.invokevirtual(pool.ownerClass(), priorChunkName, MethodDescriptors.MTD_XPATH_CHUNK);
        }
        cob.astore(accSlot);

        for (BinaryExpr step : slice) {
            if (step.op() == BinaryOp.AND || step.op() == BinaryOp.OR) {
                emitLogicalBinaryStep(cob, step, accSlot, pool, controllerSlot, storeSlot, contextNodeSlot);
                cob.astore(accSlot);
                continue;
            }
            XPathBytecodeCompiler.emitSubExpr(cob, step.right(), pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.astore(rightSlot);
            cob.aload(controllerSlot);
            cob.aload(accSlot);
            cob.aload(rightSlot);
            emitBinaryApply(cob, step, pool);
            cob.astore(accSlot);
        }
        cob.aload(accSlot);
    }

    private static void emitLogicalBinaryStep(CodeBuilder cob, BinaryExpr step, int accSlot,
                                              StylesheetConstantPool pool, int controllerSlot,
                                              int storeSlot, int contextNodeSlot) {
        Label shortCircuit = cob.newLabel();
        Label done = cob.newLabel();
        cob.aload(accSlot);
        cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, "test",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, XPathBytecodeCompiler.CD_SEQUENCE));
        if (step.op() == BinaryOp.AND) {
            cob.ifeq(shortCircuit);
            XPathBytecodeCompiler.emitTest(cob, step.right(), pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.goto_(done);
            cob.labelBinding(shortCircuit);
            cob.iconst_0();
        } else {
            cob.ifne(shortCircuit);
            XPathBytecodeCompiler.emitTest(cob, step.right(), pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.goto_(done);
            cob.labelBinding(shortCircuit);
            cob.iconst_1();
        }
        cob.labelBinding(done);
        cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
    }

    static void emitBinaryApply(CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool) {
        if (isGeneralComparison(bin.op()) && pool != null
                && bin.inScopeNamespaces() != null && !bin.inScopeNamespaces().isEmpty()) {
            cob.loadConstant(bin.op().name());
            AstConstantBytecodeHelper.emitLoadConstant(cob, pool.registerObject(bin.inScopeNamespaces()), ConstantDescs.CD_Object);
            cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, "generalCompareWithNamespaces",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                            XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE,
                            ConstantDescs.CD_String, ConstantDescs.CD_Object));
        } else {
            cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, MethodDescriptors.binaryOpMethodName(bin.op()),
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                            XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE));
        }
    }

    static boolean isGeneralComparison(BinaryOp op) {
        return switch (op) {
            case EQ, NE, LT, LE, GT, GE -> true;
            default -> false;
        };
    }

    static boolean allArgsSupported(List<? extends XPathNode> nodes) {
        if (nodes == null) {
            return true;
        }
        for (XPathNode node : nodes) {
            if (!XPathBytecodeCompiler.canEmitDirectInternal(node)) {
                return false;
            }
        }
        return true;
    }
}
