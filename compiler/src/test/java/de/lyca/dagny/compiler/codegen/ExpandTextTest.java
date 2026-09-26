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

class ExpandTextTest {

    @Test
    void testStylesheetLevelExpandText() throws Exception {
        String xml = "<root><item id=\"42\">Hello World</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="yes">
                    <xsl:template match="item">
                        <out>Item ID is {@id} and text is {.}. Literal braces: {{escaped}}</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out>Item ID is 42 and text is Hello World. Literal braces: {escaped}</out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testExpandTextInheritanceAndOverride() throws Exception {
        String xml = "<root><item id=\"10\">Test</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="yes">
                    <xsl:template match="item">
                        <root>
                            <enabled>Expanded: {@id}</enabled>
                            <disabled xsl:expand-text="no">Not expanded: {@id}</disabled>
                            <nested xsl:expand-text="no">
                                <again xsl:expand-text="yes">Re-expanded: {@id}</again>
                            </nested>
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String compiled = transformCompiled(xml, xslt);
        assertThat(compiled).contains("<enabled>Expanded: 10</enabled>");
        assertThat(compiled).contains("<disabled>Not expanded: {@id}</disabled>");
        assertThat(compiled).contains("<again>Re-expanded: 10</again>");

        String interpreted = transformInterpreted(xml, xslt);
        assertThat(interpreted).contains("<enabled>Expanded: 10</enabled>");
        assertThat(interpreted).contains("<disabled>Not expanded: {@id}</disabled>");
        assertThat(interpreted).contains("<again>Re-expanded: 10</again>");
    }

    @Test
    void testXslTextWithExpandText() throws Exception {
        String xml = "<root><num>7</num></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="num">
                        <out>
                            <xsl:text expand-text="yes">Result: {number(.) * 2}!</xsl:text>
                            <xsl:text expand-text="no">Literal: {number(.) * 2}!</xsl:text>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String compiled = transformCompiled(xml, xslt);
        assertThat(compiled).contains("Result: 14!Literal: {number(.) * 2}!");

        String interpreted = transformInterpreted(xml, xslt);
        assertThat(interpreted).contains("Result: 14!Literal: {number(.) * 2}!");
    }

    @Test
    void testCdataInsideExpandTextNotExpanded() throws Exception {
        String xml = "<root><val>42</val></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="yes">
                    <xsl:template match="val">
                        <out><![CDATA[{42 * 2}]]></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        // CDATA should remain unexpanded as {42 * 2}
        assertThat(transformCompiled(xml, xslt)).contains("<out>{42 * 2}</out>");
        assertThat(transformInterpreted(xml, xslt)).contains("<out>{42 * 2}</out>");
    }

    @Test
    void testInvalidExpandTextAttributeRaisesXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="invalid">
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testUnclosedBraceRaisesXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="yes">
                    <xsl:template match="/">
                        <out>Unclosed: {1 + 2</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testUnmatchedClosingBraceRaisesXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="yes">
                    <xsl:template match="/">
                        <out>Unmatched: }</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testEmptyExpressionEvaluatesToEmpty() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="yes">
                    <xsl:template match="/">
                        <out>Empty: {}</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out>Empty: </out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testTvtWhitespacePreservation() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="yes">
                    <xsl:param name="Hello">Goodbye</xsl:param>
                    <xsl:param name="World">Mars</xsl:param>
                    <xsl:template match="/">
                        <out>{$Hello} {$World}!</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out>Goodbye Mars!</out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testInvalidXPathInTvtRaisesXTSE0350() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="yes">
                    <xsl:template match="/">
                        <out>Syntax error: {1 + }</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0350");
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

    @Test
    void testCommentOnlyTvtEvaluatesToEmpty() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="yes">
                    <xsl:template match="/">
                        <out>{ (: comment only :) }</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out></out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testSimplifiedStylesheetWithExpandText() throws Exception {
        String xml = "<root><item id=\"77\">Simplified</item></root>";
        String xslt = """
                <root xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xsl:version="3.0" xsl:expand-text="yes">
                    <res>{/root/item/@id} - {{escaped}}</res>
                </root>
                """;

        String expected = "<res>77 - {escaped}</res>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
    }
}
