package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ForkInstructionTest {

    @Test
    void testBasicForkWithSequences() throws Exception {
        String xml = "<root><item>10</item><item>20</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:fork>
                                <xsl:sequence>
                                    <a><xsl:value-of select="sum(/root/item)"/></a>
                                </xsl:sequence>
                                <xsl:sequence>
                                    <b><xsl:value-of select="count(/root/item)"/></b>
                                </xsl:sequence>
                            </xsl:fork>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out><a>30</a><b>2</b></out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testForkWithMotionlessLiteralsAndComputations() throws Exception {
        String xml = "<root><num>5</num><num>15</num></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:fork>
                                <xsl:sequence select="'['"/>
                                <xsl:sequence>
                                    <sum><xsl:value-of select="sum(/root/num)"/></sum>
                                </xsl:sequence>
                                <xsl:sequence>
                                    <cnt><xsl:value-of select="count(/root/num)"/></cnt>
                                </xsl:sequence>
                                <xsl:sequence select="']'"/>
                            </xsl:fork>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out>[<sum>20</sum><cnt>2</cnt>]</out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testForkInsideForEach() throws Exception {
        String xml = "<root><entry><name>Alice</name><score>90</score></entry><entry><name>Bob</name><score>80</score></entry></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:for-each select="/root/entry">
                                <row>
                                    <xsl:fork>
                                        <xsl:sequence select="name"/>
                                        <xsl:sequence select="score"/>
                                    </xsl:fork>
                                </row>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out><row><name>Alice</name><score>90</score></row><row><name>Bob</name><score>80</score></row></out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testForkWithDirectChildInstructions() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:fork>
                                <first>1</first>
                                <second>2</second>
                            </xsl:fork>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out><first>1</first><second>2</second></out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testForkInsideFunction() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:f="http://example.com/fn">
                    <xsl:function name="f:makeProngs" as="element()*">
                        <xsl:fork>
                            <one>A</one>
                            <two>B</two>
                        </xsl:fork>
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:copy-of select="f:makeProngs()"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out><one>A</one><two>B</two></out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testForkUnknownAttributeThrowsXTSE0090() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:fork unknown-attr="foo">
                            <xsl:sequence select="1"/>
                        </xsl:fork>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0090");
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

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        XsltTransformer transformer = new XsltTransformer();
        transformer.transform(stylesheet, xmlStore, serializer);

        return writer.toString();
    }
}
