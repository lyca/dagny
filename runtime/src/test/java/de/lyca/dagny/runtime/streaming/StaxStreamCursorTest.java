// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.NodeItem;
import org.codehaus.stax2.XMLInputFactory2;
import org.codehaus.stax2.XMLStreamReader2;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StaxStreamCursorTest {

    private static StaxStreamCursor openCursor(String xml, XmlSecurityPolicy policy) throws Exception {
        XMLInputFactory2 factory = StreamingSourceRuntime.createInputFactory(policy);
        XMLStreamReader2 reader = (XMLStreamReader2) factory.createXMLStreamReader((String) null, new StringReader(xml));
        return new StaxStreamCursor(reader, null, null, policy);
    }

    @Test
    void testSkipSubtreeAtArbitraryDepthAndNoArgSkip() throws Exception {
        String xml = "<root><a><deep><x><y/></x></deep></a><b id='2'><c/></b><d/></root>";
        try (StaxStreamCursor cursor = openCursor(xml, XmlSecurityPolicy.DEFAULT)) {
            cursor.next(); // <root> depth 1
            cursor.next(); // <a> depth 2
            assertThat(cursor.getReader().getLocalName()).isEqualTo("a");
            cursor.skipSubtree(); // skips <a> and all descendants
            assertThat(cursor.depth()).isEqualTo(1);

            cursor.next(); // <b> depth 2
            assertThat(cursor.getAttributeValue("id", "")).isEqualTo("2");
            cursor.next(); // <c> depth 3
            assertThat(cursor.depth()).isEqualTo(3);
            // Skip from inside <c> all the way out of <b> (depth 2)
            cursor.skipSubtree(2);
            assertThat(cursor.depth()).isEqualTo(1);

            cursor.next(); // <d> depth 2
            assertThat(cursor.getReader().getLocalName()).isEqualTo("d");
        }
    }

    @Test
    void testDeferredPrologCommentsAndPisReplayedInMaterializeAndStream() throws Exception {
        String xml = "<!-- prolog-comment --><?prolog-pi data?><root><child>hi</child></root><!-- epilog -->";

        // 1. materializeDocument replays deferredProlog after getDtdMetadata() scans ahead
        try (StaxStreamCursor cursor = openCursor(xml, XmlSecurityPolicy.DEFAULT)) {
            assertThat(cursor.getDtdMetadata()).isNull();
            assertThat(cursor.deferredStartElement()).isTrue();
            assertThat(cursor.deferredProlog()).hasSize(2);

            NodeItem doc = cursor.materializeDocument();
            NodeStore store = doc.nodeStore();
            List<String> topNodes = new ArrayList<>();
            int child = store.getFirstChild(doc.nodeId());
            while (child != -1) {
                topNodes.add(NodeKind.toString(store.getNodeKind(child)) + ":" + store.getStringValue(child));
                child = store.getNextSibling(child);
            }
            assertThat(topNodes).containsExactly(
                    "comment: prolog-comment ",
                    "processing-instruction:data",
                    "element:hi",
                    "comment: epilog "
            );
        }

        // 2. streamDocumentToSerializer replays deferredProlog as well
        try (StaxStreamCursor cursor = openCursor(xml, XmlSecurityPolicy.DEFAULT)) {
            cursor.getDtdMetadata();
            StringWriter sw = new StringWriter();
            XmlSerializer ser = new XmlSerializer(sw);
            cursor.streamDocumentToSerializer(ser, true);
            ser.ensureDocumentEnded();
            assertThat(sw.toString())
                    .contains("<!-- prolog-comment -->")
                    .contains("<?prolog-pi data?>")
                    .contains("<root><child>hi</child></root>")
                    .contains("<!-- epilog -->");
        }

        // 3. next() replays deferredStartElement cleanly
        try (StaxStreamCursor cursor = openCursor(xml, XmlSecurityPolicy.DEFAULT)) {
            cursor.getDtdMetadata();
            assertThat(cursor.hasNext()).isTrue();
            assertThat(cursor.next()).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(cursor.getReader().getLocalName()).isEqualTo("root");
            assertThat(cursor.depth()).isEqualTo(1);
        }
    }

    @Test
    void testXmlSpacePreserveAndDefaultWithWhitespaceFilter() throws Exception {
        String xml = """
                <root>
                  <strip>   </strip>
                  <keep xml:space="preserve">   <nested xml:space="default">   </nested></keep>
                </root>
                """;
        WhitespaceFilter stripAll = (uri, local) -> true;
        try (StaxStreamCursor cursor = openCursor(xml, XmlSecurityPolicy.DEFAULT)) {
            cursor.setWhitespaceFilter(stripAll);
            assertThat(cursor.getWhitespaceFilter()).isSameAs(stripAll);

            List<String> textEvents = new ArrayList<>();
            while (cursor.hasNext()) {
                int ev = cursor.next();
                if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.SPACE) {
                    String parent = cursor.getCurrentAncestorElement().localName();
                    textEvents.add(parent + ":'" + cursor.getReader().getText() + "'");
                }
            }
            // Only whitespace inside <keep xml:space="preserve"> survives; <root>, <strip>, <nested xml:space="default"> stripped
            assertThat(textEvents).containsExactly("keep:'   '");
        }
    }

    @Test
    void testFileBackedResetRewindsStream(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("rewind.xml");
        Files.writeString(file, "<doc><a id='1'>first</a><b id='2'>second</b></doc>");
        try (StaxStreamCursor cursor = StreamingSourceRuntime.openCursor(file.toUri().toString(), null, null)) {
            assertThat(cursor.next()).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(cursor.getReader().getLocalName()).isEqualTo("doc");
            assertThat(cursor.next()).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(cursor.readElementText()).isEqualTo("first");

            cursor.reset();
            assertThat(cursor.depth()).isEqualTo(0);
            assertThat(cursor.getAncestorStack()).isEmpty();
            assertThat(cursor.next()).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(cursor.getReader().getLocalName()).isEqualTo("doc");
            assertThat(cursor.next()).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(cursor.getReader().getLocalName()).isEqualTo("a");
        }
    }

    @Test
    void testMaterializeSnapshotNodeForAllNodeKindsAndCopyNamespacesFalse() throws Exception {
        String xml = "<ns:root xmlns:ns='urn:ns' xmlns:extra='urn:extra' ns:k='v'>hello<!--cm--><?pi d?></ns:root>";
        try (StaxStreamCursor cursor = openCursor(xml, XmlSecurityPolicy.DEFAULT)) {
            StreamContext ctx = new StreamContext(cursor);

            // Advance to <ns:root>
            ctx.next();
            StreamedNodeItem root = ctx.currentNode();
            StreamedNodeItem attr = root.getAttribute("k", "urn:ns");
            NodeItem attrSnap = cursor.materializeSnapshotNode(attr);
            assertThat(attrSnap.nodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
            assertThat(attrSnap.stringValue()).isEqualTo("v");
            assertThat(attrSnap.nodeStore().getLocalName(attrSnap.nodeStore().getParent(attrSnap.nodeId()))).isEqualTo("root");

            // Text
            ctx.next();
            NodeItem textSnap = cursor.materializeSnapshotNode(ctx.currentNode());
            assertThat(textSnap.nodeKind()).isEqualTo(NodeKind.TEXT);
            assertThat(textSnap.stringValue()).isEqualTo("hello");

            // Comment
            ctx.next();
            NodeItem commentSnap = cursor.materializeSnapshotNode(ctx.currentNode());
            assertThat(commentSnap.nodeKind()).isEqualTo(NodeKind.COMMENT);
            assertThat(commentSnap.stringValue()).isEqualTo("cm");

            // Processing instruction
            ctx.next();
            NodeItem piSnap = cursor.materializeSnapshotNode(ctx.currentNode());
            assertThat(piSnap.nodeKind()).isEqualTo(NodeKind.PROCESSING_INSTRUCTION);
            assertThat(piSnap.stringValue()).isEqualTo("d");

            // Ancestor element snapshot when cursor is past START_ELEMENT
            NodeItem ancestorSnap = cursor.materializeSnapshotNode(root);
            assertThat(ancestorSnap.nodeKind()).isEqualTo(NodeKind.ELEMENT);
            assertThat(ancestorSnap.localName()).isEqualTo("root");
        }

        // Document snapshot and streamSubtreeToSerializer with copyNamespaces = false
        try (StaxStreamCursor cursor = openCursor(xml, XmlSecurityPolicy.DEFAULT)) {
            StreamContext ctx = new StreamContext(cursor);
            NodeItem docSnap = cursor.materializeSnapshotNode(ctx.currentNode());
            assertThat(docSnap.nodeKind()).isEqualTo(NodeKind.DOCUMENT);
        }

        try (StaxStreamCursor cursor = openCursor(xml, XmlSecurityPolicy.DEFAULT)) {
            cursor.next(); // <ns:root>
            StringWriter sw = new StringWriter();
            XmlSerializer ser = new XmlSerializer(sw);
            cursor.streamSubtreeToSerializer(ser, false);
            ser.ensureDocumentEnded();
            assertThat(sw.toString())
                    .contains("xmlns:ns=\"urn:ns\"")
                    .contains("ns:k=\"v\"")
                    .doesNotContain("xmlns:extra=");
        }
    }

    @Test
    void testAccumulatorHooksAndCounterHelpers() throws Exception {
        String xml = "<root><item>a</item><item>b</item></root>";
        try (StaxStreamCursor cursor = openCursor(xml, XmlSecurityPolicy.DEFAULT)) {
            AtomicLong preCount = cursor.registerPreDescentCounter("item");
            AtomicLong postCount = cursor.registerPostDescentCounter("item");
            AtomicReference<NodeItem[]> preAcc = cursor.registerPreDescentNodeAccumulator((arr, r) -> arr);
            AtomicReference<NodeItem[]> postAcc = cursor.registerPostDescentNodeAccumulator((arr, r) -> arr);
            List<Integer> leaves = new ArrayList<>();
            cursor.addLeafHook((ev, d, r) -> leaves.add(ev));

            while (cursor.hasNext()) {
                cursor.next();
            }
            assertThat(preCount.get()).isEqualTo(2L);
            assertThat(postCount.get()).isEqualTo(2L);
            assertThat(preAcc.get()).isEmpty();
            assertThat(postAcc.get()).isEmpty();
            assertThat(leaves).hasSize(2);
        }

        // registerNodeAccumulator materializes matching elements during traversal
        try (StaxStreamCursor cursor = openCursor(xml, XmlSecurityPolicy.DEFAULT)) {
            AtomicReference<NodeItem[]> nodes = cursor.registerNodeAccumulator("item");
            while (cursor.hasNext()) {
                cursor.next();
            }
            assertThat(nodes.get()).hasSize(2);
            assertThat(nodes.get()[0].stringValue()).isEqualTo("a");
            assertThat(nodes.get()[1].stringValue()).isEqualTo("b");
        }
    }

    @Test
    void testDtdAndExternalEntityRejectedUnderStrictSecurityPolicy() throws Exception {
        String xxeXml = """
                <!DOCTYPE root [
                  <!ENTITY ext SYSTEM "file:///etc/passwd">
                ]>
                <root>&ext;</root>
                """;
        try (StaxStreamCursor cursor = openCursor(xxeXml, XmlSecurityPolicy.STRICT_SECURE)) {
            assertThatThrownBy(() -> {
                while (cursor.hasNext()) {
                    cursor.next();
                }
            }).isInstanceOf(XMLStreamException.class);
        }

        // Unresolved entity reference with DTD support disabled under STRICT_SECURE
        String entityRefXml = "<root>&custom;</root>";
        try (StaxStreamCursor cursor = openCursor(entityRefXml, XmlSecurityPolicy.STRICT_SECURE)) {
            assertThatThrownBy(() -> {
                while (cursor.hasNext()) {
                    cursor.next();
                }
            }).isInstanceOf(XMLStreamException.class);
        }
    }
}
