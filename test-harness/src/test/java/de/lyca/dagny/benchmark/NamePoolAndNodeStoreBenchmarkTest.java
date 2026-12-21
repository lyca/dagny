// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

import static org.assertj.core.api.Assertions.assertThat;

class NamePoolAndNodeStoreBenchmarkTest {

    @Test
    void testBenchmarkExecution() throws Exception {
        NamePoolAndNodeStoreBenchmark benchmark = new NamePoolAndNodeStoreBenchmark();
        benchmark.setup();

        // 1. Verify NamePool lookups
        String local = benchmark.namePoolGetLocalName();
        assertThat(local).isEqualTo("element_500");

        String localByCode = benchmark.namePoolGetLocalNameByCode();
        assertThat(localByCode).isEqualTo("element_500");

        String uri = benchmark.namePoolGetUri();
        assertThat(uri).isEqualTo("http://example.org/ns0");

        String uriByCode = benchmark.namePoolGetUriByCode();
        assertThat(uriByCode).isEqualTo("http://example.org/ns0");

        String prefix = benchmark.namePoolGetPrefix();
        assertThat(prefix).isEqualTo("p0");

        String prefixByCode = benchmark.namePoolGetPrefixByCode();
        assertThat(prefixByCode).isEqualTo("p0");

        int fp = benchmark.namePoolGetFingerprint();
        assertThat(fp).isNotEqualTo(-1);

        int fpStr = benchmark.namePoolGetFingerprintByStrings();
        assertThat(fpStr).isEqualTo(fp);

        String legacy = benchmark.legacyBoxedConcurrentMapGet();
        assertThat(legacy).isEqualTo("element_500");

        // 2. Verify NodeStore lookups
        String nodeLocal = benchmark.nodeStoreGetLocalName();
        assertThat(nodeLocal).isEqualTo("item");

        int nodeFp = benchmark.nodeStoreGetFingerprint();
        assertThat(nodeFp).isNotEqualTo(-1);

        AtomicInteger nsCount = new AtomicInteger();
        benchmark.nodeStoreIterateNamespaces(id -> nsCount.incrementAndGet());
        assertThat(nsCount.get()).isGreaterThanOrEqualTo(2);

        Map<String, String> inScope = benchmark.nodeStoreGetInScopeNamespaces();
        assertThat(inScope).isNotEmpty();
        assertThat(inScope).containsKey("root");
        assertThat(inScope).containsKey("sec");
        assertThat(inScope).containsKey("item");
    }

    @Test
    void testZeroGarbageAllocationInHotPath() throws Exception {
        NamePoolAndNodeStoreBenchmark benchmark = new NamePoolAndNodeStoreBenchmark();
        benchmark.setup();

        NamePool namePool = benchmark.namePool();
        FlatNodeStore store = benchmark.nodeStore();
        int targetNameCode = benchmark.targetNameCode();
        int targetLocalNameCode = benchmark.targetLocalNameCode();
        int targetUriCode = benchmark.targetUriCode();
        int targetPrefixCode = benchmark.targetPrefixCode();
        int targetNodeId = benchmark.targetNodeId();

        // Ensure virtual namespaces are initialized for steady-state
        store.iterateNamespaces(targetNodeId, id -> {});

        // Reusable consumer for allocation-free iteration
        IntConsumer noopConsumer = id -> {};

        // Warm up JIT and ensure all classes are resolved
        for (int i = 0; i < 50_000; i++) {
            namePool.getLocalName(targetNameCode);
            namePool.getLocalNameByCode(targetLocalNameCode);
            namePool.getUri(targetNameCode);
            namePool.getUriByCode(targetUriCode);
            namePool.getPrefix(targetNameCode);
            namePool.getPrefixByCode(targetPrefixCode);
            namePool.getFingerprint(targetNameCode);
            store.getLocalName(targetNodeId);
            store.getFingerprint(targetNodeId);
            store.iterateNamespaces(targetNodeId, noopConsumer);
        }

        com.sun.management.ThreadMXBean mxBean =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

        if (mxBean.isThreadAllocatedMemorySupported()) {
            long threadId = Thread.currentThread().threadId();
            long before = mxBean.getThreadAllocatedBytes(threadId);

            int iterations = 20_000;
            for (int i = 0; i < iterations; i++) {
                namePool.getLocalName(targetNameCode);
                namePool.getLocalNameByCode(targetLocalNameCode);
                namePool.getUri(targetNameCode);
                namePool.getUriByCode(targetUriCode);
                namePool.getPrefix(targetNameCode);
                namePool.getPrefixByCode(targetPrefixCode);
                namePool.getFingerprint(targetNameCode);
                store.getLocalName(targetNodeId);
                store.getFingerprint(targetNodeId);
                store.iterateNamespaces(targetNodeId, noopConsumer);
            }

            long allocated = mxBean.getThreadAllocatedBytes(threadId) - before;
            assertThat(allocated)
                    .as("Hot path lookups in NamePool and FlatNodeStore must allocate exactly 0 bytes (zero boxing)")
                    .isEqualTo(0L);
        }
    }

    @Test
    void testArrayLookupThroughputVsBoxedMap() throws Exception {
        NamePoolAndNodeStoreBenchmark benchmark = new NamePoolAndNodeStoreBenchmark();
        benchmark.setup();

        NamePool namePool = benchmark.namePool();
        int keyCount = 256;
        int[] codes = new int[keyCount];
        ConcurrentHashMap<Integer, String> legacyMap = new ConcurrentHashMap<>(keyCount * 2);
        for (int i = 0; i < keyCount; i++) {
            String local = "bench_elem_" + i;
            int code = namePool.allocate("bp" + (i % 16), "http://example.org/bench/" + (i % 16), local);
            codes[i] = code;
            legacyMap.put(code, local);
        }

        // Warm up JIT including loop OSR with varying keys (prevents constant hoisting / DCE)
        long warmupSink = 0;
        for (int w = 0; w < 5; w++) {
            for (int i = 0; i < 100_000; i++) {
                int code = codes[i & (keyCount - 1)];
                warmupSink += namePool.getLocalName(code).length();
                warmupSink += legacyMap.get(code).length();
            }
        }
        assertThat(warmupSink).isGreaterThan(0L);

        int iterations = 500_000;
        long minDurArray = Long.MAX_VALUE;
        long minDurMap = Long.MAX_VALUE;
        long arraySink = 0;
        long mapSink = 0;

        for (int trial = 0; trial < 5; trial++) {
            long startArray = System.nanoTime();
            long s1 = 0;
            for (int i = 0; i < iterations; i++) {
                s1 += namePool.getLocalName(codes[i & (keyCount - 1)]).length();
            }
            long durArray = System.nanoTime() - startArray;
            arraySink += s1;
            if (durArray < minDurArray) minDurArray = durArray;

            long startMap = System.nanoTime();
            long s2 = 0;
            for (int i = 0; i < iterations; i++) {
                s2 += legacyMap.get(codes[i & (keyCount - 1)]).length();
            }
            long durMap = System.nanoTime() - startMap;
            mapSink += s2;
            if (durMap < minDurMap) minDurMap = durMap;
        }

        assertThat(arraySink).isEqualTo(mapSink);
        // Array lookup should remain competitive with or faster than boxed ConcurrentHashMap
        // (generous margin accounts for JaCoCo instrumentation on NamePool vs uninstrumented java.base)
        assertThat(minDurArray)
                .as("Array lookup (%d ns) should not be significantly slower than boxed map lookup (%d ns)", minDurArray, minDurMap)
                .isLessThanOrEqualTo((long) (minDurMap * 2.0));
    }
}
