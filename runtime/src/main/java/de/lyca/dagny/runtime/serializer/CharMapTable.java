// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import java.util.Map;

/**
 * Compact immutable primitive {@code int -> String} lookup table for XSLT 3.0 / Serialization 3.1
 * {@code use-character-maps} entries (single Unicode codepoints mapped to replacement strings).
 *
 * <p>Uses min/max codepoint bounds plus a 128-bit ASCII presence mask to reject unmapped characters
 * in O(1) without hashing or allocation, backed by an open-addressing hash table.</p>
 */
final class CharMapTable {
    private static final float LOAD_FACTOR = 0.65f;
    private static final int MIN_CAPACITY = 8;
    private static final int MAX_CAPACITY = 1 << 30;

    private final int minCp;
    private final int maxCp;
    private final long asciiLo;
    private final long asciiHi;
    private final int[] keys;
    private final String[] values;
    private final int mask;

    private CharMapTable(int minCp, int maxCp, long asciiLo, long asciiHi, int[] keys, String[] values) {
        this.minCp = minCp;
        this.maxCp = maxCp;
        this.asciiLo = asciiLo;
        this.asciiHi = asciiHi;
        this.keys = keys;
        this.values = values;
        this.mask = keys.length - 1;
    }

    static CharMapTable from(Map<String, String> characterMaps) {
        if (characterMaps == null || characterMaps.isEmpty()) {
            return null;
        }
        int cap = tableSizeFor(Math.max(MIN_CAPACITY, (int) (characterMaps.size() / LOAD_FACTOR) + 1));
        int[] keys = new int[cap];
        String[] values = new String[cap];
        int mask = cap - 1;

        int minCp = Integer.MAX_VALUE;
        int maxCp = Integer.MIN_VALUE;
        long asciiLo = 0L;
        long asciiHi = 0L;
        int count = 0;

        for (Map.Entry<String, String> entry : characterMaps.entrySet()) {
            String key = entry.getKey();
            String val = entry.getValue();
            if (key == null || key.isEmpty() || val == null) {
                continue;
            }
            int cp = key.codePointAt(0);
            if (Character.charCount(cp) != key.length()) {
                continue;
            }
            if (cp < minCp) {
                minCp = cp;
            }
            if (cp > maxCp) {
                maxCp = cp;
            }
            if (cp < 64) {
                asciiLo |= (1L << cp);
            } else if (cp < 128) {
                asciiHi |= (1L << (cp - 64));
            }

            int slot = mix(cp) & mask;
            while (true) {
                if (values[slot] == null) {
                    keys[slot] = cp;
                    values[slot] = val;
                    count++;
                    break;
                }
                if (keys[slot] == cp) {
                    values[slot] = val;
                    break;
                }
                slot = (slot + 1) & mask;
            }
        }
        if (count == 0) {
            return null;
        }
        return new CharMapTable(minCp, maxCp, asciiLo, asciiHi, keys, values);
    }

    String get(int cp) {
        if (cp < minCp || cp > maxCp) {
            return null;
        }
        if (cp < 128) {
            long maskBits = cp < 64 ? asciiLo : asciiHi;
            if ((maskBits & (1L << cp)) == 0L) {
                return null;
            }
        }
        int slot = mix(cp) & mask;
        while (true) {
            String v = values[slot];
            if (v == null) {
                return null;
            }
            if (keys[slot] == cp) {
                return v;
            }
            slot = (slot + 1) & mask;
        }
    }

    private static int mix(int k) {
        k ^= (k >>> 16);
        k *= 0x85ebca6b;
        k ^= (k >>> 13);
        k *= 0xc2b2ae35;
        return k ^ (k >>> 16);
    }

    private static int tableSizeFor(int cap) {
        int n = Integer.highestOneBit(Math.max(cap - 1, 1)) << 1;
        return Math.min(Math.max(n, MIN_CAPACITY), MAX_CAPACITY);
    }
}
