// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.serializer.OutputProperties;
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
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Multi-threaded scaling JMH benchmark comparing concurrent execution of a single shared,
 * immutable compiled stylesheet across Dagný, Saxon-HE 12.5, and JDK Xalan under {@code -t 1},
 * {@code -t 4}, and {@code -t 8} worker threads.
 *
 * <p>Covers two scenarios:
 * <ul>
 *     <li>Shared compiled templates with distinct per-thread catalog payloads (JAXP vs. direct
 *         child-{@link NamePool} vs. direct overlay-{@link NamePool} vs. Saxon-HE vs. JDK Xalan).</li>
 *     <li>Dynamic per-request QName allocation comparing Dagný shared/child/overlay {@link NamePool}
 *         strategies against Saxon-HE and JDK Xalan using contention-free thread-local QName
 *         sequences.</li>
 * </ul>
 *
 * <p>Runs in {@link Mode#Throughput} ({@code ops/s}) by default; pass {@code -bm avgt -tu us}
 * for latency in {@code us/op}.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Threads(8)
@Warmup(iterations = 6, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class ConcurrentTransformationBenchmark {

    private static final int DEFAULT_BOOK_COUNT = 100;
    private static final int DEFAULT_DYNAMIC_ELEMENTS = 16;
    private static final int LOCAL_DYNAMIC_SEQ_STRIDE = 4096;
    private static final int LOCAL_DYNAMIC_SEQ_MASK = LOCAL_DYNAMIC_SEQ_STRIDE - 1;
    static final OutputProperties OUTPUT_PROPERTIES = OutputProperties.DEFAULT.withOmitXmlDeclaration(true);

    private static final String CATALOG_XSLT = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:output method="xml" omit-xml-declaration="yes"/>
                <xsl:template match="/">
                    <catalog-html worker="{catalog/@worker}">
                        <xsl:apply-templates select="catalog/book"/>
                    </catalog-html>
                </xsl:template>
                <xsl:template match="book">
                    <div class="book-entry" data-id="{@id}">
                        <h1><xsl:value-of select="title"/></h1>
                        <p><xsl:value-of select="author"/></p>
                    </div>
                </xsl:template>
            </xsl:stylesheet>
            """;

    private static final String DYNAMIC_QNAME_XSLT = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:output method="xml" omit-xml-declaration="yes"/>
                <xsl:template match="/">
                    <envelope worker="{batch/@worker}" seq="{batch/@seq}">
                        <xsl:apply-templates select="batch/*"/>
                    </envelope>
                </xsl:template>
                <xsl:template match="batch/*">
                    <field name="{local-name()}"><xsl:value-of select="."/></field>
                </xsl:template>
            </xsl:stylesheet>
            """;

    private final AtomicInteger threadIdGenerator = new AtomicInteger();

    private int bookCount = DEFAULT_BOOK_COUNT;
    private int dynamicElementCount = DEFAULT_DYNAMIC_ELEMENTS;

    private CompiledStylesheet dagnyCompiled;
    private NamePool dagnyBaseNamePool;
    private Templates dagnyTemplates;

    private CompiledStylesheet dagnyDynamicCompiled;
    private NamePool dagnyDynamicBaseNamePool;
    private volatile NamePool sharedDynamicNamePool;

    private Templates jdkTemplates;
    private Templates jdkDynamicTemplates;
    private Processor saxonProcessor;
    private XsltExecutable saxonExecutable;
    private XsltExecutable saxonDynamicExecutable;

    public void setBookCount(int bookCount) {
        this.bookCount = bookCount;
    }

    public void setDynamicElementCount(int dynamicElementCount) {
        this.dynamicElementCount = dynamicElementCount;
    }

    @Setup(Level.Trial)
    public void setupTrial() throws Exception {
        threadIdGenerator.set(0);

        NamePool catalogCompilePool = NamePool.getDefault().createChildPool();
        dagnyCompiled = compileStylesheet(CATALOG_XSLT, catalogCompilePool);
        dagnyBaseNamePool = dagnyCompiled.getExecutable().namePool();
        dagnyBaseNamePool.freeze();

        NamePool dynamicCompilePool = NamePool.getDefault().createChildPool();
        dagnyDynamicCompiled = compileStylesheet(DYNAMIC_QNAME_XSLT, dynamicCompilePool);
        dagnyDynamicBaseNamePool = dagnyDynamicCompiled.getExecutable().namePool();
        dagnyDynamicBaseNamePool.freeze();
        sharedDynamicNamePool = dagnyDynamicBaseNamePool.createChildPool();

        DagnyTransformerFactory dagnyFactory = new DagnyTransformerFactory();
        dagnyTemplates = dagnyFactory.newTemplates(new StreamSource(new StringReader(CATALOG_XSLT)));

        TransformerFactory jdkFactory = TransformerFactory.newDefaultInstance();
        jdkTemplates = jdkFactory.newTemplates(new StreamSource(new StringReader(CATALOG_XSLT)));
        jdkDynamicTemplates = jdkFactory.newTemplates(new StreamSource(new StringReader(DYNAMIC_QNAME_XSLT)));

        saxonProcessor = new Processor(false);
        saxonExecutable = saxonProcessor.newXsltCompiler()
                .compile(new StreamSource(new StringReader(CATALOG_XSLT)));
        saxonDynamicExecutable = saxonProcessor.newXsltCompiler()
                .compile(new StreamSource(new StringReader(DYNAMIC_QNAME_XSLT)));
    }

    @Setup(Level.Iteration)
    public void resetSharedDynamicPool() {
        sharedDynamicNamePool = dagnyDynamicBaseNamePool.createChildPool();
    }

    private static CompiledStylesheet compileStylesheet(String xslt, NamePool pool) throws Exception {
        XsltLoader loader = new XsltLoader(pool);
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler(pool);
        return compiler.compile(stylesheet, pool);
    }

    int nextThreadId() {
        return threadIdGenerator.getAndIncrement();
    }

    /**
     * Thread-local JMH working state giving each worker thread its own distinct input payload,
     * contention-free dynamic QName sequence counter, and reusable unsynchronized output writer
     * so concurrent transformations exercise independent request data.
     */
    @State(Scope.Thread)
    public static class ThreadWorkState {
        private int workerId;
        private int localSeq;
        private String catalogXml;
        private StringBuilder dynamicBuffer;
        private ReusableStringBuilderWriter outputWriter;

        @Setup(Level.Trial)
        public void setup(ConcurrentTransformationBenchmark benchmark) {
            this.workerId = benchmark.nextThreadId();
            this.localSeq = 0;
            this.catalogXml = buildCatalogXml(workerId, benchmark.bookCount);
            this.dynamicBuffer = new StringBuilder(benchmark.dynamicElementCount * 48 + 64);
            this.outputWriter = new ReusableStringBuilderWriter(Math.max(4096, benchmark.bookCount * 128 + 256));
        }

        @Setup(Level.Iteration)
        public void resetLocalSeq() {
            this.localSeq = 0;
        }

        int nextDynamicSeq() {
            return workerId * LOCAL_DYNAMIC_SEQ_STRIDE + (localSeq++ & LOCAL_DYNAMIC_SEQ_MASK);
        }

        ReusableStringBuilderWriter resetOutputWriter() {
            outputWriter.reset();
            return outputWriter;
        }

        public int workerId() {
            return workerId;
        }

        public String catalogXml() {
            return catalogXml;
        }

        String buildDynamicXml(int seq, int elementCount) {
            StringBuilder sb = dynamicBuffer;
            sb.setLength(0);
            sb.append("<batch worker=\"").append(workerId).append("\" seq=\"").append(seq).append("\">");
            for (int i = 0; i < elementCount; i++) {
                sb.append("<dyn_").append(seq).append('_').append(i).append(">v")
                  .append(workerId).append('_').append(i)
                  .append("</dyn_").append(seq).append('_').append(i).append('>');
            }
            sb.append("</batch>");
            return sb.toString();
        }
    }

    // --- Shared Immutable Templates Benchmarks (JAXP vs Direct Child/Overlay-Pool vs Saxon vs Xalan) ---

    @Benchmark
    public String dagnySharedTemplatesConcurrent(ThreadWorkState work) throws Exception {
        Transformer transformer = dagnyTemplates.newTransformer();
        ReusableStringBuilderWriter writer = work.resetOutputWriter();
        transformer.transform(new StreamSource(new StringReader(work.catalogXml)), new StreamResult(writer));
        return writer.toString();
    }

    @Benchmark
    public String dagnyDirectChildPoolConcurrent(ThreadWorkState work) throws Exception {
        NamePool childPool = dagnyBaseNamePool.createChildPool();
        FlatNodeStore store = new XmlTreeLoader(childPool)
                .load(new StringReader(work.catalogXml), dagnyCompiled.getWhitespaceFilter());
        ReusableStringBuilderWriter writer = work.resetOutputWriter();
        dagnyCompiled.transform(store, new XmlSerializer(writer, OUTPUT_PROPERTIES));
        return writer.toString();
    }

    @Benchmark
    public String dagnyDirectOverlayPoolConcurrent(ThreadWorkState work) throws Exception {
        NamePool overlay = dagnyBaseNamePool.createTransformOverlay();
        FlatNodeStore store = new XmlTreeLoader(overlay)
                .load(new StringReader(work.catalogXml), dagnyCompiled.getWhitespaceFilter());
        ReusableStringBuilderWriter writer = work.resetOutputWriter();
        dagnyCompiled.transform(store, new XmlSerializer(writer, OUTPUT_PROPERTIES));
        return writer.toString();
    }

    @Benchmark
    public String saxonConcurrent(ThreadWorkState work) throws Exception {
        Xslt30Transformer transformer = saxonExecutable.load30();
        ReusableStringBuilderWriter writer = work.resetOutputWriter();
        Serializer out = saxonProcessor.newSerializer(writer);
        transformer.transform(new StreamSource(new StringReader(work.catalogXml)), out);
        return writer.toString();
    }

    @Benchmark
    public String jdkXalanConcurrent(ThreadWorkState work) throws Exception {
        Transformer transformer = jdkTemplates.newTransformer();
        ReusableStringBuilderWriter writer = work.resetOutputWriter();
        transformer.transform(new StreamSource(new StringReader(work.catalogXml)), new StreamResult(writer));
        return writer.toString();
    }

    // --- Dynamic Per-Thread QName Allocation Benchmarks (Dagný Shared/Child/Overlay vs Saxon vs Xalan) ---

    @Benchmark
    public String dagnyDynamicQNamesSharedPoolConcurrent(ThreadWorkState work) throws Exception {
        String xml = work.buildDynamicXml(work.nextDynamicSeq(), dynamicElementCount);
        FlatNodeStore store = new XmlTreeLoader(sharedDynamicNamePool)
                .load(new StringReader(xml), dagnyDynamicCompiled.getWhitespaceFilter());
        ReusableStringBuilderWriter writer = work.resetOutputWriter();
        dagnyDynamicCompiled.transform(store, new XmlSerializer(writer, OUTPUT_PROPERTIES));
        return writer.toString();
    }

    @Benchmark
    public String dagnyDynamicQNamesChildPoolConcurrent(ThreadWorkState work) throws Exception {
        String xml = work.buildDynamicXml(work.nextDynamicSeq(), dynamicElementCount);
        NamePool childPool = dagnyDynamicBaseNamePool.createChildPool();
        FlatNodeStore store = new XmlTreeLoader(childPool)
                .load(new StringReader(xml), dagnyDynamicCompiled.getWhitespaceFilter());
        ReusableStringBuilderWriter writer = work.resetOutputWriter();
        dagnyDynamicCompiled.transform(store, new XmlSerializer(writer, OUTPUT_PROPERTIES));
        return writer.toString();
    }

    @Benchmark
    public String dagnyDynamicQNamesOverlayPoolConcurrent(ThreadWorkState work) throws Exception {
        String xml = work.buildDynamicXml(work.nextDynamicSeq(), dynamicElementCount);
        NamePool overlay = dagnyDynamicBaseNamePool.createTransformOverlay();
        FlatNodeStore store = new XmlTreeLoader(overlay)
                .load(new StringReader(xml), dagnyDynamicCompiled.getWhitespaceFilter());
        ReusableStringBuilderWriter writer = work.resetOutputWriter();
        dagnyDynamicCompiled.transform(store, new XmlSerializer(writer, OUTPUT_PROPERTIES));
        return writer.toString();
    }

    @Benchmark
    public String saxonDynamicQNamesConcurrent(ThreadWorkState work) throws Exception {
        String xml = work.buildDynamicXml(work.nextDynamicSeq(), dynamicElementCount);
        Xslt30Transformer transformer = saxonDynamicExecutable.load30();
        ReusableStringBuilderWriter writer = work.resetOutputWriter();
        Serializer out = saxonProcessor.newSerializer(writer);
        transformer.transform(new StreamSource(new StringReader(xml)), out);
        return writer.toString();
    }

    @Benchmark
    public String jdkXalanDynamicQNamesConcurrent(ThreadWorkState work) throws Exception {
        String xml = work.buildDynamicXml(work.nextDynamicSeq(), dynamicElementCount);
        Transformer transformer = jdkDynamicTemplates.newTransformer();
        ReusableStringBuilderWriter writer = work.resetOutputWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(writer));
        return writer.toString();
    }

    // --- Package-private helpers for smoke verification ---

    CompiledStylesheet getDagnyCompiled() {
        return dagnyCompiled;
    }

    CompiledStylesheet getDagnyDynamicCompiled() {
        return dagnyDynamicCompiled;
    }

    NamePool getDagnyBaseNamePool() {
        return dagnyBaseNamePool;
    }

    NamePool getDagnyDynamicBaseNamePool() {
        return dagnyDynamicBaseNamePool;
    }

    static String buildCatalogXml(int workerId, int books) {
        StringBuilder sb = new StringBuilder(books * 88 + 48);
        sb.append("<catalog worker=\"w").append(workerId).append("\">");
        for (int i = 0; i < books; i++) {
            sb.append("<book id=\"w").append(workerId).append('-').append(i).append("\">")
              .append("<title>Worker ").append(workerId).append(" Book ").append(i).append("</title>")
              .append("<author>Author ").append(workerId).append('-').append(i).append("</author>")
              .append("</book>");
        }
        sb.append("</catalog>");
        return sb.toString();
    }
}
