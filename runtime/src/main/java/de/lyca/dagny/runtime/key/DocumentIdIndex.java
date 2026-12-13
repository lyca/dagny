// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.key;

import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.NodeSequence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lazy, iteratively constructed O(1) hash index per {@code (Controller, NodeStore, docRoot)}
 * for {@code fn:id()}, {@code fn:idref()}, and {@code fn:element-with-id()}.
 */
final class DocumentIdIndex {

    private final NodeStore store;
    private final int docRoot;
    private final int docEnd;
    private final DtdMetadata dtd;
    private final int idLocalCode;
    private final int xmlUriCode;

    private Map<String, IntBucket> idMap;
    private Map<String, IntBucket> idrefMap;

    DocumentIdIndex(NodeStore store, int docRoot) {
        this.store = store;
        this.docRoot = docRoot;
        this.docEnd = store.getSubtreeEnd(docRoot);
        this.dtd = store.getDtdMetadata();
        NamePool pool = store.getNamePool();
        this.idLocalCode = pool != null ? pool.findLocalNameCode("id") : -1;
        this.xmlUriCode = pool != null ? pool.findUriCode(NamePool.NS_XML) : -1;
    }

    int docRoot() {
        return docRoot;
    }

    NodeSequence lookupIds(List<String> idTokens) {
        Map<String, IntBucket> map = ensureIdMap();
        if (map.isEmpty()) {
            return NodeSequence.empty(store);
        }
        return lookupBuckets(map, idTokens);
    }

    NodeSequence lookupIdrefs(List<String> idTokens) {
        Map<String, IntBucket> map = ensureIdrefMap();
        if (map.isEmpty()) {
            return NodeSequence.empty(store);
        }
        return lookupBuckets(map, idTokens);
    }

    private NodeSequence lookupBuckets(Map<String, IntBucket> map, List<String> tokens) {
        int count = tokens.size();
        if (count == 1) {
            IntBucket bucket = map.get(tokens.get(0));
            if (bucket == null || bucket.size() == 0) {
                return NodeSequence.empty(store);
            }
            return NodeSequence.ofCanonical(store, bucket.rawIds(), bucket.size());
        }
        List<IntBucket> hits = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            IntBucket bucket = map.get(tokens.get(i));
            if (bucket != null && bucket.size() > 0) {
                hits.add(bucket);
            }
        }
        return IntBucket.toNodeSequence(store, hits, docRoot, docRoot, false);
    }

    private Map<String, IntBucket> ensureIdMap() {
        if (idMap != null) {
            return idMap;
        }
        if (dtd == null && idLocalCode < 0) {
            idMap = Map.of();
            return idMap;
        }
        Map<String, IntBucket> map = new HashMap<>();
        boolean hasDtd = dtd != null;
        for (int nodeId = docRoot; nodeId <= docEnd; nodeId++) {
            if (store.getNodeKind(nodeId) != NodeKind.ATTRIBUTE) {
                continue;
            }
            boolean isId = hasDtd
                    ? (dtd.isIdAttribute(nodeId)
                            || (idLocalCode >= 0
                                    && store.getLocalNameCode(nodeId) == idLocalCode
                                    && store.getUriCode(nodeId) == xmlUriCode))
                    : (store.getLocalNameCode(nodeId) == idLocalCode);
            if (!isId) {
                continue;
            }
            CharSequence raw = store.getRawValue(nodeId);
            if (raw == null || raw.isEmpty()) {
                continue;
            }
            String attrVal = raw.toString().trim();
            if (attrVal.isEmpty()) {
                continue;
            }
            int elemId = store.getParent(nodeId);
            if (elemId != NodeStore.NULL_NODE) {
                map.computeIfAbsent(attrVal, _ -> new IntBucket()).add(elemId);
            }
        }
        idMap = map;
        return map;
    }

    private Map<String, IntBucket> ensureIdrefMap() {
        if (idrefMap != null) {
            return idrefMap;
        }
        if (dtd == null || !dtd.hasAttributeTypes()) {
            idrefMap = Map.of();
            return idrefMap;
        }
        Map<String, IntBucket> map = new HashMap<>();
        for (int nodeId = docRoot; nodeId <= docEnd; nodeId++) {
            if (store.getNodeKind(nodeId) == NodeKind.ATTRIBUTE && dtd.isIdrefAttribute(nodeId)) {
                CharSequence raw = store.getRawValue(nodeId);
                if (raw != null && !raw.isEmpty()) {
                    addSplitTokens(raw.toString(), nodeId, map);
                }
            }
        }
        idrefMap = map;
        return map;
    }

    static void collectWhitespaceTokens(String input, List<String> out) {
        int len = input.length();
        int i = 0;
        while (i < len) {
            while (i < len && input.charAt(i) <= ' ') {
                i++;
            }
            int start = i;
            while (i < len && input.charAt(i) > ' ') {
                i++;
            }
            if (start < i) {
                out.add((start == 0 && i == len) ? input : input.substring(start, i));
            }
        }
    }

    private static void addSplitTokens(String attrVal, int attrId, Map<String, IntBucket> map) {
        int len = attrVal.length();
        int i = 0;
        while (i < len) {
            while (i < len && attrVal.charAt(i) <= ' ') {
                i++;
            }
            int start = i;
            while (i < len && attrVal.charAt(i) > ' ') {
                i++;
            }
            if (start < i) {
                String token = (start == 0 && i == len) ? attrVal : attrVal.substring(start, i);
                map.computeIfAbsent(token, _ -> new IntBucket()).add(attrId);
            }
        }
    }
}
