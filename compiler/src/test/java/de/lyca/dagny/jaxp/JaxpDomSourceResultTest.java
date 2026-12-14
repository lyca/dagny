// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Comment;
import org.w3c.dom.Document;
import org.w3c.dom.DocumentFragment;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.ProcessingInstruction;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JaxpDomSourceResultTest {

    private static Document parseDom(String xml) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newDefaultNSInstance();
        return dbf.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }

    private static Document newDomDocument() throws Exception {
        return DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder().newDocument();
    }

    @Test
    void testFactoryAdvertisesDomSourceAndDomResultFeatures() {
        TransformerFactory factory = new DagnyTransformerFactory();
        assertThat(factory.getFeature(DOMSource.FEATURE)).isTrue();
        assertThat(factory.getFeature(DOMResult.FEATURE)).isTrue();
    }

    @Test
    void testDomStylesheetAndDomInputToNewDocumentDomResult() throws Exception {
        Document xsltDoc = parseDom("""
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:app="urn:example:app"
                                xmlns:meta="urn:example:meta">
                    <xsl:template match="/">
                        <xsl:comment>top-comment</xsl:comment>
                        <xsl:processing-instruction name="app-pi">mode=fast</xsl:processing-instruction>
                        <app:response xmlns="urn:example:default" id="{/request/@id}" meta:tag="v1">
                            <greeting><xsl:value-of select="/request/name"/></greeting>
                            <plain xmlns="">unqualified</plain>
                            <xsl:comment>inner-note</xsl:comment>
                        </app:response>
                    </xsl:template>
                </xsl:stylesheet>
                """);
        Document inputDoc = parseDom("<request id=\"42\"><name>Dagny</name></request>");

        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new DOMSource(xsltDoc, "urn:xslt:main.xsl"));
        Transformer transformer = templates.newTransformer();

        DOMResult domResult = new DOMResult();
        assertThat(domResult.getNode()).isNull();

        transformer.transform(new DOMSource(inputDoc, "urn:xml:input.xml"), domResult);

        assertThat(domResult.getNode()).isInstanceOf(Document.class);
        Document outDoc = (Document) domResult.getNode();

        // Top-level comment, PI, and root element in order
        List<Node> topChildren = childList(outDoc);
        assertThat(topChildren).hasSize(3);
        assertThat(topChildren.get(0)).isInstanceOf(Comment.class);
        assertThat(((Comment) topChildren.get(0)).getData()).isEqualTo("top-comment");
        assertThat(topChildren.get(1)).isInstanceOf(ProcessingInstruction.class);
        assertThat(((ProcessingInstruction) topChildren.get(1)).getTarget()).isEqualTo("app-pi");
        assertThat(((ProcessingInstruction) topChildren.get(1)).getData()).isEqualTo("mode=fast");

        Element root = outDoc.getDocumentElement();
        assertThat(root).isSameAs(topChildren.get(2));
        assertThat(root.getNamespaceURI()).isEqualTo("urn:example:app");
        assertThat(root.getPrefix()).isEqualTo("app");
        assertThat(root.getLocalName()).isEqualTo("response");
        assertThat(root.getAttribute("id")).isEqualTo("42");
        assertThat(root.getAttributeNS("urn:example:meta", "tag")).isEqualTo("v1");

        NodeList greetings = root.getElementsByTagNameNS("urn:example:default", "greeting");
        assertThat(greetings.getLength()).isEqualTo(1);
        assertThat(greetings.item(0).getTextContent()).isEqualTo("Dagny");

        NodeList plains = root.getElementsByTagNameNS(null, "plain");
        assertThat(plains.getLength()).isEqualTo(1);
        assertThat(plains.item(0).getNamespaceURI()).isNull();
        assertThat(plains.item(0).getTextContent()).isEqualTo("unqualified");
        assertThat(((Element) plains.item(0)).getAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns")).isEmpty();
    }

    @Test
    void testDomStylesheetToStreamResultAndDomInputSystemIdAndWhitespaceStripping() throws Exception {
        Document xsltDoc = parseDom("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:strip-space elements="*"/>
                    <xsl:template match="/">
                        <info doc-uri="{document-uri(/)}" base-uri="{base-uri(/)}">
                            <count><xsl:value-of select="count(/root/node())"/></count>
                            <preserved><xsl:value-of select="string-length(/root/keep)"/></preserved>
                        </info>
                    </xsl:template>
                </xsl:stylesheet>
                """);
        Document inputDoc = parseDom("""
                <root>
                    <a/>
                    <keep xml:space="preserve">   </keep>
                </root>
                """);

        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new DOMSource(xsltDoc));
        StringWriter sw = new StringWriter();
        transformer.transform(new DOMSource(inputDoc, "urn:dagny:doc-1"), new StreamResult(sw));

        assertThat(sw.toString())
                .contains("doc-uri=\"urn:dagny:doc-1\"")
                .contains("base-uri=\"urn:dagny:doc-1\"")
                .contains("<count>2</count>")
                .contains("<preserved>3</preserved>");
    }

    @Test
    void testDomResultIntoExistingDocumentElementFragmentAndNextSibling() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <first>1</first>
                        <xsl:comment>mid</xsl:comment>
                        <second>2</second>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));

        // 1. Existing Element with nextSibling
        Document hostDoc = newDomDocument();
        Element container = hostDoc.createElementNS("urn:host", "container");
        Element before = hostDoc.createElement("before");
        Element after = hostDoc.createElement("after");
        container.appendChild(before);
        container.appendChild(after);
        hostDoc.appendChild(container);

        templates.newTransformer().transform(
                new StreamSource(new StringReader("<in/>")),
                new DOMResult(container, after)
        );

        List<Node> elemChildren = childList(container);
        assertThat(elemChildren).hasSize(5);
        assertThat(elemChildren.get(0).getNodeName()).isEqualTo("before");
        assertThat(elemChildren.get(1).getNodeName()).isEqualTo("first");
        assertThat(elemChildren.get(2).getNodeType()).isEqualTo(Node.COMMENT_NODE);
        assertThat(elemChildren.get(3).getNodeName()).isEqualTo("second");
        assertThat(elemChildren.get(4).getNodeName()).isEqualTo("after");

        // 2. Existing DocumentFragment with nextSibling
        Document fragOwner = newDomDocument();
        DocumentFragment fragment = fragOwner.createDocumentFragment();
        Element tail = fragOwner.createElement("tail");
        fragment.appendChild(tail);

        templates.newTransformer().transform(
                new StreamSource(new StringReader("<in/>")),
                new DOMResult(fragment, tail)
        );

        List<Node> fragChildren = childList(fragment);
        assertThat(fragChildren).hasSize(4);
        assertThat(fragChildren.get(0).getNodeName()).isEqualTo("first");
        assertThat(fragChildren.get(1).getNodeType()).isEqualTo(Node.COMMENT_NODE);
        assertThat(fragChildren.get(2).getNodeName()).isEqualTo("second");
        assertThat(fragChildren.get(3).getNodeName()).isEqualTo("tail");

        // 3. Existing empty Document
        String singleRootXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"><wrapped>yes</wrapped></xsl:template>
                </xsl:stylesheet>
                """;
        Document existingDoc = newDomDocument();
        factory.newTransformer(new StreamSource(new StringReader(singleRootXslt)))
                .transform(new StreamSource(new StringReader("<in/>")), new DOMResult(existingDoc));

        assertThat(existingDoc.getDocumentElement()).isNotNull();
        assertThat(existingDoc.getDocumentElement().getTagName()).isEqualTo("wrapped");
        assertThat(existingDoc.getDocumentElement().getTextContent()).isEqualTo("yes");
    }

    @Test
    void testDomSourceSubElementAndProgrammaticDomStylesheetWithDomInclude() throws Exception {
        // Programmatically build stylesheet DOM without explicit xmlns:xsl attribute nodes
        String xslNs = "http://www.w3.org/1999/XSL/Transform";
        Document xsltDoc = newDomDocument();
        Element stylesheet = xsltDoc.createElementNS(xslNs, "xsl:stylesheet");
        stylesheet.setAttribute("version", "3.0");
        xsltDoc.appendChild(stylesheet);

        Element include = xsltDoc.createElementNS(xslNs, "xsl:include");
        include.setAttribute("href", "urn:dom:helper.xsl");
        stylesheet.appendChild(include);

        Element template = xsltDoc.createElementNS(xslNs, "xsl:template");
        template.setAttribute("match", "/");
        stylesheet.appendChild(template);

        Element call = xsltDoc.createElementNS(xslNs, "xsl:call-template");
        call.setAttribute("name", "emit");
        template.appendChild(call);

        Document includedDoc = parseDom("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:p="urn:ns:p">
                    <xsl:template name="emit">
                        <out><xsl:value-of select="/p:section/p:title"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        TransformerFactory factory = new DagnyTransformerFactory();
        factory.setURIResolver((href, base) ->
                "urn:dom:helper.xsl".equals(href) ? new DOMSource(includedDoc, href) : null);

        // Pass a sub-element (not the Document root) as DOMSource, inheriting xmlns:p from its parent
        Document bigDoc = parseDom("""
                <wrapper xmlns:p="urn:ns:p">
                    <p:section><p:title>Subtree Title</p:title></p:section>
                </wrapper>
                """);
        Element sectionElem = (Element) bigDoc.getElementsByTagNameNS("urn:ns:p", "section").item(0);

        Transformer transformer = factory.newTransformer(new DOMSource(xsltDoc, "urn:dom:main.xsl"));
        DOMResult domResult = new DOMResult();
        transformer.transform(new DOMSource(sectionElem), domResult);

        Document outDoc = (Document) domResult.getNode();
        assertThat(outDoc.getDocumentElement().getTagName()).isEqualTo("out");
        assertThat(outDoc.getDocumentElement().getTextContent()).isEqualTo("Subtree Title");
    }

    private static List<Node> childList(Node parent) {
        List<Node> list = new ArrayList<>();
        for (Node c = parent.getFirstChild(); c != null; c = c.getNextSibling()) {
            list.add(c);
        }
        return list;
    }
}
