// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.json;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonFunctionsTest {

    private static final int DEEP_NESTING = 5_000;

    @Test
    void parseJsonHandlesDeeplyNestedArraysWithoutStackOverflow() {
        StringBuilder json = new StringBuilder(DEEP_NESTING * 2 + 4);
        json.repeat('[', DEEP_NESTING);
        json.append("42");
        json.repeat(']', DEEP_NESTING);

        Sequence parsed = JsonParser.parse(StringValue.of(json.toString()));
        assertThat(parsed.size()).isEqualTo(1);

        Sequence current = parsed;
        for (int i = 0; i < DEEP_NESTING; i++) {
            assertThat(current.head()).isInstanceOf(ArrayItem.class);
            ArrayItem arr = (ArrayItem) current.head();
            assertThat(arr.arrayLength()).isEqualTo(1);
            current = arr.get(1);
        }
        assertThat(current.head()).isInstanceOf(DoubleValue.class);
        assertThat(((DoubleValue) current.head()).asDouble()).isEqualTo(42.0);
    }

    @Test
    void parseJsonHandlesDeeplyNestedObjectsWithoutStackOverflow() {
        StringBuilder json = new StringBuilder(DEEP_NESTING * 6 + 6);
        for (int i = 0; i < DEEP_NESTING; i++) {
            json.append("{\"a\":");
        }
        json.append("\"ok\"");
        json.repeat('}', DEEP_NESTING);

        Sequence parsed = JsonParser.parse(StringValue.of(json.toString()));
        assertThat(parsed.size()).isEqualTo(1);

        StringValue keyA = StringValue.of("a");
        Sequence current = parsed;
        for (int i = 0; i < DEEP_NESTING; i++) {
            assertThat(current.head()).isInstanceOf(MapItem.class);
            MapItem map = (MapItem) current.head();
            assertThat(map.mapSize()).isEqualTo(1);
            current = map.get(keyA);
        }
        assertThat(current.head().stringValue()).isEqualTo("ok");
    }

    @Test
    void parseJsonRespectsDuplicatesAndLiberalOptions() {
        String dupJson = "{\"k\":1,\"k\":2}";

        MapItem useFirst = MapItem.of(StringValue.of("duplicates"), StringValue.of("use-first"));
        MapItem resFirst = (MapItem) JsonParser.parse(StringValue.of(dupJson), useFirst).head();
        assertThat(((DoubleValue) resFirst.get(StringValue.of("k")).head()).asDouble()).isEqualTo(1.0);

        MapItem useLast = MapItem.of(StringValue.of("duplicates"), StringValue.of("use-last"));
        MapItem resLast = (MapItem) JsonParser.parse(StringValue.of(dupJson), useLast).head();
        assertThat(((DoubleValue) resLast.get(StringValue.of("k")).head()).asDouble()).isEqualTo(2.0);

        MapItem reject = MapItem.of(StringValue.of("duplicates"), StringValue.of("reject"));
        assertThatThrownBy(() -> JsonParser.parse(StringValue.of(dupJson), reject))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FOJS0003");

        MapItem liberal = MapItem.of(StringValue.of("liberal"), BooleanValue.TRUE);
        MapItem trailingObj = (MapItem) JsonParser.parse(StringValue.of("{\"a\":[1,2,],}"), liberal).head();
        ArrayItem arr = (ArrayItem) trailingObj.get(StringValue.of("a")).head();
        assertThat(arr.arrayLength()).isEqualTo(2);
    }

    @Test
    void xmlToJsonHandlesDeeplyNestedArraysWithoutStackOverflow() {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder();
        builder.startDocument();
        int rootId = builder.startElement("", XmlToJsonConverter.FN_URI, "array");
        builder.addNamespaceDeclaration(rootId, "", XmlToJsonConverter.FN_URI);
        for (int i = 1; i < DEEP_NESTING; i++) {
            builder.startElement("", XmlToJsonConverter.FN_URI, "array");
        }
        builder.startElement("", XmlToJsonConverter.FN_URI, "number");
        builder.addText("7");
        builder.endElement();
        for (int i = 0; i < DEEP_NESTING; i++) {
            builder.endElement();
        }
        builder.endDocument();

        FlatNodeStore store = builder.build();
        Sequence jsonSeq = XmlToJsonConverter.convert(NodeItem.of(store, store.getDocumentNode()), null);
        String json = jsonSeq.head().stringValue();

        StringBuilder expected = new StringBuilder(DEEP_NESTING * 2 + 1);
        expected.repeat('[', DEEP_NESTING);
        expected.append('7');
        expected.repeat(']', DEEP_NESTING);
        assertThat(json).isEqualTo(expected.toString());
    }

    @Test
    void xmlToJsonHandlesDeeplyNestedMapsWithoutStackOverflow() {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder();
        builder.startDocument();
        int rootId = builder.startElement("", XmlToJsonConverter.FN_URI, "map");
        builder.addNamespaceDeclaration(rootId, "", XmlToJsonConverter.FN_URI);
        for (int i = 1; i < DEEP_NESTING; i++) {
            builder.startElement("", XmlToJsonConverter.FN_URI, "map");
            builder.addAttribute("", "", "key", "a");
        }
        builder.startElement("", XmlToJsonConverter.FN_URI, "boolean");
        builder.addAttribute("", "", "key", "a");
        builder.addText("true");
        builder.endElement();
        for (int i = 0; i < DEEP_NESTING; i++) {
            builder.endElement();
        }
        builder.endDocument();

        FlatNodeStore store = builder.build();
        Sequence jsonSeq = XmlToJsonConverter.convert(NodeItem.of(store, store.getDocumentNode()), null);
        String json = jsonSeq.head().stringValue();

        StringBuilder expected = new StringBuilder(DEEP_NESTING * 6 + 4);
        for (int i = 0; i < DEEP_NESTING; i++) {
            expected.append("{\"a\":");
        }
        expected.append("true");
        expected.repeat('}', DEEP_NESTING);
        assertThat(json).isEqualTo(expected.toString());
    }
}
