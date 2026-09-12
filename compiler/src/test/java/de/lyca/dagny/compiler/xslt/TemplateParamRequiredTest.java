package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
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

class TemplateParamRequiredTest {

    private static String transformCompiled(String xml, String xslt) throws Exception {
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);
        return writer.toString();
    }

    private static String transformInterpreted(String xml, String xslt) throws Exception {
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        new XsltTransformer().transform(stylesheet, xmlStore, serializer);
        return writer.toString();
    }

    @Test
    void testParamWithRequiredAndSelectThrowsXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="test">
                        <xsl:param name="p" required="yes" select="'default'"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0010");
    }

    @Test
    void testParamWithRequiredAndBodyThrowsXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="test">
                        <xsl:param name="p" required="yes">default</xsl:param>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0010");
    }

    @Test
    void testCallTemplateMissingRequiredParamThrowsXTSE0690() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:call-template name="sub"/>
                    </xsl:template>
                    <xsl:template name="sub">
                        <xsl:param name="req" required="yes"/>
                        <res><xsl:value-of select="$req"/></res>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0690");
    }

    @Test
    void testCallTemplateSupplyingRequiredParamSucceeds() throws Exception {
        String xml = "<doc/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:call-template name="sub">
                                <xsl:with-param name="req" select="'success'"/>
                            </xsl:call-template>
                        </out>
                    </xsl:template>
                    <xsl:template name="sub">
                        <xsl:param name="req" required="yes"/>
                        <res><xsl:value-of select="$req"/></res>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transformCompiled(xml, xslt)).contains("<res>success</res>");
        assertThat(transformInterpreted(xml, xslt)).contains("<res>success</res>");
    }

    @Test
    void testInitialTemplateMissingRequiredParamThrowsXTDE0700() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="xsl:initial-template">
                        <xsl:param name="req" required="yes"/>
                        <res><xsl:value-of select="$req"/></res>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        FlatNodeStore emptyStore = FlatNodeStore.builder().build();

        assertThatThrownBy(() -> compiled.transform(emptyStore, serializer))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0700");

        assertThatThrownBy(() -> new XsltTransformer().transform(stylesheet, emptyStore, serializer))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0700");
    }
}
