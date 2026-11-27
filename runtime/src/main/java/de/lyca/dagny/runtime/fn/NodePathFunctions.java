package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
                throw new XsltDynamicError("FOCA0002", "Invalid lexical QName: " + qname);
            }
        } else {
            if (qname.isEmpty() || !isValidNCName(qname)) {
                throw new XsltDynamicError("FOCA0002", "Invalid lexical QName: " + qname);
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
        if (item instanceof StreamedNodeItem sni) {
            return new StreamedNodeItem(sni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", "");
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
        if (item instanceof StreamedNodeItem sni) {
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
        } else if (head instanceof XdmNode) {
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

    public static Sequence documentUri(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (item instanceof StreamedNodeItem sni) {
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
        if (item instanceof StreamedNodeItem sni) {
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
        DtdMetadata dtd = extractDtdForUnparsedEntity(nodeSeq, "XTDE1370");
        if (entityNameSeq == null || entityNameSeq.isEmpty()) {
            return AnyUriValue.EMPTY;
        }
        String entityName = entityNameSeq.head().stringValue();
        DtdMetadata.UnparsedEntity ent = dtd != null ? dtd.getUnparsedEntity(entityName) : null;
        if (ent == null || ent.systemId() == null || ent.systemId().isEmpty()) {
            return AnyUriValue.EMPTY;
        }
        return AnyUriValue.of(ent.systemId());
    }

    public static Sequence unparsedEntityPublicId(Sequence entityNameSeq, Sequence nodeSeq) {
        DtdMetadata dtd = extractDtdForUnparsedEntity(nodeSeq, "XTDE1380");
        if (entityNameSeq == null || entityNameSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String entityName = entityNameSeq.head().stringValue();
        DtdMetadata.UnparsedEntity ent = dtd != null ? dtd.getUnparsedEntity(entityName) : null;
        if (ent == null || ent.publicId() == null || ent.publicId().isEmpty()) {
            return StringValue.EMPTY;
        }
        return StringValue.of(ent.publicId());
    }

    private static DtdMetadata extractDtdForUnparsedEntity(Sequence nodeSeq, String errCode) {
        if (nodeSeq == null || nodeSeq.isEmpty()) {
            throw new XsltDynamicError("XPTY0004", "Node argument to unparsed-entity function must be a single node");
        }
        SequenceIterator it = nodeSeq.iterate();
        Item item = it.next();
        if (it.hasNext()) {
            throw new XsltDynamicError("XPTY0004", "Node argument to unparsed-entity function must be a single node");
        }
        if (item instanceof StreamedNodeItem sni) {
            return (sni.streamContext() != null && sni.streamContext().cursor() != null)
                    ? sni.streamContext().cursor().getDtdMetadata() : null;
        }
        if (!(item instanceof NodeItem ni)) {
            throw new XsltDynamicError("XPTY0004", "Argument to unparsed-entity function must be a node");
        }
        NodeStore store = ni.nodeStore();
        int root = getDocRootNodeId(store, ni.nodeId());
        if (store.getNodeKind(root) != NodeKind.DOCUMENT) {
            throw new XsltDynamicError(errCode, "Root node of context tree is not a document node");
        }
        return store.getDtdMetadata();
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

    // --- Delegations to extracted function modules ---

    public static Sequence copyOf(Sequence seq) { return NodeCopyAndSnapshotFunctions.copyOf(seq); }
    public static NodeItem copyStreamedNode(StreamedNodeItem sni) { return NodeCopyAndSnapshotFunctions.copyStreamedNode(sni); }
    public static NodeItem deepCopyNode(NodeItem ni) { return NodeCopyAndSnapshotFunctions.deepCopyNode(ni); }
    public static Sequence snapshot(Sequence seq) { return NodeCopyAndSnapshotFunctions.snapshot(seq); }
    public static NodeItem snapshotNode(NodeItem ni) { return NodeCopyAndSnapshotFunctions.snapshotNode(ni); }

    public static Sequence containsToken(Sequence input, Sequence tokenSeq, Sequence collationSeq) { return UriCollectionAndMiscFunctions.containsToken(input, tokenSeq, collationSeq); }
    public static Sequence collationKey(Sequence keySeq, Sequence collationSeq) { return UriCollectionAndMiscFunctions.collationKey(keySeq, collationSeq); }
    public static Sequence randomNumberGenerator(Sequence seedSeq) { return UriCollectionAndMiscFunctions.randomNumberGenerator(seedSeq); }
    public static Sequence environmentVariable(Sequence nameSeq) { return UriCollectionAndMiscFunctions.environmentVariable(nameSeq); }
    public static Sequence availableEnvironmentVariables() { return UriCollectionAndMiscFunctions.availableEnvironmentVariables(); }
    public static Sequence remove(Sequence target, Sequence posSeq) { return UriCollectionAndMiscFunctions.remove(target, posSeq); }
    public static Sequence insertBefore(Sequence target, Sequence posSeq, Sequence inserts) { return UriCollectionAndMiscFunctions.insertBefore(target, posSeq, inserts); }
    public static Sequence resolveUri(Sequence relSeq, Sequence baseSeq) { return UriCollectionAndMiscFunctions.resolveUri(relSeq, baseSeq); }
    public static Sequence encodeForUri(Sequence uriSeq) { return UriCollectionAndMiscFunctions.encodeForUri(uriSeq); }
    public static Sequence iriToUri(Sequence uriSeq) { return UriCollectionAndMiscFunctions.iriToUri(uriSeq); }
    public static Sequence escapeHtmlUri(Sequence uriSeq) { return UriCollectionAndMiscFunctions.escapeHtmlUri(uriSeq); }
    public static Sequence parseXml(Sequence arg) { return UriCollectionAndMiscFunctions.parseXml(arg); }
    public static Sequence codepointEqual(Sequence seq1, Sequence seq2) { return UriCollectionAndMiscFunctions.codepointEqual(seq1, seq2); }
    public static Sequence normalizeUnicode(Sequence strSeq, Sequence formSeq) { return UriCollectionAndMiscFunctions.normalizeUnicode(strSeq, formSeq); }
    public static Sequence trace(Sequence value, Sequence label) { return UriCollectionAndMiscFunctions.trace(value, label); }
    public static Sequence collection() { return UriCollectionAndMiscFunctions.collection(); }
    public static Sequence collection(Sequence uriSeq) { return UriCollectionAndMiscFunctions.collection(uriSeq); }
    public static Sequence uriCollection() { return UriCollectionAndMiscFunctions.uriCollection(); }
    public static Sequence uriCollection(Sequence uriSeq) { return UriCollectionAndMiscFunctions.uriCollection(uriSeq); }
    public static Sequence transform(Sequence optionsSeq) { return UriCollectionAndMiscFunctions.transform(optionsSeq); }

    public static Sequence yearFromDateTime(Sequence arg) { return DateTimeComponentFunctions.yearFromDateTime(arg); }
    public static Sequence monthFromDateTime(Sequence arg) { return DateTimeComponentFunctions.monthFromDateTime(arg); }
    public static Sequence dayFromDateTime(Sequence arg) { return DateTimeComponentFunctions.dayFromDateTime(arg); }
    public static Sequence hoursFromDateTime(Sequence arg) { return DateTimeComponentFunctions.hoursFromDateTime(arg); }
    public static Sequence minutesFromDateTime(Sequence arg) { return DateTimeComponentFunctions.minutesFromDateTime(arg); }
    public static Sequence secondsFromDateTime(Sequence arg) { return DateTimeComponentFunctions.secondsFromDateTime(arg); }
    public static Sequence timezoneFromDateTime(Sequence arg) { return DateTimeComponentFunctions.timezoneFromDateTime(arg); }
    public static Sequence yearFromDate(Sequence arg) { return DateTimeComponentFunctions.yearFromDate(arg); }
    public static Sequence monthFromDate(Sequence arg) { return DateTimeComponentFunctions.monthFromDate(arg); }
    public static Sequence dayFromDate(Sequence arg) { return DateTimeComponentFunctions.dayFromDate(arg); }
    public static Sequence timezoneFromDate(Sequence arg) { return DateTimeComponentFunctions.timezoneFromDate(arg); }
    public static Sequence hoursFromTime(Sequence arg) { return DateTimeComponentFunctions.hoursFromTime(arg); }
    public static Sequence minutesFromTime(Sequence arg) { return DateTimeComponentFunctions.minutesFromTime(arg); }
    public static Sequence secondsFromTime(Sequence arg) { return DateTimeComponentFunctions.secondsFromTime(arg); }
    public static Sequence timezoneFromTime(Sequence arg) { return DateTimeComponentFunctions.timezoneFromTime(arg); }
    public static Sequence yearsFromDuration(Sequence arg) { return DateTimeComponentFunctions.yearsFromDuration(arg); }
    public static Sequence monthsFromDuration(Sequence arg) { return DateTimeComponentFunctions.monthsFromDuration(arg); }
    public static Sequence daysFromDuration(Sequence arg) { return DateTimeComponentFunctions.daysFromDuration(arg); }
    public static Sequence hoursFromDuration(Sequence arg) { return DateTimeComponentFunctions.hoursFromDuration(arg); }
    public static Sequence minutesFromDuration(Sequence arg) { return DateTimeComponentFunctions.minutesFromDuration(arg); }
    public static Sequence secondsFromDuration(Sequence arg) { return DateTimeComponentFunctions.secondsFromDuration(arg); }
}
