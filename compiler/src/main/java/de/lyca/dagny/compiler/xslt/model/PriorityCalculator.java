package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.nodestore.NodeKind;

/**
 * Calculates W3C XSLT 3.0 default template priorities (§ 6.4).
 */
public final class PriorityCalculator {

    private PriorityCalculator() {}

    public static double calculateDefaultPriority(XPathNode patternAst) {
        return switch (patternAst) {
            case null -> 0.5;
            case ContextItemExpr _ -> -1.0;
            case FilterExpr(var expr, var preds, _, _) -> {
                if (preds.isEmpty()) {
                    yield calculateDefaultPriority(expr);
                }
                if (isContextItemExpr(expr)) {
                    yield 1.0;
                }
                yield 0.5;
            }
            case BinaryExpr(var op, var left, var right, _, _) -> {
                if (op == BinaryOp.INTERSECT || op == BinaryOp.EXCEPT) {
                    yield calculateDefaultPriority(left);
                }
                if (op == BinaryOp.UNION) {
                    yield Math.max(calculateDefaultPriority(left), calculateDefaultPriority(right));
                }
                yield 0.5;
            }
            case PathExpr(var isAbs, var init, var steps, _, _) -> {
                // Document root pattern: "/"
                if (isAbs && steps.isEmpty() && init == null) {
                    yield -0.5;
                }

                // A path with leading slash like "/book" or an initial expression like "$var/book" counts as multiple steps
                if (isAbs || init != null) {
                    if (!isAbs && steps.isEmpty()) {
                        yield calculateDefaultPriority(init);
                    }
                    yield 0.5;
                }

                if (steps.size() == 1) {
                    yield calculateStepPriority(steps.get(0));
                }
                yield 0.5;
            }
            case WildcardExpr _ -> -0.5;
            case StepExpr step -> calculateStepPriority(step);
            default -> 0.5;
        };
    }

    private static boolean isContextItemExpr(XPathNode node) {
        return switch (node) {
            case ContextItemExpr _ -> true;
            case FilterExpr(var expr, _, _, _) -> isContextItemExpr(expr);
            case null, default -> false;
        };
    }

    private static double calculateStepPriority(StepExpr step) {
        if (!step.predicates().isEmpty()) {
            return 0.5;
        }

        return switch (step.nodeTest()) {
            case NameTest _ -> 0.0;
            case WildcardTest(var prefix, var localName, var uri) -> {
                if ((prefix != null && !prefix.equals("*") && !prefix.isEmpty())
                        || localName != null || uri != null) {
                    yield -0.25; // prefix:*, *:local, Q{uri}*
                }
                yield -0.5; // * or @*
            }
            case KindTest kt -> calculateKindTestPriority(kt);
        };
    }

    private static double calculateKindTestPriority(KindTest kt) {
        return switch (kt) {
            case KindTest(var kind, _, _, var elementTest, _) when kind == NodeKind.DOCUMENT && elementTest != null ->
                calculateKindTestPriority(elementTest);
            case KindTest(_, _, _, _, var isSchema) when isSchema ->
                0.25;
            case KindTest(_, var name, var typeName, _, _) when name != null && !name.equals("*") && !name.isEmpty() ->
                typeName != null ? 0.25 : 0.0;
            case KindTest(_, _, var typeName, _, _) when typeName != null ->
                -0.25;
            case KindTest _ ->
                -0.5;
        };
    }
}
