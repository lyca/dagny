// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryOp;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Unboxed primitive bytecode compiler for XPath integer, floating-point, and comparison fast-paths.
 */
final class XPathPrimitiveBytecodeCompiler {

    private static final ClassDesc CD_PRIMITIVE_MATH_HELPER =
            ClassDesc.of("de.lyca.dagny.runtime.transform.PrimitiveMathRuntimeHelper");

    private static final MethodTypeDesc MTD_LONG_BINARY =
            MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_LONG_UNARY =
            MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long);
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

    private XPathPrimitiveBytecodeCompiler() {}

    static boolean tryEmitSubExpr(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                  int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (node instanceof BinaryExpr && canEmitLong(node, pool)) {
            emitLong(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.invokestatic(XPathBytecodeCompiler.CD_INTEGER_VALUE, "of", MTD_BOX_LONG);
            return true;
        }
        if (node instanceof UnaryExpr unary
                && !(unary.op() == UnaryOp.MINUS && unary.operand() instanceof LiteralExpr lit
                        && lit.value() instanceof IntegerValue iv && iv.asLong() == 0L)
                && canEmitLong(unary, pool)) {
            emitLong(cob, unary, pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.invokestatic(XPathBytecodeCompiler.CD_INTEGER_VALUE, "of", MTD_BOX_LONG);
            return true;
        }
        if (node instanceof BinaryExpr bin && canEmitLongComparison(bin, pool)) {
            emitLongComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of", MTD_BOX_BOOLEAN);
            return true;
        }
        if ((node instanceof BinaryExpr || node instanceof UnaryExpr) && canEmitDouble(node, pool)) {
            emitDouble(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.invokestatic(XPathBytecodeCompiler.CD_DOUBLE_VALUE, "of", MTD_BOX_DOUBLE);
            return true;
        }
        if (node instanceof BinaryExpr bin && canEmitDoubleComparison(bin, pool)) {
            emitDoubleComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of", MTD_BOX_BOOLEAN);
            return true;
        }
        return false;
    }

    static boolean tryEmitTest(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                               int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (node instanceof BinaryExpr bin && canEmitLongComparison(bin, pool)) {
            emitLongComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot);
            return true;
        }
        if (node instanceof BinaryExpr bin && canEmitDoubleComparison(bin, pool)) {
            emitDoubleComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot);
            return true;
        }
        return false;
    }

    static boolean canEmitLong(XPathNode node, StylesheetConstantPool pool) {
        if (node == null) {
            return false;
        }
        return switch (node) {
            case LiteralExpr lit -> lit.value() instanceof IntegerValue;
            case FunctionCallExpr fn -> canEmitLongFunction(fn, pool);
            case UnaryExpr unary -> (unary.op() == UnaryOp.PLUS || unary.op() == UnaryOp.MINUS)
                    && canEmitLong(unary.operand(), pool);
            case BinaryExpr bin -> isLongArithmeticOp(bin.op())
                    && (bin.staticType() == null || !AtomicItemType.DOUBLE.equals(bin.staticType().itemType()))
                    && canEmitLong(bin.left(), pool)
                    && canEmitLong(bin.right(), pool);
            default -> false;
        };
    }

    static boolean canEmitLongComparison(BinaryExpr bin, StylesheetConstantPool pool) {
        return bin != null
                && isComparisonOp(bin.op())
                && !XPathAstAnalysis.containsCurrentCall(bin)
                && canEmitLong(bin.left(), pool)
                && canEmitLong(bin.right(), pool);
    }

    static boolean canEmitDouble(XPathNode node, StylesheetConstantPool pool) {
        if (node == null) {
            return false;
        }
        return switch (node) {
            case LiteralExpr lit -> lit.value() instanceof DoubleValue;
            case FunctionCallExpr fn -> canEmitDoubleFunction(fn, pool);
            case UnaryExpr unary -> (unary.op() == UnaryOp.PLUS || unary.op() == UnaryOp.MINUS)
                    && canEmitDouble(unary.operand(), pool);
            case BinaryExpr bin -> isDoubleArithmeticOp(bin.op())
                    && ((canEmitDouble(bin.left(), pool) && (canEmitDouble(bin.right(), pool) || canEmitLong(bin.right(), pool)))
                    || (canEmitLong(bin.left(), pool) && canEmitDouble(bin.right(), pool)));
            default -> false;
        };
    }

    static boolean canEmitDoubleComparison(BinaryExpr bin, StylesheetConstantPool pool) {
        if (bin == null || !isComparisonOp(bin.op()) || XPathAstAnalysis.containsCurrentCall(bin)) {
            return false;
        }
        boolean leftDouble = canEmitDouble(bin.left(), pool);
        boolean rightDouble = canEmitDouble(bin.right(), pool);
        if (leftDouble && rightDouble) {
            return true;
        }
        return (leftDouble && canEmitLong(bin.right(), pool)) || (canEmitLong(bin.left(), pool) && rightDouble);
    }

    static void emitLong(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                         int controllerSlot, int storeSlot, int contextNodeSlot) {
        switch (node) {
            case LiteralExpr lit when lit.value() instanceof IntegerValue iv -> cob.loadConstant(iv.asLong());
            case FunctionCallExpr fn -> emitLongFunction(cob, fn, pool, controllerSlot, storeSlot, contextNodeSlot);
            case UnaryExpr unary -> {
                emitLong(cob, unary.operand(), pool, controllerSlot, storeSlot, contextNodeSlot);
                if (unary.op() == UnaryOp.MINUS) {
                    cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, "negLong", MTD_LONG_UNARY);
                }
            }
            case BinaryExpr bin -> {
                int leftSlot = cob.allocateLocal(TypeKind.LONG);
                emitLong(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot);
                cob.lstore(leftSlot);
                int rightSlot = cob.allocateLocal(TypeKind.LONG);
                emitLong(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot);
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

    static void emitLongComparisonTest(CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool,
                                       int controllerSlot, int storeSlot, int contextNodeSlot) {
        int leftSlot = cob.allocateLocal(TypeKind.LONG);
        emitLong(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot);
        cob.lstore(leftSlot);
        int rightSlot = cob.allocateLocal(TypeKind.LONG);
        emitLong(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot);
        cob.lstore(rightSlot);
        cob.lload(leftSlot);
        cob.lload(rightSlot);
        cob.lcmp();
        emitComparisonBranch(cob, bin.op());
    }

    static void emitDouble(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                           int controllerSlot, int storeSlot, int contextNodeSlot) {
        switch (node) {
            case LiteralExpr lit when lit.value() instanceof DoubleValue dv -> cob.loadConstant(dv.asDouble());
            case FunctionCallExpr fn -> emitDoubleFunction(cob, fn, pool, controllerSlot, storeSlot, contextNodeSlot);
            case UnaryExpr unary -> {
                emitDouble(cob, unary.operand(), pool, controllerSlot, storeSlot, contextNodeSlot);
                if (unary.op() == UnaryOp.MINUS) {
                    cob.dneg();
                }
            }
            case BinaryExpr bin -> {
                int leftSlot = cob.allocateLocal(TypeKind.DOUBLE);
                emitAsDouble(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot);
                cob.dstore(leftSlot);
                int rightSlot = cob.allocateLocal(TypeKind.DOUBLE);
                emitAsDouble(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot);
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

    static void emitDoubleComparisonTest(CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool,
                                         int controllerSlot, int storeSlot, int contextNodeSlot) {
        int leftSlot = cob.allocateLocal(TypeKind.DOUBLE);
        emitAsDouble(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot);
        cob.dstore(leftSlot);
        int rightSlot = cob.allocateLocal(TypeKind.DOUBLE);
        emitAsDouble(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot);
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
                                     int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (canEmitDouble(node, pool)) {
            emitDouble(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot);
        } else {
            emitLong(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot);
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

    private static boolean canEmitDoubleFunction(FunctionCallExpr fn, StylesheetConstantPool pool) {
        if (XPathHofBytecodeCompiler.hasPlaceholders(fn.arguments())) {
            return false;
        }
        if (!FunctionRegistry.FN_URI.equals(XPathFunctionBytecodeCompiler.effectiveUri(fn))) {
            return false;
        }
        if ("number".equals(fn.localName()) && fn.arguments().size() == 1) {
            XPathNode arg = fn.arguments().get(0);
            return (pool != null || XPathBytecodeCompiler.canEmitDirect(arg))
                    && !XPathAstAnalysis.containsCurrentCall(arg);
        }
        return false;
    }

    private static void emitDoubleFunction(CodeBuilder cob, FunctionCallExpr fn, StylesheetConstantPool pool,
                                           int controllerSlot, int storeSlot, int contextNodeSlot) {
        XPathNode arg = fn.arguments().get(0);
        if (canEmitDouble(arg, pool)) {
            emitDouble(cob, arg, pool, controllerSlot, storeSlot, contextNodeSlot);
        } else if (canEmitLong(arg, pool)) {
            emitLong(cob, arg, pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.l2d();
        } else {
            int argSlot = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitXPathEvaluation(cob, arg, pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.astore(argSlot);
            cob.aload(controllerSlot);
            cob.aload(argSlot);
            cob.invokestatic(CD_PRIMITIVE_MATH_HELPER, "numberDouble", MTD_NUMBER_DOUBLE);
        }
    }

    private static boolean canEmitLongFunction(FunctionCallExpr fn, StylesheetConstantPool pool) {
        if (XPathHofBytecodeCompiler.hasPlaceholders(fn.arguments())) {
            return false;
        }
        if (!FunctionRegistry.FN_URI.equals(XPathFunctionBytecodeCompiler.effectiveUri(fn))) {
            return false;
        }
        String name = fn.localName();
        int arity = fn.arguments().size();
        if (arity == 0 && ("position".equals(name) || "last".equals(name))) {
            return true;
        }
        if (arity == 1 && "count".equals(name)) {
            XPathNode arg = fn.arguments().get(0);
            return (pool != null || XPathBytecodeCompiler.canEmitDirect(arg))
                    && !XPathAstAnalysis.containsCurrentCall(arg);
        }
        return false;
    }

    private static void emitLongFunction(CodeBuilder cob, FunctionCallExpr fn, StylesheetConstantPool pool,
                                         int controllerSlot, int storeSlot, int contextNodeSlot) {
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
                    cob, fn.arguments().get(0), pool, controllerSlot, storeSlot, contextNodeSlot);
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
