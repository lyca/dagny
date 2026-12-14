// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PathRuntimeHelperTest {

    @Test
    void testSingleContextForwardAxesReturnCanonicalNodeSequence() throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("""
                <root a="1" b="2" c="3">
                  <item id="1"><sub/></item>
                  <item id="2"/>
                  <item id="3"/>
                </root>
                """));
        int root = store.getDocumentElement();
        NodeSequence rootCtx = NodeSequence.ofCanonical(store, new int[]{root}, 1);

        // CHILD
        Sequence children = PathRuntimeHelper.stepName(rootCtx, AxisKind.CHILD.ordinal(), "", "item", false);
        assertThat(children).isInstanceOf(NodeSequence.class);
        NodeSequence childSeq = (NodeSequence) children;
        assertThat(childSeq.isCanonical()).isTrue();
        assertThat(childSeq.size()).isEqualTo(3);
        assertStrictlyAscending(store, childSeq);

        // DESCENDANT
        Sequence desc = PathRuntimeHelper.stepWildcard(rootCtx, AxisKind.DESCENDANT.ordinal(), 0, null);
        assertThat(desc).isInstanceOf(NodeSequence.class);
        NodeSequence descSeq = (NodeSequence) desc;
        assertThat(descSeq.isCanonical()).isTrue();
        assertThat(descSeq.size()).isEqualTo(4);
        assertStrictlyAscending(store, descSeq);

        // ATTRIBUTE
        Sequence attrs = PathRuntimeHelper.stepWildcard(rootCtx, AxisKind.ATTRIBUTE.ordinal(), 0, null);
        assertThat(attrs).isInstanceOf(NodeSequence.class);
        NodeSequence attrSeq = (NodeSequence) attrs;
        assertThat(attrSeq.isCanonical()).isTrue();
        assertThat(attrSeq.size()).isEqualTo(3);
        assertStrictlyAscending(store, attrSeq);
        assertThat(attrNames(store, attrSeq)).containsExactly("a", "b", "c");
    }

    @Test
    void testSingleContextReverseAxesUseInPlaceReverseToCanonicalDocumentOrder() throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("""
                <root>
                  <a id="1"/>
                  <b id="2"><c id="3"/></b>
                  <d id="4"/>
                </root>
                """));
        int root = store.getDocumentElement();
        List<Integer> rootElems = toIdList(AxisNavigator.select(AxisKind.CHILD, store, root, NodeFilters.elements()));
        int a1 = rootElems.get(0);
        int b2 = rootElems.get(1);
        int d4 = rootElems.get(2);
        int c3 = toIdList(AxisNavigator.select(AxisKind.CHILD, store, b2, NodeFilters.elements())).get(0);

        // ANCESTOR from c3 -> [root, b2] in document order
        NodeSequence ancestors = (NodeSequence) PathRuntimeHelper.stepWildcard(
                NodeSequence.ofCanonical(store, new int[]{c3}, 1), AxisKind.ANCESTOR.ordinal(), 0, null);
        assertThat(ancestors.isCanonical()).isTrue();
        assertThat(toIdList(ancestors)).containsExactly(root, b2);

        // ANCESTOR_OR_SELF from c3 -> [root, b2, c3] in document order
        NodeSequence ancOrSelf = (NodeSequence) PathRuntimeHelper.stepWildcard(
                NodeSequence.ofCanonical(store, new int[]{c3}, 1), AxisKind.ANCESTOR_OR_SELF.ordinal(), 0, null);
        assertThat(ancOrSelf.isCanonical()).isTrue();
        assertThat(toIdList(ancOrSelf)).containsExactly(root, b2, c3);

        // PRECEDING_SIBLING from d4 -> [a1, b2] in document order
        NodeSequence precSib = (NodeSequence) PathRuntimeHelper.stepWildcard(
                NodeSequence.ofCanonical(store, new int[]{d4}, 1), AxisKind.PRECEDING_SIBLING.ordinal(), 0, null);
        assertThat(precSib.isCanonical()).isTrue();
        assertThat(toIdList(precSib)).containsExactly(a1, b2);

        // PRECEDING from d4 -> [a1, b2, c3] in document order
        NodeSequence preceding = (NodeSequence) PathRuntimeHelper.stepWildcard(
                NodeSequence.ofCanonical(store, new int[]{d4}, 1), AxisKind.PRECEDING.ordinal(), 0, null);
        assertThat(preceding.isCanonical()).isTrue();
        assertThat(toIdList(preceding)).containsExactly(a1, b2, c3);
    }

    @Test
    void testNestedOverlapFallsBackToSortAndDeduplicate() throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("""
                <a>
                  <a><b id="1"/></a>
                  <b id="2"/>
                </a>
                """));
        NodeSequence docCtx = NodeSequence.ofCanonical(store, new int[]{0}, 1);

        // //a -> [outerA, innerA]
        NodeSequence allA = (NodeSequence) PathRuntimeHelper.stepName(docCtx, AxisKind.DESCENDANT.ordinal(), "", "a", false);
        assertThat(allA.isCanonical()).isTrue();
        assertThat(allA.size()).isEqualTo(2);

        // //a/b -> outerA's child is b2, innerA's child is b1 (out of order -> fallback sort -> [b1, b2])
        NodeSequence childB = (NodeSequence) PathRuntimeHelper.stepName(allA, AxisKind.CHILD.ordinal(), "", "b", false);
        assertThat(childB.isCanonical()).isTrue();
        assertThat(childB.size()).isEqualTo(2);
        assertStrictlyAscending(store, childB);
        assertThat(attrIdValues(store, childB)).containsExactly("1", "2");

        // //a/descendant::b -> outerA yields [b1, b2], innerA yields [b1] (duplicate -> fallback dedup -> [b1, b2])
        NodeSequence descB = (NodeSequence) PathRuntimeHelper.stepName(allA, AxisKind.DESCENDANT.ordinal(), "", "b", false);
        assertThat(descB.isCanonical()).isTrue();
        assertThat(descB.size()).isEqualTo(2);
        assertStrictlyAscending(store, descB);
        assertThat(attrIdValues(store, descB)).containsExactly("1", "2");
    }

    @Test
    void testMultiContextAttributesAndNonOverlappingChildrenStayCanonical() throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("""
                <root>
                  <a id="1"><a id="2"><leaf x="1"/></a><leaf x="2"/></a>
                  <a id="3"><leaf x="3"/></a>
                </root>
                """));
        NodeSequence docCtx = NodeSequence.ofCanonical(store, new int[]{0}, 1);
        NodeSequence allA = (NodeSequence) PathRuntimeHelper.stepName(docCtx, AxisKind.DESCENDANT.ordinal(), "", "a", false);
        assertThat(allA.size()).isEqualTo(3);

        // //a/@id -> strictly ascending even with nested <a> elements
        NodeSequence attrs = (NodeSequence) PathRuntimeHelper.stepName(allA, AxisKind.ATTRIBUTE.ordinal(), "", "id", false);
        assertThat(attrs.isCanonical()).isTrue();
        assertStrictlyAscending(store, attrs);
        assertThat(stringValues(store, attrs)).containsExactly("1", "2", "3");
    }

    @Test
    void testVirtualNamespaceNodesSingleAndMultiContextDocumentOrder() throws Exception {
        String xml = """
                <root xmlns:a="urn:a" xmlns:b="urn:b">
                  <e1 xmlns:c="urn:c"/>
                  <e2 xmlns:d="urn:d"/>
                </root>
                """;
        FlatNodeStore heapStore = new XmlTreeLoader().load(new StringReader(xml));
        assertVirtualNamespaceBehavior(heapStore);

        try (MemorySegmentNodeStore offHeapStore = buildOffHeapNamespaceStore()) {
            assertVirtualNamespaceBehavior(offHeapStore);
        }
    }

    private static void assertVirtualNamespaceBehavior(NodeStore store) {
        int root = store.getDocumentElement();
        List<Integer> children = toIdList(AxisNavigator.select(AxisKind.CHILD, store, root, NodeFilters.elements()));
        int e1 = children.get(0);
        int e2 = children.get(1);

        // Pre-materialize e2's virtual namespaces BEFORE e1's so e2 gets lower raw virtual IDs than e1!
        NodeSequence e2Ns = (NodeSequence) PathRuntimeHelper.stepWildcard(
                NodeSequence.ofCanonical(store, new int[]{e2}, 1), AxisKind.NAMESPACE.ordinal(), 0, null);
        assertThat(e2Ns.isCanonical()).isTrue();
        assertThat(e2Ns.size()).isGreaterThanOrEqualTo(4); // xml, a, b, d
        assertStrictlyAscending(store, e2Ns);

        // Multi-context namespace::* across [e1, e2, e1] (with duplicate context & reversed raw virtual IDs)
        NodeSequence multiCtx = NodeSequence.of(store, new int[]{e2, e1, e2}, 3);
        NodeSequence allNs = (NodeSequence) PathRuntimeHelper.stepWildcard(
                multiCtx, AxisKind.NAMESPACE.ordinal(), 0, null);
        assertThat(allNs.isCanonical()).isTrue();
        assertStrictlyAscending(store, allNs);

        // All e1 namespaces must precede all e2 namespaces in document order, with no duplicates
        int e1Count = 0;
        int e2Count = 0;
        boolean seenE2 = false;
        for (int i = 0; i < allNs.size(); i++) {
            int nsId = allNs.nodeIds()[i];
            assertThat(NodeStore.isVirtualNamespace(nsId)).isTrue();
            int parent = store.getParent(nsId);
            if (parent == e1) {
                assertThat(seenE2).isFalse();
                e1Count++;
            } else if (parent == e2) {
                seenE2 = true;
                e2Count++;
            }
        }
        assertThat(e1Count).isEqualTo(4); // xml, a, b, c
        assertThat(e2Count).isEqualTo(4); // xml, a, b, d

        // ANCESTOR_OR_SELF starting from a virtual namespace node must preserve document order: [doc, root, e2, ns]
        int firstE2Ns = e2Ns.nodeIds()[0];
        NodeSequence ancOrSelfFromNs = (NodeSequence) PathRuntimeHelper.stepKind(
                NodeSequence.ofCanonical(store, new int[]{firstE2Ns}, 1),
                AxisKind.ANCESTOR_OR_SELF.ordinal(), NodeKind.ANY, null, (byte) -1, null, null);
        assertThat(ancOrSelfFromNs.isCanonical()).isTrue();
        assertThat(toIdList(ancOrSelfFromNs)).containsExactly(0, root, e2, firstE2Ns);
    }

    @Test
    void testPredicatedStepStateFastPathsAndOverlapFallback() throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("""
                <root>
                  <item keep="yes" id="1"/>
                  <item keep="no" id="2"/>
                  <item keep="yes" id="3"/>
                  <item keep="yes" id="4"/>
                </root>
                """));
        int root = store.getDocumentElement();
        List<Integer> items = toIdList(AxisNavigator.select(AxisKind.CHILD, store, root, NodeFilters.elements()));

        // Single-context forward predicated step: root/item[@keep='yes']
        PathRuntimeHelper.StepState forwardStep = PathRuntimeHelper.beginStepName(
                NodeSequence.ofCanonical(store, new int[]{root}, 1), AxisKind.CHILD.ordinal(), "", "item", false);
        assertThat(forwardStep).isNotNull();
        while (forwardStep.nextContext()) {
            forwardStep.beginPredicate();
            for (int i = 0; i < forwardStep.currentCount(); i++) {
                int id = forwardStep.candidateNodeId(i);
                boolean keep = "yes".equals(store.getAttribute(id, "keep"));
                forwardStep.acceptIfMatches(BooleanValue.of(keep), i);
            }
            if (forwardStep.endPredicate()) {
                forwardStep.commitContextSurvivors();
            }
        }
        NodeSequence forwardRes = (NodeSequence) forwardStep.finishStep();
        assertThat(forwardRes.isCanonical()).isTrue();
        assertThat(toIdList(forwardRes)).containsExactly(items.get(0), items.get(2), items.get(3));

        // Single-context reverse predicated step with multiple survivors: item[4]/preceding-sibling::item[@keep='yes']
        PathRuntimeHelper.StepState reverseStep = PathRuntimeHelper.beginStepName(
                NodeSequence.ofCanonical(store, new int[]{items.get(3)}, 1),
                AxisKind.PRECEDING_SIBLING.ordinal(), "", "item", false);
        assertThat(reverseStep).isNotNull();
        while (reverseStep.nextContext()) {
            reverseStep.beginPredicate();
            for (int i = 0; i < reverseStep.currentCount(); i++) {
                int id = reverseStep.candidateNodeId(i);
                boolean keep = "yes".equals(store.getAttribute(id, "keep"));
                reverseStep.acceptIfMatches(BooleanValue.of(keep), i);
            }
            if (reverseStep.endPredicate()) {
                reverseStep.commitContextSurvivors();
            }
        }
        NodeSequence reverseRes = (NodeSequence) reverseStep.finishStep();
        assertThat(reverseRes.isCanonical()).isTrue();
        assertThat(toIdList(reverseRes)).containsExactly(items.get(0), items.get(2));

        // FilterState preserves canonical flag on canonical input
        PathRuntimeHelper.FilterState filterState = PathRuntimeHelper.beginFilter(forwardRes);
        assertThat(filterState).isNotNull();
        filterState.beginPredicate();
        for (int i = 0; i < filterState.count(); i++) {
            filterState.acceptIfMatches(BooleanValue.of(i != 1), i);
        }
        assertThat(filterState.endPredicate()).isTrue();
        NodeSequence filtered = (NodeSequence) filterState.finishFilter();
        assertThat(filtered.isCanonical()).isTrue();
        assertThat(toIdList(filtered)).containsExactly(items.get(0), items.get(3));
    }

    @Test
    void testOversizedIntBufIsTrimmed() throws Exception {
        StringBuilder sb = new StringBuilder("<root>");
        for (int i = 0; i < 40; i++) {
            sb.append("<a/>");
        }
        sb.append("<a><target/><target/></a></root>");
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(sb.toString()));
        NodeSequence allA = (NodeSequence) PathRuntimeHelper.stepName(
                NodeSequence.ofCanonical(store, new int[]{store.getDocumentElement()}, 1),
                AxisKind.CHILD.ordinal(), "", "a", false);
        assertThat(allA.size()).isEqualTo(41);

        // Initial IntBuf capacity is 41 * 4 = 164 (> 64 and > 2 * 2), so buffer should be trimmed to exact size 2
        NodeSequence targets = (NodeSequence) PathRuntimeHelper.stepName(
                allA, AxisKind.CHILD.ordinal(), "", "target", false);
        assertThat(targets.isCanonical()).isTrue();
        assertThat(targets.size()).isEqualTo(2);
        assertThat(targets.nodeIds().length).isEqualTo(2);
    }

    private static MemorySegmentNodeStore buildOffHeapNamespaceStore() {
        MemorySegmentNodeStoreBuilder b = MemorySegmentNodeStore.builder();
        b.startDocument();
        int root = b.startElement("root");
        b.addNamespaceDeclaration(root, "a", "urn:a");
        b.addNamespaceDeclaration(root, "b", "urn:b");
        int e1 = b.startElement("e1");
        b.addNamespaceDeclaration(e1, "c", "urn:c");
        b.endElement();
        int e2 = b.startElement("e2");
        b.addNamespaceDeclaration(e2, "d", "urn:d");
        b.endElement();
        b.endElement();
        b.endDocument();
        return b.build();
    }

    private static void assertStrictlyAscending(NodeStore store, NodeSequence seq) {
        for (int i = 1; i < seq.size(); i++) {
            assertThat(store.compareDocumentOrder(seq.nodeIds()[i - 1], seq.nodeIds()[i]))
                    .as("Expected node at %d to precede node at %d", i - 1, i)
                    .isNegative();
        }
    }

    private static List<Integer> toIdList(NodeSequence seq) {
        List<Integer> list = new ArrayList<>(seq.size());
        seq.forEachNodeId(list::add);
        return list;
    }

    private static List<String> attrNames(NodeStore store, NodeSequence seq) {
        List<String> names = new ArrayList<>(seq.size());
        seq.forEachNodeId(id -> names.add(store.getLocalName(id)));
        return names;
    }

    private static List<String> attrIdValues(NodeStore store, NodeSequence seq) {
        List<String> vals = new ArrayList<>(seq.size());
        seq.forEachNodeId(id -> vals.add(store.getAttribute(id, "id")));
        return vals;
    }

    private static List<String> stringValues(NodeStore store, NodeSequence seq) {
        List<String> vals = new ArrayList<>(seq.size());
        seq.forEachNodeId(id -> vals.add(store.getStringValue(id)));
        return vals;
    }
}
