package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import org.openjdk.jmh.annotations.*;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class XmlIngestionBenchmark {

    private String xmlPayload;
    private XmlTreeLoader dagnyLoader;
    private DocumentBuilderFactory domFactory;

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

        dagnyLoader = new XmlTreeLoader();
        domFactory = DocumentBuilderFactory.newInstance();
        domFactory.setNamespaceAware(true);
    }

    @Benchmark
    public FlatNodeStore dagnyFlatNodeStore() throws Exception {
        return dagnyLoader.load(new StringReader(xmlPayload));
    }

    @Benchmark
    public org.w3c.dom.Document jdkStandardDom() throws Exception {
        DocumentBuilder builder = domFactory.newDocumentBuilder();
        return builder.parse(new org.xml.sax.InputSource(new StringReader(xmlPayload)));
    }
}
