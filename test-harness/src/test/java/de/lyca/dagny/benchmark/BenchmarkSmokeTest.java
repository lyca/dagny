// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.codegen.CompilerRuntimeBridge;
import de.lyca.dagny.compiler.xslt.dispatch.DispatchResult;
import de.lyca.dagny.jaxp.DagnyTransformer;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltExecutable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.xml.transform.Templates;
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
        var offHeapStateStore = benchmark.memorySegmentStore();
        try {
            assertThat(offHeapStateStore.isOwnedArena()).isTrue();
            assertThat(offHeapStateStore.isClosed()).isFalse();

            var heapStore = benchmark.buildStoreBenchmark();
            int offHeapBuiltCount = benchmark.buildMemorySegmentStoreBenchmark(null);
            assertThat(heapStore.nodeCount()).isGreaterThanOrEqualTo(10_000);
            assertThat(offHeapBuiltCount).isEqualTo(heapStore.nodeCount());

            assertThat(benchmark.memorySegmentDescendantCount())
                    .isGreaterThan(0)
                    .isEqualTo(benchmark.flatDescendantCount());
            assertThat(benchmark.memorySegmentTextExtraction())
                    .isGreaterThan(0L)
                    .isEqualTo(benchmark.flatTextExtraction());
            assertThat(benchmark.memorySegmentAttributeLookup())
                    .isGreaterThan(0L)
                    .isEqualTo(benchmark.flatAttributeLookup());
        } finally {
            benchmark.tearDown();
        }
        assertThat(offHeapStateStore.isClosed()).isTrue();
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

        String sampleXml = "<item_15 id=\"42\"><title>Widget</title><price>150</price></item_15>";
        String expected = "<div class=\"item-card item-15\"><span data-id=\"42\">Widget</span><em class=\"highlight\">Expensive</em></div>";

        CompiledStylesheet dagnyCompiled = benchmark.dagnyFullCompile();
        assertThat(dagnyCompiled).isNotNull();
        NamePool overlay = dagnyCompiled.getExecutable().namePool().createTransformOverlay();
        FlatNodeStore store = new XmlTreeLoader(overlay)
                .load(new StringReader(sampleXml), dagnyCompiled.getWhitespaceFilter());
        Controller strictController = new Controller(dagnyCompiled.getExecutable(), null, CompilerRuntimeBridge.SERVICES);
        strictController.setStrictBytecodeOnly(true);
        StringWriter directWriter = new StringWriter();
        ScopedValue.where(Controller.CURRENT, strictController).run(() ->
                dagnyCompiled.transform(strictController, store, new XmlSerializer(directWriter)));
        String dagnyDirectOutput = normalizeXmlOutput(directWriter.toString());
        assertThat(dagnyDirectOutput).isEqualTo(expected);

        Templates dagnyTemplates = benchmark.dagnyJaxpNewTemplates();
        assertThat(dagnyTemplates).isNotNull();
        DagnyTransformer dagnyJaxp = (DagnyTransformer) dagnyTemplates.newTransformer();
        dagnyJaxp.setOptions(dagnyJaxp.options().toBuilder().strictBytecodeOnly(true).build());
        StringWriter dagnyJaxpWriter = new StringWriter();
        dagnyJaxp.transform(new StreamSource(new StringReader(sampleXml)), new StreamResult(dagnyJaxpWriter));
        assertThat(normalizeXmlOutput(dagnyJaxpWriter.toString())).isEqualTo(expected);

        XsltExecutable saxonExec = benchmark.saxonCompile();
        assertThat(saxonExec).isNotNull();
        StringWriter saxonWriter = new StringWriter();
        Xslt30Transformer saxonTransformer = saxonExec.load30();
        Serializer saxonOut = benchmark.getSaxonProcessor().newSerializer(saxonWriter);
        saxonTransformer.transform(new StreamSource(new StringReader(sampleXml)), saxonOut);
        assertThat(normalizeXmlOutput(saxonWriter.toString())).isEqualTo(expected);

        Templates jdkTemplates = benchmark.jdkXalanCompile();
        assertThat(jdkTemplates).isNotNull();
        StringWriter jdkWriter = new StringWriter();
        jdkTemplates.newTransformer().transform(
                new StreamSource(new StringReader(sampleXml)),
                new StreamResult(jdkWriter));
        assertThat(normalizeXmlOutput(jdkWriter.toString())).isEqualTo(expected);
    }

    @Test
    void testXslt30FeatureBenchmark() throws Exception {
        Xslt30FeatureBenchmark benchmark = new Xslt30FeatureBenchmark();
        benchmark.setup();

        String dagnyMaps = normalizeXmlOutput(benchmark.dagnyMapsArraysHof());
        String saxonMaps = normalizeXmlOutput(benchmark.saxonMapsArraysHof());
        assertThat(dagnyMaps)
                .startsWith("<summary ")
                .endsWith("</summary>");
        assertThat(dagnyMaps).isEqualTo(saxonMaps);

        String dagnyJson = normalizeXmlOutput(benchmark.dagnyJsonPipeline());
        String saxonJson = normalizeXmlOutput(benchmark.saxonJsonPipeline());
        assertThat(dagnyJson)
                .startsWith("<orders parsed-size=\"400\">")
                .endsWith("</orders>")
                .contains("id=\"ord-0\"");
        assertThat(dagnyJson).isEqualTo(saxonJson);

        String dagnyGroup = normalizeXmlOutput(benchmark.dagnyGroupingAndIterate());
        String saxonGroup = normalizeXmlOutput(benchmark.saxonGroupingAndIterate());
        assertThat(dagnyGroup)
                .startsWith("<report><groups>")
                .contains("key=\"g000\"")
                .contains("key=\"g249\"")
                .contains("<totals ");
        assertThat(dagnyGroup).isEqualTo(saxonGroup);

        String dagnyRegex = normalizeXmlOutput(benchmark.dagnyRegexAndText());
        String saxonRegex = normalizeXmlOutput(benchmark.saxonRegexAndText());
        assertThat(dagnyRegex)
                .startsWith("<parsed>")
                .endsWith("</parsed>")
                .contains("tag-count=\"3\"");
        assertThat(dagnyRegex).isEqualTo(saxonRegex);

        String dagnyCopySort = normalizeXmlOutput(benchmark.dagnyDeepCopyAndUcaSort());
        String saxonCopySort = normalizeXmlOutput(benchmark.saxonDeepCopyAndUcaSort());
        assertThat(dagnyCopySort)
                .startsWith("<sorted-archive>")
                .endsWith("</sorted-archive>")
                .contains("<payload version=\"1\"");
        assertThat(dagnyCopySort).isEqualTo(saxonCopySort);
    }

    @Test
    void testStreamingThroughputBenchmark() throws Exception {
        StreamingThroughputBenchmark benchmark = new StreamingThroughputBenchmark();
        benchmark.setElementCount(10_000);
        benchmark.setup();
        try {
            assertThat(benchmark.getXmlSizeBytes()).isGreaterThan(1_000_000L);

            String dagnyStreaming = normalizeXmlOutput(benchmark.dagnyStreamingMode());
            String dagnyInMemory = normalizeXmlOutput(benchmark.dagnyInMemoryMode());
            String saxonInMemory = normalizeXmlOutput(benchmark.saxonInMemoryMode());

            assertThat(dagnyStreaming)
                    .startsWith("<catalog-summary><samples>")
                    .contains("id=\"i1000\"")
                    .contains("id=\"i10000\"")
                    .endsWith("<total-items>10000</total-items></catalog-summary>");
            assertThat(dagnyInMemory).isEqualTo(dagnyStreaming);
            assertThat(saxonInMemory).isEqualTo(dagnyStreaming);
        } finally {
            benchmark.tearDown();
        }
    }

    @Test
    void testPatternAndKeyDispatchBenchmark() throws Exception {
        PatternAndKeyDispatchBenchmark benchmark = new PatternAndKeyDispatchBenchmark();
        benchmark.setup();

        String dagnyPatterns = normalizeXmlOutput(benchmark.dagnyComplexPatternDispatch());
        String saxonPatterns = normalizeXmlOutput(benchmark.saxonComplexPatternDispatch());
        assertThat(dagnyPatterns)
                .startsWith("<catalog-view><items>")
                .contains("<lead>")
                .contains("<de-premium>")
                .contains("<featured>")
                .contains("<tag name=\"a\">")
                .contains("<high-de ")
                .contains("<tail ")
                .endsWith("</summary></catalog-view>");
        assertThat(dagnyPatterns).isEqualTo(saxonPatterns);

        String dagnyKeys = normalizeXmlOutput(benchmark.dagnyKeyLookup());
        String saxonKeys = normalizeXmlOutput(benchmark.saxonKeyLookup());
        assertThat(dagnyKeys)
                .startsWith("<lookups>")
                .contains("sku=\"SKU-0000\"")
                .contains("peers=\"50\"")
                .endsWith("</lookups>");
        assertThat(dagnyKeys).isEqualTo(saxonKeys);
    }

    @Test
    void testLargeDocumentOffHeapBenchmark() throws Exception {
        LargeDocumentOffHeapBenchmark benchmark = new LargeDocumentOffHeapBenchmark();
        benchmark.setup();
        MemorySegmentNodeStore stateOffHeapStore = benchmark.getOffHeapStore();
        try {
            assertThat(benchmark.getXmlSizeBytes()).isGreaterThan(12L * 1024 * 1024);
            assertThat(stateOffHeapStore).isNotNull();
            assertThat(stateOffHeapStore.isOwnedArena()).isTrue();
            assertThat(stateOffHeapStore.isClosed()).isFalse();
            assertThat(stateOffHeapStore.offHeapByteSize()).isGreaterThan(10L * 1024 * 1024);

            FlatNodeStore ingestedHeap = benchmark.ingestHeapOnly();
            int ingestedOffHeapNodes = benchmark.ingestAdaptiveOffHeap(null);
            var ingestedSaxon = benchmark.ingestSaxonTinyTree();
            assertThat(ingestedHeap.nodeCount()).isEqualTo(benchmark.getHeapStore().nodeCount());
            assertThat(ingestedOffHeapNodes).isEqualTo(ingestedHeap.nodeCount());
            assertThat(ingestedSaxon).isNotNull();

            NodeStore adaptiveProbe = benchmark.loadAdaptiveOffHeapStore();
            assertThat(adaptiveProbe).isInstanceOf(MemorySegmentNodeStore.class);
            MemorySegmentNodeStore adaptiveMem = (MemorySegmentNodeStore) adaptiveProbe;
            assertThat(adaptiveMem.isOwnedArena()).isTrue();
            assertThat(adaptiveMem.isClosed()).isFalse();
            adaptiveMem.close();
            assertThat(adaptiveMem.isClosed()).isTrue();

            long heapChars = benchmark.transformHeapOnly();
            long offHeapChars = benchmark.transformOffHeap();
            long saxonChars = benchmark.transformSaxonInMemory();
            assertThat(heapChars).isGreaterThan(0L);
            assertThat(offHeapChars).isEqualTo(heapChars);
            assertThat(saxonChars).isEqualTo(heapChars);

            // Verify strict bytecode execution on the off-heap MemorySegmentNodeStore
            CompiledStylesheet compiled = benchmark.getDagnyCompiled();
            Controller strictController = new Controller(compiled.getExecutable(), null, CompilerRuntimeBridge.SERVICES);
            strictController.setStrictBytecodeOnly(true);
            LargeDocumentOffHeapBenchmark.CountingWriter strictOut = new LargeDocumentOffHeapBenchmark.CountingWriter();
            ScopedValue.where(Controller.CURRENT, strictController).run(() ->
                    compiled.transform(strictController, stateOffHeapStore,
                            new XmlSerializer(strictOut, LargeDocumentOffHeapBenchmark.OUTPUT_PROPERTIES)));
            assertThat(strictOut.charCount()).isEqualTo(heapChars);
        } finally {
            benchmark.tearDown();
        }
        assertThat(stateOffHeapStore.isClosed()).isTrue();
    }
}
