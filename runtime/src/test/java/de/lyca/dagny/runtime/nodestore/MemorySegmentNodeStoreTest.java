// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MemorySegmentNodeStoreTest {

    @Test
    void testNavigationPayloadAndDocumentOrder() throws Exception {
        MemorySegmentNodeStoreBuilder b = MemorySegmentNodeStore.builder()
                .setDocumentUri("file:///docs/sample.xml")
                .setBaseUri("file:///docs/sample.xml")
                .trackSourceLocations(true);
        int doc = b.startDocument();
        int root = b.startElement("ns", "urn:example", "root", 2, 1);
        b.addNamespaceDeclaration(root, "ns", "urn:example");
        b.addNamespaceDeclaration(root, "", "urn:default");
        b.addAttribute(null, null, "id", "r1", 2, 10);
        b.addAttribute("xml", "http://www.w3.org/XML/1998/namespace", "base", "sub/file.xml", 2, 18);

        int c1 = b.startElement("child");
        b.addText("Hello ", 3, 5, false);
        b.addText("World", 3, 11, true); // adjacent text merges and clears cdata on non-cdata? Wait: 2nd is cdata
        b.endElement();

        int comment = b.addComment(" a note ", 4, 3);
        int pi = b.addProcessingInstruction("target", "data", 5, 3);
        int c2 = b.startElement("empty");
        b.endElement();
        b.endElement();
        b.endDocument();

        MemorySegmentNodeStore store = b.build();

        assertThat(store.getDocumentNode()).isEqualTo(doc);
        assertThat(store.getDocumentElement()).isEqualTo(root);
        assertThat(store.getFirstChild(root)).isEqualTo(c1);
        assertThat(store.getNextSibling(c1)).isEqualTo(comment);
        assertThat(store.getNextSibling(comment)).isEqualTo(pi);
        assertThat(store.getNextSibling(pi)).isEqualTo(c2);
        assertThat(store.getPrevSibling(c2)).isEqualTo(pi);
        assertThat(store.getParent(c1)).isEqualTo(root);
        assertThat(store.getAttribute(root, "id")).isEqualTo("r1");
        assertThat(store.getBaseUri(root)).isEqualTo("file:/docs/sub/file.xml");
        assertThat(store.getLineNumber(root)).isEqualTo(2);
        assertThat(store.getColumnNumber(root)).isEqualTo(1);
        assertThat(store.getSourceLocation(comment)).isEqualTo(SourceLocation.of("file:///docs/sample.xml", 4, 3));

        CharSequence childText = store.getRawValue(c1 + 1);
        assertThat(childText).isInstanceOf(OffHeapCharSequenceSlice.class);
        assertThat(childText.toString()).isEqualTo("Hello World");
        assertThat(childText.equals("Hello World")).isTrue();
        assertThat(childText.subSequence(6, 11).toString()).isEqualTo("World");

        StringWriter sw = new StringWriter();
        store.writeStringValue(root, sw);
        assertThat(sw.toString()).isEqualTo("Hello World");
        assertThat(store.getStringValue(root)).isEqualTo("Hello World");
        assertThat(store.getStringValue(comment)).isEqualTo(" a note ");
        assertThat(store.getStringValue(pi)).isEqualTo("data");

        assertThat(store.compareDocumentOrder(doc, root)).isLessThan(0);
        assertThat(store.compareDocumentOrder(c2, c1)).isGreaterThan(0);
        assertThat(store.compareDocumentOrder(root, root)).isZero();
    }

    @Test
    void testDuplicateAttributeAndPrefixConflictResolution() {
        MemorySegmentNodeStoreBuilder b = MemorySegmentNodeStore.builder();
        b.startDocument();
        b.startElement("e");
        b.addAttribute("a", "first");
        b.addAttribute("a", "second");
        b.addAttribute("p", "urn:one", "x", "1", -1, -1);
        b.addAttribute("p", "urn:two", "y", "2", -1, -1);
        b.endElement();
        b.endDocument();

        MemorySegmentNodeStore store = b.build();
        int elem = store.getDocumentElement();
        assertThat(store.getAttribute(elem, "a")).isEqualTo("second");
        assertThat(store.getAttribute(elem, "urn:one", "x")).isEqualTo("1");
        assertThat(store.getAttribute(elem, "urn:two", "y")).isEqualTo("2");
        assertThat(store.getInScopeNamespaces(elem)).containsValue("urn:two");
    }

    @Test
    void testVirtualNamespacesAndConcurrentAccess() throws Exception {
        MemorySegmentNodeStoreBuilder b = MemorySegmentNodeStore.builder();
        b.startDocument();
        int root = b.startElement("p", "urn:parent", "root", -1, -1);
        b.addNamespaceDeclaration(root, "p", "urn:parent");
        b.addAttribute(null, null, "k", "v", -1, -1);
        int child = b.startElement("c", "urn:child", "leaf", -1, -1);
        b.addNamespaceDeclaration(child, "c", "urn:child");
        b.endElement();
        b.endElement();
        b.endDocument();

        MemorySegmentNodeStore store = b.build();
        assertThat(store.getInScopeNamespaces(child))
                .containsEntry("p", "urn:parent")
                .containsEntry("c", "urn:child");

        List<Integer> nsNodes = new ArrayList<>();
        store.iterateNamespaces(root, nsNodes::add);
        assertThat(nsNodes).isNotEmpty();
        for (int nsId : nsNodes) {
            assertThat(NodeStore.isVirtualNamespace(nsId)).isTrue();
            assertThat(store.getNodeKind(nsId)).isEqualTo(NodeKind.NAMESPACE);
            assertThat(store.getParent(nsId)).isEqualTo(root);
            assertThat(store.compareDocumentOrder(root, nsId)).isLessThan(0);
            assertThat(store.compareDocumentOrder(nsId, store.getFirstAttribute(root))).isLessThan(0);
        }

        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                futures.add(pool.submit(() -> {
                    NodeSequence seq = AxisNavigator.select(AxisKind.NAMESPACE, store, child, NodeFilters.anyNode());
                    return seq.size();
                }));
            }
            for (Future<Integer> f : futures) {
                assertThat(f.get()).isEqualTo(3); // p, c, xml
            }
        }
    }

    @Test
    void testLargeDocumentAndThresholdAutoSelection(@TempDir Path dir) throws Exception {
        StringBuilder xml = new StringBuilder("<catalog>");
        for (int i = 0; i < 1000; i++) {
            xml.append("<item id=\"").append(i).append("\">Value ").append(i).append("</item>");
        }
        xml.append("</catalog>");
        Path xmlFile = dir.resolve("medium.xml");
        Files.writeString(xmlFile, xml.toString());

        XmlTreeLoader defaultLoader = new XmlTreeLoader();
        NodeStore heapStore = defaultLoader.loadNodeStore(xmlFile, null);
        assertThat(heapStore).isInstanceOf(FlatNodeStore.class);

        XmlTreeLoader offheapLoader = new XmlTreeLoader().setOffheapThresholdBytes(1024L);
        NodeStore offheapStore = offheapLoader.loadNodeStore(xmlFile, null);
        assertThat(offheapStore).isInstanceOf(MemorySegmentNodeStore.class);

        MemorySegmentNodeStore memStore = (MemorySegmentNodeStore) offheapStore;
        assertThat(memStore.nodeCount()).isEqualTo(heapStore.nodeCount());
        assertThat(memStore.offHeapByteSize()).isGreaterThan(memStore.topologyByteSize());

        int offDesc = AxisNavigator.select(AxisKind.DESCENDANT, memStore, memStore.getDocumentElement(), NodeFilters.elements()).size();
        int heapDesc = AxisNavigator.select(AxisKind.DESCENDANT, heapStore, heapStore.getDocumentElement(), NodeFilters.elements()).size();
        assertThat(offDesc).isEqualTo(1000).isEqualTo(heapDesc);

        assertThatThrownBy(() -> memStore.getNodeKind(-5))
                .isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> memStore.getNodeKind(memStore.nodeCount()))
                .isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void testOffHeapCharSequenceSliceEqualityAndWriteTo() throws Exception {
        MemorySegmentNodeStoreBuilder b = MemorySegmentNodeStore.builder();
        b.startDocument();
        b.startElement("root");
        String longText = "0123456789abcdef".repeat(10); // 160 chars (> 64 chunk threshold)
        int t = b.addText(longText);
        b.endElement();
        b.endDocument();

        MemorySegmentNodeStore store = b.build();
        CharSequence raw1 = store.getRawValue(t);
        CharSequence raw2 = store.getRawValue(t);
        assertThat(raw1).isEqualTo(raw2);
        assertThat(raw1.equals(new CharSequenceSlice(longText.toCharArray(), 0, longText.length()))).isTrue();
        assertThat(raw1.hashCode()).isEqualTo(longText.hashCode());
        assertThat(((OffHeapCharSequenceSlice) raw1).compareTo((OffHeapCharSequenceSlice) raw2)).isZero();

        StringBuilder out = new StringBuilder();
        store.writeStringValue(t, out);
        assertThat(out.toString()).isEqualTo(longText);
    }

    @Test
    void testDeterministicScratchAndSharedArenaLifecycleAndVirtualThreadReads() throws Exception {
        for (int round = 0; round < 10; round++) {
            MemorySegmentNodeStoreBuilder b = MemorySegmentNodeStore.builder();
            assertThat(b.isScratchAlive()).isTrue();
            b.startDocument();
            b.startElement("catalog");
            for (int i = 0; i < 500; i++) {
                int item = b.startElement("item");
                b.addNamespaceDeclaration(item, "ns", "urn:test");
                b.addAttribute("id", String.valueOf(i));
                b.addText("Payload " + round + "-" + i);
                b.endElement();
            }
            b.endElement();
            b.endDocument();

            MemorySegmentNodeStore store = b.buildShared();
            assertThat(b.isScratchAlive()).isFalse();
            assertThat(store.isOwnedArena()).isTrue();
            assertThat(store.isClosed()).isFalse();

            try (store; var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<Integer>> futures = new ArrayList<>();
                for (int t = 0; t < 8; t++) {
                    futures.add(pool.submit(() -> AxisNavigator.select(
                            AxisKind.DESCENDANT, store, store.getDocumentElement(), NodeFilters.elements()).size()));
                }
                for (Future<Integer> f : futures) {
                    assertThat(f.get()).isEqualTo(500);
                }
            }

            assertThat(store.isClosed()).isTrue();
            store.close(); // idempotent
            assertThatThrownBy(() -> store.getDocumentElement())
                    .isInstanceOf(IllegalStateException.class);
        }

        // Scratch arena closes deterministically on build() failure and on builder.close()
        MemorySegmentNodeStoreBuilder unclosedElemBuilder = MemorySegmentNodeStore.builder();
        unclosedElemBuilder.startDocument();
        unclosedElemBuilder.startElement("dangling");
        assertThat(unclosedElemBuilder.isScratchAlive()).isTrue();
        assertThatThrownBy(unclosedElemBuilder::buildShared)
                .isInstanceOf(IllegalStateException.class);
        assertThat(unclosedElemBuilder.isScratchAlive()).isFalse();

        try (MemorySegmentNodeStoreBuilder abandoned = MemorySegmentNodeStore.builder()) {
            abandoned.startDocument();
            abandoned.startElement("partial");
            assertThat(abandoned.isScratchAlive()).isTrue();
        }

        // Standalone Arena.ofAuto() fallback remains readable and close() is a safe no-op
        MemorySegmentNodeStoreBuilder autoBuilder = MemorySegmentNodeStore.builder();
        autoBuilder.startDocument();
        autoBuilder.startElement("root");
        autoBuilder.addText("standalone");
        autoBuilder.endElement();
        autoBuilder.endDocument();
        MemorySegmentNodeStore autoStore = autoBuilder.build();
        assertThat(autoBuilder.isScratchAlive()).isFalse();
        assertThat(autoStore.isOwnedArena()).isFalse();
        assertThat(autoStore.isClosed()).isFalse();
        autoStore.close();
        assertThat(autoStore.getStringValue(autoStore.getDocumentElement())).isEqualTo("standalone");
    }

    @Test
    void testInputStreamAndReaderAdaptiveOffHeapActivation() throws Exception {
        String smallXml = "<small xmlns:p=\"urn:s\"><p:item id=\"1\">tiny</p:item></small>";
        StringBuilder largeBuilder = new StringBuilder("<catalog xmlns:ns=\"urn:cat\">\n");
        for (int i = 0; i < 400; i++) {
            largeBuilder.append("  <ns:item group=\"g").append(i % 4).append("\" id=\"").append(i)
                    .append("\"><!-- c -->Value ").append(i).append(" payload-data</ns:item>\n");
        }
        largeBuilder.append("</catalog>");
        String largeXml = largeBuilder.toString();
        byte[] largeBytes = largeXml.getBytes(StandardCharsets.UTF_8);

        XmlTreeLoader adaptiveLoader = new XmlTreeLoader(true).setOffheapThresholdBytes(4096L);
        XmlTreeLoader heapBaselineLoader = new XmlTreeLoader(true).setOffheapThresholdBytes(-1L);

        // 1. Small InputStream & Reader stay on heap (FlatNodeStore)
        NodeStore smallFromStream = adaptiveLoader.loadNodeStore(
                new ByteArrayInputStream(smallXml.getBytes(StandardCharsets.UTF_8)), null, "mem://small-stream.xml");
        NodeStore smallFromReader = adaptiveLoader.loadNodeStore(
                new StringReader(smallXml), null, "mem://small-reader.xml");
        assertThat(smallFromStream).isInstanceOf(FlatNodeStore.class);
        assertThat(smallFromReader).isInstanceOf(FlatNodeStore.class);

        // 2. Large InputStream & Reader spill to MemorySegmentNodeStore and match FlatNodeStore identically
        NodeStore heapBaseline = heapBaselineLoader.loadNodeStore(
                new ByteArrayInputStream(largeBytes), null, "mem://large.xml");
        assertThat(heapBaseline).isInstanceOf(FlatNodeStore.class);

        NodeStore largeFromStream = adaptiveLoader.loadNodeStore(
                new ByteArrayInputStream(largeBytes), null, "mem://large.xml");
        NodeStore largeFromReader = adaptiveLoader.loadNodeStore(
                new StringReader(largeXml), null, "mem://large.xml");
        assertThat(largeFromStream).isInstanceOf(MemorySegmentNodeStore.class);
        assertThat(largeFromReader).isInstanceOf(MemorySegmentNodeStore.class);

        for (NodeStore candidate : List.of(largeFromStream, largeFromReader)) {
            assertThat(candidate.nodeCount()).isEqualTo(heapBaseline.nodeCount());
            assertThat(candidate.getStringValue(candidate.getDocumentElement()))
                    .isEqualTo(heapBaseline.getStringValue(heapBaseline.getDocumentElement()));

            int heapElems = AxisNavigator.select(
                    AxisKind.DESCENDANT, heapBaseline, heapBaseline.getDocumentElement(), NodeFilters.elements()).size();
            int offElems = AxisNavigator.select(
                    AxisKind.DESCENDANT, candidate, candidate.getDocumentElement(), NodeFilters.elements()).size();
            assertThat(offElems).isEqualTo(400).isEqualTo(heapElems);

            NodeSequence heapChildren = AxisNavigator.select(
                    AxisKind.CHILD, heapBaseline, heapBaseline.getDocumentElement(), NodeFilters.elements());
            NodeSequence offChildren = AxisNavigator.select(
                    AxisKind.CHILD, candidate, candidate.getDocumentElement(), NodeFilters.elements());
            int heapLastItem = heapChildren.nodeIds()[heapChildren.size() - 1];
            int offLastItem = offChildren.nodeIds()[offChildren.size() - 1];
            assertThat(candidate.getAttribute(offLastItem, "id")).isEqualTo("399");
            assertThat(candidate.getInScopeNamespaces(offLastItem)).isEqualTo(heapBaseline.getInScopeNamespaces(heapLastItem));
            assertThat(candidate.getSourceLocation(offLastItem)).isEqualTo(heapBaseline.getSourceLocation(heapLastItem));
        }

        // 3. Zero threshold starts off-heap immediately even for tiny streams
        XmlTreeLoader zeroThresholdLoader = new XmlTreeLoader().setOffheapThresholdBytes(0L).setSharedOffheapArena(true);
        try (MemorySegmentNodeStore tinyStream = (MemorySegmentNodeStore) zeroThresholdLoader.loadNodeStore(
                new ByteArrayInputStream(smallXml.getBytes(StandardCharsets.UTF_8)), null, null);
             MemorySegmentNodeStore tinyReader = (MemorySegmentNodeStore) zeroThresholdLoader.loadNodeStore(
                     new StringReader(smallXml), null, null)) {
            assertThat(tinyStream.isOwnedArena()).isTrue();
            assertThat(tinyReader.isOwnedArena()).isTrue();
            assertThat(tinyStream.getStringValue(tinyStream.getDocumentElement())).isEqualTo("tiny");
            assertThat(tinyReader.getStringValue(tinyReader.getDocumentElement())).isEqualTo("tiny");
        }

        // 4. Shared off-heap arena ownership is preserved on spill-over and malformed XML after spill cleans up
        XmlTreeLoader sharedAdaptive = new XmlTreeLoader().setOffheapThresholdBytes(4096L).setSharedOffheapArena(true);
        MemorySegmentNodeStore spilledShared = (MemorySegmentNodeStore) sharedAdaptive.loadNodeStore(
                new ByteArrayInputStream(largeBytes), null, null);
        assertThat(spilledShared.isOwnedArena()).isTrue();
        assertThat(spilledShared.isClosed()).isFalse();
        spilledShared.close();
        assertThat(spilledShared.isClosed()).isTrue();

        String brokenAfterSpill = largeBuilder.substring(0, largeBuilder.length() - "</catalog>".length()) + "<unclosed>";
        assertThatThrownBy(() -> sharedAdaptive.loadNodeStore(new StringReader(brokenAfterSpill), null, null))
                .isInstanceOf(Exception.class);
    }
}
