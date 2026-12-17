// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.XdmNode;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.util.concurrent.TimeUnit;

/**
 * XML ingestion benchmark comparing Dagný {@link FlatNodeStore} (using a per-document
 * {@link NamePool#createTransformOverlay()} over {@link NamePool#getDefault()}), JDK DOM
 * (with a reusable, reset {@link DocumentBuilder}), and Saxon-HE {@code TinyTree}.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class XmlIngestionBenchmark {

    private String xmlPayload;
    private DocumentBuilder domBuilder;
    private net.sf.saxon.s9api.DocumentBuilder saxonDocBuilder;

    @Setup
    public void setup() throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("<catalog>");
        for (int i = 0; i < 500; i++) {
            sb.append("<book id=\"").append(i).append("\">")
              .append("<title>Book Number ").append(i).append("</title>")
              .append("<author>Author ").append(i % 10).append("</author>")
              .append("<price>").append(10 + (i % 50)).append("</price>")
              .append("</book>");
        }
        sb.append("</catalog>");
        xmlPayload = sb.toString();

        DocumentBuilderFactory domFactory = DocumentBuilderFactory.newInstance();
        domFactory.setNamespaceAware(true);
        domBuilder = domFactory.newDocumentBuilder();

        Processor saxonProcessor = new Processor(false);
        saxonDocBuilder = saxonProcessor.newDocumentBuilder();
    }

    @Benchmark
    public FlatNodeStore dagnyFlatNodeStore() throws Exception {
        NamePool overlay = NamePool.getDefault().createTransformOverlay();
        return new XmlTreeLoader(overlay).load(new StringReader(xmlPayload));
    }

    @Benchmark
    public org.w3c.dom.Document jdkStandardDom() throws Exception {
        domBuilder.reset();
        return domBuilder.parse(new org.xml.sax.InputSource(new StringReader(xmlPayload)));
    }

    @Benchmark
    public XdmNode saxonTinyTree() throws Exception {
        return saxonDocBuilder.build(new StreamSource(new StringReader(xmlPayload)));
    }
}
