// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.XMLConstants;
import javax.xml.transform.dom.DOMResult;

import static org.assertj.core.api.Assertions.assertThat;

class DomResultWriterTest {

    @Test
    void testDeepTree5000ElementsWithCopyOnWriteNamespaceScopes() throws Exception {
        int depth = 5_000;
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(new NamePool());
        b.startDocument();
        for (int i = 0; i < depth; i++) {
            if (i == 0) {
                int id = b.startElement("", "urn:def", "n");
                b.addNamespaceDeclaration(id, "", "urn:def");
                b.addNamespaceDeclaration(id, "p", "urn:p1");
            } else if (i == 2_500) {
                int id = b.startElement("p", "urn:p2", "rebind");
                b.addNamespaceDeclaration(id, "p", "urn:p2");
                b.addAttribute("a", "urn:attr", "k", "v");
            } else if (i == 4_000) {
                int id = b.startElement("", "", "plain");
                b.addNamespaceDeclaration(id, "", "");
            } else if (i < 4_000) {
                b.startElement("", "urn:def", "n");
            } else {
                b.startElement("", "", "n");
            }
        }
        b.addText("deep-leaf");
        for (int i = 0; i < depth; i++) {
            b.endElement();
        }
        b.endDocument();
        FlatNodeStore store = b.build();

        DOMResult domResult = new DOMResult();
        DomResultWriter.writeDocument(store, store.getDocumentNode(), domResult);

        Document doc = (Document) domResult.getNode();
        Element cur = doc.getDocumentElement();
        assertThat(cur.getNamespaceURI()).isEqualTo("urn:def");
        assertThat(cur.getAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns")).isEqualTo("urn:def");
        assertThat(cur.getAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "p")).isEqualTo("urn:p1");

        for (int i = 1; i < depth; i++) {
            cur = (Element) cur.getFirstChild();
            if (i == 1) {
                // Intermediate element without namespace changes does NOT emit redundant xmlns
                assertThat(cur.hasAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns")).isFalse();
                assertThat(cur.hasAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "p")).isFalse();
            } else if (i == 2_500) {
                assertThat(cur.getNamespaceURI()).isEqualTo("urn:p2");
                assertThat(cur.getAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "p")).isEqualTo("urn:p2");
                assertThat(cur.getAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "a")).isEqualTo("urn:attr");
                assertThat(cur.getAttributeNS("urn:attr", "k")).isEqualTo("v");
            } else if (i == 4_000) {
                assertThat(cur.getNamespaceURI()).isNull();
                assertThat(cur.hasAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns")).isTrue();
                assertThat(cur.getAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns")).isEmpty();
            }
        }
        assertThat(cur.getTextContent()).isEqualTo("deep-leaf");
    }

    @Test
    void testCopyOnWriteDoesNotLeakSiblingNamespaceScope() throws Exception {
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(new NamePool());
        b.startDocument();
        int root = b.startElement("", "urn:root", "root");
        b.addNamespaceDeclaration(root, "", "urn:root");

        // First child rebinds default namespace to urn:child1 and binds prefix x
        int c1 = b.startElement("", "urn:child1", "c1");
        b.addNamespaceDeclaration(c1, "", "urn:child1");
        b.addNamespaceDeclaration(c1, "x", "urn:x1");
        b.endElement();

        // Second child is in urn:root and uses x bound to urn:x1 -> must declare xmlns:x because c1's scope must not leak
        int c2 = b.startElement("", "urn:root", "c2");
        b.addNamespaceDeclaration(c2, "x", "urn:x1");
        b.addAttribute("x", "urn:x1", "v", "1");
        b.endElement();

        b.endElement();
        b.endDocument();

        DOMResult domResult = new DOMResult();
        FlatNodeStore store = b.build();
        DomResultWriter.writeDocument(store, store.getDocumentNode(), domResult);

        Document doc = (Document) domResult.getNode();
        Element rootElem = doc.getDocumentElement();
        Element c1Elem = (Element) rootElem.getFirstChild();
        Element c2Elem = (Element) c1Elem.getNextSibling();

        assertThat(c1Elem.getAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns")).isEqualTo("urn:child1");
        assertThat(c1Elem.getAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "x")).isEqualTo("urn:x1");

        // c2 inherits urn:root (no redundant xmlns), and MUST declare xmlns:x="urn:x1"
        assertThat(c2Elem.hasAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns")).isFalse();
        assertThat(c2Elem.getAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "x")).isEqualTo("urn:x1");
        assertThat(c2Elem.getAttributeNS("urn:x1", "v")).isEqualTo("1");
    }
}
