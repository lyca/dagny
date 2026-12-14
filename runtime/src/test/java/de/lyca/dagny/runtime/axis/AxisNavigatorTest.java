// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.axis;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AxisNavigatorTest {

    private FlatNodeStore store;
    private int rootId;
    private int a1Id;
    private int b2Id;
    private int c3Id;
    private int a4Id;

    @BeforeEach
    void setUp() throws Exception {
        String xml = """
                <root>
                  <a id="1"/>
                  <b id="2">
                    <c id="3">text in c</c>
                  </b>
                  <a id="4"/>
                </root>
                """;
        XmlTreeLoader loader = new XmlTreeLoader();
        store = loader.load(new StringReader(xml));
        rootId = store.getFirstChild(0); // Document's child is <root>

        // Resolve element IDs
        int child = store.getFirstChild(rootId);
        List<Integer> children = new ArrayList<>();
        while (child != -1) {
            if (store.getNodeKind(child) == NodeKind.ELEMENT) {
                children.add(child);
            }
            child = store.getNextSibling(child);
        }
        a1Id = children.get(0);
        b2Id = children.get(1);
        a4Id = children.get(2);

        int bChild = store.getFirstChild(b2Id);
        while (bChild != -1 && store.getNodeKind(bChild) != NodeKind.ELEMENT) {
            bChild = store.getNextSibling(bChild);
        }
        c3Id = bChild;
    }

    @Test
    void testChildAxis() {
        NodeSequence allChildren = AxisNavigator.select(AxisKind.CHILD, store, rootId, NodeFilters.elements());
        assertThat(toList(allChildren)).containsExactly(a1Id, b2Id, a4Id);

        NodeSequence aChildren = AxisNavigator.select(AxisKind.CHILD, store, rootId, NodeFilters.byLocalName("a"));
        assertThat(toList(aChildren)).containsExactly(a1Id, a4Id);

        NodeSequence cChildren = AxisNavigator.select(AxisKind.CHILD, store, b2Id, NodeFilters.byLocalName("c"));
        assertThat(toList(cChildren)).containsExactly(c3Id);
    }

    @Test
    void testDescendantAndDescendantOrSelfAxis() {
        NodeSequence descendants = AxisNavigator.select(AxisKind.DESCENDANT, store, rootId, NodeFilters.elements());
        assertThat(toList(descendants)).containsExactly(a1Id, b2Id, c3Id, a4Id);

        NodeSequence bDescendants = AxisNavigator.select(AxisKind.DESCENDANT, store, b2Id, NodeFilters.elements());
        assertThat(toList(bDescendants)).containsExactly(c3Id);

        NodeSequence bDescendantOrSelf = AxisNavigator.select(AxisKind.DESCENDANT_OR_SELF, store, b2Id, NodeFilters.elements());
        assertThat(toList(bDescendantOrSelf)).containsExactly(b2Id, c3Id);
    }

    @Test
    void testParentAxis() {
        NodeSequence cParent = AxisNavigator.select(AxisKind.PARENT, store, c3Id, NodeFilters.anyNode());
        assertThat(toList(cParent)).containsExactly(b2Id);

        NodeSequence rootParent = AxisNavigator.select(AxisKind.PARENT, store, rootId, NodeFilters.anyNode());
        assertThat(toList(rootParent)).containsExactly(0); // Document node

        NodeSequence docParent = AxisNavigator.select(AxisKind.PARENT, store, 0, NodeFilters.anyNode());
        assertThat(docParent.isEmpty()).isTrue();
    }

    @Test
    void testAttributeAxis() {
        NodeSequence a1Attrs = AxisNavigator.select(AxisKind.ATTRIBUTE, store, a1Id, NodeFilters.anyNode());
        assertThat(a1Attrs.size()).isEqualTo(1);
        int attrId = toList(a1Attrs).get(0);
        assertThat(store.getLocalName(attrId)).isEqualTo("id");
        assertThat(store.getStringValue(attrId)).isEqualTo("1");

        NodeSequence matchingAttr = AxisNavigator.select(AxisKind.ATTRIBUTE, store, a1Id, NodeFilters.byLocalName("id"));
        assertThat(matchingAttr.size()).isEqualTo(1);

        NodeSequence nonMatching = AxisNavigator.select(AxisKind.ATTRIBUTE, store, a1Id, NodeFilters.byLocalName("missing"));
        assertThat(nonMatching.isEmpty()).isTrue();
    }

    @Test
    void testSiblingAxes() {
        NodeSequence followSib = AxisNavigator.select(AxisKind.FOLLOWING_SIBLING, store, a1Id, NodeFilters.elements());
        assertThat(toList(followSib)).containsExactly(b2Id, a4Id);

        NodeSequence precSib = AxisNavigator.select(AxisKind.PRECEDING_SIBLING, store, a4Id, NodeFilters.elements());
        // Reverse document order for preceding-sibling
        assertThat(toList(precSib)).containsExactly(b2Id, a1Id);
    }

    @Test
    void testFollowingAxisSubtreeSkipping() {
        // following from a1 should yield b2, c3, a4 (and any text inside c3)
        NodeSequence followA1 = AxisNavigator.select(AxisKind.FOLLOWING, store, a1Id, NodeFilters.elements());
        assertThat(toList(followA1)).containsExactly(b2Id, c3Id, a4Id);

        // following from b2 should skip c3 completely (since c3 is a descendant of b2!) and directly yield a4!
        NodeSequence followB2 = AxisNavigator.select(AxisKind.FOLLOWING, store, b2Id, NodeFilters.elements());
        assertThat(toList(followB2)).containsExactly(a4Id);
    }

    @Test
    void testAncestorAndAncestorOrSelf() {
        NodeSequence ancestors = AxisNavigator.select(AxisKind.ANCESTOR, store, c3Id, NodeFilters.elements());
        // Reverse document order for ancestor: b2, root
        assertThat(toList(ancestors)).containsExactly(b2Id, rootId);

        NodeSequence ancestorOrSelf = AxisNavigator.select(AxisKind.ANCESTOR_OR_SELF, store, c3Id, NodeFilters.elements());
        assertThat(toList(ancestorOrSelf)).containsExactly(c3Id, b2Id, rootId);
    }

    private static List<Integer> toList(NodeSequence seq) {
        List<Integer> list = new ArrayList<>();
        seq.forEachNodeId(list::add);
        return list;
    }

    @Test
    void testNamespaceAxis() {
        // Test selecting all namespaces from b2
        NodeSequence nsSeq = AxisNavigator.select(AxisKind.NAMESPACE, store, b2Id, NodeFilters.anyNode());
        List<Integer> nsList = toList(nsSeq);
        // Should contain at least xml namespace
        assertThat(nsList).isNotEmpty();
        int xmlNs = -1;
        for (int nsId : nsList) {
            assertThat(FlatNodeStore.isVirtualNamespace(nsId)).isTrue();
            if ("xml".equals(store.getLocalName(nsId))) {
                xmlNs = nsId;
            }
        }
        assertThat(xmlNs).isNotEqualTo(-1);
        assertThat(store.getStringValue(xmlNs)).isEqualTo("http://www.w3.org/XML/1998/namespace");

        // Test filtering by namespaces filter
        NodeSequence nsFiltered = AxisNavigator.select(AxisKind.NAMESPACE, store, b2Id, NodeFilters.namespaces());
        assertThat(toList(nsFiltered)).isEqualTo(nsList);

        // Test PARENT axis from namespace node
        NodeSequence parentSeq = AxisNavigator.select(AxisKind.PARENT, store, xmlNs, NodeFilters.anyNode());
        assertThat(toList(parentSeq)).containsExactly(b2Id);

        // Test FOLLOWING axis from namespace node on b2: should visit elements after b2
        NodeSequence followingSeq = AxisNavigator.select(AxisKind.FOLLOWING, store, xmlNs, NodeFilters.elements());
        assertThat(toList(followingSeq)).contains(a4Id);

        // Test PRECEDING axis from namespace node on b2: should visit elements before b2
        NodeSequence precedingSeq = AxisNavigator.select(AxisKind.PRECEDING, store, xmlNs, NodeFilters.elements());
        assertThat(toList(precedingSeq)).contains(a1Id);
    }

    @Test
    void testFingerprintAndCodeFiltersDistinguishNodeKinds() throws Exception {
        String xml = """
                <root xmlns:p="urn:one">
                  <?item pi-data?>
                  <p:item>ns</p:item>
                  <item>plain</item>
                </root>
                """;
        FlatNodeStore nsStore = new XmlTreeLoader().load(new StringReader(xml));
        NamePool pool = nsStore.getNamePool();
        int rId = nsStore.getFirstChild(0);

        int plainFp = pool.findFingerprint("", "item");
        int uriFp = pool.findFingerprint("urn:one", "item");
        int localCode = pool.findLocalNameCode("item");
        int uriCode = pool.findUriCode("urn:one");

        // elementByFingerprint("", "item") must match only <item>, NOT <?item?> PI or <p:item>
        NodeSequence plainElems = AxisNavigator.select(AxisKind.CHILD, nsStore, rId, NodeFilters.elementByFingerprint(plainFp));
        assertThat(plainElems.size()).isEqualTo(1);
        assertThat(plainElems.head().stringValue()).isEqualTo("plain");

        NodeSequence piNodes = AxisNavigator.select(AxisKind.CHILD, nsStore, rId, NodeFilters.byFingerprint(NodeKind.PROCESSING_INSTRUCTION, plainFp));
        assertThat(piNodes.size()).isEqualTo(1);
        assertThat(piNodes.head().stringValue()).isEqualTo("pi-data");

        NodeSequence uriElems = AxisNavigator.select(AxisKind.CHILD, nsStore, rId, NodeFilters.byFingerprint(NodeKind.ELEMENT, uriFp));
        assertThat(uriElems.size()).isEqualTo(1);
        assertThat(uriElems.head().stringValue()).isEqualTo("ns");

        NodeSequence allItemElems = AxisNavigator.select(AxisKind.CHILD, nsStore, rId, NodeFilters.byLocalNameCode(NodeKind.ELEMENT, localCode));
        assertThat(allItemElems.size()).isEqualTo(2);

        NodeSequence uriCodeElems = AxisNavigator.select(AxisKind.CHILD, nsStore, rId, NodeFilters.byUriCode(NodeKind.ELEMENT, uriCode));
        assertThat(uriCodeElems.size()).isEqualTo(1);
        assertThat(uriCodeElems.head().stringValue()).isEqualTo("ns");
    }

    @Test
    void testSelectCanonicalFlagForForwardAndReverseAxes() throws Exception {
        String xml = """
                <root xmlns:p="urn:p" xmlns:q="urn:q" x="1" y="2">
                  <a id="1"/>
                  <b id="2"><c id="3"/></b>
                  <a id="4"/>
                </root>
                """;
        FlatNodeStore s = new XmlTreeLoader().load(new StringReader(xml));
        int r = s.getFirstChild(0);
        int a1 = toList(AxisNavigator.select(AxisKind.CHILD, s, r, NodeFilters.elements())).get(0);
        int b2 = toList(AxisNavigator.select(AxisKind.CHILD, s, r, NodeFilters.elements())).get(1);
        int a4 = toList(AxisNavigator.select(AxisKind.CHILD, s, r, NodeFilters.elements())).get(2);
        int c3 = toList(AxisNavigator.select(AxisKind.CHILD, s, b2, NodeFilters.elements())).get(0);

        // Forward axes with > 1 result must be marked canonical and strictly ascending
        NodeSequence children = AxisNavigator.select(AxisKind.CHILD, s, r, NodeFilters.elements());
        assertThat(children.isCanonical()).isTrue();
        assertThat(toList(children)).containsExactly(a1, b2, a4);

        NodeSequence descendants = AxisNavigator.select(AxisKind.DESCENDANT, s, r, NodeFilters.elements());
        assertThat(descendants.isCanonical()).isTrue();
        assertThat(toList(descendants)).containsExactly(a1, b2, c3, a4);

        NodeSequence descOrSelf = AxisNavigator.select(AxisKind.DESCENDANT_OR_SELF, s, b2, NodeFilters.elements());
        assertThat(descOrSelf.isCanonical()).isTrue();
        assertThat(toList(descOrSelf)).containsExactly(b2, c3);

        NodeSequence attrs = AxisNavigator.select(AxisKind.ATTRIBUTE, s, r, NodeFilters.attributes());
        assertThat(attrs.size()).isEqualTo(2);
        assertThat(attrs.isCanonical()).isTrue();
        assertThat(attrs.nodeIds()[0]).isLessThan(attrs.nodeIds()[1]);

        NodeSequence followSib = AxisNavigator.select(AxisKind.FOLLOWING_SIBLING, s, a1, NodeFilters.elements());
        assertThat(followSib.isCanonical()).isTrue();
        assertThat(toList(followSib)).containsExactly(b2, a4);

        NodeSequence following = AxisNavigator.select(AxisKind.FOLLOWING, s, a1, NodeFilters.elements());
        assertThat(following.isCanonical()).isTrue();
        assertThat(toList(following)).containsExactly(b2, c3, a4);

        NodeSequence ns = AxisNavigator.select(AxisKind.NAMESPACE, s, r, NodeFilters.namespaces());
        assertThat(ns.size()).isGreaterThanOrEqualTo(3);
        assertThat(ns.isCanonical()).isTrue();
        for (int i = 1; i < ns.size(); i++) {
            assertThat(s.compareDocumentOrder(ns.nodeIds()[i - 1], ns.nodeIds()[i])).isNegative();
        }

        // Single-node / empty axes are always canonical
        assertThat(AxisNavigator.select(AxisKind.PARENT, s, c3, NodeFilters.anyNode()).isCanonical()).isTrue();
        assertThat(AxisNavigator.select(AxisKind.SELF, s, c3, NodeFilters.anyNode()).isCanonical()).isTrue();
        assertThat(AxisNavigator.select(AxisKind.CHILD, s, a1, NodeFilters.elements()).isCanonical()).isTrue();

        // Reverse axes with > 1 result preserve reverse document order and are NOT canonical
        NodeSequence precSib = AxisNavigator.select(AxisKind.PRECEDING_SIBLING, s, a4, NodeFilters.elements());
        assertThat(toList(precSib)).containsExactly(b2, a1);
        assertThat(precSib.isCanonical()).isFalse();

        NodeSequence preceding = AxisNavigator.select(AxisKind.PRECEDING, s, a4, NodeFilters.elements());
        assertThat(toList(preceding)).containsExactly(c3, b2, a1);
        assertThat(preceding.isCanonical()).isFalse();

        NodeSequence ancestors = AxisNavigator.select(AxisKind.ANCESTOR, s, c3, NodeFilters.elements());
        assertThat(toList(ancestors)).containsExactly(b2, r);
        assertThat(ancestors.isCanonical()).isFalse();

        NodeSequence ancOrSelf = AxisNavigator.select(AxisKind.ANCESTOR_OR_SELF, s, c3, NodeFilters.elements());
        assertThat(toList(ancOrSelf)).containsExactly(c3, b2, r);
        assertThat(ancOrSelf.isCanonical()).isFalse();
    }
}
