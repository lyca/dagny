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

class TemplateTypeValidationTest {

    private static final String DUMMY_XML = "<doc><val>42</val><bad>not-a-number</bad></doc>";

    private Stylesheet loadStylesheet(String xslt) throws Exception {
        return new XsltLoader().load(new StringReader(xslt));
    }

    private String runCompiled(String xml, String xslt) throws Exception {
        Stylesheet stylesheet = loadStylesheet(xslt);
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    private String runInterpreted(String xml, String xslt) throws Exception {
        Stylesheet stylesheet = loadStylesheet(xslt);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        return new XsltTransformer().transform(stylesheet, store);
    }

    @Test
    void testTemplateWithValidIntegerReturnCompiledAndInterpreted() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/" as="xs:integer">
                        <xsl:value-of select="doc/val"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String resCompiled = runCompiled(DUMMY_XML, xslt);
        assertThat(resCompiled).contains("42");

        String resInterpreted = runInterpreted(DUMMY_XML, xslt);
        assertThat(resInterpreted).contains("42");
    }

    @Test
    void testTemplateWithInvalidIntegerThrowsXTTE0505Compiled() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/" as="xs:integer">
                        <xsl:value-of select="doc/bad"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> runCompiled(DUMMY_XML, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTTE0505");
    }

    @Test
    void testTemplateWithInvalidIntegerThrowsXTTE0505Interpreted() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/" as="xs:integer">
                        <xsl:value-of select="doc/bad"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> runInterpreted(DUMMY_XML, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTTE0505");
    }

    @Test
    void testTemplateWithEmptySequencePassesWhenEmpty() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/" as="empty-sequence()">
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String resCompiled = runCompiled(DUMMY_XML, xslt);
        assertThat(resCompiled).isEmpty();

        String resInterpreted = runInterpreted(DUMMY_XML, xslt);
        assertThat(resInterpreted).isEmpty();
    }

    @Test
    void testTemplateWithEmptySequenceFailsWhenOutputProduced() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/" as="empty-sequence()">
                        <xsl:text>illegal</xsl:text>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> runCompiled(DUMMY_XML, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTTE0505");

        assertThatThrownBy(() -> runInterpreted(DUMMY_XML, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTTE0505");
    }

    @Test
    void testCallTemplateWithInvalidTypeThrowsXTTE0505() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <xsl:call-template name="getInt"/>
                    </xsl:template>
                    <xsl:template name="getInt" as="xs:integer">
                        <xsl:value-of select="'not-an-integer'"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> runCompiled(DUMMY_XML, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTTE0505");

        assertThatThrownBy(() -> runInterpreted(DUMMY_XML, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTTE0505");
    }

    @Test
    void testEmptyAsAttributeThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/" as="">
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testInvalidAsSyntaxThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/" as="??? illegal type ???">
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }
}
