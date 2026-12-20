// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStoreBuilder;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.RecordingXmlSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.streaming.StaxStreamCursor;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.xml.stream.XMLInputFactory;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CopyRuntimeTest {

    private record Fixture(NodeStore store, int docId, int rootId, int attrId, int nsAttrId,
                           int childId, int textId, int commentId, int piId) {}

    private static Fixture buildFixture(boolean offHeap) {
        NamePool pool = new NamePool();
        NodeStoreBuilder b = offHeap ? MemorySegmentNodeStore.builder(pool) : new FlatNodeStoreBuilder(pool);
        b.setBaseUri("file:///docs/source.xml");
        int doc = b.startDocument();
        int root = b.startElement("p", "urn:p", "root", -1, -1);
        b.addNamespaceDeclaration(root, "p", "urn:p");
        b.addNamespaceDeclaration(root, "unused", "urn:unused");
        b.addNamespaceDeclaration(root, "a", "urn:attr");
        int attr = b.addAttribute("", "", "id", "r1", -1, -1);
        int nsAttr = b.addAttribute("a", "urn:attr", "code", "c1", -1, -1);
        int child = b.startElement("", "", "child", -1, -1);
        int text = b.addText("hello");
        b.endElement();
        int comment = b.addComment("a-comment", -1, -1);
        int pi = b.addProcessingInstruction("target", "pi-data", -1, -1);
        b.endElement();
        b.endDocument();
        return new Fixture(b.buildNodeStore(), doc, root, attr, nsAttr, child, text, comment, pi);
    }

    private static XmlSerializer xmlSer(StringWriter sw) {
        return new XmlSerializer(sw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
    }

    private static void closeIfOffHeap(NodeStore store) throws Exception {
        if (store instanceof AutoCloseable ac) {
            ac.close();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testDeepCopyOfWithCopyNamespacesAndInheritNamespacesNo(boolean offHeap) throws Exception {
        Fixture fx = buildFixture(offHeap);
        Controller ctrl = new Controller();
        try {
            // 1. copy-namespaces="yes"
            StringWriter swYes = new StringWriter();
            XmlSerializer serYes = xmlSer(swYes);
            CopyRuntime.copyOf(ctrl, fx.store(), fx.docId(), NodeItem.of(fx.store(), fx.rootId()), true, serYes);
            serYes.ensureDocumentEnded();
            assertThat(swYes.toString())
                    .contains("xmlns:p=\"urn:p\"")
                    .contains("xmlns:unused=\"urn:unused\"")
                    .contains("a:code=\"c1\"")
                    .contains("<child>hello</child><!--a-comment--><?target pi-data?>");

            // 2. copy-namespaces="no" strips unused namespace
            StringWriter swNo = new StringWriter();
            XmlSerializer serNo = xmlSer(swNo);
            CopyRuntime.copyOf(ctrl, fx.store(), fx.docId(), NodeItem.of(fx.store(), fx.rootId()), false, serNo);
            serNo.ensureDocumentEnded();
            assertThat(swNo.toString())
                    .contains("xmlns:p=\"urn:p\"")
                    .contains("xmlns:a=\"urn:attr\"")
                    .doesNotContain("urn:unused");

            // 3. inherit-namespaces="no" on enclosing element undeclares parent default namespace
            StringWriter swNoInherit = new StringWriter();
            XmlSerializer serNoInherit = xmlSer(swNoInherit);
            serNoInherit.startElement("", "outer", "urn:outer");
            serNoInherit.namespace("", "urn:outer");
            serNoInherit.setCurrentElementInheritNamespaces(false);
            CopyRuntime.serializeNodeSubtree(fx.store(), fx.childId(), true, serNoInherit);
            serNoInherit.endElement();
            serNoInherit.ensureDocumentEnded();
            assertThat(swNoInherit.toString())
                    .isEqualTo("<outer xmlns=\"urn:outer\"><child xmlns=\"\" xmlns:p=\"urn:p\" xmlns:a=\"urn:attr\" xmlns:unused=\"urn:unused\">hello</child></outer>");

            // 4. NodeStore copy helpers (rootless element, document copy, copyNodeToBuilder)
            Map<Integer, Integer> nodeMap = new HashMap<>();
            NodeStore elemCopy = CopyRuntime.createRootlessElementStore(null, fx.store(), fx.rootId(), nodeMap);
            assertThat(elemCopy.getLocalName(0)).isEqualTo("root");
            assertThat(elemCopy.getStringValue(0)).isEqualTo("hello");
            assertThat(nodeMap).containsKey(fx.rootId());

            NodeStore docCopy = CopyRuntime.createDocumentCopyStore(null, fx.store(), fx.docId(), new HashMap<>());
            assertThat(docCopy.getNodeKind(0)).isEqualTo(NodeKind.DOCUMENT);
            assertThat(docCopy.getStringValue(0)).isEqualTo("hello");

            FlatNodeStoreBuilder dst = new FlatNodeStoreBuilder(fx.store().getNamePool());
            dst.startDocument();
            CopyRuntime.copyNodeToBuilder(fx.store(), fx.rootId(), dst);
            dst.endDocument();
            assertThat(dst.build().getStringValue(0)).isEqualTo("hello");
        } finally {
            closeIfOffHeap(fx.store());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testShallowCopyAndCopyStartEndAcrossAllNodeKinds(boolean offHeap) throws Exception {
        Fixture fx = buildFixture(offHeap);
        try {
            // Shallow copy helpers + prefix conflict resolution on attributeShallowCopy
            StringWriter sw = new StringWriter();
            XmlSerializer ser = xmlSer(sw);
            CopyRuntime.startDocumentShallowCopy(fx.store(), fx.docId(), ser);
            CopyRuntime.startElementShallowCopy(fx.store(), fx.rootId(), ser);
            CopyRuntime.attributeShallowCopy(fx.store(), fx.attrId(), ser);
            CopyRuntime.attributeShallowCopy(fx.store(), fx.nsAttrId(), ser);
            ser.startElement("", "conflict", "");
            ser.namespace("a", "urn:conflicting");
            CopyRuntime.attributeShallowCopy(fx.store(), fx.nsAttrId(), ser);
            ser.endElement();
            CopyRuntime.commentShallowCopy(fx.store(), fx.commentId(), ser);
            CopyRuntime.piShallowCopy(fx.store(), fx.piId(), ser);
            CopyRuntime.endElementShallowCopy(fx.store(), fx.rootId(), ser);
            ser.endDocument();
            assertThat(sw.toString())
                    .contains("id=\"r1\"")
                    .contains("urn:conflicting")
                    .contains("urn:attr")
                    .contains("<!--a-comment--><?target pi-data?>");

            // copyStart / copyEnd across DOCUMENT, ELEMENT (copyNamespaces true & false), ATTRIBUTE, TEXT, COMMENT, PI, NAMESPACE
            StringWriter sw2 = new StringWriter();
            XmlSerializer ser2 = xmlSer(sw2);
            assertThat(CopyRuntime.copyStart(fx.store(), fx.docId(), ser2)).isTrue();
            assertThat(CopyRuntime.copyStart(fx.store(), fx.rootId(), false, ser2)).isTrue();
            assertThat(CopyRuntime.copyStart(fx.store(), fx.attrId(), ser2)).isFalse();
            assertThat(CopyRuntime.copyStart(fx.store(), fx.nsAttrId(), ser2)).isFalse();
            assertThat(CopyRuntime.copyStart(fx.store(), fx.textId(), ser2)).isFalse();
            assertThat(CopyRuntime.copyStart(fx.store(), fx.commentId(), ser2)).isFalse();
            assertThat(CopyRuntime.copyStart(fx.store(), fx.piId(), ser2)).isFalse();
            CopyRuntime.copyEnd(fx.store(), fx.rootId(), ser2);
            CopyRuntime.copyEnd(fx.store(), fx.docId(), ser2);
            assertThat(sw2.toString())
                    .doesNotContain("urn:unused")
                    .contains("id=\"r1\"")
                    .contains("hello<!--a-comment--><?target pi-data?>");

            // Namespace node copyStart & namespaceShallowCopy
            NamePool np = new NamePool();
            int nsCode = np.allocate("", "", "ex");
            FlatNodeStore nsNode = FlatNodeStore.singleRootNode(np, NodeKind.NAMESPACE, nsCode, "urn:ex");
            StringWriter swNs = new StringWriter();
            XmlSerializer serNs = xmlSer(swNs);
            serNs.startElement("", "holder", "");
            CopyRuntime.copyStart(nsNode, 0, serNs);
            CopyRuntime.namespaceShallowCopy(nsNode, 0, serNs);
            serNs.endElement();
            serNs.ensureDocumentEnded();
            assertThat(swNs.toString()).contains("xmlns:ex=\"urn:ex\"");
        } finally {
            closeIfOffHeap(fx.store());
        }
    }

    @Test
    void testCopyStartSelectSyntheticTransientNodesAndErrors() {
        Fixture fx = buildFixture(false);
        Controller ctrl = new Controller();
        ctrl.run(() -> {
            // copyStartSelect with empty, AtomicItem, NodeItem, MapItem, and >1 items (XTTE3180)
            StringWriter sw = new StringWriter();
            XmlSerializer ser = xmlSer(sw);
            assertThat(CopyRuntime.copyStartSelect(ctrl, fx.store(), fx.rootId(), Sequence.empty(), true, ser)).isNull();
            assertThat(CopyRuntime.copyStartSelect(ctrl, fx.store(), fx.rootId(), IntegerValue.of(42), true, ser)).isNull();
            assertThat(sw.toString()).isEqualTo("42");

            StringWriter swNode = new StringWriter();
            XmlSerializer serNode = xmlSer(swNode);
            CopyRuntime.CopyContext ctx = CopyRuntime.copyStartSelect(
                    ctrl, fx.store(), fx.docId(), NodeItem.of(fx.store(), fx.childId()), true, serNode);
            assertThat(ctx).isNotNull();
            CopyRuntime.copyEnd(ctrl, ctx.store(), ctx.contextNode(), serNode);
            serNode.ensureDocumentEnded();
            assertThat(swNode.toString()).contains("<child").endsWith("></child>");

            assertThatThrownBy(() -> CopyRuntime.copyStartSelect(
                    ctrl, fx.store(), fx.rootId(), Sequence.of(IntegerValue.of(1), IntegerValue.of(2)), true, ser))
                    .isInstanceOf(TypeError.class).hasMessageContaining("XTTE3180");

            // Synthetic/transient node IDs for NodeItem and AtomicItem
            int synthNode = ctrl.registerSyntheticItem(NodeItem.of(fx.store(), fx.childId()));
            StringWriter swSynth = new StringWriter();
            XmlSerializer serSynth = xmlSer(swSynth);
            assertThat(CopyRuntime.copyStart(ctrl, null, synthNode, true, serSynth)).isTrue();
            CopyRuntime.copyEnd(ctrl, null, synthNode, serSynth);
            serSynth.ensureDocumentEnded();
            assertThat(swSynth.toString()).contains("<child").endsWith("></child>");

            int synthAtomic = ctrl.registerSyntheticItem(StringValue.of("transient"));
            StringWriter swAtomic = new StringWriter();
            XmlSerializer serAtomic = xmlSer(swAtomic);
            assertThat(CopyRuntime.copyStart(ctrl, null, synthAtomic, true, serAtomic)).isFalse();
            assertThat(swAtomic.toString()).isEqualTo("transient");

            // Absent context -> XTTE0945; non-node iteration item -> XTTE0950
            assertThatThrownBy(() -> CopyRuntime.copyStart(ctrl, null, -1, true, xmlSer(new StringWriter())))
                    .isInstanceOf(TypeError.class).hasMessageContaining("XTTE0945");

            ctrl.pushIteration(1, 1, MapItem.EMPTY);
            try {
                assertThatThrownBy(() -> CopyRuntime.copyStart(ctrl, null, -1, true, xmlSer(new StringWriter())))
                        .isInstanceOf(TypeError.class).hasMessageContaining("XTTE0950");
            } finally {
                ctrl.popIteration();
            }
        });
    }

    @Test
    void testAttributeAfterChildXtde0410AndNamespaceOrAttributeWithoutOpenElementXtde0420() {
        Fixture fx = buildFixture(false);
        NamePool np = new NamePool();
        FlatNodeStore nsStore = FlatNodeStore.singleRootNode(np, NodeKind.NAMESPACE, np.allocate("", "", "n"), "urn:n");

        // XTDE0410: attribute or namespace copied after child text/element inside an open element
        XmlSerializer afterChild = xmlSer(new StringWriter());
        afterChild.startElement("", "box", "");
        CopyRuntime.copyStart(fx.store(), fx.textId(), afterChild);
        assertThatThrownBy(() -> CopyRuntime.copyStart(fx.store(), fx.attrId(), afterChild))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE0410");
        assertThatThrownBy(() -> CopyRuntime.copyStart(nsStore, 0, afterChild))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE0410");

        // XTDE0420: attribute or namespace copied at document level (no open element)
        XmlSerializer atDoc = xmlSer(new StringWriter());
        atDoc.startDocument();
        assertThatThrownBy(() -> CopyRuntime.copyStart(fx.store(), fx.attrId(), atDoc))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE0420");
        assertThatThrownBy(() -> CopyRuntime.copyStart(nsStore, 0, atDoc))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE0420");

        // CaptureSerializer also raises XTDE0410 after child and XTDE0420 on namespace after attribute
        CaptureSerializer cap = new CaptureSerializer(false);
        cap.startElement("", "box", "");
        CopyRuntime.copyStart(fx.store(), fx.textId(), cap);
        assertThatThrownBy(() -> CopyRuntime.copyStart(fx.store(), fx.attrId(), cap))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE0410");
    }

    @Test
    void testTypedCaptureSequenceItemsArraysMapsAndStreamedNodes() throws Exception {
        Fixture fx = buildFixture(false);

        // CaptureSerializer with hasAsType() builds copied NodeStores for element & document
        Controller ctrl = new Controller();
        CaptureSerializer typedCap = new CaptureSerializer(true);
        CopyRuntime.copyOf(ctrl, fx.store(), fx.docId(),
                Sequence.of(NodeItem.of(fx.store(), fx.rootId()), NodeItem.of(fx.store(), fx.docId()), IntegerValue.of(9)),
                true, typedCap);
        assertThat(typedCap.getCapturedItems()).hasSize(3);
        NodeItem copiedElem = (NodeItem) typedCap.getCapturedItems().get(0);
        assertThat(copiedElem.nodeStore()).isNotSameAs(fx.store());
        assertThat(copiedElem.stringValue()).isEqualTo("hello");

        // emitCopyOfItem & emitSequenceItem: arrays flatten in XML, DoeStringValue disables escaping, Map throws XTDE0450 in CaptureSerializer
        StringWriter sw = new StringWriter();
        XmlSerializer ser = xmlSer(sw);
        CopyRuntime.emitCopyOfItem(ArrayItem.of(StringValue.of("a"), StringValue.of("b")), true, ser);
        CopyRuntime.emitCopyOfItem(new DoeStringValue("<raw/>"), true, ser);
        CopyRuntime.emitSequence(Sequence.of(IntegerValue.of(3)), ser);
        assertThat(sw.toString()).isEqualTo("a b<raw/>3");
        assertThat(CopyRuntime.serializeJson(MapItem.EMPTY)).isEqualTo("{}");

        assertThatThrownBy(() -> CopyRuntime.emitCopyOfItem(MapItem.EMPTY, true, new RecordingXmlSerializer()))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE0450");
        assertThatThrownBy(() -> CopyRuntime.emitSequenceItem(MapItem.EMPTY, new CaptureSerializer(false)))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE0450");

        // StreamedNodeItem: serializeStreamedNode & copyStart with streaming context
        XMLInputFactory factory = XMLInputFactory.newInstance();
        try (StaxStreamCursor cursor = new StaxStreamCursor(
                factory.createXMLStreamReader(new StringReader("<s xmlns:k=\"urn:k\" a=\"1\">hi<!--c--><?p d?></s>")))) {
            StreamContext sctx = new StreamContext(cursor);
            cursor.next(); // START_ELEMENT <s>
            StreamedNodeItem sElem = StreamedNodeItem.forCurrentEvent(sctx);
            StringWriter swStream = new StringWriter();
            XmlSerializer serStream = xmlSer(swStream);
            CopyRuntime.serializeStreamedNode(sElem, true, serStream);
            serStream.ensureDocumentEnded();
            assertThat(swStream.toString()).isEqualTo("<s xmlns:k=\"urn:k\" a=\"1\">hi<!--c--><?p d?></s>");
        }

        // Non-element StreamedNodeItem kinds (attribute, text, comment, PI)
        StringWriter swLeaf = new StringWriter();
        XmlSerializer serLeaf = xmlSer(swLeaf);
        serLeaf.startElement("", "wrap", "");
        CopyRuntime.serializeStreamedNode(new StreamedNodeItem(null, NodeKind.ATTRIBUTE, 1, "", "k", "", "v"), true, serLeaf);
        CopyRuntime.serializeStreamedNode(new StreamedNodeItem(null, NodeKind.TEXT, 1, "", "", "", "txt"), true, serLeaf);
        CopyRuntime.serializeStreamedNode(new StreamedNodeItem(null, NodeKind.COMMENT, 1, "", "", "", "cm"), true, serLeaf);
        CopyRuntime.serializeStreamedNode(new StreamedNodeItem(null, NodeKind.PROCESSING_INSTRUCTION, 1, "", "pt", "", "pd"), true, serLeaf);
        serLeaf.endElement();
        serLeaf.ensureDocumentEnded();
        assertThat(swLeaf.toString()).isEqualTo("<wrap k=\"v\">txt<!--cm--><?pt pd?></wrap>");
    }
}
