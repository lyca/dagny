// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import org.w3c.dom.DOMException;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.xpath.XPathException;
import javax.xml.xpath.XPathNodes;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;

/**
 * Read-only {@link NodeList} and JAXP {@link XPathNodes} implementation backed by a snapshot list of DOM nodes.
 */
public final class DagnyDomNodeList implements NodeList, XPathNodes {

    public static final DagnyDomNodeList EMPTY = new DagnyDomNodeList(List.of());

    private final List<Node> nodes;

    public DagnyDomNodeList(List<Node> nodes) {
        this.nodes = (nodes == null || nodes.isEmpty()) ? List.of() : List.copyOf(nodes);
    }

    @Override
    public int getLength() {
        return nodes.size();
    }

    @Override
    public Node item(int index) {
        return (index >= 0 && index < nodes.size()) ? nodes.get(index) : null;
    }

    @Override
    public int size() {
        return nodes.size();
    }

    @Override
    public Node get(int index) throws XPathException {
        if (index < 0 || index >= nodes.size()) {
            throw new XPathException("Index out of bounds: " + index + " (size=" + nodes.size() + ")");
        }
        return nodes.get(index);
    }

    @Override
    public Iterator<Node> iterator() {
        return new Iterator<>() {
            private int idx;

            @Override
            public boolean hasNext() {
                return idx < nodes.size();
            }

            @Override
            public Node next() {
                if (idx >= nodes.size()) {
                    throw new NoSuchElementException();
                }
                return nodes.get(idx++);
            }
        };
    }

    static final class DagnyDomNamedNodeMap implements NamedNodeMap {

        static final DagnyDomNamedNodeMap EMPTY_MAP = new DagnyDomNamedNodeMap(List.of());
        private final List<Node> attrs;

        DagnyDomNamedNodeMap(List<Node> attrs) {
            this.attrs = (attrs == null || attrs.isEmpty()) ? List.of() : List.copyOf(attrs);
        }

        @Override
        public Node getNamedItem(String name) {
            for (Node a : attrs) {
                if (Objects.equals(name, a.getNodeName())) {
                    return a;
                }
            }
            return null;
        }

        @Override
        public Node item(int index) {
            return (index >= 0 && index < attrs.size()) ? attrs.get(index) : null;
        }

        @Override
        public int getLength() {
            return attrs.size();
        }

        @Override
        public Node getNamedItemNS(String namespaceURI, String localName) {
            String targetNs = (namespaceURI != null && namespaceURI.isEmpty()) ? null : namespaceURI;
            for (Node a : attrs) {
                String aNs = a.getNamespaceURI();
                if (Objects.equals(targetNs, aNs) && Objects.equals(localName, a.getLocalName())) {
                    return a;
                }
            }
            return null;
        }

        @Override
        public Node setNamedItem(Node arg) {
            throw readOnly();
        }

        @Override
        public Node removeNamedItem(String name) {
            throw readOnly();
        }

        @Override
        public Node setNamedItemNS(Node arg) {
            throw readOnly();
        }

        @Override
        public Node removeNamedItemNS(String namespaceURI, String localName) {
            throw readOnly();
        }

        private static DOMException readOnly() {
            return new DOMException(DOMException.NO_MODIFICATION_ALLOWED_ERR, "Dagny DOM view is read-only");
        }
    }
}
