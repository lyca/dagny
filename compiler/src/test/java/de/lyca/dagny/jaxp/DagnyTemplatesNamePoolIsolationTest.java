// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class DagnyTemplatesNamePoolIsolationTest {

    @Test
    void testConcurrentVirtualThreadStressExceedingMaxUriCodeWithoutLeak() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="*"/>
                        </out>
                    </xsl:template>
                    <xsl:template match="*">
                        <hit name="{local-name()}" ns="{namespace-uri()}"><xsl:value-of select="@v"/></hit>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        DagnyTemplates templates = (DagnyTemplates) factory.newTemplates(new StreamSource(new StringReader(xslt)));
        NamePool compiledPool = templates.getNamePool();
        assertThat(compiledPool.isFrozen()).isTrue();

        int docCount = 10_000;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> futures = new ArrayList<>(docCount);
            for (int i = 0; i < docCount; i++) {
                final int idx = i;
                final int nsIdx = idx % 6_000; // > 5,000 distinct namespace URIs (> MAX_URI_CODE = 4,095)
                futures.add(executor.submit(() -> {
                    String xml = "<ns:doc_" + idx + " xmlns:ns='urn:stress:ns:" + nsIdx + "' v='" + idx + "'/>";
                    StringWriter sw = new StringWriter();
                    templates.newTransformer().transform(new StreamSource(new StringReader(xml)), new StreamResult(sw));
                    return sw.toString();
                }));
            }

            for (int i = 0; i < docCount; i++) {
                String out = futures.get(i).get();
                assertThat(out).contains("name=\"doc_" + i + "\"");
                assertThat(out).contains("ns=\"urn:stress:ns:" + (i % 6_000) + "\"");
                assertThat(out).contains(">" + i + "</hit>");
            }
        }

        // Verify frozen Templates NamePool was never mutated or leaked into
        assertThat(compiledPool.findLocalNameCode("doc_0")).isEqualTo(-1);
        assertThat(compiledPool.findLocalNameCode("doc_9999")).isEqualTo(-1);
        assertThat(compiledPool.findUriCode("urn:stress:ns:0")).isEqualTo(-1);
        assertThat(compiledPool.findUriCode("urn:stress:ns:5999")).isEqualTo(-1);
    }

    @Test
    void testExternalNodeStoreWithUnrelatedNamePoolViaSetInitialSourceNode() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:p="urn:ext:alpha"
                                exclude-result-prefixes="p">
                    <xsl:template match="/">
                        <result>
                            <step><xsl:value-of select="p:catalog/p:item/title"/></step>
                            <dispatched><xsl:apply-templates select="p:catalog/p:item"/></dispatched>
                            <attrs><xsl:apply-templates select="p:catalog/p:item/@p:code"/></attrs>
                        </result>
                    </xsl:template>
                    <xsl:template match="p:item">
                        <item-hit><xsl:value-of select="title"/>:<xsl:value-of select="@p:code"/></item-hit>
                    </xsl:template>
                    <xsl:template match="@p:code">
                        <attr-hit><xsl:value-of select="."/></attr-hit>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        DagnyTemplates templates = (DagnyTemplates) factory.newTemplates(new StreamSource(new StringReader(xslt)));

        // Build external FlatNodeStore with a completely independent NamePool where codes do NOT match
        NamePool unrelatedPool = new NamePool();
        for (int i = 0; i < 50; i++) {
            unrelatedPool.allocate("dummy" + i, "urn:dummy:" + i, "pad" + i);
        }
        String xml = "<a:catalog xmlns:a='urn:ext:alpha'><a:item a:code='X42'><title>Widget</title></a:item><other a:otherAttr='ignored'/></a:catalog>";
        FlatNodeStore externalStore = new XmlTreeLoader(unrelatedPool).load(new StringReader(xml));

        DagnyTransformer transformer = (DagnyTransformer) templates.newTransformer();
        transformer.setOptions(transformer.options().toBuilder()
                .initialSourceNode(externalStore, externalStore.getDocumentNode())
                .build());
        StringWriter writer = new StringWriter();
        transformer.transform(null, new StreamResult(writer));

        String out = writer.toString();
        assertThat(out).contains("<step>Widget</step>");
        assertThat(out).contains("<dispatched><item-hit>Widget:X42</item-hit></dispatched>");
        assertThat(out).contains("<attrs><attr-hit>X42</attr-hit></attrs>");
    }

    @Test
    void testSequentialTransformerReuse6000DocumentsWithDistinctNamespacesWithoutLeak() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="*"/>
                        </out>
                    </xsl:template>
                    <xsl:template match="*">
                        <hit name="{local-name()}" ns="{namespace-uri()}"><xsl:value-of select="@v"/></hit>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        DagnyTemplates templates = (DagnyTemplates) factory.newTemplates(new StreamSource(new StringReader(xslt)));
        DagnyTransformer singleTransformer = (DagnyTransformer) templates.newTransformer();

        int docCount = 6_000; // > MAX_URI_CODE (4,095)
        for (int i = 0; i < docCount; i++) {
            String xml = "<r:elem_" + i + " xmlns:r='urn:reuse:" + i + "' v='" + i + "'/>";
            StringWriter sw = new StringWriter();
            singleTransformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(sw));
            String out = sw.toString();
            assertThat(out).contains("name=\"elem_" + i + "\"");
            assertThat(out).contains("ns=\"urn:reuse:" + i + "\"");
            assertThat(out).contains(">" + i + "</hit>");
        }

        NamePool compiledPool = templates.getNamePool();
        assertThat(compiledPool.findUriCode("urn:reuse:0")).isEqualTo(-1);
        assertThat(compiledPool.findUriCode("urn:reuse:5999")).isEqualTo(-1);
        NamePool lastDocOverlay = singleTransformer.getController().initialDocument().getNamePool();
        assertThat(lastDocOverlay.findUriCode("urn:reuse:0")).isEqualTo(-1);
        assertThat(lastDocOverlay.findUriCode("urn:reuse:5999")).isGreaterThanOrEqualTo(0);
        NamePool idleOverlay = singleTransformer.getNamePool();
        assertThat(idleOverlay).isNotSameAs(lastDocOverlay);
        assertThat(idleOverlay.findUriCode("urn:reuse:5999")).isEqualTo(-1);
    }

    @Test
    void testSequentialReuseWithSetInitialSourceNodeAndFnDoc(@TempDir Path tempDir) throws Exception {
        Path aux1 = tempDir.resolve("aux1.xml");
        Path aux2 = tempDir.resolve("aux2.xml");
        Files.writeString(aux1, "<a1:info xmlns:a1='urn:aux:1'>AlphaOne</a1:info>");
        Files.writeString(aux2, "<a2:info xmlns:a2='urn:aux:2'>BetaTwo</a2:info>");

        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:p="urn:ext:alpha"
                                exclude-result-prefixes="p">
                    <xsl:template match="/">
                        <result>
                            <xsl:apply-templates select="p:catalog/p:item"/>
                            <docval ns="{namespace-uri(doc(p:catalog/p:item/@aux)/*)}"><xsl:value-of select="doc(p:catalog/p:item/@aux)/*"/></docval>
                        </result>
                    </xsl:template>
                    <xsl:template match="p:item">
                        <item><xsl:value-of select="title"/></item>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        String styleSysId = tempDir.resolve("style.xsl").toUri().toASCIIString();
        DagnyTemplates templates = (DagnyTemplates) factory.newTemplates(new StreamSource(new StringReader(xslt), styleSysId));
        DagnyTransformer transformer = (DagnyTransformer) templates.newTransformer();

        NamePool pool1 = new NamePool();
        for (int i = 0; i < 15; i++) {
            pool1.allocate("p" + i, "urn:pad1:" + i, "n" + i);
        }
        FlatNodeStore store1 = new XmlTreeLoader(pool1).load(new StringReader(
                "<x:catalog xmlns:x='urn:ext:alpha'><x:item aux='aux1.xml'><title>First</title></x:item></x:catalog>"));
        NamePool overlay1 = transformer.getNamePool();
        transformer.setOptions(transformer.options().toBuilder()
                .initialSourceNode(store1, store1.getDocumentNode())
                .build());
        StringWriter w1 = new StringWriter();
        transformer.transform(null, new StreamResult(w1));
        assertThat(w1.toString()).contains("<item>First</item>").contains("<docval ns=\"urn:aux:1\">AlphaOne</docval>");
        assertThat(pool1.findUriCode("urn:aux:1")).isEqualTo(-1);
        assertThat(overlay1.findUriCode("urn:aux:1")).isGreaterThanOrEqualTo(0);

        NamePool overlay2 = transformer.getNamePool();
        assertThat(overlay2).isNotSameAs(overlay1);
        NamePool pool2 = new NamePool();
        for (int i = 0; i < 40; i++) {
            pool2.allocate("q" + i, "urn:pad2:" + i, "m" + i);
        }
        FlatNodeStore store2 = new XmlTreeLoader(pool2).load(new StringReader(
                "<y:catalog xmlns:y='urn:ext:alpha'><y:item aux='aux2.xml'><title>Second</title></y:item></y:catalog>"));
        pool2.freeze();
        transformer.setOptions(transformer.options().toBuilder()
                .initialSourceNode(store2, store2.getDocumentNode())
                .build());
        StringWriter w2 = new StringWriter();
        transformer.transform(null, new StreamResult(w2));
        assertThat(w2.toString()).contains("<item>Second</item>").contains("<docval ns=\"urn:aux:2\">BetaTwo</docval>");
        assertThat(overlay2.findUriCode("urn:aux:1")).isEqualTo(-1);
        assertThat(overlay2.findUriCode("urn:aux:2")).isGreaterThanOrEqualTo(0);
        NamePool idleOverlay = transformer.getNamePool();
        assertThat(idleOverlay).isNotSameAs(overlay2);
        assertThat(idleOverlay.findUriCode("urn:aux:2")).isEqualTo(-1);
    }
}
