// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryOp;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Bytecode compiler for XPath 3.1 expressions. Compiles literals, variable references,
 * context items, conditionals, unary/binary operators, multi-step path expressions,
 * and filter predicates directly into JVM bytecode.
 */
public final class XPathBytecodeCompiler {

    public static final ClassDesc CD_CONTROLLER = ClassDesc.of("de.lyca.dagny.runtime.transform.Controller");
    public static final ClassDesc CD_NODE_STORE = ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");
    public static final ClassDesc CD_SEQUENCE = ClassDesc.of("de.lyca.dagny.runtime.xdm.Sequence");
    public static final ClassDesc CD_XPATH_NODE = ConstantDescs.CD_Object;
    public static final ClassDesc CD_TRANSFORM_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime");
    public static final ClassDesc CD_STRING_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.StringValue");
    public static final ClassDesc CD_INTEGER_ITEM = ClassDesc.of("de.lyca.dagny.runtime.xdm.IntegerItem");
    public static final ClassDesc CD_INTEGER_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.IntegerValue");
    public static final ClassDesc CD_BIG_INTEGER_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.BigIntegerValue");
    public static final ClassDesc CD_DOUBLE_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.DoubleValue");
    public static final ClassDesc CD_BOOLEAN_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.BooleanValue");
    public static final ClassDesc CD_DECIMAL_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.DecimalValue");
    public static final ClassDesc CD_FLOAT_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.FloatValue");
    private static final ClassDesc CD_THROWABLE = ClassDesc.of("java.lang.Throwable");

    static final int MAX_DIRECT_INLINE_XPATH_BYTES = 20_000;
    static final int MAX_DIRECT_INLINE_XPATH_DEPTH = 200;
    static final int XPATH_OUTLINE_BYTE_THRESHOLD = 4_000;
    static final int XPATH_OUTLINE_DEPTH_THRESHOLD = 48;

    private XPathBytecodeCompiler() {}

    /**
     * Determines whether {@code node} can be completely compiled directly to JVM bytecode
     * without constant pool lookup, outlining, or interpreter fallback.
     */
    public static boolean canEmitDirect(XPathNode node) {
        if (node == null) return true;
        if (XPathAstAnalysis.exceedsLimit(node, MAX_DIRECT_INLINE_XPATH_BYTES, MAX_DIRECT_INLINE_XPATH_DEPTH)) {
            return false;
        }
        return canEmitDirectInternal(node);
    }

    static boolean canEmitDirectInternal(XPathNode node) {
        if (node == null) return true;
        return switch (node) {
            case LiteralExpr lit -> XPathCoreBytecodeHelper.isSupportedLiteral(lit.value());
            case VariableRefExpr vr -> vr.slotIndex() >= 0;
            case ContextItemExpr _, EmptySequenceExpr _ -> true;
            case SequenceConstructorExpr seq -> XPathFlworBytecodeCompiler.isSupportedSequenceConstructor(seq, true);
            case FunctionCallExpr fn -> XPathFunctionBytecodeCompiler.isSupportedFunction(fn, true);
            case ArrowExpr arrow -> XPathFunctionBytecodeCompiler.isSupportedArrow(arrow, true);
            case DynamicFunctionCallExpr dfc -> XPathHofBytecodeCompiler.isSupportedDynamicCall(dfc, true);
            case NamedFunctionRefExpr nfr -> XPathHofBytecodeCompiler.isSupportedNamedRef(nfr);
            case MapConstructorExpr mce -> XPathMapArrayBytecodeCompiler.isSupportedMapConstructor(mce, true);
            case ArrayConstructorExpr ace -> XPathMapArrayBytecodeCompiler.isSupportedArrayConstructor(ace, true);
            case LookupExpr lke -> XPathMapArrayBytecodeCompiler.isSupportedLookup(lke, true);
            case SimpleMapExpr sme -> XPathMapArrayBytecodeCompiler.isSupportedSimpleMap(sme, true);
            case LetExpr letExpr -> XPathFlworBytecodeCompiler.isSupportedLet(letExpr, true);
            case ForExpr forExpr -> XPathFlworBytecodeCompiler.isSupportedFor(forExpr, true);
            case QuantifiedExpr q -> XPathFlworBytecodeCompiler.isSupportedQuantified(q, true);
            case InstanceOfExpr ioe -> XPathTypeBytecodeCompiler.isSupportedInstanceOf(ioe, true);
            case TreatExpr te -> XPathTypeBytecodeCompiler.isSupportedTreat(te, true);
            case CastExpr ce -> XPathTypeBytecodeCompiler.isSupportedCast(ce, true);
            case CastableExpr ce -> XPathTypeBytecodeCompiler.isSupportedCastable(ce, true);
            case UnaryExpr unary -> canEmitDirectInternal(unary.operand());
            case IfExpr ifExpr -> canEmitDirectInternal(ifExpr.condition())
                    && canEmitDirectInternal(ifExpr.thenExpr())
                    && canEmitDirectInternal(ifExpr.elseExpr());
            case StepExpr step -> XPathPathBytecodeCompiler.isSupportedStep(step, true);
            case PathExpr path -> XPathPathBytecodeCompiler.isSupportedPath(path, true);
            case FilterExpr filter -> XPathFilterBytecodeCompiler.isSupportedFilter(filter, true);
            case BinaryExpr bin -> isSupportedBinaryOp(bin.op())
                    && canEmitDirectInternal(bin.left())
                    && canEmitDirectInternal(bin.right());
            default -> false;
        };
    }

    public static boolean isSupportedBinaryOp(BinaryOp op) {
        return switch (op) {
            case PLUS, MINUS, MULTIPLY, DIV, IDIV, MOD,
                 EQ, NE, LT, LE, GT, GE,
                 EQ_V, NE_V, LT_V, LE_V, GT_V, GE_V,
                 AND, OR, CONCAT, TO, UNION, INTERSECT, EXCEPT,
                 IS, NODE_BEFORE, NODE_AFTER -> true;
            default -> false;
        };
    }

    /**
     * Attempts to emit direct JVM bytecode for supported XPath expressions.
     * Leaves the resulting {@link Sequence} on top of the operand stack.
     */
    public static boolean tryEmitDirect(CodeBuilder cob, XPathNode node, int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (!canEmitDirect(node)) {
            return false;
        }
        emitWithCurrentPinIfNeeded(cob, node, null, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
        return true;
    }

    /**
     * Overload using standard slot indices: Controller=1, NodeStore=2, contextNode=3.
     */
    public static boolean tryEmitDirect(CodeBuilder cob, XPathNode node) {
        return tryEmitDirect(cob, node, 1, 2, 3);
    }

    /**
     * Emits bytecode to evaluate {@code node} and push the resulting {@link Sequence}
     * onto the operand stack, outlining oversized subtrees into helper methods or falling back
     * per uncompilable sub-expression via constant pool lookup.
     */
    public static void emitXPathEvaluation(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                           int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitXPathEvaluation(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitXPathEvaluation(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                    int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (pool != null && XPathAstAnalysis.needsStreamingGuard(node)) {
            Label nonStreamLabel = cob.newLabel();
            Label doneLabel = cob.newLabel();
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.invokestatic(CD_TRANSFORM_RUNTIME, "isStreamingFocusActive",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int));
            cob.ifeq(nonStreamLabel);
            emitInterpreterFallback(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.goto_(doneLabel);
            cob.labelBinding(nonStreamLabel);
            emitWithCurrentPinIfNeeded(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.labelBinding(doneLabel);
            return;
        }
        emitWithCurrentPinIfNeeded(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
    }

    /**
     * Overload using standard slot indices: Controller=1, NodeStore=2, contextNode=3.
     */
    public static void emitXPathEvaluation(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool) {
        emitXPathEvaluation(cob, node, pool, 1, 2, 3);
    }

    private static void emitWithCurrentPinIfNeeded(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                                   int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (!XPathAstAnalysis.containsCurrentCall(node)
                || (!canCompileOuterConstruct(node, pool) && pool != null)) {
            emitSubExpr(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        int resSlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        cob.invokevirtual(CD_CONTROLLER, "pushPinnedCurrentIfAbsent",
                MethodTypeDesc.of(ConstantDescs.CD_void, CD_NODE_STORE, ConstantDescs.CD_int));
        cob.trying(tryCob -> {
            emitSubExpr(tryCob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            tryCob.astore(resSlot);
            tryCob.aload(controllerSlot);
            tryCob.invokevirtual(CD_CONTROLLER, "popPinnedCurrent", ConstantDescs.MTD_void);
        }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
            int exSlot = catchCob.allocateLocal(TypeKind.REFERENCE);
            catchCob.astore(exSlot);
            catchCob.aload(controllerSlot);
            catchCob.invokevirtual(CD_CONTROLLER, "popPinnedCurrent", ConstantDescs.MTD_void);
            catchCob.aload(exSlot);
            catchCob.athrow();
        }));
        cob.aload(resSlot);
    }

    private static boolean canCompileOuterConstruct(XPathNode node, StylesheetConstantPool pool) {
        boolean requireDirect = pool == null;
        return switch (node) {
            case BinaryExpr b -> isSupportedBinaryOp(b.op());
            case UnaryExpr _, IfExpr _ -> true;
            case SequenceConstructorExpr seq -> (pool != null && pool.hasXPathOutliningSupport())
                    || XPathFlworBytecodeCompiler.isSupportedSequenceConstructor(seq, requireDirect);
            case FunctionCallExpr fn -> XPathFunctionBytecodeCompiler.isSupportedFunction(fn, pool, requireDirect);
            case ArrowExpr arrow -> XPathFunctionBytecodeCompiler.isSupportedArrow(arrow, pool, requireDirect);
            case DynamicFunctionCallExpr dfc -> XPathHofBytecodeCompiler.isSupportedDynamicCall(dfc, requireDirect);
            case NamedFunctionRefExpr nfr -> XPathHofBytecodeCompiler.isSupportedNamedRef(nfr);
            case InlineFunctionExpr ife -> XPathHofBytecodeCompiler.isSupportedInlineFunction(ife, pool);
            case MapConstructorExpr mce -> XPathMapArrayBytecodeCompiler.isSupportedMapConstructor(mce, requireDirect);
            case ArrayConstructorExpr ace -> XPathMapArrayBytecodeCompiler.isSupportedArrayConstructor(ace, requireDirect);
            case LookupExpr lke -> XPathMapArrayBytecodeCompiler.isSupportedLookup(lke, requireDirect);
            case SimpleMapExpr sme -> XPathMapArrayBytecodeCompiler.isSupportedSimpleMap(sme, requireDirect);
            case LetExpr l -> XPathFlworBytecodeCompiler.isSupportedLet(l, requireDirect);
            case ForExpr f -> XPathFlworBytecodeCompiler.isSupportedFor(f, requireDirect);
            case QuantifiedExpr q -> XPathFlworBytecodeCompiler.isSupportedQuantified(q, requireDirect);
            case InstanceOfExpr ioe -> XPathTypeBytecodeCompiler.isSupportedInstanceOf(ioe, requireDirect);
            case TreatExpr te -> XPathTypeBytecodeCompiler.isSupportedTreat(te, requireDirect);
            case CastExpr ce -> XPathTypeBytecodeCompiler.isSupportedCast(ce, requireDirect);
            case CastableExpr ce -> XPathTypeBytecodeCompiler.isSupportedCastable(ce, requireDirect);
            case StepExpr s -> XPathPathBytecodeCompiler.isSupportedStep(s, requireDirect);
            case PathExpr p -> XPathPathBytecodeCompiler.isSupportedPath(p, requireDirect);
            case FilterExpr f -> XPathFilterBytecodeCompiler.isSupportedFilter(f, requireDirect);
            default -> false;
        };
    }

    static void emitSubExpr(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                            int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitSubExpr(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitSubExpr(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                            int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (node == null || node instanceof EmptySequenceExpr) {
            cob.invokestatic(CD_SEQUENCE, "empty", MethodTypeDesc.of(CD_SEQUENCE), true);
            return;
        }
        if (pool != null && XPathAstAnalysis.exceedsLimit(node, XPATH_OUTLINE_BYTE_THRESHOLD, XPATH_OUTLINE_DEPTH_THRESHOLD)) {
            if (node instanceof SequenceConstructorExpr seq && pool.hasXPathOutliningSupport()) {
                XPathFlworBytecodeCompiler.emitSequenceConstructor(cob, seq, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                return;
            }
            if (node instanceof BinaryExpr bin
                    && XPathCoreBytecodeHelper.tryEmitChunkedBinarySpine(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot)) {
                return;
            }
            if (pool.hasXPathOutliningSupport()) {
                String chunkName = pool.registerXPathChunk((chunkCob, cs, ss, cns) ->
                        emitSubExprCore(chunkCob, node, pool, cs, ss, cns, PrimitiveVarContext.EMPTY));
                cob.aload(0);
                cob.aload(controllerSlot);
                cob.aload(storeSlot);
                cob.iload(contextNodeSlot);
                cob.invokevirtual(pool.ownerClass(), chunkName, MethodDescriptors.MTD_XPATH_CHUNK);
                return;
            }
            if (XPathAstAnalysis.exceedsLimit(node, MAX_DIRECT_INLINE_XPATH_BYTES, MAX_DIRECT_INLINE_XPATH_DEPTH)) {
                emitInterpreterFallback(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot);
                return;
            }
        }
        emitSubExprCore(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
    }

    private static void emitSubExprCore(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                        int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (node == null || node instanceof EmptySequenceExpr) {
            cob.invokestatic(CD_SEQUENCE, "empty", MethodTypeDesc.of(CD_SEQUENCE), true);
            return;
        }
        if (node instanceof SequenceConstructorExpr seq
                && ((pool != null && pool.hasXPathOutliningSupport())
                || XPathFlworBytecodeCompiler.isSupportedSequenceConstructor(seq, pool == null))) {
            XPathFlworBytecodeCompiler.emitSequenceConstructor(cob, seq, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof LiteralExpr lit && XPathCoreBytecodeHelper.emitLiteral(cob, lit.value())) {
            return;
        }
        if (node instanceof VariableRefExpr vr && vr.slotIndex() >= 0) {
            PrimitiveVarContext.VarBinding binding = PrimitiveVarContext.get(varCtx, vr.slotIndex());
            if (binding != null && binding.jvmSlot() >= 0) {
                if (binding.kind() == PrimitiveVarContext.Kind.LONG) {
                    cob.lload(binding.jvmSlot());
                    cob.invokestatic(CD_INTEGER_VALUE, "of", MethodTypeDesc.of(CD_INTEGER_VALUE, ConstantDescs.CD_long));
                    return;
                }
                if (binding.kind() == PrimitiveVarContext.Kind.DOUBLE) {
                    cob.dload(binding.jvmSlot());
                    cob.invokestatic(CD_DOUBLE_VALUE, "of", MethodTypeDesc.of(CD_DOUBLE_VALUE, ConstantDescs.CD_double));
                    return;
                }
            }
            cob.aload(controllerSlot);
            cob.loadConstant(vr.slotIndex());
            cob.invokevirtual(CD_CONTROLLER, "getLocalVariable", MethodTypeDesc.of(CD_SEQUENCE, ConstantDescs.CD_int));
            return;
        }
        if (node instanceof VariableRefExpr vr && pool != null) {
            XPathCoreBytecodeHelper.emitNamedVariableLookup(cob, vr, pool, controllerSlot, storeSlot, contextNodeSlot);
            return;
        }
        if (node instanceof ContextItemExpr) {
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.invokestatic(CD_TRANSFORM_RUNTIME, "contextItem",
                    MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int));
            return;
        }
        if (node instanceof FunctionCallExpr fn && XPathFunctionBytecodeCompiler.isSupportedFunction(fn, pool, pool == null)) {
            XPathFunctionBytecodeCompiler.emitFunctionCall(cob, fn, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof ArrowExpr arrow && XPathFunctionBytecodeCompiler.isSupportedArrow(arrow, pool, pool == null)) {
            XPathFunctionBytecodeCompiler.emitArrow(cob, arrow, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof DynamicFunctionCallExpr dfc && XPathHofBytecodeCompiler.isSupportedDynamicCall(dfc, pool == null)) {
            XPathHofBytecodeCompiler.emitDynamicCall(cob, dfc, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof NamedFunctionRefExpr nfr && XPathHofBytecodeCompiler.isSupportedNamedRef(nfr)) {
            XPathHofBytecodeCompiler.emitNamedRef(cob, nfr, pool, controllerSlot, storeSlot, contextNodeSlot);
            return;
        }
        if (node instanceof InlineFunctionExpr ife && XPathHofBytecodeCompiler.isSupportedInlineFunction(ife, pool)) {
            XPathHofBytecodeCompiler.emitInlineFunction(cob, ife, pool, controllerSlot);
            return;
        }
        if (node instanceof MapConstructorExpr mce && XPathMapArrayBytecodeCompiler.isSupportedMapConstructor(mce, pool == null)) {
            XPathMapArrayBytecodeCompiler.emitMapConstructor(cob, mce, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof ArrayConstructorExpr ace && XPathMapArrayBytecodeCompiler.isSupportedArrayConstructor(ace, pool == null)) {
            XPathMapArrayBytecodeCompiler.emitArrayConstructor(cob, ace, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof LookupExpr lke && XPathMapArrayBytecodeCompiler.isSupportedLookup(lke, pool == null)) {
            XPathMapArrayBytecodeCompiler.emitLookup(cob, lke, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof SimpleMapExpr sme && XPathMapArrayBytecodeCompiler.isSupportedSimpleMap(sme, pool == null)) {
            XPathMapArrayBytecodeCompiler.emitSimpleMap(cob, sme, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof LetExpr letExpr && XPathFlworBytecodeCompiler.isSupportedLet(letExpr, pool == null)) {
            XPathFlworBytecodeCompiler.emitLet(cob, letExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof ForExpr forExpr && XPathFlworBytecodeCompiler.isSupportedFor(forExpr, pool == null)) {
            XPathFlworBytecodeCompiler.emitFor(cob, forExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof QuantifiedExpr quantExpr && XPathFlworBytecodeCompiler.isSupportedQuantified(quantExpr, pool == null)) {
            XPathFlworBytecodeCompiler.emitQuantified(cob, quantExpr, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof InstanceOfExpr ioe && XPathTypeBytecodeCompiler.isSupportedInstanceOf(ioe, pool == null)) {
            XPathTypeBytecodeCompiler.emitInstanceOf(cob, ioe, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof TreatExpr te && XPathTypeBytecodeCompiler.isSupportedTreat(te, pool == null)) {
            XPathTypeBytecodeCompiler.emitTreat(cob, te, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof CastExpr ce && XPathTypeBytecodeCompiler.isSupportedCast(ce, pool == null)) {
            XPathTypeBytecodeCompiler.emitCast(cob, ce, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof CastableExpr ce && XPathTypeBytecodeCompiler.isSupportedCastable(ce, pool == null)) {
            XPathTypeBytecodeCompiler.emitCastable(cob, ce, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (XPathPrimitiveBytecodeCompiler.tryEmitSubExpr(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx)) {
            return;
        }
        if (node instanceof UnaryExpr unary && (pool != null || canEmitDirectInternal(unary))) {
            int opSlot = cob.allocateLocal(TypeKind.REFERENCE);
            emitSubExpr(cob, unary.operand(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(opSlot);
            cob.aload(controllerSlot);
            cob.aload(opSlot);
            cob.invokestatic(CD_TRANSFORM_RUNTIME, unary.op() == UnaryOp.PLUS ? "unaryPlus" : "negateSequence",
                    MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_SEQUENCE));
            return;
        }
        if (node instanceof IfExpr ifExpr && (pool != null || canEmitDirectInternal(ifExpr))) {
            Label elseLabel = cob.newLabel();
            Label endLabel = cob.newLabel();
            emitTest(cob, ifExpr.condition(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.ifeq(elseLabel);
            emitSubExpr(cob, ifExpr.thenExpr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.goto_(endLabel);
            cob.labelBinding(elseLabel);
            emitSubExpr(cob, ifExpr.elseExpr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.labelBinding(endLabel);
            return;
        }
        if (node instanceof StepExpr step && XPathPathBytecodeCompiler.isSupportedStep(step, pool == null)) {
            XPathPathBytecodeCompiler.emitStep(cob, step, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof PathExpr path && XPathPathBytecodeCompiler.isSupportedPath(path, pool == null)) {
            XPathPathBytecodeCompiler.emitPath(cob, path, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof FilterExpr filter && XPathFilterBytecodeCompiler.isSupportedFilter(filter, pool == null)) {
            XPathFilterBytecodeCompiler.emitFilter(cob, filter, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof BinaryExpr bin && isSupportedBinaryOp(bin.op())
                && (pool != null || (canEmitDirectInternal(bin.left()) && canEmitDirectInternal(bin.right())))) {
            if (bin.op() == BinaryOp.AND || bin.op() == BinaryOp.OR) {
                XPathCoreBytecodeHelper.emitBooleanBinary(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.invokestatic(CD_BOOLEAN_VALUE, "of", MethodTypeDesc.of(CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
                return;
            }
            int leftSlot = cob.allocateLocal(TypeKind.REFERENCE);
            int rightSlot = cob.allocateLocal(TypeKind.REFERENCE);
            emitSubExpr(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(leftSlot);
            emitSubExpr(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(rightSlot);
            cob.aload(controllerSlot);
            cob.aload(leftSlot);
            cob.aload(rightSlot);
            XPathCoreBytecodeHelper.emitBinaryApply(cob, bin, pool);
            return;
        }
        if (pool == null) {
            throw new IllegalArgumentException("Cannot emit direct bytecode for AST node: " + node);
        }
        emitInterpreterFallback(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot);
    }

    static void emitInterpreterFallback(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                        int controllerSlot, int storeSlot, int contextNodeSlot) {
        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        BytecodeCompiler.emitXPathNode(cob, pool, node, CD_XPATH_NODE);
        cob.invokevirtual(CD_CONTROLLER, "evalSequence",
                MethodTypeDesc.of(CD_SEQUENCE, CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_Object));
    }

    /**
     * Emits bytecode to evaluate the boolean condition (effective boolean value) of {@code node},
     * leaving an {@code int} (0 or 1) on the operand stack.
     */
    public static void emitTest(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitTest(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, PrimitiveVarContext.EMPTY);
    }

    static void emitTest(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                         int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (node instanceof LiteralExpr lit) {
            if (XdmCoercion.effectiveBooleanValue(lit.value())) cob.iconst_1(); else cob.iconst_0();
            return;
        }
        if (node != null && pool != null
                && XPathAstAnalysis.exceedsLimit(node, XPATH_OUTLINE_BYTE_THRESHOLD, XPATH_OUTLINE_DEPTH_THRESHOLD)) {
            emitXPathEvaluation(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.invokestatic(CD_TRANSFORM_RUNTIME, "test", MethodTypeDesc.of(ConstantDescs.CD_boolean, CD_SEQUENCE));
            return;
        }
        if (node instanceof FunctionCallExpr fn
                && !XPathAstAnalysis.containsCurrentCall(node)
                && XPathFunctionBytecodeCompiler.tryEmitFunctionTest(cob, fn, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx)) {
            return;
        }
        if (node instanceof ArrowExpr arrow
                && !XPathAstAnalysis.containsCurrentCall(node)
                && XPathFunctionBytecodeCompiler.tryEmitArrowTest(cob, arrow, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx)) {
            return;
        }
        if (node instanceof InstanceOfExpr ioe && XPathTypeBytecodeCompiler.isSupportedInstanceOf(ioe, pool == null)
                && !XPathAstAnalysis.containsCurrentCall(node)) {
            XPathTypeBytecodeCompiler.emitInstanceOfTest(cob, ioe, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof CastableExpr ce && XPathTypeBytecodeCompiler.isSupportedCastable(ce, pool == null)
                && !XPathAstAnalysis.containsCurrentCall(node)) {
            XPathTypeBytecodeCompiler.emitCastableTest(cob, ce, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof QuantifiedExpr qe && XPathFlworBytecodeCompiler.isSupportedQuantified(qe, pool == null)
                && !XPathAstAnalysis.containsCurrentCall(node)) {
            XPathFlworBytecodeCompiler.emitQuantifiedTest(cob, qe, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (node instanceof BinaryExpr bin && (bin.op() == BinaryOp.AND || bin.op() == BinaryOp.OR)
                && (pool != null || (canEmitDirectInternal(bin.left()) && canEmitDirectInternal(bin.right())))
                && !XPathAstAnalysis.containsCurrentCall(node)) {
            XPathCoreBytecodeHelper.emitBooleanBinary(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        if (XPathPrimitiveBytecodeCompiler.tryEmitTest(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx)) {
            return;
        }
        if (node instanceof BinaryExpr bin
                && !XPathAstAnalysis.containsCurrentCall(node)
                && XPathFastPathCompiler.tryEmitFastComparisonTest(cob, bin, pool, controllerSlot, storeSlot, contextNodeSlot)) {
            return;
        }
        if (node instanceof IfExpr ifExpr && (pool != null || canEmitDirectInternal(ifExpr))
                && !XPathAstAnalysis.containsCurrentCall(node)) {
            Label elseLabel = cob.newLabel();
            Label endLabel = cob.newLabel();
            emitTest(cob, ifExpr.condition(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.ifeq(elseLabel);
            emitTest(cob, ifExpr.thenExpr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.goto_(endLabel);
            cob.labelBinding(elseLabel);
            emitTest(cob, ifExpr.elseExpr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.labelBinding(endLabel);
            return;
        }

        emitXPathEvaluation(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.invokestatic(CD_TRANSFORM_RUNTIME, "test", MethodTypeDesc.of(ConstantDescs.CD_boolean, CD_SEQUENCE));
    }

    /**
     * Emits bytecode to evaluate the effective boolean value of {@code node},
     * leaving a primitive {@code boolean} ({@code 0} or {@code 1}) on top of the operand stack.
     */
    public static void emitXPathBoolean(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                        int controllerSlot, int storeSlot, int contextNodeSlot) {
        emitTest(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot);
    }

    public static void emitXPathBoolean(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool) {
        emitXPathBoolean(cob, node, pool, 1, 2, 3);
    }

    public static void emitTest(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool) {
        emitTest(cob, node, pool, 1, 2, 3);
    }
}
