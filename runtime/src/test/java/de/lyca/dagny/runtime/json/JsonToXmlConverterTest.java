// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.json;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.fn.NodePathFunctions;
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
                .isInstanceOf(XsltDynamicError.class)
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
}
