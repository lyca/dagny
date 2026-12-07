// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

/**
 * Deterministic aligned byte-offset layout for a packed off-heap {@link MemorySegmentNodeStore}.
 * Integer columns precede {@code char} text data and single-byte node kinds so every
 * multi-byte column stays naturally aligned with zero internal padding.
 */
record OffHeapLayout(
        long parentOff,
        long prevSiblingOff,
        long firstAttrOff,
        long nameCodeOff,
        long textOffsetOff,
        long subtreeEndOff,
        long nsDeclStartOff,
        long nsDeclCountOff,
        long nsPrefixOff,
        long nsUriOff,
        long lineOff,
        long colOff,
        long textBufOff,
        long nodeKindOff,
        long totalBytes) {

    static OffHeapLayout compute(int nodeCount, int nsTotalCount, int textLength, boolean hasLocations) {
        long intNodeBytes = ((long) nodeCount) << 2;
        long textOffsetBytes = ((long) nodeCount + 1L) << 2;
        long nsCodeBytes = ((long) nsTotalCount) << 2;
        long textBytes = ((long) textLength) << 1;

        long off = 0L;
        long parentOff = off;
        off += intNodeBytes;
        long prevSiblingOff = off;
        off += intNodeBytes;
        long firstAttrOff = off;
        off += intNodeBytes;
        long nameCodeOff = off;
        off += intNodeBytes;
        long textOffsetOff = off;
        off += textOffsetBytes;
        long subtreeEndOff = off;
        off += intNodeBytes;
        long nsDeclStartOff = off;
        off += intNodeBytes;
        long nsDeclCountOff = off;
        off += intNodeBytes;
        long nsPrefixOff = off;
        off += nsCodeBytes;
        long nsUriOff = off;
        off += nsCodeBytes;

        long lineOff = hasLocations ? off : -1L;
        if (hasLocations) {
            off += intNodeBytes;
        }
        long colOff = hasLocations ? off : -1L;
        if (hasLocations) {
            off += intNodeBytes;
        }

        long textBufOff = off;
        off += textBytes;
        long nodeKindOff = off;
        off += nodeCount;

        return new OffHeapLayout(
                parentOff, prevSiblingOff, firstAttrOff, nameCodeOff,
                textOffsetOff, subtreeEndOff, nsDeclStartOff, nsDeclCountOff,
                nsPrefixOff, nsUriOff, lineOff, colOff,
                textBufOff, nodeKindOff, Math.max(off, 4L));
    }
}
