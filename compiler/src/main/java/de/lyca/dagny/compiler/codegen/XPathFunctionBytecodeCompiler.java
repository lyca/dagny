// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.XsCastHelper;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Bytecode compiler for built-in XPath/F&O function calls ({@link FunctionCallExpr}).
 */
final class XPathFunctionBytecodeCompiler {

    private static final ClassDesc CD_BUILT_IN_FUNCTIONS = ClassDesc.of("de.lyca.dagny.runtime.fn.BuiltInFunctions");
    private static final FunctionRegistry STANDARD_FUNCTIONS = FunctionRegistry.standardShared();

    private static final Set<String> KNOWN_XS_CONSTRUCTORS = Set.of(
            "long", "short", "byte", "integer", "int", "nonNegativeInteger", "positiveInteger",
            "nonPositiveInteger", "negativeInteger", "unsignedLong", "unsignedInt",
            "unsignedShort", "unsignedByte", "double", "float", "decimal", "numeric", "string", "boolean",
            "date", "time", "dateTime", "dateTimeStamp", "duration", "yearMonthDuration", "dayTimeDuration",
            "gYear", "gYearMonth", "gMonth", "gMonthDay", "gDay", "hexBinary", "base64Binary",
            "token", "normalizedString", "QName", "NMTOKENS", "IDREFS", "ENTITIES",
            "anyURI", "untypedAtomic", "language", "NMTOKEN", "Name", "NCName",
            "ID", "IDREF", "ENTITY", "error"
    );

    private XPathFunctionBytecodeCompiler() {}

    static boolean isSupportedFunction(FunctionCallExpr fn, boolean requireDirect) {
        return isSupportedFunction(fn, null, requireDirect);
    }

    static boolean isSupportedFunction(FunctionCallExpr fn, StylesheetConstantPool pool, boolean requireDirect) {
        if (fn == null || fn.arguments() == null) {
            return false;
        }
        if (XPathHofBytecodeCompiler.hasPlaceholders(fn.arguments())) {
            return XPathHofBytecodeCompiler.isSupportedPartialFunctionCall(fn, pool, requireDirect);
        }
        for (XPathNode arg : fn.arguments()) {
            if (requireDirect && !XPathBytecodeCompiler.canEmitDirectInternal(arg)) {
                return false;
            }
        }
        return isKnownCallableTarget(fn, pool);
    }

    static boolean isKnownCallableTarget(FunctionCallExpr fn, StylesheetConstantPool pool) {
        String effUri = effectiveUri(fn);
        if (effUri == null || XPathSpecialFunctionBytecodeHelper.XSL_URI.equals(effUri)) {
            if (XPathSpecialFunctionBytecodeHelper.isSupportedSpecialFunction(effUri, fn.localName(), fn.arguments().size())) {
                return true;
            }
            return pool != null && pool.resolveCompiledFunction(fn) != null;
        }
        String localName = fn.localName();
        int arity = fn.arguments().size();
        if (FunctionRegistry.FN_URI.equals(effUri)) {
            if (zeroArgRuntimeHelper(localName, arity) != null || singleArgFastPathMethod(localName, arity) != null) {
                return true;
            }
            if (XPathSpecialFunctionBytecodeHelper.isSupportedSpecialFunction(effUri, localName, arity)) {
                return true;
            }
            return STANDARD_FUNCTIONS.contains(effUri, localName, arity);
        }
        if (FunctionRegistry.XS_URI.equals(effUri)) {
            return arity == 1 && KNOWN_XS_CONSTRUCTORS.contains(localName);
        }
        if (FunctionRegistry.MATH_URI.equals(effUri)
                || FunctionRegistry.MAP_URI.equals(effUri)
                || FunctionRegistry.ARRAY_URI.equals(effUri)
                || FunctionRegistry.EXSL_COMMON_URI.equals(effUri)) {
            return STANDARD_FUNCTIONS.contains(effUri, localName, arity);
        }
        return false;
    }

    static boolean isSupportedArrow(ArrowExpr arrow, boolean requireDirect) {
        return isSupportedArrow(arrow, null, requireDirect);
    }

    static boolean isSupportedArrow(ArrowExpr arrow, StylesheetConstantPool pool, boolean requireDirect) {
        if (arrow == null || arrow.functionCall() == null) {
            return false;
        }
        return isSupportedFunction(asFunctionCall(arrow), pool, requireDirect);
    }

    static void emitArrow(CodeBuilder cob, ArrowExpr arrow, StylesheetConstantPool pool,
                          int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        emitFunctionCall(cob, asFunctionCall(arrow), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
    }

    private static FunctionCallExpr asFunctionCall(ArrowExpr arrow) {
        FunctionCallExpr fn = arrow.functionCall();
        List<XPathNode> allArgs = new ArrayList<>(fn.arguments().size() + 1);
        allArgs.add(arrow.target());
        allArgs.addAll(fn.arguments());
        return new FunctionCallExpr(fn.prefix(), fn.localName(), allArgs, fn.namespaceUri(),
                arrow.location(), arrow.staticType(), fn.inScopeNamespaces());
    }

    static void emitFunctionCall(CodeBuilder cob, FunctionCallExpr fn, StylesheetConstantPool pool,
                                 int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (XPathHofBytecodeCompiler.hasPlaceholders(fn.arguments())) {
            XPathHofBytecodeCompiler.emitPartialFunctionCall(cob, fn, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return;
        }
        String effUri = effectiveUri(fn);
        if (XPathSpecialFunctionBytecodeHelper.tryEmitSpecialFunction(cob, fn, effUri, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx)) {
            return;
        }
        if ((effUri == null || XPathSpecialFunctionBytecodeHelper.XSL_URI.equals(effUri)) && pool != null) {
            StylesheetConstantPool.CompiledFunctionTarget target = pool.resolveCompiledFunction(fn);
            if (target != null) {
                emitCompiledUserFunctionCall(cob, target, fn.arguments(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                return;
            }
        }
        String localName = fn.localName();
        List<XPathNode> args = fn.arguments();
        int arity = args.size();

        if (FunctionRegistry.FN_URI.equals(effUri)) {
            if (arity == 0) {
                if ("true".equals(localName)) {
                    cob.iconst_1();
                    cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of",
                            MethodTypeDesc.of(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
                    return;
                }
                if ("false".equals(localName)) {
                    cob.iconst_0();
                    cob.invokestatic(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, "of",
                            MethodTypeDesc.of(XPathBytecodeCompiler.CD_BOOLEAN_VALUE, ConstantDescs.CD_boolean));
                    return;
                }
                String helper = zeroArgRuntimeHelper(localName, 0);
                if (helper != null) {
                    cob.aload(controllerSlot);
                    cob.aload(storeSlot);
                    cob.iload(contextNodeSlot);
                    cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, helper,
                            MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                                    XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int));
                    return;
                }
            }
            String fastMethod = singleArgFastPathMethod(localName, arity);
            if (fastMethod != null) {
                XPathBytecodeCompiler.emitSubExpr(cob, args.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.invokestatic(CD_BUILT_IN_FUNCTIONS, fastMethod,
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE));
                return;
            }
        }

        if (FunctionRegistry.XS_URI.equals(effUri) && arity == 1) {
            ClassDesc cdXsCast = ClassDesc.of("de.lyca.dagny.runtime.xdm.XsCastHelper");
            ClassDesc cdMap = ClassDesc.of("java.util.Map");
            if ("QName".equals(localName)) {
                XPathBytecodeCompiler.emitSubExpr(cob, args.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                XPathTypeBytecodeCompiler.emitLoadAtomicType(cob, AtomicType.QNAME, pool);
                cob.iconst_1();
                XPathSpecialFunctionBytecodeHelper.emitNamespacesMap(cob, fn, pool);
                cob.invokestatic(cdXsCast, "castSequence",
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE,
                                MethodDescriptors.CD_ATOMIC_TYPE, ConstantDescs.CD_boolean, cdMap));
                return;
            }
            AtomicType prim = XsCastHelper.toPrimitiveAtomicType(localName);
            if (prim != null) {
                XPathBytecodeCompiler.emitSubExpr(cob, args.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                XPathTypeBytecodeCompiler.emitLoadAtomicType(cob, prim, pool);
                cob.iconst_1();
                cob.aconst_null();
                cob.invokestatic(cdXsCast, "castSequence",
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE,
                                MethodDescriptors.CD_ATOMIC_TYPE, ConstantDescs.CD_boolean, cdMap));
                return;
            }
            AtomicItemType ait = AtomicItemType.fromSchemaTypeName(localName);
            if (ait != null && ait != AtomicItemType.ANY_ATOMIC_TYPE && ait != AtomicItemType.NOTATION) {
                XPathBytecodeCompiler.emitSubExpr(cob, args.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                XPathTypeBytecodeCompiler.emitLoadAtomicItemType(cob, ait, pool);
                cob.iconst_1();
                cob.aconst_null();
                cob.invokestatic(cdXsCast, "castSequence",
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE,
                                MethodDescriptors.CD_ATOMIC_ITEM_TYPE, ConstantDescs.CD_boolean, cdMap));
                return;
            }
        }

        int[] argSlots = new int[arity];
        for (int i = 0; i < arity; i++) {
            argSlots[i] = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitSubExpr(cob, args.get(i), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(argSlots[i]);
        }

        cob.aload(controllerSlot);
        cob.loadConstant(effUri);
        cob.loadConstant(localName);
        cob.loadConstant(arity);
        cob.anewarray(XPathBytecodeCompiler.CD_SEQUENCE);
        for (int i = 0; i < arity; i++) {
            cob.dup();
            cob.loadConstant(i);
            cob.aload(argSlots[i]);
            cob.aastore();
        }
        cob.invokestatic(XPathBytecodeCompiler.CD_TRANSFORM_RUNTIME, "callBuiltInFunction",
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        ConstantDescs.CD_String, ConstantDescs.CD_String, XPathBytecodeCompiler.CD_SEQUENCE.arrayType()));
    }

    private static void emitCompiledUserFunctionCall(CodeBuilder cob, StylesheetConstantPool.CompiledFunctionTarget target,
                                                     List<XPathNode> args, StylesheetConstantPool pool,
                                                     int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int arity = args.size();
        if (arity == 0) {
            cob.aload(0);
            cob.aload(controllerSlot);
            cob.getstatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "EMPTY_ARGS", MethodDescriptors.CD_SEQUENCE_ARRAY);
            cob.invokevirtual(target.ownerClass(), target.methodName(), MethodDescriptors.MTD_FUNCTION);
            return;
        }
        int[] argSlots = new int[arity];
        for (int i = 0; i < arity; i++) {
            argSlots[i] = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitSubExpr(cob, args.get(i), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.astore(argSlots[i]);
        }
        int arraySlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.loadConstant(arity);
        cob.anewarray(XPathBytecodeCompiler.CD_SEQUENCE);
        for (int i = 0; i < arity; i++) {
            cob.dup();
            cob.loadConstant(i);
            cob.aload(argSlots[i]);
            cob.aastore();
        }
        cob.astore(arraySlot);
        cob.aload(0);
        cob.aload(controllerSlot);
        cob.aload(arraySlot);
        cob.invokevirtual(target.ownerClass(), target.methodName(), MethodDescriptors.MTD_FUNCTION);
    }

    static boolean tryEmitFunctionTest(CodeBuilder cob, FunctionCallExpr fn, StylesheetConstantPool pool,
                                         int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (XPathHofBytecodeCompiler.hasPlaceholders(fn.arguments()) || !isSupportedFunction(fn, pool, pool == null)) {
            return false;
        }
        if (!FunctionRegistry.FN_URI.equals(effectiveUri(fn))) {
            return false;
        }
        String name = fn.localName();
        int arity = fn.arguments().size();
        if (arity == 0 && "true".equals(name)) {
            cob.iconst_1();
            return true;
        }
        if (arity == 0 && "false".equals(name)) {
            cob.iconst_0();
            return true;
        }
        if (arity == 1 && "not".equals(name)) {
            Label falseLabel = cob.newLabel();
            Label endLabel = cob.newLabel();
            XPathBytecodeCompiler.emitTest(cob, fn.arguments().get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.ifne(falseLabel);
            cob.iconst_1();
            cob.goto_(endLabel);
            cob.labelBinding(falseLabel);
            cob.iconst_0();
            cob.labelBinding(endLabel);
            return true;
        }
        if (arity == 1 && "boolean".equals(name)) {
            XPathBytecodeCompiler.emitTest(cob, fn.arguments().get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            return true;
        }
        if (arity == 1 && "empty".equals(name)) {
            XPathBytecodeCompiler.emitSubExpr(cob, fn.arguments().get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.invokeinterface(XPathBytecodeCompiler.CD_SEQUENCE, "isEmpty", MethodTypeDesc.of(ConstantDescs.CD_boolean));
            return true;
        }
        if (arity == 1 && "exists".equals(name)) {
            Label emptyLabel = cob.newLabel();
            Label endLabel = cob.newLabel();
            XPathBytecodeCompiler.emitSubExpr(cob, fn.arguments().get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            cob.invokeinterface(XPathBytecodeCompiler.CD_SEQUENCE, "isEmpty", MethodTypeDesc.of(ConstantDescs.CD_boolean));
            cob.ifne(emptyLabel);
            cob.iconst_1();
            cob.goto_(endLabel);
            cob.labelBinding(emptyLabel);
            cob.iconst_0();
            cob.labelBinding(endLabel);
            return true;
        }
        return false;
    }

    static boolean tryEmitArrowTest(CodeBuilder cob, ArrowExpr arrow, StylesheetConstantPool pool,
                                    int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        return arrow != null && arrow.functionCall() != null
                && tryEmitFunctionTest(cob, asFunctionCall(arrow), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
    }

    static String effectiveUri(FunctionCallExpr fn) {
        String ns = fn.namespaceUri();
        if (ns != null && !ns.isEmpty()) {
            String norm = FunctionRegistry.normalizeUri(ns);
            return isStandardUri(norm) ? norm : null;
        }
        String prefix = fn.prefix();
        if (prefix == null || prefix.isEmpty()) {
            return FunctionRegistry.FN_URI;
        }
        if (fn.inScopeNamespaces() != null) {
            String bound = fn.inScopeNamespaces().get(prefix);
            if (bound != null && !bound.isEmpty()) {
                String norm = FunctionRegistry.normalizeUri(bound);
                return isStandardUri(norm) ? norm : null;
            }
        }
        return switch (prefix) {
            case "fn", "xpath" -> FunctionRegistry.FN_URI;
            case "math" -> FunctionRegistry.MATH_URI;
            case "map" -> FunctionRegistry.MAP_URI;
            case "array" -> FunctionRegistry.ARRAY_URI;
            case "xs", "xsd" -> FunctionRegistry.XS_URI;
            case "xsl" -> XPathSpecialFunctionBytecodeHelper.XSL_URI;
            default -> null;
        };
    }

    private static boolean isStandardUri(String uri) {
        return FunctionRegistry.FN_URI.equals(uri)
                || FunctionRegistry.MATH_URI.equals(uri)
                || FunctionRegistry.MAP_URI.equals(uri)
                || FunctionRegistry.ARRAY_URI.equals(uri)
                || FunctionRegistry.XS_URI.equals(uri)
                || FunctionRegistry.EXSL_COMMON_URI.equals(uri)
                || XPathSpecialFunctionBytecodeHelper.XSL_URI.equals(uri);
    }

    private static String zeroArgRuntimeHelper(String localName, int arity) {
        if (arity != 0) {
            return null;
        }
        return switch (localName) {
            case "position" -> "fnPosition";
            case "last" -> "fnLast";
            case "string" -> "fnString";
            case "number" -> "fnNumber";
            case "string-length" -> "fnStringLength";
            case "normalize-space" -> "fnNormalizeSpace";
            case "data" -> "fnData";
            default -> null;
        };
    }

    private static String singleArgFastPathMethod(String localName, int arity) {
        if (arity != 1) {
            return null;
        }
        return switch (localName) {
            case "count" -> "count";
            case "empty" -> "empty";
            case "exists" -> "exists";
            case "not" -> "not";
            case "boolean" -> "booleanFn";
            case "string" -> "string";
            case "number" -> "number";
            case "string-length" -> "stringLength";
            case "normalize-space" -> "normalizeSpace";
            case "head" -> "head";
            case "tail" -> "tail";
            default -> null;
        };
    }
}
