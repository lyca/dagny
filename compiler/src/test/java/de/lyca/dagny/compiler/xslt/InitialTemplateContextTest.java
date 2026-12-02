// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InitialTemplateContextTest {

    @Test
    void testAbsentContextNodeThrowsXPDY0002() throws Exception {
        String xslt = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:template name="temp">
                    <out>
                        <xsl:copy-of select="ancestor-or-self::*"/>
                    </out>
                </xsl:template>
            </xsl:stylesheet>
            """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);

        FlatNodeStore emptyStore = FlatNodeStore.builder().build();
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);

        Exception ex = assertThrows(Exception.class, () ->
                compiled.transform(emptyStore, null, "temp", serializer)
        );
        assertTrue(ex.getMessage().contains("XPDY0002"), "Expected XPDY0002 but got: " + ex.getMessage());
    }

    @Test
    void testCallTemplateWithParamInDefaultBody() throws Exception {
        String xslt = """
            <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="2.0">
                <xsl:param name="n" select="5"/>
                <xsl:template match="/">
                    <doc>
                        <xsl:call-template name="fakt">
                            <xsl:with-param name="n" select="$n"/>
                        </xsl:call-template>
                    </doc>
                </xsl:template>
                <xsl:template name="fakt">
                    <xsl:param name="n"/>
                    <xsl:param name="m">
                        <xsl:if test="$n &lt;= 1">
                            <xsl:text>1</xsl:text>
                        </xsl:if>
                        <xsl:if test="$n &gt; 1">
                            <xsl:call-template name="fakt">
                                <xsl:with-param name="n" select="$n - 1"/>
                            </xsl:call-template>
                        </xsl:if>
                    </xsl:param>
                    <xsl:value-of select="$m * $n"/>
                </xsl:template>
            </xsl:stylesheet>
            """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);

        var b = FlatNodeStore.builder();
        int doc = b.startDocument();
        b.endDocument();
        FlatNodeStore docStore = b.build();

        compiled.transform(docStore, null, null, serializer);
        assertTrue(writer.toString().contains("<doc>120</doc>"));
    }
}
