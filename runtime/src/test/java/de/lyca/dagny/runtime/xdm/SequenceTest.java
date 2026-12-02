// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SequenceTest {

    @Test
    void testEmptySequence() {
        Sequence empty = Sequence.empty();

        assertThat(empty.isEmpty()).isTrue();
        assertThat(empty.size()).isEqualTo(0);
        assertThat(empty.head()).isNull();
        assertThat(empty.iterate().hasNext()).isFalse();

        assertThatThrownBy(() -> empty.itemAt(0))
                .isInstanceOf(IndexOutOfBoundsException.class);

        // Singleton identity
        assertThat(empty).isSameAs(Sequence.empty());
        assertThat(empty).isSameAs(EmptySequence.INSTANCE);
    }

    @Test
    void testItemIsSequenceOfLengthOne() {
        FlatNodeStore store = createSampleStore();
        NodeItem nodeItem = new NodeItem(store, 1);

        // An Item is itself a Sequence (zero wrapper allocation)
        Sequence seq = nodeItem;

        assertThat(seq.isEmpty()).isFalse();
        assertThat(seq.size()).isEqualTo(1);
        assertThat(seq.head()).isSameAs(nodeItem);
        assertThat(seq.itemAt(0)).isSameAs(nodeItem);

        assertThatThrownBy(() -> seq.itemAt(1))
                .isInstanceOf(IndexOutOfBoundsException.class);

        SequenceIterator it = seq.iterate();
        assertThat(it.hasNext()).isTrue();
        assertThat(it.next()).isSameAs(nodeItem);
        assertThat(it.hasNext()).isFalse();
    }

    @Test
    void testArraySequence() {
        FlatNodeStore store = createSampleStore();
        NodeItem item1 = new NodeItem(store, 1);
        NodeItem item2 = new NodeItem(store, 2);

        Sequence seq = Sequence.of(item1, item2);

        assertThat(seq.size()).isEqualTo(2);
        assertThat(seq.isEmpty()).isFalse();
        assertThat(seq.head()).isSameAs(item1);
        assertThat(seq.itemAt(0)).isSameAs(item1);
        assertThat(seq.itemAt(1)).isSameAs(item2);

        List<Item> collected = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            collected.add(it.next());
        }
        assertThat(collected).containsExactly(item1, item2);
    }

    @Test
    void testNodeSequenceWithPrimitiveArrays() {
        FlatNodeStore store = createSampleStore();
        int[] nodeIds = new int[]{1, 2, 3};

        NodeSequence nodeSeq = NodeSequence.of(store, nodeIds, 3);

        assertThat(nodeSeq.size()).isEqualTo(3);
        assertThat(nodeSeq.isEmpty()).isFalse();

        // Primitive iteration (zero Item allocations)
        List<Integer> visited = new ArrayList<>();
        nodeSeq.forEachNodeId(visited::add);
        assertThat(visited).containsExactly(1, 2, 3);

        // Lazy Item access
        Item item0 = nodeSeq.itemAt(0);
        assertThat(item0).isInstanceOf(NodeItem.class);
        NodeItem nodeItem0 = (NodeItem) item0;
        assertThat(nodeItem0.nodeId()).isEqualTo(1);
        assertThat(nodeItem0.nodeStore()).isSameAs(store);
    }

    @Test
    void testSequenceBuilderFlattening() {
        FlatNodeStore store = createSampleStore();
        NodeItem item1 = new NodeItem(store, 1);
        NodeItem item2 = new NodeItem(store, 2);
        NodeItem item3 = new NodeItem(store, 3);

        // In XDM: (item1, (item2, item3), empty) must be flattened to (item1, item2, item3)
        Sequence nested = Sequence.of(item2, item3);

        Sequence result = Sequence.builder()
                .add(item1)
                .addSequence(nested)
                .addSequence(Sequence.empty())
                .build();

        assertThat(result.size()).isEqualTo(3);
        assertThat(result.itemAt(0)).isEqualTo(item1);
        assertThat(result.itemAt(1)).isEqualTo(item2);
        assertThat(result.itemAt(2)).isEqualTo(item3);
    }

    private static FlatNodeStore createSampleStore() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        builder.startElement("root");
        builder.addAttribute("id", "test");
        builder.startElement("child");
        builder.addText("val");
        builder.endElement();
        builder.endElement();
        builder.endDocument();
        return builder.build();
    }
}
