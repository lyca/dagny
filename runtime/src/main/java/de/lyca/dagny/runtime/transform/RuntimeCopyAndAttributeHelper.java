// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.NamePool;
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
import java.util.Arrays;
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
        if (uri == null) uri = "";

        if ("xml".equals(prefix) && "http://www.w3.org/XML/1998/namespace".equals(uri)) {
            return;
        }

        if (!prefix.isEmpty() && (!TypeValidator.isValidNCName(prefix) || "xmlns".equals(prefix))) {
            throw new DynamicError("XTDE0920", "The evaluated prefix of xsl:namespace is not a valid NCName or is 'xmlns': '" + prefix + "'");
        }
        if ("xml".equals(prefix) && !"http://www.w3.org/XML/1998/namespace".equals(uri)) {
            throw new DynamicError("XTDE0925", "The prefix 'xml' cannot be bound to any URI other than 'http://www.w3.org/XML/1998/namespace'");
        }
        if (!"xml".equals(prefix) && "http://www.w3.org/XML/1998/namespace".equals(uri)) {
            throw new DynamicError("XTDE0925", "The URI 'http://www.w3.org/XML/1998/namespace' can only be bound to the prefix 'xml'");
        }
        if ("http://www.w3.org/2000/xmlns/".equals(uri)) {
            throw new DynamicError("XTDE0905", "The namespace URI 'http://www.w3.org/2000/xmlns/' is not permitted in xsl:namespace");
        }
        if (uri.isEmpty()) {
            throw new DynamicError("XTDE0930", "The namespace URI of xsl:namespace cannot be zero-length");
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
            throw new DynamicError("XTDE0820", "The evaluated name of xsl:element is not a valid QName: '" + name + "'");
        }
        if (name.startsWith("xmlns:")) {
            throw new DynamicError("XTDE0830", "The name of xsl:element cannot start with 'xmlns:'");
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
                throw new DynamicError("XTDE0835", "Namespace URI cannot be 'http://www.w3.org/2000/xmlns/'");
            }
            if ("xml".equals(prefix) && !"http://www.w3.org/XML/1998/namespace".equals(uri)) {
                throw new DynamicError("XTDE0830", "Prefix 'xml' must be bound to XML namespace URI");
            }
            if ("http://www.w3.org/XML/1998/namespace".equals(uri) && prefix.isEmpty()) {
                prefix = "xml";
            }
            if (uri.isEmpty() && !prefix.isEmpty()) {
                prefix = "";
            }
        } else {
            if (!prefix.isEmpty()) {
                uri = inScopeNs.get(prefix);
                if (uri == null) {
                    throw new DynamicError("XTDE0830", "Undeclared prefix in xsl:element name: " + prefix);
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
        if (seq == null || seq.isEmpty()) {
            return;
        }
        if (seq instanceof AtomicItem ai) {
            emitText(serializer, ai.stringValue(), doe);
            return;
        }
        if (seq instanceof de.lyca.dagny.runtime.xdm.NodeSequence ns && ns.size() == 1) {
            int nid = ns.firstNodeId();
            NodeStore nsStore = ns.nodeStore();
            if (nsStore.getNodeKind(nid) == NodeKind.TEXT) {
                CharSequence raw = nsStore.getRawValue(nid);
                if (raw.length() > 0) {
                    emitText(serializer, raw, doe);
                }
                return;
            }
            emitText(serializer, TransformFastPathHelper.nodeRawCharSequence(nsStore, nid), doe);
            return;
        }
        if (seq instanceof de.lyca.dagny.runtime.xdm.NodeItem ni) {
            if (ni.nodeKind() == NodeKind.TEXT) {
                CharSequence raw = ni.nodeStore().getRawValue(ni.nodeId());
                if (raw.length() > 0) {
                    emitText(serializer, raw, doe);
                }
                return;
            }
            emitText(serializer, TransformFastPathHelper.nodeRawCharSequence(ni.nodeStore(), ni.nodeId()), doe);
            return;
        }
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
                } else {
                    serializer.writeTypedItemIfSpecial(item);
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
        if (TransientNodeRegistry.isSyntheticId(contextNode) || contextNode < 0) {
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
        if (contextNode < 0 || TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item synth = getSyntheticItem(contextNode);
            return synth instanceof ArrayItem;
        }
        return false;
    }

    public static boolean isMapItem(Item item) {
        return item instanceof MapItem;
    }

    public static boolean isMapItem(int contextNode) {
        if (contextNode < 0 || TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item synth = getSyntheticItem(contextNode);
            return synth instanceof MapItem;
        }
        return false;
    }

    public static boolean isAtomicItem(Item item) {
        return item instanceof AtomicItem;
    }

    public static boolean isAtomicItem(int contextNode) {
        if (contextNode < 0 || TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item synth = getSyntheticItem(contextNode);
            return synth instanceof AtomicItem;
        }
        return false;
    }

    public static void serializeNodeSubtree(NodeStore store, int nodeId, boolean copyNamespaces, XmlSerializer serializer, boolean topLevel) {
        if (TransientNodeRegistry.isSyntheticId(nodeId)) {
            Controller ctrl = Controller.current();
            if (ctrl != null) {
                Item item = ctrl.getSyntheticItem(nodeId);
                if (item instanceof de.lyca.dagny.runtime.xdm.NodeItem ni) {
                    store = ni.nodeStore();
                    nodeId = ni.nodeId();
                } else if (item instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
                    CopyRuntime.serializeStreamedNode(sni, copyNamespaces, serializer);
                    return;
                }
            }
        }
        if (store == null || nodeId < 0) {
            Controller ctrl = Controller.current();
            if (ctrl != null && ctrl.hasStreamContext()) {
                de.lyca.dagny.runtime.streaming.StreamedNodeItem sni = ctrl.currentStreamedNode();
                if (sni != null) {
                    CopyRuntime.serializeStreamedNode(sni, copyNamespaces, serializer);
                    return;
                }
            }
            return;
        }
        byte kind = store.getNodeKind(nodeId);
        if (kind == NodeKind.DOCUMENT) {
            serializer.propagateUnparsedEntities(store.getDtdMetadata());
            for (int c = store.getFirstChild(nodeId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                byte ck = store.getNodeKind(c);
                if (ck == NodeKind.ELEMENT) {
                    serializeElementSubtreeIterative(store, c, copyNamespaces, serializer, topLevel);
                } else {
                    serializeLeafNode(store, c, ck, serializer);
                }
            }
        } else if (kind == NodeKind.ELEMENT) {
            serializeElementSubtreeIterative(store, nodeId, copyNamespaces, serializer, topLevel);
        } else {
            serializeLeafNode(store, nodeId, kind, serializer);
        }
    }

    private static void serializeElementSubtreeIterative(NodeStore store, int rootElemId, boolean copyNamespaces,
                                                         XmlSerializer serializer, boolean rootTopLevel) {
        NamePool pool = store.getNamePool();
        emitStartElementAndAttributes(store, pool, rootElemId, copyNamespaces, serializer, rootTopLevel);
        int firstChild = store.getFirstChild(rootElemId);
        if (firstChild == NodeStore.NULL_NODE) {
            int code = store.getNameCode(rootElemId);
            serializer.endElement(pool.getPrefix(code), pool.getLocalName(code));
            return;
        }
        int[] elemStack = new int[32];
        int[] nextStack = new int[32];
        int top = 0;
        elemStack[0] = rootElemId;
        nextStack[0] = firstChild;
        while (top >= 0) {
            int curr = nextStack[top];
            if (curr == NodeStore.NULL_NODE) {
                int closingElem = elemStack[top--];
                int code = store.getNameCode(closingElem);
                serializer.endElement(pool.getPrefix(code), pool.getLocalName(code));
                continue;
            }
            nextStack[top] = store.getNextSibling(curr);
            byte ck = store.getNodeKind(curr);
            if (ck == NodeKind.ELEMENT) {
                emitStartElementAndAttributes(store, pool, curr, copyNamespaces, serializer, false);
                int child = store.getFirstChild(curr);
                if (child == NodeStore.NULL_NODE) {
                    int code = store.getNameCode(curr);
                    serializer.endElement(pool.getPrefix(code), pool.getLocalName(code));
                } else {
                    top++;
                    if (top == elemStack.length) {
                        elemStack = Arrays.copyOf(elemStack, elemStack.length * 2);
                        nextStack = Arrays.copyOf(nextStack, nextStack.length * 2);
                    }
                    elemStack[top] = curr;
                    nextStack[top] = child;
                }
            } else {
                serializeLeafNode(store, curr, ck, serializer);
            }
        }
    }

    private static void emitStartElementAndAttributes(NodeStore store, NamePool pool, int nodeId,
                                                      boolean copyNamespaces, XmlSerializer serializer,
                                                      boolean topLevel) {
        boolean inheritFromParent = topLevel && serializer.isInsideElement() && serializer.isCurrentElementInheritNamespaces();
        int code = store.getNameCode(nodeId);
        String local = pool.getLocalName(code);
        String prefix = pool.getPrefix(code);
        String elemUri = pool.getUri(code);
        serializer.startElement(prefix, local, elemUri);
        if ((serializer.hasAsType() || serializer instanceof CaptureSerializer) && serializer.getElementDepth() == 1) {
            if (CopyNodeStoreHelper.findXmlBaseAttribute(store, nodeId) == null) {
                String base = store.getBaseUri(nodeId);
                if (base != null && !base.isEmpty()) {
                    serializer.setBaseUri(base);
                }
            }
        }

        if (copyNamespaces) {
            if (topLevel) {
                Map<String, String> inScope = store.getInScopeNamespaces(nodeId);
                if (inScope != null) {
                    for (var entry : inScope.entrySet()) {
                        if (!"xml".equals(entry.getKey())) {
                            serializer.namespace(entry.getKey(), entry.getValue());
                        }
                    }
                }
                if (!inheritFromParent) {
                    serializer.undeclareMissingNamespaces(inScope);
                }
            } else if (store.hasDeclaredNamespaces(nodeId)) {
                store.forEachDeclaredNamespace(nodeId, (p, u) -> {
                    if (!"xml".equals(p)) {
                        serializer.namespace(p, u);
                    }
                });
            }
        } else {
            if (elemUri != null && !elemUri.isEmpty()) {
                serializer.namespace(prefix, elemUri);
            } else if (prefix != null && !prefix.isEmpty()) {
                String nsUri = store.lookupNamespaceUri(nodeId, prefix);
                if (nsUri != null) {
                    serializer.namespace(prefix, nsUri);
                }
            } else if (serializer.hasActiveDefaultNamespace()) {
                serializer.namespace("", "");
            }
        }

        for (int a = store.getFirstAttribute(nodeId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            int aCode = store.getNameCode(a);
            String aLocal = pool.getLocalName(aCode);
            String aPrefix = pool.getPrefix(aCode);
            String aUri = pool.getUri(aCode);
            if (!copyNamespaces && aPrefix != null && !aPrefix.isEmpty() && !"xml".equals(aPrefix)) {
                if (aUri != null && !aUri.isEmpty()) {
                    serializer.namespace(aPrefix, aUri);
                }
            }
            String aName = (aPrefix != null && !aPrefix.isEmpty()) ? aPrefix + ":" + aLocal : aLocal;
            serializer.attribute(aName, store.getRawValue(a).toString());
        }
    }

    private static void serializeLeafNode(NodeStore store, int nodeId, byte kind, XmlSerializer serializer) {
        switch (kind) {
            case NodeKind.ATTRIBUTE -> {
                int aCode = store.getNameCode(nodeId);
                NamePool pool = store.getNamePool();
                String aLocal = pool.getLocalName(aCode);
                String aPrefix = pool.getPrefix(aCode);
                String aName = (aPrefix != null && !aPrefix.isEmpty()) ? aPrefix + ":" + aLocal : aLocal;
                serializer.attribute(aName, store.getRawValue(nodeId).toString());
            }
            case NodeKind.TEXT -> serializer.characters(store.getRawValue(nodeId), false);
            case NodeKind.COMMENT -> serializer.comment(store.getRawValue(nodeId));
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int code = store.getNameCode(nodeId);
                String target = store.getNamePool().getLocalName(code);
                serializer.processingInstruction(target, store.getRawValue(nodeId));
            }
            case NodeKind.NAMESPACE -> {
                int code = store.getNameCode(nodeId);
                String prefix = store.getNamePool().getLocalName(code);
                String uri = store.getRawValue(nodeId).toString();
                serializer.namespace(prefix, uri);
            }
            default -> {}
        }
    }
}
