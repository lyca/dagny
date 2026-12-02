// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.runtime.transform.TransientNodeRegistry;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.SingleType;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryOp;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.collation.CollationContext;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformExpressionHelper;
import de.lyca.dagny.runtime.transform.TransformExpressionHelper.ArithmeticOp;
import de.lyca.dagny.runtime.transform.TransformExpressionHelper.CompareOp;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmNode;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.List;
import java.util.Map;

/**
 * Package-private helper evaluator for XPath comparison, arithmetic, set, range,
 * instance, cast, and treat operations extracted from {@link XPathEvaluator}.
 */
final class XPathOperatorEvaluator {

    private XPathOperatorEvaluator() {}

    static DynamicContext groundContextIfStreaming(DynamicContext ctx) {
        Item cItem = ctx.contextItem();
        if (cItem == null && TransientNodeRegistry.isSyntheticId(ctx.contextNode()) && ctx.controller() != null) {
            cItem = ctx.controller().getSyntheticItem(ctx.contextNode());
        }
        if (cItem == null && ctx.controller() != null && ctx.controller().hasStreamContext()) {
            cItem = ctx.controller().currentStreamedNode();
        }
        if (cItem instanceof StreamedNodeItem sni) {
            NodeItem grounded = (sni.nodeKind() == NodeKind.DOCUMENT && sni.streamContext() != null)
                    ? sni.streamContext().getOrMaterializeDocument()
                    : sni.snapshot();
            if (grounded != null) {
                return new DynamicContext(ctx.controller(), grounded, ctx.position(), ctx.size(), ctx.vars());
            }
        }
        return ctx;
    }

    private static boolean hasChildOrDescendantAxis(XPathNode node) {
        if (node == null) return false;
        if (node instanceof StepExpr step) {
            return step.axis() != Axis.ATTRIBUTE && step.axis() != Axis.SELF;
        }
        if (node instanceof PathExpr path) {
            for (StepExpr step : path.steps()) {
                if (step.axis() != Axis.ATTRIBUTE && step.axis() != Axis.SELF) {
                    return true;
                }
            }
            return hasChildOrDescendantAxis(path.initialExpr());
        }
        if (node instanceof BinaryExpr bin) {
            return hasChildOrDescendantAxis(bin.left()) || hasChildOrDescendantAxis(bin.right());
        }
        if (node instanceof FunctionCallExpr fn) {
            for (XPathNode arg : fn.arguments()) {
                if (hasChildOrDescendantAxis(arg)) return true;
            }
        }
        if (node instanceof FilterExpr filter) {
            if (hasChildOrDescendantAxis(filter.expr())) return true;
            for (XPathNode pred : filter.predicates()) {
                if (hasChildOrDescendantAxis(pred)) return true;
            }
        }
        return false;
    }

    static Sequence evalBinary(BinaryExpr bin, DynamicContext ctx) {
        return evalBinary(bin.op(), bin.left(), bin.right(), ctx, bin.inScopeNamespaces());
    }

    static Sequence evalBinary(BinaryOp op, XPathNode leftNode, XPathNode rightNode, DynamicContext ctx) {
        return evalBinary(op, leftNode, rightNode, ctx, null);
    }

    static Sequence evalBinary(BinaryOp op, XPathNode leftNode, XPathNode rightNode, DynamicContext ctx, Map<String, String> inScopeNamespaces) {
        if (op == BinaryOp.UNION || op == BinaryOp.INTERSECT || op == BinaryOp.EXCEPT ||
            op == BinaryOp.PLUS || op == BinaryOp.MINUS || op == BinaryOp.MULTIPLY ||
            op == BinaryOp.DIV || op == BinaryOp.IDIV || op == BinaryOp.MOD) {
            if (hasChildOrDescendantAxis(leftNode) || hasChildOrDescendantAxis(rightNode)) {
                ctx = groundContextIfStreaming(ctx);
            }
        }
        Sequence left = XPathEvaluator.eval(leftNode, ctx);

        return switch (op) {
            case OR -> BooleanValue.of(XdmCoercion.effectiveBooleanValue(left) ||
                                      XdmCoercion.effectiveBooleanValue(XPathEvaluator.eval(rightNode, ctx)));
            case AND -> BooleanValue.of(XdmCoercion.effectiveBooleanValue(left) &&
                                       XdmCoercion.effectiveBooleanValue(XPathEvaluator.eval(rightNode, ctx)));
            case EQ -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.EQ, ctx, false, inScopeNamespaces);
            case EQ_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.EQ, ctx, true, inScopeNamespaces);
            case NE -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.NE, ctx, false, inScopeNamespaces);
            case NE_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.NE, ctx, true, inScopeNamespaces);
            case LT -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.LT, ctx, false, inScopeNamespaces);
            case LT_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.LT, ctx, true, inScopeNamespaces);
            case LE -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.LE, ctx, false, inScopeNamespaces);
            case LE_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.LE, ctx, true, inScopeNamespaces);
            case GT -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.GT, ctx, false, inScopeNamespaces);
            case GT_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.GT, ctx, true, inScopeNamespaces);
            case GE -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.GE, ctx, false, inScopeNamespaces);
            case GE_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.GE, ctx, true, inScopeNamespaces);
            case PLUS -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.PLUS, ctx);
            case MINUS -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.MINUS, ctx);
            case MULTIPLY -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.MULTIPLY, ctx);
            case DIV -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.DIV, ctx);
            case IDIV -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.IDIV, ctx);
            case MOD -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.MOD, ctx);
            case CONCAT -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                yield TransformExpressionHelper.concatOperator(ctx.controller(), left, right);
            }
            case TO -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                yield TransformExpressionHelper.range(left, right, isBackwardsCompatible(ctx));
            }
            case UNION -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                yield TransformExpressionHelper.union(ctx.controller(), left, right);
            }
            case INTERSECT -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                yield TransformExpressionHelper.intersect(ctx.controller(), left, right);
            }
            case EXCEPT -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                yield TransformExpressionHelper.except(ctx.controller(), left, right);
            }
            case IS -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                yield TransformExpressionHelper.nodeIs(ctx.controller(), left, right);
            }
            case NODE_BEFORE -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                yield TransformExpressionHelper.nodeBefore(ctx.controller(), left, right);
            }
            case NODE_AFTER -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                yield TransformExpressionHelper.nodeAfter(ctx.controller(), left, right);
            }
            default -> Sequence.empty();
        };
    }

    private static Sequence compare(Sequence left, Sequence right, CompareOp op, DynamicContext ctx, boolean isValueComp, Map<String, String> inScopeNamespaces) {
        String defColl = (ctx != null && ctx.defaultCollation() != null)
                ? ctx.defaultCollation()
                : CollationContext.getDefaultCollation();
        return TransformExpressionHelper.compare(left, right, op, isValueComp, isBackwardsCompatible(ctx), defColl, inScopeNamespaces);
    }

    private static Sequence arithmetic(Sequence left, Sequence right, ArithmeticOp op, DynamicContext ctx) {
        return TransformExpressionHelper.arithmetic(left, right, op, isBackwardsCompatible(ctx));
    }

    static Sequence evalUnary(UnaryOp op, XPathNode operand, DynamicContext ctx) {
        Sequence opSeq = XPathEvaluator.eval(operand, ctx);
        return TransformExpressionHelper.unary(opSeq, op == UnaryOp.PLUS, isBackwardsCompatible(ctx));
    }

    static BooleanValue evalInstanceOf(XPathNode expr, SequenceType sequenceType, DynamicContext ctx) {
        Sequence val = XPathEvaluator.eval(expr, ctx);
        return BooleanValue.of(TypeValidator.matchesSequenceType(ctx != null ? ctx.controller() : null, val, sequenceType));
    }

    static Sequence evalTreat(XPathNode expr, SequenceType sequenceType, DynamicContext ctx) {
        Sequence val = XPathEvaluator.eval(expr, ctx);
        return TypeValidator.treatAs(ctx != null ? ctx.controller() : null, val, sequenceType);
    }

    static Sequence evalCast(XPathNode expr, SingleType singleType, DynamicContext ctx) {
        return XPathCastEvaluator.evalCast(expr, singleType, ctx);
    }

    static Sequence evalCastable(XPathNode expr, SingleType singleType, DynamicContext ctx) {
        return XPathCastEvaluator.evalCastable(expr, singleType, ctx);
    }

    static boolean isBackwardsCompatible(DynamicContext ctx) {
        if (ctx != null && ctx.controller() != null) {
            return ctx.controller().isBackwardsCompatible();
        }
        Controller ctrl = Controller.current();
        return ctrl != null && ctrl.isBackwardsCompatible();
    }

    static NodeSequence sortAndDeduplicate(NodeStore store, int[] ids, int length) {
        return NodeSequence.sortAndDeduplicate(store, ids, length);
    }

    static List<NodeItem> sortAndDeduplicateNodeItems(List<NodeItem> nodes) {
        return TransformExpressionHelper.sortAndDeduplicateNodeItems(nodes);
    }

    static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        return TransformExpressionHelper.toDocumentOrderedNodeSequence(nodes);
    }

    static Sequence toDocumentOrderedSequence(List<XdmNode> nodes) {
        return TransformExpressionHelper.toDocumentOrderedSequence(nodes);
    }

    static boolean isIntegerItem(Item item) {
        if (item instanceof IntegerItem) return true;
        if (item instanceof StringValue sv) {
            String s = sv.stringValue().trim();
            if (s.isEmpty()) return false;
            try {
                new java.math.BigInteger(s);
                return true;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }
}
