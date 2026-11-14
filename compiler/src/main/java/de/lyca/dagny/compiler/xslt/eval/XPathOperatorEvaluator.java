package de.lyca.dagny.compiler.xslt.eval;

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
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformExpressionHelper;
import de.lyca.dagny.runtime.transform.TransformExpressionHelper.ArithmeticOp;
import de.lyca.dagny.runtime.transform.TransformExpressionHelper.CompareOp;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Package-private helper evaluator for XPath comparison, arithmetic, set, range,
 * instance, cast, and treat operations extracted from {@link XPathEvaluator}.
 */
final class XPathOperatorEvaluator {

    private XPathOperatorEvaluator() {}

    static DynamicContext groundContextIfStreaming(DynamicContext ctx) {
        Item cItem = ctx.contextItem();
        if (cItem == null && ctx.contextNode() >= 1_000_000_000 && ctx.controller() != null) {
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
        return evalBinary(bin.op(), bin.left(), bin.right(), ctx);
    }

    static Sequence evalBinary(BinaryOp op, XPathNode leftNode, XPathNode rightNode, DynamicContext ctx) {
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
            case EQ -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.EQ, ctx, false);
            case EQ_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.EQ, ctx, true);
            case NE -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.NE, ctx, false);
            case NE_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.NE, ctx, true);
            case LT -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.LT, ctx, false);
            case LT_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.LT, ctx, true);
            case LE -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.LE, ctx, false);
            case LE_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.LE, ctx, true);
            case GT -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.GT, ctx, false);
            case GT_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.GT, ctx, true);
            case GE -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.GE, ctx, false);
            case GE_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), CompareOp.GE, ctx, true);
            case PLUS -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.PLUS, ctx);
            case MINUS -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.MINUS, ctx);
            case MULTIPLY -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.MULTIPLY, ctx);
            case DIV -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.DIV, ctx);
            case IDIV -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.IDIV, ctx);
            case MOD -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), ArithmeticOp.MOD, ctx);
            case CONCAT -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                String s1 = evalConcatOperand(left);
                String s2 = evalConcatOperand(right);
                yield StringValue.of(s1 + s2);
            }
            case TO -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                yield evalRange(left, right, isBackwardsCompatible(ctx));
            }
            case UNION -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                if (left instanceof NodeSequence nsLeft && right instanceof NodeSequence nsRight
                        && nsLeft.nodeStore() == nsRight.nodeStore()) {
                    yield nsLeft.union(nsRight);
                }
                if (left instanceof NodeSequence nsLeft && right.isEmpty()) {
                    yield nsLeft.toCanonicalNodeSequence();
                }
                if (left.isEmpty() && right instanceof NodeSequence nsRight) {
                    yield nsRight.toCanonicalNodeSequence();
                }
                List<XdmNode> leftNodes = toNodeList(left);
                List<XdmNode> rightNodes = toNodeList(right);
                List<XdmNode> combined = new ArrayList<>(leftNodes.size() + rightNodes.size());
                combined.addAll(leftNodes);
                combined.addAll(rightNodes);
                yield toDocumentOrderedSequence(combined);
            }
            case INTERSECT -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                if (left instanceof NodeSequence nsLeft && right instanceof NodeSequence nsRight
                        && nsLeft.nodeStore() == nsRight.nodeStore()) {
                    yield nsLeft.intersect(nsRight);
                }
                if ((left instanceof NodeSequence && right.isEmpty()) || (left.isEmpty() && right instanceof NodeSequence)) {
                    yield Sequence.empty();
                }
                List<XdmNode> leftNodes = toNodeList(left);
                List<XdmNode> rightNodes = toNodeList(right);
                List<XdmNode> common = new ArrayList<>();
                for (XdmNode li : leftNodes) {
                    for (XdmNode ri : rightNodes) {
                        if (areSameNode(li, ri)) {
                            common.add(li);
                            break;
                        }
                    }
                }
                yield toDocumentOrderedSequence(common);
            }
            case EXCEPT -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                if (left instanceof NodeSequence nsLeft && right instanceof NodeSequence nsRight
                        && nsLeft.nodeStore() == nsRight.nodeStore()) {
                    yield nsLeft.except(nsRight);
                }
                if (left instanceof NodeSequence nsLeft && right.isEmpty()) {
                    yield nsLeft.toCanonicalNodeSequence();
                }
                if (left.isEmpty() && right instanceof NodeSequence) {
                    yield Sequence.empty();
                }
                List<XdmNode> leftNodes = toNodeList(left);
                List<XdmNode> rightNodes = toNodeList(right);
                List<XdmNode> diff = new ArrayList<>();
                for (XdmNode li : leftNodes) {
                    boolean found = false;
                    for (XdmNode ri : rightNodes) {
                        if (areSameNode(li, ri)) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        diff.add(li);
                    }
                }
                yield toDocumentOrderedSequence(diff);
            }
            case IS -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                if (left.isEmpty() || right.isEmpty()) yield Sequence.empty();
                if (left.size() != 1 || right.size() != 1) {
                    throw new XsltDynamicError("XPTY0004", "Operands to 'is' must be single nodes");
                }
                Item li = left.head();
                Item ri = right.head();
                if (!(li instanceof XdmNode ln) || !(ri instanceof XdmNode rn)) {
                    throw new XsltDynamicError("XPTY0004", "Operands to 'is' must be nodes");
                }
                if (ln instanceof NodeItem lni && rn instanceof NodeItem rni) {
                    yield BooleanValue.of(lni.nodeStore() == rni.nodeStore() && lni.nodeId() == rni.nodeId());
                }
                yield BooleanValue.of(ln.equals(rn));
            }
            case NODE_BEFORE -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                if (left.isEmpty() || right.isEmpty()) yield Sequence.empty();
                if (left.size() != 1 || right.size() != 1) {
                    throw new XsltDynamicError("XPTY0004", "Operands to '<<' must be single nodes");
                }
                Item li = left.head();
                Item ri = right.head();
                if (!(li instanceof XdmNode ln) || !(ri instanceof XdmNode rn)) {
                    throw new XsltDynamicError("XPTY0004", "Operands to '<<' must be nodes");
                }
                if (ln instanceof NodeItem lni && rn instanceof NodeItem rni) {
                    if (lni.nodeStore() != rni.nodeStore()) {
                        yield BooleanValue.of(lni.nodeStore().documentId() < rni.nodeStore().documentId());
                    }
                    yield BooleanValue.of(lni.nodeStore().compareDocumentOrder(lni.nodeId(), rni.nodeId()) < 0);
                }
                if (ln instanceof StreamedNodeItem lsn && rn instanceof StreamedNodeItem rsn) {
                    yield BooleanValue.of(lsn.depth() < rsn.depth());
                }
                yield BooleanValue.FALSE;
            }
            case NODE_AFTER -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                if (left.isEmpty() || right.isEmpty()) yield Sequence.empty();
                if (left.size() != 1 || right.size() != 1) {
                    throw new XsltDynamicError("XPTY0004", "Operands to '>>' must be single nodes");
                }
                Item li = left.head();
                Item ri = right.head();
                if (!(li instanceof XdmNode ln) || !(ri instanceof XdmNode rn)) {
                    throw new XsltDynamicError("XPTY0004", "Operands to '>>' must be nodes");
                }
                if (ln instanceof NodeItem lni && rn instanceof NodeItem rni) {
                    if (lni.nodeStore() != rni.nodeStore()) {
                        yield BooleanValue.of(lni.nodeStore().documentId() > rni.nodeStore().documentId());
                    }
                    yield BooleanValue.of(lni.nodeStore().compareDocumentOrder(lni.nodeId(), rni.nodeId()) > 0);
                }
                if (ln instanceof StreamedNodeItem lsn && rn instanceof StreamedNodeItem rsn) {
                    yield BooleanValue.of(lsn.depth() > rsn.depth());
                }
                yield BooleanValue.FALSE;
            }
            default -> Sequence.empty();
        };
    }

    private static String evalConcatOperand(Sequence seq) {
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.size() > 1) {
            throw new XsltTypeError("XPTY0004",
                    "Operands to '||' must not contain more than one item (got " + atomized.size() + ")");
        }
        return atomized.isEmpty() ? "" : atomized.head().stringValue();
    }

    private static Sequence evalRange(Sequence left, Sequence right, boolean backwardsCompatible) {
        IntegerItem startItem = toRangeOperand(left, backwardsCompatible);
        IntegerItem endItem = toRangeOperand(right, backwardsCompatible);
        if (startItem == null || endItem == null) {
            return Sequence.empty();
        }
        return switch (startItem) {
            case IntegerValue sv when endItem instanceof IntegerValue ev ->
                    RangeSequence.of(sv.asLong(), ev.asLong());
            default -> {
                BigInteger startBi = startItem.asBigInteger();
                BigInteger endBi = endItem.asBigInteger();
                int cmp = startBi.compareTo(endBi);
                if (cmp > 0) {
                    yield Sequence.empty();
                }
                if (cmp == 0) {
                    yield startItem;
                }
                try {
                    yield RangeSequence.of(startBi.longValueExact(), endBi.longValueExact());
                } catch (ArithmeticException e) {
                    throw new XsltDynamicError("FOAR0002",
                            "Range bounds overflow 64-bit integer: " + startBi + " to " + endBi, e);
                }
            }
        };
    }

    private static IntegerItem toRangeOperand(Sequence seq, boolean backwardsCompatible) {
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.isEmpty()) {
            return null;
        }
        if (atomized.size() > 1 && !backwardsCompatible) {
            throw new XsltTypeError("XPTY0004",
                    "Operands to 'to' must contain at most one item (got " + atomized.size() + ")");
        }
        Item item = atomized.head();
        if (item instanceof UntypedAtomic ua) {
            return (IntegerItem) NodeSequence.castStringToTargetType(ua.stringValue(), "xs:integer");
        }
        if (item instanceof IntegerItem ii) {
            return ii;
        }
        throw new XsltTypeError("XPTY0004",
                "Operands to 'to' must be xs:integer?, got: " + item.getClass().getSimpleName());
    }

    private static Sequence compare(Sequence left, Sequence right, CompareOp op, DynamicContext ctx, boolean isValueComp) {
        String defColl = (ctx != null && ctx.defaultCollation() != null)
                ? ctx.defaultCollation()
                : CollationContext.getDefaultCollation();
        return TransformExpressionHelper.compare(left, right, op, isValueComp, isBackwardsCompatible(ctx), defColl);
    }

    private static Sequence arithmetic(Sequence left, Sequence right, ArithmeticOp op, DynamicContext ctx) {
        return TransformExpressionHelper.arithmetic(left, right, op, isBackwardsCompatible(ctx));
    }

    static Sequence evalUnary(UnaryOp op, XPathNode operand, DynamicContext ctx) {
        Sequence opSeq = XPathEvaluator.eval(operand, ctx);
        if (opSeq == null || opSeq.isEmpty()) return Sequence.empty();
        Sequence atom = XdmCoercion.atomize(opSeq);
        if (atom.isEmpty()) return Sequence.empty();
        if (!isBackwardsCompatible(ctx) && atom.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Arithmetic operand sequence has more than one item");
        }
        Item head = atom.head();
        if (op == UnaryOp.PLUS) {
            if (head instanceof UntypedAtomic ua) {
                try {
                    return DoubleValue.of(Double.parseDouble(ua.stringValue()));
                } catch (NumberFormatException e) {
                    if (isBackwardsCompatible(ctx)) {
                        return DoubleValue.NaN;
                    }
                    throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double: " + ua.stringValue());
                }
            }
            return atom;
        } else { // MINUS
            if (head instanceof AtomicItem ai) {
                try {
                    return NumericOperations.negate(ai);
                } catch (XsltTypeError | XsltDynamicError e) {
                    throw e;
                } catch (Exception e) {
                    throw new XsltTypeError("XPTY0004", "Unary minus operand is not numeric: " + head);
                }
            }
            throw new XsltTypeError("XPTY0004", "Unary minus operand is not numeric: " + head);
        }
    }

    static BooleanValue evalInstanceOf(XPathNode expr, SequenceType sequenceType, DynamicContext ctx) {
        return BooleanValue.of(sequenceType.matches(XPathEvaluator.eval(expr, ctx)));
    }

    static Sequence evalTreat(XPathNode expr, SequenceType sequenceType, DynamicContext ctx) {
        Sequence val = XPathEvaluator.eval(expr, ctx);
        if (!sequenceType.matches(val)) {
            throw new XsltDynamicError("XPDY0050", "Value (" + val + ") does not match treat as type " + sequenceType);
        }
        return val;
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
        if (nodes.size() <= 1) {
            return nodes;
        }
        NodeStore firstStore = nodes.get(0).nodeStore();
        boolean allSameStore = true;
        for (NodeItem ni : nodes) {
            if (ni.nodeStore() != firstStore) {
                allSameStore = false;
                break;
            }
        }
        if (allSameStore) {
            int len = nodes.size();
            int[] nodeIds = new int[len];
            for (int i = 0; i < len; i++) {
                nodeIds[i] = nodes.get(i).nodeId();
            }
            NodeSequence seq = NodeSequence.sortAndDeduplicate(firstStore, nodeIds, len);
            int sz = seq.size();
            int[] sortedIds = seq.nodeIds();
            List<NodeItem> result = new ArrayList<>(sz);
            for (int i = 0; i < sz; i++) {
                result.add(NodeItem.of(firstStore, sortedIds[i]));
            }
            return result;
        }
        List<NodeItem> distinct = new ArrayList<>();
        Set<NodeItem> seen = new HashSet<>();
        for (NodeItem ni : nodes) {
            if (seen.add(ni)) {
                distinct.add(ni);
            }
        }
        distinct.sort((a, b) -> {
            if (a.nodeStore() == b.nodeStore()) {
                return a.nodeStore().compareDocumentOrder(a.nodeId(), b.nodeId());
            }
            return Long.compare(a.nodeStore().documentId(), b.nodeStore().documentId());
        });
        return distinct;
    }

    static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        if (nodes.isEmpty()) {
            return Sequence.empty();
        }
        if (nodes.size() == 1) {
            NodeItem single = nodes.get(0);
            return NodeSequence.of(single.nodeStore(), new int[]{single.nodeId()}, 1);
        }
        NodeStore firstStore = nodes.get(0).nodeStore();
        boolean allSameStore = true;
        for (NodeItem ni : nodes) {
            if (ni.nodeStore() != firstStore) {
                allSameStore = false;
                break;
            }
        }
        if (allSameStore) {
            int len = nodes.size();
            int[] nodeIds = new int[len];
            for (int i = 0; i < len; i++) {
                nodeIds[i] = nodes.get(i).nodeId();
            }
            return NodeSequence.sortAndDeduplicate(firstStore, nodeIds, len);
        }
        List<NodeItem> sorted = sortAndDeduplicateNodeItems(nodes);
        return Sequence.of(sorted.toArray(Item[]::new));
    }

    private static int getNodeDepth(XdmNode node) {
        if (node instanceof StreamedNodeItem sni) {
            return sni.depth();
        } else if (node instanceof NodeItem ni) {
            int d = 0;
            for (int p = ni.nodeStore().getParent(ni.nodeId()); p != -1; p = ni.nodeStore().getParent(p)) {
                d++;
            }
            return d;
        }
        return 0;
    }

    private static boolean areSameNode(XdmNode a, XdmNode b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a instanceof NodeItem na && b instanceof NodeItem nb) {
            return na.nodeStore() == nb.nodeStore() && na.nodeId() == nb.nodeId();
        }
        if (a.nodeKind() != b.nodeKind()) return false;
        if (!Objects.equals(a.localName(), b.localName())) return false;
        if (!Objects.equals(a.uri(), b.uri())) return false;
        int depthA = getNodeDepth(a);
        int depthB = getNodeDepth(b);
        if (depthA != depthB) return false;
        if (a.nodeKind() == NodeKind.ATTRIBUTE) {
            return Objects.equals(a.stringValue(), b.stringValue());
        }
        return true;
    }

    private static int compareXdmNodes(XdmNode a, XdmNode b) {
        if (a == b) return 0;
        if (a instanceof NodeItem na && b instanceof NodeItem nb) {
            if (na.nodeStore() == nb.nodeStore()) {
                return na.nodeStore().compareDocumentOrder(na.nodeId(), nb.nodeId());
            }
            return Long.compare(na.nodeStore().documentId(), nb.nodeStore().documentId());
        }
        int depthA = getNodeDepth(a);
        int depthB = getNodeDepth(b);
        if (depthA != depthB) {
            return Integer.compare(depthA, depthB);
        }
        if (a.nodeKind() != b.nodeKind()) {
            if (a.nodeKind() == NodeKind.ELEMENT) return -1;
            if (b.nodeKind() == NodeKind.ELEMENT) return 1;
        }
        return 0;
    }

    static Sequence toDocumentOrderedSequence(List<XdmNode> nodes) {
        if (nodes.isEmpty()) {
            return Sequence.empty();
        }
        boolean allNodeItems = true;
        for (XdmNode n : nodes) {
            if (!(n instanceof NodeItem)) {
                allNodeItems = false;
                break;
            }
        }
        if (allNodeItems) {
            List<NodeItem> niList = new ArrayList<>(nodes.size());
            for (XdmNode n : nodes) {
                niList.add((NodeItem) n);
            }
            return toDocumentOrderedNodeSequence(niList);
        }
        List<XdmNode> distinct = new ArrayList<>(nodes.size());
        for (XdmNode xn : nodes) {
            boolean found = false;
            for (XdmNode existing : distinct) {
                if (areSameNode(xn, existing)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                distinct.add(xn);
            }
        }
        distinct.sort(XPathOperatorEvaluator::compareXdmNodes);
        return Sequence.of(distinct.toArray(Item[]::new));
    }

    private static List<XdmNode> toNodeList(Sequence seq) {
        List<XdmNode> list = new ArrayList<>();
        if (seq instanceof NodeSequence ns) {
            int sz = ns.size();
            for (int i = 0; i < sz; i++) {
                list.add((NodeItem) ns.itemAt(i));
            }
        } else {
            SequenceIterator it = seq.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof XdmNode xn) {
                    list.add(xn);
                } else {
                    throw new XsltDynamicError("XPTY0004", "Sequence operand of set operation contains non-node item: " + item);
                }
            }
        }
        return list;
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
