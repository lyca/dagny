// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.Axis;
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
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.NodeTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Compiles positional and statically non-numeric boolean step predicates inside XSLT
 * match patterns directly to JVM bytecode.
 */
final class PatternPredicateBytecodeCompiler {

    private static final ClassDesc CD_PATTERN_HELPER =
            ClassDesc.of("de.lyca.dagny.runtime.transform.PatternRuntimeHelper");
    private static final ClassDesc CD_NODE_STORE =
            ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");
    private static final ClassDesc CD_THROWABLE = ClassDesc.of("java.lang.Throwable");

    private static final MethodTypeDesc MTD_RETHROW_ERR =
            MethodTypeDesc.of(ConstantDescs.CD_void, CD_THROWABLE);
    private static final MethodTypeDesc MTD_STORE_NODE_BOOL = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_CHILD_POS_NAME = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_CHILD_POS_WILDCARD = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_CHILD_LAST_WILDCARD = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_int, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_CHILD_POS_KIND = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_byte, ConstantDescs.CD_String,
            ConstantDescs.CD_byte, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_CHILD_LAST_KIND = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_byte, ConstantDescs.CD_String,
            ConstantDescs.CD_byte, ConstantDescs.CD_String, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_MATCHES_PRED_RESULT = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, MethodDescriptors.CD_SEQUENCE, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_PUSH_CHILD_ITER_NAME = MethodTypeDesc.of(
            ConstantDescs.CD_int, MethodDescriptors.CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_PUSH_CHILD_ITER_WILDCARD = MethodTypeDesc.of(
            ConstantDescs.CD_int, MethodDescriptors.CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_int, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_PUSH_CHILD_ITER_KIND = MethodTypeDesc.of(
            ConstantDescs.CD_int, MethodDescriptors.CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_byte, ConstantDescs.CD_String,
            ConstantDescs.CD_byte, ConstantDescs.CD_String, ConstantDescs.CD_String);

    private static final Set<String> NON_NUMERIC_FN_FUNCTIONS = Set.of(
            "not", "boolean", "true", "false", "empty", "exists",
            "contains", "starts-with", "ends-with", "matches", "contains-token",
            "lang", "nilled", "has-children", "deep-equal",
            "doc-available", "unparsed-text-available", "element-available",
            "function-available", "type-available", "stream-available",
            "string", "local-name", "namespace-uri", "name",
            "concat", "string-join", "substring", "substring-before", "substring-after",
            "normalize-space", "upper-case", "lower-case", "translate", "replace",
            "root", "id", "idref", "element-with-id", "key", "doc", "document"
    );
    private static final Set<String> NON_NUMERIC_MAP_FUNCTIONS = Set.of(
            "contains", "merge", "entry", "put", "remove", "find"
    );
    private static final Set<String> NON_NUMERIC_ARRAY_FUNCTIONS = Set.of(
            "put", "append", "insert-before", "remove", "subarray", "reverse", "join", "filter", "sort"
    );

    private PatternPredicateBytecodeCompiler() {}

    static boolean isSupportedStepPredicates(StepExpr step, boolean hasConstantPool) {
        List<XPathNode> preds = step.predicates();
        if (preds.isEmpty()) {
            return true;
        }
        for (int i = 0; i < preds.size(); i++) {
            XPathNode pred = preds.get(i);
            if (i == 0 && step.axis() == Axis.CHILD
                    && (XPathAstAnalysis.isLastCall(pred)
                    || XPathAstAnalysis.extractConstantPosition(pred) != null
                    || isCompilableFilterPredicate(pred, hasConstantPool))) {
                continue;
            }
            if (!isCompilableBooleanPredicate(pred, hasConstantPool)) {
                return false;
            }
        }
        return true;
    }

    static boolean isCompilableBooleanPredicate(XPathNode pred, boolean hasConstantPool) {
        return pred != null
                && !XPathAstAnalysis.containsPatternCurrentCall(pred)
                && !XPathAstAnalysis.needsIterationPush(pred, hasConstantPool)
                && !containsLocalSlotVarRef(pred)
                && (hasConstantPool || XPathBytecodeCompiler.canEmitDirect(pred))
                && isStaticallyNonNumeric(pred);
    }

    static boolean isCompilableFilterPredicate(XPathNode pred, boolean hasConstantPool) {
        return pred != null
                && !XPathAstAnalysis.containsPatternCurrentCall(pred)
                && !containsLocalSlotVarRef(pred)
                && (hasConstantPool || XPathBytecodeCompiler.canEmitDirect(pred));
    }

    static boolean isStaticallyNonNumeric(XPathNode node) {
        if (node == null) {
            return false;
        }
        return switch (node) {
            case StepExpr _, WildcardExpr _, InstanceOfExpr _, CastableExpr _, QuantifiedExpr _, EmptySequenceExpr _ -> true;
            case PathExpr p -> !p.steps().isEmpty() || (p.isAbsolute() && p.initialExpr() == null);
            case FilterExpr f -> isStaticallyNonNumeric(f.expr());
            case SequenceConstructorExpr seq -> seq.items().isEmpty()
                    || (seq.items().size() == 1 && isStaticallyNonNumeric(seq.items().get(0)));
            case LiteralExpr lit -> !(lit.value() instanceof IntegerValue
                    || lit.value() instanceof DoubleValue
                    || lit.value() instanceof FloatValue
                    || lit.value() instanceof DecimalValue);
            case BinaryExpr bin -> switch (bin.op()) {
                case OR, AND,
                     EQ, NE, LT, LE, GT, GE,
                     EQ_V, NE_V, LT_V, LE_V, GT_V, GE_V,
                     IS, NODE_BEFORE, NODE_AFTER,
                     CONCAT, UNION, INTERSECT, EXCEPT -> true;
                default -> false;
            };
            case FunctionCallExpr fn -> isNonNumericFunction(fn);
            case ArrowExpr arrow -> arrow.functionCall() != null && isNonNumericFunction(arrow.functionCall());
            case SimpleMapExpr m -> isStaticallyNonNumeric(m.right());
            case LetExpr l -> isStaticallyNonNumeric(l.returnExpr());
            case IfExpr ifExpr -> isStaticallyNonNumeric(ifExpr.thenExpr()) && isStaticallyNonNumeric(ifExpr.elseExpr());
            default -> false;
        };
    }

    private static boolean isNonNumericFunction(FunctionCallExpr fn) {
        String uri = XPathFunctionBytecodeCompiler.effectiveUri(fn);
        if (FunctionRegistry.FN_URI.equals(uri)) {
            return NON_NUMERIC_FN_FUNCTIONS.contains(fn.localName());
        }
        if (FunctionRegistry.XS_URI.equals(uri)) {
            return "boolean".equals(fn.localName()) || "string".equals(fn.localName());
        }
        if (FunctionRegistry.MAP_URI.equals(uri)) {
            return NON_NUMERIC_MAP_FUNCTIONS.contains(fn.localName());
        }
        if (FunctionRegistry.ARRAY_URI.equals(uri)) {
            return NON_NUMERIC_ARRAY_FUNCTIONS.contains(fn.localName());
        }
        return false;
    }

    static boolean containsLocalSlotVarRef(XPathNode node) {
        return containsLocalSlotVarRef(node, Set.of());
    }

    private static boolean containsLocalSlotVarRef(XPathNode node, Set<Integer> boundSlots) {
        if (node == null) {
            return false;
        }
        return switch (node) {
            case LiteralExpr _, ContextItemExpr _, EmptySequenceExpr _, WildcardExpr _,
                 NamedFunctionRefExpr _, ArgumentPlaceholder _ -> false;
            case VariableRefExpr vr -> vr.slotIndex() >= 0 && !boundSlots.contains(vr.slotIndex());
            case BinaryExpr b -> containsLocalSlotVarRef(b.left(), boundSlots)
                    || containsLocalSlotVarRef(b.right(), boundSlots);
            case UnaryExpr u -> containsLocalSlotVarRef(u.operand(), boundSlots);
            case IfExpr i -> containsLocalSlotVarRef(i.condition(), boundSlots)
                    || containsLocalSlotVarRef(i.thenExpr(), boundSlots)
                    || containsLocalSlotVarRef(i.elseExpr(), boundSlots);
            case FunctionCallExpr fn -> anyContainsLocalSlot(fn.arguments(), boundSlots);
            case ArrowExpr a -> (a.target() != null && containsLocalSlotVarRef(a.target(), boundSlots))
                    || (a.functionCall() != null && anyContainsLocalSlot(a.functionCall().arguments(), boundSlots));
            case DynamicFunctionCallExpr dfc -> containsLocalSlotVarRef(dfc.functionExpr(), boundSlots)
                    || anyContainsLocalSlot(dfc.arguments(), boundSlots);
            case MapConstructorExpr m -> {
                for (MapEntry e : m.entries()) {
                    if (containsLocalSlotVarRef(e.key(), boundSlots)
                            || containsLocalSlotVarRef(e.value(), boundSlots)) {
                        yield true;
                    }
                }
                yield false;
            }
            case ArrayConstructorExpr a -> anyContainsLocalSlot(a.items(), boundSlots);
            case LookupExpr l -> containsLocalSlotVarRef(l.target(), boundSlots)
                    || (!(l.keySpecifier() instanceof WildcardExpr)
                    && containsLocalSlotVarRef(l.keySpecifier(), boundSlots));
            case StepExpr s -> anyContainsLocalSlot(s.predicates(), boundSlots);
            case PathExpr p -> containsLocalSlotVarRef(p.initialExpr(), boundSlots)
                    || anyStepContainsLocalSlot(p.steps(), boundSlots);
            case FilterExpr f -> containsLocalSlotVarRef(f.expr(), boundSlots)
                    || anyContainsLocalSlot(f.predicates(), boundSlots);
            case SequenceConstructorExpr s -> anyContainsLocalSlot(s.items(), boundSlots);
            case CastExpr c -> containsLocalSlotVarRef(c.expr(), boundSlots);
            case CastableExpr c -> containsLocalSlotVarRef(c.expr(), boundSlots);
            case TreatExpr t -> containsLocalSlotVarRef(t.expr(), boundSlots);
            case InstanceOfExpr i -> containsLocalSlotVarRef(i.expr(), boundSlots);
            case SimpleMapExpr m -> containsLocalSlotVarRef(m.left(), boundSlots)
                    || containsLocalSlotVarRef(m.right(), boundSlots);
            case LetExpr l -> {
                Set<Integer> nextBound = new HashSet<>(boundSlots);
                for (LetExpr.LetBinding b : l.bindings()) {
                    if (containsLocalSlotVarRef(b.assignExpr(), nextBound)) {
                        yield true;
                    }
                    if (b.slotIndex() >= 0) {
                        nextBound.add(b.slotIndex());
                    }
                }
                yield containsLocalSlotVarRef(l.returnExpr(), nextBound);
            }
            case ForExpr f -> {
                Set<Integer> nextBound = new HashSet<>(boundSlots);
                for (ForExpr.ForBinding b : f.bindings()) {
                    if (containsLocalSlotVarRef(b.inExpr(), nextBound)) {
                        yield true;
                    }
                    if (b.slotIndex() >= 0) {
                        nextBound.add(b.slotIndex());
                    }
                }
                yield containsLocalSlotVarRef(f.returnExpr(), nextBound);
            }
            case QuantifiedExpr q -> {
                Set<Integer> nextBound = new HashSet<>(boundSlots);
                for (QuantifiedExpr.QuantBinding b : q.bindings()) {
                    if (containsLocalSlotVarRef(b.inExpr(), nextBound)) {
                        yield true;
                    }
                    if (b.slotIndex() >= 0) {
                        nextBound.add(b.slotIndex());
                    }
                }
                yield containsLocalSlotVarRef(q.satisfiesExpr(), nextBound);
            }
            default -> true;
        };
    }

    private static boolean anyContainsLocalSlot(List<? extends XPathNode> nodes, Set<Integer> boundSlots) {
        if (nodes == null) {
            return false;
        }
        for (XPathNode n : nodes) {
            if (containsLocalSlotVarRef(n, boundSlots)) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyStepContainsLocalSlot(List<StepExpr> steps, Set<Integer> boundSlots) {
        if (steps == null) {
            return false;
        }
        for (StepExpr s : steps) {
            if (containsLocalSlotVarRef(s, boundSlots)) {
                return true;
            }
        }
        return false;
    }

    static void emitStepPredicates(
            CodeBuilder cob,
            int nodeSlot,
            StepExpr step,
            Label failLabel,
            StylesheetConstantPool constantPool
    ) {
        List<XPathNode> preds = step.predicates();
        for (int i = 0; i < preds.size(); i++) {
            XPathNode pred = preds.get(i);
            if (i == 0 && step.axis() == Axis.CHILD) {
                if (XPathAstAnalysis.isLastCall(pred)) {
                    emitPositionalChildCheck(cob, nodeSlot, step.nodeTest(), -1L, true, failLabel);
                    continue;
                }
                Long constPos = XPathAstAnalysis.extractConstantPosition(pred);
                if (constPos != null) {
                    emitPositionalChildCheck(cob, nodeSlot, step.nodeTest(), constPos.longValue(), false, failLabel);
                    continue;
                }
                if (!isCompilableBooleanPredicate(pred, constantPool != null)) {
                    emitChildPositionalFilterPredicate(cob, nodeSlot, step.nodeTest(), pred, failLabel, constantPool);
                    continue;
                }
            }
            emitBooleanPredicateCheck(cob, nodeSlot, pred, failLabel, constantPool);
        }
    }

    private static void emitPositionalChildCheck(
            CodeBuilder cob,
            int nodeSlot,
            NodeTest test,
            long targetPos,
            boolean isLast,
            Label failLabel
    ) {
        if (!isLast && targetPos <= 0) {
            cob.iconst_0();
            cob.ifeq(failLabel);
            return;
        }
        if (test instanceof NameTest nt) {
            cob.aload(2);
            cob.iload(nodeSlot);
            if (isLast) {
                cob.invokestatic(CD_PATTERN_HELPER, "isLastChildSameName", MTD_STORE_NODE_BOOL);
            } else if (targetPos == 1L) {
                cob.invokestatic(CD_PATTERN_HELPER, "isFirstChildSameName", MTD_STORE_NODE_BOOL);
            } else {
                cob.loadConstant(nt.uri() != null ? nt.uri() : "");
                cob.loadConstant(nt.localName() != null ? nt.localName() : "");
                cob.loadConstant(targetPos);
                cob.invokestatic(CD_PATTERN_HELPER, "isChildPositionMatchingName", MTD_CHILD_POS_NAME);
            }
            cob.ifeq(failLabel);
        } else if (test instanceof WildcardTest wt) {
            int mode = PatternBytecodeCompiler.wildcardMode(wt);
            String matchStr = PatternBytecodeCompiler.wildcardMatchStr(wt);
            cob.aload(2);
            cob.iload(nodeSlot);
            cob.loadConstant(mode);
            if (matchStr != null) {
                cob.loadConstant(matchStr);
            } else {
                cob.aconst_null();
            }
            if (isLast) {
                cob.invokestatic(CD_PATTERN_HELPER, "isLastChildMatchingWildcard", MTD_CHILD_LAST_WILDCARD);
            } else {
                cob.loadConstant(targetPos);
                cob.invokestatic(CD_PATTERN_HELPER, "isChildPositionMatchingWildcard", MTD_CHILD_POS_WILDCARD);
            }
            cob.ifeq(failLabel);
        } else if (test instanceof KindTest kt) {
            cob.aload(2);
            cob.iload(nodeSlot);
            PatternBytecodeCompiler.emitKindTestArgs(cob, kt);
            if (isLast) {
                cob.invokestatic(CD_PATTERN_HELPER, "isLastChildMatchingKind", MTD_CHILD_LAST_KIND);
            } else {
                cob.loadConstant(targetPos);
                cob.invokestatic(CD_PATTERN_HELPER, "isChildPositionMatchingKind", MTD_CHILD_POS_KIND);
            }
            cob.ifeq(failLabel);
        } else {
            cob.iconst_0();
            cob.ifeq(failLabel);
        }
    }

    static void emitBooleanPredicateCheck(
            CodeBuilder cob,
            int nodeSlot,
            XPathNode pred,
            Label failLabel,
            StylesheetConstantPool constantPool
    ) {
        int resSlot = cob.allocateLocal(TypeKind.INT);
        cob.trying(tryCob -> {
            XPathBytecodeCompiler.emitTest(tryCob, pred, constantPool, 1, 2, nodeSlot);
            tryCob.istore(resSlot);
        }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
            catchCob.invokestatic(CD_PATTERN_HELPER, "rethrowIfFatalPatternError", MTD_RETHROW_ERR);
            catchCob.iconst_0();
            catchCob.istore(resSlot);
        }));
        cob.iload(resSlot);
        cob.ifeq(failLabel);
    }

    static void emitPredicatePatternCheck(
            CodeBuilder cob,
            int nodeSlot,
            XPathNode pred,
            long currentPos,
            Label failLabel,
            StylesheetConstantPool constantPool
    ) {
        int resSlot = cob.allocateLocal(TypeKind.INT);
        boolean needsPush = XPathAstAnalysis.needsIterationPush(pred, constantPool != null);
        if (needsPush) {
            cob.aload(1);
            cob.aload(2);
            cob.iload(nodeSlot);
            cob.invokestatic(CD_PATTERN_HELPER, "pushSingletonIteration",
                    MethodTypeDesc.of(ConstantDescs.CD_void, MethodDescriptors.CD_CONTROLLER, CD_NODE_STORE, ConstantDescs.CD_int));
        }
        cob.trying(tryCob -> {
            XPathBytecodeCompiler.emitXPathEvaluation(tryCob, pred, constantPool, 1, 2, nodeSlot);
            if (needsPush) {
                tryCob.aload(1);
                tryCob.invokevirtual(MethodDescriptors.CD_CONTROLLER, "popIteration", ConstantDescs.MTD_void);
            }
            tryCob.loadConstant(currentPos);
            tryCob.invokestatic(CD_PATTERN_HELPER, "matchesPredicateResult", MTD_MATCHES_PRED_RESULT);
            tryCob.istore(resSlot);
        }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
            if (needsPush) {
                catchCob.aload(1);
                catchCob.invokevirtual(MethodDescriptors.CD_CONTROLLER, "popIteration", ConstantDescs.MTD_void);
            }
            catchCob.invokestatic(CD_PATTERN_HELPER, "rethrowIfFatalPatternError", MTD_RETHROW_ERR);
            catchCob.iconst_0();
            catchCob.istore(resSlot);
        }));
        cob.iload(resSlot);
        cob.ifeq(failLabel);
    }

    private static void emitChildPositionalFilterPredicate(
            CodeBuilder cob,
            int nodeSlot,
            NodeTest test,
            XPathNode pred,
            Label failLabel,
            StylesheetConstantPool constantPool
    ) {
        int posSlot = cob.allocateLocal(TypeKind.INT);
        int resSlot = cob.allocateLocal(TypeKind.INT);
        if (test instanceof NameTest nt) {
            cob.aload(1);
            cob.aload(2);
            cob.iload(nodeSlot);
            cob.loadConstant(nt.uri() != null ? nt.uri() : "");
            cob.loadConstant(nt.localName() != null ? nt.localName() : "");
            cob.invokestatic(CD_PATTERN_HELPER, "pushChildStepIterationName", MTD_PUSH_CHILD_ITER_NAME);
            cob.istore(posSlot);
        } else if (test instanceof WildcardTest wt) {
            int mode = PatternBytecodeCompiler.wildcardMode(wt);
            String matchStr = PatternBytecodeCompiler.wildcardMatchStr(wt);
            cob.aload(1);
            cob.aload(2);
            cob.iload(nodeSlot);
            cob.loadConstant(mode);
            if (matchStr != null) {
                cob.loadConstant(matchStr);
            } else {
                cob.aconst_null();
            }
            cob.invokestatic(CD_PATTERN_HELPER, "pushChildStepIterationWildcard", MTD_PUSH_CHILD_ITER_WILDCARD);
            cob.istore(posSlot);
        } else if (test instanceof KindTest kt) {
            cob.aload(1);
            cob.aload(2);
            cob.iload(nodeSlot);
            PatternBytecodeCompiler.emitKindTestArgs(cob, kt);
            cob.invokestatic(CD_PATTERN_HELPER, "pushChildStepIterationKind", MTD_PUSH_CHILD_ITER_KIND);
            cob.istore(posSlot);
        } else {
            cob.iconst_0();
            cob.ifeq(failLabel);
            return;
        }
        cob.trying(tryCob -> {
            XPathBytecodeCompiler.emitXPathEvaluation(tryCob, pred, constantPool, 1, 2, nodeSlot);
            tryCob.aload(1);
            tryCob.invokevirtual(MethodDescriptors.CD_CONTROLLER, "popIteration", ConstantDescs.MTD_void);
            tryCob.iload(posSlot);
            tryCob.i2l();
            tryCob.invokestatic(CD_PATTERN_HELPER, "matchesPredicateResult", MTD_MATCHES_PRED_RESULT);
            tryCob.istore(resSlot);
        }, catches -> catches.catching(CD_THROWABLE, catchCob -> {
            catchCob.aload(1);
            catchCob.invokevirtual(MethodDescriptors.CD_CONTROLLER, "popIteration", ConstantDescs.MTD_void);
            catchCob.invokestatic(CD_PATTERN_HELPER, "rethrowIfFatalPatternError", MTD_RETHROW_ERR);
            catchCob.iconst_0();
            catchCob.istore(resSlot);
        }));
        cob.iload(resSlot);
        cob.ifeq(failLabel);
    }
}
