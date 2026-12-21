// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.transform.dom.DOMSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bidirectional adapter between W3C DOM nodes ({@link org.w3c.dom.Node}) and Dagny's {@link FlatNodeStore}.
 * Preserves identity mapping from generated {@code nodeId}s back to original DOM nodes.
 */
public final class DagnyDomBridge {

    public record DomLoadedStore(FlatNodeStore store, int contextNodeId, Map<Integer, Node> nodeIdToDom) {}

    private DagnyDomBridge() {}

    public static DomLoadedStore fromDomNode(Node targetNode, NamePool namePool) {
        return fromDomNode(targetNode, namePool, null, null, false);
    }

    public static DomLoadedStore fromDomNode(Node targetNode, NamePool namePool, WhitespaceFilter whitespaceFilter, String systemId) {
        return fromDomNode(targetNode, namePool, whitespaceFilter, systemId, false);
    }

    public static DomLoadedStore fromDomDocument(Node targetNode, NamePool namePool, WhitespaceFilter whitespaceFilter, String systemId) {
        return fromDomNode(targetNode, namePool, whitespaceFilter, systemId, true);
    }

    public static InputSource toInputSource(DOMSource domSource, NamePool namePool) {
        Node node = domSource.getNode();
        String sysId = domSource.getSystemId();
        if (node == null) {
            if (sysId != null && !sysId.isEmpty()) {
                return new InputSource(sysId);
            }
            throw new IllegalArgumentException("DOMSource has neither a Node nor a systemId");
        }
        DomLoadedStore loaded = fromDomDocument(node, namePool, null, sysId);
        StringWriter sw = new StringWriter();
        XmlSerializer ser = new XmlSerializer(sw, OutputProperties.DEFAULT);
        CopyRuntime.serializeNodeSubtree(loaded.store(), loaded.store().getDocumentNode(), ser);
        ser.ensureDocumentEnded();
        InputSource is = new InputSource(new StringReader(sw.toString()));
        String effectiveSysId = (sysId != null && !sysId.isEmpty())
                ? sysId
                : (loaded.store().getDocumentUri() != null
                        ? loaded.store().getDocumentUri()
                        : loaded.store().getBaseUri(loaded.store().getDocumentNode()));
        if (effectiveSysId != null && !effectiveSysId.isEmpty()) {
            is.setSystemId(effectiveSysId);
        }
        return is;
    }

    private static DomLoadedStore fromDomNode(
            Node targetNode,
            NamePool namePool,
            WhitespaceFilter whitespaceFilter,
            String systemId,
            boolean wrapAsDocument
    ) {
        if (targetNode == null) {
            FlatNodeStoreBuilder empty = new FlatNodeStoreBuilder(namePool);
            applyUris(empty, systemId, systemId);
            int docId = empty.startDocument();
            empty.endDocument();
            return new DomLoadedStore(empty.build(), docId, Map.of());
        }

        Node root = wrapAsDocument ? targetNode : findTreeRoot(targetNode);
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(namePool);
        Map<Node, Integer> domToId = new IdentityHashMap<>();
        Map<Integer, Node> idToDom = new HashMap<>();

        String docUri = (systemId != null && !systemId.isEmpty())
                ? systemId
                : (root instanceof Document doc ? doc.getDocumentURI() : null);
        String baseUri = (systemId != null && !systemId.isEmpty()) ? systemId : root.getBaseURI();
        if ((baseUri == null || baseUri.isEmpty()) && docUri != null && !docUri.isEmpty()) {
            baseUri = docUri;
        }
        applyUris(builder, docUri, baseUri);

        if (root.getNodeType() == Node.DOCUMENT_NODE || root.getNodeType() == Node.DOCUMENT_FRAGMENT_NODE) {
            int docId = builder.startDocument();
            domToId.put(root, docId);
            idToDom.put(docId, root);
            appendChildren(root, builder, domToId, idToDom, whitespaceFilter);
            builder.endDocument();
        } else if (root.getNodeType() == Node.ELEMENT_NODE) {
            if (wrapAsDocument) {
                Map<String, String> inheritedNs = collectAncestorNamespaces(root);
                builder.startDocument();
                appendElement(root, false, inheritedNs, builder, domToId, idToDom, whitespaceFilter);
                builder.endDocument();
            } else {
                appendElement(root, true, Map.of(), builder, domToId, idToDom, whitespaceFilter);
            }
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
            if (wrapAsDocument) {
                builder.startDocument();
                int id = builder.addComment(nonNull(root.getNodeValue()));
                domToId.put(root, id);
                idToDom.put(id, root);
                builder.endDocument();
            } else {
                int id = builder.addRootComment(nonNull(root.getNodeValue()));
                domToId.put(root, id);
                idToDom.put(id, root);
            }
        } else if (root.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE) {
            if (wrapAsDocument) {
                builder.startDocument();
                int id = builder.addProcessingInstruction(nonNull(root.getNodeName()), nonNull(root.getNodeValue()));
                domToId.put(root, id);
                idToDom.put(id, root);
                builder.endDocument();
            } else {
                int id = builder.addRootProcessingInstruction(nonNull(root.getNodeName()), nonNull(root.getNodeValue()));
                domToId.put(root, id);
                idToDom.put(id, root);
            }
        } else {
            if (wrapAsDocument) {
                builder.startDocument();
                int id = builder.addText(nonNull(root.getNodeValue()));
                if (id >= 0) {
                    domToId.put(root, id);
                    idToDom.put(id, root);
                }
                builder.endDocument();
            } else {
                int id = builder.addRootText(nonNull(root.getNodeValue()));
                domToId.put(root, id);
                idToDom.put(id, root);
            }
        }

        FlatNodeStore store = builder.build();
        Integer ctxId = domToId.get(targetNode);
        int resolvedCtx = ctxId != null ? ctxId : store.getDocumentNode();
        return new DomLoadedStore(store, resolvedCtx, Map.copyOf(idToDom));
    }

    private static void applyUris(FlatNodeStoreBuilder builder, String docUri, String baseUri) {
        if (docUri != null && !docUri.isEmpty()) {
            builder.setDocumentUri(docUri);
        }
        if (baseUri != null && !baseUri.isEmpty()) {
            builder.setBaseUri(baseUri);
        }
    }

    private static Node findTreeRoot(Node targetNode) {
        Node cur = targetNode;
        if (cur instanceof Attr attr && attr.getOwnerElement() != null) {
            cur = attr.getOwnerElement();
        }
        while (cur.getParentNode() != null) {
            cur = cur.getParentNode();
        }
        return cur;
    }

    private static Map<String, String> collectAncestorNamespaces(Node elem) {
        Map<String, String> inherited = new LinkedHashMap<>();
        for (Node anc = elem.getParentNode(); anc != null && anc.getNodeType() == Node.ELEMENT_NODE; anc = anc.getParentNode()) {
            NamedNodeMap attrs = anc.getAttributes();
            if (attrs != null) {
                for (int i = 0; i < attrs.getLength(); i++) {
                    if (attrs.item(i) instanceof Attr attr) {
                        String qname = attr.getName();
                        String nsUri = attr.getNamespaceURI();
                        if ("xmlns".equals(qname) || XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(nsUri)) {
                            String nsPrefix = "xmlns".equals(qname) ? "" : extractLocalName(attr);
                            inherited.putIfAbsent(nsPrefix, nonNull(attr.getValue()));
                        }
                    }
                }
            }
            String ancUri = anc.getNamespaceURI();
            if (ancUri != null && !ancUri.isEmpty()) {
                inherited.putIfAbsent(extractPrefix(anc), ancUri);
            }
        }
        inherited.values().removeIf(String::isEmpty);
        return inherited;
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

    private static final class TraversalFrame {
        Node nextChild;
        final boolean preserveSpace;
        final boolean stripChildren;
        final boolean hasDefaultNs;
        final boolean closeElementOnExit;

        TraversalFrame(
                Node firstChild,
                boolean preserveSpace,
                boolean stripChildren,
                boolean hasDefaultNs,
                boolean closeElementOnExit
        ) {
            this.nextChild = firstChild;
            this.preserveSpace = preserveSpace;
            this.stripChildren = stripChildren;
            this.hasDefaultNs = hasDefaultNs;
            this.closeElementOnExit = closeElementOnExit;
        }
    }

    private static void appendElement(
            Node elem,
            boolean asRootElement,
            Map<String, String> extraNamespaces,
            FlatNodeStoreBuilder builder,
            Map<Node, Integer> domToId,
            Map<Integer, Node> idToDom,
            WhitespaceFilter whitespaceFilter
    ) {
        Deque<TraversalFrame> stack = new ArrayDeque<>();
        stack.push(openElementFrame(
                elem, asRootElement, extraNamespaces, builder, domToId, idToDom, whitespaceFilter, false, false));
        drainTraversalStack(stack, builder, domToId, idToDom, whitespaceFilter);
    }

    private static void appendChildren(
            Node parent,
            FlatNodeStoreBuilder builder,
            Map<Node, Integer> domToId,
            Map<Integer, Node> idToDom,
            WhitespaceFilter whitespaceFilter
    ) {
        Deque<TraversalFrame> stack = new ArrayDeque<>();
        stack.push(new TraversalFrame(parent.getFirstChild(), false, false, false, false));
        drainTraversalStack(stack, builder, domToId, idToDom, whitespaceFilter);
    }

    private static TraversalFrame openElementFrame(
            Node elem,
            boolean asRootElement,
            Map<String, String> extraNamespaces,
            FlatNodeStoreBuilder builder,
            Map<Node, Integer> domToId,
            Map<Integer, Node> idToDom,
            WhitespaceFilter whitespaceFilter,
            boolean parentPreserveSpace,
            boolean parentHasDefaultNs
    ) {
        String elemPrefix = extractPrefix(elem);
        String elemUri = nonNull(elem.getNamespaceURI());
        String elemLocal = extractLocalName(elem);
        int elemId = asRootElement
                ? builder.startRootElement(elemPrefix, elemUri, elemLocal)
                : builder.startElement(elemPrefix, elemUri, elemLocal);
        domToId.put(elem, elemId);
        idToDom.put(elemId, elem);
        boolean preserveSpace = resolvePreserveSpace(elem, parentPreserveSpace);
        boolean hasDefaultNs = appendElementAttributesAndNamespaces(
                elem, elemId, elemPrefix, elemUri, extraNamespaces, parentHasDefaultNs, builder, domToId, idToDom);
        boolean stripChildren = !preserveSpace && whitespaceFilter != null && whitespaceFilter.shouldStrip(elemUri, elemLocal);
        return new TraversalFrame(elem.getFirstChild(), preserveSpace, stripChildren, hasDefaultNs, true);
    }

    private static void drainTraversalStack(
            Deque<TraversalFrame> stack,
            FlatNodeStoreBuilder builder,
            Map<Node, Integer> domToId,
            Map<Integer, Node> idToDom,
            WhitespaceFilter whitespaceFilter
    ) {
        while (!stack.isEmpty()) {
            TraversalFrame frame = stack.peek();
            Node child = frame.nextChild;
            if (child == null) {
                stack.pop();
                if (frame.closeElementOnExit) {
                    builder.endElement();
                }
                continue;
            }
            short type = child.getNodeType();
            if (frame.stripChildren && (type == Node.TEXT_NODE || type == Node.CDATA_SECTION_NODE)) {
                Node runEnd = child;
                boolean allWhitespace = true;
                while (runEnd != null
                        && (runEnd.getNodeType() == Node.TEXT_NODE || runEnd.getNodeType() == Node.CDATA_SECTION_NODE)) {
                    if (allWhitespace && !isAllWhitespace(nonNull(runEnd.getNodeValue()))) {
                        allWhitespace = false;
                    }
                    runEnd = runEnd.getNextSibling();
                }
                if (!allWhitespace) {
                    for (Node t = child; t != runEnd; t = t.getNextSibling()) {
                        addDomTextNode(t, builder, domToId, idToDom);
                    }
                }
                frame.nextChild = runEnd;
                continue;
            }
            frame.nextChild = child.getNextSibling();
            switch (type) {
                case Node.ELEMENT_NODE -> stack.push(openElementFrame(
                        child, false, Map.of(), builder, domToId, idToDom, whitespaceFilter,
                        frame.preserveSpace, frame.hasDefaultNs));
                case Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> addDomTextNode(child, builder, domToId, idToDom);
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
                case Node.ENTITY_REFERENCE_NODE -> stack.push(new TraversalFrame(
                        child.getFirstChild(), frame.preserveSpace, frame.stripChildren, frame.hasDefaultNs, false));
                default -> { /* ignore DTD / Entity / Notation metadata nodes */ }
            }
        }
    }

    private static void addDomTextNode(
            Node textNode, FlatNodeStoreBuilder builder, Map<Node, Integer> domToId, Map<Integer, Node> idToDom) {
        boolean isCdata = textNode.getNodeType() == Node.CDATA_SECTION_NODE;
        int id = isCdata
                ? builder.addText(nonNull(textNode.getNodeValue()), -1, -1, true)
                : builder.addText(nonNull(textNode.getNodeValue()));
        if (id >= 0) {
            domToId.put(textNode, id);
            idToDom.put(id, textNode);
        }
    }

    private static boolean appendElementAttributesAndNamespaces(
            Node elem,
            int elemId,
            String elemPrefix,
            String elemUri,
            Map<String, String> extraNamespaces,
            boolean parentHasDefaultNs,
            FlatNodeStoreBuilder builder,
            Map<Node, Integer> domToId,
            Map<Integer, Node> idToDom
    ) {
        boolean hasDefaultNs = parentHasDefaultNs;
        boolean explicitDefaultDecl = false;
        if (!extraNamespaces.isEmpty()) {
            for (Map.Entry<String, String> entry : extraNamespaces.entrySet()) {
                builder.addNamespaceDeclaration(elemId, entry.getKey(), entry.getValue());
                if (entry.getKey().isEmpty()) {
                    hasDefaultNs = !entry.getValue().isEmpty();
                }
            }
        }
        if (!elemUri.isEmpty()) {
            builder.addNamespaceDeclaration(elemId, elemPrefix, elemUri);
            if (elemPrefix.isEmpty()) {
                hasDefaultNs = true;
            }
        }
        NamedNodeMap attrs = elem.getAttributes();
        if (attrs != null) {
            for (int i = 0; i < attrs.getLength(); i++) {
                Node a = attrs.item(i);
                if (!(a instanceof Attr attr)) {
                    continue;
                }
                String qname = attr.getName();
                String nsUri = attr.getNamespaceURI();
                if ("xmlns".equals(qname) || XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(nsUri)) {
                    String nsPrefix = "xmlns".equals(qname) ? "" : extractLocalName(attr);
                    String declUri = nonNull(attr.getValue());
                    builder.addNamespaceDeclaration(elemId, nsPrefix, declUri);
                    if (nsPrefix.isEmpty()) {
                        explicitDefaultDecl = true;
                        hasDefaultNs = !declUri.isEmpty();
                    }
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
        if (elemPrefix.isEmpty() && elemUri.isEmpty() && hasDefaultNs && !explicitDefaultDecl) {
            builder.addNamespaceDeclaration(elemId, "", "");
            hasDefaultNs = false;
        }
        return hasDefaultNs;
    }

    private static boolean resolvePreserveSpace(Node elem, boolean parentPreserve) {
        NamedNodeMap attrs = elem.getAttributes();
        if (attrs == null) {
            return parentPreserve;
        }
        for (int i = 0; i < attrs.getLength(); i++) {
            if (attrs.item(i) instanceof Attr attr) {
                boolean isXmlSpace = "xml:space".equals(attr.getName())
                        || (XMLConstants.XML_NS_URI.equals(attr.getNamespaceURI()) && "space".equals(attr.getLocalName()));
                if (isXmlSpace) {
                    String val = attr.getValue();
                    if ("preserve".equals(val)) {
                        return true;
                    }
                    if ("default".equals(val)) {
                        return false;
                    }
                }
            }
        }
        return parentPreserve;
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
