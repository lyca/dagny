// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class NodeItemTest {

    @Test
    void testNodeItemProperties() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("book");
        int attr = builder.addAttribute("isbn", "123-456");
        int title = builder.startElement("title");
        builder.addText("Dagny");
        builder.endElement();
        builder.endElement();
        builder.endDocument();

        FlatNodeStore store = builder.build();

        NodeItem rootItem = new NodeItem(store, root);
        assertThat(rootItem.nodeId()).isEqualTo(root);
        assertThat(rootItem.nodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(rootItem.localName()).isEqualTo("book");
        assertThat(rootItem.stringValue()).isEqualTo("Dagny");

        NodeItem attrItem = new NodeItem(store, attr);
        assertThat(attrItem.nodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(attrItem.localName()).isEqualTo("isbn");
        assertThat(attrItem.stringValue()).isEqualTo("123-456");

        // Value equality and hashcode
        NodeItem sameRoot = new NodeItem(store, root);
        assertThat(rootItem).isEqualTo(sameRoot);
        assertThat(rootItem.hashCode()).isEqualTo(sameRoot.hashCode());
        assertThat(rootItem).isNotEqualTo(attrItem);
    }

    @Test
    void testNodeItemRecordComponentsAndEquality() {
        RecordComponent[] components = NodeItem.class.getRecordComponents();
        assertThat(components).hasSize(2);
        assertThat(components[0].getName()).isEqualTo("nodeStore");
        assertThat(components[1].getName()).isEqualTo("nodeId");

        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("elem");
        builder.endElement();
        builder.endDocument();
        FlatNodeStore store = builder.build();

        NodeItem item1 = new NodeItem(store, root);
        NodeItem item2 = NodeItem.of(store, root);

        assertThat(item1).isEqualTo(item2);
        assertThat(item1.hashCode()).isEqualTo(item2.hashCode());
    }

    @Test
    void testNodeIdentityAndPathInvariance() {
        // Document:
        // <root>
        //   <before/>
        //   <target id="123" xmlns:custom="http://custom.org">
        //     <child>inner</child>
        //   </target>
        //   <after/>
        // </root>
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);
        int doc = builder.startDocument();
        int root = builder.startElement("root");
        int before = builder.startElement("before");
        builder.endElement(); // before

        int target = builder.startElement("target");
        builder.addNamespaceDeclaration(target, "custom", "http://custom.org");
        int attrId = builder.addAttribute("id", "123");
        int child = builder.startElement("child");
        builder.addText("inner");
        builder.endElement(); // child
        builder.endElement(); // target

        int after = builder.startElement("after");
        builder.endElement(); // after

        builder.endElement(); // root
        builder.endDocument();

        FlatNodeStore store = builder.build();

        // Obtain node IDs reaching <target> via different traversal methods and axes:
        // 1. Direct next sibling of <before>
        int fromBefore = store.getNextSibling(before);
        // 2. Direct prev sibling of <after>
        int fromAfter = store.getPrevSibling(after);
        // 3. Parent of <child>
        int fromChildParent = store.getParent(child);
        // 4. AxisNavigator CHILD from <root>
        NodeSequence childAxisSeq = AxisNavigator.select(AxisKind.CHILD, store, root, NodeFilters.byLocalName("target"));
        int fromChildAxis = toList(childAxisSeq).get(0);
        // 5. AxisNavigator DESCENDANT from doc
        NodeSequence descAxisSeq = AxisNavigator.select(AxisKind.DESCENDANT, store, doc, NodeFilters.byLocalName("target"));
        int fromDescAxis = toList(descAxisSeq).get(0);
        // 6. AxisNavigator PARENT from <child>
        NodeSequence parentAxisSeq = AxisNavigator.select(AxisKind.PARENT, store, child, NodeFilters.anyNode());
        int fromParentAxis = toList(parentAxisSeq).get(0);
        // 7. AxisNavigator FOLLOWING_SIBLING from <before>
        NodeSequence followSibSeq = AxisNavigator.select(AxisKind.FOLLOWING_SIBLING, store, before, NodeFilters.byLocalName("target"));
        int fromFollowSibAxis = toList(followSibSeq).get(0);
        // 8. AxisNavigator PRECEDING_SIBLING from <after>
        NodeSequence precSibSeq = AxisNavigator.select(AxisKind.PRECEDING_SIBLING, store, after, NodeFilters.byLocalName("target"));
        int fromPrecSibAxis = toList(precSibSeq).get(0);
        // 9. AxisNavigator ANCESTOR from <child>
        NodeSequence ancestorSeq = AxisNavigator.select(AxisKind.ANCESTOR, store, child, NodeFilters.byLocalName("target"));
        int fromAncestorAxis = toList(ancestorSeq).get(0);

        List<NodeItem> items = List.of(
                NodeItem.of(store, target),
                NodeItem.of(store, fromBefore),
                NodeItem.of(store, fromAfter),
                NodeItem.of(store, fromChildParent),
                NodeItem.of(store, fromChildAxis),
                NodeItem.of(store, fromDescAxis),
                NodeItem.of(store, fromParentAxis),
                NodeItem.of(store, fromFollowSibAxis),
                NodeItem.of(store, fromPrecSibAxis),
                NodeItem.of(store, fromAncestorAxis)
        );

        // Verify that all items are strictly equal to one another and share identical hash codes
        NodeItem baseline = items.get(0);
        for (NodeItem item : items) {
            assertThat(item).isEqualTo(baseline);
            assertThat(baseline).isEqualTo(item);
            assertThat(item.hashCode()).isEqualTo(baseline.hashCode());
        }

        // Verify Set semantics: adding all distinct navigation items collapses to exactly 1 element
        Set<NodeItem> set = new HashSet<>(items);
        assertThat(set).hasSize(1);
        assertThat(set.contains(baseline)).isTrue();

        // Verify Map lookup semantics: lookup succeeds regardless of navigation path
        Map<NodeItem, String> map = new HashMap<>();
        map.put(items.get(0), "found");
        for (NodeItem item : items) {
            assertThat(map.get(item)).isEqualTo("found");
        }
    }

    @Test
    void testVirtualNamespaceNodeIdentityAndPathInvariance() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int elem = builder.startElement("elem");
        builder.addNamespaceDeclaration(elem, "test", "http://test.example.org");
        builder.endElement();
        builder.endDocument();

        FlatNodeStore store = builder.build();

        // 1. Obtain virtual namespace via iterateNamespaces
        List<Integer> fromStore = new ArrayList<>();
        store.iterateNamespaces(elem, (s, id) -> "test".equals(s.getLocalName(id)), fromStore::add);
        assertThat(fromStore).hasSize(1);
        int nsId1 = fromStore.get(0);

        // 2. Obtain virtual namespace via AxisNavigator.select(NAMESPACE)
        NodeSequence nsSeq = AxisNavigator.select(AxisKind.NAMESPACE, store, elem, NodeFilters.byLocalName("test"));
        List<Integer> fromAxis = toList(nsSeq);
        assertThat(fromAxis).hasSize(1);
        int nsId2 = fromAxis.get(0);

        // 3. Obtain virtual namespace from a second call
        List<Integer> fromStore2 = new ArrayList<>();
        store.iterateNamespaces(elem, (s, id) -> "test".equals(s.getLocalName(id)), fromStore2::add);
        int nsId3 = fromStore2.get(0);

        NodeItem item1 = NodeItem.of(store, nsId1);
        NodeItem item2 = NodeItem.of(store, nsId2);
        NodeItem item3 = NodeItem.of(store, nsId3);

        assertThat(item1).isEqualTo(item2);
        assertThat(item2).isEqualTo(item3);
        assertThat(item1.hashCode()).isEqualTo(item2.hashCode());
        assertThat(item2.hashCode()).isEqualTo(item3.hashCode());

        Set<NodeItem> set = new HashSet<>(List.of(item1, item2, item3));
        assertThat(set).hasSize(1);

        // Parent navigation from virtual namespace NodeItem yields element NodeItem
        int parentId = store.getParent(item1.nodeId());
        NodeItem parentItem = NodeItem.of(store, parentId);
        assertThat(parentItem).isEqualTo(NodeItem.of(store, elem));
    }

    private static List<Integer> toList(NodeSequence seq) {
        List<Integer> list = new ArrayList<>();
        seq.forEachNodeId(list::add);
        return list;
    }
}
