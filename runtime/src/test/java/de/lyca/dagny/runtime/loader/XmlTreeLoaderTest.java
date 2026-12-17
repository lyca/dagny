// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.loader;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.stream.XMLStreamException;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XmlTreeLoaderTest {

    @Test
    void testLoadSimpleDocument() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <book id="b1" inStock="true">
                    <title>Dagny Guide</title>
                    <author>Lars</author>
                    <!-- Review pending -->
                    <?review priority="high"?>
                </book>
                """;

        XmlTreeLoader loader = new XmlTreeLoader();
        FlatNodeStore store = loader.load(new StringReader(xml));

        int doc = store.getDocumentNode();
        assertThat(store.getNodeKind(doc)).isEqualTo(NodeKind.DOCUMENT);

        int root = store.getFirstChild(doc);
        assertThat(store.getNodeKind(root)).isEqualTo(NodeKind.ELEMENT);
        assertThat(store.getLocalName(root)).isEqualTo("book");

        // Attributes: id="b1", inStock="true"
        int attr1 = store.getFirstAttribute(root);
        assertThat(store.getLocalName(attr1)).isEqualTo("id");
        assertThat(store.getStringValue(attr1)).isEqualTo("b1");

        int attr2 = store.getNextAttribute(attr1);
        assertThat(store.getLocalName(attr2)).isEqualTo("inStock");
        assertThat(store.getStringValue(attr2)).isEqualTo("true");
        assertThat(store.getNextAttribute(attr2)).isEqualTo(NodeStore.NULL_NODE);

        // Children of book: title -> author -> comment -> pi
        // (ignoring inter-element whitespace if configured or verifying exact node flow)
        int title = store.getFirstChild(root);
        while (title != NodeStore.NULL_NODE && store.getNodeKind(title) == NodeKind.TEXT && store.getStringValue(title).isBlank()) {
            title = store.getNextSibling(title);
        }
        assertThat(store.getLocalName(title)).isEqualTo("title");
        assertThat(store.getStringValue(title)).isEqualTo("Dagny Guide");

        int author = store.getNextSibling(title);
        while (author != NodeStore.NULL_NODE && store.getNodeKind(author) == NodeKind.TEXT && store.getStringValue(author).isBlank()) {
            author = store.getNextSibling(author);
        }
        assertThat(store.getLocalName(author)).isEqualTo("author");
        assertThat(store.getStringValue(author)).isEqualTo("Lars");

        int comment = store.getNextSibling(author);
        while (comment != NodeStore.NULL_NODE && store.getNodeKind(comment) == NodeKind.TEXT && store.getStringValue(comment).isBlank()) {
            comment = store.getNextSibling(comment);
        }
        assertThat(store.getNodeKind(comment)).isEqualTo(NodeKind.COMMENT);
        assertThat(store.getStringValue(comment).trim()).isEqualTo("Review pending");

        int pi = store.getNextSibling(comment);
        while (pi != NodeStore.NULL_NODE && store.getNodeKind(pi) == NodeKind.TEXT && store.getStringValue(pi).isBlank()) {
            pi = store.getNextSibling(pi);
        }
        assertThat(store.getNodeKind(pi)).isEqualTo(NodeKind.PROCESSING_INSTRUCTION);
        assertThat(store.getLocalName(pi)).isEqualTo("review");
        assertThat(store.getStringValue(pi)).isEqualTo("priority=\"high\"");
    }

    @Test
    void testNamespacesAndPrefixes() throws Exception {
        String xml = """
                <root xmlns="http://example.com/default"
                      xmlns:foo="http://example.com/foo"
                      xmlns:bar="http://example.com/bar">
                    <foo:item bar:code="123">Content</foo:item>
                </root>
                """;

        XmlTreeLoader loader = new XmlTreeLoader();
        FlatNodeStore store = loader.load(new StringReader(xml));

        int doc = store.getDocumentNode();
        int root = store.getFirstChild(doc);
        assertThat(store.getUri(root)).isEqualTo("http://example.com/default");
        assertThat(store.getPrefix(root)).isEqualTo("");
        assertThat(store.getLocalName(root)).isEqualTo("root");

        int item = store.getFirstChild(root);
        while (item != NodeStore.NULL_NODE && store.getNodeKind(item) == NodeKind.TEXT && store.getStringValue(item).isBlank()) {
            item = store.getNextSibling(item);
        }
        assertThat(store.getUri(item)).isEqualTo("http://example.com/foo");
        assertThat(store.getPrefix(item)).isEqualTo("foo");
        assertThat(store.getLocalName(item)).isEqualTo("item");
        assertThat(store.getQName(item)).isEqualTo("foo:item");
        assertThat(store.getStringValue(item)).isEqualTo("Content");

        int codeAttr = store.getFirstAttribute(item);
        assertThat(store.getUri(codeAttr)).isEqualTo("http://example.com/bar");
        assertThat(store.getPrefix(codeAttr)).isEqualTo("bar");
        assertThat(store.getLocalName(codeAttr)).isEqualTo("code");
        assertThat(store.getStringValue(codeAttr)).isEqualTo("123");
    }

    @Test
    void testCDataAndAdjacentTextMerging() throws Exception {
        String xml = "<msg>Hello <![CDATA[<World>]]> &amp; Everyone</msg>";

        XmlTreeLoader loader = new XmlTreeLoader();
        FlatNodeStore store = loader.load(new StringReader(xml));

        int doc = store.getDocumentNode();
        int root = store.getFirstChild(doc);
        int text = store.getFirstChild(root);

        // CDATA and text chunks must be merged into a single normalized text node in XDM
        assertThat(store.getNodeKind(text)).isEqualTo(NodeKind.TEXT);
        assertThat(store.getStringValue(text)).isEqualTo("Hello <World> & Everyone");
        assertThat(store.getNextSibling(text)).isEqualTo(NodeStore.NULL_NODE);
    }

    @Test
    void testLoadFromInputStreamAndPath(@TempDir Path tempDir) throws Exception {
        String xml = "<test id=\"42\"><val>OK</val></test>";
        Path xmlFile = tempDir.resolve("sample.xml");
        Files.writeString(xmlFile, xml, StandardCharsets.UTF_8);

        XmlTreeLoader loader = new XmlTreeLoader();

        // From InputStream
        try (ByteArrayInputStream in = new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))) {
            FlatNodeStore store1 = loader.load(in);
            int root = store1.getFirstChild(store1.getDocumentNode());
            assertThat(store1.getLocalName(root)).isEqualTo("test");
        }

        // From Path
        FlatNodeStore store2 = loader.load(xmlFile);
        int root2 = store2.getFirstChild(store2.getDocumentNode());
        assertThat(store2.getLocalName(root2)).isEqualTo("test");
        assertThat(store2.getStringValue(store2.getFirstAttribute(root2))).isEqualTo("42");
    }

    @Test
    void testMalformedXmlThrowsException() {
        String badXml = "<root><unclosed></root>";
        XmlTreeLoader loader = new XmlTreeLoader();

        assertThatThrownBy(() -> loader.load(new StringReader(badXml)))
                .isInstanceOf(XMLStreamException.class);
    }

    @Test
    void testLoadWithoutSourceLocationsDefault() throws Exception {
        String xml = "<root><child/></root>";
        XmlTreeLoader loader = new XmlTreeLoader();
        FlatNodeStore store = loader.load(new StringReader(xml));
        assertThat(store.hasSourceLocations()).isFalse();
    }

    @Test
    void testLoadWithSourceLocations() throws Exception {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <root id="main">
                    <title>Test Document</title>
                    <!-- Some comment -->
                    <?target instruction?>
                </root>
                """;

        XmlTreeLoader loader = new XmlTreeLoader(true);
        FlatNodeStore store = loader.load(new StringReader(xml), null, "file:///doc.xml");

        assertThat(store.hasSourceLocations()).isTrue();

        int doc = store.getDocumentNode();
        int root = store.getFirstChild(doc);
        assertThat(store.getLocalName(root)).isEqualTo("root");
        assertThat(store.getLineNumber(root)).isEqualTo(2);
        assertThat(store.getSourceLocation(root).line()).isEqualTo(2);
        assertThat(store.getSourceLocation(root).moduleUri()).isEqualTo("file:///doc.xml");

        int attr = store.getFirstAttribute(root);
        assertThat(store.getLocalName(attr)).isEqualTo("id");
        assertThat(store.getLineNumber(attr)).isEqualTo(2);

        int title = store.getFirstChild(root);
        while (title != NodeStore.NULL_NODE && store.getNodeKind(title) == NodeKind.TEXT && store.getStringValue(title).isBlank()) {
            title = store.getNextSibling(title);
        }
        assertThat(store.getLocalName(title)).isEqualTo("title");
        assertThat(store.getLineNumber(title)).isEqualTo(3);

        int text = store.getFirstChild(title);
        assertThat(store.getNodeKind(text)).isEqualTo(NodeKind.TEXT);
        assertThat(store.getStringValue(text)).isEqualTo("Test Document");
        assertThat(store.getLineNumber(text)).isEqualTo(3);

        int comment = store.getNextSibling(title);
        while (comment != NodeStore.NULL_NODE && store.getNodeKind(comment) == NodeKind.TEXT && store.getStringValue(comment).isBlank()) {
            comment = store.getNextSibling(comment);
        }
        assertThat(store.getNodeKind(comment)).isEqualTo(NodeKind.COMMENT);
        assertThat(store.getLineNumber(comment)).isEqualTo(4);

        int pi = store.getNextSibling(comment);
        while (pi != NodeStore.NULL_NODE && store.getNodeKind(pi) == NodeKind.TEXT && store.getStringValue(pi).isBlank()) {
            pi = store.getNextSibling(pi);
        }
        assertThat(store.getNodeKind(pi)).isEqualTo(NodeKind.PROCESSING_INSTRUCTION);
        assertThat(store.getLineNumber(pi)).isEqualTo(5);
    }

    @Test
    void testDeepNestingAndXmlSpaceInheritanceWithWhitespaceFilter() throws Exception {
        int depth = 80;
        StringBuilder sb = new StringBuilder();
        sb.append("<root>");
        for (int i = 0; i < depth; i++) {
            sb.append("   <lvl");
            if (i == 40) {
                sb.append(" xml:space=\"preserve\"");
            } else if (i == 70) {
                sb.append(" xml:space=\"default\"");
            }
            sb.append(">");
        }
        sb.append("   ");
        for (int i = 0; i < depth; i++) {
            sb.append("</lvl>");
        }
        sb.append("</root>");

        WhitespaceFilter stripAll = (uri, local) -> true;
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(sb.toString()), stripAll);

        int curr = store.getFirstChild(store.getDocumentNode());
        for (int i = 0; i < depth; i++) {
            int child = store.getFirstChild(curr);
            if (i > 40 && i <= 70) {
                // Inside xml:space="preserve", whitespace-only text node is preserved
                assertThat(store.getNodeKind(child)).isEqualTo(NodeKind.TEXT);
                assertThat(store.getStringValue(child)).isEqualTo("   ");
                curr = store.getNextSibling(child);
            } else {
                // Outside xml:space="preserve" (or reset to "default"), whitespace-only text is stripped
                assertThat(store.getNodeKind(child)).isEqualTo(NodeKind.ELEMENT);
                curr = child;
            }
        }
        // Deepest element is under xml:space="default", so its whitespace-only text is stripped
        assertThat(store.getFirstChild(curr)).isEqualTo(NodeStore.NULL_NODE);
    }

    @Test
    void testCdataFlaggingDirectAndStrippedPaths() throws Exception {
        String xml = "<root><pure><![CDATA[raw]]></pure><mixed><![CDATA[a]]>b</mixed><rev>a<![CDATA[b]]></rev></root>";

        for (WhitespaceFilter filter : new WhitespaceFilter[] { null, (uri, local) -> true }) {
            FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml), filter);
            int root = store.getFirstChild(store.getDocumentNode());
            int pure = store.getFirstChild(root);
            int mixed = store.getNextSibling(pure);
            int rev = store.getNextSibling(mixed);

            int pureText = store.getFirstChild(pure);
            assertThat(store.getStringValue(pureText)).isEqualTo("raw");
            assertThat(store.isCdata(pureText)).isTrue();

            int mixedText = store.getFirstChild(mixed);
            assertThat(store.getStringValue(mixedText)).isEqualTo("ab");
            assertThat(store.isCdata(mixedText)).isFalse();

            int revText = store.getFirstChild(rev);
            assertThat(store.getStringValue(revText)).isEqualTo("ab");
            assertThat(store.isCdata(revText)).isFalse();
        }
    }

    @Test
    void testExternalEntityBaseUriWithoutSourceLocations(@TempDir Path tempDir) throws Exception {
        Path subDir = Files.createDirectories(tempDir.resolve("sub"));
        Path extEntity = subDir.resolve("part.xml");
        Files.writeString(extEntity, "<included><?ext-pi data?>hello</included>", StandardCharsets.UTF_8);

        Path mainXml = tempDir.resolve("main.xml");
        Files.writeString(mainXml, """
                <!DOCTYPE root [
                    <!ENTITY part SYSTEM "sub/part.xml">
                ]>
                <root>&part;</root>
                """, StandardCharsets.UTF_8);

        XmlTreeLoader loader = new XmlTreeLoader();
        assertThat(loader.isTrackSourceLocations()).isFalse();
        FlatNodeStore store = loader.load(mainXml);

        int root = store.getFirstChild(store.getDocumentNode());
        int included = store.getFirstChild(root);
        int pi = store.getFirstChild(included);

        assertThat(store.getBaseUri(root)).endsWith("/main.xml");
        assertThat(store.getBaseUri(included)).endsWith("/sub/part.xml");
        assertThat(store.getBaseUri(pi)).endsWith("/sub/part.xml");
    }
}
