// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.streaming.StaxStreamCursor;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.AccumulatorDefinition;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DynamicContext;
import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.transform.RuleBook;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamReader;
import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StreamFocusXPathTest {

    private static StreamContext createStreamContext(String xml) throws Exception {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        XMLStreamReader reader = factory.createXMLStreamReader(new StringReader(xml));
        StaxStreamCursor cursor = new StaxStreamCursor(reader);
        return new StreamContext(cursor);
    }

    @Test
    @DisplayName("Controller manages active StreamContext and executes motionless XPath queries on StreamedNodeItem")
    void testControllerStreamContextAndXPathEvaluation() throws Exception {
        String xml = "<item id=\"item-42\" status=\"active\" xmlns=\"http://example.com/ns\"/>";
        try (StreamContext streamCtx = createStreamContext(xml)) {
            streamCtx.next(); // <item>
            StreamedNodeItem item = streamCtx.currentNode();

            Controller controller = new Controller(Executable.empty(), DynamicContext.standard());
            controller.pushStreamContext(streamCtx);

            try {
                assertThat(controller.hasStreamContext()).isTrue();
                assertThat(controller.currentStreamedNode()).isSameAs(item);

                // 1. Evaluate motionless attribute step: @id
                XPathNode idAst = XPathParser.parse("@id");
                Sequence idSeq = controller.evalSequence(item, idAst);
                assertThat(idSeq).isNotNull();
                assertThat(idSeq.head().stringValue()).isEqualTo("item-42");

                // 2. Evaluate motionless name functions
                XPathNode localNameAst = XPathParser.parse("local-name()");
                assertThat(controller.evalSequence(item, localNameAst)).isEqualTo(StringValue.of("item"));

                XPathNode nsUriAst = XPathParser.parse("namespace-uri()");
                assertThat(controller.evalSequence(item, nsUriAst)).isEqualTo(AnyUriValue.of("http://example.com/ns"));

                // 3. Evaluate boolean predicate on motionless attributes: @status = 'active'
                XPathNode predAst = XPathParser.parse("@status = 'active'");
                Sequence predRes = controller.evalSequence(item, predAst);
                assertThat(predRes.head().stringValue()).isEqualTo("true");

                XPathNode falsePredAst = XPathParser.parse("@status = 'inactive'");
                Sequence falsePredRes = controller.evalSequence(item, falsePredAst);
                assertThat(falsePredRes.head().stringValue()).isEqualTo("false");

                // 4. Pattern matching on StreamedNodeItem
                XPathNode patternAst = XPathParser.parse("Q{http://example.com/ns}item[@status = 'active']");
                assertThat(controller.matchesPattern(item, patternAst)).isTrue();

                XPathNode wildcardPattern = XPathParser.parse("*[@id = 'item-42']");
                assertThat(controller.matchesPattern(item, wildcardPattern)).isTrue();

                XPathNode nonMatchingPattern = XPathParser.parse("item[@status = 'closed']");
                assertThat(controller.matchesPattern(item, nonMatchingPattern)).isFalse();

            } finally {
                controller.popStreamContext();
                assertThat(controller.hasStreamContext()).isFalse();
            }
        }
    }

    @Test
    @DisplayName("XPath accumulator-before and accumulator-after resolve directly via StreamContext")
    void testAccumulatorFunctionsInStreamingMode() throws Exception {
        String xml = "<doc><row num=\"1\"/><row num=\"2\"/></doc>";
        AccumulatorDefinition accDef = new AccumulatorDefinition() {
            @Override public String name() { return "row-count"; }
            @Override public String qnameKey() { return "row-count"; }
            @Override public String asType() { return "xs:integer"; }
            @Override public boolean streamable() { return true; }
            @Override public int importPrecedence() { return 0; }
            @Override public Sequence evaluateInitialValue(Controller ctrl) { return IntegerValue.of(0); }
            @Override public Sequence evaluateStartTag(StreamedNodeItem node, Sequence currentVal, Controller ctrl) {
                if ("row".equals(node.localName())) {
                    long n = ((IntegerValue) currentVal.head()).asLong();
                    return IntegerValue.of(n + 1);
                }
                return currentVal;
            }
            @Override public Sequence evaluateEndTag(StreamedNodeItem node, Sequence currentVal, Controller ctrl) {
                if ("row".equals(node.localName())) {
                    long n = ((IntegerValue) currentVal.head()).asLong();
                    return IntegerValue.of(n * 10);
                }
                return currentVal;
            }
        };
        Executable exec = new Executable(
                StaticContext.empty(), List.of(), Map.of(),
                Map.of(StructuredQName.of("", "", "row-count"), accDef),
                RuleBook.empty(), null, List.of(), Map.of(), Map.of(), null, null, Map.of(),
                null, null, Map.of(), Map.of(), null, Map.of(), Map.of()
        );

        try (StreamContext streamCtx = createStreamContext(xml)) {
            Controller controller = new Controller(exec, DynamicContext.standard());
            controller.pushStreamContext(streamCtx);
            streamCtx.initAccumulators(controller, "#all");

            try {
                streamCtx.next(); // <doc>
                // Advance to <row num="1">
                streamCtx.nextChildElement(streamCtx.depth());

                XPathNode accBeforeAst = XPathParser.parse("accumulator-before('row-count')");
                Sequence beforeVal = controller.evalSequence(streamCtx.currentNode(), accBeforeAst);
                assertThat(beforeVal).isEqualTo(IntegerValue.of(1));

                streamCtx.next(); // </row>
                XPathNode accAfterAst = XPathParser.parse("accumulator-after('row-count')");
                Sequence afterVal = controller.evalSequence(streamCtx.currentNode(), accAfterAst);
                assertThat(afterVal).isEqualTo(IntegerValue.of(10));

            } finally {
                controller.popStreamContext();
            }
        }
    }
}
