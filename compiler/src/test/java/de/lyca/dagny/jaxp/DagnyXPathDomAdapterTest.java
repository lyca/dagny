// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Attr;
import org.w3c.dom.Comment;
import org.w3c.dom.DOMException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.ProcessingInstruction;
import org.w3c.dom.Text;

import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DagnyXPathDomAdapterTest {

    private static final String XML = """
            <root xmlns:ns="urn:test" id="r1" ns:tag="alpha">
                <!-- note -->
                <?proc data=1?>
                <ns:child kind="k">hello</ns:child>
            </root>
            """;

    @Test
    void testDomViewNavigationForElementsAttrsTextCommentsAndPis() throws Exception {
        FlatNodeStore store = new XmlTreeLoader(NamePool.getDefault().createChildPool())
                .load(new StringReader(XML));
        XPath xpath = new DagnyXPathFactory().newXPath();

        Node docNode = (Node) xpath.evaluate("/", store, XPathConstants.NODE);
        assertThat(docNode).isInstanceOf(Document.class);
        Document doc = (Document) docNode;
        assertThat(doc.getOwnerDocument()).isNull();
        Element root = doc.getDocumentElement();
        assertThat(root.getTagName()).isEqualTo("root");
        assertThat(root.getAttribute("id")).isEqualTo("r1");
        assertThat(root.getAttributeNS("urn:test", "tag")).isEqualTo("alpha");
        assertThat(root.hasAttribute("id")).isTrue();
        assertThat(root.hasAttributeNS("urn:test", "tag")).isTrue();
        assertThat(root.getAttributes().getNamedItem("id").getNodeValue()).isEqualTo("r1");
        assertThat(root.getAttributes().getNamedItemNS("urn:test", "tag").getNodeValue()).isEqualTo("alpha");

        Attr idAttr = root.getAttributeNode("id");
        assertThat(idAttr.getOwnerElement().getTagName()).isEqualTo("root");
        assertThat(idAttr.getOwnerDocument()).isNotNull();

        Node comment = (Node) xpath.evaluate("/root/comment()", store, XPathConstants.NODE);
        assertThat(comment).isInstanceOf(Comment.class);
        assertThat(((Comment) comment).getData().trim()).isEqualTo("note");

        Node pi = (Node) xpath.evaluate("/root/processing-instruction('proc')", store, XPathConstants.NODE);
        assertThat(pi).isInstanceOf(ProcessingInstruction.class);
        assertThat(((ProcessingInstruction) pi).getTarget()).isEqualTo("proc");
        assertThat(((ProcessingInstruction) pi).getData()).isEqualTo("data=1");

        NodeList children = doc.getElementsByTagNameNS("urn:test", "child");
        assertThat(children.getLength()).isEqualTo(1);
        Element child = (Element) children.item(0);
        assertThat(child.getNamespaceURI()).isEqualTo("urn:test");
        assertThat(child.getPrefix()).isEqualTo("ns");
        assertThat(child.getLocalName()).isEqualTo("child");

        Node text = child.getFirstChild();
        assertThat(text).isInstanceOf(Text.class);
        assertThat(((Text) text).getWholeText()).isEqualTo("hello");
        assertThat(child.getOwnerDocument()).isEqualTo(doc);
        assertThat(child.getOwnerDocument().isSameNode(doc)).isTrue();
    }

    @Test
    void testDomAdapterIsReadOnly() throws Exception {
        FlatNodeStore store = new XmlTreeLoader(NamePool.getDefault().createChildPool())
                .load(new StringReader("<a k='1'>txt</a>"));
        XPath xpath = new DagnyXPathFactory().newXPath();

        Element elem = (Element) xpath.evaluate("/a", store, XPathConstants.NODE);
        assertThatThrownBy(() -> elem.setAttribute("k", "2"))
                .isInstanceOf(DOMException.class);
        assertThatThrownBy(() -> elem.setTextContent("x"))
                .isInstanceOf(DOMException.class);
        assertThatThrownBy(() -> elem.getOwnerDocument().createElement("b"))
                .isInstanceOf(DOMException.class);
    }
}
