package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.nodestore.NodeKind;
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
    private static final MethodTypeDesc MTD_CHILD_POS_NAME = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_CHILD_LAST_NAME = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_String, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_CHILD_POS_WILDCARD = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_int, ConstantDescs.CD_String, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_CHILD_LAST_WILDCARD = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_int, ConstantDescs.CD_String);
    private static final MethodTypeDesc MTD_CHILD_POS_KIND = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_byte, ConstantDescs.CD_String, ConstantDescs.CD_long);
    private static final MethodTypeDesc MTD_CHILD_LAST_KIND = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_NODE_STORE, ConstantDescs.CD_int,
            ConstantDescs.CD_byte, ConstantDescs.CD_String);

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

    private PatternPredicateBytecodeCompiler() {}

    static boolean isSupportedStepPredicates(StepExpr step, boolean hasConstantPool) {
        List<XPathNode> preds = step.predicates();
        if (preds.isEmpty()) {
            return true;
        }
        for (int i = 0; i < preds.size(); i++) {
            XPathNode pred = preds.get(i);
            if (i == 0 && step.axis() == Axis.CHILD
                    && (XPathAstAnalysis.isLastCall(pred) || XPathAstAnalysis.extractConstantPosition(pred) != null)) {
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
                && !XPathAstAnalysis.containsCurrentCall(pred)
                && !XPathAstAnalysis.needsIterationPush(pred, hasConstantPool)
                && !containsLocalSlotVarRef(pred)
                && (hasConstantPool || XPathBytecodeCompiler.canEmitDirect(pred))
                && isStaticallyNonNumeric(pred);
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
            case IfExpr ifExpr -> isStaticallyNonNumeric(ifExpr.thenExpr()) && isStaticallyNonNumeric(ifExpr.elseExpr());
            default -> false;
        };
    }

    private static boolean isNonNumericFunction(FunctionCallExpr fn) {
        String ns = fn.namespaceUri();
        if (ns == null || ns.isEmpty() || "http://www.w3.org/2005/xpath-functions".equals(ns)) {
            return NON_NUMERIC_FN_FUNCTIONS.contains(fn.localName());
        }
        if ("http://www.w3.org/2001/XMLSchema".equals(ns)) {
            return "boolean".equals(fn.localName()) || "string".equals(fn.localName());
        }
        return false;
    }

    private static boolean containsLocalSlotVarRef(XPathNode node) {
        if (node == null) {
            return false;
        }
        return switch (node) {
            case LiteralExpr _, ContextItemExpr _, EmptySequenceExpr _, WildcardExpr _ -> false;
            case VariableRefExpr vr -> vr.slotIndex() >= 0;
            case BinaryExpr b -> containsLocalSlotVarRef(b.left()) || containsLocalSlotVarRef(b.right());
            case UnaryExpr u -> containsLocalSlotVarRef(u.operand());
            case IfExpr i -> containsLocalSlotVarRef(i.condition())
                    || containsLocalSlotVarRef(i.thenExpr())
                    || containsLocalSlotVarRef(i.elseExpr());
            case FunctionCallExpr fn -> anyContainsLocalSlot(fn.arguments());
            case StepExpr s -> anyContainsLocalSlot(s.predicates());
            case PathExpr p -> containsLocalSlotVarRef(p.initialExpr()) || anyStepContainsLocalSlot(p.steps());
            case FilterExpr f -> containsLocalSlotVarRef(f.expr()) || anyContainsLocalSlot(f.predicates());
            case SequenceConstructorExpr s -> anyContainsLocalSlot(s.items());
            case CastExpr c -> containsLocalSlotVarRef(c.expr());
            case CastableExpr c -> containsLocalSlotVarRef(c.expr());
            case TreatExpr t -> containsLocalSlotVarRef(t.expr());
            case InstanceOfExpr i -> containsLocalSlotVarRef(i.expr());
            case SimpleMapExpr m -> containsLocalSlotVarRef(m.left()) || containsLocalSlotVarRef(m.right());
            default -> true;
        };
    }

    private static boolean anyContainsLocalSlot(List<? extends XPathNode> nodes) {
        if (nodes == null) {
            return false;
        }
        for (XPathNode n : nodes) {
            if (containsLocalSlotVarRef(n)) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyStepContainsLocalSlot(List<StepExpr> steps) {
        if (steps == null) {
            return false;
        }
        for (StepExpr s : steps) {
            if (containsLocalSlotVarRef(s)) {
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
            cob.loadConstant(nt.uri() != null ? nt.uri() : "");
            cob.loadConstant(nt.localName() != null ? nt.localName() : "");
            if (isLast) {
                cob.invokestatic(CD_PATTERN_HELPER, "isLastChildMatchingName", MTD_CHILD_LAST_NAME);
            } else {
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
            String cleanName = PatternBytecodeCompiler.cleanKindTestName(kt);
            cob.aload(2);
            cob.iload(nodeSlot);
            cob.loadConstant((int) kt.kind());
            if (cleanName != null) {
                cob.loadConstant(cleanName);
            } else {
                cob.aconst_null();
            }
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

    private static void emitBooleanPredicateCheck(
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
}
