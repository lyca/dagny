// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.transform.TransformCompareFastPath;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Emits zero-sequence and zero-String JVM bytecode fast paths for simple {@code xsl:value-of},
 * single-expression Attribute Value Templates (AVTs), and node-vs-literal comparisons.
 */
final class XPathFastPathCompiler {

    private static final ClassDesc CD_FAST_PATH =
            ClassDesc.of("de.lyca.dagny.runtime.transform.TransformFastPathHelper");
    private static final ClassDesc CD_COMPARE_FAST_PATH =
            ClassDesc.of("de.lyca.dagny.runtime.transform.TransformCompareFastPath");
    private static final ClassDesc CD_CHAR_SEQUENCE = ClassDesc.of("java.lang.CharSequence");

    private static final MethodTypeDesc MTD_VALUE_OF_CONTEXT = MethodTypeDesc.of(
            ConstantDescs.CD_void,
            XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE,
            ConstantDescs.CD_int, ConstantDescs.CD_boolean, MethodDescriptors.CD_XML_SERIALIZER);

    private static final MethodTypeDesc MTD_VALUE_OF_ATTR = MethodTypeDesc.of(
            ConstantDescs.CD_void,
            XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
            ConstantDescs.CD_boolean, MethodDescriptors.CD_XML_SERIALIZER);

    private static final MethodTypeDesc MTD_VALUE_OF_CHILD = MethodTypeDesc.of(
            ConstantDescs.CD_void,
            XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
            ConstantDescs.CD_boolean, ConstantDescs.CD_String, MethodDescriptors.CD_XML_SERIALIZER);

    private static final MethodTypeDesc MTD_VALUE_OF_CHILD_ATTR = MethodTypeDesc.of(
            ConstantDescs.CD_void,
            XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
            ConstantDescs.CD_boolean, ConstantDescs.CD_String, MethodDescriptors.CD_XML_SERIALIZER);

    private static final MethodTypeDesc MTD_AVT_CTX = MethodTypeDesc.of(
            CD_CHAR_SEQUENCE,
            XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int);

    private static final MethodTypeDesc MTD_AVT_STEP = MethodTypeDesc.of(
            CD_CHAR_SEQUENCE,
            XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int);

    private static final MethodTypeDesc MTD_AVT_CHILD_ATTR = MethodTypeDesc.of(
            CD_CHAR_SEQUENCE,
            XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int);

    private static final MethodTypeDesc MTD_TEST_STR = MethodTypeDesc.of(
            ConstantDescs.CD_boolean,
            XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean);

    private static final MethodTypeDesc MTD_TEST_DBL = MethodTypeDesc.of(
            ConstantDescs.CD_boolean,
            XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
            ConstantDescs.CD_double, ConstantDescs.CD_int, ConstantDescs.CD_boolean);

    private static final long MAX_EXACT_DOUBLE_LONG = 1L << 53;

    private record SimpleStep(Axis axis, String uri, String local) {}

    private XPathFastPathCompiler() {}

    static boolean tryEmitFastValueOf(
            CodeBuilder cob, XPathNode selectAst, boolean doe, String staticSep,
            StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot, int serializerSlot) {
        if (selectAst instanceof ContextItemExpr) {
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.loadConstant(doe ? 1 : 0);
            cob.aload(serializerSlot);
            cob.invokestatic(CD_FAST_PATH, "valueOfContext", MTD_VALUE_OF_CONTEXT);
            return true;
        }
        SimpleStep single = extractSimpleStep(selectAst);
        if (single != null) {
            int fp = resolvePoolFp(pool, single.uri(), single.local());
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.loadConstant(single.uri());
            cob.loadConstant(single.local());
            cob.loadConstant(fp);
            cob.loadConstant(doe ? 1 : 0);
            if (single.axis() == Axis.ATTRIBUTE) {
                cob.aload(serializerSlot);
                cob.invokestatic(CD_FAST_PATH, "valueOfAttribute", MTD_VALUE_OF_ATTR);
            } else {
                if (staticSep != null) cob.loadConstant(staticSep); else cob.aconst_null();
                cob.aload(serializerSlot);
                cob.invokestatic(CD_FAST_PATH, "valueOfChildName", MTD_VALUE_OF_CHILD);
            }
            return true;
        }
        SimpleStep[] twoStep = extractChildThenAttr(selectAst);
        if (twoStep != null) {
            int childFp = resolvePoolFp(pool, twoStep[0].uri(), twoStep[0].local());
            int attrFp = resolvePoolFp(pool, twoStep[1].uri(), twoStep[1].local());
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.loadConstant(twoStep[0].uri());
            cob.loadConstant(twoStep[0].local());
            cob.loadConstant(childFp);
            cob.loadConstant(twoStep[1].uri());
            cob.loadConstant(twoStep[1].local());
            cob.loadConstant(attrFp);
            cob.loadConstant(doe ? 1 : 0);
            if (staticSep != null) cob.loadConstant(staticSep); else cob.aconst_null();
            cob.aload(serializerSlot);
            cob.invokestatic(CD_FAST_PATH, "valueOfChildAttribute", MTD_VALUE_OF_CHILD_ATTR);
            return true;
        }
        return false;
    }

    static boolean tryEmitFastAvtCharSequence(
            CodeBuilder cob, AttributeValueTemplate avt, StylesheetConstantPool pool,
            int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (avt == null || avt.parts().size() != 1
                || !(avt.parts().get(0) instanceof AttributeValueTemplate.ExpressionPart ep)
                || ep.ast() == null) {
            return false;
        }
        XPathNode ast = ep.ast();
        if (ast instanceof ContextItemExpr) {
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.invokestatic(CD_FAST_PATH, "avtContext", MTD_AVT_CTX);
            return true;
        }
        if (ast instanceof FunctionCallExpr fn
                && fn.arguments().isEmpty()
                && "local-name".equals(fn.localName())
                && FunctionRegistry.FN_URI.equals(XPathFunctionBytecodeCompiler.effectiveUri(fn))) {
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.invokestatic(CD_FAST_PATH, "avtLocalName", MTD_AVT_CTX);
            return true;
        }
        SimpleStep single = extractSimpleStep(ast);
        if (single != null) {
            int fp = resolvePoolFp(pool, single.uri(), single.local());
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.loadConstant(single.uri());
            cob.loadConstant(single.local());
            cob.loadConstant(fp);
            cob.invokestatic(CD_FAST_PATH,
                    single.axis() == Axis.ATTRIBUTE ? "avtAttribute" : "avtChildName",
                    MTD_AVT_STEP);
            return true;
        }
        SimpleStep[] twoStep = extractChildThenAttr(ast);
        if (twoStep != null) {
            int childFp = resolvePoolFp(pool, twoStep[0].uri(), twoStep[0].local());
            int attrFp = resolvePoolFp(pool, twoStep[1].uri(), twoStep[1].local());
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.loadConstant(twoStep[0].uri());
            cob.loadConstant(twoStep[0].local());
            cob.loadConstant(childFp);
            cob.loadConstant(twoStep[1].uri());
            cob.loadConstant(twoStep[1].local());
            cob.loadConstant(attrFp);
            cob.invokestatic(CD_FAST_PATH, "avtChildAttribute", MTD_AVT_CHILD_ATTR);
            return true;
        }
        return false;
    }

    static boolean tryEmitFastComparisonTest(
            CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool,
            int controllerSlot, int storeSlot, int contextNodeSlot) {
        BinaryOp op = bin.op();
        int baseOpCode = toCompareOpCode(op);
        if (baseOpCode < 0) {
            return false;
        }
        boolean isValueComp = isValueCompareOp(op);

        SimpleStep leftStep = extractSimpleStep(bin.left());
        if (leftStep != null && bin.right() instanceof LiteralExpr rightLit) {
            return emitStepLiteralComparison(cob, leftStep, rightLit, baseOpCode, isValueComp,
                    pool, controllerSlot, storeSlot, contextNodeSlot);
        }
        SimpleStep rightStep = extractSimpleStep(bin.right());
        if (rightStep != null && bin.left() instanceof LiteralExpr leftLit) {
            return emitStepLiteralComparison(cob, rightStep, leftLit, flipOpCode(baseOpCode), isValueComp,
                    pool, controllerSlot, storeSlot, contextNodeSlot);
        }
        return false;
    }

    private static boolean emitStepLiteralComparison(
            CodeBuilder cob, SimpleStep step, LiteralExpr lit, int opCode, boolean isValueComp,
            StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (lit.value() instanceof StringValue sv && sv.schemaTypeName() == null
                && (opCode == TransformCompareFastPath.OP_EQ || opCode == TransformCompareFastPath.OP_NE)) {
            int fp = resolvePoolFp(pool, step.uri(), step.local());
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.iload(contextNodeSlot);
            cob.loadConstant(step.uri());
            cob.loadConstant(step.local());
            cob.loadConstant(fp);
            cob.loadConstant(sv.value());
            cob.loadConstant(opCode == TransformCompareFastPath.OP_NE ? 1 : 0);
            cob.loadConstant(isValueComp ? 1 : 0);
            cob.invokestatic(CD_COMPARE_FAST_PATH,
                    step.axis() == Axis.ATTRIBUTE ? "testAttrStringCompare" : "testChildStringCompare",
                    MTD_TEST_STR);
            return true;
        }
        double numVal;
        if (lit.value() instanceof IntegerValue iv && Math.abs(iv.asLong()) <= MAX_EXACT_DOUBLE_LONG) {
            numVal = (double) iv.asLong();
        } else if (lit.value() instanceof DoubleValue dv) {
            numVal = dv.asDouble();
        } else {
            return false;
        }
        int fp = resolvePoolFp(pool, step.uri(), step.local());
        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        cob.loadConstant(step.uri());
        cob.loadConstant(step.local());
        cob.loadConstant(fp);
        cob.loadConstant(numVal);
        cob.loadConstant(opCode);
        cob.loadConstant(isValueComp ? 1 : 0);
        cob.invokestatic(CD_COMPARE_FAST_PATH,
                step.axis() == Axis.ATTRIBUTE ? "testAttrDoubleCompare" : "testChildDoubleCompare",
                MTD_TEST_DBL);
        return true;
    }

    static String[] extractSimpleAttributeSpec(XPathNode node) {
        SimpleStep step = extractSimpleStep(node);
        return (step != null && step.axis() == Axis.ATTRIBUTE) ? new String[] { step.uri(), step.local() } : null;
    }

    private static SimpleStep extractSimpleStep(XPathNode node) {
        StepExpr step = null;
        if (node instanceof StepExpr s) {
            step = s;
        } else if (node instanceof PathExpr p && !p.isAbsolute() && p.initialExpr() == null
                && p.steps() != null && p.steps().size() == 1) {
            step = p.steps().get(0);
        }
        return toSimpleNameStep(step);
    }

    private static SimpleStep[] extractChildThenAttr(XPathNode node) {
        if (!(node instanceof PathExpr p) || p.isAbsolute() || p.initialExpr() != null
                || p.steps() == null || p.steps().size() != 2) {
            return null;
        }
        SimpleStep s0 = toSimpleNameStep(p.steps().get(0));
        SimpleStep s1 = toSimpleNameStep(p.steps().get(1));
        if (s0 != null && s0.axis() == Axis.CHILD && s1 != null && s1.axis() == Axis.ATTRIBUTE) {
            return new SimpleStep[] { s0, s1 };
        }
        return null;
    }

    private static SimpleStep toSimpleNameStep(StepExpr step) {
        if (step == null || !step.predicates().isEmpty()) {
            return null;
        }
        Axis axis = step.axis();
        if (axis != Axis.CHILD && axis != Axis.ATTRIBUTE) {
            return null;
        }
        if (!(step.nodeTest() instanceof NameTest nt)) {
            return null;
        }
        if (step.resolvedName() == null && nt.uri() == null && nt.prefix() != null && !nt.prefix().isEmpty()) {
            return null;
        }
        String uri = step.resolvedName() != null ? step.resolvedName().uri() : nt.uri();
        String local = step.resolvedName() != null ? step.resolvedName().localName() : nt.localName();
        if (local == null || local.isEmpty()) {
            return null;
        }
        return new SimpleStep(axis, uri != null ? uri : "", local);
    }

    private static int resolvePoolFp(StylesheetConstantPool pool, String uri, String local) {
        return pool != null ? pool.resolveFingerprint(uri != null ? uri : "", local) : -1;
    }

    private static int toCompareOpCode(BinaryOp op) {
        return switch (op) {
            case EQ, EQ_V -> TransformCompareFastPath.OP_EQ;
            case NE, NE_V -> TransformCompareFastPath.OP_NE;
            case LT, LT_V -> TransformCompareFastPath.OP_LT;
            case LE, LE_V -> TransformCompareFastPath.OP_LE;
            case GT, GT_V -> TransformCompareFastPath.OP_GT;
            case GE, GE_V -> TransformCompareFastPath.OP_GE;
            default -> -1;
        };
    }

    private static boolean isValueCompareOp(BinaryOp op) {
        return switch (op) {
            case EQ_V, NE_V, LT_V, LE_V, GT_V, GE_V -> true;
            default -> false;
        };
    }

    private static int flipOpCode(int opCode) {
        return switch (opCode) {
            case TransformCompareFastPath.OP_LT -> TransformCompareFastPath.OP_GT;
            case TransformCompareFastPath.OP_LE -> TransformCompareFastPath.OP_GE;
            case TransformCompareFastPath.OP_GT -> TransformCompareFastPath.OP_LT;
            case TransformCompareFastPath.OP_GE -> TransformCompareFastPath.OP_LE;
            default -> opCode;
        };
    }
}
