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
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationContext;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.CompositeSequence;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
        if (cItem instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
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
            case EQ -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a == b, (a, b, col) -> col.compare(a, b) == 0, ctx, false);
            case EQ_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a == b, (a, b, col) -> col.compare(a, b) == 0, ctx, true);
            case NE -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a != b, (a, b, col) -> col.compare(a, b) != 0, ctx, false);
            case NE_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a != b, (a, b, col) -> col.compare(a, b) != 0, ctx, true);
            case LT -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a < b, (a, b, col) -> col.compare(a, b) < 0, ctx, false);
            case LT_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a < b, (a, b, col) -> col.compare(a, b) < 0, ctx, true);
            case LE -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a <= b, (a, b, col) -> col.compare(a, b) <= 0, ctx, false);
            case LE_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a <= b, (a, b, col) -> col.compare(a, b) <= 0, ctx, true);
            case GT -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a > b, (a, b, col) -> col.compare(a, b) > 0, ctx, false);
            case GT_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a > b, (a, b, col) -> col.compare(a, b) > 0, ctx, true);
            case GE -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a >= b, (a, b, col) -> col.compare(a, b) >= 0, ctx, false);
            case GE_V -> compare(left, XPathEvaluator.eval(rightNode, ctx), (a, b) -> a >= b, (a, b, col) -> col.compare(a, b) >= 0, ctx, true);
            case PLUS -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), BinaryOp.PLUS, ctx);
            case MINUS -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), BinaryOp.MINUS, ctx);
            case MULTIPLY -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), BinaryOp.MULTIPLY, ctx);
            case DIV -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), BinaryOp.DIV, ctx);
            case IDIV -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), BinaryOp.IDIV, ctx);
            case MOD -> arithmetic(left, XPathEvaluator.eval(rightNode, ctx), BinaryOp.MOD, ctx);
            case CONCAT -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                String s1 = left.isEmpty() ? "" : left.head().stringValue();
                String s2 = right.isEmpty() ? "" : right.head().stringValue();
                yield StringValue.of(s1 + s2);
            }
            case TO -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                if (left.isEmpty() || right.isEmpty()) yield Sequence.empty();
                long start = left.head() instanceof AtomicItem ai && ai.atomicType() == AtomicType.INTEGER
                        ? ai.asLong()
                        : Math.round(Double.parseDouble(left.head().stringValue()));
                long end = right.head() instanceof AtomicItem ai && ai.atomicType() == AtomicType.INTEGER
                        ? ai.asLong()
                        : Math.round(Double.parseDouble(right.head().stringValue()));
                yield RangeSequence.of(start, end);
            }
            case UNION -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
                List<XdmNode> leftNodes = toNodeList(left);
                List<XdmNode> rightNodes = toNodeList(right);
                List<XdmNode> combined = new ArrayList<>(leftNodes.size() + rightNodes.size());
                combined.addAll(leftNodes);
                combined.addAll(rightNodes);
                yield toDocumentOrderedSequence(combined);
            }
            case INTERSECT -> {
                Sequence right = XPathEvaluator.eval(rightNode, ctx);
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
                if (!(li instanceof de.lyca.dagny.runtime.xdm.XdmNode ln) || !(ri instanceof de.lyca.dagny.runtime.xdm.XdmNode rn)) {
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
                if (!(li instanceof de.lyca.dagny.runtime.xdm.XdmNode ln) || !(ri instanceof de.lyca.dagny.runtime.xdm.XdmNode rn)) {
                    throw new XsltDynamicError("XPTY0004", "Operands to '<<' must be nodes");
                }
                if (ln instanceof NodeItem lni && rn instanceof NodeItem rni) {
                    if (lni.nodeStore() != rni.nodeStore()) {
                        yield BooleanValue.of(lni.nodeStore().documentId() < rni.nodeStore().documentId());
                    }
                    yield BooleanValue.of(lni.nodeStore().compareDocumentOrder(lni.nodeId(), rni.nodeId()) < 0);
                }
                if (ln instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem lsn && rn instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem rsn) {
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
                if (!(li instanceof de.lyca.dagny.runtime.xdm.XdmNode ln) || !(ri instanceof de.lyca.dagny.runtime.xdm.XdmNode rn)) {
                    throw new XsltDynamicError("XPTY0004", "Operands to '>>' must be nodes");
                }
                if (ln instanceof NodeItem lni && rn instanceof NodeItem rni) {
                    if (lni.nodeStore() != rni.nodeStore()) {
                        yield BooleanValue.of(lni.nodeStore().documentId() > rni.nodeStore().documentId());
                    }
                    yield BooleanValue.of(lni.nodeStore().compareDocumentOrder(lni.nodeId(), rni.nodeId()) > 0);
                }
                if (ln instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem lsn && rn instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem rsn) {
                    yield BooleanValue.of(lsn.depth() > rsn.depth());
                }
                yield BooleanValue.FALSE;
            }
            default -> Sequence.empty();
        };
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
        if (node instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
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

    private static int getComparisonKind(DoublePredicate numOp) {
        boolean t00 = numOp.test(0, 0);
        boolean t01 = numOp.test(0, 1);
        boolean t10 = numOp.test(1, 0);
        if (t00 && !t01 && !t10) return 1; // EQ
        if (!t00 && t01 && t10) return 2;  // NE
        if (!t00 && t01 && !t10) return 3; // LT
        if (t00 && t01 && !t10) return 4;  // LE
        if (!t00 && !t01 && t10) return 5; // GT
        if (t00 && !t01 && t10) return 6;  // GE
        return 0; // Unknown
    }

    private static Boolean compareRangesFast(RangeSequence r1, RangeSequence r2, DoublePredicate numOp) {
        long S1 = r1.start(), E1 = r1.end();
        long S2 = r2.start(), E2 = r2.end();
        if (S1 > E1 || S2 > E2) return false;
        int op = getComparisonKind(numOp);
        return switch (op) {
            case 1 -> Math.max(S1, S2) <= Math.min(E1, E2);
            case 2 -> (S1 != E1) || (S2 != E2) || (S1 != S2);
            case 3 -> S1 < E2;
            case 4 -> S1 <= E2;
            case 5 -> E1 > S2;
            case 6 -> E1 >= S2;
            default -> null;
        };
    }

    private static Boolean compareRangeFast(Item item, RangeSequence range, boolean itemOnLeft, DoublePredicate numOp) {
        double v;
        if (XPathEvaluator.isNumericItem(item)) {
            v = ((AtomicItem) item).asDouble();
        } else if (item instanceof UntypedAtomic) {
            try {
                v = Double.parseDouble(item.stringValue());
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to double: " + item.stringValue(), e);
            }
        } else {
            return null;
        }

        long S = range.start();
        long E = range.end();
        if (S > E) return false;

        int op = getComparisonKind(numOp);
        if (itemOnLeft) {
            return switch (op) {
                case 1 -> (v == Math.floor(v)) && (v >= S && v <= E);
                case 2 -> (S < E) || (v != S);
                case 3 -> v < E;
                case 4 -> v <= E;
                case 5 -> v > S;
                case 6 -> v >= S;
                default -> null;
            };
        } else {
            return switch (op) {
                case 1 -> (v == Math.floor(v)) && (v >= S && v <= E);
                case 2 -> (S < E) || (v != S);
                case 3 -> S < v;
                case 4 -> S <= v;
                case 5 -> E > v;
                case 6 -> E >= v;
                default -> null;
            };
        }
    }

    private static boolean containsNode(Sequence seq) {
        if (seq == null || seq.isEmpty()) return false;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            if (it.next() instanceof XdmNode) return true;
        }
        return false;
    }

    static Sequence compare(Sequence left, Sequence right, DoublePredicate numOp, StringPredicate strOp, DynamicContext ctx, boolean isValueComp) {
        if (left.isEmpty() || right.isEmpty()) return isValueComp ? Sequence.empty() : BooleanValue.FALSE;
        boolean bc = !isValueComp && isBackwardsCompatible(ctx);
        if (bc) {
            boolean isEq = (numOp.test(0, 0) && !numOp.test(1, 0)) || (!numOp.test(0, 0) && numOp.test(1, 0));
            boolean leftHasBool = left.size() == 1 && left.head() instanceof BooleanValue;
            boolean rightHasBool = right.size() == 1 && right.head() instanceof BooleanValue;
            if (isEq && (leftHasBool || rightHasBool)) {
                boolean b1 = leftHasBool ? ((BooleanValue) left.head()).asBoolean() : XdmCoercion.effectiveBooleanValue(left);
                boolean b2 = rightHasBool ? ((BooleanValue) right.head()).asBoolean() : XdmCoercion.effectiveBooleanValue(right);
                return BooleanValue.of(numOp.test(0, 0) ? b1 == b2 : b1 != b2);
            }
            boolean leftHasNode = containsNode(left);
            boolean rightHasNode = containsNode(right);
            if (!leftHasNode && !rightHasNode && !isEq) {
                double d1 = BuiltInFunctions.toDouble(left);
                double d2 = BuiltInFunctions.toDouble(right);
                return BooleanValue.of(numOp.test(d1, d2));
            }
        }
        Sequence atomLeft = XdmCoercion.atomize(left);
        Sequence atomRight = XdmCoercion.atomize(right);
        if (atomLeft.isEmpty() || atomRight.isEmpty()) return isValueComp ? Sequence.empty() : BooleanValue.FALSE;

        if (isValueComp) {
            if (atomLeft.size() > 1 || atomRight.size() > 1) {
                throw new XsltTypeError("XPTY0004", "Value comparison operand cannot be a sequence of length greater than one");
            }
            return BooleanValue.of(compareItems(atomLeft.head(), atomRight.head(), numOp, strOp, ctx, true));
        }

        // Fast-path: RangeSequence and CompositeSequence comparisons
        if (atomLeft instanceof RangeSequence rL && atomRight instanceof RangeSequence rR) {
            Boolean res = compareRangesFast(rL, rR, numOp);
            if (res != null) return BooleanValue.of(res);
        } else if (atomRight instanceof RangeSequence rR) {
            if (atomLeft instanceof CompositeSequence compL) {
                for (Sequence subL : compL.sequences()) {
                    if (compare(subL, rR, numOp, strOp, ctx, false) == BooleanValue.TRUE) {
                        return BooleanValue.TRUE;
                    }
                }
                return BooleanValue.FALSE;
            }
            SequenceIterator itL = atomLeft.iterate();
            while (itL.hasNext()) {
                Item l = itL.next();
                Boolean res = compareRangeFast(l, rR, true, numOp);
                if (res != null) {
                    if (res) return BooleanValue.TRUE;
                } else {
                    SequenceIterator itR = rR.iterate();
                    while (itR.hasNext()) {
                        if (compareItems(l, itR.next(), numOp, strOp, ctx, false)) {
                            return BooleanValue.TRUE;
                        }
                    }
                }
            }
            return BooleanValue.FALSE;
        } else if (atomLeft instanceof RangeSequence rL) {
            if (atomRight instanceof CompositeSequence compR) {
                for (Sequence subR : compR.sequences()) {
                    if (compare(rL, subR, numOp, strOp, ctx, false) == BooleanValue.TRUE) {
                        return BooleanValue.TRUE;
                    }
                }
                return BooleanValue.FALSE;
            }
            SequenceIterator itR = atomRight.iterate();
            while (itR.hasNext()) {
                Item r = itR.next();
                Boolean res = compareRangeFast(r, rL, false, numOp);
                if (res != null) {
                    if (res) return BooleanValue.TRUE;
                } else {
                    SequenceIterator itL = rL.iterate();
                    while (itL.hasNext()) {
                        if (compareItems(itL.next(), r, numOp, strOp, ctx, false)) {
                            return BooleanValue.TRUE;
                        }
                    }
                }
            }
            return BooleanValue.FALSE;
        } else if (atomLeft instanceof CompositeSequence compL) {
            for (Sequence subL : compL.sequences()) {
                if (compare(subL, atomRight, numOp, strOp, ctx, false) == BooleanValue.TRUE) {
                    return BooleanValue.TRUE;
                }
            }
            return BooleanValue.FALSE;
        } else if (atomRight instanceof CompositeSequence compR) {
            for (Sequence subR : compR.sequences()) {
                if (compare(atomLeft, subR, numOp, strOp, ctx, false) == BooleanValue.TRUE) {
                    return BooleanValue.TRUE;
                }
            }
            return BooleanValue.FALSE;
        }

        SequenceIterator itL = atomLeft.iterate();
        while (itL.hasNext()) {
            Item l = itL.next();
            SequenceIterator itR = atomRight.iterate();
            while (itR.hasNext()) {
                Item r = itR.next();
                if (compareItems(l, r, numOp, strOp, ctx, false)) {
                    return BooleanValue.TRUE;
                }
            }
        }
        return BooleanValue.FALSE;
    }

    private static int compareDateTime(DateTimeValue dt1, DateTimeValue dt2) {
        ZoneOffset off1 = dt1.offset();
        ZoneOffset off2 = dt2.offset();
        if (off1 != null && off2 != null) {
            return dt1.asLocalDateTime().atOffset(off1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(off2).toInstant());
        } else if (off1 == null && off2 == null) {
            return dt1.asLocalDateTime().compareTo(dt2.asLocalDateTime());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            return dt1.asLocalDateTime().atOffset(eff1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(eff2).toInstant());
        }
    }

    private static int compareDate(DateValue d1, DateValue d2) {
        ZoneOffset off1 = d1.offset();
        ZoneOffset off2 = d2.offset();
        if (off1 == null && off2 == null) {
            return d1.asLocalDate().compareTo(d2.asLocalDate());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            return d1.asLocalDate().atStartOfDay().atOffset(eff1).toInstant()
                    .compareTo(d2.asLocalDate().atStartOfDay().atOffset(eff2).toInstant());
        }
    }

    private static int compareTime(TimeValue t1, TimeValue t2) {
        ZoneOffset off1 = t1.offset();
        ZoneOffset off2 = t2.offset();
        if (off1 == null && off2 == null) {
            return t1.asLocalTime().compareTo(t2.asLocalTime());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            LocalDate epoch = LocalDate.of(1972, 1, 1);
            return epoch.atTime(t1.asLocalTime()).atOffset(eff1).toInstant()
                    .compareTo(epoch.atTime(t2.asLocalTime()).atOffset(eff2).toInstant());
        }
    }

    private static int compareDuration(DurationValue dur1, DurationValue dur2, DoublePredicate numOp) {
        if (dur1.durationType() == AtomicType.YEAR_MONTH_DURATION && dur2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
            return Integer.compare(dur1.totalMonths(), dur2.totalMonths());
        }
        if (dur1.durationType() == AtomicType.DAY_TIME_DURATION && dur2.durationType() == AtomicType.DAY_TIME_DURATION) {
            return Double.compare(dur1.totalSeconds(), dur2.totalSeconds());
        }
        boolean isEq = numOp.test(0, 0) && !numOp.test(1, 0);
        boolean isNe = !numOp.test(0, 0) && numOp.test(1, 0);
        if (isEq || isNe) {
            int m1 = dur1.totalMonths();
            int m2 = dur2.totalMonths();
            double s1 = dur1.totalSeconds();
            double s2 = dur2.totalSeconds();
            return (m1 == m2 && Double.compare(s1, s2) == 0) ? 0 : 1;
        }
        throw new XsltTypeError("XPTY0004", "xs:duration values can only be compared for equality, not ordering: " + dur1 + " vs " + dur2);
    }

    private static boolean compareItems(Item l, Item r, DoublePredicate numOp, StringPredicate strOp, DynamicContext ctx, boolean isValueComp) {
        if (isValueComp) {
            if (l instanceof UntypedAtomic ua) {
                l = StringValue.of(ua.stringValue());
            }
            if (r instanceof UntypedAtomic ua) {
                r = StringValue.of(ua.stringValue());
            }
        }

        if (l instanceof QNameValue q1 && r instanceof QNameValue q2) {
            if (numOp.test(0, 0) && !numOp.test(1, 0)) {
                return q1.equals(q2);
            } else if (!numOp.test(0, 0) && numOp.test(1, 0)) {
                return !q1.equals(q2);
            }
            throw new XsltTypeError("XPTY0004", "xs:QName values cannot be compared using ordering operators");
        }

        boolean bc = !isValueComp && isBackwardsCompatible(ctx);

        if (bc) {
            boolean isEq = (numOp.test(0, 0) && !numOp.test(1, 0)) || (!numOp.test(0, 0) && numOp.test(1, 0));
            if (isEq && (l instanceof BooleanValue || r instanceof BooleanValue)) {
                boolean b1 = (l instanceof BooleanValue bv) ? bv.asBoolean() : XdmCoercion.effectiveBooleanValue(Sequence.of(l));
                boolean b2 = (r instanceof BooleanValue bv) ? bv.asBoolean() : XdmCoercion.effectiveBooleanValue(Sequence.of(r));
                return numOp.test(0, 0) ? b1 == b2 : b1 != b2;
            }
            if (XPathEvaluator.isNumericItem(l) || XPathEvaluator.isNumericItem(r) || !isEq) {
                double d1 = XPathEvaluator.isNumericItem(l) ? ((AtomicItem) l).asDouble() : BuiltInFunctions.toDouble(Sequence.of(l));
                double d2 = XPathEvaluator.isNumericItem(r) ? ((AtomicItem) r).asDouble() : BuiltInFunctions.toDouble(Sequence.of(r));
                return numOp.test(d1, d2);
            }
        }

        if (l instanceof UntypedAtomic ua && r instanceof BooleanValue) {
            try {
                l = XdmCoercion.castAs(ua, AtomicType.BOOLEAN);
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to xs:boolean: " + ua.stringValue(), e);
            }
        }
        if (r instanceof UntypedAtomic ua && l instanceof BooleanValue) {
            try {
                r = XdmCoercion.castAs(ua, AtomicType.BOOLEAN);
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to xs:boolean: " + ua.stringValue(), e);
            }
        }

        if (l instanceof BooleanValue b1 && r instanceof BooleanValue b2) {
            if (numOp.test(0, 0) && !numOp.test(1, 0)) {
                return b1.asBoolean() == b2.asBoolean();
            } else if (!numOp.test(0, 0) && numOp.test(1, 0)) {
                return b1.asBoolean() != b2.asBoolean();
            }
            throw new XsltTypeError("XPTY0004", "xs:boolean values cannot be compared using ordering operators");
        }

        if (l instanceof UntypedAtomic ua && (r instanceof DateTimeValue || r instanceof DateValue || r instanceof TimeValue || r instanceof DurationValue)) {
            try {
                if (r instanceof DateTimeValue) l = DateTimeValue.of(ua.stringValue());
                else if (r instanceof DateValue) l = DateValue.of(ua.stringValue());
                else if (r instanceof TimeValue) l = TimeValue.of(ua.stringValue());
                else if (r instanceof DurationValue dv) l = DurationValue.parse(ua.stringValue(), dv.durationType());
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to target temporal/duration type: " + ua.stringValue(), e);
            }
        }
        if (r instanceof UntypedAtomic ua && (l instanceof DateTimeValue || l instanceof DateValue || l instanceof TimeValue || l instanceof DurationValue)) {
            try {
                if (l instanceof DateTimeValue) r = DateTimeValue.of(ua.stringValue());
                else if (l instanceof DateValue) r = DateValue.of(ua.stringValue());
                else if (l instanceof TimeValue) r = TimeValue.of(ua.stringValue());
                else if (l instanceof DurationValue dv) r = DurationValue.parse(ua.stringValue(), dv.durationType());
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to target temporal/duration type: " + ua.stringValue(), e);
            }
        }

        if (l instanceof DateTimeValue dt1 && r instanceof DateTimeValue dt2) {
            int cmp = compareDateTime(dt1, dt2);
            return numOp.test(cmp, 0);
        }
        if (l instanceof DateValue d1 && r instanceof DateValue d2) {
            int cmp = compareDate(d1, d2);
            return numOp.test(cmp, 0);
        }
        if (l instanceof TimeValue t1 && r instanceof TimeValue t2) {
            int cmp = compareTime(t1, t2);
            return numOp.test(cmp, 0);
        }
        if (l instanceof DurationValue dur1 && r instanceof DurationValue dur2) {
            int cmp = compareDuration(dur1, dur2, numOp);
            return numOp.test(cmp, 0);
        }

        boolean lIsNum = XPathEvaluator.isNumericItem(l);
        boolean rIsNum = XPathEvaluator.isNumericItem(r);

        if (lIsNum && rIsNum) {
            if (l instanceof DoubleValue || r instanceof DoubleValue || l instanceof FloatValue || r instanceof FloatValue) {
                return numOp.test(((AtomicItem) l).asDouble(), ((AtomicItem) r).asDouble());
            }
            int cmp = NumericOperations.compare((AtomicItem) l, (AtomicItem) r);
            return numOp.test(cmp, 0);
        }
        if (lIsNum && r instanceof UntypedAtomic) {
            try {
                return numOp.test(((AtomicItem) l).asDouble(), Double.parseDouble(r.stringValue()));
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to double: " + r.stringValue(), e);
            }
        }
        if (rIsNum && l instanceof UntypedAtomic) {
            try {
                return numOp.test(Double.parseDouble(l.stringValue()), ((AtomicItem) r).asDouble());
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to double: " + l.stringValue(), e);
            }
        }

        if (!bc) {
            if (!isStringCompatible(l) || !isStringCompatible(r)) {
                throw new XsltTypeError("XPTY0004", "Cannot compare incompatible atomic types: "
                        + l.getClass().getSimpleName() + " and " + r.getClass().getSimpleName() + " in XPath 2.0+ mode");
            }
        }

        String defColl = (ctx != null && ctx.defaultCollation() != null) ? ctx.defaultCollation() : CollationContext.getDefaultCollation();
        Collation collation = CollationRegistry.getCollation(defColl);
        return strOp.test(l.stringValue(), r.stringValue(), collation);
    }

    private static boolean isStringCompatible(Item item) {
        return item instanceof StringValue || item instanceof AnyUriValue || item instanceof UntypedAtomic || item instanceof DoeStringValue;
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

    static Sequence arithmetic(Sequence left, Sequence right, BinaryOp op, DynamicContext ctx) {
        boolean bc = isBackwardsCompatible(ctx);
        if (!bc && (left.isEmpty() || right.isEmpty())) return Sequence.empty();
        Sequence atomLeft = left.isEmpty() && bc ? DoubleValue.NaN : XdmCoercion.atomize(left);
        Sequence atomRight = right.isEmpty() && bc ? DoubleValue.NaN : XdmCoercion.atomize(right);
        if (bc) {
            if (atomLeft.isEmpty()) atomLeft = DoubleValue.NaN;
            if (atomRight.isEmpty()) atomRight = DoubleValue.NaN;
        } else {
            if (atomLeft.isEmpty() || atomRight.isEmpty()) return Sequence.empty();
        }
        if (!bc && (atomLeft.size() > 1 || atomRight.size() > 1)) {
            throw new XsltTypeError("XPTY0004", "Arithmetic operand sequence has more than one item");
        }
        Item l = atomLeft.head();
        Item r = atomRight.head();

        // Duration / Date / Time arithmetic
        if (l instanceof DurationValue dv && XPathEvaluator.isNumericItem(r)) {
            double factor = (r instanceof AtomicItem ai && XPathEvaluator.isNumericItem(ai) ? ai.asDouble() : Double.parseDouble(r.stringValue()));
            if (op == BinaryOp.MULTIPLY) return dv.multiply(factor);
            if (op == BinaryOp.DIV) {
                if (factor == 0.0) throw new XsltDynamicError("FOAR0001", "Division by zero");
                return dv.divide(factor);
            }
        }
        if (r instanceof DurationValue dv && XPathEvaluator.isNumericItem(l) && op == BinaryOp.MULTIPLY) {
            double factor = (l instanceof AtomicItem ai && XPathEvaluator.isNumericItem(ai) ? ai.asDouble() : Double.parseDouble(l.stringValue()));
            return dv.multiply(factor);
        }
        if (l instanceof DurationValue dv1 && r instanceof DurationValue dv2) {
            if (op == BinaryOp.MINUS) return dv1.subtract(dv2);
            if (op == BinaryOp.PLUS) return dv1.add(dv2);
            if (op == BinaryOp.DIV) {
                if (dv1.durationType() == AtomicType.YEAR_MONTH_DURATION && dv2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
                    if (dv2.totalMonths() == 0) throw new XsltDynamicError("FOAR0001", "Division by zero");
                    return DecimalValue.of(BigDecimal.valueOf(dv1.totalMonths()).divide(BigDecimal.valueOf(dv2.totalMonths()), MathContext.DECIMAL128).stripTrailingZeros());
                }
                if (dv1.durationType() == AtomicType.DAY_TIME_DURATION && dv2.durationType() == AtomicType.DAY_TIME_DURATION) {
                    if (dv2.totalSeconds() == 0.0) throw new XsltDynamicError("FOAR0001", "Division by zero");
                    return DecimalValue.of(BigDecimal.valueOf(dv1.totalSeconds()).divide(BigDecimal.valueOf(dv2.totalSeconds()), MathContext.DECIMAL128).stripTrailingZeros());
                }
                throw new XsltTypeError("XPTY0004", "Cannot divide durations of different types: " + dv1 + " div " + dv2);
            }
        }
        if (l instanceof DateTimeValue dt1 && r instanceof DateTimeValue dt2 && op == BinaryOp.MINUS) {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset off1 = dt1.offset() != null ? dt1.offset() : (dt2.offset() != null ? defaultTz : null);
            ZoneOffset off2 = dt2.offset() != null ? dt2.offset() : (dt1.offset() != null ? defaultTz : null);
            if (off1 != null && off2 != null) {
                long sec1 = dt1.asLocalDateTime().atOffset(off1).toInstant().getEpochSecond();
                int nano1 = dt1.asLocalDateTime().getNano();
                long sec2 = dt2.asLocalDateTime().atOffset(off2).toInstant().getEpochSecond();
                int nano2 = dt2.asLocalDateTime().getNano();
                double diffSecs = (sec1 - sec2) + (nano1 - nano2) / 1_000_000_000.0;
                return DurationValue.ofSeconds(diffSecs);
            } else {
                long sec1 = dt1.asLocalDateTime().toEpochSecond(ZoneOffset.UTC);
                int nano1 = dt1.asLocalDateTime().getNano();
                long sec2 = dt2.asLocalDateTime().toEpochSecond(ZoneOffset.UTC);
                int nano2 = dt2.asLocalDateTime().getNano();
                double diffSecs = (sec1 - sec2) + (nano1 - nano2) / 1_000_000_000.0;
                return DurationValue.ofSeconds(diffSecs);
            }
        }
        if (l instanceof DateValue d1 && r instanceof DateValue d2 && op == BinaryOp.MINUS) {
            if (d1.offset() != null || d2.offset() != null) {
                ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
                ZoneOffset off1 = d1.offset() != null ? d1.offset() : defaultTz;
                ZoneOffset off2 = d2.offset() != null ? d2.offset() : defaultTz;
                long sec1 = d1.asLocalDate().atStartOfDay().atOffset(off1).toInstant().getEpochSecond();
                long sec2 = d2.asLocalDate().atStartOfDay().atOffset(off2).toInstant().getEpochSecond();
                return DurationValue.ofSeconds((double) (sec1 - sec2));
            } else {
                long days = java.time.temporal.ChronoUnit.DAYS.between(d2.asLocalDate(), d1.asLocalDate());
                return DurationValue.ofSeconds(days * 86400.0);
            }
        }
        if (l instanceof TimeValue t1 && r instanceof TimeValue t2 && op == BinaryOp.MINUS) {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset off1 = t1.offset() != null ? t1.offset() : (t2.offset() != null ? defaultTz : null);
            ZoneOffset off2 = t2.offset() != null ? t2.offset() : (t1.offset() != null ? defaultTz : null);
            LocalDate epoch = LocalDate.of(1972, 1, 1);
            if (off1 != null && off2 != null) {
                long sec1 = epoch.atTime(t1.asLocalTime()).atOffset(off1).toInstant().getEpochSecond();
                int nano1 = t1.asLocalTime().getNano();
                long sec2 = epoch.atTime(t2.asLocalTime()).atOffset(off2).toInstant().getEpochSecond();
                int nano2 = t2.asLocalTime().getNano();
                double diffSecs = (sec1 - sec2) + (nano1 - nano2) / 1_000_000_000.0;
                return DurationValue.ofSeconds(diffSecs);
            } else {
                long sec1 = t1.asLocalTime().toSecondOfDay();
                int nano1 = t1.asLocalTime().getNano();
                long sec2 = t2.asLocalTime().toSecondOfDay();
                int nano2 = t2.asLocalTime().getNano();
                double diffSecs = (sec1 - sec2) + (nano1 - nano2) / 1_000_000_000.0;
                return DurationValue.ofSeconds(diffSecs);
            }
        }
        if (l instanceof DateValue dateVal && r instanceof DurationValue durVal && (op == BinaryOp.PLUS || op == BinaryOp.MINUS)) {
            DurationValue eff = (op == BinaryOp.MINUS) ? durVal.multiply(-1.0) : durVal;
            return DateValue.of(eff.addToDate(dateVal.asLocalDate()), dateVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof DateValue dateVal && op == BinaryOp.PLUS) {
            return DateValue.of(durVal.addToDate(dateVal.asLocalDate()), dateVal.offset());
        }
        if (l instanceof TimeValue timeVal && r instanceof DurationValue durVal && (op == BinaryOp.PLUS || op == BinaryOp.MINUS)) {
            DurationValue eff = (op == BinaryOp.MINUS) ? durVal.multiply(-1.0) : durVal;
            return TimeValue.of(eff.addToTime(timeVal.asLocalTime()), timeVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof TimeValue timeVal && op == BinaryOp.PLUS) {
            return TimeValue.of(durVal.addToTime(timeVal.asLocalTime()), timeVal.offset());
        }
        if (l instanceof DateTimeValue dtVal && r instanceof DurationValue durVal && (op == BinaryOp.PLUS || op == BinaryOp.MINUS)) {
            DurationValue eff = (op == BinaryOp.MINUS) ? durVal.multiply(-1.0) : durVal;
            return DateTimeValue.of(eff.addToDateTime(dtVal.asLocalDateTime()), dtVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof DateTimeValue dtVal && op == BinaryOp.PLUS) {
            return DateTimeValue.of(durVal.addToDateTime(dtVal.asLocalDateTime()), dtVal.offset());
        }

        if (TransformRuntime.isCurrentBackwardsCompatible()) {
            if (l instanceof StringValue sv) {
                try {
                    l = DoubleValue.of(Double.parseDouble(sv.stringValue().trim()));
                } catch (Exception ignored) {}
            }
            if (r instanceof StringValue sv) {
                try {
                    r = DoubleValue.of(Double.parseDouble(sv.stringValue().trim()));
                } catch (Exception ignored) {}
            }
        }

        if (l instanceof AtomicItem al && r instanceof AtomicItem ar) {
            return switch (op) {
                case PLUS -> NumericOperations.add(al, ar);
                case MINUS -> NumericOperations.subtract(al, ar);
                case MULTIPLY -> NumericOperations.multiply(al, ar);
                case DIV -> NumericOperations.divide(al, ar);
                case IDIV -> NumericOperations.integerDivide(al, ar);
                case MOD -> NumericOperations.mod(al, ar);
                default -> throw new IllegalArgumentException("Unsupported arithmetic op: " + op);
            };
        }
        throw new XsltTypeError("XPTY0004", "Unsupported operands for arithmetic: " + l + ", " + r);
    }

    @FunctionalInterface
    interface DoublePredicate { boolean test(double a, double b); }

    @FunctionalInterface
    interface StringPredicate { boolean test(String a, String b, Collation collation); }
}
