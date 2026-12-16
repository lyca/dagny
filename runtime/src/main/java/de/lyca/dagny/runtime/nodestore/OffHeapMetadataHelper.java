// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import de.lyca.dagny.runtime.error.SourceLocation;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Package-private metadata, base-URI, namespace-map, and source-location lookup helper
 * for {@link MemorySegmentNodeStore}.
 */
final class OffHeapMetadataHelper {

    private OffHeapMetadataHelper() {}

    static void forEachDeclaredNamespace(
            MemorySegmentNodeStore store,
            MemorySegment data,
            OffHeapLayout layout,
            NamePool namePool,
            int nsTotalCount,
            int elemId,
            BiConsumer<String, String> consumer) {
        if (elemId == NodeStore.NULL_NODE || elemId < 0 || NodeStore.isVirtualNamespace(elemId)
                || elemId >= store.nodeCount() || nsTotalCount == 0
                || store.getNodeKind(elemId) != NodeKind.ELEMENT) {
            return;
        }
        int count = data.get(ValueLayout.JAVA_INT, layout.nsDeclCountOff() + (((long) elemId) << 2));
        if (count <= 0) {
            return;
        }
        int start = data.get(ValueLayout.JAVA_INT, layout.nsDeclStartOff() + (((long) elemId) << 2));
        long prefixOff = layout.nsPrefixOff();
        long uriOff = layout.nsUriOff();
        for (int i = start, end = start + count; i < end; i++) {
            int pCode = data.get(ValueLayout.JAVA_INT, prefixOff + (((long) i) << 2));
            boolean dup = false;
            for (int j = start; j < i; j++) {
                if (data.get(ValueLayout.JAVA_INT, prefixOff + (((long) j) << 2)) == pCode) {
                    dup = true;
                    break;
                }
            }
            if (dup) {
                continue;
            }
            String prefix = namePool.getPrefixByCode(pCode);
            int uCode = data.get(ValueLayout.JAVA_INT, uriOff + (((long) i) << 2));
            String uri = namePool.getUriByCode(uCode);
            consumer.accept(prefix != null ? prefix : "", uri != null ? uri : "");
        }
    }

    static String lookupNamespaceUri(
            MemorySegmentNodeStore store,
            MemorySegment data,
            OffHeapLayout layout,
            NamePool namePool,
            int nsTotalCount,
            int nodeId,
            String prefix) {
        if (nodeId == NodeStore.NULL_NODE || nodeId < 0 || NodeStore.isVirtualNamespace(nodeId)
                || nodeId >= store.nodeCount() || nsTotalCount == 0) {
            return null;
        }
        int targetCode = namePool.findPrefixCode(prefix != null ? prefix : "");
        if (targetCode < 0) {
            return null;
        }
        long countOff = layout.nsDeclCountOff();
        long startOff = layout.nsDeclStartOff();
        long prefixOff = layout.nsPrefixOff();
        long uriOff = layout.nsUriOff();
        for (int curr = nodeId; curr != NodeStore.NULL_NODE; curr = store.getParent(curr)) {
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                int count = data.get(ValueLayout.JAVA_INT, countOff + (((long) curr) << 2));
                if (count > 0) {
                    int start = data.get(ValueLayout.JAVA_INT, startOff + (((long) curr) << 2));
                    for (int i = start, end = start + count; i < end; i++) {
                        if (data.get(ValueLayout.JAVA_INT, prefixOff + (((long) i) << 2)) == targetCode) {
                            int uCode = data.get(ValueLayout.JAVA_INT, uriOff + (((long) i) << 2));
                            String uri = namePool.getUriByCode(uCode);
                            return uri != null ? uri : "";
                        }
                    }
                }
            }
        }
        return null;
    }

    static Map<String, String> getInScopeNamespaces(
            MemorySegmentNodeStore store,
            MemorySegment data,
            OffHeapLayout layout,
            NamePool namePool,
            int nsTotalCount,
            int nodeId) {
        if (nodeId == NodeStore.NULL_NODE || nodeId < 0 || NodeStore.isVirtualNamespace(nodeId)
                || nodeId >= store.nodeCount() || nsTotalCount == 0) {
            return Map.of();
        }
        Map<String, String> inScope = null;
        int curr = nodeId;
        while (curr != NodeStore.NULL_NODE) {
            if (store.getNodeKind(curr) == NodeKind.ELEMENT) {
                int count = data.get(ValueLayout.JAVA_INT, layout.nsDeclCountOff() + (((long) curr) << 2));
                if (count > 0) {
                    if (inScope == null) {
                        inScope = new HashMap<>();
                    }
                    int start = data.get(ValueLayout.JAVA_INT, layout.nsDeclStartOff() + (((long) curr) << 2));
                    for (int i = start; i < start + count; i++) {
                        int pCode = data.get(ValueLayout.JAVA_INT, layout.nsPrefixOff() + (((long) i) << 2));
                        int uCode = data.get(ValueLayout.JAVA_INT, layout.nsUriOff() + (((long) i) << 2));
                        String prefix = namePool.getPrefixByCode(pCode);
                        String uri = namePool.getUriByCode(uCode);
                        inScope.putIfAbsent(prefix != null ? prefix : "", uri != null ? uri : "");
                    }
                }
            }
            curr = store.getParent(curr);
        }
        return inScope != null ? inScope : Map.of();
    }

    static SourceLocation getSourceLocation(
            MemorySegmentNodeStore store,
            MemorySegment data,
            OffHeapLayout layout,
            String documentUri,
            String baseUri,
            Map<Integer, String> entityBaseUris,
            int nodeId) {
        if (nodeId == NodeStore.NULL_NODE || nodeId < 0) {
            return SourceLocation.UNKNOWN;
        }
        if (NodeStore.isVirtualNamespace(nodeId)) {
            int p = store.getParent(nodeId);
            return p != NodeStore.NULL_NODE
                    ? getSourceLocation(store, data, layout, documentUri, baseUri, entityBaseUris, p)
                    : SourceLocation.UNKNOWN;
        }
        if (nodeId >= store.nodeCount()) {
            return SourceLocation.UNKNOWN;
        }
        boolean hasLoc = store.hasSourceLocations();
        int line = hasLoc ? data.get(ValueLayout.JAVA_INT, layout.lineOff() + (((long) nodeId) << 2)) : -1;
        int col = hasLoc ? data.get(ValueLayout.JAVA_INT, layout.colOff() + (((long) nodeId) << 2)) : -1;
        int p = store.getParent(nodeId);
        if (line < 0 && p != NodeStore.NULL_NODE && hasLoc) {
            int pLine = data.get(ValueLayout.JAVA_INT, layout.lineOff() + (((long) p) << 2));
            if (pLine >= 0) {
                line = pLine;
                col = data.get(ValueLayout.JAVA_INT, layout.colOff() + (((long) p) << 2));
            }
        }
        int entNode = store.getNodeKind(nodeId) == NodeKind.ELEMENT ? nodeId : p;
        String entUri = (!entityBaseUris.isEmpty() && entNode != NodeStore.NULL_NODE)
                ? entityBaseUris.get(entNode) : null;
        String uri = entUri != null ? entUri : (documentUri != null ? documentUri : baseUri);
        return (uri == null && line < 0 && col < 0)
                ? SourceLocation.UNKNOWN : SourceLocation.of(uri, line, col);
    }
}
