// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.util.BitSet;
import java.util.Objects;

/**
 * Helper for attribute deduplication and array compaction in {@link FlatNodeStoreBuilder}.
 */
final class FlatNodeStoreAttrHelper {

    private FlatNodeStoreAttrHelper() {}

    static int findDuplicateAttr(int elemId, String uri, String local,
                                   int[] firstAttribute, int nodeCount,
                                   int[] parent, byte[] nodeKind, int[] nameCode,
                                   NamePool namePool) {
        int firstAttr = firstAttribute[elemId];
        if (firstAttr == NodeStore.NULL_NODE) {
            return -1;
        }
        String effUri = uri != null ? uri : "";
        for (int a = firstAttr; a < nodeCount; a++) {
            if (parent[a] == elemId && nodeKind[a] == NodeKind.ATTRIBUTE) {
                int existingCode = nameCode[a];
                String existingLocal = namePool.getLocalName(existingCode);
                String existingUri = namePool.getUri(existingCode);
                if (Objects.equals(local, existingLocal)
                        && Objects.equals(effUri, existingUri != null ? existingUri : "")) {
                    return a;
                }
            }
        }
        return -1;
    }

    static int removeAttributeAt(int dupIdx, int elemId,
                                 int[] firstAttribute, int nodeCount,
                                 int[] parent, int[] prevSibling, byte[] nodeKind,
                                 int[] nameCode, int[] subtreeEnd, int[] textOffset,
                                 char[] textBuffer, int textLength,
                                 int[] lineNumbers, int[] columnNumbers, BitSet cdataNodes) {
        int oldStart = textOffset[dupIdx];
        int oldEnd = (dupIdx + 1 < nodeCount) ? textOffset[dupIdx + 1] : textLength;
        int oldLen = oldEnd - oldStart;
        if (oldLen > 0 && oldEnd < textLength) {
            System.arraycopy(textBuffer, oldEnd, textBuffer, oldStart, textLength - oldEnd);
        }
        int newTextLength = textLength - oldLen;
        for (int i = dupIdx; i < nodeCount - 1; i++) {
            parent[i] = parent[i + 1];
            prevSibling[i] = prevSibling[i + 1];
            firstAttribute[i] = firstAttribute[i + 1];
            nodeKind[i] = nodeKind[i + 1];
            nameCode[i] = nameCode[i + 1];
            subtreeEnd[i] = i;
            textOffset[i] = textOffset[i + 1] - oldLen;
            if (lineNumbers != null) {
                lineNumbers[i] = lineNumbers[i + 1];
                columnNumbers[i] = columnNumbers[i + 1];
            }
        }
        int last = nodeCount - 1;
        parent[last] = NodeStore.NULL_NODE;
        prevSibling[last] = NodeStore.NULL_NODE;
        firstAttribute[last] = NodeStore.NULL_NODE;
        nameCode[last] = NamePool.NULL_NAME;
        subtreeEnd[last] = 0;
        textOffset[last] = 0;
        if (lineNumbers != null) {
            lineNumbers[last] = -1;
            columnNumbers[last] = -1;
        }
        if (cdataNodes != null) {
            for (int i = dupIdx; i < last; i++) {
                if (cdataNodes.get(i + 1)) cdataNodes.set(i); else cdataNodes.clear(i);
            }
            cdataNodes.clear(last);
        }
        if (last == firstAttribute[elemId]) {
            firstAttribute[elemId] = NodeStore.NULL_NODE;
        }
        return newTextLength;
    }
}
