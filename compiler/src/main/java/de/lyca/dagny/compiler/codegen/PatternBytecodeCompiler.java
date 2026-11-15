package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.NodeTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.nodestore.NodeKind;

/**
 * Compile-time analyzer and bytecode compiler for XSLT template match patterns.
 */
final class PatternBytecodeCompiler {

    private PatternBytecodeCompiler() {}

    static boolean isGuaranteedMatch(XPathNode patternAst, byte expectedKind, boolean inFingerprintBucket) {
        return (inFingerprintBucket && isGuaranteedByFingerprintBucket(patternAst, expectedKind))
                || isGuaranteedByNodeKind(patternAst, expectedKind);
    }

    static boolean isGuaranteedByFingerprintBucket(XPathNode patternAst, byte expectedKind) {
        if (expectedKind != NodeKind.ELEMENT && expectedKind != NodeKind.ATTRIBUTE) {
            return false;
        }
        StepExpr step = extractSingleRelativeStep(patternAst);
        if (step == null || !step.predicates().isEmpty()) {
            return false;
        }
        boolean axisMatches = expectedKind == NodeKind.ELEMENT
                ? (step.axis() == Axis.CHILD || step.axis() == Axis.SELF)
                : step.axis() == Axis.ATTRIBUTE;
        if (!axisMatches) {
            return false;
        }
        NodeTest test = step.nodeTest();
        if (test instanceof NameTest) {
            return true;
        }
        if (test instanceof KindTest kt) {
            return kt.kind() == expectedKind
                    && kt.elementTest() == null
                    && kt.typeName() == null
                    && !kt.isSchema()
                    && kt.name() != null
                    && !kt.name().isEmpty()
                    && !kt.name().equals("*")
                    && !kt.name().contains(":");
        }
        return false;
    }

    static boolean isGuaranteedByNodeKind(XPathNode patternAst, byte expectedKind) {
        XPathNode unwrapped = unwrapEmptyFilters(patternAst);
        if (unwrapped == null) {
            return false;
        }
        if (unwrapped instanceof WildcardExpr) {
            return expectedKind == NodeKind.ELEMENT;
        }
        if (unwrapped instanceof PathExpr path && path.isAbsolute() && path.steps().isEmpty() && path.initialExpr() == null) {
            return expectedKind == NodeKind.DOCUMENT;
        }
        StepExpr step = extractSingleRelativeStep(unwrapped);
        if (step == null || !step.predicates().isEmpty()) {
            return false;
        }
        Axis axis = step.axis();
        NodeTest test = step.nodeTest();
        if (test instanceof WildcardTest wt) {
            return wt.prefix() == null
                    && wt.localName() == null
                    && wt.uri() == null
                    && ((expectedKind == NodeKind.ELEMENT && (axis == Axis.CHILD || axis == Axis.SELF))
                            || (expectedKind == NodeKind.ATTRIBUTE && axis == Axis.ATTRIBUTE));
        }
        if (!(test instanceof KindTest kt)) {
            return false;
        }
        if (kt.elementTest() != null || kt.typeName() != null || kt.isSchema()) {
            return false;
        }
        boolean hasNameFilter = kt.name() != null && !kt.name().isEmpty() && !kt.name().equals("*");
        if (hasNameFilter) {
            return false;
        }
        return switch (expectedKind) {
            case NodeKind.DOCUMENT -> axis == Axis.SELF
                    && (kt.kind() == NodeKind.DOCUMENT || kt.kind() == NodeKind.ANY)
                    && kt.name() == null;
            case NodeKind.ELEMENT -> (axis == Axis.CHILD || axis == Axis.SELF)
                    && (kt.kind() == NodeKind.ELEMENT || (kt.kind() == NodeKind.ANY && kt.name() == null));
            case NodeKind.ATTRIBUTE -> axis == Axis.ATTRIBUTE
                    && (kt.kind() == NodeKind.ATTRIBUTE || (kt.kind() == NodeKind.ANY && kt.name() == null));
            case NodeKind.TEXT -> (axis == Axis.CHILD || axis == Axis.SELF)
                    && (kt.kind() == NodeKind.TEXT || kt.kind() == NodeKind.ANY)
                    && kt.name() == null;
            case NodeKind.COMMENT -> (axis == Axis.CHILD || axis == Axis.SELF)
                    && (kt.kind() == NodeKind.COMMENT || kt.kind() == NodeKind.ANY)
                    && kt.name() == null;
            case NodeKind.PROCESSING_INSTRUCTION -> (axis == Axis.CHILD || axis == Axis.SELF)
                    && (kt.kind() == NodeKind.PROCESSING_INSTRUCTION || kt.kind() == NodeKind.ANY)
                    && kt.name() == null;
            case NodeKind.NAMESPACE -> (axis == Axis.NAMESPACE || axis == Axis.SELF)
                    && (kt.kind() == NodeKind.NAMESPACE || kt.kind() == NodeKind.ANY)
                    && kt.name() == null;
            default -> false;
        };
    }

    private static XPathNode unwrapEmptyFilters(XPathNode node) {
        while (node instanceof FilterExpr filter) {
            if (!filter.predicates().isEmpty()) {
                return node;
            }
            node = filter.expr();
        }
        return node;
    }

    private static StepExpr extractSingleRelativeStep(XPathNode node) {
        XPathNode unwrapped = unwrapEmptyFilters(node);
        if (unwrapped instanceof StepExpr step) {
            return step;
        }
        if (unwrapped instanceof PathExpr path && !path.isAbsolute() && path.initialExpr() == null && path.steps().size() == 1) {
            return path.steps().get(0);
        }
        return null;
    }
}
