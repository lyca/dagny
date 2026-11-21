package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Shared low-level bytecode emission helpers for literals, named variable lookups,
 * and short-circuit boolean binary operators used by {@link XPathBytecodeCompiler}.
 */
final class XPathCoreBytecodeHelper {

    static final int MAX_INLINE_CONSTRUCTOR_ELEMENTS = 250;

    private XPathCoreBytecodeHelper() {}

    static boolean isSupportedLiteral(AtomicItem val) {
        return val instanceof StringValue
                || val instanceof IntegerValue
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
                                  int controllerSlot, int storeSlot, int contextNodeSlot) {
        if (bin.op() == BinaryOp.AND) {
            Label falseLabel = cob.newLabel();
            Label endLabel = cob.newLabel();
            XPathBytecodeCompiler.emitTest(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.ifeq(falseLabel);
            XPathBytecodeCompiler.emitTest(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.goto_(endLabel);
            cob.labelBinding(falseLabel);
            cob.iconst_0();
            cob.labelBinding(endLabel);
        } else {
            Label trueLabel = cob.newLabel();
            Label endLabel = cob.newLabel();
            XPathBytecodeCompiler.emitTest(cob, bin.left(), pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.ifne(trueLabel);
            XPathBytecodeCompiler.emitTest(cob, bin.right(), pool, controllerSlot, storeSlot, contextNodeSlot);
            cob.goto_(endLabel);
            cob.labelBinding(trueLabel);
            cob.iconst_1();
            cob.labelBinding(endLabel);
        }
    }

    static boolean allArgsSupported(java.util.List<? extends XPathNode> nodes) {
        if (nodes == null) {
            return true;
        }
        for (XPathNode node : nodes) {
            if (!XPathBytecodeCompiler.canEmitDirect(node)) {
                return false;
            }
        }
        return true;
    }
}
