// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import java.util.Arrays;

import de.lyca.dagny.runtime.collation.CodepointCollation;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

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
                    throw new DynamicError("XTDE0030", "Invalid lang attribute: " + lang);
                }
            }
            try {
                collators[k] = CollationRegistry.createSortCollation(collationUri, lang, caseOrder, defaultCollation);
            } catch (DynamicError e) {
                if ("FOCH0002".equals(e.getErrorCode())) {
                    throw new DynamicError("XTDE1035", "Unrecognized collation: " + collationUri);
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
        AtomicItem[][] keys = new AtomicItem[numKeys][n];
        Controller ctrl = TransformRuntime.getController();

        String[] resolvedDataTypes = new String[numKeys];
        boolean[] descendingFlags = new boolean[numKeys];
        byte[][][] collationKeys = null;
        for (int k = 0; k < numKeys; k++) {
            String dt = (dataTypes != null && k < dataTypes.length && dataTypes[k] != null && !dataTypes[k].isEmpty()) ? dataTypes[k] : null;
            if (evaluateAvts && dt != null && dt.contains("{")) {
                dt = TransformRuntime.evaluateAvt(store, contextNode, dt);
                if (dt != null && dt.isEmpty()) {
                    dt = null;
                }
            }
            resolvedDataTypes[k] = dt;

            String ord = (orders != null && k < orders.length && orders[k] != null) ? orders[k] : "ascending";
            if (evaluateAvts && ord.contains("{")) {
                ord = TransformRuntime.evaluateAvt(store, contextNode, ord);
            }
            descendingFlags[k] = "descending".equalsIgnoreCase(ord);

            if (!"number".equalsIgnoreCase(dt)
                    && collators[k] != null
                    && !(collators[k] instanceof CodepointCollation)) {
                if (collationKeys == null) {
                    collationKeys = new byte[numKeys][][];
                }
                collationKeys[k] = new byte[n][];
            }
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
                        throw new TypeError("XTTE1020", "Sort key select expression evaluated to a sequence of more than one item");
                    }
                    head = atomized.head();
                    rawStr = head != null ? head.stringValue() : "";
                }

                String dataType = resolvedDataTypes[k];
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
                    collationKeys[k][i] = collators[k].getCollationKey(keyVal.stringValue());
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
                            cmp = XdmOrderComparator.compareOrder(v1, v2, collators[k], "XTDE1030");
                        }
                    } else {
                        cmp = XdmOrderComparator.compareOrder(v1, v2, collators[k], "XTDE1030");
                    }
                }

                if (cmp != 0) {
                    return descendingFlags[k] ? -cmp : cmp;
                }
            }
            return 0;
        });

        int[] result = new int[n];
        for (int i = 0; i < n; i++) {
            result[i] = nodes[indices[i]];
        }
        return result;
    }
}
