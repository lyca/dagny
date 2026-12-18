// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.transform.HofRuntimeHelper;
import de.lyca.dagny.runtime.type.SequenceType;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bytecode compiler for XPath 3.1 Higher-Order Function constructs:
 * {@link DynamicFunctionCallExpr}, {@link NamedFunctionRefExpr}, {@link InlineFunctionExpr},
 * and partial function application ({@link ArgumentPlaceholder}).
 */
final class XPathHofBytecodeCompiler {

    private static final ClassDesc CD_HOF_HELPER =
            ClassDesc.of("de.lyca.dagny.runtime.transform.HofRuntimeHelper");
    private static final ClassDesc CD_INLINE_FUNCTION_META =
            ClassDesc.of("de.lyca.dagny.runtime.transform.HofRuntimeHelper$InlineFunctionMeta");
    private static final ClassDesc CD_COMPILED_STYLESHEET =
            ClassDesc.of("de.lyca.dagny.runtime.transform.CompiledStylesheet");
    private static final ClassDesc CD_MAP = ClassDesc.of("java.util.Map");

    private XPathHofBytecodeCompiler() {}

    static boolean hasPlaceholders(List<XPathNode> args) {
        if (args == null || args.isEmpty()) {
            return false;
        }
        for (XPathNode arg : args) {
            if (arg instanceof ArgumentPlaceholder) {
                return true;
            }
        }
        return false;
    }

    static boolean isSupportedDynamicCall(DynamicFunctionCallExpr dfc, boolean requireDirect) {
        if (dfc == null || dfc.functionExpr() == null || dfc.arguments() == null) {
            return false;
        }
        if (requireDirect) {
            if (!XPathBytecodeCompiler.canEmitDirectInternal(dfc.functionExpr())) {
                return false;
            }
            for (XPathNode arg : dfc.arguments()) {
                if (!(arg instanceof ArgumentPlaceholder) && !XPathBytecodeCompiler.canEmitDirectInternal(arg)) {
                    return false;
                }
            }
        }
        return true;
    }

    static boolean isSupportedNamedRef(NamedFunctionRefExpr nfr) {
        return nfr != null && nfr.functionName() != null && nfr.arity() >= 0;
    }

    static boolean isSupportedInlineFunction(InlineFunctionExpr ife, StylesheetConstantPool pool) {
        return ife != null && pool != null && pool.hasInlineFunctionSupport();
    }

    static boolean isSupportedPartialFunctionCall(FunctionCallExpr fn, StylesheetConstantPool pool, boolean requireDirect) {
        if (fn == null || fn.arguments() == null || !hasPlaceholders(fn.arguments())) {
            return false;
        }
        if (requireDirect) {
            for (XPathNode arg : fn.arguments()) {
                if (!(arg instanceof ArgumentPlaceholder) && !XPathBytecodeCompiler.canEmitDirectInternal(arg)) {
                    return false;
                }
            }
        }
        return XPathFunctionBytecodeCompiler.isKnownCallableTarget(fn, pool);
    }

    static void emitDynamicCall(CodeBuilder cob, DynamicFunctionCallExpr dfc, StylesheetConstantPool pool,
                                int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int targetSlot = cob.allocateLocal(TypeKind.REFERENCE);
        XPathBytecodeCompiler.emitSubExpr(cob, dfc.functionExpr(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.astore(targetSlot);

        List<XPathNode> args = dfc.arguments();
        if (!hasPlaceholders(args)) {
            if (args.size() == 1) {
                int arg0Slot = cob.allocateLocal(TypeKind.REFERENCE);
                XPathBytecodeCompiler.emitSubExpr(cob, args.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.astore(arg0Slot);
                cob.aload(controllerSlot);
                cob.aload(storeSlot);
                cob.iload(contextNodeSlot);
                cob.aload(targetSlot);
                cob.aload(arg0Slot);
                cob.invokestatic(CD_HOF_HELPER, "invokeDynamic1", MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE,
                        ConstantDescs.CD_int, XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE));
                return;
            }
            if (args.size() == 2) {
                int arg0Slot = cob.allocateLocal(TypeKind.REFERENCE);
                int arg1Slot = cob.allocateLocal(TypeKind.REFERENCE);
                XPathBytecodeCompiler.emitSubExpr(cob, args.get(0), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.astore(arg0Slot);
                XPathBytecodeCompiler.emitSubExpr(cob, args.get(1), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.astore(arg1Slot);
                cob.aload(controllerSlot);
                cob.aload(storeSlot);
                cob.iload(contextNodeSlot);
                cob.aload(targetSlot);
                cob.aload(arg0Slot);
                cob.aload(arg1Slot);
                cob.invokestatic(CD_HOF_HELPER, "invokeDynamic2", MethodTypeDesc.of(
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE,
                        ConstantDescs.CD_int, XPathBytecodeCompiler.CD_SEQUENCE,
                        XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE));
                return;
            }
        }

        int argsArraySlot = emitArgsArray(cob, args, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);

        if (hasPlaceholders(args)) {
            cob.aload(targetSlot);
            cob.aload(argsArraySlot);
            cob.invokestatic(CD_HOF_HELPER, "partialDynamic", MethodTypeDesc.of(
                    XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_SEQUENCE, MethodDescriptors.CD_SEQUENCE_ARRAY));
            return;
        }

        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        cob.aload(targetSlot);
        cob.aload(argsArraySlot);
        cob.invokestatic(CD_HOF_HELPER, "invokeDynamic", MethodTypeDesc.of(
                XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE,
                ConstantDescs.CD_int, XPathBytecodeCompiler.CD_SEQUENCE, MethodDescriptors.CD_SEQUENCE_ARRAY));
    }

    static void emitNamedRef(CodeBuilder cob, NamedFunctionRefExpr nfr, StylesheetConstantPool pool,
                             int controllerSlot, int storeSlot, int contextNodeSlot) {
        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        cob.loadConstant(nfr.functionName());
        cob.loadConstant(nfr.arity());
        emitNamespacesMap(cob, nfr.inScopeNamespaces(), pool);
        cob.invokestatic(CD_HOF_HELPER, "resolveNamedFunctionRef", MethodTypeDesc.of(
                XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE,
                ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_int, CD_MAP));
    }

    static void emitPartialFunctionCall(CodeBuilder cob, FunctionCallExpr fn, StylesheetConstantPool pool,
                                        int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int argsArraySlot = emitArgsArray(cob, fn.arguments(), pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
        cob.aload(controllerSlot);
        cob.aload(storeSlot);
        cob.iload(contextNodeSlot);
        cob.loadConstant(qualifiedFunctionName(fn, pool));
        cob.aload(argsArraySlot);
        emitNamespacesMap(cob, fn.inScopeNamespaces(), pool);
        cob.invokestatic(CD_HOF_HELPER, "partialNamedRef", MethodTypeDesc.of(
                XPathBytecodeCompiler.CD_SEQUENCE, XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE,
                ConstantDescs.CD_int, ConstantDescs.CD_String, MethodDescriptors.CD_SEQUENCE_ARRAY, CD_MAP));
    }

    static void emitInlineFunction(CodeBuilder cob, InlineFunctionExpr ife, StylesheetConstantPool pool, int controllerSlot) {
        int fnIndex = pool.registerInlineFunction(ife);
        String[] paramNames = ife.paramNames().toArray(String[]::new);
        int[] paramSlots = new int[paramNames.length];
        List<Integer> astSlots = ife.paramSlots();
        for (int i = 0; i < paramNames.length; i++) {
            paramSlots[i] = (astSlots != null && i < astSlots.size()) ? astSlots.get(i) : -1;
        }
        SequenceType[] paramTypes = ife.paramTypes() != null
                ? ife.paramTypes().toArray(SequenceType[]::new)
                : new SequenceType[0];
        int minSlots = Math.max(0, maxSlot(ife) + 1);
        boolean allParamsSlotted = true;
        Set<Integer> localSlots = new HashSet<>(paramSlots.length * 2 + 2);
        for (int s : paramSlots) {
            if (s < 0) {
                allParamsSlotted = false;
            } else {
                localSlots.add(s);
            }
        }
        boolean directBody = XPathBytecodeCompiler.canEmitDirect(ife.body());
        boolean needsNamedVars = !allParamsSlotted || !directBody;
        boolean capturesOuterSlots = needsNamedVars || referencesOuterSlot(ife.body(), localSlots);
        HofRuntimeHelper.InlineFunctionMeta meta = new HofRuntimeHelper.InlineFunctionMeta(
                fnIndex, paramNames, paramSlots, paramTypes, ife.returnType(), minSlots,
                needsNamedVars, capturesOuterSlots);
        int metaIdx = pool.registerObject(meta);

        cob.aload(0);
        cob.aload(controllerSlot);
        BytecodeCompiler.emitLoadConstant(cob, metaIdx, CD_INLINE_FUNCTION_META);
        cob.invokestatic(CD_HOF_HELPER, "createInlineClosure", MethodTypeDesc.of(
                XPathBytecodeCompiler.CD_SEQUENCE, CD_COMPILED_STYLESHEET, CD_CONTROLLER_DESC, CD_INLINE_FUNCTION_META));
    }

    private static final ClassDesc CD_CONTROLLER_DESC = XPathBytecodeCompiler.CD_CONTROLLER;

    private static int emitArgsArray(CodeBuilder cob, List<XPathNode> args, StylesheetConstantPool pool,
                                     int controllerSlot, int storeSlot, int contextNodeSlot, PrimitiveVarContext varCtx) {
        int arity = args != null ? args.size() : 0;
        if (arity == 0) {
            int emptySlot = cob.allocateLocal(TypeKind.REFERENCE);
            cob.getstatic(MethodDescriptors.CD_TRANSFORM_FUNCTION_HELPER, "EMPTY_ARGS", MethodDescriptors.CD_SEQUENCE_ARRAY);
            cob.astore(emptySlot);
            return emptySlot;
        }
        int[] argSlots = new int[arity];
        for (int i = 0; i < arity; i++) {
            XPathNode arg = args.get(i);
            if (arg instanceof ArgumentPlaceholder) {
                argSlots[i] = -1;
            } else {
                argSlots[i] = cob.allocateLocal(TypeKind.REFERENCE);
                XPathBytecodeCompiler.emitSubExpr(cob, arg, pool, controllerSlot, storeSlot, contextNodeSlot, varCtx);
                cob.astore(argSlots[i]);
            }
        }
        int arraySlot = cob.allocateLocal(TypeKind.REFERENCE);
        cob.loadConstant(arity);
        cob.anewarray(XPathBytecodeCompiler.CD_SEQUENCE);
        for (int i = 0; i < arity; i++) {
            if (argSlots[i] >= 0) {
                cob.dup();
                cob.loadConstant(i);
                cob.aload(argSlots[i]);
                cob.aastore();
            }
        }
        cob.astore(arraySlot);
        return arraySlot;
    }

    private static void emitNamespacesMap(CodeBuilder cob, Map<String, String> exprNs, StylesheetConstantPool pool) {
        if (pool == null) {
            cob.aconst_null();
            return;
        }
        Map<String, String> ssNs = pool.stylesheetNamespaces();
        boolean hasExpr = exprNs != null && !exprNs.isEmpty();
        boolean hasSs = ssNs != null && !ssNs.isEmpty();
        if (!hasExpr && !hasSs) {
            cob.aconst_null();
            return;
        }
        Map<String, String> merged = new LinkedHashMap<>();
        if (hasSs) {
            ssNs.forEach((k, v) -> {
                if (k != null && v != null) merged.put(k, v);
            });
        }
        if (hasExpr) {
            exprNs.forEach((k, v) -> {
                if (k != null && v != null) merged.put(k, v);
            });
        }
        if (merged.isEmpty()) {
            cob.aconst_null();
            return;
        }
        BytecodeCompiler.emitLoadConstant(cob, pool.registerObject(Collections.unmodifiableMap(merged)), CD_MAP);
    }

    private static String qualifiedFunctionName(FunctionCallExpr fn, StylesheetConstantPool pool) {
        String uri = fn.namespaceUri();
        if ((uri == null || uri.isEmpty()) && fn.prefix() != null && !fn.prefix().isEmpty()) {
            if (fn.inScopeNamespaces() != null) {
                uri = fn.inScopeNamespaces().get(fn.prefix());
            }
            if ((uri == null || uri.isEmpty()) && pool != null && pool.stylesheetNamespaces() != null) {
                uri = pool.stylesheetNamespaces().get(fn.prefix());
            }
        }
        if (uri != null && !uri.isEmpty()) {
            return "Q{" + uri + "}" + fn.localName();
        }
        if (fn.prefix() != null && !fn.prefix().isEmpty()) {
            return fn.prefix() + ":" + fn.localName();
        }
        return fn.localName();
    }

    private static int maxListSlot(List<? extends XPathNode> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return -1;
        }
        int max = -1;
        for (XPathNode n : nodes) {
            max = Math.max(max, maxSlot(n));
        }
        return max;
    }

    private static int maxSlot(XPathNode node) {
        if (node == null) {
            return -1;
        }
        return switch (node) {
            case VariableRefExpr vr -> vr.slotIndex();
            case LetExpr le -> {
                int max = maxSlot(le.returnExpr());
                for (var b : le.bindings()) {
                    max = Math.max(max, b.slotIndex());
                    max = Math.max(max, maxSlot(b.assignExpr()));
                }
                yield max;
            }
            case ForExpr fe -> {
                int max = maxSlot(fe.returnExpr());
                for (var b : fe.bindings()) {
                    max = Math.max(max, b.slotIndex());
                    max = Math.max(max, maxSlot(b.inExpr()));
                }
                yield max;
            }
            case QuantifiedExpr qe -> {
                int max = maxSlot(qe.satisfiesExpr());
                for (var b : qe.bindings()) {
                    max = Math.max(max, b.slotIndex());
                    max = Math.max(max, maxSlot(b.inExpr()));
                }
                yield max;
            }
            case InlineFunctionExpr ife -> {
                int max = maxSlot(ife.body());
                for (int s : ife.paramSlots()) {
                    max = Math.max(max, s);
                }
                yield max;
            }
            case BinaryExpr b -> Math.max(maxSlot(b.left()), maxSlot(b.right()));
            case UnaryExpr u -> maxSlot(u.operand());
            case IfExpr i -> Math.max(maxSlot(i.condition()), Math.max(maxSlot(i.thenExpr()), maxSlot(i.elseExpr())));
            case FunctionCallExpr fn -> maxListSlot(fn.arguments());
            case DynamicFunctionCallExpr dfc -> Math.max(maxSlot(dfc.functionExpr()), maxListSlot(dfc.arguments()));
            case ArrowExpr a -> Math.max(maxSlot(a.target()), maxSlot(a.functionCall()));
            case PathExpr p -> {
                int max = maxSlot(p.initialExpr());
                for (StepExpr s : p.steps()) {
                    max = Math.max(max, maxSlot(s));
                }
                yield max;
            }
            case StepExpr s -> maxListSlot(s.predicates());
            case FilterExpr f -> Math.max(maxSlot(f.expr()), maxListSlot(f.predicates()));
            case SequenceConstructorExpr s -> maxListSlot(s.items());
            case ArrayConstructorExpr a -> maxListSlot(a.items());
            case MapConstructorExpr m -> {
                int max = -1;
                for (var e : m.entries()) {
                    max = Math.max(max, Math.max(maxSlot(e.key()), maxSlot(e.value())));
                }
                yield max;
            }
            case LookupExpr l -> Math.max(maxSlot(l.target()), maxSlot(l.keySpecifier()));
            case SimpleMapExpr sm -> Math.max(maxSlot(sm.left()), maxSlot(sm.right()));
            case CastExpr c -> maxSlot(c.expr());
            case CastableExpr c -> maxSlot(c.expr());
            case TreatExpr t -> maxSlot(t.expr());
            case InstanceOfExpr i -> maxSlot(i.expr());
            default -> -1;
        };
    }

    private static boolean referencesOuterSlotInList(List<? extends XPathNode> nodes, Set<Integer> localSlots) {
        if (nodes == null || nodes.isEmpty()) {
            return false;
        }
        for (XPathNode n : nodes) {
            if (referencesOuterSlot(n, localSlots)) {
                return true;
            }
        }
        return false;
    }

    private static boolean referencesOuterSlot(XPathNode node, Set<Integer> localSlots) {
        if (node == null) {
            return false;
        }
        return switch (node) {
            case LiteralExpr _, ContextItemExpr _, EmptySequenceExpr _, NamedFunctionRefExpr _ -> false;
            case VariableRefExpr vr -> vr.slotIndex() < 0 || !localSlots.contains(vr.slotIndex());
            case LetExpr le -> {
                Set<Integer> childLocals = new HashSet<>(localSlots);
                for (var b : le.bindings()) {
                    if (referencesOuterSlot(b.assignExpr(), childLocals)) {
                        yield true;
                    }
                    if (b.slotIndex() < 0) {
                        yield true;
                    }
                    childLocals.add(b.slotIndex());
                }
                yield referencesOuterSlot(le.returnExpr(), childLocals);
            }
            case ForExpr fe -> {
                Set<Integer> childLocals = new HashSet<>(localSlots);
                for (var b : fe.bindings()) {
                    if (referencesOuterSlot(b.inExpr(), childLocals)) {
                        yield true;
                    }
                    if (b.slotIndex() < 0) {
                        yield true;
                    }
                    childLocals.add(b.slotIndex());
                }
                yield referencesOuterSlot(fe.returnExpr(), childLocals);
            }
            case QuantifiedExpr qe -> {
                Set<Integer> childLocals = new HashSet<>(localSlots);
                for (var b : qe.bindings()) {
                    if (referencesOuterSlot(b.inExpr(), childLocals)) {
                        yield true;
                    }
                    if (b.slotIndex() < 0) {
                        yield true;
                    }
                    childLocals.add(b.slotIndex());
                }
                yield referencesOuterSlot(qe.satisfiesExpr(), childLocals);
            }
            case BinaryExpr b -> referencesOuterSlot(b.left(), localSlots) || referencesOuterSlot(b.right(), localSlots);
            case UnaryExpr u -> referencesOuterSlot(u.operand(), localSlots);
            case IfExpr i -> referencesOuterSlot(i.condition(), localSlots)
                    || referencesOuterSlot(i.thenExpr(), localSlots)
                    || referencesOuterSlot(i.elseExpr(), localSlots);
            case FunctionCallExpr fn -> referencesOuterSlotInList(fn.arguments(), localSlots);
            case DynamicFunctionCallExpr dfc -> referencesOuterSlot(dfc.functionExpr(), localSlots)
                    || referencesOuterSlotInList(dfc.arguments(), localSlots);
            case ArrowExpr a -> referencesOuterSlot(a.target(), localSlots) || referencesOuterSlot(a.functionCall(), localSlots);
            case PathExpr p -> referencesOuterSlot(p.initialExpr(), localSlots)
                    || referencesOuterSlotInList(p.steps(), localSlots);
            case StepExpr s -> referencesOuterSlotInList(s.predicates(), localSlots);
            case FilterExpr f -> referencesOuterSlot(f.expr(), localSlots)
                    || referencesOuterSlotInList(f.predicates(), localSlots);
            case SequenceConstructorExpr s -> referencesOuterSlotInList(s.items(), localSlots);
            case ArrayConstructorExpr a -> referencesOuterSlotInList(a.items(), localSlots);
            case MapConstructorExpr m -> {
                for (var e : m.entries()) {
                    if (referencesOuterSlot(e.key(), localSlots) || referencesOuterSlot(e.value(), localSlots)) {
                        yield true;
                    }
                }
                yield false;
            }
            case LookupExpr l -> referencesOuterSlot(l.target(), localSlots)
                    || referencesOuterSlot(l.keySpecifier(), localSlots);
            case SimpleMapExpr sm -> referencesOuterSlot(sm.left(), localSlots)
                    || referencesOuterSlot(sm.right(), localSlots);
            case CastExpr c -> referencesOuterSlot(c.expr(), localSlots);
            case CastableExpr c -> referencesOuterSlot(c.expr(), localSlots);
            case TreatExpr t -> referencesOuterSlot(t.expr(), localSlots);
            case InstanceOfExpr i -> referencesOuterSlot(i.expr(), localSlots);
            default -> true;
        };
    }
}
