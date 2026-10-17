package de.lyca.dagny.runtime.nodestore;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FlatNodeStoreTest {

    @Test
    void testBuildAndNavigateSimpleTree() throws IOException {
        // Document structure:
        // <root id="100">
        //   <title>Hello Dagny</title>
        //   <empty/>
        //   <!-- a comment -->
        //   <?target data?>
        // </root>
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();

        int doc = builder.startDocument();
        int root = builder.startElement("root");
        int idAttr = builder.addAttribute("id", "100");

        int title = builder.startElement("title");
        int text = builder.addText("Hello Dagny");
        builder.endElement(); // title

        int empty = builder.startElement("empty");
        builder.endElement(); // empty

        int comment = builder.addComment(" a comment ");
        int pi = builder.addProcessingInstruction("target", "data");

        builder.endElement(); // root
        builder.endDocument();

        FlatNodeStore store = builder.build();

        assertThat(store.getDocumentNode()).isEqualTo(doc);
        assertThat(store.getNodeKind(doc)).isEqualTo(NodeKind.DOCUMENT);
        assertThat(store.getFirstChild(doc)).isEqualTo(root);
        assertThat(store.getParent(root)).isEqualTo(doc);

        // Root Element
        assertThat(store.getNodeKind(root)).isEqualTo(NodeKind.ELEMENT);
        assertThat(store.getLocalName(root)).isEqualTo("root");
        assertThat(store.getFirstAttribute(root)).isEqualTo(idAttr);
        assertThat(store.getFirstChild(root)).isEqualTo(title);

        // Attribute
        assertThat(store.getNodeKind(idAttr)).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(store.getLocalName(idAttr)).isEqualTo("id");
        assertThat(store.getStringValue(idAttr)).isEqualTo("100");
        assertThat(store.getNextAttribute(idAttr)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getParent(idAttr)).isEqualTo(root);

        // Siblings of root's children: title -> empty -> comment -> pi
        assertThat(store.getFirstChild(root)).isEqualTo(title);
        assertThat(store.getNextSibling(title)).isEqualTo(empty);
        assertThat(store.getPrevSibling(empty)).isEqualTo(title);

        assertThat(store.getNextSibling(empty)).isEqualTo(comment);
        assertThat(store.getPrevSibling(comment)).isEqualTo(empty);

        assertThat(store.getNextSibling(comment)).isEqualTo(pi);
        assertThat(store.getPrevSibling(pi)).isEqualTo(comment);

        assertThat(store.getNextSibling(pi)).isEqualTo(NodeStore.NULL_NODE);

        // Subtree end
        assertThat(store.getSubtreeEnd(title)).isEqualTo(text);
        assertThat(store.getSubtreeEnd(root)).isEqualTo(pi);
        assertThat(store.getSubtreeEnd(doc)).isEqualTo(pi);

        // Text & String Values
        assertThat(store.getNodeKind(text)).isEqualTo(NodeKind.TEXT);
        assertThat(store.getStringValue(text)).isEqualTo("Hello Dagny");
        assertThat(store.getStringValue(title)).isEqualTo("Hello Dagny");
        assertThat(store.getStringValue(root)).isEqualTo("Hello Dagny");

        // writeStringValue
        StringWriter writer = new StringWriter();
        store.writeStringValue(root, writer);
        assertThat(writer.toString()).isEqualTo("Hello Dagny");

        // Document order comparison
        assertThat(store.compareDocumentOrder(doc, root)).isNegative();
        assertThat(store.compareDocumentOrder(root, idAttr)).isNegative();
        assertThat(store.compareDocumentOrder(idAttr, title)).isNegative();
        assertThat(store.compareDocumentOrder(title, text)).isNegative();
        assertThat(store.compareDocumentOrder(text, empty)).isNegative();
        assertThat(store.compareDocumentOrder(empty, comment)).isNegative();
        assertThat(store.compareDocumentOrder(comment, pi)).isNegative();
    }

    @Test
    void testAdjacentTextMerging() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        builder.startElement("msg");
        builder.addText("Hello");
        builder.addText(" ");
        builder.addText("World");
        builder.endElement();
        builder.endDocument();

        FlatNodeStore store = builder.build();

        int msg = store.getFirstChild(store.getDocumentNode());
        int textNode = store.getFirstChild(msg);

        // Should be merged into a single text node
        assertThat(store.getNodeKind(textNode)).isEqualTo(NodeKind.TEXT);
        assertThat(store.getStringValue(textNode)).isEqualTo("Hello World");
        assertThat(store.getNextSibling(textNode)).isEqualTo(NodeStore.NULL_NODE);
    }

    @Test
    void testCapacityExpansion() {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(NamePool.getDefault(), 16);
        builder.startDocument();
        int root = builder.startElement("list");

        int count = 1000;
        for (int i = 0; i < count; i++) {
            builder.startElement("item");
            builder.addAttribute("idx", String.valueOf(i));
            builder.addText("Value " + i);
            builder.endElement();
        }
        builder.endElement(); // list
        builder.endDocument();

        FlatNodeStore store = builder.build();

        assertThat(store.nodeCount()).isGreaterThan(count * 2);
        int firstItem = store.getFirstChild(root);
        assertThat(store.getLocalName(firstItem)).isEqualTo("item");

        int current = firstItem;
        int seen = 0;
        while (current != NodeStore.NULL_NODE) {
            seen++;
            current = store.getNextSibling(current);
        }
        assertThat(seen).isEqualTo(count);
    }

    @Test
    void testOffHeapMemorySegmentPayload() {
        String payload = "Off-heap payload test";
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(bytes.length);
            segment.copyFrom(MemorySegment.ofArray(bytes));

            // Setup FlatNodeStore with off-heap segment
            FlatNodeStoreBuilder builder = FlatNodeStore.builder();
            builder.setMemorySegment(segment);

            int doc = builder.startDocument();
            int elem = builder.startElement("test");
            int attr = builder.addAttribute("val", payload);
            builder.endElement();
            builder.endDocument();

            FlatNodeStore store = builder.build();

            assertThat(store.getMemorySegment()).isSameAs(segment);
            assertThat(store.getStringValue(attr)).isEqualTo(payload);
        }
    }

    @Test
    void testInvalidOperations() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        int doc = builder.startDocument();

        assertThatThrownBy(() -> builder.addAttribute("attr", "val"))
                .isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> builder.addNamespaceDeclaration(doc, "ns", "http://example.com"))
                .isInstanceOf(IllegalArgumentException.class);

        builder.startElement("root");
        builder.endElement();

        assertThatThrownBy(builder::endElement)
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void testNamespaceDeclarationsAndSoALayout() {
        // Document:
        // <root xmlns="http://example.com/default" xmlns:ns1="http://example.com/ns1">
        //   <child xmlns="http://example.com/child" xmlns:ns2="http://example.com/ns2">
        //     <grandchild/>
        //   </child>
        //   <undeclared xmlns=""/>
        // </root>
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);
        builder.startDocument();

        int root = builder.startElement("root");
        builder.addNamespaceDeclaration(root, "", "http://example.com/default");
        builder.addNamespaceDeclaration(root, "ns1", "http://example.com/ns1");

        int child = builder.startElement("child");
        builder.addNamespaceDeclaration(child, "", "http://example.com/child");
        builder.addNamespaceDeclaration(child, "ns2", "http://example.com/ns2");

        int grandchild = builder.startElement("grandchild");
        builder.endElement(); // grandchild
        builder.endElement(); // child

        int undeclared = builder.startElement("undeclared");
        builder.addNamespaceDeclaration(undeclared, "", "");
        builder.endElement(); // undeclared

        builder.endElement(); // root
        builder.endDocument();

        FlatNodeStore store = builder.build();

        // Check SoA structure
        assertThat(store.getNsPrefixCodes()).hasSize(5);
        assertThat(store.getNsUriCodes()).hasSize(5);

        assertThat(store.getNsDeclStart(root)).isEqualTo(0);
        assertThat(store.getNsDeclCount(root)).isEqualTo(2);

        assertThat(store.getNsDeclStart(child)).isEqualTo(2);
        assertThat(store.getNsDeclCount(child)).isEqualTo(2);

        assertThat(store.getNsDeclStart(grandchild)).isEqualTo(-1);
        assertThat(store.getNsDeclCount(grandchild)).isEqualTo(0);

        assertThat(store.getNsDeclStart(undeclared)).isEqualTo(4);
        assertThat(store.getNsDeclCount(undeclared)).isEqualTo(1);

        // Check in-scope namespace resolution
        Map<String, String> rootInScope = store.getInScopeNamespaces(root);
        assertThat(rootInScope).containsEntry("", "http://example.com/default")
                               .containsEntry("ns1", "http://example.com/ns1");

        Map<String, String> childInScope = store.getInScopeNamespaces(child);
        assertThat(childInScope).containsEntry("", "http://example.com/child")
                                .containsEntry("ns1", "http://example.com/ns1")
                                .containsEntry("ns2", "http://example.com/ns2");

        Map<String, String> grandchildInScope = store.getInScopeNamespaces(grandchild);
        assertThat(grandchildInScope).isEqualTo(childInScope);

        Map<String, String> undeclaredInScope = store.getInScopeNamespaces(undeclared);
        assertThat(undeclaredInScope).containsEntry("", "")
                                     .containsEntry("ns1", "http://example.com/ns1")
                                     .doesNotContainKey("ns2");
    }

    @Test
    void testNonConsecutiveNamespaceDeclarations() {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);
        builder.startDocument();

        int root = builder.startElement("root");
        builder.addNamespaceDeclaration(root, "ns1", "http://example.com/ns1");

        int child = builder.startElement("child");
        builder.addNamespaceDeclaration(child, "ns2", "http://example.com/ns2");

        // Non-consecutive: add another declaration to root after child was declared
        builder.addNamespaceDeclaration(root, "ns3", "http://example.com/ns3");

        builder.endElement(); // child
        builder.endElement(); // root
        builder.endDocument();

        FlatNodeStore store = builder.build();

        assertThat(store.getNsDeclCount(root)).isEqualTo(2);
        assertThat(store.getNsDeclCount(child)).isEqualTo(1);

        int rootStart = store.getNsDeclStart(root);
        assertThat(rootStart).isNotEqualTo(-1);
        int childStart = store.getNsDeclStart(child);
        assertThat(childStart).isNotEqualTo(-1);

        Map<String, String> rootInScope = store.getInScopeNamespaces(root);
        assertThat(rootInScope).containsEntry("ns1", "http://example.com/ns1")
                               .containsEntry("ns3", "http://example.com/ns3");

        Map<String, String> childInScope = store.getInScopeNamespaces(child);
        assertThat(childInScope).containsEntry("ns1", "http://example.com/ns1")
                                .containsEntry("ns2", "http://example.com/ns2")
                                .containsEntry("ns3", "http://example.com/ns3");
    }

    @Test
    void testEmptyNamespaceStorage() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("root");
        builder.addText("no namespaces");
        builder.endElement();
        builder.endDocument();

        FlatNodeStore store = builder.build();

        assertThat(store.getNsPrefixCodes()).isEmpty();
        assertThat(store.getNsUriCodes()).isEmpty();
        assertThat(store.getNsDeclStart(root)).isEqualTo(-1);
        assertThat(store.getNsDeclCount(root)).isEqualTo(0);
        assertThat(store.getInScopeNamespaces(root)).isEmpty();
    }
    @Test
    void testVirtualNamespaceNodesAccessors() throws IOException {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);
        builder.startDocument();
        int root = builder.startElement("root");
        builder.addNamespaceDeclaration(root, "", "http://example.com/default");
        builder.addNamespaceDeclaration(root, "pre", "http://example.com/pre");
        int attr = builder.addAttribute("id", "rootId");

        int child = builder.startElement("child");
        builder.endElement(); // child

        builder.endElement(); // root
        builder.endDocument();

        FlatNodeStore store = builder.build();

        List<Integer> nsNodes = new ArrayList<>();
        store.iterateNamespaces(root, (s, id) -> true, nsNodes::add);

        // Expect 3 namespaces: "", "pre", and standard "xml"
        assertThat(nsNodes).hasSize(3);

        boolean foundDefault = false;
        boolean foundPre = false;
        boolean foundXml = false;

        for (int nsId : nsNodes) {
            assertThat(FlatNodeStore.isVirtualNamespace(nsId)).isTrue();
            assertThat(store.getNodeKind(nsId)).isEqualTo(NodeKind.NAMESPACE);
            assertThat(store.getParent(nsId)).isEqualTo(root);
            assertThat(store.getFirstChild(nsId)).isEqualTo(NodeStore.NULL_NODE);
            assertThat(store.getNextSibling(nsId)).isEqualTo(NodeStore.NULL_NODE);
            assertThat(store.getPrevSibling(nsId)).isEqualTo(NodeStore.NULL_NODE);
            assertThat(store.getFirstAttribute(nsId)).isEqualTo(NodeStore.NULL_NODE);
            assertThat(store.getNextAttribute(nsId)).isEqualTo(NodeStore.NULL_NODE);
            assertThat(store.getPrefix(nsId)).isEmpty();
            assertThat(store.getUri(nsId)).isEmpty();
            assertThat(store.getBaseUri(nsId)).isNull();
            assertThat(store.getSubtreeEnd(nsId)).isEqualTo(nsId);
            assertThat(store.getQName(nsId)).isEqualTo(store.getLocalName(nsId));

            String local = store.getLocalName(nsId);
            String val = store.getStringValue(nsId);
            assertThat(store.getRawValue(nsId).toString()).isEqualTo(val);

            StringWriter sw = new StringWriter();
            store.writeStringValue(nsId, sw);
            assertThat(sw.toString()).isEqualTo(val);

            if (local.isEmpty()) {
                foundDefault = true;
                assertThat(val).isEqualTo("http://example.com/default");
            } else if ("pre".equals(local)) {
                foundPre = true;
                assertThat(val).isEqualTo("http://example.com/pre");
            } else if ("xml".equals(local)) {
                foundXml = true;
                assertThat(val).isEqualTo("http://www.w3.org/XML/1998/namespace");
            }
        }

        assertThat(foundDefault).isTrue();
        assertThat(foundPre).isTrue();
        assertThat(foundXml).isTrue();

        // Stable identity test
        List<Integer> secondCall = new ArrayList<>();
        store.iterateNamespaces(root, (s, id) -> true, secondCall::add);
        assertThat(secondCall).isEqualTo(nsNodes);
    }

    @Test
    void testVirtualNamespaceDocumentOrder() {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);
        builder.startDocument();
        int root = builder.startElement("root");
        builder.addNamespaceDeclaration(root, "pre", "http://example.com/pre");
        int attr = builder.addAttribute("id", "rootId");

        int child = builder.startElement("child");
        builder.addNamespaceDeclaration(child, "childNs", "http://example.com/child");
        builder.endElement(); // child

        builder.endElement(); // root
        builder.endDocument();

        FlatNodeStore store = builder.build();

        List<Integer> rootNs = new ArrayList<>();
        store.iterateNamespaces(root, (s, id) -> true, rootNs::add);

        List<Integer> childNs = new ArrayList<>();
        store.iterateNamespaces(child, (s, id) -> true, childNs::add);

        int rootNs0 = rootNs.get(0);
        int childNs0 = childNs.get(0);

        // Element precedes its namespace nodes
        assertThat(store.compareDocumentOrder(root, rootNs0)).isLessThan(0);
        assertThat(store.compareDocumentOrder(rootNs0, root)).isGreaterThan(0);

        // Namespace nodes precede attributes on the same element
        assertThat(store.compareDocumentOrder(rootNs0, attr)).isLessThan(0);
        assertThat(store.compareDocumentOrder(attr, rootNs0)).isGreaterThan(0);

        // Namespace nodes precede child element
        assertThat(store.compareDocumentOrder(rootNs0, child)).isLessThan(0);
        assertThat(store.compareDocumentOrder(child, rootNs0)).isGreaterThan(0);

        // Namespace nodes of parent precede namespace nodes of child
        assertThat(store.compareDocumentOrder(rootNs0, childNs0)).isLessThan(0);
        assertThat(store.compareDocumentOrder(childNs0, rootNs0)).isGreaterThan(0);

        // Same namespace node
        assertThat(store.compareDocumentOrder(rootNs0, rootNs0)).isEqualTo(0);
    }
}
