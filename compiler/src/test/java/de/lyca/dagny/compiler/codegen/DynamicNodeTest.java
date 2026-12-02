// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;

import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DynamicNodeTest {

    @Test
    void dynamicElementAndAttributeWithNamespace() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:element name="my-item" namespace="http://example.com/ns">
                            <xsl:attribute name="my-attr" namespace="http://example.com/attr">attr-val</xsl:attribute>
                            <xsl:text>hello</xsl:text>
                        </xsl:element>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out));

        assertThat(out.toString()).contains("<my-item");
        assertThat(out.toString()).contains("xmlns=\"http://example.com/ns\"");
        assertThat(out.toString()).contains("http://example.com/attr");
        assertThat(out.toString()).contains("attr-val");
        assertThat(out.toString()).contains("hello</my-item>");
    }

    @Test
    void dynamicElementInvalidQNameThrowsXTDE0820() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:element name="{'123-invalid'}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        assertThatThrownBy(() -> transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out)))
                .hasRootCauseInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0820");
    }

    @Test
    void dynamicAttributeInvalidQNameThrowsXTDE0850() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <elem>
                            <xsl:attribute name="{'not a qname'}">val</xsl:attribute>
                        </elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        assertThatThrownBy(() -> transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out)))
                .hasRootCauseInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0850");
    }

    @Test
    void attributeAfterChildrenThrowsXTDE0410() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <elem>
                            <child/>
                            <xsl:attribute name="too-late">val</xsl:attribute>
                        </elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        assertThatThrownBy(() -> transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out)))
                .hasRootCauseInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0410");
    }

    @Test
    void missingNameOnElementThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:element/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testAs1303() throws Exception {
        String xslt = """
                <xslt:transform xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:my="http://www.mytest.net"
                   xmlns:xslt="http://www.w3.org/1999/XSL/Transform" exclude-result-prefixes="xs my" version="2.0">
                   <xslt:variable name="var1" as="document-node(element(my:elem, xs:untyped))*">
                       <xslt:document>
                        <xslt:element name="my:elem">hello</xslt:element>
                       </xslt:document>
                   </xslt:variable>
                   <xslt:template match="/">
                      <out><xslt:value-of select="$var1 instance of document-node(element(my:elem, xs:untyped))*"/></out>
                   </xslt:template>
                </xslt:transform>
                """;
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));
        assertThat(out.toString()).contains("<out>true</out>");


        String xslt2 = """
                <xslt:transform xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:my="http://www.mytest.net"
                   xmlns:xslt="http://www.w3.org/1999/XSL/Transform" exclude-result-prefixes="xs my" version="2.0">
                   <xslt:variable name="var2" as="document-node(element(doc, xs:untyped))+">
                       <xslt:document>
                        <xslt:copy-of select="/doc//*/(/)"/>
                      </xslt:document>
                        <xslt:copy-of select="root()"/>
                   </xslt:variable>
                   <xslt:template match="/">
                      <out><xslt:value-of select="$var2 instance of document-node(element(doc, xs:untyped))+"/></out>
                   </xslt:template>
                </xslt:transform>
                """;
        Transformer transformer2 = factory.newTransformer(new StreamSource(new StringReader(xslt2)));
        StringWriter out2 = new StringWriter();
        transformer2.transform(new StreamSource(new StringReader("<doc> \n<?Process fun?>\n<item attrib=\"red\" xmlns:a=\"http://www.a.org\"><!--I am a comment-->hello</item>\n<item>namespaced</item>\n</doc>")), new StreamResult(out2));
        assertThat(out2.toString()).contains("<out>true</out>");



    }

    @Test
    void testMatch050() throws Exception {
        String xslt = """
<xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0">
<xsl:variable name="x" select="/doc"/>
<xsl:variable name="y">
    <xsl:copy-of select="."/>
</xsl:variable>

<xsl:template match="doc">
  <out>
    <xsl:apply-templates/>
    <xsl:apply-templates select="$y/doc/foo"/>
  </out>
</xsl:template>

<xsl:template match="$x//baz">
  <first><xsl:value-of select="name(.)"/> = <xsl:value-of select="@att1"/></first>
</xsl:template>

<xsl:template match="$y//baz">
  <second><xsl:value-of select="name(.)"/> = <xsl:value-of select="@att1"/></second>
</xsl:template>

<xsl:template match="text()"/>
</xsl:stylesheet>
""";
        String xml = """
<doc>
  <foo att1="c">
    <foo att1="b">
      <foo att1="a">
        <baz att1="wrong"/>
      </foo>
    </foo>
  </foo>
</doc>
""";
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(out));
        assertThat(out.toString()).contains("<out><first>baz = wrong</first><second>baz = wrong</second></out>");
    }
}
