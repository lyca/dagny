// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.fn.NodeCopyAndSnapshotFunctions;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStoreBuilder;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.NodeItem;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies Phase 68: O(N) iterative subtree copying without StackOverflowError
 * or O(N * K) namespace table bloat across xsl:copy-of, fn:copy-of(), fn:snapshot(),
 * CopyNodeStoreHelper, FlatNodeStore, and MemorySegmentNodeStore.
 */
class DeepCopyIterativeTest {

    private static final int DEEP_DEPTH = 10_000;
    private static final String NS_DEFAULT = "urn:default";
    private static final String NS_A1 = "urn:a1";
    private static final String NS_A2 = "urn:a2";
    private static final String NS_B = "urn:b";
    private static final String NS_C = "urn:c";

    private static final int REBIND_LEVEL = 3_000;
    private static final int UNDECLARE_LEVEL = 6_000;
    private static final int MID_SUBTREE_LEVEL = 5_000;

    private record DeepTreeFixture(NodeStore store, int rootElemId, int midElemId, int rebindElemId,
                                   int undeclareElemId, int leafElemId) {}

    private static DeepTreeFixture buildDeepTree(NodeStoreBuilder builder) {
        builder.startDocument();
        int rootElemId = -1;
        int midElemId = -1;
        int rebindElemId = -1;
        int undeclareElemId = -1;
        int leafElemId = -1;

        for (int depth = 0; depth < DEEP_DEPTH; depth++) {
            int id;
            if (depth == 0) {
                id = builder.startElement("", NS_DEFAULT, "n", -1, -1);
                builder.addNamespaceDeclaration(id, "", NS_DEFAULT);
                builder.addNamespaceDeclaration(id, "a", NS_A1);
                builder.addNamespaceDeclaration(id, "b", NS_B);
                rootElemId = id;
            } else if (depth == REBIND_LEVEL) {
                id = builder.startElement("a", NS_A2, "rebind", -1, -1);
                builder.addNamespaceDeclaration(id, "a", NS_A2);
                builder.addNamespaceDeclaration(id, "c", NS_C);
                rebindElemId = id;
            } else if (depth == UNDECLARE_LEVEL) {
                id = builder.startElement("", "", "plain", -1, -1);
                builder.addNamespaceDeclaration(id, "", "");
                undeclareElemId = id;
            } else if (depth < UNDECLARE_LEVEL) {
                id = builder.startElement("", NS_DEFAULT, "n", -1, -1);
            } else {
                id = builder.startElement("", "", "n", -1, -1);
            }

            if (depth == MID_SUBTREE_LEVEL) {
                midElemId = id;
            }
            if (depth == DEEP_DEPTH - 1) {
                builder.addText("leaf-value");
                leafElemId = id;
            }
        }
        for (int depth = 0; depth < DEEP_DEPTH; depth++) {
            builder.endElement();
        }
        builder.endDocument();
        return new DeepTreeFixture(builder.buildNodeStore(), rootElemId, midElemId, rebindElemId, undeclareElemId, leafElemId);
    }

    @Test
    void deepTreeXslCopyOfSerializesIterativelyAndPreservesNamespaces() {
        DeepTreeFixture fx = buildDeepTree(new FlatNodeStoreBuilder(new NamePool()));
        StringWriter sw = new StringWriter();
        XmlSerializer ser = new XmlSerializer(sw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));

        RuntimeCopyAndAttributeHelper.serializeNodeSubtree(fx.store(), fx.store().getDocumentNode(), true, ser, true);
        String xml = sw.toString();

        assertThat(xml).startsWith("<n xmlns=\"urn:default\" xmlns:a=\"urn:a1\" xmlns:b=\"urn:b\">");
        assertThat(xml).contains("<a:rebind xmlns:a=\"urn:a2\" xmlns:c=\"urn:c\">");
        assertThat(xml).contains("<plain xmlns=\"\">");
        assertThat(xml).contains(">leaf-value</n>");
        // Ensure intermediate elements do NOT repeat root namespace declarations
        assertThat(xml.split("xmlns:b=\"urn:b\"", -1).length - 1).isEqualTo(1);
        assertThat(xml.split("xmlns:c=\"urn:c\"", -1).length - 1).isEqualTo(1);
    }

    @Test
    void deepTreeFnCopyOfIsIterativeAndHasNoNamespaceTableBloat() {
        DeepTreeFixture fx = buildDeepTree(new FlatNodeStoreBuilder(new NamePool()));

        NodeItem copiedDoc = NodeCopyAndSnapshotFunctions.deepCopyNode(NodeItem.of(fx.store(), fx.store().getDocumentNode()));
        FlatNodeStore dst = (FlatNodeStore) copiedDoc.nodeStore();

        // Only the 6 local declarations exist (root: 3, rebind: 2, undeclare: 1) — NOT 10_000 * K!
        assertThat(dst.getNsPrefixCodes().length).isEqualTo(6);

        assertThat(dst.getInScopeNamespaces(fx.rootElemId()))
                .containsEntry("", NS_DEFAULT)
                .containsEntry("a", NS_A1)
                .containsEntry("b", NS_B);
        assertThat(dst.getInScopeNamespaces(fx.rebindElemId()))
                .containsEntry("", NS_DEFAULT)
                .containsEntry("a", NS_A2)
                .containsEntry("b", NS_B)
                .containsEntry("c", NS_C);
        assertThat(dst.getInScopeNamespaces(fx.undeclareElemId()))
                .containsEntry("", "")
                .containsEntry("a", NS_A2)
                .containsEntry("b", NS_B)
                .containsEntry("c", NS_C);
        assertThat(dst.getInScopeNamespaces(fx.leafElemId()))
                .containsEntry("", "")
                .containsEntry("a", NS_A2)
                .containsEntry("b", NS_B)
                .containsEntry("c", NS_C);
        assertThat(dst.getStringValue(fx.leafElemId())).isEqualTo("leaf-value");
    }

    @Test
    void deepTreeFnSnapshotOnMidNodeAndLeafIsIterativeWithoutNamespaceBloat() {
        DeepTreeFixture fx = buildDeepTree(new FlatNodeStoreBuilder(new NamePool()));

        // Snapshot at mid-depth (5,000 ancestors + 5,000 descendants)
        NodeItem midSnap = NodeCopyAndSnapshotFunctions.snapshotNode(NodeItem.of(fx.store(), fx.midElemId()));
        FlatNodeStore midStore = (FlatNodeStore) midSnap.nodeStore();
        assertThat(midStore.getNsPrefixCodes().length).isEqualTo(6);
        assertThat(midStore.getInScopeNamespaces(midSnap.nodeId()))
                .containsEntry("", NS_DEFAULT)
                .containsEntry("a", NS_A2)
                .containsEntry("b", NS_B)
                .containsEntry("c", NS_C);
        assertThat(midStore.getStringValue(midSnap.nodeId())).isEqualTo("leaf-value");

        // Snapshot at deepest leaf (10,000 ancestors)
        NodeItem leafSnap = NodeCopyAndSnapshotFunctions.snapshotNode(NodeItem.of(fx.store(), fx.leafElemId()));
        FlatNodeStore leafStore = (FlatNodeStore) leafSnap.nodeStore();
        assertThat(leafStore.getNsPrefixCodes().length).isEqualTo(6);
        assertThat(leafStore.getInScopeNamespaces(leafSnap.nodeId()))
                .containsEntry("", "")
                .containsEntry("a", NS_A2)
                .containsEntry("b", NS_B)
                .containsEntry("c", NS_C);
        assertThat(leafStore.getStringValue(leafSnap.nodeId())).isEqualTo("leaf-value");
    }

    @Test
    void deepTreeSubtreeCopyRootInheritsInScopeAndDescendantsStayLean() {
        DeepTreeFixture fx = buildDeepTree(new FlatNodeStoreBuilder(new NamePool()));

        // Copy subtree rooted at depth 5,000 (after rebind at 3,000, before undeclare at 6,000)
        FlatNodeStore sub = (FlatNodeStore) CopyNodeStoreHelper.createRootlessElementStore(
                null, fx.store(), fx.midElemId(), null, true);

        // Root gets 4 in-scope bindings ("", a->a2, b, c) + 1 descendant undeclaration ("", "") = 5 total
        assertThat(sub.getNsPrefixCodes().length).isEqualTo(5);
        assertThat(sub.getInScopeNamespaces(0))
                .containsEntry("", NS_DEFAULT)
                .containsEntry("a", NS_A2)
                .containsEntry("b", NS_B)
                .containsEntry("c", NS_C);

        int leafInSub = sub.nodeCount() - 2; // last element before leaf text node
        assertThat(sub.getInScopeNamespaces(leafInSub))
                .containsEntry("", "")
                .containsEntry("a", NS_A2)
                .containsEntry("b", NS_B)
                .containsEntry("c", NS_C);
    }

    @Test
    void deepTreeBaseUriIsIterativeAcrossFlatAndMemorySegmentStores() {
        String xmlNs = "http://www.w3.org/XML/1998/namespace";
        NamePool pool = new NamePool();

        FlatNodeStoreBuilder flatBuilder = new FlatNodeStoreBuilder(pool)
                .setDocumentUri("file:///docs/root.xml")
                .setBaseUri("file:///docs/root.xml");
        int flatLeaf = buildDeepBaseUriTree(flatBuilder, xmlNs);
        FlatNodeStore flat = flatBuilder.build();
        assertThat(flat.getBaseUri(flatLeaf)).isEqualTo("file:/docs/sub/mid/leaf.xml");

        MemorySegmentNodeStoreBuilder offHeapBuilder = MemorySegmentNodeStore.builder(pool)
                .setDocumentUri("file:///docs/root.xml")
                .setBaseUri("file:///docs/root.xml");
        int offHeapLeaf = buildDeepBaseUriTree(offHeapBuilder, xmlNs);
        try (MemorySegmentNodeStore offHeap = offHeapBuilder.build()) {
            assertThat(offHeap.getBaseUri(offHeapLeaf)).isEqualTo("file:/docs/sub/mid/leaf.xml");
        }
    }

    private static int buildDeepBaseUriTree(NodeStoreBuilder builder, String xmlNs) {
        builder.startDocument();
        int leafId = -1;
        for (int depth = 0; depth < DEEP_DEPTH; depth++) {
            int id = builder.startElement("", "", "n", -1, -1);
            if (depth == 0) {
                builder.addAttribute("xml", xmlNs, "base", "sub/", -1, -1);
            } else if (depth == MID_SUBTREE_LEVEL) {
                builder.addAttribute("xml", xmlNs, "base", "mid/", -1, -1);
            } else if (depth == DEEP_DEPTH - 1) {
                builder.addAttribute("xml", xmlNs, "base", "leaf.xml", -1, -1);
                leafId = id;
            }
        }
        for (int depth = 0; depth < DEEP_DEPTH; depth++) {
            builder.endElement();
        }
        builder.endDocument();
        return leafId;
    }

    @Test
    void copyNamespacesNoStripsUnusedAndPreservesUsedAndDefaultUndeclaration() {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
        b.startDocument();
        int root = b.startElement("", NS_DEFAULT, "root");
        b.addNamespaceDeclaration(root, "", NS_DEFAULT);
        b.addNamespaceDeclaration(root, "unused", "urn:unused");
        b.addNamespaceDeclaration(root, "a", NS_A1);
        b.addNamespaceDeclaration(root, "p", NS_B);
        b.addAttribute("a", NS_A1, "attr", "1");

        int child = b.startElement("p", NS_B, "child");
        b.addNamespaceDeclaration(child, "unused2", "urn:unused2");
        int plain = b.startElement("", "", "plain");
        b.addNamespaceDeclaration(plain, "", "");
        b.addText("ok");
        b.endElement();
        b.endElement();
        b.endElement();
        b.endDocument();
        FlatNodeStore src = b.build();

        // 1. Serialize with copyNamespaces = false
        StringWriter sw = new StringWriter();
        XmlSerializer ser = new XmlSerializer(sw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
        RuntimeCopyAndAttributeHelper.serializeNodeSubtree(src, root, false, ser, true);
        String xml = sw.toString();
        assertThat(xml).doesNotContain("urn:unused");
        assertThat(xml).doesNotContain("urn:unused2");
        assertThat(xml).contains("xmlns=\"urn:default\"");
        assertThat(xml).contains("xmlns:a=\"urn:a1\"");
        assertThat(xml).contains("a:attr=\"1\"");
        assertThat(xml).contains("<p:child xmlns:p=\"urn:b\">");
        assertThat(xml).contains("<plain xmlns=\"\">ok</plain>");

        // 2. Copy into rootless FlatNodeStore with copyNamespaces = false
        FlatNodeStore copied = (FlatNodeStore) CopyNodeStoreHelper.createRootlessElementStore(null, src, root, null, false);
        assertThat(copied.getInScopeNamespaces(0))
                .containsEntry("", NS_DEFAULT)
                .containsEntry("a", NS_A1)
                .doesNotContainKey("unused")
                .doesNotContainKey("p");
        int childCopied = copied.getFirstChild(0);
        assertThat(copied.getInScopeNamespaces(childCopied))
                .containsEntry("p", NS_B)
                .doesNotContainKey("unused")
                .doesNotContainKey("unused2");
        int plainCopied = copied.getFirstChild(childCopied);
        assertThat(copied.getInScopeNamespaces(plainCopied))
                .containsEntry("", "");
    }

    @Test
    void declaredNamespacesAndLookupMatchAcrossFlatAndMemorySegmentStores() {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder flatBuilder = new FlatNodeStoreBuilder(pool);
        MemorySegmentNodeStoreBuilder offHeapBuilder = MemorySegmentNodeStore.builder(pool);

        buildNamespaceTestDoc(flatBuilder);
        buildNamespaceTestDoc(offHeapBuilder);

        FlatNodeStore flat = flatBuilder.build();
        try (MemorySegmentNodeStore offHeap = offHeapBuilder.build()) {
            for (int nodeId = 0; nodeId < flat.nodeCount(); nodeId++) {
                assertThat(offHeap.hasDeclaredNamespaces(nodeId)).isEqualTo(flat.hasDeclaredNamespaces(nodeId));

                List<Map.Entry<String, String>> flatDecls = new ArrayList<>();
                List<Map.Entry<String, String>> offHeapDecls = new ArrayList<>();
                flat.forEachDeclaredNamespace(nodeId, (p, u) -> flatDecls.add(Map.entry(p, u)));
                offHeap.forEachDeclaredNamespace(nodeId, (p, u) -> offHeapDecls.add(Map.entry(p, u)));
                assertThat(offHeapDecls).isEqualTo(flatDecls);

                for (String pfx : List.of("", "a", "b", "missing")) {
                    assertThat(offHeap.lookupNamespaceUri(nodeId, pfx))
                            .isEqualTo(flat.lookupNamespaceUri(nodeId, pfx));
                }
            }

            // Copy from off-heap store into FlatNodeStore and verify zero redundant declarations (root: 3, child: 1, leaf: 1)
            FlatNodeStore copiedFromOffHeap = (FlatNodeStore) CopyNodeStoreHelper.createDocumentCopyStore(
                    null, offHeap, offHeap.getDocumentNode(), null, true);
            assertThat(copiedFromOffHeap.getNsPrefixCodes().length).isEqualTo(5);
            assertThat(copiedFromOffHeap.getInScopeNamespaces(3))
                    .containsEntry("", "")
                    .containsEntry("a", NS_A2)
                    .containsEntry("b", NS_B);
        }
    }

    private static void buildNamespaceTestDoc(NodeStoreBuilder b) {
        b.startDocument();
        int root = b.startElement("", NS_DEFAULT, "root", -1, -1);
        b.addNamespaceDeclaration(root, "", NS_DEFAULT);
        b.addNamespaceDeclaration(root, "a", NS_A1);
        b.addNamespaceDeclaration(root, "a", "urn:duplicate-ignored");
        b.addNamespaceDeclaration(root, "b", NS_B);
        int child = b.startElement("a", NS_A2, "child", -1, -1);
        b.addNamespaceDeclaration(child, "a", NS_A2);
        int leaf = b.startElement("", "", "leaf", -1, -1);
        b.addNamespaceDeclaration(leaf, "", "");
        b.endElement();
        b.endElement();
        b.endElement();
        b.endDocument();
    }
}
