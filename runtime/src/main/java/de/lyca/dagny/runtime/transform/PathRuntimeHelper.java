// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilter;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.IntConsumer;

/**
 * Runtime execution helper for compiled multi-step XPath path expressions,
 * all 13 axes, node tests, step predicates, and postfix filter expressions.
 */
public final class PathRuntimeHelper {

    private static final AxisKind[] AXIS_VALUES = AxisKind.values();

    private PathRuntimeHelper() {}

    // --- Path Entry Resolution ---

    public static Sequence resolveRootSequence(Controller ctrl, NodeStore store, int contextNode) {
        NodeItem ni = resolveSingleContextNode(ctrl, store, contextNode, true);
        NodeStore s = ni.nodeStore();
        int docNode = s.getDocumentNode();
        if (docNode < 0 || s.getNodeKind(docNode) != NodeKind.DOCUMENT) {
            int curr = ni.nodeId();
            while (true) {
                int p = s.getParent(curr);
                if (p < 0) break;
                curr = p;
            }
            if (curr < 0 || s.getNodeKind(curr) != NodeKind.DOCUMENT) {
                throw new DynamicError("XPDY0050", "The root of the tree containing the context node is not a document node");
            }
            docNode = curr;
        }
        return NodeSequence.ofSingle(s, docNode);
    }

    public static Sequence resolveRelativeSequence(Controller ctrl, NodeStore store, int contextNode) {
        if (store != null && contextNode >= 0 && !TransientNodeRegistry.isSyntheticId(contextNode)) {
            return NodeSequence.ofSingle(store, contextNode);
        }
        NodeItem ni = resolveSingleContextNode(ctrl, store, contextNode, false);
        return NodeSequence.ofSingle(ni.nodeStore(), ni.nodeId());
    }

    private static NodeItem resolveSingleContextNode(Controller ctrl, NodeStore store, int contextNode, boolean isAbsolute) {
        Controller effective = ctrl != null ? ctrl : Controller.current();
        if (TransientNodeRegistry.isSyntheticId(contextNode) && effective != null) {
            Item synth = effective.getSyntheticItem(contextNode);
            if (synth instanceof NodeItem ni) {
                return ni;
            }
            if (synth != null) {
                throw new TypeError("XPTY0020", "Context item is not a node for path expression: " + synth);
            }
        }
        if (contextNode < 0 && effective != null) {
            Item iterItem = effective.currentIterationItem();
            if (iterItem instanceof NodeItem ni) {
                return ni;
            }
            if (iterItem != null) {
                throw new TypeError("XPTY0020", "Context item is not a node for path expression: " + iterItem);
            }
        }
        if (store != null && contextNode >= 0) {
            return NodeItem.of(store, contextNode);
        }
        throw new DynamicError("XPDY0002", isAbsolute
                ? "Context item / root document is absent"
                : "Context item is absent for relative path expression");
    }

    public static Sequence toInitialNodeSequence(Sequence initSeq) {
        if (initSeq == null || initSeq.isEmpty()) {
            return Sequence.empty();
        }
        if (initSeq instanceof NodeSequence ns) {
            return ns;
        }
        if (initSeq instanceof NodeItem ni) {
            return NodeSequence.of(ni.nodeStore(), new int[]{ni.nodeId()}, 1);
        }
        List<NodeItem> list = new ArrayList<>(initSeq.size());
        NodeStore firstStore = null;
        boolean sameStore = true;
        SequenceIterator it = initSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                list.add(ni);
                if (firstStore == null) {
                    firstStore = ni.nodeStore();
                } else if (firstStore != ni.nodeStore()) {
                    sameStore = false;
                }
            } else if (item != null) {
                throw new TypeError("XPTY0019", "Path step requires node, found: " + item);
            }
        }
        if (list.isEmpty()) {
            return Sequence.empty();
        }
        if (sameStore && firstStore != null) {
            int sz = list.size();
            int[] ids = new int[sz];
            for (int i = 0; i < sz; i++) {
                ids[i] = list.get(i).nodeId();
            }
            return NodeSequence.of(firstStore, ids, sz);
        }
        return Sequence.of(list.toArray(Item[]::new));
    }

    // --- Unpredicated Step Execution ---

    public static Sequence stepName(Sequence current, int axisOrd, String uri, String local, boolean disallowNsPrefix) {
        AxisKind axis = AXIS_VALUES[axisOrd];
        if (axis == AxisKind.ATTRIBUTE && current instanceof NodeSequence ns) {
            return stepAttributeByName(ns, uri, local);
        }
        return evalUnpredicatedStep(current, axis, store -> resolveNameFilter(store, axis, uri, local, disallowNsPrefix));
    }

    private static Sequence stepAttributeByName(NodeSequence ns, String uri, String local) {
        int contextCount = ns.size();
        if (contextCount == 0) return Sequence.empty();
        NodeStore store = ns.nodeStore();
        int fp = store.getNamePool().findFingerprint(uri != null ? uri : "", local);
        if (fp < 0) return Sequence.empty();
        if (contextCount == 1) {
            int attr = findAttributeByFingerprint(store, ns.firstNodeId(), fp);
            return attr != NodeStore.NULL_NODE ? NodeSequence.ofSingle(store, attr) : Sequence.empty();
        }
        int[] cIds = ns.nodeIds();
        int[] out = new int[contextCount];
        int outCount = 0;
        boolean asc = true;
        for (int c = 0; c < contextCount; c++) {
            int attr = findAttributeByFingerprint(store, cIds[c], fp);
            if (attr != NodeStore.NULL_NODE) {
                if (outCount > 0 && attr <= out[outCount - 1]) asc = false;
                out[outCount++] = attr;
            }
        }
        if (outCount == 0) return Sequence.empty();
        if (outCount == 1) return NodeSequence.ofSingle(store, out[0]);
        return asc ? NodeSequence.ofCanonical(store, out, outCount) : NodeSequence.sortAndDeduplicate(store, out, outCount);
    }

    private static int findAttributeByFingerprint(NodeStore store, int elemId, int fp) {
        for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            if (store.getNodeKind(a) == NodeKind.ATTRIBUTE && store.getFingerprint(a) == fp) {
                return a;
            }
        }
        return NodeStore.NULL_NODE;
    }

    public static Sequence stepWildcard(Sequence current, int axisOrd, int mode, String nameOrUri) {
        AxisKind axis = AXIS_VALUES[axisOrd];
        return evalUnpredicatedStep(current, axis, store -> resolveWildcardFilter(store, axis, mode, nameOrUri));
    }

    public static Sequence stepKind(
            Sequence current, int axisOrd, byte kind, String name, byte elemKind, String elemName, String typeName) {
        AxisKind axis = AXIS_VALUES[axisOrd];
        return evalUnpredicatedStep(current, axis,
                store -> resolveKindFilter(store, kind, name, elemKind, elemName, typeName));
    }

    private static Sequence evalUnpredicatedStep(Sequence current, AxisKind axis, Function<NodeStore, NodeFilter> filterResolver) {
        if (current == null || current.isEmpty()) {
            return Sequence.empty();
        }
        if (current instanceof NodeSequence ns) {
            NodeStore store = ns.nodeStore();
            NodeFilter filter = filterResolver.apply(store);
            if (filter == null) {
                return Sequence.empty();
            }
            int contextCount = ns.size();
            int[] cIds = ns.nodeIds();
            IntBuf buf = new IntBuf(Math.max(contextCount * 4, 16));
            IntConsumer consumer = buf::add;
            for (int c = 0; c < contextCount; c++) {
                AxisNavigator.iterate(axis, store, cIds[c], filter, consumer);
            }
            return buf.toNodeSequence(store, axis, contextCount == 1);
        }
        List<NodeItem> results = new ArrayList<>();
        SequenceIterator it = current.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (!(item instanceof NodeItem ni)) {
                throw new TypeError("XPTY0019", "Path step requires node, found: " + item);
            }
            NodeStore store = ni.nodeStore();
            NodeFilter filter = filterResolver.apply(store);
            if (filter != null) {
                AxisNavigator.iterate(axis, store, ni.nodeId(), filter, id -> results.add(NodeItem.of(store, id)));
            }
        }
        return TransformExpressionHelper.toDocumentOrderedNodeSequence(results);
    }

    // --- Predicated Step Execution ---

    public static StepState beginStepName(Sequence current, int axisOrd, String uri, String local, boolean disallowNsPrefix) {
        AxisKind axis = AXIS_VALUES[axisOrd];
        return createStepState(current, axis, store -> resolveNameFilter(store, axis, uri, local, disallowNsPrefix));
    }

    public static StepState beginStepWildcard(Sequence current, int axisOrd, int mode, String nameOrUri) {
        AxisKind axis = AXIS_VALUES[axisOrd];
        return createStepState(current, axis, store -> resolveWildcardFilter(store, axis, mode, nameOrUri));
    }

    public static StepState beginStepKind(
            Sequence current, int axisOrd, byte kind, String name, byte elemKind, String elemName, String typeName) {
        AxisKind axis = AXIS_VALUES[axisOrd];
        return createStepState(current, axis,
                store -> resolveKindFilter(store, kind, name, elemKind, elemName, typeName));
    }

    private static StepState createStepState(Sequence current, AxisKind axis, Function<NodeStore, NodeFilter> filterResolver) {
        if (current == null || current.isEmpty()) {
            return null;
        }
        if (current instanceof NodeSequence ns) {
            NodeStore store = ns.nodeStore();
            NodeFilter filter = filterResolver.apply(store);
            if (filter == null) {
                return null;
            }
            return new StepState(axis, filterResolver, store, null, ns.nodeIds(), ns.size(), filter);
        }
        List<NodeItem> nodes = new ArrayList<>(current.size());
        NodeStore firstStore = null;
        boolean sameStore = true;
        SequenceIterator it = current.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (!(item instanceof NodeItem ni)) {
                throw new TypeError("XPTY0019", "Path step requires node, found: " + item);
            }
            nodes.add(ni);
            if (firstStore == null) {
                firstStore = ni.nodeStore();
            } else if (firstStore != ni.nodeStore()) {
                sameStore = false;
            }
        }
        if (nodes.isEmpty()) {
            return null;
        }
        int sz = nodes.size();
        int[] ids = new int[sz];
        if (sameStore) {
            NodeFilter filter = filterResolver.apply(firstStore);
            if (filter == null) {
                return null;
            }
            for (int i = 0; i < sz; i++) {
                ids[i] = nodes.get(i).nodeId();
            }
            return new StepState(axis, filterResolver, firstStore, null, ids, sz, filter);
        }
        NodeStore[] stores = new NodeStore[sz];
        for (int i = 0; i < sz; i++) {
            stores[i] = nodes.get(i).nodeStore();
            ids[i] = nodes.get(i).nodeId();
        }
        return new StepState(axis, filterResolver, null, stores, ids, sz, null);
    }

    public static final class StepState {
        private final AxisKind axis;
        private final Function<NodeStore, NodeFilter> filterResolver;
        private final NodeStore singleContextStore;
        private final NodeStore[] multiContextStores;
        private final int[] contextIds;
        private final int contextCount;
        private final NodeFilter cachedFilter;

        private int contextIdx = -1;
        private NodeStore activeStore;
        private int[] curBuf = new int[16];
        private int curCount = 0;
        private int[] nextBuf = new int[16];
        private int nextCount = 0;
        private final IntConsumer candidateCollector = this::addCandidate;

        private final IntBuf resultBuf = new IntBuf(32);
        private int committedContexts = 0;
        private NodeStore resultSingleStore;
        private List<NodeItem> resultMulti;

        StepState(AxisKind axis, Function<NodeStore, NodeFilter> filterResolver,
                  NodeStore singleContextStore, NodeStore[] multiContextStores,
                  int[] contextIds, int contextCount, NodeFilter cachedFilter) {
            this.axis = axis;
            this.filterResolver = filterResolver;
            this.singleContextStore = singleContextStore;
            this.multiContextStores = multiContextStores;
            this.contextIds = contextIds;
            this.contextCount = contextCount;
            this.cachedFilter = cachedFilter;
            this.resultSingleStore = singleContextStore;
        }

        private void addCandidate(int id) {
            if (curCount == curBuf.length) {
                curBuf = Arrays.copyOf(curBuf, Math.max(curBuf.length * 2, 16));
            }
            curBuf[curCount++] = id;
        }

        public boolean nextContext() {
            while (++contextIdx < contextCount) {
                NodeStore s = singleContextStore != null ? singleContextStore : multiContextStores[contextIdx];
                NodeFilter filter = (s == singleContextStore) ? cachedFilter : filterResolver.apply(s);
                if (filter == null) {
                    continue;
                }
                curCount = 0;
                AxisNavigator.iterate(axis, s, contextIds[contextIdx], filter, candidateCollector);
                if (curCount > 0) {
                    activeStore = s;
                    return true;
                }
            }
            return false;
        }

        public NodeStore currentStore() {
            return activeStore;
        }

        public int currentCount() {
            return curCount;
        }

        public boolean applyPosition(long pos1Based) {
            if (pos1Based < 1 || pos1Based > curCount) {
                curCount = 0;
                return false;
            }
            curBuf[0] = curBuf[(int) (pos1Based - 1)];
            curCount = 1;
            return true;
        }

        public boolean applyLast() {
            if (curCount <= 0) {
                curCount = 0;
                return false;
            }
            curBuf[0] = curBuf[curCount - 1];
            curCount = 1;
            return true;
        }

        public void beginPredicate() {
            nextCount = 0;
        }

        public int candidateNodeId(int index) {
            return curBuf[index];
        }

        public void pushCandidateIteration(Controller ctrl, int index) {
            if (ctrl != null) {
                ctrl.pushIteration(index + 1, curCount);
            }
        }

        public void acceptIfMatches(Sequence predResult, int index) {
            if (predicateMatches(predResult, index + 1)) {
                if (nextCount == nextBuf.length) {
                    nextBuf = Arrays.copyOf(nextBuf, Math.max(nextBuf.length * 2, 16));
                }
                nextBuf[nextCount++] = curBuf[index];
            }
        }

        public boolean endPredicate() {
            int[] tmp = curBuf;
            curBuf = nextBuf;
            nextBuf = tmp;
            curCount = nextCount;
            return curCount > 0;
        }

        public void commitContextSurvivors() {
            if (curCount <= 0) {
                return;
            }
            committedContexts++;
            if (resultMulti == null) {
                if (resultSingleStore == null || resultSingleStore == activeStore) {
                    resultSingleStore = activeStore;
                    resultBuf.addAll(curBuf, curCount);
                    return;
                }
                resultMulti = new ArrayList<>(resultBuf.size + curCount);
                for (int i = 0; i < resultBuf.size; i++) {
                    resultMulti.add(NodeItem.of(resultSingleStore, resultBuf.data[i]));
                }
                resultSingleStore = null;
            }
            for (int i = 0; i < curCount; i++) {
                resultMulti.add(NodeItem.of(activeStore, curBuf[i]));
            }
        }

        public Sequence finishStep() {
            if (resultMulti != null) {
                return TransformExpressionHelper.toDocumentOrderedNodeSequence(resultMulti);
            }
            if (resultBuf.size == 0 || resultSingleStore == null) {
                return Sequence.empty();
            }
            return resultBuf.toNodeSequence(resultSingleStore, axis, committedContexts == 1);
        }
    }

    // --- FilterExpr Execution ---

    public static FilterState beginFilter(Sequence base) {
        if (base == null || base.isEmpty()) {
            return null;
        }
        if (base instanceof NodeSequence ns) {
            int count = ns.size();
            int[] ids = Arrays.copyOf(ns.nodeIds(), count);
            return new FilterState(ns.nodeStore(), ids, new int[count], count, ns.isCanonical());
        }
        List<Item> items = new ArrayList<>(base.size());
        SequenceIterator it = base.iterate();
        while (it.hasNext()) {
            items.add(it.next());
        }
        if (items.isEmpty()) {
            return null;
        }
        int count = items.size();
        Item[] arr = items.toArray(Item[]::new);
        return new FilterState(arr, new Item[count], count);
    }

    public static final class FilterState {
        private final NodeStore nsStore;
        private final boolean canonical;
        private int[] curIds;
        private int[] nextIds;
        private Item[] curItems;
        private Item[] nextItems;
        private int curCount;
        private int nextCount;

        FilterState(NodeStore nsStore, int[] curIds, int[] nextIds, int curCount, boolean canonical) {
            this.nsStore = nsStore;
            this.canonical = canonical;
            this.curIds = curIds;
            this.nextIds = nextIds;
            this.curCount = curCount;
        }

        FilterState(Item[] curItems, Item[] nextItems, int curCount) {
            this.nsStore = null;
            this.canonical = false;
            this.curItems = curItems;
            this.nextItems = nextItems;
            this.curCount = curCount;
        }

        public int count() {
            return curCount;
        }

        public boolean applyPosition(long pos1Based) {
            if (pos1Based < 1 || pos1Based > curCount) {
                curCount = 0;
                return false;
            }
            int idx = (int) (pos1Based - 1);
            if (nsStore != null) {
                curIds[0] = curIds[idx];
            } else {
                curItems[0] = curItems[idx];
            }
            curCount = 1;
            return true;
        }

        public boolean applyLast() {
            if (curCount <= 0) {
                curCount = 0;
                return false;
            }
            int idx = curCount - 1;
            if (nsStore != null) {
                curIds[0] = curIds[idx];
            } else {
                curItems[0] = curItems[idx];
            }
            curCount = 1;
            return true;
        }

        public void beginPredicate() {
            nextCount = 0;
        }

        public NodeStore itemStore(int index) {
            if (nsStore != null) {
                return nsStore;
            }
            Item it = curItems[index];
            return (it instanceof NodeItem ni) ? ni.nodeStore() : null;
        }

        public int itemNodeId(int index) {
            if (nsStore != null) {
                return curIds[index];
            }
            Item it = curItems[index];
            return (it instanceof NodeItem ni) ? ni.nodeId() : NodeStore.NULL_NODE;
        }

        public boolean pushIterationIfNeeded(Controller ctrl, int index, boolean compileTimeNeedsPush) {
            boolean isNode = nsStore != null || curItems[index] instanceof NodeItem;
            if (!compileTimeNeedsPush && isNode) {
                return false;
            }
            if (ctrl != null) {
                Item item = nsStore != null ? NodeItem.of(nsStore, curIds[index]) : curItems[index];
                ctrl.pushIteration(index + 1, curCount, item);
                return true;
            }
            return false;
        }

        public void acceptIfMatches(Sequence predResult, int index) {
            if (predicateMatches(predResult, index + 1)) {
                if (nsStore != null) {
                    nextIds[nextCount++] = curIds[index];
                } else {
                    nextItems[nextCount++] = curItems[index];
                }
            }
        }

        public boolean endPredicate() {
            if (nsStore != null) {
                int[] tmp = curIds;
                curIds = nextIds;
                nextIds = tmp;
            } else {
                Item[] tmp = curItems;
                curItems = nextItems;
                nextItems = tmp;
            }
            curCount = nextCount;
            return curCount > 0;
        }

        public Sequence finishFilter() {
            if (curCount <= 0) {
                return Sequence.empty();
            }
            if (nsStore != null) {
                int[] resIds = curCount == curIds.length ? curIds : Arrays.copyOf(curIds, curCount);
                return canonical ? NodeSequence.ofCanonical(nsStore, resIds, curCount)
                        : NodeSequence.of(nsStore, resIds, curCount);
            }
            if (curItems[0] instanceof NodeItem firstNi) {
                NodeStore firstStore = firstNi.nodeStore();
                boolean allSame = true;
                for (int i = 1; i < curCount; i++) {
                    if (!(curItems[i] instanceof NodeItem ni) || ni.nodeStore() != firstStore) {
                        allSame = false;
                        break;
                    }
                }
                if (allSame) {
                    int[] ids = new int[curCount];
                    for (int i = 0; i < curCount; i++) {
                        ids[i] = ((NodeItem) curItems[i]).nodeId();
                    }
                    return NodeSequence.of(firstStore, ids, curCount);
                }
            }
            if (curCount == 1) {
                return curItems[0];
            }
            return Sequence.of(Arrays.copyOf(curItems, curCount));
        }
    }

    // --- Predicate Evaluation Semantics ---

    public static boolean predicateMatches(Sequence res, int pos1Based) {
        if (res == null || res.isEmpty()) {
            return false;
        }
        if (res.size() == 1 && res.head() instanceof AtomicItem ai && isNumericType(ai.atomicType())) {
            return NumericOperations.matchesPosition(ai, pos1Based);
        }
        return XdmCoercion.effectiveBooleanValue(res);
    }

    private static boolean isNumericType(AtomicType type) {
        return type == AtomicType.INTEGER || type == AtomicType.DECIMAL
                || type == AtomicType.DOUBLE || type == AtomicType.FLOAT;
    }

    // --- NodeFilter Resolution ---

    private static NodeFilter resolveNameFilter(NodeStore store, AxisKind axis, String uri, String local, boolean disallowNsPrefix) {
        if (axis == AxisKind.NAMESPACE) {
            if (disallowNsPrefix) {
                return null;
            }
            return (s, id) -> s.getNodeKind(id) == NodeKind.NAMESPACE && Objects.equals(local, s.getLocalName(id));
        }
        byte expectedKind = axis == AxisKind.ATTRIBUTE ? NodeKind.ATTRIBUTE : NodeKind.ELEMENT;
        String effUri = uri != null ? uri : "";
        int fp = store.getNamePool().findFingerprint(effUri, local);
        if (fp < 0) {
            return null;
        }
        return expectedKind == NodeKind.ELEMENT
                ? NodeFilters.elementByFingerprint(fp)
                : NodeFilters.byFingerprint(expectedKind, fp);
    }

    private static NodeFilter resolveWildcardFilter(NodeStore store, AxisKind axis, int mode, String nameOrUri) {
        byte expectedKind = axis == AxisKind.ATTRIBUTE ? NodeKind.ATTRIBUTE
                : (axis == AxisKind.NAMESPACE ? NodeKind.NAMESPACE : NodeKind.ELEMENT);
        NamePool pool = store.getNamePool();
        if (mode == 1) { // *:local
            if (axis == AxisKind.NAMESPACE) {
                return (s, id) -> s.getNodeKind(id) == NodeKind.NAMESPACE && Objects.equals(nameOrUri, s.getLocalName(id));
            }
            int lCode = pool.findLocalNameCode(nameOrUri);
            return lCode >= 0 ? NodeFilters.byLocalNameCode(expectedKind, lCode) : null;
        }
        if (mode == 2) { // uri:* / Q{uri}*
            int uCode = pool.findUriCode(nameOrUri != null ? nameOrUri : "");
            return uCode >= 0 ? NodeFilters.byUriCode(expectedKind, uCode) : null;
        }
        return axis == AxisKind.ATTRIBUTE ? NodeFilters.attributes()
                : (axis == AxisKind.NAMESPACE ? NodeFilters.namespaces() : NodeFilters.elements());
    }

    private static NodeFilter resolveKindFilter(
            NodeStore store, byte kind, String name, byte elemKind, String elemName, String typeName) {
        if (kind == NodeKind.ANY) {
            return NodeFilters.anyNode();
        }
        if (kind == NodeKind.DOCUMENT && elemKind >= 0) {
            NodeFilter subFilter = resolveSimpleKindFilter(store, elemKind, elemName, typeName);
            if (subFilter == null) {
                return null;
            }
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
                return elemChild != NodeStore.NULL_NODE && subFilter.test(s, elemChild);
            };
        }
        return resolveSimpleKindFilter(store, kind, name, typeName);
    }

    private static NodeFilter resolveSimpleKindFilter(NodeStore store, byte kind, String name, String typeName) {
        if (typeName != null && !PatternRuntimeHelper.matchesKindType(kind, typeName)) {
            return null;
        }
        if (name != null && !name.equals("*")) {
            NamePool pool = store.getNamePool();
            if (kind == NodeKind.PROCESSING_INSTRUCTION) {
                int fp = pool.findFingerprint("", name);
                return fp >= 0 ? NodeFilters.byFingerprint(NodeKind.PROCESSING_INSTRUCTION, fp) : null;
            }
            if (name.startsWith("Q{")) {
                int close = name.indexOf('}');
                if (close > 0) {
                    int fp = pool.findFingerprint(name.substring(2, close), name.substring(close + 1));
                    return fp >= 0 ? NodeFilters.byFingerprint(kind, fp) : null;
                }
            }
            if (name.startsWith("xml:")) {
                int fp = pool.findFingerprint(NamePool.NS_XML, name.substring(4));
                return fp >= 0 ? NodeFilters.byFingerprint(kind, fp) : null;
            }
            if (name.indexOf(':') >= 0) {
                return null;
            }
            int fp = pool.findFingerprint("", name);
            return fp >= 0 ? NodeFilters.byFingerprint(kind, fp) : null;
        }
        return NodeFilters.byKind(kind);
    }

    private static final class IntBuf {
        int[] data;
        int size = 0;
        boolean strictlyAscending = true;
        boolean hasVirtualNs = false;

        IntBuf(int capacity) {
            this.data = new int[Math.max(capacity, 16)];
        }

        void add(int value) {
            if (size == data.length) {
                data = Arrays.copyOf(data, Math.max(data.length * 2, 16));
            }
            if (NodeStore.isVirtualNamespace(value)) {
                hasVirtualNs = true;
                strictlyAscending = false;
            } else if (size > 0 && value <= data[size - 1]) {
                strictlyAscending = false;
            }
            data[size++] = value;
        }

        void addAll(int[] values, int len) {
            if (len <= 0) return;
            if (size + len > data.length) {
                data = Arrays.copyOf(data, Math.max(data.length * 2, size + len));
            }
            if (strictlyAscending) {
                int prev = size > 0 ? data[size - 1] : Integer.MIN_VALUE;
                for (int i = 0; i < len; i++) {
                    int v = values[i];
                    if (NodeStore.isVirtualNamespace(v)) {
                        hasVirtualNs = true;
                        strictlyAscending = false;
                        break;
                    }
                    if ((size > 0 || i > 0) && v <= prev) {
                        strictlyAscending = false;
                        break;
                    }
                    prev = v;
                }
            }
            if (!hasVirtualNs && !strictlyAscending) {
                for (int i = 0; i < len; i++) {
                    if (NodeStore.isVirtualNamespace(values[i])) {
                        hasVirtualNs = true;
                        break;
                    }
                }
            }
            System.arraycopy(values, 0, data, size, len);
            size += len;
        }

        Sequence toNodeSequence(NodeStore store, AxisKind axis, boolean singleContext) {
            if (size == 0) {
                return Sequence.empty();
            }
            if (size == 1) {
                int[] arr = data.length == 1 ? data : new int[]{data[0]};
                return NodeSequence.ofCanonical(store, arr, 1);
            }
            if (strictlyAscending) {
                return NodeSequence.ofCanonical(store, trimIfOversized(data, size), size);
            }
            if (singleContext) {
                if (!hasVirtualNs && AxisNavigator.isReverseAxis(axis)) {
                    reverseInPlace(data, size);
                    return NodeSequence.ofCanonical(store, trimIfOversized(data, size), size);
                }
                if (axis == AxisKind.NAMESPACE && isStrictlyAscendingRawIds(data, size)) {
                    return NodeSequence.ofCanonical(store, trimIfOversized(data, size), size);
                }
            }
            return NodeSequence.sortAndDeduplicate(store, data, size);
        }

        private static int[] trimIfOversized(int[] arr, int size) {
            return (arr.length > size * 2 && arr.length > 64) ? Arrays.copyOf(arr, size) : arr;
        }

        private static void reverseInPlace(int[] arr, int size) {
            for (int l = 0, r = size - 1; l < r; l++, r--) {
                int tmp = arr[l];
                arr[l] = arr[r];
                arr[r] = tmp;
            }
        }

        private static boolean isStrictlyAscendingRawIds(int[] arr, int size) {
            for (int i = 1; i < size; i++) {
                if (arr[i] <= arr[i - 1]) {
                    return false;
                }
            }
            return true;
        }
    }
}
