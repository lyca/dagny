// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.collation.HtmlAsciiCaseInsensitiveCollation;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DeepEqualTest {

    private static final StringValue CASE_INSENSITIVE = StringValue.of(HtmlAsciiCaseInsensitiveCollation.URI);

    @Test
    void testNamespaceNodePrefixAndUriComparison() {
        NamePool pool1 = new NamePool();
        FlatNodeStore s1 = buildDocWithNamespaces(pool1, Map.of("", "urn:x", "a", "urn:x", "A", "urn:x"));
        Map<String, Integer> ns1 = collectNamespaces(s1, s1.getDocumentElement());

        NamePool pool2 = new NamePool();
        FlatNodeStore s2 = buildDocWithNamespaces(pool2, Map.of("", "urn:x", "a", "urn:x", "b", "urn:x", "c", "urn:y", "u", "urn:X"));
        // Freeze pool2 before lazily materializing virtual namespace nodes
        pool2.freeze();
        Map<String, Integer> ns2 = collectNamespaces(s2, s2.getDocumentElement());

        // Same prefix, same URI -> true
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(s1, ns1.get("a")), NodeItem.of(s2, ns2.get("a"))))
                .isEqualTo(BooleanValue.TRUE);
        // Both default namespace, same URI -> true
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(s1, ns1.get("")), NodeItem.of(s2, ns2.get(""))))
                .isEqualTo(BooleanValue.TRUE);
        // Different prefixes, same URI -> false
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(s1, ns1.get("a")), NodeItem.of(s2, ns2.get("b"))))
                .isEqualTo(BooleanValue.FALSE);
        // Default namespace vs named prefix, same URI -> false
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(s1, ns1.get("")), NodeItem.of(s2, ns2.get("a"))))
                .isEqualTo(BooleanValue.FALSE);
        // Same prefix, different URI -> false
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(s1, ns1.get("a")), NodeItem.of(s2, ns2.get("c"))))
                .isEqualTo(BooleanValue.FALSE);

        // Collation applies to URI string value, NOT to prefix (node name)
        FlatNodeStore upperUriSamePrefix = FlatNodeStore.singleRootNode(
                pool1, NodeKind.NAMESPACE, pool1.allocate("", "", "a"), "urn:X");
        assertThat(BuiltInFunctions.deepEqual(
                NodeItem.of(s1, ns1.get("a")), NodeItem.of(upperUriSamePrefix, 0)))
                .isEqualTo(BooleanValue.FALSE);
        assertThat(BuiltInFunctions.deepEqual(
                NodeItem.of(s1, ns1.get("a")), NodeItem.of(upperUriSamePrefix, 0), CASE_INSENSITIVE))
                .isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(
                NodeItem.of(s1, ns1.get("A")), NodeItem.of(s2, ns2.get("a")), CASE_INSENSITIVE))
                .isEqualTo(BooleanValue.FALSE);
    }

    @Test
    void testNamespaceNodesStandaloneAndOffHeap() {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder fb = new FlatNodeStoreBuilder(pool);
        int standaloneA = fb.addRootNamespace("a", "urn:x");
        FlatNodeStore standaloneStore = fb.build();

        FlatNodeStoreBuilder fbDef = new FlatNodeStoreBuilder(pool);
        int standaloneDef = fbDef.addRootNamespace("", "urn:x");
        FlatNodeStore standaloneDefStore = fbDef.build();

        MemorySegmentNodeStoreBuilder mb = new MemorySegmentNodeStoreBuilder(pool);
        mb.startDocument();
        int root = mb.startElement("root");
        mb.addNamespaceDeclaration(root, "a", "urn:x");
        mb.addNamespaceDeclaration(root, "b", "urn:x");
        mb.addNamespaceDeclaration(root, "", "urn:x");
        mb.endElement();
        mb.endDocument();

        try (MemorySegmentNodeStore offHeap = mb.build()) {
            Map<String, Integer> offHeapNs = collectNamespaces(offHeap, offHeap.getDocumentElement());
            assertThat(BuiltInFunctions.deepEqual(
                    NodeItem.of(standaloneStore, standaloneA), NodeItem.of(offHeap, offHeapNs.get("a"))))
                    .isEqualTo(BooleanValue.TRUE);
            assertThat(BuiltInFunctions.deepEqual(
                    NodeItem.of(standaloneStore, standaloneA), NodeItem.of(offHeap, offHeapNs.get("b"))))
                    .isEqualTo(BooleanValue.FALSE);
            assertThat(BuiltInFunctions.deepEqual(
                    NodeItem.of(standaloneDefStore, standaloneDef), NodeItem.of(offHeap, offHeapNs.get(""))))
                    .isEqualTo(BooleanValue.TRUE);
            assertThat(BuiltInFunctions.deepEqual(
                    NodeItem.of(standaloneDefStore, standaloneDef), NodeItem.of(offHeap, offHeapNs.get("a"))))
                    .isEqualTo(BooleanValue.FALSE);
        }
    }

    @Test
    void testAttributesZeroOneSmallAndLarge() {
        NamePool shared = new NamePool();
        NamePool separate = new NamePool();

        // 0 attributes
        FlatNodeStore zero1 = buildElementWithAttrs(shared, new String[0][]);
        FlatNodeStore zero2 = buildElementWithAttrs(shared, new String[0][]);
        FlatNodeStore one1 = buildElementWithAttrs(shared, new String[][] {{"p1", "urn:1", "id", "Val"}});
        FlatNodeStore one2 = buildElementWithAttrs(shared, new String[][] {{"p2", "urn:1", "id", "Val"}});
        FlatNodeStore oneUpper = buildElementWithAttrs(shared, new String[][] {{"p2", "urn:1", "id", "VAL"}});
        FlatNodeStore oneDiffNs = buildElementWithAttrs(shared, new String[][] {{"p2", "urn:2", "id", "Val"}});

        assertThat(BuiltInFunctions.deepEqual(docElem(zero1), docElem(zero2))).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(docElem(zero1), docElem(one1))).isEqualTo(BooleanValue.FALSE);
        assertThat(BuiltInFunctions.deepEqual(docElem(one1), docElem(one2))).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(docElem(one1), docElem(oneDiffNs))).isEqualTo(BooleanValue.FALSE);
        assertThat(BuiltInFunctions.deepEqual(docElem(one1), docElem(oneUpper))).isEqualTo(BooleanValue.FALSE);
        assertThat(BuiltInFunctions.deepEqual(docElem(one1), docElem(oneUpper), CASE_INSENSITIVE))
                .isEqualTo(BooleanValue.TRUE);

        // 5 attributes (linear path <= 8): different order, same local names in different namespaces
        String[][] fiveA = {
                {"", "", "x", "plain"},
                {"a", "urn:ns1", "x", "Ns1Val"},
                {"b", "urn:ns2", "x", "Ns2Val"},
                {"", "", "k1", "v1"},
                {"", "", "k2", "v2"}
        };
        String[][] fiveB = {
                {"", "", "k2", "v2"},
                {"q2", "urn:ns2", "x", "Ns2Val"},
                {"", "", "x", "plain"},
                {"", "", "k1", "v1"},
                {"q1", "urn:ns1", "x", "Ns1Val"}
        };
        String[][] fiveUpper = {
                {"", "", "k2", "V2"},
                {"q2", "urn:ns2", "x", "ns2val"},
                {"", "", "x", "PLAIN"},
                {"", "", "k1", "V1"},
                {"q1", "urn:ns1", "x", "NS1VAL"}
        };
        String[][] fiveMismatch = {
                {"", "", "k2", "v2"},
                {"q2", "urn:ns2", "x", "WRONG"},
                {"", "", "x", "plain"},
                {"", "", "k1", "v1"},
                {"q1", "urn:ns1", "x", "Ns1Val"}
        };

        assertThat(BuiltInFunctions.deepEqual(
                docElem(buildElementWithAttrs(shared, fiveA)),
                docElem(buildElementWithAttrs(shared, fiveB)))).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(
                docElem(buildElementWithAttrs(shared, fiveA)),
                docElem(buildElementWithAttrs(separate, fiveB)))).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(
                docElem(buildElementWithAttrs(shared, fiveA)),
                docElem(buildElementWithAttrs(separate, fiveUpper)), CASE_INSENSITIVE)).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(
                docElem(buildElementWithAttrs(shared, fiveA)),
                docElem(buildElementWithAttrs(shared, fiveMismatch)))).isEqualTo(BooleanValue.FALSE);

        // 20 attributes (HashMap path > 8): reversed order, same pool & separate pool & collation
        String[][] twentyA = new String[20][];
        String[][] twentyB = new String[20][];
        String[][] twentyUpper = new String[20][];
        for (int i = 0; i < 20; i++) {
            String ns = (i == 0 || (i >= 4 && i % 3 == 0)) ? "" : ("urn:attr:" + (i % 4));
            String pA = ns.isEmpty() ? "" : ("pa" + (i % 4));
            String pB = ns.isEmpty() ? "" : ("pb" + (i % 4));
            String local = (i < 4) ? "shared" : ("a" + i);
            twentyA[i] = new String[] {pA, ns, local, "Val" + i};
            twentyB[19 - i] = new String[] {pB, ns, local, "Val" + i};
            twentyUpper[19 - i] = new String[] {pB, ns, local, "VAL" + i};
        }
        assertThat(BuiltInFunctions.deepEqual(
                docElem(buildElementWithAttrs(shared, twentyA)),
                docElem(buildElementWithAttrs(shared, twentyB)))).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(
                docElem(buildElementWithAttrs(shared, twentyA)),
                docElem(buildElementWithAttrs(separate, twentyB)))).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(
                docElem(buildElementWithAttrs(shared, twentyA)),
                docElem(buildElementWithAttrs(separate, twentyUpper)), CASE_INSENSITIVE)).isEqualTo(BooleanValue.TRUE);

        twentyB[0] = new String[] {twentyB[0][0], twentyB[0][1], twentyB[0][2], "DIFF"};
        assertThat(BuiltInFunctions.deepEqual(
                docElem(buildElementWithAttrs(shared, twentyA)),
                docElem(buildElementWithAttrs(shared, twentyB)))).isEqualTo(BooleanValue.FALSE);
        assertThat(BuiltInFunctions.deepEqual(
                docElem(buildElementWithAttrs(shared, twentyA)),
                docElem(buildElementWithAttrs(separate, twentyB)))).isEqualTo(BooleanValue.FALSE);
    }

    @Test
    void testDeepNestedTreesAreStackSafe() {
        NamePool pool = new NamePool();
        int depth = 15_000;

        FlatNodeStore chainA = buildDeepChain(pool, depth, "leaf", false);
        FlatNodeStore chainB = buildDeepChain(pool, depth, "leaf", false);
        FlatNodeStore chainDiff = buildDeepChain(pool, depth, "different", false);

        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(chainA, 0), NodeItem.of(chainB, 0)))
                .isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(chainA, 0), NodeItem.of(chainDiff, 0)))
                .isEqualTo(BooleanValue.FALSE);

        // Branching tree at depth 10_000 exercises int[] stack growth (siblings at every level)
        int branchDepth = 10_000;
        FlatNodeStore branchA = buildDeepChain(pool, branchDepth, "leaf", true);
        FlatNodeStore branchB = buildDeepChain(pool, branchDepth, "leaf", true);
        FlatNodeStore branchDiff = buildDeepChain(pool, branchDepth, "other", true);

        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(branchA, 0), NodeItem.of(branchB, 0)))
                .isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(branchA, 0), NodeItem.of(branchDiff, 0)))
                .isEqualTo(BooleanValue.FALSE);
    }

    @Test
    void testCommentsProcessingInstructionsAndTextSemantics() {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder b1 = new FlatNodeStoreBuilder(pool);
        b1.startDocument();
        b1.addComment("ignored doc comment");
        b1.startElement("root");
        b1.addProcessingInstruction("pi", "ignored");
        b1.addText("hello");
        b1.addComment("ignored child comment");
        b1.startElement("c");
        b1.endElement();
        b1.endElement();
        b1.endDocument();
        FlatNodeStore d1 = b1.build();

        FlatNodeStoreBuilder b2 = new FlatNodeStoreBuilder(pool);
        b2.startDocument();
        b2.startElement("root");
        b2.addText("hello");
        b2.startElement("c");
        b2.endElement();
        b2.endElement();
        b2.endDocument();
        FlatNodeStore d2 = b2.build();

        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(d1, 0), NodeItem.of(d2, 0))).isEqualTo(BooleanValue.TRUE);
        // Document vs Element is never deep-equal
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(d1, 0), docElem(d2))).isEqualTo(BooleanValue.FALSE);

        // Standalone PI: target exact, value uses collation
        FlatNodeStore pi1 = FlatNodeStore.singleRootNode(pool, NodeKind.PROCESSING_INSTRUCTION, pool.allocate("target"), "Data");
        FlatNodeStore pi2 = FlatNodeStore.singleRootNode(pool, NodeKind.PROCESSING_INSTRUCTION, pool.allocate("target"), "DATA");
        FlatNodeStore piDiffTarget = FlatNodeStore.singleRootNode(pool, NodeKind.PROCESSING_INSTRUCTION, pool.allocate("TARGET"), "Data");
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(pi1, 0), NodeItem.of(pi2, 0))).isEqualTo(BooleanValue.FALSE);
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(pi1, 0), NodeItem.of(pi2, 0), CASE_INSENSITIVE))
                .isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(NodeItem.of(pi1, 0), NodeItem.of(piDiffTarget, 0), CASE_INSENSITIVE))
                .isEqualTo(BooleanValue.FALSE);
    }

    private static NodeItem docElem(NodeStore store) {
        return NodeItem.of(store, store.getDocumentElement());
    }

    private static FlatNodeStore buildDocWithNamespaces(NamePool pool, Map<String, String> namespaces) {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);
        builder.startDocument();
        int root = builder.startElement("root");
        for (Map.Entry<String, String> entry : namespaces.entrySet()) {
            builder.addNamespaceDeclaration(root, entry.getKey(), entry.getValue());
        }
        builder.endElement();
        builder.endDocument();
        return builder.build();
    }

    private static Map<String, Integer> collectNamespaces(NodeStore store, int elemId) {
        Map<String, Integer> result = new HashMap<>();
        store.iterateNamespaces(elemId, id -> result.put(store.getLocalName(id), id));
        return result;
    }

    private static FlatNodeStore buildElementWithAttrs(NamePool pool, String[][] attrs) {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);
        builder.startDocument();
        builder.startElement("e");
        for (String[] a : attrs) {
            builder.addAttribute(a[0], a[1], a[2], a[3]);
        }
        builder.endElement();
        builder.endDocument();
        return builder.build();
    }

    private static FlatNodeStore buildDeepChain(NamePool pool, int depth, String leafText, boolean addSiblings) {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);
        builder.startDocument();
        for (int i = 0; i < depth; i++) {
            builder.startElement("n");
        }
        builder.addText(leafText);
        for (int i = 0; i < depth; i++) {
            builder.endElement();
            if (addSiblings && i < depth - 1) {
                builder.startElement("s");
                builder.endElement();
            }
        }
        builder.endDocument();
        return builder.build();
    }
}
