// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.util.Objects;

/**
 * Runtime helpers for bytecode-compiled XSLT template match patterns.
 * Operates directly on {@link NodeStore} node IDs without allocating XDM wrappers.
 */
public final class PatternRuntimeHelper {

    public static final int AXIS_MODE_CHILD = 0;
    public static final int AXIS_MODE_SELF = 1;
    public static final int AXIS_MODE_ATTRIBUTE = 2;
    public static final int AXIS_MODE_NAMESPACE = 3;

    public static final int WILDCARD_ANY = 0;
    public static final int WILDCARD_LOCAL = 1;
    public static final int WILDCARD_URI = 2;
    public static final int WILDCARD_PREFIX = 3;

    private PatternRuntimeHelper() {}

    public static boolean isValidNode(NodeStore store, int nodeId) {
        if (store == null || nodeId < 0) {
            return false;
        }
        if (nodeId < TransientNodeRegistry.SYNTHETIC_ID_START) {
            return nodeId < store.nodeCount();
        }
        return store instanceof FlatNodeStore && FlatNodeStore.isVirtualNamespace(nodeId);
    }

    public static boolean sequenceContainsNode(Sequence seq, NodeStore targetStore, int targetNode) {
        if (seq == null || targetStore == null || targetNode == NodeStore.NULL_NODE) {
            return false;
        }
        if (seq instanceof NodeItem ni) {
            return ni.nodeStore() == targetStore && ni.nodeId() == targetNode;
        }
        if (seq instanceof NodeSequence ns) {
            if (ns.nodeStore() != targetStore) {
                return false;
            }
            int[] ids = ns.nodeIds();
            int len = ns.size();
            for (int i = 0; i < len; i++) {
                if (ids[i] == targetNode) {
                    return true;
                }
            }
            return false;
        }
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni && ni.nodeStore() == targetStore && ni.nodeId() == targetNode) {
                return true;
            }
        }
        return false;
    }

    public static boolean matchesName(NodeStore store, int nodeId, String uri, String localName, byte requiredKind) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        return matchesValidName(store, nodeId, uri, localName, requiredKind);
    }

    private static boolean matchesValidName(
            NodeStore store, int nodeId, String uri, String localName, byte requiredKind) {
        if (requiredKind != -1 && store.getNodeKind(nodeId) != requiredKind) {
            return false;
        }
        if (!Objects.equals(localName, store.getLocalName(nodeId))) {
            return false;
        }
        return matchesValidUri(store, nodeId, uri);
    }

    public static boolean matchesWildcard(NodeStore store, int nodeId, byte requiredKind, int mode, String matchStr) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        if (requiredKind != -1 && store.getNodeKind(nodeId) != requiredKind) {
            return false;
        }
        return switch (mode) {
            case WILDCARD_ANY -> true;
            case WILDCARD_LOCAL -> Objects.equals(matchStr, store.getLocalName(nodeId));
            case WILDCARD_URI -> {
                if (store.getNameCode(nodeId) < 0) {
                    yield false;
                }
                String targetUri = matchStr != null ? matchStr : "";
                String nodeUri = store.getUri(nodeId);
                yield targetUri.equals(nodeUri != null ? nodeUri : "");
            }
            case WILDCARD_PREFIX -> {
                if (store.getNameCode(nodeId) < 0) {
                    yield false;
                }
                yield Objects.equals(matchStr, store.getPrefix(nodeId));
            }
            default -> false;
        };
    }

    public static boolean matchesKind(NodeStore store, int nodeId, int axisMode, byte kind, String localName) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        byte nodeKind = store.getNodeKind(nodeId);
        if (axisMode == AXIS_MODE_CHILD) {
            if (nodeKind == NodeKind.ATTRIBUTE || nodeKind == NodeKind.NAMESPACE || nodeKind == NodeKind.DOCUMENT) {
                return false;
            }
        } else if (axisMode == AXIS_MODE_ATTRIBUTE) {
            if (nodeKind != NodeKind.ATTRIBUTE) {
                return false;
            }
        } else if (axisMode == AXIS_MODE_NAMESPACE) {
            if (nodeKind != NodeKind.NAMESPACE) {
                return false;
            }
        }
        if (kind != NodeKind.ANY && nodeKind != kind) {
            return false;
        }
        if (localName != null) {
            return Objects.equals(localName, store.getLocalName(nodeId));
        }
        return true;
    }

    public static boolean isDocumentChild(NodeStore store, int nodeId) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        int parent = store.getParent(nodeId);
        return parent != NodeStore.NULL_NODE && store.getNodeKind(parent) == NodeKind.DOCUMENT;
    }

    public static boolean hasDocumentRoot(NodeStore store, int nodeId) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        int p = nodeId;
        while (true) {
            int parent = store.getParent(p);
            if (parent == NodeStore.NULL_NODE) {
                break;
            }
            p = parent;
        }
        return store.getNodeKind(p) == NodeKind.DOCUMENT;
    }

    public static boolean matchAncestorStep(
            NodeStore store, int nodeId, String uri, String localName, boolean requireDocumentParent) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        int anc = store.getParent(nodeId);
        while (anc != NodeStore.NULL_NODE) {
            if (store.getNodeKind(anc) == NodeKind.ELEMENT
                    && Objects.equals(localName, store.getLocalName(anc))
                    && matchesValidUri(store, anc, uri)) {
                if (!requireDocumentParent) {
                    return true;
                }
                int parent = store.getParent(anc);
                if (parent != NodeStore.NULL_NODE && store.getNodeKind(parent) == NodeKind.DOCUMENT) {
                    return true;
                }
            }
            anc = store.getParent(anc);
        }
        return false;
    }

    private static boolean matchesValidUri(NodeStore store, int nodeId, String uri) {
        String nodeUri = store.getUri(nodeId);
        return (uri != null && !uri.isEmpty()) ? uri.equals(nodeUri) : (nodeUri == null || nodeUri.isEmpty());
    }

    public static void rethrowIfFatalPatternError(Throwable t) {
        if (t instanceof XsltStaticError se) {
            throw se;
        }
        if (t instanceof XsltDynamicError de && "XTDE0640".equals(de.errorCode())) {
            throw de;
        }
        if (t instanceof Error err) {
            throw err;
        }
    }

    public static boolean isChildPositionMatchingName(
            NodeStore store, int nodeId, String uri, String localName, long targetPos) {
        if (targetPos <= 0 || !isValidNode(store, nodeId)) {
            return false;
        }
        long pos = 1;
        int prev = store.getPrevSibling(nodeId);
        while (prev != NodeStore.NULL_NODE) {
            if (matchesValidName(store, prev, uri, localName, NodeKind.ELEMENT)) {
                if (++pos > targetPos) {
                    return false;
                }
            }
            prev = store.getPrevSibling(prev);
        }
        return pos == targetPos;
    }

    public static boolean isLastChildMatchingName(NodeStore store, int nodeId, String uri, String localName) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        int next = store.getNextSibling(nodeId);
        while (next != NodeStore.NULL_NODE) {
            if (matchesValidName(store, next, uri, localName, NodeKind.ELEMENT)) {
                return false;
            }
            next = store.getNextSibling(next);
        }
        return true;
    }

    public static boolean isChildPositionMatchingWildcard(
            NodeStore store, int nodeId, int mode, String matchStr, long targetPos) {
        if (targetPos <= 0 || !isValidNode(store, nodeId)) {
            return false;
        }
        long pos = 1;
        int prev = store.getPrevSibling(nodeId);
        while (prev != NodeStore.NULL_NODE) {
            if (matchesWildcard(store, prev, NodeKind.ELEMENT, mode, matchStr)) {
                if (++pos > targetPos) {
                    return false;
                }
            }
            prev = store.getPrevSibling(prev);
        }
        return pos == targetPos;
    }

    public static boolean isLastChildMatchingWildcard(NodeStore store, int nodeId, int mode, String matchStr) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        int next = store.getNextSibling(nodeId);
        while (next != NodeStore.NULL_NODE) {
            if (matchesWildcard(store, next, NodeKind.ELEMENT, mode, matchStr)) {
                return false;
            }
            next = store.getNextSibling(next);
        }
        return true;
    }

    public static boolean isChildPositionMatchingKind(
            NodeStore store, int nodeId, byte kind, String cleanName, long targetPos) {
        if (targetPos <= 0 || !isValidNode(store, nodeId)) {
            return false;
        }
        long pos = 1;
        int prev = store.getPrevSibling(nodeId);
        while (prev != NodeStore.NULL_NODE) {
            if (matchesKind(store, prev, AXIS_MODE_CHILD, kind, cleanName)) {
                if (++pos > targetPos) {
                    return false;
                }
            }
            prev = store.getPrevSibling(prev);
        }
        return pos == targetPos;
    }

    public static boolean isLastChildMatchingKind(NodeStore store, int nodeId, byte kind, String cleanName) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        int next = store.getNextSibling(nodeId);
        while (next != NodeStore.NULL_NODE) {
            if (matchesKind(store, next, AXIS_MODE_CHILD, kind, cleanName)) {
                return false;
            }
            next = store.getNextSibling(next);
        }
        return true;
    }
}
