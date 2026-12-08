// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.transform.AccumulatorDefinition;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DynamicContext;
import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.transform.RuleBook;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StreamContextTest {

    private static StreamContext createStreamContext(String xml) throws Exception {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        XMLStreamReader reader = factory.createXMLStreamReader(new StringReader(xml));
        StaxStreamCursor cursor = new StaxStreamCursor(reader);
        return new StreamContext(cursor);
    }

    @Test
    @DisplayName("StreamContext tracks depth and currentNode across StAX events")
    void testDepthAndCurrentNodeTracking() throws Exception {
        String xml = "<root id=\"1\"><item seq=\"A\">text</item><!-- comment --><?pi data?></root>";
        try (StreamContext ctx = createStreamContext(xml)) {
            assertThat(ctx.depth()).isEqualTo(0);

            // Advance to <root>
            int event = ctx.next();
            assertThat(event).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(ctx.depth()).isEqualTo(1);
            StreamedNodeItem root = ctx.currentNode();
            assertThat(root.nodeKind()).isEqualTo(NodeKind.ELEMENT);
            assertThat(root.localName()).isEqualTo("root");
            assertThat(root.getAttributeValue("id")).isEqualTo("1");

            // Advance to <item>
            event = ctx.next();
            assertThat(event).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(ctx.depth()).isEqualTo(2);
            StreamedNodeItem item = ctx.currentNode();
            assertThat(item.localName()).isEqualTo("item");
            assertThat(item.getAttributeValue("seq")).isEqualTo("A");

            // Advance to text
            event = ctx.next();
            assertThat(event).isEqualTo(XMLStreamConstants.CHARACTERS);
            StreamedNodeItem text = ctx.currentNode();
            assertThat(text.nodeKind()).isEqualTo(NodeKind.TEXT);
            assertThat(text.stringValue()).isEqualTo("text");

            // Advance to </item>
            event = ctx.next();
            assertThat(event).isEqualTo(XMLStreamConstants.END_ELEMENT);
            assertThat(ctx.depth()).isEqualTo(1);

            // Advance to comment
            event = ctx.next();
            assertThat(event).isEqualTo(XMLStreamConstants.COMMENT);
            StreamedNodeItem comment = ctx.currentNode();
            assertThat(comment.nodeKind()).isEqualTo(NodeKind.COMMENT);
            assertThat(comment.stringValue()).isEqualTo(" comment ");

            // Advance to PI
            event = ctx.next();
            assertThat(event).isEqualTo(XMLStreamConstants.PROCESSING_INSTRUCTION);
            StreamedNodeItem pi = ctx.currentNode();
            assertThat(pi.nodeKind()).isEqualTo(NodeKind.PROCESSING_INSTRUCTION);
            assertThat(pi.localName()).isEqualTo("pi");
            assertThat(pi.stringValue()).isEqualTo("data");
        }
    }

    @Test
    @DisplayName("nextChildElement traverses only immediate child elements")
    void testNextChildElement() throws Exception {
        String xml = "<root><a id=\"1\"><sub1/></a><b id=\"2\"/><c id=\"3\"><sub2><sub3/></sub2></c></root>";
        try (StreamContext ctx = createStreamContext(xml)) {
            // Move to root
            ctx.next();
            assertThat(ctx.currentNode().localName()).isEqualTo("root");
            int rootDepth = ctx.depth();

            // Next child: <a>
            assertThat(ctx.nextChildElement(rootDepth)).isTrue();
            assertThat(ctx.currentNode().localName()).isEqualTo("a");
            assertThat(ctx.currentNode().getAttributeValue("id")).isEqualTo("1");

            // Next child: <b> (skips <sub1>)
            assertThat(ctx.nextChildElement(rootDepth)).isTrue();
            assertThat(ctx.currentNode().localName()).isEqualTo("b");
            assertThat(ctx.currentNode().getAttributeValue("id")).isEqualTo("2");

            // Next child: <c>
            assertThat(ctx.nextChildElement(rootDepth)).isTrue();
            assertThat(ctx.currentNode().localName()).isEqualTo("c");
            assertThat(ctx.currentNode().getAttributeValue("id")).isEqualTo("3");

            // No more children at root level
            assertThat(ctx.nextChildElement(rootDepth)).isFalse();
        }
    }

    @Test
    @DisplayName("StreamContext manages synchronized stream accumulators across depths")
    void testAccumulatorStateManagement() throws Exception {
        String xml = "<root><item/><other/></root>";
        AccumulatorDefinition accDef = new AccumulatorDefinition() {
            @Override public String name() { return "count-acc"; }
            @Override public String qnameKey() { return "count-acc"; }
            @Override public String asType() { return "xs:integer"; }
            @Override public boolean streamable() { return true; }
            @Override public int importPrecedence() { return 0; }
            @Override public Sequence evaluateInitialValue(Controller ctrl) { return IntegerValue.of(0); }
            @Override public Sequence evaluateStartTag(StreamedNodeItem node, Sequence currentVal, Controller ctrl) {
                return switch (node.localName()) {
                    case "root" -> IntegerValue.of(1);
                    case "item" -> IntegerValue.of(2);
                    default -> IntegerValue.of(((IntegerValue) currentVal.head()).asLong() + 1);
                };
            }
            @Override public Sequence evaluateEndTag(StreamedNodeItem node, Sequence currentVal, Controller ctrl) {
                return switch (node.localName()) {
                    case "item" -> IntegerValue.of(20);
                    case "other" -> IntegerValue.of(30);
                    default -> IntegerValue.of(100);
                };
            }
        };
        Executable exec = new Executable(
                StaticContext.empty(), List.of(), Map.of(),
                Map.of(StructuredQName.of("", "", "count-acc"), accDef),
                RuleBook.empty(), null, List.of(), Map.of(), Map.of(), null, null, Map.of(),
                null, null, Map.of(), Map.of(), null, Map.of(), Map.of()
        );
        Controller controller = new Controller(exec, DynamicContext.standard());

        try (StreamContext ctx = createStreamContext(xml)) {
            String accKey = "count-acc";
            ctx.initAccumulators(controller, "#all");

            // At document level
            assertThat(ctx.getAccumulatorValue(accKey, false)).isEqualTo(IntegerValue.of(0));

            // Root element enter (pre-descent)
            assertThat(ctx.next()).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(ctx.getAccumulatorValue(accKey, false)).isEqualTo(IntegerValue.of(1));

            // Child element enter (pre-descent)
            assertThat(ctx.next()).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(ctx.getAccumulatorValue(accKey, false)).isEqualTo(IntegerValue.of(2));

            // Child element exit (post-descent)
            assertThat(ctx.next()).isEqualTo(XMLStreamConstants.END_ELEMENT);
            assertThat(ctx.getAccumulatorValue(accKey, true)).isEqualTo(IntegerValue.of(20));

            // Second sibling element receives running value (20) -> pre-descent is 21
            assertThat(ctx.next()).isEqualTo(XMLStreamConstants.START_ELEMENT);
            assertThat(ctx.getAccumulatorValue(accKey, false)).isEqualTo(IntegerValue.of(21));

            // Second sibling element exit (post-descent)
            assertThat(ctx.next()).isEqualTo(XMLStreamConstants.END_ELEMENT);
            assertThat(ctx.getAccumulatorValue(accKey, true)).isEqualTo(IntegerValue.of(30));

            // Root element exit (post-descent)
            assertThat(ctx.next()).isEqualTo(XMLStreamConstants.END_ELEMENT);
            assertThat(ctx.getAccumulatorValue(accKey, true)).isEqualTo(IntegerValue.of(100));
        }
    }
}
