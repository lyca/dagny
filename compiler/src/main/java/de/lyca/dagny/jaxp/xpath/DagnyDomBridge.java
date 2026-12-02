// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import org.w3c.dom.Attr;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Bidirectional adapter between W3C DOM nodes ({@link org.w3c.dom.Node}) and Dagny's {@link FlatNodeStore}.
 * Preserves identity mapping from generated {@code nodeId}s back to original DOM nodes.
 */
public final class DagnyDomBridge {

    public record DomLoadedStore(FlatNodeStore store, int contextNodeId, Map<Integer, Node> nodeIdToDom) {}

    private DagnyDomBridge() {}

    public static DomLoadedStore fromDomNode(Node targetNode, NamePool namePool) {
        if (targetNode == null) {
            FlatNodeStoreBuilder empty = new FlatNodeStoreBuilder(namePool);
            int docId = empty.startDocument();
            empty.endDocument();
            return new DomLoadedStore(empty.build(), docId, Map.of());
        }

        Node root = targetNode.getOwnerDocument() != null && targetNode.getNodeType() != Node.DOCUMENT_NODE
                ? targetNode.getOwnerDocument()
                : targetNode;
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(namePool);
        Map<Node, Integer> domToId = new IdentityHashMap<>();
        Map<Integer, Node> idToDom = new java.util.HashMap<>();

        String baseUri = root.getBaseURI();
        if (baseUri != null && !baseUri.isEmpty()) {
            builder.setBaseUri(baseUri);
        }

        if (root.getNodeType() == Node.DOCUMENT_NODE) {
            if (root instanceof org.w3c.dom.Document doc && doc.getDocumentURI() != null) {
                builder.setDocumentUri(doc.getDocumentURI());
            }
            int docId = builder.startDocument();
            domToId.put(root, docId);
            idToDom.put(docId, root);
            appendChildren(root, builder, domToId, idToDom);
            builder.endDocument();
        } else if (root.getNodeType() == Node.ELEMENT_NODE) {
            appendRootElement(root, builder, domToId, idToDom);
        } else if (root.getNodeType() == Node.ATTRIBUTE_NODE) {
            Attr attr = (Attr) root;
            int id = builder.addRootAttribute(
                    extractPrefix(attr),
                    nonNull(attr.getNamespaceURI()),
                    extractLocalName(attr),
                    nonNull(attr.getValue())
            );
            domToId.put(root, id);
            idToDom.put(id, root);
        } else if (root.getNodeType() == Node.COMMENT_NODE) {
            int id = builder.addRootComment(nonNull(root.getNodeValue()));
            domToId.put(root, id);
            idToDom.put(id, root);
        } else if (root.getNodeType() == Node.DOCUMENT_FRAGMENT_NODE) {
            int docId = builder.startDocument();
            domToId.put(root, docId);
            idToDom.put(docId, root);
            appendChildren(root, builder, domToId, idToDom);
            builder.endDocument();
        } else {
            int id = builder.addRootText(nonNull(root.getNodeValue()));
            domToId.put(root, id);
            idToDom.put(id, root);
        }

        FlatNodeStore store = builder.build();
        Integer ctxId = domToId.get(targetNode);
        int resolvedCtx = ctxId != null ? ctxId : store.getDocumentNode();
        return new DomLoadedStore(store, resolvedCtx, Map.copyOf(idToDom));
    }

    public static Node toDomNode(NodeStore store, int nodeId, Map<Integer, Node> originalDomNodes) {
        if (originalDomNodes != null) {
            Node original = originalDomNodes.get(nodeId);
            if (original != null) {
                return original;
            }
        }
        return DagnyDomNode.wrap(store, nodeId);
    }

    private static void appendRootElement(Node elem, FlatNodeStoreBuilder builder, Map<Node, Integer> domToId, Map<Integer, Node> idToDom) {
        int elemId = builder.startRootElement(extractPrefix(elem), nonNull(elem.getNamespaceURI()), extractLocalName(elem));
        domToId.put(elem, elemId);
        idToDom.put(elemId, elem);
        appendElementAttributesAndNamespaces(elem, elemId, builder, domToId, idToDom);
        appendChildren(elem, builder, domToId, idToDom);
        builder.endElement();
    }

    private static void appendChildren(Node parent, FlatNodeStoreBuilder builder, Map<Node, Integer> domToId, Map<Integer, Node> idToDom) {
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            switch (child.getNodeType()) {
                case Node.ELEMENT_NODE -> {
                    int elemId = builder.startElement(extractPrefix(child), nonNull(child.getNamespaceURI()), extractLocalName(child));
                    domToId.put(child, elemId);
                    idToDom.put(elemId, child);
                    appendElementAttributesAndNamespaces(child, elemId, builder, domToId, idToDom);
                    appendChildren(child, builder, domToId, idToDom);
                    builder.endElement();
                }
                case Node.TEXT_NODE -> {
                    int id = builder.addText(nonNull(child.getNodeValue()));
                    if (id >= 0) {
                        domToId.put(child, id);
                        idToDom.put(id, child);
                    }
                }
                case Node.CDATA_SECTION_NODE -> {
                    int id = builder.addText(nonNull(child.getNodeValue()), -1, -1, true);
                    if (id >= 0) {
                        domToId.put(child, id);
                        idToDom.put(id, child);
                    }
                }
                case Node.COMMENT_NODE -> {
                    int id = builder.addComment(nonNull(child.getNodeValue()));
                    domToId.put(child, id);
                    idToDom.put(id, child);
                }
                case Node.PROCESSING_INSTRUCTION_NODE -> {
                    int id = builder.addProcessingInstruction(nonNull(child.getNodeName()), nonNull(child.getNodeValue()));
                    domToId.put(child, id);
                    idToDom.put(id, child);
                }
                case Node.ENTITY_REFERENCE_NODE -> appendChildren(child, builder, domToId, idToDom);
                default -> { /* ignore DTD / Entity / Notation metadata nodes */ }
            }
        }
    }

    private static void appendElementAttributesAndNamespaces(
            Node elem, int elemId, FlatNodeStoreBuilder builder, Map<Node, Integer> domToId, Map<Integer, Node> idToDom) {
        NamedNodeMap attrs = elem.getAttributes();
        if (attrs == null) {
            return;
        }
        String elemUri = elem.getNamespaceURI();
        if (elemUri != null && !elemUri.isEmpty()) {
            builder.addNamespaceDeclaration(elemId, extractPrefix(elem), elemUri);
        }
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            if (!(a instanceof Attr attr)) {
                continue;
            }
            String qname = attr.getName();
            String nsUri = attr.getNamespaceURI();
            if ("xmlns".equals(qname) || "http://www.w3.org/2000/xmlns/".equals(nsUri)) {
                String nsPrefix = "xmlns".equals(qname) ? "" : extractLocalName(attr);
                builder.addNamespaceDeclaration(elemId, nsPrefix, nonNull(attr.getValue()));
            } else {
                String aPrefix = extractPrefix(attr);
                String aUri = nonNull(nsUri);
                int attrId = builder.addAttribute(aPrefix, aUri, extractLocalName(attr), nonNull(attr.getValue()));
                domToId.put(attr, attrId);
                idToDom.put(attrId, attr);
                if (!aUri.isEmpty()) {
                    builder.addNamespaceDeclaration(elemId, aPrefix, aUri);
                }
            }
        }
    }

    private static String extractLocalName(Node node) {
        String local = node.getLocalName();
        if (local != null && !local.isEmpty()) {
            return local;
        }
        String name = node.getNodeName();
        if (name == null) {
            return "";
        }
        int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    private static String extractPrefix(Node node) {
        String prefix = node.getPrefix();
        if (prefix != null && !prefix.isEmpty()) {
            return prefix;
        }
        if (node.getLocalName() == null) {
            String name = node.getNodeName();
            if (name != null) {
                int colon = name.indexOf(':');
                if (colon > 0) {
                    return name.substring(0, colon);
                }
            }
        }
        return "";
    }

    private static String nonNull(String s) {
        return s != null ? s : "";
    }
}
