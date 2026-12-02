// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.management.ManagementFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Performance measurement and regression validation for AP 6.3:
 * Compares the modern single-pass Woodstox-to-FlatNodeStore compiler loader (M6)
 * against the legacy 4-pass DOM-based parsing and serialization pipeline.
 */
class CompilerLoadingPerformanceTest {

    @Test
    void testBenchmarkExecutionSmoke() throws Exception {
        CompilerLoadingBenchmark benchmark = new CompilerLoadingBenchmark();
        benchmark.setTemplateCount(20);
        benchmark.setup();

        FlatNodeStore singlePassStore = benchmark.modernSinglePassIngestion();
        assertThat(singlePassStore).isNotNull();
        assertThat(singlePassStore.nodeCount()).isGreaterThan(100);

        FlatNodeStore legacyStore = benchmark.legacyFourPassDomIngestion();
        assertThat(legacyStore).isNotNull();
        assertThat(legacyStore.nodeCount()).isGreaterThan(100);

        Stylesheet sheet = benchmark.modernXsltLoader();
        assertThat(sheet).isNotNull();
        assertThat(sheet.templates()).hasSize(20);
    }

    @ParameterizedTest
    @ValueSource(ints = {20, 50, 100})
    void testIngestionHeapAllocationReduction(int templateCount) throws Exception {
        CompilerLoadingBenchmark benchmark = new CompilerLoadingBenchmark();
        benchmark.setTemplateCount(templateCount);
        benchmark.setup();

        com.sun.management.ThreadMXBean mxBean =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

        if (!mxBean.isThreadAllocatedMemorySupported()) {
            return;
        }

        long threadId = Thread.currentThread().threadId();

        // Warm up JIT
        for (int i = 0; i < 50; i++) {
            benchmark.modernSinglePassIngestion();
            benchmark.legacyFourPassDomIngestion();
        }

        int iterations = 20;

        // Measure Legacy DOM 4-pass pipeline allocations
        System.gc();
        long beforeLegacy = mxBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < iterations; i++) {
            benchmark.legacyFourPassDomIngestion();
        }
        long allocatedLegacy = mxBean.getThreadAllocatedBytes(threadId) - beforeLegacy;

        // Measure Modern Dagny Single-Pass NodeStore allocations
        System.gc();
        long beforeModern = mxBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < iterations; i++) {
            benchmark.modernSinglePassIngestion();
        }
        long allocatedModern = mxBean.getThreadAllocatedBytes(threadId) - beforeModern;

        double reductionPercent = 100.0 * (allocatedLegacy - allocatedModern) / (double) allocatedLegacy;

        System.out.printf("[AP 6.3] Ingestion (%d templates): Legacy 4-pass = %d KB, Modern Single-pass = %d KB (Reduction: %.1f%%)%n",
                templateCount, allocatedLegacy / 1024, allocatedModern / 1024, reductionPercent);

        // Expect at least 50% reduction in heap allocations by eliminating DOM objects, LSSerializer, and dummyStore
        assertThat(allocatedModern)
                .as("Modern single-pass NodeStore loader must allocate substantially less memory than 4-pass DOM pipeline")
                .isLessThan(allocatedLegacy);
        assertThat(reductionPercent)
                .as("Heap memory reduction should be at least 50%")
                .isGreaterThanOrEqualTo(50.0);
    }

    @Test
    void testIngestionThroughputSpeedup() throws Exception {
        CompilerLoadingBenchmark benchmark = new CompilerLoadingBenchmark();
        benchmark.setTemplateCount(80);
        benchmark.setup();

        // Warm up JIT
        for (int i = 0; i < 100; i++) {
            benchmark.modernSinglePassIngestion();
            benchmark.legacyFourPassDomIngestion();
        }

        int iterations = 100;

        long startModern = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            benchmark.modernSinglePassIngestion();
        }
        long durModern = System.nanoTime() - startModern;

        long startLegacy = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            benchmark.legacyFourPassDomIngestion();
        }
        long durLegacy = System.nanoTime() - startLegacy;

        double speedup = (double) durLegacy / (double) durModern;
        System.out.printf("[AP 6.3] Ingestion Speedup: Modern = %.2f ms, Legacy = %.2f ms (Speedup: %.2fx)%n",
                durModern / 1_000_000.0, durLegacy / 1_000_000.0, speedup);

        assertThat(speedup)
                .as("Modern single-pass ingestion must be faster than 4-pass DOM pipeline")
                .isGreaterThanOrEqualTo(1.5);
    }
}
