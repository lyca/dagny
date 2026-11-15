package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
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
 * variable references with known slot indices, context items, simple path steps,
 * arithmetic, and comparisons) directly into JVM bytecode, bypassing the tree-walking
 * {@code XPathEvaluator} on the hot path while falling back to constant pool lookup
 * for complex expressions.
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
     * Determines whether {@code node} can be completely compiled directly to JVM bytecode
     * without constant pool lookup or interpreter fallback.
     */
    public static boolean canEmitDirect(XPathNode node) {
        if (node == null) return true;
        if (node instanceof LiteralExpr lit) {
            AtomicItem val = lit.value();
            return val instanceof StringValue || val instanceof IntegerValue || val instanceof DoubleValue ||
                   val instanceof BooleanValue || val instanceof DecimalValue || val instanceof FloatValue;
        }
        if (node instanceof VariableRefExpr vr) {
            return vr.slotIndex() >= 0;
        }
        if (node instanceof ContextItemExpr || node instanceof EmptySequenceExpr) {
            return true;
        }
        if (node instanceof FunctionCallExpr fn) {
            if (fn.arguments().isEmpty() && (fn.namespaceUri() == null || fn.namespaceUri().isEmpty() || "http://www.w3.org/2005/xpath-functions".equals(fn.namespaceUri()))) {
                return "true".equals(fn.localName()) || "false".equals(fn.localName());
            }
        }
        if (node instanceof StepExpr step) {
            return isSupportedStep(step);
        }
        if (node instanceof PathExpr path) {
            return isSupportedPath(path);
        }
        if (node instanceof BinaryExpr bin) {
            return isSupportedBinaryOp(bin.op()) && canEmitDirect(bin.left()) && canEmitDirect(bin.right());
        }
        return false;
    }

    private static boolean isSupportedStep(StepExpr step) {
        if (step.predicates() != null && !step.predicates().isEmpty()) {
            return false;
        }
        if (step.axis() == Axis.CHILD) {
            if (step.nodeTest() instanceof WildcardTest wt) {
                return wt.localName() == null && wt.prefix() == null && wt.uri() == null;
            }
            return step.nodeTest() instanceof NameTest;
        }
        if (step.axis() == Axis.ATTRIBUTE) {
            if (step.nodeTest() instanceof WildcardTest wt) {
                return wt.localName() == null && wt.prefix() == null && wt.uri() == null;
            }
            return step.nodeTest() instanceof NameTest;
        }
        return false;
    }

    private static boolean isSupportedPath(PathExpr path) {
        if (path.isAbsolute()) {
            return false;
        }
        if (path.steps() == null || path.steps().size() != 1) {
            return false;
        }
        if (path.initialExpr() != null && !(path.initialExpr() instanceof ContextItemExpr)) {
            return false;
        }
        return isSupportedStep(path.steps().get(0));
    }

    public static boolean isSupportedBinaryOp(BinaryOp op) {
        return switch (op) {
            case PLUS, MINUS, MULTIPLY, DIV,
                 EQ, NE, EQ_V, NE_V -> true;
            default -> false;
        };
    }

    public static String binaryOpMethodName(BinaryOp op) {
        return switch (op) {
            case PLUS -> "add";
            case MINUS -> "subtract";
            case MULTIPLY -> "multiply";
            case DIV -> "divide";
            case EQ -> "generalEqual";
            case NE -> "generalNotEqual";
            case EQ_V -> "valueEqual";
            case NE_V -> "valueNotEqual";
            default -> throw new IllegalArgumentException("Unsupported binary op: " + op);
        };
    }

    /**
     * Attempts to emit direct JVM bytecode for hot-path XPath expressions (literals,
     * variable references with known slot indices, context items, simple path steps,
     * basic arithmetic, and comparisons).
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
        if (!canEmitDirect(node)) {
            return false;
        }
        emitDirect(cob, node, controllerSlot, storeSlot, contextNodeSlot);
        return true;
    }

    private static void emitDirect(CodeBuilder cob, XPathNode node, int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (node == null) {
            cob.invokestatic(CD_SEQUENCE, "empty", MethodTypeDesc.of(CD_SEQUENCE), true);
            return;
        }

        if (node instanceof LiteralExpr lit) {
            AtomicItem val = lit.value();
            if (val instanceof StringValue sv) {
                cob.loadConstant(sv.value());
                cob.invokestatic(CD_STRING_VALUE, "of", MethodTypeDesc.of(CD_STRING_VALUE, ConstantDescs.CD_String));
            } else if (val instanceof IntegerValue iv) {
                cob.loadConstant(iv.asLong());
                cob.invokestatic(CD_INTEGER_VALUE, "of", MethodTypeDesc.of(CD_INTEGER_VALUE, ConstantDescs.CD_long));
            } else if (val instanceof DoubleValue dv) {
                cob.loadConstant(dv.asDouble());
                cob.invokestatic(CD_DOUBLE_VALUE, "of", MethodTypeDesc.of(CD_DOUBLE_VALUE, ConstantDescs.CD_double));
            } else if (val instanceof BooleanValue bv) {
                if (bv.asBoolean()) {
                    cob.iconst_1();
                } else {
                    cob.iconst_0();
                }
                cob.invokestatic(CD_BOOLEAN_VALUE, "of", MethodTypeDesc.of(CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
            } else if (val instanceof DecimalValue dv) {
                cob.loadConstant(dv.stringValue());
                cob.invokestatic(CD_DECIMAL_VALUE, "of", MethodTypeDesc.of(CD_DECIMAL_VALUE, ConstantDescs.CD_String));
            } else if (val instanceof FloatValue fv) {
                cob.loadConstant(fv.asFloat());
                cob.invokestatic(CD_FLOAT_VALUE, "of", MethodTypeDesc.of(CD_FLOAT_VALUE, ConstantDescs.CD_float));
            }
            return;
        }

        if (node instanceof VariableRefExpr vr) {
            cob.aload(controllerSlot);
            cob.loadConstant(vr.slotIndex());
            cob.invokevirtual(CD_CONTROLLER, "getLocalVariable", MethodTypeDesc.of(CD_SEQUENCE, ConstantDescs.CD_int));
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

        if (node instanceof EmptySequenceExpr) {
            cob.invokestatic(CD_SEQUENCE, "empty", MethodTypeDesc.of(CD_SEQUENCE), true);
            return;
        }

        if (node instanceof FunctionCallExpr fn) {
            if ("true".equals(fn.localName())) {
                cob.iconst_1();
            } else {
                cob.iconst_0();
            }
            cob.invokestatic(CD_BOOLEAN_VALUE, "of", MethodTypeDesc.of(CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
            return;
        }

        if (node instanceof StepExpr step) {
            emitStep(cob, step, controllerSlot, storeSlot, contextNodeSlot);
            return;
        }

        if (node instanceof PathExpr path) {
            emitStep(cob, path.steps().get(0), controllerSlot, storeSlot, contextNodeSlot);
            return;
        }

        if (node instanceof BinaryExpr bin) {
            cob.aload(controllerSlot);
            emitDirect(cob, bin.left(), controllerSlot, storeSlot, contextNodeSlot);
            emitDirect(cob, bin.right(), controllerSlot, storeSlot, contextNodeSlot);
            cob.invokestatic(CD_TRANSFORM_RUNTIME, binaryOpMethodName(bin.op()),
                    MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_SEQUENCE, CD_SEQUENCE));
            return;
        }

        throw new IllegalArgumentException("Cannot emit direct bytecode for AST node: " + node);
    }

    private static void emitStep(CodeBuilder cob, StepExpr step, int controllerSlot, int storeSlot, int contextNodeSlot) {
        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);

        if (step.axis() == Axis.CHILD) {
            if (step.nodeTest() instanceof WildcardTest) {
                cob.invokestatic(CD_TRANSFORM_RUNTIME, "selectChildElements",
                        MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int));
            } else if (step.nodeTest() instanceof NameTest nt) {
                if (nt.uri() != null && !nt.uri().isEmpty()) {
                    cob.loadConstant(nt.uri());
                    cob.loadConstant(nt.localName());
                    cob.invokestatic(CD_TRANSFORM_RUNTIME, "selectChildByUriAndLocalName",
                            MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                } else {
                    cob.loadConstant(nt.localName());
                    cob.invokestatic(CD_TRANSFORM_RUNTIME, "selectChildByName",
                            MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String));
                }
            }
        } else if (step.axis() == Axis.ATTRIBUTE) {
            if (step.nodeTest() instanceof WildcardTest) {
                cob.invokestatic(CD_TRANSFORM_RUNTIME, "selectAllAttributes",
                        MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int));
            } else if (step.nodeTest() instanceof NameTest nt) {
                if (nt.uri() != null && !nt.uri().isEmpty()) {
                    cob.loadConstant(nt.uri());
                    cob.loadConstant(nt.localName());
                    cob.invokestatic(CD_TRANSFORM_RUNTIME, "selectAttributeByUriAndLocalName",
                            MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String));
                } else {
                    cob.loadConstant(nt.localName());
                    cob.invokestatic(CD_TRANSFORM_RUNTIME, "selectAttribute",
                            MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String));
                }
            }
        }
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

        if (node instanceof BinaryExpr bin && isSupportedBinaryOp(bin.op())) {
            cob.aload(controllerSlot);
            emitXPathEvaluation(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot);
            emitXPathEvaluation(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.invokestatic(CD_TRANSFORM_RUNTIME, binaryOpMethodName(bin.op()),
                    MethodTypeDesc.of(CD_SEQUENCE, CD_CONTROLLER, CD_SEQUENCE, CD_SEQUENCE));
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
        if (node instanceof FunctionCallExpr fn && fn.arguments().isEmpty()
                && (fn.namespaceUri() == null || fn.namespaceUri().isEmpty()
                || "http://www.w3.org/2005/xpath-functions".equals(fn.namespaceUri()))) {
            if ("true".equals(fn.localName())) {
                cob.iconst_1();
                return;
            }
            if ("false".equals(fn.localName())) {
                cob.iconst_0();
                return;
            }
        }

        emitXPathEvaluation(cob, node, pool, controllerSlot, storeSlot, contextNodeSlot);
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

    /**
     * Overload using standard slot indices: Controller=1, NodeStore=2, contextNode=3.
     */
    public static void emitXPathBoolean(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool) {
        emitXPathBoolean(cob, node, pool, 1, 2, 3);
    }

    /**
     * Overload using standard slot indices: Controller=1, NodeStore=2, contextNode=3.
     */
    public static void emitTest(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool) {
        emitTest(cob, node, pool, 1, 2, 3);
    }
}
