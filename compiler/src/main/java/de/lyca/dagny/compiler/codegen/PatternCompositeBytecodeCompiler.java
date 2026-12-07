// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.fn.FunctionRegistry;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Set;

/**
 * Bytecode compiler for composite XSLT 3.0 match patterns ({@code |}, {@code intersect},
 * {@code except}, {@code .}, top-level {@link FilterExpr}) and rooted patterns
 * ({@code key()}, {@code id()}, {@code element-with-id()}, {@code doc()}, {@code $var}).
 */
final class PatternCompositeBytecodeCompiler {

    private static final ClassDesc CD_PATTERN_HELPER =
            ClassDesc.of("de.lyca.dagny.runtime.transform.PatternRuntimeHelper");
    private static final ClassDesc CD_NODE_STORE =
            ClassDesc.of("de.lyca.dagny.runtime.nodestore.NodeStore");
    private static final ClassDesc CD_SEQUENCE =
            ClassDesc.of("de.lyca.dagny.runtime.xdm.Sequence");

    private static final MethodTypeDesc MTD_GET_PARENT =
            MethodTypeDesc.of(ConstantDescs.CD_int, ConstantDescs.CD_int);
    private static final MethodTypeDesc MTD_SEQ_IS_EMPTY =
            MethodTypeDesc.of(ConstantDescs.CD_boolean);
    private static final MethodTypeDesc MTD_SEQ_CONTAINS_NODE = MethodTypeDesc.of(
            ConstantDescs.CD_boolean, CD_SEQUENCE, CD_NODE_STORE, ConstantDescs.CD_int);

    private static final Set<String> ROOT_FUNCTIONS = Set.of(
            "key", "id", "element-with-id", "doc", "document", "root"
    );

    private enum AnchorKind {
        SAME_PARENT,
        SAME_NODE,
        ANCHOR_INDEPENDENT,
        VARIABLE
    }

    private PatternCompositeBytecodeCompiler() {}

    static boolean canEmitCompositePatternMatch(XPathNode node, boolean hasConstantPool) {
        if (node == null) {
            return false;
        }
        return switch (node) {
            case ContextItemExpr _ -> true;
            case VariableRefExpr _, FunctionCallExpr _ -> canEmitRootExpr(node, hasConstantPool);
            case FilterExpr filter -> canEmitFilterPattern(filter, hasConstantPool);
            case BinaryExpr bin -> canEmitBinarySetPattern(bin, hasConstantPool);
            default -> false;
        };
    }

    static boolean tryEmitCompositePatternMatch(
            CodeBuilder cob,
            XPathNode node,
            byte dispatchKind,
            boolean inFingerprintBucket,
            Label nextRuleLabel,
            ClassDesc cdNodeStore,
            StylesheetConstantPool constantPool
    ) {
        if (!canEmitCompositePatternMatch(node, constantPool != null)) {
            return false;
        }
        return switch (node) {
            case ContextItemExpr _ -> true;
            case VariableRefExpr _, FunctionCallExpr _ -> {
                PatternBytecodeCompiler.guardStoreAndNode(cob, dispatchKind, nextRuleLabel);
                emitRootNodeMatch(cob, 3, node, false, nextRuleLabel, cdNodeStore, constantPool);
                yield true;
            }
            case FilterExpr filter -> emitFilterPattern(
                    cob, filter, dispatchKind, nextRuleLabel, cdNodeStore, constantPool);
            case BinaryExpr bin -> emitBinarySetPattern(
                    cob, bin, dispatchKind, nextRuleLabel, cdNodeStore, constantPool);
            default -> false;
        };
    }

    static boolean canEmitRootExpr(XPathNode node, boolean hasConstantPool) {
        if (node == null
                || XPathAstAnalysis.containsCurrentCall(node)
                || XPathAstAnalysis.needsIterationPush(node, hasConstantPool)
                || PatternPredicateBytecodeCompiler.containsLocalSlotVarRef(node)) {
            return false;
        }
        return switch (node) {
            case VariableRefExpr vr -> vr.slotIndex() < 0 && hasConstantPool;
            case FunctionCallExpr fn -> isRootFunction(fn)
                    && (hasConstantPool || XPathBytecodeCompiler.canEmitDirect(fn));
            case FilterExpr f -> f.predicates().isEmpty() && canEmitRootExpr(f.expr(), hasConstantPool);
            case BinaryExpr bin -> (bin.op() == BinaryOp.UNION || bin.op() == BinaryOp.INTERSECT || bin.op() == BinaryOp.EXCEPT)
                    && canEmitRootExpr(bin.left(), hasConstantPool)
                    && canEmitRootExpr(bin.right(), hasConstantPool);
            default -> false;
        };
    }

    static void emitRootNodeMatch(
            CodeBuilder cob,
            int curNodeSlot,
            XPathNode rootExpr,
            boolean fromParent,
            Label failLabel,
            ClassDesc cdNodeStore,
            StylesheetConstantPool constantPool
    ) {
        int targetSlot = curNodeSlot;
        if (fromParent) {
            targetSlot = cob.allocateLocal(TypeKind.INT);
            cob.aload(2);
            cob.iload(curNodeSlot);
            cob.invokeinterface(cdNodeStore, "getParent", MTD_GET_PARENT);
            cob.dup();
            cob.istore(targetSlot);
            cob.iflt(failLabel);
        }
        XPathBytecodeCompiler.emitXPathEvaluation(cob, rootExpr, constantPool, 1, 2, targetSlot);
        cob.aload(2);
        cob.iload(targetSlot);
        cob.invokestatic(CD_PATTERN_HELPER, "sequenceContainsNode", MTD_SEQ_CONTAINS_NODE);
        cob.ifeq(failLabel);
    }

    static void emitDescendantRootMatch(
            CodeBuilder cob,
            int curNodeSlot,
            XPathNode rootExpr,
            Label failLabel,
            ClassDesc cdNodeStore,
            StylesheetConstantPool constantPool
    ) {
        int ancSlot = cob.allocateLocal(TypeKind.INT);
        cob.aload(2);
        cob.iload(curNodeSlot);
        cob.invokeinterface(cdNodeStore, "getParent", MTD_GET_PARENT);
        cob.dup();
        cob.istore(ancSlot);
        cob.iflt(failLabel);

        boolean canHoist = !containsContextDependency(rootExpr);
        int seqSlot = -1;
        if (canHoist) {
            seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitXPathEvaluation(cob, rootExpr, constantPool, 1, 2, curNodeSlot);
            cob.dup();
            cob.astore(seqSlot);
            cob.invokeinterface(CD_SEQUENCE, "isEmpty", MTD_SEQ_IS_EMPTY);
            cob.ifne(failLabel);
        }

        Label loopCheck = cob.newLabel();
        Label matched = cob.newLabel();
        cob.labelBinding(loopCheck);
        cob.iload(ancSlot);
        cob.iflt(failLabel);

        if (canHoist) {
            cob.aload(seqSlot);
        } else {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, rootExpr, constantPool, 1, 2, ancSlot);
        }
        cob.aload(2);
        cob.iload(ancSlot);
        cob.invokestatic(CD_PATTERN_HELPER, "sequenceContainsNode", MTD_SEQ_CONTAINS_NODE);
        cob.ifne(matched);

        cob.aload(2);
        cob.iload(ancSlot);
        cob.invokeinterface(cdNodeStore, "getParent", MTD_GET_PARENT);
        cob.istore(ancSlot);
        cob.goto_(loopCheck);
        cob.labelBinding(matched);
    }

    static void emitSiblingRootMatch(
            CodeBuilder cob,
            int curNodeSlot,
            XPathNode rootExpr,
            boolean following,
            Label failLabel,
            ClassDesc cdNodeStore,
            StylesheetConstantPool constantPool
    ) {
        int sibSlot = cob.allocateLocal(TypeKind.INT);
        String sibMethod = following ? "getPrevSibling" : "getNextSibling";
        cob.aload(2);
        cob.iload(curNodeSlot);
        cob.invokeinterface(cdNodeStore, sibMethod, MTD_GET_PARENT);
        cob.istore(sibSlot);

        boolean canHoist = !containsContextDependency(rootExpr);
        int seqSlot = -1;
        if (canHoist) {
            seqSlot = cob.allocateLocal(TypeKind.REFERENCE);
            XPathBytecodeCompiler.emitXPathEvaluation(cob, rootExpr, constantPool, 1, 2, curNodeSlot);
            cob.dup();
            cob.astore(seqSlot);
            cob.invokeinterface(CD_SEQUENCE, "isEmpty", MTD_SEQ_IS_EMPTY);
            cob.ifne(failLabel);
        }

        Label loopCheck = cob.newLabel();
        Label matched = cob.newLabel();
        cob.labelBinding(loopCheck);
        cob.iload(sibSlot);
        cob.iflt(failLabel);

        if (canHoist) {
            cob.aload(seqSlot);
        } else {
            XPathBytecodeCompiler.emitXPathEvaluation(cob, rootExpr, constantPool, 1, 2, sibSlot);
        }
        cob.aload(2);
        cob.iload(sibSlot);
        cob.invokestatic(CD_PATTERN_HELPER, "sequenceContainsNode", MTD_SEQ_CONTAINS_NODE);
        cob.ifne(matched);

        cob.aload(2);
        cob.iload(sibSlot);
        cob.invokeinterface(cdNodeStore, sibMethod, MTD_GET_PARENT);
        cob.istore(sibSlot);
        cob.goto_(loopCheck);
        cob.labelBinding(matched);
    }

    private static boolean isRootFunction(FunctionCallExpr fn) {
        return FunctionRegistry.FN_URI.equals(XPathFunctionBytecodeCompiler.effectiveUri(fn))
                && ROOT_FUNCTIONS.contains(fn.localName());
    }

    private static boolean containsContextDependency(XPathNode node) {
        if (node == null) {
            return false;
        }
        return switch (node) {
            case LiteralExpr _, VariableRefExpr _, EmptySequenceExpr _ -> false;
            case ContextItemExpr _, StepExpr _, WildcardExpr _ -> true;
            case FunctionCallExpr fn -> {
                String name = fn.localName();
                if (fn.arguments().isEmpty() && ("position".equals(name) || "last".equals(name)
                        || "root".equals(name) || "name".equals(name) || "local-name".equals(name)
                        || "namespace-uri".equals(name) || "base-uri".equals(name)
                        || "document-uri".equals(name) || "lang".equals(name) || "string".equals(name)
                        || "number".equals(name) || "has-children".equals(name) || "nilled".equals(name))) {
                    yield true;
                }
                yield anyContextDep(fn.arguments());
            }
            case BinaryExpr b -> containsContextDependency(b.left()) || containsContextDependency(b.right());
            case UnaryExpr u -> containsContextDependency(u.operand());
            case FilterExpr f -> containsContextDependency(f.expr()) || anyContextDep(f.predicates());
            case SequenceConstructorExpr s -> anyContextDep(s.items());
            case IfExpr i -> containsContextDependency(i.condition())
                    || containsContextDependency(i.thenExpr())
                    || containsContextDependency(i.elseExpr());
            case CastExpr c -> containsContextDependency(c.expr());
            case CastableExpr c -> containsContextDependency(c.expr());
            case TreatExpr t -> containsContextDependency(t.expr());
            case InstanceOfExpr i -> containsContextDependency(i.expr());
            default -> true;
        };
    }

    private static boolean anyContextDep(List<? extends XPathNode> nodes) {
        if (nodes == null) {
            return false;
        }
        for (XPathNode n : nodes) {
            if (containsContextDependency(n)) {
                return true;
            }
        }
        return false;
    }

    private static boolean canEmitBinarySetPattern(BinaryExpr bin, boolean hasConstantPool) {
        if (!PatternBytecodeCompiler.canEmitDirectPatternMatch(bin.left(), hasConstantPool)
                || !PatternBytecodeCompiler.canEmitDirectPatternMatch(bin.right(), hasConstantPool)) {
            return false;
        }
        return switch (bin.op()) {
            case UNION -> true;
            case INTERSECT -> hasCompatibleIntersectAnchors(classifyAnchor(bin.left()), classifyAnchor(bin.right()));
            case EXCEPT -> hasCompatibleExceptAnchors(classifyAnchor(bin.left()), classifyAnchor(bin.right()));
            default -> false;
        };
    }

    private static boolean hasCompatibleIntersectAnchors(AnchorKind l, AnchorKind r) {
        if (l == AnchorKind.VARIABLE || r == AnchorKind.VARIABLE) {
            return false;
        }
        return l == r || l == AnchorKind.ANCHOR_INDEPENDENT || r == AnchorKind.ANCHOR_INDEPENDENT;
    }

    private static boolean hasCompatibleExceptAnchors(AnchorKind l, AnchorKind r) {
        if (l == AnchorKind.VARIABLE || r == AnchorKind.VARIABLE) {
            return false;
        }
        return l == r || r == AnchorKind.ANCHOR_INDEPENDENT;
    }

    private static AnchorKind classifyAnchor(XPathNode node) {
        if (node == null) {
            return AnchorKind.VARIABLE;
        }
        return switch (node) {
            case ContextItemExpr _ -> AnchorKind.SAME_NODE;
            case WildcardExpr _ -> AnchorKind.SAME_PARENT;
            case VariableRefExpr _ -> AnchorKind.ANCHOR_INDEPENDENT;
            case FunctionCallExpr fn -> isRootFunction(fn) ? AnchorKind.ANCHOR_INDEPENDENT : AnchorKind.VARIABLE;
            case FilterExpr f -> classifyAnchor(f.expr());
            case StepExpr s -> classifyStepAnchor(s);
            case PathExpr p -> {
                if (p.initialExpr() != null) {
                    yield !p.isAbsolute() && classifyAnchor(p.initialExpr()) == AnchorKind.ANCHOR_INDEPENDENT
                            ? AnchorKind.ANCHOR_INDEPENDENT
                            : AnchorKind.VARIABLE;
                }
                if (p.isAbsolute()) {
                    yield AnchorKind.ANCHOR_INDEPENDENT;
                }
                yield p.steps().size() == 1 ? classifyStepAnchor(p.steps().get(0)) : AnchorKind.VARIABLE;
            }
            case BinaryExpr bin -> switch (bin.op()) {
                case UNION -> {
                    AnchorKind l = classifyAnchor(bin.left());
                    AnchorKind r = classifyAnchor(bin.right());
                    if (l == AnchorKind.VARIABLE || r == AnchorKind.VARIABLE) yield AnchorKind.VARIABLE;
                    if (l == r) yield l;
                    if (l == AnchorKind.ANCHOR_INDEPENDENT) yield r;
                    if (r == AnchorKind.ANCHOR_INDEPENDENT) yield l;
                    yield AnchorKind.VARIABLE;
                }
                case INTERSECT -> {
                    AnchorKind l = classifyAnchor(bin.left());
                    AnchorKind r = classifyAnchor(bin.right());
                    if (!hasCompatibleIntersectAnchors(l, r)) yield AnchorKind.VARIABLE;
                    yield l == AnchorKind.ANCHOR_INDEPENDENT ? r : l;
                }
                case EXCEPT -> {
                    AnchorKind l = classifyAnchor(bin.left());
                    AnchorKind r = classifyAnchor(bin.right());
                    yield hasCompatibleExceptAnchors(l, r) ? l : AnchorKind.VARIABLE;
                }
                default -> AnchorKind.VARIABLE;
            };
            default -> AnchorKind.VARIABLE;
        };
    }

    private static AnchorKind classifyStepAnchor(StepExpr s) {
        return switch (s.axis()) {
            case SELF -> AnchorKind.SAME_NODE;
            case CHILD, ATTRIBUTE, NAMESPACE -> AnchorKind.SAME_PARENT;
            default -> AnchorKind.VARIABLE;
        };
    }

    private static boolean isContextItemAnchored(XPathNode expr) {
        while (expr instanceof FilterExpr f) {
            expr = f.expr();
        }
        return expr instanceof ContextItemExpr;
    }

    private static boolean canEmitFilterPattern(FilterExpr filter, boolean hasConstantPool) {
        if (filter.expr() == null
                || !PatternBytecodeCompiler.canEmitDirectPatternMatch(filter.expr(), hasConstantPool)) {
            return false;
        }
        boolean contextAnchored = isContextItemAnchored(filter.expr());
        for (XPathNode pred : filter.predicates()) {
            boolean ok = contextAnchored
                    ? PatternPredicateBytecodeCompiler.isCompilableFilterPredicate(pred, hasConstantPool)
                    : PatternPredicateBytecodeCompiler.isCompilableBooleanPredicate(pred, hasConstantPool);
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private static boolean emitFilterPattern(
            CodeBuilder cob,
            FilterExpr filter,
            byte dispatchKind,
            Label nextRuleLabel,
            ClassDesc cdNodeStore,
            StylesheetConstantPool constantPool
    ) {
        PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                cob, filter.expr(), dispatchKind, false, nextRuleLabel, cdNodeStore, constantPool);
        boolean contextAnchored = isContextItemAnchored(filter.expr());
        for (XPathNode pred : filter.predicates()) {
            if (contextAnchored) {
                PatternPredicateBytecodeCompiler.emitPredicatePatternCheck(cob, 3, pred, 1L, nextRuleLabel, constantPool);
            } else {
                PatternPredicateBytecodeCompiler.emitBooleanPredicateCheck(cob, 3, pred, nextRuleLabel, constantPool);
            }
        }
        return true;
    }

    private static boolean emitBinarySetPattern(
            CodeBuilder cob,
            BinaryExpr bin,
            byte dispatchKind,
            Label nextRuleLabel,
            ClassDesc cdNodeStore,
            StylesheetConstantPool constantPool
    ) {
        switch (bin.op()) {
            case UNION -> {
                Label tryRight = cob.newLabel();
                Label matched = cob.newLabel();
                PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                        cob, bin.left(), dispatchKind, false, tryRight, cdNodeStore, constantPool);
                cob.goto_(matched);
                cob.labelBinding(tryRight);
                PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                        cob, bin.right(), dispatchKind, false, nextRuleLabel, cdNodeStore, constantPool);
                cob.labelBinding(matched);
                return true;
            }
            case INTERSECT -> {
                PatternBytecodeCompiler.guardStoreAndNode(cob, dispatchKind, nextRuleLabel);
                PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                        cob, bin.left(), dispatchKind, false, nextRuleLabel, cdNodeStore, constantPool);
                PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                        cob, bin.right(), dispatchKind, false, nextRuleLabel, cdNodeStore, constantPool);
                return true;
            }
            case EXCEPT -> {
                PatternBytecodeCompiler.guardStoreAndNode(cob, dispatchKind, nextRuleLabel);
                PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                        cob, bin.left(), dispatchKind, false, nextRuleLabel, cdNodeStore, constantPool);
                Label rightFailed = cob.newLabel();
                PatternBytecodeCompiler.tryEmitDirectPatternMatch(
                        cob, bin.right(), dispatchKind, false, rightFailed, cdNodeStore, constantPool);
                cob.goto_(nextRuleLabel);
                cob.labelBinding(rightFailed);
                return true;
            }
            default -> {
                return false;
            }
        }
    }
}
