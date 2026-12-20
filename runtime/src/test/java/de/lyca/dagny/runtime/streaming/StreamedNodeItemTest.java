// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.fn.NodePathFunctions;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.type.AnyNodeType;
import de.lyca.dagny.runtime.type.AttributeTest;
import de.lyca.dagny.runtime.type.CommentTest;
import de.lyca.dagny.runtime.type.ElementTest;
import de.lyca.dagny.runtime.type.PiTest;
import de.lyca.dagny.runtime.type.TextTest;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamReader;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamedNodeItemTest {

    private static StreamContext createStreamContext(String xml) throws Exception {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        XMLStreamReader reader = factory.createXMLStreamReader(new StringReader(xml));
        StaxStreamCursor cursor = new StaxStreamCursor(reader);
        return new StreamContext(cursor);
    }

    @Test
    @DisplayName("StreamedNodeItem exposes motionless element properties and zero-allocation attribute access")
    void testElementAndAttributeAccess() throws Exception {
        String xml = "<ns:book xmlns:ns=\"http://example.org/ns\" id=\"b1\" category=\"fiction\"/>";
        try (StreamContext ctx = createStreamContext(xml)) {
            ctx.next(); // At <ns:book>
            StreamedNodeItem book = ctx.currentNode();

            assertThat(book.nodeKind()).isEqualTo(NodeKind.ELEMENT);
            assertThat(book.localName()).isEqualTo("book");
            assertThat(book.prefix()).isEqualTo("ns");
            assertThat(book.uri()).isEqualTo("http://example.org/ns");
            assertThat(book.qName()).isEqualTo("ns:book");
            assertThat(book.depth()).isEqualTo(1);

            // Motionless direct attribute access
            assertThat(book.getAttributeValue("id")).isEqualTo("b1");
            assertThat(book.getAttributeValue("category")).isEqualTo("fiction");
            assertThat(book.getAttributeValue("absent")).isNull();

            // Motionless attribute representations
            List<StreamedNodeItem> attrs = book.attributes();
            assertThat(attrs).hasSize(2);
            StreamedNodeItem idAttr = book.getAttribute("id");
            assertThat(idAttr).isNotNull();
            assertThat(idAttr.nodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
            assertThat(idAttr.localName()).isEqualTo("id");
            assertThat(idAttr.stringValue()).isEqualTo("b1");
        }
    }

    @Test
    @DisplayName("StreamedNodeItem matches XDM ItemTypes via XdmNode")
    void testItemTypeMatching() throws Exception {
        String xml = "<root status=\"open\"><child>hello</child><!-- c --><?target data?></root>";
        try (StreamContext ctx = createStreamContext(xml)) {
            ctx.next(); // <root>
            StreamedNodeItem root = ctx.currentNode();

            // AnyNodeType matching
            assertThat(AnyNodeType.INSTANCE.matches(root)).isTrue();

            // ElementTest matching
            assertThat(new ElementTest("root").matches(root)).isTrue();
            assertThat(new ElementTest("other").matches(root)).isFalse();
            assertThat(ElementTest.ANY.matches(root)).isTrue();

            // Attribute matching
            StreamedNodeItem statusAttr = root.getAttribute("status");
            assertThat(statusAttr).isNotNull();
            assertThat(new AttributeTest("status").matches(statusAttr)).isTrue();
            assertThat(new AttributeTest("id").matches(statusAttr)).isFalse();
            assertThat(AttributeTest.ANY.matches(statusAttr)).isTrue();
            assertThat(AnyNodeType.INSTANCE.matches(statusAttr)).isTrue();

            // Child element matching
            ctx.nextChildElement(root.depth()); // <child>
            StreamedNodeItem child = ctx.currentNode();
            assertThat(new ElementTest("child").matches(child)).isTrue();

            // Text matching
            ctx.next(); // text inside child
            StreamedNodeItem text = ctx.currentNode();
            assertThat(TextTest.INSTANCE.matches(text)).isTrue();
            assertThat(ElementTest.ANY.matches(text)).isFalse();

            // Comment matching
            ctx.next(); // end child
            ctx.next(); // comment
            StreamedNodeItem comment = ctx.currentNode();
            assertThat(CommentTest.INSTANCE.matches(comment)).isTrue();

            // PI matching
            ctx.next(); // PI
            StreamedNodeItem pi = ctx.currentNode();
            assertThat(new PiTest("target").matches(pi)).isTrue();
            assertThat(new PiTest("wrong").matches(pi)).isFalse();
            assertThat(PiTest.INSTANCE.matches(pi)).isTrue();
        }
    }

    @Test
    @DisplayName("NodePathFunctions name(), localName(), namespaceUri(), nodeName() work seamlessly with StreamedNodeItem")
    void testNodePathFunctionsIntegration() throws Exception {
        String xml = "<m:order xmlns:m=\"http://shop.com/orders\" code=\"XYZ\">content</m:order>";
        try (StreamContext ctx = createStreamContext(xml)) {
            ctx.next(); // <m:order>
            StreamedNodeItem order = ctx.currentNode();

            assertThat(NodePathFunctions.name(order)).isEqualTo(StringValue.of("m:order"));
            assertThat(NodePathFunctions.localName(order)).isEqualTo(StringValue.of("order"));
            assertThat(NodePathFunctions.namespaceUri(order)).isEqualTo(AnyUriValue.of("http://shop.com/orders"));
            assertThat(NodePathFunctions.nodeName(order)).isEqualTo(QNameValue.of("m", "http://shop.com/orders", "order"));

            // Attribute node functions
            StreamedNodeItem codeAttr = order.getAttribute("code");
            assertThat(codeAttr).isNotNull();
            assertThat(NodePathFunctions.localName(codeAttr)).isEqualTo(StringValue.of("code"));
            assertThat(NodePathFunctions.name(codeAttr)).isEqualTo(StringValue.of("code"));
            assertThat(NodePathFunctions.namespaceUri(codeAttr)).isEqualTo(AnyUriValue.EMPTY);
        }
    }

    @Test
    @DisplayName("StreamedNodeItem supports materializeSubtree, snapshot, stringValue, and factory helpers")
    void testMaterializeSnapshotStringValueAndFactories() throws Exception {
        // Element stringValue consumes and caches text
        try (StreamContext ctx = createStreamContext("<root><item id='1'>hello</item></root>")) {
            ctx.next(); // <root>
            ctx.next(); // <item>
            StreamedNodeItem item = ctx.currentNode();
            assertThat(item.stringValue()).isEqualTo("hello");
            assertThat(item.stringValue()).isEqualTo("hello");
        }

        // Document materializeSubtree and snapshot
        try (StreamContext ctx = createStreamContext("<root>abc</root>")) {
            NodeItem mat = ctx.currentNode().materializeSubtree();
            assertThat(mat.nodeKind()).isEqualTo(NodeKind.DOCUMENT);
            assertThat(mat.stringValue()).isEqualTo("abc");
        }
        try (StreamContext ctx = createStreamContext("<root><a id='1'>xyz</a></root>")) {
            ctx.next(); // <root>
            ctx.next(); // <a>
            StreamedNodeItem a = ctx.currentNode();
            StreamedNodeItem attr = a.getAttribute("id");
            NodeItem attrCopy = attr.materializeSubtree();
            assertThat(attrCopy.stringValue()).isEqualTo("1");
            NodeItem attrSnap = attr.snapshot();
            assertThat(attrSnap.stringValue()).isEqualTo("1");
            NodeItem elemSnap = a.snapshot();
            assertThat(elemSnap.stringValue()).isEqualTo("xyz");
        }

        // Detached StreamedNodeItem factories, setAttributes, and error guards
        assertThat(StreamedNodeItem.forAncestor(null, null, 1)).isNull();
        StreamedNodeItem endNull = StreamedNodeItem.forEndElement(null, null, 1);
        assertThat(endNull.nodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(endNull.stringValue()).isEmpty();

        StaxStreamCursor.AncestorElement anc = new StaxStreamCursor.AncestorElement(
                "p", "urn:p", "box",
                List.of(new StaxStreamCursor.AncestorElement.AttributeData("", "", "k", "v")),
                Map.of(), new StringBuilder("body"));
        StreamedNodeItem endItem = StreamedNodeItem.forEndElement(null, anc, 2);
        assertThat(endItem.qName()).isEqualTo("p:box");
        assertThat(endItem.stringValue()).isEqualTo("body");
        assertThat(endItem.getAttributeValue("k")).isEqualTo("v");

        StreamedNodeItem attrItem = StreamedNodeItem.forAttribute(null, 2, "", "a", "", "val");
        assertThat(attrItem.attributes()).isEmpty();
        assertThat(attrItem.getAttributeValue("a")).isNull();
        assertThat(attrItem.getAttribute("a", null)).isNull();

        endItem.setAttributes(List.of(attrItem));
        assertThat(endItem.getAttributeValue("a")).isEqualTo("val");
        assertThat(endItem.getAttributeValue("missing")).isNull();
        assertThatThrownBy(endItem::materializeSubtree).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(endItem::snapshot).isInstanceOf(IllegalStateException.class);
    }
}
