package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import static de.lyca.dagny.runtime.transform.TransformRuntime.emitText;
import static de.lyca.dagny.runtime.transform.TransformRuntime.evaluateAvt;
import static de.lyca.dagny.runtime.transform.TransformRuntime.evaluateString;
import static de.lyca.dagny.runtime.transform.TransformRuntime.getController;
import static de.lyca.dagny.runtime.transform.TransformRuntime.getSyntheticItem;
import static de.lyca.dagny.runtime.transform.TransformRuntime.isTemplateReturningSequence;
import static de.lyca.dagny.runtime.transform.TransformRuntime.recordTemplateItems;

/**
 * Helper class handling namespace emission, dynamic elements and attributes,
 * value-of construction, and map/atomic item serialization for TransformRuntime.
 */
public final class RuntimeCopyAndAttributeHelper {

    private RuntimeCopyAndAttributeHelper() {}

    public static void emitNamespace(NodeStore store, int contextNode, Object prefixAvt, Object selectAst, String defaultText, XmlSerializer serializer) {
        String prefix = evaluateAvt(store, contextNode, prefixAvt);
        emitNamespaceResolved(store, contextNode, prefix, selectAst, defaultText, serializer);
    }

    public static void emitNamespaceResolved(NodeStore store, int contextNode, String rawPrefix, Object selectAst, String defaultText, XmlSerializer serializer) {
        String prefix = rawPrefix != null ? rawPrefix.trim() : "";
        String uri = selectAst != null ? evaluateString(store, contextNode, selectAst) : (defaultText != null ? defaultText : "");
        uri = uri != null ? uri.trim() : "";

        if ("xml".equals(prefix) && "http://www.w3.org/XML/1998/namespace".equals(uri)) {
            return;
        }

        if (!prefix.isEmpty() && (!TypeValidator.isValidNCName(prefix) || "xmlns".equals(prefix))) {
            throw new XsltDynamicError("XTDE0920", "The evaluated prefix of xsl:namespace is not a valid NCName or is 'xmlns': '" + prefix + "'");
        }
        if ("xml".equals(prefix) && !"http://www.w3.org/XML/1998/namespace".equals(uri)) {
            throw new XsltDynamicError("XTDE0925", "The prefix 'xml' cannot be bound to any URI other than 'http://www.w3.org/XML/1998/namespace'");
        }
        if (!"xml".equals(prefix) && "http://www.w3.org/XML/1998/namespace".equals(uri)) {
            throw new XsltDynamicError("XTDE0925", "The URI 'http://www.w3.org/XML/1998/namespace' can only be bound to the prefix 'xml'");
        }
        if ("http://www.w3.org/2000/xmlns/".equals(uri)) {
            throw new XsltDynamicError("XTDE0905", "The namespace URI 'http://www.w3.org/2000/xmlns/' is not permitted in xsl:namespace");
        }
        if (uri.isEmpty()) {
            throw new XsltDynamicError("XTDE0930", "The namespace URI of xsl:namespace cannot be zero-length");
        }

        if (isTemplateReturningSequence() && !(serializer instanceof CaptureSerializer || serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer)) {
            try {
                de.lyca.dagny.runtime.nodestore.NamePool pool = store != null ? store.getNamePool() : de.lyca.dagny.runtime.nodestore.NamePool.getDefault();
                int code = pool.allocate("", "", prefix != null ? prefix : "");
                de.lyca.dagny.runtime.nodestore.FlatNodeStore nsStore = de.lyca.dagny.runtime.nodestore.FlatNodeStore.singleRootNode(pool, NodeKind.NAMESPACE, code, uri);
                TransformRuntime.recordTemplateItem(de.lyca.dagny.runtime.xdm.NodeItem.of(nsStore, 0));
                return;
            } catch (Exception ignored) {
            }
        }

        if (serializer != null && (!isTemplateReturningSequence() || serializer instanceof CaptureSerializer || serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer)) {
            serializer.namespace(prefix, uri);
        }
    }

    public static void emitNamespace(NodeStore store, int contextNode, String prefixAvt, Object selectAst, String defaultText, XmlSerializer serializer) {
        emitNamespace(store, contextNode, (Object) prefixAvt, selectAst, defaultText, serializer);
    }

    public static void startElementDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int elementId, Object nameAvt, Object namespaceAvt) {
        String name = evaluateAvt(store, contextNode, nameAvt).trim();
        String uri = namespaceAvt != null ? evaluateAvt(store, contextNode, namespaceAvt).trim() : null;
        startElementDynamicResolved(serializer, store, contextNode, className, elementId, name, uri);
    }

    public static void startElementDynamicResolved(XmlSerializer serializer, NodeStore store, int contextNode, String className, int elementId, String rawName, String rawNamespaceUri) {
        String name = rawName != null ? rawName.trim() : "";
        if (!TypeValidator.isValidQName(name)) {
            throw new XsltDynamicError("XTDE0820", "The evaluated name of xsl:element is not a valid QName: '" + name + "'");
        }
        if (name.startsWith("xmlns:")) {
            throw new XsltDynamicError("XTDE0830", "The name of xsl:element cannot start with 'xmlns:'");
        }

        String prefix = "";
        String local = name;
        int colon = name.indexOf(':');
        if (colon > 0) {
            prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
        }

        TransformRuntime.DynamicElementContext ctx = null;
        Controller ctrl = getController();
        if (ctrl != null && ctrl.getExecutable() != null) {
            ctx = ctrl.getExecutable().getElementContext(elementId);
        }
        Map<String, String> inScopeNs = ctx != null ? ctx.inScopeNamespaces() : null;
        if (inScopeNs == null) inScopeNs = Map.of();
        String defaultNs = ctx != null ? ctx.defaultNamespace() : null;

        String uri = null;
        if (rawNamespaceUri != null) {
            uri = rawNamespaceUri.trim();
            if ("http://www.w3.org/2000/xmlns/".equals(uri)) {
                throw new XsltDynamicError("XTDE0835", "Namespace URI cannot be 'http://www.w3.org/2000/xmlns/'");
            }
            if ("xml".equals(prefix) && !"http://www.w3.org/XML/1998/namespace".equals(uri)) {
                throw new XsltDynamicError("XTDE0830", "Prefix 'xml' must be bound to XML namespace URI");
            }
            if ("http://www.w3.org/XML/1998/namespace".equals(uri) && prefix.isEmpty()) {
                prefix = "xml";
            }
        } else {
            if (!prefix.isEmpty()) {
                uri = inScopeNs.get(prefix);
                if (uri == null) {
                    throw new XsltDynamicError("XTDE0830", "Undeclared prefix in xsl:element name: " + prefix);
                }
            } else {
                uri = defaultNs != null ? defaultNs : inScopeNs.get("");
            }
        }

        if (serializer != null && (!isTemplateReturningSequence() || serializer instanceof CaptureSerializer)) {
            serializer.startElement(prefix, local, uri);
        }
    }

    public static void startElementDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int elementId, String nameAvt, String namespaceAvt) {
        startElementDynamic(serializer, store, contextNode, className, elementId, (Object) nameAvt, (Object) namespaceAvt);
    }

    public static void attributeDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int attrId, Object nameAvt, Object namespaceAvt, Object selectAst, String text) {
        String val = selectAst != null ? evaluateString(store, contextNode, selectAst) : (text != null ? text : "");
        TransformInstructionHelper.attributeDynamic(serializer, store, contextNode, className, attrId, nameAvt, namespaceAvt, val);
    }

    public static void attributeDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int attrId, String nameAvt, String namespaceAvt, Object selectAst, String text) {
        attributeDynamic(serializer, store, contextNode, className, attrId, (Object) nameAvt, (Object) namespaceAvt, selectAst, text);
    }

    public static void valueOf(NodeStore store, int contextNode, Sequence seq, boolean doe, String separator, XmlSerializer serializer) {
        valueOfInternal(store, contextNode, seq, doe, separator, true, serializer);
    }

    public static void valueOfResolved(NodeStore store, int contextNode, Sequence seq, boolean doe, String separator, XmlSerializer serializer) {
        valueOfInternal(store, contextNode, seq, doe, separator, false, serializer);
    }

    private static Sequence mergeTextAndAtomize(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        List<Item> merged = new ArrayList<>();
        StringBuilder pendingText = null;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item itm = it.next();
            if (itm instanceof de.lyca.dagny.runtime.xdm.XdmNode xn && xn.nodeKind() == NodeKind.TEXT) {
                String str = xn.stringValue();
                if (!str.isEmpty()) {
                    if (pendingText == null) pendingText = new StringBuilder(str);
                    else pendingText.append(str);
                }
            } else {
                if (pendingText != null) {
                    merged.add(StringValue.of(pendingText.toString()));
                    pendingText = null;
                }
                merged.add(itm);
            }
        }
        if (pendingText != null) merged.add(StringValue.of(pendingText.toString()));
        if (merged.isEmpty()) return Sequence.empty();
        Sequence.Builder mb = Sequence.builder();
        for (Item item : merged) mb.add(item);
        return XdmCoercion.atomize(mb.build());
    }

    public static String constructSimpleContent(Sequence seq, String separator) {
        Sequence result = mergeTextAndAtomize(seq);
        if (result.isEmpty()) return "";
        if (result.size() == 1) {
            return result.head().stringValue();
        }
        String sep = separator != null ? separator : " ";
        StringBuilder sb = new StringBuilder();
        SequenceIterator iter = result.iterate();
        boolean first = true;
        while (iter.hasNext()) {
            if (!first) sb.append(sep);
            sb.append(iter.next().stringValue());
            first = false;
        }
        return sb.toString();
    }

    private static void valueOfInternal(NodeStore store, int contextNode, Sequence seq, boolean doe, String separator, boolean evaluateSeparatorAvt, XmlSerializer serializer) {
        Sequence result = mergeTextAndAtomize(seq);
        if (result.isEmpty()) return;
        if (result.size() == 1) {
            emitText(serializer, result.head().stringValue(), doe);
        } else {
            if (getController().isBackwardsCompatible() && separator == null) {
                emitText(serializer, result.head().stringValue(), doe);
                return;
            }
            String sep = separator != null ? (evaluateSeparatorAvt && separator.contains("{") ? evaluateAvt(store, contextNode, separator) : separator) : " ";
            StringBuilder sb = new StringBuilder();
            SequenceIterator iter = result.iterate();
            boolean first = true;
            while (iter.hasNext()) {
                if (!first) sb.append(sep);
                sb.append(iter.next().stringValue());
                first = false;
            }
            emitText(serializer, sb.toString(), doe);
        }
    }

    public static void valueOf(NodeStore store, int contextNode, Object selectAst, boolean doe, String separator, XmlSerializer serializer) {
        if (selectAst == null) {
            String val = store != null ? store.getStringValue(contextNode) : "";
            emitText(serializer, val, doe);
            return;
        }
        Sequence seq = (selectAst instanceof Sequence s) ? s : getController().evalSequence(store, contextNode, selectAst);
        valueOf(store, contextNode, seq, doe, separator, serializer);
    }

    public static void emitMap(NodeStore store, int contextNode, BiFunction<NodeStore, Integer, Sequence> producer, XmlSerializer serializer) {
        if (producer != null) {
            Sequence seq = producer.apply(store, contextNode);
            recordTemplateItems(seq);
            if (serializer != null && seq != null && !seq.isEmpty()) {
                Item item = seq.head();
                if (serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer rxs) {
                    rxs.recordItem(item);
                } else if (serializer instanceof CaptureSerializer cs) {
                    cs.recordItem(item);
                } else if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                           "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
                    serializer.characters(CopyRuntime.serializeJson((MapItem) item, serializer.getProperties().allowDuplicateNames()), false);
                } else {
                    throw new XsltDynamicError("XTDE0450", "Cannot output a map item in an element or document sequence constructor");
                }
            }
        }
    }

    public static void emitMapEntry(NodeStore store, int contextNode, BiFunction<NodeStore, Integer, Sequence> producer, XmlSerializer serializer) {
        emitMap(store, contextNode, producer, serializer);
    }

    public static void outputAtomicItem(XmlSerializer serializer, Item item) {
        if (item != null) {
            emitText(serializer, item.stringValue(), false);
        }
    }

    public static void outputAtomicItem(int contextNode, XmlSerializer serializer) {
        if (contextNode >= 1_000_000_000 || contextNode < 0) {
            Item synth = getSyntheticItem(contextNode);
            if (synth != null && serializer != null) {
                serializer.characters(synth.stringValue(), false);
            }
        }
    }

    public static boolean isArrayItem(Item item) {
        return item instanceof ArrayItem;
    }

    public static boolean isArrayItem(int contextNode) {
        if (contextNode < 0 || contextNode >= 1_000_000_000) {
            Item synth = getSyntheticItem(contextNode);
            return synth instanceof ArrayItem;
        }
        return false;
    }

    public static boolean isMapItem(Item item) {
        return item instanceof MapItem;
    }

    public static boolean isMapItem(int contextNode) {
        if (contextNode < 0 || contextNode >= 1_000_000_000) {
            Item synth = getSyntheticItem(contextNode);
            return synth instanceof MapItem;
        }
        return false;
    }

    public static boolean isAtomicItem(Item item) {
        return item instanceof AtomicItem;
    }

    public static boolean isAtomicItem(int contextNode) {
        if (contextNode < 0 || contextNode >= 1_000_000_000) {
            Item synth = getSyntheticItem(contextNode);
            return synth instanceof AtomicItem;
        }
        return false;
    }
}
