// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import de.lyca.dagny.runtime.error.SourceLocation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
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

    @Test
    void testDeepNestedNamespaceHierarchySoA() {
        // Hierarchy:
        // <root xmlns="http://ns.root" xmlns:a="http://ns.a" xmlns:b="http://ns.b">
        //   <sub1 xmlns="http://ns.sub1" xmlns:b="http://ns.b-overridden" xmlns:c="http://ns.c">
        //     <sub2 xmlns="" xmlns:d="http://ns.d">
        //       <sub3 xmlns="http://ns.sub3" xmlns:a="http://ns.a-redeclared">
        //         <leaf/>
        //       </sub3>
        //     </sub2>
        //   </sub1>
        // </root>
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);
        builder.startDocument();

        int root = builder.startElement("root");
        builder.addNamespaceDeclaration(root, "", "http://ns.root");
        builder.addNamespaceDeclaration(root, "a", "http://ns.a");
        builder.addNamespaceDeclaration(root, "b", "http://ns.b");

        int sub1 = builder.startElement("sub1");
        builder.addNamespaceDeclaration(sub1, "", "http://ns.sub1");
        builder.addNamespaceDeclaration(sub1, "b", "http://ns.b-overridden");
        builder.addNamespaceDeclaration(sub1, "c", "http://ns.c");

        int sub2 = builder.startElement("sub2");
        builder.addNamespaceDeclaration(sub2, "", ""); // undeclare default namespace
        builder.addNamespaceDeclaration(sub2, "d", "http://ns.d");

        int sub3 = builder.startElement("sub3");
        builder.addNamespaceDeclaration(sub3, "", "http://ns.sub3");
        builder.addNamespaceDeclaration(sub3, "a", "http://ns.a-redeclared");

        int leaf = builder.startElement("leaf");
        builder.endElement(); // leaf

        builder.endElement(); // sub3
        builder.endElement(); // sub2
        builder.endElement(); // sub1
        builder.endElement(); // root
        builder.endDocument();

        FlatNodeStore store = builder.build();

        // 1. Verify SoA storage counts
        assertThat(store.getNsDeclCount(root)).isEqualTo(3);
        assertThat(store.getNsDeclCount(sub1)).isEqualTo(3);
        assertThat(store.getNsDeclCount(sub2)).isEqualTo(2);
        assertThat(store.getNsDeclCount(sub3)).isEqualTo(2);
        assertThat(store.getNsDeclCount(leaf)).isEqualTo(0);
        assertThat(store.getNsDeclStart(leaf)).isEqualTo(-1);

        // 2. Verify in-scope namespaces at each level
        Map<String, String> rootNs = store.getInScopeNamespaces(root);
        assertThat(rootNs).containsEntry("", "http://ns.root")
                          .containsEntry("a", "http://ns.a")
                          .containsEntry("b", "http://ns.b");

        Map<String, String> sub1Ns = store.getInScopeNamespaces(sub1);
        assertThat(sub1Ns).containsEntry("", "http://ns.sub1")
                          .containsEntry("a", "http://ns.a")
                          .containsEntry("b", "http://ns.b-overridden")
                          .containsEntry("c", "http://ns.c");

        Map<String, String> sub2Ns = store.getInScopeNamespaces(sub2);
        assertThat(sub2Ns).containsEntry("", "")
                          .containsEntry("a", "http://ns.a")
                          .containsEntry("b", "http://ns.b-overridden")
                          .containsEntry("c", "http://ns.c")
                          .containsEntry("d", "http://ns.d");

        Map<String, String> sub3Ns = store.getInScopeNamespaces(sub3);
        assertThat(sub3Ns).containsEntry("", "http://ns.sub3")
                          .containsEntry("a", "http://ns.a-redeclared")
                          .containsEntry("b", "http://ns.b-overridden")
                          .containsEntry("c", "http://ns.c")
                          .containsEntry("d", "http://ns.d");

        Map<String, String> leafNs = store.getInScopeNamespaces(leaf);
        assertThat(leafNs).isEqualTo(sub3Ns);

        // 3. Verify virtual namespace nodes iteration at sub2 (undeclared default NS)
        List<Integer> sub2VirtualNs = new ArrayList<>();
        store.iterateNamespaces(sub2, (s, id) -> true, sub2VirtualNs::add);

        // Default namespace is undeclared (""), so it should NOT be yielded as a namespace node according to XPath data model!
        for (int vNs : sub2VirtualNs) {
            String prefix = store.getLocalName(vNs);
            assertThat(prefix).isNotEmpty(); // xml, a, b, c, d
            assertThat(store.getParent(vNs)).isEqualTo(sub2);
        }

        // 4. Verify virtual namespace nodes iteration at leaf
        List<Integer> leafVirtualNs = new ArrayList<>();
        store.iterateNamespaces(leaf, (s, id) -> true, leafVirtualNs::add);

        boolean hasDefaultNs = false;
        for (int vNs : leafVirtualNs) {
            String prefix = store.getLocalName(vNs);
            if (prefix.isEmpty()) {
                hasDefaultNs = true;
                assertThat(store.getStringValue(vNs)).isEqualTo("http://ns.sub3");
            }
            assertThat(store.getParent(vNs)).isEqualTo(leaf);
        }
        assertThat(hasDefaultNs).isTrue();

        // 5. Document order between ancestor element, descendant element, and their respective namespace nodes
        int sub1FirstNs = sub1VirtualNs(store, sub1);
        int leafFirstNs = leafVirtualNs.get(0);
        assertThat(store.compareDocumentOrder(sub1, sub1FirstNs)).isLessThan(0);
        assertThat(store.compareDocumentOrder(sub1FirstNs, sub2)).isLessThan(0);
        assertThat(store.compareDocumentOrder(sub2, leafFirstNs)).isLessThan(0);
    }

    @Test
    void testSourceLocationsDisabledByDefault() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.setDocumentUri("file:///example.xml");
        int doc = builder.startDocument();
        int root = builder.startElement("root");
        builder.addAttribute("attr", "val");
        builder.endElement();
        builder.endDocument();

        FlatNodeStore store = builder.build();
        assertThat(store.hasSourceLocations()).isFalse();
        assertThat(store.getLineNumbers()).isNull();
        assertThat(store.getColumnNumbers()).isNull();
        assertThat(store.getLineNumber(root)).isEqualTo(-1);
        assertThat(store.getColumnNumber(root)).isEqualTo(-1);

        SourceLocation loc = store.getSourceLocation(root);
        assertThat(loc.line()).isEqualTo(-1);
        assertThat(loc.column()).isEqualTo(-1);
        assertThat(loc.moduleUri()).isEqualTo("file:///example.xml");
    }

    @Test
    void testSourceLocationsTrackingEnabled() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder()
                .trackSourceLocations(true)
                .setDocumentUri("file:///test.xsl");

        assertThat(builder.isTrackingSourceLocations()).isTrue();

        int doc = builder.startDocument();
        int root = builder.startElement("stylesheet", 2, 5);
        builder.addNamespaceDeclaration(root, "xsl", "http://www.w3.org/1999/XSL/Transform");
        int attr = builder.addAttribute("version", "3.0", 2, 25);

        int tmpl = builder.startElement("template", 10, 3);
        int matchAttr = builder.addAttribute("match", "/", 10, 18);
        int text = builder.addText("Hello World", 11, 7);
        int comment = builder.addComment("note", 12, 5);
        int pi = builder.addProcessingInstruction("target", "data", 13, 2);
        builder.endElement(); // template

        builder.endElement(); // stylesheet
        builder.endDocument();

        FlatNodeStore store = builder.build();

        assertThat(store.hasSourceLocations()).isTrue();
        assertThat(store.getLineNumbers()).isNotNull().hasSize(store.nodeCount());
        assertThat(store.getColumnNumbers()).isNotNull().hasSize(store.nodeCount());

        // Check document node
        assertThat(store.getLineNumber(doc)).isEqualTo(1);
        assertThat(store.getColumnNumber(doc)).isEqualTo(1);

        // Check root element
        assertThat(store.getLineNumber(root)).isEqualTo(2);
        assertThat(store.getColumnNumber(root)).isEqualTo(5);
        assertThat(store.getSourceLocation(root)).isEqualTo(SourceLocation.of("file:///test.xsl", 2, 5));

        // Check attribute
        assertThat(store.getLineNumber(attr)).isEqualTo(2);
        assertThat(store.getColumnNumber(attr)).isEqualTo(25);
        assertThat(store.getSourceLocation(attr)).isEqualTo(SourceLocation.of("file:///test.xsl", 2, 25));

        // Check template element
        assertThat(store.getLineNumber(tmpl)).isEqualTo(10);
        assertThat(store.getColumnNumber(tmpl)).isEqualTo(3);
        assertThat(store.getSourceLocation(tmpl)).isEqualTo(SourceLocation.of("file:///test.xsl", 10, 3));

        // Check template attribute
        assertThat(store.getLineNumber(matchAttr)).isEqualTo(10);
        assertThat(store.getColumnNumber(matchAttr)).isEqualTo(18);

        // Check text
        assertThat(store.getLineNumber(text)).isEqualTo(11);
        assertThat(store.getColumnNumber(text)).isEqualTo(7);
        assertThat(store.getSourceLocation(text)).isEqualTo(SourceLocation.of("file:///test.xsl", 11, 7));

        // Check comment
        assertThat(store.getLineNumber(comment)).isEqualTo(12);
        assertThat(store.getColumnNumber(comment)).isEqualTo(5);
        assertThat(store.getSourceLocation(comment)).isEqualTo(SourceLocation.of("file:///test.xsl", 12, 5));

        // Check PI
        assertThat(store.getLineNumber(pi)).isEqualTo(13);
        assertThat(store.getColumnNumber(pi)).isEqualTo(2);
        assertThat(store.getSourceLocation(pi)).isEqualTo(SourceLocation.of("file:///test.xsl", 13, 2));

        // Check virtual namespace inherits location from element
        List<Integer> nsList = new ArrayList<>();
        store.iterateNamespaces(root, (s, id) -> true, nsList::add);
        for (int nsId : nsList) {
            assertThat(store.getLineNumber(nsId)).isEqualTo(2);
            assertThat(store.getColumnNumber(nsId)).isEqualTo(5);
            assertThat(store.getSourceLocation(nsId)).isEqualTo(SourceLocation.of("file:///test.xsl", 2, 5));
        }

        // Check invalid node ID
        assertThat(store.getLineNumber(-1)).isEqualTo(-1);
        assertThat(store.getSourceLocation(-1)).isEqualTo(SourceLocation.UNKNOWN);
        assertThat(store.getSourceLocation(9999)).isEqualTo(SourceLocation.UNKNOWN);
    }

    @Test
    void testSourceLocationTrackingWithCapacityExpansion() {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(NamePool.getDefault(), 16);
        builder.trackSourceLocations(true);
        builder.setDocumentUri("file:///large.xml");

        builder.startDocument();
        int root = builder.startElement("items", 1, 1);

        int count = 500;
        for (int i = 0; i < count; i++) {
            int line = 2 + i;
            int elem = builder.startElement("item", line, 5);
            builder.addAttribute("id", String.valueOf(i), line, 15);
            builder.addText("val", line, 25);
            builder.endElement();
        }
        builder.endElement();
        builder.endDocument();

        FlatNodeStore store = builder.build();
        assertThat(store.hasSourceLocations()).isTrue();
        assertThat(store.getLineNumbers()).hasSize(store.nodeCount());

        int current = store.getFirstChild(root);
        int idx = 0;
        while (current != NodeStore.NULL_NODE) {
            int line = 2 + idx;
            assertThat(store.getLineNumber(current)).isEqualTo(line);
            assertThat(store.getColumnNumber(current)).isEqualTo(5);
            assertThat(store.getSourceLocation(current)).isEqualTo(SourceLocation.of("file:///large.xml", line, 5));

            int attr = store.getFirstAttribute(current);
            assertThat(store.getLineNumber(attr)).isEqualTo(line);
            assertThat(store.getColumnNumber(attr)).isEqualTo(15);

            int text = store.getFirstChild(current);
            assertThat(store.getLineNumber(text)).isEqualTo(line);
            assertThat(store.getColumnNumber(text)).isEqualTo(25);

            idx++;
            current = store.getNextSibling(current);
        }
        assertThat(idx).isEqualTo(count);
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

    private static int sub1VirtualNs(FlatNodeStore store, int elem) {
        List<Integer> list = new ArrayList<>();
        store.iterateNamespaces(elem, (s, id) -> true, list::add);
        return list.get(0);
    }
}
