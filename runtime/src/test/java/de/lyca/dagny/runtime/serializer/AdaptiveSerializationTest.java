// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdaptiveSerializationTest {

    @Test
    void atomicValuesStringsNumbersBooleansAndQNames() {
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(null, null)).isEqualTo("()");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(StringValue.of("a\"b"), OutputProperties.DEFAULT))
                .isEqualTo("\"a\"\"b\"");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(UntypedAtomic.of("raw\"val"), OutputProperties.DEFAULT))
                .isEqualTo("\"raw\"\"val\"");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(BooleanValue.TRUE, OutputProperties.DEFAULT))
                .isEqualTo("true()");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(BooleanValue.FALSE, OutputProperties.DEFAULT))
                .isEqualTo("false()");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(IntegerValue.of(42), OutputProperties.DEFAULT))
                .isEqualTo("42");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(DecimalValue.of("3.14"), OutputProperties.DEFAULT))
                .isEqualTo("3.14");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(DoubleValue.NaN, OutputProperties.DEFAULT))
                .isEqualTo("NaN");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(DoubleValue.of(Double.POSITIVE_INFINITY), OutputProperties.DEFAULT))
                .isEqualTo("INF");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(DoubleValue.of(Double.NEGATIVE_INFINITY), OutputProperties.DEFAULT))
                .isEqualTo("-INF");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(DoubleValue.of(1.5e20), OutputProperties.DEFAULT))
                .isEqualTo("1.5E20");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(FloatValue.of(2.5f), OutputProperties.DEFAULT))
                .isEqualTo("2.5");

        // QNames: prefixed, URI-only, unprefixed
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(QNameValue.of("p", "urn:x", "item"), OutputProperties.DEFAULT))
                .isEqualTo("p:item");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(QNameValue.of("", "urn:x", "item"), OutputProperties.DEFAULT))
                .isEqualTo("Q{urn:x}item");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(QNameValue.of("plain"), OutputProperties.DEFAULT))
                .isEqualTo("plain");
    }

    @Test
    void mapsArraysAndFunctionItems() {
        MapItem map = MapItem.EMPTY
                .put(StringValue.of("empty"), Sequence.empty())
                .put(StringValue.of("one"), IntegerValue.of(1))
                .put(StringValue.of("many"), Sequence.of(IntegerValue.of(2), StringValue.of("three")));
        String mapOut = AdaptiveSerializationSupport.serializeAdaptive(map, OutputProperties.DEFAULT);
        assertThat(mapOut).startsWith("map{").endsWith("}")
                .contains("\"empty\":()")
                .contains("\"one\":1")
                .contains("\"many\":(2,\"three\")");

        ArrayItem array = ArrayItem.of(
                Sequence.empty(),
                BooleanValue.TRUE,
                Sequence.of(IntegerValue.of(7), IntegerValue.of(8))
        );
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(array, OutputProperties.DEFAULT))
                .isEqualTo("[(),true(),(7,8)]");

        FunctionItem prefixedFn = new FunctionItem() {
            @Override public Sequence invoke(List<Sequence> args) { return Sequence.empty(); }
            @Override public int arity() { return 1; }
            @Override public QNameValue functionName() { return QNameValue.of("fn", "http://www.w3.org/2005/xpath-functions", "count"); }
        };
        FunctionItem uriOnlyFn = new FunctionItem() {
            @Override public Sequence invoke(List<Sequence> args) { return Sequence.empty(); }
            @Override public int arity() { return 2; }
            @Override public QNameValue functionName() { return QNameValue.of("", "urn:custom", "calc"); }
        };
        FunctionItem localOnlyFn = new FunctionItem() {
            @Override public Sequence invoke(List<Sequence> args) { return Sequence.empty(); }
            @Override public int arity() { return 0; }
            @Override public QNameValue functionName() { return QNameValue.of("helper"); }
        };
        FunctionItem anonFn = new FunctionItem() {
            @Override public Sequence invoke(List<Sequence> args) { return Sequence.empty(); }
            @Override public int arity() { return 3; }
        };

        assertThat(AdaptiveSerializationSupport.serializeAdaptive(prefixedFn, OutputProperties.DEFAULT))
                .isEqualTo("fn:count#1");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(uriOnlyFn, OutputProperties.DEFAULT))
                .isEqualTo("Q{urn:custom}calc#2");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(localOnlyFn, OutputProperties.DEFAULT))
                .isEqualTo("helper#0");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(anonFn, OutputProperties.DEFAULT))
                .isEqualTo("(anonymous-function)#3");
    }

    @Test
    void nodesStandaloneAttributesNamespaceErrorStreamedNodesAndItemSeparator() {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
        int docId = b.startDocument();
        int elemId = b.startElement("", "", "item");
        b.addNamespaceDeclaration(elemId, "ns", "urn:ns");
        int attrId = b.addAttribute("", "", "a", "x&<\"\r\n\t");
        int commentId = b.addComment("note");
        int piId = b.addProcessingInstruction("pi", "v=1");
        int textId = b.addText("body");
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        assertThat(AdaptiveSerializationSupport.serializeAdaptive(NodeItem.of(store, docId), OutputProperties.DEFAULT))
                .contains("<item").contains("<!--note-->").contains("<?pi v=1?>").contains("body</item>");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(NodeItem.of(store, elemId), OutputProperties.DEFAULT))
                .contains("<item").contains("body</item>");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(NodeItem.of(store, commentId), OutputProperties.DEFAULT))
                .isEqualTo("<!--note-->");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(NodeItem.of(store, piId), OutputProperties.DEFAULT))
                .isEqualTo("<?pi v=1?>");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(NodeItem.of(store, textId), OutputProperties.DEFAULT))
                .isEqualTo("body");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(NodeItem.of(store, attrId), OutputProperties.DEFAULT))
                .isEqualTo("a=\"x&amp;&lt;&quot;&#xD;&#xA;&#x9;\"");
        assertThat(AdaptiveSerializationSupport.formatStandaloneAttribute(null, null)).isEqualTo("=\"\"");

        // Namespace node must raise SENR0001
        int virtualNsId = NodeStore.VIRTUAL_NS_BIT | 0;
        NodeItem nsNode = NodeItem.of(store, virtualNsId);
        assertThat(nsNode.nodeKind()).isEqualTo(NodeKind.NAMESPACE);
        assertThatThrownBy(() -> AdaptiveSerializationSupport.serializeAdaptive(nsNode, OutputProperties.DEFAULT))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("SENR0001");

        // StreamedNodeItem attribute & text
        StreamedNodeItem streamedAttr = StreamedNodeItem.forAttribute(null, 1, "p", "k", "urn:p", "a&b");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(streamedAttr, OutputProperties.DEFAULT))
                .isEqualTo("p:k=\"a&amp;b\"");
        StreamedNodeItem streamedText = new StreamedNodeItem(null, NodeKind.TEXT, 1, "", "", "", "streamed");
        assertThat(AdaptiveSerializationSupport.serializeAdaptive(streamedText, OutputProperties.DEFAULT))
                .isEqualTo("streamed");

        // End-to-end XmlSerializer with method="adaptive" and custom item-separator
        OutputProperties adaptiveProps = OutputProperties.DEFAULT
                .withMethod("adaptive")
                .withItemSeparator(" | ");
        StringWriter sw = new StringWriter();
        XmlSerializer ser = new XmlSerializer(sw, adaptiveProps);
        CopyRuntime.emitSequence(Sequence.of(
                IntegerValue.of(1),
                StringValue.of("hi"),
                BooleanValue.TRUE,
                ArrayItem.of(IntegerValue.of(9))
        ), ser);
        ser.ensureDocumentEnded();
        assertThat(sw.toString()).isEqualTo("1 | \"hi\" | true() | [9]");
    }
}
