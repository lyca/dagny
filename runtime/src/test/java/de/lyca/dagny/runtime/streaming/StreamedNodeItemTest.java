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
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamReader;
import java.io.StringReader;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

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
}
