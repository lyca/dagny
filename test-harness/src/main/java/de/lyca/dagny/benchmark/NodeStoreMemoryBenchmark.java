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
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStoreBuilder;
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

import java.util.concurrent.TimeUnit;

/**
 * JMH Benchmark comparing JVM-heap {@link FlatNodeStore} against off-heap
 * {@link MemorySegmentNodeStore} for construction throughput, allocation churn,
 * topology byte footprint, and primitive axis traversal.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 2, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(1)
public class NodeStoreMemoryBenchmark {

    @Param({"10000", "100000"})
    private int targetNodeCount = 100000;

    private FlatNodeStore store;
    private MemorySegmentNodeStore memorySegmentStore;

    public void setTargetNodeCount(int count) {
        this.targetNodeCount = count;
    }

    @Setup
    public void setup() {
        store = buildTree(targetNodeCount);
        memorySegmentStore = buildMemorySegmentTree(targetNodeCount);
    }

    public static FlatNodeStore buildTree(int approximateNodes) {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool, approximateNodes);
        populateTree(builder, approximateNodes);
        return builder.build();
    }

    public static MemorySegmentNodeStore buildMemorySegmentTree(int approximateNodes) {
        NamePool pool = new NamePool();
        MemorySegmentNodeStoreBuilder builder = new MemorySegmentNodeStoreBuilder(pool, approximateNodes);
        populateTree(builder, approximateNodes);
        return builder.build();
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
    public MemorySegmentNodeStore buildMemorySegmentStoreBenchmark() {
        return buildMemorySegmentTree(targetNodeCount);
    }

    @Benchmark
    public int flatDescendantCount() {
        return countDescendants(store);
    }

    @Benchmark
    public int memorySegmentDescendantCount() {
        return countDescendants(memorySegmentStore);
    }

    private static int countDescendants(NodeStore targetStore) {
        int[] count = {0};
        AxisNavigator.iterate(AxisKind.DESCENDANT, targetStore, targetStore.getDocumentElement(),
                NodeFilters.elements(), _ -> count[0]++);
        return count[0];
    }

    public FlatNodeStore store() {
        return store;
    }

    public MemorySegmentNodeStore memorySegmentStore() {
        return memorySegmentStore;
    }
}
