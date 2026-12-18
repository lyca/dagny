// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import de.lyca.dagny.runtime.axis.NodeFilter;
import de.lyca.dagny.runtime.error.SourceLocation;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.ref.Cleaner;
import java.nio.ByteOrder;
import java.util.BitSet;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;

/**
 * Off-heap Struct-of-Arrays (SoA) implementation of {@link NodeStore} backed by a packed native
 * {@link MemorySegment} managed either by a deterministic closeable {@link Arena} (typically
 * {@code Arena.ofShared()} owned by a transformation) or an automatic {@code Arena.ofAuto()} scope.
 * Minimizes JVM heap pressure and GC pause times for large XML documents.
 */
public final class MemorySegmentNodeStore implements NodeStore, AutoCloseable {

    private static final Cleaner ARENA_CLEANER = Cleaner.create();
    private static final VarHandle CACHE_VH;
    private static final boolean LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;
    private static final short TWO_ATTR_KINDS = (short) ((NodeKind.ATTRIBUTE << 8) | NodeKind.ATTRIBUTE);

    static {
        try {
            CACHE_VH = MethodHandles.lookup().findVarHandle(
                    MemorySegmentNodeStore.class, "virtualNsCache", VirtualNamespaceCache.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static final class ArenaCloser implements Runnable {
        private final Arena arena;
        private final AtomicBoolean closed = new AtomicBoolean();

        ArenaCloser(Arena arena) {
            this.arena = arena;
        }

        @Override
        public void run() {
            if (closed.compareAndSet(false, true) && arena.scope().isAlive()) {
                arena.close();
            }
        }
    }

    private final MemorySegment data;
    private final MemorySegment parentSeg;
    private final MemorySegment prevSiblingSeg;
    private final MemorySegment firstAttrSeg;
    private final MemorySegment nameCodeSeg;
    private final MemorySegment textOffsetSeg;
    private final MemorySegment subtreeEndSeg;
    private final MemorySegment nodeKindSeg;
    private final MemorySegment textBufSeg;
    private final Arena ownedArena;
    private final Cleaner.Cleanable cleanable;
    private final OffHeapLayout layout;
    private final int nodeCount;
    private final int nsTotalCount;
    private final int textLength;
    private final NamePool namePool;
    private final String documentUri;
    private final String baseUri;
    private final BitSet cdataNodes;
    private final Map<Integer, String> entityBaseUris;
    private final DtdMetadata dtdMetadata;
    private final long documentId;
    private volatile VirtualNamespaceCache virtualNsCache;

    MemorySegmentNodeStore(
            MemorySegment data,
            Arena ownedArena,
            OffHeapLayout layout,
            int nodeCount,
            int nsTotalCount,
            int textLength,
            NamePool namePool,
            String documentUri,
            String baseUri,
            BitSet cdataNodes,
            Map<Integer, String> entityBaseUris,
            DtdMetadata dtdMetadata) {
        this.data = Objects.requireNonNull(data);
        this.layout = Objects.requireNonNull(layout);
        long intNodeBytes = ((long) nodeCount) << 2;
        this.parentSeg = data.asSlice(layout.parentOff(), intNodeBytes);
        this.prevSiblingSeg = data.asSlice(layout.prevSiblingOff(), intNodeBytes);
        this.firstAttrSeg = data.asSlice(layout.firstAttrOff(), intNodeBytes);
        this.nameCodeSeg = data.asSlice(layout.nameCodeOff(), intNodeBytes);
        this.textOffsetSeg = data.asSlice(layout.textOffsetOff(), ((long) nodeCount + 1L) << 2);
        this.subtreeEndSeg = data.asSlice(layout.subtreeEndOff(), intNodeBytes);
        this.nodeKindSeg = data.asSlice(layout.nodeKindOff(), nodeCount);
        this.textBufSeg = data.asSlice(layout.textBufOff(), ((long) textLength) << 1);
        this.ownedArena = ownedArena;
        this.cleanable = ownedArena != null ? ARENA_CLEANER.register(this, new ArenaCloser(ownedArena)) : null;
        this.nodeCount = nodeCount;
        this.nsTotalCount = nsTotalCount;
        this.textLength = textLength;
        this.namePool = Objects.requireNonNull(namePool);
        this.documentUri = documentUri;
        this.baseUri = baseUri;
        this.cdataNodes = cdataNodes;
        this.entityBaseUris = (entityBaseUris == null || entityBaseUris.isEmpty())
                ? Map.of() : Map.copyOf(entityBaseUris);
        this.dtdMetadata = dtdMetadata;
        this.documentId = VirtualNamespaceCache.NEXT_DOCUMENT_ID.getAndIncrement();
    }

    public static MemorySegmentNodeStoreBuilder builder() {
        return new MemorySegmentNodeStoreBuilder(NamePool.getDefault());
    }

    public static MemorySegmentNodeStoreBuilder builder(NamePool namePool) {
        return new MemorySegmentNodeStoreBuilder(namePool);
    }

    public boolean isClosed() {
        return !data.scope().isAlive();
    }

    public boolean isOwnedArena() {
        return ownedArena != null;
    }

    @Override
    public void close() {
        if (cleanable != null) {
            cleanable.clean();
        }
    }

    public long offHeapByteSize() { return data.byteSize(); }
    public long topologyByteSize() { return (5L * nodeCount + (nodeCount + 1L)) * 4L + nodeCount; }
    public boolean hasSourceLocations() { return layout.lineOff() >= 0 && layout.colOff() >= 0; }

    private int intAt(long colOff, int id) { return data.get(ValueLayout.JAVA_INT, colOff + (((long) id) << 2)); }
    private int parentAt(int id) { return parentSeg.getAtIndex(ValueLayout.JAVA_INT, id); }
    private int prevSiblingAt(int id) { return prevSiblingSeg.getAtIndex(ValueLayout.JAVA_INT, id); }
    private int firstAttrAt(int id) { return firstAttrSeg.getAtIndex(ValueLayout.JAVA_INT, id); }
    private int nameCodeAt(int id) { return nameCodeSeg.getAtIndex(ValueLayout.JAVA_INT, id); }
    private int subtreeEndAt(int id) { return subtreeEndSeg.getAtIndex(ValueLayout.JAVA_INT, id); }
    private byte nodeKindAt(int id) { return nodeKindSeg.get(ValueLayout.JAVA_BYTE, id); }

    private long textRangePair(int id) {
        return textOffsetSeg.get(ValueLayout.JAVA_LONG_UNALIGNED, ((long) id) << 2);
    }

    private static int rangeStart(long pair) {
        return LITTLE_ENDIAN ? (int) pair : (int) (pair >>> 32);
    }

    private static int rangeEnd(long pair) {
        return LITTLE_ENDIAN ? (int) (pair >>> 32) : (int) pair;
    }

    private VirtualNamespaceCache getOrCreateCache() {
        VirtualNamespaceCache cache = (VirtualNamespaceCache) CACHE_VH.getAcquire(this);
        if (cache != null) {
            return cache;
        }
        VirtualNamespaceCache.NsBacking backing = new VirtualNamespaceCache.NsBacking() {
            @Override public int nodeCount() { return nodeCount; }
            @Override public byte nodeKind(int nodeId) { return nodeKindAt(nodeId); }
            @Override public int parent(int nodeId) { return parentAt(nodeId); }
            @Override public int nsDeclStart(int elemId) { return intAt(layout.nsDeclStartOff(), elemId); }
            @Override public int nsDeclCount(int elemId) { return intAt(layout.nsDeclCountOff(), elemId); }
            @Override public int nsPrefixCode(int declIdx) { return intAt(layout.nsPrefixOff(), declIdx); }
            @Override public int nsUriCode(int declIdx) { return intAt(layout.nsUriOff(), declIdx); }
        };
        VirtualNamespaceCache fresh = new VirtualNamespaceCache(backing, namePool);
        return CACHE_VH.compareAndSet(this, null, fresh)
                ? fresh : (VirtualNamespaceCache) CACHE_VH.getAcquire(this);
    }

    private VirtualNamespaceCache requireCache(int virtualId) {
        VirtualNamespaceCache cache = (VirtualNamespaceCache) CACHE_VH.getAcquire(this);
        if (cache == null) {
            throw new IndexOutOfBoundsException(
                    "virtual nsIndex: " + (virtualId & ~VIRTUAL_NS_BIT) + ", total: 0");
        }
        return cache;
    }

    private String getVirtualNsUri(int virtualId) {
        String uri = namePool.getUriByCode(requireCache(virtualId).getUriCode(virtualId));
        return uri != null ? uri : "";
    }

    @Override
    public void iterateNamespaces(int elemId, NodeFilter filter, IntConsumer consumer) {
        if (elemId < 0 || elemId >= nodeCount || nodeKindAt(elemId) != NodeKind.ELEMENT) {
            return;
        }
        for (int id : getOrCreateCache().getOrCreate(elemId)) {
            if (filter.test(this, id)) {
                consumer.accept(id);
            }
        }
    }

    @Override
    public void iterateNamespaces(int elemId, IntConsumer consumer) {
        if (elemId < 0 || elemId >= nodeCount || nodeKindAt(elemId) != NodeKind.ELEMENT) {
            return;
        }
        for (int id : getOrCreateCache().getOrCreate(elemId)) {
            consumer.accept(id);
        }
    }

    @Override public String getDocumentUri() { return documentUri; }
    @Override public long documentId() { return documentId; }
    @Override public NamePool getNamePool() { return namePool; }
    @Override public int nodeCount() { return nodeCount; }
    @Override public DtdMetadata getDtdMetadata() { return dtdMetadata; }
    @Override public boolean isCdata(int nodeId) { return cdataNodes != null && nodeId >= 0 && cdataNodes.get(nodeId); }

    @Override
    public String getBaseUri(int nodeId) {
        return NodeStoreBaseUriHelper.getBaseUri(this, namePool, documentUri, baseUri, entityBaseUris, nodeId);
    }

    @Override
    public int getDocumentNode() {
        return (nodeCount > 0 && nodeKindAt(0) == NodeKind.DOCUMENT) ? 0 : -1;
    }

    @Override
    public int getFirstChild(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            if (subtreeEndAt(nodeId) == nodeId) {
                return NULL_NODE;
            }
            byte kind = nodeKindAt(nodeId);
            if (kind != NodeKind.ELEMENT && kind != NodeKind.DOCUMENT) {
                return NULL_NODE;
            }
            int firstAttr = firstAttrAt(nodeId);
            int cand;
            if (firstAttr != NULL_NODE) {
                cand = firstAttr;
                while (cand < nodeCount && nodeKindAt(cand) == NodeKind.ATTRIBUTE && parentAt(cand) == nodeId) {
                    cand++;
                }
            } else {
                cand = nodeId + 1;
            }
            return (cand < nodeCount && parentAt(cand) == nodeId) ? cand : NULL_NODE;
        }
        return getNullOrThrow(nodeId);
    }

    @Override
    public int getNextSibling(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            if (nodeKindAt(nodeId) == NodeKind.ATTRIBUTE) {
                return NULL_NODE;
            }
            int p = parentAt(nodeId);
            if (p == NULL_NODE) {
                return NULL_NODE;
            }
            int cand = subtreeEndAt(nodeId) + 1;
            return (cand < nodeCount && parentAt(cand) == p && nodeKindAt(cand) != NodeKind.ATTRIBUTE) ? cand : NULL_NODE;
        }
        return getNullOrThrow(nodeId);
    }

    @Override
    public int getPrevSibling(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            return nodeKindAt(nodeId) == NodeKind.ATTRIBUTE ? NULL_NODE : prevSiblingAt(nodeId);
        }
        return getNullOrThrow(nodeId);
    }

    @Override
    public int getParent(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            return parentAt(nodeId);
        }
        return getParentSlow(nodeId);
    }

    private int getParentSlow(int nodeId) {
        if (NodeStore.isVirtualNamespace(nodeId)) {
            return requireCache(nodeId).getParent(nodeId);
        }
        throw outOfBounds(nodeId);
    }

    @Override
    public int getFirstAttribute(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            return firstAttrAt(nodeId);
        }
        return getNullOrThrow(nodeId);
    }

    @Override
    public int getNextAttribute(int attrId) {
        if (attrId >= 0 && attrId + 1 < nodeCount) {
            if (nodeKindSeg.get(ValueLayout.JAVA_SHORT_UNALIGNED, attrId) != TWO_ATTR_KINDS) {
                return NULL_NODE;
            }
            long parents = parentSeg.get(ValueLayout.JAVA_LONG_UNALIGNED, ((long) attrId) << 2);
            return ((int) parents == (int) (parents >>> 32)) ? attrId + 1 : NULL_NODE;
        }
        return getNextAttributeSlow(attrId);
    }

    private int getNextAttributeSlow(int attrId) {
        if (attrId >= 0 && attrId == nodeCount - 1) {
            nodeKindAt(attrId);
            return NULL_NODE;
        }
        return getNullOrThrow(attrId);
    }

    @Override
    public byte getNodeKind(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            return nodeKindAt(nodeId);
        }
        return getNodeKindSlow(nodeId);
    }

    private byte getNodeKindSlow(int nodeId) {
        if (NodeStore.isVirtualNamespace(nodeId)) {
            return NodeKind.NAMESPACE;
        }
        throw outOfBounds(nodeId);
    }

    @Override
    public int getNameCode(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            return nameCodeAt(nodeId);
        }
        return getNameCodeSlow(nodeId);
    }

    private int getNameCodeSlow(int nodeId) {
        if (NodeStore.isVirtualNamespace(nodeId)) {
            return requireCache(nodeId).getNameCode(nodeId);
        }
        throw outOfBounds(nodeId);
    }

    @Override
    public int getLocalNameCode(int nodeId) {
        int code = (nodeId >= 0 && nodeId < nodeCount) ? nameCodeAt(nodeId) : getNameCodeSlow(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getLocalNameCode(code) : -1;
    }

    @Override
    public int getUriCode(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            int code = nameCodeAt(nodeId);
            return code != NamePool.NULL_NAME ? namePool.getUriCode(code) : -1;
        }
        if (NodeStore.isVirtualNamespace(nodeId)) {
            return NamePool.URI_NONE;
        }
        throw outOfBounds(nodeId);
    }

    @Override
    public int getFingerprint(int nodeId) {
        int code = (nodeId >= 0 && nodeId < nodeCount) ? nameCodeAt(nodeId) : getNameCodeSlow(nodeId);
        return code != NamePool.NULL_NAME ? namePool.getFingerprint(code) : -1;
    }

    @Override
    public String getLocalName(int nodeId) {
        if (NodeStore.isVirtualNamespace(nodeId)) {
            String prefix = namePool.getPrefixByCode(requireCache(nodeId).getPrefixCode(nodeId));
            return prefix != null ? prefix : "";
        }
        return NodeStore.super.getLocalName(nodeId);
    }

    @Override
    public String getPrefix(int nodeId) {
        return NodeStore.isVirtualNamespace(nodeId) ? "" : NodeStore.super.getPrefix(nodeId);
    }

    @Override
    public String getUri(int nodeId) {
        return NodeStore.isVirtualNamespace(nodeId) ? "" : NodeStore.super.getUri(nodeId);
    }

    @Override
    public String getQName(int nodeId) {
        return NodeStore.isVirtualNamespace(nodeId) ? getLocalName(nodeId) : NodeStore.super.getQName(nodeId);
    }

    @Override
    public boolean hasDeclaredNamespaces(int elemId) {
        return elemId >= 0 && !NodeStore.isVirtualNamespace(elemId) && elemId < nodeCount
                && nsTotalCount > 0 && nodeKindAt(elemId) == NodeKind.ELEMENT
                && intAt(layout.nsDeclCountOff(), elemId) > 0;
    }

    @Override
    public void forEachDeclaredNamespace(int elemId, BiConsumer<String, String> consumer) {
        OffHeapMetadataHelper.forEachDeclaredNamespace(this, data, layout, namePool, nsTotalCount, elemId, consumer);
    }

    @Override
    public String lookupNamespaceUri(int nodeId, String prefix) {
        return OffHeapMetadataHelper.lookupNamespaceUri(this, data, layout, namePool, nsTotalCount, nodeId, prefix);
    }

    @Override
    public Map<String, String> getInScopeNamespaces(int nodeId) {
        return OffHeapMetadataHelper.getInScopeNamespaces(this, data, layout, namePool, nsTotalCount, nodeId);
    }

    @Override
    public CharSequence getRawValue(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            byte kind = nodeKindAt(nodeId);
            if (kind >= NodeKind.ATTRIBUTE && kind <= NodeKind.NAMESPACE) {
                long pair = textRangePair(nodeId);
                int off = rangeStart(pair);
                int len = rangeEnd(pair) - off;
                if (len == 0 || textLength == 0) {
                    return CharSequenceSlice.EMPTY;
                }
                return OffHeapCharSequenceSlice.ofTrusted(textBufSeg, ((long) off) << 1, len);
            }
            return getContainerRawValue(nodeId, kind);
        }
        return getRawValueSlow(nodeId);
    }

    private CharSequence getContainerRawValue(int nodeId, byte kind) {
        if (kind == NodeKind.ELEMENT || kind == NodeKind.DOCUMENT) {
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

    private CharSequence getRawValueSlow(int nodeId) {
        if (NodeStore.isVirtualNamespace(nodeId)) {
            return getVirtualNsUri(nodeId);
        }
        throw outOfBounds(nodeId);
    }

    @Override
    public int copyRawValue(int nodeId, int srcOffset, char[] dst, int dstOffset, int maxLen) {
        Objects.requireNonNull(dst, "dst must not be null");
        if (srcOffset < 0) {
            throw new IndexOutOfBoundsException("srcOffset: " + srcOffset);
        }
        Objects.checkFromIndexSize(dstOffset, maxLen, dst.length);
        if (nodeId >= 0 && nodeId < nodeCount) {
            byte kind = nodeKindAt(nodeId);
            if (kind >= NodeKind.ATTRIBUTE && kind <= NodeKind.NAMESPACE) {
                long pair = textRangePair(nodeId);
                int off = rangeStart(pair);
                int len = rangeEnd(pair) - off;
                if (len <= srcOffset || maxLen == 0 || textLength == 0) {
                    return 0;
                }
                int n = Math.min(maxLen, len - srcOffset);
                MemorySegment.copy(textBufSeg, ValueLayout.JAVA_CHAR_UNALIGNED,
                        ((long) (off + srcOffset)) << 1, dst, dstOffset, n);
                return n;
            }
        }
        return NodeStore.super.copyRawValue(nodeId, srcOffset, dst, dstOffset, maxLen);
    }

    @Override
    public String getStringValue(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            byte kind = nodeKindAt(nodeId);
            if (kind >= NodeKind.ATTRIBUTE && kind <= NodeKind.NAMESPACE) {
                return readDirectString(nodeId);
            }
            if (kind == NodeKind.ELEMENT) {
                int end = subtreeEndAt(nodeId);
                if (end == nodeId) {
                    return "";
                }
                byte endKind = nodeKindAt(end);
                if (endKind == NodeKind.ATTRIBUTE && parentAt(end) == nodeId) {
                    return "";
                }
                if (endKind == NodeKind.TEXT && parentAt(end) == nodeId
                        && (end - 1 == nodeId || (nodeKindAt(end - 1) == NodeKind.ATTRIBUTE && parentAt(end - 1) == nodeId))) {
                    return readDirectString(end);
                }
            }
            return getContainerRawValue(nodeId, kind).toString();
        }
        if (NodeStore.isVirtualNamespace(nodeId)) {
            return getVirtualNsUri(nodeId);
        }
        throw outOfBounds(nodeId);
    }

    private String readDirectString(int nodeId) {
        long pair = textRangePair(nodeId);
        int off = rangeStart(pair);
        int len = rangeEnd(pair) - off;
        if (len == 0 || textLength == 0) {
            return "";
        }
        char[] chars = new char[len];
        MemorySegment.copy(textBufSeg, ValueLayout.JAVA_CHAR_UNALIGNED, ((long) off) << 1, chars, 0, len);
        return new String(chars);
    }

    @Override
    public void writeStringValue(int nodeId, Appendable out) throws IOException {
        if (NodeStore.isVirtualNamespace(nodeId)) {
            String uri = getVirtualNsUri(nodeId);
            if (!uri.isEmpty()) {
                out.append(uri);
            }
            return;
        }
        checkNodeId(nodeId);
        byte kind = nodeKindAt(nodeId);
        if (kind >= NodeKind.ATTRIBUTE && kind <= NodeKind.NAMESPACE) {
            writeDirectValue(nodeId, out);
        } else if (kind == NodeKind.ELEMENT || kind == NodeKind.DOCUMENT) {
            int end = subtreeEndAt(nodeId);
            for (int i = nodeId + 1; i <= end; i++) {
                if (nodeKindAt(i) == NodeKind.TEXT) {
                    writeDirectValue(i, out);
                }
            }
        }
    }

    private void writeDirectValue(int nodeId, Appendable out) throws IOException {
        long pair = textRangePair(nodeId);
        int off = rangeStart(pair);
        int len = rangeEnd(pair) - off;
        if (len > 0 && textLength > 0) {
            OffHeapCharSequenceSlice.ofTrusted(textBufSeg, ((long) off) << 1, len).writeTo(out);
        }
    }

    @Override
    public int compareDocumentOrder(int node1, int node2) {
        if (node1 == node2) {
            return 0;
        }
        boolean v1 = NodeStore.isVirtualNamespace(node1);
        boolean v2 = NodeStore.isVirtualNamespace(node2);
        if (!v1 && !v2) {
            checkNodeId(node1);
            checkNodeId(node2);
            return Integer.compare(node1, node2);
        }
        if (v1 && v2) {
            int p1 = getParent(node1);
            int p2 = getParent(node2);
            return p1 != p2 ? compareDocumentOrder(p1, p2) : Integer.compare(node1, node2);
        }
        if (v1) {
            int p1 = getParent(node1);
            if (p1 == node2) {
                return 1;
            }
            checkNodeId(node2);
            if (parentAt(node2) == p1 && nodeKindAt(node2) == NodeKind.ATTRIBUTE) {
                return -1;
            }
            return Integer.compare(p1, node2);
        }
        return -compareDocumentOrder(node2, node1);
    }

    @Override
    public int getSubtreeEnd(int nodeId) {
        if (nodeId >= 0 && nodeId < nodeCount) {
            return subtreeEndAt(nodeId);
        }
        if (NodeStore.isVirtualNamespace(nodeId)) {
            return nodeId;
        }
        throw outOfBounds(nodeId);
    }

    private int getNullOrThrow(int nodeId) {
        if (NodeStore.isVirtualNamespace(nodeId)) {
            return NULL_NODE;
        }
        throw outOfBounds(nodeId);
    }

    private IndexOutOfBoundsException outOfBounds(int nodeId) {
        return new IndexOutOfBoundsException("nodeId: " + nodeId + ", nodeCount: " + nodeCount);
    }

    @Override
    public int getLineNumber(int nodeId) {
        if (nodeId == NULL_NODE || nodeId < 0) {
            return -1;
        }
        if (NodeStore.isVirtualNamespace(nodeId)) {
            int p = getParent(nodeId);
            return p != NULL_NODE ? getLineNumber(p) : -1;
        }
        return (layout.lineOff() < 0 || nodeId >= nodeCount) ? -1 : intAt(layout.lineOff(), nodeId);
    }

    @Override
    public int getColumnNumber(int nodeId) {
        if (nodeId == NULL_NODE || nodeId < 0) {
            return -1;
        }
        if (NodeStore.isVirtualNamespace(nodeId)) {
            int p = getParent(nodeId);
            return p != NULL_NODE ? getColumnNumber(p) : -1;
        }
        return (layout.colOff() < 0 || nodeId >= nodeCount) ? -1 : intAt(layout.colOff(), nodeId);
    }

    @Override
    public SourceLocation getSourceLocation(int nodeId) {
        return OffHeapMetadataHelper.getSourceLocation(
                this, data, layout, documentUri, baseUri, entityBaseUris, nodeId);
    }

    private void checkNodeId(int nodeId) {
        if (nodeId < 0 || nodeId >= nodeCount) {
            throw new IndexOutOfBoundsException("nodeId: " + nodeId + ", nodeCount: " + nodeCount);
        }
    }
}
