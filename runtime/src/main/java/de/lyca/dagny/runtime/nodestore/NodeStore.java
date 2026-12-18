// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import de.lyca.dagny.runtime.axis.NodeFilter;
import de.lyca.dagny.runtime.error.SourceLocation;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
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

    /**
     * Bit flag distinguishing lazily allocated virtual namespace node IDs from stored nodes.
     */
    int VIRTUAL_NS_BIT = 0x4000_0000;

    static boolean isVirtualNamespace(int nodeId) {
        return (nodeId & VIRTUAL_NS_BIT) != 0 && nodeId >= 0;
    }

    // --- Navigation & Topology ---

    int getDocumentNode();

    default int getDocumentElement() {
        int doc = getDocumentNode();
        if (doc == NULL_NODE) return NULL_NODE;
        for (int child = getFirstChild(doc); child != NULL_NODE; child = getNextSibling(child)) {
            if (getNodeKind(child) == NodeKind.ELEMENT) {
                return child;
            }
        }
        return NULL_NODE;
    }

    int getFirstChild(int nodeId);

    int getNextSibling(int nodeId);

    int getPrevSibling(int nodeId);

    int getParent(int nodeId);

    int getFirstAttribute(int nodeId);

    int getNextAttribute(int attrId);

    default String getAttribute(int elemId, String nsUri, String localName) {
        if (elemId == NULL_NODE || getNodeKind(elemId) != NodeKind.ELEMENT) {
            return null;
        }
        for (int attr = getFirstAttribute(elemId); attr != NULL_NODE; attr = getNextAttribute(attr)) {
            if (Objects.equals(localName, getLocalName(attr))) {
                String uri = getUri(attr);
                String effectiveUri = uri != null ? uri : "";
                String targetUri = nsUri != null ? nsUri : "";
                if (targetUri.equals(effectiveUri)) {
                    CharSequence val = getRawValue(attr);
                    return val != null ? val.toString() : "";
                }
            }
        }
        return null;
    }

    default String getAttribute(int elemId, String name) {
        if (elemId == NULL_NODE || getNodeKind(elemId) != NodeKind.ELEMENT) {
            return null;
        }
        for (int attr = getFirstAttribute(elemId); attr != NULL_NODE; attr = getNextAttribute(attr)) {
            String qName = getQName(attr);
            String local = getLocalName(attr);
            if (Objects.equals(name, qName) || Objects.equals(name, local)) {
                CharSequence val = getRawValue(attr);
                return val != null ? val.toString() : "";
            }
        }
        return null;
    }

    default boolean hasAttribute(int elemId, String nsUri, String localName) {
        return getAttribute(elemId, nsUri, localName) != null;
    }

    default boolean hasAttribute(int elemId, String name) {
        return getAttribute(elemId, name) != null;
    }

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

    default boolean hasDeclaredNamespaces(int elemId) {
        return false;
    }

    default void forEachDeclaredNamespace(int elemId, BiConsumer<String, String> consumer) {
    }

    default String lookupNamespaceUri(int nodeId, String prefix) {
        return getInScopeNamespaces(nodeId).get(prefix != null ? prefix : "");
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

    /**
     * Copies up to {@code maxLen} characters of a node's raw value starting at {@code srcOffset}
     * into {@code dst} starting at {@code dstOffset}, returning the number of characters copied
     * (or {@code 0} if {@code srcOffset} is at or past the end of the value).
     */
    default int copyRawValue(int nodeId, int srcOffset, char[] dst, int dstOffset, int maxLen) {
        Objects.requireNonNull(dst, "dst must not be null");
        if (srcOffset < 0) {
            throw new IndexOutOfBoundsException("srcOffset: " + srcOffset);
        }
        Objects.checkFromIndexSize(dstOffset, maxLen, dst.length);
        CharSequence raw = getRawValue(nodeId);
        if (raw == null) {
            return 0;
        }
        int total = raw.length();
        if (srcOffset >= total || maxLen == 0) {
            return 0;
        }
        int n = Math.min(maxLen, total - srcOffset);
        if (raw instanceof String s) {
            s.getChars(srcOffset, srcOffset + n, dst, dstOffset);
        } else if (raw instanceof CharSequenceSlice slice) {
            System.arraycopy(slice.buffer(), slice.offset() + srcOffset, dst, dstOffset, n);
        } else if (raw instanceof OffHeapCharSequenceSlice offHeap) {
            offHeap.copyChars(srcOffset, dst, dstOffset, n);
        } else {
            for (int i = 0; i < n; i++) {
                dst[dstOffset + i] = raw.charAt(srcOffset + i);
            }
        }
        return n;
    }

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

    default boolean isCdata(int nodeId) {
        return false;
    }

    default DtdMetadata getDtdMetadata() {
        return null;
    }
}
