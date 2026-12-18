// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.grouping;

import de.lyca.dagny.runtime.collation.CodepointCollation;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.fn.regex.XPathRegexCache;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.CompiledBodyRef;
import de.lyca.dagny.runtime.transform.CompiledXPathRef;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.StableIntSort;
import de.lyca.dagny.runtime.transform.TransformComparisonHelper;
import de.lyca.dagny.runtime.transform.TransformFastPathHelper;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.transform.TransientNodeRegistry;
import de.lyca.dagny.runtime.transform.XdmKeyEquality;
import de.lyca.dagny.runtime.transform.XdmOrderComparator;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runtime execution logic for grouping (xsl:for-each-group) and string analysis (xsl:analyze-string).
 */
public final class GroupingRuntime {

    private GroupingRuntime() {}

    private static Controller resolveController(Controller controller) {
        if (controller != null) return controller;
        Controller current = Controller.current();
        return current != null ? current : TransformRuntime.getController();
    }

    public record GroupRecord(Sequence keySeq, IntNodeList nodes) {}

    public static int[] selectNodes(NodeStore store, int contextNode, Object ast) {
        return selectNodes(resolveController(null), store, contextNode, ast);
    }

    private static final int[] EMPTY_INT_ARRAY = new int[0];

    public static int[] selectNodes(Controller controller, NodeStore store, int contextNode, Object ast) {
        controller = resolveController(controller);
        NodeStore origStore = store;
        if (controller != null) {
            store = controller.resolveStore(store, contextNode);
            contextNode = controller.resolveNodeId(contextNode);
        }
        if (ast == null) {
            if (contextNode < 0) {
                throw new DynamicError("XPDY0002", "Context item is absent");
            }
            int[] buf = new int[16];
            int count = 0;
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                if (count == buf.length) {
                    buf = Arrays.copyOf(buf, buf.length << 1);
                }
                buf[count++] = (store != origStore && controller != null) ? controller.registerSyntheticItem(NodeItem.of(store, c)) : c;
            }
            return count == 0 ? EMPTY_INT_ARRAY : (count == buf.length ? buf : Arrays.copyOf(buf, count));
        }

        Sequence seq = controller != null ? controller.evalSequence(store, contextNode, ast) : Sequence.empty();
        int size = seq.size();
        if (size == 0) return EMPTY_INT_ARRAY;

        if (seq instanceof NodeSequence ns) {
            if (ns.nodeStore() == origStore) {
                int[] ids = ns.nodeIds();
                if (ids.length == size) {
                    return ids;
                }
                int[] result = new int[size];
                System.arraycopy(ids, 0, result, 0, size);
                return result;
            } else if (controller != null) {
                int[] result = new int[size];
                int[] ids = ns.nodeIds();
                NodeStore s = ns.nodeStore();
                for (int i = 0; i < size; i++) {
                    result[i] = controller.registerSyntheticItem(NodeItem.of(s, ids[i]));
                }
                return result;
            }
            return EMPTY_INT_ARRAY;
        }

        int[] result = new int[size];

        int idx = 0;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (idx >= result.length) {
                result = Arrays.copyOf(result, Math.max(result.length * 2, idx + 1));
            }
            if (item instanceof NodeItem ni) {
                result[idx++] = (ni.nodeStore() != origStore && controller != null) ? controller.registerSyntheticItem(ni) : ni.nodeId();
            } else if (item != null && controller != null) {
                result[idx++] = controller.registerSyntheticItem(item);
            }
        }
        return idx == result.length ? result : Arrays.copyOf(result, idx);
    }

    public static GroupExecutionState prepareForEachGroup(
            NodeStore store,
            int contextNode,
            Object selectAst,
            Object groupByAst,
            Object groupAdjacentAst,
            Object groupStartingWithAst,
            Object groupEndingWithAst,
            String collationUri,
            String defaultCollation,
            boolean composite,
            Object[] sortSelectAsts,
            String[] sortOrders,
            String[] sortDataTypes
    ) {
        return prepareForEachGroup(resolveController(null), store, contextNode, selectAst, groupByAst,
                groupAdjacentAst, groupStartingWithAst, groupEndingWithAst, collationUri, defaultCollation,
                composite, sortSelectAsts, sortOrders, sortDataTypes);
    }

    public static GroupExecutionState prepareForEachGroup(
            Controller controller,
            NodeStore store,
            int contextNode,
            Object selectAst,
            Object groupByAst,
            Object groupAdjacentAst,
            Object groupStartingWithAst,
            Object groupEndingWithAst,
            String collationUri,
            String defaultCollation,
            boolean composite,
            Object[] sortSelectAsts,
            String[] sortOrders,
            String[] sortDataTypes
    ) {
        return doPrepareForEachGroup(controller, store, contextNode, selectAst, groupByAst,
                groupAdjacentAst, groupStartingWithAst, groupEndingWithAst, collationUri, defaultCollation,
                composite, sortSelectAsts, sortOrders, sortDataTypes, true);
    }

    public static GroupExecutionState prepareForEachGroupResolved(
            Controller controller,
            NodeStore store,
            int contextNode,
            Object selectAst,
            Object groupByAst,
            Object groupAdjacentAst,
            Object groupStartingWithAst,
            Object groupEndingWithAst,
            String collationUri,
            String defaultCollation,
            boolean composite,
            Object[] sortSelectAsts,
            String[] sortOrders,
            String[] sortDataTypes
    ) {
        return doPrepareForEachGroup(controller, store, contextNode, selectAst, groupByAst,
                groupAdjacentAst, groupStartingWithAst, groupEndingWithAst, collationUri, defaultCollation,
                composite, sortSelectAsts, sortOrders, sortDataTypes, false);
    }

    public static GroupExecutionState prepareForEachGroupResolved(
            NodeStore store,
            int contextNode,
            Object selectAst,
            Object groupByAst,
            Object groupAdjacentAst,
            Object groupStartingWithAst,
            Object groupEndingWithAst,
            String collationUri,
            String defaultCollation,
            boolean composite,
            Object[] sortSelectAsts,
            String[] sortOrders,
            String[] sortDataTypes
    ) {
        return doPrepareForEachGroup(resolveController(null), store, contextNode, selectAst, groupByAst,
                groupAdjacentAst, groupStartingWithAst, groupEndingWithAst, collationUri, defaultCollation,
                composite, sortSelectAsts, sortOrders, sortDataTypes, false);
    }

    private static GroupExecutionState doPrepareForEachGroup(
            Controller controller,
            NodeStore store,
            int contextNode,
            Object selectAst,
            Object groupByAst,
            Object groupAdjacentAst,
            Object groupStartingWithAst,
            Object groupEndingWithAst,
            String collationUri,
            String defaultCollation,
            boolean composite,
            Object[] sortSelectAsts,
            String[] sortOrders,
            String[] sortDataTypes,
            boolean evaluateAvts
    ) {
        controller = resolveController(controller);
        int[] nodes = selectNodes(controller, store, contextNode, selectAst);
        if (nodes == null || nodes.length == 0) {
            return new GroupExecutionState(controller, store, List.of());
        }

        String[] resolvedOrders = null;
        String[] resolvedDataTypes = null;
        if (sortSelectAsts != null && sortSelectAsts.length > 0) {
            resolvedOrders = new String[sortSelectAsts.length];
            resolvedDataTypes = new String[sortSelectAsts.length];
            for (int k = 0; k < sortSelectAsts.length; k++) {
                String ord = (sortOrders != null && k < sortOrders.length && sortOrders[k] != null) ? sortOrders[k] : "ascending";
                if (evaluateAvts && ord.contains("{") && controller != null) {
                    ord = controller.evaluateAvt(store, contextNode, ord);
                }
                resolvedOrders[k] = ord;

                String dt = (sortDataTypes != null && k < sortDataTypes.length && sortDataTypes[k] != null && !sortDataTypes[k].isEmpty()) ? sortDataTypes[k] : null;
                if (evaluateAvts && dt != null && dt.contains("{") && controller != null) {
                    dt = controller.evaluateAvt(store, contextNode, dt);
                    if (dt != null && dt.isEmpty()) {
                        dt = null;
                    }
                }
                resolvedDataTypes[k] = dt;
            }
        }

        if (evaluateAvts && collationUri != null && collationUri.contains("{") && controller != null) {
            collationUri = controller.evaluateAvt(store, contextNode, collationUri);
        }
        Collation collation;
        try {
            collation = CollationRegistry.getCollation(collationUri != null ? collationUri : defaultCollation);
        } catch (de.lyca.dagny.runtime.error.XPathException e) {
            if ("FOCH0002".equals(e.getErrorCode())) {
                throw new DynamicError("XTDE1110", e.getMessage(), e);
            }
            throw e;
        }

        List<GroupRecord> groupList;

        if (groupByAst != null) {
            if (groupByAst instanceof CompiledXPathRef ref && ref.isSimpleAttribute() && !composite && store != null
                    && !hasAnySynthetic(nodes)) {
                groupList = groupByDirectAttribute(controller, store, nodes, ref, collation);
            } else {
                GroupingKeyIndex index = new GroupingKeyIndex(collation);
                for (int i = 0; i < nodes.length; i++) {
                    int nodeId = nodes[i];
                    Sequence keySeq = controller != null
                            ? controller.evalSequenceWithFocus(store, nodeId, i + 1, nodes.length, groupByAst)
                            : Sequence.empty();
                    if (composite) {
                        Sequence atomized = keySeq instanceof AtomicItem ? keySeq : XdmCoercion.atomize(keySeq);
                        index.findOrCreateComposite(atomized).nodes().add(nodeId);
                    } else if (keySeq instanceof AtomicItem ai) {
                        index.findOrCreateSingle(ai).nodes().add(nodeId);
                    } else {
                        Sequence atomized = XdmCoercion.atomize(keySeq);
                        if (atomized instanceof AtomicItem ai) {
                            index.findOrCreateSingle(ai).nodes().add(nodeId);
                        } else if (!atomized.isEmpty()) {
                            if (atomized.size() == 1) {
                                index.findOrCreateSingle(atomized.head()).nodes().add(nodeId);
                            } else {
                                SequenceIterator it = atomized.iterate();
                                while (it.hasNext()) {
                                    index.findOrCreateSingle(it.next()).nodes().add(nodeId);
                                }
                            }
                        }
                    }
                }
                groupList = index.groups();
            }
        } else if (groupAdjacentAst != null) {
            groupList = GroupingGatherers.groupAdjacent(nodes, controller, store, groupAdjacentAst, collation, composite);
        } else if (groupStartingWithAst != null) {
            groupList = GroupingGatherers.groupStartingWith(nodes, controller, store, groupStartingWithAst);
        } else if (groupEndingWithAst != null) {
            groupList = GroupingGatherers.groupEndingWith(nodes, controller, store, groupEndingWithAst);
        } else {
            groupList = List.of(new GroupRecord(null, IntNodeList.of(nodes)));
        }

        // Sorting groups if xsl:sort was supplied
        if (sortSelectAsts != null && sortSelectAsts.length > 0 && groupList.size() > 1) {
            Collation sortCollation = defaultCollation != null
                    ? CollationRegistry.getCollation(defaultCollation)
                    : CodepointCollation.INSTANCE;
            int numKeys = sortSelectAsts.length;
            int n = groupList.size();
            AtomicItem[][] keys = new AtomicItem[numKeys][n];
            boolean[] descendingFlags = new boolean[numKeys];
            boolean precomputeCollation = sortCollation != null && !(sortCollation instanceof CodepointCollation);
            byte[][][] collationKeys = null;
            for (int k = 0; k < numKeys; k++) {
                String order = resolvedOrders != null && k < resolvedOrders.length ? resolvedOrders[k] : "ascending";
                descendingFlags[k] = "descending".equalsIgnoreCase(order);
                String dataType = (resolvedDataTypes != null && k < resolvedDataTypes.length) ? resolvedDataTypes[k] : null;
                if (precomputeCollation && !"number".equalsIgnoreCase(dataType)) {
                    if (collationKeys == null) {
                        collationKeys = new byte[numKeys][][];
                    }
                    collationKeys[k] = new byte[n][];
                }
            }

            for (int i = 0; i < n; i++) {
                GroupRecord grp = groupList.get(i);
                IntNodeList bucket = grp.nodes();
                int initNode = bucket.get(0);
                if (controller != null) {
                    controller.pushGroupingContext(store, bucket.rawIds(), bucket.size(),
                            bucket.isCanonical(), bucket.hasSynthetic(), grp.keySeq());
                    controller.pushIteration(i + 1, n);
                }
                try {
                    for (int k = 0; k < numKeys; k++) {
                        Object sortAst = sortSelectAsts[k];
                        Sequence sortSeq = (sortAst != null && controller != null)
                                ? controller.evalSequenceWithFocus(store, initNode, i + 1, n, sortAst)
                                : Sequence.empty();
                        Item head;
                        String rawStr;
                        if (sortAst instanceof CompiledBodyRef || sortAst instanceof List<?>) {
                            head = sortSeq.head();
                            if (sortSeq.size() > 1) {
                                StringBuilder sb = new StringBuilder();
                                SequenceIterator sit = sortSeq.iterate();
                                while (sit.hasNext()) {
                                    sb.append(sit.next().stringValue());
                                }
                                rawStr = sb.toString();
                                head = StringValue.of(rawStr);
                            } else {
                                rawStr = head != null ? head.stringValue() : "";
                            }
                        } else {
                            Sequence atomized = XdmCoercion.atomize(sortSeq);
                            if (atomized.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
                                throw new TypeError("XTTE1020", "Sort key select expression evaluated to a sequence of more than one item");
                            }
                            head = atomized.head();
                            rawStr = head != null ? head.stringValue() : "";
                        }

                        String dataType = (resolvedDataTypes != null && k < resolvedDataTypes.length) ? resolvedDataTypes[k] : null;
                        AtomicItem keyVal;
                        if ("number".equalsIgnoreCase(dataType)) {
                            double d;
                            try {
                                d = Double.parseDouble(rawStr.trim());
                            } catch (Exception e) {
                                d = Double.NaN;
                            }
                            keyVal = DoubleValue.of(d);
                        } else if (dataType == null) {
                            if (head == null) {
                                keyVal = null;
                            } else if (head instanceof AtomicItem ai) {
                                keyVal = ai;
                            } else {
                                keyVal = StringValue.of(rawStr);
                            }
                        } else {
                            keyVal = StringValue.of(rawStr);
                        }
                        keys[k][i] = keyVal;
                        if (collationKeys != null && collationKeys[k] != null
                                && keyVal != null && TransformComparisonHelper.isStringCompatible(keyVal)) {
                            collationKeys[k][i] = sortCollation.getCollationKey(keyVal.stringValue());
                        }
                    }
                } finally {
                    if (controller != null) {
                        controller.popIteration();
                        controller.popGroupingContext();
                    }
                }
            }

            final byte[][][] precomputedKeys = collationKeys;
            int[] indices = StableIntSort.sortedIndices(n, (i1, i2) -> {
                for (int k = 0; k < numKeys; k++) {
                    AtomicItem v1 = keys[k][i1];
                    AtomicItem v2 = keys[k][i2];
                    int cmp;
                    if (v1 == null && v2 == null) {
                        cmp = 0;
                    } else if (v1 == null) {
                        cmp = -1;
                    } else if (v2 == null) {
                        cmp = 1;
                    } else {
                        byte[][] colKeys = precomputedKeys != null ? precomputedKeys[k] : null;
                        if (colKeys != null) {
                            byte[] ck1 = colKeys[i1];
                            byte[] ck2 = colKeys[i2];
                            if (ck1 != null && ck2 != null) {
                                cmp = Arrays.compareUnsigned(ck1, ck2);
                            } else {
                                cmp = XdmOrderComparator.compareOrder(v1, v2, sortCollation, "XTDE1030");
                            }
                        } else {
                            cmp = XdmOrderComparator.compareOrder(v1, v2, sortCollation, "XTDE1030");
                        }
                    }
                    if (cmp != 0) {
                        return descendingFlags[k] ? -cmp : cmp;
                    }
                }
                return 0;
            });

            List<GroupRecord> sortedList = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                sortedList.add(groupList.get(indices[i]));
            }
            groupList = sortedList;
        }

        return new GroupExecutionState(controller, store, groupList);
    }

    public static List<AnalyzeStringSegment> prepareAnalyzeStringSegments(
            NodeStore store,
            int contextNode,
            Object selectAst,
            String regexAvt,
            String flagsAvt
    ) {
        return prepareAnalyzeStringSegments(resolveController(null), store, contextNode, selectAst, regexAvt, flagsAvt);
    }

    public static List<AnalyzeStringSegment> prepareAnalyzeStringSegments(
            Controller controller,
            NodeStore store,
            int contextNode,
            Object selectAst,
            String regexAvt,
            String flagsAvt
    ) {
        return doPrepareAnalyzeStringSegments(controller, store, contextNode, selectAst, regexAvt, flagsAvt, true);
    }

    public static List<AnalyzeStringSegment> prepareAnalyzeStringSegmentsResolved(
            NodeStore store,
            int contextNode,
            Object selectAst,
            String regex,
            String flags
    ) {
        return doPrepareAnalyzeStringSegments(resolveController(null), store, contextNode, selectAst, regex, flags, false);
    }

    private static List<AnalyzeStringSegment> doPrepareAnalyzeStringSegments(
            Controller controller,
            NodeStore store,
            int contextNode,
            Object selectAst,
            String regexAvt,
            String flagsAvt,
            boolean evaluateAvts
    ) {
        if (selectAst == null) {
            return Collections.emptyList();
        }
        controller = resolveController(controller);
        Sequence seq = controller != null ? controller.evalSequence(store, contextNode, selectAst) : Sequence.empty();
        String inputStr;
        if (seq == null || seq.isEmpty()) {
            inputStr = "";
        } else {
            if (seq.size() > 1) {
                throw new TypeError("XPTY0004", "select expression in xsl:analyze-string evaluated to a sequence of more than one item");
            }
            inputStr = BuiltInFunctions.requireStringOrUntyped(seq);
        }

        String regexStr = evaluateAvts
                ? ((controller != null && regexAvt != null) ? controller.evaluateAvt(store, contextNode, regexAvt) : (regexAvt != null ? regexAvt : ""))
                : (regexAvt != null ? regexAvt : "");
        String flagsStr = evaluateAvts
                ? ((flagsAvt != null && !flagsAvt.isEmpty() && controller != null) ? controller.evaluateAvt(store, contextNode, flagsAvt) : (flagsAvt != null ? flagsAvt : ""))
                : (flagsAvt != null ? flagsAvt : "");

        int patternFlags = XPathRegexCache.parseFlags(flagsStr, "XTDE1145");
        // XSLT 3.0 §15.2 permits regexes that match a zero-length string (XTDE1150 was removed after XSLT 2.0).
        Pattern pattern = XPathRegexCache.compile(regexStr, patternFlags, "XTDE1140").pattern();
        if (inputStr.isEmpty()) {
            return Collections.emptyList();
        }

        Matcher m = pattern.matcher(inputStr);

        List<AnalyzeStringSegment> segments = new ArrayList<>();
        int lastEnd = 0;

        while (m.find()) {
            if (m.start() > lastEnd) {
                String nonMatchText = inputStr.substring(lastEnd, m.start());
                int synthId = controller != null ? controller.registerSyntheticItem(StringValue.of(nonMatchText)) : 0;
                segments.add(new AnalyzeStringSegment(false, nonMatchText, new String[0], synthId));
            }
            int groupCount = m.groupCount();
            String[] groups = new String[groupCount + 1];
            for (int g = 0; g <= groupCount; g++) {
                groups[g] = m.group(g);
            }
            String matchText = m.group(0);
            int synthId = controller != null ? controller.registerSyntheticItem(StringValue.of(matchText)) : 0;
            segments.add(new AnalyzeStringSegment(true, matchText, groups, synthId));
            lastEnd = m.end();
        }

        if (lastEnd < inputStr.length()) {
            String nonMatchText = inputStr.substring(lastEnd);
            int synthId = controller != null ? controller.registerSyntheticItem(StringValue.of(nonMatchText)) : 0;
            segments.add(new AnalyzeStringSegment(false, nonMatchText, new String[0], synthId));
        }

        return segments;
    }

    private static boolean hasAnySynthetic(int[] nodes) {
        for (int id : nodes) {
            if (id < 0 || TransientNodeRegistry.isSyntheticId(id)) {
                return true;
            }
        }
        return false;
    }

    private static List<GroupRecord> groupByDirectAttribute(
            Controller controller, NodeStore store, int[] nodes, CompiledXPathRef ref, Collation collation) {
        int fp = TransformFastPathHelper.resolveFingerprint(controller, store, ref.attrUri(), ref.attrLocal(), ref.attrPreResolvedFp());
        if (fp < 0) {
            return List.of();
        }
        if (collation == CodepointCollation.INSTANCE) {
            HashMap<String, GroupRecord> byKey = new HashMap<>(64);
            List<GroupRecord> ordered = new ArrayList<>(64);
            for (int nodeId : nodes) {
                if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
                    continue;
                }
                int attr = TransformFastPathHelper.findAttributeByFingerprint(store, nodeId, fp);
                if (attr != NodeStore.NULL_NODE) {
                    String val = store.getStringValue(attr);
                    GroupRecord rec = byKey.get(val);
                    if (rec == null) {
                        rec = new GroupRecord(UntypedAtomic.of(val), new IntNodeList(4));
                        byKey.put(val, rec);
                        ordered.add(rec);
                    }
                    rec.nodes().add(nodeId);
                }
            }
            return ordered;
        }
        GroupingKeyIndex index = new GroupingKeyIndex(collation);
        for (int nodeId : nodes) {
            if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
                continue;
            }
            int attr = TransformFastPathHelper.findAttributeByFingerprint(store, nodeId, fp);
            if (attr != NodeStore.NULL_NODE) {
                index.findOrCreateSingle(UntypedAtomic.of(store.getStringValue(attr))).nodes().add(nodeId);
            }
        }
        return index.groups();
    }

    static boolean groupingKeysMatch(Sequence k1, Sequence k2, Collation collation) {
        return XdmKeyEquality.sequencesEqual(k1, k2, collation, true);
    }

    static boolean groupingItemsMatch(Item it1, Item it2, Collation collation) {
        return XdmKeyEquality.itemsEqual(it1, it2, collation, true);
    }
}
