// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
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

import java.util.concurrent.TimeUnit;

/**
 * JMH Benchmark and heap overhead measurement for {@link FlatNodeStore}.
 * Measures precise memory footprint and topology array overhead per node.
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

    public void setTargetNodeCount(int count) {
        this.targetNodeCount = count;
    }

    @Setup
    public void setup() {
        store = buildTree(targetNodeCount);
    }

    public static FlatNodeStore buildTree(int approximateNodes) {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool, approximateNodes);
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
        return builder.build();
    }

    public static long calculateTopologyMemoryBytes(FlatNodeStore store) {
        int count = store.nodeCount();
        // 6 int[] arrays of length count: parent, prevSibling, firstAttribute, nameCode, subtreeEnd
        // 1 int[] array of length count + 1: textOffset
        // 1 byte[] array of length count: nodeKind
        long intArrays = (5L * count + (count + 1L)) * 4L;
        long byteArrays = count * 1L;
        return intArrays + byteArrays;
    }

    public static double calculateBytesPerNode(FlatNodeStore store) {
        return (double) calculateTopologyMemoryBytes(store) / store.nodeCount();
    }

    @Benchmark
    public FlatNodeStore buildStoreBenchmark() {
        return buildTree(targetNodeCount);
    }

    public FlatNodeStore store() {
        return store;
    }
}
