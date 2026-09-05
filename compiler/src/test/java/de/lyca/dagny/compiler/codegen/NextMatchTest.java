package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

class NextMatchTest {

    @Test
    void testNextMatchPriorityChain() throws Exception {
        String xml = "<root><item type=\"special\">Hello</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="root/item"/>
                        </out>
                    </xsl:template>

                    <xsl:template match="item[@type='special']" priority="2.0">
                        <special>
                            <xsl:next-match/>
                        </special>
                    </xsl:template>

                    <xsl:template match="item" priority="1.0">
                        <item-wrapper>
                            <xsl:next-match/>
                        </item-wrapper>
                    </xsl:template>

                    <xsl:template match="*" priority="0.0">
                        <generic>
                            <xsl:value-of select="."/>
                        </generic>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String compiledResult = transformCompiled(xml, xslt);
        assertThat(compiledResult).contains("<out><special><item-wrapper><generic>Hello</generic></item-wrapper></special></out>");

        String interpretedResult = transformInterpreted(xml, xslt);
        assertThat(interpretedResult).contains("<out><special><item-wrapper><generic>Hello</generic></item-wrapper></special></out>");
    }

    @Test
    void testNextMatchWithParams() throws Exception {
        String xml = "<root><item>Hello</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="root/item"/>
                        </out>
                    </xsl:template>

                    <xsl:template match="item" priority="2.0">
                        <first>
                            <xsl:next-match>
                                <xsl:with-param name="bonus" select="'extra-data'"/>
                            </xsl:next-match>
                        </first>
                    </xsl:template>

                    <xsl:template match="item" priority="1.0">
                        <xsl:param name="bonus" select="'default'"/>
                        <second bonus="{$bonus}">
                            <xsl:value-of select="."/>
                        </second>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String compiledResult = transformCompiled(xml, xslt);
        assertThat(compiledResult).contains("<out><first><second bonus=\"extra-data\">Hello</second></first></out>");

        String interpretedResult = transformInterpreted(xml, xslt);
        assertThat(interpretedResult).contains("<out><first><second bonus=\"extra-data\">Hello</second></first></out>");
    }

    @Test
    void testNextMatchBuiltinFallback() throws Exception {
        String xml = "<root><item>TextContent</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="root/item"/>
                        </out>
                    </xsl:template>

                    <!-- Only one rule matches: next-match triggers built-in rule which outputs text -->
                    <xsl:template match="item">
                        <wrap>
                            <xsl:next-match/>
                        </wrap>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String compiledResult = transformCompiled(xml, xslt);
        assertThat(compiledResult).contains("<out><wrap>TextContent</wrap></out>");

        String interpretedResult = transformInterpreted(xml, xslt);
        assertThat(interpretedResult).contains("<out><wrap>TextContent</wrap></out>");
    }

    private static String transformCompiled(String xml, String xslt) throws Exception {
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        return writer.toString();
    }

    private static String transformInterpreted(String xml, String xslt) throws Exception {
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        XsltTransformer transformer = new XsltTransformer();
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        transformer.transform(stylesheet, xmlStore, serializer);

        return writer.toString();
    }
}
