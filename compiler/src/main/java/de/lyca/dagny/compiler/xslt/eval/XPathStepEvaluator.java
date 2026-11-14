package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilter;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.IntConsumer;

final class XPathStepEvaluator {

    private XPathStepEvaluator() {}

    static NodeSequence evalStep(NodeSequence contextNodes, StepExpr step, DynamicContext ctx) {
        if (contextNodes.isEmpty()) {
            return contextNodes;
        }
        AxisKind axis = toRuntimeAxis(step.axis());
        NodeFilter filter = toRuntimeFilter(step);
        NodeStore store = contextNodes.nodeStore();
        int contextCount = contextNodes.size();
        int[] cIds = contextNodes.nodeIds();

        IntBuffer stepBuffer = new IntBuffer(Math.max(contextCount * 4, 16));
        List<XPathNode> predicates = step.predicates();

        if (predicates.isEmpty()) {
            IntConsumer consumer = stepBuffer::add;
            for (int c = 0; c < contextCount; c++) {
                AxisNavigator.iterate(axis, store, cIds[c], filter, consumer);
            }
        } else {
            IntBuffer buf1 = new IntBuffer(16);
            IntBuffer buf2 = new IntBuffer(16);
            IntConsumer candidateCollector = buf1::add;

            for (int c = 0; c < contextCount; c++) {
                buf1.clear();
                AxisNavigator.iterate(axis, store, cIds[c], filter, candidateCollector);
                if (buf1.isEmpty()) {
                    continue;
                }

                IntBuffer current = buf1;
                IntBuffer next = buf2;

                for (XPathNode pred : predicates) {
                    next.clear();
                    int curCount = current.size();
                    for (int i = 0; i < curCount; i++) {
                        int nodeId = current.get(i);
                        DynamicContext stepCtx = new DynamicContext(
                                ctx.controller(), store, nodeId, i + 1, curCount, ctx.vars(), null,
                                ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(),
                                ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation(), ctx.isStaticContext(),
                                ctx.slots(), ctx.insideFunctionItem(), ctx.inScopeNamespaces()
                        );
                        Sequence res = XPathEvaluator.eval(pred, stepCtx);
                        if (res != null && res.size() == 1 && res.head() instanceof AtomicItem ai && XPathEvaluator.isNumeric(ai.atomicType())) {
                            if (XPathEvaluator.matchesPosition(ai, i + 1)) {
                                next.add(nodeId);
                            }
                        } else if (XdmCoercion.effectiveBooleanValue(res)) {
                            next.add(nodeId);
                        }
                    }
                    IntBuffer tmp = current;
                    current = next;
                    next = tmp;
                    if (current.isEmpty()) {
                        break;
                    }
                }
                stepBuffer.addAll(current.array(), current.size());
            }
        }

        return NodeSequence.sortAndDeduplicate(store, stepBuffer.array(), stepBuffer.size());
    }

    public static List<NodeItem> evalStep(List<NodeItem> contextNodes, StepExpr step, DynamicContext ctx) {
        if (contextNodes.isEmpty()) {
            return List.of();
        }
        NodeStore firstStore = contextNodes.get(0).nodeStore();
        boolean allSameStore = true;
        int sz = contextNodes.size();
        for (int i = 0; i < sz; i++) {
            if (contextNodes.get(i).nodeStore() != firstStore) {
                allSameStore = false;
                break;
            }
        }
        if (allSameStore) {
            int[] ids = new int[sz];
            for (int i = 0; i < sz; i++) {
                ids[i] = contextNodes.get(i).nodeId();
            }
            NodeSequence res = evalStep(NodeSequence.of(firstStore, ids, sz), step, ctx);
            int resSz = res.size();
            int[] resIds = res.nodeIds();
            List<NodeItem> list = new ArrayList<>(resSz);
            for (int i = 0; i < resSz; i++) {
                list.add(NodeItem.of(firstStore, resIds[i]));
            }
            return list;
        }

        AxisKind axis = toRuntimeAxis(step.axis());
        NodeFilter filter = toRuntimeFilter(step);

        List<NodeItem> result = new ArrayList<>();
        for (NodeItem c : contextNodes) {
            NodeStore store = c.nodeStore();
            NodeSequence matches = AxisNavigator.select(axis, store, c.nodeId(), filter);
            int matchSize = matches.size();
            int[] matchIds = matches.nodeIds();

            List<NodeItem> currentCandidates = new ArrayList<>(matchSize);
            for (int i = 0; i < matchSize; i++) {
                currentCandidates.add(NodeItem.of(store, matchIds[i]));
            }

            for (XPathNode pred : step.predicates()) {
                List<NodeItem> nextCandidates = new ArrayList<>();
                int count = currentCandidates.size();
                for (int i = 0; i < count; i++) {
                    NodeItem ni = currentCandidates.get(i);
                    DynamicContext stepCtx = new DynamicContext(ctx.controller(), store, ni.nodeId(), i + 1, count, ctx.vars(), ni, ctx.currentNode(), ctx.currentItem(), true, false, ctx.isDynamicEvaluation(), ctx.baseUri(), ctx.isSchemaAware(), ctx.defaultCollation(), ctx.isStaticContext(), ctx.slots(), ctx.insideFunctionItem(), ctx.inScopeNamespaces());
                    Sequence res = XPathEvaluator.eval(pred, stepCtx);
                    if (res != null && res.size() == 1 && res.head() instanceof AtomicItem ai && XPathEvaluator.isNumeric(ai.atomicType())) {
                        if (XPathEvaluator.matchesPosition(ai, i + 1)) {
                            nextCandidates.add(ni);
                        }
                    } else if (XdmCoercion.effectiveBooleanValue(res)) {
                        nextCandidates.add(ni);
                    }
                }
                currentCandidates = nextCandidates;
            }
            result.addAll(currentCandidates);
        }

        return XPathEvaluator.sortAndDeduplicateNodeItems(result);
    }

    static AxisKind toRuntimeAxis(Axis axis) {
        return switch (axis) {
            case CHILD -> AxisKind.CHILD;
            case DESCENDANT -> AxisKind.DESCENDANT;
            case ATTRIBUTE -> AxisKind.ATTRIBUTE;
            case SELF -> AxisKind.SELF;
            case DESCENDANT_OR_SELF -> AxisKind.DESCENDANT_OR_SELF;
            case FOLLOWING_SIBLING -> AxisKind.FOLLOWING_SIBLING;
            case FOLLOWING -> AxisKind.FOLLOWING;
            case NAMESPACE -> AxisKind.NAMESPACE;
            case PARENT -> AxisKind.PARENT;
            case ANCESTOR -> AxisKind.ANCESTOR;
            case PRECEDING_SIBLING -> AxisKind.PRECEDING_SIBLING;
            case PRECEDING -> AxisKind.PRECEDING;
            case ANCESTOR_OR_SELF -> AxisKind.ANCESTOR_OR_SELF;
        };
    }

    static NodeFilter toRuntimeFilter(StepExpr step) {
        if (step.resolvedName() != null && step.nodeTest() instanceof NameTest) {
            var qname = step.resolvedName();
            if (step.axis() == Axis.NAMESPACE) {
                if (!qname.prefix().isEmpty() || !qname.uri().isEmpty()) {
                    return (s, id) -> false;
                }
                final String local = qname.localName();
                return (s, id) -> s.getNodeKind(id) == NodeKind.NAMESPACE && Objects.equals(local, s.getLocalName(id));
            }
            final byte expectedKind = step.axis() == Axis.ATTRIBUTE ? NodeKind.ATTRIBUTE : NodeKind.ELEMENT;
            final String uri = qname.uri();
            final String local = qname.localName();
            if (uri.isEmpty()) {
                return (s, id) -> s.getNodeKind(id) == expectedKind && local.equals(s.getLocalName(id)) && (s.getUri(id) == null || s.getUri(id).isEmpty());
            }
            return (s, id) -> s.getNodeKind(id) == expectedKind && local.equals(s.getLocalName(id)) && uri.equals(s.getUri(id));
        }
        return toRuntimeFilter(step.nodeTest(), step.axis());
    }

    static NodeFilter toRuntimeFilter(NodeTest test, Axis axis) {
        if (test instanceof NameTest nt) {
            if (axis == Axis.NAMESPACE) {
                if (nt.prefix() != null && !nt.prefix().isEmpty()) {
                    return (s, id) -> false;
                }
                return (s, id) -> s.getNodeKind(id) == NodeKind.NAMESPACE && Objects.equals(nt.localName(), s.getLocalName(id));
            }
            if (nt.uri() != null) {
                return NodeFilters.byUriAndLocalName(nt.uri(), nt.localName());
            }
            if (nt.prefix() != null && !nt.prefix().isEmpty()) {
                return (s, id) -> Objects.equals(nt.localName(), s.getLocalName(id)) &&
                        (Objects.equals(nt.prefix(), s.getPrefix(id)) || (s.getUri(id) != null && !s.getUri(id).isEmpty()));
            }
            return (s, id) -> Objects.equals(nt.localName(), s.getLocalName(id)) && (s.getUri(id) == null || s.getUri(id).isEmpty());
        }
        if (test instanceof WildcardTest wt) {
            byte expectedKind = axis == Axis.ATTRIBUTE ? NodeKind.ATTRIBUTE : (axis == Axis.NAMESPACE ? NodeKind.NAMESPACE : NodeKind.ELEMENT);
            if (wt.localName() != null) {
                return (s, id) -> s.getNodeKind(id) == expectedKind &&
                        Objects.equals(wt.localName(), s.getNamePool().getLocalName(s.getNameCode(id)));
            }
            if (wt.uri() != null) {
                return (s, id) -> s.getNodeKind(id) == expectedKind &&
                        Objects.equals(wt.uri(), s.getNamePool().getUri(s.getNameCode(id)));
            }
            if (wt.prefix() != null) {
                return (s, id) -> s.getNodeKind(id) == expectedKind &&
                        Objects.equals(wt.prefix(), s.getNamePool().getPrefix(s.getNameCode(id)));
            }
            return axis == Axis.ATTRIBUTE ? NodeFilters.attributes() : (axis == Axis.NAMESPACE ? NodeFilters.byKind(NodeKind.NAMESPACE) : NodeFilters.elements());
        }
        if (test instanceof KindTest kt) {
            if (kt.kind() == NodeKind.ANY) return NodeFilters.anyNode();
            if (kt.kind() == NodeKind.DOCUMENT && kt.elementTest() != null) {
                return (s, id) -> {
                    if (s.getNodeKind(id) != NodeKind.DOCUMENT) return false;
                    int elemChild = NodeStore.NULL_NODE;
                    for (int c = s.getFirstChild(id); c != NodeStore.NULL_NODE; c = s.getNextSibling(c)) {
                        byte ck = s.getNodeKind(c);
                        if (ck == NodeKind.ELEMENT) {
                            if (elemChild != NodeStore.NULL_NODE) return false;
                            elemChild = c;
                        } else if (ck == NodeKind.TEXT) {
                            String txt = s.getStringValue(c);
                            if (txt != null && !txt.isBlank()) return false;
                        }
                    }
                    if (elemChild == NodeStore.NULL_NODE) return false;
                    NodeFilter subFilter = toRuntimeFilter(kt.elementTest(), Axis.CHILD);
                    return subFilter.test(s, elemChild);
                };
            }
            if (kt.name() != null && !kt.name().equals("*")) {
                String mn = kt.name();
                if (mn.contains(":")) {
                    mn = mn.substring(mn.indexOf(":") + 1);
                }
                final String matchName = mn;
                return (s, id) -> s.getNodeKind(id) == kt.kind() && Objects.equals(matchName, s.getLocalName(id));
            }
            return NodeFilters.byKind(kt.kind());
        }
        return NodeFilters.anyNode();
    }

    static final class IntBuffer {
        private int[] data;
        private int size = 0;

        IntBuffer(int capacity) {
            this.data = new int[Math.max(capacity, 16)];
        }

        void add(int value) {
            if (size == data.length) {
                data = Arrays.copyOf(data, Math.max(data.length * 2, 16));
            }
            data[size++] = value;
        }

        void addAll(int[] values, int length) {
            if (length <= 0) return;
            ensureCapacity(size + length);
            System.arraycopy(values, 0, data, size, length);
            size += length;
        }

        void ensureCapacity(int minCapacity) {
            if (minCapacity > data.length) {
                data = Arrays.copyOf(data, Math.max(data.length * 2, minCapacity));
            }
        }

        int get(int index) {
            return data[index];
        }

        int size() {
            return size;
        }

        boolean isEmpty() {
            return size == 0;
        }

        void clear() {
            size = 0;
        }

        int[] array() {
            return data;
        }
    }
}
