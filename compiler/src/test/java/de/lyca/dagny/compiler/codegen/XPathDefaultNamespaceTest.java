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

class XPathDefaultNamespaceTest {

    @Test
    void testStylesheetLevelDefaultNamespace() throws Exception {
        String xml = "<root xmlns=\"http://example.com/ns\"><item id=\"1\">Hello</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xpath-default-namespace="http://example.com/ns">
                    <xsl:template match="item">
                        <out><xsl:value-of select="@id"/>:<xsl:value-of select="."/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out>1:Hello</out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testAttributesDoNotUseDefaultNamespace() throws Exception {
        String xml = "<root xmlns=\"http://example.com/ns\"><item id=\"42\">Val</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xpath-default-namespace="http://example.com/ns">
                    <xsl:template match="item">
                        <res attr="{@id}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<res attr=\"42\"></res>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
    }

    @Test
    void testTemplateLevelOverride() throws Exception {
        String xml = """
                <data>
                    <a:item xmlns:a="http://ns-a.com">Alpha</a:item>
                    <b:item xmlns:b="http://ns-b.com">Beta</b:item>
                </data>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xpath-default-namespace="http://ns-a.com">
                    <xsl:template match="item">
                        <alpha><xsl:value-of select="."/></alpha>
                    </xsl:template>
                    <xsl:template match="item" xpath-default-namespace="http://ns-b.com">
                        <beta><xsl:value-of select="."/></beta>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String compiled = transformCompiled(xml, xslt);
        assertThat(compiled).contains("<alpha>Alpha</alpha>");
        assertThat(compiled).contains("<beta>Beta</beta>");

        String interpreted = transformInterpreted(xml, xslt);
        assertThat(interpreted).contains("<alpha>Alpha</alpha>");
        assertThat(interpreted).contains("<beta>Beta</beta>");
    }

    @Test
    void testResetDefaultNamespaceWithEmptyString() throws Exception {
        String xml = """
                <root xmlns:ns="http://ns.com">
                    <ns:item>In NS</ns:item>
                    <item>No NS</item>
                </root>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xpath-default-namespace="http://ns.com">
                    <xsl:template match="item" xpath-default-namespace="">
                        <none><xsl:value-of select="."/></none>
                    </xsl:template>
                    <xsl:template match="item">
                        <ns><xsl:value-of select="."/></ns>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String compiled = transformCompiled(xml, xslt);
        assertThat(compiled).contains("<none>No NS</none>");
        assertThat(compiled).contains("<ns>In NS</ns>");

        String interpreted = transformInterpreted(xml, xslt);
        assertThat(interpreted).contains("<none>No NS</none>");
        assertThat(interpreted).contains("<ns>In NS</ns>");
    }

    @Test
    void testForEachXPathDefaultNamespace() throws Exception {
        String xml = "<root xmlns=\"http://example.com/ns\"><item>1</item><item>2</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:for-each xpath-default-namespace="http://example.com/ns" select="root/item">
                                <val><xsl:value-of select="."/></val>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String expected = "<out><val>1</val><val>2</val></out>";
        assertThat(transformCompiled(xml, xslt)).contains(expected);
        assertThat(transformInterpreted(xml, xslt)).contains(expected);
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
