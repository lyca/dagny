package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryOp;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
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
    private static final MethodTypeDesc MTD_BOX_LONG =
            MethodTypeDesc.of(XPathBytecodeCompiler.CD_INTEGER_VALUE, ConstantDescs.CD_long);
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
        return false;
    }

    static boolean tryEmitTest(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                               int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (node instanceof BinaryExpr bin && canEmitLongComparison(bin, pool)) {
            emitLongComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot);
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
        Label trueLabel = cob.newLabel();
        Label endLabel = cob.newLabel();
        switch (bin.op()) {
            case EQ, EQ_V -> cob.ifeq(trueLabel);
            case NE, NE_V -> cob.ifne(trueLabel);
            case LT, LT_V -> cob.iflt(trueLabel);
            case LE, LE_V -> cob.ifle(trueLabel);
            case GT, GT_V -> cob.ifgt(trueLabel);
            case GE, GE_V -> cob.ifge(trueLabel);
            default -> throw new IllegalArgumentException("Unsupported comparison op: " + bin.op());
        }
        cob.iconst_0();
        cob.goto_(endLabel);
        cob.labelBinding(trueLabel);
        cob.iconst_1();
        cob.labelBinding(endLabel);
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

    private static boolean isComparisonOp(BinaryOp op) {
        return switch (op) {
            case EQ, NE, LT, LE, GT, GE,
                 EQ_V, NE_V, LT_V, LE_V, GT_V, GE_V -> true;
            default -> false;
        };
    }
}
