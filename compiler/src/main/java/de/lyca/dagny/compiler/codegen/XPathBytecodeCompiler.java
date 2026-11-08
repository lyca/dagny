package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Bytecode compiler for XPath 3.1 expressions. Compiles core expressions (literals,
 * variable references with known slot indices, and context item expressions) directly
 * into JVM bytecode, bypassing the tree-walking {@code XPathEvaluator} on the hot path
 * while falling back to constant pool lookup for complex expressions.
 */
public final class XPathBytecodeCompiler {

    public static final ClassDesc CD_CONTROLLER = ClassDesc.of("de.lyca.dagny.runtime.transform.Controller");
    public static final ClassDesc CD_NODE_STORE = ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");
    public static final ClassDesc CD_SEQUENCE = ClassDesc.of("de.lyca.dagny.runtime.xdm.Sequence");
    public static final ClassDesc CD_XPATH_NODE = ConstantDescs.CD_Object;
    public static final ClassDesc CD_TRANSFORM_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime");
    public static final ClassDesc CD_STRING_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.StringValue");
    public static final ClassDesc CD_INTEGER_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.IntegerValue");
    public static final ClassDesc CD_DOUBLE_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.DoubleValue");
    public static final ClassDesc CD_BOOLEAN_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.BooleanValue");
    public static final ClassDesc CD_DECIMAL_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.DecimalValue");
    public static final ClassDesc CD_FLOAT_VALUE = ClassDesc.of("de.lyca.dagny.runtime.xdm.FloatValue");

    private XPathBytecodeCompiler() {}

    /**
     * Attempts to emit direct JVM bytecode for hot-path XPath expressions (literals,
     * variable references with known slot indices, and context items).
     * Leaves the resulting {@link Sequence} on top of the operand stack.
     *
     * @param cob             the code builder
     * @param node            the XPath AST node to compile
     * @param controllerSlot  local variable slot of Controller (typically 1)
     * @param storeSlot       local variable slot of NodeStore (typically 2)
     * @param contextNodeSlot local variable slot of contextNode int (typically 3)
     * @return true if the node was directly compiled to bytecode, false if interpreter fallback is required
     */
    public static boolean tryEmitDirect(CodeBuilder cob, XPathNode node, int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (node == null) {
            cob.invokestatic(CD_SEQUENCE, "empty", MethodTypeDesc.of(CD_SEQUENCE), true);
            return true;
        }

        if (node instanceof LiteralExpr lit) {
            AtomicItem val = lit.value();
            if (val instanceof StringValue sv) {
                cob.loadConstant(sv.value());
                cob.invokestatic(CD_STRING_VALUE, "of", MethodTypeDesc.of(CD_STRING_VALUE, ConstantDescs.CD_String));
                return true;
            } else if (val instanceof IntegerValue iv) {
                cob.loadConstant(iv.asLong());
                cob.invokestatic(CD_INTEGER_VALUE, "of", MethodTypeDesc.of(CD_INTEGER_VALUE, ConstantDescs.CD_long));
                return true;
            } else if (val instanceof DoubleValue dv) {
                cob.loadConstant(dv.asDouble());
                cob.invokestatic(CD_DOUBLE_VALUE, "of", MethodTypeDesc.of(CD_DOUBLE_VALUE, ConstantDescs.CD_double));
                return true;
            } else if (val instanceof BooleanValue bv) {
                if (bv.asBoolean()) {
                    cob.iconst_1();
                } else {
                    cob.iconst_0();
                }
                cob.invokestatic(CD_BOOLEAN_VALUE, "of", MethodTypeDesc.of(CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
                return true;
            } else if (val instanceof DecimalValue dv) {
                cob.loadConstant(dv.stringValue());
                cob.invokestatic(CD_DECIMAL_VALUE, "of", MethodTypeDesc.of(CD_DECIMAL_VALUE, ConstantDescs.CD_String));
                return true;
            } else if (val instanceof FloatValue fv) {
                cob.loadConstant(fv.asFloat());
                cob.invokestatic(CD_FLOAT_VALUE, "of", MethodTypeDesc.of(CD_FLOAT_VALUE, ConstantDescs.CD_float));
                return true;
            }
            return false;
        }

        if (node instanceof VariableRefExpr vr) {
            if (vr.slotIndex() >= 0) {
                cob.aload(controllerSlot);
                cob.loadConstant(vr.slotIndex());
                cob.invokevirtual(CD_CONTROLLER, "getLocalVariable", MethodTypeDesc.of(CD_SEQUENCE, ConstantDescs.CD_int));
                return true;
            }
            return false;
        }

        if (node instanceof ContextItemExpr) {
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.invokestatic(CD_TRANSFORM_RUNTIME, "contextItem",
                    MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int));
            return true;
        }

        if (node instanceof EmptySequenceExpr) {
            cob.invokestatic(CD_SEQUENCE, "empty", MethodTypeDesc.of(CD_SEQUENCE), true);
            return true;
        }

        return false;
    }

    /**
     * Overload using standard slot indices: Controller=1, NodeStore=2, contextNode=3.
     */
    public static boolean tryEmitDirect(CodeBuilder cob, XPathNode node) {
        return tryEmitDirect(cob, node, 1, 2, 3);
    }

    /**
     * Emits bytecode to evaluate {@code node} and push the resulting {@link Sequence}
     * onto the operand stack. If {@code tryEmitDirect} succeeds, direct bytecode is emitted;
     * otherwise, emits constant pool lookup and interpreter evaluation via {@code Controller.evalSequence}.
     */
    public static void emitXPathEvaluation(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                           int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (tryEmitDirect(cob, node, controllerSlot, storeSlot, contextNodeSlot)) {
            return;
        }

        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        BytecodeCompiler.emitXPathNode(cob, pool, node, CD_XPATH_NODE);
        cob.invokevirtual(CD_CONTROLLER, "evalSequence",
                MethodTypeDesc.of(CD_SEQUENCE, CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_Object));
    }

    /**
     * Overload using standard slot indices: Controller=1, NodeStore=2, contextNode=3.
     */
    public static void emitXPathEvaluation(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool) {
        emitXPathEvaluation(cob, node, pool, 1, 2, 3);
    }

    /**
     * Emits bytecode to evaluate the boolean condition (effective boolean value) of {@code node},
     * leaving an {@code int} (0 or 1) on the operand stack.
     */
    public static void emitTest(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool,
                                int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (node instanceof LiteralExpr lit) {
            if (XdmCoercion.effectiveBooleanValue(lit.value())) {
                cob.iconst_1();
            } else {
                cob.iconst_0();
            }
            return;
        }

        emitXPathEvaluation(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot);
        cob.invokestatic(CD_TRANSFORM_RUNTIME, "test", MethodTypeDesc.of(ConstantDescs.CD_boolean, CD_SEQUENCE));
    }

    /**
     * Overload using standard slot indices: Controller=1, NodeStore=2, contextNode=3.
     */
    public static void emitTest(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool) {
        emitTest(cob, node, pool, 1, 2, 3);
    }
}
