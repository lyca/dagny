// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import de.lyca.dagny.runtime.axis.NodeFilter;
import de.lyca.dagny.runtime.error.SourceLocation;

import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntConsumer;

/**
 * High-performance Struct-of-Arrays (SoA) implementation of {@link NodeStore}.
 * Stores topology, metadata, and string offsets in primitive flat arrays.
 */
public final class FlatNodeStore implements NodeStore {

    public static final int VIRTUAL_NS_BIT = 0x4000_0000;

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

    // Virtual namespace node state (lazily populated per element on namespace access)
    private final Object virtualNsLock = new Object();
    private volatile int[][] elemVirtualNs;
    private volatile int[] virtualNsElem;
    private volatile int[] virtualNsPrefixCode;
    private volatile int[] virtualNsUriCode;
    private volatile int[] virtualNsNameCode;
    private volatile int virtualNsTotal = 0;

    private final BitSet cdataNodes;
    private final char[] textBuffer;
    private final NamePool namePool;
    private final int nodeCount;
    private final String documentUri;
    private final String baseUri;
    private Map<Integer, String> entityBaseUris;
    private DtdMetadata dtdMetadata;
    private static final java.util.concurrent.atomic.AtomicLong DOCUMENT_ID_GENERATOR = new java.util.concurrent.atomic.AtomicLong(1);
    private static final int[] SINGLE_NULL_NODE_ARRAY = { NULL_NODE };
    private static final int[] SINGLE_ZERO_ARRAY = { 0 };
    private static final int[] DOUBLE_ZERO_ARRAY = { 0, 0 };
    private static final int[] EMPTY_INT_ARRAY = new int[0];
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
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes, textBuffer, namePool, nodeCount, null, null, null, null, null);
    }

    public FlatNodeStore(int[] parent, int[] prevSibling, int[] firstAttribute, byte[] nodeKind,
            int[] nameCode, int[] textOffset, int[] subtreeEnd, int[] nsDeclStart, int[] nsDeclCount,
            int[] nsPrefixCodes, int[] nsUriCodes, char[] textBuffer, NamePool namePool, int nodeCount, String documentUri) {
        this(parent, prevSibling, firstAttribute, nodeKind, nameCode, textOffset, subtreeEnd,
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes, textBuffer, namePool, nodeCount, documentUri, documentUri, null, null, null);
    }

    public FlatNodeStore(int[] parent, int[] prevSibling, int[] firstAttribute, byte[] nodeKind,
            int[] nameCode, int[] textOffset, int[] subtreeEnd, int[] nsDeclStart, int[] nsDeclCount,
            int[] nsPrefixCodes, int[] nsUriCodes, char[] textBuffer, NamePool namePool, int nodeCount,
            String documentUri, String baseUri) {
        this(parent, prevSibling, firstAttribute, nodeKind, nameCode, textOffset, subtreeEnd,
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes, textBuffer, namePool, nodeCount, documentUri, baseUri, null, null, null);
    }

    public FlatNodeStore(int[] parent, int[] prevSibling, int[] firstAttribute, byte[] nodeKind,
            int[] nameCode, int[] textOffset, int[] subtreeEnd, int[] nsDeclStart, int[] nsDeclCount,
            int[] nsPrefixCodes, int[] nsUriCodes, char[] textBuffer, NamePool namePool, int nodeCount,
            String documentUri, String baseUri, int[] lineNumbers, int[] columnNumbers) {
        this(parent, prevSibling, firstAttribute, nodeKind, nameCode, textOffset, subtreeEnd,
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes, textBuffer, namePool, nodeCount, documentUri, baseUri, lineNumbers, columnNumbers, null);
    }

    public FlatNodeStore(int[] parent, int[] prevSibling, int[] firstAttribute, byte[] nodeKind,
            int[] nameCode, int[] textOffset, int[] subtreeEnd, int[] nsDeclStart, int[] nsDeclCount,
            int[] nsPrefixCodes, int[] nsUriCodes, char[] textBuffer, NamePool namePool, int nodeCount,
            String documentUri, String baseUri, int[] lineNumbers, int[] columnNumbers, BitSet cdataNodes) {
        this.parent = Objects.requireNonNull(parent);
        this.prevSibling = Objects.requireNonNull(prevSibling);
        this.firstAttribute = Objects.requireNonNull(firstAttribute);
        this.nodeKind = Objects.requireNonNull(nodeKind);
        this.nameCode = Objects.requireNonNull(nameCode);
        this.textOffset = Objects.requireNonNull(textOffset);
        this.subtreeEnd = Objects.requireNonNull(subtreeEnd);
        this.nsDeclStart = Objects.requireNonNull(nsDeclStart);
        this.nsDeclCount = Objects.requireNonNull(nsDeclCount);
        this.nsPrefixCodes = Objects.requireNonNull(nsPrefixCodes);
        this.nsUriCodes = Objects.requireNonNull(nsUriCodes);
        this.textBuffer = textBuffer;
        this.namePool = Objects.requireNonNull(namePool);
        this.nodeCount = nodeCount;
        this.documentUri = documentUri;
        this.baseUri = baseUri;
        this.lineNumbers = lineNumbers;
        this.columnNumbers = columnNumbers;
        this.cdataNodes = cdataNodes;
        this.documentId = DOCUMENT_ID_GENERATOR.getAndIncrement();
    }

    public static boolean isVirtualNamespace(int nodeId) {
        return (nodeId & VIRTUAL_NS_BIT) != 0 && nodeId >= 0;
    }

    private void checkVirtualNsIndex(int nsIndex) {
        if (nsIndex < 0 || nsIndex >= virtualNsTotal) {
            throw new IndexOutOfBoundsException("virtual nsIndex: " + nsIndex + ", total: " + virtualNsTotal);
        }
    }

    private int getVirtualNsParent(int virtualId) {
        int nsIndex = virtualId & ~VIRTUAL_NS_BIT;
        checkVirtualNsIndex(nsIndex);
        return virtualNsElem[nsIndex];
    }

    private int getVirtualNsPrefixCode(int virtualId) {
        int nsIndex = virtualId & ~VIRTUAL_NS_BIT;
        checkVirtualNsIndex(nsIndex);
        return virtualNsPrefixCode[nsIndex];
    }

    private int getVirtualNsUriCode(int virtualId) {
        int nsIndex = virtualId & ~VIRTUAL_NS_BIT;
        checkVirtualNsIndex(nsIndex);
        return virtualNsUriCode[nsIndex];
    }

    private int getVirtualNsNameCode(int virtualId) {
        int nsIndex = virtualId & ~VIRTUAL_NS_BIT;
        checkVirtualNsIndex(nsIndex);
        return virtualNsNameCode[nsIndex];
    }

    private String getVirtualNsUri(int virtualId) {
        int uCode = getVirtualNsUriCode(virtualId);
        String uri = namePool.getUriByCode(uCode);
        return uri != null ? uri : "";
    }

    private void ensureVirtualNsCapacity(int required) {
        if (virtualNsElem == null) {
            int cap = Math.max(16, required);
            virtualNsElem = new int[cap];
            virtualNsPrefixCode = new int[cap];
            virtualNsUriCode = new int[cap];
            virtualNsNameCode = new int[cap];
            return;
        }
        if (required > virtualNsElem.length) {
            int newCap = Math.max(virtualNsElem.length * 2, required + 16);
            virtualNsElem = Arrays.copyOf(virtualNsElem, newCap);
            virtualNsPrefixCode = Arrays.copyOf(virtualNsPrefixCode, newCap);
            virtualNsUriCode = Arrays.copyOf(virtualNsUriCode, newCap);
            virtualNsNameCode = Arrays.copyOf(virtualNsNameCode, newCap);
        }
    }

    private int[] getOrCreateVirtualNamespaces(int elemId) {
        int[][] table = this.elemVirtualNs;
        if (table != null) {
            int[] cached = table[elemId];
            if (cached != null) {
                return cached;
            }
        }
        synchronized (virtualNsLock) {
            if (this.elemVirtualNs == null) {
                this.elemVirtualNs = new int[nodeCount][];
            }
            int[] cached = this.elemVirtualNs[elemId];
            if (cached != null) {
                return cached;
            }
            int[] computed = computeVirtualNamespaces(elemId);
            this.elemVirtualNs[elemId] = computed;
            return computed;
        }
    }

    private int[] computeVirtualNamespaces(int elemId) {
        int[] prefixBuf = new int[16];
        int[] uriBuf = new int[16];
        int count = 0;

        int curr = elemId;
        while (curr != NULL_NODE) {
            if (nodeKind[curr] == NodeKind.ELEMENT) {
                int countDecl = nsDeclCount[curr];
                if (countDecl > 0) {
                    int start = nsDeclStart[curr];
                    int end = start + countDecl;
                    for (int i = start; i < end; i++) {
                        int pCode = nsPrefixCodes[i];
                        int uCode = nsUriCodes[i];
                        boolean seen = false;
                        for (int j = 0; j < count; j++) {
                            if (prefixBuf[j] == pCode) {
                                seen = true;
                                break;
                            }
                        }
                        if (!seen) {
                            if (count == prefixBuf.length) {
                                prefixBuf = Arrays.copyOf(prefixBuf, prefixBuf.length * 2);
                                uriBuf = Arrays.copyOf(uriBuf, uriBuf.length * 2);
                            }
                            prefixBuf[count] = pCode;
                            uriBuf[count] = uCode;
                            count++;
                        }
                    }
                }
            }
            curr = parent[curr];
        }

        int xmlPrefixCode = namePool.findPrefixCode("xml");
        boolean seenXml = false;
        for (int j = 0; j < count; j++) {
            if (prefixBuf[j] == xmlPrefixCode) {
                seenXml = true;
                break;
            }
        }
        if (!seenXml) {
            if (count == prefixBuf.length) {
                prefixBuf = Arrays.copyOf(prefixBuf, prefixBuf.length * 2);
                uriBuf = Arrays.copyOf(uriBuf, uriBuf.length * 2);
            }
            prefixBuf[count] = xmlPrefixCode;
            uriBuf[count] = NamePool.URI_XML;
            count++;
        }

        int validCount = 0;
        for (int i = 0; i < count; i++) {
            int uCode = uriBuf[i];
            if (uCode != NamePool.URI_NONE) {
                String uri = namePool.getUriByCode(uCode);
                if (uri != null && !uri.isEmpty()) {
                    validCount++;
                }
            }
        }

        int[] result = new int[validCount];
        int idx = 0;
        for (int i = 0; i < count; i++) {
            int uCode = uriBuf[i];
            if (uCode != NamePool.URI_NONE) {
                String uri = namePool.getUriByCode(uCode);
                if (uri != null && !uri.isEmpty()) {
                    int pCode = prefixBuf[i];
                    String prefix = namePool.getPrefixByCode(pCode);
                    int code = namePool.findOrAllocateUnqualified(prefix != null ? prefix : "");

                    int nsIndex = virtualNsTotal++;
                    ensureVirtualNsCapacity(virtualNsTotal);
                    virtualNsElem[nsIndex] = elemId;
                    virtualNsPrefixCode[nsIndex] = pCode;
                    virtualNsUriCode[nsIndex] = uCode;
                    virtualNsNameCode[nsIndex] = code;

                    result[idx++] = VIRTUAL_NS_BIT | nsIndex;
                }
            }
        }
        return result;
    }

    @Override
    public void iterateNamespaces(int elemId, NodeFilter filter, IntConsumer consumer) {
        if (elemId < 0 || elemId >= nodeCount || nodeKind[elemId] != NodeKind.ELEMENT) {
            return;
        }
        int[] nsNodes = getOrCreateVirtualNamespaces(elemId);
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
        int[] nsNodes = getOrCreateVirtualNamespaces(elemId);
        for (int id : nsNodes) {
            consumer.accept(id);
        }
    }

    public void setEntityBaseUris(Map<Integer, String> entityBaseUris) {
        this.entityBaseUris = entityBaseUris;
    }

    @Override
    public String getDocumentUri() {
        return documentUri;
    }

    @Override
    public String getBaseUri(int nodeId) {
        if (nodeId == NULL_NODE || nodeId < 0 || isVirtualNamespace(nodeId) || nodeId >= nodeCount) {
            return null;
        }
        byte kind = nodeKind[nodeId];
        switch (kind) {
            case NodeKind.DOCUMENT -> {
                return baseUri != null ? baseUri : documentUri;
            }
            case NodeKind.NAMESPACE -> { return null; }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int p = parent[nodeId];
                if (entityBaseUris != null) {
                    String ent = entityBaseUris.get(nodeId);
                    String pEnt = (p != NULL_NODE) ? entityBaseUris.get(p) : null;
                    if (ent != null && (pEnt == null || !ent.equals(pEnt))) return ent;
                }
                return p != NULL_NODE ? getBaseUri(p) : null;
            }
            case NodeKind.ATTRIBUTE, NodeKind.TEXT, NodeKind.COMMENT -> {
                int p = parent[nodeId];
                return p != NULL_NODE ? getBaseUri(p) : null;
            }
            case NodeKind.ELEMENT -> {
                String xmlBase = getXmlBaseAttribute(nodeId);
                int p = parent[nodeId];
                String docBase = baseUri != null ? baseUri : documentUri;
                String parentBase = (p != NULL_NODE) ? getBaseUri(p) : docBase;
                if (entityBaseUris != null) {
                    String ent = entityBaseUris.get(nodeId);
                    if (ent != null) {
                        String pEnt = (p != NULL_NODE) ? entityBaseUris.get(p) : null;
                        if (!ent.equals(pEnt != null ? pEnt : docBase)) {
                            parentBase = ent;
                        }
                    }
                }
                return xmlBase != null ? resolveUriString(parentBase, xmlBase) : parentBase;
            }
            default -> {
                return baseUri != null ? baseUri : documentUri;
            }
        }
    }

    private String getXmlBaseAttribute(int elemId) {
        for (int attr = firstAttribute[elemId]; attr != NULL_NODE; attr = getNextAttribute(attr)) {
            int code = nameCode[attr];
            if (code != NamePool.NULL_NAME) {
                String local = namePool.getLocalName(code);
                String uri = namePool.getUri(code);
                if ("base".equals(local) && ("http://www.w3.org/XML/1998/namespace".equals(uri) || "xml:base".equals(namePool.getQName(code)))) {
                    CharSequence val = getRawValue(attr);
                    return val != null ? val.toString().trim() : "";
                }
            }
        }
        return null;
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
                SINGLE_ZERO_ARRAY, SINGLE_ZERO_ARRAY, EMPTY_INT_ARRAY, EMPTY_INT_ARRAY,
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

    @Override
    public NamePool getNamePool() {
        return namePool;
    }

    public int[] getTextOffset() {
        return textOffset;
    }

    public int[] getNsDeclStart() {
        return nsDeclStart;
    }

    public int[] getNsDeclCount() {
        return nsDeclCount;
    }

    public int[] getNsPrefixCodes() {
        return nsPrefixCodes;
    }

    public int[] getNsUriCodes() {
        return nsUriCodes;
    }

    public int getNsDeclStart(int elemId) {
        if (isVirtualNamespace(elemId)) {
            return -1;
        }
        checkNodeId(elemId);
        return nsDeclStart[elemId];
    }

    @Override
    public boolean isCdata(int nodeId) {
        return cdataNodes != null && nodeId >= 0 && cdataNodes.get(nodeId);
    }

    public int getNsDeclCount(int elemId) {
        if (isVirtualNamespace(elemId)) {
            return 0;
        }
        checkNodeId(elemId);
        return nsDeclCount[elemId];
    }

    @Override
    public Map<String, String> getInScopeNamespaces(int nodeId) {
        if (nodeId == NULL_NODE || nodeId < 0 || isVirtualNamespace(nodeId) || nodeId >= nodeCount || nsPrefixCodes.length == 0) {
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
        return NodeStore.super.getStringValue(nodeId);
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
    public void setDtdMetadata(DtdMetadata dtdMetadata) { this.dtdMetadata = dtdMetadata; }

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
        String entUri = (entityBaseUris != null && entNode != NULL_NODE) ? entityBaseUris.get(entNode) : null;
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
