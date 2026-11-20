package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Label;
import java.lang.constant.ClassDesc;

/**
 * Bytecode compiler for composite XSLT 3.0 match patterns ({@code |}, {@code intersect},
 * {@code except}, {@code .}, top-level {@link FilterExpr}) and rooted patterns.
 */
final class PatternCompositeBytecodeCompiler {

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
            case FilterExpr filter -> emitFilterPattern(
                    cob, filter, dispatchKind, nextRuleLabel, cdNodeStore, constantPool);
            case BinaryExpr bin -> emitBinarySetPattern(
                    cob, bin, dispatchKind, nextRuleLabel, cdNodeStore, constantPool);
            default -> false;
        };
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
            case FilterExpr f -> classifyAnchor(f.expr());
            case StepExpr s -> classifyStepAnchor(s);
            case PathExpr p -> {
                if (p.initialExpr() != null) {
                    yield classifyAnchor(p.initialExpr()) == AnchorKind.ANCHOR_INDEPENDENT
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

    private static boolean canEmitFilterPattern(FilterExpr filter, boolean hasConstantPool) {
        if (filter.expr() == null
                || !PatternBytecodeCompiler.canEmitDirectPatternMatch(filter.expr(), hasConstantPool)) {
            return false;
        }
        for (XPathNode pred : filter.predicates()) {
            if (!PatternPredicateBytecodeCompiler.isCompilableBooleanPredicate(pred, hasConstantPool)) {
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
        for (XPathNode pred : filter.predicates()) {
            PatternPredicateBytecodeCompiler.emitBooleanPredicateCheck(cob, 3, pred, nextRuleLabel, constantPool);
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
