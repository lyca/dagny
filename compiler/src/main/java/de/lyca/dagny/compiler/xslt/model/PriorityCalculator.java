// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.nodestore.NodeKind;

/**
 * Calculates W3C XSLT 3.0 default template priorities (§ 6.4).
 */
public final class PriorityCalculator {

    /** Priority for predicate patterns `. [P]` per W3C XSLT 3.0 § 6.4. */
    public static final double PREDICATE_PATTERN_PRIORITY = 1.0;

    /** Priority for complex patterns (multi-step paths, step predicates, filters, `/path`, functions). */
    public static final double COMPLEX_PATTERN_PRIORITY = 0.5;

    /** Priority for schema node tests or named `element(N, T)` / `attribute(N, T)` tests with a type annotation. */
    public static final double SCHEMA_OR_TYPED_NAME_PRIORITY = 0.25;

    /** Priority for single-step named node tests (`foo`, `@bar`, `element(foo)`, `processing-instruction(name)`). */
    public static final double NAMED_NODE_PRIORITY = 0.0;

    /** Priority for namespace/local-name wildcards (`ns:*`, `*:local`, `Q{uri}*`) and `element(*, T)`. */
    public static final double NAMESPACE_OR_TYPED_WILDCARD_PRIORITY = -0.25;

    /** Priority for generic kind tests and unqualified wildcards (`/`, `*`, `@*`, `node()`, `text()`, `comment()`, etc.). */
    public static final double GENERIC_KIND_OR_WILDCARD_PRIORITY = -0.5;

    /** Priority for bare context-item pattern `.` (matches any item, lower than `node()` at -0.5). */
    public static final double CONTEXT_ITEM_PATTERN_PRIORITY = -1.0;

    private PriorityCalculator() {}

    public static double calculateDefaultPriority(XPathNode patternAst) {
        return switch (patternAst) {
            case null -> COMPLEX_PATTERN_PRIORITY;
            case ContextItemExpr _ -> CONTEXT_ITEM_PATTERN_PRIORITY;
            case FilterExpr(var expr, var preds, _, _) -> {
                if (preds.isEmpty()) {
                    yield calculateDefaultPriority(expr);
                }
                if (isContextItemExpr(expr)) {
                    yield PREDICATE_PATTERN_PRIORITY;
                }
                yield COMPLEX_PATTERN_PRIORITY;
            }
            case BinaryExpr(var op, var left, var right, _, _, _) -> {
                if (op == BinaryOp.INTERSECT || op == BinaryOp.EXCEPT) {
                    yield calculateDefaultPriority(left);
                }
                if (op == BinaryOp.UNION) {
                    yield Math.max(calculateDefaultPriority(left), calculateDefaultPriority(right));
                }
                yield COMPLEX_PATTERN_PRIORITY;
            }
            case PathExpr(var isAbs, var init, var steps, _, _) -> {
                // Document root pattern: "/"
                if (isAbs && steps.isEmpty() && init == null) {
                    yield GENERIC_KIND_OR_WILDCARD_PRIORITY;
                }

                // A path with leading slash like "/book" or an initial expression like "$var/book" counts as multiple steps
                if (isAbs || init != null) {
                    if (!isAbs && steps.isEmpty()) {
                        yield calculateDefaultPriority(init);
                    }
                    yield COMPLEX_PATTERN_PRIORITY;
                }

                if (steps.size() == 1) {
                    yield calculateStepPriority(steps.get(0));
                }
                yield COMPLEX_PATTERN_PRIORITY;
            }
            case WildcardExpr _ -> GENERIC_KIND_OR_WILDCARD_PRIORITY;
            case StepExpr step -> calculateStepPriority(step);
            default -> COMPLEX_PATTERN_PRIORITY;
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
            return COMPLEX_PATTERN_PRIORITY;
        }

        return switch (step.nodeTest()) {
            case NameTest _ -> NAMED_NODE_PRIORITY;
            case WildcardTest(var prefix, var localName, var uri) -> {
                if ((prefix != null && !prefix.equals("*") && !prefix.isEmpty())
                        || localName != null || uri != null) {
                    yield NAMESPACE_OR_TYPED_WILDCARD_PRIORITY; // prefix:*, *:local, Q{uri}*
                }
                yield GENERIC_KIND_OR_WILDCARD_PRIORITY; // * or @*
            }
            case KindTest kt -> calculateKindTestPriority(kt);
        };
    }

    private static double calculateKindTestPriority(KindTest kt) {
        return switch (kt) {
            case KindTest(var kind, _, _, var elementTest, _) when kind == NodeKind.DOCUMENT && elementTest != null ->
                calculateKindTestPriority(elementTest);
            case KindTest(_, _, _, _, var isSchema) when isSchema ->
                SCHEMA_OR_TYPED_NAME_PRIORITY;
            case KindTest(_, var name, var typeName, _, _) when name != null && !name.equals("*") && !name.isEmpty() ->
                typeName != null ? SCHEMA_OR_TYPED_NAME_PRIORITY : NAMED_NODE_PRIORITY;
            case KindTest(_, _, var typeName, _, _) when typeName != null ->
                NAMESPACE_OR_TYPED_WILDCARD_PRIORITY;
            case KindTest _ ->
                GENERIC_KIND_OR_WILDCARD_PRIORITY;
        };
    }
}
