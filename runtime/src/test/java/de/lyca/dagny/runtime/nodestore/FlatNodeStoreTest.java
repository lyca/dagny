package de.lyca.dagny.runtime.nodestore;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;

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
        builder.startDocument();

        assertThatThrownBy(() -> builder.addAttribute("attr", "val"))
                .isInstanceOf(IllegalStateException.class);

        builder.startElement("root");
        builder.endElement();

        assertThatThrownBy(builder::endElement)
                .isInstanceOf(IllegalStateException.class);
    }
}
