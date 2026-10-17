package de.lyca.dagny.runtime.nodestore;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * High-performance Struct-of-Arrays (SoA) implementation of {@link NodeStore}.
 * Stores topology, metadata, and string offsets in primitive flat arrays.
 */
public final class FlatNodeStore implements NodeStore {

    private final int[] parent;
    private final int[] firstChild;
    private final int[] nextSibling;
    private final int[] prevSibling;
    private final int[] firstAttribute;
    private final int[] nextAttribute;
    private final byte[] nodeKind;
    private final int[] nameCode;
    private final int[] valueOffset;
    private final int[] valueLength;
    private final int[] subtreeEnd;

    // SoA Namespace storage
    private final int[] nsDeclStart;
    private final int[] nsDeclCount;
    private final int[] nsPrefixCodes;
    private final int[] nsUriCodes;

    private final char[] textBuffer;
    private final MemorySegment memorySegment;
    private final NamePool namePool;
    private final int nodeCount;
    private final String documentUri;
    private final String baseUri;
    private static final java.util.concurrent.atomic.AtomicLong DOCUMENT_ID_GENERATOR = new java.util.concurrent.atomic.AtomicLong(1);
    private final long documentId;

    public FlatNodeStore(
            int[] parent,
            int[] firstChild,
            int[] nextSibling,
            int[] prevSibling,
            int[] firstAttribute,
            int[] nextAttribute,
            byte[] nodeKind,
            int[] nameCode,
            int[] valueOffset,
            int[] valueLength,
            int[] subtreeEnd,
            int[] nsDeclStart,
            int[] nsDeclCount,
            int[] nsPrefixCodes,
            int[] nsUriCodes,
            char[] textBuffer,
            MemorySegment memorySegment,
            NamePool namePool,
            int nodeCount
    ) {
        this(parent, firstChild, nextSibling, prevSibling, firstAttribute, nextAttribute,
                nodeKind, nameCode, valueOffset, valueLength, subtreeEnd,
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes,
                textBuffer, memorySegment, namePool, nodeCount, null, null);
    }

    public FlatNodeStore(
            int[] parent,
            int[] firstChild,
            int[] nextSibling,
            int[] prevSibling,
            int[] firstAttribute,
            int[] nextAttribute,
            byte[] nodeKind,
            int[] nameCode,
            int[] valueOffset,
            int[] valueLength,
            int[] subtreeEnd,
            int[] nsDeclStart,
            int[] nsDeclCount,
            int[] nsPrefixCodes,
            int[] nsUriCodes,
            char[] textBuffer,
            MemorySegment memorySegment,
            NamePool namePool,
            int nodeCount,
            String documentUri
    ) {
        this(parent, firstChild, nextSibling, prevSibling, firstAttribute, nextAttribute,
                nodeKind, nameCode, valueOffset, valueLength, subtreeEnd,
                nsDeclStart, nsDeclCount, nsPrefixCodes, nsUriCodes,
                textBuffer, memorySegment, namePool, nodeCount, documentUri, documentUri);
    }

    public FlatNodeStore(
            int[] parent,
            int[] firstChild,
            int[] nextSibling,
            int[] prevSibling,
            int[] firstAttribute,
            int[] nextAttribute,
            byte[] nodeKind,
            int[] nameCode,
            int[] valueOffset,
            int[] valueLength,
            int[] subtreeEnd,
            int[] nsDeclStart,
            int[] nsDeclCount,
            int[] nsPrefixCodes,
            int[] nsUriCodes,
            char[] textBuffer,
            MemorySegment memorySegment,
            NamePool namePool,
            int nodeCount,
            String documentUri,
            String baseUri
    ) {
        this.parent = Objects.requireNonNull(parent);
        this.firstChild = Objects.requireNonNull(firstChild);
        this.nextSibling = Objects.requireNonNull(nextSibling);
        this.prevSibling = Objects.requireNonNull(prevSibling);
        this.firstAttribute = Objects.requireNonNull(firstAttribute);
        this.nextAttribute = Objects.requireNonNull(nextAttribute);
        this.nodeKind = Objects.requireNonNull(nodeKind);
        this.nameCode = Objects.requireNonNull(nameCode);
        this.valueOffset = Objects.requireNonNull(valueOffset);
        this.valueLength = Objects.requireNonNull(valueLength);
        this.subtreeEnd = Objects.requireNonNull(subtreeEnd);
        this.nsDeclStart = Objects.requireNonNull(nsDeclStart);
        this.nsDeclCount = Objects.requireNonNull(nsDeclCount);
        this.nsPrefixCodes = Objects.requireNonNull(nsPrefixCodes);
        this.nsUriCodes = Objects.requireNonNull(nsUriCodes);
        this.textBuffer = textBuffer;
        this.memorySegment = memorySegment;
        this.namePool = Objects.requireNonNull(namePool);
        this.nodeCount = nodeCount;
        this.documentUri = documentUri;
        this.baseUri = baseUri;
        this.documentId = DOCUMENT_ID_GENERATOR.getAndIncrement();
    }

    @Override
    public String getDocumentUri() {
        return documentUri;
    }

    @Override
    public String getBaseUri(int nodeId) {
        if (nodeId == NULL_NODE || nodeId < 0 || nodeId >= nodeCount) {
            return null;
        }
        byte kind = nodeKind[nodeId];
        switch (kind) {
            case NodeKind.DOCUMENT -> {
                return baseUri != null ? baseUri : documentUri;
            }
            case NodeKind.NAMESPACE -> {
                return null;
            }
            case NodeKind.ATTRIBUTE, NodeKind.TEXT, NodeKind.COMMENT, NodeKind.PROCESSING_INSTRUCTION -> {
                int p = parent[nodeId];
                if (p != NULL_NODE) {
                    return getBaseUri(p);
                }
                return null;
            }
            case NodeKind.ELEMENT -> {
                String xmlBase = getXmlBaseAttribute(nodeId);
                int p = parent[nodeId];
                String parentBase = (p != NULL_NODE) ? getBaseUri(p) : (baseUri != null ? baseUri : documentUri);
                if (xmlBase != null) {
                    return resolveUriString(parentBase, xmlBase);
                }
                return parentBase;
            }
            default -> {
                return baseUri != null ? baseUri : documentUri;
            }
        }
    }

    private String getXmlBaseAttribute(int elemId) {
        for (int attr = firstAttribute[elemId]; attr != NULL_NODE; attr = nextAttribute[attr]) {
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

    @Override
    public int getDocumentNode() {
        return (nodeCount > 0 && nodeKind[0] == NodeKind.DOCUMENT) ? 0 : -1;
    }

    @Override
    public int getFirstChild(int nodeId) {
        checkNodeId(nodeId);
        return firstChild[nodeId];
    }

    @Override
    public int getNextSibling(int nodeId) {
        checkNodeId(nodeId);
        return nextSibling[nodeId];
    }

    @Override
    public int getPrevSibling(int nodeId) {
        checkNodeId(nodeId);
        return prevSibling[nodeId];
    }

    @Override
    public int getParent(int nodeId) {
        checkNodeId(nodeId);
        return parent[nodeId];
    }

    @Override
    public int getFirstAttribute(int nodeId) {
        checkNodeId(nodeId);
        return firstAttribute[nodeId];
    }

    @Override
    public int getNextAttribute(int attrId) {
        checkNodeId(attrId);
        return nextAttribute[attrId];
    }

    @Override
    public byte getNodeKind(int nodeId) {
        checkNodeId(nodeId);
        return nodeKind[nodeId];
    }

    @Override
    public int getNameCode(int nodeId) {
        checkNodeId(nodeId);
        return nameCode[nodeId];
    }

    @Override
    public int getLocalNameCode(int nodeId) {
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getLocalNameCode(code) : -1;
    }

    @Override
    public int getUriCode(int nodeId) {
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getUriCode(code) : -1;
    }

    @Override
    public int getFingerprint(int nodeId) {
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getFingerprint(code) : -1;
    }

    @Override
    public NamePool getNamePool() {
        return namePool;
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
        checkNodeId(elemId);
        return nsDeclStart[elemId];
    }

    public int getNsDeclCount(int elemId) {
        checkNodeId(elemId);
        return nsDeclCount[elemId];
    }

    @Override
    public Map<String, String> getInScopeNamespaces(int nodeId) {
        if (nodeId == NULL_NODE || nodeId < 0 || nodeId >= nodeCount || nsPrefixCodes.length == 0) {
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
        checkNodeId(nodeId);
        byte kind = nodeKind[nodeId];
        if (kind == NodeKind.TEXT || kind == NodeKind.ATTRIBUTE || kind == NodeKind.COMMENT || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
            int len = valueLength[nodeId];
            if (len == 0) {
                return CharSequenceSlice.EMPTY;
            }
            int off = valueOffset[nodeId];
            if (textBuffer != null) {
                return new CharSequenceSlice(textBuffer, off, len);
            } else if (memorySegment != null) {
                byte[] bytes = memorySegment.asSlice(off, len).toArray(ValueLayout.JAVA_BYTE);
                return new String(bytes, StandardCharsets.UTF_8);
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
    public void writeStringValue(int nodeId, Appendable out) throws IOException {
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
        int len = valueLength[nodeId];
        if (len == 0) return;
        int off = valueOffset[nodeId];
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
        } else if (memorySegment != null) {
            byte[] bytes = memorySegment.asSlice(off, len).toArray(ValueLayout.JAVA_BYTE);
            out.append(new String(bytes, StandardCharsets.UTF_8));
        }
    }

    @Override
    public int compareDocumentOrder(int node1, int node2) {
        checkNodeId(node1);
        checkNodeId(node2);
        return Integer.compare(node1, node2);
    }

    @Override
    public int getSubtreeEnd(int nodeId) {
        checkNodeId(nodeId);
        return subtreeEnd[nodeId];
    }

    @Override
    public int nodeCount() {
        return nodeCount;
    }

    public char[] getTextBuffer() {
        return textBuffer;
    }

    public MemorySegment getMemorySegment() {
        return memorySegment;
    }

    private void checkNodeId(int nodeId) {
        if (nodeId < 0 || nodeId >= nodeCount) {
            throw new IndexOutOfBoundsException("nodeId: " + nodeId + ", nodeCount: " + nodeCount);
        }
    }
}
