// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

class UseWhenTest {

    private String transform(String xml, String xslt) throws Exception {
        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(writer));
        return writer.toString();
    }

    @Test
    void testUseWhenSystemPropertyTrue() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <included xsl:use-when="system-property('xsl:version') = '3.0'"/>
                            <excluded xsl:use-when="system-property('xsl:version') = '1.0'"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<included></included>");
        assertThat(result).doesNotContain("<excluded>");
    }

    @Test
    void testUseWhenElementAvailable() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:if test="true()" use-when="element-available('xsl:if')">
                                <val>Supported</val>
                            </xsl:if>
                            <xsl:non-existent use-when="element-available('xsl:non-existent')">
                                <val>Not Supported</val>
                            </xsl:non-existent>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<val>Supported</val>");
        assertThat(result).doesNotContain("Not Supported");
    }

    @Test
    void testUseWhenStaticVariable() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="debug" static="yes" select="true()"/>
                    <xsl:template match="/">
                        <out>
                            <debug-info xsl:use-when="$debug">Active</debug-info>
                            <release-info xsl:use-when="not($debug)">Disabled</release-info>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<debug-info>Active</debug-info>");
        assertThat(result).doesNotContain("<release-info>");
    }

    @Test
    void testSimplifiedStylesheet() throws Exception {
        String xml = "<root><msg>Hello Simplified</msg></root>";
        String xslt = """
                <html xsl:version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <body><xsl:value-of select="root/msg"/></body>
                </html>
                """;

        String result = transform(xml, xslt);
        assertThat(result).contains("<body>Hello Simplified</body>");
    }
}
