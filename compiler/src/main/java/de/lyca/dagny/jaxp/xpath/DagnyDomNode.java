// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import org.w3c.dom.Attr;
import org.w3c.dom.Comment;
import org.w3c.dom.DOMException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.ProcessingInstruction;
import org.w3c.dom.Text;
import org.w3c.dom.TypeInfo;
import org.w3c.dom.UserDataHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Lightweight, read-only {@link org.w3c.dom.Node} adapter over a Dagny {@link NodeStore} node ID
 * for returning DOM {@link Node} and {@link NodeList} results without cloning the backing store.
 */
public sealed class DagnyDomNode implements Node
        permits DagnyDomDocument, DagnyDomElement, DagnyDomNode.AttrView, DagnyDomNode.TextView,
        DagnyDomNode.CommentView, DagnyDomNode.PiView {

    protected final NodeStore store;
    protected final int nodeId;

    DagnyDomNode(NodeStore store, int nodeId) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.nodeId = nodeId;
    }

    public static Node wrap(NodeStore store, int nodeId) {
        if (store == null || nodeId < 0) {
            return null;
        }
        return switch (store.getNodeKind(nodeId)) {
            case NodeKind.DOCUMENT -> new DagnyDomDocument(store, nodeId);
            case NodeKind.ELEMENT -> new DagnyDomElement(store, nodeId);
            case NodeKind.ATTRIBUTE -> new AttrView(store, nodeId);
            case NodeKind.TEXT -> new TextView(store, nodeId);
            case NodeKind.COMMENT -> new CommentView(store, nodeId);
            case NodeKind.PROCESSING_INSTRUCTION -> new PiView(store, nodeId);
            default -> new DagnyDomNode(store, nodeId);
        };
    }

    public NodeStore nodeStore() {
        return store;
    }

    public int nodeId() {
        return nodeId;
    }

    @Override
    public short getNodeType() {
        return switch (store.getNodeKind(nodeId)) {
            case NodeKind.DOCUMENT -> Node.DOCUMENT_NODE;
            case NodeKind.ELEMENT -> Node.ELEMENT_NODE;
            case NodeKind.ATTRIBUTE -> Node.ATTRIBUTE_NODE;
            case NodeKind.TEXT -> Node.TEXT_NODE;
            case NodeKind.COMMENT -> Node.COMMENT_NODE;
            case NodeKind.PROCESSING_INSTRUCTION -> Node.PROCESSING_INSTRUCTION_NODE;
            default -> Node.TEXT_NODE;
        };
    }

    @Override
    public String getNodeName() {
        return switch (store.getNodeKind(nodeId)) {
            case NodeKind.DOCUMENT -> "#document";
            case NodeKind.TEXT -> "#text";
            case NodeKind.COMMENT -> "#comment";
            case NodeKind.PROCESSING_INSTRUCTION -> nonNull(store.getLocalName(nodeId));
            default -> nonNull(store.getQName(nodeId));
        };
    }

    @Override
    public String getNodeValue() {
        return switch (store.getNodeKind(nodeId)) {
            case NodeKind.ATTRIBUTE, NodeKind.TEXT, NodeKind.COMMENT, NodeKind.PROCESSING_INSTRUCTION ->
                    nonNull(store.getStringValue(nodeId));
            default -> null;
        };
    }

    @Override
    public void setNodeValue(String nodeValue) {
        throw readOnly();
    }

    @Override
    public Node getParentNode() {
        if (store.getNodeKind(nodeId) == NodeKind.ATTRIBUTE) {
            return null;
        }
        int parent = store.getParent(nodeId);
        return parent >= 0 ? wrap(store, parent) : null;
    }

    @Override
    public NodeList getChildNodes() {
        if (store.getNodeKind(nodeId) == NodeKind.ATTRIBUTE) {
            return DagnyDomNodeList.EMPTY;
        }
        List<Node> children = new ArrayList<>();
        for (int c = store.getFirstChild(nodeId); c >= 0; c = store.getNextSibling(c)) {
            children.add(wrap(store, c));
        }
        return children.isEmpty() ? DagnyDomNodeList.EMPTY : new DagnyDomNodeList(children);
    }

    @Override
    public Node getFirstChild() {
        if (store.getNodeKind(nodeId) == NodeKind.ATTRIBUTE) {
            return null;
        }
        int c = store.getFirstChild(nodeId);
        return c >= 0 ? wrap(store, c) : null;
    }

    @Override
    public Node getLastChild() {
        if (store.getNodeKind(nodeId) == NodeKind.ATTRIBUTE) {
            return null;
        }
        int last = NodeStore.NULL_NODE;
        for (int c = store.getFirstChild(nodeId); c >= 0; c = store.getNextSibling(c)) {
            last = c;
        }
        return last >= 0 ? wrap(store, last) : null;
    }

    @Override
    public Node getPreviousSibling() {
        if (store.getNodeKind(nodeId) == NodeKind.ATTRIBUTE) {
            return null;
        }
        int prev = store.getPrevSibling(nodeId);
        return prev >= 0 ? wrap(store, prev) : null;
    }

    @Override
    public Node getNextSibling() {
        if (store.getNodeKind(nodeId) == NodeKind.ATTRIBUTE) {
            return null;
        }
        int next = store.getNextSibling(nodeId);
        return next >= 0 ? wrap(store, next) : null;
    }

    @Override
    public NamedNodeMap getAttributes() {
        return null;
    }

    @Override
    public Document getOwnerDocument() {
        int doc = store.getDocumentNode();
        if (doc >= 0 && doc != nodeId && store.getNodeKind(doc) == NodeKind.DOCUMENT) {
            return new DagnyDomDocument(store, doc);
        }
        return null;
    }

    @Override public Node insertBefore(Node newChild, Node refChild) { throw readOnly(); }
    @Override public Node replaceChild(Node newChild, Node oldChild) { throw readOnly(); }
    @Override public Node removeChild(Node oldChild) { throw readOnly(); }
    @Override public Node appendChild(Node newChild) { throw readOnly(); }

    @Override
    public boolean hasChildNodes() {
        return store.getNodeKind(nodeId) != NodeKind.ATTRIBUTE && store.getFirstChild(nodeId) >= 0;
    }

    @Override public Node cloneNode(boolean deep) { throw readOnly(); }
    @Override public void normalize() {}
    @Override public boolean isSupported(String feature, String version) { return false; }

    @Override
    public String getNamespaceURI() {
        byte k = store.getNodeKind(nodeId);
        if (k != NodeKind.ELEMENT && k != NodeKind.ATTRIBUTE) {
            return null;
        }
        String uri = store.getUri(nodeId);
        return (uri == null || uri.isEmpty()) ? null : uri;
    }

    @Override
    public String getPrefix() {
        byte k = store.getNodeKind(nodeId);
        if (k != NodeKind.ELEMENT && k != NodeKind.ATTRIBUTE) {
            return null;
        }
        String p = store.getPrefix(nodeId);
        return (p == null || p.isEmpty()) ? null : p;
    }

    @Override public void setPrefix(String prefix) { throw readOnly(); }

    @Override
    public String getLocalName() {
        byte k = store.getNodeKind(nodeId);
        if (k != NodeKind.ELEMENT && k != NodeKind.ATTRIBUTE) {
            return null;
        }
        return store.getLocalName(nodeId);
    }

    @Override
    public boolean hasAttributes() {
        return store.getNodeKind(nodeId) == NodeKind.ELEMENT && store.getFirstAttribute(nodeId) >= 0;
    }

    @Override
    public String getBaseURI() {
        return store.getBaseUri(nodeId);
    }

    @Override
    public short compareDocumentPosition(Node other) {
        if (!(other instanceof DagnyDomNode o) || o.store != this.store) {
            return DOCUMENT_POSITION_DISCONNECTED;
        }
        if (o.nodeId == this.nodeId) {
            return 0;
        }
        return o.nodeId > this.nodeId ? DOCUMENT_POSITION_FOLLOWING : DOCUMENT_POSITION_PRECEDING;
    }

    @Override
    public String getTextContent() {
        return nonNull(store.getStringValue(nodeId));
    }

    @Override public void setTextContent(String textContent) { throw readOnly(); }

    @Override
    public boolean isSameNode(Node other) {
        return other instanceof DagnyDomNode o && this.store == o.store && this.nodeId == o.nodeId;
    }

    @Override public String lookupPrefix(String namespaceURI) { return null; }
    @Override public boolean isDefaultNamespace(String namespaceURI) { return false; }
    @Override public String lookupNamespaceURI(String prefix) { return null; }
    @Override public boolean isEqualNode(Node arg) { return isSameNode(arg); }
    @Override public Object getFeature(String feature, String version) { return null; }
    @Override public Object setUserData(String key, Object data, UserDataHandler handler) { throw readOnly(); }
    @Override public Object getUserData(String key) { return null; }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DagnyDomNode o && this.store == o.store && this.nodeId == o.nodeId;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(store) * 31 + nodeId;
    }

    protected static String nonNull(String s) {
        return s != null ? s : "";
    }

    protected static DOMException readOnly() {
        return new DOMException(DOMException.NO_MODIFICATION_ALLOWED_ERR, "Dagny DOM view is read-only");
    }

    NodeList collectElements(int rootId, String nsUri, String name, boolean nsAware) {
        List<Node> matches = new ArrayList<>();
        collectRecursive(rootId, nsUri, name, nsAware, matches);
        return matches.isEmpty() ? DagnyDomNodeList.EMPTY : new DagnyDomNodeList(matches);
    }

    private void collectRecursive(int id, String nsUri, String name, boolean nsAware, List<Node> matches) {
        for (int c = store.getFirstChild(id); c >= 0; c = store.getNextSibling(c)) {
            if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                if (matchesName(c, nsUri, name, nsAware)) {
                    matches.add(wrap(store, c));
                }
                collectRecursive(c, nsUri, name, nsAware, matches);
            }
        }
    }

    private boolean matchesName(int id, String nsUri, String name, boolean nsAware) {
        if (!nsAware) {
            return "*".equals(name) || Objects.equals(name, store.getQName(id));
        }
        boolean nsMatch = "*".equals(nsUri) || Objects.equals(nsUri != null ? nsUri : "", nonNull(store.getUri(id)));
        boolean localMatch = "*".equals(name) || Objects.equals(name, store.getLocalName(id));
        return nsMatch && localMatch;
    }

    static final class AttrView extends DagnyDomNode implements Attr {

        AttrView(NodeStore store, int nodeId) { super(store, nodeId); }

        @Override public String getName() { return getNodeName(); }
        @Override public boolean getSpecified() { return true; }
        @Override public String getValue() { return getNodeValue(); }
        @Override public void setValue(String value) { throw readOnly(); }
        @Override public Element getOwnerElement() {
            int p = store.getParent(nodeId);
            return p >= 0 && store.getNodeKind(p) == NodeKind.ELEMENT ? new DagnyDomElement(store, p) : null;
        }
        @Override public TypeInfo getSchemaTypeInfo() { return null; }
        @Override public boolean isId() {
            return store.getDtdMetadata() != null && store.getDtdMetadata().isIdAttribute(nodeId);
        }
    }

    static final class TextView extends DagnyDomNode implements Text {

        TextView(NodeStore store, int nodeId) { super(store, nodeId); }

        @Override public String getData() { return getNodeValue(); }
        @Override public void setData(String data) { throw readOnly(); }
        @Override public int getLength() { return getNodeValue().length(); }
        @Override public String substringData(int offset, int count) { return getNodeValue().substring(offset, offset + count); }
        @Override public void appendData(String arg) { throw readOnly(); }
        @Override public void insertData(int offset, String arg) { throw readOnly(); }
        @Override public void deleteData(int offset, int count) { throw readOnly(); }
        @Override public void replaceData(int offset, int count, String arg) { throw readOnly(); }
        @Override public Text splitText(int offset) { throw readOnly(); }
        @Override public boolean isElementContentWhitespace() { return getNodeValue().isBlank(); }
        @Override public String getWholeText() { return getNodeValue(); }
        @Override public Text replaceWholeText(String content) { throw readOnly(); }
    }

    static final class CommentView extends DagnyDomNode implements Comment {

        CommentView(NodeStore store, int nodeId) { super(store, nodeId); }

        @Override public String getData() { return getNodeValue(); }
        @Override public void setData(String data) { throw readOnly(); }
        @Override public int getLength() { return getNodeValue().length(); }
        @Override public String substringData(int offset, int count) { return getNodeValue().substring(offset, offset + count); }
        @Override public void appendData(String arg) { throw readOnly(); }
        @Override public void insertData(int offset, String arg) { throw readOnly(); }
        @Override public void deleteData(int offset, int count) { throw readOnly(); }
        @Override public void replaceData(int offset, int count, String arg) { throw readOnly(); }
    }

    static final class PiView extends DagnyDomNode implements ProcessingInstruction {

        PiView(NodeStore store, int nodeId) { super(store, nodeId); }

        @Override public String getTarget() { return getNodeName(); }
        @Override public String getData() { return getNodeValue(); }
        @Override public void setData(String data) { throw readOnly(); }
    }
}
