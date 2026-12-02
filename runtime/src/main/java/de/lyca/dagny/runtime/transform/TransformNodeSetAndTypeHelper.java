// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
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
 * Runtime execution helper for XPath concat (||), range (to), node-set operations
 * (|, intersect, except), and node identity/order comparisons (is, &lt;&lt;, &gt;&gt;).
 */
public final class TransformNodeSetAndTypeHelper {

    private TransformNodeSetAndTypeHelper() {}

    public static Sequence concatOperator(Controller ctrl, Sequence left, Sequence right) {
        String s1 = evalConcatOperand(left != null ? left : Sequence.empty());
        String s2 = evalConcatOperand(right != null ? right : Sequence.empty());
        return StringValue.of(s1 + s2);
    }

    private static String evalConcatOperand(Sequence seq) {
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.size() > 1) {
            throw new XsltTypeError("XPTY0004",
                    "Operands to '||' must not contain more than one item (got " + atomized.size() + ")");
        }
        return atomized.isEmpty() ? "" : atomized.head().stringValue();
    }

    public static Sequence range(Controller ctrl, Sequence left, Sequence right) {
        Controller effective = ctrl != null ? ctrl : Controller.current();
        boolean bc = effective != null && effective.isBackwardsCompatible();
        return range(left, right, bc);
    }

    public static Sequence range(Sequence left, Sequence right, boolean backwardsCompatible) {
        IntegerItem startItem = toRangeOperand(left != null ? left : Sequence.empty(), backwardsCompatible);
        IntegerItem endItem = toRangeOperand(right != null ? right : Sequence.empty(), backwardsCompatible);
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

    public static Sequence union(Controller ctrl, Sequence left, Sequence right) {
        if (left == null) left = Sequence.empty();
        if (right == null) right = Sequence.empty();
        if (left instanceof NodeSequence nsLeft && right instanceof NodeSequence nsRight
                && nsLeft.nodeStore() == nsRight.nodeStore()) {
            return nsLeft.union(nsRight);
        }
        if (left instanceof NodeSequence nsLeft && right.isEmpty()) {
            return nsLeft.toCanonicalNodeSequence();
        }
        if (left.isEmpty() && right instanceof NodeSequence nsRight) {
            return nsRight.toCanonicalNodeSequence();
        }
        List<XdmNode> leftNodes = toNodeList(left);
        List<XdmNode> rightNodes = toNodeList(right);
        List<XdmNode> combined = new ArrayList<>(leftNodes.size() + rightNodes.size());
        combined.addAll(leftNodes);
        combined.addAll(rightNodes);
        return toDocumentOrderedSequence(combined);
    }

    public static Sequence intersect(Controller ctrl, Sequence left, Sequence right) {
        if (left == null) left = Sequence.empty();
        if (right == null) right = Sequence.empty();
        if (left instanceof NodeSequence nsLeft && right instanceof NodeSequence nsRight
                && nsLeft.nodeStore() == nsRight.nodeStore()) {
            return nsLeft.intersect(nsRight);
        }
        if ((left instanceof NodeSequence && right.isEmpty()) || (left.isEmpty() && right instanceof NodeSequence)) {
            return Sequence.empty();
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
        return toDocumentOrderedSequence(common);
    }

    public static Sequence except(Controller ctrl, Sequence left, Sequence right) {
        if (left == null) left = Sequence.empty();
        if (right == null) right = Sequence.empty();
        if (left instanceof NodeSequence nsLeft && right instanceof NodeSequence nsRight
                && nsLeft.nodeStore() == nsRight.nodeStore()) {
            return nsLeft.except(nsRight);
        }
        if (left instanceof NodeSequence nsLeft && right.isEmpty()) {
            return nsLeft.toCanonicalNodeSequence();
        }
        if (left.isEmpty() && right instanceof NodeSequence) {
            return Sequence.empty();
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
        return toDocumentOrderedSequence(diff);
    }

    public static Sequence nodeIs(Controller ctrl, Sequence left, Sequence right) {
        if (left == null || right == null || left.isEmpty() || right.isEmpty()) return Sequence.empty();
        if (left.size() != 1 || right.size() != 1) {
            throw new XsltDynamicError("XPTY0004", "Operands to 'is' must be single nodes");
        }
        Item li = left.head();
        Item ri = right.head();
        if (!(li instanceof XdmNode ln) || !(ri instanceof XdmNode rn)) {
            throw new XsltDynamicError("XPTY0004", "Operands to 'is' must be nodes");
        }
        if (ln instanceof NodeItem lni && rn instanceof NodeItem rni) {
            return BooleanValue.of(lni.nodeStore() == rni.nodeStore() && lni.nodeId() == rni.nodeId());
        }
        return BooleanValue.of(ln.equals(rn));
    }

    public static Sequence nodeBefore(Controller ctrl, Sequence left, Sequence right) {
        if (left == null || right == null || left.isEmpty() || right.isEmpty()) return Sequence.empty();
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
                return BooleanValue.of(compareStores(lni.nodeStore(), rni.nodeStore()) < 0);
            }
            return BooleanValue.of(lni.nodeStore().compareDocumentOrder(lni.nodeId(), rni.nodeId()) < 0);
        }
        if (ln instanceof StreamedNodeItem lsn && rn instanceof StreamedNodeItem rsn) {
            return BooleanValue.of(lsn.depth() < rsn.depth());
        }
        return BooleanValue.FALSE;
    }

    public static Sequence nodeAfter(Controller ctrl, Sequence left, Sequence right) {
        if (left == null || right == null || left.isEmpty() || right.isEmpty()) return Sequence.empty();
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
                return BooleanValue.of(compareStores(lni.nodeStore(), rni.nodeStore()) > 0);
            }
            return BooleanValue.of(lni.nodeStore().compareDocumentOrder(lni.nodeId(), rni.nodeId()) > 0);
        }
        if (ln instanceof StreamedNodeItem lsn && rn instanceof StreamedNodeItem rsn) {
            return BooleanValue.of(lsn.depth() > rsn.depth());
        }
        return BooleanValue.FALSE;
    }

    public static List<NodeItem> sortAndDeduplicateNodeItems(List<NodeItem> nodes) {
        if (nodes.size() <= 1) return nodes;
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
            for (int i = 0; i < len; i++) nodeIds[i] = nodes.get(i).nodeId();
            NodeSequence seq = NodeSequence.sortAndDeduplicate(firstStore, nodeIds, len);
            int sz = seq.size();
            int[] sortedIds = seq.nodeIds();
            List<NodeItem> result = new ArrayList<>(sz);
            for (int i = 0; i < sz; i++) result.add(NodeItem.of(firstStore, sortedIds[i]));
            return result;
        }
        List<NodeItem> distinct = new ArrayList<>();
        Set<NodeItem> seen = new HashSet<>();
        for (NodeItem ni : nodes) {
            if (seen.add(ni)) distinct.add(ni);
        }
        distinct.sort((a, b) -> a.nodeStore() == b.nodeStore() ? a.nodeStore().compareDocumentOrder(a.nodeId(), b.nodeId()) : compareStores(a.nodeStore(), b.nodeStore()));
        return distinct;
    }

    public static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        if (nodes.isEmpty()) return Sequence.empty();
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
            for (int i = 0; i < len; i++) nodeIds[i] = nodes.get(i).nodeId();
            return NodeSequence.sortAndDeduplicate(firstStore, nodeIds, len);
        }
        List<NodeItem> sorted = sortAndDeduplicateNodeItems(nodes);
        return Sequence.of(sorted.toArray(Item[]::new));
    }

    public static Sequence toDocumentOrderedSequence(List<XdmNode> nodes) {
        if (nodes.isEmpty()) return Sequence.empty();
        boolean allNodeItems = true;
        for (XdmNode n : nodes) {
            if (!(n instanceof NodeItem)) {
                allNodeItems = false;
                break;
            }
        }
        if (allNodeItems) {
            List<NodeItem> niList = new ArrayList<>(nodes.size());
            for (XdmNode n : nodes) niList.add((NodeItem) n);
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
            if (!found) distinct.add(xn);
        }
        distinct.sort(TransformNodeSetAndTypeHelper::compareXdmNodes);
        return Sequence.of(distinct.toArray(Item[]::new));
    }

    private static int getNodeDepth(XdmNode node) {
        if (node instanceof StreamedNodeItem sni) return sni.depth();
        if (node instanceof NodeItem ni) {
            int d = 0;
            for (int p = ni.nodeStore().getParent(ni.nodeId()); p != -1; p = ni.nodeStore().getParent(p)) d++;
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
        if (getNodeDepth(a) != getNodeDepth(b)) return false;
        return a.nodeKind() != NodeKind.ATTRIBUTE || Objects.equals(a.stringValue(), b.stringValue());
    }

    private static int compareXdmNodes(XdmNode a, XdmNode b) {
        if (a == b) return 0;
        if (a instanceof NodeItem na && b instanceof NodeItem nb) {
            if (na.nodeStore() == nb.nodeStore()) {
                return na.nodeStore().compareDocumentOrder(na.nodeId(), nb.nodeId());
            }
            return compareStores(na.nodeStore(), nb.nodeStore());
        }
        int depthA = getNodeDepth(a);
        int depthB = getNodeDepth(b);
        if (depthA != depthB) return Integer.compare(depthA, depthB);
        if (a.nodeKind() != b.nodeKind()) {
            if (a.nodeKind() == NodeKind.ELEMENT) return -1;
            if (b.nodeKind() == NodeKind.ELEMENT) return 1;
        }
        return 0;
    }

    private static int compareStores(NodeStore a, NodeStore b) {
        String ua = a.getDocumentUri();
        String ub = b.getDocumentUri();
        boolean hasA = ua != null && !ua.isEmpty();
        boolean hasB = ub != null && !ub.isEmpty();
        if (hasA != hasB) {
            return hasA ? -1 : 1;
        }
        return Long.compare(a.documentId(), b.documentId());
    }

    private static List<XdmNode> toNodeList(Sequence seq) {
        List<XdmNode> list = new ArrayList<>();
        if (seq instanceof NodeSequence ns) {
            int sz = ns.size();
            for (int i = 0; i < sz; i++) list.add((NodeItem) ns.itemAt(i));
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
}
