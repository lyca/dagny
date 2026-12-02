// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.NodeTest;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.streaming.StaxStreamCursor;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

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
                result.add(new StepExpr(Axis.DESCENDANT, next.nodeTest(), next.predicates(), next.location(), next.staticType(), next.resolvedName()));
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

        boolean hasUpwardAxis = steps.stream().anyMatch(s ->
                s.axis() == Axis.ANCESTOR || s.axis() == Axis.ANCESTOR_OR_SELF || s.axis() == Axis.PARENT);
        boolean isPureLocalStep = steps.stream().allMatch(s ->
                s.axis() == Axis.ATTRIBUTE || s.axis() == Axis.SELF);
        boolean shouldMaterialize = !isPureLocalStep && sni.nodeKind() == NodeKind.DOCUMENT;
        if (shouldMaterialize && sni.streamContext() != null) {
            NodeItem doc = sni.streamContext().getOrMaterializeDocument();
            if (doc != null) {
                List<NodeItem> currentNodes;
                if (sni.nodeKind() == NodeKind.DOCUMENT) {
                    currentNodes = List.of(doc);
                } else {
                    int rootElemId = doc.nodeStore().getDocumentElement();
                    currentNodes = rootElemId >= 0 ? List.of(NodeItem.of(doc.nodeStore(), rootElemId)) : List.of(doc);
                }
                for (StepExpr step : steps) {
                    currentNodes = XPathEvaluator.evalStep(currentNodes, step, ctx);
                }
                return XPathEvaluator.toDocumentOrderedNodeSequence(currentNodes);
            }
        }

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
                                                    new StepExpr(Axis.DESCENDANT, step.nodeTest(), step.predicates(), step.location(), step.staticType(), step.resolvedName()),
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
                        if (currentSni.nodeKind() == NodeKind.ATTRIBUTE || currentSni.nodeKind() == NodeKind.TEXT) {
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
                        } else if (currentSni.depth() == 1 && currentSni.nodeKind() != NodeKind.DOCUMENT && currentSni.streamContext() != null) {
                            StreamedNodeItem docNode = new StreamedNodeItem(currentSni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", null);
                            if (matchesStreamedNodeTest(step.nodeTest(), docNode) && testStreamedPredicates(step.predicates(), docNode, ctx, 1)) {
                                next.add(docNode);
                            }
                        }
                    } else if (step.axis() == Axis.ANCESTOR || step.axis() == Axis.ANCESTOR_OR_SELF) {
                        if (currentSni.streamContext() != null && currentSni.streamContext().cursor() != null) {
                            List<StaxStreamCursor.AncestorElement> allAncestors =
                                    currentSni.streamContext().cursor().getAncestorStack();
                            int ancLimit = currentSni.nodeKind() == NodeKind.ATTRIBUTE
                                    ? Math.min(currentSni.depth(), allAncestors.size())
                                    : Math.min(currentSni.depth() - 1, allAncestors.size());

                            List<StreamedNodeItem> candidates = new ArrayList<>();
                            if (step.axis() == Axis.ANCESTOR_OR_SELF) {
                                if (matchesStreamedNodeTest(step.nodeTest(), currentSni)) {
                                    candidates.add(currentSni);
                                }
                            }
                            for (int a = ancLimit - 1; a >= 0; a--) {
                                StaxStreamCursor.AncestorElement p = allAncestors.get(a);
                                StreamedNodeItem ancItem = StreamedNodeItem.forAncestor(
                                        currentSni.streamContext(), p, a + 1);
                                if (matchesStreamedNodeTest(step.nodeTest(), ancItem)) {
                                    candidates.add(ancItem);
                                }
                            }
                            if (currentSni.nodeKind() != NodeKind.DOCUMENT) {
                                StreamedNodeItem docNode = new StreamedNodeItem(currentSni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", null);
                                if (matchesStreamedNodeTest(step.nodeTest(), docNode)) {
                                    candidates.add(docNode);
                                }
                            }

                            for (XPathNode pred : step.predicates()) {
                                List<StreamedNodeItem> nextCandidates = new ArrayList<>();
                                int count = candidates.size();
                                for (int i = 0; i < count; i++) {
                                    StreamedNodeItem cand = candidates.get(i);
                                    DynamicContext stepCtx = createPredicateContext(ctx, cand, i + 1, count);
                                    Sequence res = XPathEvaluator.eval(pred, stepCtx);
                                    Item head = res != null ? res.head() : null;
                                    if (res != null && res.size() == 1 && head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                                        if (XPathEvaluator.matchesPosition(ai, i + 1)) {
                                            nextCandidates.add(cand);
                                        }
                                    } else if (XdmCoercion.effectiveBooleanValue(res)) {
                                        nextCandidates.add(cand);
                                    }
                                }
                                candidates = nextCandidates;
                            }

                            Collections.reverse(candidates);
                            next.addAll(candidates);
                        }
                    }
                } else if (itm instanceof NodeItem ni) {
                    grounded.add(ni);
                }
            }
            if (!grounded.isEmpty()) {
                next.addAll(XPathEvaluator.evalStep(grounded, step, ctx));
            }
            boolean allNodeItems = true;
            for (Item itm : next) {
                if (!(itm instanceof NodeItem)) {
                    allNodeItems = false;
                    break;
                }
            }
            if (allNodeItems && !next.isEmpty()) {
                List<NodeItem> niList = new ArrayList<>(next.size());
                for (Item itm : next) {
                    niList.add((NodeItem) itm);
                }
                next = new ArrayList<>(XPathEvaluator.sortAndDeduplicateNodeItems(niList));
            } else if (!next.isEmpty()) {
                List<Item> distinct = new ArrayList<>(next.size());
                Set<Item> seen = new HashSet<>();
                for (Item itm : next) {
                    if (seen.add(itm)) {
                        distinct.add(itm);
                    }
                }
                next = distinct;
            }
            current = next;
            if (current.isEmpty()) {
                return Sequence.empty();
            }
        }
        if (current.isEmpty()) return Sequence.empty();
        boolean allNodeItems = true;
        for (Item itm : current) {
            if (!(itm instanceof NodeItem)) {
                allNodeItems = false;
                break;
            }
        }
        if (allNodeItems) {
            List<NodeItem> niList = new ArrayList<>(current.size());
            for (Item itm : current) {
                niList.add((NodeItem) itm);
            }
            return XPathEvaluator.toDocumentOrderedNodeSequence(niList);
        }
        if (current.size() == 1) return current.get(0);
        return Sequence.of(current.toArray(Item[]::new));
    }

    private static DynamicContext createPredicateContext(DynamicContext ctx, Item cand, int pos, int size) {
        NodeStore candStore = cand instanceof NodeItem ni ? ni.nodeStore() : null;
        int candNodeId = cand instanceof NodeItem ni ? ni.nodeId() : NodeStore.NULL_NODE;
        return new DynamicContext(
                ctx.controller(),
                candStore,
                candNodeId,
                pos,
                size,
                ctx.vars(),
                cand,
                ctx.currentNode(),
                ctx.currentItem(),
                true,
                false,
                ctx.isDynamicEvaluation(),
                ctx.baseUri(),
                ctx.isSchemaAware(),
                ctx.defaultCollation(),
                ctx.isStaticContext(),
                ctx.slots(),
                ctx.insideFunctionItem(),
                ctx.inScopeNamespaces()
        );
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
            DynamicContext predCtx = createPredicateContext(ctx, item, pos, -1);
            Sequence res = XPathEvaluator.eval(pred, predCtx);
            Item head = res != null ? res.head() : null;
            if (res != null && res.size() == 1 && head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                if (!XPathEvaluator.matchesPosition(ai, pos)) {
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
            DynamicContext predCtx = createPredicateContext(ctx, item, position, -1);
            Sequence res = XPathEvaluator.eval(pred, predCtx);
            Item head = res != null ? res.head() : null;
            if (res != null && res.size() == 1 && head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                if (!XPathEvaluator.matchesPosition(ai, position)) {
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
