// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.codegen.CompilerRuntimeBridge;
import de.lyca.dagny.compiler.xslt.dispatch.DispatchResult;
import de.lyca.dagny.jaxp.DagnyTransformer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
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

    @ParameterizedTest
    @ValueSource(ints = {100, 1000})
    void testTransformationBenchmark(int bookCount) throws Exception {
        TransformationBenchmark benchmark = new TransformationBenchmark();
        benchmark.setBookCount(bookCount);
        benchmark.setup();

        String dagnyInMemory = normalizeXmlOutput(benchmark.dagnyInMemoryBytecodeTransform());
        String saxonInMemory = normalizeXmlOutput(benchmark.saxonInMemoryTransform());
        String dagnyDirectE2e = normalizeXmlOutput(benchmark.dagnyDirectEndToEndTransform());
        String dagnyJaxpE2e = normalizeXmlOutput(benchmark.dagnyJaxpEndToEndTransform());
        String jdkE2e = normalizeXmlOutput(benchmark.jdkTransformerTransform());
        String saxonE2e = normalizeXmlOutput(benchmark.saxonTransformerTransform());

        String lastBookId = "data-id=\"" + (bookCount - 1) + "\"";
        String lastBookTitle = "Book " + (bookCount - 1);

        assertThat(dagnyInMemory)
                .startsWith("<catalog-html>")
                .endsWith("</catalog-html>")
                .contains("data-id=\"0\"")
                .contains("Book 0")
                .contains(lastBookId)
                .contains(lastBookTitle);

        assertThat(saxonInMemory).isEqualTo(dagnyInMemory);
        assertThat(dagnyDirectE2e).isEqualTo(dagnyInMemory);
        assertThat(dagnyJaxpE2e).isEqualTo(dagnyInMemory);
        assertThat(jdkE2e).isEqualTo(dagnyInMemory);
        assertThat(saxonE2e).isEqualTo(dagnyInMemory);

        // Verify strictBytecodeOnly (no AST fallback) on both direct and JAXP execution paths
        CompiledStylesheet compiled = benchmark.getDagnyCompiled();
        Controller strictController = new Controller(compiled.getExecutable(), null, CompilerRuntimeBridge.SERVICES);
        strictController.setStrictBytecodeOnly(true);
        StringWriter directStrictWriter = new StringWriter(4096);
        ScopedValue.where(Controller.CURRENT, strictController).run(() ->
                compiled.transform(strictController, benchmark.getDagnyStore(), new XmlSerializer(directStrictWriter)));
        assertThat(normalizeXmlOutput(directStrictWriter.toString())).isEqualTo(dagnyInMemory);

        DagnyTransformer strictJaxp = (DagnyTransformer) benchmark.getDagnyTemplates().newTransformer();
        strictJaxp.setOptions(strictJaxp.options().toBuilder().strictBytecodeOnly(true).build());
        StringWriter jaxpStrictWriter = new StringWriter(4096);
        strictJaxp.transform(
                new StreamSource(new StringReader(benchmark.getXmlPayload())),
                new StreamResult(jaxpStrictWriter));
        assertThat(normalizeXmlOutput(jaxpStrictWriter.toString())).isEqualTo(dagnyInMemory);
    }

    private static String normalizeXmlOutput(String output) {
        return output.replaceFirst("^<\\?xml[^>]*\\?>\\s*", "").trim();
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
