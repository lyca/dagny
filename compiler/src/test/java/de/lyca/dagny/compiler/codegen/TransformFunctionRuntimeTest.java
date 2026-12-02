// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransformFunctionRuntimeTest {

    @Test
    void relativeResultDocumentDeliveryBehavior() throws Exception {
        String stylesheetXml = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:template match="/">
                    <xsl:result-document href="section1.html">
                      <p>hello</p>
                    </xsl:result-document>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        String sourceXml = "<doc/>";

        XmlTreeLoader loader = new XmlTreeLoader();
        FlatNodeStore ssStore = loader.load(new StringReader(stylesheetXml));
        FlatNodeStore srcStore = loader.load(new StringReader(sourceXml));
        NodeItem ssNode = NodeItem.of(ssStore, ssStore.getDocumentNode());
        NodeItem srcNode = NodeItem.of(srcStore, srcStore.getDocumentNode());

        // Per W3C XSLT 3.0 transform-009, delivery-format serialized captures relative xsl:result-document without base-output-uri
        MapItem serializedOpts = MapItem.builder()
                .put(StringValue.of("stylesheet-node"), ssNode)
                .put(StringValue.of("source-node"), srcNode)
                .put(StringValue.of("delivery-format"), StringValue.of("serialized"))
                .build();
        MapItem serializedRes = (MapItem) TransformFunctionRuntime.transform(null, serializedOpts, null).head();
        assertThat(serializedRes.get(StringValue.of("section1.html")).head().stringValue()).contains("<p>hello</p>");

        // delivery-format saved requires an absolute base-output-uri (FOXT0002)
        MapItem savedOpts = MapItem.builder()
                .put(StringValue.of("stylesheet-node"), ssNode)
                .put(StringValue.of("source-node"), srcNode)
                .put(StringValue.of("delivery-format"), StringValue.of("saved"))
                .build();
        assertThatThrownBy(() -> TransformFunctionRuntime.transform(null, savedOpts, null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOXT0002");
    }
}
