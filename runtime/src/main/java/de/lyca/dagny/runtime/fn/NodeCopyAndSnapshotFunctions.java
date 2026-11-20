package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Runtime implementations for fn:copy-of and fn:snapshot functions.
 */
public final class NodeCopyAndSnapshotFunctions {
    private NodeCopyAndSnapshotFunctions() {}

    public static Sequence copyOf(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> result = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                result.add(deepCopyNode(ni));
            } else if (item instanceof StreamedNodeItem sni) {
                result.add(copyStreamedNode(sni));
            } else {
                result.add(item);
            }
        }
        if (result.size() == 1) {
            return result.get(0);
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static NodeItem copyStreamedNode(StreamedNodeItem sni) {
        if (sni.nodeKind() == NodeKind.DOCUMENT) {
            return sni.materializeSubtree();
        }
        if (sni.nodeKind() == NodeKind.ELEMENT) {
            if (sni.streamContext() != null && sni.streamContext().cursor() != null
                    && sni.streamContext().cursor().getEventType() == javax.xml.stream.XMLStreamConstants.START_ELEMENT
                    && sni.streamContext().cursor().depth() == sni.depth()) {
                return sni.materializeSubtree();
            }
            FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder();
            int rootId = builder.startRootElement(sni.prefix(), sni.uri(), sni.localName());
            for (StreamedNodeItem attr : sni.attributes()) {
                builder.addAttribute(attr.prefix(), attr.uri(), attr.localName(), attr.stringValue());
            }
            builder.endElement();
            FlatNodeStore store = builder.build();
            return NodeItem.of(store, rootId);
        }
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder();
        int rootId;
        switch (sni.nodeKind()) {
            case NodeKind.ATTRIBUTE -> {
                rootId = builder.addRootAttribute(sni.prefix(), sni.uri(), sni.localName(), sni.stringValue());
            }
            case NodeKind.TEXT -> {
                rootId = builder.addRootText(sni.stringValue());
            }
            case NodeKind.COMMENT -> {
                rootId = builder.addRootComment(sni.stringValue());
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                rootId = builder.addRootProcessingInstruction(sni.localName(), sni.stringValue());
            }
            default -> {
                return sni.materializeSubtree();
            }
        }
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, rootId);
    }

    public static NodeItem deepCopyNode(NodeItem ni) {
        NodeStore src = ni.nodeStore();
        int srcId = ni.nodeId();
        byte kind = src.getNodeKind(srcId);

        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(src.getNamePool());
        int rootId;
        switch (kind) {
            case NodeKind.DOCUMENT -> {
                builder.startDocument();
                copyChildren(src, srcId, builder);
                builder.endDocument();
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, 0);
            }
            case NodeKind.ELEMENT -> {
                rootId = copyElementSubtree(src, srcId, builder, true);
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            case NodeKind.ATTRIBUTE -> {
                rootId = copyStandaloneAttribute(src, srcId, builder);
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            case NodeKind.TEXT -> {
                rootId = builder.addRootText(src.getRawValue(srcId));
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            case NodeKind.COMMENT -> {
                rootId = builder.addRootComment(src.getRawValue(srcId));
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int code = src.getNameCode(srcId);
                String target = src.getNamePool().getLocalName(code);
                rootId = builder.addRootProcessingInstruction(target, src.getRawValue(srcId));
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            default -> {
                return ni;
            }
        }
    }

    public static Sequence snapshot(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> result = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                result.add(snapshotNode(ni));
            } else if (item instanceof StreamedNodeItem sni) {
                result.add(sni.snapshot());
            } else {
                result.add(item);
            }
        }
        if (result.size() == 1) {
            return result.get(0);
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static NodeItem snapshotNode(NodeItem ni) {
        NodeStore src = ni.nodeStore();
        int srcId = ni.nodeId();
        byte kind = src.getNodeKind(srcId);
        if (kind == NodeKind.DOCUMENT) {
            return deepCopyNode(ni);
        }

        List<Integer> ancestors = new ArrayList<>();
        int p = src.getParent(srcId);
        while (p != -1 && p != NodeStore.NULL_NODE) {
            ancestors.add(0, p);
            p = src.getParent(p);
        }

        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(src.getNamePool());
        boolean hasDoc = false;
        for (int a : ancestors) {
            byte ak = src.getNodeKind(a);
            if (ak == NodeKind.DOCUMENT) {
                builder.startDocument();
                hasDoc = true;
            } else if (ak == NodeKind.ELEMENT) {
                int code = src.getNameCode(a);
                String prefix = src.getNamePool().getPrefix(code);
                String uri = src.getNamePool().getUri(code);
                String local = src.getNamePool().getLocalName(code);
                int aid;
                if (builder.stackDepth() == 0 && !hasDoc) {
                    aid = builder.startRootElement(prefix, uri, local);
                } else {
                    aid = builder.startElement(prefix, uri, local);
                }
                Map<String, String> ns = src.getInScopeNamespaces(a);
                if (ns != null && !ns.isEmpty()) {
                    for (Map.Entry<String, String> entry : ns.entrySet()) {
                        builder.addNamespaceDeclaration(aid, entry.getKey(), entry.getValue());
                    }
                }
                for (int at = src.getFirstAttribute(a); at != -1; at = src.getNextAttribute(at)) {
                    if (at == srcId) {
                        continue;
                    }
                    int atc = src.getNameCode(at);
                    String ap = src.getNamePool().getPrefix(atc);
                    String au = src.getNamePool().getUri(atc);
                    String al = src.getNamePool().getLocalName(atc);
                    builder.addAttribute(ap, au, al, src.getRawValue(at));
                }
            }
        }

        int targetNodeId;
        byte nk = src.getNodeKind(srcId);
        if (nk == NodeKind.ELEMENT) {
            int code = src.getNameCode(srcId);
            String prefix = src.getNamePool().getPrefix(code);
            String uri = src.getNamePool().getUri(code);
            String local = src.getNamePool().getLocalName(code);
            if (builder.stackDepth() == 0 && !hasDoc) {
                targetNodeId = builder.startRootElement(prefix, uri, local);
            } else {
                targetNodeId = builder.startElement(prefix, uri, local);
            }
            Map<String, String> ns = src.getInScopeNamespaces(srcId);
            if (ns != null && !ns.isEmpty()) {
                for (Map.Entry<String, String> entry : ns.entrySet()) {
                    builder.addNamespaceDeclaration(targetNodeId, entry.getKey(), entry.getValue());
                }
            }
            for (int at = src.getFirstAttribute(srcId); at != -1; at = src.getNextAttribute(at)) {
                int atc = src.getNameCode(at);
                String ap = src.getNamePool().getPrefix(atc);
                String au = src.getNamePool().getUri(atc);
                String al = src.getNamePool().getLocalName(atc);
                builder.addAttribute(ap, au, al, src.getRawValue(at));
            }
            for (int c = src.getFirstChild(srcId); c != -1; c = src.getNextSibling(c)) {
                copySubtree(src, c, builder);
            }
            builder.endElement();
        } else if (nk == NodeKind.ATTRIBUTE) {
            int atc = src.getNameCode(srcId);
            String ap = src.getNamePool().getPrefix(atc);
            String au = src.getNamePool().getUri(atc);
            String al = src.getNamePool().getLocalName(atc);
            if (builder.stackDepth() > 0) {
                targetNodeId = builder.addAttribute(ap, au, al, src.getRawValue(srcId));
            } else {
                targetNodeId = builder.addRootAttribute(ap, au, al, src.getRawValue(srcId));
            }
        } else if (nk == NodeKind.TEXT) {
            targetNodeId = builder.addText(src.getRawValue(srcId));
        } else if (nk == NodeKind.COMMENT) {
            targetNodeId = builder.addComment(src.getRawValue(srcId));
        } else if (nk == NodeKind.PROCESSING_INSTRUCTION) {
            int code = src.getNameCode(srcId);
            String target = src.getNamePool().getLocalName(code);
            targetNodeId = builder.addProcessingInstruction(target, src.getRawValue(srcId));
        } else {
            return ni;
        }

        for (int i = ancestors.size() - 1; i >= 0; i--) {
            int a = ancestors.get(i);
            byte ak = src.getNodeKind(a);
            if (ak == NodeKind.ELEMENT) {
                builder.endElement();
            } else if (ak == NodeKind.DOCUMENT) {
                builder.endDocument();
            }
        }
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, targetNodeId);
    }

    private static void copySubtree(NodeStore src, int srcId, FlatNodeStoreBuilder builder) {
        byte kind = src.getNodeKind(srcId);
        switch (kind) {
            case NodeKind.ELEMENT -> {
                int code = src.getNameCode(srcId);
                String prefix = src.getNamePool().getPrefix(code);
                String uri = src.getNamePool().getUri(code);
                String local = src.getNamePool().getLocalName(code);
                int elemId = builder.startElement(prefix, uri, local);
                Map<String, String> ns = src.getInScopeNamespaces(srcId);
                if (ns != null && !ns.isEmpty()) {
                    for (Map.Entry<String, String> entry : ns.entrySet()) {
                        builder.addNamespaceDeclaration(elemId, entry.getKey(), entry.getValue());
                    }
                }
                for (int a = src.getFirstAttribute(srcId); a != -1; a = src.getNextAttribute(a)) {
                    int ac = src.getNameCode(a);
                    String ap = src.getNamePool().getPrefix(ac);
                    String au = src.getNamePool().getUri(ac);
                    String al = src.getNamePool().getLocalName(ac);
                    builder.addAttribute(ap, au, al, src.getRawValue(a));
                }
                for (int c = src.getFirstChild(srcId); c != -1; c = src.getNextSibling(c)) {
                    copySubtree(src, c, builder);
                }
                builder.endElement();
            }
            case NodeKind.TEXT -> builder.addText(src.getRawValue(srcId));
            case NodeKind.COMMENT -> builder.addComment(src.getRawValue(srcId));
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int code = src.getNameCode(srcId);
                String target = src.getNamePool().getLocalName(code);
                builder.addProcessingInstruction(target, src.getRawValue(srcId));
            }
            default -> {}
        }
    }

    private static void copyChildren(NodeStore src, int srcId, FlatNodeStoreBuilder builder) {
        for (int c = src.getFirstChild(srcId); c != -1; c = src.getNextSibling(c)) {
            copySubtree(src, c, builder);
        }
    }

    private static int copyStandaloneAttribute(NodeStore src, int srcId, FlatNodeStoreBuilder builder) {
        int code = src.getNameCode(srcId);
        String prefix = src.getNamePool().getPrefix(code);
        String uri = src.getNamePool().getUri(code);
        String local = src.getNamePool().getLocalName(code);
        return builder.addRootAttribute(prefix, uri, local, src.getRawValue(srcId));
    }

    private static int copyElementSubtree(NodeStore src, int srcId, FlatNodeStoreBuilder builder, boolean isRoot) {
        int code = src.getNameCode(srcId);
        String prefix = src.getNamePool().getPrefix(code);
        String uri = src.getNamePool().getUri(code);
        String local = src.getNamePool().getLocalName(code);
        int elemId;
        if (isRoot) {
            elemId = builder.startRootElement(prefix, uri, local);
        } else {
            elemId = builder.startElement(prefix, uri, local);
        }
        Map<String, String> ns = src.getInScopeNamespaces(srcId);
        if (ns != null && !ns.isEmpty()) {
            for (Map.Entry<String, String> entry : ns.entrySet()) {
                builder.addNamespaceDeclaration(elemId, entry.getKey(), entry.getValue());
            }
        }
        for (int a = src.getFirstAttribute(srcId); a != -1; a = src.getNextAttribute(a)) {
            int ac = src.getNameCode(a);
            String ap = src.getNamePool().getPrefix(ac);
            String au = src.getNamePool().getUri(ac);
            String al = src.getNamePool().getLocalName(ac);
            builder.addAttribute(ap, au, al, src.getRawValue(a));
        }
        for (int c = src.getFirstChild(srcId); c != -1; c = src.getNextSibling(c)) {
            copySubtree(src, c, builder);
        }
        builder.endElement();
        return elemId;
    }
}
