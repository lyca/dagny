// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.axis;

import de.lyca.dagny.runtime.nodestore.NodeKind;

import java.util.Objects;

/**
 * Standard node filters matching W3C XPath node tests.
 */
public final class NodeFilters {

    private static final NodeFilter ANY_NODE = (store, nodeId) -> true;
    private static final NodeFilter ELEMENTS = (store, nodeId) -> store.getNodeKind(nodeId) == NodeKind.ELEMENT;
    private static final NodeFilter ATTRIBUTES = (store, nodeId) -> store.getNodeKind(nodeId) == NodeKind.ATTRIBUTE;
    private static final NodeFilter NAMESPACES = (store, nodeId) -> store.getNodeKind(nodeId) == NodeKind.NAMESPACE;
    private static final NodeFilter TEXT = (store, nodeId) -> store.getNodeKind(nodeId) == NodeKind.TEXT;
    private static final NodeFilter COMMENTS = (store, nodeId) -> store.getNodeKind(nodeId) == NodeKind.COMMENT;
    private static final NodeFilter PROCESSING_INSTRUCTIONS = (store, nodeId) -> store.getNodeKind(nodeId) == NodeKind.PROCESSING_INSTRUCTION;

    private NodeFilters() {}

    public static NodeFilter anyNode() {
        return ANY_NODE;
    }

    public static NodeFilter elements() {
        return ELEMENTS;
    }

    public static NodeFilter attributes() {
        return ATTRIBUTES;
    }

    public static NodeFilter namespaces() {
        return NAMESPACES;
    }

    public static NodeFilter text() {
        return TEXT;
    }

    public static NodeFilter comments() {
        return COMMENTS;
    }

    public static NodeFilter processingInstructions() {
        return PROCESSING_INSTRUCTIONS;
    }

    public static NodeFilter byKind(byte kind) {
        return (store, nodeId) -> store.getNodeKind(nodeId) == kind;
    }

    public static NodeFilter byNameCode(int nameCode) {
        return (store, nodeId) -> store.getNameCode(nodeId) == nameCode;
    }

    public static NodeFilter elementByFingerprint(int expectedFp) {
        return (store, nodeId) -> store.getNodeKind(nodeId) == NodeKind.ELEMENT
                && store.getFingerprint(nodeId) == expectedFp;
    }

    public static NodeFilter byFingerprint(byte expectedKind, int expectedFp) {
        return (store, nodeId) -> store.getNodeKind(nodeId) == expectedKind
                && store.getFingerprint(nodeId) == expectedFp;
    }

    public static NodeFilter byLocalNameCode(byte expectedKind, int expectedLocalCode) {
        return (store, nodeId) -> store.getNodeKind(nodeId) == expectedKind
                && store.getLocalNameCode(nodeId) == expectedLocalCode;
    }

    public static NodeFilter byUriCode(byte expectedKind, int expectedUriCode) {
        return (store, nodeId) -> store.getNodeKind(nodeId) == expectedKind
                && store.getUriCode(nodeId) == expectedUriCode;
    }

    public static NodeFilter byLocalName(String localName) {
        Objects.requireNonNull(localName, "localName must not be null");
        return (store, nodeId) -> localName.equals(store.getLocalName(nodeId));
    }

    public static NodeFilter byUriAndLocalName(String uri, String localName) {
        Objects.requireNonNull(localName, "localName must not be null");
        return (store, nodeId) -> localName.equals(store.getLocalName(nodeId))
                && Objects.equals(uri, store.getUri(nodeId));
    }
}
