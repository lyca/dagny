package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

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

    public static boolean matchesName(NodeStore store, int nodeId, String uri, String localName, byte requiredKind) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        if (requiredKind >= 0 && store.getNodeKind(nodeId) != requiredKind) {
            return false;
        }
        if (!Objects.equals(localName, store.getLocalName(nodeId))) {
            return false;
        }
        String nodeUri = store.getUri(nodeId);
        return (uri != null && !uri.isEmpty()) ? uri.equals(nodeUri) : (nodeUri == null || nodeUri.isEmpty());
    }

    public static boolean matchesWildcard(NodeStore store, int nodeId, byte requiredKind, int mode, String matchStr) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        if (requiredKind >= 0 && store.getNodeKind(nodeId) != requiredKind) {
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

    public static boolean matchAncestorStep(NodeStore store, int nodeId, String uri, String localName, boolean requireDocumentParent) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        int anc = store.getParent(nodeId);
        while (anc != NodeStore.NULL_NODE) {
            if (matchesName(store, anc, uri, localName, NodeKind.ELEMENT)) {
                if (!requireDocumentParent || isDocumentChild(store, anc)) {
                    return true;
                }
            }
            anc = store.getParent(anc);
        }
        return false;
    }
}
