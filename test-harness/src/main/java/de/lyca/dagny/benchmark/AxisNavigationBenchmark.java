// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.NodeSequence;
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
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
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
    private int dagnyRootElem;
    private int dagnyFirstSection;
    private Element domRootElem;
    private Element domFirstSection;

    @Setup
    public void setup() throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("<root>");
        for (int i = 0; i < 200; i++) {
            sb.append("<section id=\"").append(i).append("\" status=\"active\">");
            for (int j = 0; j < 5; j++) {
                sb.append("<item code=\"code-").append(j).append("\">Content ").append(i).append(":").append(j).append("</item>");
            }
            sb.append("</section>");
        }
        sb.append("</root>");
        String xml = sb.toString();

        XmlTreeLoader loader = new XmlTreeLoader();
        dagnyStore = loader.load(new StringReader(xml));
        dagnyRootElem = dagnyStore.getFirstChild(dagnyStore.getDocumentNode());
        dagnyFirstSection = dagnyStore.getFirstChild(dagnyRootElem);

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        domDocument = factory.newDocumentBuilder().parse(new org.xml.sax.InputSource(new StringReader(xml)));
        domRootElem = domDocument.getDocumentElement();
        domFirstSection = (Element) domRootElem.getFirstChild();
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

    @Benchmark
    public int dagnyChildCount() {
        AtomicInteger count = new AtomicInteger();
        AxisNavigator.iterate(
                AxisKind.CHILD,
                dagnyStore,
                dagnyRootElem,
                NodeFilters.anyNode(),
                id -> count.incrementAndGet()
        );
        return count.get();
    }

    @Benchmark
    public int domChildCount() {
        int count = 0;
        for (Node child = domRootElem.getFirstChild(); child != null; child = child.getNextSibling()) {
            count++;
        }
        return count;
    }

    @Benchmark
    public int dagnyFollowingSiblingCount() {
        AtomicInteger count = new AtomicInteger();
        AxisNavigator.iterate(
                AxisKind.FOLLOWING_SIBLING,
                dagnyStore,
                dagnyFirstSection,
                NodeFilters.anyNode(),
                id -> count.incrementAndGet()
        );
        return count.get();
    }

    @Benchmark
    public int domFollowingSiblingCount() {
        int count = 0;
        for (Node sib = domFirstSection.getNextSibling(); sib != null; sib = sib.getNextSibling()) {
            count++;
        }
        return count;
    }

    @Benchmark
    public int dagnyAttributeCount() {
        AtomicInteger count = new AtomicInteger();
        AxisNavigator.iterate(
                AxisKind.ATTRIBUTE,
                dagnyStore,
                dagnyFirstSection,
                NodeFilters.anyNode(),
                id -> count.incrementAndGet()
        );
        return count.get();
    }

    @Benchmark
    public int domAttributeCount() {
        NamedNodeMap attrs = domFirstSection.getAttributes();
        return attrs != null ? attrs.getLength() : 0;
    }

    @Benchmark
    public int dagnyTextExtraction() {
        int totalLen = 0;
        int end = dagnyStore.getSubtreeEnd(dagnyRootElem);
        for (int i = dagnyRootElem + 1; i <= end; i++) {
            if (dagnyStore.getNodeKind(i) == NodeKind.TEXT) {
                totalLen += dagnyStore.getRawValue(i).length();
            }
        }
        return totalLen;
    }

    @Benchmark
    public int domTextExtraction() {
        NodeList items = domDocument.getElementsByTagName("item");
        int totalLen = 0;
        for (int i = 0; i < items.getLength(); i++) {
            totalLen += items.item(i).getTextContent().length();
        }
        return totalLen;
    }
}
