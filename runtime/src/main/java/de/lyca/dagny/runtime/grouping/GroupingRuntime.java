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
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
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
            GroupRecord currentGroup = null;
            for (int i = 0; i < nodes.length; i++) {
                int nodeId = nodes[i];
                Sequence keySeq = controller != null
                        ? controller.evalSequenceWithFocus(store, nodeId, i + 1, nodes.length, groupAdjacentAst)
                        : Sequence.empty();
                keySeq = XdmCoercion.atomize(keySeq);
                if (!composite) {
                    if (keySeq.isEmpty() || keySeq.size() > 1) {
                        throw new XsltDynamicError("XTTE1100", "Result of evaluating group-adjacent expression must be exactly one item when composite=no, got " + keySeq.size());
                    }
                }
                if (currentGroup == null || !groupingKeysMatch(currentGroup.keySeq(), keySeq, collation)) {
                    currentGroup = new GroupRecord(keySeq, new ArrayList<>());
                    groupList.add(currentGroup);
                }
                currentGroup.nodes().add(nodeId);
            }
        } else if (groupStartingWithAst != null) {
            GroupRecord currentGroup = null;
            for (int nodeId : nodes) {
                boolean matches = controller != null && controller.matchesPattern(store, nodeId, groupStartingWithAst);
                if (matches || currentGroup == null) {
                    currentGroup = new GroupRecord(null, new ArrayList<>());
                    groupList.add(currentGroup);
                }
                currentGroup.nodes().add(nodeId);
            }
        } else if (groupEndingWithAst != null) {
            GroupRecord currentGroup = new GroupRecord(null, new ArrayList<>());
            groupList.add(currentGroup);
            for (int nodeId : nodes) {
                currentGroup.nodes().add(nodeId);
                boolean matches = controller != null && controller.matchesPattern(store, nodeId, groupEndingWithAst);
                if (matches) {
                    currentGroup = new GroupRecord(null, new ArrayList<>());
                    groupList.add(currentGroup);
                }
            }
            if (currentGroup.nodes().isEmpty()) {
                groupList.remove(groupList.size() - 1);
            }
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
                        cmp = compareDateTimeValues(dt1, dt2);
                    } else if (v1 instanceof DateValue dv1 && v2 instanceof DateValue dv2) {
                        cmp = compareDateValues(dv1, dv2);
                    } else if (v1 instanceof TimeValue tv1 && v2 instanceof TimeValue tv2) {
                        cmp = compareTimeValues(tv1, tv2);
                    } else if (v1 instanceof DurationValue dur1 && v2 instanceof DurationValue dur2) {
                        cmp = compareDurations(dur1, dur2, "XTDE1030");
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

    private static boolean groupingKeysMatch(Sequence k1, Sequence k2, Collation collation) {
        if (k1 == null || k2 == null) return false;
        if (k1.size() != k2.size()) return false;
        for (int i = 0; i < k1.size(); i++) {
            if (!groupingItemsMatch(k1.itemAt(i), k2.itemAt(i), collation)) {
                return false;
            }
        }
        return true;
    }

    private static boolean groupingItemsMatch(Item it1, Item it2, Collation collation) {
        if (it1 == it2) return true;
        if (it1 == null || it2 == null) return false;

        // Double / Float
        if ((it1 instanceof DoubleValue || it1 instanceof FloatValue) && (it2 instanceof DoubleValue || it2 instanceof FloatValue)) {
            double d1 = toDouble(it1);
            double d2 = toDouble(it2);
            if (Double.isNaN(d1) && Double.isNaN(d2)) return true;
            if (Double.isNaN(d1) || Double.isNaN(d2)) return false;
            if (d1 == 0.0 && d2 == 0.0) return true;
            return Double.compare(d1, d2) == 0;
        }

        // Numeric
        if (isNumeric(it1) && isNumeric(it2)) {
            if (it1 instanceof DoubleValue || it1 instanceof FloatValue || it2 instanceof DoubleValue || it2 instanceof FloatValue) {
                if (it1 instanceof FloatValue && !(it2 instanceof DoubleValue)) {
                    float f1 = (float) toDouble(it1);
                    float f2 = (float) toDouble(it2);
                    if (Float.isNaN(f1) && Float.isNaN(f2)) return true;
                    if (Float.isNaN(f1) || Float.isNaN(f2)) return false;
                    if (f1 == 0.0f && f2 == 0.0f) return true;
                    return Float.compare(f1, f2) == 0;
                } else if (it2 instanceof FloatValue && !(it1 instanceof DoubleValue)) {
                    float f1 = (float) toDouble(it1);
                    float f2 = (float) toDouble(it2);
                    if (Float.isNaN(f1) && Float.isNaN(f2)) return true;
                    if (Float.isNaN(f1) || Float.isNaN(f2)) return false;
                    if (f1 == 0.0f && f2 == 0.0f) return true;
                    return Float.compare(f1, f2) == 0;
                }
                double d1 = toDouble(it1);
                double d2 = toDouble(it2);
                if (Double.isNaN(d1) && Double.isNaN(d2)) return true;
                if (Double.isNaN(d1) || Double.isNaN(d2)) return false;
                if (d1 == 0.0 && d2 == 0.0) return true;
                return Double.compare(d1, d2) == 0;
            }
            if (it1 instanceof IntegerItem iv1 && it2 instanceof IntegerItem iv2) {
                return NumericOperations.compare(iv1, iv2) == 0;
            }
            BigDecimal bd1 = toBigDecimal(it1);
            BigDecimal bd2 = toBigDecimal(it2);
            return bd1 != null && bd2 != null && bd1.compareTo(bd2) == 0;
        }

        // Strings / UntypedAtomic
        if (isStringOrUntyped(it1) && isStringOrUntyped(it2)) {
            String s1 = it1.stringValue();
            String s2 = it2.stringValue();
            if (collation != null) {
                return collation.compare(s1, s2) == 0;
            }
            return s1.equals(s2);
        }

        // Booleans
        if (it1 instanceof BooleanValue bv1 && it2 instanceof BooleanValue bv2) {
            return bv1.asBoolean() == bv2.asBoolean();
        }

        // Temporal
        if (it1 instanceof DateTimeValue dt1 && it2 instanceof DateTimeValue dt2) {
            return compareDateTimeValues(dt1, dt2) == 0;
        }
        if (it1 instanceof DateValue dv1 && it2 instanceof DateValue dv2) {
            return compareDateValues(dv1, dv2) == 0;
        }
        if (it1 instanceof TimeValue tv1 && it2 instanceof TimeValue tv2) {
            return compareTimeValues(tv1, tv2) == 0;
        }
        if (it1 instanceof DurationValue dur1 && it2 instanceof DurationValue dur2) {
            return compareDurations(dur1, dur2, "XTDE1030") == 0;
        }

        // QNames
        if (it1 instanceof QNameValue qn1 && it2 instanceof QNameValue qn2) {
            return Objects.equals(qn1.namespaceUri(), qn2.namespaceUri()) && Objects.equals(qn1.localName(), qn2.localName());
        }

        return false;
    }

    private static boolean isNumeric(Item it) {
        return it instanceof DoubleValue || it instanceof FloatValue
                || it instanceof IntegerItem || it instanceof DecimalValue;
    }

    private static double toDouble(Item it) {
        if (it instanceof DoubleValue dv) return dv.value();
        if (it instanceof FloatValue fv) return fv.value();
        if (it instanceof IntegerItem iv) return iv.asDouble();
        if (it instanceof DecimalValue dec) return dec.asDouble();
        try {
            return Double.parseDouble(it.stringValue().trim());
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    private static boolean isStringOrUntyped(Item it) {
        return it instanceof StringValue || it instanceof UntypedAtomic;
    }

    private static BigDecimal toBigDecimal(Item it) {
        if (it instanceof DecimalValue dv) {
            return dv.asBigDecimal();
        }
        if (it instanceof IntegerItem iv) {
            return new BigDecimal(iv.asBigInteger());
        }
        try {
            return new BigDecimal(it.stringValue().trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static int compareDateTimeValues(DateTimeValue dt1, DateTimeValue dt2) {
        java.time.ZoneOffset off1 = dt1.offset();
        java.time.ZoneOffset off2 = dt2.offset();
        if (off1 != null && off2 != null) {
            return dt1.asLocalDateTime().atOffset(off1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(off2).toInstant());
        } else if (off1 == null && off2 == null) {
            return dt1.asLocalDateTime().compareTo(dt2.asLocalDateTime());
        } else {
            java.time.ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            java.time.ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            java.time.ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            return dt1.asLocalDateTime().atOffset(eff1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(eff2).toInstant());
        }
    }

    private static int compareDateValues(DateValue d1, DateValue d2) {
        java.time.ZoneOffset off1 = d1.offset();
        java.time.ZoneOffset off2 = d2.offset();
        if (off1 == null && off2 == null) {
            return d1.asLocalDate().compareTo(d2.asLocalDate());
        }
        java.time.ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
        java.time.ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
        java.time.ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
        return d1.asLocalDate().atStartOfDay().atOffset(eff1).toInstant()
                .compareTo(d2.asLocalDate().atStartOfDay().atOffset(eff2).toInstant());
    }

    private static int compareTimeValues(TimeValue t1, TimeValue t2) {
        java.time.ZoneOffset off1 = t1.offset();
        java.time.ZoneOffset off2 = t2.offset();
        if (off1 == null && off2 == null) {
            return t1.asLocalTime().compareTo(t2.asLocalTime());
        }
        java.time.ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
        java.time.ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
        java.time.ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
        java.time.LocalDate epoch = java.time.LocalDate.of(1972, 1, 1);
        return epoch.atTime(t1.asLocalTime()).atOffset(eff1).toInstant()
                .compareTo(epoch.atTime(t2.asLocalTime()).atOffset(eff2).toInstant());
    }

    private static int compareDurations(DurationValue d1, DurationValue d2, String errorCode) {
        if (d1.durationType() == AtomicType.YEAR_MONTH_DURATION && d2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
            int m1 = d1.sign() * (d1.years() * 12 + d1.months());
            int m2 = d2.sign() * (d2.years() * 12 + d2.months());
            return Integer.compare(m1, m2);
        }
        if (d1.durationType() == AtomicType.DAY_TIME_DURATION && d2.durationType() == AtomicType.DAY_TIME_DURATION) {
            double s1 = d1.sign() * (d1.days() * 86400.0 + d1.hours() * 3600.0 + d1.minutes() * 60.0 + d1.seconds());
            double s2 = d2.sign() * (d2.days() * 86400.0 + d2.hours() * 3600.0 + d2.minutes() * 60.0 + d2.seconds());
            return Double.compare(s1, s2);
        }
        throw new XsltDynamicError(errorCode != null ? errorCode : "XTDE1030", "Cannot compare duration types: " + d1.durationType() + " vs " + d2.durationType());
    }
}
