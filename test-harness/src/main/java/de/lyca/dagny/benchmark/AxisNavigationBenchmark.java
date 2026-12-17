// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import net.sf.saxon.s9api.Axis;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XdmNodeKind;
import net.sf.saxon.s9api.XdmSequenceIterator;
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
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/**
 * Axis navigation microbenchmarks comparing three layers without allocation/atomic noise:
 * <ul>
 *     <li>Dagný direct {@link FlatNodeStore} primitive loops ({@code *DirectCount}).</li>
 *     <li>Dagný {@link AxisNavigator#iterate} / {@link AxisNavigator#select} with a reusable
 *         non-atomic {@link IntCounter} ({@code dagny*Count}).</li>
 *     <li>JDK DOM ({@code dom*}) and Saxon-HE 12.5 TinyTree ({@code saxon*}) axis traversals.</li>
 * </ul>
 * Note that {@link #domAttributeCount()} reads {@link NamedNodeMap#getLength()} in O(1) without
 * visiting attribute nodes, whereas {@link #domAttributeIterateCount()} performs a full attribute
 * iteration matching {@link #dagnyAttributeCount()}, {@link #dagnyAttributeDirectCount()}, and
 * {@link #saxonAttributeCount()}.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class AxisNavigationBenchmark {

    private static final class IntCounter implements IntConsumer {
        private int count;

        void reset() {
            count = 0;
        }

        int get() {
            return count;
        }

        @Override
        public void accept(int value) {
            count++;
        }
    }

    private final IntCounter counter = new IntCounter();
    private FlatNodeStore dagnyStore;
    private Document domDocument;
    private int dagnyDocNode;
    private int dagnyRootElem;
    private int dagnyFirstSection;
    private Element domRootElem;
    private Element domFirstSection;
    private XdmNode saxonDocument;
    private XdmNode saxonRootElem;
    private XdmNode saxonFirstSection;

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
        dagnyDocNode = dagnyStore.getDocumentNode();
        dagnyRootElem = dagnyStore.getFirstChild(dagnyDocNode);
        dagnyFirstSection = dagnyStore.getFirstChild(dagnyRootElem);

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        domDocument = factory.newDocumentBuilder().parse(new org.xml.sax.InputSource(new StringReader(xml)));
        domRootElem = domDocument.getDocumentElement();
        domFirstSection = (Element) domRootElem.getFirstChild();

        Processor saxonProcessor = new Processor(false);
        saxonDocument = saxonProcessor.newDocumentBuilder().build(new StreamSource(new StringReader(xml)));
        saxonRootElem = saxonDocument.axisIterator(Axis.CHILD).next();
        saxonFirstSection = saxonRootElem.axisIterator(Axis.CHILD).next();
    }

    // --- Descendant axis (elements) ---

    @Benchmark
    public int dagnyDescendantDirectCount() {
        int count = 0;
        int end = dagnyStore.getSubtreeEnd(dagnyDocNode);
        for (int id = dagnyDocNode + 1; id <= end; id++) {
            if (dagnyStore.getNodeKind(id) == NodeKind.ELEMENT) {
                count++;
            }
        }
        return count;
    }

    @Benchmark
    public int dagnyDescendantIterateCount() {
        counter.reset();
        AxisNavigator.iterate(
                AxisKind.DESCENDANT,
                dagnyStore,
                dagnyDocNode,
                NodeFilters.elements(),
                counter
        );
        return counter.get();
    }

    @Benchmark
    public int dagnyDescendantCount() {
        NodeSequence seq = AxisNavigator.select(
                AxisKind.DESCENDANT,
                dagnyStore,
                dagnyDocNode,
                NodeFilters.elements()
        );
        counter.reset();
        seq.forEachNodeId(counter);
        return counter.get();
    }

    @Benchmark
    public int domDescendantCount() {
        NodeList elements = domDocument.getElementsByTagName("*");
        return elements.getLength();
    }

    @Benchmark
    public int saxonDescendantCount() {
        int count = 0;
        XdmSequenceIterator<XdmNode> iter = saxonDocument.axisIterator(Axis.DESCENDANT);
        while (iter.hasNext()) {
            if (iter.next().getNodeKind() == XdmNodeKind.ELEMENT) {
                count++;
            }
        }
        return count;
    }

    // --- Child axis ---

    @Benchmark
    public int dagnyChildDirectCount() {
        int count = 0;
        for (int curr = dagnyStore.getFirstChild(dagnyRootElem);
             curr != NodeStore.NULL_NODE;
             curr = dagnyStore.getNextSibling(curr)) {
            count++;
        }
        return count;
    }

    @Benchmark
    public int dagnyChildCount() {
        counter.reset();
        AxisNavigator.iterate(
                AxisKind.CHILD,
                dagnyStore,
                dagnyRootElem,
                NodeFilters.anyNode(),
                counter
        );
        return counter.get();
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
    public int saxonChildCount() {
        int count = 0;
        XdmSequenceIterator<XdmNode> iter = saxonRootElem.axisIterator(Axis.CHILD);
        while (iter.hasNext()) {
            iter.next();
            count++;
        }
        return count;
    }

    // --- Following-sibling axis ---

    @Benchmark
    public int dagnyFollowingSiblingDirectCount() {
        int count = 0;
        for (int curr = dagnyStore.getNextSibling(dagnyFirstSection);
             curr != NodeStore.NULL_NODE;
             curr = dagnyStore.getNextSibling(curr)) {
            count++;
        }
        return count;
    }

    @Benchmark
    public int dagnyFollowingSiblingCount() {
        counter.reset();
        AxisNavigator.iterate(
                AxisKind.FOLLOWING_SIBLING,
                dagnyStore,
                dagnyFirstSection,
                NodeFilters.anyNode(),
                counter
        );
        return counter.get();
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
    public int saxonFollowingSiblingCount() {
        int count = 0;
        XdmSequenceIterator<XdmNode> iter = saxonFirstSection.axisIterator(Axis.FOLLOWING_SIBLING);
        while (iter.hasNext()) {
            iter.next();
            count++;
        }
        return count;
    }

    // --- Attribute axis ---

    @Benchmark
    public int dagnyAttributeDirectCount() {
        int count = 0;
        for (int curr = dagnyStore.getFirstAttribute(dagnyFirstSection);
             curr != NodeStore.NULL_NODE;
             curr = dagnyStore.getNextAttribute(curr)) {
            count++;
        }
        return count;
    }

    @Benchmark
    public int dagnyAttributeCount() {
        counter.reset();
        AxisNavigator.iterate(
                AxisKind.ATTRIBUTE,
                dagnyStore,
                dagnyFirstSection,
                NodeFilters.anyNode(),
                counter
        );
        return counter.get();
    }

    @Benchmark
    public int domAttributeCount() {
        NamedNodeMap attrs = domFirstSection.getAttributes();
        return attrs != null ? attrs.getLength() : 0;
    }

    @Benchmark
    public int domAttributeIterateCount() {
        NamedNodeMap attrs = domFirstSection.getAttributes();
        if (attrs == null) {
            return 0;
        }
        int count = 0;
        int len = attrs.getLength();
        for (int i = 0; i < len; i++) {
            if (attrs.item(i) != null) {
                count++;
            }
        }
        return count;
    }

    @Benchmark
    public int saxonAttributeCount() {
        int count = 0;
        XdmSequenceIterator<XdmNode> iter = saxonFirstSection.axisIterator(Axis.ATTRIBUTE);
        while (iter.hasNext()) {
            iter.next();
            count++;
        }
        return count;
    }

    // --- Text extraction ---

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
        int totalLen = 0;
        Node node = domRootElem.getFirstChild();
        while (node != null) {
            if (node.getNodeType() == Node.TEXT_NODE) {
                totalLen += node.getNodeValue().length();
            }
            Node next = node.getFirstChild();
            if (next != null) {
                node = next;
            } else {
                while (node != null && node != domRootElem) {
                    next = node.getNextSibling();
                    if (next != null) {
                        node = next;
                        break;
                    }
                    node = node.getParentNode();
                }
                if (node == domRootElem) {
                    break;
                }
            }
        }
        return totalLen;
    }

    @Benchmark
    public int saxonTextExtraction() {
        int totalLen = 0;
        XdmSequenceIterator<XdmNode> iter = saxonRootElem.axisIterator(Axis.DESCENDANT);
        while (iter.hasNext()) {
            XdmNode node = iter.next();
            if (node.getNodeKind() == XdmNodeKind.TEXT) {
                totalLen += node.getStringValue().length();
            }
        }
        return totalLen;
    }
}
