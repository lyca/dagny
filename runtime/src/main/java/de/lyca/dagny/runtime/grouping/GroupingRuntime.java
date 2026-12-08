// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.grouping;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.fn.regex.XPathRegexTranslator;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.CompiledBodyRef;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformComparisonHelper;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.GregorianValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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

    public record GroupRecord(Sequence keySeq, List<Integer> nodes) {}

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
                throw new XsltDynamicError("XPDY0002", "Context item is absent");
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

        int[] result = new int[size];
        if (seq instanceof NodeSequence ns) {
            if (ns.nodeStore() == origStore) {
                System.arraycopy(ns.nodeIds(), 0, result, 0, size);
            } else if (controller != null) {
                int[] ids = ns.nodeIds();
                NodeStore s = ns.nodeStore();
                for (int i = 0; i < size; i++) {
                    result[i] = controller.registerSyntheticItem(NodeItem.of(s, ids[i]));
                }
            }
            return result;
        }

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
                throw new XsltDynamicError("XTDE1110", e.getMessage(), e);
            }
            throw e;
        }

        List<GroupRecord> groupList = new ArrayList<>();

        if (groupByAst != null) {
            for (int i = 0; i < nodes.length; i++) {
                int nodeId = nodes[i];
                Sequence keySeq = controller != null
                        ? controller.evalSequenceWithFocus(store, nodeId, i + 1, nodes.length, groupByAst)
                        : Sequence.empty();
                keySeq = XdmCoercion.atomize(keySeq);
                if (composite) {
                    GroupRecord target = null;
                    for (GroupRecord grp : groupList) {
                        if (groupingKeysMatch(grp.keySeq(), keySeq, collation)) {
                            target = grp;
                            break;
                        }
                    }
                    if (target == null) {
                        target = new GroupRecord(keySeq, new ArrayList<>());
                        groupList.add(target);
                    }
                    target.nodes().add(nodeId);
                } else {
                    if (keySeq.isEmpty()) {
                        continue;
                    }
                    SequenceIterator it = keySeq.iterate();
                    while (it.hasNext()) {
                        Item item = it.next();
                        Sequence singleKey = Sequence.of(item);
                        GroupRecord target = null;
                        for (GroupRecord grp : groupList) {
                            if (groupingKeysMatch(grp.keySeq(), singleKey, collation)) {
                                target = grp;
                                break;
                            }
                        }
                        if (target == null) {
                            target = new GroupRecord(singleKey, new ArrayList<>());
                            groupList.add(target);
                        }
                        target.nodes().add(nodeId);
                    }
                }
            }
        } else if (groupAdjacentAst != null) {
            groupList.addAll(Arrays.stream(nodes).boxed()
                    .gather(GroupingGatherers.groupAdjacent(controller, store, groupAdjacentAst, collation, composite, nodes.length))
                    .toList());
        } else if (groupStartingWithAst != null) {
            groupList.addAll(Arrays.stream(nodes).boxed()
                    .gather(GroupingGatherers.groupStartingWith(controller, store, groupStartingWithAst))
                    .toList());
        } else if (groupEndingWithAst != null) {
            groupList.addAll(Arrays.stream(nodes).boxed()
                    .gather(GroupingGatherers.groupEndingWith(controller, store, groupEndingWithAst))
                    .toList());
        } else {
            List<Integer> all = new ArrayList<>(nodes.length);
            for (int n : nodes) all.add(n);
            groupList.add(new GroupRecord(null, all));
        }

        // Sorting groups if xsl:sort was supplied
        if (sortSelectAsts != null && sortSelectAsts.length > 0 && groupList.size() > 1) {
            int numKeys = sortSelectAsts.length;
            int n = groupList.size();
            Object[][] keys = new Object[n][numKeys];

            for (int i = 0; i < n; i++) {
                GroupRecord grp = groupList.get(i);
                int initNode = grp.nodes().get(0);
                int[] nodeArr = grp.nodes().stream().mapToInt(Integer::intValue).toArray();
                if (controller != null) {
                    controller.pushGroupingContext(store, nodeArr, grp.keySeq());
                    controller.pushIteration(i + 1, n);
                }
                for (int k = 0; k < numKeys; k++) {
                    Object sortAst = sortSelectAsts[k];
                    Sequence sortSeq = (sortAst != null && controller != null)
                            ? controller.evalSequenceWithFocus(store, initNode, i + 1, n, sortAst)
                            : Sequence.empty();
                    Item head = sortSeq.head();
                    String rawStr;
                    if ((sortAst instanceof CompiledBodyRef || sortAst instanceof List<?>) && sortSeq.size() > 1) {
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
                    String dataType = (resolvedDataTypes != null && k < resolvedDataTypes.length) ? resolvedDataTypes[k] : null;
                    if ("number".equalsIgnoreCase(dataType)) {
                        try {
                            keys[i][k] = Double.parseDouble(rawStr.trim());
                        } catch (Exception e) {
                            keys[i][k] = Double.NaN;
                        }
                    } else if (head instanceof DateTimeValue || head instanceof DateValue || head instanceof TimeValue || head instanceof DurationValue) {
                        keys[i][k] = head;
                    } else if (dataType == null && (head instanceof IntegerItem || head instanceof DoubleValue || head instanceof FloatValue || head instanceof DecimalValue)) {
                        keys[i][k] = ((AtomicItem) head).asDouble();
                    } else {
                        keys[i][k] = rawStr;
                    }
                }
                if (controller != null) {
                    controller.popIteration();
                    controller.popGroupingContext();
                }
            }

            Integer[] indices = new Integer[n];
            for (int i = 0; i < n; i++) indices[i] = i;

            final String[] finalOrders = resolvedOrders;
            Arrays.sort(indices, (i1, i2) -> {
                for (int k = 0; k < numKeys; k++) {
                    String order = finalOrders != null && k < finalOrders.length ? finalOrders[k] : "ascending";
                    boolean descending = "descending".equalsIgnoreCase(order);
                    Object v1 = keys[i1][k];
                    Object v2 = keys[i2][k];
                    int cmp = 0;
                    if (v1 instanceof Double d1 && v2 instanceof Double d2) {
                        if (Double.isNaN(d1) && Double.isNaN(d2)) cmp = 0;
                        else if (Double.isNaN(d1)) cmp = -1;
                        else if (Double.isNaN(d2)) cmp = 1;
                        else cmp = Double.compare(d1, d2);
                    } else if (v1 instanceof DateTimeValue dt1 && v2 instanceof DateTimeValue dt2) {
                        cmp = TransformComparisonHelper.compareDateTime(dt1, dt2);
                    } else if (v1 instanceof DateValue dv1 && v2 instanceof DateValue dv2) {
                        cmp = TransformComparisonHelper.compareDate(dv1, dv2);
                    } else if (v1 instanceof TimeValue tv1 && v2 instanceof TimeValue tv2) {
                        cmp = TransformComparisonHelper.compareTime(tv1, tv2);
                    } else if (v1 instanceof DurationValue dur1 && v2 instanceof DurationValue dur2) {
                        cmp = compareDurationsForSort(dur1, dur2);
                    } else {
                        String s1 = v1 != null ? v1.toString() : "";
                        String s2 = v2 != null ? v2.toString() : "";
                        cmp = s1.compareTo(s2);
                    }
                    if (cmp != 0) {
                        return descending ? -cmp : cmp;
                    }
                }
                return Integer.compare(i1, i2);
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
        if (seq == null || seq.isEmpty()) {
            return Collections.emptyList();
        }
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "select expression in xsl:analyze-string evaluated to a sequence of more than one item");
        }
        String inputStr = BuiltInFunctions.requireStringOrUntyped(seq);

        String regexStr = evaluateAvts
                ? ((controller != null && regexAvt != null) ? controller.evaluateAvt(store, contextNode, regexAvt) : (regexAvt != null ? regexAvt : ""))
                : (regexAvt != null ? regexAvt : "");
        String flagsStr = evaluateAvts
                ? ((flagsAvt != null && !flagsAvt.isEmpty() && controller != null) ? controller.evaluateAvt(store, contextNode, flagsAvt) : (flagsAvt != null ? flagsAvt : ""))
                : (flagsAvt != null ? flagsAvt : "");

        int patternFlags = 0;
        boolean quote = false;
        for (int i = 0; i < flagsStr.length(); i++) {
            char f = flagsStr.charAt(i);
            switch (f) {
                case 's' -> patternFlags |= Pattern.DOTALL;
                case 'm' -> patternFlags |= Pattern.MULTILINE;
                case 'i' -> {
                    patternFlags |= Pattern.CASE_INSENSITIVE;
                    patternFlags |= Pattern.UNICODE_CASE;
                }
                case 'x' -> patternFlags |= Pattern.COMMENTS;
                case 'q' -> quote = true;
                default -> throw new XsltDynamicError("XTDE1145", "Invalid regex flag: '" + f + "'");
            }
        }

        Pattern pattern;
        try {
            if (quote) {
                pattern = Pattern.compile(regexStr, Pattern.LITERAL | (patternFlags & ~Pattern.COMMENTS) | Pattern.UNIX_LINES);
            } else {
                String translated = XPathRegexTranslator.translate(regexStr, patternFlags);
                pattern = Pattern.compile(translated, (patternFlags & ~Pattern.COMMENTS) | Pattern.UNIX_LINES);
            }
        } catch (Exception e) {
            throw new XsltDynamicError("XTDE1140", "Invalid regular expression: " + regexStr, e);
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

    static boolean groupingKeysMatch(Sequence k1, Sequence k2, Collation collation) {
        if (k1 == null || k2 == null) return false;
        if (k1.size() != k2.size()) return false;
        for (int i = 0; i < k1.size(); i++) {
            if (!groupingItemsMatch(k1.itemAt(i), k2.itemAt(i), collation)) {
                return false;
            }
        }
        return true;
    }

    static boolean groupingItemsMatch(Item it1, Item it2, Collation collation) {
        if (it1 == it2) return true;
        if (!(it1 instanceof AtomicItem a1) || !(it2 instanceof AtomicItem a2)) return false;

        return switch (a1) {
            case NumericItem n1 -> {
                if (!(a2 instanceof NumericItem n2)) {
                    yield false;
                }
                boolean nan1 = NumericOperations.isNaN(n1);
                boolean nan2 = NumericOperations.isNaN(n2);
                if (nan1 || nan2) {
                    yield nan1 && nan2;
                }
                yield NumericOperations.compare(n1, n2) == 0;
            }
            case StringValue _, UntypedAtomic _, AnyUriValue _, DoeStringValue _ -> {
                if (!isStringCompatible(a2)) {
                    yield false;
                }
                String s1 = a1.stringValue();
                String s2 = a2.stringValue();
                yield collation != null ? collation.equals(s1, s2) : s1.equals(s2);
            }
            case BooleanValue bv1 -> a2 instanceof BooleanValue bv2 && bv1.asBoolean() == bv2.asBoolean();
            case DateTimeValue dt1 -> a2 instanceof DateTimeValue dt2
                    && TransformComparisonHelper.compareDateTime(dt1, dt2) == 0;
            case DateValue dv1 -> a2 instanceof DateValue dv2
                    && TransformComparisonHelper.compareDate(dv1, dv2) == 0;
            case TimeValue tv1 -> a2 instanceof TimeValue tv2
                    && TransformComparisonHelper.compareTime(tv1, tv2) == 0;
            case DurationValue dur1 -> a2 instanceof DurationValue dur2
                    && TransformComparisonHelper.compareDurationEqual(dur1, dur2);
            case GregorianValue g1 -> a2 instanceof GregorianValue g2
                    && TransformComparisonHelper.compareGregorianEqual(g1, g2);
            case BinaryValue b1 -> a2 instanceof BinaryValue b2
                    && b1.atomicType() == b2.atomicType()
                    && b1.compareBytesUnsigned(b2) == 0;
            case QNameValue qn1 -> a2 instanceof QNameValue qn2 && qn1.equals(qn2);
        };
    }

    private static boolean isStringCompatible(Item it) {
        return TransformComparisonHelper.isStringCompatible(it);
    }

    private static int compareDurationsForSort(DurationValue d1, DurationValue d2) {
        if (d1.durationType() == AtomicType.YEAR_MONTH_DURATION && d2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
            return Long.compare(d1.totalMonthsLong(), d2.totalMonthsLong());
        }
        if (d1.durationType() == AtomicType.DAY_TIME_DURATION && d2.durationType() == AtomicType.DAY_TIME_DURATION) {
            return d1.totalSecondsBigDecimal().compareTo(d2.totalSecondsBigDecimal());
        }
        throw new XsltDynamicError("XTDE1030", "Cannot compare duration types: " + d1.durationType() + " vs " + d2.durationType());
    }
}
