// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.key;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.KeyDefinition;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Runtime execution logic for keys and IDs (xsl:key, key(), id(), idref(), element-with-id()).
 */
public final class KeyRuntime {

    private KeyRuntime() {}

    private record KeyCacheKey(Object pkg, String resolvedKeyName, boolean backwardsCompatible) {
        @Override
        public boolean equals(Object obj) {
            return obj instanceof KeyCacheKey other
                    && backwardsCompatible == other.backwardsCompatible
                    && pkg == other.pkg
                    && Objects.equals(resolvedKeyName, other.resolvedKeyName);
        }

        @Override
        public int hashCode() {
            int h = resolvedKeyName.hashCode();
            h = 31 * h + System.identityHashCode(pkg);
            h = 31 * h + Boolean.hashCode(backwardsCompatible);
            return h;
        }
    }

    public static void initStylesheetKeys(String className) {
        initStylesheetKeys(className, Controller.current());
    }

    public static void initStylesheetKeys(String className, Controller ctrl) {
        if (ctrl == null) return;
        if (ctrl.getExecutable() != null && !ctrl.getExecutable().keys().isEmpty()) {
            ctrl.setCurrentKeys(new ArrayList<>(ctrl.getExecutable().keys().values()));
        }
    }

    public static void setCurrentKeys(List<KeyDefinition> keys) {
        Controller ctrl = Controller.current();
        if (ctrl != null && keys != null) {
            ctrl.setCurrentKeys(keys);
        }
    }

    public static Sequence lookupKey(NodeStore store, int contextNode, Sequence keyNameSeq, Sequence keyValSeq, Sequence topSeq) {
        return lookupKey(Controller.current(), store, contextNode, keyNameSeq, keyValSeq, topSeq);
    }

    public static Sequence lookupKey(Controller ctrl, NodeStore store, int contextNode, Sequence keyNameSeq, Sequence keyValSeq, Sequence topSeq) {
        return lookupKey(ctrl, store, contextNode, keyNameSeq, keyValSeq, topSeq, ctrl != null && ctrl.stylesheetNamespaces() != null ? ctrl.stylesheetNamespaces() : Map.of());
    }

    public static Sequence lookupKey(Controller ctrl, NodeStore store, int contextNode, Sequence keyNameSeq, Sequence keyValSeq, Sequence topSeq, Map<String, String> namespaces) {
        if (keyNameSeq == null || keyNameSeq.isEmpty()) {
            return Sequence.empty();
        }
        String rawKeyName = keyNameSeq.head().stringValue().trim();
        if (!isValidQName(rawKeyName)) {
            throw new DynamicError("XTDE1260", "Invalid QName in key() function: " + rawKeyName);
        }
        Map<String, String> nsMap = namespaces != null ? namespaces : (ctrl != null && ctrl.stylesheetNamespaces() != null ? ctrl.stylesheetNamespaces() : Map.of());
        if (nsMap == null) {
            nsMap = Map.of();
        }
        String resolvedKeyName;
        if (rawKeyName.startsWith("Q{")) {
            resolvedKeyName = rawKeyName;
        } else if (rawKeyName.contains(":")) {
            String prefix = rawKeyName.substring(0, rawKeyName.indexOf(':'));
            String local = rawKeyName.substring(rawKeyName.indexOf(':') + 1);
            String uri = nsMap.get(prefix);
            if (uri == null) {
                throw new DynamicError("XTDE1260", "Undeclared prefix in key() function: " + prefix);
            }
            resolvedKeyName = "Q{" + uri + "}" + local;
        } else {
            resolvedKeyName = rawKeyName;
        }

        List<KeyDefinition> currentKeys = ctrl != null ? ctrl.currentKeys() : List.of();
        List<KeyDefinition> matchingDefs = new ArrayList<>();
        for (KeyDefinition kd : currentKeys) {
            String defName = kd.name();
            if (defName.equals(resolvedKeyName) || defName.equals(rawKeyName)) {
                matchingDefs.add(kd);
            }
        }
        if (matchingDefs.isEmpty()) {
            throw new DynamicError("XTDE1260", "Key '" + rawKeyName + "' has not been declared in xsl:key");
        }
        if (keyValSeq == null || keyValSeq.isEmpty()) {
            return Sequence.empty();
        }

        NodeStore targetStore = ctrl != null ? ctrl.resolveStore(store, contextNode) : store;
        int docRoot;
        int topNode;
        if (topSeq != null && !topSeq.isEmpty()) {
            Item topHead = topSeq.head();
            if (topHead instanceof NodeItem ni) {
                targetStore = ni.nodeStore();
                topNode = ni.nodeId();
            } else if (topHead instanceof StreamedNodeItem sni) {
                NodeItem snap = sni.snapshot();
                targetStore = snap.nodeStore();
                topNode = snap.nodeId();
            } else {
                throw new TypeError("XPTY0004", "Third argument to key() must be a node, found: " + topHead);
            }
            int curr = topNode;
            while (curr != NodeStore.NULL_NODE && targetStore.getParent(curr) != NodeStore.NULL_NODE) {
                curr = targetStore.getParent(curr);
            }
            if (curr == NodeStore.NULL_NODE || targetStore.getNodeKind(curr) != NodeKind.DOCUMENT) {
                throw new DynamicError("XTDE1270", "The root of the tree containing the $top node is not a document node");
            }
            docRoot = curr;
        } else {
            if (targetStore == null && ctrl != null && ctrl.hasStreamContext() && ctrl.currentStreamedNode() != null) {
                StreamedNodeItem sni = ctrl.currentStreamedNode();
                NodeItem snap = sni.snapshot();
                targetStore = snap.nodeStore();
                contextNode = snap.nodeId();
            }
            if (targetStore == null || contextNode < 0) {
                throw new DynamicError("XTDE1270", "Context item is absent for key() function");
            }
            int rawNode = ctrl != null ? ctrl.resolveNodeId(contextNode) : contextNode;
            int curr = rawNode;
            while (curr != NodeStore.NULL_NODE && targetStore.getParent(curr) != NodeStore.NULL_NODE) {
                curr = targetStore.getParent(curr);
            }
            docRoot = curr != NodeStore.NULL_NODE ? curr : targetStore.getDocumentNode();
            if (docRoot == NodeStore.NULL_NODE || targetStore.getNodeKind(docRoot) != NodeKind.DOCUMENT) {
                throw new DynamicError("XTDE1270", "The root of the tree containing the context node is not a document node");
            }
            topNode = docRoot;
        }

        Object activePkg = ctrl != null ? ctrl.currentPackageStylesheet() : null;
        String keyEvalId = (activePkg != null ? System.identityHashCode(activePkg) + "#" : "") + resolvedKeyName;
        if (ctrl != null && ctrl.isKeyEvaluating(keyEvalId)) {
            throw new DynamicError("XTDE0640", "Circular dependency detected for key: " + rawKeyName);
        }

        boolean bc = ctrl != null ? ctrl.isBackwardsCompatible() : NumericOperations.isBackwardsCompatible();
        Object cachePkg = (activePkg != null && ctrl != null && ctrl.exec().hasPackageKeys(activePkg)) ? activePkg : null;
        Map<Object, Object> storeCache = ctrl != null ? ctrl.keyIndexCache().get(targetStore) : null;
        KeyCacheKey cacheKey = ctrl != null ? new KeyCacheKey(cachePkg, resolvedKeyName, bc) : null;
        DocumentKeyIndex index = storeCache != null ? (DocumentKeyIndex) storeCache.get(cacheKey) : null;

        if (index == null) {
            if (ctrl != null) {
                ctrl.startEvaluatingKey(keyEvalId);
            }
            try {
                index = DocumentKeyIndex.build(ctrl, targetStore, docRoot, matchingDefs, bc);
                if (ctrl != null) {
                    ctrl.keyIndexCache()
                            .computeIfAbsent(targetStore, _ -> new HashMap<>())
                            .put(cacheKey, index);
                }
            } finally {
                if (ctrl != null) {
                    ctrl.finishEvaluatingKey(keyEvalId);
                }
            }
        }
        return index.lookup(targetStore, docRoot, topNode, keyValSeq, bc);
    }

    public static Sequence lookupId(NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        return lookupId(Controller.current(), store, contextNode, idRefsSeq, topSeq);
    }

    public static Sequence lookupId(Controller ctrl, NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        TargetRoot target = resolveIdTargetRoot(ctrl, store, contextNode, topSeq, "id");
        if (idRefsSeq == null || idRefsSeq.isEmpty()) {
            return Sequence.empty();
        }

        Set<String> ids = new LinkedHashSet<>();
        SequenceIterator it = idRefsSeq.iterate();
        while (it.hasNext()) {
            String tokenStr = it.next().stringValue();
            String[] tokens = tokenStr.trim().split("\\s+");
            for (String t : tokens) {
                if (!t.isEmpty()) {
                    ids.add(t);
                }
            }
        }
        if (ids.isEmpty()) {
            return Sequence.empty();
        }

        List<Integer> matchedNodes = new ArrayList<>();
        collectIdMatches(target.store(), target.rootNode(), target.store().getDtdMetadata(), ids, matchedNodes);

        int[] nodeArray = matchedNodes.stream().mapToInt(Integer::intValue).toArray();
        return NodeSequence.of(target.store(), nodeArray, nodeArray.length);
    }

    private static void collectIdMatches(NodeStore store, int currentNode,
                                         de.lyca.dagny.runtime.nodestore.DtdMetadata dtd,
                                         Set<String> targetIds, List<Integer> matchedNodes) {
        byte kind = store.getNodeKind(currentNode);
        if (kind == NodeKind.ELEMENT) {
            for (int a = store.getFirstAttribute(currentNode); a != -1; a = store.getNextAttribute(a)) {
                boolean isId = (dtd != null)
                        ? (dtd.isIdAttribute(a) || isXmlId(store, a))
                        : (isXmlId(store, a) || "id".equals(store.getNamePool().getLocalName(store.getNameCode(a))));
                if (isId) {
                    String attrVal = store.getRawValue(a).toString().trim();
                    if (targetIds.contains(attrVal)) {
                        matchedNodes.add(currentNode);
                        break;
                    }
                }
            }
        }

        for (int child = store.getFirstChild(currentNode); child != -1; child = store.getNextSibling(child)) {
            collectIdMatches(store, child, dtd, targetIds, matchedNodes);
        }
    }

    public static Sequence lookupIdref(NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        return lookupIdref(Controller.current(), store, contextNode, idRefsSeq, topSeq);
    }

    public static Sequence lookupIdref(Controller ctrl, NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        TargetRoot target = resolveIdTargetRoot(ctrl, store, contextNode, topSeq, "idref");
        if (idRefsSeq == null || idRefsSeq.isEmpty()) {
            return Sequence.empty();
        }

        Set<String> ids = new LinkedHashSet<>();
        SequenceIterator it = idRefsSeq.iterate();
        while (it.hasNext()) {
            String candidate = it.next().stringValue().trim();
            if (!candidate.isEmpty() && !containsWhitespace(candidate)) {
                ids.add(candidate);
            }
        }
        if (ids.isEmpty()) {
            return Sequence.empty();
        }

        de.lyca.dagny.runtime.nodestore.DtdMetadata dtd = target.store().getDtdMetadata();
        if (dtd == null) {
            return Sequence.empty();
        }

        List<Integer> matchedNodes = new ArrayList<>();
        collectIdrefMatches(target.store(), target.rootNode(), dtd, ids, matchedNodes);

        int[] nodeArray = matchedNodes.stream().mapToInt(Integer::intValue).toArray();
        return NodeSequence.of(target.store(), nodeArray, nodeArray.length);
    }

    private static void collectIdrefMatches(NodeStore store, int currentNode,
                                            de.lyca.dagny.runtime.nodestore.DtdMetadata dtd,
                                            Set<String> targetIds, List<Integer> matchedNodes) {
        byte kind = store.getNodeKind(currentNode);
        if (kind == NodeKind.ELEMENT) {
            for (int a = store.getFirstAttribute(currentNode); a != -1; a = store.getNextAttribute(a)) {
                if (dtd.isIdrefAttribute(a)) {
                    String attrVal = store.getRawValue(a).toString().trim();
                    for (String token : attrVal.split("\\s+")) {
                        if (targetIds.contains(token)) {
                            matchedNodes.add(a);
                            break;
                        }
                    }
                }
            }
        }

        for (int child = store.getFirstChild(currentNode); child != -1; child = store.getNextSibling(child)) {
            collectIdrefMatches(store, child, dtd, targetIds, matchedNodes);
        }
    }

    private record TargetRoot(NodeStore store, int rootNode) {}

    private static TargetRoot resolveIdTargetRoot(Controller ctrl, NodeStore store, int contextNode, Sequence topSeq, String fnName) {
        NodeStore targetStore = ctrl != null ? ctrl.resolveStore(store, contextNode) : store;
        int startNode;
        if (topSeq != null) {
            SequenceIterator topIt = topSeq.iterate();
            if (!topIt.hasNext()) {
                throw new DynamicError("XPTY0004", "Second argument to " + fnName + "() must be a single node");
            }
            Item topHead = topIt.next();
            if (topIt.hasNext()) {
                throw new DynamicError("XPTY0004", "Second argument to " + fnName + "() must be a single node");
            }
            if (topHead instanceof NodeItem ni) {
                targetStore = ni.nodeStore();
                startNode = ni.nodeId();
            } else if (topHead instanceof StreamedNodeItem sni) {
                NodeItem snap = sni.snapshot();
                targetStore = snap.nodeStore();
                startNode = snap.nodeId();
            } else {
                throw new DynamicError("XPTY0004", "Second argument to " + fnName + "() must be a node, found: " + topHead);
            }
        } else {
            if (targetStore == null && ctrl != null && ctrl.hasStreamContext() && ctrl.currentStreamedNode() != null) {
                NodeItem snap = ctrl.currentStreamedNode().snapshot();
                targetStore = snap.nodeStore();
                startNode = snap.nodeId();
            } else {
                if (targetStore == null) {
                    throw new DynamicError("XPDY0002", "Context item is absent for " + fnName + "() function");
                }
                int rawNode = ctrl != null ? ctrl.resolveNodeId(contextNode) : contextNode;
                startNode = rawNode != NodeStore.NULL_NODE ? rawNode : targetStore.getDocumentNode();
            }
        }
        int rootNode = startNode;
        while (rootNode != NodeStore.NULL_NODE && targetStore.getParent(rootNode) != NodeStore.NULL_NODE) {
            rootNode = targetStore.getParent(rootNode);
        }
        if (rootNode == NodeStore.NULL_NODE || targetStore.getNodeKind(rootNode) != NodeKind.DOCUMENT) {
            throw new DynamicError("FODC0001", "Root node of tree passed to " + fnName + "() is not a document node");
        }
        return new TargetRoot(targetStore, rootNode);
    }

    private static boolean isXmlId(NodeStore store, int attrNodeId) {
        int aCode = store.getNameCode(attrNodeId);
        return "id".equals(store.getNamePool().getLocalName(aCode))
                && "http://www.w3.org/XML/1998/namespace".equals(store.getNamePool().getUri(aCode));
    }

    private static boolean containsWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) return true;
        }
        return false;
    }

    public static Sequence lookupElementWithId(NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        return lookupId(store, contextNode, idRefsSeq, topSeq);
    }

    public static Sequence lookupElementWithId(Controller ctrl, NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        return lookupId(ctrl, store, contextNode, idRefsSeq, topSeq);
    }

    public static boolean isValidQName(String name) {
        if (name == null || name.isEmpty()) return false;
        String[] parts = name.split(":", -1);
        if (parts.length > 2) return false;
        for (String part : parts) {
            if (part.isEmpty() || !isValidNCName(part)) return false;
        }
        return true;
    }

    public static boolean isValidNCName(String s) {
        if (s == null || s.isEmpty() || (!Character.isLetter(s.charAt(0)) && s.charAt(0) != '_')) return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '-' && c != '_') return false;
        }
        return true;
    }
}
