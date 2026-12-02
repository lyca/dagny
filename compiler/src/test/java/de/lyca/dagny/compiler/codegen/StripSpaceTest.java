// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

class StripSpaceTest {

    @Test
    void testStripSpace022() throws Exception {
        String xslt = """
                <xsl:stylesheet version="2.0"
                  xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:output method="xml" indent="no" />
                  <xsl:strip-space elements="*"/>
                  <xsl:template match="@*|node()">
                    <xsl:copy>
                      <xsl:apply-templates select="@*|node()"/>
                    </xsl:copy>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <a xml:space="preserve">
                  <b xml:space="default">  </b>
                  <c>  </c>
                  <d xml:space="preserve">  </d>
                  <e xml:space="default">
                    <f xml:space="preserve">  </f>
                  </e>
                </a>
                """;
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        var templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));
        Transformer transformer = templates.newTransformer();
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(out));
        System.out.println("TEST 022 OUTPUT:\n'" + out + "'");
        assertThat(out.toString()).contains("<a xml:space=\"preserve\">");
    }

    @Test
    void testStripSpace023() throws Exception {
        String xslt = """
                <xsl:stylesheet version="2.0"
                  xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:output method="xml" indent="no" />
                  <xsl:strip-space elements="*"/>
                  <xsl:variable name="initial-source" select="."/>
                  <xsl:template name="main">
                    <xsl:copy-of select="root($initial-source)"/>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        var templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));
        Transformer transformer = templates.newTransformer();
        transformer.setParameter("initial-template", "main");
        StringWriter out = new StringWriter();
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () ->
                transformer.transform(null, new StreamResult(out)));
    }
}
