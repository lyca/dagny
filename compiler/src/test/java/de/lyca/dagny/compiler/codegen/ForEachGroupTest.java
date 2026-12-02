// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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

    @Test
    void testForEachGroupStartingWithNested() throws Exception {
        String xml = """
                <doc>
                  <group1>
                    <tag>value1</tag>
                  </group1>
                  <group2>
                    <tag>value2a</tag>
                  </group2>
                  <group2>
                    <tag>value2b</tag>
                  </group2>
                  <group3>
                    <tag>value3</tag>
                  </group3>
                </doc>
                """;

        String xslt = """
                <xsl:transform version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:strip-space elements="*"/>
                  <xsl:template match="doc">
                    <chapter>
                      <xsl:for-each-group select="*" group-starting-with="group1">
                        <group1>
                          <xsl:copy-of select="tag"/>
                          <xsl:for-each-group select="current-group()" group-starting-with="group2">
                            <xsl:if test="self::group2">
                              <group2>
                                <xsl:for-each select="current-group()">
                                  <xsl:choose>
                                    <xsl:when test="self::group2">
                                      <xsl:copy-of select="node()"/>
                                    </xsl:when>
                                    <xsl:otherwise>
                                      <xsl:copy-of select="."/>
                                    </xsl:otherwise>
                                  </xsl:choose>
                                </xsl:for-each>
                              </group2>
                            </xsl:if>
                          </xsl:for-each-group>
                        </group1>
                      </xsl:for-each-group>
                    </chapter>
                  </xsl:template>
                </xsl:transform>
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
    }

    @Test
    void testForEachGroup009() throws Exception {
        String xml = """
<cities>
  <city name="milan"  country="italy"   pop="5"/>
  <city name="paris"  country="france"  pop="7"/>
  <city name="munich" country="germany" pop="4"/>
  <city name="lyon"   country="france"  pop="2"/>
  <city name="venice" country="italy"   pop="1"/>
</cities>""";
        String xslt = """
<table xsl:version="2.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <xsl:variable name="columns" select="2"/>
  <xsl:variable name="items" select="count(cities/city)"/>
  <xsl:variable name="sorted-cities">
     <xsl:for-each select="cities/city">
     <xsl:sort select="@name"/>
        <xsl:copy-of select="."/>
     </xsl:for-each>
  </xsl:variable>
  <xsl:for-each-group select="$sorted-cities/city" group-by="ceiling(position() div $columns)">
    <tr>
      <xsl:for-each select="current-group()">
        <td><xsl:value-of select="@name"/></td>
      </xsl:for-each>
      <xsl:if test="count(current-group()) &lt; $columns">
        <xsl:for-each select="count(current-group())+1 to $columns">
          <td>&#xa0;</td>
        </xsl:for-each>
      </xsl:if>
    </tr>
  </xsl:for-each-group>
</table>""";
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
        assertThat(result).contains("<tr><td>lyon</td><td>milan</td></tr><tr><td>munich</td><td>paris</td></tr><tr><td>venice</td><td> </td></tr>");
    }
}
