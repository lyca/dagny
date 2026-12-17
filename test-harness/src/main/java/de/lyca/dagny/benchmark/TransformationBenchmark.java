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
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltExecutable;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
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
import java.io.Writer;
import java.util.concurrent.TimeUnit;

/**
 * Symmetric transformation benchmark comparing Dagný, JDK Xalan, and Saxon-HE across two separate axes:
 * <ul>
 *     <li>Axis A (In-Memory): pre-parsed document model to serialized output without XML parsing.</li>
 *     <li>Axis B (End-to-End): raw XML string parsing, transformation, and serialization.</li>
 * </ul>
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class TransformationBenchmark {

    private static final class ReusableStringBuilderWriter extends Writer {
        private final StringBuilder buffer;

        ReusableStringBuilderWriter(int initialCapacity) {
            this.buffer = new StringBuilder(initialCapacity);
        }

        void reset() {
            buffer.setLength(0);
        }

        StringBuilder buffer() {
            return buffer;
        }

        @Override
        public void write(int c) {
            buffer.append((char) c);
        }

        @Override
        public void write(char[] cbuf, int off, int len) {
            buffer.append(cbuf, off, len);
        }

        @Override
        public void write(String str) {
            buffer.append(str);
        }

        @Override
        public void write(String str, int off, int len) {
            buffer.append(str, off, off + len);
        }

        @Override
        public Writer append(CharSequence csq) {
            buffer.append(csq);
            return this;
        }

        @Override
        public Writer append(CharSequence csq, int start, int end) {
            buffer.append(csq, start, end);
            return this;
        }

        @Override
        public Writer append(char c) {
            buffer.append(c);
            return this;
        }

        @Override
        public void flush() {
            // no-op
        }

        @Override
        public void close() {
            // no-op: intentionally reusable across benchmark invocations
        }

        @Override
        public String toString() {
            return buffer.toString();
        }
    }

    @Param({"100", "1000"})
    private int bookCount = 100;

    private String xmlPayload;
    private NamePool dagnyBaseNamePool;
    private FlatNodeStore dagnyStore;
    private CompiledStylesheet dagnyCompiled;
    private Templates dagnyTemplates;
    private Templates jdkTemplates;
    private Processor saxonProcessor;
    private XsltExecutable saxonExecutable;
    private XdmNode saxonDocument;
    private ReusableStringBuilderWriter outputWriter;

    public void setBookCount(int bookCount) {
        this.bookCount = bookCount;
    }

    @Setup
    public void setup() throws Exception {
        StringBuilder sb = new StringBuilder(bookCount * 80 + 32);
        sb.append("<catalog>");
        for (int i = 0; i < bookCount; i++) {
            sb.append("<book id=\"").append(i).append("\">")
              .append("<title>Book ").append(i).append("</title>")
              .append("<author>Author ").append(i).append("</author>")
              .append("</book>");
        }
        sb.append("</catalog>");
        xmlPayload = sb.toString();

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <catalog-html>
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

        NamePool compilePool = NamePool.getDefault().createChildPool();
        XsltLoader xsltLoader = new XsltLoader(compilePool);
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler(compilePool);
        dagnyCompiled = compiler.compile(stylesheet, compilePool);
        dagnyBaseNamePool = dagnyCompiled.getExecutable().namePool();

        XmlTreeLoader loader = new XmlTreeLoader(dagnyBaseNamePool.createTransformOverlay());
        dagnyStore = loader.load(new StringReader(xmlPayload), dagnyCompiled.getWhitespaceFilter());

        DagnyTransformerFactory dagnyFactory = new DagnyTransformerFactory();
        dagnyTemplates = dagnyFactory.newTemplates(new StreamSource(new StringReader(xslt)));

        TransformerFactory jdkFactory = TransformerFactory.newDefaultInstance();
        jdkTemplates = jdkFactory.newTemplates(new StreamSource(new StringReader(xslt)));

        saxonProcessor = new Processor(false);
        saxonExecutable = saxonProcessor.newXsltCompiler().compile(new StreamSource(new StringReader(xslt)));
        saxonDocument = saxonProcessor.newDocumentBuilder().build(new StreamSource(new StringReader(xmlPayload)));
        outputWriter = new ReusableStringBuilderWriter(Math.max(4096, bookCount * 112 + 128));
    }

    // --- Axis A: In-Memory Transformation (pre-parsed document model, no XML parsing) ---

    @Benchmark
    public String dagnyInMemoryBytecodeTransform() {
        outputWriter.reset();
        XmlSerializer serializer = new XmlSerializer(outputWriter.buffer());
        dagnyCompiled.transform(dagnyStore, serializer);
        return outputWriter.toString();
    }

    @Benchmark
    public String saxonInMemoryTransform() throws Exception {
        Xslt30Transformer transformer = saxonExecutable.load30();
        outputWriter.reset();
        Serializer out = saxonProcessor.newSerializer(outputWriter);
        transformer.applyTemplates(saxonDocument, out);
        return outputWriter.toString();
    }

    // --- Axis B: End-to-End Transformation (XML parsing + transformation + serialization) ---

    @Benchmark
    public String dagnyDirectEndToEndTransform() throws Exception {
        NamePool overlay = dagnyBaseNamePool.createTransformOverlay();
        FlatNodeStore store = new XmlTreeLoader(overlay)
                .load(new StringReader(xmlPayload), dagnyCompiled.getWhitespaceFilter());
        outputWriter.reset();
        XmlSerializer serializer = new XmlSerializer(outputWriter.buffer());
        dagnyCompiled.transform(store, serializer);
        return outputWriter.toString();
    }

    @Benchmark
    public String dagnyJaxpEndToEndTransform() throws Exception {
        Transformer transformer = dagnyTemplates.newTransformer();
        outputWriter.reset();
        transformer.transform(new StreamSource(new StringReader(xmlPayload)), new StreamResult(outputWriter));
        return outputWriter.toString();
    }

    @Benchmark
    public String jdkTransformerTransform() throws Exception {
        Transformer transformer = jdkTemplates.newTransformer();
        outputWriter.reset();
        transformer.transform(new StreamSource(new StringReader(xmlPayload)), new StreamResult(outputWriter));
        return outputWriter.toString();
    }

    @Benchmark
    public String saxonTransformerTransform() throws Exception {
        Xslt30Transformer transformer = saxonExecutable.load30();
        outputWriter.reset();
        Serializer out = saxonProcessor.newSerializer(outputWriter);
        transformer.transform(new StreamSource(new StringReader(xmlPayload)), out);
        return outputWriter.toString();
    }

    // --- Package-private accessors for smoke & strict-bytecode verification ---

    String getXmlPayload() {
        return xmlPayload;
    }

    FlatNodeStore getDagnyStore() {
        return dagnyStore;
    }

    CompiledStylesheet getDagnyCompiled() {
        return dagnyCompiled;
    }

    Templates getDagnyTemplates() {
        return dagnyTemplates;
    }
}
