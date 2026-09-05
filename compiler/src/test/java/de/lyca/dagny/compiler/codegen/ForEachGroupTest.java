package de.lyca.dagny.compiler.codegen;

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

class ForEachGroupTest {

    @Test
    void testForEachGroupBy() throws Exception {
        String xml = """
                <cities>
                  <city name="Paris" country="France"/>
                  <city name="Nice" country="France"/>
                  <city name="Rome" country="Italy"/>
                  <city name="Lyon" country="France"/>
                  <city name="Milan" country="Italy"/>
                </cities>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <countries>
                            <xsl:for-each-group select="cities/city" group-by="@country">
                                <country name="{current-grouping-key()}" count="{count(current-group())}">
                                    <xsl:for-each select="current-group()">
                                        <city><xsl:value-of select="@name"/></city>
                                    </xsl:for-each>
                                </country>
                            </xsl:for-each-group>
                        </countries>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<city>Paris</city><city>Nice</city><city>Lyon</city>");
        assertThat(result).contains("<city>Rome</city><city>Milan</city>");
        assertThat(result).contains("name=\"France\"");
        assertThat(result).contains("count=\"3\"");
        assertThat(result).contains("name=\"Italy\"");
        assertThat(result).contains("count=\"2\"");
    }

    @Test
    void testForEachGroupAdjacent() throws Exception {
        String xml = """
                <doc>
                  <p type="header">Title</p>
                  <p type="body">Para 1</p>
                  <p type="body">Para 2</p>
                  <p type="footer">End</p>
                </doc>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <blocks>
                            <xsl:for-each-group select="doc/p" group-adjacent="@type">
                                <block type="{current-grouping-key()}" size="{count(current-group())}">
                                    <xsl:for-each select="current-group()">
                                        <line><xsl:value-of select="."/></line>
                                    </xsl:for-each>
                                </block>
                            </xsl:for-each-group>
                        </blocks>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("type=\"header\"");
        assertThat(result).contains("<line>Title</line>");
        assertThat(result).contains("type=\"body\"");
        assertThat(result).contains("<line>Para 1</line><line>Para 2</line>");
        assertThat(result).contains("type=\"footer\"");
        assertThat(result).contains("<line>End</line>");
    }

    @Test
    void testForEachGroupWithSort() throws Exception {
        String xml = """
                <cities>
                  <city name="Paris" country="France"/>
                  <city name="Rome" country="Italy"/>
                  <city name="Berlin" country="Germany"/>
                </cities>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <countries>
                            <xsl:for-each-group select="cities/city" group-by="@country">
                                <xsl:sort select="current-grouping-key()" order="descending"/>
                                <country name="{current-grouping-key()}"></country>
                            </xsl:for-each-group>
                        </countries>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        // Descending order: Italy, Germany, France
        assertThat(result).contains(
                "<country name=\"Italy\"></country>" +
                "<country name=\"Germany\"></country>" +
                "<country name=\"France\"></country>"
        );
    }
}
