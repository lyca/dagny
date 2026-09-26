package de.lyca.dagny.compiler.xslt;

import static org.assertj.core.api.Assertions.assertThat;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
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

    private String runInterpreted(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        OutputProperties props = stylesheet.effectiveOutputProperties();
        XmlSerializer serializer = new XmlSerializer(writer, props);

        XsltTransformer transformer = new XsltTransformer();
        transformer.transform(stylesheet, store, serializer);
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

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<code><![CDATA[if (a < b && c > d) return true;]]></code>");
        assertThat(res2).contains("<normal>hello &amp; goodbye</normal>");
        assertThat(res2).contains("<script><![CDATA[alert(\"test\");]]></script>");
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

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        assertThat(res2).contains("<root><data>123</data></root>");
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

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<!DOCTYPE html PUBLIC \"-//W3C//DTD//EN\" \"http://example.org/dtd.dtd\">");
        assertThat(res2).contains("<html><body>content</body></html>");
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
                <shop>
                    <item><name>Apple</name><price>1.50</price></item>
                    <item><name>Banana</name><price>0.99</price></item>
                </shop>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).doesNotContain("<item>");
        assertThat(res1).contains("Apple:1.50");
        assertThat(res1).contains("Banana:0.99");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).doesNotContain("<item>");
        assertThat(res2).contains("Apple:1.50");
        assertThat(res2).contains("Banana:0.99");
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

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<br>");
        assertThat(res2).doesNotContain("</br>");
        assertThat(res2).contains("<img src=\"test.png\">");
        assertThat(res2).doesNotContain("</img>");
        assertThat(res2).contains("<hr>");
        assertThat(res2).contains("<div>text</div>");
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

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<root>\n  <person>\n    <name>John</name>\n    <age>30</age>\n  </person>\n</root>");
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

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<a><![CDATA[hello]]></a>");
        assertThat(res2).contains("<b><![CDATA[world]]></b>");
        assertThat(res2).contains("<c>plain</c>");
    }

    @Test
    void testHtmlUriEscaping() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="html"/>
                    <xsl:template match="/">
                        <html>
                            <body>
                                <a href="http://example.org/årsrapport">link</a>
                            </body>
                        </html>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("href=\"http://example.org/%C3%A5rsrapport\"");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("href=\"http://example.org/%C3%A5rsrapport\"");
    }
}
