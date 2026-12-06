// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.util.HashMap;
import java.util.Map;

/**
 * Immutable, lock-free snapshot of a compiled {@link NamePool}.
 * All built-in and stylesheet-compiled URIs, prefixes, local names, and QName entries
 * in {@code [0 .. bound)} are flattened into final dense arrays and immutable maps
 * so concurrent virtual-thread lookups incur zero synchronization or parent-chain traversal.
 */
public final class FrozenNamePool {

    private final int uriBound;
    private final int prefixBound;
    private final int localNameBound;
    private final int dynamicBound;

    private final String[] uris;
    private final String[] prefixes;
    private final String[] localNames;
    private final NamePool.QNameEntry[] entries;

    private final Map<String, Integer> uriToCode;
    private final Map<String, Integer> prefixToCode;
    private final Map<String, Integer> localNameToCode;
    private final Map<Long, Integer> qNameToCode;

    private FrozenNamePool(
            String[] uris,
            String[] prefixes,
            String[] localNames,
            NamePool.QNameEntry[] entries,
            Map<String, Integer> uriToCode,
            Map<String, Integer> prefixToCode,
            Map<String, Integer> localNameToCode,
            Map<Long, Integer> qNameToCode
    ) {
        this.uriBound = uris.length;
        this.prefixBound = prefixes.length;
        this.localNameBound = localNames.length;
        this.dynamicBound = entries.length;
        this.uris = uris;
        this.prefixes = prefixes;
        this.localNames = localNames;
        this.entries = entries;
        this.uriToCode = Map.copyOf(uriToCode);
        this.prefixToCode = Map.copyOf(prefixToCode);
        this.localNameToCode = Map.copyOf(localNameToCode);
        this.qNameToCode = Map.copyOf(qNameToCode);
    }

    static FrozenNamePool from(NamePool source) {
        int uBound = Math.max(10, source.uriBound());
        int pBound = Math.max(6, source.prefixBound());
        int lBound = Math.max(1, source.localNameBound());
        int dBound = Math.max(NamePool.DYNAMIC_BASE, source.dynamicBound());

        String[] uArr = new String[uBound];
        Map<String, Integer> uMap = new HashMap<>(uBound * 2);
        for (int i = 0; i < uBound; i++) {
            String u = source.getUriByCode(i);
            if (u != null) {
                uArr[i] = u;
                uMap.putIfAbsent(u, i);
            }
        }

        String[] pArr = new String[pBound];
        Map<String, Integer> pMap = new HashMap<>(pBound * 2);
        for (int i = 0; i < pBound; i++) {
            String p = source.getPrefixByCode(i);
            if (p != null) {
                pArr[i] = p;
                pMap.putIfAbsent(p, i);
            }
        }

        String[] lArr = new String[lBound];
        Map<String, Integer> lMap = new HashMap<>(lBound * 2);
        for (int i = 0; i < lBound; i++) {
            String l = source.getLocalNameByCode(i);
            if (l != null) {
                lArr[i] = l;
                lMap.putIfAbsent(l, i);
            }
        }

        NamePool.QNameEntry[] eArr = new NamePool.QNameEntry[dBound];
        Map<Long, Integer> qMap = new HashMap<>(256);
        for (int i = 0; i < dBound; i++) {
            NamePool.QNameEntry entry = source.getEntry(i);
            if (entry != null) {
                eArr[i] = entry;
                long key = NamePool.packKey(entry.prefixCode(), entry.uriCode(), entry.localNameCode());
                qMap.putIfAbsent(key, i);
            }
        }

        return new FrozenNamePool(uArr, pArr, lArr, eArr, uMap, pMap, lMap, qMap);
    }

    public int uriBound() {
        return uriBound;
    }

    public int prefixBound() {
        return prefixBound;
    }

    public int localNameBound() {
        return localNameBound;
    }

    public int dynamicBound() {
        return dynamicBound;
    }

    public int findUriCode(String uri) {
        if (uri == null || uri.isEmpty()) {
            return NamePool.URI_NONE;
        }
        Integer code = uriToCode.get(uri);
        return code != null ? code : -1;
    }

    public int findPrefixCode(String prefix) {
        if (prefix == null || prefix.isEmpty()) {
            return 0;
        }
        Integer code = prefixToCode.get(prefix);
        return code != null ? code : -1;
    }

    public int findLocalNameCode(String localName) {
        if (localName == null) {
            return -1;
        }
        Integer code = localNameToCode.get(localName);
        return code != null ? code : -1;
    }

    public int findFingerprint(String uri, String localName) {
        if (localName == null) {
            return -1;
        }
        int uCode = findUriCode(uri);
        if (uCode < 0) {
            return -1;
        }
        int lCode = findLocalNameCode(localName);
        if (lCode < 0 || lCode > NamePool.MAX_LOCAL_NAME_CODE || uCode > NamePool.MAX_URI_CODE) {
            return -1;
        }
        return (uCode << 20) | (lCode & 0xFFFFF);
    }

    public Integer findQNameCode(long key) {
        return qNameToCode.get(key);
    }

    public NamePool.QNameEntry getEntry(int nameCode) {
        return (nameCode >= 0 && nameCode < dynamicBound) ? entries[nameCode] : null;
    }

    public String getUriByCode(int uriCode) {
        return (uriCode >= 0 && uriCode < uriBound) ? uris[uriCode] : null;
    }

    public String getPrefixByCode(int prefixCode) {
        return (prefixCode >= 0 && prefixCode < prefixBound) ? prefixes[prefixCode] : null;
    }

    public String getLocalNameByCode(int localNameCode) {
        return (localNameCode >= 0 && localNameCode < localNameBound) ? localNames[localNameCode] : null;
    }
}
