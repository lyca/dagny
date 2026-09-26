package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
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

class DisableOutputEscapingTest {

    private static final String DUMMY_XML = "<root><raw>&lt;b&gt;bold text &amp; more&lt;/b&gt;</raw></root>";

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
    void testTextWithDisableOutputEscapingYes() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:text disable-output-escaping="yes">&lt;special&gt;&amp;&lt;/special&gt;</xsl:text></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String resCompiled = runCompiled(DUMMY_XML, xslt);
        assertThat(resCompiled).contains("<out><special>&</special></out>");

        String resInterpreted = runInterpreted(DUMMY_XML, xslt);
        assertThat(resInterpreted).contains("<out><special>&</special></out>");
    }

    @Test
    void testTextWithDisableOutputEscapingNo() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:text disable-output-escaping="no">&lt;special&gt;&amp;&lt;/special&gt;</xsl:text></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String resCompiled = runCompiled(DUMMY_XML, xslt);
        assertThat(resCompiled).contains("<out>&lt;special&gt;&amp;&lt;/special&gt;</out>");

        String resInterpreted = runInterpreted(DUMMY_XML, xslt);
        assertThat(resInterpreted).contains("<out>&lt;special&gt;&amp;&lt;/special&gt;</out>");
    }

    @Test
    void testValueOfWithDisableOutputEscapingYes() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="root/raw" disable-output-escaping="yes"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String resCompiled = runCompiled(DUMMY_XML, xslt);
        assertThat(resCompiled).contains("<out><b>bold text & more</b></out>");

        String resInterpreted = runInterpreted(DUMMY_XML, xslt);
        assertThat(resInterpreted).contains("<out><b>bold text & more</b></out>");
    }

    @Test
    void testValueOfWithDisableOutputEscapingNo() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="root/raw" disable-output-escaping="no"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String resCompiled = runCompiled(DUMMY_XML, xslt);
        assertThat(resCompiled).contains("<out>&lt;b&gt;bold text &amp; more&lt;/b&gt;</out>");

        String resInterpreted = runInterpreted(DUMMY_XML, xslt);
        assertThat(resInterpreted).contains("<out>&lt;b&gt;bold text &amp; more&lt;/b&gt;</out>");
    }

    @Test
    void testTextWithDisableOutputEscapingTrue() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:text disable-output-escaping="true">&lt;special&gt;&amp;&lt;/special&gt;</xsl:text></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String resCompiled = runCompiled(DUMMY_XML, xslt);
        assertThat(resCompiled).contains("<out><special>&</special></out>");

        String resInterpreted = runInterpreted(DUMMY_XML, xslt);
        assertThat(resInterpreted).contains("<out><special>&</special></out>");
    }

    @Test
    void testValueOfWithDisableOutputEscapingTrue() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="root/raw" disable-output-escaping="true"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String resCompiled = runCompiled(DUMMY_XML, xslt);
        assertThat(resCompiled).contains("<out><b>bold text & more</b></out>");

        String resInterpreted = runInterpreted(DUMMY_XML, xslt);
        assertThat(resInterpreted).contains("<out><b>bold text & more</b></out>");
    }

    @Test
    void testInvalidValueOfDisableOutputEscapingThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="'test'" disable-output-escaping="maybe"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testInvalidTextDisableOutputEscapingThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:text disable-output-escaping="maybe">test</xsl:text></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> loadStylesheet(xslt))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }
}
