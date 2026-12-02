// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

class WithParamBytecodeTest {

    private String runTransform(String xslt, String xml) throws Exception {
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        StylesheetConstantPool pool = new StylesheetConstantPool();
        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet, pool);

        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        compiled.transform(xmlStore, new XmlSerializer(writer));
        return writer.toString();
    }

    @Test
    @DisplayName("xsl:call-template with structured XML elements in with-param body")
    void testCallTemplateWithStructuredParamBody() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root>
                            <xsl:call-template name="render">
                                <xsl:with-param name="items">
                                    <entry id="1"><xsl:value-of select="'first'"/></entry>
                                    <entry id="2"><xsl:value-of select="'second'"/></entry>
                                </xsl:with-param>
                            </xsl:call-template>
                        </root>
                    </xsl:template>
                    <xsl:template name="render">
                        <xsl:param name="items"/>
                        <result>
                            <xsl:copy-of select="$items"/>
                        </result>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = runTransform(xslt, "<doc/>");
        assertThat(out).contains("<entry id=\"1\">first</entry><entry id=\"2\">second</entry>");
    }

    @Test
    @DisplayName("xsl:apply-templates with structured XML elements in with-param body")
    void testApplyTemplatesWithStructuredParamBody() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root>
                            <xsl:apply-templates select="data/item">
                                <xsl:with-param name="extra">
                                    <meta status="active"/>
                                </xsl:with-param>
                            </xsl:apply-templates>
                        </root>
                    </xsl:template>
                    <xsl:template match="item">
                        <xsl:param name="extra"/>
                        <item-out name="{@name}">
                            <xsl:copy-of select="$extra"/>
                        </item-out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<data><item name=\"a\"/><item name=\"b\"/></data>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("status=\"active\"");
        assertThat(out).contains("<item-out name=\"a\">");
        assertThat(out).contains("<item-out name=\"b\">");
    }

    @Test
    @DisplayName("xsl:call-template with structured tunnel param body")
    void testTunnelParamWithStructuredBody() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:call-template name="outer">
                            <xsl:with-param name="t" tunnel="yes">
                                <info code="42"/>
                            </xsl:with-param>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="outer">
                        <xsl:call-template name="inner"/>
                    </xsl:template>
                    <xsl:template name="inner">
                        <xsl:param name="t" tunnel="yes"/>
                        <out><xsl:copy-of select="$t"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = runTransform(xslt, "<doc/>");
        assertThat(out).contains("<out><info code=\"42\"");
    }

    @Test
    @DisplayName("xsl:call-template with typed with-param sequence constructor")
    void testTypedWithParamSequenceConstructor() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <xsl:call-template name="sum">
                            <xsl:with-param name="nums" as="xs:integer*">
                                <xsl:sequence select="(10, 20, 30)"/>
                            </xsl:with-param>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="sum">
                        <xsl:param name="nums" as="xs:integer*"/>
                        <sum><xsl:value-of select="sum($nums)"/></sum>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = runTransform(xslt, "<doc/>");
        assertThat(out).contains(">60</sum>");
    }

    @Test
    @DisplayName("xsl:call-template with nested xsl:choose in with-param body")
    void testWithParamWithChoose() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:call-template name="sub">
                            <xsl:with-param name="dyn">
                                <xsl:choose>
                                    <xsl:when test="1 = 1">
                                        <branch>success</branch>
                                    </xsl:when>
                                    <xsl:otherwise>
                                        <branch>fail</branch>
                                    </xsl:otherwise>
                                </xsl:choose>
                            </xsl:with-param>
                        </xsl:call-template>
                    </xsl:template>
                    <xsl:template name="sub">
                        <xsl:param name="dyn"/>
                        <out><xsl:copy-of select="$dyn"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = runTransform(xslt, "<doc/>");
        assertThat(out).contains("<out><branch>success</branch></out>");
    }
}
