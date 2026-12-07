// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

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
            rawTransformer.setRawDeliveryFormat(true);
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
}
