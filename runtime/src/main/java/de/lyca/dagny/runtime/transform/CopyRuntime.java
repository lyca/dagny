package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.accumulator.AccumulatorRuntime;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runtime execution logic for shallow copy (xsl:copy) and deep copy (xsl:copy-of).
 */
public final class CopyRuntime {

    private CopyRuntime() {}

    // --- Shallow Copy Methods ---

    public static void startElementShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        if (store == null || contextNode < 0) {
            Controller ctrl = Controller.current();
            if (ctrl != null && ctrl.hasStreamContext()) {
                StreamedNodeItem sni = ctrl.currentStreamedNode();
                if (sni != null) {
                    serializer.startElement(sni.prefix(), sni.localName(), sni.uri());
                    if (sni.uri() != null && !sni.uri().isEmpty()) {
                        serializer.namespace(sni.prefix(), sni.uri());
                    }
                    return;
                }
            }
        }
        int code = store.getNameCode(contextNode);
        String local = store.getNamePool().getLocalName(code);
        String prefix = store.getNamePool().getPrefix(code);
        String uri = store.getNamePool().getUri(code);
        serializer.startElement(prefix, local, uri);
        Map<String, String> inScope = store.getInScopeNamespaces(contextNode);
        if (inScope != null) {
            for (Map.Entry<String, String> entry : inScope.entrySet()) {
                String p = entry.getKey();
                if (!"xml".equals(p)) {
                    serializer.namespace(p, entry.getValue());
                }
            }
        } else if (uri != null && !uri.isEmpty()) {
            serializer.namespace(prefix, uri);
        }
    }

    public static void endElementShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        if (store == null || contextNode < 0) {
            Controller ctrl = Controller.current();
            if (ctrl != null && ctrl.hasStreamContext()) {
                StreamedNodeItem sni = ctrl.currentStreamedNode();
                if (sni != null) {
                    serializer.endElement(sni.prefix(), sni.localName());
                    return;
                }
            }
        }
        int code = store.getNameCode(contextNode);
        String local = store.getNamePool().getLocalName(code);
        String prefix = store.getNamePool().getPrefix(code);
        serializer.endElement(prefix, local);
    }

    public static void attributeShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        if (store == null || contextNode < 0) {
            Controller ctrl = Controller.current();
            if (ctrl != null && ctrl.hasStreamContext()) {
                StreamedNodeItem sni = ctrl.currentStreamedNode();
                if (sni != null) {
                    serializer.attribute(sni.qName(), sni.stringValue());
                    return;
                }
            }
        }
        int code = store.getNameCode(contextNode);
        String local = store.getNamePool().getLocalName(code);
        String prefix = store.getNamePool().getPrefix(code);
        String uri = store.getNamePool().getUri(code);
        if (uri != null && !uri.isEmpty() && prefix != null && !prefix.isEmpty() && !"xml".equals(prefix)) {
            String existingUri = serializer.getInScopeUri(prefix);
            if (existingUri != null && !existingUri.equals(uri)) {
                prefix = serializer.generateInventedPrefix(prefix);
            }
            serializer.namespace(prefix, uri);
        }
        String fullName = (prefix != null && !prefix.isEmpty()) ? prefix + ":" + local : local;
        serializer.attribute(fullName, store.getRawValue(contextNode).toString());
    }

    public static void namespaceShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        if (store == null || contextNode < 0) {
            Controller ctrl = Controller.current();
            if (ctrl != null && ctrl.hasStreamContext()) {
                StreamedNodeItem sni = ctrl.currentStreamedNode();
                if (sni != null) {
                    serializer.namespace(sni.prefix(), sni.stringValue());
                    return;
                }
            }
        }
        int code = store.getNameCode(contextNode);
        String prefix = store.getNamePool().getLocalName(code);
        String uri = store.getRawValue(contextNode).toString();
        serializer.namespace(prefix, uri);
    }

    public static void commentShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        if (store == null || contextNode < 0) {
            Controller ctrl = Controller.current();
            if (ctrl != null && ctrl.hasStreamContext()) {
                StreamedNodeItem sni = ctrl.currentStreamedNode();
                if (sni != null) {
                    serializer.comment(sni.stringValue());
                    return;
                }
            }
        }
        serializer.comment(store.getRawValue(contextNode));
    }

    public static void piShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        if (store == null || contextNode < 0) {
            Controller ctrl = Controller.current();
            if (ctrl != null && ctrl.hasStreamContext()) {
                StreamedNodeItem sni = ctrl.currentStreamedNode();
                if (sni != null) {
                    serializer.processingInstruction(sni.localName(), sni.stringValue());
                    return;
                }
            }
        }
        int code = store.getNameCode(contextNode);
        String target = store.getNamePool().getLocalName(code);
        serializer.processingInstruction(target, store.getRawValue(contextNode).toString());
    }

    // --- Deep Copy (xsl:copy / xsl:copy-of) Methods ---

    public record CopyContext(NodeStore store, int contextNode) {}

    public static CopyContext copyStartSelect(NodeStore store, int contextNode, Object selectAst, boolean copyNamespaces, XmlSerializer serializer) {
        return copyStartSelect(Controller.current(), store, contextNode, selectAst, copyNamespaces, serializer);
    }

    public static CopyContext copyStartSelect(Controller ctrl, NodeStore store, int contextNode, Object selectAst, boolean copyNamespaces, XmlSerializer serializer) {
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        if (selectAst != null) {
            Sequence seq = ctrl != null ? ctrl.evalSequence(store, contextNode, selectAst) : Sequence.empty();
            if (seq == null || seq.isEmpty()) {
                return null;
            }
            SequenceIterator it = seq.iterate();
            Item first = it.next();
            if (it.hasNext()) {
                throw new XsltTypeError("XTTE3180", "xsl:copy select expression evaluated to a sequence of more than one item");
            }
            if (first instanceof AtomicItem ai) {
                serializer.atomicValue(ai.stringValue());
                return null;
            } else if (first instanceof StreamedNodeItem sni) {
                boolean hasChildren = copyStartStreamed(ctrl, sni, copyNamespaces, serializer);
                if (!hasChildren) return null;
                if (ctrl != null) {
                    ctrl.enterFocusEstablished();
                    ctrl.pushIteration(1, 1);
                }
                return new CopyContext(null, -1);
            } else if (first instanceof NodeItem ni) {
                boolean hasChildren = copyStartNode(ctrl, ni.nodeStore(), ni.nodeId(), copyNamespaces, serializer);
                if (!hasChildren) return null;
                if (ctrl != null) {
                    ctrl.enterFocusEstablished();
                    ctrl.pushIteration(1, 1);
                }
                return new CopyContext(ni.nodeStore(), ni.nodeId());
            } else {
                serializer.atomicValue(first.stringValue());
                return null;
            }
        }
        boolean hasChildren = copyStart(ctrl, store, contextNode, null, copyNamespaces, serializer);
        if (!hasChildren) return null;
        return new CopyContext(store, contextNode);
    }

    public static boolean copyStart(NodeStore store, int contextNode, XmlSerializer serializer) {
        return copyStart(Controller.current(), store, contextNode, null, true, serializer);
    }

    public static boolean copyStart(NodeStore store, int contextNode, boolean copyNamespaces, XmlSerializer serializer) {
        return copyStart(Controller.current(), store, contextNode, null, copyNamespaces, serializer);
    }

    public static boolean copyStart(NodeStore store, int contextNode, Object selectAst, boolean copyNamespaces, XmlSerializer serializer) {
        return copyStart(Controller.current(), store, contextNode, selectAst, copyNamespaces, serializer);
    }

    public static boolean copyStart(Controller ctrl, NodeStore store, int contextNode, boolean copyNamespaces, XmlSerializer serializer) {
        return copyStart(ctrl, store, contextNode, null, copyNamespaces, serializer);
    }

    public static boolean copyStart(Controller ctrl, NodeStore store, int contextNode, Object selectAst, boolean copyNamespaces, XmlSerializer serializer) {
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        if (selectAst != null) {
            Sequence seq = ctrl != null ? ctrl.evalSequence(store, contextNode, selectAst) : Sequence.empty();
            if (seq == null || seq.isEmpty()) {
                return false;
            }
            SequenceIterator it = seq.iterate();
            Item first = it.next();
            if (it.hasNext()) {
                throw new XsltTypeError("XTTE3180", "xsl:copy select expression evaluated to a sequence of more than one item");
            }
            if (first instanceof AtomicItem ai) {
                serializer.atomicValue(ai.stringValue());
                return false;
            } else if (first instanceof StreamedNodeItem sni) {
                return copyStartStreamed(ctrl, sni, copyNamespaces, serializer);
            } else if (first instanceof NodeItem ni) {
                return copyStartNode(ctrl, ni.nodeStore(), ni.nodeId(), copyNamespaces, serializer);
            } else {
                serializer.atomicValue(first.stringValue());
                return false;
            }
        }

        if (contextNode >= 1_000_000_000 && ctrl != null) {
            Item item = ctrl.getSyntheticItem(contextNode);
            if (item instanceof StreamedNodeItem sni) {
                return copyStartStreamed(ctrl, sni, copyNamespaces, serializer);
            } else if (item instanceof NodeItem ni) {
                store = ni.nodeStore();
                contextNode = ni.nodeId();
            } else if (item instanceof AtomicItem ai) {
                serializer.atomicValue(ai.stringValue());
                return false;
            }
        }
        if (store == null || contextNode < 0) {
            if (ctrl != null && ctrl.currentIterationItem() != null) {
                if (ctrl.currentIterationItem() instanceof AtomicItem ai) {
                    serializer.atomicValue(ai.stringValue());
                    return false;
                }
                if (!(ctrl.currentIterationItem() instanceof NodeItem)) {
                    throw new XsltTypeError("XTTE0950", "Cannot copy an atomic value with xsl:copy: " + ctrl.currentIterationItem());
                }
            }
            if (ctrl != null && ctrl.hasStreamContext()) {
                StreamedNodeItem sni = ctrl.currentStreamedNode();
                if (sni != null) {
                    return copyStartStreamed(ctrl, sni, copyNamespaces, serializer);
                }
            }
            throw new XsltTypeError("XTTE0945", "Context item is absent in xsl:copy");
        }
        return copyStartNode(ctrl, store, contextNode, copyNamespaces, serializer);
    }

    private static boolean copyStartNode(Controller ctrl, NodeStore store, int contextNode, boolean copyNamespaces, XmlSerializer serializer) {
        byte kind = store.getNodeKind(contextNode);
        if (kind == NodeKind.ELEMENT) {
            if (ctrl != null) {
                ctrl.pushStreamCopyElement(true);
            }
            int code = store.getNameCode(contextNode);
            String local = store.getNamePool().getLocalName(code);
            String prefix = store.getNamePool().getPrefix(code);
            String elemUri = store.getNamePool().getUri(code);
            serializer.startElement(prefix, local, elemUri);

            if (serializer.hasAsType() && serializer.getElementDepth() == 1) {
                String base = store.getBaseUri(contextNode);
                if (base != null && !base.isEmpty()) {
                    serializer.setBaseUri(base);
                }
            }

            Map<String, String> inScope = store.getInScopeNamespaces(contextNode);
            if (copyNamespaces) {
                if (inScope != null) {
                    for (Map.Entry<String, String> entry : inScope.entrySet()) {
                        String p = entry.getKey();
                        if (!"xml".equals(p)) {
                            serializer.namespace(p, entry.getValue());
                        }
                    }
                }
            } else {
                if (inScope != null && inScope.containsKey(prefix)) {
                    serializer.namespace(prefix, inScope.get(prefix));
                } else if (elemUri != null && !elemUri.isEmpty()) {
                    serializer.namespace(prefix, elemUri);
                }
            }
            return true;
        } else if (kind == NodeKind.DOCUMENT) {
            if (ctrl != null) {
                ctrl.pushStreamCopyElement(false);
            }
            serializer.startDocument();
            return true;
        } else if (kind == NodeKind.TEXT) {
            serializer.characters(store.getRawValue(contextNode), false);
            return false;
        } else if (kind == NodeKind.ATTRIBUTE) {
            int aCode = store.getNameCode(contextNode);
            String aPrefix = store.getNamePool().getPrefix(aCode);
            String aLocal = store.getNamePool().getLocalName(aCode);
            String aUri = store.getNamePool().getUri(aCode);
            if (aUri != null && !aUri.isEmpty() && aPrefix != null && !aPrefix.isEmpty() && !"xml".equals(aPrefix)) {
                String existingUri = serializer.getInScopeUri(aPrefix);
                if (existingUri != null && !existingUri.equals(aUri)) {
                    aPrefix = serializer.generateInventedPrefix(aPrefix);
                }
                serializer.namespace(aPrefix, aUri);
            }
            String aName = (aPrefix != null && !aPrefix.isEmpty()) ? aPrefix + ":" + aLocal : aLocal;
            serializer.attribute(aName, store.getRawValue(contextNode).toString());
            return false;
        } else if (kind == NodeKind.PROCESSING_INSTRUCTION) {
            int code = store.getNameCode(contextNode);
            String target = store.getNamePool().getLocalName(code);
            String data = store.getRawValue(contextNode).toString();
            serializer.processingInstruction(target, data);
            return false;
        } else if (kind == NodeKind.COMMENT) {
            serializer.comment(store.getRawValue(contextNode));
            return false;
        } else if (kind == NodeKind.NAMESPACE) {
            int code = store.getNameCode(contextNode);
            String prefix = store.getNamePool().getLocalName(code);
            String uri = store.getRawValue(contextNode).toString();
            serializer.namespace(prefix, uri);
            return false;
        }
        return false;
    }

    public static void copyEnd(NodeStore store, int contextNode, XmlSerializer serializer) {
        copyEnd(Controller.current(), store, contextNode, serializer);
    }

    public static void copyEnd(Controller ctrl, NodeStore store, int contextNode, XmlSerializer serializer) {
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        if (ctrl != null) {
            Boolean isElem = ctrl.popStreamCopyKind();
            if (isElem != null) {
                if (isElem) {
                    serializer.endElement();
                } else {
                    serializer.endDocument();
                }
                return;
            }
        }
        if (store != null && contextNode >= 0) {
            byte k = store.getNodeKind(contextNode);
            if (k == NodeKind.ELEMENT) {
                serializer.endElement();
            } else if (k == NodeKind.DOCUMENT) {
                serializer.endDocument();
            }
        }
    }

    public static void copyOf(NodeStore store, int contextNode, Object ast, XmlSerializer serializer) {
        copyOf(Controller.current(), store, contextNode, ast, true, serializer);
    }

    public static void copyOf(NodeStore store, int contextNode, Object ast, boolean copyNamespaces, boolean copyAccumulators, XmlSerializer serializer) {
        copyOf(Controller.current(), store, contextNode, ast, copyNamespaces, copyAccumulators, serializer);
    }

    public static void copyOf(NodeStore store, int contextNode, Object ast, boolean copyNamespaces, XmlSerializer serializer) {
        copyOf(Controller.current(), store, contextNode, ast, copyNamespaces, false, serializer);
    }

    public static void copyOf(Controller ctrl, NodeStore store, int contextNode, Object ast, boolean copyNamespaces, XmlSerializer serializer) {
        copyOf(ctrl, store, contextNode, ast, copyNamespaces, false, serializer);
    }

    public static void copyOf(Controller ctrl, NodeStore store, int contextNode, Object ast, boolean copyNamespaces, boolean copyAccumulators, XmlSerializer serializer) {
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        Sequence s = ctrl != null ? ctrl.evalSequence(store, contextNode, ast) : Sequence.empty();
        if (s == null || s.isEmpty()) return;
        if (ctrl != null) {
            ctrl.recordTemplateItems(s);
            if (ctrl.isTemplateReturningSequence() && !(serializer instanceof CaptureSerializer || serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer)) {
                return;
            }
        }
        if (serializer.hasAsType()) {
            if (!serializer.isInsideElement()) {
                List<Item> copiedItems = new ArrayList<>();
                SequenceIterator it = s.iterate();
                while (it.hasNext()) {
                    Item item = it.next();
                    if (item instanceof NodeItem ni) {
                        byte kind = ni.nodeStore().getNodeKind(ni.nodeId());
                        if (kind == NodeKind.ELEMENT) {
                            Map<Integer, Integer> nodeMap = new HashMap<>();
                            NodeStore newStore = createRootlessElementStore(ctrl, ni.nodeStore(), ni.nodeId(), nodeMap);
                            if (ctrl != null && copyAccumulators) {
                                Set<String> srcAccs = ctrl.getApplicableAccumulators(ni.nodeStore());
                                if (srcAccs != null) {
                                    ctrl.setApplicableAccumulators(newStore, srcAccs);
                                }
                                AccumulatorRuntime.preEvaluateApplicableAccumulators(ctrl, ni.nodeStore(), ni.nodeId());
                                AccumulatorRuntime.copyAccumulatorValues(ctrl, ni.nodeStore(), newStore, nodeMap);
                            }
                            copiedItems.add(NodeItem.of(newStore, 0));
                        } else if (kind == NodeKind.DOCUMENT) {
                            Map<Integer, Integer> nodeMap = new HashMap<>();
                            NodeStore newStore = createDocumentCopyStore(ctrl, ni.nodeStore(), ni.nodeId(), nodeMap);
                            if (ctrl != null && copyAccumulators) {
                                Set<String> srcAccs = ctrl.getApplicableAccumulators(ni.nodeStore());
                                if (srcAccs != null) {
                                    ctrl.setApplicableAccumulators(newStore, srcAccs);
                                }
                                AccumulatorRuntime.preEvaluateApplicableAccumulators(ctrl, ni.nodeStore(), ni.nodeId());
                                AccumulatorRuntime.copyAccumulatorValues(ctrl, ni.nodeStore(), newStore, nodeMap);
                            }
                            copiedItems.add(NodeItem.of(newStore, 0));
                        } else {
                            copiedItems.add(item);
                        }
                    } else if (item instanceof StreamedNodeItem sni) {
                        copiedItems.add(de.lyca.dagny.runtime.fn.NodePathFunctions.copyStreamedNode(sni));
                    } else {
                        copiedItems.add(item);
                    }
                }
                serializer.recordSequence(Sequence.of(copiedItems.toArray(Item[]::new)));
                return;
            }
            if (s.head() instanceof NodeItem ni) {
                byte k = ni.nodeStore().getNodeKind(ni.nodeId());
                if (k == NodeKind.ATTRIBUTE) {
                    serializer.recordSequence(s);
                    return;
                }
            } else if (s.head() instanceof StreamedNodeItem sni) {
                if (sni.nodeKind() == NodeKind.ATTRIBUTE) {
                    serializer.recordSequence(s);
                    return;
                }
            }
        }
        SequenceIterator it = s.iterate();
        while (it.hasNext()) {
            emitCopyOfItem(it.next(), copyNamespaces, serializer);
        }
    }

    public static void emitCopyOfItem(Item item, boolean copyNamespaces, XmlSerializer serializer) {
        if (item instanceof NodeItem ni) {
            serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), copyNamespaces, serializer);
            serializer.resetAtomicState();
        } else if (item instanceof StreamedNodeItem sni) {
            serializeStreamedNode(sni, copyNamespaces, serializer);
            serializer.resetAtomicState();
        } else if (item instanceof ArrayItem arr) {
            if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                    "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
                serializer.characters(serializeJson(arr, serializer.getProperties().allowDuplicateNames()), false);
            } else {
                Sequence flat = arr.flatten();
                SequenceIterator fit = flat.iterate();
                while (fit.hasNext()) {
                    emitCopyOfItem(fit.next(), copyNamespaces, serializer);
                }
            }
        } else if (item instanceof MapItem mapItem) {
            if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                    "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
                serializer.characters(serializeJson(mapItem, serializer.getProperties().allowDuplicateNames()), false);
            } else if (serializer.hasAsType()) {
                serializer.recordItem(mapItem);
            } else if (serializer instanceof CaptureSerializer || serializer.isInsideElement()) {
                throw new XsltDynamicError("XTDE0450", "Cannot copy a function or map item to serializer");
            } else {
                throw new XsltDynamicError("SENR0001", "Cannot serialize map item with output method " + serializer.getProperties().method());
            }
        } else if (item instanceof FunctionItem fi) {
            if (serializer.hasAsType()) {
                serializer.recordItem(fi);
            } else if (serializer instanceof CaptureSerializer || serializer.isInsideElement()) {
                throw new XsltDynamicError("XTDE0450", "Cannot copy a function or map item to serializer");
            } else {
                throw new XsltDynamicError("SENR0001", "Cannot serialize function item with output method " + serializer.getProperties().method());
            }
        } else if (item instanceof de.lyca.dagny.runtime.xdm.DoeStringValue doe) {
            serializer.characters(doe.stringValue(), true);
        } else {
            serializer.atomicValue(item.stringValue());
        }
    }

    public static void sequence(NodeStore store, int contextNode, Object ast, XmlSerializer serializer) {
        sequence(Controller.current(), store, contextNode, ast, serializer);
    }

    public static void sequence(Controller ctrl, NodeStore store, int contextNode, Object ast, XmlSerializer serializer) {
        if (ast == null) return;
        if (ctrl == null) {
            ctrl = Controller.current();
        }
        Sequence s = ctrl != null ? ctrl.evalSequence(store, contextNode, ast) : Sequence.empty();
        if (s == null || s.isEmpty()) return;
        if (ctrl != null) {
            ctrl.recordTemplateItems(s);
            if (ctrl.isTemplateReturningSequence() && !(serializer instanceof CaptureSerializer || serializer instanceof de.lyca.dagny.runtime.serializer.RecordingXmlSerializer)) {
                return;
            }
        }
        if (serializer.hasAsType()) {
            serializer.recordSequence(s);
            return;
        }
        SequenceIterator it = s.iterate();
        while (it.hasNext()) {
            emitSequenceItem(it.next(), serializer);
        }
    }

    public static void emitSequence(Sequence s, XmlSerializer serializer) {
        if (s == null || s.isEmpty()) return;
        SequenceIterator it = s.iterate();
        while (it.hasNext()) {
            emitSequenceItem(it.next(), serializer);
        }
    }

    public static void emitSequenceItem(Item item, XmlSerializer serializer) {
        if (item instanceof NodeItem ni) {
            serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), serializer);
            serializer.resetAtomicState();
        } else if (item instanceof StreamedNodeItem sni) {
            serializeStreamedNode(sni, true, serializer);
            serializer.resetAtomicState();
        } else if (item instanceof ArrayItem arr) {
            if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                    "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
                serializer.characters(serializeJson(arr, serializer.getProperties().allowDuplicateNames()), false);
            } else {
                Sequence flat = arr.flatten();
                SequenceIterator it = flat.iterate();
                while (it.hasNext()) {
                    emitSequenceItem(it.next(), serializer);
                }
            }
        } else if (item instanceof MapItem mapItem) {
            if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                    "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
                serializer.characters(serializeJson(mapItem, serializer.getProperties().allowDuplicateNames()), false);
            } else if (serializer.hasAsType()) {
                serializer.recordItem(mapItem);
            } else if (serializer instanceof CaptureSerializer || serializer.isInsideElement()) {
                throw new XsltDynamicError("XTDE0450", "Cannot copy a function or map item to serializer");
            } else {
                throw new XsltDynamicError("SENR0001", "Cannot serialize map item with output method " + serializer.getProperties().method());
            }
        } else if (item instanceof FunctionItem fi) {
            if (serializer.hasAsType()) {
                serializer.recordItem(fi);
            } else if (serializer instanceof CaptureSerializer || serializer.isInsideElement()) {
                throw new XsltDynamicError("XTDE0450", "Cannot copy a function or map item to serializer");
            } else {
                throw new XsltDynamicError("SENR0001", "Cannot serialize function item with output method " + serializer.getProperties().method());
            }
        } else {
            serializer.atomicValue(item.stringValue());
        }
    }

    public static void serializeNodeSubtree(NodeStore store, int nodeId, XmlSerializer serializer) {
        serializeNodeSubtree(store, nodeId, true, serializer);
    }

    public static void serializeNodeSubtree(NodeStore store, int nodeId, boolean copyNamespaces, XmlSerializer serializer) {
        if (nodeId >= 1_000_000_000) {
            Controller ctrl = Controller.current();
            if (ctrl != null) {
                Item item = ctrl.getSyntheticItem(nodeId);
                if (item instanceof NodeItem ni) {
                    store = ni.nodeStore();
                    nodeId = ni.nodeId();
                } else if (item instanceof StreamedNodeItem sni) {
                    serializeStreamedNode(sni, copyNamespaces, serializer);
                    return;
                }
            }
        }
        if (store == null || nodeId < 0) {
            Controller ctrl = Controller.current();
            if (ctrl != null && ctrl.hasStreamContext()) {
                StreamedNodeItem sni = ctrl.currentStreamedNode();
                if (sni != null) {
                    serializeStreamedNode(sni, copyNamespaces, serializer);
                    return;
                }
            }
            return;
        }
        byte kind = store.getNodeKind(nodeId);
        switch (kind) {
            case NodeKind.DOCUMENT -> {
                for (int c = store.getFirstChild(nodeId); c != -1; c = store.getNextSibling(c)) {
                    serializeNodeSubtree(store, c, copyNamespaces, serializer);
                }
            }
            case NodeKind.ELEMENT -> {
                int code = store.getNameCode(nodeId);
                String local = store.getNamePool().getLocalName(code);
                String prefix = store.getNamePool().getPrefix(code);
                String elemUri = store.getNamePool().getUri(code);
                serializer.startElement(prefix, local, elemUri);

                Map<String, String> inScope = store.getInScopeNamespaces(nodeId);
                if (copyNamespaces) {
                    if (inScope != null) {
                        for (Map.Entry<String, String> entry : inScope.entrySet()) {
                            String p = entry.getKey();
                            if (!"xml".equals(p)) {
                                serializer.namespace(p, entry.getValue());
                            }
                        }
                    }
                } else {
                    String uri = store.getNamePool().getUri(code);
                    if (uri != null && !uri.isEmpty()) {
                        serializer.namespace(prefix, uri);
                    } else if (prefix != null && inScope.containsKey(prefix)) {
                        serializer.namespace(prefix, inScope.get(prefix));
                    } else if ((prefix == null || prefix.isEmpty()) && (uri == null || uri.isEmpty())) {
                        if (serializer.hasActiveDefaultNamespace()) {
                            serializer.namespace("", "");
                        }
                    }
                }

                for (int a = store.getFirstAttribute(nodeId); a != -1; a = store.getNextAttribute(a)) {
                    int aCode = store.getNameCode(a);
                    String aLocal = store.getNamePool().getLocalName(aCode);
                    String aPrefix = store.getNamePool().getPrefix(aCode);
                    String aUri = store.getNamePool().getUri(aCode);
                    if (!copyNamespaces && aPrefix != null && !aPrefix.isEmpty() && !"xml".equals(aPrefix)) {
                        if (aUri != null && !aUri.isEmpty()) {
                            serializer.namespace(aPrefix, aUri);
                        }
                    }
                    String aName = (aPrefix != null && !aPrefix.isEmpty()) ? aPrefix + ":" + aLocal : aLocal;
                    serializer.attribute(aName, store.getRawValue(a).toString());
                }

                for (int c = store.getFirstChild(nodeId); c != -1; c = store.getNextSibling(c)) {
                    serializeNodeSubtree(store, c, copyNamespaces, serializer);
                }

                serializer.endElement(prefix, local);
            }
            case NodeKind.ATTRIBUTE -> {
                int aCode = store.getNameCode(nodeId);
                String aLocal = store.getNamePool().getLocalName(aCode);
                String aPrefix = store.getNamePool().getPrefix(aCode);
                String aName = (aPrefix != null && !aPrefix.isEmpty()) ? aPrefix + ":" + aLocal : aLocal;
                serializer.attribute(aName, store.getRawValue(nodeId).toString());
            }
            case NodeKind.TEXT -> {
                serializer.characters(store.getRawValue(nodeId), false);
            }
            case NodeKind.COMMENT -> {
                serializer.comment(store.getRawValue(nodeId));
            }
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

    public static NodeStore createRootlessElementStore(NodeStore src, int elemNodeId) {
        return createRootlessElementStore(Controller.current(), src, elemNodeId);
    }

    public static NodeStore createRootlessElementStore(Controller ctrl, NodeStore src, int elemNodeId) {
        return createRootlessElementStore(ctrl, src, elemNodeId, null);
    }

    public static NodeStore createRootlessElementStore(Controller ctrl, NodeStore src, int elemNodeId, Map<Integer, Integer> nodeMap) {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(src.getNamePool());
        String baseUri = (ctrl != null && ctrl.currentBaseUri() != null) ? ctrl.currentBaseUri() : src.getBaseUri(elemNodeId);
        if (baseUri != null) {
            builder.setBaseUri(baseUri);
        }
        int code = src.getNameCode(elemNodeId);
        int rootElem = builder.startRootElement(code);
        if (nodeMap != null) {
            nodeMap.put(elemNodeId, rootElem);
        }
        Map<String, String> ns = src.getInScopeNamespaces(elemNodeId);
        if (ns != null && !ns.isEmpty()) {
            for (Map.Entry<String, String> entry : ns.entrySet()) {
                builder.addNamespaceDeclaration(rootElem, entry.getKey(), entry.getValue());
            }
        }
        for (int a = src.getFirstAttribute(elemNodeId); a != -1; a = src.getNextAttribute(a)) {
            int aId = builder.addAttribute(src.getNameCode(a), src.getRawValue(a));
            if (nodeMap != null) {
                nodeMap.put(a, aId);
            }
        }
        for (int c = src.getFirstChild(elemNodeId); c != -1; c = src.getNextSibling(c)) {
            copyNodeToBuilder(src, c, builder, nodeMap);
        }
        builder.endElement();
        return builder.build();
    }

    public static NodeStore createDocumentCopyStore(NodeStore src, int docNodeId) {
        return createDocumentCopyStore(Controller.current(), src, docNodeId);
    }

    public static NodeStore createDocumentCopyStore(Controller ctrl, NodeStore src, int docNodeId) {
        return createDocumentCopyStore(ctrl, src, docNodeId, null);
    }

    public static NodeStore createDocumentCopyStore(Controller ctrl, NodeStore src, int docNodeId, Map<Integer, Integer> nodeMap) {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(src.getNamePool());
        String baseUri = (ctrl != null && ctrl.currentBaseUri() != null) ? ctrl.currentBaseUri() : src.getBaseUri(docNodeId);
        if (baseUri != null) {
            builder.setBaseUri(baseUri);
        }
        builder.startDocument();
        if (nodeMap != null) {
            nodeMap.put(docNodeId, 0);
        }
        for (int c = src.getFirstChild(docNodeId); c != -1; c = src.getNextSibling(c)) {
            copyNodeToBuilder(src, c, builder, nodeMap);
        }
        builder.endDocument();
        return builder.build();
    }

    public static void copyNodeToBuilder(NodeStore src, int nodeId, FlatNodeStoreBuilder dst) {
        copyNodeToBuilder(src, nodeId, dst, null);
    }

    public static void copyNodeToBuilder(NodeStore src, int nodeId, FlatNodeStoreBuilder dst, Map<Integer, Integer> nodeMap) {
        byte kind = src.getNodeKind(nodeId);
        switch (kind) {
            case NodeKind.DOCUMENT -> {
                if (nodeMap != null) {
                    nodeMap.put(nodeId, 0);
                }
                for (int c = src.getFirstChild(nodeId); c != -1; c = src.getNextSibling(c)) {
                    copyNodeToBuilder(src, c, dst, nodeMap);
                }
            }
            case NodeKind.ELEMENT -> {
                int code = allocateCodeInDst(src, src.getNameCode(nodeId), dst);
                int elemId = dst.startElement(code);
                if (nodeMap != null) {
                    nodeMap.put(nodeId, elemId);
                }
                Map<String, String> ns = src.getInScopeNamespaces(nodeId);
                if (ns != null && !ns.isEmpty()) {
                    for (Map.Entry<String, String> entry : ns.entrySet()) {
                        dst.addNamespaceDeclaration(elemId, entry.getKey(), entry.getValue());
                    }
                }
                for (int a = src.getFirstAttribute(nodeId); a != -1; a = src.getNextAttribute(a)) {
                    int aCode = allocateCodeInDst(src, src.getNameCode(a), dst);
                    int aId = dst.addAttribute(aCode, src.getRawValue(a));
                    if (nodeMap != null) {
                        nodeMap.put(a, aId);
                    }
                }
                for (int c = src.getFirstChild(nodeId); c != -1; c = src.getNextSibling(c)) {
                    copyNodeToBuilder(src, c, dst, nodeMap);
                }
                dst.endElement();
            }
            case NodeKind.TEXT -> {
                int tId = dst.addText(src.getRawValue(nodeId));
                if (nodeMap != null) {
                    nodeMap.put(nodeId, tId);
                }
            }
            case NodeKind.COMMENT -> {
                int cId = dst.addComment(src.getRawValue(nodeId));
                if (nodeMap != null) {
                    nodeMap.put(nodeId, cId);
                }
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int piCode = allocateCodeInDst(src, src.getNameCode(nodeId), dst);
                int piId = dst.addProcessingInstruction(piCode, src.getRawValue(nodeId));
                if (nodeMap != null) {
                    nodeMap.put(nodeId, piId);
                }
            }
            case NodeKind.ATTRIBUTE -> {
                int aCode = allocateCodeInDst(src, src.getNameCode(nodeId), dst);
                int aId = dst.addAttribute(aCode, src.getRawValue(nodeId));
                if (nodeMap != null) {
                    nodeMap.put(nodeId, aId);
                }
            }
            case NodeKind.NAMESPACE -> dst.addNamespaceDeclaration(-1, src.getPrefix(nodeId), src.getUri(nodeId));
        }
    }

    private static int allocateCodeInDst(NodeStore src, int nameCode, FlatNodeStoreBuilder dst) {
        if (dst.getNamePool() == src.getNamePool() || nameCode < 0) {
            return nameCode;
        }
        String local = src.getNamePool().getLocalName(nameCode);
        String prefix = src.getNamePool().getPrefix(nameCode);
        String uri = src.getNamePool().getUri(nameCode);
        return dst.getNamePool().allocate(prefix != null ? prefix : "", uri != null ? uri : "", local != null ? local : "");
    }

    public static String serializeJson(Item item) {
        return serializeJson(item, false);
    }

    public static String serializeJson(Item item, boolean allowDuplicateNames) {
        if (item instanceof MapItem map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            Set<String> seenKeys = new HashSet<>();
            for (var entry : map.asMap().entrySet()) {
                String keyStr = entry.getKey().stringValue();
                if (!allowDuplicateNames && !seenKeys.add(keyStr)) {
                    throw new XsltDynamicError("SERE0022", "Duplicate key in JSON map serialization: " + keyStr);
                }
                if (!first) sb.append(",");
                first = false;
                sb.append('"').append(escapeJson(keyStr)).append('"').append(":");
                Sequence val = entry.getValue();
                if (val == null || val.isEmpty()) {
                    sb.append("null");
                } else if (val.size() == 1) {
                    sb.append(serializeJsonItem(val.head(), allowDuplicateNames));
                } else {
                    sb.append("[");
                    SequenceIterator itSeq = val.iterate();
                    boolean firstItem = true;
                    while (itSeq.hasNext()) {
                        if (!firstItem) sb.append(",");
                        firstItem = false;
                        sb.append(serializeJsonItem(itSeq.next(), allowDuplicateNames));
                    }
                    sb.append("]");
                }
            }
            sb.append("}");
            return sb.toString();
        } else if (item instanceof ArrayItem arr) {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 1; i <= arr.arrayLength(); i++) {
                if (i > 1) sb.append(",");
                Sequence val = arr.get(i);
                if (val == null || val.isEmpty()) {
                    sb.append("null");
                } else if (val.size() == 1) {
                    sb.append(serializeJsonItem(val.head(), allowDuplicateNames));
                } else {
                    sb.append("[");
                    SequenceIterator itSeq = val.iterate();
                    boolean firstItem = true;
                    while (itSeq.hasNext()) {
                        if (!firstItem) sb.append(",");
                        firstItem = false;
                        sb.append(serializeJsonItem(itSeq.next(), allowDuplicateNames));
                    }
                    sb.append("]");
                }
            }
            sb.append("]");
            return sb.toString();
        } else {
            return serializeJsonItem(item, allowDuplicateNames);
        }
    }

    private static String serializeJsonItem(Item it, boolean allowDuplicateNames) {
        if (it == null) return "null";
        if (it instanceof MapItem m) return serializeJson(m, allowDuplicateNames);
        if (it instanceof ArrayItem a) return serializeJson(a, allowDuplicateNames);
        if (it instanceof BooleanValue bv) return bv.asBoolean() ? "true" : "false";
        if (it instanceof IntegerItem iv) return iv.stringValue();
        if (it instanceof DoubleValue dv) return dv.stringValue();
        if (it instanceof DecimalValue dec) return dec.stringValue();
        if (it instanceof FloatValue fv) return fv.stringValue();
        return '"' + escapeJson(it.stringValue()) + '"';
    }

    public static void serializeStreamedNode(StreamedNodeItem sni, boolean copyNamespaces, XmlSerializer serializer) {
        byte kind = sni.nodeKind();
        switch (kind) {
            case NodeKind.ELEMENT -> {
                if (sni.streamContext() != null && sni.streamContext().cursor() != null) {
                    try {
                        sni.streamContext().cursor().streamSubtreeToSerializer(serializer, copyNamespaces);
                    } catch (javax.xml.stream.XMLStreamException e) {
                        throw new XsltDynamicError("XTDE0450", "Failed to stream element subtree", e);
                    }
                } else {
                    serializer.atomicValue(sni.stringValue());
                }
            }
            case NodeKind.ATTRIBUTE -> {
                serializer.attribute(sni.qName(), sni.stringValue());
            }
            case NodeKind.TEXT -> {
                serializer.characters(sni.stringValue(), false);
            }
            case NodeKind.COMMENT -> {
                serializer.comment(sni.stringValue());
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                serializer.processingInstruction(sni.localName(), sni.stringValue());
            }
            case NodeKind.DOCUMENT -> {
                if (sni.streamContext() != null && sni.streamContext().cursor() != null) {
                    try {
                        sni.streamContext().cursor().streamDocumentToSerializer(serializer, copyNamespaces);
                    } catch (javax.xml.stream.XMLStreamException e) {
                        throw new XsltDynamicError("XTDE0450", "Failed to stream document", e);
                    }
                }
            }
            default -> serializer.atomicValue(sni.stringValue());
        }
    }

    private static boolean copyStartStreamed(Controller ctrl, StreamedNodeItem sni, boolean copyNamespaces, XmlSerializer serializer) {
        byte kind = sni.nodeKind();
        if (kind == NodeKind.ELEMENT) {
            if (ctrl != null) {
                ctrl.pushStreamCopyElement(true);
            }
            serializer.startElement(sni.prefix(), sni.localName(), sni.uri());
            if (copyNamespaces && sni.streamContext() != null && sni.streamContext().cursor() != null) {
                Map<String, String> inScope = sni.streamContext().cursor().getInScopeNamespaces();
                for (Map.Entry<String, String> entry : inScope.entrySet()) {
                    String p = entry.getKey();
                    if (!"xml".equals(p)) {
                        serializer.namespace(p, entry.getValue());
                    }
                }
            } else if (!sni.prefix().isEmpty()) {
                serializer.namespace(sni.prefix(), sni.uri());
            } else if (!sni.uri().isEmpty()) {
                serializer.namespace("", sni.uri());
            }
            return true;
        } else if (kind == NodeKind.ATTRIBUTE) {
            serializer.attribute(sni.qName(), sni.stringValue());
            return false;
        } else if (kind == NodeKind.TEXT) {
            serializer.characters(sni.stringValue(), false);
            return false;
        } else if (kind == NodeKind.COMMENT) {
            serializer.comment(sni.stringValue());
            return false;
        } else if (kind == NodeKind.PROCESSING_INSTRUCTION) {
            serializer.processingInstruction(sni.localName(), sni.stringValue());
            return false;
        } else if (kind == NodeKind.DOCUMENT) {
            if (ctrl != null) {
                ctrl.pushStreamCopyElement(false);
            }
            return true;
        }
        return false;
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') sb.append("\\\"");
            else if (c == '\\') sb.append("\\\\");
            else if (c == '\b') sb.append("\\b");
            else if (c == '\f') sb.append("\\f");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else if (c == '\t') sb.append("\\t");
            else if (c < 0x20) {
                sb.append(String.format("\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
