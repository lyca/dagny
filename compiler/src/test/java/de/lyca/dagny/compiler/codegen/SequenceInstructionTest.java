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

class SequenceInstructionTest {

    @Test
    void testSequenceAtomicValuesSeparatedBySpace() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:sequence select="(1, 2, 3)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out>1 2 3</out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testSequenceNodeSelection() throws Exception {
        String xml = "<root><item id=\"1\">One</item><item id=\"2\">Two</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:sequence select="root/item"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out><item id=\"1\">One</item><item id=\"2\">Two</item></out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testSequenceConstructorBody() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:sequence>
                                <alpha>A</alpha>
                                <beta>B</beta>
                            </xsl:sequence>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out><alpha>A</alpha><beta>B</beta></out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testEmptySequenceProducesNothing() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:sequence/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out></out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testSequenceWithSelectAndBodyThrowsXTSE3185() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:sequence select="'test'">
                            <extra/>
                        </xsl:sequence>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE3185");
    }

    @Test
    void testVariableSequenceConstructor() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="nodes" as="element()*">
                        <item>A</item>
                        <item>B</item>
                    </xsl:variable>
                    <xsl:template match="/">
                        <out><xsl:value-of select="count($nodes)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out>2</out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
    }

    @Test
    void testSequenceWithIllegalAttributeThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:sequence select="'test'" mode="invalid"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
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
