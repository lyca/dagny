package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import org.openjdk.jmh.annotations.*;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class AxisNavigationBenchmark {

    private FlatNodeStore dagnyStore;
    private Document domDocument;

    @Setup
    public void setup() throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("<root>");
        for (int i = 0; i < 200; i++) {
            sb.append("<section id=\"").append(i).append("\">");
            for (int j = 0; j < 5; j++) {
                sb.append("<item>Content ").append(i).append(":").append(j).append("</item>");
            }
            sb.append("</section>");
        }
        sb.append("</root>");
        String xml = sb.toString();

        XmlTreeLoader loader = new XmlTreeLoader();
        dagnyStore = loader.load(new StringReader(xml));

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        domDocument = factory.newDocumentBuilder().parse(new org.xml.sax.InputSource(new StringReader(xml)));
    }

    @Benchmark
    public int dagnyDescendantCount() {
        NodeSequence seq = AxisNavigator.select(
                AxisKind.DESCENDANT,
                dagnyStore,
                dagnyStore.getDocumentNode(),
                NodeFilters.elements()
        );
        AtomicInteger count = new AtomicInteger();
        seq.forEachNodeId(id -> count.incrementAndGet());
        return count.get();
    }

    @Benchmark
    public int domDescendantCount() {
        NodeList elements = domDocument.getElementsByTagName("*");
        return elements.getLength();
    }
}
