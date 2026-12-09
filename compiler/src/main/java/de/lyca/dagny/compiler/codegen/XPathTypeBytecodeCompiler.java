// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.runtime.type.AnyItemType;
import de.lyca.dagny.runtime.type.AnyNodeType;
import de.lyca.dagny.runtime.type.ArrayTest;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.AttributeTest;
import de.lyca.dagny.runtime.type.CommentTest;
import de.lyca.dagny.runtime.type.DocumentTest;
import de.lyca.dagny.runtime.type.ElementTest;
import de.lyca.dagny.runtime.type.FunctionTest;
import de.lyca.dagny.runtime.type.ItemType;
import de.lyca.dagny.runtime.type.MapTest;
import de.lyca.dagny.runtime.type.NamespaceNodeTest;
import de.lyca.dagny.runtime.type.PiTest;
import de.lyca.dagny.runtime.type.SchemaAttributeTest;
import de.lyca.dagny.runtime.type.SchemaElementTest;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.TextTest;
import de.lyca.dagny.runtime.type.TypedFunctionTest;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.XsCastHelper;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Bytecode compiler for XPath 3.1 type expressions: {@link InstanceOfExpr},
 * {@link TreatExpr}, {@link CastExpr}, and {@link CastableExpr}.
 */
final class XPathTypeBytecodeCompiler {

    private static final ClassDesc CD_ITEM_TYPE = ClassDesc.of("de.lyca.dagny.runtime.type.ItemType");
    private static final ClassDesc CD_OCCURRENCE = ClassDesc.of("de.lyca.dagny.runtime.type.Occurrence");
    private static final ClassDesc CD_ANY_ITEM_TYPE = ClassDesc.of("de.lyca.dagny.runtime.type.AnyItemType");
    private static final ClassDesc CD_ANY_NODE_TYPE = ClassDesc.of("de.lyca.dagny.runtime.type.AnyNodeType");
    private static final ClassDesc CD_TEXT_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.TextTest");
    private static final ClassDesc CD_COMMENT_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.CommentTest");
    private static final ClassDesc CD_NAMESPACE_NODE_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.NamespaceNodeTest");
    private static final ClassDesc CD_FUNCTION_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.FunctionTest");
    private static final ClassDesc CD_ELEMENT_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.ElementTest");
    private static final ClassDesc CD_ATTRIBUTE_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.AttributeTest");
    private static final ClassDesc CD_PI_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.PiTest");
    private static final ClassDesc CD_DOCUMENT_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.DocumentTest");
    private static final ClassDesc CD_SCHEMA_ELEMENT_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.SchemaElementTest");
    private static final ClassDesc CD_SCHEMA_ATTRIBUTE_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.SchemaAttributeTest");
    private static final ClassDesc CD_MAP_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.MapTest");
    private static final ClassDesc CD_ARRAY_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.ArrayTest");
    private static final ClassDesc CD_TYPED_FUNCTION_TEST = ClassDesc.of("de.lyca.dagny.runtime.type.TypedFunctionTest");
    private static final ClassDesc CD_LIST = ClassDesc.of("java.util.List");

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
            emitDirectSequenceType(cob, sequenceType);
        }
    }

    private static void emitDirectSequenceType(CodeBuilder cob, SequenceType sequenceType) {
        if (sequenceType.equals(SequenceType.ANY)) {
            cob.getstatic(MethodDescriptors.CD_SEQUENCE_TYPE, "ANY", MethodDescriptors.CD_SEQUENCE_TYPE);
            return;
        }
        if (sequenceType.equals(SequenceType.EMPTY)) {
            cob.getstatic(MethodDescriptors.CD_SEQUENCE_TYPE, "EMPTY", MethodDescriptors.CD_SEQUENCE_TYPE);
            return;
        }
        cob.new_(MethodDescriptors.CD_SEQUENCE_TYPE);
        cob.dup();
        emitDirectItemType(cob, sequenceType.itemType());
        cob.getstatic(CD_OCCURRENCE, sequenceType.occurrence().name(), CD_OCCURRENCE);
        cob.invokespecial(MethodDescriptors.CD_SEQUENCE_TYPE, ConstantDescs.INIT_NAME,
                MethodTypeDesc.of(ConstantDescs.CD_void, CD_ITEM_TYPE, CD_OCCURRENCE));
    }

    private static void emitDirectItemType(CodeBuilder cob, ItemType itemType) {
        switch (itemType) {
            case null -> cob.aconst_null();
            case AnyItemType _ -> cob.getstatic(CD_ANY_ITEM_TYPE, "INSTANCE", CD_ANY_ITEM_TYPE);
            case AnyNodeType _ -> cob.getstatic(CD_ANY_NODE_TYPE, "INSTANCE", CD_ANY_NODE_TYPE);
            case TextTest _ -> cob.getstatic(CD_TEXT_TEST, "INSTANCE", CD_TEXT_TEST);
            case CommentTest _ -> cob.getstatic(CD_COMMENT_TEST, "INSTANCE", CD_COMMENT_TEST);
            case NamespaceNodeTest _ -> cob.getstatic(CD_NAMESPACE_NODE_TEST, "INSTANCE", CD_NAMESPACE_NODE_TEST);
            case FunctionTest _ -> cob.getstatic(CD_FUNCTION_TEST, "ANY", CD_FUNCTION_TEST);
            case AtomicItemType ait -> cob.getstatic(MethodDescriptors.CD_ATOMIC_ITEM_TYPE, ait.name(), MethodDescriptors.CD_ATOMIC_ITEM_TYPE);
            case ElementTest et -> {
                if (et.equals(ElementTest.ANY)) {
                    cob.getstatic(CD_ELEMENT_TEST, "ANY", CD_ELEMENT_TEST);
                } else {
                    cob.new_(CD_ELEMENT_TEST);
                    cob.dup();
                    emitNullableString(cob, et.elementName());
                    emitNullableString(cob, et.uri());
                    emitNullableString(cob, et.localName());
                    emitNullableString(cob, et.schemaTypeName());
                    if (et.nillable()) cob.iconst_1(); else cob.iconst_0();
                    cob.invokespecial(CD_ELEMENT_TEST, ConstantDescs.INIT_NAME, MethodTypeDesc.of(
                            ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String,
                            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_boolean));
                }
            }
            case AttributeTest at -> {
                if (at.equals(AttributeTest.ANY)) {
                    cob.getstatic(CD_ATTRIBUTE_TEST, "ANY", CD_ATTRIBUTE_TEST);
                } else {
                    cob.new_(CD_ATTRIBUTE_TEST);
                    cob.dup();
                    emitNullableString(cob, at.attributeName());
                    emitNullableString(cob, at.uri());
                    emitNullableString(cob, at.localName());
                    emitNullableString(cob, at.schemaTypeName());
                    cob.invokespecial(CD_ATTRIBUTE_TEST, ConstantDescs.INIT_NAME, MethodTypeDesc.of(
                            ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String,
                            ConstantDescs.CD_String, ConstantDescs.CD_String));
                }
            }
            case PiTest pt -> {
                if (pt.target() == null) {
                    cob.getstatic(CD_PI_TEST, "INSTANCE", CD_PI_TEST);
                } else {
                    cob.new_(CD_PI_TEST);
                    cob.dup();
                    cob.loadConstant(pt.target());
                    cob.invokespecial(CD_PI_TEST, ConstantDescs.INIT_NAME,
                            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String));
                }
            }
            case DocumentTest dt -> {
                if (dt.elementTest() == null) {
                    cob.getstatic(CD_DOCUMENT_TEST, "ANY", CD_DOCUMENT_TEST);
                } else {
                    cob.new_(CD_DOCUMENT_TEST);
                    cob.dup();
                    emitDirectItemType(cob, dt.elementTest());
                    cob.invokespecial(CD_DOCUMENT_TEST, ConstantDescs.INIT_NAME,
                            MethodTypeDesc.of(ConstantDescs.CD_void, CD_ITEM_TYPE));
                }
            }
            case SchemaElementTest set -> {
                cob.new_(CD_SCHEMA_ELEMENT_TEST);
                cob.dup();
                emitNullableString(cob, set.elementName());
                emitNullableString(cob, set.uri());
                emitNullableString(cob, set.localName());
                cob.invokespecial(CD_SCHEMA_ELEMENT_TEST, ConstantDescs.INIT_NAME, MethodTypeDesc.of(
                        ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
            case SchemaAttributeTest sat -> {
                cob.new_(CD_SCHEMA_ATTRIBUTE_TEST);
                cob.dup();
                emitNullableString(cob, sat.attributeName());
                emitNullableString(cob, sat.uri());
                emitNullableString(cob, sat.localName());
                cob.invokespecial(CD_SCHEMA_ATTRIBUTE_TEST, ConstantDescs.INIT_NAME, MethodTypeDesc.of(
                        ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
            }
            case MapTest mt -> {
                if (mt.equals(MapTest.ANY)) {
                    cob.getstatic(CD_MAP_TEST, "ANY", CD_MAP_TEST);
                } else {
                    cob.new_(CD_MAP_TEST);
                    cob.dup();
                    cob.getstatic(MethodDescriptors.CD_ATOMIC_ITEM_TYPE, mt.keyType().name(), MethodDescriptors.CD_ATOMIC_ITEM_TYPE);
                    emitDirectSequenceType(cob, mt.valueType());
                    cob.invokespecial(CD_MAP_TEST, ConstantDescs.INIT_NAME, MethodTypeDesc.of(
                            ConstantDescs.CD_void, MethodDescriptors.CD_ATOMIC_ITEM_TYPE, MethodDescriptors.CD_SEQUENCE_TYPE));
                }
            }
            case ArrayTest at -> {
                if (at.equals(ArrayTest.ANY)) {
                    cob.getstatic(CD_ARRAY_TEST, "ANY", CD_ARRAY_TEST);
                } else {
                    cob.new_(CD_ARRAY_TEST);
                    cob.dup();
                    emitDirectSequenceType(cob, at.memberType());
                    cob.invokespecial(CD_ARRAY_TEST, ConstantDescs.INIT_NAME,
                            MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_SEQUENCE_TYPE));
                }
            }
            case TypedFunctionTest tft -> {
                cob.new_(CD_TYPED_FUNCTION_TEST);
                cob.dup();
                int count = tft.paramTypes().size();
                cob.loadConstant(count);
                cob.anewarray(MethodDescriptors.CD_SEQUENCE_TYPE);
                for (int i = 0; i < count; i++) {
                    cob.dup();
                    cob.loadConstant(i);
                    emitDirectSequenceType(cob, tft.paramTypes().get(i));
                    cob.aastore();
                }
                cob.invokestatic(CD_LIST, "of", MethodTypeDesc.of(CD_LIST, ConstantDescs.CD_Object.arrayType()), true);
                emitDirectSequenceType(cob, tft.returnType());
                cob.invokespecial(CD_TYPED_FUNCTION_TEST, ConstantDescs.INIT_NAME,
                        MethodTypeDesc.of(ConstantDescs.CD_void, CD_LIST, MethodDescriptors.CD_SEQUENCE_TYPE));
            }
            default -> throw new IllegalStateException("Unsupported ItemType for direct bytecode emission: " + itemType);
        }
    }

    private static void emitNullableString(CodeBuilder cob, String value) {
        if (value == null) {
            cob.aconst_null();
        } else {
            cob.loadConstant(value);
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
