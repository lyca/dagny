// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.fn.NodePathFunctions;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StaxStreamCursorBurstTest {

    private static StaxStreamCursor createCursor(String xml) throws Exception {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        XMLStreamReader reader = factory.createXMLStreamReader(new StringReader(xml));
        return new StaxStreamCursor(reader);
    }

    @Test
    @DisplayName("materializeSubtree() writes accurate FlatNodeStore and advances cursor exactly to matching END_ELEMENT")
    void testMaterializeSubtree() throws Exception {
        String xml = """
                <catalog xmlns:ext="http://example.com/ext" version="2.0">
                    <item id="101" ext:type="digital">
                        <title>First Book</title>
                        <!-- internal note -->
                        <price currency="USD">29.99</price>
                    </item>
                    <item id="102">
                        <title>Second Book</title>
                    </item>
                </catalog>
                """;

        try (StaxStreamCursor cursor = createCursor(xml)) {
            cursor.next(); // <catalog>
            assertThat(cursor.depth()).isEqualTo(1);

            // Advance to first <item>
            cursor.next(); // whitespace/newline
            while (cursor.hasNext() && cursor.getEventType() != XMLStreamConstants.START_ELEMENT) {
                cursor.next();
            }
            assertThat(cursor.getReader().getLocalName()).isEqualTo("item");
            assertThat(cursor.depth()).isEqualTo(2);

            // Materialize the subtree of the first <item>
            NodeItem itemNode = cursor.materializeSubtree();

            // 1. Cursor state verification
            assertThat(cursor.getEventType()).isEqualTo(XMLStreamConstants.END_ELEMENT);
            assertThat(cursor.getReader().getLocalName()).isEqualTo("item");
            assertThat(cursor.depth()).isEqualTo(1); // restored to parent depth

            // 2. Materialized FlatNodeStore verification
            FlatNodeStore store = (FlatNodeStore) itemNode.nodeStore();
            int elemId = itemNode.nodeId();
            assertThat(store.getNodeKind(elemId)).isEqualTo(NodeKind.ELEMENT);
            assertThat(store.getLocalName(elemId)).isEqualTo("item");

            // Attribute verification
            int idAttr = store.getFirstAttribute(elemId);
            assertThat(idAttr).isNotEqualTo(-1);
            assertThat(store.getAttribute(elemId, "", "id")).isEqualTo("101");
            assertThat(store.getAttribute(elemId, "http://example.com/ext", "type")).isEqualTo("digital");

            // In-scope namespace inherited from <catalog>
            Map<String, String> inScope = store.getInScopeNamespaces(elemId);
            assertThat(inScope).containsEntry("ext", "http://example.com/ext");

            // Children verification
            int titleChild = store.getFirstChild(elemId);
            // Skip any initial whitespace if present
            while (titleChild != -1 && store.getNodeKind(titleChild) == NodeKind.TEXT && store.getRawValue(titleChild).toString().trim().isEmpty()) {
                titleChild = store.getNextSibling(titleChild);
            }
            assertThat(titleChild).isNotEqualTo(-1);
            assertThat(store.getLocalName(titleChild)).isEqualTo("title");
            assertThat(store.getStringValue(titleChild)).isEqualTo("First Book");

            // 3. Advancing cursor to second item
            int nextEvent = cursor.next();
            while (cursor.hasNext() && cursor.getEventType() != XMLStreamConstants.START_ELEMENT) {
                nextEvent = cursor.next();
            }
            assertThat(cursor.getReader().getLocalName()).isEqualTo("item");
            assertThat(cursor.depth()).isEqualTo(2);
            assertThat(cursor.getAttributes()).containsEntry("id", "102");
        }
    }

    @Test
    @DisplayName("materializeSnapshotSubtree() creates slice with complete ancestor spine, attributes and namespaces")
    void testMaterializeSnapshotSubtree() throws Exception {
        String xml = """
                <store xmlns:app="http://example.com/app" id="mainStore">
                    <section category="tech" app:level="1">
                        <item sku="SKU-999">
                            <name>Quantum Computer</name>
                        </item>
                    </section>
                </store>
                """;

        try (StaxStreamCursor cursor = createCursor(xml)) {
            cursor.next(); // <store>
            assertThat(cursor.depth()).isEqualTo(1);

            while (cursor.hasNext()) {
                cursor.next();
                if (cursor.getEventType() == XMLStreamConstants.START_ELEMENT && "item".equals(cursor.getReader().getLocalName())) {
                    break;
                }
            }
            assertThat(cursor.depth()).isEqualTo(3);
            assertThat(cursor.getReader().getLocalName()).isEqualTo("item");

            // Create snapshot of <item>
            NodeItem snapshotItem = cursor.materializeSnapshotSubtree();

            // Cursor moved to matching </item>
            assertThat(cursor.getEventType()).isEqualTo(XMLStreamConstants.END_ELEMENT);
            assertThat(cursor.getReader().getLocalName()).isEqualTo("item");
            assertThat(cursor.depth()).isEqualTo(2);

            FlatNodeStore store = (FlatNodeStore) snapshotItem.nodeStore();
            int itemId = snapshotItem.nodeId();
            assertThat(store.getLocalName(itemId)).isEqualTo("item");
            assertThat(store.getAttribute(itemId, "", "sku")).isEqualTo("SKU-999");

            // Parent spine navigation
            int parentId = store.getParent(itemId);
            assertThat(parentId).isNotEqualTo(-1);
            assertThat(store.getLocalName(parentId)).isEqualTo("section");
            assertThat(store.getAttribute(parentId, "", "category")).isEqualTo("tech");
            assertThat(store.getAttribute(parentId, "http://example.com/app", "level")).isEqualTo("1");

            // Grandparent navigation to <store>
            int grandParentId = store.getParent(parentId);
            assertThat(grandParentId).isNotEqualTo(-1);
            assertThat(store.getLocalName(grandParentId)).isEqualTo("store");
            assertThat(store.getAttribute(grandParentId, "", "id")).isEqualTo("mainStore");

            // Document root
            int docId = store.getParent(grandParentId);
            assertThat(docId).isEqualTo(store.getDocumentNode());

            // In-scope namespaces from <store> are available on <item>
            Map<String, String> inScope = store.getInScopeNamespaces(itemId);
            assertThat(inScope).containsEntry("app", "http://example.com/app");
        }
    }

    @Test
    @DisplayName("streamSubtreeToSerializer() directly streams XML events into serializer with O(1) memory")
    void testStreamSubtreeToSerializer() throws Exception {
        String xml = """
                <order id="O-123" xmlns:shop="http://shop.example.com">
                    <customer shop:tier="gold">Alice</customer>
                    <total currency="EUR">149.50</total>
                </order>
                """;

        try (StaxStreamCursor cursor = createCursor(xml)) {
            cursor.next(); // <order>
            assertThat(cursor.depth()).isEqualTo(1);

            StringWriter sw = new StringWriter();
            XmlSerializer serializer = new XmlSerializer(sw);

            cursor.streamSubtreeToSerializer(serializer, true);
            serializer.ensureDocumentEnded();

            assertThat(cursor.getEventType()).isEqualTo(XMLStreamConstants.END_ELEMENT);
            assertThat(cursor.depth()).isEqualTo(0);

            String result = sw.toString();
            assertThat(result).contains("<order");
            assertThat(result).contains("id=\"O-123\"");
            assertThat(result).contains("xmlns:shop=\"http://shop.example.com\"");
            assertThat(result).contains("<customer");
            assertThat(result).contains("shop:tier=\"gold\"");
            assertThat(result).contains("Alice</customer>");
            assertThat(result).contains("<total currency=\"EUR\">149.50</total>");
            assertThat(result).contains("</order>");
        }
    }

    @Test
    @DisplayName("NodePathFunctions copyOf() and snapshot() ground streamed nodes")
    void testNodePathFunctionsBurst() throws Exception {
        String xml = """
                <company name="Acme">
                    <department name="R&amp;D">
                        <project code="P1">
                            <lead>Bob</lead>
                        </project>
                    </department>
                </company>
                """;

        try (StaxStreamCursor cursor = createCursor(xml)) {
            StreamContext ctx = new StreamContext(cursor);
            ctx.next(); // <company>
            while (cursor.hasNext() && !(cursor.getEventType() == XMLStreamConstants.START_ELEMENT && "project".equals(cursor.getReader().getLocalName()))) {
                ctx.next();
            }
            StreamedNodeItem projectItem = ctx.currentNode();
            assertThat(projectItem.localName()).isEqualTo("project");

            // 1. copyOf() produces grounded NodeItem with its subtree
            Sequence copiedSeq = NodePathFunctions.copyOf(projectItem);
            assertThat(copiedSeq.head()).isInstanceOf(NodeItem.class);
            NodeItem copied = (NodeItem) copiedSeq.head();
            assertThat(copied.localName()).isEqualTo("project");
            assertThat(copied.nodeStore().getStringValue(copied.nodeId())).contains("Bob");
            // copy-of does not have company as ancestor
            int copiedParent = copied.nodeStore().getParent(copied.nodeId());
            assertThat(copiedParent).isEqualTo(copied.nodeStore().getDocumentNode());

            // 2. snapshot() on another cursor produces grounded NodeItem with ancestor spine
            try (StaxStreamCursor cursor2 = createCursor(xml)) {
                StreamContext ctx2 = new StreamContext(cursor2);
                ctx2.next();
                while (cursor2.hasNext() && !(cursor2.getEventType() == XMLStreamConstants.START_ELEMENT && "project".equals(cursor2.getReader().getLocalName()))) {
                    ctx2.next();
                }
                StreamedNodeItem projectItem2 = ctx2.currentNode();

                Sequence snapSeq = NodePathFunctions.snapshot(projectItem2);
                assertThat(snapSeq.head()).isInstanceOf(NodeItem.class);
                NodeItem snapped = (NodeItem) snapSeq.head();
                assertThat(snapped.localName()).isEqualTo("project");

                // Snapshot preserves parent spine
                int snappedParent = snapped.nodeStore().getParent(snapped.nodeId());
                assertThat(snapped.nodeStore().getLocalName(snappedParent)).isEqualTo("department");
                assertThat(snapped.nodeStore().getAttribute(snappedParent, "", "name")).isEqualTo("R&D");

                int snappedGrandParent = snapped.nodeStore().getParent(snappedParent);
                assertThat(snapped.nodeStore().getLocalName(snappedGrandParent)).isEqualTo("company");
                assertThat(snapped.nodeStore().getAttribute(snappedGrandParent, "", "name")).isEqualTo("Acme");
            }
        }
    }
}
