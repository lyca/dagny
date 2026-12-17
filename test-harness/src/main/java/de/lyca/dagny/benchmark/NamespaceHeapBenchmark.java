// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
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

import java.io.StringReader;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/**
 * JMH Benchmark measuring XML loading throughput and namespace iteration performance
 * under high namespace declaration density using Struct-of-Arrays (SoA) layout.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class NamespaceHeapBenchmark {

    private static final class IntAccumulator implements IntConsumer {
        private int sum;

        void reset() {
            sum = 0;
        }

        int get() {
            return sum;
        }

        @Override
        public void accept(int value) {
            sum += value;
        }
    }

    @Param({"100", "500"})
    private int elementCount = 500;

    private final IntAccumulator namespaceAccumulator = new IntAccumulator();
    private String xmlPayload;
    private XmlTreeLoader loader;
    private FlatNodeStore store;
    private int middleElementId;

    public void setElementCount(int elementCount) {
        this.elementCount = elementCount;
    }

    public FlatNodeStore store() {
        return store;
    }

    public int middleElementId() {
        return middleElementId;
    }

    @Setup
    public void setup() throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<root xmlns:r=\"http://example.org/root\">\n");
        for (int i = 0; i < elementCount; i++) {
            sb.append("  <elem_").append(i)
              .append(" xmlns:ns").append(i % 20).append("=\"http://example.org/ns/").append(i % 20).append("\"")
              .append(" xmlns:local=\"http://example.org/local/").append(i).append("\"")
              .append(" id=\"").append(i).append("\">")
              .append("<child>Child text ").append(i).append("</child>")
              .append("</elem_").append(i).append(">\n");
        }
        sb.append("</root>");
        xmlPayload = sb.toString();

        NamePool namePool = new NamePool();
        loader = new XmlTreeLoader(namePool);
        store = loader.load(new StringReader(xmlPayload));

        middleElementId = -1;
        String targetLocal = "elem_" + (elementCount / 2);
        for (int i = 0; i < store.nodeCount(); i++) {
            if (targetLocal.equals(store.getLocalName(i))) {
                middleElementId = i;
                break;
            }
        }
        if (middleElementId == -1) {
            middleElementId = store.getDocumentNode();
        }
    }

    @Benchmark
    public FlatNodeStore loadDocumentWithNamespaces() throws Exception {
        return loader.load(new StringReader(xmlPayload));
    }

    @Benchmark
    public int iterateNamespacesForMiddleElement() {
        namespaceAccumulator.reset();
        store.iterateNamespaces(middleElementId, namespaceAccumulator);
        return namespaceAccumulator.get();
    }
}
