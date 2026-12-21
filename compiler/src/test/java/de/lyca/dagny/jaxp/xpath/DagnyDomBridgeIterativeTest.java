// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Attr;
import org.w3c.dom.Comment;
import org.w3c.dom.Document;
import org.w3c.dom.DocumentFragment;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.ProcessingInstruction;
import org.w3c.dom.Text;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DagnyDomBridgeIterativeTest {

    private static final int DEEP_NESTING_LEVELS = 6_000;

    private static Document newDomDocument() throws Exception {
        return DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder().newDocument();
    }

    private static Document buildDeepDocument(int depth, Element[] endpointsOut) throws Exception {
        Document doc = newDomDocument();
        Element root = doc.createElement("n");
        root.setAttribute("d", "0");
        doc.appendChild(root);
        Element current = root;
        for (int i = 1; i < depth; i++) {
            Element child = doc.createElement("n");
            child.setAttribute("d", Integer.toString(i));
            current.appendChild(child);
            current = child;
        }
        current.appendChild(doc.createTextNode("leaf-" + depth));
        if (endpointsOut != null && endpointsOut.length >= 2) {
            endpointsOut[0] = root;
            endpointsOut[1] = current;
        }
        return doc;
    }

    @Test
    void testDeeplyNestedDomDocumentConvertsWithoutStackOverflow() throws Exception {
        Element[] endpoints = new Element[2];
        Document doc = buildDeepDocument(DEEP_NESTING_LEVELS, endpoints);
        NamePool pool = new NamePool();

        DagnyDomBridge.DomLoadedStore loaded =
                DagnyDomBridge.fromDomDocument(doc, pool, null, "urn:test:deep");
        FlatNodeStore store = loaded.store();

        int node = store.getFirstChild(store.getDocumentNode());
        assertThat(loaded.nodeIdToDom().get(node)).isSameAs(endpoints[0]);

        int depth = 0;
        int lastElem = -1;
        while (node != -1) {
            if (store.getNodeKind(node) == NodeKind.ELEMENT) {
                depth++;
                lastElem = node;
            }
            node = store.getFirstChild(node);
        }
        assertThat(depth).isEqualTo(DEEP_NESTING_LEVELS);
        assertThat(loaded.nodeIdToDom().get(lastElem)).isSameAs(endpoints[1]);
        assertThat(store.getStringValue(lastElem)).isEqualTo("leaf-" + DEEP_NESTING_LEVELS);
    }

    @Test
    void testDeeplyNestedDomSourceToDomResultIdentityTransform() throws Exception {
        Document doc = buildDeepDocument(DEEP_NESTING_LEVELS, null);
        String copyIdentityXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:copy-of select="."/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(copyIdentityXslt)));
        DOMResult result = new DOMResult();
        transformer.transform(new DOMSource(doc, "urn:test:deep-transform"), result);

        assertThat(result.getNode()).isInstanceOf(Document.class);
        Document outDoc = (Document) result.getNode();
        Element cur = outDoc.getDocumentElement();
        int depth = 0;
        Element deepest = null;
        while (cur != null) {
            depth++;
            deepest = cur;
            Node child = cur.getFirstChild();
            cur = (child instanceof Element el) ? el : null;
        }
        assertThat(depth).isEqualTo(DEEP_NESTING_LEVELS);
        assertThat(deepest).isNotNull();
        assertThat(deepest.getAttribute("d")).isEqualTo(Integer.toString(DEEP_NESTING_LEVELS - 1));
        assertThat(deepest.getTextContent()).isEqualTo("leaf-" + DEEP_NESTING_LEVELS);
    }

    @Test
    void testXmlSpacePreserveVsWhitespaceFilterAndMixedTextCdataRuns() throws Exception {
        Document doc = newDomDocument();
        Element root = doc.createElement("root");
        doc.appendChild(root);

        // Whitespace-only run split across text + CDATA -> stripped completely
        root.appendChild(doc.createTextNode("   \n"));
        root.appendChild(doc.createCDATASection("\t  "));

        // Mixed whitespace + non-whitespace run across text + CDATA -> all kept
        Element mixed = doc.createElement("mixed");
        mixed.appendChild(doc.createTextNode("  "));
        mixed.appendChild(doc.createCDATASection("hello"));
        mixed.appendChild(doc.createTextNode("  "));
        root.appendChild(mixed);

        // xml:space="preserve" inherited by child, then reset by xml:space="default"
        Element preserved = doc.createElement("keep");
        preserved.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
        preserved.appendChild(doc.createTextNode("   "));
        Element inherited = doc.createElement("child");
        inherited.appendChild(doc.createTextNode("\t\t"));
        Element reset = doc.createElement("reset");
        reset.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "default");
        reset.appendChild(doc.createTextNode("   "));
        inherited.appendChild(reset);
        preserved.appendChild(inherited);
        root.appendChild(preserved);

        WhitespaceFilter stripAll = (uri, local) -> true;
        FlatNodeStore store = DagnyDomBridge.fromDomDocument(doc, new NamePool(), stripAll, null).store();
        int rootId = store.getFirstChild(store.getDocumentNode());
        List<Integer> rootChildren = childIds(store, rootId);
        assertThat(rootChildren).hasSize(2);

        int mixedId = rootChildren.get(0);
        assertThat(store.getStringValue(mixedId)).isEqualTo("  hello  ");

        int keepId = rootChildren.get(1);
        List<Integer> keepChildren = childIds(store, keepId);
        assertThat(keepChildren).hasSize(2);
        assertThat(store.getNodeKind(keepChildren.get(0))).isEqualTo(NodeKind.TEXT);
        assertThat(store.getStringValue(keepChildren.get(0))).isEqualTo("   ");

        int childId = keepChildren.get(1);
        List<Integer> grandChildren = childIds(store, childId);
        assertThat(grandChildren).hasSize(2);
        assertThat(store.getStringValue(grandChildren.get(0))).isEqualTo("\t\t");
        assertThat(childIds(store, grandChildren.get(1))).isEmpty();
    }

    @Test
    void testEntityReferenceExpansionCommentsPisAndDetachedRoots() throws Exception {
        Document doc = newDomDocument();
        Element innerEl = doc.createElement("in-ent");
        innerEl.appendChild(doc.createTextNode("v"));
        Comment comment = doc.createComment("c-note");
        ProcessingInstruction pi = doc.createProcessingInstruction("target", "data");
        Text entText = doc.createTextNode("ent-text");

        // Synthetic node chain: root -> [EntityRef(entText, nestedEntityRef(innerEl)), comment, pi]
        Node nestedEntRef = syntheticEntityRef(innerEl, null);
        Node linkedEntText = withNextSibling(entText, nestedEntRef);
        Node linkedPi = withNextSibling(pi, null);
        Node linkedComment = withNextSibling(comment, linkedPi);
        Node linkedOuterEntRef = syntheticEntityRef(linkedEntText, linkedComment);
        Node syntheticRoot = syntheticElement("holder", linkedOuterEntRef);

        DagnyDomBridge.DomLoadedStore loaded =
                DagnyDomBridge.fromDomDocument(syntheticRoot, new NamePool(), null, "urn:test:ent");
        FlatNodeStore store = loaded.store();
        int holderId = store.getFirstChild(store.getDocumentNode());
        List<Integer> children = childIds(store, holderId);
        assertThat(children).hasSize(4);
        assertThat(store.getNodeKind(children.get(0))).isEqualTo(NodeKind.TEXT);
        assertThat(store.getStringValue(children.get(0))).isEqualTo("ent-text");
        assertThat(store.getNodeKind(children.get(1))).isEqualTo(NodeKind.ELEMENT);
        assertThat(store.getStringValue(children.get(1))).isEqualTo("v");
        assertThat(store.getNodeKind(children.get(2))).isEqualTo(NodeKind.COMMENT);
        assertThat(store.getStringValue(children.get(2))).isEqualTo("c-note");
        assertThat(store.getNodeKind(children.get(3))).isEqualTo(NodeKind.PROCESSING_INSTRUCTION);
        assertThat(store.getStringValue(children.get(3))).isEqualTo("data");

        // Detached Attr, Comment, PI, Text, DocumentFragment, and null roots
        NamePool pool = new NamePool();
        Attr attr = doc.createAttributeNS("urn:a", "p:k");
        attr.setValue("val");
        DagnyDomBridge.DomLoadedStore attrStore = DagnyDomBridge.fromDomNode(attr, pool);
        assertThat(attrStore.store().getNodeKind(attrStore.contextNodeId())).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(attrStore.store().getStringValue(attrStore.contextNodeId())).isEqualTo("val");

        DagnyDomBridge.DomLoadedStore commentStore = DagnyDomBridge.fromDomNode(comment, pool);
        assertThat(commentStore.store().getNodeKind(commentStore.contextNodeId())).isEqualTo(NodeKind.COMMENT);

        DagnyDomBridge.DomLoadedStore piStore = DagnyDomBridge.fromDomNode(pi, pool);
        assertThat(piStore.store().getNodeKind(piStore.contextNodeId())).isEqualTo(NodeKind.PROCESSING_INSTRUCTION);

        DagnyDomBridge.DomLoadedStore textStore = DagnyDomBridge.fromDomNode(entText, pool);
        assertThat(textStore.store().getNodeKind(textStore.contextNodeId())).isEqualTo(NodeKind.TEXT);

        DocumentFragment frag = doc.createDocumentFragment();
        frag.appendChild(doc.createElement("f1"));
        DagnyDomBridge.DomLoadedStore fragStore = DagnyDomBridge.fromDomDocument(frag, pool, null, null);
        assertThat(childIds(fragStore.store(), fragStore.store().getDocumentNode())).hasSize(1);

        DagnyDomBridge.DomLoadedStore nullStore = DagnyDomBridge.fromDomNode(null, pool);
        assertThat(nullStore.store().getNodeKind(nullStore.contextNodeId())).isEqualTo(NodeKind.DOCUMENT);
    }

    private static List<Integer> childIds(FlatNodeStore store, int parentId) {
        List<Integer> ids = new ArrayList<>();
        for (int c = store.getFirstChild(parentId); c != -1; c = store.getNextSibling(c)) {
            ids.add(c);
        }
        return ids;
    }

    private static Node syntheticEntityRef(Node firstChild, Node nextSibling) {
        return (Node) Proxy.newProxyInstance(
                Node.class.getClassLoader(),
                new Class<?>[]{Node.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getNodeType" -> Node.ENTITY_REFERENCE_NODE;
                    case "getFirstChild" -> firstChild;
                    case "getNextSibling" -> nextSibling;
                    case "getParentNode" -> null;
                    case "getNodeName" -> "ent";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private static Node syntheticElement(String localName, Node firstChild) {
        return (Node) Proxy.newProxyInstance(
                Node.class.getClassLoader(),
                new Class<?>[]{Node.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getNodeType" -> Node.ELEMENT_NODE;
                    case "getLocalName", "getNodeName" -> localName;
                    case "getFirstChild" -> firstChild;
                    case "getNextSibling", "getParentNode", "getAttributes",
                            "getNamespaceURI", "getPrefix", "getBaseURI" -> null;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    private static Node withNextSibling(Node delegate, Node nextSibling) {
        return (Node) Proxy.newProxyInstance(
                Node.class.getClassLoader(),
                new Class<?>[]{Node.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getNextSibling" -> nextSibling;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> method.invoke(delegate, args);
                });
    }
}
