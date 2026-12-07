// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryOp;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NumericOperations;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.math.BigInteger;

/**
 * Unboxed primitive bytecode compiler for XPath integer, floating-point, and comparison fast-paths.
 */
final class XPathPrimitiveBytecodeCompiler {

    record LongBounds(long min, long max) {}

    private static final ClassDesc CD_PRIMITIVE_MATH_HELPER =
            ClassDesc.of("de.lyca.dagny.runtime.transform.PrimitiveMathRuntimeHelper");

    private static final MethodTypeDesc MTD_LONG_BINARY =
            MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_LONG_UNARY =
            MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_LONG_BINARY_OR_BIG =
            MethodTypeDesc.of(XPathBytecodeCompiler.CD_INTEGER_ITEM, ConstantDescs.CD_long, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_LONG_UNARY_OR_BIG =
            MethodTypeDesc.of(XPathBytecodeCompiler.CD_INTEGER_ITEM, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_POS_LAST_LONG =
            MethodTypeDesc.of(ConstantDescs.CD_long, XPathBytecodeCompiler.CD_CONTROLLER, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_COUNT_LONG =
            MethodTypeDesc.of(ConstantDescs.CD_long, XPathBytecodeCompiler.CD_SEQUENCE);
    private static final MethodTypeDesc MTD_NUMBER_DOUBLE =
            MethodTypeDesc.of(ConstantDescs.CD_double, XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_SEQUENCE);
    private static final MethodTypeDesc MTD_BOX_LONG =
            MethodTypeDesc.of(XPathBytecodeCompiler.CD_INTEGER_VALUE, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_BOX_DOUBLE =
            MethodTypeDesc.of(XPathBytecodeCompiler.CD_DOUBLE_VALUE, ConstantDescs.CD_double);
    private static final MethodTypeDesc MTD_BOX_BOOLEAN =
            MethodTypeDesc.of(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean);
    private static final MethodTypeDesc MTD_GET_LOCAL_VAR =
            MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_UNBOX_LONG =
            MethodTypeDesc.of(ConstantDescs.CD_long, XPathBytecodeCompiler.CD_SEQUENCE);
    private static final MethodTypeDesc MTD_UNBOX_DOUBLE =
            MethodTypeDesc.of(ConstantDescs.CD_double, XPathBytecodeCompiler.CD_SEQUENCE);

    private XPathPrimitiveBytecodeCompiler() {}

    static boolean tryEmitSubExpr(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                  int controllerSlot, int storeSlot, int contextNodeSlot) {
        return tryEmitSubExpr(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static boolean tryEmitSubExpr(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                  int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (node instanceof BinaryExpr && canEmitLong(node, pool, varCtx)) {
            emitLong(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.invokestatic(XPathBytecodeCompiler.CD_INTEGER_VALUE, "of", MTD_BOX_LONG);
            return true;
        }
        if (node instanceof BinaryExpr bin && canEmitLongOrBigBinary(bin, pool, varCtx)) {
            emitLongOrBigBinary(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return true;
        }
        if (node instanceof UnaryExpr unary
                && !(unary.op() == UnaryOp.MINUS && unary.operand() instanceof LiteralExpr lit
                        && lit.value() instanceof IntegerValue iv && iv.asLong() == 0L)) {
            if (canEmitLong(unary, pool, varCtx)) {
                emitLong(cob, unary, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.invokestatic(XPathBytecodeCompiler.CD_INTEGER_VALUE, "of", MTD_BOX_LONG);
                return true;
            }
            if (unary.op() == UnaryOp.MINUS && canEmitLong(unary.operand(), pool, varCtx)) {
                emitLong(cob, unary.operand(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, "negLongOrBig", MTD_LONG_UNARY_OR_BIG);
                return true;
            }
        }
        if (node instanceof BinaryExpr bin && canEmitLongComparison(bin, pool, varCtx)) {
            emitLongComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of", MTD_BOX_BOOLEAN);
            return true;
        }
        if ((node instanceof BinaryExpr || node instanceof UnaryExpr) && canEmitDouble(node, pool, varCtx)) {
            emitDouble(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.invokestatic(XPathBytecodeCompiler.CD_DOUBLE_VALUE, "of", MTD_BOX_DOUBLE);
            return true;
        }
        if (node instanceof BinaryExpr bin && canEmitDoubleComparison(bin, pool, varCtx)) {
            emitDoubleComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of", MTD_BOX_BOOLEAN);
            return true;
        }
        return false;
    }

    static boolean tryEmitTest(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                               int controllerSlot, int storeSlot, int contextNodeSlot) {
        return tryEmitTest(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static boolean tryEmitTest(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                               int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (node instanceof BinaryExpr bin && canEmitLongComparison(bin, pool, varCtx)) {
            emitLongComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return true;
        }
        if (node instanceof BinaryExpr bin && canEmitDoubleComparison(bin, pool, varCtx)) {
            emitDoubleComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return true;
        }
        return false;
    }

    static boolean canEmitLong(XPathNode node, StylesheetConstantPool pool) {
        return canEmitLong(node, pool, PrimitiveVarContext.EMPTY);
    }

    static boolean canEmitLong(XPathNode node, StylesheetConstantPool pool, PrimitiveVarContext varCtx) {
        return longBounds(node, pool, varCtx) != null;
    }

    private static boolean canEmitLongOrBigBinary(BinaryExpr bin, StylesheetConstantPool pool, PrimitiveVarContext varCtx) {
        return bin != null
                && isLongArithmeticOp(bin.op())
                && bin.op() != BinaryOp.MOD
                && (bin.staticType() == null || !AtomicItemType.DOUBLE.equals(bin.staticType().itemType()))
                && canEmitLong(bin.left(), pool, varCtx)
                && canEmitLong(bin.right(), pool, varCtx);
    }

    static LongBounds longBounds(XPathNode node, StylesheetConstantPool pool, PrimitiveVarContext varCtx) {
        if (node == null) {
            return null;
        }
        return switch (node) {
            case LiteralExpr lit -> lit.value() instanceof IntegerValue iv
                    ? new LongBounds(iv.asLong(), iv.asLong())
                    : null;
            case VariableRefExpr vr -> variableLongBounds(vr, varCtx);
            case FunctionCallExpr fn -> longFunctionBounds(fn, pool, varCtx);
            case UnaryExpr unary -> {
                if (unary.op() != UnaryOp.PLUS && unary.op() != UnaryOp.MINUS) {
                    yield null;
                }
                LongBounds b = longBounds(unary.operand(), pool, varCtx);
                if (b == null) {
                    yield null;
                }
                if (unary.op() == UnaryOp.PLUS) {
                    yield b;
                }
                if (b.min() == Long.MIN_VALUE) {
                    yield null;
                }
                yield new LongBounds(-b.max(), -b.min());
            }
            case BinaryExpr bin -> {
                if (!isLongArithmeticOp(bin.op())
                        || (bin.staticType() != null && AtomicItemType.DOUBLE.equals(bin.staticType().itemType()))) {
                    yield null;
                }
                LongBounds lb = longBounds(bin.left(), pool, varCtx);
                LongBounds rb = longBounds(bin.right(), pool, varCtx);
                if (lb == null || rb == null) {
                    yield null;
                }
                yield binaryLongBounds(bin.op(), lb, rb);
            }
            default -> null;
        };
    }

    private static LongBounds variableLongBounds(VariableRefExpr vr, PrimitiveVarContext varCtx) {
        if (vr.slotIndex() < 0) {
            return null;
        }
        PrimitiveVarContext.VarBinding binding = PrimitiveVarContext.get(varCtx, vr.slotIndex());
        if (binding != null) {
            return binding.kind() == PrimitiveVarContext.Kind.LONG ? binding.longBounds() : null;
        }
        SequenceType type = vr.staticType();
        if (type == null || type.occurrence() != Occurrence.EXACTLY_ONE
                || !(type.itemType() instanceof AtomicItemType ait)) {
            return null;
        }
        return switch (ait) {
            case LONG -> new LongBounds(Long.MIN_VALUE, Long.MAX_VALUE);
            case INT -> new LongBounds(Integer.MIN_VALUE, Integer.MAX_VALUE);
            case SHORT -> new LongBounds(Short.MIN_VALUE, Short.MAX_VALUE);
            case BYTE -> new LongBounds(Byte.MIN_VALUE, Byte.MAX_VALUE);
            case UNSIGNED_INT -> new LongBounds(0L, 0xFFFF_FFFFL);
            case UNSIGNED_SHORT -> new LongBounds(0L, 65535L);
            case UNSIGNED_BYTE -> new LongBounds(0L, 255L);
            default -> null;
        };
    }

    private static LongBounds binaryLongBounds(BinaryOp op, LongBounds lb, LongBounds rb) {
        return switch (op) {
            case PLUS -> {
                try {
                    yield new LongBounds(Math.addExact(lb.min(), rb.min()), Math.addExact(lb.max(), rb.max()));
                } catch (ArithmeticException e) {
                    yield null;
                }
            }
            case MINUS -> {
                try {
                    yield new LongBounds(Math.subtractExact(lb.min(), rb.max()), Math.subtractExact(lb.max(), rb.min()));
                } catch (ArithmeticException e) {
                    yield null;
                }
            }
            case MULTIPLY -> {
                try {
                    long p1 = Math.multiplyExact(lb.min(), rb.min());
                    long p2 = Math.multiplyExact(lb.min(), rb.max());
                    long p3 = Math.multiplyExact(lb.max(), rb.min());
                    long p4 = Math.multiplyExact(lb.max(), rb.max());
                    yield new LongBounds(
                            Math.min(Math.min(p1, p2), Math.min(p3, p4)),
                            Math.max(Math.max(p1, p2), Math.max(p3, p4)));
                } catch (ArithmeticException e) {
                    yield null;
                }
            }
            case IDIV -> {
                if (lb.min() == Long.MIN_VALUE && rb.min() <= -1L && rb.max() >= -1L) {
                    yield null;
                }
                if (rb.min() > 0L) {
                    long min = Math.min(lb.min() / rb.min(), lb.min() / rb.max());
                    long max = Math.max(lb.max() / rb.min(), lb.max() / rb.max());
                    yield new LongBounds(min, max);
                }
                if (rb.max() < 0L) {
                    long d1 = lb.min() / rb.min();
                    long d2 = lb.min() / rb.max();
                    long d3 = lb.max() / rb.min();
                    long d4 = lb.max() / rb.max();
                    yield new LongBounds(
                            Math.min(Math.min(d1, d2), Math.min(d3, d4)),
                            Math.max(Math.max(d1, d2), Math.max(d3, d4)));
                }
                if (rb.min() == 0L) {
                    yield lb;
                }
                long absMax = Math.max(Math.abs(lb.min()), Math.abs(lb.max()));
                yield new LongBounds(-absMax, absMax);
            }
            case MOD -> {
                long maxAbsB = Math.max(
                        rb.min() == Long.MIN_VALUE ? Long.MAX_VALUE : Math.max(0L, Math.abs(rb.min()) - 1L),
                        rb.max() == Long.MIN_VALUE ? Long.MAX_VALUE : Math.max(0L, Math.abs(rb.max()) - 1L));
                long maxAbs = lb.min() == Long.MIN_VALUE
                        ? maxAbsB
                        : Math.min(Math.max(Math.abs(lb.min()), Math.abs(lb.max())), maxAbsB);
                if (lb.min() >= 0L) {
                    yield new LongBounds(0L, maxAbs);
                }
                if (lb.max() <= 0L) {
                    yield new LongBounds(-maxAbs, 0L);
                }
                yield new LongBounds(-maxAbs, maxAbs);
            }
            default -> null;
        };
    }

    static boolean canEmitLongComparison(BinaryExpr bin, StylesheetConstantPool pool) {
        return canEmitLongComparison(bin, pool, PrimitiveVarContext.EMPTY);
    }

    static boolean canEmitLongComparison(BinaryExpr bin, StylesheetConstantPool pool, PrimitiveVarContext varCtx) {
        return bin != null
                && isComparisonOp(bin.op())
                && !XPathAstAnalysis.containsCurrentCall(bin)
                && canEmitLong(bin.left(), pool, varCtx)
                && canEmitLong(bin.right(), pool, varCtx);
    }

    static boolean canEmitDouble(XPathNode node, StylesheetConstantPool pool) {
        return canEmitDouble(node, pool, PrimitiveVarContext.EMPTY);
    }

    static boolean canEmitDouble(XPathNode node, StylesheetConstantPool pool, PrimitiveVarContext varCtx) {
        if (node == null) {
            return false;
        }
        return switch (node) {
            case LiteralExpr lit -> lit.value() instanceof DoubleValue;
            case VariableRefExpr vr -> isDoubleVariable(vr, varCtx);
            case FunctionCallExpr fn -> canEmitDoubleFunction(fn, pool, varCtx);
            case UnaryExpr unary -> (unary.op() == UnaryOp.PLUS || unary.op() == UnaryOp.MINUS)
                    && canEmitDouble(unary.operand(), pool, varCtx);
            case BinaryExpr bin -> isDoubleArithmeticOp(bin.op())
                    && ((canEmitDouble(bin.left(), pool, varCtx) && (canEmitDouble(bin.right(), pool, varCtx) || canEmitLong(bin.right(), pool, varCtx)))
                    || (canEmitLong(bin.left(), pool, varCtx) && canEmitDouble(bin.right(), pool, varCtx)));
            default -> false;
        };
    }

    private static boolean isDoubleVariable(VariableRefExpr vr, PrimitiveVarContext varCtx) {
        if (vr.slotIndex() < 0) {
            return false;
        }
        PrimitiveVarContext.VarBinding binding = PrimitiveVarContext.get(varCtx, vr.slotIndex());
        if (binding != null) {
            return binding.kind() == PrimitiveVarContext.Kind.DOUBLE;
        }
        SequenceType type = vr.staticType();
        return type != null
                && type.occurrence() == Occurrence.EXACTLY_ONE
                && AtomicItemType.DOUBLE.equals(type.itemType());
    }

    static boolean canEmitDoubleComparison(BinaryExpr bin, StylesheetConstantPool pool) {
        return canEmitDoubleComparison(bin, pool, PrimitiveVarContext.EMPTY);
    }

    static boolean canEmitDoubleComparison(BinaryExpr bin, StylesheetConstantPool pool, PrimitiveVarContext varCtx) {
        if (bin == null || !isComparisonOp(bin.op()) || XPathAstAnalysis.containsCurrentCall(bin)) {
            return false;
        }
        boolean leftDouble = canEmitDouble(bin.left(), pool, varCtx);
        boolean rightDouble = canEmitDouble(bin.right(), pool, varCtx);
        if (leftDouble && rightDouble) {
            return true;
        }
        return (leftDouble && canEmitLong(bin.right(), pool, varCtx)) || (canEmitLong(bin.left(), pool, varCtx) && rightDouble);
    }

    static void emitLong(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                         int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitLong(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitLong(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                         int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        switch (node) {
            case LiteralExpr lit when lit.value() instanceof IntegerValue iv -> cob.loadConstant(iv.asLong());
            case VariableRefExpr vr -> emitLongVariable(cob, vr, controllerSlot, varCtx);
            case FunctionCallExpr fn -> emitLongFunction(cob, fn, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            case UnaryExpr unary -> {
                emitLong(cob, unary.operand(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                if (unary.op() == UnaryOp.MINUS) {
                    cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, "negLong", MTD_LONG_UNARY);
                }
            }
            case BinaryExpr bin -> {
                int leftSlot = cob.allocateLocal(TypeKind.LONG);
                emitLong(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.lstore(leftSlot);
                int rightSlot = cob.allocateLocal(TypeKind.LONG);
                emitLong(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.lstore(rightSlot);
                cob.lload(leftSlot);
                cob.lload(rightSlot);
                String helper = switch (bin.op()) {
                    case PLUS -> "addLong";
                    case MINUS -> "subLong";
                    case MULTIPLY -> "mulLong";
                    case IDIV -> "idivLong";
                    case MOD -> "modLong";
                    default -> throw new IllegalArgumentException("Unsupported long arithmetic op: " + bin.op());
                };
                cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, helper, MTD_LONG_BINARY);
            }
            default -> throw new IllegalArgumentException("Cannot emit unboxed long for AST node: " + node);
        }
    }

    private static void emitLongVariable(CodeBuilder cob, VariableRefExpr vr, int controllerSlot, PrimitiveVarContext varCtx) {
        PrimitiveVarContext.VarBinding binding = PrimitiveVarContext.get(varCtx, vr.slotIndex());
        if (binding != null && binding.kind() == PrimitiveVarContext.Kind.LONG && binding.jvmSlot() >= 0) {
            cob.lload(binding.jvmSlot());
            return;
        }
        cob.aload(controllerSlot);
        cob.loadConstant(vr.slotIndex());
        cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "getLocalVariable", MTD_GET_LOCAL_VAR);
        cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, "unboxLong", MTD_UNBOX_LONG);
    }

    private static void emitLongOrBigBinary(CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool,
                                            int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int leftSlot = cob.allocateLocal(TypeKind.LONG);
        emitLong(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.lstore(leftSlot);
        int rightSlot = cob.allocateLocal(TypeKind.LONG);
        emitLong(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.lstore(rightSlot);
        cob.lload(leftSlot);
        cob.lload(rightSlot);
        String helper = switch (bin.op()) {
            case PLUS -> "addLongOrBig";
            case MINUS -> "subLongOrBig";
            case MULTIPLY -> "mulLongOrBig";
            case IDIV -> "idivLongOrBig";
            default -> throw new IllegalArgumentException("Unsupported overflow-promoting long op: " + bin.op());
        };
        cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, helper, MTD_LONG_BINARY_OR_BIG);
    }

    static void emitLongComparisonTest(CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool,
                                       int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitLongComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitLongComparisonTest(CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool,
                                       int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int leftSlot = cob.allocateLocal(TypeKind.LONG);
        emitLong(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.lstore(leftSlot);
        int rightSlot = cob.allocateLocal(TypeKind.LONG);
        emitLong(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.lstore(rightSlot);
        cob.lload(leftSlot);
        cob.lload(rightSlot);
        cob.lcmp();
        emitComparisonBranch(cob, bin.op());
    }

    static void emitDouble(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                           int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitDouble(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitDouble(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                           int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        switch (node) {
            case LiteralExpr lit when lit.value() instanceof DoubleValue dv -> cob.loadConstant(dv.asDouble());
            case VariableRefExpr vr -> emitDoubleVariable(cob, vr, controllerSlot, varCtx);
            case FunctionCallExpr fn -> emitDoubleFunction(cob, fn, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            case UnaryExpr unary -> {
                emitDouble(cob, unary.operand(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                if (unary.op() == UnaryOp.MINUS) {
                    cob.dneg();
                }
            }
            case BinaryExpr bin -> {
                int leftSlot = cob.allocateLocal(TypeKind.DOUBLE);
                emitAsDouble(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.dstore(leftSlot);
                int rightSlot = cob.allocateLocal(TypeKind.DOUBLE);
                emitAsDouble(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.dstore(rightSlot);
                cob.dload(leftSlot);
                cob.dload(rightSlot);
                switch (bin.op()) {
                    case PLUS -> cob.dadd();
                    case MINUS -> cob.dsub();
                    case MULTIPLY -> cob.dmul();
                    case DIV -> cob.ddiv();
                    case MOD -> cob.drem();
                    default -> throw new IllegalArgumentException("Unsupported double arithmetic op: " + bin.op());
                }
            }
            default -> throw new IllegalArgumentException("Cannot emit unboxed double for AST node: " + node);
        }
    }

    private static void emitDoubleVariable(CodeBuilder cob, VariableRefExpr vr, int controllerSlot, PrimitiveVarContext varCtx) {
        PrimitiveVarContext.VarBinding binding = PrimitiveVarContext.get(varCtx, vr.slotIndex());
        if (binding != null && binding.kind() == PrimitiveVarContext.Kind.DOUBLE && binding.jvmSlot() >= 0) {
            cob.dload(binding.jvmSlot());
            return;
        }
        cob.aload(controllerSlot);
        cob.loadConstant(vr.slotIndex());
        cob.invokevirtual(XPathBytecodeCompiler.CD_CONTROLLER, "getLocalVariable", MTD_GET_LOCAL_VAR);
        cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, "unboxDouble", MTD_UNBOX_DOUBLE);
    }

    static void emitDoubleComparisonTest(CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool,
                                         int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitDoubleComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitDoubleComparisonTest(CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool,
                                         int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int leftSlot = cob.allocateLocal(TypeKind.DOUBLE);
        emitAsDouble(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.dstore(leftSlot);
        int rightSlot = cob.allocateLocal(TypeKind.DOUBLE);
        emitAsDouble(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.dstore(rightSlot);
        cob.dload(leftSlot);
        cob.dload(rightSlot);
        switch (bin.op()) {
            case LT, LT_V, LE, LE_V -> cob.dcmpg();
            default -> cob.dcmpl();
        }
        emitComparisonBranch(cob, bin.op());
    }

    private static void emitAsDouble(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                     int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (canEmitDouble(node, pool, varCtx)) {
            emitDouble(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        } else {
            emitLong(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.l2d();
        }
    }

    private static void emitComparisonBranch(CodeBuilder cob, BinaryOp op) {
        Label trueLabel = cob.newLabel();
        Label endLabel = cob.newLabel();
        switch (op) {
            case EQ, EQ_V -> cob.ifeq(trueLabel);
            case NE, NE_V -> cob.ifne(trueLabel);
            case LT, LT_V -> cob.iflt(trueLabel);
            case LE, LE_V -> cob.ifle(trueLabel);
            case GT, GT_V -> cob.ifgt(trueLabel);
            case GE, GE_V -> cob.ifge(trueLabel);
            default -> throw new IllegalArgumentException("Unsupported comparison op: " + op);
        }
        cob.iconst_0();
        cob.goto_(endLabel);
        cob.labelBinding(trueLabel);
        cob.iconst_1();
        cob.labelBinding(endLabel);
    }

    private static boolean canEmitDoubleFunction(FunctionCallExpr fn, StylesheetConstantPool pool, PrimitiveVarContext varCtx) {
        if (XPathHofBytecodeCompiler.hasPlaceholders(fn.arguments())) {
            return false;
        }
        if (!FunctionRegistry.FN_URI.equals(XPathFunctionBytecodeCompiler.effectiveUri(fn))) {
            return false;
        }
        if ("number".equals(fn.localName()) && fn.arguments().size() == 1) {
            XPathNode arg = fn.arguments().get(0);
            return (pool != null || canEmitDouble(arg, pool, varCtx) || canEmitLong(arg, pool, varCtx) || XPathBytecodeCompiler.canEmitDirect(arg))
                    && !XPathAstAnalysis.containsCurrentCall(arg);
        }
        return false;
    }

    private static void emitDoubleFunction(CodeBuilder cob, FunctionCallExpr fn, StylesheetConstantPool pool,
                                           int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        XPathNode arg = fn.arguments().get(0);
        if (canEmitDouble(arg, pool, varCtx)) {
            emitDouble(cob, arg, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        } else if (canEmitLong(arg, pool, varCtx)) {
            emitLong(cob, arg, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.l2d();
        } else {
            int argSlot = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitXPathEvaluation(cob, arg, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(argSlot);
            cob.aload(controllerSlot);
            cob.aload(argSlot);
            cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, "numberDouble", MTD_NUMBER_DOUBLE);
        }
    }

    private static LongBounds longFunctionBounds(FunctionCallExpr fn, StylesheetConstantPool pool, PrimitiveVarContext varCtx) {
        if (XPathHofBytecodeCompiler.hasPlaceholders(fn.arguments())) {
            return null;
        }
        if (!FunctionRegistry.FN_URI.equals(XPathFunctionBytecodeCompiler.effectiveUri(fn))) {
            return null;
        }
        String name = fn.localName();
        int arity = fn.arguments().size();
        if (arity == 0 && ("position".equals(name) || "last".equals(name))) {
            return new LongBounds(1L, Integer.MAX_VALUE);
        }
        if (arity == 1 && "count".equals(name)) {
            XPathNode arg = fn.arguments().get(0);
            if ((pool == null && !XPathBytecodeCompiler.canEmitDirect(arg))
                    || XPathAstAnalysis.containsCurrentCall(arg)) {
                return null;
            }
            if (arg instanceof BinaryExpr bin && bin.op() == BinaryOp.TO) {
                return rangeCountBounds(bin, pool, varCtx);
            }
            return isSafeLongCountArg(arg, pool, varCtx) ? new LongBounds(0L, Integer.MAX_VALUE) : null;
        }
        return null;
    }

    private static boolean isSafeLongCountArg(XPathNode arg, StylesheetConstantPool pool, PrimitiveVarContext varCtx) {
        return switch (arg) {
            case EmptySequenceExpr _, LiteralExpr _, StepExpr _, PathExpr _ -> true;
            case FilterExpr fe -> isSafeLongCountArg(fe.expr(), pool, varCtx);
            case SequenceConstructorExpr sce -> {
                for (XPathNode item : sce.items()) {
                    if (!isSafeLongCountArg(item, pool, varCtx)) {
                        yield false;
                    }
                }
                yield true;
            }
            case BinaryExpr bin when bin.op() == BinaryOp.TO -> rangeCountBounds(bin, pool, varCtx) != null;
            default -> false;
        };
    }

    private static LongBounds rangeCountBounds(BinaryExpr toExpr, StylesheetConstantPool pool, PrimitiveVarContext varCtx) {
        LongBounds lb = longBounds(toExpr.left(), pool, varCtx);
        LongBounds rb = longBounds(toExpr.right(), pool, varCtx);
        if (lb != null && rb != null) {
            if (lb.min() > rb.max()) {
                return new LongBounds(0L, 0L);
            }
            BigInteger maxCount = BigInteger.valueOf(rb.max()).subtract(BigInteger.valueOf(lb.min())).add(BigInteger.ONE);
            if (maxCount.compareTo(NumericOperations.BIG_LONG_MAX) <= 0) {
                long minCount = lb.max() > rb.min()
                        ? 0L
                        : BigInteger.valueOf(rb.min()).subtract(BigInteger.valueOf(lb.max())).add(BigInteger.ONE).longValueExact();
                return new LongBounds(minCount, maxCount.longValueExact());
            }
        }
        return null;
    }

    private static void emitLongFunction(CodeBuilder cob, FunctionCallExpr fn, StylesheetConstantPool pool,
                                         int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        String name = fn.localName();
        if ("position".equals(name)) {
            cob.aload(controllerSlot);
            cob.iload(contextNodeSlot);
            cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, "positionLong", MTD_POS_LAST_LONG);
        } else if ("last".equals(name)) {
            cob.aload(controllerSlot);
            cob.iload(contextNodeSlot);
            cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, "lastLong", MTD_POS_LAST_LONG);
        } else if ("count".equals(name)) {
            XPathBytecodeCompiler.emitXPathEvaluation(
                    cob, fn.arguments().get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, "countLong", MTD_COUNT_LONG);
        } else {
            throw new IllegalArgumentException("Unsupported long function: " + name);
        }
    }

    private static boolean isLongArithmeticOp(BinaryOp op) {
        return switch (op) {
            case PLUS, MINUS, MULTIPLY, IDIV, MOD -> true;
            default -> false;
        };
    }

    private static boolean isDoubleArithmeticOp(BinaryOp op) {
        return switch (op) {
            case PLUS, MINUS, MULTIPLY, DIV, MOD -> true;
            default -> false;
        };
    }

    private static boolean isComparisonOp(BinaryOp op) {
        return switch (op) {
            case EQ, NE, LT, LE, GT, GE,
                 EQ_V, NE_V, LT_V, LE_V, GT_V, GE_V -> true;
            default -> false;
        };
    }
}
