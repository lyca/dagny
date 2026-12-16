// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.util.Arrays;
import java.util.Map;

/**
 * Iterative base-URI resolution shared by {@link FlatNodeStore} and {@link MemorySegmentNodeStore}.
 * Avoids JVM stack recursion on arbitrarily deep XML trees.
 */
final class NodeStoreBaseUriHelper {

    private NodeStoreBaseUriHelper() {}

    static String getBaseUri(
            NodeStore store,
            NamePool namePool,
            String documentUri,
            String baseUri,
            Map<Integer, String> entityBaseUris,
            int nodeId) {
        if (nodeId == NodeStore.NULL_NODE || nodeId < 0
                || NodeStore.isVirtualNamespace(nodeId) || nodeId >= store.nodeCount()) {
            return null;
        }
        String docBase = baseUri != null ? baseUri : documentUri;
        String[] xmlBases = null;
        int xmlBaseCount = 0;
        String resolvedBase = null;
        int curr = nodeId;
        while (curr != NodeStore.NULL_NODE) {
            byte kind = store.getNodeKind(curr);
            switch (kind) {
                case NodeKind.DOCUMENT -> {
                    resolvedBase = docBase;
                    curr = NodeStore.NULL_NODE;
                }
                case NodeKind.NAMESPACE -> {
                    resolvedBase = null;
                    curr = NodeStore.NULL_NODE;
                }
                case NodeKind.PROCESSING_INSTRUCTION -> {
                    int p = store.getParent(curr);
                    if (!entityBaseUris.isEmpty()) {
                        String ent = entityBaseUris.get(curr);
                        String pEnt = (p != NodeStore.NULL_NODE) ? entityBaseUris.get(p) : null;
                        if (ent != null && (pEnt == null || !ent.equals(pEnt))) {
                            resolvedBase = ent;
                            curr = NodeStore.NULL_NODE;
                            break;
                        }
                    }
                    curr = p;
                }
                case NodeKind.ATTRIBUTE, NodeKind.TEXT, NodeKind.COMMENT -> curr = store.getParent(curr);
                case NodeKind.ELEMENT -> {
                    String xmlBase = getXmlBaseAttribute(store, namePool, curr);
                    if (xmlBase != null) {
                        if (xmlBases == null) {
                            xmlBases = new String[8];
                        } else if (xmlBaseCount == xmlBases.length) {
                            xmlBases = Arrays.copyOf(xmlBases, xmlBases.length * 2);
                        }
                        xmlBases[xmlBaseCount++] = xmlBase;
                    }
                    int p = store.getParent(curr);
                    if (!entityBaseUris.isEmpty()) {
                        String ent = entityBaseUris.get(curr);
                        if (ent != null) {
                            String pEnt = (p != NodeStore.NULL_NODE) ? entityBaseUris.get(p) : null;
                            if (!ent.equals(pEnt != null ? pEnt : docBase)) {
                                resolvedBase = ent;
                                curr = NodeStore.NULL_NODE;
                                break;
                            }
                        }
                    }
                    if (p == NodeStore.NULL_NODE) {
                        resolvedBase = docBase;
                    }
                    curr = p;
                }
                default -> {
                    resolvedBase = docBase;
                    curr = NodeStore.NULL_NODE;
                }
            }
        }
        for (int i = xmlBaseCount - 1; i >= 0; i--) {
            resolvedBase = FlatNodeStore.resolveUriString(resolvedBase, xmlBases[i]);
        }
        return resolvedBase;
    }

    private static String getXmlBaseAttribute(NodeStore store, NamePool namePool, int elemId) {
        for (int attr = store.getFirstAttribute(elemId); attr != NodeStore.NULL_NODE;
                attr = store.getNextAttribute(attr)) {
            int code = store.getNameCode(attr);
            if (code != NamePool.NULL_NAME) {
                String local = namePool.getLocalName(code);
                String uri = namePool.getUri(code);
                if ("base".equals(local) && ("http://www.w3.org/XML/1998/namespace".equals(uri)
                        || "xml:base".equals(namePool.getQName(code)))) {
                    CharSequence val = store.getRawValue(attr);
                    return val != null ? val.toString().trim() : "";
                }
            }
        }
        return null;
    }
}
