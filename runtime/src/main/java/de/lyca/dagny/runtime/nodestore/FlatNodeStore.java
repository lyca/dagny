// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import de.lyca.dagny.runtime.axis.NodeFilter;
import de.lyca.dagny.runtime.error.SourceLocation;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;

/**
 * High-performance Struct-of-Arrays (SoA) implementation of {@link NodeStore}.
 * Stores topology, metadata, and string offsets in primitive flat arrays.
 */
public final class FlatNodeStore implements NodeStore {

    public static final int VIRTUAL_NS_BIT = NodeStore.VIRTUAL_NS_BIT;

    private static final VarHandle CACHE_VH;

    static {
        try {
            CACHE_VH = MethodHandles.lookup().findVarHandle(
                    FlatNodeStore.class, "virtualNsCache", VirtualNamespaceCache.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final int[] parent;
    private final int[] prevSibling;
    private final int[] firstAttribute;
    private final byte[] nodeKind;
    private final int[] nameCode;
    private final int[] textOffset;
    private final int[] subtreeEnd;

    // SoA Namespace storage
    private final int[] nsDeclStart;
    private final int[] nsDeclCount;
    private final int[] nsPrefixCodes;
    private final int[] nsUriCodes;

    // Optional Source Location Tracking (line and column per node ID)
    private final int[] lineNumbers;
    private final int[] columnNumbers;

    // Lock-free lazy virtual namespace cache
    private volatile VirtualNamespaceCache virtualNsCache;

    private final BitSet cdataNodes;
    private final char[] textBuffer;
    private final NamePool namePool;
    private final int nodeCount;
    private final String documentUri;
    private final String baseUri;
    private final Map<Integer, String> entityBaseUris;
    private final DtdMetadata dtdMetadata;
    // Document IDs are issued from VirtualNamespaceCache.NEXT_DOCUMENT_ID for global uniqueness across NodeStore backends.
    private static final int[] SINGLE_NULL_NODE_ARRAY = { NULL_NODE };
    private static final int[] SINGLE_ZERO_ARRAY = { 0 };
    private static final int[] DOUBLE_ZERO_ARRAY = { 0, 0 };
    static final int[] EMPTY_INT_ARRAY = new int[0];
    static final char[] EMPTY_CHAR_ARRAY = new char[0];
    private static final byte[] SINGLE_KIND_TEXT = { NodeKind.TEXT };
    private static final byte[] SINGLE_KIND_ATTRIBUTE = { NodeKind.ATTRIBUTE };
    private static final byte[] SINGLE_KIND_NAMESPACE = { NodeKind.NAMESPACE };
    private static final byte[] SINGLE_KIND_COMMENT = { NodeKind.COMMENT };
    private static final byte[] SINGLE_KIND_PI = { NodeKind.PROCESSING_INSTRUCTION };
    private final long documentId;

    public FlatNodeStore(int[] parent, int[] prevSibling, int[] firstAttribute, byte[] nodeKind,
            int[] nameCode, int[] textOffset, int[] subtreeEnd, int[] nsDeclStart, int[] nsDeclCount,
            int[] nsPrefixCodes, int[] nsUriCodes, char[] textBuffer, NamePool namePool, int nodeCount) {
        this(parent, prevSibling, firstAttribute, nodeKind, nameCode, textOffset, subtreeEnd,
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes, textBuffer, namePool, nodeCount, null, null, null, null, null, null, null);
    }

    public FlatNodeStore(int[] parent, int[] prevSibling, int[] firstAttribute, byte[] nodeKind,
            int[] nameCode, int[] textOffset, int[] subtreeEnd, int[] nsDeclStart, int[] nsDeclCount,
            int[] nsPrefixCodes, int[] nsUriCodes, char[] textBuffer, NamePool namePool, int nodeCount, String documentUri) {
        this(parent, prevSibling, firstAttribute, nodeKind, nameCode, textOffset, subtreeEnd,
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes, textBuffer, namePool, nodeCount, documentUri, documentUri, null, null, null, null, null);
    }

    public FlatNodeStore(int[] parent, int[] prevSibling, int[] firstAttribute, byte[] nodeKind,
            int[] nameCode, int[] textOffset, int[] subtreeEnd, int[] nsDeclStart, int[] nsDeclCount,
            int[] nsPrefixCodes, int[] nsUriCodes, char[] textBuffer, NamePool namePool, int nodeCount,
            String documentUri, String baseUri) {
        this(parent, prevSibling, firstAttribute, nodeKind, nameCode, textOffset, subtreeEnd,
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes, textBuffer, namePool, nodeCount, documentUri, baseUri, null, null, null, null, null);
    }

    public FlatNodeStore(int[] parent, int[] prevSibling, int[] firstAttribute, byte[] nodeKind,
            int[] nameCode, int[] textOffset, int[] subtreeEnd, int[] nsDeclStart, int[] nsDeclCount,
            int[] nsPrefixCodes, int[] nsUriCodes, char[] textBuffer, NamePool namePool, int nodeCount,
            String documentUri, String baseUri, int[] lineNumbers, int[] columnNumbers) {
        this(parent, prevSibling, firstAttribute, nodeKind, nameCode, textOffset, subtreeEnd,
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes, textBuffer, namePool, nodeCount, documentUri, baseUri, lineNumbers, columnNumbers, null, null, null);
    }

    public FlatNodeStore(int[] parent, int[] prevSibling, int[] firstAttribute, byte[] nodeKind,
            int[] nameCode, int[] textOffset, int[] subtreeEnd, int[] nsDeclStart, int[] nsDeclCount,
            int[] nsPrefixCodes, int[] nsUriCodes, char[] textBuffer, NamePool namePool, int nodeCount,
            String documentUri, String baseUri, int[] lineNumbers, int[] columnNumbers, BitSet cdataNodes) {
        this(parent, prevSibling, firstAttribute, nodeKind, nameCode, textOffset, subtreeEnd,
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes, textBuffer, namePool, nodeCount,
                documentUri, baseUri, lineNumbers, columnNumbers, cdataNodes, null, null);
    }

    public FlatNodeStore(int[] parent, int[] prevSibling, int[] firstAttribute, byte[] nodeKind,
            int[] nameCode, int[] textOffset, int[] subtreeEnd, int[] nsDeclStart, int[] nsDeclCount,
            int[] nsPrefixCodes, int[] nsUriCodes, char[] textBuffer, NamePool namePool, int nodeCount,
            String documentUri, String baseUri, int[] lineNumbers, int[] columnNumbers, BitSet cdataNodes,
            Map<Integer, String> entityBaseUris, DtdMetadata dtdMetadata) {
        this.parent = Objects.requireNonNull(parent);
        this.prevSibling = Objects.requireNonNull(prevSibling);
        this.firstAttribute = Objects.requireNonNull(firstAttribute);
        this.nodeKind = Objects.requireNonNull(nodeKind);
        this.nameCode = Objects.requireNonNull(nameCode);
        this.textOffset = Objects.requireNonNull(textOffset);
        this.subtreeEnd = Objects.requireNonNull(subtreeEnd);
        this.nsDeclStart = nsDeclStart != null ? nsDeclStart : EMPTY_INT_ARRAY;
        this.nsDeclCount = nsDeclCount != null ? nsDeclCount : EMPTY_INT_ARRAY;
        this.nsPrefixCodes = nsPrefixCodes != null ? nsPrefixCodes : EMPTY_INT_ARRAY;
        this.nsUriCodes = nsUriCodes != null ? nsUriCodes : EMPTY_INT_ARRAY;
        this.textBuffer = textBuffer;
        this.namePool = Objects.requireNonNull(namePool);
        this.nodeCount = nodeCount;
        this.documentUri = documentUri;
        this.baseUri = baseUri;
        this.lineNumbers = lineNumbers;
        this.columnNumbers = columnNumbers;
        this.cdataNodes = cdataNodes;
        this.entityBaseUris = (entityBaseUris == null || entityBaseUris.isEmpty()) ? Map.of() : Map.copyOf(entityBaseUris);
        this.dtdMetadata = dtdMetadata;
        this.documentId = VirtualNamespaceCache.NEXT_DOCUMENT_ID.getAndIncrement();
    }

    public static boolean isVirtualNamespace(int nodeId) {
        return NodeStore.isVirtualNamespace(nodeId);
    }

    private VirtualNamespaceCache getOrCreateCache() {
        VirtualNamespaceCache cache = (VirtualNamespaceCache) CACHE_VH.getAcquire(this);
        if (cache != null) {
            return cache;
        }
        VirtualNamespaceCache.NsBacking backing = new VirtualNamespaceCache.NsBacking() {
            @Override public int nodeCount() { return nodeCount; }
            @Override public byte nodeKind(int nodeId) { return nodeKind[nodeId]; }
            @Override public int parent(int nodeId) { return parent[nodeId]; }
            @Override public int nsDeclStart(int elemId) { return nsDeclStart.length == 0 ? -1 : nsDeclStart[elemId]; }
            @Override public int nsDeclCount(int elemId) { return nsDeclCount.length == 0 ? 0 : nsDeclCount[elemId]; }
            @Override public int nsPrefixCode(int declIdx) { return nsPrefixCodes[declIdx]; }
            @Override public int nsUriCode(int declIdx) { return nsUriCodes[declIdx]; }
        };
        VirtualNamespaceCache fresh = new VirtualNamespaceCache(backing, namePool);
        if (CACHE_VH.compareAndSet(this, null, fresh)) {
            return fresh;
        }
        return (VirtualNamespaceCache) CACHE_VH.getAcquire(this);
    }

    private VirtualNamespaceCache requireCache(int virtualId) {
        VirtualNamespaceCache cache = (VirtualNamespaceCache) CACHE_VH.getAcquire(this);
        if (cache == null) {
            throw new IndexOutOfBoundsException("virtual nsIndex: " + (virtualId & ~VIRTUAL_NS_BIT) + ", total: 0");
        }
        return cache;
    }

    private int getVirtualNsParent(int virtualId) {
        return requireCache(virtualId).getParent(virtualId);
    }

    private int getVirtualNsPrefixCode(int virtualId) {
        return requireCache(virtualId).getPrefixCode(virtualId);
    }

    private int getVirtualNsUriCode(int virtualId) {
        return requireCache(virtualId).getUriCode(virtualId);
    }

    private int getVirtualNsNameCode(int virtualId) {
        return requireCache(virtualId).getNameCode(virtualId);
    }

    private String getVirtualNsUri(int virtualId) {
        int uCode = getVirtualNsUriCode(virtualId);
        String uri = namePool.getUriByCode(uCode);
        return uri != null ? uri : "";
    }

    @Override
    public void iterateNamespaces(int elemId, NodeFilter filter, IntConsumer consumer) {
        if (elemId < 0 || elemId >= nodeCount || nodeKind[elemId] != NodeKind.ELEMENT) {
            return;
        }
        int[] nsNodes = getOrCreateCache().getOrCreate(elemId);
        for (int id : nsNodes) {
            if (filter.test(this, id)) {
                consumer.accept(id);
            }
        }
    }

    @Override
    public void iterateNamespaces(int elemId, IntConsumer consumer) {
        if (elemId < 0 || elemId >= nodeCount || nodeKind[elemId] != NodeKind.ELEMENT) {
            return;
        }
        int[] nsNodes = getOrCreateCache().getOrCreate(elemId);
        for (int id : nsNodes) {
            consumer.accept(id);
        }
    }

    @Override
    public String getDocumentUri() {
        return documentUri;
    }

    @Override
    public String getBaseUri(int nodeId) {
        return NodeStoreBaseUriHelper.getBaseUri(this, namePool, documentUri, baseUri, entityBaseUris, nodeId);
    }

    public static String resolveUriString(String baseUri, String relativeUri) {
        if (relativeUri == null || relativeUri.isEmpty()) {
            return baseUri != null ? baseUri : "";
        }
        if (baseUri == null || baseUri.isEmpty()) {
            return relativeUri;
        }
        try {
            java.net.URI rel = new java.net.URI(relativeUri);
            if (rel.isAbsolute()) {
                return rel.toString();
            }
            java.net.URI base = new java.net.URI(baseUri);
            return base.resolve(rel).toString();
        } catch (Exception e) {
            try {
                return java.net.URI.create(baseUri.replace(" ", "%20")).resolve(relativeUri.replace(" ", "%20")).toString();
            } catch (Exception ignored) {
                return relativeUri;
            }
        }
    }

    @Override
    public long documentId() {
        return documentId;
    }

    public static FlatNodeStoreBuilder builder() {
        return new FlatNodeStoreBuilder(NamePool.getDefault());
    }

    public static FlatNodeStoreBuilder builder(NamePool namePool) {
        return new FlatNodeStoreBuilder(namePool);
    }

    /**
     * Creates an immutable single-node {@link FlatNodeStore} for a root text, attribute,
     * namespace, comment, or processing-instruction node without allocating a builder.
     */
    public static FlatNodeStore singleRootNode(NamePool namePool, byte kind, int nameCode, CharSequence text) {
        NamePool resolvedPool = namePool != null ? namePool : NamePool.getDefault();
        byte[] kindArr = switch (kind) {
            case NodeKind.TEXT -> SINGLE_KIND_TEXT;
            case NodeKind.ATTRIBUTE -> SINGLE_KIND_ATTRIBUTE;
            case NodeKind.NAMESPACE -> SINGLE_KIND_NAMESPACE;
            case NodeKind.COMMENT -> SINGLE_KIND_COMMENT;
            case NodeKind.PROCESSING_INSTRUCTION -> SINGLE_KIND_PI;
            default -> new byte[] { kind };
        };
        int[] nameArr = (nameCode == NamePool.NULL_NAME) ? SINGLE_NULL_NODE_ARRAY : new int[] { nameCode };
        int len = text != null ? text.length() : 0;
        int[] offsets = len == 0 ? DOUBLE_ZERO_ARRAY : new int[] { 0, len };
        char[] buf = null;
        if (len > 0) {
            buf = (text instanceof String s) ? s.toCharArray() : text.toString().toCharArray();
        }
        return new FlatNodeStore(
                SINGLE_NULL_NODE_ARRAY, SINGLE_NULL_NODE_ARRAY, SINGLE_NULL_NODE_ARRAY,
                kindArr, nameArr, offsets, SINGLE_ZERO_ARRAY,
                EMPTY_INT_ARRAY, EMPTY_INT_ARRAY, EMPTY_INT_ARRAY, EMPTY_INT_ARRAY,
                buf, resolvedPool, 1
        );
    }

    @Override
    public int getDocumentNode() {
        return (nodeCount > 0 && nodeKind[0] == NodeKind.DOCUMENT) ? 0 : -1;
    }

    @Override
    public int getFirstChild(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return NULL_NODE;
        }
        checkNodeId(nodeId);
        if (subtreeEnd[nodeId] == nodeId) {
            return NULL_NODE;
        }
        byte kind = nodeKind[nodeId];
        if (kind != NodeKind.ELEMENT && kind != NodeKind.DOCUMENT) {
            return NULL_NODE;
        }
        int cand;
        int firstAttr = firstAttribute[nodeId];
        if (firstAttr != NULL_NODE) {
            cand = firstAttr;
            while (cand < nodeCount && parent[cand] == nodeId && nodeKind[cand] == NodeKind.ATTRIBUTE) {
                cand++;
            }
        } else {
            cand = nodeId + 1;
        }
        if (cand < nodeCount && parent[cand] == nodeId) {
            return cand;
        }
        return NULL_NODE;
    }

    @Override
    public int getNextSibling(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return NULL_NODE;
        }
        checkNodeId(nodeId);
        if (nodeKind[nodeId] == NodeKind.ATTRIBUTE) {
            return NULL_NODE;
        }
        int p = parent[nodeId];
        if (p == NULL_NODE) {
            return NULL_NODE;
        }
        int cand = subtreeEnd[nodeId] + 1;
        if (cand < nodeCount && parent[cand] == p && nodeKind[cand] != NodeKind.ATTRIBUTE) {
            return cand;
        }
        return NULL_NODE;
    }

    @Override
    public int getPrevSibling(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return NULL_NODE;
        }
        checkNodeId(nodeId);
        if (nodeKind[nodeId] == NodeKind.ATTRIBUTE) {
            return NULL_NODE;
        }
        return prevSibling[nodeId];
    }

    @Override
    public int getParent(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return getVirtualNsParent(nodeId);
        }
        checkNodeId(nodeId);
        return parent[nodeId];
    }

    @Override
    public int getFirstAttribute(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return NULL_NODE;
        }
        checkNodeId(nodeId);
        return firstAttribute[nodeId];
    }

    @Override
    public int getNextAttribute(int attrId) {
        if (isVirtualNamespace(attrId)) {
            return NULL_NODE;
        }
        checkNodeId(attrId);
        if (nodeKind[attrId] != NodeKind.ATTRIBUTE) {
            return NULL_NODE;
        }
        int next = attrId + 1;
        if (next < nodeCount && parent[next] == parent[attrId] && nodeKind[next] == NodeKind.ATTRIBUTE) {
            return next;
        }
        return NULL_NODE;
    }

    @Override
    public byte getNodeKind(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return NodeKind.NAMESPACE;
        }
        checkNodeId(nodeId);
        return nodeKind[nodeId];
    }

    @Override
    public int getNameCode(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return getVirtualNsNameCode(nodeId);
        }
        checkNodeId(nodeId);
        return nameCode[nodeId];
    }

    @Override
    public int getLocalNameCode(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return namePool.getLocalNameCode(getNameCode(nodeId));
        }
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getLocalNameCode(code) : -1;
    }

    @Override
    public int getUriCode(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return NamePool.URI_NONE;
        }
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getUriCode(code) : -1;
    }

    @Override
    public int getFingerprint(int nodeId) {
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getFingerprint(code) : -1;
    }

    @Override
    public String getLocalName(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            int pCode = getVirtualNsPrefixCode(nodeId);
            String prefix = namePool.getPrefixByCode(pCode);
            return prefix != null ? prefix : "";
        }
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getLocalName(code) : null;
    }

    @Override
    public String getPrefix(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return "";
        }
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getPrefix(code) : null;
    }

    @Override
    public String getUri(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return "";
        }
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getUri(code) : null;
    }

    @Override
    public String getQName(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return getLocalName(nodeId);
        }
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getQName(code) : null;
    }

    @Override public NamePool getNamePool() { return namePool; }
    public int[] getTextOffset() { return textOffset; }
    public int[] getNsDeclStart() { return nsDeclStart; }
    public int[] getNsDeclCount() { return nsDeclCount; }
    public int[] getNsPrefixCodes() { return nsPrefixCodes; }
    public int[] getNsUriCodes() { return nsUriCodes; }
    @Override public boolean isCdata(int nodeId) { return cdataNodes != null && nodeId >= 0 && cdataNodes.get(nodeId); }

    public int getNsDeclStart(int elemId) {
        if (isVirtualNamespace(elemId)) return -1;
        checkNodeId(elemId);
        return nsDeclStart.length == 0 ? -1 : nsDeclStart[elemId];
    }

    public int getNsDeclCount(int elemId) {
        if (isVirtualNamespace(elemId)) return 0;
        checkNodeId(elemId);
        return nsDeclCount.length == 0 ? 0 : nsDeclCount[elemId];
    }

    @Override
    public boolean hasDeclaredNamespaces(int elemId) {
        return elemId >= 0 && !isVirtualNamespace(elemId) && elemId < nodeCount
                && nsPrefixCodes.length > 0 && nsDeclCount.length > 0
                && nodeKind[elemId] == NodeKind.ELEMENT && nsDeclCount[elemId] > 0;
    }

    @Override
    public void forEachDeclaredNamespace(int elemId, BiConsumer<String, String> consumer) {
        if (elemId < 0 || isVirtualNamespace(elemId) || elemId >= nodeCount
                || nsPrefixCodes.length == 0 || nsDeclCount.length == 0
                || nodeKind[elemId] != NodeKind.ELEMENT) return;
        int count = nsDeclCount[elemId];
        if (count <= 0) return;
        int start = nsDeclStart[elemId];
        for (int i = start, end = start + count; i < end; i++) {
            int pCode = nsPrefixCodes[i];
            boolean dup = false;
            for (int j = start; j < i; j++) {
                if (nsPrefixCodes[j] == pCode) { dup = true; break; }
            }
            if (dup) continue;
            String prefix = namePool.getPrefixByCode(pCode);
            String uri = namePool.getUriByCode(nsUriCodes[i]);
            consumer.accept(prefix != null ? prefix : "", uri != null ? uri : "");
        }
    }

    @Override
    public String lookupNamespaceUri(int nodeId, String prefix) {
        if (nodeId < 0 || isVirtualNamespace(nodeId) || nodeId >= nodeCount
                || nsPrefixCodes.length == 0 || nsDeclCount.length == 0) return null;
        int targetCode = namePool.findPrefixCode(prefix != null ? prefix : "");
        if (targetCode < 0) return null;
        for (int curr = nodeId; curr != NULL_NODE; curr = parent[curr]) {
            if (nodeKind[curr] == NodeKind.ELEMENT && nsDeclCount[curr] > 0) {
                int start = nsDeclStart[curr];
                for (int i = start, end = start + nsDeclCount[curr]; i < end; i++) {
                    if (nsPrefixCodes[i] == targetCode) {
                        String uri = namePool.getUriByCode(nsUriCodes[i]);
                        return uri != null ? uri : "";
                    }
                }
            }
        }
        return null;
    }

    @Override
    public Map<String, String> getInScopeNamespaces(int nodeId) {
        if (nodeId == NULL_NODE || nodeId < 0 || isVirtualNamespace(nodeId) || nodeId >= nodeCount
                || nsPrefixCodes.length == 0 || nsDeclCount.length == 0) {
            return Map.of();
        }
        Map<String, String> inScope = null;
        int curr = nodeId;
        while (curr != NULL_NODE) {
            if (nodeKind[curr] == NodeKind.ELEMENT) {
                int count = nsDeclCount[curr];
                if (count > 0) {
                    if (inScope == null) {
                        inScope = new HashMap<>();
                    }
                    int start = nsDeclStart[curr];
                    int end = start + count;
                    for (int i = start; i < end; i++) {
                        int prefixCode = nsPrefixCodes[i];
                        int uriCode = nsUriCodes[i];
                        String prefix = namePool.getPrefixByCode(prefixCode);
                        String uri = namePool.getUriByCode(uriCode);
                        inScope.putIfAbsent(prefix != null ? prefix : "", uri != null ? uri : "");
                    }
                }
            }
            curr = parent[curr];
        }
        return inScope != null ? inScope : Map.of();
    }

    @Override
    public CharSequence getRawValue(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return getVirtualNsUri(nodeId);
        }
        checkNodeId(nodeId);
        byte kind = nodeKind[nodeId];
        if (kind == NodeKind.TEXT || kind == NodeKind.ATTRIBUTE || kind == NodeKind.COMMENT || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
            int off = textOffset[nodeId];
            int len = textOffset[nodeId + 1] - off;
            if (len == 0) {
                return CharSequenceSlice.EMPTY;
            }
            if (textBuffer != null) {
                return new CharSequenceSlice(textBuffer, off, len);
            }
            return "";
        } else if (kind == NodeKind.ELEMENT || kind == NodeKind.DOCUMENT) {
            StringBuilder sb = new StringBuilder();
            try {
                writeStringValue(nodeId, sb);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            return sb.toString();
        }
        return "";
    }

    @Override
    public String getStringValue(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return getVirtualNsUri(nodeId);
        }
        checkNodeId(nodeId);
        byte kind = nodeKind[nodeId];
        if (kind == NodeKind.TEXT || kind == NodeKind.ATTRIBUTE || kind == NodeKind.COMMENT
                || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
            return sliceString(nodeId);
        }
        if (kind == NodeKind.ELEMENT) {
            int end = subtreeEnd[nodeId];
            if (end == nodeId || (nodeKind[end] == NodeKind.ATTRIBUTE && parent[end] == nodeId)) {
                return "";
            }
            if (nodeKind[end] == NodeKind.TEXT && parent[end] == nodeId
                    && (end - 1 == nodeId || (nodeKind[end - 1] == NodeKind.ATTRIBUTE && parent[end - 1] == nodeId))) {
                return sliceString(end);
            }
        }
        return NodeStore.super.getStringValue(nodeId);
    }

    private String sliceString(int id) {
        int off = textOffset[id];
        int len = textOffset[id + 1] - off;
        return (len == 0 || textBuffer == null) ? "" : new String(textBuffer, off, len);
    }

    /** Returns the direct TEXT/ATTRIBUTE node ID (or sole TEXT child of an ELEMENT), or {@link #NULL_NODE}. */
    public int directTextNodeId(int nodeId) {
        if (isVirtualNamespace(nodeId) || nodeId < 0 || nodeId >= nodeCount) return NULL_NODE;
        byte kind = nodeKind[nodeId];
        if (kind == NodeKind.TEXT || kind == NodeKind.ATTRIBUTE) return nodeId;
        if (kind == NodeKind.ELEMENT) {
            int end = subtreeEnd[nodeId];
            if (end > nodeId && nodeKind[end] == NodeKind.TEXT && parent[end] == nodeId
                    && (end - 1 == nodeId || (nodeKind[end - 1] == NodeKind.ATTRIBUTE && parent[end - 1] == nodeId))) {
                return end;
            }
        }
        return NULL_NODE;
    }

    @Override
    public int copyRawValue(int nodeId, int srcOffset, char[] dst, int dstOffset, int maxLen) {
        Objects.requireNonNull(dst, "dst must not be null");
        if (srcOffset < 0) {
            throw new IndexOutOfBoundsException("srcOffset: " + srcOffset);
        }
        Objects.checkFromIndexSize(dstOffset, maxLen, dst.length);
        if (nodeId >= 0 && nodeId < nodeCount) {
            byte kind = nodeKind[nodeId];
            if (kind >= NodeKind.ATTRIBUTE && kind <= NodeKind.NAMESPACE) {
                int off = textOffset[nodeId];
                int len = textOffset[nodeId + 1] - off;
                if (len <= srcOffset || maxLen == 0 || textBuffer == null) {
                    return 0;
                }
                int n = Math.min(maxLen, len - srcOffset);
                System.arraycopy(textBuffer, off + srcOffset, dst, dstOffset, n);
                return n;
            }
        }
        return NodeStore.super.copyRawValue(nodeId, srcOffset, dst, dstOffset, maxLen);
    }

    @Override
    public void writeStringValue(int nodeId, Appendable out) throws IOException {
        if (isVirtualNamespace(nodeId)) {
            String uri = getVirtualNsUri(nodeId);
            if (!uri.isEmpty()) {
                out.append(uri);
            }
            return;
        }
        checkNodeId(nodeId);
        byte kind = nodeKind[nodeId];
        if (kind == NodeKind.TEXT || kind == NodeKind.ATTRIBUTE || kind == NodeKind.COMMENT || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
            writeDirectValue(nodeId, out);
        } else if (kind == NodeKind.ELEMENT || kind == NodeKind.DOCUMENT) {
            int end = subtreeEnd[nodeId];
            for (int i = nodeId + 1; i <= end; i++) {
                if (nodeKind[i] == NodeKind.TEXT) {
                    writeDirectValue(i, out);
                }
            }
        }
    }

    private void writeDirectValue(int nodeId, Appendable out) throws IOException {
        int off = textOffset[nodeId];
        int len = textOffset[nodeId + 1] - off;
        if (len == 0) return;
        if (textBuffer != null) {
            if (out instanceof StringBuilder sb) {
                sb.append(textBuffer, off, len);
            } else if (out instanceof java.io.Writer w) {
                w.write(textBuffer, off, len);
            } else {
                for (int i = 0; i < len; i++) {
                    out.append(textBuffer[off + i]);
                }
            }
        }
    }

    @Override
    public int compareDocumentOrder(int node1, int node2) {
        if (node1 == node2) {
            return 0;
        }
        boolean v1 = isVirtualNamespace(node1);
        boolean v2 = isVirtualNamespace(node2);

        if (!v1 && !v2) {
            checkNodeId(node1);
            checkNodeId(node2);
            return Integer.compare(node1, node2);
        }

        if (v1 && v2) {
            int p1 = getParent(node1);
            int p2 = getParent(node2);
            if (p1 != p2) {
                return compareDocumentOrder(p1, p2);
            }
            return Integer.compare(node1, node2);
        }

        if (v1) {
            int p1 = getParent(node1);
            if (p1 == node2) {
                // Element precedes its namespace nodes in document order
                return 1;
            }
            checkNodeId(node2);
            if (parent[node2] == p1 && nodeKind[node2] == NodeKind.ATTRIBUTE) {
                // Namespace nodes precede attributes of the same element
                return -1;
            }
            return Integer.compare(p1, node2);
        } else {
            return -compareDocumentOrder(node2, node1);
        }
    }

    @Override
    public int getSubtreeEnd(int nodeId) {
        if (isVirtualNamespace(nodeId)) {
            return nodeId;
        }
        checkNodeId(nodeId);
        return subtreeEnd[nodeId];
    }

    @Override
    public int nodeCount() {
        return nodeCount;
    }

    public char[] getTextBuffer() { return textBuffer; } public boolean hasSourceLocations() { return lineNumbers != null && columnNumbers != null; } public int[] getLineNumbers() { return lineNumbers; } public int[] getColumnNumbers() { return columnNumbers; }
    @Override public DtdMetadata getDtdMetadata() { return dtdMetadata; }

    @Override
    public int getLineNumber(int nodeId) {
        if (nodeId == NULL_NODE || nodeId < 0) {
            return -1;
        }
        if (isVirtualNamespace(nodeId)) {
            int p = getParent(nodeId);
            return p != NULL_NODE ? getLineNumber(p) : -1;
        }
        if (lineNumbers == null || nodeId >= nodeCount) {
            return -1;
        }
        return lineNumbers[nodeId];
    }

    @Override
    public int getColumnNumber(int nodeId) {
        if (nodeId == NULL_NODE || nodeId < 0) {
            return -1;
        }
        if (isVirtualNamespace(nodeId)) {
            int p = getParent(nodeId);
            return p != NULL_NODE ? getColumnNumber(p) : -1;
        }
        if (columnNumbers == null || nodeId >= nodeCount) {
            return -1;
        }
        return columnNumbers[nodeId];
    }

    @Override
    public SourceLocation getSourceLocation(int nodeId) {
        if (nodeId == NULL_NODE || nodeId < 0) {
            return SourceLocation.UNKNOWN;
        }
        if (isVirtualNamespace(nodeId)) {
            int p = getParent(nodeId);
            return p != NULL_NODE ? getSourceLocation(p) : SourceLocation.UNKNOWN;
        }
        if (nodeId >= nodeCount) {
            return SourceLocation.UNKNOWN;
        }
        int line = lineNumbers != null ? lineNumbers[nodeId] : -1;
        int col = columnNumbers != null ? columnNumbers[nodeId] : -1;
        if (line < 0 && parent[nodeId] != NULL_NODE) {
            int p = parent[nodeId];
            if (lineNumbers != null && lineNumbers[p] >= 0) {
                line = lineNumbers[p];
                col = columnNumbers[p];
            }
        }
        int entNode = nodeKind[nodeId] == NodeKind.ELEMENT ? nodeId : parent[nodeId];
        String entUri = (!entityBaseUris.isEmpty() && entNode != NULL_NODE) ? entityBaseUris.get(entNode) : null;
        String uri = entUri != null ? entUri : (documentUri != null ? documentUri : baseUri);
        if (uri == null && line < 0 && col < 0) {
            return SourceLocation.UNKNOWN;
        }
        return SourceLocation.of(uri, line, col);
    }

    private void checkNodeId(int nodeId) {
        if (nodeId < 0 || nodeId >= nodeCount) {
            throw new IndexOutOfBoundsException("nodeId: " + nodeId + ", nodeCount: " + nodeCount);
        }
    }
}
