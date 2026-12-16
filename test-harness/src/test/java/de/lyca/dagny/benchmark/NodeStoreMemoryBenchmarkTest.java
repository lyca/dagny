// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NodeStoreMemoryBenchmarkTest {

    @Test
    void testMemoryReductionPer100kNodes() {
        int target = 100_000;
        FlatNodeStore store = NodeStoreMemoryBenchmark.buildTree(target);
        try (MemorySegmentNodeStore offHeapStore = NodeStoreMemoryBenchmark.buildMemorySegmentTree(target)) {
            int nodeCount = store.nodeCount();

            assertThat(nodeCount).isGreaterThanOrEqualTo(target);
            assertThat(offHeapStore.nodeCount()).isEqualTo(nodeCount);
            assertThat(offHeapStore.isOwnedArena()).isTrue();

            long topologyBytes = NodeStoreMemoryBenchmark.calculateTopologyMemoryBytes(store);
            double bytesPerNode = NodeStoreMemoryBenchmark.calculateBytesPerNode(store);
            double offHeapBytesPerNode = NodeStoreMemoryBenchmark.calculateOffHeapBytesPerNode(offHeapStore);

            // Compact store with parent (4B), prevSibling (4B), firstAttribute (4B),
            // nodeKind (1B), nameCode (4B), textOffset (4B), subtreeEnd (4B) = 25 Bytes/node
            assertThat(bytesPerNode).isBetween(25.0, 25.001);
            assertThat(offHeapBytesPerNode).isBetween(25.0, 25.001);
            assertThat(offHeapStore.offHeapByteSize()).isGreaterThan(topologyBytes);

            // Previous baseline was 41 Bytes/node (10 int[] arrays + 1 byte[] array)
            long baselineBytes = (10L * 4 + 1) * nodeCount;
            double savedBytes = baselineBytes - topologyBytes;
            double percentageSaved = (savedBytes / baselineBytes) * 100.0;

            // Verify ~39% memory reduction (16 Bytes saved per node)
            assertThat(percentageSaved).isGreaterThanOrEqualTo(38.0);
        }
    }
}
