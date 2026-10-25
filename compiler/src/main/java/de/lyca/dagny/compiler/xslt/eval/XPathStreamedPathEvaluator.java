package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.streaming.StaxStreamCursor;
import de.lyca.dagny.runtime.xdm.*;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

final class XPathStreamedPathEvaluator {
    private XPathStreamedPathEvaluator() {}

    static List<StepExpr> normalizeStreamedSteps(List<StepExpr> steps) {
        if (steps.size() < 2) return steps;
        List<StepExpr> result = new ArrayList<>(steps.size());
        for (int i = 0; i < steps.size(); i++) {
            StepExpr s = steps.get(i);
            if (s.axis() == Axis.DESCENDANT_OR_SELF
                    && s.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.ANY
                    && (s.predicates() == null || s.predicates().isEmpty())
                    && i + 1 < steps.size() && steps.get(i + 1).axis() == Axis.CHILD) {
                StepExpr next = steps.get(i + 1);
                result.add(new StepExpr(Axis.DESCENDANT, next.nodeTest(), next.predicates(), next.location()));
                i++;
            } else {
                result.add(s);
            }
        }
        return result;
    }

    static Sequence evalStreamedPath(StreamedNodeItem sni, List<StepExpr> steps, DynamicContext ctx) {
        if (steps.isEmpty()) {
            return sni;
        }
        steps = normalizeStreamedSteps(steps);
        List<Item> current = List.of(sni);
        for (StepExpr step : steps) {
            List<Item> next = new ArrayList<>();
            List<NodeItem> grounded = new ArrayList<>();
            for (Item itm : current) {
                if (itm instanceof StreamedNodeItem currentSni) {
                    if (step.axis() == Axis.ATTRIBUTE) {
                        if (step.nodeTest() instanceof NameTest nt) {
                            StreamedNodeItem attr = currentSni.getAttribute(nt.localName(), nt.uri());
                            if (attr != null && testStreamedPredicates(step.predicates(), attr, ctx, 1)) {
                                next.add(attr);
                            }
                        } else if (step.nodeTest() instanceof WildcardTest wt) {
                            int attrPos = 0;
                            for (StreamedNodeItem attr : currentSni.attributes()) {
                                if (matchesStreamedWildcard(wt, attr)) {
                                    attrPos++;
                                    if (testStreamedPredicates(step.predicates(), attr, ctx, attrPos)) {
                                        next.add(attr);
                                    }
                                }
                            }
                        }
                    } else if (step.axis() == Axis.SELF) {
                        if (matchesStreamedNodeTest(step.nodeTest(), currentSni) && testStreamedPredicates(step.predicates(), currentSni, ctx, ctx.position())) {
                            next.add(currentSni);
                        }
                    } else if (step.axis() == Axis.CHILD && currentSni.nodeKind() == NodeKind.DOCUMENT) {
                        try {
                            StaxStreamCursor c = currentSni.streamContext().cursor();
                            if (c.getEventType() == XMLStreamConstants.START_DOCUMENT || c.depth() == 0) {
                                while (c.hasNext()) {
                                    int ev = c.next();
                                    if (ev == XMLStreamConstants.START_ELEMENT) {
                                        currentSni.streamContext().updateCurrentNode();
                                        StreamedNodeItem rootElem = currentSni.streamContext().currentNode();
                                        if (matchesStreamedNodeTest(step.nodeTest(), rootElem) && testStreamedPredicates(step.predicates(), rootElem, ctx, 1)) {
                                            next.add(rootElem);
                                        }
                                        break;
                                    }
                                }
                            } else if (c.depth() == 1) {
                                StreamedNodeItem rootElem = currentSni.streamContext().currentNode();
                                if (matchesStreamedNodeTest(step.nodeTest(), rootElem) && testStreamedPredicates(step.predicates(), rootElem, ctx, 1)) {
                                    next.add(rootElem);
                                }
                            }
                        } catch (XMLStreamException e) {
                            throw new RuntimeException("Failed to advance stream cursor to root element", e);
                        }
                    } else if (step.axis() == Axis.CHILD && currentSni.nodeKind() == NodeKind.ELEMENT) {
                        try {
                            StreamContext sCtx = currentSni.streamContext();
                            int parentDepth = currentSni.depth();
                            int[] predPositions = new int[step.predicates() != null ? step.predicates().size() : 0];
                            boolean onlyElements = step.nodeTest() instanceof NameTest
                                    || step.nodeTest() instanceof WildcardTest
                                    || (step.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.ELEMENT);
                            if (onlyElements) {
                                while (sCtx.nextChildElement(parentDepth)) {
                                    StreamedNodeItem childItem = sCtx.currentNode();
                                    int chDepth = sCtx.depth();
                                    if (matchesStreamedNodeTest(step.nodeTest(), childItem)) {
                                        if (testStreamedPredicates(step.predicates(), childItem, ctx, predPositions)) {
                                            NodeItem materialized = sCtx.cursor().materializeSnapshotSubtree();
                                            next.add(materialized);
                                        }
                                    }
                                    if (childItem.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                                        sCtx.cursor().skipSubtree(chDepth);
                                    }
                                }
                            } else {
                                while (sCtx.nextChildNode(parentDepth)) {
                                    StreamedNodeItem childItem = sCtx.currentNode();
                                    int chDepth = sCtx.depth();
                                    if (matchesStreamedNodeTest(step.nodeTest(), childItem)) {
                                        if (testStreamedPredicates(step.predicates(), childItem, ctx, predPositions)) {
                                            if (childItem.nodeKind() == NodeKind.ELEMENT) {
                                                NodeItem materialized = sCtx.cursor().materializeSnapshotSubtree();
                                                next.add(materialized);
                                            } else {
                                                next.add(childItem);
                                            }
                                        }
                                    }
                                    if (childItem.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                                        sCtx.cursor().skipSubtree(chDepth);
                                    }
                                }
                            }
                        } catch (XMLStreamException e) {
                            throw new RuntimeException("Failed while streaming child elements", e);
                        }
                    } else if (step.axis() == Axis.DESCENDANT_OR_SELF) {
                        if (currentSni.streamContext() != null && currentSni.streamContext().cursor() != null
                                && (currentSni.nodeKind() == NodeKind.DOCUMENT
                                    || (currentSni.nodeKind() == NodeKind.ELEMENT && currentSni.depth() == currentSni.streamContext().cursor().depth()
                                        && currentSni.streamContext().cursor().getEventType() == XMLStreamConstants.START_ELEMENT))) {
                            NodeItem snap = currentSni.snapshot();
                            next.addAll(XPathEvaluator.evalStep(List.of(snap), step, ctx));
                        } else {
                            if (matchesStreamedNodeTest(step.nodeTest(), currentSni) && testStreamedPredicates(step.predicates(), currentSni, ctx, ctx.position())) {
                                next.add(currentSni);
                            }
                        }
                    } else if (step.axis() == Axis.DESCENDANT) {
                        try {
                            StreamContext sCtx = currentSni.streamContext();
                            StaxStreamCursor cursor = sCtx.cursor();
                            int startDepth = currentSni.depth();
                            int[] predPositions = new int[step.predicates() != null ? step.predicates().size() : 0];
                            while (cursor.hasNext()) {
                                int ev = cursor.next();
                                if (ev == XMLStreamConstants.START_ELEMENT) {
                                    sCtx.updateCurrentNode();
                                    StreamedNodeItem descItem = sCtx.currentNode();
                                    if (matchesStreamedNodeTest(step.nodeTest(), descItem)) {
                                        if (testStreamedPredicates(step.predicates(), descItem, ctx, predPositions)) {
                                            NodeItem materialized = cursor.materializeSnapshotSubtree();
                                            next.add(materialized);
                                            List<NodeItem> nestedDescendants = XPathEvaluator.evalStep(
                                                    List.of(materialized),
                                                    new StepExpr(Axis.DESCENDANT, step.nodeTest(), step.predicates(), step.location()),
                                                    ctx
                                            );
                                            if (nestedDescendants != null && !nestedDescendants.isEmpty()) {
                                                next.addAll(nestedDescendants);
                                            }
                                        }
                                    }
                                } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA
                                        || ev == XMLStreamConstants.COMMENT || ev == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                                    sCtx.updateCurrentNode();
                                    StreamedNodeItem descItem = sCtx.currentNode();
                                    if (matchesStreamedNodeTest(step.nodeTest(), descItem)) {
                                        if (testStreamedPredicates(step.predicates(), descItem, ctx, predPositions)) {
                                            next.add(descItem);
                                        }
                                    }
                                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                                    if (startDepth == 0 ? cursor.depth() == 0 : cursor.depth() < startDepth) {
                                        sCtx.updateCurrentNode();
                                        break;
                                    }
                                }
                            }
                        } catch (XMLStreamException e) {
                            throw new RuntimeException("Failed while streaming descendant elements", e);
                        }
                    } else if (step.axis() == Axis.PARENT) {
                        if (currentSni.nodeKind() == NodeKind.ATTRIBUTE) {
                            if (currentSni.depth() >= 1 && currentSni.streamContext() != null && currentSni.streamContext().cursor() != null) {
                                List<StaxStreamCursor.AncestorElement> allAncestors =
                                        currentSni.streamContext().cursor().getAncestorStack();
                                int parentIdx = currentSni.depth() - 1;
                                if (parentIdx >= 0 && parentIdx < allAncestors.size()) {
                                    StaxStreamCursor.AncestorElement p = allAncestors.get(parentIdx);
                                    StreamedNodeItem parentItem = StreamedNodeItem.forAncestor(
                                            currentSni.streamContext(), p, currentSni.depth());
                                    if (matchesStreamedNodeTest(step.nodeTest(), parentItem) && testStreamedPredicates(step.predicates(), parentItem, ctx, 1)) {
                                        next.add(parentItem);
                                    }
                                }
                            }
                        } else if (currentSni.depth() > 1 && currentSni.streamContext() != null && currentSni.streamContext().cursor() != null) {
                            List<StaxStreamCursor.AncestorElement> allAncestors =
                                    currentSni.streamContext().cursor().getAncestorStack();
                            int parentIdx = currentSni.depth() - 2;
                            if (parentIdx >= 0 && parentIdx < allAncestors.size()) {
                                StaxStreamCursor.AncestorElement p = allAncestors.get(parentIdx);
                                StreamedNodeItem parentItem = StreamedNodeItem.forAncestor(
                                        currentSni.streamContext(), p, currentSni.depth() - 1);
                                if (matchesStreamedNodeTest(step.nodeTest(), parentItem) && testStreamedPredicates(step.predicates(), parentItem, ctx, 1)) {
                                    next.add(parentItem);
                                }
                            }
                        }
                    } else if (step.axis() == Axis.ANCESTOR || step.axis() == Axis.ANCESTOR_OR_SELF) {
                        if (currentSni.streamContext() != null && currentSni.streamContext().cursor() != null) {
                            List<StaxStreamCursor.AncestorElement> allAncestors =
                                    currentSni.streamContext().cursor().getAncestorStack();
                            int ancLimit = Math.min(currentSni.depth() - 1, allAncestors.size());

                            for (int a = 0; a < ancLimit; a++) {
                                StaxStreamCursor.AncestorElement p = allAncestors.get(a);
                                StreamedNodeItem ancItem = StreamedNodeItem.forAncestor(
                                        currentSni.streamContext(), p, a + 1);
                                if (matchesStreamedNodeTest(step.nodeTest(), ancItem) && testStreamedPredicates(step.predicates(), ancItem, ctx, next.size() + 1)) {
                                    next.add(ancItem);
                                }
                            }
                            if (step.axis() == Axis.ANCESTOR_OR_SELF) {
                                if (matchesStreamedNodeTest(step.nodeTest(), currentSni) && testStreamedPredicates(step.predicates(), currentSni, ctx, next.size() + 1)) {
                                    next.add(currentSni);
                                }
                            }
                        }
                    }
                } else if (itm instanceof NodeItem ni) {
                    grounded.add(ni);
                }
            }
            if (!grounded.isEmpty()) {
                next.addAll(XPathEvaluator.evalStep(grounded, step, ctx));
            }
            current = next;
            if (current.isEmpty()) {
                return Sequence.empty();
            }
        }
        if (current.isEmpty()) return Sequence.empty();
        if (current.size() == 1) return current.get(0);
        return Sequence.of(current.toArray(Item[]::new));
    }

    private static boolean matchesStreamedWildcard(WildcardTest wt, StreamedNodeItem node) {
        if (node.nodeKind() != NodeKind.ELEMENT && node.nodeKind() != NodeKind.ATTRIBUTE) return false;
        if (wt.localName() != null && !"*".equals(wt.localName()) && !Objects.equals(wt.localName(), node.localName())) return false;
        if (wt.uri() != null && !"*".equals(wt.uri()) && !Objects.equals(wt.uri(), node.uri())) return false;
        if (wt.prefix() != null && !"*".equals(wt.prefix()) && !Objects.equals(wt.prefix(), node.prefix())) return false;
        return true;
    }

    private static boolean matchesStreamedNodeTest(NodeTest test, StreamedNodeItem node) {
        if (test instanceof NameTest nt) {
            if (node.nodeKind() != NodeKind.ELEMENT && node.nodeKind() != NodeKind.ATTRIBUTE) return false;
            if (!Objects.equals(nt.localName(), node.localName())) return false;
            if (nt.uri() != null) return Objects.equals(nt.uri(), node.uri());
            return node.uri() == null || node.uri().isEmpty();
        } else if (test instanceof WildcardTest wt) {
            return matchesStreamedWildcard(wt, node);
        } else if (test instanceof KindTest kt) {
            return kt.kind() == NodeKind.ANY || kt.kind() == node.nodeKind();
        }
        return false;
    }

    private static boolean testStreamedPredicates(List<XPathNode> predicates, Item item, DynamicContext ctx) {
        return testStreamedPredicates(predicates, item, ctx, 1);
    }

    private static boolean testStreamedPredicates(List<XPathNode> predicates, Item item, DynamicContext ctx, int[] predPositions) {
        if (predicates == null || predicates.isEmpty()) return true;
        for (int i = 0; i < predicates.size(); i++) {
            XPathNode pred = predicates.get(i);
            int pos = ++predPositions[i];
            DynamicContext predCtx = new DynamicContext(ctx.controller(), item, pos, -1, ctx.vars());
            Sequence res = XPathEvaluator.eval(pred, predCtx);
            Item head = res != null ? res.head() : null;
            if (head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                if (Math.round(ai.asDouble()) != pos) {
                    return false;
                }
            } else if (!XdmCoercion.effectiveBooleanValue(res)) {
                return false;
            }
        }
        return true;
    }

    private static boolean testStreamedPredicates(List<XPathNode> predicates, Item item, DynamicContext ctx, int position) {
        if (predicates == null || predicates.isEmpty()) return true;
        for (XPathNode pred : predicates) {
            DynamicContext predCtx = new DynamicContext(ctx.controller(), item, position, -1, ctx.vars());
            Sequence res = XPathEvaluator.eval(pred, predCtx);
            Item head = res != null ? res.head() : null;
            if (head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                if (Math.round(ai.asDouble()) != position) {
                    return false;
                }
            } else if (!XdmCoercion.effectiveBooleanValue(res)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNumeric(AtomicType type) {
        return type == AtomicType.INTEGER || type == AtomicType.DECIMAL ||
               type == AtomicType.DOUBLE || type == AtomicType.FLOAT;
    }
}
