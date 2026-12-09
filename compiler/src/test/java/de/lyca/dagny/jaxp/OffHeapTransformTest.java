// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.transform.Templates;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OffHeapTransformTest {

    private static final String THRESHOLD_PROP = "dagny.nodestore.offheap.thresholdBytes";

    @Test
    void testEndToEndTransformWithMemorySegmentNodeStore(@TempDir Path dir) throws Exception {
        Path auxFile = dir.resolve("aux-doc.xml");
        Files.writeString(auxFile, "<meta version=\"2.5\"><note>Loaded via fn:doc</note></meta>");

        StringBuilder data = new StringBuilder("<catalog xmlns:ns=\"urn:cat\">\n");
        for (int i = 0; i < 40; i++) {
            String cat = (i < 20) ? "A" : "B";
            data.append("  <item group=\"").append(cat).append("\" id=\"").append(i).append("\">Book ")
                    .append(i).append("</item>\n");
        }
        data.append("</catalog>");
        Path mainFile = dir.resolve("catalog.xml");
        Files.writeString(mainFile, data.toString());

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <summary docNote="{doc('aux-doc.xml')/meta/note}">
                            <xsl:for-each-group select="catalog/item" group-adjacent="@group">
                                <bucket name="{current-grouping-key()}" size="{count(current-group())}"/>
                            </xsl:for-each-group>
                        </summary>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        var xsltSource = new StreamSource(new StringReader(xslt), dir.resolve("style.xsl").toUri().toASCIIString());
        var templates = factory.newTemplates(xsltSource);

        DagnyTransformer heapTransformer = (DagnyTransformer) templates.newTransformer();
        StringWriter heapOut = new StringWriter();
        heapTransformer.transform(new StreamSource(mainFile.toFile()), new StreamResult(heapOut));
        assertThat(heapTransformer.getController().initialDocument()).isInstanceOf(FlatNodeStore.class);

        String prevProp = System.getProperty(THRESHOLD_PROP);
        System.setProperty(THRESHOLD_PROP, "64");
        try {
            DagnyTransformer offheapTransformer = (DagnyTransformer) templates.newTransformer();
            StringWriter offheapOut = new StringWriter();
            offheapTransformer.transform(new StreamSource(mainFile.toFile()), new StreamResult(offheapOut));

            assertThat(offheapTransformer.getController().initialDocument()).isInstanceOf(MemorySegmentNodeStore.class);
            MemorySegmentNodeStore initMem = (MemorySegmentNodeStore) offheapTransformer.getController().initialDocument();
            assertThat(initMem.isOwnedArena()).isTrue();
            assertThat(initMem.isClosed()).isTrue();
            assertThat(offheapOut.toString()).isEqualTo(heapOut.toString());
            assertThat(offheapOut.toString()).contains("docNote=\"Loaded via fn:doc\"");
            assertThat(offheapOut.toString()).contains("<bucket name=\"A\" size=\"20\"></bucket>");
            assertThat(offheapOut.toString()).contains("<bucket name=\"B\" size=\"20\"></bucket>");
        } finally {
            if (prevProp == null) {
                System.clearProperty(THRESHOLD_PROP);
            } else {
                System.setProperty(THRESHOLD_PROP, prevProp);
            }
        }
    }

    @Test
    void testRawResultPreservesOffHeapNodeStoreAndErrorsStillClose(@TempDir Path dir) throws Exception {
        Path mainFile = dir.resolve("data.xml");
        Files.writeString(mainFile, "<root><entry>Hello Raw OffHeap</entry></root>");

        String rawXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:sequence select="/root/entry"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String errorXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:message terminate="yes">Boom</xsl:message>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        var rawTemplates = factory.newTemplates(new StreamSource(new StringReader(rawXslt)));
        var errTemplates = factory.newTemplates(new StreamSource(new StringReader(errorXslt)));

        String prevProp = System.getProperty(THRESHOLD_PROP);
        System.setProperty(THRESHOLD_PROP, "16");
        try {
            DagnyTransformer rawTransformer = (DagnyTransformer) rawTemplates.newTransformer();
            rawTransformer.setOptions(rawTransformer.options().toBuilder().rawDeliveryFormat(true).build());
            rawTransformer.transform(new StreamSource(mainFile.toFile()), new StreamResult(new StringWriter()));

            Sequence raw = rawTransformer.getLastRawResult();
            assertThat(raw).isNotNull();
            assertThat(raw.head()).isInstanceOf(NodeItem.class);
            NodeItem item = (NodeItem) raw.head();
            assertThat(item.nodeStore()).isInstanceOf(MemorySegmentNodeStore.class);
            MemorySegmentNodeStore retained = (MemorySegmentNodeStore) item.nodeStore();
            assertThat(retained.isClosed()).isFalse();
            assertThat(item.stringValue()).isEqualTo("Hello Raw OffHeap");
            retained.close();
            assertThat(retained.isClosed()).isTrue();

            DagnyTransformer errTransformer = (DagnyTransformer) errTemplates.newTransformer();
            assertThatThrownBy(() -> errTransformer.transform(new StreamSource(mainFile.toFile()), new StreamResult(new StringWriter())))
                    .isInstanceOf(TransformerException.class);
            MemorySegmentNodeStore closedOnError = (MemorySegmentNodeStore) errTransformer.getController().initialDocument();
            assertThat(closedOnError.isClosed()).isTrue();
        } finally {
            if (prevProp == null) {
                System.clearProperty(THRESHOLD_PROP);
            } else {
                System.setProperty(THRESHOLD_PROP, prevProp);
            }
        }
    }

    @Test
    void testRawClosureRetainsOffHeapNodeStoreAndCleanerCollects(@TempDir Path dir) throws Exception {
        Path mainFile = dir.resolve("closure-data.xml");
        Files.writeString(mainFile, "<root><item>alpha</item><item>beta</item></root>");

        String closureXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="doc" select="/"/>
                        <xsl:sequence select="function() { $doc//item/string() }"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(closureXslt)));

        String prevProp = System.getProperty(THRESHOLD_PROP);
        System.setProperty(THRESHOLD_PROP, "0");
        try {
            CleanupProbe probe = executeRawClosureAndDropReferences(templates, mainFile);

            for (int attempt = 0; attempt < 50 && (probe.weakStore().get() != null || !isSliceClosed(probe.textSlice())); attempt++) {
                System.gc();
                Thread.sleep(20);
            }
            assertThat(probe.weakStore().get()).isNull();
            assertThat(isSliceClosed(probe.textSlice())).isTrue();
        } finally {
            if (prevProp == null) {
                System.clearProperty(THRESHOLD_PROP);
            } else {
                System.setProperty(THRESHOLD_PROP, prevProp);
            }
        }
    }

    private record CleanupProbe(WeakReference<MemorySegmentNodeStore> weakStore, CharSequence textSlice) {}

    private CleanupProbe executeRawClosureAndDropReferences(Templates templates, Path mainFile) throws Exception {
        DagnyTransformer rawTransformer = (DagnyTransformer) templates.newTransformer();
        rawTransformer.setOptions(rawTransformer.options().toBuilder().rawDeliveryFormat(true).build());
        rawTransformer.transform(new StreamSource(mainFile.toFile()), new StreamResult(new StringWriter()));

        Sequence raw = rawTransformer.getLastRawResult();
        assertThat(raw).isNotNull();
        assertThat(raw.head()).isInstanceOf(FunctionItem.class);
        FunctionItem closure = (FunctionItem) raw.head();

        assertThat(rawTransformer.getController().initialDocument()).isInstanceOf(MemorySegmentNodeStore.class);
        MemorySegmentNodeStore retained = (MemorySegmentNodeStore) rawTransformer.getController().initialDocument();
        assertThat(retained.isOwnedArena()).isTrue();
        assertThat(retained.isClosed()).isFalse();

        // Invoke closure AFTER transform() completed
        Sequence result = closure.invoke(List.of());
        assertThat(result.size()).isEqualTo(2);
        assertThat(result.itemAt(0).stringValue()).isEqualTo("alpha");
        assertThat(result.itemAt(1).stringValue()).isEqualTo("beta");
        assertThat(retained.isClosed()).isFalse();

        CharSequence textSlice = firstTextSlice(retained);
        assertThat(textSlice.toString()).isEqualTo("alpha");
        return new CleanupProbe(new WeakReference<>(retained), textSlice);
    }

    private static CharSequence firstTextSlice(MemorySegmentNodeStore store) {
        for (int id = 0; id < store.nodeCount(); id++) {
            if (store.getNodeKind(id) == NodeKind.TEXT) {
                return store.getRawValue(id);
            }
        }
        throw new AssertionError("No TEXT node found in store");
    }

    private static boolean isSliceClosed(CharSequence slice) {
        try {
            slice.toString();
            return false;
        } catch (IllegalStateException expected) {
            return true;
        }
    }

    @Test
    void testPooledTransformerReleasesIdleNamePoolOverlayAfterNormalTransform() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="local-name(*)"/>:<xsl:value-of select="namespace-uri(*)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        TransformerFactory factory = new DagnyTransformerFactory();
        DagnyTemplates templates = (DagnyTemplates) factory.newTemplates(new StreamSource(new StringReader(xslt)));
        DagnyTransformer pooled = (DagnyTransformer) templates.newTransformer();

        NamePool firstOverlay = pooled.getNamePool();
        StringWriter sw1 = new StringWriter();
        pooled.transform(
                new StreamSource(new StringReader("<p:idle-probe xmlns:p='urn:idle:probe:1'/>")),
                new StreamResult(sw1));
        assertThat(sw1.toString()).contains("idle-probe:urn:idle:probe:1");
        assertThat(firstOverlay.findLocalNameCode("idle-probe")).isGreaterThanOrEqualTo(0);
        assertThat(firstOverlay.findUriCode("urn:idle:probe:1")).isGreaterThanOrEqualTo(0);

        // After non-raw completion, DagnyTransformer does not retain the old overlay
        NamePool freshAfterIdle = pooled.getNamePool();
        assertThat(freshAfterIdle).isNotSameAs(firstOverlay);
        assertThat(freshAfterIdle).isNotSameAs(pooled.getController().initialDocument().getNamePool());
        assertThat(freshAfterIdle.findLocalNameCode("idle-probe")).isEqualTo(-1);
        assertThat(freshAfterIdle.findUriCode("urn:idle:probe:1")).isEqualTo(-1);
    }

    @Test
    void testStreamSourceInputStreamAndReaderAutoOffHeapAndDeterministicClose() throws Exception {
        String smallXml = "<catalog><item group=\"A\" id=\"0\">Small</item></catalog>";
        StringBuilder largeXml = new StringBuilder("<catalog>\n");
        for (int i = 0; i < 300; i++) {
            largeXml.append("  <item group=\"").append(i % 2 == 0 ? "A" : "B")
                    .append("\" id=\"").append(i).append("\">Entry-").append(i).append("</item>\n");
        }
        largeXml.append("</catalog>");

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <report total="{count(catalog/item)}" a="{count(catalog/item[@group=A])}" b="{count(catalog/item[@group=B])}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        var templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));

        StringWriter expectedLargeOut = new StringWriter();
        DagnyTransformer baseline = (DagnyTransformer) templates.newTransformer();
        baseline.transform(new StreamSource(new StringReader(largeXml.toString())), new StreamResult(expectedLargeOut));
        assertThat(baseline.getController().initialDocument()).isInstanceOf(FlatNodeStore.class);

        String prevProp = System.getProperty(THRESHOLD_PROP);
        System.setProperty(THRESHOLD_PROP, "4096");
        try {
            DagnyTransformer smallTx = (DagnyTransformer) templates.newTransformer();
            StringWriter smallOut = new StringWriter();
            smallTx.transform(
                    new StreamSource(new ByteArrayInputStream(smallXml.getBytes(StandardCharsets.UTF_8))),
                    new StreamResult(smallOut));
            assertThat(smallTx.getController().initialDocument()).isInstanceOf(FlatNodeStore.class);
            assertThat(smallOut.toString()).contains("total=\"1\"");

            DagnyTransformer streamTx = (DagnyTransformer) templates.newTransformer();
            StringWriter streamOut = new StringWriter();
            streamTx.transform(
                    new StreamSource(new ByteArrayInputStream(largeXml.toString().getBytes(StandardCharsets.UTF_8))),
                    new StreamResult(streamOut));
            assertThat(streamTx.getController().initialDocument()).isInstanceOf(MemorySegmentNodeStore.class);
            MemorySegmentNodeStore streamStore = (MemorySegmentNodeStore) streamTx.getController().initialDocument();
            assertThat(streamStore.isOwnedArena()).isTrue();
            assertThat(streamStore.isClosed()).isTrue();
            assertThat(streamOut.toString()).isEqualTo(expectedLargeOut.toString());

            DagnyTransformer readerTx = (DagnyTransformer) templates.newTransformer();
            StringWriter readerOut = new StringWriter();
            readerTx.transform(new StreamSource(new StringReader(largeXml.toString())), new StreamResult(readerOut));
            assertThat(readerTx.getController().initialDocument()).isInstanceOf(MemorySegmentNodeStore.class);
            MemorySegmentNodeStore readerStore = (MemorySegmentNodeStore) readerTx.getController().initialDocument();
            assertThat(readerStore.isOwnedArena()).isTrue();
            assertThat(readerStore.isClosed()).isTrue();
            assertThat(readerOut.toString()).isEqualTo(expectedLargeOut.toString());
        } finally {
            if (prevProp == null) {
                System.clearProperty(THRESHOLD_PROP);
            } else {
                System.setProperty(THRESHOLD_PROP, prevProp);
            }
        }
    }
}
