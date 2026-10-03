package de.lyca.dagny.compiler.xslt;

import static org.assertj.core.api.Assertions.assertThat;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import java.io.StringReader;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

public class NamespaceTest {

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    private String runInterpreted(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        XsltTransformer transformer = new XsltTransformer();
        transformer.transform(stylesheet, store, serializer);
        return writer.toString();
    }

    @Test
    void testNamespaceAliasStylesheetGeneration() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:axsl="http://www.w3.org/1999/XSL/TransformAlias">
                    <xsl:namespace-alias stylesheet-prefix="axsl" result-prefix="xsl"/>
                    <xsl:template match="/">
                        <axsl:stylesheet version="3.0">
                            <axsl:template match="/">
                                <out>generated</out>
                            </axsl:template>
                        </axsl:stylesheet>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<xsl:stylesheet");
        assertThat(res1).contains("<xsl:template");
        assertThat(res1).contains("<out>generated</out>");
        assertThat(res1).doesNotContain("<axsl:");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<xsl:stylesheet");
        assertThat(res2).contains("<xsl:template");
        assertThat(res2).contains("<out>generated</out>");
        assertThat(res2).doesNotContain("<axsl:");
    }

    @Test
    void testDynamicXslNamespaceInstruction() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="root">
                        <root-elem>
                            <xsl:namespace name="custom" select="'http://example.com/ns'"/>
                            <xsl:namespace name="{@dynPrefix}"><xsl:value-of select="@dynUri"/></xsl:namespace>
                            <child>content</child>
                        </root-elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root dynPrefix='dyn' dynUri='http://example.org/dynamic'/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("xmlns:custom=\"http://example.com/ns\"");
        assertThat(res1).contains("xmlns:dyn=\"http://example.org/dynamic\"");
        assertThat(res1).contains("<child>content</child>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("xmlns:custom=\"http://example.com/ns\"");
        assertThat(res2).contains("xmlns:dyn=\"http://example.org/dynamic\"");
        assertThat(res2).contains("<child>content</child>");
    }

    @Test
    void testXslNamespaceDefaultNamespace() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:p="http://example.org/p">
                    <xsl:template match="/">
                        <p:elem>
                            <xsl:namespace name="" select="'http://example.org/default'"/>
                            <inner>data</inner>
                        </p:elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("xmlns=\"http://example.org/default\"");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("xmlns=\"http://example.org/default\"");
    }

    @Test
    void testXslNamespaceDefaultNamespaceOnUnnamespacedElementThrowsXTDE0440() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <elem>
                            <xsl:namespace name="" select="'http://example.org/default'"/>
                            <inner>data</inner>
                        </elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> runTransform(stylesheet, xml))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltDynamicError.class)
                .hasMessageContaining("XTDE0440");
    }

    @Test
    void testXslElementWithNamespaceInstruction() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:element name="dynamic-root">
                            <xsl:namespace name="ns1" select="'http://ns1.example.org'"/>
                            <xsl:attribute name="attr">val</xsl:attribute>
                            <xsl:element name="child">data</xsl:element>
                        </xsl:element>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<dynamic-root");
        assertThat(res1).contains("xmlns:ns1=\"http://ns1.example.org\"");
        assertThat(res1).contains("attr=\"val\"");
        assertThat(res1).contains("<child>data</child>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<dynamic-root");
        assertThat(res2).contains("xmlns:ns1=\"http://ns1.example.org\"");
        assertThat(res2).contains("attr=\"val\"");
        assertThat(res2).contains("<child>data</child>");
    }
}
