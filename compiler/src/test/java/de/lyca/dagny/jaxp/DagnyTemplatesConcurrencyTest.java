// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Concurrency tests for {@link DagnyTemplates} and {@link DagnyTransformer}
 * validating thread-safety across parallel Virtual Threads.
 */
class DagnyTemplatesConcurrencyTest {

    private static final String BATCH_STYLESHEET = """
            <xsl:stylesheet version="3.0"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform">

                <xsl:key name="emp-by-dept" match="employee" use="../@code"/>
                <xsl:key name="emp-by-level" match="employee" use="@level"/>

                <xsl:param name="bonus" select="10"/>

                <xsl:template match="/batch">
                    <report id="{@id}" token="{@token}">
                        <stats totalEmployees="{count(//employee)}" depts="{count(dept)}"/>
                        <engineering-staff>
                            <xsl:for-each select="key('emp-by-dept', 'ENG')">
                                <xsl:apply-templates select="."/>
                            </xsl:for-each>
                        </engineering-staff>
                        <levels>
                            <xsl:for-each-group select="//employee" group-by="@level">
                                <group level="{current-grouping-key()}" count="{count(current-group())}">
                                    <xsl:for-each select="current-group()">
                                        <member id="{@id}" bonus="{$bonus}">
                                            <xsl:value-of select="name"/>
                                        </member>
                                    </xsl:for-each>
                                </group>
                            </xsl:for-each-group>
                        </levels>
                    </report>
                </xsl:template>

                <xsl:template match="employee">
                    <staff id="{@id}" dept="{../@code}" level="{@level}">
                        <name><xsl:value-of select="name"/></name>
                        <salary><xsl:value-of select="salary"/></salary>
                    </staff>
                </xsl:template>

            </xsl:stylesheet>
            """;

    private String generateXml(int index) {
        StringBuilder sb = new StringBuilder();
        sb.append("<batch id=\"batch-").append(index).append("\" token=\"tok-").append(index * 7).append("\">\n");

        sb.append("  <dept code=\"ENG\">\n");
        sb.append("    <employee id=\"emp-eng-").append(index).append("-1\" level=\"senior\">\n");
        sb.append("      <name>Alice_").append(index).append("</name>\n");
        sb.append("      <salary>8000</salary>\n");
        sb.append("    </employee>\n");
        sb.append("    <employee id=\"emp-eng-").append(index).append("-2\" level=\"lead\">\n");
        sb.append("      <name>Bob_").append(index).append("</name>\n");
        sb.append("      <salary>10000</salary>\n");
        sb.append("    </employee>\n");
        sb.append("  </dept>\n");

        sb.append("  <dept code=\"SALES\">\n");
        sb.append("    <employee id=\"emp-sales-").append(index).append("-1\" level=\"junior\">\n");
        sb.append("      <name>Charlie_").append(index).append("</name>\n");
        sb.append("      <salary>4000</salary>\n");
        sb.append("    </employee>\n");
        // Variable number of additional employees based on index
        int extras = index % 4;
        for (int e = 0; e < extras; e++) {
            sb.append("    <employee id=\"emp-sales-").append(index).append("-extra-").append(e)
                    .append("\" level=\"").append(e % 2 == 0 ? "junior" : "senior").append("\">\n");
            sb.append("      <name>SalesPerson_").append(index).append("_").append(e).append("</name>\n");
            sb.append("      <salary>").append(4500 + e * 500).append("</salary>\n");
            sb.append("    </employee>\n");
        }
        sb.append("  </dept>\n");

        sb.append("</batch>");
        return sb.toString();
    }

    private String transformDocument(Templates templates, String xml, int bonus) throws Exception {
        Transformer transformer = templates.newTransformer();
        transformer.setParameter("bonus", bonus);
        StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(writer));
        return writer.toString();
    }

    @Test
    @DisplayName("AP 6.1: 64 Virtual Threads concurrently transforming distinct XML documents via single DagnyTemplates instance")
    void test64VirtualThreadsParallelTransformations() throws Exception {
        final int THREAD_COUNT = 64;

        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(BATCH_STYLESHEET)));
        assertThat(templates).isNotNull();

        // 1. Prepare 64 unique XML documents and their sequential baseline results
        List<String> xmlDocuments = new ArrayList<>(THREAD_COUNT);
        List<String> expectedResults = new ArrayList<>(THREAD_COUNT);

        for (int i = 0; i < THREAD_COUNT; i++) {
            String xml = generateXml(i);
            xmlDocuments.add(xml);
            int bonus = (i % 10) * 5;
            String expected = transformDocument(templates, xml, bonus);
            assertThat(expected).contains("id=\"batch-" + i + "\"");
            expectedResults.add(expected);
        }

        // 2. Launch 64 Virtual Threads simultaneously using a CountDownLatch barrier
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch readyLatch = new CountDownLatch(THREAD_COUNT);
            CountDownLatch startLatch = new CountDownLatch(1);
            List<Future<String>> futures = new ArrayList<>(THREAD_COUNT);

            for (int i = 0; i < THREAD_COUNT; i++) {
                final int index = i;
                final String xml = xmlDocuments.get(i);
                final int bonus = (index % 10) * 5;

                futures.add(executor.submit(() -> {
                    readyLatch.countDown();
                    startLatch.await(); // Wait for simultaneous start

                    return transformDocument(templates, xml, bonus);
                }));
            }

            // Wait until all 64 threads are ready at the barrier
            assertThat(readyLatch.await(10, TimeUnit.SECONDS)).isTrue();
            // Release all 64 threads concurrently
            startLatch.countDown();

            // 3. Verify deterministic, identical results with zero cross-talk
            for (int i = 0; i < THREAD_COUNT; i++) {
                String actual = futures.get(i).get(15, TimeUnit.SECONDS);
                assertThat(actual)
                        .as("Result for thread/document " + i + " must match sequential baseline deterministically")
                        .isEqualTo(expectedResults.get(i));
            }
        }
    }

    @Test
    @DisplayName("AP 6.1: High-concurrency stress test with 64 Virtual Threads executing repeated transformations")
    void testVirtualThreadsRepeatedTransformationStress() throws Exception {
        final int THREAD_COUNT = 64;
        final int ITERATIONS_PER_THREAD = 8;

        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(BATCH_STYLESHEET)));
        assertThat(templates).isNotNull();

        List<String> xmlDocuments = new ArrayList<>(THREAD_COUNT);
        List<String> expectedResults = new ArrayList<>(THREAD_COUNT);

        for (int i = 0; i < THREAD_COUNT; i++) {
            String xml = generateXml(i);
            xmlDocuments.add(xml);
            expectedResults.add(transformDocument(templates, xml, i));
        }

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Void>> futures = new ArrayList<>(THREAD_COUNT);

            for (int i = 0; i < THREAD_COUNT; i++) {
                final int index = i;
                final String xml = xmlDocuments.get(i);
                final String expected = expectedResults.get(i);

                futures.add(executor.submit(() -> {
                    for (int iter = 0; iter < ITERATIONS_PER_THREAD; iter++) {
                        String actual = transformDocument(templates, xml, index);
                        assertThat(actual).isEqualTo(expected);
                    }
                    return null;
                }));
            }

            for (Future<Void> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    @DisplayName("AP 6.1: Concurrent synthetic node generation & temporary trees across Virtual Threads")
    void testConcurrentSyntheticNodesAndTemporaryTrees() throws Exception {
        final int THREAD_COUNT = 64;

        String syntheticXslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">

                    <xsl:param name="threadId" select="0"/>

                    <xsl:template match="/">
                        <xsl:variable name="tempTree">
                            <tree tid="{$threadId}">
                                <xsl:for-each select="1 to 5">
                                    <item val="{. * 10}"/>
                                </xsl:for-each>
                            </tree>
                        </xsl:variable>
                        <result thread="{$threadId}">
                            <xsl:for-each select="$tempTree//item">
                                <out><xsl:value-of select="@val"/></out>
                            </xsl:for-each>
                        </result>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(syntheticXslt)));

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch startLatch = new CountDownLatch(1);
            List<Future<String>> futures = new ArrayList<>(THREAD_COUNT);

            for (int i = 0; i < THREAD_COUNT; i++) {
                final int id = i;
                futures.add(executor.submit(() -> {
                    startLatch.await();
                    Transformer transformer = templates.newTransformer();
                    transformer.setParameter("threadId", id);
                    StringWriter writer = new StringWriter();
                    transformer.transform(new StreamSource(new StringReader("<root/>")), new StreamResult(writer));
                    return writer.toString();
                }));
            }

            startLatch.countDown();

            for (int i = 0; i < THREAD_COUNT; i++) {
                String result = futures.get(i).get(15, TimeUnit.SECONDS);
                assertThat(result).contains("<result thread=\"" + i + "\">");
                assertThat(result).contains("<out>10</out><out>20</out><out>30</out><out>40</out><out>50</out>");
                assertThat(result).contains("</result>");
            }
        }
    }
}
