// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.XsltStaticError;
import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;

import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WherePopulatedTest {

    @Test
    void testWherePopulatedElidesEmptyElement() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:where-populated>
                                <empty/>
                                <first>content</first>
                                <empty2><xsl:copy-of select="/non-existent"/></empty2>
                            </xsl:where-populated>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));

        String res = out.toString();
        assertThat(res).contains("<first>content</first>");
        assertThat(res).doesNotContain("<empty");
        assertThat(res).doesNotContain("<empty2");
    }

    @Test
    void testWherePopulatedPreservesElementWithAttributes() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:where-populated>
                                <empty-with-attr id="123"/>
                                <with-attr id="123">content</with-attr>
                            </xsl:where-populated>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));

        String res = out.toString();
        assertThat(res).doesNotContain("<empty-with-attr");
        assertThat(res).contains("<with-attr id=\"123\">content</with-attr>");
    }

    @Test
    void testWherePopulatedUnknownAttributeThrowsXTSE0090() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:where-populated unknown="1">
                                <a/>
                            </xsl:where-populated>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0090");
    }
}
