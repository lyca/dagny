// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.BinaryOp;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Shared JVM Class-File API type and method descriptors for stylesheet and XPath codegen.
 */
final class MethodDescriptors {

    static final ClassDesc CD_CONTROLLER = ClassDesc.of("de.lyca.dagny.runtime.transform.Controller");
    static final ClassDesc CD_NODE_STORE = ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");
    static final ClassDesc CD_XML_SERIALIZER = ClassDesc.of("de.lyca.dagny.runtime.serializer.XmlSerializer");
    static final ClassDesc CD_CAPTURE_SERIALIZER = ClassDesc.of("de.lyca.dagny.runtime.serializer.CaptureSerializer");
    static final ClassDesc CD_SEQUENCE = ClassDesc.of("de.lyca.dagny.runtime.xdm.Sequence");
    static final ClassDesc CD_SEQUENCE_ARRAY = CD_SEQUENCE.arrayType();
    static final ClassDesc CD_SEQUENCE_TYPE = ClassDesc.of("de.lyca.dagny.runtime.type.SequenceType");
    static final ClassDesc CD_ATOMIC_TYPE = ClassDesc.of("de.lyca.dagny.runtime.xdm.AtomicType");
    static final ClassDesc CD_ATOMIC_ITEM_TYPE = ClassDesc.of("de.lyca.dagny.runtime.type.AtomicItemType");
    static final ClassDesc CD_TRANSFORM_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime");
    static final ClassDesc CD_TRANSFORM_FUNCTION_HELPER = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformFunctionHelper");
    static final ClassDesc CD_TYPE_VALIDATOR = ClassDesc.of("de.lyca.dagny.runtime.transform.TypeValidator");
    static final ClassDesc CD_THROWABLE = ClassDesc.of("java.lang.Throwable");
    static final ClassDesc CD_EXECUTION_ENTRY = ClassDesc.of("de.lyca.dagny.runtime.transform.ExecutionEntry");
    static final ClassDesc CD_COMPILED_STYLESHEET = ClassDesc.of("de.lyca.dagny.runtime.transform.CompiledStylesheet");
    static final ClassDesc CD_STREAMING_DISPATCHER = ClassDesc.of("de.lyca.dagny.runtime.streaming.StreamingTemplateDispatcher");
    static final ClassDesc CD_DOCUMENT_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.transform.DocumentRuntime");
    static final ClassDesc CD_STREAMING_SOURCE_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.streaming.StreamingSourceRuntime");
    static final ClassDesc CD_STAX_STREAM_CURSOR = ClassDesc.of("de.lyca.dagny.runtime.streaming.StaxStreamCursor");
    static final ClassDesc CD_STREAM_CONTEXT = ClassDesc.of("de.lyca.dagny.runtime.streaming.StreamContext");

    static final MethodTypeDesc MTD_TEMPLATE = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_APPLY_TEMPLATES = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_TRANSFORM_PRIMARY = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_String,
            CD_EXECUTION_ENTRY, ConstantDescs.CD_String, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_APPLY_TEMPLATES_SELECT = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_Object, ConstantDescs.CD_String, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_APPLY_TEMPLATES_SELECT_AND_SORT = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_Object, ConstantDescs.CD_Object.arrayType(),
            ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
            ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
            ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String,
            ConstantDescs.CD_String, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_FOR_EACH = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_Object, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_ANALYZE_STRING = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_Object, ConstantDescs.CD_String, ConstantDescs.CD_String, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_APPLY_TEMPLATES_SELECT_NO_CTRL = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_Object, ConstantDescs.CD_String, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_APPLY_TEMPLATES_SELECT_AND_SORT_NO_CTRL = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_Object, ConstantDescs.CD_Object.arrayType(),
            ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
            ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String.arrayType(),
            ConstantDescs.CD_String.arrayType(), ConstantDescs.CD_String,
            ConstantDescs.CD_String, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_APPLY_TEMPLATES_NO_CTRL = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_FUNCTION = MethodTypeDesc.of(
            CD_SEQUENCE, CD_CONTROLLER, CD_SEQUENCE_ARRAY);

    static final MethodTypeDesc MTD_INVOKE_FUNCTION = MethodTypeDesc.of(
            CD_SEQUENCE, ConstantDescs.CD_int, CD_CONTROLLER, CD_SEQUENCE_ARRAY);

    static final MethodTypeDesc MTD_INLINE_FUNCTION = MethodTypeDesc.of(
            CD_SEQUENCE, CD_CONTROLLER);

    static final MethodTypeDesc MTD_INVOKE_INLINE_FUNCTION = MethodTypeDesc.of(
            CD_SEQUENCE, ConstantDescs.CD_int, CD_CONTROLLER);

    static final MethodTypeDesc MTD_XPATH_CHUNK = MethodTypeDesc.of(
            CD_SEQUENCE, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int);

    private MethodDescriptors() {}

    static String binaryOpMethodName(BinaryOp op) {
        return switch (op) {
            case PLUS -> "add";
            case MINUS -> "subtract";
            case MULTIPLY -> "multiply";
            case DIV -> "divide";
            case IDIV -> "integerDivide";
            case MOD -> "mod";
            case EQ -> "generalEqual";
            case NE -> "generalNotEqual";
            case LT -> "generalLessThan";
            case LE -> "generalLessOrEqual";
            case GT -> "generalGreaterThan";
            case GE -> "generalGreaterOrEqual";
            case EQ_V -> "valueEqual";
            case NE_V -> "valueNotEqual";
            case LT_V -> "valueLessThan";
            case LE_V -> "valueLessOrEqual";
            case GT_V -> "valueGreaterThan";
            case GE_V -> "valueGreaterOrEqual";
            case CONCAT -> "concatOperator";
            case TO -> "range";
            case UNION -> "union";
            case INTERSECT -> "intersect";
            case EXCEPT -> "except";
            case IS -> "nodeIs";
            case NODE_BEFORE -> "nodeBefore";
            case NODE_AFTER -> "nodeAfter";
            default -> throw new IllegalArgumentException("Unsupported binary op: " + op);
        };
    }
}
