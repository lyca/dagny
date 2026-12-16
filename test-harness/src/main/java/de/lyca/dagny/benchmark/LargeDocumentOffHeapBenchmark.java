// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import net.sf.saxon.s9api.DocumentBuilder;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltExecutable;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import javax.xml.transform.stream.StreamSource;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * End-to-end JMH benchmark for large (&gt; 12 MB, &gt; 200k elements) XML documents exceeding the
 * default 10 MB off-heap spillover threshold of {@code AdaptiveNodeStoreBuilder}. Compares:
 * <ul>
 *     <li>Ingestion: on-heap {@link FlatNodeStore} vs. adaptive FFM off-heap
 *         {@link MemorySegmentNodeStore} (with deterministic {@code Arena} release) vs.
 *         Saxon-HE {@code TinyTree}.</li>
 *     <li>In-memory transformation on the pre-parsed &gt; 12 MB tree using a zero-allocation
 *         {@link CountingWriter} to avoid {@code StringWriter} allocation noise under {@code -prof gc}.</li>
 * </ul>
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class LargeDocumentOffHeapBenchmark {

    private static final int DEFAULT_RECORD_COUNT = 60_000;
    static final OutputProperties OUTPUT_PROPERTIES = OutputProperties.DEFAULT.withOmitXmlDeclaration(true);

    private static final String STYLESHEET_XSLT = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:output method="xml" omit-xml-declaration="yes"/>
                <xsl:template match="/">
                    <report>
                        <xsl:apply-templates select="dataset/record[@active = 'true']"/>
                    </report>
                </xsl:template>
                <xsl:template match="record">
                    <entry id="{@id}" cat="{@category}" region="{@region}" score="{metrics/@score}">
                        <name><xsl:value-of select="title"/></name>
                        <desc><xsl:value-of select="summary"/></desc>
                    </entry>
                </xsl:template>
            </xsl:stylesheet>
            """;

    private int recordCount = DEFAULT_RECORD_COUNT;

    private byte[] xmlBytes;
    private CompiledStylesheet dagnyCompiled;
    private NamePool dagnyBaseNamePool;
    private FlatNodeStore heapStore;
    private MemorySegmentNodeStore offHeapStore;

    private Processor saxonProcessor;
    private DocumentBuilder saxonDocBuilder;
    private XsltExecutable saxonExecutable;
    private XdmNode saxonDocument;

    public void setRecordCount(int recordCount) {
        this.recordCount = recordCount;
    }

    public long getXmlSizeBytes() {
        return xmlBytes != null ? xmlBytes.length : 0L;
    }

    @Setup(Level.Trial)
    public void setup() throws Exception {
        closeOffHeapStore();
        xmlBytes = generateLargeXmlPayload(recordCount);

        NamePool compilePool = NamePool.getDefault().createChildPool();
        XsltLoader xsltLoader = new XsltLoader(compilePool);
        Stylesheet stylesheet = xsltLoader.load(new StringReader(STYLESHEET_XSLT));
        BytecodeCompiler compiler = new BytecodeCompiler(compilePool);
        dagnyCompiled = compiler.compile(stylesheet, compilePool);
        dagnyBaseNamePool = dagnyCompiled.getExecutable().namePool();

        heapStore = loadHeapStore();
        NodeStore adaptive = loadAdaptiveOffHeapStore();
        if (!(adaptive instanceof MemorySegmentNodeStore memStore)) {
            throw new IllegalStateException(
                    "Expected AdaptiveNodeStoreBuilder to spill over to MemorySegmentNodeStore for "
                            + xmlBytes.length + " byte payload, got " + adaptive.getClass().getSimpleName());
        }
        offHeapStore = memStore;

        saxonProcessor = new Processor(false);
        saxonDocBuilder = saxonProcessor.newDocumentBuilder();
        saxonExecutable = saxonProcessor.newXsltCompiler()
                .compile(new StreamSource(new StringReader(STYLESHEET_XSLT)));
        saxonDocument = saxonDocBuilder.build(new StreamSource(new ByteArrayInputStream(xmlBytes)));
    }

    @TearDown(Level.Trial)
    public void tearDown() {
        closeOffHeapStore();
    }

    private void closeOffHeapStore() {
        if (offHeapStore != null) {
            offHeapStore.close();
            offHeapStore = null;
        }
    }

    // --- Ingestion Benchmarks (raw > 12 MB UTF-8 XML bytes -> NodeStore / TinyTree) ---

    @Benchmark
    public FlatNodeStore ingestHeapOnly() throws Exception {
        return loadHeapStore();
    }

    @Benchmark
    public int ingestAdaptiveOffHeap(Blackhole bh) throws Exception {
        NodeStore store = loadAdaptiveOffHeapStore();
        try {
            if (bh != null) {
                bh.consume(store);
            }
            return store.nodeCount();
        } finally {
            if (store instanceof AutoCloseable closeable) {
                closeable.close();
            }
        }
    }

    @Benchmark
    public XdmNode ingestSaxonTinyTree() throws Exception {
        return saxonDocBuilder.build(new StreamSource(new ByteArrayInputStream(xmlBytes)));
    }

    // --- In-Memory Transformation Benchmarks (pre-parsed > 12 MB tree -> CountingWriter) ---

    @Benchmark
    public long transformHeapOnly() {
        CountingWriter out = new CountingWriter();
        dagnyCompiled.transform(heapStore, new XmlSerializer(out, OUTPUT_PROPERTIES));
        return out.charCount();
    }

    @Benchmark
    public long transformOffHeap() {
        CountingWriter out = new CountingWriter();
        dagnyCompiled.transform(offHeapStore, new XmlSerializer(out, OUTPUT_PROPERTIES));
        return out.charCount();
    }

    @Benchmark
    public long transformSaxonInMemory() throws Exception {
        CountingWriter out = new CountingWriter();
        Xslt30Transformer transformer = saxonExecutable.load30();
        Serializer serializer = saxonProcessor.newSerializer(out);
        transformer.applyTemplates(saxonDocument, serializer);
        serializer.close();
        return out.charCount();
    }

    // --- Package-private helpers for smoke verification ---

    FlatNodeStore loadHeapStore() throws Exception {
        NamePool overlay = dagnyBaseNamePool.createTransformOverlay();
        return new XmlTreeLoader(overlay)
                .load(new ByteArrayInputStream(xmlBytes), dagnyCompiled.getWhitespaceFilter());
    }

    NodeStore loadAdaptiveOffHeapStore() throws Exception {
        NamePool overlay = dagnyBaseNamePool.createTransformOverlay();
        XmlTreeLoader loader = new XmlTreeLoader(overlay).setSharedOffheapArena(true);
        return loader.loadNodeStore(
                new ByteArrayInputStream(xmlBytes), dagnyCompiled.getWhitespaceFilter(), null);
    }

    FlatNodeStore getHeapStore() {
        return heapStore;
    }

    MemorySegmentNodeStore getOffHeapStore() {
        return offHeapStore;
    }

    CompiledStylesheet getDagnyCompiled() {
        return dagnyCompiled;
    }

    XdmNode getSaxonDocument() {
        return saxonDocument;
    }

    Processor getSaxonProcessor() {
        return saxonProcessor;
    }

    XsltExecutable getSaxonExecutable() {
        return saxonExecutable;
    }

    private static byte[] generateLargeXmlPayload(int records) {
        String[] regions = {"eu-west", "eu-central", "us-east", "ap-south"};
        StringBuilder sb = new StringBuilder(records * 240 + 64);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><dataset>");
        for (int i = 0; i < records; i++) {
            sb.append("<record id=\"r").append(i)
              .append("\" category=\"cat-").append(i % 16)
              .append("\" region=\"").append(regions[i & 3])
              .append("\" active=\"").append((i & 1) == 0 ? "true" : "false")
              .append("\"><title>Record Title ").append(i)
              .append("</title><summary>Detailed payload text for catalog record ").append(i)
              .append(" with metadata and region tag</summary><metrics score=\"")
              .append(50 + (i % 50)).append("\" count=\"").append(1 + (i % 20))
              .append("\">ok</metrics></record>");
        }
        sb.append("</dataset>");
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Allocation-free {@link Writer} counting emitted characters without retaining output buffers.
     */
    static final class CountingWriter extends Writer {

        private long count;

        long charCount() {
            return count;
        }

        @Override
        public void write(int c) {
            count++;
        }

        @Override
        public void write(char[] cbuf, int off, int len) {
            count += len;
        }

        @Override
        public void write(String str, int off, int len) {
            count += len;
        }

        @Override
        public Writer append(CharSequence csq) {
            count += csq != null ? csq.length() : 4;
            return this;
        }

        @Override
        public Writer append(CharSequence csq, int start, int end) {
            count += end - start;
            return this;
        }

        @Override
        public Writer append(char c) {
            count++;
            return this;
        }

        @Override
        public void flush() {
            // No-op
        }

        @Override
        public void close() {
            // No-op
        }
    }
}
