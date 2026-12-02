// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeKeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.fn.NodeCopyAndSnapshotFunctions;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.CompiledBodyRef;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.CompiledXPathRef;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.Controller.MergeGroup;
import de.lyca.dagny.runtime.transform.ControllerEvaluationHelper;
import de.lyca.dagny.runtime.transform.DocumentRuntime;
import de.lyca.dagny.runtime.transform.MergeExecutionState;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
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
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Prepares and executes xsl:merge operations.
 */
public final class MergePreparer {

    private MergePreparer() {}

    private record MergeKeyProperty(
            boolean descending,
            boolean isNumber,
            Collation collation,
            String order,
            String lang,
            String caseOrder,
            String dataType,
            String resolvedCollationUri
    ) {}

    private record MergeItem(
            Item item,
            Sequence[] keys
    ) {}

    private static final class MergeInputSequence {
        final int sourceIndex;
        final String sourceName;
        final int anchorIndex;
        final List<MergeItem> items;
        boolean sortBeforeMerge;
        int cursor = 0;

        MergeInputSequence(int sourceIndex, String sourceName, int anchorIndex, List<MergeItem> items) {
            this.sourceIndex = sourceIndex;
            this.sourceName = sourceName;
            this.anchorIndex = anchorIndex;
            this.items = items;
        }
    }

    public static MergeExecutionState prepareMerge(NodeStore store, int contextNode, MergeInstruction mi) {
        List<MergeSourceDefinition> sources = mi.sources();
        if (sources == null || sources.isEmpty()) {
            return new MergeExecutionState(store, List.of());
        }

        int numSources = sources.size();
        int numKeys = sources.get(0).mergeKeys().size();
        Controller ctrl = TransformRuntime.getController();
        CompiledStylesheet compiled = (ctrl != null && ctrl.activeCompiledStylesheet() != null)
                ? ctrl.activeCompiledStylesheet()
                : TransformRuntime.getActiveStylesheet();
        Stylesheet currentSheet = (Stylesheet) ctrl.getAttachment("stylesheet");
        String defaultCollation = currentSheet != null ? currentSheet.defaultCollation() : CollationRegistry.CODEPOINT_URI;

        // 1. Verify merge-key attribute consistency across sources (XTDE2210)
        MergeKeyProperty[] keyProps = new MergeKeyProperty[numKeys];
        for (int k = 0; k < numKeys; k++) {
            for (int s = 0; s < numSources; s++) {
                MergeSourceDefinition src = sources.get(s);
                MergeKeyDefinition mk = src.mergeKeys().get(k);

                Object orderAvt = mk.orderTemplate() != null ? mk.orderTemplate() : mk.order();
                String order = orderAvt != null ? TransformRuntime.evaluateAvt(store, contextNode, orderAvt).trim() : "ascending";
                if (!"ascending".equalsIgnoreCase(order) && !"descending".equalsIgnoreCase(order)) {
                    throw new XsltDynamicError("XTDE0030", "Invalid order on xsl:merge-key: " + order);
                }
                order = order.toLowerCase();

                Object langAvt = mk.langTemplate() != null ? mk.langTemplate() : mk.lang();
                String lang = langAvt != null ? TransformRuntime.evaluateAvt(store, contextNode, langAvt).trim() : "";
                Object caseOrderAvt = mk.caseOrderTemplate() != null ? mk.caseOrderTemplate() : mk.caseOrder();
                String caseOrder = caseOrderAvt != null ? TransformRuntime.evaluateAvt(store, contextNode, caseOrderAvt).trim() : "";
                if (!caseOrder.isEmpty() && !"lower-first".equalsIgnoreCase(caseOrder) && !"upper-first".equalsIgnoreCase(caseOrder)) {
                    throw new XsltDynamicError("XTDE0030", "Invalid case-order on xsl:merge-key: " + caseOrder);
                }
                caseOrder = caseOrder.toLowerCase();

                Object dataTypeAvt = mk.dataTypeTemplate() != null ? mk.dataTypeTemplate() : mk.dataType();
                String dataType = dataTypeAvt != null ? TransformRuntime.evaluateAvt(store, contextNode, dataTypeAvt).trim() : "text";
                Object collationAvt = mk.collationTemplate() != null ? mk.collationTemplate() : mk.collation();
                String rawCollation = collationAvt != null ? TransformRuntime.evaluateAvt(store, contextNode, collationAvt).trim() : null;
                String baseUri = src.baseUri() != null ? src.baseUri() : TransformRuntime.currentBaseUri();
                String resolvedCollationUri = rawCollation != null ? resolveCollationUri(rawCollation, baseUri, defaultCollation) : null;

                if (s == 0) {
                    boolean descending = "descending".equals(order);
                    boolean isNumber = "number".equalsIgnoreCase(dataType);
                    Collation collation = CollationRegistry.createSortCollation(resolvedCollationUri, lang, caseOrder, defaultCollation);
                    keyProps[k] = new MergeKeyProperty(descending, isNumber, collation, order, lang, caseOrder, dataType, resolvedCollationUri);
                } else {
                    MergeKeyProperty first = keyProps[k];
                    if (!first.order().equals(order) || !first.lang().equals(lang) || !first.caseOrder().equals(caseOrder)
                            || !first.dataType().equalsIgnoreCase(dataType) || !Objects.equals(first.resolvedCollationUri(), resolvedCollationUri)) {
                        throw new XsltDynamicError("XTDE2210", "Inconsistent merge-key attributes at key index " + (k + 1) + " between merge sources");
                    }
                }
            }
        }

        // 2. Collect valid source names
        Set<String> validSourceNames = new HashSet<>();
        for (MergeSourceDefinition src : sources) {
            if (src.name() != null && !src.name().isEmpty()) {
                validSourceNames.add(src.name());
            }
        }

        // 3. Extract input sequences
        List<MergeInputSequence> inputSequences = new ArrayList<>();
        for (int s = 0; s < numSources; s++) {
            MergeSourceDefinition src = sources.get(s);
            String srcName = src.name();
            boolean sortBeforeMerge = "yes".equalsIgnoreCase(src.sortBeforeMerge())
                    || "true".equalsIgnoreCase(src.sortBeforeMerge())
                    || "1".equals(src.sortBeforeMerge());
            boolean isStreamable = "yes".equalsIgnoreCase(src.streamable())
                    || "true".equalsIgnoreCase(src.streamable())
                    || "1".equals(src.streamable());

            Object srcForEachItemRef = wrapCompiledXPath(compiled, src, 0, src.forEachItemAst());
            Object srcForEachSourceRef = wrapCompiledXPath(compiled, src, 1, src.forEachSourceAst());
            Object srcSelectRef = wrapCompiledXPath(compiled, src, 2, src.selectAst());

            if (srcForEachItemRef != null) {
                Sequence anchors = ctrl.evalSequence(store, contextNode, srcForEachItemRef);
                int numAnchors = anchors.size();
                for (int a = 0; a < numAnchors; a++) {
                    Item anchor = anchors.itemAt(a);
                    Sequence rawItems = evalSequenceWithFocus(ctrl, store, anchor, a + 1, numAnchors, srcSelectRef);
                    if (isStreamable) {
                        rawItems = NodeCopyAndSnapshotFunctions.snapshot(rawItems);
                    }
                    List<MergeItem> mItems = buildMergeItems(ctrl, compiled, store, rawItems, src, numKeys);
                    MergeInputSequence inSeq = new MergeInputSequence(s, srcName, a, mItems);
                    processInputSequence(inSeq, sortBeforeMerge, keyProps);
                    inputSequences.add(inSeq);
                }
            } else if (srcForEachSourceRef != null) {
                Sequence uriSeq = ctrl.evalSequence(store, contextNode, srcForEachSourceRef);
                int numUris = uriSeq.size();
                for (int a = 0; a < numUris; a++) {
                    Item itm = uriSeq.itemAt(a);
                    if (!(itm instanceof StringValue || itm instanceof AnyUriValue || itm instanceof UntypedAtomic)) {
                        throw new XsltTypeError("XPTY0004", "for-each-source items must be xs:string or xs:anyURI, but got " + itm.getClass().getSimpleName());
                    }
                    String uriStr = itm.stringValue();
                    NodeStore docStore = DocumentRuntime.loadSourceDocumentResolved(store, contextNode, uriStr, src.baseUri());
                    if (ctrl != null && src.useAccumulators() != null) {
                        String ua = src.useAccumulators().trim();
                        if ("#all".equals(ua)) {
                            Set<String> all = new HashSet<>();
                            for (var ad : ctrl.currentAccumulators()) {
                                all.add(ad.name());
                                all.add(ad.qnameKey());
                            }
                            ctrl.setApplicableAccumulators(docStore, all);
                        } else if (ua.isEmpty() || "#none".equals(ua)) {
                            ctrl.setApplicableAccumulators(docStore, Set.of());
                        } else {
                            Set<String> accSet = new HashSet<>(Arrays.asList(ua.split("\\s+")));
                            ctrl.setApplicableAccumulators(docStore, accSet);
                        }
                    }
                    NodeItem docNode = NodeItem.of(docStore, docStore.getDocumentNode());
                    Sequence rawItems = evalSequenceWithFocus(ctrl, docStore, docNode, a + 1, numUris, srcSelectRef);
                    if (isStreamable) {
                        rawItems = NodeCopyAndSnapshotFunctions.snapshot(rawItems);
                    }
                    List<MergeItem> mItems = buildMergeItems(ctrl, compiled, docStore, rawItems, src, numKeys);
                    MergeInputSequence inSeq = new MergeInputSequence(s, srcName, a, mItems);
                    processInputSequence(inSeq, sortBeforeMerge, keyProps);
                    inputSequences.add(inSeq);
                }
            } else {
                Sequence rawItems = ctrl.evalSequence(store, contextNode, srcSelectRef);
                if (isStreamable) {
                    rawItems = NodeCopyAndSnapshotFunctions.snapshot(rawItems);
                }
                List<MergeItem> mItems = buildMergeItems(ctrl, compiled, store, rawItems, src, numKeys);
                MergeInputSequence inSeq = new MergeInputSequence(s, srcName, 0, mItems);
                processInputSequence(inSeq, sortBeforeMerge, keyProps);
                inputSequences.add(inSeq);
            }
        }

        // 4. K-way merge algorithm
        List<MergeGroup> groups = new ArrayList<>();
        Map<Integer, RuntimeException> groupErrors = new HashMap<>();
        while (true) {
            RuntimeException sortErr = checkNextHeadOrder(inputSequences, keyProps);
            if (sortErr != null) {
                groupErrors.put(groups.size(), sortErr);
                groups.add(new MergeGroup(List.of(), Map.of(), Sequence.empty(), validSourceNames));
                break;
            }
            MergeItem minItem = null;
            for (MergeInputSequence seq : inputSequences) {
                if (seq.cursor < seq.items.size()) {
                    MergeItem candidate = seq.items.get(seq.cursor);
                    if (minItem == null || compareCompositeKeys(candidate.keys(), minItem.keys(), keyProps) < 0) {
                        minItem = candidate;
                    }
                }
            }
            if (minItem == null) {
                break;
            }

            List<Item> groupAllItems = new ArrayList<>();
            Map<String, List<Item>> groupSourceItems = new HashMap<>();
            for (String sn : validSourceNames) {
                groupSourceItems.put(sn, new ArrayList<>());
            }

            for (MergeInputSequence seq : inputSequences) {
                while (seq.cursor < seq.items.size() && compareCompositeKeys(seq.items.get(seq.cursor).keys(), minItem.keys(), keyProps) == 0) {
                    Item itm = seq.items.get(seq.cursor).item();
                    groupAllItems.add(itm);
                    if (seq.sourceName != null) {
                        groupSourceItems.get(seq.sourceName).add(itm);
                    }
                    seq.cursor++;
                }
            }

            Sequence compKey;
            if (numKeys == 1) {
                compKey = minItem.keys()[0];
            } else {
                List<Item> nonNullKeys = new ArrayList<>(numKeys);
                for (int k = 0; k < numKeys; k++) {
                    if (!minItem.keys()[k].isEmpty()) {
                        nonNullKeys.add(minItem.keys()[k].head());
                    }
                }
                compKey = Sequence.of(nonNullKeys.toArray(Item[]::new));
            }

            groups.add(new MergeGroup(groupAllItems, groupSourceItems, compKey, validSourceNames));
        }

        return new MergeExecutionState(store, groups, groupErrors);
    }

    private static Object wrapCompiledXPath(CompiledStylesheet compiled, Object key, int slot, XPathNode ast) {
        if (ast == null) return null;
        int idx = compiled != null ? compiled.compiledXPathIndex(key, slot) : -1;
        return idx >= 0 ? new CompiledXPathRef(idx, ast) : ast;
    }

    private static Sequence evalSequenceWithFocus(Controller ctrl, NodeStore defaultStore, Item contextItem, int position, int size, Object expr) {
        if (expr == null) return Sequence.empty();
        Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
        if (effCtrl != null) {
            return ControllerEvaluationHelper.evalSequenceWithFocus(effCtrl, contextItem, position, size, expr);
        }
        Object fallbackAst = (expr instanceof CompiledXPathRef ref) ? ref.fallbackAst() : expr;
        if (!(fallbackAst instanceof XPathNode ast)) {
            return Sequence.empty();
        }
        NodeStore store = (contextItem instanceof NodeItem ni) ? ni.nodeStore() : defaultStore;
        int nodeId = (contextItem instanceof NodeItem ni) ? ni.nodeId() : NodeStore.NULL_NODE;
        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(
                store,
                nodeId,
                position,
                size,
                Collections.emptyMap(),
                contextItem
        );
        return XPathEvaluator.eval(ast, ctx);
    }

    private static Sequence evalMergeKeyBodyWithFocus(Controller ctrl, CompiledStylesheet compiled, Item contextItem, int position, int size, MergeKeyDefinition mk) {
        Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
        CompiledStylesheet effCompiled = compiled != null ? compiled
                : (effCtrl != null && effCtrl.activeCompiledStylesheet() != null
                ? effCtrl.activeCompiledStylesheet()
                : TransformRuntime.getActiveStylesheet());
        int bodyIdx = effCompiled != null ? effCompiled.compiledBodyIndex(mk) : -1;
        if (bodyIdx < 0) {
            return Sequence.empty();
        }
        TransformRuntime.enterTemporaryOutputState();
        try {
            return ControllerEvaluationHelper.evalSequenceWithFocus(effCtrl, contextItem, position, size, new CompiledBodyRef(bodyIdx));
        } finally {
            TransformRuntime.exitTemporaryOutputState();
        }
    }

    private static List<MergeItem> buildMergeItems(
            Controller ctrl, CompiledStylesheet compiled, NodeStore defaultStore, Sequence rawItems, MergeSourceDefinition src, int numKeys
    ) {
        if (rawItems == null || rawItems.isEmpty()) {
            return new ArrayList<>();
        }
        int n = rawItems.size();
        List<MergeItem> result = new ArrayList<>(n);
        for (int j = 0; j < n; j++) {
            Item itm = rawItems.itemAt(j);
            Sequence[] keys = new Sequence[numKeys];
            for (int k = 0; k < numKeys; k++) {
                MergeKeyDefinition mk = src.mergeKeys().get(k);
                Sequence kSeq;
                Object mkSelectRef = wrapCompiledXPath(compiled, mk, 0, mk.selectAst());
                if (mkSelectRef != null) {
                    kSeq = evalSequenceWithFocus(ctrl, defaultStore, itm, 1, 1, mkSelectRef);
                } else if (mk.children() != null && !mk.children().isEmpty()) {
                    kSeq = evalMergeKeyBodyWithFocus(ctrl, compiled, itm, 1, 1, mk);
                } else {
                    kSeq = itm != null ? itm : Sequence.empty();
                }
                kSeq = XdmCoercion.atomize(kSeq);
                if (kSeq.size() > 1) {
                    throw new XsltDynamicError("XTTE1020", "xsl:merge-key evaluated to more than one atomic value");
                }
                keys[k] = kSeq;
            }
            result.add(new MergeItem(itm, keys));
        }
        return result;
    }

    private static void processInputSequence(MergeInputSequence inSeq, boolean sortBeforeMerge, MergeKeyProperty[] keyProps) {
        inSeq.sortBeforeMerge = sortBeforeMerge;
        if (sortBeforeMerge && inSeq.items.size() > 1) {
            inSeq.items.sort((m1, m2) -> compareCompositeKeys(m1.keys(), m2.keys(), keyProps));
        }
    }

    private static RuntimeException checkNextHeadOrder(List<MergeInputSequence> inputSequences, MergeKeyProperty[] keyProps) {
        for (MergeInputSequence seq : inputSequences) {
            if (!seq.sortBeforeMerge && seq.cursor > 0 && seq.cursor < seq.items.size()) {
                int cmp = compareCompositeKeys(seq.items.get(seq.cursor - 1).keys(), seq.items.get(seq.cursor).keys(), keyProps);
                if (cmp > 0) {
                    return new XsltDynamicError("XTDE2220", "Input sequence for xsl:merge-source "
                            + (seq.sourceName != null ? "'" + seq.sourceName + "'" : "")
                            + " is not sorted according to the merge keys");
                }
            }
        }
        return null;
    }

    private static int compareCompositeKeys(Sequence[] keys1, Sequence[] keys2, MergeKeyProperty[] props) {
        for (int k = 0; k < props.length; k++) {
            int cmp = compareSingleKey(keys1[k], keys2[k], props[k]);
            if (cmp != 0) {
                return props[k].descending() ? -cmp : cmp;
            }
        }
        return 0;
    }

    private static int compareSingleKey(Sequence k1, Sequence k2, MergeKeyProperty prop) {
        boolean empty1 = k1 == null || k1.isEmpty();
        boolean empty2 = k2 == null || k2.isEmpty();
        if (empty1 && empty2) return 0;
        if (empty1) return -1;
        if (empty2) return 1;

        Item it1 = k1.head();
        Item it2 = k2.head();

        if (prop.isNumber()) {
            double d1 = toDouble(it1);
            double d2 = toDouble(it2);
            if (Double.isNaN(d1) && Double.isNaN(d2)) return 0;
            if (Double.isNaN(d1)) return -1;
            if (Double.isNaN(d2)) return 1;
            return Double.compare(d1, d2);
        }

        if (isNumeric(it1) && isNumeric(it2)) {
            double d1 = toDouble(it1);
            double d2 = toDouble(it2);
            if (Double.isNaN(d1) && Double.isNaN(d2)) return 0;
            if (Double.isNaN(d1)) return -1;
            if (Double.isNaN(d2)) return 1;
            return Double.compare(d1, d2);
        }

        if (isNumeric(it1) && it2 instanceof UntypedAtomic ua2) {
            double d1 = toDouble(it1);
            double d2 = toDouble(ua2);
            if (Double.isNaN(d1) && Double.isNaN(d2)) return 0;
            if (Double.isNaN(d1)) return -1;
            if (Double.isNaN(d2)) return 1;
            return Double.compare(d1, d2);
        }

        if (it1 instanceof UntypedAtomic ua1 && isNumeric(it2)) {
            double d1 = toDouble(ua1);
            double d2 = toDouble(it2);
            if (Double.isNaN(d1) && Double.isNaN(d2)) return 0;
            if (Double.isNaN(d1)) return -1;
            if (Double.isNaN(d2)) return 1;
            return Double.compare(d1, d2);
        }

        if (it1 instanceof DateTimeValue dt1 && it2 instanceof DateTimeValue dt2) {
            return compareDateTimeValues(dt1, dt2);
        }
        if (it1 instanceof DateTimeValue dt1 && it2 instanceof UntypedAtomic ua2) {
            try {
                return compareDateTimeValues(dt1, DateTimeValue.of(ua2.stringValue()));
            } catch (Exception ignored) {}
        }
        if (it1 instanceof UntypedAtomic ua1 && it2 instanceof DateTimeValue dt2) {
            try {
                return compareDateTimeValues(DateTimeValue.of(ua1.stringValue()), dt2);
            } catch (Exception ignored) {}
        }
        if (it1 instanceof DateValue dv1 && it2 instanceof UntypedAtomic ua2) {
            try {
                return dv1.asLocalDate().compareTo(DateValue.of(ua2.stringValue()).asLocalDate());
            } catch (Exception ignored) {}
        }
        if (it1 instanceof UntypedAtomic ua1 && it2 instanceof DateValue dv2) {
            try {
                return DateValue.of(ua1.stringValue()).asLocalDate().compareTo(dv2.asLocalDate());
            } catch (Exception ignored) {}
        }
        if (it1 instanceof DateValue dv1 && it2 instanceof DateValue dv2) {
            return dv1.asLocalDate().compareTo(dv2.asLocalDate());
        }
        if (it1 instanceof TimeValue tv1 && it2 instanceof TimeValue tv2) {
            return tv1.asLocalTime().compareTo(tv2.asLocalTime());
        }
        if (it1 instanceof BooleanValue bv1 && it2 instanceof BooleanValue bv2) {
            return Boolean.compare(bv1.asBoolean(), bv2.asBoolean());
        }
        if (it1 instanceof DurationValue dur1 && it2 instanceof DurationValue dur2) {
            return compareDurations(dur1, dur2, "XTTE2230");
        }

        if (isStringLike(it1) && isStringLike(it2)) {
            return prop.collation().compare(it1.stringValue(), it2.stringValue());
        }

        throw new XsltDynamicError("XTTE2230", "Cannot compare merge keys of different types: " + it1 + " and " + it2);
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

    private static String resolveCollationUri(String collation, String baseUri, String defaultCollation) {
        if (collation == null || collation.isBlank()) {
            return defaultCollation != null ? defaultCollation : CollationRegistry.CODEPOINT_URI;
        }
        collation = collation.trim();
        if (baseUri != null && !baseUri.isBlank()) {
            try {
                java.net.URI base = new java.net.URI(baseUri);
                java.net.URI rel = new java.net.URI(collation);
                return base.resolve(rel).toString();
            } catch (Exception ignored) {}
        }
        return collation;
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

    private static boolean isStringLike(Item it) {
        return it instanceof StringValue || it instanceof UntypedAtomic || it instanceof AnyUriValue;
    }

}
