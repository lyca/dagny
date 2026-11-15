package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.accumulator.AccumulatorRuntime;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.fn.NodePathFunctions;
import de.lyca.dagny.runtime.key.KeyRuntime;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.io.StringWriter;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * Shared runtime helpers for context-dependent and XSLT-specific built-in functions
 * invoked by compiled bytecode and the AST evaluator.
 */
public final class ContextFunctionRuntimeHelper {

    private ContextFunctionRuntimeHelper() {}

    private static Controller effCtrl(Controller ctrl) {
        return ctrl != null ? ctrl : Controller.current();
    }

    private static void checkNotDynamicEvaluation(Controller ctrl, String fnName) {
        Controller eff = effCtrl(ctrl);
        if (eff != null && eff.dynamicEvaluation()) {
            throw new XsltDynamicError("XTDE3160", fnName + " is not allowed in dynamic XPath evaluation");
        }
    }

    private static <T> T withController(Controller ctrl, Callable<T> action) {
        if (!Controller.CURRENT.isBound() && ctrl != null) {
            try {
                return ScopedValue.where(Controller.CURRENT, ctrl).call(action::call);
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new XsltDynamicError("FOER0000", e.getMessage(), e);
            }
        }
        try {
            return action.call();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FOER0000", e.getMessage(), e);
        }
    }

    public static Item resolveFocusItemOrNull(Controller ctrl, NodeStore store, int contextNode) {
        Controller eff = effCtrl(ctrl);
        if (contextNode >= 1_000_000_000) {
            Item synth = eff != null ? eff.getSyntheticItem(contextNode) : null;
            if (synth != null) {
                return synth;
            }
        }
        if (contextNode < 0) {
            if (eff != null && eff.currentIterationItem() != null) {
                return eff.currentIterationItem();
            }
            if (eff != null && eff.hasStreamContext()) {
                return eff.currentStreamedNode();
            }
            return null;
        }
        return store != null ? NodeItem.of(store, contextNode) : null;
    }

    private static Item requireFocusItem(Controller ctrl, NodeStore store, int contextNode, String fnName, String absentCode) {
        Item ci = resolveFocusItemOrNull(ctrl, store, contextNode);
        if (ci == null) {
            throw new XsltDynamicError(absentCode, "Context item is absent for " + fnName);
        }
        return ci;
    }

    private static XdmNode requireFocusXdmNode(Controller ctrl, NodeStore store, int contextNode, String fnName) {
        Item ci = requireFocusItem(ctrl, store, contextNode, fnName, "XPDY0002");
        if (ci instanceof XdmNode xn) {
            return xn;
        }
        throw new XsltDynamicError("XPTY0004", "Context item for " + fnName + " must be a node");
    }

    private static Item requireFocusNodeItemOrStreamed(Controller ctrl, NodeStore store, int contextNode, String fnName, String absentCode) {
        Item ci = requireFocusItem(ctrl, store, contextNode, fnName, absentCode);
        if (ci instanceof NodeItem || ci instanceof StreamedNodeItem) {
            return ci;
        }
        throw new XsltDynamicError("XPTY0004", "Context item for " + fnName + " must be a node");
    }

    // --- 0-Argument Context Node & XSLT Functions ---

    public static Sequence fnName0(Controller ctrl, NodeStore store, int contextNode) {
        XdmNode xn = requireFocusXdmNode(ctrl, store, contextNode, "fn:name()");
        return BuiltInFunctions.name(xn);
    }

    public static Sequence fnLocalName0(Controller ctrl, NodeStore store, int contextNode) {
        XdmNode xn = requireFocusXdmNode(ctrl, store, contextNode, "fn:local-name()");
        return BuiltInFunctions.localName(xn);
    }

    public static Sequence fnNamespaceUri0(Controller ctrl, NodeStore store, int contextNode) {
        XdmNode xn = requireFocusXdmNode(ctrl, store, contextNode, "fn:namespace-uri()");
        return BuiltInFunctions.namespaceUri(xn);
    }

    public static Sequence fnNodeName0(Controller ctrl, NodeStore store, int contextNode) {
        XdmNode xn = requireFocusXdmNode(ctrl, store, contextNode, "fn:node-name()");
        return BuiltInFunctions.nodeName(xn);
    }

    public static Sequence fnBaseUri0(Controller ctrl, NodeStore store, int contextNode) {
        XdmNode xn = requireFocusXdmNode(ctrl, store, contextNode, "fn:base-uri()");
        Controller eff = effCtrl(ctrl);
        return withController(eff, () -> BuiltInFunctions.baseUri(xn));
    }

    public static Sequence fnDocumentUri0(Controller ctrl, NodeStore store, int contextNode) {
        XdmNode xn = requireFocusXdmNode(ctrl, store, contextNode, "fn:document-uri()");
        return BuiltInFunctions.documentUri(xn);
    }

    public static Sequence fnNilled0(Controller ctrl, NodeStore store, int contextNode) {
        XdmNode xn = requireFocusXdmNode(ctrl, store, contextNode, "fn:nilled()");
        return BuiltInFunctions.nilled(xn);
    }

    public static Sequence fnHasChildren0(Controller ctrl, NodeStore store, int contextNode) {
        Item ci = requireFocusNodeItemOrStreamed(ctrl, store, contextNode, "fn:has-children()", "XPDY0002");
        return BuiltInFunctions.hasChildren(ci);
    }

    public static Sequence fnGenerateId0(Controller ctrl, NodeStore store, int contextNode) {
        Item ci = requireFocusNodeItemOrStreamed(ctrl, store, contextNode, "fn:generate-id()", "XPDY0002");
        return BuiltInFunctions.generateId(ci);
    }

    public static Sequence fnRoot0(Controller ctrl, NodeStore store, int contextNode) {
        Item ci = requireFocusNodeItemOrStreamed(ctrl, store, contextNode, "fn:root()", "XPDY0002");
        return BuiltInFunctions.root(ci);
    }

    public static Sequence fnPath0(Controller ctrl, NodeStore store, int contextNode) {
        Item ci = requireFocusNodeItemOrStreamed(ctrl, store, contextNode, "fn:path()", "XPDY0002");
        return NodePathFunctions.path(ci);
    }

    public static Sequence fnCopyOf0(Controller ctrl, NodeStore store, int contextNode) {
        Item ci = requireFocusItem(ctrl, store, contextNode, "fn:copy-of()", "XPDY0002");
        return BuiltInFunctions.copyOf(ci);
    }

    public static Sequence fnSnapshot0(Controller ctrl, NodeStore store, int contextNode) {
        Item ci = requireFocusItem(ctrl, store, contextNode, "fn:snapshot()", "XPDY0002");
        return BuiltInFunctions.snapshot(ci);
    }

    public static Sequence fnCurrent(Controller ctrl, NodeStore store, int contextNode) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "fn:current()");
        if (eff != null) {
            if (eff.hasPinnedCurrentBarrier()) {
                throw new XsltDynamicError("XTDE1360", "Context item is absent for fn:current()");
            }
            Item pinned = eff.pinnedCurrentItem();
            if (pinned != null) {
                return pinned;
            }
        }
        Item ci = resolveFocusItemOrNull(eff, store, contextNode);
        if (ci == null) {
            throw new XsltDynamicError("XTDE1360", "Context item is absent for fn:current()");
        }
        return ci;
    }

    public static Sequence fnCurrentOutputUri(Controller ctrl) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "fn:current-output-uri()");
        return eff != null ? DocumentRuntime.currentResultDocument(eff) : Sequence.empty();
    }

    public static Sequence fnStaticBaseUri(Controller ctrl) {
        Controller eff = effCtrl(ctrl);
        String bu = DocumentRuntime.currentBaseUri(eff);
        return (bu != null && !bu.isEmpty()) ? AnyUriValue.of(bu) : Sequence.empty();
    }

    public static Sequence fnDefaultCollation(Controller ctrl) {
        Controller eff = effCtrl(ctrl);
        if (eff != null && eff.defaultCollation() != null && !eff.defaultCollation().isBlank()) {
            return StringValue.of(eff.defaultCollation());
        }
        return withController(eff, BuiltInFunctions::defaultCollation);
    }

    public static Sequence fnCurrentGroup(Controller ctrl, NodeStore store) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "fn:current-group()");
        if (eff == null) {
            throw new XsltDynamicError("XTDE1061", "current-group() called when current group is absent");
        }
        return eff.getCurrentGroup(store);
    }

    public static Sequence fnCurrentGroupingKey(Controller ctrl) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "fn:current-grouping-key()");
        if (eff == null) {
            throw new XsltDynamicError("XTDE1071", "current-grouping-key() called when current grouping key is absent");
        }
        return eff.getCurrentGroupingKey();
    }

    public static Sequence fnCurrentMergeGroup0(Controller ctrl) {
        return fnCurrentMergeGroup1(ctrl, null);
    }

    public static Sequence fnCurrentMergeGroup1(Controller ctrl, Sequence sourceNameSeq) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "fn:current-merge-group()");
        if (eff == null) {
            throw new XsltDynamicError("XTDE3480", "current-merge-group() called when current merge group is absent");
        }
        String sourceName = (sourceNameSeq != null && sourceNameSeq.head() != null) ? sourceNameSeq.head().stringValue() : null;
        return eff.getCurrentMergeGroup(sourceName);
    }

    public static Sequence fnCurrentMergeKey(Controller ctrl) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "fn:current-merge-key()");
        if (eff == null) {
            throw new XsltDynamicError("XTDE3510", "current-merge-key() called when current merge key is absent");
        }
        return eff.getCurrentMergeKey();
    }

    public static Sequence fnAvailableSystemProperties() {
        return BuiltInFunctions.availableSystemProperties();
    }

    // --- Document & Text Functions ---

    public static Sequence fnDoc(Controller ctrl, NodeStore store, Sequence hrefSeq) {
        if (hrefSeq == null || hrefSeq.isEmpty()) {
            return Sequence.empty();
        }
        return DocumentRuntime.doc(effCtrl(ctrl), hrefSeq.head().stringValue(), store);
    }

    public static Sequence fnDocAvailable(Controller ctrl, NodeStore store, Sequence hrefSeq) {
        if (hrefSeq == null || hrefSeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        try {
            Sequence s = DocumentRuntime.doc(effCtrl(ctrl), hrefSeq.head().stringValue(), store);
            return (s != null && !s.isEmpty()) ? BooleanValue.TRUE : BooleanValue.FALSE;
        } catch (Exception e) {
            return BooleanValue.FALSE;
        }
    }

    public static Sequence fnDocument1(Controller ctrl, NodeStore store, Sequence uriSeq) {
        return fnDocument(ctrl, store, uriSeq, null, false, null);
    }

    public static Sequence fnDocument2(Controller ctrl, NodeStore store, Sequence uriSeq, Sequence baseSeq) {
        return fnDocument(ctrl, store, uriSeq, baseSeq, true, null);
    }

    public static Sequence fnDocument(Controller ctrl, NodeStore store, Sequence uriSeq, Sequence baseSeq,
                                      boolean hasBaseArg, String fallbackBaseUri) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "document()");
        if (uriSeq == null || uriSeq.isEmpty()) {
            return Sequence.empty();
        }
        String baseUriStr = null;
        if (hasBaseArg) {
            if (baseSeq == null || baseSeq.isEmpty()) {
                throw new XsltTypeError("XPTY0004", "Second argument to document() cannot be empty");
            }
            if (!(baseSeq.head() instanceof NodeItem ni)) {
                throw new XsltTypeError("XPTY0004", "Second argument to document() must be a node");
            }
            baseUriStr = ni.nodeStore().getBaseUri(ni.nodeId());
            if (baseUriStr == null || baseUriStr.isEmpty()) {
                baseUriStr = ni.nodeStore().getDocumentUri();
            }
        }
        List<NodeItem> docs = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        var it = uriSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            String itemBaseUri = baseUriStr;
            if (!hasBaseArg) {
                if (item instanceof NodeItem ni) {
                    itemBaseUri = ni.nodeStore().getBaseUri(ni.nodeId());
                    if (itemBaseUri == null || itemBaseUri.isEmpty()) {
                        itemBaseUri = ni.nodeStore().getDocumentUri();
                    }
                } else {
                    itemBaseUri = fallbackBaseUri != null ? fallbackBaseUri : DocumentRuntime.currentBaseUri(eff);
                }
            }
            String uriStr = item.stringValue();
            if ((itemBaseUri == null || itemBaseUri.isEmpty()) && isRelativeUri(uriStr)) {
                throw new XsltDynamicError("XTDE1162", "No base URI available for document(): " + uriStr);
            }
            Sequence docSeq = DocumentRuntime.doc(eff, uriStr, store, itemBaseUri);
            if (docSeq != null && !docSeq.isEmpty() && docSeq.head() instanceof NodeItem docNode) {
                String docUri = docNode.nodeStore().getDocumentUri();
                String key = docUri != null ? docUri : ("doc@" + System.identityHashCode(docNode.nodeStore()));
                if (seenKeys.add(key)) {
                    docs.add(docNode);
                }
            }
        }
        if (docs.isEmpty()) return Sequence.empty();
        if (docs.size() == 1) return docs.get(0);
        return Sequence.of(docs.toArray(new Item[0]));
    }

    private static boolean isRelativeUri(String uriStr) {
        if (uriStr == null || uriStr.isEmpty()) return true;
        try {
            return !new URI(uriStr).isAbsolute();
        } catch (Exception e) {
            return true;
        }
    }

    public static Sequence fnUnparsedText1(Controller ctrl, Sequence hrefSeq) {
        return fnUnparsedText2(ctrl, hrefSeq, null);
    }

    public static Sequence fnUnparsedText2(Controller ctrl, Sequence hrefSeq, Sequence encSeq) {
        if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
        String encoding = (encSeq != null && !encSeq.isEmpty()) ? encSeq.head().stringValue() : null;
        return DocumentRuntime.unparsedText(effCtrl(ctrl), hrefSeq.head().stringValue(), encoding);
    }

    public static Sequence fnUnparsedTextLines1(Controller ctrl, Sequence hrefSeq) {
        return fnUnparsedTextLines2(ctrl, hrefSeq, null);
    }

    public static Sequence fnUnparsedTextLines2(Controller ctrl, Sequence hrefSeq, Sequence encSeq) {
        if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
        String encoding = (encSeq != null && !encSeq.isEmpty()) ? encSeq.head().stringValue() : null;
        return DocumentRuntime.unparsedTextLines(effCtrl(ctrl), hrefSeq.head().stringValue(), encoding);
    }

    public static Sequence fnUnparsedTextAvailable1(Controller ctrl, Sequence hrefSeq) {
        return fnUnparsedTextAvailable2(ctrl, hrefSeq, null);
    }

    public static Sequence fnUnparsedTextAvailable2(Controller ctrl, Sequence hrefSeq, Sequence encSeq) {
        if (hrefSeq == null || hrefSeq.isEmpty()) return BooleanValue.FALSE;
        String encoding = (encSeq != null && !encSeq.isEmpty()) ? encSeq.head().stringValue() : null;
        return DocumentRuntime.unparsedTextAvailable(effCtrl(ctrl), hrefSeq.head().stringValue(), encoding);
    }

    public static Sequence fnJsonDoc1(Controller ctrl, Sequence hrefSeq) {
        return fnJsonDoc2(ctrl, hrefSeq, Sequence.empty());
    }

    public static Sequence fnJsonDoc2(Controller ctrl, Sequence hrefSeq, Sequence optionsSeq) {
        if (hrefSeq == null || hrefSeq.isEmpty()) return Sequence.empty();
        Sequence textSeq = DocumentRuntime.unparsedText(effCtrl(ctrl), hrefSeq.head().stringValue(), null);
        if (textSeq.isEmpty()) return Sequence.empty();
        return BuiltInFunctions.parseJson(textSeq, optionsSeq != null ? optionsSeq : Sequence.empty());
    }

    public static Sequence fnStreamAvailable(Controller ctrl, Sequence hrefSeq) {
        if (hrefSeq == null || hrefSeq.isEmpty()) return BooleanValue.FALSE;
        return DocumentRuntime.unparsedTextAvailable(effCtrl(ctrl), hrefSeq.head().stringValue(), null);
    }

    // --- Serialize ---

    public static Sequence fnSerialize1(Sequence arg) {
        return fnSerialize2(arg, null);
    }

    public static Sequence fnSerialize2(Sequence arg, Sequence params) {
        if (arg == null || arg.isEmpty()) return StringValue.EMPTY;
        Item item = arg.head();
        if (item instanceof NodeItem ni) {
            StringWriter sw = new StringWriter();
            XmlSerializer ser = new XmlSerializer(sw);
            CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), ser);
            return StringValue.of(sw.toString());
        }
        if (item instanceof MapItem || item instanceof ArrayItem) {
            return StringValue.of(serializeToJson(item));
        }
        return StringValue.of(item.stringValue());
    }

    public static String serializeToJson(Item item) {
        StringBuilder sb = new StringBuilder();
        serializeItemToJson(item, sb);
        return sb.toString();
    }

    private static void serializeItemToJson(Item item, StringBuilder sb) {
        if (item == null) {
            sb.append("null");
            return;
        }
        if (item instanceof MapItem mi) {
            sb.append("{");
            boolean first = true;
            for (Map.Entry<Item, Sequence> entry : mi.asMap().entrySet()) {
                if (!first) sb.append(",");
                first = false;
                escapeJsonString(entry.getKey().stringValue(), sb);
                sb.append(":");
                Sequence val = entry.getValue();
                if (val == null || val.isEmpty()) {
                    sb.append("null");
                } else if (val.size() == 1) {
                    serializeItemToJson(val.head(), sb);
                } else {
                    sb.append("[");
                    for (int i = 0; i < val.size(); i++) {
                        if (i > 0) sb.append(",");
                        serializeItemToJson(val.itemAt(i), sb);
                    }
                    sb.append("]");
                }
            }
            sb.append("}");
        } else if (item instanceof ArrayItem ai) {
            sb.append("[");
            for (int i = 1; i <= ai.arrayLength(); i++) {
                if (i > 1) sb.append(",");
                Sequence member = ai.get(i);
                if (member == null || member.isEmpty()) {
                    sb.append("null");
                } else if (member.size() == 1) {
                    serializeItemToJson(member.head(), sb);
                } else {
                    sb.append("[");
                    for (int j = 0; j < member.size(); j++) {
                        if (j > 0) sb.append(",");
                        serializeItemToJson(member.itemAt(j), sb);
                    }
                    sb.append("]");
                }
            }
            sb.append("]");
        } else if (item instanceof BooleanValue bv) {
            sb.append(bv.asBoolean() ? "true" : "false");
        } else if (item instanceof IntegerItem || item instanceof DoubleValue || item instanceof DecimalValue || item instanceof FloatValue) {
            sb.append(item.stringValue());
        } else {
            escapeJsonString(item.stringValue(), sb);
        }
    }

    private static void escapeJsonString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    // --- Accumulators, Entities, Regex, Lang, Resolve-URI ---

    public static Sequence fnAccumulatorBefore(Controller ctrl, NodeStore store, int contextNode, Sequence nameSeq) {
        return evalAccumulator(ctrl, store, contextNode, nameSeq, false);
    }

    public static Sequence fnAccumulatorAfter(Controller ctrl, NodeStore store, int contextNode, Sequence nameSeq) {
        return evalAccumulator(ctrl, store, contextNode, nameSeq, true);
    }

    private static Sequence evalAccumulator(Controller ctrl, NodeStore store, int contextNode, Sequence nameSeq, boolean isAfter) {
        Controller eff = effCtrl(ctrl);
        String fnName = isAfter ? "fn:accumulator-after()" : "fn:accumulator-before()";
        checkNotDynamicEvaluation(eff, fnName);
        if (nameSeq == null || nameSeq.isEmpty()) {
            throw new XsltDynamicError("XTDE3340", "Accumulator name cannot be empty sequence");
        }
        String accName = nameSeq.head().stringValue();
        if (eff != null && eff.hasStreamContext()) {
            return eff.streamContext().getAccumulatorValue(accName, isAfter);
        }
        Item ci = resolveFocusItemOrNull(eff, store, contextNode);
        if (ci instanceof StreamedNodeItem) {
            return Sequence.empty();
        }
        if (!(ci instanceof NodeItem ni)) {
            throw new XsltDynamicError("XTTE3360", "Context item is not a node for " + fnName);
        }
        byte kind = ni.nodeStore().getNodeKind(ni.nodeId());
        if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.NAMESPACE) {
            throw new XsltDynamicError("XTTE3360", "Context item must not be an attribute or namespace node for " + fnName);
        }
        return AccumulatorRuntime.getAccumulatorValue(eff, ni.nodeStore(), ni.nodeId(), accName, isAfter);
    }

    public static Sequence fnUnparsedEntityUri1(Controller ctrl, NodeStore store, int contextNode, Sequence nameSeq) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "fn:unparsed-entity-uri()");
        Item node = requireFocusNodeItemOrStreamed(eff, store, contextNode, "fn:unparsed-entity-uri()", "XTDE1370");
        return BuiltInFunctions.unparsedEntityUri(nameSeq, node);
    }

    public static Sequence fnUnparsedEntityUri2(Controller ctrl, Sequence nameSeq, Sequence nodeSeq) {
        checkNotDynamicEvaluation(ctrl, "fn:unparsed-entity-uri()");
        return BuiltInFunctions.unparsedEntityUri(nameSeq, nodeSeq);
    }

    public static Sequence fnUnparsedEntityPublicId1(Controller ctrl, NodeStore store, int contextNode, Sequence nameSeq) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "fn:unparsed-entity-public-id()");
        Item node = requireFocusNodeItemOrStreamed(eff, store, contextNode, "fn:unparsed-entity-public-id()", "XTDE1380");
        return BuiltInFunctions.unparsedEntityPublicId(nameSeq, node);
    }

    public static Sequence fnUnparsedEntityPublicId2(Controller ctrl, Sequence nameSeq, Sequence nodeSeq) {
        checkNotDynamicEvaluation(ctrl, "fn:unparsed-entity-public-id()");
        return BuiltInFunctions.unparsedEntityPublicId(nameSeq, nodeSeq);
    }

    public static Sequence fnRegexGroup(Controller ctrl, Sequence groupSeq) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "fn:regex-group()");
        if (groupSeq == null || groupSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        double d;
        try {
            d = Double.parseDouble(groupSeq.head().stringValue().trim());
        } catch (NumberFormatException e) {
            d = 0;
        }
        int groupNum = (int) Math.round(d);
        return StringValue.of(eff != null ? eff.regexGroup(groupNum) : "");
    }

    public static Sequence fnLang1(Controller ctrl, NodeStore store, int contextNode, Sequence testSeq) {
        Item ci = requireFocusItem(ctrl, store, contextNode, "fn:lang()", "XPDY0002");
        if (!(ci instanceof NodeItem ni)) {
            throw new XsltDynamicError("XPTY0004", "Context item for fn:lang() is not a node");
        }
        return BuiltInFunctions.langNode(testSeq, ni.nodeStore(), ni.nodeId());
    }

    public static Sequence fnLang2(Sequence testSeq, Sequence nodeSeq) {
        if (nodeSeq == null || nodeSeq.isEmpty() || !(nodeSeq.head() instanceof NodeItem ni)) {
            return BooleanValue.FALSE;
        }
        return BuiltInFunctions.langNode(testSeq, ni.nodeStore(), ni.nodeId());
    }

    public static Sequence fnResolveUri1(Controller ctrl, Sequence relSeq) {
        Controller eff = effCtrl(ctrl);
        String base = DocumentRuntime.currentBaseUri(eff);
        if (base == null || base.isEmpty()) {
            throw new XsltDynamicError("FONS0005", "Base URI is absent in static context");
        }
        return BuiltInFunctions.resolveUri(relSeq, StringValue.of(base));
    }

    // --- Keys & IDs ---

    private static Map<String, String> effectiveNamespaces(Controller ctrl, Map<String, String> staticNs) {
        if (staticNs != null && !staticNs.isEmpty()) {
            return staticNs;
        }
        Controller eff = effCtrl(ctrl);
        return (eff != null && eff.stylesheetNamespaces() != null && !eff.stylesheetNamespaces().isEmpty())
                ? eff.stylesheetNamespaces() : null;
    }

    public static Sequence fnKey2(Controller ctrl, NodeStore store, int contextNode,
                                  Sequence keyNameSeq, Sequence keyValSeq, Map<String, String> nsMap) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "2-argument key()");
        Item ci = resolveFocusItemOrNull(eff, store, contextNode);
        if (ci == null) {
            throw new XsltDynamicError("XTDE1270", "Context item is absent for key()");
        }
        NodeStore targetStore;
        int targetNode;
        if (ci instanceof NodeItem ni) {
            targetStore = ni.nodeStore();
            targetNode = ni.nodeId();
        } else if (ci instanceof StreamedNodeItem sni) {
            NodeItem snap = sni.snapshot();
            targetStore = snap.nodeStore();
            targetNode = snap.nodeId();
        } else {
            throw new XsltDynamicError("XPTY0004", "Context item for key() is not a node");
        }
        return KeyRuntime.lookupKey(eff, targetStore, targetNode, keyNameSeq, keyValSeq, null, effectiveNamespaces(eff, nsMap));
    }

    public static Sequence fnKey3(Controller ctrl, NodeStore store, int contextNode,
                                  Sequence keyNameSeq, Sequence keyValSeq, Sequence topSeq, Map<String, String> nsMap) {
        Controller eff = effCtrl(ctrl);
        return KeyRuntime.lookupKey(eff, store, contextNode, keyNameSeq, keyValSeq, topSeq, effectiveNamespaces(eff, nsMap));
    }

    public static Sequence fnId1(Controller ctrl, NodeStore store, int contextNode, Sequence idRefsSeq) {
        NodeItem ni = requireFocusNodeItemForLookup(ctrl, store, contextNode, "id()");
        return KeyRuntime.lookupId(effCtrl(ctrl), ni.nodeStore(), ni.nodeId(), idRefsSeq, null);
    }

    public static Sequence fnId2(Controller ctrl, NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        return KeyRuntime.lookupId(effCtrl(ctrl), store, contextNode, idRefsSeq, topSeq);
    }

    public static Sequence fnIdref1(Controller ctrl, NodeStore store, int contextNode, Sequence idRefsSeq) {
        NodeItem ni = requireFocusNodeItemForLookup(ctrl, store, contextNode, "idref()");
        return KeyRuntime.lookupIdref(effCtrl(ctrl), ni.nodeStore(), ni.nodeId(), idRefsSeq, null);
    }

    public static Sequence fnIdref2(Controller ctrl, NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        return KeyRuntime.lookupIdref(effCtrl(ctrl), store, contextNode, idRefsSeq, topSeq);
    }

    public static Sequence fnElementWithId1(Controller ctrl, NodeStore store, int contextNode, Sequence idRefsSeq) {
        NodeItem ni = requireFocusNodeItemForLookup(ctrl, store, contextNode, "element-with-id()");
        return KeyRuntime.lookupElementWithId(effCtrl(ctrl), ni.nodeStore(), ni.nodeId(), idRefsSeq, null);
    }

    public static Sequence fnElementWithId2(Controller ctrl, NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        return KeyRuntime.lookupElementWithId(effCtrl(ctrl), store, contextNode, idRefsSeq, topSeq);
    }

    private static NodeItem requireFocusNodeItemForLookup(Controller ctrl, NodeStore store, int contextNode, String fnName) {
        Item ci = requireFocusItem(ctrl, store, contextNode, fnName, "XPDY0002");
        if (ci instanceof NodeItem ni) {
            return ni;
        }
        if (ci instanceof StreamedNodeItem sni) {
            return sni.snapshot();
        }
        throw new XsltDynamicError("XPTY0004", "Context item for " + fnName + " is not a node");
    }

    // --- System & Introspection Functions ---

    public static Sequence fnSystemProperty(Controller ctrl, Sequence propSeq, Map<String, String> nsMap) {
        Controller eff = effCtrl(ctrl);
        return BuiltInFunctions.systemProperty(propSeq, effectiveNamespaces(eff, nsMap));
    }

    public static Sequence fnFunctionAvailable1(Controller ctrl, Sequence nameSeq, Map<String, String> nsMap) {
        return fnFunctionAvailable2(ctrl, nameSeq, null, nsMap);
    }

    public static Sequence fnFunctionAvailable2(Controller ctrl, Sequence nameSeq, Sequence aritySeq, Map<String, String> nsMap) {
        Controller eff = effCtrl(ctrl);
        checkNotDynamicEvaluation(eff, "fn:function-available()");
        Map<String, String> resolvedNs = effectiveNamespaces(eff, nsMap);
        return withController(eff, () -> BuiltInFunctions.functionAvailable(nameSeq, aritySeq, resolvedNs));
    }

    public static Sequence fnElementAvailable(Controller ctrl, Sequence nameSeq) {
        checkNotDynamicEvaluation(ctrl, "fn:element-available()");
        return BuiltInFunctions.elementAvailable(nameSeq);
    }

    public static Sequence fnTypeAvailable(Controller ctrl, Sequence nameSeq) {
        checkNotDynamicEvaluation(ctrl, "fn:type-available()");
        return BuiltInFunctions.typeAvailable(nameSeq);
    }

    public static Sequence fnFunctionLookup(Controller ctrl, NodeStore store, int contextNode,
                                            Sequence qnameSeq, Sequence aritySeq, Map<String, String> nsMap) {
        Controller eff = effCtrl(ctrl);
        return FunctionLookupRuntimeHelper.lookup(eff, store, contextNode, qnameSeq, aritySeq, effectiveNamespaces(eff, nsMap));
    }
}
