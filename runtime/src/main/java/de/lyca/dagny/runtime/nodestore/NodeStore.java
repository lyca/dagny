package de.lyca.dagny.runtime.nodestore;

import de.lyca.dagny.runtime.axis.NodeFilter;
import de.lyca.dagny.runtime.error.SourceLocation;

import java.io.IOException;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Minimal primitive interface for tree navigation, node tests, and payload retrieval
 * in the XPath Data Model (XDM) without object allocation.
 *
 * All nodes are identified by a 32-bit primitive integer (nodeId).
 */
public interface NodeStore {

    /**
     * Sentinel value representing a non-existent or null node.
     */
    int NULL_NODE = -1;

    // --- Navigation & Topology ---

    int getDocumentNode();

    int getFirstChild(int nodeId);

    int getNextSibling(int nodeId);

    int getPrevSibling(int nodeId);

    int getParent(int nodeId);

    int getFirstAttribute(int nodeId);

    int getNextAttribute(int attrId);

    // --- Node Tests ---

    byte getNodeKind(int nodeId);

    int getNameCode(int nodeId);

    int getLocalNameCode(int nodeId);

    int getUriCode(int nodeId);

    default int getFingerprint(int nodeId) {
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? getNamePool().getFingerprint(code) : -1;
    }

    NamePool getNamePool();

    default String getLocalName(int nodeId) {
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? getNamePool().getLocalName(code) : null;
    }

    default String getUri(int nodeId) {
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? getNamePool().getUri(code) : null;
    }

    default String getPrefix(int nodeId) {
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? getNamePool().getPrefix(code) : null;
    }

    default String getQName(int nodeId) {
        int code = getNameCode(nodeId);
        return code != NamePool.NULL_NAME ? getNamePool().getQName(code) : null;
    }

    default Map<String, String> getInScopeNamespaces(int nodeId) {
        return Map.of();
    }

    default void iterateNamespaces(int nodeId, IntConsumer consumer) {
    }

    default void iterateNamespaces(int nodeId, NodeFilter filter, IntConsumer consumer) {
        iterateNamespaces(nodeId, id -> {
            if (filter.test(this, id)) {
                consumer.accept(id);
            }
        });
    }

    // --- Payload ---

    CharSequence getRawValue(int nodeId);

    default String getStringValue(int nodeId) {
        CharSequence raw = getRawValue(nodeId);
        return raw != null ? raw.toString() : "";
    }

    void writeStringValue(int nodeId, Appendable out) throws IOException;

    // --- Document Order & Subtree ---

    int compareDocumentOrder(int node1, int node2);

    int getSubtreeEnd(int nodeId);

    int nodeCount();

    default String getDocumentUri() {
        return null;
    }

    default String getBaseUri(int nodeId) {
        return getDocumentUri();
    }

    default long documentId() {
        return System.identityHashCode(this);
    }

    // --- Source Location Tracking ---

    default int getLineNumber(int nodeId) {
        return -1;
    }

    default int getColumnNumber(int nodeId) {
        return -1;
    }

    default SourceLocation getSourceLocation(int nodeId) {
        return SourceLocation.UNKNOWN;
    }
}
