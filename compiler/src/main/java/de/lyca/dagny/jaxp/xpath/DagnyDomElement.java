// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import de.lyca.dagny.jaxp.xpath.DagnyDomNodeList.DagnyDomNamedNodeMap;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import org.w3c.dom.Attr;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.TypeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Read-only {@link org.w3c.dom.Element} adapter backed by a {@link NodeStore} node ID.
 */
final class DagnyDomElement extends DagnyDomNode implements Element {

    DagnyDomElement(NodeStore store, int nodeId) {
        super(store, nodeId);
    }

    @Override
    public String getTagName() {
        return getNodeName();
    }

    @Override
    public NamedNodeMap getAttributes() {
        List<Node> attrs = new ArrayList<>();
        for (int a = store.getFirstAttribute(nodeId); a >= 0; a = store.getNextAttribute(a)) {
            attrs.add(new AttrView(store, a));
        }
        return attrs.isEmpty() ? DagnyDomNamedNodeMap.EMPTY_MAP : new DagnyDomNamedNodeMap(attrs);
    }

    @Override
    public String getAttribute(String name) {
        return nonNull(store.getAttribute(nodeId, name));
    }

    @Override
    public String getAttributeNS(String namespaceURI, String localName) {
        return nonNull(store.getAttribute(nodeId, namespaceURI, localName));
    }

    @Override
    public boolean hasAttribute(String name) {
        return store.hasAttribute(nodeId, name);
    }

    @Override
    public boolean hasAttributeNS(String namespaceURI, String localName) {
        return store.hasAttribute(nodeId, namespaceURI, localName);
    }

    @Override
    public Attr getAttributeNode(String name) {
        for (int a = store.getFirstAttribute(nodeId); a >= 0; a = store.getNextAttribute(a)) {
            if (Objects.equals(name, store.getQName(a)) || Objects.equals(name, store.getLocalName(a))) {
                return new AttrView(store, a);
            }
        }
        return null;
    }

    @Override
    public Attr getAttributeNodeNS(String namespaceURI, String localName) {
        String target = namespaceURI != null ? namespaceURI : "";
        for (int a = store.getFirstAttribute(nodeId); a >= 0; a = store.getNextAttribute(a)) {
            String aUri = nonNull(store.getUri(a));
            if (target.equals(aUri) && Objects.equals(localName, store.getLocalName(a))) {
                return new AttrView(store, a);
            }
        }
        return null;
    }

    @Override
    public NodeList getElementsByTagName(String name) {
        return collectElements(nodeId, null, name, false);
    }

    @Override
    public NodeList getElementsByTagNameNS(String namespaceURI, String localName) {
        return collectElements(nodeId, namespaceURI, localName, true);
    }

    @Override public void setAttribute(String name, String value) { throw readOnly(); }
    @Override public void removeAttribute(String name) { throw readOnly(); }
    @Override public Attr setAttributeNode(Attr newAttr) { throw readOnly(); }
    @Override public Attr removeAttributeNode(Attr oldAttr) { throw readOnly(); }
    @Override public void setAttributeNS(String ns, String qName, String val) { throw readOnly(); }
    @Override public void removeAttributeNS(String ns, String localName) { throw readOnly(); }
    @Override public Attr setAttributeNodeNS(Attr newAttr) { throw readOnly(); }
    @Override public TypeInfo getSchemaTypeInfo() { return null; }
    @Override public void setIdAttribute(String name, boolean isId) { throw readOnly(); }
    @Override public void setIdAttributeNS(String ns, String localName, boolean isId) { throw readOnly(); }
    @Override public void setIdAttributeNode(Attr idAttr, boolean isId) { throw readOnly(); }
}
