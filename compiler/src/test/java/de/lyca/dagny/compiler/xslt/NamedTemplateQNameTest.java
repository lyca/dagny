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

class NamedTemplateQNameTest {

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
    void testCallTemplateWithDifferentPrefixesSameNamespace() throws Exception {
        String xml = "<doc><val>hello</val></doc>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:p1="http://example.com/ns"
                    xmlns:p2="http://example.com/ns">
                    <xsl:template match="/">
                        <out>
                            <xsl:call-template name="p1:my-template">
                                <xsl:with-param name="p2:my-param" select="'world'"/>
                            </xsl:call-template>
                        </out>
                    </xsl:template>
                    <xsl:template name="p2:my-template">
                        <xsl:param name="p1:my-param"/>
                        <res><xsl:value-of select="$p1:my-param"/></res>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String resCompiled = transformCompiled(xml, xslt);
        assertThat(resCompiled).contains("<res>world</res>");

        String resInterpreted = transformInterpreted(xml, xslt);
        assertThat(resInterpreted).contains("<res>world</res>");
    }

    @Test
    void testCallTemplateWithEQName() throws Exception {
        String xml = "<doc/>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:p1="http://example.com/ns">
                    <xsl:template match="/">
                        <out>
                            <xsl:call-template name="Q{http://example.com/ns}my-template">
                                <xsl:with-param name="Q{http://example.com/ns}param" select="'eq-val'"/>
                            </xsl:call-template>
                        </out>
                    </xsl:template>
                    <xsl:template name="p1:my-template">
                        <xsl:param name="p1:param"/>
                        <res><xsl:value-of select="$p1:param"/></res>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String resCompiled = transformCompiled(xml, xslt);
        assertThat(resCompiled).contains("<res>eq-val</res>");

        String resInterpreted = transformInterpreted(xml, xslt);
        assertThat(resInterpreted).contains("<res>eq-val</res>");
    }

    @Test
    void testReservedXsltNamespaceRaisesXTSE0080() {
        String xsltTemplate = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="xsl:custom-name">
                        <dummy/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xsltTemplate)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0080");

        String xsltCall = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:call-template name="xsl:custom-name"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xsltCall)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0080");
    }

    @Test
    void testUndeclaredPrefixRaisesXTSE0280() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="undeclared:tmpl">
                        <dummy/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0280");
    }

    @Test
    void testDuplicateNamedTemplateSamePrecedenceRaisesXTSE0660() {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="my-tmpl">
                        <first/>
                    </xsl:template>
                    <xsl:template name="my-tmpl">
                        <second/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0660");
    }
}
