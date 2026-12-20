// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.ConstantPoolBuilder;
import java.lang.classfile.constantpool.InterfaceMethodRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Arrays;
import java.util.HashMap;

/**
 * Per-class {@link ConstantPoolBuilder} entry cache strictly bound to a single
 * {@code ClassFile.build} invocation. Caches frequently emitted {@link ClassEntry},
 * {@link MethodRefEntry}, {@link InterfaceMethodRefEntry}, and {@link StringEntry}
 * instances so repeated bytecode emissions across templates avoid redundant
 * {@link MethodTypeDesc#descriptorString()} and {@code SplitConstantPool} lookups.
 */
final class CodegenPoolCache {

    static final ClassDesc CD_CHAR_SEQUENCE = ClassDesc.of("java.lang.CharSequence");
    static final ClassDesc CD_STRING_BUILDER = ClassDesc.of("java.lang.StringBuilder");
    static final ClassDesc CD_FAST_PATH = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformFastPathHelper");
    static final ClassDesc CD_COMPARE_FAST_PATH = ClassDesc.of("de.lyca.dagny.runtime.transform.TransformCompareFastPath");
    static final ClassDesc CD_PATH_HELPER = ClassDesc.of("de.lyca.dagny.runtime.transform.PathRuntimeHelper");
    static final ClassDesc CD_PATTERN_HELPER = ClassDesc.of("de.lyca.dagny.runtime.transform.PatternRuntimeHelper");

    // ClassEntry slots
    private static final int CLS_XML_SERIALIZER = 0;
    private static final int CLS_TRANSFORM_RUNTIME = 1;
    private static final int CLS_FAST_PATH = 2;
    private static final int CLS_COMPARE_FAST_PATH = 3;
    private static final int CLS_CONTROLLER = 4;
    private static final int CLS_PATH_HELPER = 5;
    private static final int CLS_STRING = 6;
    private static final int CLS_STRING_BUILDER = 7;
    private static final int CLS_STRING_VALUE = 8;
    private static final int CLS_INTEGER_VALUE = 9;
    private static final int CLS_DOUBLE_VALUE = 10;
    private static final int CLS_BOOLEAN_VALUE = 11;
    private static final int CLS_PATTERN_HELPER = 12;
    private static final int CLS_COUNT = 13;

    private static final ClassDesc[] CLASS_DESCS = {
            MethodDescriptors.CD_XML_SERIALIZER,
            MethodDescriptors.CD_TRANSFORM_RUNTIME,
            CD_FAST_PATH,
            CD_COMPARE_FAST_PATH,
            MethodDescriptors.CD_CONTROLLER,
            CD_PATH_HELPER,
            ConstantDescs.CD_String,
            CD_STRING_BUILDER,
            XPathBytecodeCompiler.CD_STRING_VALUE,
            XPathBytecodeCompiler.CD_INTEGER_VALUE,
            XPathBytecodeCompiler.CD_DOUBLE_VALUE,
            XPathBytecodeCompiler.CD_BOOLEAN_VALUE,
            CD_PATTERN_HELPER
    };

    // MethodRefEntry spec IDs
    static final int XML_START_ELEMENT = 0, XML_END_ELEMENT = 1, XML_ATTRIBUTE_STRING = 2,
            XML_ATTRIBUTE_CHAR_SEQ = 3, XML_CHARACTERS = 4, XML_NAMESPACE = 5, XML_SET_INHERIT_NS = 6;
    static final int TR_ENTER_TEMPLATE = 7, TR_EXIT_TEMPLATE = 8, TR_ABORT_TEMPLATE = 9,
            TR_EMIT_TEXT = 10, TR_VALUE_OF_RESOLVED = 11, TR_AVT_PART_TO_STRING = 12,
            TR_APPEND_AVT_PART = 13, TR_BIND_EVAL_VAR_SLOT = 14, TR_BIND_EVAL_VAR_NAME = 15,
            TR_HANDLE_VAR_ERR_SLOT = 16, TR_HANDLE_VAR_ERR_NAME = 17, TR_SHOULD_EVAL_VAR = 18,
            TR_FINISH_EVAL_VAR = 19, TR_SELECT_ATTR_FP = 20, TR_SELECT_ATTR = 21,
            TR_SELECT_ATTR_URI_FP = 22, TR_SELECT_ATTR_URI = 23, TR_SELECT_CHILD_FP = 24,
            TR_SELECT_CHILD = 25, TR_SELECT_CHILD_URI_FP = 26, TR_SELECT_CHILD_URI = 27,
            TR_SELECT_CHILD_ELEMS = 28, TR_SELECT_ALL_ATTRS = 29, TR_CONTEXT_ITEM = 30,
            TR_TEST = 31, TR_PUSH_MODE = 32, TR_POP_MODE = 33, TR_GET_FINGERPRINT = 34,
            TR_PUSH_BASE_URI = 35, TR_POP_BASE_URI = 36, TR_PUSH_BC = 37, TR_POP_BC = 38,
            TR_PUSH_COLLATION = 39, TR_POP_COLLATION = 40, TR_PUSH_TEMPLATE_PKG = 41,
            TR_POP_TEMPLATE_PKG = 42, TR_IS_STREAMING_FOCUS = 43;
    static final int FP_VALUE_OF_CONTEXT = 44, FP_VALUE_OF_ATTR = 45, FP_VALUE_OF_CHILD = 46,
            FP_VALUE_OF_CHILD_ATTR = 47, FP_AVT_CTX = 48, FP_AVT_LOCAL_NAME = 49,
            FP_AVT_ATTR = 50, FP_AVT_CHILD = 51, FP_AVT_CHILD_ATTR = 52;
    static final int CMP_ATTR_STR = 53, CMP_CHILD_STR = 54, CMP_ATTR_DBL = 55, CMP_CHILD_DBL = 56;
    static final int CTRL_GET_LOCAL_VAR = 57, CTRL_EVAL_SEQUENCE = 58,
            CTRL_PUSH_SCOPE = 59, CTRL_POP_SCOPE = 60;
    static final int PATH_RESOLVE_REL = 61, PATH_RESOLVE_ROOT = 62, PATH_TO_INITIAL = 63;
    static final int STR_EQUALS = 64, SB_INIT = 65, SB_APPEND_STR = 66, SB_TO_STRING = 67;
    static final int VAL_STRING_OF = 68, VAL_INT_OF = 69, VAL_DBL_OF = 70, VAL_BOOL_OF = 71;
    static final int PAT_IS_VALID_NODE = 72, PAT_MATCHES_NAME = 73, TR_IS_NEXT_MATCH_CAND = 74,
            TR_PUSH_MODE_NO_CTRL = 75, TR_POP_MODE_NO_CTRL = 76;
    private static final int SPEC_COUNT = 77;

    private static final MethodTypeDesc MTD_SEQ_EMPTY = MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE);
    private static final MethodTypeDesc MTD_RESOLVE_CTX = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_STEP_NAME = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_STEP_NAME_FP = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_STEP_URI = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_STEP_URI_FP = MethodTypeDesc.of(
            MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_String,
            ConstantDescs.CD_String, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_AVT_CTX = MethodTypeDesc.of(
            CD_CHAR_SEQUENCE, MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_AVT_STEP = MethodTypeDesc.of(
            CD_CHAR_SEQUENCE, MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_TEST_STR = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_boolean, ConstantDescs.CD_boolean);
    private static final MethodTypeDesc MTD_TEST_DBL = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, MethodDescriptors.CD_CONTROLLER,
            MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
            ConstantDescs.CD_double, ConstantDescs.CD_int, ConstantDescs.CD_boolean);
    private static final MethodTypeDesc MTD_VOID_STRING = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_VOID_STR_STR = MethodTypeDesc.of(
            ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_VOID_BOOL = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean);
    private static final MethodTypeDesc MTD_VOID_CTRL = MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER);

    private record MethodSpec(int classId, String name, MethodTypeDesc desc) {}

    private static final MethodSpec[] SPECS = new MethodSpec[SPEC_COUNT];

    static {
        SPECS[XML_START_ELEMENT] = new MethodSpec(CLS_XML_SERIALIZER, "startElement",
                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String));
        SPECS[XML_END_ELEMENT] = new MethodSpec(CLS_XML_SERIALIZER, "endElement", MTD_VOID_STR_STR);
        SPECS[XML_ATTRIBUTE_STRING] = new MethodSpec(CLS_XML_SERIALIZER, "attribute", MTD_VOID_STR_STR);
        SPECS[XML_ATTRIBUTE_CHAR_SEQ] = new MethodSpec(CLS_XML_SERIALIZER, "attribute",
                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, CD_CHAR_SEQUENCE));
        SPECS[XML_CHARACTERS] = new MethodSpec(CLS_XML_SERIALIZER, "characters",
                MethodTypeDesc.of(ConstantDescs.CD_void, CD_CHAR_SEQUENCE, ConstantDescs.CD_boolean));
        SPECS[XML_NAMESPACE] = new MethodSpec(CLS_XML_SERIALIZER, "namespace", MTD_VOID_STR_STR);
        SPECS[XML_SET_INHERIT_NS] = new MethodSpec(CLS_XML_SERIALIZER, "setCurrentElementInheritNamespaces", MTD_VOID_BOOL);

        SPECS[TR_ENTER_TEMPLATE] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "enterTemplate",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER,
                        ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int,
                        ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_double,
                        MethodDescriptors.CD_SEQUENCE_TYPE));
        SPECS[TR_EXIT_TEMPLATE] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "exitTemplate",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_XML_SERIALIZER));
        SPECS[TR_ABORT_TEMPLATE] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "abortTemplate", MTD_VOID_CTRL);
        SPECS[TR_EMIT_TEXT] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "emitText",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_XML_SERIALIZER, CD_CHAR_SEQUENCE, ConstantDescs.CD_boolean));
        SPECS[TR_VALUE_OF_RESOLVED] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "valueOfResolved",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int,
                        MethodDescriptors.CD_SEQUENCE, ConstantDescs.CD_boolean, ConstantDescs.CD_String,
                        MethodDescriptors.CD_XML_SERIALIZER));
        SPECS[TR_AVT_PART_TO_STRING] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "avtPartToString",
                MethodTypeDesc.of(ConstantDescs.CD_String, MethodDescriptors.CD_CONTROLLER, MethodDescriptors.CD_SEQUENCE));
        SPECS[TR_APPEND_AVT_PART] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "appendAvtPart",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, CD_STRING_BUILDER, MethodDescriptors.CD_SEQUENCE));
        SPECS[TR_BIND_EVAL_VAR_SLOT] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "bindEvaluatedVariable",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, ConstantDescs.CD_int,
                        ConstantDescs.CD_String, MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_SEQUENCE_TYPE));
        SPECS[TR_BIND_EVAL_VAR_NAME] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "bindEvaluatedVariable",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER,
                        ConstantDescs.CD_String, MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_SEQUENCE_TYPE));
        SPECS[TR_HANDLE_VAR_ERR_SLOT] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "handleVariableEvaluationError",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, ConstantDescs.CD_int,
                        ConstantDescs.CD_String, MethodDescriptors.CD_THROWABLE));
        SPECS[TR_HANDLE_VAR_ERR_NAME] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "handleVariableEvaluationError",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER,
                        ConstantDescs.CD_String, MethodDescriptors.CD_THROWABLE));
        SPECS[TR_SHOULD_EVAL_VAR] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "shouldEvaluateVariable",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, MethodDescriptors.CD_CONTROLLER, ConstantDescs.CD_String));
        SPECS[TR_FINISH_EVAL_VAR] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "finishVariableEvaluation",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, ConstantDescs.CD_String));
        SPECS[TR_SELECT_ATTR_FP] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "selectAttribute", MTD_STEP_NAME_FP);
        SPECS[TR_SELECT_ATTR] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "selectAttribute", MTD_STEP_NAME);
        SPECS[TR_SELECT_ATTR_URI_FP] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "selectAttributeByUriAndLocalName", MTD_STEP_URI_FP);
        SPECS[TR_SELECT_ATTR_URI] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "selectAttributeByUriAndLocalName", MTD_STEP_URI);
        SPECS[TR_SELECT_CHILD_FP] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "selectChildByName", MTD_STEP_NAME_FP);
        SPECS[TR_SELECT_CHILD] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "selectChildByName", MTD_STEP_NAME);
        SPECS[TR_SELECT_CHILD_URI_FP] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "selectChildByUriAndLocalName", MTD_STEP_URI_FP);
        SPECS[TR_SELECT_CHILD_URI] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "selectChildByUriAndLocalName", MTD_STEP_URI);
        SPECS[TR_SELECT_CHILD_ELEMS] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "selectChildElements", MTD_RESOLVE_CTX);
        SPECS[TR_SELECT_ALL_ATTRS] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "selectAllAttributes", MTD_RESOLVE_CTX);
        SPECS[TR_CONTEXT_ITEM] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "contextItem", MTD_RESOLVE_CTX);
        SPECS[TR_TEST] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "test",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, MethodDescriptors.CD_SEQUENCE));
        SPECS[TR_PUSH_MODE] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "pushMode",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, ConstantDescs.CD_String));
        SPECS[TR_POP_MODE] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "popMode", MTD_VOID_CTRL);
        SPECS[TR_GET_FINGERPRINT] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "getFingerprint",
                MethodTypeDesc.of(ConstantDescs.CD_int, MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int));
        SPECS[TR_PUSH_BASE_URI] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "pushBaseUri", MTD_VOID_STRING);
        SPECS[TR_POP_BASE_URI] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "popBaseUri", MTD_VOID_STRING);
        SPECS[TR_PUSH_BC] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "pushBackwardsCompatible", MTD_VOID_BOOL);
        SPECS[TR_POP_BC] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "popBackwardsCompatible", ConstantDescs.MTD_void);
        SPECS[TR_PUSH_COLLATION] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "pushDefaultCollation", MTD_VOID_STRING);
        SPECS[TR_POP_COLLATION] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "popDefaultCollation", ConstantDescs.MTD_void);
        SPECS[TR_PUSH_TEMPLATE_PKG] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "pushTemplatePackage",
                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, ConstantDescs.CD_int, MethodDescriptors.CD_CONTROLLER));
        SPECS[TR_POP_TEMPLATE_PKG] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "popTemplatePackage", MTD_VOID_CTRL);
        SPECS[TR_IS_STREAMING_FOCUS] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "isStreamingFocusActive",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, MethodDescriptors.CD_CONTROLLER,
                        MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int));

        SPECS[FP_VALUE_OF_CONTEXT] = new MethodSpec(CLS_FAST_PATH, "valueOfContext",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER,
                        MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int, ConstantDescs.CD_boolean,
                        MethodDescriptors.CD_XML_SERIALIZER));
        SPECS[FP_VALUE_OF_ATTR] = new MethodSpec(CLS_FAST_PATH, "valueOfAttribute",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER,
                        MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
                        ConstantDescs.CD_boolean, MethodDescriptors.CD_XML_SERIALIZER));
        SPECS[FP_VALUE_OF_CHILD] = new MethodSpec(CLS_FAST_PATH, "valueOfChildName",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER,
                        MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
                        ConstantDescs.CD_boolean, ConstantDescs.CD_String, MethodDescriptors.CD_XML_SERIALIZER));
        SPECS[FP_VALUE_OF_CHILD_ATTR] = new MethodSpec(CLS_FAST_PATH, "valueOfChildAttribute",
                MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER,
                        MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
                        ConstantDescs.CD_boolean, ConstantDescs.CD_String, MethodDescriptors.CD_XML_SERIALIZER));
        SPECS[FP_AVT_CTX] = new MethodSpec(CLS_FAST_PATH, "avtContext", MTD_AVT_CTX);
        SPECS[FP_AVT_LOCAL_NAME] = new MethodSpec(CLS_FAST_PATH, "avtLocalName", MTD_AVT_CTX);
        SPECS[FP_AVT_ATTR] = new MethodSpec(CLS_FAST_PATH, "avtAttribute", MTD_AVT_STEP);
        SPECS[FP_AVT_CHILD] = new MethodSpec(CLS_FAST_PATH, "avtChildName", MTD_AVT_STEP);
        SPECS[FP_AVT_CHILD_ATTR] = new MethodSpec(CLS_FAST_PATH, "avtChildAttribute",
                MethodTypeDesc.of(CD_CHAR_SEQUENCE, MethodDescriptors.CD_CONTROLLER,
                        MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_int));

        SPECS[CMP_ATTR_STR] = new MethodSpec(CLS_COMPARE_FAST_PATH, "testAttrStringCompare", MTD_TEST_STR);
        SPECS[CMP_CHILD_STR] = new MethodSpec(CLS_COMPARE_FAST_PATH, "testChildStringCompare", MTD_TEST_STR);
        SPECS[CMP_ATTR_DBL] = new MethodSpec(CLS_COMPARE_FAST_PATH, "testAttrDoubleCompare", MTD_TEST_DBL);
        SPECS[CMP_CHILD_DBL] = new MethodSpec(CLS_COMPARE_FAST_PATH, "testChildDoubleCompare", MTD_TEST_DBL);

        SPECS[CTRL_GET_LOCAL_VAR] = new MethodSpec(CLS_CONTROLLER, "getLocalVariable",
                MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE, ConstantDescs.CD_int));
        SPECS[CTRL_EVAL_SEQUENCE] = new MethodSpec(CLS_CONTROLLER, "evalSequence",
                MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_NODE_STORE,
                        ConstantDescs.CD_int, ConstantDescs.CD_Object));
        SPECS[CTRL_PUSH_SCOPE] = new MethodSpec(CLS_CONTROLLER, "pushScope", ConstantDescs.MTD_void);
        SPECS[CTRL_POP_SCOPE] = new MethodSpec(CLS_CONTROLLER, "popScope", ConstantDescs.MTD_void);

        SPECS[PATH_RESOLVE_REL] = new MethodSpec(CLS_PATH_HELPER, "resolveRelativeSequence", MTD_RESOLVE_CTX);
        SPECS[PATH_RESOLVE_ROOT] = new MethodSpec(CLS_PATH_HELPER, "resolveRootSequence", MTD_RESOLVE_CTX);
        SPECS[PATH_TO_INITIAL] = new MethodSpec(CLS_PATH_HELPER, "toInitialNodeSequence",
                MethodTypeDesc.of(MethodDescriptors.CD_SEQUENCE, MethodDescriptors.CD_SEQUENCE));

        SPECS[STR_EQUALS] = new MethodSpec(CLS_STRING, "equals",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object));
        SPECS[SB_INIT] = new MethodSpec(CLS_STRING_BUILDER, ConstantDescs.INIT_NAME, ConstantDescs.MTD_void);
        SPECS[SB_APPEND_STR] = new MethodSpec(CLS_STRING_BUILDER, "append",
                MethodTypeDesc.of(CD_STRING_BUILDER, ConstantDescs.CD_String));
        SPECS[SB_TO_STRING] = new MethodSpec(CLS_STRING_BUILDER, "toString",
                MethodTypeDesc.of(ConstantDescs.CD_String));

        SPECS[VAL_STRING_OF] = new MethodSpec(CLS_STRING_VALUE, "of",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_STRING_VALUE, ConstantDescs.CD_String));
        SPECS[VAL_INT_OF] = new MethodSpec(CLS_INTEGER_VALUE, "of",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_INTEGER_VALUE, ConstantDescs.CD_long));
        SPECS[VAL_DBL_OF] = new MethodSpec(CLS_DOUBLE_VALUE, "of",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_DOUBLE_VALUE, ConstantDescs.CD_double));
        SPECS[VAL_BOOL_OF] = new MethodSpec(CLS_BOOLEAN_VALUE, "of",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
        SPECS[PAT_IS_VALID_NODE] = new MethodSpec(CLS_PATTERN_HELPER, "isValidNode",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int));
        SPECS[PAT_MATCHES_NAME] = new MethodSpec(CLS_PATTERN_HELPER, "matchesName",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, MethodDescriptors.CD_NODE_STORE, ConstantDescs.CD_int,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_byte));
        SPECS[TR_IS_NEXT_MATCH_CAND] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "isNextMatchCandidate",
                MethodTypeDesc.of(ConstantDescs.CD_boolean, MethodDescriptors.CD_CONTROLLER,
                        ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_double));
        SPECS[TR_PUSH_MODE_NO_CTRL] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "pushMode", MTD_VOID_STRING);
        SPECS[TR_POP_MODE_NO_CTRL] = new MethodSpec(CLS_TRANSFORM_RUNTIME, "popMode", ConstantDescs.MTD_void);
    }

    private final ConstantPoolBuilder cp;
    private final ClassDesc thisClass;
    private final ClassEntry[] classEntries = new ClassEntry[CLS_COUNT];
    private final MethodRefEntry[] methodRefs = new MethodRefEntry[SPEC_COUNT];
    private InterfaceMethodRefEntry seqEmptyRef;
    private ClassEntry thisClassEntry;
    private Utf8Entry templateDescUtf8;
    private MethodRefEntry thisExecuteBuiltinRuleRef;
    private MethodRefEntry[] thisTemplateRefs;
    private StringEntry emptyStringEntry;
    private HashMap<String, StringEntry> stringEntries;

    CodegenPoolCache(ConstantPoolBuilder cp, ClassDesc thisClass) {
        this.cp = cp;
        this.thisClass = thisClass;
    }

    boolean belongsTo(ConstantPoolBuilder other) {
        return this.cp == other;
    }

    private static CodegenPoolCache active(CodeBuilder cob, StylesheetConstantPool pool) {
        if (pool == null) {
            return null;
        }
        CodegenPoolCache cache = pool.poolCache();
        return (cache != null && cache.cp == cob.constantPool()) ? cache : null;
    }

    private ClassEntry classEntry(int classId) {
        ClassEntry ce = classEntries[classId];
        if (ce == null) {
            ce = cp.classEntry(CLASS_DESCS[classId]);
            classEntries[classId] = ce;
        }
        return ce;
    }

    private MethodRefEntry methodRef(int specId) {
        MethodRefEntry ref = methodRefs[specId];
        if (ref == null) {
            MethodSpec spec = SPECS[specId];
            ref = cp.methodRefEntry(classEntry(spec.classId), cp.nameAndTypeEntry(spec.name, spec.desc));
            methodRefs[specId] = ref;
        }
        return ref;
    }

    private ClassEntry thisClassEntry() {
        ClassEntry ce = thisClassEntry;
        if (ce == null) {
            ce = cp.classEntry(thisClass);
            thisClassEntry = ce;
        }
        return ce;
    }

    static void invokeStatic(CodeBuilder cob, StylesheetConstantPool pool, int specId) {
        CodegenPoolCache cache = active(cob, pool);
        if (cache != null) {
            cob.invokestatic(cache.methodRef(specId));
            return;
        }
        MethodSpec spec = SPECS[specId];
        cob.invokestatic(CLASS_DESCS[spec.classId], spec.name, spec.desc);
    }

    static void invokeVirtual(CodeBuilder cob, StylesheetConstantPool pool, int specId) {
        CodegenPoolCache cache = active(cob, pool);
        if (cache != null) {
            cob.invokevirtual(cache.methodRef(specId));
            return;
        }
        MethodSpec spec = SPECS[specId];
        cob.invokevirtual(CLASS_DESCS[spec.classId], spec.name, spec.desc);
    }

    static void invokeSpecial(CodeBuilder cob, StylesheetConstantPool pool, int specId) {
        CodegenPoolCache cache = active(cob, pool);
        if (cache != null) {
            cob.invokespecial(cache.methodRef(specId));
            return;
        }
        MethodSpec spec = SPECS[specId];
        cob.invokespecial(CLASS_DESCS[spec.classId], spec.name, spec.desc);
    }

    static void invokeSequenceEmpty(CodeBuilder cob, StylesheetConstantPool pool) {
        CodegenPoolCache cache = active(cob, pool);
        if (cache != null) {
            InterfaceMethodRefEntry ref = cache.seqEmptyRef;
            if (ref == null) {
                ref = cache.cp.interfaceMethodRefEntry(MethodDescriptors.CD_SEQUENCE, "empty", MTD_SEQ_EMPTY);
                cache.seqEmptyRef = ref;
            }
            cob.invokestatic(ref);
            return;
        }
        cob.invokestatic(MethodDescriptors.CD_SEQUENCE, "empty", MTD_SEQ_EMPTY, true);
    }

    Utf8Entry templateDescUtf8() {
        Utf8Entry desc = templateDescUtf8;
        if (desc == null) {
            desc = cp.utf8Entry(MethodDescriptors.MTD_TEMPLATE);
            templateDescUtf8 = desc;
        }
        return desc;
    }

    static void invokeThisTemplate(CodeBuilder cob, StylesheetConstantPool pool, ClassDesc thisClass, int templateIndex) {
        CodegenPoolCache cache = active(cob, pool);
        if (cache != null && cache.thisClass.equals(thisClass)) {
            MethodRefEntry[] arr = cache.thisTemplateRefs;
            if (arr == null) {
                arr = new MethodRefEntry[Math.max(32, templateIndex + 1)];
                cache.thisTemplateRefs = arr;
            } else if (templateIndex >= arr.length) {
                arr = Arrays.copyOf(arr, Math.max(arr.length << 1, templateIndex + 1));
                cache.thisTemplateRefs = arr;
            }
            MethodRefEntry ref = arr[templateIndex];
            if (ref == null) {
                ref = cache.cp.methodRefEntry(
                        cache.thisClassEntry(),
                        cache.cp.nameAndTypeEntry(cache.cp.utf8Entry("template_" + templateIndex), cache.templateDescUtf8()));
                arr[templateIndex] = ref;
            }
            cob.invokevirtual(ref);
            return;
        }
        cob.invokevirtual(thisClass, "template_" + templateIndex, MethodDescriptors.MTD_TEMPLATE);
    }

    static void invokeThisExecuteBuiltinRule(CodeBuilder cob, StylesheetConstantPool pool, ClassDesc thisClass,
                                             MethodTypeDesc applyTemplatesType) {
        CodegenPoolCache cache = active(cob, pool);
        if (cache != null && cache.thisClass.equals(thisClass)) {
            MethodRefEntry ref = cache.thisExecuteBuiltinRuleRef;
            if (ref == null) {
                ref = cache.cp.methodRefEntry(
                        cache.thisClassEntry(),
                        cache.cp.nameAndTypeEntry("executeBuiltinRule", applyTemplatesType));
                cache.thisExecuteBuiltinRuleRef = ref;
            }
            cob.invokevirtual(ref);
            return;
        }
        cob.invokevirtual(thisClass, "executeBuiltinRule", applyTemplatesType);
    }

    static void loadString(CodeBuilder cob, StylesheetConstantPool pool, String value) {
        if (value == null) {
            cob.aconst_null();
            return;
        }
        CodegenPoolCache cache = active(cob, pool);
        if (cache == null) {
            cob.loadConstant(value);
            return;
        }
        if (value.isEmpty()) {
            StringEntry empty = cache.emptyStringEntry;
            if (empty == null) {
                empty = cache.cp.stringEntry("");
                cache.emptyStringEntry = empty;
            }
            cob.ldc(empty);
            return;
        }
        HashMap<String, StringEntry> map = cache.stringEntries;
        if (map == null) {
            map = new HashMap<>(64);
            cache.stringEntries = map;
        }
        StringEntry entry = map.get(value);
        if (entry == null) {
            entry = cache.cp.stringEntry(value);
            map.put(value, entry);
        }
        cob.ldc(entry);
    }
}
