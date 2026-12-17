// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStoreBuilder;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/**
 * JMH Benchmark comparing JVM-heap {@link FlatNodeStore} against off-heap
 * {@link MemorySegmentNodeStore} for construction throughput, allocation churn,
 * topology byte footprint, primitive axis traversal, text extraction, and attribute lookup.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class NodeStoreMemoryBenchmark {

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

    @Param({"10000", "100000", "500000"})
    private int targetNodeCount = 100000;

    private final IntCounter descendantCounter = new IntCounter();
    private FlatNodeStore store;
    private MemorySegmentNodeStore memorySegmentStore;

    public void setTargetNodeCount(int count) {
        this.targetNodeCount = count;
    }

    @Setup(Level.Trial)
    public void setup() {
        closeMemorySegmentStore();
        store = buildTree(targetNodeCount);
        memorySegmentStore = buildMemorySegmentTree(targetNodeCount);
    }

    @TearDown(Level.Trial)
    public void tearDown() {
        closeMemorySegmentStore();
    }

    private void closeMemorySegmentStore() {
        if (memorySegmentStore != null) {
            memorySegmentStore.close();
            memorySegmentStore = null;
        }
    }

    public static FlatNodeStore buildTree(int approximateNodes) {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool, approximateNodes);
        populateTree(builder, approximateNodes);
        return builder.build();
    }

    public static MemorySegmentNodeStore buildMemorySegmentTree(int approximateNodes) {
        NamePool pool = new NamePool();
        try (MemorySegmentNodeStoreBuilder builder = new MemorySegmentNodeStoreBuilder(pool, approximateNodes)) {
            populateTree(builder, approximateNodes);
            return builder.buildShared();
        }
    }

    private static void populateTree(NodeStoreBuilder builder, int approximateNodes) {
        builder.startDocument();
        builder.startElement("catalog");

        int currentNodes = 2;
        int sectionIdx = 0;
        while (currentNodes < approximateNodes) {
            builder.startElement("section");
            builder.addAttribute("id", String.valueOf(sectionIdx));
            builder.addAttribute("status", "active");
            currentNodes += 3;

            for (int j = 0; j < 5 && currentNodes < approximateNodes; j++) {
                builder.startElement("item");
                builder.addAttribute("key", "k" + j);
                builder.addText("Item description " + j);
                builder.endElement();
                currentNodes += 3;
            }
            builder.endElement(); // section
            sectionIdx++;
        }
        builder.endElement(); // catalog
        builder.endDocument();
    }

    public static long calculateTopologyMemoryBytes(FlatNodeStore store) {
        int count = store.nodeCount();
        long intArrays = (5L * count + (count + 1L)) * 4L;
        long byteArrays = count * 1L;
        return intArrays + byteArrays;
    }

    public static double calculateBytesPerNode(FlatNodeStore store) {
        return (double) calculateTopologyMemoryBytes(store) / store.nodeCount();
    }

    public static long calculateOffHeapTopologyBytes(MemorySegmentNodeStore store) {
        return store.topologyByteSize();
    }

    public static double calculateOffHeapBytesPerNode(MemorySegmentNodeStore store) {
        return (double) store.topologyByteSize() / store.nodeCount();
    }

    @Benchmark
    public FlatNodeStore buildStoreBenchmark() {
        return buildTree(targetNodeCount);
    }

    @Benchmark
    public int buildMemorySegmentStoreBenchmark(Blackhole bh) {
        try (MemorySegmentNodeStore built = buildMemorySegmentTree(targetNodeCount)) {
            if (bh != null) {
                bh.consume(built);
            }
            return built.nodeCount();
        }
    }

    @Benchmark
    public int flatDescendantCount() {
        return countDescendants(store);
    }

    @Benchmark
    public int memorySegmentDescendantCount() {
        return countDescendants(memorySegmentStore);
    }

    @Benchmark
    public long flatTextExtraction() {
        return extractText(store);
    }

    @Benchmark
    public long memorySegmentTextExtraction() {
        return extractText(memorySegmentStore);
    }

    @Benchmark
    public long flatAttributeLookup() {
        return lookupAttributes(store);
    }

    @Benchmark
    public long memorySegmentAttributeLookup() {
        return lookupAttributes(memorySegmentStore);
    }

    private int countDescendants(NodeStore targetStore) {
        descendantCounter.reset();
        AxisNavigator.iterate(AxisKind.DESCENDANT, targetStore, targetStore.getDocumentElement(),
                NodeFilters.elements(), descendantCounter);
        return descendantCounter.get();
    }

    private static long extractText(NodeStore targetStore) {
        long acc = 0L;
        int rootElem = targetStore.getDocumentElement();
        int end = targetStore.getSubtreeEnd(rootElem);
        for (int id = rootElem + 1; id <= end; id++) {
            if (targetStore.getNodeKind(id) == NodeKind.TEXT) {
                CharSequence raw = targetStore.getRawValue(id);
                int len = raw.length();
                acc += len;
                if (len > 0) {
                    acc += raw.charAt(0) + raw.charAt(len - 1);
                }
            }
        }
        return acc;
    }

    private static long lookupAttributes(NodeStore targetStore) {
        NamePool pool = targetStore.getNamePool();
        int keyLocal = pool.findLocalNameCode("key");
        int statusLocal = pool.findLocalNameCode("status");
        long acc = 0L;
        int rootElem = targetStore.getDocumentElement();
        int end = targetStore.getSubtreeEnd(rootElem);
        for (int id = rootElem + 1; id <= end; id++) {
            if (targetStore.getNodeKind(id) == NodeKind.ELEMENT) {
                for (int attr = targetStore.getFirstAttribute(id);
                     attr != NodeStore.NULL_NODE;
                     attr = targetStore.getNextAttribute(attr)) {
                    int localCode = targetStore.getLocalNameCode(attr);
                    if (localCode == keyLocal || localCode == statusLocal) {
                        CharSequence val = targetStore.getRawValue(attr);
                        int len = val.length();
                        acc += len;
                        if (len > 0) {
                            acc += val.charAt(0) + val.charAt(len - 1);
                        }
                    }
                }
            }
        }
        return acc;
    }

    public FlatNodeStore store() {
        return store;
    }

    public MemorySegmentNodeStore memorySegmentStore() {
        return memorySegmentStore;
    }
}
