package de.lyca.dagny.compiler.codegen;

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
    static final ClassDesc CD_TRANSFORM_RUNTIME = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformRuntime");
    static final ClassDesc CD_TRANSFORM_FUNCTION_HELPER = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformFunctionHelper");
    static final ClassDesc CD_TYPE_VALIDATOR = ClassDesc.of("de.lyca.dagny.runtime.transform.TypeValidator");
    static final ClassDesc CD_THROWABLE = ClassDesc.of("java.lang.Throwable");

    static final MethodTypeDesc MTD_TEMPLATE = MethodTypeDesc.of(
            ConstantDescs.CD_void, CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int, CD_XML_SERIALIZER);

    static final MethodTypeDesc MTD_FUNCTION = MethodTypeDesc.of(
            CD_SEQUENCE, CD_CONTROLLER, CD_SEQUENCE_ARRAY);

    static final MethodTypeDesc MTD_INVOKE_FUNCTION = MethodTypeDesc.of(
            CD_SEQUENCE, ConstantDescs.CD_int, CD_CONTROLLER, CD_SEQUENCE_ARRAY);

    private MethodDescriptors() {}
}
