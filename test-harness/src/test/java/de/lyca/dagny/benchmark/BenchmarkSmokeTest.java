package de.lyca.dagny.benchmark;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BenchmarkSmokeTest {

    @Test
    void testXmlIngestionBenchmark() throws Exception {
        XmlIngestionBenchmark benchmark = new XmlIngestionBenchmark();
        benchmark.setup();

        var dagnyStore = benchmark.dagnyFlatNodeStore();
        assertThat(dagnyStore).isNotNull();
        assertThat(dagnyStore.nodeCount()).isGreaterThan(500);

        var domDoc = benchmark.jdkStandardDom();
        assertThat(domDoc).isNotNull();

        var saxonNode = benchmark.saxonTinyTree();
        assertThat(saxonNode).isNotNull();
    }

    @Test
    void testAxisNavigationBenchmark() throws Exception {
        AxisNavigationBenchmark benchmark = new AxisNavigationBenchmark();
        benchmark.setup();

        int dagnyCount = benchmark.dagnyDescendantCount();
        int domCount = benchmark.domDescendantCount();

        assertThat(dagnyCount).isGreaterThan(0);
        assertThat(domCount).isGreaterThan(0);
        // Both traversals should find all element nodes (root + 200 sections + 200*5 items = 1201 elements)
        assertThat(dagnyCount).isEqualTo(domCount);
    }

    @Test
    void testTransformationBenchmark() throws Exception {
        TransformationBenchmark benchmark = new TransformationBenchmark();
        benchmark.setup();

        String dagnyOutput = benchmark.dagnyDirectBytecodeTransform();
        assertThat(dagnyOutput).contains("<catalog-html>");
        assertThat(dagnyOutput).contains("data-id=\"0\"");
        assertThat(dagnyOutput).contains("Book 0");

        String jdkOutput = benchmark.jdkTransformerTransform();
        assertThat(jdkOutput).contains("<catalog-html>");
        assertThat(jdkOutput).contains("Book 0");

        String saxonOutput = benchmark.saxonTransformerTransform();
        assertThat(saxonOutput).contains("Book 0");
    }
}
