package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.nodestore.NodeKind;

/**
 * Calculates W3C XSLT 3.0 default template priorities (§ 6.4).
 */
public final class PriorityCalculator {

    private PriorityCalculator() {}

    public static double calculateDefaultPriority(XPathNode patternAst) {
        if (patternAst == null) {
            return 0.5;
        }
        if (patternAst instanceof VariableRefExpr) {
            return 0.5;
        }
        if (patternAst instanceof ContextItemExpr) {
            return -1.0;
        }
        if (patternAst instanceof FilterExpr filter) {
            if (filter.predicates().isEmpty()) {
                return calculateDefaultPriority(filter.expr());
            }
            if (isContextItemExpr(filter.expr())) {
                return 1.0;
            }
            return 0.5;
        }
        if (patternAst instanceof BinaryExpr bin) {
            if (bin.op() == BinaryOp.INTERSECT || bin.op() == BinaryOp.EXCEPT) {
                return calculateDefaultPriority(bin.left());
            }
            if (bin.op() == BinaryOp.UNION) {
                return Math.max(calculateDefaultPriority(bin.left()), calculateDefaultPriority(bin.right()));
            }
        }
        if (patternAst instanceof PathExpr path) {
            // Document root pattern: "/"
            if (path.isAbsolute() && path.steps().isEmpty() && path.initialExpr() == null) {
                return -0.5;
            }

            // A path with leading slash like "/book" or an initial expression like "$var/book" counts as multiple steps
            if (path.isAbsolute() || path.initialExpr() != null) {
                if (!path.isAbsolute() && path.steps().isEmpty()) {
                    return calculateDefaultPriority(path.initialExpr());
                }
                return 0.5;
            }

            if (path.steps().size() == 1) {
                return calculateStepPriority(path.steps().get(0));
            }
            return 0.5;
        }

        if (patternAst instanceof WildcardExpr) {
            return -0.5;
        }

        if (patternAst instanceof StepExpr step) {
            return calculateStepPriority(step);
        }

        return 0.5;
    }

    private static boolean isContextItemExpr(XPathNode node) {
        if (node instanceof ContextItemExpr) {
            return true;
        }
        if (node instanceof FilterExpr filter) {
            return isContextItemExpr(filter.expr());
        }
        return false;
    }

    private static double calculateStepPriority(StepExpr step) {
        if (!step.predicates().isEmpty()) {
            return 0.5;
        }

        NodeTest test = step.nodeTest();
        if (test instanceof NameTest) {
            return 0.0;
        }
        if (test instanceof WildcardTest wt) {
            if ((wt.prefix() != null && !wt.prefix().equals("*") && !wt.prefix().isEmpty())
                    || wt.localName() != null || wt.uri() != null) {
                return -0.25; // prefix:*, *:local, Q{uri}*
            }
            return -0.5; // * or @*
        }
        if (test instanceof KindTest kt) {
            return calculateKindTestPriority(kt);
        }
        return 0.5;
    }

    private static double calculateKindTestPriority(KindTest kt) {
        if (kt.kind() == NodeKind.DOCUMENT && kt.elementTest() != null) {
            return calculateKindTestPriority(kt.elementTest());
        }
        if (kt.name() != null && !kt.name().equals("*") && !kt.name().isEmpty()) {
            return kt.typeName() != null ? 0.25 : 0.0;
        } else if (kt.typeName() != null) {
            return -0.25;
        }
        return -0.5;
    }
}
