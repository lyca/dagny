// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import java.util.Arrays;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;

/**
 * Package-private helper for node sorting in compiled stylesheets.
 */
final class NodeSorter {

    private NodeSorter() {}

    static int[] sortNodes(NodeStore store, int contextNode, int[] nodes,
                           Object[] selectAsts, String[] orders, String[] dataTypes,
                           String[] langs, String[] caseOrders, String[] collations,
                           String defaultCollation) {
        return sortNodesInternal(store, contextNode, nodes, selectAsts, orders, dataTypes, langs, caseOrders, collations, defaultCollation, true);
    }

    static int[] sortNodesResolved(NodeStore store, int contextNode, int[] nodes,
                                   Object[] selectAsts, String[] orders, String[] dataTypes,
                                   String[] langs, String[] caseOrders, String[] collations,
                                   String defaultCollation) {
        return sortNodesInternal(store, contextNode, nodes, selectAsts, orders, dataTypes, langs, caseOrders, collations, defaultCollation, false);
    }

    private static int[] sortNodesInternal(NodeStore store, int contextNode, int[] nodes,
                                           Object[] selectAsts, String[] orders, String[] dataTypes,
                                           String[] langs, String[] caseOrders, String[] collations,
                                           String defaultCollation, boolean evaluateAvts) {
        if (selectAsts == null || selectAsts.length == 0) {
            return nodes != null ? nodes : new int[0];
        }
        TransformRuntime.enterTemporaryOutputState();
        try {
            Collation[] collators = buildCollators(store, contextNode, selectAsts.length, langs, caseOrders, collations, defaultCollation, evaluateAvts);
            if (nodes == null || nodes.length <= 1) {
                return nodes != null ? nodes : new int[0];
            }
            return doSortNodes(store, contextNode, nodes, selectAsts, orders, dataTypes, collators, evaluateAvts);
        } finally {
            TransformRuntime.exitTemporaryOutputState();
        }
    }

    private static Collation[] buildCollators(NodeStore store, int contextNode, int numKeys,
                                              String[] langs, String[] caseOrders, String[] collations,
                                              String defaultCollation, boolean evaluateAvts) {
        Collation[] collators = new Collation[numKeys];
        for (int k = 0; k < numKeys; k++) {
            String lang = (langs != null && k < langs.length && langs[k] != null) ? langs[k] : null;
            if (evaluateAvts && lang != null && lang.contains("{")) {
                lang = TransformRuntime.evaluateAvt(store, contextNode, lang);
            }
            String caseOrder = (caseOrders != null && k < caseOrders.length && caseOrders[k] != null) ? caseOrders[k] : null;
            if (evaluateAvts && caseOrder != null && caseOrder.contains("{")) {
                caseOrder = TransformRuntime.evaluateAvt(store, contextNode, caseOrder);
            }
            String collationUri = (collations != null && k < collations.length && collations[k] != null) ? collations[k] : null;
            if (evaluateAvts && collationUri != null && collationUri.contains("{")) {
                collationUri = TransformRuntime.evaluateAvt(store, contextNode, collationUri);
            }

            if (lang != null && !lang.isBlank()) {
                if (!lang.matches("^[a-zA-Z]{1,8}(-[a-zA-Z0-9]{1,8})*$")) {
                    throw new XsltDynamicError("XTDE0030", "Invalid lang attribute: " + lang);
                }
            }
            try {
                collators[k] = CollationRegistry.createSortCollation(collationUri, lang, caseOrder, defaultCollation);
            } catch (XsltDynamicError e) {
                if ("FOCH0002".equals(e.getErrorCode())) {
                    throw new XsltDynamicError("XTDE1035", "Unrecognized collation: " + collationUri);
                }
                throw e;
            }
        }
        return collators;
    }

    private static int[] doSortNodes(NodeStore store, int contextNode, int[] nodes,
                                     Object[] selectAsts, String[] orders, String[] dataTypes,
                                     Collation[] collators, boolean evaluateAvts) {
        int numKeys = selectAsts.length;
        int n = nodes.length;
        Object[][] keys = new Object[n][numKeys];
        Controller ctrl = TransformRuntime.getController();

        String[] resolvedDataTypes = new String[numKeys];
        String[] resolvedOrders = new String[numKeys];
        for (int k = 0; k < numKeys; k++) {
            String dt = (dataTypes != null && k < dataTypes.length && dataTypes[k] != null && !dataTypes[k].isEmpty()) ? dataTypes[k] : null;
            if (evaluateAvts && dt != null && dt.contains("{")) {
                dt = TransformRuntime.evaluateAvt(store, contextNode, dt);
            }
            resolvedDataTypes[k] = dt;

            String ord = (orders != null && k < orders.length && orders[k] != null) ? orders[k] : "ascending";
            if (evaluateAvts && ord.contains("{")) {
                ord = TransformRuntime.evaluateAvt(store, contextNode, ord);
            }
            resolvedOrders[k] = ord;
        }

        for (int i = 0; i < n; i++) {
            int nodeId = nodes[i];
            for (int k = 0; k < numKeys; k++) {
                Object ast = selectAsts[k];
                Sequence seq;
                if (ast == null) {
                    seq = Sequence.empty();
                } else if (nodeId >= TransientNodeRegistry.SYNTHETIC_ID_START) {
                    seq = ctrl.evalSequenceWithFocus(store, nodeId, i + 1, n, ast);
                } else {
                    seq = ctrl.evalSequenceWithFocus(TransformRuntime.resolveStore(store, nodeId), TransformRuntime.resolveNodeId(nodeId), i + 1, n, ast);
                }
                Item head;
                String rawStr;
                if (ast instanceof CompiledBodyRef || ast instanceof java.util.List<?>) {
                    head = seq.head();
                    if (seq.size() > 1) {
                        StringBuilder sb = new StringBuilder();
                        SequenceIterator sit = seq.iterate();
                        while (sit.hasNext()) {
                            sb.append(sit.next().stringValue());
                        }
                        rawStr = sb.toString();
                        head = StringValue.of(rawStr);
                    } else {
                        rawStr = head != null ? head.stringValue() : "";
                    }
                } else {
                    Sequence atomized = XdmCoercion.atomize(seq);
                    if (atomized.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
                        throw new XsltTypeError("XTTE1020", "Sort key select expression evaluated to a sequence of more than one item");
                    }
                    head = atomized.head();
                    rawStr = head != null ? head.stringValue() : "";
                }

                String dataType = resolvedDataTypes[k];
                if ("number".equalsIgnoreCase(dataType)) {
                    try {
                        keys[i][k] = Double.parseDouble(rawStr.trim());
                    } catch (Exception e) {
                        keys[i][k] = Double.NaN;
                    }
                } else if (dataType == null && (head instanceof DateTimeValue || head instanceof DateValue || head instanceof TimeValue || head instanceof DurationValue)) {
                    keys[i][k] = head;
                } else if (dataType == null && (head instanceof IntegerItem || head instanceof DoubleValue || head instanceof FloatValue || head instanceof DecimalValue)) {
                    keys[i][k] = ((AtomicItem) head).asDouble();
                } else if (head == null && dataType == null) {
                    keys[i][k] = null;
                } else {
                    keys[i][k] = rawStr;
                }
            }
        }

        Integer[] indices = new Integer[n];
        for (int i = 0; i < n; i++) indices[i] = i;

        Arrays.sort(indices, (i1, i2) -> {
            for (int k = 0; k < numKeys; k++) {
                boolean descending = "descending".equalsIgnoreCase(resolvedOrders[k]);

                Object v1 = keys[i1][k];
                Object v2 = keys[i2][k];

                int cmp;
                if (v1 == null && v2 == null) {
                    cmp = 0;
                } else if (v1 == null) {
                    cmp = -1;
                } else if (v2 == null) {
                    cmp = 1;
                } else {
                    boolean v1Date = v1 instanceof DateTimeValue || v1 instanceof DateValue || v1 instanceof TimeValue || v1 instanceof DurationValue;
                    boolean v2Date = v2 instanceof DateTimeValue || v2 instanceof DateValue || v2 instanceof TimeValue || v2 instanceof DurationValue;
                    if ((v1 instanceof Double && !(v2 instanceof Double)) || (v2 instanceof Double && !(v1 instanceof Double))) {
                        throw new XsltDynamicError("XTDE1030", "Incomparable sort key types: number vs non-number");
                    }
                    if ((v1Date && !v2Date) || (!v1Date && v2Date)) {
                        throw new XsltDynamicError("XTDE1030", "Incomparable sort key types: " + v1.getClass().getSimpleName() + " vs " + v2.getClass().getSimpleName());
                    }
                    if (v1Date && v2Date && v1.getClass() != v2.getClass()) {
                        throw new XsltDynamicError("XTDE1030", "Incomparable sort key types: " + v1.getClass().getSimpleName() + " vs " + v2.getClass().getSimpleName());
                    }

                    if (v1 instanceof Double d1 && v2 instanceof Double d2) {
                        if (Double.isNaN(d1) && Double.isNaN(d2)) cmp = 0;
                        else if (Double.isNaN(d1)) cmp = -1;
                        else if (Double.isNaN(d2)) cmp = 1;
                        else cmp = Double.compare(d1, d2);
                    } else if (v1 instanceof DateTimeValue dt1 && v2 instanceof DateTimeValue dt2) {
                        cmp = compareDateTimeValues(dt1, dt2);
                    } else if (v1 instanceof DateValue d1 && v2 instanceof DateValue d2) {
                        cmp = compareDateValues(d1, d2);
                    } else if (v1 instanceof TimeValue t1 && v2 instanceof TimeValue t2) {
                        cmp = compareTimeValues(t1, t2);
                    } else if (v1 instanceof DurationValue dur1 && v2 instanceof DurationValue dur2) {
                        cmp = compareDurations(dur1, dur2, "XTDE1030");
                    } else {
                        String s1 = v1.toString();
                        String s2 = v2.toString();
                        cmp = collators[k].compare(s1, s2);
                    }
                }

                if (cmp != 0) {
                    return descending ? -cmp : cmp;
                }
            }
            return Integer.compare(i1, i2);
        });

        int[] result = new int[n];
        for (int i = 0; i < n; i++) {
            result[i] = nodes[indices[i]];
        }
        return result;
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
