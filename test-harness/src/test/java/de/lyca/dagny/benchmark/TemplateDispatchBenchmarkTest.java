// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.xslt.dispatch.DispatchResult;
import de.lyca.dagny.compiler.xslt.dispatch.TemplateDispatcher;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TemplateDispatchBenchmarkTest {

    @Test
    void testTemplateDispatchExecutionForVaryingRules() throws Exception {
        for (int count : List.of(10, 50, 200)) {
            TemplateDispatchBenchmark benchmark = new TemplateDispatchBenchmark();
            benchmark.setRuleCount(count);
            benchmark.setup();

            // Verify single element dispatch
            DispatchResult res = benchmark.dispatchNameSpecificElement();
            assertThat(res).isNotNull();
            assertThat(res.isBuiltIn()).isFalse();
            assertThat(res.rule()).isNotNull();
            int mid = count / 2;
            assertThat(res.rule().name()).isEqualTo("rule_" + mid);

            // Verify all leaf elements resolve to their corresponding rule
            TemplateDispatcher dispatcher = benchmark.dispatcher();
            FlatNodeStore store = benchmark.dagnyStore();
            int[] nodeIds = benchmark.targetNodeIds();
            for (int i = 0; i < count; i++) {
                DispatchResult r = dispatcher.dispatch(store, nodeIds[i], null);
                assertThat(r.isBuiltIn()).isFalse();
                assertThat(r.rule().name()).isEqualTo("rule_" + i);
            }

            // Verify bytecode execution
            String xml = benchmark.compiledBytecodeTransform();
            assertThat(xml).contains("<output>");
            assertThat(xml).contains("<out-0>Value 0</out-0>");
            assertThat(xml).contains("<out-" + (count - 1) + ">Value " + (count - 1) + "</out-" + (count - 1) + ">");
        }
    }

    @Test
    void testZeroGarbageAllocationInSteadyState() throws Exception {
        TemplateDispatchBenchmark benchmark = new TemplateDispatchBenchmark();
        benchmark.setRuleCount(50);
        benchmark.setup();

        TemplateDispatcher dispatcher = benchmark.dispatcher();
        FlatNodeStore store = benchmark.dagnyStore();
        int nodeId = benchmark.targetNodeId();

        // Warm up JIT and ensure classloading is complete
        for (int i = 0; i < 50_000; i++) {
            DispatchResult res = dispatcher.dispatch(store, nodeId, null);
            if (res == null) throw new AssertionError();
        }

        com.sun.management.ThreadMXBean mxBean =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

        if (mxBean.isThreadAllocatedMemorySupported()) {
            long threadId = Thread.currentThread().threadId();
            long before = mxBean.getThreadAllocatedBytes(threadId);

            int iterations = 10_000;
            for (int i = 0; i < iterations; i++) {
                DispatchResult res = dispatcher.dispatch(store, nodeId, null);
                if (res == null) throw new AssertionError();
            }

            long allocated = mxBean.getThreadAllocatedBytes(threadId) - before;
            assertThat(allocated)
                    .as("Steady-state dispatch must allocate 0 bytes of garbage per call")
                    .isEqualTo(0L);
        }
    }

    @Test
    void testO1ScalingVerification() throws Exception {
        // Setup benchmarks for 10 and 200 rules
        TemplateDispatchBenchmark b10 = new TemplateDispatchBenchmark();
        b10.setRuleCount(10);
        b10.setup();

        TemplateDispatchBenchmark b200 = new TemplateDispatchBenchmark();
        b200.setRuleCount(200);
        b200.setup();

        // Warm up both
        for (int i = 0; i < 50_000; i++) {
            b10.dispatchNameSpecificElement();
            b200.dispatchNameSpecificElement();
        }

        // Measure timings for single element dispatch over many iterations
        int iterations = 200_000;

        long start10 = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            b10.dispatchNameSpecificElement();
        }
        long dur10 = System.nanoTime() - start10;

        long start200 = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            b200.dispatchNameSpecificElement();
        }
        long dur200 = System.nanoTime() - start200;

        double ratio = (double) dur200 / dur10;
        // In O(R) linear scan, 200 rules vs 10 rules would be ~20x slower.
        // In O(1) indexed dispatch, the ratio should be within normal variance (< 4x).
        assertThat(ratio)
                .as("200 rules vs 10 rules dispatch time should scale O(1), not O(R) (ratio: %.2f)", ratio)
                .isLessThan(4.0);
    }
}
