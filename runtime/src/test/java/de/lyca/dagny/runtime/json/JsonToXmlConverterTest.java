// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.json;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.fn.NodePathFunctions;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonToXmlConverterTest {

    @Test
    void escapeTrueAndFallbackRaisesFOJS0005() {
        FunctionItem fallback = new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                return StringValue.of("??");
            }

            @Override
            public int arity() {
                return 1;
            }
        };
        MapItem options = MapItem.builder()
                .put(StringValue.of("escape"), BooleanValue.TRUE)
                .put(StringValue.of("fallback"), fallback)
                .build();

        assertThatThrownBy(() -> JsonToXmlConverter.convert(StringValue.of("{\"a\":\"\\uDA00\"}"), options))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FOJS0005");
    }

    @Test
    void resultInheritsControllerBaseUri() throws Exception {
        Controller ctrl = new Controller();
        ctrl.pushBaseUri("https://example.org/tests/sample.xsl");
        Sequence baseUri = ctrl.call(() -> {
            Sequence doc = JsonToXmlConverter.convert(StringValue.of("true"), null);
            return NodePathFunctions.baseUri(doc);
        });
        assertThat(baseUri.isEmpty()).isFalse();
        assertThat(baseUri.head().stringValue()).isEqualTo("https://example.org/tests/sample.xsl");
    }

    @Test
    void escapeFalsePreservesCarriageReturnAndTabs() {
        Sequence doc = JsonToXmlConverter.convert(StringValue.of("\"\\\\\\/\\\"\\r\\t \""), null);
        NodeItem ni = (NodeItem) doc.head();
        int strElem = ni.nodeStore().getFirstChild(ni.nodeId());
        assertThat(ni.nodeStore().getLocalName(strElem)).isEqualTo("string");
        assertThat(ni.nodeStore().getStringValue(strElem)).isEqualTo("\\/\"\r\t ");
    }

    @Test
    void escapeTrueEscapesBackslashAndWhitespaceEscapes() {
        MapItem escapeOpt = MapItem.builder()
                .put(StringValue.of("escape"), BooleanValue.TRUE)
                .build();
        Sequence doc = JsonToXmlConverter.convert(StringValue.of("\"\\\\\\/\\\"\\r\\t \""), escapeOpt);
        NodeItem ni = (NodeItem) doc.head();
        int strElem = ni.nodeStore().getFirstChild(ni.nodeId());
        assertThat(ni.nodeStore().getStringValue(strElem)).isEqualTo("\\\\/\"\\r\\t ");
        assertThat(ni.nodeStore().getAttribute(strElem, "", "escaped")).isEqualTo("true");

        Sequence unicodeDoc = JsonToXmlConverter.convert(StringValue.of("\"\\u005C\\u000A\\u000D\\u0009\""), escapeOpt);
        NodeItem uni = (NodeItem) unicodeDoc.head();
        int uniElem = uni.nodeStore().getFirstChild(uni.nodeId());
        assertThat(uni.nodeStore().getStringValue(uniElem)).isEqualTo("\\\\\\n\\r\\t");
        assertThat(uni.nodeStore().getAttribute(uniElem, "", "escaped")).isEqualTo("true");
    }

    @Test
    void deepNestingJsonToXmlAndRoundtripWithoutStackOverflow() {
        int depth = 5_000;

        StringBuilder deepArray = new StringBuilder(depth * 2 + 2);
        deepArray.repeat('[', depth);
        deepArray.append("99");
        deepArray.repeat(']', depth);

        Sequence arrayDoc = JsonToXmlConverter.convert(StringValue.of(deepArray.toString()), null);
        Sequence arrayRoundtrip = XmlToJsonConverter.convert(arrayDoc, null);
        assertThat(arrayRoundtrip.head().stringValue()).isEqualTo(deepArray.toString());

        StringBuilder deepObj = new StringBuilder(depth * 6 + 4);
        for (int i = 0; i < depth; i++) {
            deepObj.append("{\"k\":");
        }
        deepObj.append("null");
        deepObj.repeat('}', depth);

        Sequence objDoc = JsonToXmlConverter.convert(StringValue.of(deepObj.toString()), null);
        Sequence objRoundtrip = XmlToJsonConverter.convert(objDoc, null);
        assertThat(objRoundtrip.head().stringValue()).isEqualTo(deepObj.toString());
    }

    @Test
    void roundtripSpecialXmlCharsAndSurrogates() {
        String json = "{\"<a&b\\\"\\r\\n\\t>\":\"<tag attr=\\\"x&y\\\">\\r\\n\\t\\uD83D\\uDE00</tag>\"}";

        Sequence xmlDoc = JsonToXmlConverter.convert(StringValue.of(json), null);
        NodeItem doc = (NodeItem) xmlDoc.head();
        NodeStore store = doc.nodeStore();
        int mapElem = store.getFirstChild(doc.nodeId());
        assertThat(store.getUri(mapElem)).isEqualTo(JsonToXmlConverter.FN_URI);
        assertThat(store.getLocalName(mapElem)).isEqualTo("map");
        assertThat(store.hasDeclaredNamespaces(mapElem)).isTrue();
        assertThat(store.getInScopeNamespaces(mapElem)).containsEntry("", JsonToXmlConverter.FN_URI);

        int strElem = store.getFirstChild(mapElem);
        assertThat(store.getUri(strElem)).isEqualTo(JsonToXmlConverter.FN_URI);
        assertThat(store.getLocalName(strElem)).isEqualTo("string");
        assertThat(store.hasDeclaredNamespaces(strElem)).isFalse();
        assertThat(store.getAttribute(strElem, "", "key")).isEqualTo("<a&b\"\r\n\t>");
        assertThat(store.getStringValue(strElem)).isEqualTo("<tag attr=\"x&y\">\r\n\t\uD83D\uDE00</tag>");

        Sequence backToJson = XmlToJsonConverter.convert(xmlDoc, null);
        assertThat(backToJson.head().stringValue())
                .isEqualTo("{\"<a&b\\\"\\r\\n\\t>\":\"<tag attr=\\\"x&y\\\">\\r\\n\\t\uD83D\uDE00</tag>\"}");
    }

    @Test
    void roundtripWithEscapeTrueAndSurrogates() {
        MapItem escapeOpt = MapItem.of(StringValue.of("escape"), BooleanValue.TRUE);
        String json = "{\"a\\nb\":\"\\uD83D\\uDE00\\u0000\\uD800\\b\\f\"}";

        Sequence xmlDoc = JsonToXmlConverter.convert(StringValue.of(json), escapeOpt);
        NodeItem doc = (NodeItem) xmlDoc.head();
        NodeStore store = doc.nodeStore();
        int strElem = store.getFirstChild(store.getFirstChild(doc.nodeId()));
        assertThat(store.getAttribute(strElem, "", "escaped-key")).isEqualTo("true");
        assertThat(store.getAttribute(strElem, "", "escaped")).isEqualTo("true");
        assertThat(store.getStringValue(strElem)).isEqualTo("\\uD83D\\uDE00\\u0000\\uD800\\b\\f");

        Sequence backToJson = XmlToJsonConverter.convert(xmlDoc, null);
        assertThat(backToJson.head().stringValue()).isEqualTo(json);
    }

    @Test
    void duplicatesOptionsUseFirstRetainAndReject() {
        String dupJson = "{\"a\":1,\"a\":{\"nested\":[1,2,3]},\"b\":2}";

        MapItem useFirst = MapItem.of(StringValue.of("duplicates"), StringValue.of("use-first"));
        Sequence firstDoc = JsonToXmlConverter.convert(StringValue.of(dupJson), useFirst);
        assertThat(XmlToJsonConverter.convert(firstDoc, null).head().stringValue()).isEqualTo("{\"a\":1,\"b\":2}");

        MapItem retain = MapItem.of(StringValue.of("duplicates"), StringValue.of("retain"));
        Sequence retainDoc = JsonToXmlConverter.convert(StringValue.of(dupJson), retain);
        NodeItem doc = (NodeItem) retainDoc.head();
        NodeStore store = doc.nodeStore();
        int mapElem = store.getFirstChild(doc.nodeId());
        int count = 0;
        for (int child = store.getFirstChild(mapElem); child != NodeStore.NULL_NODE; child = store.getNextSibling(child)) {
            count++;
        }
        assertThat(count).isEqualTo(3);

        MapItem reject = MapItem.of(StringValue.of("duplicates"), StringValue.of("reject"));
        assertThatThrownBy(() -> JsonToXmlConverter.convert(StringValue.of(dupJson), reject))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FOJS0003");
    }

    @Test
    void fallbackOptionReplacesInvalidXmlCharacters() {
        FunctionItem fallback = new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                return StringValue.of("[" + args.get(0).head().stringValue() + "]");
            }

            @Override
            public int arity() {
                return 1;
            }
        };
        MapItem opts = MapItem.of(StringValue.of("fallback"), fallback);
        Sequence xmlDoc = JsonToXmlConverter.convert(StringValue.of("\"x\\u0000y\\bz\\uD800\""), opts);
        NodeItem doc = (NodeItem) xmlDoc.head();
        int strElem = doc.nodeStore().getFirstChild(doc.nodeId());
        assertThat(doc.nodeStore().getStringValue(strElem)).isEqualTo("x[\\u0000]y[\\b]z[\\uD800]");
    }
}
