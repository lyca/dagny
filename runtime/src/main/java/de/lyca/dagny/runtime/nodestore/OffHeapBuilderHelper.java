// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

/**
 * Package-private off-heap segment primitives, attribute deduplication, and namespace
 * packing helpers for {@link MemorySegmentNodeStoreBuilder}.
 */
final class OffHeapBuilderHelper {

    private OffHeapBuilderHelper() {}

    static MemorySegment allocInts(Arena arena, int count, int fill) {
        MemorySegment seg = arena.allocate(((long) count) << 2, 4);
        if (fill != 0) {
            for (int i = 0; i < count; i++) {
                seg.set(ValueLayout.JAVA_INT, ((long) i) << 2, fill);
            }
        }
        return seg;
    }

    static MemorySegment growInts(Arena arena, MemorySegment old, int usedCount, int newCap, int fill) {
        MemorySegment next = arena.allocate(((long) newCap) << 2, 4);
        MemorySegment.copy(old, 0, next, 0, ((long) usedCount) << 2);
        if (fill != 0) {
            for (int i = usedCount; i < newCap; i++) {
                setInt(next, i, fill);
            }
        }
        return next;
    }

    static int getInt(MemorySegment seg, int index) {
        return seg.get(ValueLayout.JAVA_INT, ((long) index) << 2);
    }

    static void setInt(MemorySegment seg, int index, int value) {
        seg.set(ValueLayout.JAVA_INT, ((long) index) << 2, value);
    }

    static byte getByte(MemorySegment seg, int index) {
        return seg.get(ValueLayout.JAVA_BYTE, index);
    }

    static void setByte(MemorySegment seg, int index, byte value) {
        seg.set(ValueLayout.JAVA_BYTE, index, value);
    }

    static int findDuplicateAttr(
            int elemId, String uri, String local,
            MemorySegment firstAttribute, int nodeCount,
            MemorySegment parent, MemorySegment nodeKind, MemorySegment nameCode, NamePool namePool) {
        int firstAttr = getInt(firstAttribute, elemId);
        if (firstAttr == NodeStore.NULL_NODE) {
            return -1;
        }
        String effUri = uri != null ? uri : "";
        for (int a = firstAttr; a < nodeCount; a++) {
            if (getInt(parent, a) == elemId && getByte(nodeKind, a) == NodeKind.ATTRIBUTE) {
                int code = getInt(nameCode, a);
                String exUri = namePool.getUri(code);
                if (Objects.equals(local, namePool.getLocalName(code))
                        && Objects.equals(effUri, exUri != null ? exUri : "")) {
                    return a;
                }
            }
        }
        return -1;
    }

    static int removeAttributeAt(
            int dupIdx, int elemId, int nodeCount, int textLength,
            MemorySegment parent, MemorySegment prevSibling, MemorySegment firstAttribute,
            MemorySegment nodeKind, MemorySegment nameCode, MemorySegment subtreeEnd,
            MemorySegment textOffset, MemorySegment textBuffer,
            MemorySegment lineNumbers, MemorySegment columnNumbers) {
        int oldStart = getInt(textOffset, dupIdx);
        int oldEnd = (dupIdx + 1 < nodeCount) ? getInt(textOffset, dupIdx + 1) : textLength;
        int oldLen = oldEnd - oldStart;
        if (oldLen > 0 && oldEnd < textLength) {
            MemorySegment.copy(textBuffer, ((long) oldEnd) << 1, textBuffer, ((long) oldStart) << 1,
                    ((long) (textLength - oldEnd)) << 1);
        }
        for (int i = dupIdx; i < nodeCount - 1; i++) {
            setInt(parent, i, getInt(parent, i + 1));
            setInt(prevSibling, i, getInt(prevSibling, i + 1));
            setInt(firstAttribute, i, getInt(firstAttribute, i + 1));
            setByte(nodeKind, i, getByte(nodeKind, i + 1));
            setInt(nameCode, i, getInt(nameCode, i + 1));
            setInt(subtreeEnd, i, i);
            setInt(textOffset, i, getInt(textOffset, i + 1) - oldLen);
            if (lineNumbers != null) {
                setInt(lineNumbers, i, getInt(lineNumbers, i + 1));
                setInt(columnNumbers, i, getInt(columnNumbers, i + 1));
            }
        }
        int last = nodeCount - 1;
        setInt(parent, last, NodeStore.NULL_NODE);
        setInt(prevSibling, last, NodeStore.NULL_NODE);
        setInt(firstAttribute, last, NodeStore.NULL_NODE);
        if (last == getInt(firstAttribute, elemId)) {
            setInt(firstAttribute, elemId, NodeStore.NULL_NODE);
        }
        return textLength - oldLen;
    }

    static void packNamespaces(
            MemorySegment packed, OffHeapLayout layout, int nodeCount, int nsTotalCount,
            MemorySegment nsElemIds, MemorySegment nsPrefixCodes, MemorySegment nsUriCodes) {
        for (int i = 0; i < nodeCount; i++) {
            packed.set(ValueLayout.JAVA_INT, layout.nsDeclStartOff() + (((long) i) << 2), -1);
            packed.set(ValueLayout.JAVA_INT, layout.nsDeclCountOff() + (((long) i) << 2), 0);
        }
        if (nsTotalCount == 0) {
            return;
        }
        for (int i = 0; i < nsTotalCount; i++) {
            int elem = getInt(nsElemIds, i);
            long countOff = layout.nsDeclCountOff() + (((long) elem) << 2);
            packed.set(ValueLayout.JAVA_INT, countOff, packed.get(ValueLayout.JAVA_INT, countOff) + 1);
        }
        boolean grouped = true;
        int lastElem = -1;
        for (int i = 0; i < nsTotalCount; i++) {
            int elem = getInt(nsElemIds, i);
            if (elem != lastElem) {
                long startOff = layout.nsDeclStartOff() + (((long) elem) << 2);
                if (packed.get(ValueLayout.JAVA_INT, startOff) != -1) {
                    grouped = false;
                    break;
                }
                packed.set(ValueLayout.JAVA_INT, startOff, i);
                lastElem = elem;
            }
        }
        long nsBytes = ((long) nsTotalCount) << 2;
        if (grouped) {
            MemorySegment.copy(nsPrefixCodes, 0, packed, layout.nsPrefixOff(), nsBytes);
            MemorySegment.copy(nsUriCodes, 0, packed, layout.nsUriOff(), nsBytes);
        } else {
            int offset = 0;
            int[] currentPos = new int[nodeCount];
            for (int elem = 0; elem < nodeCount; elem++) {
                int count = packed.get(ValueLayout.JAVA_INT, layout.nsDeclCountOff() + (((long) elem) << 2));
                int startVal = count > 0 ? offset : -1;
                packed.set(ValueLayout.JAVA_INT, layout.nsDeclStartOff() + (((long) elem) << 2), startVal);
                currentPos[elem] = startVal;
                offset += count;
            }
            for (int i = 0; i < nsTotalCount; i++) {
                int pos = currentPos[getInt(nsElemIds, i)]++;
                packed.set(ValueLayout.JAVA_INT, layout.nsPrefixOff() + (((long) pos) << 2), getInt(nsPrefixCodes, i));
                packed.set(ValueLayout.JAVA_INT, layout.nsUriOff() + (((long) pos) << 2), getInt(nsUriCodes, i));
            }
        }
    }
}
