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
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Warmup;

import javax.xml.transform.Templates;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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

        int dagnyDirectDesc = benchmark.dagnyDescendantDirectCount();
        int dagnyIterateDesc = benchmark.dagnyDescendantIterateCount();
        int dagnyCount = benchmark.dagnyDescendantCount();
        int domCount = benchmark.domDescendantCount();
        int saxonCount = benchmark.saxonDescendantCount();

        // All traversals should find all element nodes (root + 200 sections + 200*5 items = 1201 elements)
        assertThat(dagnyCount).isEqualTo(1201);
        assertThat(dagnyDirectDesc).isEqualTo(dagnyCount);
        assertThat(dagnyIterateDesc).isEqualTo(dagnyCount);
        assertThat(domCount).isEqualTo(dagnyCount);
        assertThat(saxonCount).isEqualTo(dagnyCount);

        // Child traversal
        int dagnyDirectChildren = benchmark.dagnyChildDirectCount();
        int dagnyChildren = benchmark.dagnyChildCount();
        int domChildren = benchmark.domChildCount();
        int saxonChildren = benchmark.saxonChildCount();
        assertThat(dagnyChildren).isEqualTo(200);
        assertThat(dagnyDirectChildren).isEqualTo(dagnyChildren);
        assertThat(domChildren).isEqualTo(dagnyChildren);
        assertThat(saxonChildren).isEqualTo(dagnyChildren);

        // Following sibling traversal
        int dagnyDirectSiblings = benchmark.dagnyFollowingSiblingDirectCount();
        int dagnySiblings = benchmark.dagnyFollowingSiblingCount();
        int domSiblings = benchmark.domFollowingSiblingCount();
        int saxonSiblings = benchmark.saxonFollowingSiblingCount();
        assertThat(dagnySiblings).isEqualTo(199);
        assertThat(dagnyDirectSiblings).isEqualTo(dagnySiblings);
        assertThat(domSiblings).isEqualTo(dagnySiblings);
        assertThat(saxonSiblings).isEqualTo(dagnySiblings);

        // Attribute traversal
        int dagnyDirectAttrs = benchmark.dagnyAttributeDirectCount();
        int dagnyAttrs = benchmark.dagnyAttributeCount();
        int domAttrs = benchmark.domAttributeCount();
        int domIterAttrs = benchmark.domAttributeIterateCount();
        int saxonAttrs = benchmark.saxonAttributeCount();
        assertThat(dagnyAttrs).isEqualTo(2);
        assertThat(dagnyDirectAttrs).isEqualTo(dagnyAttrs);
        assertThat(domAttrs).isEqualTo(dagnyAttrs);
        assertThat(domIterAttrs).isEqualTo(dagnyAttrs);
        assertThat(saxonAttrs).isEqualTo(dagnyAttrs);

        // Text extraction
        int dagnyTextLen = benchmark.dagnyTextExtraction();
        int domTextLen = benchmark.domTextExtraction();
        int saxonTextLen = benchmark.saxonTextExtraction();
        assertThat(dagnyTextLen).isGreaterThan(0);
        assertThat(domTextLen).isEqualTo(dagnyTextLen);
        assertThat(saxonTextLen).isEqualTo(dagnyTextLen);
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
        int nsAcc = benchmark.nodeStoreIterateNamespaces();
        assertThat(benchmark.axisNavigatorNamespaceIteration()).isEqualTo(nsAcc);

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
        assertThat(benchmark.iterateNamespacesForMiddleElement()).isNotEqualTo(0);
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

        CompiledStylesheet dagnyWarmCompiled = benchmark.dagnyFullCompileSharedBasePool();
        assertThat(dagnyWarmCompiled).isNotNull();
        FlatNodeStore warmStore = new XmlTreeLoader(dagnyWarmCompiled.getExecutable().namePool().createTransformOverlay())
                .load(new StringReader(sampleXml), dagnyWarmCompiled.getWhitespaceFilter());
        ReusableStringBuilderWriter warmWriter = new ReusableStringBuilderWriter(256);
        dagnyWarmCompiled.transform(warmStore, new XmlSerializer(warmWriter));
        assertThat(normalizeXmlOutput(warmWriter.toString())).isEqualTo(expected);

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

        XsltExecutable saxonFreshExec = benchmark.saxonCompileFreshProcessor();
        assertThat(saxonFreshExec).isNotNull();
        ReusableStringBuilderWriter saxonFreshWriter = new ReusableStringBuilderWriter(256);
        saxonFreshExec.load30().transform(
                new StreamSource(new StringReader(sampleXml)),
                saxonFreshExec.getProcessor().newSerializer(saxonFreshWriter));
        assertThat(normalizeXmlOutput(saxonFreshWriter.toString())).isEqualTo(expected);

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

    @Test
    void testConcurrentTransformationBenchmark() throws Exception {
        ConcurrentTransformationBenchmark benchmark = new ConcurrentTransformationBenchmark();
        benchmark.setBookCount(50);
        benchmark.setDynamicElementCount(12);
        benchmark.setupTrial();
        benchmark.resetSharedDynamicPool();

        assertThat(benchmark.getDagnyBaseNamePool().isFrozen()).isTrue();
        assertThat(benchmark.getDagnyDynamicBaseNamePool().isFrozen()).isTrue();

        // Single-thread parity across Dagný JAXP, Direct Child/Overlay-Pool, Saxon-HE, and JDK Xalan
        ConcurrentTransformationBenchmark.ThreadWorkState sampleWork =
                new ConcurrentTransformationBenchmark.ThreadWorkState();
        sampleWork.setup(benchmark);

        String dagnyJaxp = normalizeXmlOutput(benchmark.dagnySharedTemplatesConcurrent(sampleWork));
        String dagnyDirect = normalizeXmlOutput(benchmark.dagnyDirectChildPoolConcurrent(sampleWork));
        String dagnyOverlay = normalizeXmlOutput(benchmark.dagnyDirectOverlayPoolConcurrent(sampleWork));
        String saxon = normalizeXmlOutput(benchmark.saxonConcurrent(sampleWork));
        String jdkXalan = normalizeXmlOutput(benchmark.jdkXalanConcurrent(sampleWork));

        assertThat(dagnyJaxp)
                .startsWith("<catalog-html worker=\"w" + sampleWork.workerId() + "\">")
                .contains("data-id=\"w" + sampleWork.workerId() + "-49\"")
                .endsWith("</catalog-html>");
        assertThat(dagnyDirect).isEqualTo(dagnyJaxp);
        assertThat(dagnyOverlay).isEqualTo(dagnyJaxp);
        assertThat(saxon).isEqualTo(dagnyJaxp);
        assertThat(jdkXalan).isEqualTo(dagnyJaxp);

        // Verify strictBytecodeOnly on both catalog and dynamic-QName compiled stylesheets
        CompiledStylesheet catalogCompiled = benchmark.getDagnyCompiled();
        Controller catalogStrict = new Controller(catalogCompiled.getExecutable(), null, CompilerRuntimeBridge.SERVICES);
        catalogStrict.setStrictBytecodeOnly(true);
        FlatNodeStore catalogStore = new XmlTreeLoader(benchmark.getDagnyBaseNamePool().createTransformOverlay())
                .load(new StringReader(sampleWork.catalogXml()), catalogCompiled.getWhitespaceFilter());
        StringWriter catalogStrictWriter = new StringWriter(4096);
        ScopedValue.where(Controller.CURRENT, catalogStrict).run(() ->
                catalogCompiled.transform(catalogStrict, catalogStore,
                        new XmlSerializer(catalogStrictWriter, ConcurrentTransformationBenchmark.OUTPUT_PROPERTIES)));
        assertThat(normalizeXmlOutput(catalogStrictWriter.toString())).isEqualTo(dagnyJaxp);

        CompiledStylesheet dynamicCompiled = benchmark.getDagnyDynamicCompiled();
        Controller dynamicStrict = new Controller(dynamicCompiled.getExecutable(), null, CompilerRuntimeBridge.SERVICES);
        dynamicStrict.setStrictBytecodeOnly(true);
        String sampleDynamicXml = sampleWork.buildDynamicXml(999, 12);
        FlatNodeStore dynamicStore = new XmlTreeLoader(benchmark.getDagnyDynamicBaseNamePool().createTransformOverlay())
                .load(new StringReader(sampleDynamicXml), dynamicCompiled.getWhitespaceFilter());
        StringWriter dynamicStrictWriter = new StringWriter(1024);
        ScopedValue.where(Controller.CURRENT, dynamicStrict).run(() ->
                dynamicCompiled.transform(dynamicStrict, dynamicStore,
                        new XmlSerializer(dynamicStrictWriter, ConcurrentTransformationBenchmark.OUTPUT_PROPERTIES)));
        assertThat(normalizeXmlOutput(dynamicStrictWriter.toString()))
                .startsWith("<envelope worker=\"" + sampleWork.workerId() + "\" seq=\"999\">")
                .contains("<field name=\"dyn_999_0\">v" + sampleWork.workerId() + "_0</field>")
                .contains("<field name=\"dyn_999_11\">v" + sampleWork.workerId() + "_11</field>")
                .endsWith("</envelope>");

        // Parallel 8-thread stress & data-isolation check across all benchmark methods
        int threadCount = 8;
        int iterationsPerThread = 12;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>(threadCount);

        try (ExecutorService pool = Executors.newFixedThreadPool(threadCount)) {
            for (int t = 0; t < threadCount; t++) {
                futures.add(pool.submit(() -> {
                    ConcurrentTransformationBenchmark.ThreadWorkState work =
                            new ConcurrentTransformationBenchmark.ThreadWorkState();
                    work.setup(benchmark);
                    String expectedWorkerAttr = "worker=\"w" + work.workerId() + "\"";
                    String expectedLastId = "data-id=\"w" + work.workerId() + "-49\"";
                    String expectedDynHeader = "<envelope worker=\"" + work.workerId() + "\" seq=\"";
                    String expectedDynVal = ">v" + work.workerId() + "_11</field>";

                    ready.countDown();
                    start.await();

                    for (int i = 0; i < iterationsPerThread; i++) {
                        String jaxpOut = normalizeXmlOutput(benchmark.dagnySharedTemplatesConcurrent(work));
                        String directOut = normalizeXmlOutput(benchmark.dagnyDirectChildPoolConcurrent(work));
                        String overlayOut = normalizeXmlOutput(benchmark.dagnyDirectOverlayPoolConcurrent(work));
                        String saxonOut = normalizeXmlOutput(benchmark.saxonConcurrent(work));
                        String xalanOut = normalizeXmlOutput(benchmark.jdkXalanConcurrent(work));

                        assertThat(jaxpOut).contains(expectedWorkerAttr).contains(expectedLastId);
                        assertThat(directOut).isEqualTo(jaxpOut);
                        assertThat(overlayOut).isEqualTo(jaxpOut);
                        assertThat(saxonOut).isEqualTo(jaxpOut);
                        assertThat(xalanOut).isEqualTo(jaxpOut);

                        String dynShared = normalizeXmlOutput(benchmark.dagnyDynamicQNamesSharedPoolConcurrent(work));
                        String dynChild = normalizeXmlOutput(benchmark.dagnyDynamicQNamesChildPoolConcurrent(work));
                        String dynOverlay = normalizeXmlOutput(benchmark.dagnyDynamicQNamesOverlayPoolConcurrent(work));
                        String dynSaxon = normalizeXmlOutput(benchmark.saxonDynamicQNamesConcurrent(work));
                        String dynXalan = normalizeXmlOutput(benchmark.jdkXalanDynamicQNamesConcurrent(work));

                        assertThat(dynShared).startsWith(expectedDynHeader).contains(expectedDynVal).endsWith("</envelope>");
                        assertThat(dynChild).startsWith(expectedDynHeader).contains(expectedDynVal).endsWith("</envelope>");
                        assertThat(dynOverlay).startsWith(expectedDynHeader).contains(expectedDynVal).endsWith("</envelope>");
                        assertThat(dynSaxon).startsWith(expectedDynHeader).contains(expectedDynVal).endsWith("</envelope>");
                        assertThat(dynXalan).startsWith(expectedDynHeader).contains(expectedDynVal).endsWith("</envelope>");
                    }
                    return null;
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        }
    }

    @Test
    void testVirtualThreadFanOutBenchmark() throws Exception {
        VirtualThreadFanOutBenchmark benchmark = new VirtualThreadFanOutBenchmark();
        benchmark.setBatchSize(64);
        benchmark.setItemsPerOrder(15);
        benchmark.setup();

        assertThat(benchmark.getDagnyBaseNamePool().isFrozen()).isTrue();
        assertThat(benchmark.getDagnyRegexBaseNamePool().isFrozen()).isTrue();

        List<String> dagnyDirectOutputs = benchmark.runBatchOutputs(
                xml -> benchmark.transformDagnyDirect(benchmark.getDagnyCompiled(), benchmark.getDagnyBaseNamePool(), xml));
        List<String> dagnyJaxpOutputs = benchmark.runBatchOutputs(
                xml -> benchmark.transformJaxp(benchmark.getDagnyTemplates(), xml));
        List<String> saxonOutputs = benchmark.runBatchOutputs(
                xml -> benchmark.transformSaxon(benchmark.getSaxonExecutable(), xml));
        List<String> xalanOutputs = benchmark.runBatchOutputs(
                xml -> benchmark.transformJaxp(benchmark.getJdkTemplates(), xml));

        assertThat(dagnyDirectOutputs).hasSize(64);
        for (int i = 0; i < 64; i++) {
            String direct = normalizeXmlOutput(dagnyDirectOutputs.get(i));
            String jaxp = normalizeXmlOutput(dagnyJaxpOutputs.get(i));
            String saxon = normalizeXmlOutput(saxonOutputs.get(i));
            String xalan = normalizeXmlOutput(xalanOutputs.get(i));

            assertThat(direct)
                    .startsWith("<invoice task=\"vt-" + i + "\">")
                    .contains("<label>Batch " + i + " item 14 ")
                    .endsWith("</invoice>");
            assertThat(jaxp).isEqualTo(direct);
            assertThat(saxon).isEqualTo(direct);
            assertThat(xalan).isEqualTo(direct);
        }

        // Verify XSLT 3.0 regex fan-out parity across virtual threads (ScopedValue + WoodstoxFactoryCache + XPathRegexCache)
        List<String> dagnyRegexOutputs = benchmark.runBatchOutputs(
                xml -> benchmark.transformDagnyDirect(
                        benchmark.getDagnyRegexCompiled(), benchmark.getDagnyRegexBaseNamePool(), xml));
        List<String> saxonRegexOutputs = benchmark.runBatchOutputs(
                xml -> benchmark.transformSaxon(benchmark.getSaxonRegexExecutable(), xml));

        assertThat(dagnyRegexOutputs).hasSize(64);
        for (int i = 0; i < 64; i++) {
            String dagnyRegex = normalizeXmlOutput(dagnyRegexOutputs.get(i));
            String saxonRegex = normalizeXmlOutput(saxonRegexOutputs.get(i));
            assertThat(dagnyRegex)
                    .startsWith("<audit task=\"vt-" + i + "\">")
                    .contains(">Batch # item # ref #</entry>")
                    .endsWith("</audit>");
            assertThat(dagnyRegex).isEqualTo(saxonRegex);
        }

        // Verify benchmark aggregate methods return identical positive character totals
        long dagnyChars = benchmark.dagnyVirtualThreads();
        long dagnyJaxpChars = benchmark.dagnyJaxpVirtualThreads();
        long saxonChars = benchmark.saxonVirtualThreads();
        long xalanChars = benchmark.jdkXalanVirtualThreads();
        assertThat(dagnyChars).isGreaterThan(0L);
        assertThat(dagnyJaxpChars).isEqualTo(dagnyChars);
        assertThat(saxonChars).isEqualTo(dagnyChars);
        assertThat(xalanChars).isEqualTo(dagnyChars);

        long dagnyRegexChars = benchmark.dagnyVirtualThreadsRegex();
        long saxonRegexChars = benchmark.saxonVirtualThreadsRegex();
        assertThat(dagnyRegexChars).isGreaterThan(0L);
        assertThat(dagnyRegexChars).isEqualTo(saxonRegexChars);

        // Verify strictBytecodeOnly on both Order and Regex stylesheets
        CompiledStylesheet regexCompiled = benchmark.getDagnyRegexCompiled();
        Controller strictController = new Controller(regexCompiled.getExecutable(), null, CompilerRuntimeBridge.SERVICES);
        strictController.setStrictBytecodeOnly(true);
        FlatNodeStore store = new XmlTreeLoader(benchmark.getDagnyRegexBaseNamePool().createTransformOverlay())
                .load(new StringReader(benchmark.getTaskPayload(0)), regexCompiled.getWhitespaceFilter());
        StringWriter strictWriter = new StringWriter(2048);
        ScopedValue.where(Controller.CURRENT, strictController).run(() ->
                regexCompiled.transform(strictController, store,
                        new XmlSerializer(strictWriter, VirtualThreadFanOutBenchmark.OUTPUT_PROPERTIES)));
        assertThat(normalizeXmlOutput(strictWriter.toString()))
                .isEqualTo(normalizeXmlOutput(dagnyRegexOutputs.getFirst()));
    }

    @Test
    void everyBenchmarkClassHasSmokeTestCoverage() throws Exception {
        Path benchmarkDir = Path.of("src/main/java/de/lyca/dagny/benchmark");
        if (!Files.isDirectory(benchmarkDir)) {
            benchmarkDir = Path.of("test-harness/src/main/java/de/lyca/dagny/benchmark");
        }
        assertThat(benchmarkDir)
                .as("Benchmark source directory must exist")
                .isDirectory();

        Set<String> smokeTestMethodNames = Arrays.stream(BenchmarkSmokeTest.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(Test.class) || m.isAnnotationPresent(ParameterizedTest.class))
                .map(Method::getName)
                .collect(Collectors.toSet());

        List<String> benchmarkClassNames;
        try (Stream<Path> files = Files.list(benchmarkDir)) {
            benchmarkClassNames = files
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .sorted()
                    .map(p -> p.getFileName().toString().replace(".java", ""))
                    .toList();
        }

        assertThat(benchmarkClassNames).isNotEmpty();

        int verifiedBenchmarkClasses = 0;
        for (String simpleName : benchmarkClassNames) {
            Class<?> clazz = Class.forName("de.lyca.dagny.benchmark." + simpleName);
            boolean hasBenchmarkMethod = Arrays.stream(clazz.getDeclaredMethods())
                    .anyMatch(m -> m.isAnnotationPresent(Benchmark.class));
            if (hasBenchmarkMethod) {
                verifiedBenchmarkClasses++;
                assertThat(smokeTestMethodNames)
                        .as("Every @Benchmark class in de.lyca.dagny.benchmark must have a test%s method in BenchmarkSmokeTest",
                                simpleName)
                        .contains("test" + simpleName);
                Fork fork = clazz.getAnnotation(Fork.class);
                Warmup warmup = clazz.getAnnotation(Warmup.class);
                Measurement measurement = clazz.getAnnotation(Measurement.class);
                assertThat(fork).as("%s must declare @Fork(>=2)", simpleName).isNotNull();
                assertThat(fork.value()).as("%s @Fork", simpleName).isGreaterThanOrEqualTo(2);
                assertThat(warmup).as("%s must declare @Warmup(iterations>=5)", simpleName).isNotNull();
                assertThat(warmup.iterations()).as("%s @Warmup iterations", simpleName).isGreaterThanOrEqualTo(5);
                assertThat(measurement).as("%s must declare @Measurement(iterations>=5)", simpleName).isNotNull();
                assertThat(measurement.iterations()).as("%s @Measurement iterations", simpleName).isGreaterThanOrEqualTo(5);
            }
        }
        assertThat(verifiedBenchmarkClasses).isGreaterThanOrEqualTo(14);
    }
}
