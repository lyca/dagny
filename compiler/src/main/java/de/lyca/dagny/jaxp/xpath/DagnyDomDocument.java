// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import org.w3c.dom.Attr;
import org.w3c.dom.CDATASection;
import org.w3c.dom.Comment;
import org.w3c.dom.DOMConfiguration;
import org.w3c.dom.DOMImplementation;
import org.w3c.dom.Document;
import org.w3c.dom.DocumentFragment;
import org.w3c.dom.DocumentType;
import org.w3c.dom.Element;
import org.w3c.dom.EntityReference;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.ProcessingInstruction;
import org.w3c.dom.Text;

/**
 * Read-only {@link org.w3c.dom.Document} adapter backed by a {@link NodeStore} document node ID.
 */
final class DagnyDomDocument extends DagnyDomNode implements Document {

    DagnyDomDocument(NodeStore store, int nodeId) {
        super(store, nodeId);
    }

    @Override public DocumentType getDoctype() { return null; }
    @Override public DOMImplementation getImplementation() { return null; }

    @Override
    public Element getDocumentElement() {
        int el = store.getDocumentElement();
        return el >= 0 ? new DagnyDomElement(store, el) : null;
    }

    @Override public NodeList getElementsByTagName(String tagname) { return collectElements(nodeId, null, tagname, false); }
    @Override public NodeList getElementsByTagNameNS(String namespaceURI, String localName) { return collectElements(nodeId, namespaceURI, localName, true); }
    @Override public Element getElementById(String elementId) { return null; }
    @Override public String getInputEncoding() { return null; }
    @Override public String getXmlEncoding() { return null; }
    @Override public boolean getXmlStandalone() { return false; }
    @Override public void setXmlStandalone(boolean xmlStandalone) { throw readOnly(); }
    @Override public String getXmlVersion() { return "1.0"; }
    @Override public void setXmlVersion(String xmlVersion) { throw readOnly(); }
    @Override public boolean getStrictErrorChecking() { return false; }
    @Override public void setStrictErrorChecking(boolean strictErrorChecking) {}
    @Override public String getDocumentURI() { return store.getDocumentUri(); }
    @Override public void setDocumentURI(String documentURI) { throw readOnly(); }
    @Override public DOMConfiguration getDomConfig() { return null; }
    @Override public void normalizeDocument() {}
    @Override public Node adoptNode(Node source) { throw readOnly(); }
    @Override public Node importNode(Node importedNode, boolean deep) { throw readOnly(); }
    @Override public Element createElement(String tagName) { throw readOnly(); }
    @Override public DocumentFragment createDocumentFragment() { throw readOnly(); }
    @Override public Text createTextNode(String data) { throw readOnly(); }
    @Override public Comment createComment(String data) { throw readOnly(); }
    @Override public CDATASection createCDATASection(String data) { throw readOnly(); }
    @Override public ProcessingInstruction createProcessingInstruction(String target, String data) { throw readOnly(); }
    @Override public Attr createAttribute(String name) { throw readOnly(); }
    @Override public EntityReference createEntityReference(String name) { throw readOnly(); }
    @Override public Element createElementNS(String namespaceURI, String qualifiedName) { throw readOnly(); }
    @Override public Attr createAttributeNS(String namespaceURI, String qualifiedName) { throw readOnly(); }
    @Override public Node renameNode(Node n, String namespaceURI, String qualifiedName) { throw readOnly(); }
}
