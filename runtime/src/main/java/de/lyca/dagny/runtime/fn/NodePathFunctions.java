package de.lyca.dagny.runtime.fn;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.PathMatcher;
import java.net.URI;
import de.lyca.dagny.runtime.transform.DocumentRuntime;

import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.json.JsonParser;
import de.lyca.dagny.runtime.json.JsonToXmlConverter;
import de.lyca.dagny.runtime.json.XmlToJsonConverter;
import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.Instant;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import de.lyca.dagny.runtime.fn.regex.XPathRegexTranslator;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import de.lyca.dagny.runtime.collation.*;
import java.util.Arrays;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.*;

public final class NodePathFunctions {
    private NodePathFunctions() {}

    // --- XPath 3.1 Standard & Node Functions ---

    public static Sequence name(Sequence seq) {
        if (seq == null || seq.isEmpty()) return StringValue.EMPTY;
        Item item = seq.head();
        if (!(item instanceof XdmNode node)) throw new XsltDynamicError("XPTY0004", "Argument to fn:name must be a node");
        return StringValue.of(node.qName());
    }

    public static Sequence localName(Sequence seq) {
        if (seq == null || seq.isEmpty()) return StringValue.EMPTY;
        Item item = seq.head();
        if (!(item instanceof XdmNode node)) throw new XsltDynamicError("XPTY0004", "Argument to fn:local-name must be a node");
        return StringValue.of(node.localName());
    }

    public static Sequence namespaceUri(Sequence seq) {
        if (seq == null || seq.isEmpty()) return StringValue.EMPTY;
        Item item = seq.head();
        if (!(item instanceof XdmNode node)) throw new XsltDynamicError("XPTY0004", "Argument to fn:namespace-uri must be a node");
        return StringValue.of(node.uri());
    }

    public static Sequence nodeName(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (!(item instanceof XdmNode node)) throw new XsltDynamicError("XPTY0004", "Argument to fn:node-name must be a node");
        byte kind = node.nodeKind();
        if (kind == NodeKind.DOCUMENT || kind == NodeKind.TEXT || kind == NodeKind.COMMENT) {
            return Sequence.empty();
        }
        String local = node.localName();
        if (local == null || local.isEmpty()) {
            return Sequence.empty();
        }
        return QNameValue.of(node.prefix(), node.uri(), local);
    }

    public static Sequence inScopePrefixes(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:in-scope-prefixes must be a node");
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
            throw new XsltDynamicError("XPTY0004", "Argument to fn:in-scope-prefixes must be an element node");
        }
        Map<String, String> inScope = store.getInScopeNamespaces(nodeId);
        List<Item> prefixes = new ArrayList<>();
        prefixes.add(StringValue.of("xml"));
        for (Map.Entry<String, String> entry : inScope.entrySet()) {
            String p = entry.getKey();
            String u = entry.getValue();
            if (p.isEmpty()) {
                if (u != null && !u.isEmpty()) {
                    prefixes.add(StringValue.EMPTY);
                }
            } else if (!"xml".equals(p)) {
                prefixes.add(StringValue.of(p));
            }
        }
        return Sequence.of(prefixes.toArray(Item[]::new));
    }

    public static Sequence namespaceUriForPrefix(Sequence prefixSeq, Sequence elementSeq) {
        if (elementSeq == null || elementSeq.isEmpty()) return Sequence.empty();
        Item item = elementSeq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:namespace-uri-for-prefix must be a node");
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
            throw new XsltDynamicError("XPTY0004", "Argument to fn:namespace-uri-for-prefix must be an element node");
        }
        String prefix = prefixSeq != null && !prefixSeq.isEmpty() ? prefixSeq.head().stringValue() : "";
        if ("xml".equals(prefix)) {
            return StringValue.of("http://www.w3.org/XML/1998/namespace");
        }
        Map<String, String> inScope = store.getInScopeNamespaces(nodeId);
        String uri = inScope.get(prefix);
        if (uri != null && (!prefix.isEmpty() || !uri.isEmpty())) {
            return StringValue.of(uri);
        }
        return Sequence.empty();
    }

    public static Sequence resolveQName(Sequence qnameSeq, Sequence elementSeq) {
        if (qnameSeq == null || qnameSeq.isEmpty()) {
            return Sequence.empty();
        }
        if (elementSeq == null || elementSeq.isEmpty() || !(elementSeq.head() instanceof NodeItem ni)) {
            throw new XsltDynamicError("XPTY0004", "Second argument to fn:resolve-QName must be an element node");
        }
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
            throw new XsltDynamicError("XPTY0004", "Second argument to fn:resolve-QName must be an element node");
        }
        String qname = qnameSeq.head().stringValue().trim();
        String prefix = "";
        String local = qname;
        int colon = qname.indexOf(':');
        if (colon >= 0) {
            prefix = qname.substring(0, colon);
            local = qname.substring(colon + 1);
            if (prefix.isEmpty() || local.isEmpty() || local.indexOf(':') >= 0 || !isValidNCName(prefix) || !isValidNCName(local)) {
                throw new XsltDynamicError("FORG0001", "Invalid lexical QName: " + qname);
            }
        } else {
            if (qname.isEmpty() || !isValidNCName(qname)) {
                throw new XsltDynamicError("FORG0001", "Invalid lexical QName: " + qname);
            }
        }
        String uri;
        if ("xml".equals(prefix)) {
            uri = "http://www.w3.org/XML/1998/namespace";
        } else {
            Map<String, String> inScope = store.getInScopeNamespaces(nodeId);
            uri = inScope.get(prefix);
            if (uri == null) {
                if (prefix.isEmpty()) {
                    uri = "";
                } else {
                    throw new XsltDynamicError("FONS0004", "No namespace in scope for prefix: " + prefix);
                }
            }
        }
        return QNameValue.of(prefix, uri, local);
    }

    private static boolean isValidNCName(String s) {
        if (s == null || s.isEmpty() || (!Character.isLetter(s.charAt(0)) && s.charAt(0) != '_')) return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '-' && c != '_') return false;
        }
        return true;
    }

    public static Sequence root(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (item instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
            return new de.lyca.dagny.runtime.streaming.StreamedNodeItem(sni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", "");
        }
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:root must be a node");
        NodeStore store = ni.nodeStore();
        int cur = ni.nodeId();
        while (true) {
            int p = store.getParent(cur);
            if (p == -1 || p == NodeStore.NULL_NODE) break;
            cur = p;
        }
        return NodeItem.of(store, cur);
    }

    public static Sequence baseUri(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (item instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
            String bu = sni.streamContext() != null && sni.streamContext().cursor() != null
                    ? sni.streamContext().cursor().baseUri() : null;
            if (bu == null || bu.isEmpty()) {
                Controller c = Controller.current();
                bu = c != null ? c.baseUri() : null;
            }
            return (bu != null && !bu.isEmpty()) ? AnyUriValue.of(bu) : Sequence.empty();
        }
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:base-uri must be a node");
        String uri = ni.nodeStore().getBaseUri(ni.nodeId());
        return (uri != null && !uri.isEmpty()) ? AnyUriValue.of(uri) : Sequence.empty();
    }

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

    public static Sequence outermost(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        List<NodeItem> nodes = getDistinctDocumentOrderedNodes(seq);
        if (nodes.isEmpty()) return Sequence.empty();
        List<NodeItem> result = new ArrayList<>();
        Set<NodeItem> allNodes = new HashSet<>(nodes);
        for (NodeItem ni : nodes) {
            NodeStore store = ni.nodeStore();
            int cur = store.getParent(ni.nodeId());
            boolean hasAncestorInSet = false;
            while (cur != -1 && cur != NodeStore.NULL_NODE) {
                if (allNodes.contains(NodeItem.of(store, cur))) {
                    hasAncestorInSet = true;
                    break;
                }
                cur = store.getParent(cur);
            }
            if (!hasAncestorInSet) {
                result.add(ni);
            }
        }
        return toDocumentOrderedNodeSequence(result);
    }

    public static Sequence innermost(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        List<NodeItem> nodes = getDistinctDocumentOrderedNodes(seq);
        if (nodes.isEmpty()) return Sequence.empty();
        List<NodeItem> result = new ArrayList<>();
        for (NodeItem ni : nodes) {
            boolean isAncestorOfAnother = false;
            for (NodeItem other : nodes) {
                if (other.equals(ni)) continue;
                if (other.nodeStore() != ni.nodeStore()) continue;
                int cur = other.nodeStore().getParent(other.nodeId());
                while (cur != -1 && cur != NodeStore.NULL_NODE) {
                    if (cur == ni.nodeId()) {
                        isAncestorOfAnother = true;
                        break;
                    }
                    cur = other.nodeStore().getParent(cur);
                }
                if (isAncestorOfAnother) break;
            }
            if (!isAncestorOfAnother) {
                result.add(ni);
            }
        }
        return toDocumentOrderedNodeSequence(result);
    }

    private static List<NodeItem> getDistinctDocumentOrderedNodes(Sequence seq) {
        List<NodeItem> list = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (!(item instanceof NodeItem ni)) {
                throw new XsltDynamicError("XPTY0004", "Expected node, but got " + item.getClass().getSimpleName());
            }
            list.add(ni);
        }
        List<NodeItem> distinct = new ArrayList<>();
        Set<NodeItem> seen = new HashSet<>();
        for (NodeItem ni : list) {
            if (seen.add(ni)) distinct.add(ni);
        }
        distinct.sort((a, b) -> {
            if (a.nodeStore() == b.nodeStore()) {
                return a.nodeStore().compareDocumentOrder(a.nodeId(), b.nodeId());
            }
            return Long.compare(a.nodeStore().documentId(), b.nodeStore().documentId());
        });
        return distinct;
    }

    public static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        if (nodes.isEmpty()) {
            return Sequence.empty();
        }
        NodeStore firstStore = nodes.get(0).nodeStore();
        boolean allSameStore = true;
        for (NodeItem ni : nodes) {
            if (ni.nodeStore() != firstStore) {
                allSameStore = false;
                break;
            }
        }
        if (allSameStore) {
            int len = nodes.size();
            int[] nodeIds = new int[len];
            for (int i = 0; i < len; i++) {
                nodeIds[i] = nodes.get(i).nodeId();
            }
            return NodeSequence.sortAndDeduplicate(firstStore, nodeIds, len);
        }
        List<NodeItem> distinct = new ArrayList<>();
        Set<NodeItem> seen = new HashSet<>();
        for (NodeItem ni : nodes) {
            if (seen.add(ni)) distinct.add(ni);
        }
        distinct.sort((a, b) -> {
            if (a.nodeStore() == b.nodeStore()) {
                return a.nodeStore().compareDocumentOrder(a.nodeId(), b.nodeId());
            }
            return Long.compare(a.nodeStore().documentId(), b.nodeStore().documentId());
        });
        return Sequence.of(distinct.toArray(Item[]::new));
    }

    public static Sequence hasChildren(Sequence seq) {
        if (seq == null || seq.isEmpty()) return BooleanValue.FALSE;
        Item head = seq.head();
        if (head instanceof NodeItem ni) {
            byte kind = ni.nodeStore().getNodeKind(ni.nodeId());
            if (kind == NodeKind.DOCUMENT || kind == NodeKind.ELEMENT) {
                return BooleanValue.of(ni.nodeStore().getFirstChild(ni.nodeId()) != -1);
            }
            return BooleanValue.FALSE;
        } else if (head instanceof StreamedNodeItem sni) {
            if (sni.nodeKind() == NodeKind.DOCUMENT) {
                return BooleanValue.TRUE;
            }
            if (sni.nodeKind() == NodeKind.ELEMENT) {
                if (sni.streamContext() != null && sni.streamContext().cursor() != null) {
                    var cursor = sni.streamContext().cursor();
                    if (sni.depth() < cursor.depth()) {
                        return BooleanValue.TRUE;
                    }
                    var r2 = cursor.getReader2();
                    if (r2 != null) {
                        try {
                            return BooleanValue.of(!r2.isEmptyElement());
                        } catch (Exception ignored) {}
                    }
                    return BooleanValue.TRUE;
                }
                return BooleanValue.TRUE;
            }
            return BooleanValue.FALSE;
        } else if (head instanceof de.lyca.dagny.runtime.xdm.XdmNode) {
            return BooleanValue.FALSE;
        }
        throw new XsltDynamicError("XPTY0004", "Argument to fn:has-children must be a node");
    }

    public static Sequence path(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item head = seq.head();
        if (head instanceof NodeItem ni) {
            return pathForNode(ni.nodeStore(), ni.nodeId());
        }
        if (head instanceof StreamedNodeItem sni) {
            NodeItem snap = sni.snapshot();
            return pathForNode(snap.nodeStore(), snap.nodeId());
        }
            throw new XsltDynamicError("XPTY0004", "Argument to fn:path must be a node");
    }

    public static Sequence pathForNode(NodeStore store, int nodeId) {
        if (store == null || nodeId < 0) {
            throw new XsltDynamicError("XPTY0004", "Argument to fn:path must be a node");
        }
        byte kind = store.getNodeKind(nodeId);
        if (kind == NodeKind.DOCUMENT) {
            return StringValue.of("/");
        }
        List<Integer> chain = new ArrayList<>();
        int cur = nodeId;
        while (cur != -1 && cur != NodeStore.NULL_NODE) {
            chain.add(cur);
            int parent = store.getParent(cur);
            if (parent == cur || parent == -1 || parent == NodeStore.NULL_NODE) {
                break;
            }
            cur = parent;
        }
        Collections.reverse(chain);
        int rootNode = chain.get(0);
        byte rootKind = store.getNodeKind(rootNode);
        StringBuilder sb = new StringBuilder();
        if (rootKind == NodeKind.DOCUMENT) {
            if (chain.size() == 1) {
                return StringValue.of("/");
            }
        } else {
            sb.append("Q{http://www.w3.org/2005/xpath-functions}root()");
        }
        for (int i = 1; i < chain.size(); i++) {
            sb.append("/").append(computePathStep(store, chain.get(i)));
        }
        return StringValue.of(sb.toString());
    }

    private static String computePathStep(NodeStore store, int nodeId) {
        byte kind = store.getNodeKind(nodeId);
        return switch (kind) {
            case NodeKind.ELEMENT -> {
                int code = store.getNameCode(nodeId);
                String local = store.getNamePool().getLocalName(code);
                String uri = store.getNamePool().getUri(code);
                String name = "Q{" + (uri != null ? uri : "") + "}" + local;
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.ELEMENT) {
                        int pCode = store.getNameCode(prev);
                        String pLocal = store.getNamePool().getLocalName(pCode);
                        String pUri = store.getNamePool().getUri(pCode);
                        boolean uriMatches = (uri == null || uri.isEmpty())
                                ? (pUri == null || pUri.isEmpty())
                                : uri.equals(pUri);
                        if (local.equals(pLocal) && uriMatches) {
                            index++;
                        }
                    }
                    prev = store.getPrevSibling(prev);
                }
                yield name + "[" + index + "]";
            }
            case NodeKind.ATTRIBUTE -> {
                int code = store.getNameCode(nodeId);
                String local = store.getNamePool().getLocalName(code);
                String uri = store.getNamePool().getUri(code);
                if (uri == null || uri.isEmpty()) {
                    yield "@" + local;
                }
                yield "@Q{" + uri + "}" + local;
            }
            case NodeKind.TEXT -> {
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.TEXT) index++;
                    prev = store.getPrevSibling(prev);
                }
                yield "text()[" + index + "]";
            }
            case NodeKind.COMMENT -> {
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.COMMENT) index++;
                    prev = store.getPrevSibling(prev);
                }
                yield "comment()[" + index + "]";
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                String target = store.getNamePool().getLocalName(store.getNameCode(nodeId));
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.PROCESSING_INSTRUCTION
                            && target.equals(store.getNamePool().getLocalName(store.getNameCode(prev)))) {
                        index++;
                    }
                    prev = store.getPrevSibling(prev);
                }
                yield "processing-instruction(" + target + ")[" + index + "]";
            }
            case NodeKind.NAMESPACE -> {
                String prefix = store.getNamePool().getLocalName(store.getNameCode(nodeId));
                yield "namespace::" + (prefix != null && !prefix.isEmpty() ? prefix : "Q{}");
            }
            default -> "node()[1]";
        };
    }

    public static Sequence containsToken(Sequence input, Sequence tokenSeq, Sequence collationSeq) {
        if (tokenSeq == null || tokenSeq.isEmpty()) return BooleanValue.FALSE;
        String token = tokenSeq.head().stringValue().trim();
        if (token.isEmpty() || token.matches(".*\s+.*")) {
            return BooleanValue.FALSE;
        }
        if (input == null || input.isEmpty()) return BooleanValue.FALSE;
        Collation collation = resolveCollation(collationSeq);
        SequenceIterator it = input.iterate();
        while (it.hasNext()) {
            String val = it.next().stringValue();
            String[] parts = val.trim().split("\s+");
            for (String part : parts) {
                if (collation.equals(part, token)) {
                    return BooleanValue.TRUE;
                }
            }
        }
        return BooleanValue.FALSE;
    }

    public static Sequence collationKey(Sequence keySeq, Sequence collationSeq) {
        if (keySeq == null || keySeq.isEmpty()) return StringValue.of("");
        String key = keySeq.head().stringValue();
        Collation collation = resolveCollation(collationSeq);
        byte[] bytes = collation.getCollationKey(key);
        return StringValue.of(java.util.Base64.getEncoder().encodeToString(bytes));
    }

    public static Sequence randomNumberGenerator(Sequence seedSeq) {
        long seed;
        if (seedSeq == null || seedSeq.isEmpty()) {
            seed = System.nanoTime();
        } else {
            seed = seedSeq.head().stringValue().hashCode();
        }
        return makeRngMap(seed);
    }

    private static MapItem makeRngMap(long seed) {
        java.util.Random rnd = new java.util.Random(seed);
        double d = rnd.nextDouble();
        long nextSeed = rnd.nextLong();

        Map<Item, Sequence> map = new LinkedHashMap<>();
        map.put(StringValue.of("number"), DoubleValue.of(d));
        map.put(StringValue.of("next"), new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                return makeRngMap(nextSeed);
            }
            @Override
            public int arity() {
                return 0;
            }
        });
        map.put(StringValue.of("permute"), new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                if (args.isEmpty() || args.get(0).isEmpty()) return Sequence.empty();
                List<Item> items = new ArrayList<>();
                SequenceIterator it = args.get(0).iterate();
                while (it.hasNext()) items.add(it.next());
                java.util.Collections.shuffle(items, new java.util.Random(seed));
                return Sequence.of(items.toArray(Item[]::new));
            }
            @Override
            public int arity() {
                return 1;
            }
        });
        return MapItem.of(map);
    }

    public static Sequence environmentVariable(Sequence nameSeq) {
        if (nameSeq == null || nameSeq.isEmpty()) return Sequence.empty();
        String name = nameSeq.head().stringValue();
        String val = System.getenv(name);
        return val != null ? StringValue.of(val) : Sequence.empty();
    }

    public static Sequence availableEnvironmentVariables() {
        Set<String> keys = System.getenv().keySet();
        List<Item> items = new ArrayList<>();
        for (String k : keys) {
            items.add(StringValue.of(k));
        }
        return Sequence.of(items.toArray(Item[]::new));
    }

    public static Sequence remove(Sequence target, Sequence posSeq) {
        if (target == null || target.isEmpty()) return Sequence.empty();
        if (posSeq == null || posSeq.isEmpty()) return target;
        long pos = (long) toDouble(posSeq);
        if (pos < 1 || pos > target.size()) return target;
        List<Item> result = new ArrayList<>();
        SequenceIterator it = target.iterate();
        long idx = 1;
        while (it.hasNext()) {
            Item item = it.next();
            if (idx != pos) {
                result.add(item);
            }
            idx++;
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence insertBefore(Sequence target, Sequence posSeq, Sequence inserts) {
        if (inserts == null || inserts.isEmpty()) return target != null ? target : Sequence.empty();
        if (target == null || target.isEmpty()) return inserts;
        long pos = (long) toDouble(posSeq);
        List<Item> result = new ArrayList<>();
        if (pos <= 1) {
            SequenceIterator insIt = inserts.iterate();
            while (insIt.hasNext()) result.add(insIt.next());
            SequenceIterator it = target.iterate();
            while (it.hasNext()) result.add(it.next());
            return Sequence.of(result.toArray(Item[]::new));
        }
        SequenceIterator it = target.iterate();
        long idx = 1;
        boolean inserted = false;
        while (it.hasNext()) {
            if (idx == pos) {
                SequenceIterator insIt = inserts.iterate();
                while (insIt.hasNext()) result.add(insIt.next());
                inserted = true;
            }
            result.add(it.next());
            idx++;
        }
        if (!inserted) {
            SequenceIterator insIt = inserts.iterate();
            while (insIt.hasNext()) result.add(insIt.next());
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence resolveUri(Sequence relSeq, Sequence baseSeq) {
        if (relSeq == null || relSeq.isEmpty()) return Sequence.empty();
        String rel = relSeq.head().stringValue();
        try {
            java.net.URI r = new java.net.URI(rel);
            if (r.isAbsolute()) {
                return AnyUriValue.of(r.toString());
            }
            if (baseSeq == null || baseSeq.isEmpty()) {
                throw new XsltDynamicError("FONS0005", "Base URI is not provided");
            }
            String base = baseSeq.head().stringValue();
            java.net.URI b = new java.net.URI(base);
            if (!b.isAbsolute()) {
                throw new XsltDynamicError("FORG0002", "Base URI must be absolute: " + base);
            }
            if (rel.isEmpty()) {
                return AnyUriValue.of(b.toString());
            }
            return AnyUriValue.of(b.resolve(r).toString());
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FORG0002", "Invalid URI: " + rel, e);
        }
    }

    private static final String HEX_DIGITS = "0123456789ABCDEF";

    public static Sequence encodeForUri(Sequence uriSeq) {
        if (uriSeq == null || uriSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String s = uriSeq.head().stringValue();
        StringBuilder sb = new StringBuilder();
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            int charCount = Character.charCount(cp);
            if ((cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z') || (cp >= '0' && cp <= '9')
                    || cp == '-' || cp == '_' || cp == '.' || cp == '~') {
                sb.appendCodePoint(cp);
            } else {
                String sub = s.substring(i, i + charCount);
                byte[] bytes = sub.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    int bVal = b & 0xFF;
                    sb.append('%');
                    sb.append(HEX_DIGITS.charAt((bVal >> 4) & 0xF));
                    sb.append(HEX_DIGITS.charAt(bVal & 0xF));
                }
            }
            i += charCount;
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence iriToUri(Sequence uriSeq) {
        if (uriSeq == null || uriSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String s = uriSeq.head().stringValue();
        StringBuilder sb = new StringBuilder();
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (cp < 32 || cp > 126 || cp == ' ' || cp == '<' || cp == '>' || cp == '"'
                    || cp == '{' || cp == '}' || cp == '|' || cp == '\\' || cp == '^' || cp == '`') {
                String sub = s.substring(i, i + charCount);
                byte[] bytes = sub.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    int bVal = b & 0xFF;
                    sb.append('%');
                    sb.append(HEX_DIGITS.charAt((bVal >> 4) & 0xF));
                    sb.append(HEX_DIGITS.charAt(bVal & 0xF));
                }
            } else {
                sb.appendCodePoint(cp);
            }
            i += charCount;
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence escapeHtmlUri(Sequence uriSeq) {
        if (uriSeq == null || uriSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String s = uriSeq.head().stringValue();
        StringBuilder sb = new StringBuilder();
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (cp < 32 || cp > 126) {
                String sub = s.substring(i, i + charCount);
                byte[] bytes = sub.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    int bVal = b & 0xFF;
                    sb.append('%');
                    sb.append(HEX_DIGITS.charAt((bVal >> 4) & 0xF));
                    sb.append(HEX_DIGITS.charAt(bVal & 0xF));
                }
            } else {
                sb.appendCodePoint(cp);
            }
            i += charCount;
        }
        return StringValue.of(sb.toString());
    }

    private static DateTimeValue toDateTimeValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof DateTimeValue dtv) return dtv;
        if (head instanceof UntypedAtomic ua) return DateTimeValue.of(ua.stringValue());
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:dateTime?, got " + head.getClass().getSimpleName());
    }

    private static DateValue toDateValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof DateValue dv) return dv;
        if (head instanceof UntypedAtomic ua) return DateValue.of(ua.stringValue());
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:date?, got " + head.getClass().getSimpleName());
    }

    private static TimeValue toTimeValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof TimeValue tv) return tv;
        if (head instanceof UntypedAtomic ua) return TimeValue.of(ua.stringValue());
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:time?, got " + head.getClass().getSimpleName());
    }

    private static DurationValue toDurationValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof DurationValue dur) return dur;
        if (head instanceof UntypedAtomic ua) return DurationValue.parse(ua.stringValue(), AtomicType.DURATION);
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:duration?, got " + head.getClass().getSimpleName());
    }

    public static Sequence yearFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:year-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getYear());
    }

    public static Sequence monthFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:month-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getMonthValue());
    }

    public static Sequence dayFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:day-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getDayOfMonth());
    }

    public static Sequence hoursFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:hours-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getHour());
    }

    public static Sequence minutesFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:minutes-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getMinute());
    }

    public static Sequence secondsFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:seconds-from-dateTime");
        if (dtv == null) return Sequence.empty();
        int sec = dtv.asLocalDateTime().getSecond();
        int nano = dtv.asLocalDateTime().getNano();
        if (nano == 0) return DecimalValue.of(BigDecimal.valueOf(sec));
        BigDecimal frac = BigDecimal.valueOf(nano).divide(BigDecimal.valueOf(1_000_000_000L), MathContext.DECIMAL128).stripTrailingZeros();
        return DecimalValue.of(BigDecimal.valueOf(sec).add(frac));
    }

    public static Sequence timezoneFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:timezone-from-dateTime");
        if (dtv == null || dtv.offset() == null) return Sequence.empty();
        return DurationValue.ofSeconds(dtv.offset().getTotalSeconds());
    }

    public static Sequence yearFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:year-from-date");
        return dv == null ? Sequence.empty() : IntegerValue.of(dv.asLocalDate().getYear());
    }

    public static Sequence monthFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:month-from-date");
        return dv == null ? Sequence.empty() : IntegerValue.of(dv.asLocalDate().getMonthValue());
    }

    public static Sequence dayFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:day-from-date");
        return dv == null ? Sequence.empty() : IntegerValue.of(dv.asLocalDate().getDayOfMonth());
    }

    public static Sequence timezoneFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:timezone-from-date");
        if (dv == null || dv.offset() == null) return Sequence.empty();
        return DurationValue.ofSeconds(dv.offset().getTotalSeconds());
    }

    public static Sequence hoursFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:hours-from-time");
        return tv == null ? Sequence.empty() : IntegerValue.of(tv.asLocalTime().getHour());
    }

    public static Sequence minutesFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:minutes-from-time");
        return tv == null ? Sequence.empty() : IntegerValue.of(tv.asLocalTime().getMinute());
    }

    public static Sequence secondsFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:seconds-from-time");
        if (tv == null) return Sequence.empty();
        int sec = tv.asLocalTime().getSecond();
        int nano = tv.asLocalTime().getNano();
        if (nano == 0) return DecimalValue.of(BigDecimal.valueOf(sec));
        BigDecimal frac = BigDecimal.valueOf(nano).divide(BigDecimal.valueOf(1_000_000_000L), MathContext.DECIMAL128).stripTrailingZeros();
        return DecimalValue.of(BigDecimal.valueOf(sec).add(frac));
    }

    public static Sequence timezoneFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:timezone-from-time");
        if (tv == null || tv.offset() == null) return Sequence.empty();
        return DurationValue.ofSeconds(tv.offset().getTotalSeconds());
    }

    public static Sequence yearsFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:years-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.years());
    }

    public static Sequence monthsFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:months-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.months());
    }

    public static Sequence daysFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:days-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.days());
    }

    public static Sequence hoursFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:hours-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.hours());
    }

    public static Sequence minutesFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:minutes-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.minutes());
    }

    public static Sequence secondsFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:seconds-from-duration");
        if (dur == null) return Sequence.empty();
        double s = dur.sign() * dur.seconds();
        return DecimalValue.of(BigDecimal.valueOf(s).stripTrailingZeros());
    }

    public static Sequence parseXml(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return Sequence.empty();
        }
        String xml = arg.head().stringValue();
        try {
            Controller ctrl = Controller.current();
            de.lyca.dagny.runtime.nodestore.NamePool pool = ctrl != null ? ctrl.namePool() : de.lyca.dagny.runtime.nodestore.NamePool.getDefault();
            XmlTreeLoader loader = new XmlTreeLoader(pool);
            FlatNodeStore store = loader.load(new java.io.StringReader(xml));
            return new NodeItem(store, 0);
        } catch (Exception e) {
            throw new XsltDynamicError("FODC0002", "Error parsing XML in parse-xml(): " + e.getMessage(), e);
        }
    }

    public static Sequence codepointEqual(Sequence seq1, Sequence seq2) {
        if (seq1 == null || seq1.isEmpty() || seq2 == null || seq2.isEmpty()) {
            return Sequence.empty();
        }
        return BooleanValue.of(seq1.head().stringValue().equals(seq2.head().stringValue()));
    }

    public static Sequence normalizeUnicode(Sequence strSeq, Sequence formSeq) {
        if (strSeq == null || strSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String str = strSeq.head().stringValue();
        String form = "NFC";
        if (formSeq != null && !formSeq.isEmpty()) {
            form = formSeq.head().stringValue().trim().toUpperCase(java.util.Locale.ROOT);
        }
        if (form.isEmpty()) {
            return StringValue.of(str);
        }
        java.text.Normalizer.Form nForm = switch (form) {
            case "NFC" -> java.text.Normalizer.Form.NFC;
            case "NFD" -> java.text.Normalizer.Form.NFD;
            case "NFKC" -> java.text.Normalizer.Form.NFKC;
            case "NFKD" -> java.text.Normalizer.Form.NFKD;
            default -> throw new XsltDynamicError("FOCH0003", "Unsupported normalization form: " + form);
        };
        return StringValue.of(java.text.Normalizer.normalize(str, nForm));
    }

    public static Sequence documentUri(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (item instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
            if (sni.nodeKind() != NodeKind.DOCUMENT) {
                return Sequence.empty();
            }
            String uri = sni.streamContext() != null && sni.streamContext().cursor() != null
                    ? sni.streamContext().cursor().baseUri() : null;
            if (uri == null || uri.isEmpty()) {
                Controller c = Controller.current();
                uri = c != null ? c.baseUri() : null;
            }
            return (uri != null && !uri.isEmpty()) ? AnyUriValue.of(uri) : Sequence.empty();
        }
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:document-uri must be a node");
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        if (store.getNodeKind(nodeId) != NodeKind.DOCUMENT) {
            return Sequence.empty();
        }
        String uri = store.getDocumentUri();
        return (uri != null && !uri.isEmpty()) ? AnyUriValue.of(uri) : Sequence.empty();
    }

    public static Sequence nilled(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (item instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
            if (sni.nodeKind() != NodeKind.ELEMENT) return Sequence.empty();
            String val = sni.getAttributeValue("nil", "http://www.w3.org/2001/XMLSchema-instance");
            if (val != null) {
                val = val.trim();
                return BooleanValue.of("true".equals(val) || "1".equals(val));
            }
            return BooleanValue.FALSE;
        }
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:nilled must be a node");
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
            return Sequence.empty();
        }
        for (int attr = store.getFirstAttribute(nodeId); attr >= 0; attr = store.getNextAttribute(attr)) {
            int nameCode = store.getNameCode(attr);
            String local = store.getNamePool().getLocalName(nameCode);
            String uri = store.getNamePool().getUri(nameCode);
            if ("nil".equals(local) && "http://www.w3.org/2001/XMLSchema-instance".equals(uri)) {
                String val = store.getStringValue(attr).trim();
                return BooleanValue.of("true".equals(val) || "1".equals(val));
            }
        }
        return BooleanValue.FALSE;
    }

    public static Sequence unparsedEntityUri(Sequence entityNameSeq, Sequence nodeSeq) {
        if (nodeSeq != null && !nodeSeq.isEmpty()) {
            Item item = nodeSeq.head();
            if (item instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem) {
                return StringValue.EMPTY;
            }
            if (!(item instanceof NodeItem ni)) {
                throw new XsltDynamicError("XPTY0004", "Argument to fn:unparsed-entity-uri must be a node");
            }
            NodeStore store = ni.nodeStore();
            int root = getDocRootNodeId(store, ni.nodeId());
            if (store.getNodeKind(root) != NodeKind.DOCUMENT) {
                throw new XsltDynamicError("XTDE1370", "Root node of context tree is not a document node");
            }
        }
        return StringValue.EMPTY;
    }

    public static Sequence unparsedEntityPublicId(Sequence entityNameSeq, Sequence nodeSeq) {
        if (nodeSeq != null && !nodeSeq.isEmpty()) {
            Item item = nodeSeq.head();
            if (item instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem) {
                return StringValue.EMPTY;
            }
            if (!(item instanceof NodeItem ni)) {
                throw new XsltDynamicError("XPTY0004", "Argument to fn:unparsed-entity-public-id must be a node");
            }
            NodeStore store = ni.nodeStore();
            int root = getDocRootNodeId(store, ni.nodeId());
            if (store.getNodeKind(root) != NodeKind.DOCUMENT) {
                throw new XsltDynamicError("XTDE1380", "Root node of context tree is not a document node");
            }
        }
        return StringValue.EMPTY;
    }

    private static int getDocRootNodeId(NodeStore store, int nodeId) {
        int cur = nodeId;
        while (true) {
            int p = store.getParent(cur);
            if (p == -1 || p == NodeStore.NULL_NODE) break;
            cur = p;
        }
        return cur;
    }

    public static Sequence trace(Sequence value, Sequence label) {
        String lbl = label != null && !label.isEmpty() ? label.head().stringValue() : "";
        System.err.println("trace [" + lbl + "]: " + (value != null ? value.toString() : "()"));
        return value != null ? value : Sequence.empty();
    }


    public static Sequence collection() {
        return collection(StringValue.of(""));
    }

    public static Sequence collection(Sequence uriSeq) {
        Controller ctrl = Controller.current();
        Sequence uris = uriCollection(uriSeq);
        if (uris == null || uris.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> docs = new ArrayList<>();
        SequenceIterator it = uris.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            String u = item.stringValue();
            Sequence doc = DocumentRuntime.doc(ctrl, u, null);
            if (doc != null && !doc.isEmpty()) {
                docs.add(doc.head());
            }
        }
        return Sequence.of(docs.toArray(new Item[0]));
    }

    public static Sequence uriCollection() {
        return uriCollection(StringValue.of(""));
    }

    public static Sequence uriCollection(Sequence uriSeq) {
        Controller ctrl = Controller.current();
        String uri = (uriSeq != null && !uriSeq.isEmpty()) ? uriSeq.head().stringValue() : "";
        List<String> list = ctrl != null ? ctrl.getCollectionUris(uri) : null;
        if (list != null) {
            List<Item> res = new ArrayList<>(list.size());
            for (String u : list) {
                res.add(AnyUriValue.of(u));
            }
            return Sequence.of(res.toArray(new Item[0]));
        }
        if (uri.contains("?select=")) {
            int qIdx = uri.indexOf("?select=");
            String basePart = uri.substring(0, qIdx);
            String selectPart = uri.substring(qIdx + 8);
            int ampIdx = selectPart.indexOf("&");
            if (ampIdx >= 0) {
                selectPart = selectPart.substring(0, ampIdx);
            }
            try {
                Path dirPath;
                if (basePart.isEmpty() || ".".equals(basePart)) {
                    String baseUriStr = DocumentRuntime.currentBaseUri(ctrl);
                    if (baseUriStr != null && !baseUriStr.isEmpty()) {
                        dirPath = Paths.get(new URI(baseUriStr)).getParent();
                    } else {
                        dirPath = Paths.get(".");
                    }
                } else if (basePart.startsWith("file:")) {
                    dirPath = Paths.get(new URI(basePart));
                } else {
                    String baseUriStr = DocumentRuntime.currentBaseUri(ctrl);
                    if (baseUriStr != null && !baseUriStr.isEmpty()) {
                        dirPath = Paths.get(new URI(baseUriStr).resolve(basePart));
                    } else {
                        dirPath = Paths.get(basePart);
                    }
                }
                if (Files.isDirectory(dirPath)) {
                    List<Item> res = new ArrayList<>();
                    PathMatcher matcher = dirPath.getFileSystem().getPathMatcher("glob:" + selectPart);
                    try (var stream = Files.list(dirPath)) {
                        List<Path> matching = stream.filter(p -> matcher.matches(p.getFileName())).sorted().toList();
                        for (Path p : matching) {
                            res.add(AnyUriValue.of(p.toUri().toString()));
                        }
                    }
                    return Sequence.of(res.toArray(new Item[0]));
                }
            } catch (Exception ignored) {}
        }
        return Sequence.empty();
    }

    public static Sequence transform(Sequence optionsSeq) {
        if (optionsSeq == null || optionsSeq.isEmpty()) {
            throw new XsltTypeError("XPTY0004", "Options parameter for fn:transform cannot be empty");
        }
        Item opt = optionsSeq.head();
        Controller ctrl = Controller.current();
        Controller.TransformBridge bridge = Controller.getDefaultTransformBridge();
        if (bridge == null) {
            throw new XsltDynamicError("FOXT0001", "Transform bridge not configured");
        }
        return bridge.transform(ctrl, opt);
    }
}
