// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lock-free, lazily-populated SoA cache for virtual namespace nodes of a {@link FlatNodeStore}.
 * Uses {@link VarHandle} acquire/release and CAS operations so concurrent virtual threads
 * neither pin carrier threads nor contend on a shared monitor.
 */
final class VirtualNamespaceCache {

    private static final int CHUNK_SHIFT = 6;
    private static final int CHUNK_SIZE = 1 << CHUNK_SHIFT;
    private static final int CHUNK_MASK = CHUNK_SIZE - 1;

    private static final int BUCKET_SHIFT = 9;
    private static final int BUCKET_SIZE = 1 << BUCKET_SHIFT;
    private static final int BUCKET_MASK = BUCKET_SIZE - 1;

    private static final int DIR_SIZE = 512;
    private static final int MAX_SLOTS = DIR_SIZE * BUCKET_SIZE * CHUNK_SIZE;

    private static final int[] COMPUTING = new int[0];
    private static final int[] EMPTY_NS = new int[0];

    private static final VarHandle ELEM_VH = MethodHandles.arrayElementVarHandle(int[][].class);
    private static final VarHandle DIR_VH = MethodHandles.arrayElementVarHandle(Chunk[][].class);
    private static final VarHandle BUCKET_VH = MethodHandles.arrayElementVarHandle(Chunk[].class);

    private static final class Chunk {
        final int[] elem = new int[CHUNK_SIZE];
        final int[] prefixCode = new int[CHUNK_SIZE];
        final int[] uriCode = new int[CHUNK_SIZE];
        final int[] nameCode = new int[CHUNK_SIZE];
    }

    private final int[] parent;
    private final byte[] nodeKind;
    private final int[] nsDeclStart;
    private final int[] nsDeclCount;
    private final int[] nsPrefixCodes;
    private final int[] nsUriCodes;
    private final NamePool namePool;

    private final int[][] elemVirtualNs;
    private final Chunk[][] directory = new Chunk[DIR_SIZE][];
    private final AtomicInteger nextIndex = new AtomicInteger(0);

    VirtualNamespaceCache(int nodeCount, int[] parent, byte[] nodeKind,
            int[] nsDeclStart, int[] nsDeclCount, int[] nsPrefixCodes, int[] nsUriCodes, NamePool namePool) {
        this.parent = parent;
        this.nodeKind = nodeKind;
        this.nsDeclStart = nsDeclStart;
        this.nsDeclCount = nsDeclCount;
        this.nsPrefixCodes = nsPrefixCodes;
        this.nsUriCodes = nsUriCodes;
        this.namePool = namePool;
        this.elemVirtualNs = new int[nodeCount][];
    }

    int[] getOrCreate(int elemId) {
        int[] cached = (int[]) ELEM_VH.getAcquire(elemVirtualNs, elemId);
        if (cached != null && cached != COMPUTING) {
            return cached;
        }
        return getOrCreateSlow(elemId);
    }

    private int[] getOrCreateSlow(int elemId) {
        int spins = 0;
        while (true) {
            int[] cached = (int[]) ELEM_VH.getAcquire(elemVirtualNs, elemId);
            if (cached == null) {
                if (ELEM_VH.compareAndSet(elemVirtualNs, elemId, null, COMPUTING)) {
                    try {
                        int[] computed = computeVirtualNamespaces(elemId);
                        ELEM_VH.setRelease(elemVirtualNs, elemId, computed);
                        return computed;
                    } catch (Throwable t) {
                        ELEM_VH.setRelease(elemVirtualNs, elemId, null);
                        throw t;
                    }
                }
            } else if (cached != COMPUTING) {
                return cached;
            } else if (spins < 32) {
                Thread.onSpinWait();
                spins++;
            } else {
                Thread.yield();
            }
        }
    }

    int getParent(int virtualId) {
        return resolveChunk(virtualId).elem[virtualId & CHUNK_MASK];
    }

    int getPrefixCode(int virtualId) {
        return resolveChunk(virtualId).prefixCode[virtualId & CHUNK_MASK];
    }

    int getUriCode(int virtualId) {
        return resolveChunk(virtualId).uriCode[virtualId & CHUNK_MASK];
    }

    int getNameCode(int virtualId) {
        return resolveChunk(virtualId).nameCode[virtualId & CHUNK_MASK];
    }

    private Chunk resolveChunk(int virtualId) {
        int nsIndex = virtualId & ~FlatNodeStore.VIRTUAL_NS_BIT;
        int total = nextIndex.get();
        if (nsIndex < 0 || nsIndex >= total) {
            throw new IndexOutOfBoundsException("virtual nsIndex: " + nsIndex + ", total: " + total);
        }
        int chunkIdx = nsIndex >>> CHUNK_SHIFT;
        Chunk[] bucket = (Chunk[]) DIR_VH.getAcquire(directory, chunkIdx >>> BUCKET_SHIFT);
        Chunk chunk = bucket != null ? (Chunk) BUCKET_VH.getAcquire(bucket, chunkIdx & BUCKET_MASK) : null;
        if (chunk == null) {
            throw new IndexOutOfBoundsException("virtual nsIndex: " + nsIndex + ", total: " + total);
        }
        return chunk;
    }

    private Chunk getOrCreateChunk(int chunkIdx) {
        int dirIdx = chunkIdx >>> BUCKET_SHIFT;
        int bucketIdx = chunkIdx & BUCKET_MASK;
        Chunk[] bucket = (Chunk[]) DIR_VH.getAcquire(directory, dirIdx);
        if (bucket == null) {
            Chunk[] freshBucket = new Chunk[BUCKET_SIZE];
            if (DIR_VH.compareAndSet(directory, dirIdx, null, freshBucket)) {
                bucket = freshBucket;
            } else {
                bucket = (Chunk[]) DIR_VH.getAcquire(directory, dirIdx);
            }
        }
        Chunk chunk = (Chunk) BUCKET_VH.getAcquire(bucket, bucketIdx);
        if (chunk == null) {
            Chunk freshChunk = new Chunk();
            if (BUCKET_VH.compareAndSet(bucket, bucketIdx, null, freshChunk)) {
                chunk = freshChunk;
            } else {
                chunk = (Chunk) BUCKET_VH.getAcquire(bucket, bucketIdx);
            }
        }
        return chunk;
    }

    private int[] computeVirtualNamespaces(int elemId) {
        int[] prefixBuf = new int[16];
        int[] uriBuf = new int[16];
        int count = 0;

        int curr = elemId;
        while (curr != NodeStore.NULL_NODE) {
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

        int[] validPrefixCodes = new int[count];
        int[] validUriCodes = new int[count];
        int[] validNameCodes = new int[count];
        int validCount = 0;
        for (int i = 0; i < count; i++) {
            int uCode = uriBuf[i];
            if (uCode != NamePool.URI_NONE) {
                String uri = namePool.getUriByCode(uCode);
                if (uri != null && !uri.isEmpty()) {
                    int pCode = prefixBuf[i];
                    String prefix = namePool.getPrefixByCode(pCode);
                    int code = namePool.findOrAllocateUnqualified(prefix != null ? prefix : "");
                    validPrefixCodes[validCount] = pCode;
                    validUriCodes[validCount] = uCode;
                    validNameCodes[validCount] = code;
                    validCount++;
                }
            }
        }
        if (validCount == 0) {
            return EMPTY_NS;
        }

        int base = nextIndex.getAndAdd(validCount);
        if (base < 0 || base > MAX_SLOTS - validCount) {
            throw new IllegalStateException("Virtual namespace capacity exceeded: " + base);
        }
        int[] result = new int[validCount];
        for (int i = 0; i < validCount; i++) {
            int nsIndex = base + i;
            Chunk chunk = getOrCreateChunk(nsIndex >>> CHUNK_SHIFT);
            int slot = nsIndex & CHUNK_MASK;
            chunk.elem[slot] = elemId;
            chunk.prefixCode[slot] = validPrefixCodes[i];
            chunk.uriCode[slot] = validUriCodes[i];
            chunk.nameCode[slot] = validNameCodes[i];
            result[i] = FlatNodeStore.VIRTUAL_NS_BIT | nsIndex;
        }
        return result;
    }
}
