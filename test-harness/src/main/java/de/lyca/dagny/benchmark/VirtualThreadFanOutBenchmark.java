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
import org.openjdk.jmh.annotations.Warmup;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Project Loom virtual-thread fan-out JMH benchmark measuring wall-clock batch completion time
 * ({@code ms/op}) for 256 concurrent transformations dispatched via
 * {@link Executors#newVirtualThreadPerTaskExecutor()}.
 *
 * <p>Verifies carrier-thread-pinning-free scaling of Dagný's {@link ScopedValue}-bound execution
 * context, {@code WoodstoxFactoryCache}, per-transform overlay {@link NamePool}, and
 * {@code XPathRegexCache} against Saxon-HE 12.5 and JDK Xalan.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class VirtualThreadFanOutBenchmark {

    private static final int DEFAULT_BATCH_SIZE = 256;
    private static final int DEFAULT_ITEMS_PER_ORDER = 25;
    static final OutputProperties OUTPUT_PROPERTIES = OutputProperties.DEFAULT.withOmitXmlDeclaration(true);

    private static final String ORDER_XSLT = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:output method="xml" omit-xml-declaration="yes"/>
                <xsl:template match="/">
                    <invoice task="{order/@task}"><xsl:apply-templates select="order/line"/></invoice>
                </xsl:template>
                <xsl:template match="line">
                    <row sku="{@sku}" qty="{@qty}"><label><xsl:value-of select="note"/></label></row>
                </xsl:template>
            </xsl:stylesheet>
            """;

    private static final String REGEX_XSLT = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:output method="xml" omit-xml-declaration="yes"/>
                <xsl:template match="/">
                    <audit task="{order/@task}">
                        <xsl:apply-templates select="order/line[matches(@sku, '^SKU-[0-9]{4}-(EU|US)$')]"/>
                    </audit>
                </xsl:template>
                <xsl:template match="line">
                    <entry sku="{@sku}"><xsl:value-of select="replace(note, '[0-9]+', '#')"/></entry>
                </xsl:template>
            </xsl:stylesheet>
            """;

    private int batchSize = DEFAULT_BATCH_SIZE;
    private int itemsPerOrder = DEFAULT_ITEMS_PER_ORDER;

    private String[] taskPayloads;
    private CompiledStylesheet dagnyCompiled;
    private NamePool dagnyBaseNamePool;
    private Templates dagnyTemplates;

    private CompiledStylesheet dagnyRegexCompiled;
    private NamePool dagnyRegexBaseNamePool;

    private Templates jdkTemplates;
    private Processor saxonProcessor;
    private XsltExecutable saxonExecutable;
    private XsltExecutable saxonRegexExecutable;

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public void setItemsPerOrder(int itemsPerOrder) {
        this.itemsPerOrder = itemsPerOrder;
    }

    @Setup(Level.Trial)
    public void setup() throws Exception {
        taskPayloads = new String[batchSize];
        for (int t = 0; t < batchSize; t++) {
            taskPayloads[t] = buildOrderXml(t, itemsPerOrder);
        }

        dagnyCompiled = compileStylesheet(ORDER_XSLT);
        dagnyBaseNamePool = dagnyCompiled.getExecutable().namePool();
        dagnyBaseNamePool.freeze();

        dagnyRegexCompiled = compileStylesheet(REGEX_XSLT);
        dagnyRegexBaseNamePool = dagnyRegexCompiled.getExecutable().namePool();
        dagnyRegexBaseNamePool.freeze();

        dagnyTemplates = new DagnyTransformerFactory().newTemplates(new StreamSource(new StringReader(ORDER_XSLT)));
        jdkTemplates = TransformerFactory.newDefaultInstance().newTemplates(new StreamSource(new StringReader(ORDER_XSLT)));

        saxonProcessor = new Processor(false);
        saxonExecutable = saxonProcessor.newXsltCompiler().compile(new StreamSource(new StringReader(ORDER_XSLT)));
        saxonRegexExecutable = saxonProcessor.newXsltCompiler().compile(new StreamSource(new StringReader(REGEX_XSLT)));
    }

    private static CompiledStylesheet compileStylesheet(String xslt) throws Exception {
        NamePool pool = NamePool.getDefault().createChildPool();
        Stylesheet stylesheet = new XsltLoader(pool).load(new StringReader(xslt));
        return new BytecodeCompiler(pool).compile(stylesheet, pool);
    }

    // --- Shared Order Stylesheet Fan-Out Benchmarks (Dagný Direct & JAXP vs Saxon-HE vs JDK Xalan) ---

    @Benchmark
    public long dagnyVirtualThreads() throws Exception {
        return runBatchLengths(xml -> transformDagnyDirect(dagnyCompiled, dagnyBaseNamePool, xml));
    }

    @Benchmark
    public long dagnyJaxpVirtualThreads() throws Exception {
        return runBatchLengths(xml -> transformJaxp(dagnyTemplates, xml));
    }

    @Benchmark
    public long saxonVirtualThreads() throws Exception {
        return runBatchLengths(xml -> transformSaxon(saxonExecutable, xml));
    }

    @Benchmark
    public long jdkXalanVirtualThreads() throws Exception {
        return runBatchLengths(xml -> transformJaxp(jdkTemplates, xml));
    }

    // --- XSLT 3.0 Regex Fan-Out Benchmarks (ScopedValue + WoodstoxFactoryCache + XPathRegexCache) ---

    @Benchmark
    public long dagnyVirtualThreadsRegex() throws Exception {
        return runBatchLengths(xml -> transformDagnyDirect(dagnyRegexCompiled, dagnyRegexBaseNamePool, xml));
    }

    @Benchmark
    public long saxonVirtualThreadsRegex() throws Exception {
        return runBatchLengths(xml -> transformSaxon(saxonRegexExecutable, xml));
    }

    // --- Per-task transformation kernels ---

    String transformDagnyDirect(CompiledStylesheet compiled, NamePool basePool, String xml) throws Exception {
        NamePool overlay = basePool.createTransformOverlay();
        FlatNodeStore store = new XmlTreeLoader(overlay).load(new StringReader(xml), compiled.getWhitespaceFilter());
        ReusableStringBuilderWriter writer = new ReusableStringBuilderWriter(2048);
        compiled.transform(store, new XmlSerializer(writer, OUTPUT_PROPERTIES));
        return writer.toString();
    }

    String transformJaxp(Templates templates, String xml) throws Exception {
        Transformer transformer = templates.newTransformer();
        ReusableStringBuilderWriter writer = new ReusableStringBuilderWriter(2048);
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(writer));
        return writer.toString();
    }

    String transformSaxon(XsltExecutable executable, String xml) throws Exception {
        Xslt30Transformer transformer = executable.load30();
        ReusableStringBuilderWriter writer = new ReusableStringBuilderWriter(2048);
        Serializer out = saxonProcessor.newSerializer(writer);
        transformer.transform(new StreamSource(new StringReader(xml)), out);
        return writer.toString();
    }

    @FunctionalInterface
    interface TransformTask {
        String execute(String xml) throws Exception;
    }

    private long runBatchLengths(TransformTask task) throws Exception {
        List<Future<Integer>> futures = new ArrayList<>(taskPayloads.length);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String xml : taskPayloads) {
                futures.add(executor.submit(() -> task.execute(xml).length()));
            }
            long totalChars = 0L;
            for (Future<Integer> future : futures) {
                totalChars += future.get();
            }
            return totalChars;
        }
    }

    List<String> runBatchOutputs(TransformTask task) throws Exception {
        List<Callable<String>> tasks = new ArrayList<>(taskPayloads.length);
        for (String xml : taskPayloads) {
            tasks.add(() -> {
                if (!Thread.currentThread().isVirtual()) {
                    throw new IllegalStateException("Expected virtual thread execution");
                }
                return task.execute(xml);
            });
        }
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> futures = executor.invokeAll(tasks);
            List<String> results = new ArrayList<>(futures.size());
            for (Future<String> future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }

    CompiledStylesheet getDagnyCompiled() { return dagnyCompiled; }
    CompiledStylesheet getDagnyRegexCompiled() { return dagnyRegexCompiled; }
    NamePool getDagnyBaseNamePool() { return dagnyBaseNamePool; }
    NamePool getDagnyRegexBaseNamePool() { return dagnyRegexBaseNamePool; }
    Templates getDagnyTemplates() { return dagnyTemplates; }
    Templates getJdkTemplates() { return jdkTemplates; }
    XsltExecutable getSaxonExecutable() { return saxonExecutable; }
    XsltExecutable getSaxonRegexExecutable() { return saxonRegexExecutable; }
    String getTaskPayload(int index) { return taskPayloads[index]; }

    private static String buildOrderXml(int taskId, int itemCount) {
        String[] regions = {"EU", "US", "AP"};
        StringBuilder sb = new StringBuilder(itemCount * 72 + 48);
        sb.append("<order task=\"vt-").append(taskId).append("\">");
        for (int i = 0; i < itemCount; i++) {
            int code = 1000 + ((taskId * 31 + i) % 9000);
            sb.append("<line sku=\"SKU-").append(code).append('-').append(regions[(taskId + i) % regions.length])
              .append("\" qty=\"").append(1 + (i % 9)).append("\">")
              .append("<note>Batch ").append(taskId).append(" item ").append(i).append(" ref ").append(code)
              .append("</note></line>");
        }
        sb.append("</order>");
        return sb.toString();
    }
}
