// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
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

class XsltTransformerTest {

    private String transform(Stylesheet stylesheet, FlatNodeStore xmlStore) throws Exception {
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        compiled.transform(xmlStore, serializer);
        return writer.toString();
    }

    @Test
    void testBasicTransformation() throws Exception {
        String xml = """
                <catalog>
                  <book id="42">
                    <title>Dagny Guide</title>
                    <author>Lars</author>
                  </book>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <html>
                            <body>
                                <xsl:apply-templates select="catalog/book"/>
                            </body>
                        </html>
                    </xsl:template>

                    <xsl:template match="book">
                        <div class=\"book-card\" data-id=\"{@id}\">
                            <h1><xsl:value-of select="title"/></h1>
                            <p><xsl:value-of select="author"/></p>
                        </div>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        String result = transform(stylesheet, xmlStore);

        assertThat(result).contains("<html>");
        assertThat(result).contains("<div class=\"book-card\" data-id=\"42\">");
        assertThat(result).contains("<h1>Dagny Guide</h1>");
        assertThat(result).contains("<p>Lars</p>");
        assertThat(result).contains("</div>");
        assertThat(result).contains("</html>");
    }

    @Test
    void testForEachAndConditionals() throws Exception {
        String xml = """
                <products>
                  <item stock="5"><name>Apple</name><price>2</price></item>
                  <item stock="0"><name>Banana</name><price>1</price></item>
                  <item stock="12"><name>Cherry</name><price>15</price></item>
                </products>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <ul>
                            <xsl:for-each select="products/item">
                                <xsl:if test="@stock > 0">
                                    <li><xsl:value-of select="name"/>: <xsl:choose><xsl:when test="price > 10">Expensive</xsl:when><xsl:otherwise>Affordable</xsl:otherwise></xsl:choose></li>
                                </xsl:if>
                            </xsl:for-each>
                        </ul>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        String result = transform(stylesheet, xmlStore);

        assertThat(result).contains("<li>Apple: Affordable</li>");
        assertThat(result).doesNotContain("Banana"); // stock="0"
        assertThat(result).contains("<li>Cherry: Expensive</li>");
    }

    @Test
    void testBuiltInTemplateRecursiveFallback() throws Exception {
        String xml = """
                <root>
                  <a>
                    <b><target>FoundMe</target></b>
                  </a>
                </root>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <!-- Only matching target, root/a/b should be traversed by built-in rules! -->
                    <xsl:template match="target">
                        <span><xsl:value-of select="."/></span>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        String result = transform(stylesheet, xmlStore);

        assertThat(result).contains("<span>FoundMe</span>");
    }
}
