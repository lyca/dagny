package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Source;
import javax.xml.transform.URIResolver;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class AttributeSetTest {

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
    void testBasicLiteralResultElementUseAttributeSets() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:attribute-set name="styling">
                        <xsl:attribute name="class">btn primary</xsl:attribute>
                        <xsl:attribute name="role">button</xsl:attribute>
                    </xsl:attribute-set>

                    <xsl:template match="/">
                        <button xsl:use-attribute-sets="styling">Click me</button>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("class=\"btn primary\"");
        assertThat(res1).contains("role=\"button\"");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("class=\"btn primary\"");
        assertThat(res2).contains("role=\"button\"");
    }

    @Test
    void testMultipleAndChainedAttributeSets() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:attribute-set name="base">
                        <xsl:attribute name="id">elem-1</xsl:attribute>
                        <xsl:attribute name="data-active">true</xsl:attribute>
                    </xsl:attribute-set>

                    <xsl:attribute-set name="extended" use-attribute-sets="base">
                        <xsl:attribute name="class">custom</xsl:attribute>
                    </xsl:attribute-set>

                    <xsl:attribute-set name="extra">
                        <xsl:attribute name="tabindex">0</xsl:attribute>
                    </xsl:attribute-set>

                    <xsl:template match="/">
                        <div xsl:use-attribute-sets="extended extra">Content</div>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("id=\"elem-1\"");
        assertThat(res1).contains("data-active=\"true\"");
        assertThat(res1).contains("class=\"custom\"");
        assertThat(res1).contains("tabindex=\"0\"");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("id=\"elem-1\"");
        assertThat(res2).contains("data-active=\"true\"");
        assertThat(res2).contains("class=\"custom\"");
        assertThat(res2).contains("tabindex=\"0\"");
    }

    @Test
    void testAttributeOverridingPrecedence() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:attribute-set name="setA">
                        <xsl:attribute name="title">Initial Title</xsl:attribute>
                        <xsl:attribute name="color">red</xsl:attribute>
                    </xsl:attribute-set>

                    <xsl:attribute-set name="setB">
                        <xsl:attribute name="color">blue</xsl:attribute>
                    </xsl:attribute-set>

                    <xsl:template match="/">
                        <span xsl:use-attribute-sets="setA setB" title="Overridden Title">Hello</span>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("color=\"blue\"");
        assertThat(res1).contains("title=\"Overridden Title\"");
        assertThat(res1).doesNotContain("color=\"red\"");
        assertThat(res1).doesNotContain("title=\"Initial Title\"");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("color=\"blue\"");
        assertThat(res2).contains("title=\"Overridden Title\"");
    }

    @Test
    void testDynamicAvtInAttributeSet() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:attribute-set name="item-attrs">
                        <xsl:attribute name="data-id" select="@id"/>
                        <xsl:attribute name="data-code" select="concat('code-', @code)"/>
                    </xsl:attribute-set>

                    <xsl:template match="/">
                        <out>
                            <xsl:for-each select="root/item">
                                <item xsl:use-attribute-sets="item-attrs"/>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root><item id='100' code='ABC'/><item id='200' code='XYZ'/></root>";
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<item data-id=\"100\" data-code=\"code-ABC\">");
        assertThat(res1).contains("<item data-id=\"200\" data-code=\"code-XYZ\">");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<item data-id=\"100\" data-code=\"code-ABC\">");
        assertThat(res2).contains("<item data-id=\"200\" data-code=\"code-XYZ\">");
    }

    @Test
    void testXslElementAndCopyUseAttributeSets() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:attribute-set name="dyn-attrs">
                        <xsl:attribute name="flag">yes</xsl:attribute>
                    </xsl:attribute-set>

                    <xsl:template match="root">
                        <xsl:element name="my-element" use-attribute-sets="dyn-attrs">
                            <xsl:copy use-attribute-sets="dyn-attrs">copied</xsl:copy>
                        </xsl:element>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<my-element flag=\"yes\"><root flag=\"yes\">copied</root></my-element>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<my-element flag=\"yes\"><root flag=\"yes\">copied</root></my-element>");
    }

    @Test
    void testCircularAttributeSetDetection() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:attribute-set name="setA" use-attribute-sets="setB">
                        <xsl:attribute name="a">1</xsl:attribute>
                    </xsl:attribute-set>
                    <xsl:attribute-set name="setB" use-attribute-sets="setA">
                        <xsl:attribute name="b">2</xsl:attribute>
                    </xsl:attribute-set>
                    <xsl:template match="/">
                        <div xsl:use-attribute-sets="setA"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .hasMessageContaining("XTSE0720");
    }

    @Test
    void testImportedAttributeSetMergeAndPrecedence() throws Exception {
        String importedXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:attribute-set name="shared">
                        <xsl:attribute name="color">blue</xsl:attribute>
                        <xsl:attribute name="font">Arial</xsl:attribute>
                    </xsl:attribute-set>
                </xsl:stylesheet>
                """;

        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="imported.xsl"/>
                    <xsl:attribute-set name="shared">
                        <xsl:attribute name="color">green</xsl:attribute>
                        <xsl:attribute name="size">12pt</xsl:attribute>
                    </xsl:attribute-set>

                    <xsl:template match="/">
                        <span xsl:use-attribute-sets="shared">text</span>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Map<String, String> catalog = new HashMap<>();
        catalog.put("imported.xsl", importedXslt);

        URIResolver resolver = (href, base) -> {
            String content = catalog.get(href);
            if (content != null) {
                return new StreamSource(new StringReader(content), href);
            }
            return null;
        };

        XsltLoader loader = new XsltLoader();
        loader.setURIResolver(resolver);
        Stylesheet stylesheet = loader.load(new StringReader(mainXslt), "main.xsl");

        String res1 = runTransform(stylesheet, "<root/>");
        assertThat(res1).contains("color=\"green\""); // Overridden by higher precedence
        assertThat(res1).contains("font=\"Arial\"");   // Inherited from imported
        assertThat(res1).contains("size=\"12pt\"");    // Added by main

        String res2 = runInterpreted(stylesheet, "<root/>");
        assertThat(res2).contains("color=\"green\"");
        assertThat(res2).contains("font=\"Arial\"");
        assertThat(res2).contains("size=\"12pt\"");
    }
}
