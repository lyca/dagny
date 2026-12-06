// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.util.Arrays;
import java.util.Objects;

/**
 * Lightweight open-addressed {@code int[] -> int[]} cache mapping fingerprints from an external
 * source {@link NamePool} to a compiled stylesheet's target {@link NamePool} without copying
 * the underlying {@link NodeStore} or mutating frozen stylesheet pools.
 *
 * <p>Thread-confined to a single transformation {@code Controller}.</p>
 */
public final class FingerprintRemappingTable {

    private static final int EMPTY_KEY = -1;
    private static final int INITIAL_CAPACITY = 64;

    private final NamePool sourcePool;
    private final NamePool targetPool;

    private int[] keys;
    private int[] values;
    private int mask;
    private int size;
    private int resizeThreshold;

    public FingerprintRemappingTable(NamePool sourcePool, NamePool targetPool) {
        this.sourcePool = Objects.requireNonNull(sourcePool, "sourcePool must not be null");
        this.targetPool = Objects.requireNonNull(targetPool, "targetPool must not be null");
        this.keys = new int[INITIAL_CAPACITY];
        this.values = new int[INITIAL_CAPACITY];
        Arrays.fill(this.keys, EMPTY_KEY);
        this.mask = INITIAL_CAPACITY - 1;
        this.resizeThreshold = (INITIAL_CAPACITY * 2) / 3;
    }

    public NamePool sourcePool() {
        return sourcePool;
    }

    public NamePool targetPool() {
        return targetPool;
    }

    /**
     * Remaps a {@code sourceFingerprint} from {@code sourcePool} to the corresponding
     * fingerprint in {@code targetPool} using a read-only {@link NamePool#findFingerprint} lookup.
     *
     * @return the mapped stylesheet fingerprint, or {@code -1} if absent in {@code targetPool}
     */
    public int remap(int sourceFingerprint) {
        if (sourceFingerprint < 0) {
            return -1;
        }
        int idx = mix(sourceFingerprint) & mask;
        while (true) {
            int k = keys[idx];
            if (k == sourceFingerprint) {
                return values[idx];
            }
            if (k == EMPTY_KEY) {
                int targetFp = resolveTargetFingerprint(sourceFingerprint);
                insertAt(idx, sourceFingerprint, targetFp);
                return targetFp;
            }
            idx = (idx + 1) & mask;
        }
    }

    private int resolveTargetFingerprint(int sourceFingerprint) {
        int uCode = (sourceFingerprint >>> 20) & NamePool.MAX_URI_CODE;
        int lCode = sourceFingerprint & NamePool.MAX_LOCAL_NAME_CODE;
        String local = sourcePool.getLocalNameByCode(lCode);
        if (local == null) {
            return -1;
        }
        String uri = uCode == NamePool.URI_NONE ? NamePool.NS_NONE : sourcePool.getUriByCode(uCode);
        return targetPool.findFingerprint(uri != null ? uri : NamePool.NS_NONE, local);
    }

    private void insertAt(int slot, int key, int value) {
        keys[slot] = key;
        values[slot] = value;
        if (++size >= resizeThreshold) {
            rehash();
        }
    }

    private void rehash() {
        int newCap = keys.length << 1;
        int newMask = newCap - 1;
        int[] newKeys = new int[newCap];
        int[] newValues = new int[newCap];
        Arrays.fill(newKeys, EMPTY_KEY);

        for (int i = 0; i < keys.length; i++) {
            int k = keys[i];
            if (k != EMPTY_KEY) {
                int slot = mix(k) & newMask;
                while (newKeys[slot] != EMPTY_KEY) {
                    slot = (slot + 1) & newMask;
                }
                newKeys[slot] = k;
                newValues[slot] = values[i];
            }
        }
        this.keys = newKeys;
        this.values = newValues;
        this.mask = newMask;
        this.resizeThreshold = (newCap * 2) / 3;
    }

    private static int mix(int x) {
        x ^= (x >>> 16);
        x *= 0x85ebca6b;
        x ^= (x >>> 13);
        return x;
    }
}
