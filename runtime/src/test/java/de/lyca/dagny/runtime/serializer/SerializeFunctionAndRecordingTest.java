// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SerializeFunctionAndRecordingTest {

    private static NodeItem buildSampleDoc() {
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(new NamePool());
        b.startDocument();
        int root = b.startElement("root");
        b.addAttribute("id", "1");
        b.startElement("code");
        b.addText("a < b & c");
        b.endElement();
        b.startElement("p");
        b.addText("a b");
        b.endElement();
        b.startElement("br");
        b.endElement();
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();
        return NodeItem.of(store, root);
    }

    private static MapItem mapOf(Object... kv) {
        Map<Item, Sequence> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            Item key = kv[i] instanceof Item it ? it : StringValue.of(String.valueOf(kv[i]));
            Sequence val = kv[i + 1] instanceof Sequence seq ? seq : StringValue.of(String.valueOf(kv[i + 1]));
            m.put(key, val);
        }
        return MapItem.of(m);
    }

    @Test
    void testSerializeMethodsXmlHtmlXhtmlTextJsonAndAdaptive() {
        NodeItem elem = buildSampleDoc();

        // Default 1-arg serialize (XML omits declaration; Map/Array auto-JSON)
        assertThat(SerializeFunctionSupport.serialize(elem).head().stringValue())
                .isEqualTo("<root id=\"1\"><code>a &lt; b &amp; c</code><p>a b</p><br></br></root>");
        assertThat(SerializeFunctionSupport.serialize(Sequence.empty()).head().stringValue()).isEmpty();
        assertThat(SerializeFunctionSupport.serialize(mapOf("a", IntegerValue.of(1))).head().stringValue())
                .isEqualTo("{\"a\":1}");
        assertThat(SerializeFunctionSupport.serialize(ArrayItem.of(IntegerValue.of(1), StringValue.of("x")))
                .head().stringValue()).isEqualTo("[1,\"x\"]");

        // HTML & XHTML & text methods via map options
        String html = SerializeFunctionSupport.serialize(elem,
                mapOf("method", "html", "html-version", DecimalValue.of("5.0"), "include-content-type", BooleanValue.FALSE))
                .head().stringValue();
        assertThat(html).contains("<code>a &lt; b &amp; c</code>").contains("<br>");

        String xhtml = SerializeFunctionSupport.serialize(elem,
                mapOf("method", "xhtml", "omit-xml-declaration", BooleanValue.TRUE))
                .head().stringValue();
        assertThat(xhtml).contains("<br />");

        String text = SerializeFunctionSupport.serialize(elem, mapOf("method", "text")).head().stringValue();
        assertThat(text).isEqualTo("a < b & ca b");

        // JSON with json-node-output-method and allow-duplicate-names
        MapItem nodeMap = mapOf("doc", elem, "flag", BooleanValue.TRUE, "empty", Sequence.empty());
        String jsonTextNodes = SerializeFunctionSupport.serialize(nodeMap,
                mapOf("method", "json", "json-node-output-method", "text", "allow-duplicate-names", BooleanValue.TRUE))
                .head().stringValue();
        assertThat(jsonTextNodes)
                .startsWith("{").endsWith("}")
                .contains("\"doc\":\"a < b & ca b\"")
                .contains("\"flag\":true")
                .contains("\"empty\":null");

        // Adaptive method with default separator, custom item-separator, #absent, and empty sequence
        Sequence seq = Sequence.of(IntegerValue.of(1), StringValue.of("hi"), BooleanValue.TRUE);
        assertThat(SerializeFunctionSupport.serialize(seq, mapOf("method", "adaptive")).head().stringValue())
                .isEqualTo("1\n\"hi\"\ntrue()");
        assertThat(SerializeFunctionSupport.serialize(seq, mapOf("method", "adaptive", "item-separator", " | "))
                .head().stringValue()).isEqualTo("1 | \"hi\" | true()");
        assertThat(SerializeFunctionSupport.serialize(seq, mapOf("method", "adaptive", "item-separator", "#absent"))
                .head().stringValue()).isEqualTo("1\"hi\"true()");
        assertThat(SerializeFunctionSupport.serialize(Sequence.empty(), mapOf("method", "adaptive"))
                .head().stringValue()).isEmpty();
    }

    @Test
    void testSerializeMapOptionsCdataCharMapsIndentDeclarationAndAllParams() {
        NodeItem elem = buildSampleDoc();
        MapItem charMap = mapOf("a", "ALPHA");
        MapItem opts = mapOf(
                "method", QNameValue.of("", "", "xml"),
                "omit-xml-declaration", BooleanValue.FALSE,
                "standalone", BooleanValue.TRUE,
                "version", "1.0",
                "encoding", "UTF-8",
                "indent", BooleanValue.TRUE,
                "byte-order-mark", BooleanValue.FALSE,
                "cdata-section-elements", Sequence.of(QNameValue.of("", "", "code"), QNameValue.of("p", "urn:x", "other")),
                "suppress-indentation", Sequence.of(QNameValue.of("", "", "code")),
                "use-character-maps", charMap,
                "doctype-public", "-//W3C//DTD Test//EN",
                "doctype-system", "test.dtd",
                "media-type", "application/xml",
                "escape-uri-attributes", BooleanValue.TRUE,
                "undeclare-prefixes", BooleanValue.FALSE,
                "normalization-form", "NFC",
                "build-tree", BooleanValue.TRUE,
                "json-node-output-method", QNameValue.of("ex", "urn:custom", "fmt"),
                IntegerValue.of(99), StringValue.of("non-string-key-ignored"),
                "ignored-empty", Sequence.empty(),
                "unknown-param", "ignored"
        );
        OutputProperties props = SerializeFunctionSupport.parseParams(opts);
        assertThat(props.method()).isEqualTo("xml");
        assertThat(props.standalone()).isEqualTo("yes");
        assertThat(props.indent()).isTrue();
        assertThat(props.cdataSectionElements()).contains("code", "Q{urn:x}other");
        assertThat(props.characterMaps()).containsEntry("a", "ALPHA");
        assertThat(props.jsonNodeOutputMethod()).isEqualTo("Q{urn:custom}fmt");

        String xml = SerializeFunctionSupport.serialize(elem, opts).head().stringValue();
        assertThat(xml).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        assertThat(xml).contains("<!DOCTYPE root PUBLIC \"-//W3C//DTD Test//EN\" \"test.dtd\">");
        assertThat(xml).contains("<![CDATA[a < b & c]]>").contains("<p>ALPHA b</p>");

        // standalone string values: "omit", "no", boolean false
        assertThat(SerializeFunctionSupport.parseParams(mapOf("standalone", UntypedAtomic.of("omit"))).standalone())
                .isEqualTo("omit");
        assertThat(SerializeFunctionSupport.parseParams(
                mapOf("omit-xml-declaration", BooleanValue.FALSE, "standalone", BooleanValue.FALSE)).standalone())
                .isEqualTo("no");
    }

    @Test
    void testSerializeWithOutputSerializationParametersElementAndDocument() {
        String ns = SerializationParameterParser.SERIALIZATION_NS;
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(new NamePool());
        int doc = b.startDocument();
        int params = b.startElement("output", ns, "serialization-parameters");
        b.addNamespaceDeclaration(params, "output", ns);
        b.startElement("output", ns, "method");
        b.addAttribute("value", "xml");
        b.endElement();
        b.startElement("output", ns, "indent");
        b.addAttribute("value", "yes");
        b.endElement();
        b.startElement("output", ns, "cdata-section-elements");
        b.addAttribute("value", "code");
        b.endElement();
        b.startElement("output", ns, "use-character-maps");
        b.startElement("output", ns, "character-map");
        b.addAttribute("character", "b");
        b.addAttribute("map-string", "BETA");
        b.endElement();
        b.endElement();
        b.endElement();
        b.endDocument();
        FlatNodeStore paramStore = b.build();

        NodeItem sample = buildSampleDoc();
        String fromElem = SerializeFunctionSupport.serialize(sample, NodeItem.of(paramStore, params)).head().stringValue();
        String fromDoc = SerializeFunctionSupport.serialize(sample, NodeItem.of(paramStore, doc)).head().stringValue();
        assertThat(fromElem).isEqualTo(fromDoc);
        assertThat(fromElem).doesNotStartWith("<?xml")
                .contains("<![CDATA[a < b & c]]>")
                .contains("<p>a BETA</p>");
    }

    @Test
    void testSerializeErrorCodesSepmSenrSereAndXpty() {
        // XPTY0004: invalid params cardinality/type and map value type errors
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(Sequence.of(IntegerValue.of(1), IntegerValue.of(2))))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(IntegerValue.of(1)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("indent", "yes")))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("indent", Sequence.of(BooleanValue.TRUE, BooleanValue.FALSE))))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("encoding", IntegerValue.of(8))))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("html-version", "5.0")))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("method", IntegerValue.of(1))))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("standalone", IntegerValue.of(1))))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("cdata-section-elements", "code")))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("use-character-maps", "not-a-map")))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("use-character-maps", mapOf(IntegerValue.of(1), "a"))))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("use-character-maps", mapOf("a", IntegerValue.of(1)))))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // SEPM0016: invalid method, blank encoding, invalid standalone, char-map key length != 1, invalid doctype-public
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("method", "yaml")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SEPM0016");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("method", QNameValue.of("", "", "yaml"))))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SEPM0016");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("encoding", "   ")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SEPM0016");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("standalone", "maybe")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SEPM0016");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(mapOf("use-character-maps", mapOf("ab", "x"))))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SEPM0016");

        // SEPM0017: wrong root element for serialization-parameters; XPTY0004 for text node
        FlatNodeStoreBuilder bad = new FlatNodeStoreBuilder(new NamePool());
        bad.startDocument();
        int wrongElem = bad.startElement("wrong");
        int attrNode = bad.addAttribute("a", "1");
        int textNode = bad.addText("txt");
        bad.endElement();
        bad.endDocument();
        FlatNodeStore badStore = bad.build();
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(NodeItem.of(badStore, wrongElem)))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SEPM0017");
        assertThatThrownBy(() -> SerializeFunctionSupport.parseParams(NodeItem.of(badStore, textNode)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // SENR0001: attribute or namespace node (NodeItem and StreamedNodeItem) with xml method
        assertThatThrownBy(() -> SerializeFunctionSupport.serialize(NodeItem.of(badStore, attrNode), mapOf("method", "xml")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SENR0001");
        StreamedNodeItem streamedAttr = new StreamedNodeItem(null, NodeKind.ATTRIBUTE, 1, "", "a", "", "1");
        assertThatThrownBy(() -> SerializeFunctionSupport.serialize(streamedAttr, mapOf("method", "xml")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SENR0001");

        // SERE0020 / SERE0021 / SERE0023 in JSON method
        MapItem jsonOpts = mapOf("method", "json");
        assertThatThrownBy(() -> SerializeFunctionSupport.serialize(DoubleValue.of(Double.NaN), jsonOpts))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SERE0020");
        assertThatThrownBy(() -> SerializeFunctionSupport.serialize(FloatValue.of(Float.POSITIVE_INFINITY), jsonOpts))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SERE0020");
        assertThatThrownBy(() -> SerializeFunctionSupport.serialize(Sequence.of(IntegerValue.of(1), IntegerValue.of(2)), jsonOpts))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SERE0023");
        FunctionItem fnItem = new FunctionItem() {
            @Override public int arity() { return 0; }
            @Override public Sequence invoke(List<Sequence> args) { return Sequence.empty(); }
            @Override public String stringValue() { return ""; }
        };
        assertThatThrownBy(() -> SerializeFunctionSupport.serialize(fnItem, jsonOpts))
                .isInstanceOf(DynamicError.class).hasMessageContaining("SERE0021");
    }

    @Test
    void testRecordingXmlSerializerRecordReplayPopulatedAndTryRollback() {
        RecordingXmlSerializer rec = new RecordingXmlSerializer(true);
        assertThat(rec.isValueOfCapture()).isTrue();
        assertThat(rec.hasContent()).isFalse();
        assertThat(rec.isPopulated()).isFalse();
        assertThat(rec.recordedText()).isEmpty();
        assertThat(rec.recordedMessageContent()).isEmpty();

        rec.startElement("p", "item", "urn:p");
        rec.namespace("p", "urn:p");
        rec.attribute("id", (CharSequence) "42");
        rec.characters("hello ", false);
        rec.characters("<raw>", true);
        rec.atomicValue("world");
        rec.comment("note");
        rec.processingInstruction("pi", "val");
        rec.endElement("p", "item");

        assertThat(rec.hasContent()).isTrue();
        assertThat(rec.isPopulated()).isTrue();
        assertThat(rec.getRecords()).hasSize(9);
        assertThat(rec.recordedText(" ")).isEqualTo("hello <raw> world");
        assertThat(rec.recordedMessageContent())
                .contains("<p>").contains("hello <raw>world<!--note--><?pi val?>").contains("</p>");

        // Replay onto XmlSerializer (with CDATA section element on "item")
        StringWriter sw = new StringWriter();
        OutputProperties props = new OutputProperties(
                "xml", false, java.util.Set.of("Q{urn:p}item"), null, null, "UTF-8",
                false, null, true, null, "1.0", Map.of());
        XmlSerializer target = new XmlSerializer(sw, props);
        rec.replay(target);
        target.ensureDocumentEnded();
        assertThat(sw.toString())
                .contains("<p:item xmlns:p=\"urn:p\" id=\"42\">")
                .contains("<![CDATA[hello ]]>")
                .contains("<raw>")
                .contains("<![CDATA[world]]><!--note--><?pi val?></p:item>");

        // Replay items & replayPopulated filtering empty values/items onto CaptureSerializer and RecordingXmlSerializer
        RecordingXmlSerializer itemRec = new RecordingXmlSerializer();
        itemRec.atomicValue("");
        itemRec.characters("", false);
        itemRec.item(StringValue.EMPTY);
        itemRec.item(MapItem.EMPTY);
        itemRec.item(ArrayItem.EMPTY);
        assertThat(itemRec.isPopulated()).isFalse();

        itemRec.recordItem(IntegerValue.of(7));
        itemRec.item(mapOf("k", "v"));
        assertThat(itemRec.isPopulated()).isTrue();
        assertThat(itemRec.getRecordedItems()).hasSize(5);

        RecordingXmlSerializer recTarget = new RecordingXmlSerializer();
        itemRec.replayPopulated(recTarget);
        assertThat(recTarget.getRecordedItems()).hasSize(2);

        // Element population: empty element with only namespace/empty text is unpopulated; nested element is populated
        RecordingXmlSerializer emptyElem = new RecordingXmlSerializer();
        emptyElem.startElement("", "empty");
        emptyElem.namespace("x", "urn:x");
        emptyElem.characters("", false);
        emptyElem.endElement();
        assertThat(emptyElem.isPopulated()).isFalse();

        RecordingXmlSerializer nestedElem = new RecordingXmlSerializer();
        nestedElem.startElement("", "outer");
        nestedElem.startElement("", "inner");
        nestedElem.endElement();
        nestedElem.endElement();
        assertThat(nestedElem.isPopulated()).isTrue();

        // xsl:try rollback pattern: buffer into RecordingXmlSerializer, discard on failure, keep target clean
        StringWriter committed = new StringWriter();
        XmlSerializer mainOut = new XmlSerializer(committed, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
        mainOut.startElement("", "result", "");

        RecordingXmlSerializer tryBuf = new RecordingXmlSerializer(mainOut);
        try {
            tryBuf.startElement("", "partial", "");
            tryBuf.characters("will-be-rolled-back", false);
            throw new DynamicError("FOER0000", "simulated xsl:try failure");
        } catch (DynamicError expected) {
            // Rollback: simply do not replay tryBuf; replay catch output instead
            RecordingXmlSerializer catchBuf = new RecordingXmlSerializer(mainOut);
            catchBuf.startElement("", "recovered", "");
            catchBuf.characters(expected.errorCode(), false);
            catchBuf.endElement();
            catchBuf.replay(mainOut);
        }
        mainOut.endElement();
        mainOut.ensureDocumentEnded();
        assertThat(committed.toString()).isEqualTo("<result><recovered>FOER0000</recovered></result>");

        // Parent serializer validation for depth-0 attribute/namespace after child content (XTDE0410)
        StringWriter errSw = new StringWriter();
        XmlSerializer errParent = new XmlSerializer(errSw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
        errParent.startElement("", "e", "");
        errParent.characters("child", false);
        RecordingXmlSerializer childRec = new RecordingXmlSerializer(errParent);
        assertThatThrownBy(() -> childRec.attribute("late", "1"))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE0410");
        assertThatThrownBy(() -> childRec.namespace("p", "urn:p"))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE0410");
    }
}
