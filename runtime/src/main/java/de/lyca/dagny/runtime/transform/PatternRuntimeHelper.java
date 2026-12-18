// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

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

    private static final String XML_NS = "http://www.w3.org/XML/1998/namespace";
    private static final String XS_NS = "http://www.w3.org/2001/XMLSchema";

    private PatternRuntimeHelper() {}

    public static boolean isValidNode(NodeStore store, int nodeId) {
        if (store == null || nodeId < 0) {
            return false;
        }
        if (nodeId < TransientNodeRegistry.SYNTHETIC_ID_START) {
            return nodeId < store.nodeCount();
        }
        return NodeStore.isVirtualNamespace(nodeId);
    }

    public static boolean hasMatchTarget(Controller ctrl, NodeStore store, int nodeId) {
        if (isValidNode(store, nodeId)) {
            return true;
        }
        if (ctrl == null) {
            return false;
        }
        if (TransientNodeRegistry.isSyntheticId(nodeId)) {
            return ctrl.getSyntheticItem(nodeId) != null;
        }
        return nodeId == NodeStore.NULL_NODE && ctrl.currentIterationItem() != null;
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

    public static boolean matchesKind(
            NodeStore store,
            int nodeId,
            int axisMode,
            byte kind,
            String name,
            byte elemKind,
            String elemName,
            String typeName
    ) {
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
        if (kind == NodeKind.DOCUMENT) {
            if (elemKind >= 0) {
                int elemChild = NodeStore.NULL_NODE;
                for (int c = store.getFirstChild(nodeId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                    byte ck = store.getNodeKind(c);
                    if (ck == NodeKind.ELEMENT) {
                        if (elemChild != NodeStore.NULL_NODE) {
                            return false;
                        }
                        elemChild = c;
                    } else if (ck == NodeKind.TEXT) {
                        String txt = store.getStringValue(c);
                        if (txt != null && !txt.isBlank()) {
                            return false;
                        }
                    }
                }
                if (elemChild == NodeStore.NULL_NODE) {
                    return false;
                }
                return matchesKind(store, elemChild, AXIS_MODE_CHILD, elemKind, elemName, (byte) -1, null, typeName);
            }
            return true;
        }
        if (!matchesKindName(store, nodeId, kind, name)) {
            return false;
        }
        return typeName == null || matchesKindType(nodeKind, typeName);
    }

    public static boolean matchesKindName(NodeStore store, int nodeId, byte kind, String name) {
        if (name == null || name.equals("*")) {
            return true;
        }
        return matchesKindName(store.getLocalName(nodeId), store.getUri(nodeId), kind, name);
    }

    public static boolean matchesKindName(String local, String uri, byte kind, String name) {
        if (name == null || name.equals("*")) {
            return true;
        }
        if (kind == NodeKind.PROCESSING_INSTRUCTION) {
            return Objects.equals(name, local);
        }
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close > 0) {
                String targetUri = name.substring(2, close);
                boolean uriMatches = !targetUri.isEmpty() ? targetUri.equals(uri) : (uri == null || uri.isEmpty());
                return Objects.equals(name.substring(close + 1), local) && uriMatches;
            }
        }
        if (name.startsWith("xml:")) {
            return Objects.equals(name.substring(4), local) && XML_NS.equals(uri);
        }
        if (name.indexOf(':') >= 0) {
            return false;
        }
        return Objects.equals(name, local) && (uri == null || uri.isEmpty());
    }

    public static boolean matchesKindType(byte nodeKind, String typeName) {
        if (typeName == null) {
            return true;
        }
        String uri = null;
        String local = typeName;
        if (typeName.startsWith("Q{")) {
            int close = typeName.indexOf('}');
            if (close > 0) {
                uri = typeName.substring(2, close);
                local = typeName.substring(close + 1);
            }
        } else {
            int colon = typeName.indexOf(':');
            if (colon >= 0) {
                String pfx = typeName.substring(0, colon);
                local = typeName.substring(colon + 1);
                if ("xs".equals(pfx) || "xsd".equals(pfx)) {
                    uri = XS_NS;
                }
            }
        }
        if (uri != null && !uri.isEmpty() && !XS_NS.equals(uri)) {
            return false;
        }
        if (nodeKind == NodeKind.ATTRIBUTE) {
            return "untypedAtomic".equals(local) || "anySimpleType".equals(local) || "anyAtomicType".equals(local);
        }
        if (nodeKind == NodeKind.ELEMENT) {
            return "untyped".equals(local) || "anyType".equals(local);
        }
        return false;
    }

    public static boolean matchesPredicateResult(Sequence res, long currentPos) {
        if (res != null && res.size() == 1 && res.head() instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
            return NumericOperations.matchesPosition(ai, currentPos);
        }
        return XdmCoercion.effectiveBooleanValue(res);
    }

    public static void pushSingletonIteration(Controller ctrl, NodeStore store, int nodeId) {
        if (ctrl != null) {
            Sequence seq = TransformRuntime.contextItem(ctrl, store, nodeId);
            Item item = seq != null ? seq.head() : null;
            ctrl.pushIteration(1, 1, item);
        }
    }

    private static boolean isNumeric(AtomicType type) {
        return type == AtomicType.INTEGER || type == AtomicType.DECIMAL
                || type == AtomicType.DOUBLE || type == AtomicType.FLOAT;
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
        if (t instanceof StaticError se) {
            throw se;
        }
        if (t instanceof DynamicError de && "XTDE0640".equals(de.errorCode())) {
            throw de;
        }
        if (t instanceof IllegalStateException ise
                && ise.getMessage() != null
                && ise.getMessage().startsWith("Unexpected AST")) {
            throw ise;
        }
        if (t instanceof Error err) {
            throw err;
        }
    }

    public static boolean isFirstChildSameName(NodeStore store, int nodeId) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        int targetFp = store.getFingerprint(nodeId);
        int prev = store.getPrevSibling(nodeId);
        while (prev != NodeStore.NULL_NODE) {
            if (store.getNodeKind(prev) == NodeKind.ELEMENT && store.getFingerprint(prev) == targetFp) {
                return false;
            }
            prev = store.getPrevSibling(prev);
        }
        return true;
    }

    public static boolean isLastChildSameName(NodeStore store, int nodeId) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        int targetFp = store.getFingerprint(nodeId);
        int next = store.getNextSibling(nodeId);
        while (next != NodeStore.NULL_NODE) {
            if (store.getNodeKind(next) == NodeKind.ELEMENT && store.getFingerprint(next) == targetFp) {
                return false;
            }
            next = store.getNextSibling(next);
        }
        return true;
    }

    public static boolean isChildPositionMatchingName(
            NodeStore store, int nodeId, String uri, String localName, long targetPos) {
        if (targetPos <= 0 || !isValidNode(store, nodeId)) {
            return false;
        }
        int targetFp = store.getNamePool().findFingerprint(uri != null ? uri : "", localName);
        if (targetFp < 0) {
            return false;
        }
        long pos = 1;
        int prev = store.getPrevSibling(nodeId);
        if (targetPos == 1L) {
            while (prev != NodeStore.NULL_NODE) {
                if (store.getNodeKind(prev) == NodeKind.ELEMENT && store.getFingerprint(prev) == targetFp) {
                    return false;
                }
                prev = store.getPrevSibling(prev);
            }
            return true;
        }
        while (prev != NodeStore.NULL_NODE) {
            if (store.getNodeKind(prev) == NodeKind.ELEMENT && store.getFingerprint(prev) == targetFp) {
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
        int targetFp = store.getNamePool().findFingerprint(uri != null ? uri : "", localName);
        if (targetFp < 0) {
            return true;
        }
        int next = store.getNextSibling(nodeId);
        while (next != NodeStore.NULL_NODE) {
            if (store.getNodeKind(next) == NodeKind.ELEMENT && store.getFingerprint(next) == targetFp) {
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
            NodeStore store, int nodeId, byte kind, String name, byte elemKind, String elemName, String typeName, long targetPos) {
        if (targetPos <= 0 || !isValidNode(store, nodeId)) {
            return false;
        }
        long pos = 1;
        int prev = store.getPrevSibling(nodeId);
        while (prev != NodeStore.NULL_NODE) {
            if (matchesKind(store, prev, AXIS_MODE_CHILD, kind, name, elemKind, elemName, typeName)) {
                if (++pos > targetPos) {
                    return false;
                }
            }
            prev = store.getPrevSibling(prev);
        }
        return pos == targetPos;
    }

    public static boolean isLastChildMatchingKind(
            NodeStore store, int nodeId, byte kind, String name, byte elemKind, String elemName, String typeName) {
        if (!isValidNode(store, nodeId)) {
            return false;
        }
        int next = store.getNextSibling(nodeId);
        while (next != NodeStore.NULL_NODE) {
            if (matchesKind(store, next, AXIS_MODE_CHILD, kind, name, elemKind, elemName, typeName)) {
                return false;
            }
            next = store.getNextSibling(next);
        }
        return true;
    }

    public static int pushChildStepIterationName(
            Controller ctrl, NodeStore store, int nodeId, String uri, String localName) {
        int pos = 1;
        int total = 1;
        if (isValidNode(store, nodeId)) {
            int prev = store.getPrevSibling(nodeId);
            while (prev != NodeStore.NULL_NODE) {
                if (matchesName(store, prev, uri, localName, NodeKind.ELEMENT)) {
                    pos++;
                }
                prev = store.getPrevSibling(prev);
            }
            total = pos;
            int next = store.getNextSibling(nodeId);
            while (next != NodeStore.NULL_NODE) {
                if (matchesName(store, next, uri, localName, NodeKind.ELEMENT)) {
                    total++;
                }
                next = store.getNextSibling(next);
            }
        }
        if (ctrl != null) {
            ctrl.pushIteration(pos, total);
        }
        return pos;
    }

    public static int pushChildStepIterationWildcard(
            Controller ctrl, NodeStore store, int nodeId, int mode, String matchStr) {
        int pos = 1;
        int total = 1;
        if (isValidNode(store, nodeId)) {
            int prev = store.getPrevSibling(nodeId);
            while (prev != NodeStore.NULL_NODE) {
                if (matchesWildcard(store, prev, NodeKind.ELEMENT, mode, matchStr)) {
                    pos++;
                }
                prev = store.getPrevSibling(prev);
            }
            total = pos;
            int next = store.getNextSibling(nodeId);
            while (next != NodeStore.NULL_NODE) {
                if (matchesWildcard(store, next, NodeKind.ELEMENT, mode, matchStr)) {
                    total++;
                }
                next = store.getNextSibling(next);
            }
        }
        if (ctrl != null) {
            ctrl.pushIteration(pos, total);
        }
        return pos;
    }

    public static int pushChildStepIterationKind(
            Controller ctrl, NodeStore store, int nodeId, byte kind, String name,
            byte elemKind, String elemName, String typeName) {
        int pos = 1;
        int total = 1;
        if (isValidNode(store, nodeId)) {
            int prev = store.getPrevSibling(nodeId);
            while (prev != NodeStore.NULL_NODE) {
                if (matchesKind(store, prev, AXIS_MODE_CHILD, kind, name, elemKind, elemName, typeName)) {
                    pos++;
                }
                prev = store.getPrevSibling(prev);
            }
            total = pos;
            int next = store.getNextSibling(nodeId);
            while (next != NodeStore.NULL_NODE) {
                if (matchesKind(store, next, AXIS_MODE_CHILD, kind, name, elemKind, elemName, typeName)) {
                    total++;
                }
                next = store.getNextSibling(next);
            }
        }
        if (ctrl != null) {
            ctrl.pushIteration(pos, total);
        }
        return pos;
    }
}
