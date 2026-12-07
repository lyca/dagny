// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.xslt.dispatch.DispatchResult;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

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
    void testNodeStoreMemoryBenchmark() {
        NodeStoreMemoryBenchmark benchmark = new NodeStoreMemoryBenchmark();
        benchmark.setTargetNodeCount(10_000);
        benchmark.setup();

        var heapStore = benchmark.buildStoreBenchmark();
        var offHeapStore = benchmark.buildMemorySegmentStoreBenchmark();
        assertThat(heapStore.nodeCount()).isGreaterThanOrEqualTo(10_000);
        assertThat(offHeapStore.nodeCount()).isEqualTo(heapStore.nodeCount());
        assertThat(benchmark.memorySegmentDescendantCount()).isEqualTo(benchmark.flatDescendantCount());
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

        // Child traversal
        int dagnyChildren = benchmark.dagnyChildCount();
        int domChildren = benchmark.domChildCount();
        assertThat(dagnyChildren).isEqualTo(200);
        assertThat(dagnyChildren).isEqualTo(domChildren);

        // Following sibling traversal
        int dagnySiblings = benchmark.dagnyFollowingSiblingCount();
        int domSiblings = benchmark.domFollowingSiblingCount();
        assertThat(dagnySiblings).isEqualTo(199);
        assertThat(dagnySiblings).isEqualTo(domSiblings);

        // Attribute traversal
        int dagnyAttrs = benchmark.dagnyAttributeCount();
        int domAttrs = benchmark.domAttributeCount();
        assertThat(dagnyAttrs).isEqualTo(2);
        assertThat(dagnyAttrs).isEqualTo(domAttrs);

        // Text extraction
        int dagnyTextLen = benchmark.dagnyTextExtraction();
        int domTextLen = benchmark.domTextExtraction();
        assertThat(dagnyTextLen).isGreaterThan(0);
        assertThat(dagnyTextLen).isEqualTo(domTextLen);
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

    @Test
    void testTemplateDispatchBenchmark() throws Exception {
        TemplateDispatchBenchmark benchmark = new TemplateDispatchBenchmark();
        benchmark.setRuleCount(50);
        benchmark.setup();

        DispatchResult result = benchmark.dispatchNameSpecificElement();
        assertThat(result).isNotNull();
        assertThat(result.isBuiltIn()).isFalse();
        assertThat(result.rule()).isNotNull();
        assertThat(result.rule().name()).isEqualTo("rule_25");

        String output = benchmark.compiledBytecodeTransform();
        assertThat(output).contains("<output>");
        assertThat(output).contains("<out-25>Value 25</out-25>");
    }

    @Test
    void testNamePoolAndNodeStoreBenchmark() throws Exception {
        NamePoolAndNodeStoreBenchmark benchmark = new NamePoolAndNodeStoreBenchmark();
        benchmark.setup();

        assertThat(benchmark.namePoolGetLocalName()).isEqualTo("element_500");
        assertThat(benchmark.namePoolGetLocalNameByCode()).isEqualTo("element_500");
        assertThat(benchmark.namePoolGetUri()).isEqualTo("http://example.org/ns0");
        assertThat(benchmark.namePoolGetUriByCode()).isEqualTo("http://example.org/ns0");
        assertThat(benchmark.namePoolGetPrefix()).isEqualTo("p0");
        assertThat(benchmark.namePoolGetPrefixByCode()).isEqualTo("p0");
        assertThat(benchmark.namePoolGetFingerprint()).isNotEqualTo(-1);
        assertThat(benchmark.namePoolGetFingerprintByStrings()).isEqualTo(benchmark.namePoolGetFingerprint());
        assertThat(benchmark.legacyBoxedConcurrentMapGet()).isEqualTo("element_500");

        assertThat(benchmark.nodeStoreGetLocalName()).isEqualTo("item");
        assertThat(benchmark.nodeStoreGetFingerprint()).isNotEqualTo(-1);

        AtomicInteger nsCount = new AtomicInteger();
        benchmark.nodeStoreIterateNamespaces(id -> nsCount.incrementAndGet());
        assertThat(nsCount.get()).isGreaterThanOrEqualTo(2);

        assertThat(benchmark.nodeStoreGetInScopeNamespaces()).isNotEmpty();
    }

    @Test
    void testNamespaceHeapBenchmark() throws Exception {
        NamespaceHeapBenchmark benchmark = new NamespaceHeapBenchmark();
        benchmark.setElementCount(100);
        benchmark.setup();

        var store = benchmark.loadDocumentWithNamespaces();
        assertThat(store).isNotNull();
        assertThat(store.nodeCount()).isGreaterThan(100);
        assertThat(benchmark.middleElementId()).isGreaterThan(0);
    }

    @Test
    void testCompilerLoadingBenchmark() throws Exception {
        CompilerLoadingBenchmark benchmark = new CompilerLoadingBenchmark();
        benchmark.setTemplateCount(30);
        benchmark.setup();

        var sheet = benchmark.modernXsltLoader();
        assertThat(sheet).isNotNull();
        assertThat(sheet.templates()).hasSize(30);

        var singlePass = benchmark.modernSinglePassIngestion();
        assertThat(singlePass).isNotNull();

        var legacy = benchmark.legacyFourPassDomIngestion();
        assertThat(legacy).isNotNull();
    }
}
