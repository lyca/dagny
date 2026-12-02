// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;

class PatternRuntimeHelperTest {

    @Test
    void testMatchesNameChecksKindLocalNameAndUri() throws Exception {
        String xml = """
                <root xmlns:x="urn:x">
                  <item id="a"/>
                  <x:item x:id="b"/>
                </root>
                """;
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        int root = store.getFirstChild(0);
        int plainItem = store.getFirstChild(root);
        while (store.getNodeKind(plainItem) != NodeKind.ELEMENT) {
            plainItem = store.getNextSibling(plainItem);
        }
        int nsItem = store.getNextSibling(plainItem);
        while (store.getNodeKind(nsItem) != NodeKind.ELEMENT) {
            nsItem = store.getNextSibling(nsItem);
        }
        int plainAttr = store.getFirstAttribute(plainItem);
        int nsAttr = store.getFirstAttribute(nsItem);

        assertThat(PatternRuntimeHelper.matchesName(store, plainItem, "", "item", NodeKind.ELEMENT)).isTrue();
        assertThat(PatternRuntimeHelper.matchesName(store, plainItem, null, "item", NodeKind.ELEMENT)).isTrue();
        assertThat(PatternRuntimeHelper.matchesName(store, plainItem, "urn:x", "item", NodeKind.ELEMENT)).isFalse();
        assertThat(PatternRuntimeHelper.matchesName(store, plainItem, "", "item", NodeKind.ATTRIBUTE)).isFalse();
        assertThat(PatternRuntimeHelper.matchesName(store, plainItem, "", "item", (byte) -1)).isTrue();

        assertThat(PatternRuntimeHelper.matchesName(store, nsItem, "urn:x", "item", NodeKind.ELEMENT)).isTrue();
        assertThat(PatternRuntimeHelper.matchesName(store, nsItem, "", "item", NodeKind.ELEMENT)).isFalse();

        assertThat(PatternRuntimeHelper.matchesName(store, plainAttr, "", "id", NodeKind.ATTRIBUTE)).isTrue();
        assertThat(PatternRuntimeHelper.matchesName(store, nsAttr, "urn:x", "id", NodeKind.ATTRIBUTE)).isTrue();
        assertThat(PatternRuntimeHelper.matchesName(store, nsAttr, "", "id", NodeKind.ATTRIBUTE)).isFalse();
        assertThat(PatternRuntimeHelper.matchesName(store, -1, "", "item", NodeKind.ELEMENT)).isFalse();
    }

    @Test
    void testMatchAncestorStepWithAndWithoutDocumentParentRequirement() throws Exception {
        String xml = """
                <root xmlns:x="urn:x">
                  <section>
                    <x:item>leaf</x:item>
                  </section>
                </root>
                """;
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        int root = store.getFirstChild(0);
        int section = store.getFirstChild(root);
        while (store.getNodeKind(section) != NodeKind.ELEMENT) {
            section = store.getNextSibling(section);
        }
        int xItem = store.getFirstChild(section);
        while (store.getNodeKind(xItem) != NodeKind.ELEMENT) {
            xItem = store.getNextSibling(xItem);
        }

        assertThat(PatternRuntimeHelper.matchAncestorStep(store, xItem, "", "root", true)).isTrue();
        assertThat(PatternRuntimeHelper.matchAncestorStep(store, xItem, "", "section", false)).isTrue();
        assertThat(PatternRuntimeHelper.matchAncestorStep(store, xItem, "", "section", true)).isFalse();
        assertThat(PatternRuntimeHelper.matchAncestorStep(store, xItem, "urn:x", "section", false)).isFalse();
        assertThat(PatternRuntimeHelper.matchAncestorStep(store, root, "", "root", false)).isFalse();
    }

    @Test
    void testSequenceContainsNodeHandlesNodeItemNodeSequenceAndStoreIdentity() throws Exception {
        FlatNodeStore storeA = new XmlTreeLoader().load(new StringReader("<a id='1'><b/></a>"));
        FlatNodeStore storeB = new XmlTreeLoader().load(new StringReader("<a id='1'><b/></a>"));
        int rootA = storeA.getFirstChild(0);
        int childA = storeA.getFirstChild(rootA);

        NodeItem itemA = NodeItem.of(storeA, childA);
        NodeSequence seqA = NodeSequence.of(storeA, new int[] { rootA, childA }, 2);

        assertThat(PatternRuntimeHelper.sequenceContainsNode(itemA, storeA, childA)).isTrue();
        assertThat(PatternRuntimeHelper.sequenceContainsNode(itemA, storeB, childA)).isFalse();
        assertThat(PatternRuntimeHelper.sequenceContainsNode(seqA, storeA, childA)).isTrue();
        assertThat(PatternRuntimeHelper.sequenceContainsNode(seqA, storeA, NodeStore.NULL_NODE)).isFalse();
        assertThat(PatternRuntimeHelper.sequenceContainsNode(seqA, storeB, childA)).isFalse();
    }
}
