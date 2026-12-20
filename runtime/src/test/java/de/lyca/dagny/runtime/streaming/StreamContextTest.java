// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.transform.AccumulatorDefinition;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DynamicContext;
import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.transform.RuleBook;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

            // Calling accumulator-before post-descent throws XTDE3400
            assertThatThrownBy(() -> ctx.getAccumulatorValue(accKey, false))
                    .isInstanceOf(DynamicError.class)
                    .satisfies(e -> assertThat(((DynamicError) e).getErrorCode()).isEqualTo("XTDE3400"));
        }
    }

    @Test
    @DisplayName("Accumulators support leaf rules, named filters, no-end-rules fast path, and XTDE3362/XTDE3340/XTDE3400")
    void testAccumulatorEdgeCasesAndErrors() throws Exception {
        AccumulatorDefinition leafAcc = new AccumulatorDefinition() {
            @Override public String name() { return "p:leaf"; }
            @Override public String qnameKey() { return "{urn:p}leaf"; }
            @Override public String asType() { return "xs:integer"; }
            @Override public boolean streamable() { return true; }
            @Override public boolean hasEndTagRules() { return false; }
            @Override public boolean hasLeafMatchRules() { return true; }
            @Override public int importPrecedence() { return 1; }
            @Override public Sequence evaluateInitialValue(Controller ctrl) { return IntegerValue.of(0); }
            @Override public Sequence evaluateLeaf(StreamedNodeItem node, Sequence cur, Controller ctrl) {
                long prev = ((IntegerValue) cur.head()).asLong();
                return IntegerValue.of(prev + node.stringValue().length());
            }
        };
        AccumulatorDefinition nonStreamAcc = new AccumulatorDefinition() {
            @Override public String name() { return "non-stream"; }
            @Override public String qnameKey() { return "non-stream"; }
            @Override public String asType() { return "xs:integer"; }
            @Override public boolean streamable() { return false; }
            @Override public int importPrecedence() { return 0; }
            @Override public Sequence evaluateInitialValue(Controller ctrl) { return IntegerValue.of(0); }
        };
        Executable exec = new Executable(
                StaticContext.empty(), List.of(), Map.of(),
                Map.of(StructuredQName.of("p", "urn:p", "leaf"), leafAcc,
                        StructuredQName.of("", "", "non-stream"), nonStreamAcc),
                RuleBook.empty(), null, List.of(), Map.of(), Map.of(), null, null, Map.of(),
                null, null, Map.of(), Map.of(), null, Map.of(), Map.of()
        );
        Controller controller = new Controller(exec, DynamicContext.standard());

        try (StreamContext ctx = createStreamContext("<doc>hello<!--xy--></doc>")) {
            ctx.initAccumulators(controller, "p:leaf");
            ctx.next(); // <doc>
            ctx.next(); // "hello" (length 5)
            assertThat(ctx.getAccumulatorValue("leaf", false)).isEqualTo(IntegerValue.of(5));
            assertThat(ctx.getAccumulatorValue("p:leaf", true)).isEqualTo(IntegerValue.of(5));
            ctx.next(); // comment "xy" (length 2)
            assertThat(ctx.getAccumulatorValue("leaf", false)).isEqualTo(IntegerValue.of(7));
            ctx.next(); // </doc>
            assertThat(ctx.getAccumulatorValue("leaf", true)).isEqualTo(IntegerValue.of(7));

            // Declared but not applicable -> XTDE3362; undeclared -> XTDE3340; null -> empty
            assertThatThrownBy(() -> ctx.getAccumulatorValue("non-stream", false))
                    .isInstanceOf(DynamicError.class)
                    .satisfies(e -> assertThat(((DynamicError) e).getErrorCode()).isEqualTo("XTDE3362"));
            assertThatThrownBy(() -> ctx.getAccumulatorValue("unknown", false))
                    .isInstanceOf(DynamicError.class)
                    .satisfies(e -> assertThat(((DynamicError) e).getErrorCode()).isEqualTo("XTDE3340"));
            assertThat(ctx.getAccumulatorValue(null, false).isEmpty()).isTrue();
        }

        // #none leaves accumulator inactive -> XTDE3362
        try (StreamContext ctx = createStreamContext("<doc/>")) {
            ctx.initAccumulators(controller, "#none");
            assertThatThrownBy(() -> ctx.getAccumulatorValue("p:leaf", false))
                    .isInstanceOf(DynamicError.class)
                    .satisfies(e -> assertThat(((DynamicError) e).getErrorCode()).isEqualTo("XTDE3362"));
        }

        // Circular dependency during start-tag evaluation -> XTDE3400
        StreamContext[] holder = new StreamContext[1];
        AccumulatorDefinition cyclic = new AccumulatorDefinition() {
            @Override public String name() { return "cyc"; }
            @Override public String qnameKey() { return "cyc"; }
            @Override public String asType() { return "xs:integer"; }
            @Override public boolean streamable() { return true; }
            @Override public int importPrecedence() { return 0; }
            @Override public Sequence evaluateInitialValue(Controller ctrl) { return IntegerValue.of(0); }
            @Override public Sequence evaluateStartTag(StreamedNodeItem n, Sequence cur, Controller ctrl) {
                return holder[0].getAccumulatorValue("cyc", false);
            }
        };
        Executable cycExec = new Executable(
                StaticContext.empty(), List.of(), Map.of(),
                Map.of(StructuredQName.of("", "", "cyc"), cyclic),
                RuleBook.empty(), null, List.of(), Map.of(), Map.of(), null, null, Map.of(),
                null, null, Map.of(), Map.of(), null, Map.of(), Map.of()
        );
        try (StreamContext ctx = createStreamContext("<doc/>")) {
            holder[0] = ctx;
            ctx.initAccumulators(new Controller(cycExec, DynamicContext.standard()), "#all");
            assertThatThrownBy(ctx::next)
                    .isInstanceOf(DynamicError.class)
                    .satisfies(e -> assertThat(((DynamicError) e).getErrorCode()).isEqualTo("XTDE3400"));
        }
    }

    @Test
    @DisplayName("getOrMaterializeDocument caches grounded document and nextChildNode traverses mixed content")
    void testGetOrMaterializeDocumentAndNextChildNode() throws Exception {
        try (StreamContext ctx = createStreamContext("<root><a>1</a></root>")) {
            NodeItem doc1 = ctx.getOrMaterializeDocument();
            NodeItem doc2 = ctx.getOrMaterializeDocument();
            assertThat(doc1).isSameAs(doc2);
            assertThat(doc1.stringValue()).isEqualTo("1");
        }
        try (StreamContext ctx = createStreamContext("<root>t1<a/>t2<!--c--><?p d?></root>")) {
            ctx.next(); // <root>
            int d = ctx.depth();
            int count = 0;
            while (ctx.nextChildNode(d)) {
                count++;
                if (ctx.currentNode().nodeKind() == NodeKind.ELEMENT) {
                    ctx.cursor().skipSubtree(ctx.depth());
                }
            }
            assertThat(count).isEqualTo(5);
        }
    }
}
