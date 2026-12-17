// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.error.DynamicError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.xml.transform.OutputKeys;
import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DagnyTransformerOutputPropertiesTest {

    private static final String DEFAULT_XSLT = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:output method="xml" encoding="UTF-8" indent="no" omit-xml-declaration="yes"/>
                <xsl:param name="tag" select="'default'"/>
                <xsl:template match="/">
                    <out tag="{$tag}"><item><xsl:value-of select="/in"/></item></out>
                </xsl:template>
            </xsl:stylesheet>
            """;

    @Test
    @DisplayName("DagnyTemplates.getOutputProperties() returns independent defensive copies")
    void testTemplatesGetOutputPropertiesIsolation() throws Exception {
        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(DEFAULT_XSLT)));

        Properties copy1 = templates.getOutputProperties();
        assertThat(copy1.getProperty(OutputKeys.METHOD)).isEqualTo("xml");
        assertThat(copy1.getProperty(OutputKeys.ENCODING)).isEqualTo("UTF-8");
        assertThat(copy1.getProperty(OutputKeys.INDENT)).isEqualTo("no");
        assertThat(copy1.getProperty(OutputKeys.OMIT_XML_DECLARATION)).isEqualTo("yes");

        // Mutate the returned copy aggressively
        copy1.setProperty(OutputKeys.METHOD, "text");
        copy1.setProperty(OutputKeys.OMIT_XML_DECLARATION, "no");
        copy1.setProperty(OutputKeys.INDENT, "yes");
        copy1.setProperty("custom-key", "mutated");

        // Templates and newly created transformers must remain unaffected
        Properties copy2 = templates.getOutputProperties();
        assertThat(copy2).isNotSameAs(copy1);
        assertThat(copy2.getProperty(OutputKeys.METHOD)).isEqualTo("xml");
        assertThat(copy2.getProperty(OutputKeys.OMIT_XML_DECLARATION)).isEqualTo("yes");
        assertThat(copy2.getProperty(OutputKeys.INDENT)).isEqualTo("no");
        assertThat(copy2.getProperty("custom-key")).isNull();

        Transformer transformer = templates.newTransformer();
        assertThat(transformer.getOutputProperty(OutputKeys.METHOD)).isEqualTo("xml");
        assertThat(transformer.getOutputProperty(OutputKeys.OMIT_XML_DECLARATION)).isEqualTo("yes");
        assertThat(transformer.getOutputProperty("custom-key")).isNull();

        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<in>hello</in>")), new StreamResult(out));
        assertThat(out.toString()).isEqualTo("<out tag=\"default\"><item>hello</item></out>");
    }

    @Test
    @DisplayName("Transformer setOutputProperty, setOutputProperties, and reset restore stylesheet defaults")
    void testTransformerOutputPropertiesMutationAndReset() throws Exception {
        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(DEFAULT_XSLT)));
        Transformer transformer = templates.newTransformer();

        // Inspecting getOutputProperties() must also return an isolated copy
        Properties inspected = transformer.getOutputProperties();
        inspected.setProperty(OutputKeys.OMIT_XML_DECLARATION, "no");
        assertThat(transformer.getOutputProperty(OutputKeys.OMIT_XML_DECLARATION)).isEqualTo("yes");

        // Override via setOutputProperty and setParameter
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no");
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setParameter("tag", "override");
        assertThat(transformer.getOutputProperty(OutputKeys.OMIT_XML_DECLARATION)).isEqualTo("no");
        assertThat(transformer.getOutputProperty(OutputKeys.INDENT)).isEqualTo("yes");

        StringWriter modifiedOut = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<in>one</in>")), new StreamResult(modifiedOut));
        assertThat(modifiedOut.toString())
                .startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
                .contains("tag=\"override\"");

        // reset() must restore default output properties and clear parameters
        transformer.reset();
        assertThat(transformer.getOutputProperty(OutputKeys.OMIT_XML_DECLARATION)).isEqualTo("yes");
        assertThat(transformer.getOutputProperty(OutputKeys.INDENT)).isEqualTo("no");
        assertThat(transformer.getParameter("tag")).isNull();

        StringWriter resetOut = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<in>two</in>")), new StreamResult(resetOut));
        assertThat(resetOut.toString()).isEqualTo("<out tag=\"default\"><item>two</item></out>");

        // setOutputProperties(custom) followed by setOutputProperties(null) resets to defaults
        Properties custom = new Properties();
        custom.setProperty(OutputKeys.METHOD, "text");
        transformer.setOutputProperties(custom);
        assertThat(transformer.getOutputProperty(OutputKeys.METHOD)).isEqualTo("text");

        StringWriter textOut = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<in>plain</in>")), new StreamResult(textOut));
        assertThat(textOut.toString()).isEqualTo("plain");

        transformer.setOutputProperties(null);
        assertThat(transformer.getOutputProperty(OutputKeys.METHOD)).isEqualTo("xml");
        assertThat(transformer.getOutputProperty(OutputKeys.OMIT_XML_DECLARATION)).isEqualTo("yes");

        StringWriter restoredOut = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<in>three</in>")), new StreamResult(restoredOut));
        assertThat(restoredOut.toString()).isEqualTo("<out tag=\"default\"><item>three</item></out>");
    }

    @Test
    @DisplayName("Repeated transforms and clearParameters reset controller state cleanly after firstTransform fast path")
    void testRepeatedTransformAndClearParameters() throws Exception {
        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(DEFAULT_XSLT)));
        Transformer transformer = templates.newTransformer();

        // First transform (empty parameters, fresh controller fast path)
        StringWriter w1 = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<in>first</in>")), new StreamResult(w1));
        assertThat(w1.toString()).isEqualTo("<out tag=\"default\"><item>first</item></out>");

        // Second transform with parameter
        transformer.setParameter("tag", "second-run");
        StringWriter w2 = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<in>second</in>")), new StreamResult(w2));
        assertThat(w2.toString()).isEqualTo("<out tag=\"second-run\"><item>second</item></out>");

        // Third transform after clearParameters() must revert to default parameter value
        transformer.clearParameters();
        assertThat(transformer.getParameter("tag")).isNull();
        StringWriter w3 = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<in>third</in>")), new StreamResult(w3));
        assertThat(w3.toString()).isEqualTo("<out tag=\"default\"><item>third</item></out>");
    }

    @Test
    @DisplayName("Invalid stylesheet xsl:output defers validation error until non-raw transform and allows override")
    void testDeferredOutputPropertiesValidationAndOverride() throws Exception {
        String invalidOutputXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" omit-xml-declaration="yes" standalone="yes"/>
                    <xsl:template match="/"><ok/></xsl:template>
                </xsl:stylesheet>
                """;
        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(invalidOutputXslt)));

        Transformer failing = templates.newTransformer();
        assertThatThrownBy(() -> failing.transform(
                new StreamSource(new StringReader("<r/>")),
                new StreamResult(new StringWriter())))
                .isInstanceOf(TransformerException.class)
                .hasCauseInstanceOf(DynamicError.class)
                .cause()
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("SEPM0009");

        // Overriding standalone to omit makes validation pass
        Transformer fixed = templates.newTransformer();
        fixed.setOutputProperty(OutputKeys.STANDALONE, "omit");
        StringWriter fixedOut = new StringWriter();
        fixed.transform(new StreamSource(new StringReader("<r/>")), new StreamResult(fixedOut));
        assertThat(fixedOut.toString()).isEqualTo("<ok></ok>");
    }

    @Test
    @DisplayName("256 Virtual Threads concurrently share DagnyTemplates without cross-talk or corruption")
    void test256VirtualThreadsParallelSharedTemplates() throws Exception {
        final int threads = 256;
        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(DEFAULT_XSLT)));

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> futures = new ArrayList<>(threads);

            for (int i = 0; i < threads; i++) {
                final int id = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    Transformer transformer = templates.newTransformer();
                    StringWriter sw = new StringWriter();
                    if (id % 8 == 0) {
                        // Exercise per-transformer mutation alongside lock-free fast-path threads
                        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no");
                        transformer.setParameter("tag", "mut-" + id);
                    } else if (id % 8 == 1) {
                        Properties props = templates.getOutputProperties();
                        props.setProperty(OutputKeys.METHOD, "text");
                    }
                    transformer.transform(
                            new StreamSource(new StringReader("<in>payload-" + id + "</in>")),
                            new StreamResult(sw));
                    return sw.toString();
                }));
            }

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (int i = 0; i < threads; i++) {
                String actual = futures.get(i).get(30, TimeUnit.SECONDS);
                if (i % 8 == 0) {
                    assertThat(actual).isEqualTo(
                            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><out tag=\"mut-" + i
                                    + "\"><item>payload-" + i + "</item></out>");
                } else {
                    assertThat(actual).isEqualTo(
                            "<out tag=\"default\"><item>payload-" + i + "</item></out>");
                }
            }
        }
    }
}
