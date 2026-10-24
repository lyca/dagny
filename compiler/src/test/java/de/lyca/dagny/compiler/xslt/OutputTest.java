package de.lyca.dagny.compiler.xslt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import java.io.StringReader;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

public class OutputTest {

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        OutputProperties props = stylesheet.effectiveOutputProperties();
        XmlSerializer serializer = new XmlSerializer(writer, props);

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    @Test
    void testCdataSectionElements() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output cdata-section-elements="code script"/>
                    <xsl:template match="/">
                        <page>
                            <code>if (a &lt; b &amp;&amp; c &gt; d) return true;</code>
                            <normal>hello &amp; goodbye</normal>
                            <script>alert("test");</script>
                        </page>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<code><![CDATA[if (a < b && c > d) return true;]]></code>");
        assertThat(res1).contains("<normal>hello &amp; goodbye</normal>");
        assertThat(res1).contains("<script><![CDATA[alert(\"test\");]]></script>");
    }

    @Test
    void testXmlDeclaration() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" omit-xml-declaration="no" encoding="UTF-8"/>
                    <xsl:template match="/">
                        <root><data>123</data></root>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        assertThat(res1).contains("<root><data>123</data></root>");
    }

    @Test
    void testDoctypeSystemAndPublic() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" doctype-system="http://example.org/dtd.dtd" doctype-public="-//W3C//DTD//EN"/>
                    <xsl:template match="/">
                        <html><body>content</body></html>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<!DOCTYPE html PUBLIC \"-//W3C//DTD//EN\" \"http://example.org/dtd.dtd\">");
        assertThat(res1).contains("<html><body>content</body></html>");
    }

    @Test
    void testMethodText() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="text"/>
                    <xsl:template match="item">
                        <xsl:value-of select="name"/>:<xsl:value-of select="price"/>\n
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <shop>\n                    <item><name>Apple</name><price>1.50</price></item>\n                    <item><name>Banana</name><price>0.99</price></item>\n                </shop>\n                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).doesNotContain("<item>");
        assertThat(res1).contains("Apple:1.50");
        assertThat(res1).contains("Banana:0.99");
    }

    @Test
    void testMethodHtmlVoidElements() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="html"/>
                    <xsl:template match="/">
                        <html>
                            <body>
                                <br/>
                                <img src="test.png"/>
                                <hr/>
                                <div>text</div>
                            </body>
                        </html>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<br>");
        assertThat(res1).doesNotContain("</br>");
        assertThat(res1).contains("<img src=\"test.png\">");
        assertThat(res1).doesNotContain("</img>");
        assertThat(res1).contains("<hr>");
        assertThat(res1).contains("<div>text</div>");
    }

    @Test
    void testIndent() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" indent="yes"/>
                    <xsl:template match="/">
                        <root>
                            <person>
                                <name>John</name>
                                <age>30</age>
                            </person>
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<root>\n  <person>\n    <name>John</name>\n    <age>30</age>\n  </person>\n</root>");
    }

    @Test
    void testOutputMergingMultipleDeclarations() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="xml" cdata-section-elements="a"/>
                    <xsl:output cdata-section-elements="b"/>
                    <xsl:template match="/">
                        <out>
                            <a>hello</a>
                            <b>world</b>
                            <c>plain</c>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<a><![CDATA[hello]]></a>");
        assertThat(res1).contains("<b><![CDATA[world]]></b>");
        assertThat(res1).contains("<c>plain</c>");
    }

    @Test
    void testHtmlUriEscaping() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="html"/>
                    <xsl:template match="/">
                        <html>
                            <body>
                                <a href="http://example.org/\u00e5rsrapport">link</a>
                            </body>
                        </html>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("href=\"http://example.org/%C3%A5rsrapport\"");
    }

    @Test
    void testCdataSectionElementsExpandedQName() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:ns="http://example.com/ns">
                    <xsl:output cdata-section-elements="ns:cdataElem Q{http://example.com/eq}eqElem"/>
                    <xsl:template match="/">
                        <root xmlns:m="http://example.com/ns" xmlns:eq="http://example.com/eq">
                            <m:cdataElem>content1</m:cdataElem>
                            <cdataElem>no-cdata</cdataElem>
                            <eq:eqElem>content2</eq:eqElem>
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res = runTransform(stylesheet, xml);
        assertThat(res).contains("<m:cdataElem xmlns:m=\"http://example.com/ns\"><![CDATA[content1]]></m:cdataElem>");
        assertThat(res).contains("<cdataElem>no-cdata</cdataElem>");
        assertThat(res).contains("<eq:eqElem xmlns:eq=\"http://example.com/eq\"><![CDATA[content2]]></eq:eqElem>");
    }

    @Test
    void testCdataSectionElementsDefaultNamespace() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns="http://example.com/def">
                    <xsl:output cdata-section-elements="item"/>
                    <xsl:template match="/">
                        <root>
                            <item>in-cdata</item>
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res = runTransform(stylesheet, xml);
        assertThat(res).contains("<item><![CDATA[in-cdata]]></item>");
    }

    @Test
    void testCdataSectionElementsStaticValidation() {
        String invalidPrefixXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output cdata-section-elements="undeclared:elem"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(invalidPrefixXslt)))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltStaticError.class)
                .hasMessageContaining("XTSE0280");

        String invalidQNameXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output cdata-section-elements="invalid::elem"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(invalidQNameXslt)))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testCdataMergingAndInterruptionEndToEnd() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output cdata-section-elements="target"/>
                    <xsl:template match="/">
                        <root>
                            <target>
                                <xsl:text>part1_]]</xsl:text>
                                <xsl:value-of select="'>_part2'"/>
                                <xsl:comment>comment interruption</xsl:comment>
                                <xsl:text>part3</xsl:text>
                                <xsl:text disable-output-escaping="yes">&amp;</xsl:text>
                                <xsl:text>part4</xsl:text>
                                <sub>child</sub>
                                <xsl:text>part5</xsl:text>
                            </target>
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res = runTransform(stylesheet, xml);
        assertThat(res).contains(
                "<target><![CDATA[part1_]]]]><![CDATA[>_part2]]><!--comment interruption--><![CDATA[part3]]>&<![CDATA[part4]]><sub>child</sub><![CDATA[part5]]></target>"
        );
    }
}
