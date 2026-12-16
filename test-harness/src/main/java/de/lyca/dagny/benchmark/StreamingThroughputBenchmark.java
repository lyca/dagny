// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltExecutable;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;

import javax.xml.transform.stream.StreamSource;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * Throughput benchmark comparing XSLT 3.0 StAX streaming against full in-memory materialization:
 * <ul>
 *     <li>{@code dagnyStreamingMode}: {@code xsl:source-document streamable="yes"} with
 *         {@code xsl:accumulator} and selective {@code xsl:copy-of} in O(1) heap space.</li>
 *     <li>{@code dagnyInMemoryMode}: identical logic without {@code streamable="yes"}, using
 *         {@link FlatNodeStore} (~1.5 MB / 10k items) and automatically spilling to off-heap
 *         {@code MemorySegmentNodeStore} (&gt;= 10 MB / 100k items).</li>
 *     <li>{@code saxonInMemoryMode}: identical non-streamable stylesheet on Saxon-HE 12.5
 *         (Saxon-HE does not support XSLT 3.0 streaming, which requires Saxon-EE) as throughput baseline.</li>
 * </ul>
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class StreamingThroughputBenchmark {

    @Param({"10000", "100000"})
    private int elementCount = 10_000;

    private Path tempXmlFile;
    private long xmlSizeBytes;

    private CompiledStylesheet dagnyStreamingCompiled;
    private FlatNodeStore dagnyDummyStore;

    private CompiledStylesheet dagnyInMemoryCompiled;
    private NamePool dagnyInMemoryBasePool;

    private Processor saxonProcessor;
    private XsltExecutable saxonInMemoryExecutable;

    public void setElementCount(int elementCount) {
        this.elementCount = elementCount;
    }

    public long getXmlSizeBytes() {
        return xmlSizeBytes;
    }

    @Setup(Level.Trial)
    public void setup() throws Exception {
        tempXmlFile = Files.createTempFile("dagny-streaming-bench-", ".xml");
        generateCatalogXml(tempXmlFile, elementCount);
        xmlSizeBytes = Files.size(tempXmlFile);

        String streamingXslt = buildStreamingXslt(tempXmlFile.toUri().toASCIIString());
        String inMemoryXslt = buildInMemoryXslt();

        dagnyStreamingCompiled = compileDagny(streamingXslt);
        NamePool streamBasePool = dagnyStreamingCompiled.getExecutable().namePool();
        dagnyDummyStore = new XmlTreeLoader(streamBasePool.createTransformOverlay())
                .load(new StringReader("<dummy/>"), dagnyStreamingCompiled.getWhitespaceFilter());

        dagnyInMemoryCompiled = compileDagny(inMemoryXslt);
        dagnyInMemoryBasePool = dagnyInMemoryCompiled.getExecutable().namePool();

        saxonProcessor = new Processor(false);
        saxonInMemoryExecutable = saxonProcessor.newXsltCompiler()
                .compile(new StreamSource(new StringReader(inMemoryXslt)));
    }

    @TearDown(Level.Trial)
    public void tearDown() throws IOException {
        if (tempXmlFile != null) {
            Files.deleteIfExists(tempXmlFile);
            tempXmlFile = null;
        }
    }

    private static CompiledStylesheet compileDagny(String xslt) throws Exception {
        NamePool compilePool = NamePool.getDefault().createChildPool();
        XsltLoader loader = new XsltLoader(compilePool);
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler(compilePool);
        return compiler.compile(stylesheet, compilePool);
    }

    @Benchmark
    public String dagnyStreamingMode() {
        StringWriter writer = new StringWriter(4096);
        XmlSerializer serializer = new XmlSerializer(writer);
        dagnyStreamingCompiled.transform(dagnyDummyStore, serializer);
        return writer.toString();
    }

    @Benchmark
    public String dagnyInMemoryMode() throws Exception {
        NamePool overlay = dagnyInMemoryBasePool.createTransformOverlay();
        XmlTreeLoader loader = new XmlTreeLoader(overlay);
        NodeStore store = loader.loadNodeStore(tempXmlFile, dagnyInMemoryCompiled.getWhitespaceFilter());
        try {
            StringWriter writer = new StringWriter(4096);
            XmlSerializer serializer = new XmlSerializer(writer);
            dagnyInMemoryCompiled.transform(store, serializer);
            return writer.toString();
        } finally {
            if (store instanceof AutoCloseable closeable) {
                closeable.close();
            }
        }
    }

    @Benchmark
    public String saxonInMemoryMode() throws Exception {
        Xslt30Transformer transformer = saxonInMemoryExecutable.load30();
        StringWriter writer = new StringWriter(4096);
        Serializer out = saxonProcessor.newSerializer(writer);
        transformer.transform(new StreamSource(tempXmlFile.toFile()), out);
        return writer.toString();
    }

    private static void generateCatalogXml(Path target, int items) throws IOException {
        byte[] note = "<note>Standard catalog record payload for streaming throughput</note>"
                .getBytes(StandardCharsets.UTF_8);
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(target), 64 * 1024)) {
            out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<catalog>\n".getBytes(StandardCharsets.UTF_8));
            for (int i = 1; i <= items; i++) {
                String head = "<item id=\"i" + i + "\" cat=\"c" + (i % 20) + "\"><name>Item-" + i + "</name>";
                out.write(head.getBytes(StandardCharsets.UTF_8));
                out.write(note);
                String tail = "<price>" + ((i % 90) + 10) + "</price></item>\n";
                out.write(tail.getBytes(StandardCharsets.UTF_8));
            }
            out.write("</catalog>\n".getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String buildStreamingXslt(String hrefUri) {
        return """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    exclude-result-prefixes="xs">
                    <xsl:output method="xml" omit-xml-declaration="yes"/>
                    <xsl:accumulator name="item-count" as="xs:integer" initial-value="0" streamable="yes">
                        <xsl:accumulator-rule match="item" select="$value + 1"/>
                    </xsl:accumulator>
                    <xsl:template match="/">
                        <xsl:source-document streamable="yes" use-accumulators="item-count" href="%s">
                            <catalog-summary>
                                <samples>
                                    <xsl:for-each select="catalog/item">
                                        <xsl:if test="position() mod 1000 = 0">
                                            <xsl:copy-of select="."/>
                                        </xsl:if>
                                    </xsl:for-each>
                                </samples>
                                <total-items><xsl:value-of select="accumulator-after('item-count')"/></total-items>
                            </catalog-summary>
                        </xsl:source-document>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(hrefUri);
    }

    private static String buildInMemoryXslt() {
        return """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    exclude-result-prefixes="xs">
                    <xsl:output method="xml" omit-xml-declaration="yes"/>
                    <xsl:mode use-accumulators="item-count"/>
                    <xsl:accumulator name="item-count" as="xs:integer" initial-value="0">
                        <xsl:accumulator-rule match="item" select="$value + 1"/>
                    </xsl:accumulator>
                    <xsl:template match="/">
                        <catalog-summary>
                            <samples>
                                <xsl:for-each select="catalog/item">
                                    <xsl:if test="position() mod 1000 = 0">
                                        <xsl:copy-of select="."/>
                                    </xsl:if>
                                </xsl:for-each>
                            </samples>
                            <total-items><xsl:value-of select="accumulator-after('item-count')"/></total-items>
                        </catalog-summary>
                    </xsl:template>
                </xsl:stylesheet>
                """;
    }
}
