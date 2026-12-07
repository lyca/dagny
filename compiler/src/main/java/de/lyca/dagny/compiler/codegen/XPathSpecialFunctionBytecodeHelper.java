// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.fn.FunctionRegistry;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Map;

/**
 * Bytecode emission helper for context-dependent and XSLT-specific built-in functions.
 */
final class XPathSpecialFunctionBytecodeHelper {

    static final String XSL_URI = "http://www.w3.org/1999/XSL/Transform";
    private static final ClassDesc CD_CONTEXT_HELPER =
            ClassDesc.of("de.lyca.dagny.runtime.transform.ContextFunctionRuntimeHelper");
    private static final ClassDesc CD_MAP = ClassDesc.of("java.util.Map");

    private XPathSpecialFunctionBytecodeHelper() {}

    static boolean isSupportedSpecialFunction(String effUri, String localName, int arity) {
        if (XSL_URI.equals(effUri)) {
            return arity == 0 && ("copy-of".equals(localName) || "snapshot".equals(localName) || "current".equals(localName));
        }
        if (!FunctionRegistry.FN_URI.equals(effUri)) {
            return false;
        }
        return switch (arity) {
            case 0 -> zeroArgMethod(localName) != null
                    || zeroArgCtrlOnlyMethod(localName) != null
                    || "current-group".equals(localName)
                    || "available-system-properties".equals(localName);
            case 1 -> oneArgMethodKind(localName) != 0;
            case 2 -> twoArgMethodKind(localName) != 0;
            case 3 -> "key".equals(localName);
            default -> false;
        };
    }

    static boolean tryEmitSpecialFunction(CodeBuilder cob, FunctionCallExpr fn, String effUri,
                                          StylesheetConstantPool pool, int controllerSlot,
                                          int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        String localName = fn.localName();
        List<XPathNode> args = fn.arguments();
        int arity = args.size();
        if (XSL_URI.equals(effUri)) {
            String m = zeroArgMethod(localName);
            if (arity == 0 && m != null) {
                emitZeroArgFocusCall(cob, m, controllerSlot, storeSlot, contextNodeSlot);
                return true;
            }
            return false;
        }
        if (!FunctionRegistry.FN_URI.equals(effUri)) {
            return false;
        }
        return switch (arity) {
            case 0 -> emitZeroArgSpecial(cob, localName, controllerSlot, storeSlot, contextNodeSlot);
            case 1 -> emitOneArgSpecial(cob, fn, localName, args.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            case 2 -> emitTwoArgSpecial(cob, fn, localName, args.get(0), args.get(1), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            case 3 -> emitThreeArgSpecial(cob, fn, localName, args, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
            default -> false;
        };
    }

    private static boolean emitZeroArgSpecial(CodeBuilder cob, String localName,
                                                int controllerSlot, int storeSlot, int contextNodeSlot) {
        String focusMethod = zeroArgMethod(localName);
        if (focusMethod != null) {
            emitZeroArgFocusCall(cob, focusMethod, controllerSlot, storeSlot, contextNodeSlot);
            return true;
        }
        String ctrlOnly = zeroArgCtrlOnlyMethod(localName);
        if (ctrlOnly != null) {
            cob.aload(controllerSlot);
            cob.invokestatic(CD_CONTEXT_HELPER, ctrlOnly,
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER));
            return true;
        }
        if ("current-group".equals(localName)) {
            cob.aload(controllerSlot);
            cob.aload(storeSlot);
            cob.invokestatic(CD_CONTEXT_HELPER, "fnCurrentGroup",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                            XPathBytecodeCompiler.CD_NODE_STORE));
            return true;
        }
        if ("available-system-properties".equals(localName)) {
            cob.invokestatic(CD_CONTEXT_HELPER, "fnAvailableSystemProperties",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE));
            return true;
        }
        return false;
    }

    private static void emitZeroArgFocusCall(CodeBuilder cob, String method,
                                             int controllerSlot, int storeSlot, int contextNodeSlot) {
        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        cob.invokestatic(CD_CONTEXT_HELPER, method,
                MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int));
    }

    // Kinds: 1 = (ctrl, seq), 2 = (ctrl, store, seq), 3 = (ctrl, store, ctx, seq), 4 = (seq), 5 = (ctrl, seq, nsMap)
    private static int oneArgMethodKind(String localName) {
        return switch (localName) {
            case "resolve-uri", "regex-group", "unparsed-text", "unparsed-text-lines",
                 "unparsed-text-available", "current-merge-group",
                 "json-doc", "stream-available" -> 1;
            case "doc", "doc-available", "document" -> 2;
            case "accumulator-before", "accumulator-after", "unparsed-entity-uri",
                 "unparsed-entity-public-id", "lang", "id", "idref", "element-with-id" -> 3;
            case "serialize" -> 4;
            case "system-property", "function-available", "element-available", "type-available" -> 5;
            default -> 0;
        };
    }

    private static String oneArgMethodName(String localName) {
        return switch (localName) {
            case "resolve-uri" -> "fnResolveUri1";
            case "regex-group" -> "fnRegexGroup";
            case "unparsed-text" -> "fnUnparsedText1";
            case "unparsed-text-lines" -> "fnUnparsedTextLines1";
            case "unparsed-text-available" -> "fnUnparsedTextAvailable1";
            case "current-merge-group" -> "fnCurrentMergeGroup1";
            case "element-available" -> "fnElementAvailable";
            case "type-available" -> "fnTypeAvailable";
            case "json-doc" -> "fnJsonDoc1";
            case "stream-available" -> "fnStreamAvailable";
            case "doc" -> "fnDoc";
            case "doc-available" -> "fnDocAvailable";
            case "document" -> "fnDocument1";
            case "accumulator-before" -> "fnAccumulatorBefore";
            case "accumulator-after" -> "fnAccumulatorAfter";
            case "unparsed-entity-uri" -> "fnUnparsedEntityUri1";
            case "unparsed-entity-public-id" -> "fnUnparsedEntityPublicId1";
            case "lang" -> "fnLang1";
            case "id" -> "fnId1";
            case "idref" -> "fnIdref1";
            case "element-with-id" -> "fnElementWithId1";
            case "serialize" -> "fnSerialize1";
            case "system-property" -> "fnSystemProperty";
            case "function-available" -> "fnFunctionAvailable1";
            default -> throw new IllegalArgumentException(localName);
        };
    }

    private static boolean emitOneArgSpecial(CodeBuilder cob, FunctionCallExpr fn, String localName, XPathNode arg0,
                                             StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int kind = oneArgMethodKind(localName);
        if (kind == 0) {
            return false;
        }
        int argSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, arg0, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(argSlot);
        String method = oneArgMethodName(localName);
        switch (kind) {
            case 1 -> {
                cob.aload(controllerSlot);
                cob.aload(argSlot);
                cob.invokestatic(CD_CONTEXT_HELPER, method, MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_SEQUENCE));
            }
            case 2 -> {
                cob.aload(controllerSlot);
                cob.aload(storeSlot);
                cob.aload(argSlot);
                cob.invokestatic(CD_CONTEXT_HELPER, method, MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        XPathBytecodeCompiler.CD_NODE_STORE, XPathBytecodeCompiler.CD_SEQUENCE));
            }
            case 3 -> {
                cob.aload(controllerSlot);
                cob.aload(storeSlot);
                cob.iload(contextNodeSlot);
                cob.aload(argSlot);
                cob.invokestatic(CD_CONTEXT_HELPER, method, MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int, XPathBytecodeCompiler.CD_SEQUENCE));
            }
            case 4 -> {
                cob.aload(argSlot);
                cob.invokestatic(CD_CONTEXT_HELPER, method,
                        MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE));
            }
            case 5 -> {
                cob.aload(controllerSlot);
                cob.aload(argSlot);
                emitNamespacesMap(cob, fn, pool);
                cob.invokestatic(CD_CONTEXT_HELPER, method, MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        XPathBytecodeCompiler.CD_SEQUENCE, CD_MAP));
            }
        }
        return true;
    }

    // Kinds: 1=(ctrl,s,s), 2=(ctrl,store,s,s), 3=(ctrl,store,ctx,s,s), 4=(s,s), 5=(ctrl,s,s,map), 6=(ctrl,store,ctx,s,s,map)
    private static int twoArgMethodKind(String localName) {
        return switch (localName) {
            case "unparsed-text", "unparsed-text-lines", "unparsed-text-available",
                 "json-doc", "unparsed-entity-uri", "unparsed-entity-public-id" -> 1;
            case "document" -> 2;
            case "id", "idref", "element-with-id" -> 3;
            case "serialize", "lang" -> 4;
            case "function-available" -> 5;
            case "key", "function-lookup" -> 6;
            default -> 0;
        };
    }

    private static String twoArgMethodName(String localName) {
        return switch (localName) {
            case "unparsed-text" -> "fnUnparsedText2";
            case "unparsed-text-lines" -> "fnUnparsedTextLines2";
            case "unparsed-text-available" -> "fnUnparsedTextAvailable2";
            case "json-doc" -> "fnJsonDoc2";
            case "unparsed-entity-uri" -> "fnUnparsedEntityUri2";
            case "unparsed-entity-public-id" -> "fnUnparsedEntityPublicId2";
            case "document" -> "fnDocument2";
            case "id" -> "fnId2";
            case "idref" -> "fnIdref2";
            case "element-with-id" -> "fnElementWithId2";
            case "serialize" -> "fnSerialize2";
            case "lang" -> "fnLang2";
            case "function-available" -> "fnFunctionAvailable2";
            case "key" -> "fnKey2";
            case "function-lookup" -> "fnFunctionLookup";
            default -> throw new IllegalArgumentException(localName);
        };
    }

    private static boolean emitTwoArgSpecial(CodeBuilder cob, FunctionCallExpr fn, String localName, XPathNode arg0, XPathNode arg1,
                                             StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int kind = twoArgMethodKind(localName);
        if (kind == 0) {
            return false;
        }
        int s0 = cob.allocateLocal(TypeKind.REFERENCE);
        int s1 = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, arg0, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(s0);
        XPathBytecodeCompiler.emitSubExpr(cob, arg1, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(s1);
        String method = twoArgMethodName(localName);
        switch (kind) {
            case 1 -> {
                cob.aload(controllerSlot);
                cob.aload(s0);
                cob.aload(s1);
                cob.invokestatic(CD_CONTEXT_HELPER, method, MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE));
            }
            case 2 -> {
                cob.aload(controllerSlot);
                cob.aload(storeSlot);
                cob.aload(s0);
                cob.aload(s1);
                cob.invokestatic(CD_CONTEXT_HELPER, method, MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        XPathBytecodeCompiler.CD_NODE_STORE, XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE));
            }
            case 3 -> {
                cob.aload(controllerSlot);
                cob.aload(storeSlot);
                cob.iload(contextNodeSlot);
                cob.aload(s0);
                cob.aload(s1);
                cob.invokestatic(CD_CONTEXT_HELPER, method, MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int,
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE));
            }
            case 4 -> {
                cob.aload(s0);
                cob.aload(s1);
                cob.invokestatic(CD_CONTEXT_HELPER, method, MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE));
            }
            case 5 -> {
                cob.aload(controllerSlot);
                cob.aload(s0);
                cob.aload(s1);
                emitNamespacesMap(cob, fn, pool);
                cob.invokestatic(CD_CONTEXT_HELPER, method, MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE, CD_MAP));
            }
            case 6 -> {
                cob.aload(controllerSlot);
                cob.aload(storeSlot);
                cob.iload(contextNodeSlot);
                cob.aload(s0);
                cob.aload(s1);
                emitNamespacesMap(cob, fn, pool);
                cob.invokestatic(CD_CONTEXT_HELPER, method, MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                        XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int,
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE, CD_MAP));
            }
        }
        return true;
    }

    private static boolean emitThreeArgSpecial(CodeBuilder cob, FunctionCallExpr fn, String localName, List<XPathNode> args,
                                               StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        if (!"key".equals(localName)) {
            return false;
        }
        int s0 = cob.allocateLocal(TypeKind.REFERENCE);
        int s1 = cob.allocateLocal(TypeKind.REFERENCE);
        int s2 = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, args.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(s0);
        XPathBytecodeCompiler.emitSubExpr(cob, args.get(1), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(s1);
        XPathBytecodeCompiler.emitSubExpr(cob, args.get(2), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(s2);
        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        cob.aload(s0);
        cob.aload(s1);
        cob.aload(s2);
        emitNamespacesMap(cob, fn, pool);
        cob.invokestatic(CD_CONTEXT_HELPER, "fnKey3", MethodTypeDesc.of(
                XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER,
                XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int,
                XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE, CD_MAP));
        return true;
    }

    static void emitNamespacesMap(CodeBuilder cob, FunctionCallExpr fn, StylesheetConstantPool pool) {
        if (pool == null) {
            cob.aconst_null();
            return;
        }
        Map<String, String> merged = new java.util.HashMap<>();
        if (pool.stylesheetNamespaces() != null) {
            merged.putAll(pool.stylesheetNamespaces());
        }
        if (fn.inScopeNamespaces() != null) {
            merged.putAll(fn.inScopeNamespaces());
        }
        if (merged.isEmpty()) {
            cob.aconst_null();
            return;
        }
        BytecodeCompiler.emitLoadConstant(cob, pool.registerObject(Map.copyOf(merged)), CD_MAP);
    }

    private static String zeroArgMethod(String localName) {
        return switch (localName) {
            case "name" -> "fnName0";
            case "local-name" -> "fnLocalName0";
            case "namespace-uri" -> "fnNamespaceUri0";
            case "node-name" -> "fnNodeName0";
            case "base-uri" -> "fnBaseUri0";
            case "document-uri" -> "fnDocumentUri0";
            case "nilled" -> "fnNilled0";
            case "has-children" -> "fnHasChildren0";
            case "generate-id" -> "fnGenerateId0";
            case "root" -> "fnRoot0";
            case "path" -> "fnPath0";
            case "copy-of" -> "fnCopyOf0";
            case "snapshot" -> "fnSnapshot0";
            case "current" -> "fnCurrent";
            default -> null;
        };
    }

    private static String zeroArgCtrlOnlyMethod(String localName) {
        return switch (localName) {
            case "current-output-uri", "current-result-document" -> "fnCurrentOutputUri";
            case "static-base-uri" -> "fnStaticBaseUri";
            case "default-collation" -> "fnDefaultCollation";
            case "default-language" -> "fnDefaultLanguage";
            case "current-grouping-key" -> "fnCurrentGroupingKey";
            case "current-merge-group" -> "fnCurrentMergeGroup0";
            case "current-merge-key" -> "fnCurrentMergeKey";
            default -> null;
        };
    }
}
