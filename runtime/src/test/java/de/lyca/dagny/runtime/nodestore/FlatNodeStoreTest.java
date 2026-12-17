// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
    void testEmptyElementsTopology() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("root");
        int e1 = builder.startElement("e1");
        builder.endElement(); // e1 empty
        int e2 = builder.startElement("e2");
        builder.endElement(); // e2 empty
        int e3 = builder.startElement("e3");
        builder.endElement(); // e3 empty
        builder.endElement(); // root
        builder.endDocument();

        FlatNodeStore store = builder.build();

        assertThat(store.getFirstChild(e1)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getFirstAttribute(e1)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getSubtreeEnd(e1)).isEqualTo(e1);
        assertThat(store.getNextSibling(e1)).isEqualTo(e2);
        assertThat(store.getPrevSibling(e1)).isEqualTo(NodeStore.NULL_NODE);

        assertThat(store.getFirstChild(e2)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getSubtreeEnd(e2)).isEqualTo(e2);
        assertThat(store.getNextSibling(e2)).isEqualTo(e3);
        assertThat(store.getPrevSibling(e2)).isEqualTo(e1);

        assertThat(store.getFirstChild(e3)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getSubtreeEnd(e3)).isEqualTo(e3);
        assertThat(store.getNextSibling(e3)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getPrevSibling(e3)).isEqualTo(e2);
    }

    @Test
    void testElementsWithOnlyAttributesTopology() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("root");

        int elem1 = builder.startElement("elem1");
        int a1 = builder.addAttribute("a", "1");
        int b1 = builder.addAttribute("b", "2");
        int c1 = builder.addAttribute("c", "3");
        builder.endElement(); // elem1 has only attributes, no child nodes

        int elem2 = builder.startElement("elem2");
        int a2 = builder.addAttribute("x", "9");
        builder.endElement(); // elem2 has only 1 attribute

        int elem3 = builder.startElement("elem3");
        builder.endElement(); // elem3 has neither

        builder.endElement(); // root
        builder.endDocument();

        FlatNodeStore store = builder.build();

        // elem1 checks
        assertThat(store.getFirstAttribute(elem1)).isEqualTo(a1);
        assertThat(store.getNextAttribute(a1)).isEqualTo(b1);
        assertThat(store.getNextAttribute(b1)).isEqualTo(c1);
        assertThat(store.getNextAttribute(c1)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getFirstChild(elem1)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getSubtreeEnd(elem1)).isEqualTo(c1);

        // elem1 -> elem2 sibling derivation
        assertThat(store.getNextSibling(elem1)).isEqualTo(elem2);
        assertThat(store.getPrevSibling(elem2)).isEqualTo(elem1);

        // elem2 checks
        assertThat(store.getFirstAttribute(elem2)).isEqualTo(a2);
        assertThat(store.getNextAttribute(a2)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getFirstChild(elem2)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getSubtreeEnd(elem2)).isEqualTo(a2);
        assertThat(store.getNextSibling(elem2)).isEqualTo(elem3);
        assertThat(store.getPrevSibling(elem3)).isEqualTo(elem2);

        // Attribute prevSibling / nextSibling invariants
        assertThat(store.getPrevSibling(a1)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getNextSibling(a1)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getPrevSibling(b1)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(store.getNextSibling(b1)).isEqualTo(NodeStore.NULL_NODE);
    }

    @Test
    void testDocumentLevelCommentsAndProcessingInstructions() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        int doc = builder.startDocument();
        int c1 = builder.addComment("top comment 1");
        int pi1 = builder.addProcessingInstruction("target1", "pi data 1");
        int root = builder.startElement("root");
        int child = builder.startElement("child");
        builder.endElement(); // child
        builder.endElement(); // root
        int c2 = builder.addComment("trailing comment");
        int pi2 = builder.addProcessingInstruction("target2", "pi data 2");
        builder.endDocument();

        FlatNodeStore store = builder.build();

        assertThat(store.getDocumentNode()).isEqualTo(doc);
        assertThat(store.getFirstChild(doc)).isEqualTo(c1);

        // Top level sibling navigation: c1 -> pi1 -> root -> c2 -> pi2
        assertThat(store.getNextSibling(c1)).isEqualTo(pi1);
        assertThat(store.getNextSibling(pi1)).isEqualTo(root);
        assertThat(store.getNextSibling(root)).isEqualTo(c2);
        assertThat(store.getNextSibling(c2)).isEqualTo(pi2);
        assertThat(store.getNextSibling(pi2)).isEqualTo(NodeStore.NULL_NODE);

        // Top level reverse sibling navigation
        assertThat(store.getPrevSibling(pi2)).isEqualTo(c2);
        assertThat(store.getPrevSibling(c2)).isEqualTo(root);
        assertThat(store.getPrevSibling(root)).isEqualTo(pi1);
        assertThat(store.getPrevSibling(pi1)).isEqualTo(c1);
        assertThat(store.getPrevSibling(c1)).isEqualTo(NodeStore.NULL_NODE);

        // Subtree ends
        assertThat(store.getSubtreeEnd(root)).isEqualTo(child);
        assertThat(store.getSubtreeEnd(doc)).isEqualTo(pi2);

        // Document order
        assertThat(store.compareDocumentOrder(doc, c1)).isNegative();
        assertThat(store.compareDocumentOrder(c1, pi1)).isNegative();
        assertThat(store.compareDocumentOrder(pi1, root)).isNegative();
        assertThat(store.compareDocumentOrder(root, child)).isNegative();
        assertThat(store.compareDocumentOrder(child, c2)).isNegative();
        assertThat(store.compareDocumentOrder(c2, pi2)).isNegative();
    }

    @Test
    void testDeepTreeHierarchyTopology() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        int doc = builder.startDocument();

        int depth = 50;
        int[] elementIds = new int[depth];
        for (int i = 0; i < depth; i++) {
            elementIds[i] = builder.startElement("level" + i);
            builder.addAttribute("d", String.valueOf(i));
        }
        int text = builder.addText("deep leaf text");
        for (int i = depth - 1; i >= 0; i--) {
            builder.endElement();
        }
        builder.endDocument();

        FlatNodeStore store = builder.build();

        assertThat(store.getDocumentNode()).isEqualTo(doc);
        assertThat(store.getFirstChild(doc)).isEqualTo(elementIds[0]);

        for (int i = 0; i < depth; i++) {
            int current = elementIds[i];
            assertThat(store.getSubtreeEnd(current)).isEqualTo(text);
            if (i < depth - 1) {
                assertThat(store.getFirstChild(current)).isEqualTo(elementIds[i + 1]);
                assertThat(store.getParent(elementIds[i + 1])).isEqualTo(current);
            } else {
                assertThat(store.getFirstChild(current)).isEqualTo(text);
                assertThat(store.getParent(text)).isEqualTo(current);
            }
            assertThat(store.getNextSibling(current)).isEqualTo(NodeStore.NULL_NODE);
            assertThat(store.getPrevSibling(current)).isEqualTo(NodeStore.NULL_NODE);
        }

        assertThat(store.getStringValue(elementIds[0])).isEqualTo("deep leaf text");
    }

    @Test
    void testMonotonicTextOffsetAndStringDerivations() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("root");
        int a1 = builder.addAttribute("a1", "val1");
        int emptyElem = builder.startElement("empty");
        builder.endElement();
        int textElem = builder.startElement("content");
        int t1 = builder.addText("chunk-");
        int t2 = builder.addText("merged"); // merged into t1
        builder.endElement();
        int comment = builder.addComment("comment-val");
        int pi = builder.addProcessingInstruction("target", "pi-val");
        builder.endElement(); // root
        builder.endDocument();

        FlatNodeStore store = builder.build();

        // Verify string value and raw value lengths
        assertThat(store.getRawValue(a1).toString()).isEqualTo("val1");
        assertThat(store.getStringValue(a1)).isEqualTo("val1");

        assertThat(store.getRawValue(emptyElem).length()).isEqualTo(0);
        assertThat(store.getStringValue(emptyElem)).isEmpty();

        assertThat(store.getRawValue(t1).toString()).isEqualTo("chunk-merged");
        assertThat(store.getStringValue(t1)).isEqualTo("chunk-merged");
        assertThat(store.getStringValue(textElem)).isEqualTo("chunk-merged");

        assertThat(store.getRawValue(comment).toString()).isEqualTo("comment-val");
        assertThat(store.getStringValue(comment)).isEqualTo("comment-val");
        assertThat(store.getRawValue(pi).toString()).isEqualTo("pi-val");
        assertThat(store.getStringValue(pi)).isEqualTo("pi-val");

        // String value of root concatenates descendants text
        assertThat(store.getStringValue(root)).isEqualTo("chunk-merged");
    }

    @Test
    void testSingleRootNodeLightweightStores() {
        NamePool pool = NamePool.getDefault();
        FlatNodeStore textStore = FlatNodeStore.singleRootNode(pool, NodeKind.TEXT, NamePool.NULL_NAME, "hello");
        assertThat(textStore.nodeCount()).isEqualTo(1);
        assertThat(textStore.getDocumentNode()).isEqualTo(-1);
        assertThat(textStore.getNodeKind(0)).isEqualTo(NodeKind.TEXT);
        assertThat(textStore.getNameCode(0)).isEqualTo(NamePool.NULL_NAME);
        assertThat(textStore.getStringValue(0)).isEqualTo("hello");
        assertThat(textStore.getParent(0)).isEqualTo(NodeStore.NULL_NODE);
        assertThat(textStore.getFirstChild(0)).isEqualTo(NodeStore.NULL_NODE);

        int attrCode = pool.allocate("p", "urn:example", "attr");
        FlatNodeStore attrStore = FlatNodeStore.singleRootNode(pool, NodeKind.ATTRIBUTE, attrCode, "");
        assertThat(attrStore.getNodeKind(0)).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(attrStore.getLocalName(0)).isEqualTo("attr");
        assertThat(attrStore.getUri(0)).isEqualTo("urn:example");
        assertThat(attrStore.getStringValue(0)).isEmpty();
    }

    @Test
    void testSparseEmptyNamespaceArraysAndImplicitXmlNamespace() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("root");
        int child = builder.startElement("child");
        builder.addText("body");
        builder.endElement();
        builder.endElement();
        builder.endDocument();

        FlatNodeStore store = builder.build();

        assertThat(store.getNsDeclStart()).isEmpty();
        assertThat(store.getNsDeclCount()).isEmpty();
        assertThat(store.getNsPrefixCodes()).isEmpty();
        assertThat(store.getNsUriCodes()).isEmpty();

        assertThat(store.getNsDeclStart(root)).isEqualTo(-1);
        assertThat(store.getNsDeclCount(root)).isEqualTo(0);
        assertThat(store.getNsDeclStart(child)).isEqualTo(-1);
        assertThat(store.getNsDeclCount(child)).isEqualTo(0);
        assertThat(store.hasDeclaredNamespaces(root)).isFalse();
        assertThat(store.lookupNamespaceUri(child, "foo")).isNull();
        assertThat(store.getInScopeNamespaces(child)).isEmpty();

        List<String> virtualNs = new ArrayList<>();
        store.iterateNamespaces(child, nsId -> virtualNs.add(store.getLocalName(nsId) + "=" + store.getStringValue(nsId)));
        assertThat(virtualNs).containsExactly("xml=http://www.w3.org/XML/1998/namespace");
    }

    @Test
    void testBuilderCannotBeReusedAfterBuildAndHighUtilizationAdoptsArrays() {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(new NamePool(), 256);
        builder.startDocument();
        int root = builder.startElement("root");
        // 2 + 100*2 = 202 nodes in capacity 256 (>= 2/3 utilization -> adopts arrays without trim copy)
        for (int i = 0; i < 100; i++) {
            builder.startElement("item");
            builder.addText("value-" + i);
            builder.endElement();
        }
        builder.endElement();
        builder.endDocument();

        FlatNodeStore store = builder.build();
        assertThat(store.nodeCount()).isEqualTo(202);
        assertThat(store.getLocalName(root)).isEqualTo("root");
        assertThat(store.getStringValue(store.nodeCount() - 1)).isEqualTo("value-99");
        assertThatThrownBy(() -> store.getNodeKind(store.nodeCount()))
                .isInstanceOf(IndexOutOfBoundsException.class);

        assertThatThrownBy(builder::build).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> builder.startElement("extra")).isInstanceOf(IllegalStateException.class);
    }
}
