// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import org.w3c.dom.Document;
import org.w3c.dom.DocumentFragment;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.dom.DOMResult;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Transfers a serialized/captured {@link NodeStore} document tree into a JAXP {@link DOMResult}.
 */
final class DomResultWriter {

    private record Frame(Node domParent, int nextChildId, Map<String, String> nsScope) {}

    private DomResultWriter() {}

    static void writeDocument(NodeStore store, int documentNodeId, DOMResult domResult) throws ParserConfigurationException {
        Node target = domResult.getNode();
        Node nextSibling = domResult.getNextSibling();
        Document ownerDoc;

        if (target == null) {
            if (nextSibling != null) {
                throw new IllegalStateException("DOMResult cannot specify nextSibling when node is null");
            }
            ownerDoc = DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder().newDocument();
            domResult.setNode(ownerDoc);
            target = ownerDoc;
        } else if (target instanceof Document doc) {
            ownerDoc = doc;
        } else if (target instanceof DocumentFragment || target instanceof Element) {
            ownerDoc = target.getOwnerDocument();
            if (ownerDoc == null) {
                throw new IllegalArgumentException("DOMResult target node has no owner Document");
            }
        } else {
            throw new IllegalArgumentException("Unsupported DOMResult target node type: " + target.getNodeType());
        }

        if (nextSibling != null && nextSibling.getParentNode() != target) {
            throw new IllegalArgumentException("DOMResult nextSibling is not a child of the target node");
        }
        if (store == null || documentNodeId == NodeStore.NULL_NODE) {
            return;
        }

        Map<String, String> rootScope = new HashMap<>();
        if (target instanceof Element elem) {
            String inheritedDefault = elem.lookupNamespaceURI(null);
            if (inheritedDefault != null && !inheritedDefault.isEmpty()) {
                rootScope.put("", inheritedDefault);
            }
        }

        int firstChild = store.getNodeKind(documentNodeId) == NodeKind.DOCUMENT
                ? store.getFirstChild(documentNodeId) : documentNodeId;
        if (firstChild == NodeStore.NULL_NODE) return;

        Deque<Frame> stack = new ArrayDeque<>();
        stack.push(new Frame(target, firstChild, rootScope));

        while (!stack.isEmpty()) {
            Frame top = stack.pop();
            int nodeId = top.nextChildId();
            if (nodeId == NodeStore.NULL_NODE) continue;
            int nextId = (top.domParent() == target && store.getNodeKind(documentNodeId) != NodeKind.DOCUMENT)
                    ? NodeStore.NULL_NODE : store.getNextSibling(nodeId);
            stack.push(new Frame(top.domParent(), nextId, top.nsScope()));

            Node insertionPoint = top.domParent() == target ? nextSibling : null;
            switch (store.getNodeKind(nodeId)) {
                case NodeKind.ELEMENT -> {
                    Map<String, String> elemScope = new HashMap<>(top.nsScope());
                    Element domElem = createElement(store, nodeId, ownerDoc, top.nsScope(), elemScope);
                    insertNode(top.domParent(), domElem, insertionPoint);
                    int elemFirstChild = store.getFirstChild(nodeId);
                    if (elemFirstChild != NodeStore.NULL_NODE) {
                        stack.push(new Frame(domElem, elemFirstChild, elemScope));
                    }
                }
                case NodeKind.TEXT -> {
                    String text = store.getStringValue(nodeId);
                    if (text != null && !text.isEmpty() && !(top.domParent() instanceof Document && isAllWhitespace(text))) {
                        insertNode(top.domParent(), ownerDoc.createTextNode(text), insertionPoint);
                    }
                }
                case NodeKind.COMMENT -> insertNode(top.domParent(),
                        ownerDoc.createComment(nonNull(store.getStringValue(nodeId))), insertionPoint);
                case NodeKind.PROCESSING_INSTRUCTION -> insertNode(top.domParent(),
                        ownerDoc.createProcessingInstruction(store.getLocalName(nodeId), nonNull(store.getStringValue(nodeId))), insertionPoint);
                default -> { /* ignore non-child node kinds */ }
            }
        }
    }

    private static Element createElement(
            NodeStore store, int elemId, Document ownerDoc, Map<String, String> parentScope, Map<String, String> elemScope) {
        String prefix = nonNull(store.getPrefix(elemId));
        String uri = nonNull(store.getUri(elemId));
        String local = nonNull(store.getLocalName(elemId));
        String qName = prefix.isEmpty() ? local : prefix + ":" + local;
        Element domElem = ownerDoc.createElementNS(uri.isEmpty() ? null : uri, qName);

        store.forEachDeclaredNamespace(elemId, (nsPrefix, nsUri) -> {
            String p = nonNull(nsPrefix);
            String u = nonNull(nsUri);
            if ("xml".equals(p) || "xmlns".equals(p)) {
                return;
            }
            String inherited = parentScope.getOrDefault(p, "");
            if (!u.equals(inherited)) {
                declareNamespace(domElem, p, u, elemScope);
            }
        });

        if (!uri.isEmpty()) {
            if (!uri.equals(elemScope.getOrDefault(prefix, ""))) {
                declareNamespace(domElem, prefix, uri, elemScope);
            }
        } else if (prefix.isEmpty() && !elemScope.getOrDefault("", "").isEmpty()) {
            declareNamespace(domElem, "", "", elemScope);
        }

        for (int attr = store.getFirstAttribute(elemId); attr != NodeStore.NULL_NODE; attr = store.getNextAttribute(attr)) {
            String aPrefix = nonNull(store.getPrefix(attr));
            String aUri = nonNull(store.getUri(attr));
            String aLocal = nonNull(store.getLocalName(attr));
            String aVal = nonNull(store.getStringValue(attr));
            String aQName = aPrefix.isEmpty() ? aLocal : aPrefix + ":" + aLocal;
            domElem.setAttributeNS(aUri.isEmpty() ? null : aUri, aQName, aVal);
            if (!aUri.isEmpty() && !aPrefix.isEmpty() && !"xml".equals(aPrefix)
                    && !aUri.equals(elemScope.getOrDefault(aPrefix, ""))) {
                declareNamespace(domElem, aPrefix, aUri, elemScope);
            }
        }
        return domElem;
    }

    private static void declareNamespace(Element domElem, String prefix, String uri, Map<String, String> elemScope) {
        if ("xml".equals(prefix) || "xmlns".equals(prefix)) {
            return;
        }
        String attrName = prefix.isEmpty() ? XMLConstants.XMLNS_ATTRIBUTE : XMLConstants.XMLNS_ATTRIBUTE + ":" + prefix;
        domElem.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, attrName, uri);
        elemScope.put(prefix, uri);
    }

    private static void insertNode(Node parent, Node child, Node nextSibling) {
        if (nextSibling != null) {
            parent.insertBefore(child, nextSibling);
        } else {
            parent.appendChild(child);
        }
    }

    private static boolean isAllWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n') {
                return false;
            }
        }
        return true;
    }

    private static String nonNull(String s) {
        return s != null ? s : "";
    }
}
