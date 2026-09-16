package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TemplateConflictTest {

    @Test
    void testAmbiguousMatchRaisesXTDE0540() {
        String xml = "<root><item>Conflict</item></root>";

        // Two rules matching item with equal priority (default priority for "item" is 0.0)
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>

                    <xsl:template match="item" priority="1.0">
                        <first><xsl:value-of select="."/></first>
                    </xsl:template>

                    <xsl:template match="item" priority="1.0">
                        <second><xsl:value-of select="."/></second>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transformCompiled(xml, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0540");

        assertThatThrownBy(() -> transformInterpreted(xml, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0540");
    }

    @Test
    void testAmbiguousMatchUseLast() throws Exception {
        String xml = "<root><item>Resolved</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="use-last"/>

                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>

                    <xsl:template match="item" priority="1.0">
                        <first><xsl:value-of select="."/></first>
                    </xsl:template>

                    <xsl:template match="item" priority="1.0">
                        <second><xsl:value-of select="."/></second>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String compiledResult = transformCompiled(xml, xslt);
        assertThat(compiledResult).contains("<out><second>Resolved</second></out>");

        String interpretedResult = transformInterpreted(xml, xslt);
        assertThat(interpretedResult).contains("<out><second>Resolved</second></out>");
    }

    @Test
    void testAmbiguousNextMatchRaisesXTDE0540() {
        String xml = "<root><item type=\"special\">Ambiguous</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>

                    <xsl:template match="item[@type='special']" priority="2.0">
                        <wrap><xsl:next-match/></wrap>
                    </xsl:template>

                    <xsl:template match="item" priority="1.0">
                        <first><xsl:value-of select="."/></first>
                    </xsl:template>

                    <xsl:template match="item" priority="1.0">
                        <second><xsl:value-of select="."/></second>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        // Interpreted mode checks dispatcher.dispatchNextMatch
        assertThatThrownBy(() -> transformInterpreted(xml, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0540");
    }

    @Test
    void testAmbiguousMatchWithinSameTemplateUnionPatternDoesNotRaiseXTDE0540() throws Exception {
        String xml = "<root><item type='a' code='b'>Union</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="item[@type='a'] | item[@code='b']">
                        <matched><xsl:value-of select="."/></matched>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThat(transformCompiled(xml, xslt)).contains("<matched>Union</matched>");
        assertThat(transformInterpreted(xml, xslt)).contains("<matched>Union</matched>");
    }

    @Test
    void testBackwardsCompatibilityModeDefaultsToUseLast() throws Exception {
        String xml = "<root><item>Resolved</item></root>";

        String xslt = """
                <xsl:stylesheet version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="item" priority="1.0">
                        <first><xsl:value-of select="."/></first>
                    </xsl:template>
                    <xsl:template match="item" priority="1.0">
                        <second><xsl:value-of select="."/></second>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThat(transformCompiled(xml, xslt)).contains("<second>Resolved</second>");
        assertThat(transformInterpreted(xml, xslt)).contains("<second>Resolved</second>");
    }

    @Test
    void testWarningOnMultipleMatchDefaultsToUseLast() throws Exception {
        String xml = "<root><item>Resolved</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode warning-on-multiple-match="yes"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="item" priority="1.0">
                        <first><xsl:value-of select="."/></first>
                    </xsl:template>
                    <xsl:template match="item" priority="1.0">
                        <second><xsl:value-of select="."/></second>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThat(transformCompiled(xml, xslt)).contains("<second>Resolved</second>");
        assertThat(transformInterpreted(xml, xslt)).contains("<second>Resolved</second>");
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
