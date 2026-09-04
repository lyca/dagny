package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import org.junit.jupiter.api.Test;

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
}
