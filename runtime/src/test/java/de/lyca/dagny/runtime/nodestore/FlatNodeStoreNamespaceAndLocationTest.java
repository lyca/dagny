// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import de.lyca.dagny.runtime.error.SourceLocation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FlatNodeStoreNamespaceAndLocationTest {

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

    private static int sub1VirtualNs(FlatNodeStore store, int elem) {
        List<Integer> list = new ArrayList<>();
        store.iterateNamespaces(elem, (s, id) -> true, list::add);
        return list.get(0);
    }
}
